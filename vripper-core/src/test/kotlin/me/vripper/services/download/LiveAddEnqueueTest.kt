package me.vripper.services.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.vripper.data.repositories.impl.*
import me.vripper.data.tables.ImageTable
import me.vripper.data.tables.PostTable
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.event.PostUpdateEvent
import me.vripper.event.QueueStateEvent
import me.vripper.services.DataAccessService
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import me.vripper.utilities.DatabaseManager
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

class LiveAddEnqueueTest {

    private lateinit var dataAccessService: DataAccessService
    private lateinit var queueManager: QueueManager
    private lateinit var downloadService: DownloadService
    private lateinit var databaseFile: java.nio.file.Path
    private val postRepository = PostRepositoryImpl()
    private val imageRepository = ImageRepositoryImpl()

    @BeforeEach
    fun setUp() {
        databaseFile = Files.createTempFile("vripper-live-add", ".db")
        val database = Database.connect("jdbc:sqlite:${databaseFile.toAbsolutePath()}")
        val field = DatabaseManager::class.java.getDeclaredField("database")
        field.isAccessible = true
        field.set(DatabaseManager, database)
        transaction { SchemaUtils.create(PostTable, ImageTable) }

        val settingsService = SettingsService(EventBus)
        dataAccessService = DataAccessService(
            settingsService,
            postRepository,
            imageRepository,
            ThreadRepositoryImpl(),
            SubscriptionRepositoryImpl(),
            MetadataRepositoryImpl(),
            PostActionRepositoryImpl(),
            EventBus,
        )
        queueManager = QueueManager(dataAccessService, emptyList(), settingsService, RetryPolicyService(), EventBus)
        downloadService = DownloadService(settingsService, dataAccessService, queueManager, EventBus)
    }

    @AfterEach
    fun tearDown() {
        queueManager.awaitPostStatusReconciliation()
        queueManager.shutdown()
        dataAccessService.shutdown()
        val field = DatabaseManager::class.java.getDeclaredField("database")
        field.isAccessible = true
        field.set(DatabaseManager, null)
        Files.deleteIfExists(databaseFile)
    }

    @Test
    fun `newly added posts are enqueued even while other posts are already queued`() {
        val first = savePost(vgPostId = 1, host = 1)
        val second = savePost(vgPostId = 2, host = 2)

        downloadService.restartAll(listOf(first))
        assertTrue(queueManager.pending().any { it.postEntityId == first.id })

        downloadService.restartAll(listOf(second))
        val pending = queueManager.pending()
        assertTrue(pending.any { it.postEntityId == first.id })
        assertTrue(pending.any { it.postEntityId == second.id })
        assertEquals(2, pending.size)
    }

    @Test
    fun `deferred post is reconciled to pending instead of staying downloading`() {
        val running = savePost(vgPostId = 1, host = 1)
        val queued = savePost(vgPostId = 2, host = 1)

        downloadService.restartAll(listOf(running, queued))

        val stale = dataAccessService.findPostByEntityId(queued.id)
        stale.status = Status.DOWNLOADING
        dataAccessService.updatePost(stale)

        downloadService.move(queued.id, MovePosition.TOP)
        queueManager.reconcilePostStatuses()

        assertEquals(Status.PENDING, dataAccessService.findPostByEntityId(queued.id).status)
    }

    @Test
    fun `queue status reconciliation publishes updated post status`() {
        val post = savePost(vgPostId = 1, host = 1)
        val postUpdates = mutableListOf<PostEntity>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<PostUpdateEvent>().collect { postUpdates.addAll(it.postEntities) }
        }
        try {
            dataAccessService.updatePost(post.copy(status = Status.DOWNLOADING))
            dataAccessService.flushEventsNow()
            postUpdates.clear()

            dataAccessService.updatePostQueueStatuses(mapOf(post.id to Status.PENDING))
            dataAccessService.flushEventsNow()

            assertEquals(Status.PENDING, dataAccessService.findPostByEntityId(post.id).status)
            assertEquals(Status.PENDING, postUpdates.single { it.id == post.id }.status)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `reconciliation does not republish an unchanged post status`() {
        val post = savePost(vgPostId = 1, host = 1)
        val image = transaction { imageRepository.findByPostEntityId(post.id).first() }
        val postUpdates = mutableListOf<PostEntity>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<PostUpdateEvent>().collect { postUpdates.addAll(it.postEntities) }
        }
        try {
            dataAccessService.updatePostAndImage(
                post.copy(status = Status.DOWNLOADING),
                image.copy(status = Status.DOWNLOADING),
            )
            dataAccessService.flushEventsNow()
            postUpdates.clear()

            dataAccessService.updatePostQueueStatuses(mapOf(post.id to Status.DOWNLOADING))
            dataAccessService.flushEventsNow()

            assertEquals(Status.DOWNLOADING, dataAccessService.findPostByEntityId(post.id).status)
            assertTrue(postUpdates.isEmpty())
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `queue reconciliation cannot publish over a concurrent completion`() {
        val post = savePost(vgPostId = 1, host = 1)
        val image = transaction { imageRepository.findByPostEntityId(post.id).first() }
        dataAccessService.updatePost(post.copy(status = Status.DOWNLOADING))
        dataAccessService.flushEventsNow()

        val postUpdates = mutableListOf<PostEntity>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<PostUpdateEvent>().collect { postUpdates.addAll(it.postEntities) }
        }
        val lockField = dataAccessService.javaClass.getDeclaredField("postUpdateLock").apply { isAccessible = true }
        val updateLock = lockField.get(dataAccessService) as ReentrantLock
        val executor = Executors.newFixedThreadPool(2)
        updateLock.lock()
        var lockReleased = false
        try {
            val reconciliationThread = AtomicReference<Thread>()
            val reconciliationStarted = CountDownLatch(1)
            val reconciliation = executor.submit {
                reconciliationThread.set(Thread.currentThread())
                reconciliationStarted.countDown()
                dataAccessService.updatePostQueueStatuses(mapOf(post.id to Status.PENDING))
            }
            assertTrue(reconciliationStarted.await(5, TimeUnit.SECONDS))
            awaitLockQueue(updateLock, reconciliationThread.get())

            val completionThread = AtomicReference<Thread>()
            val completionStarted = CountDownLatch(1)
            val completion = executor.submit {
                completionThread.set(Thread.currentThread())
                completionStarted.countDown()
                dataAccessService.updatePostAndImage(
                    post.copy(status = Status.FINISHED, done = 1),
                    image.copy(status = Status.FINISHED),
                )
            }
            assertTrue(completionStarted.await(5, TimeUnit.SECONDS))
            awaitLockQueue(updateLock, completionThread.get())

            updateLock.unlock()
            lockReleased = true
            reconciliation.get(5, TimeUnit.SECONDS)
            completion.get(5, TimeUnit.SECONDS)
            dataAccessService.flushEventsNow()

            assertEquals(Status.FINISHED, transaction { postRepository.findById(post.id)!!.status })
            assertEquals(Status.FINISHED, dataAccessService.findPostByEntityId(post.id).status)
            assertEquals(Status.FINISHED, postUpdates.last { it.id == post.id }.status)
        } finally {
            if (!lockReleased) {
                updateLock.unlock()
            }
            executor.shutdownNow()
            collector.cancel()
        }
    }

    @Test
    fun `image completion and post counters are persisted together`() {
        val post = savePost(vgPostId = 1, host = 1)
        val image = transaction { imageRepository.findByPostEntityId(post.id).first() }
        val completedImage = image.copy(size = 128, downloaded = 128, status = Status.FINISHED, filename = "image.jpg")
        val completedPost = post.copy(status = Status.FINISHED, done = 1, size = 128, downloaded = 128)

        dataAccessService.updatePostAndImage(completedPost, completedImage)
        // Download progress is written through a batched flusher; force it so the test can
        // verify the row-level result (see DataAccessService.updatePostAndImage).
        dataAccessService.flushPersistenceNow()

        val persistedPost = dataAccessService.findPostByEntityId(post.id)
        val persistedImage = transaction { imageRepository.findByPostEntityId(post.id).first() }
        assertEquals(Status.FINISHED, persistedPost.status)
        assertEquals(1, persistedPost.done)
        assertEquals(128, persistedPost.downloaded)
        assertEquals(Status.FINISHED, persistedImage.status)
        assertEquals(128, persistedImage.downloaded)
        assertEquals("image.jpg", persistedImage.filename)

        dataAccessService.updatePostQueueStatuses(mapOf(post.id to Status.PENDING))
        assertEquals(Status.FINISHED, dataAccessService.findPostByEntityId(post.id).status)
    }

    @Test
    fun `post counters survive a cache miss while progress is still buffered`() {
        // Regression test for a stall at scale: with more posts than MAX_CACHED_POSTS the
        // cache entry of an active post can be evicted between two image completions. The
        // reload must not read the (lagging) database row, otherwise the second completion
        // starts from a stale `done` and the post is later finished as STOPPED even though
        // every image succeeded.
        val post = savePost(vgPostId = 1, host = 1, imageCount = 2)
        val images = transaction { imageRepository.findByPostEntityId(post.id) }

        post.done = 1
        dataAccessService.updatePostAndImage(
            post,
            images[0].copy(status = Status.FINISHED, size = 64, downloaded = 64),
        )

        val cacheField = dataAccessService.javaClass.getDeclaredField("postEntityIdCache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val cache = cacheField.get(dataAccessService) as com.github.benmanes.caffeine.cache.LoadingCache<Long, PostEntity>
        cache.invalidateAll()

        val reloaded = dataAccessService.findPostByEntityId(post.id)
        assertEquals(1, reloaded.done)

        reloaded.done = 2
        dataAccessService.updatePostAndImage(
            reloaded,
            images[1].copy(status = Status.FINISHED, size = 64, downloaded = 64),
        )
        dataAccessService.finishPost(post.id)

        val persisted = transaction { postRepository.findById(post.id)!! }
        assertEquals(Status.FINISHED, persisted.status)
        assertEquals(2, persisted.done)
    }

    @Test
    fun `async post load sees buffered counters on a cache miss`() = runBlocking {
        // Same regression as the sync cache miss, through the async accessor used by the
        // REST/gRPC post snapshot endpoint.
        val post = savePost(vgPostId = 1, host = 1, imageCount = 2)
        val images = transaction { imageRepository.findByPostEntityId(post.id) }
        post.done = 1
        dataAccessService.updatePostAndImage(
            post,
            images[0].copy(status = Status.FINISHED, size = 64, downloaded = 64),
        )

        val cacheField = dataAccessService.javaClass.getDeclaredField("postEntityIdCache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val cache = cacheField.get(dataAccessService) as com.github.benmanes.caffeine.cache.LoadingCache<Long, PostEntity>
        cache.invalidateAll()

        assertEquals(1, dataAccessService.findPostByEntityIdAsync(post.id).done)
    }

    @Test
    fun `failed materialization rotates the post to the back of the backlog`() {
        val first = savePost(vgPostId = 1, host = 1)
        val second = savePost(vgPostId = 2, host = 1)

        queueManager.addDeferredPosts(listOf(DeferredPost(first.id, 1), DeferredPost(second.id, 1)))
        assertEquals(first.id, queueManager.takeFirstDeferredPostForMaterialization()?.postEntityId)

        assertTrue(queueManager.requeueFailedMaterialization(first.id))
        assertEquals(
            listOf(second.id, first.id),
            queueManager.deferredPosts().map { it.postEntityId },
        )
        // The next pass must pick the second post instead of retrying the failed head post.
        assertEquals(second.id, queueManager.takeFirstDeferredPostForMaterialization()?.postEntityId)
    }

    @Test
    fun `restart enqueues eligible posts in added order and skips completed ones`() {
        val oldest = savePost(vgPostId = 1, host = 1, addedOn = LocalDateTime.of(2024, 1, 1, 0, 0))
        val middle = savePost(vgPostId = 2, host = 1, addedOn = LocalDateTime.of(2024, 1, 2, 0, 0))
        val newest = savePost(vgPostId = 3, host = 1, addedOn = LocalDateTime.of(2024, 1, 3, 0, 0))
        val completed = savePost(
            vgPostId = 4,
            host = 1,
            addedOn = LocalDateTime.of(2024, 1, 4, 0, 0),
            done = 1,
        )

        downloadService.restartAll(listOf(newest, oldest, middle, completed))

        assertEquals(
            listOf(oldest.id, middle.id, newest.id),
            queueManager.getQueueState().rank.map { it.postEntityId },
        )
    }

    @Test
    fun `restart of a large database queue publishes one snapshot`() {
        val postCount = 1_000
        val imagesPerPost = 100
        val posts = (1..postCount).map { index ->
            PostEntity(
                postTitle = "post $index",
                threadTitle = "thread",
                forum = "forum",
                url = "https://example.com/thread/$index",
                token = "token",
                vgPostId = index.toLong(),
                vgThreadId = 1,
                total = imagesPerPost,
                hosts = setOf("1"),
                downloadDirectory = "/tmp",
                folderName = "folder-$index",
            )
        }
        val savedPosts = DatabaseManager.writeTransaction { postRepository.save(posts) }
        DatabaseManager.writeTransaction {
            savedPosts.forEach { post ->
                imageRepository.save((0 until imagesPerPost).map { imageIndex ->
                    ImageEntity(
                        url = "https://example.com/${post.id}/$imageIndex.jpg",
                        thumbUrl = "https://example.com/${post.id}/$imageIndex-thumb.jpg",
                        host = 1,
                        index = imageIndex,
                        postEntityId = post.id,
                    )
                })
            }
        }

        val queueEvents = mutableListOf<QueueStateEvent>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<QueueStateEvent>().collect { queueEvents.add(it) }
        }
        try {
            downloadService.restartAll(savedPosts)
        } finally {
            collector.cancel()
        }

        val queueState = queueManager.getQueueState()
        assertEquals(postCount * imagesPerPost, queueState.remaining)
        assertEquals(postCount, queueState.rank.size)
        assertEquals(1, queueEvents.size)
        assertEquals(Status.PENDING, dataAccessService.findPostByEntityId(savedPosts.first().id).status)
    }

    private fun savePost(
        vgPostId: Long,
        host: Byte,
        imageCount: Int = 1,
        addedOn: LocalDateTime = LocalDateTime.now(),
        done: Int = 0,
    ): PostEntity {
        val post = PostEntity(
            postTitle = "post $vgPostId",
            threadTitle = "thread",
            forum = "forum",
            url = "https://example.com/thread/$vgPostId",
            token = "token",
            vgPostId = vgPostId,
            vgThreadId = 1,
            total = imageCount,
            hosts = setOf("$host"),
            downloadDirectory = "/tmp",
            folderName = "folder-$vgPostId",
            addedOn = addedOn,
            done = done,
        )
        return DatabaseManager.writeTransaction {
            val saved = postRepository.save(listOf(post)).first()
            imageRepository.save(
                (0 until imageCount).map { index ->
                    ImageEntity(
                        url = "https://example.com/$vgPostId-$index.jpg",
                        thumbUrl = "https://example.com/$vgPostId-$index-thumb.jpg",
                        host = host,
                        index = index,
                        postEntityId = saved.id,
                    )
                }
            )
            saved
        }
    }

    private fun awaitLockQueue(lock: ReentrantLock, thread: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!lock.hasQueuedThread(thread) && System.nanoTime() < deadline) {
            Thread.yield()
        }
        assertTrue(lock.hasQueuedThread(thread))
    }
}
