package me.vripper.services.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.vripper.data.repositories.impl.ImageRepositoryImpl
import me.vripper.data.repositories.impl.PostRepositoryImpl
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.event.PostChangeEvent
import me.vripper.event.QueueProgressEvent
import me.vripper.event.QueueRanksEvent
import me.vripper.event.StoppedEvent
import me.vripper.services.DataAccessService
import me.vripper.utilities.DatabaseManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class LiveAddEnqueueTest {

    private lateinit var fixture: DownloadTestFixture
    private val dataAccessService: DataAccessService get() = fixture.dataAccessService
    private val downloadService: DownloadService get() = fixture.downloadService
    private val postRepository: PostRepositoryImpl get() = fixture.postRepository
    private val imageRepository: ImageRepositoryImpl get() = fixture.imageRepository

    @BeforeEach
    fun setUp() {
        fixture = DownloadTestFixture()
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `newly added posts are enqueued even while other posts are already queued`() {
        val first = fixture.savePost(vgPostId = 1, host = 1)
        val second = fixture.savePost(vgPostId = 2, host = 2)

        downloadService.restartAll(listOf(first))
        assertEquals(listOf(first.id), downloadService.getQueueState().ranks.postEntityIds)

        downloadService.restartAll(listOf(second))
        val state = downloadService.getQueueState()
        assertEquals(listOf(first.id, second.id), state.ranks.postEntityIds)
        assertEquals(2, state.progress.remaining)
    }

    @Test
    fun `deferred post is reconciled to pending instead of staying downloading`() {
        val running = fixture.savePost(vgPostId = 1, host = 1)
        val queued = fixture.savePost(vgPostId = 2, host = 1)

        downloadService.restartAll(listOf(running, queued))

        val stale = dataAccessService.findPostByEntityId(queued.id)
        dataAccessService.updatePost(stale.copy(status = Status.DOWNLOADING))

        downloadService.move(queued.id, MovePosition.TOP)
        downloadService.reconcilePostStatuses()

        assertEquals(Status.PENDING, dataAccessService.findPostByEntityId(queued.id).status)
    }

    @Test
    fun `queue status reconciliation publishes updated post status`() {
        val post = fixture.savePost(vgPostId = 1, host = 1)
        val postUpdates = mutableListOf<PostEntity>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<PostChangeEvent>().collect { event ->
                postUpdates.addAll(event.changes.mapNotNull { it.postEntity })
            }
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
        val post = fixture.savePost(vgPostId = 1, host = 1)
        val image = transaction { imageRepository.findByPostEntityId(post.id).first() }
        val postUpdates = mutableListOf<PostEntity>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<PostChangeEvent>().collect { event ->
                postUpdates.addAll(event.changes.mapNotNull { it.postEntity })
            }
        }
        try {
            dataAccessService.queuePostAndImage(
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
        val post = fixture.savePost(vgPostId = 1, host = 1)
        val image = transaction { imageRepository.findByPostEntityId(post.id).first() }
        dataAccessService.updatePost(post.copy(status = Status.DOWNLOADING))
        dataAccessService.flushEventsNow()

        val postUpdates = mutableListOf<PostEntity>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<PostChangeEvent>().collect { event ->
                postUpdates.addAll(event.changes.mapNotNull { it.postEntity })
            }
        }
        try {
            // Completion is queued in the writer mailbox first; reconciliation is a
            // synchronous barrier behind it. It must observe the FINISHED snapshot and
            // leave the terminal state untouched.
            dataAccessService.queuePostAndImage(
                post.copy(status = Status.FINISHED, done = 1),
                image.copy(status = Status.FINISHED),
            )
            dataAccessService.updatePostQueueStatuses(mapOf(post.id to Status.PENDING))
            dataAccessService.flushEventsNow()

            assertEquals(Status.FINISHED, transaction { postRepository.findById(post.id)!!.status })
            assertEquals(Status.FINISHED, dataAccessService.findPostByEntityId(post.id).status)
            assertEquals(Status.FINISHED, postUpdates.last { it.id == post.id }.status)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `image completion and post counters are persisted together`() {
        val post = fixture.savePost(vgPostId = 1, host = 1)
        val image = transaction { imageRepository.findByPostEntityId(post.id).first() }
        val completedImage = image.copy(size = 128, downloaded = 128, status = Status.FINISHED, filename = "image.jpg")
        val completedPost = post.copy(status = Status.FINISHED, done = 1, size = 128, downloaded = 128)

        dataAccessService.queuePostAndImage(completedPost, completedImage)
        // Download progress is written through a batched flusher; force it so the test can
        // verify the row-level result (see DataAccessService.queuePostAndImage).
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
    fun `post counters survive buffered progress reads`() {
        // Regression test for a stall at scale: progress is buffered in the persistence
        // writer instead of being committed per image. A post read between two completions
        // must observe the dirty snapshot, otherwise the second completion starts from a
        // stale `done` and the post is later finished as STOPPED even though every image
        // succeeded.
        val post = fixture.savePost(vgPostId = 1, host = 1, imageCount = 2)
        val images = transaction { imageRepository.findByPostEntityId(post.id) }

        dataAccessService.queuePostAndImage(
            post.copy(done = 1),
            images[0].copy(status = Status.FINISHED, size = 64, downloaded = 64),
        )

        val reloaded = dataAccessService.findPostByEntityId(post.id)
        assertEquals(1, reloaded.done)

        dataAccessService.queuePostAndImage(
            reloaded.copy(done = 2),
            images[1].copy(status = Status.FINISHED, size = 64, downloaded = 64),
        )
        dataAccessService.finishPost(post.id)

        val persisted = transaction { postRepository.findById(post.id)!! }
        assertEquals(Status.FINISHED, persisted.status)
        assertEquals(2, persisted.done)
    }

    @Test
    fun `async post load sees buffered counters`() = runBlocking {
        // Same coherence guarantee through the async accessor used by the REST/gRPC post
        // snapshot endpoint.
        val post = fixture.savePost(vgPostId = 1, host = 1, imageCount = 2)
        val images = transaction { imageRepository.findByPostEntityId(post.id) }
        dataAccessService.queuePostAndImage(
            post.copy(done = 1),
            images[0].copy(status = Status.FINISHED, size = 64, downloaded = 64),
        )

        assertEquals(1, dataAccessService.findPostByEntityIdAsync(post.id).done)
    }

    @Test
    fun `stop finalizes queued posts and restart resets unfinished images`() {
        val post = fixture.savePost(vgPostId = 1, host = 1, imageCount = 2)
        downloadService.restartAll(listOf(post))
        assertTrue(dataAccessService.findByPostEntityIdAndIsNotCompleted(post.id).all { it.status == Status.PENDING })

        val stoppedEvents = mutableListOf<StoppedEvent>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<StoppedEvent>().collect { stoppedEvents.add(it) }
        }
        try {
            downloadService.stop(listOf(post.id))
        } finally {
            collector.cancel()
        }

        assertTrue(stoppedEvents.any { post.id in it.postIds })
        val state = downloadService.getQueueState()
        assertEquals(0, state.progress.running)
        assertEquals(0, state.progress.remaining)
        assertTrue(state.ranks.postEntityIds.isEmpty())
        assertEquals(Status.STOPPED, dataAccessService.findPostByEntityId(post.id).status)
        assertTrue(dataAccessService.findByPostEntityIdAndIsNotCompleted(post.id).all { it.status == Status.STOPPED })

        downloadService.restartAll(listOf(dataAccessService.findPostByEntityId(post.id)))
        assertEquals(Status.PENDING, dataAccessService.findPostByEntityId(post.id).status)
        val restartedImages = dataAccessService.findByPostEntityIdAndIsNotCompleted(post.id)
        assertEquals(2, restartedImages.size)
        assertTrue(restartedImages.all { it.status == Status.PENDING && it.downloaded == 0L })
        assertEquals(2, downloadService.getQueueState().progress.remaining)
    }

    @Test
    fun `finish post includes earlier dirty error image and post update atomically`() {
        val post = fixture.savePost(vgPostId = 1, host = 1)
        val image = transaction { imageRepository.findByPostEntityId(post.id).first() }

        dataAccessService.queuePostAndImage(
            post.copy(status = Status.DOWNLOADING),
            image.copy(status = Status.ERROR, downloaded = 0),
        )
        dataAccessService.finishPost(post.id)

        val persistedPost = transaction { postRepository.findById(post.id)!! }
        val persistedImage = transaction { imageRepository.findByPostEntityId(post.id).single() }
        assertEquals(Status.ERROR, persistedPost.status)
        assertEquals(Status.ERROR, persistedImage.status)
    }

    @Test
    fun `restart enqueues eligible posts in added order and skips completed ones`() {
        val oldest = fixture.savePost(vgPostId = 1, host = 1, addedOn = LocalDateTime.of(2024, 1, 1, 0, 0))
        val middle = fixture.savePost(vgPostId = 2, host = 1, addedOn = LocalDateTime.of(2024, 1, 2, 0, 0))
        val newest = fixture.savePost(vgPostId = 3, host = 1, addedOn = LocalDateTime.of(2024, 1, 3, 0, 0))
        val completed = fixture.savePost(
            vgPostId = 4,
            host = 1,
            addedOn = LocalDateTime.of(2024, 1, 4, 0, 0),
            done = 1,
        )

        downloadService.restartAll(listOf(newest, oldest, middle, completed))

        assertEquals(
            listOf(oldest.id, middle.id, newest.id),
            downloadService.getQueueState().ranks.postEntityIds,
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
                downloadDirectory = fixture.workDir.resolve("downloads").toString(),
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

        val progressEvents = mutableListOf<QueueProgressEvent>()
        val rankEvents = mutableListOf<QueueRanksEvent>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<QueueProgressEvent>().collect { progressEvents.add(it) }
        }
        val rankCollector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<QueueRanksEvent>().collect { rankEvents.add(it) }
        }
        try {
            downloadService.restartAll(savedPosts)
        } finally {
            collector.cancel()
            rankCollector.cancel()
        }

        val queueState = downloadService.getQueueState()
        assertEquals(postCount * imagesPerPost, queueState.progress.remaining)
        assertEquals(postCount, queueState.ranks.postEntityIds.size)
        assertEquals(1, progressEvents.size)
        assertEquals(1, rankEvents.size)
        assertEquals(postCount, rankEvents.single().ranks.postEntityIds.size)
        assertEquals(Status.PENDING, dataAccessService.findPostByEntityId(savedPosts.first().id).status)
    }
}
