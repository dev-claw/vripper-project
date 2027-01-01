package me.vripper.services

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.vripper.data.repositories.ImageRepository
import me.vripper.data.repositories.MetadataRepository
import me.vripper.data.repositories.PostActionRepository
import me.vripper.data.repositories.PostRepository
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.event.ImageEvent
import me.vripper.event.PostChangeEvent
import me.vripper.utilities.DatabaseManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class PersistenceWriterTest {

    private lateinit var fixture: FullServiceTestFixture
    private val writers = mutableListOf<PersistenceWriter>()

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
    }

    @AfterEach
    fun tearDown() {
        writers.forEach { runCatching { it.shutdown() } }
        fixture.close()
    }

    private fun newWriter(
        postRepository: PostRepository = fixture.postRepository,
        imageRepository: ImageRepository = fixture.imageRepository,
        metadataRepository: MetadataRepository = fixture.metadataRepository,
        postActionRepository: PostActionRepository = fixture.postActionRepository,
    ): PersistenceWriter =
        PersistenceWriter(
            postRepository,
            imageRepository,
            metadataRepository,
            postActionRepository,
            EventBus,
        ).also {
            writers.add(it)
            it.start()
        }

    @Test
    fun `stale hot path snapshots cannot undo an authoritative folder rename`() {
        val writer = newWriter()
        val post = fixture.savePost(vgPostId = 5, folderName = "old")
        val image = fixture.saveImages(post.id, 1, filename = { "image-0.jpg" }).single()

        writer.writePost(post.copy(folderName = "renamed"))
        writer.queuePostAndImage(post.copy(folderName = "old", done = 1), image.copy(status = Status.FINISHED))
        writer.flushPersistenceAndEvents()

        val persisted = fixture.dataAccessService.findPostByEntityId(post.id)
        assertEquals("renamed", persisted.folderName)
        assertEquals(1, persisted.done)
    }

    @Test
    fun `buffered snapshots overlay database reads and error counts`() {
        val writer = newWriter()
        val post = fixture.savePost(vgPostId = 1, total = 2, status = Status.PENDING, imageCount = 2)
        val images = fixture.dataAccessService.findImagesByPostEntityId(post.id)
        val firstImage = images[0]
        val secondImage = images[1]
        val otherPost = fixture.savePost(vgPostId = 2, total = 1, status = Status.PENDING, imageCount = 1)
        val otherImage = fixture.dataAccessService.findImagesByPostEntityId(otherPost.id).single()

        writer.queueImages(emptyList())
        writer.queuePostAndImage(
            post.copy(done = 1, downloaded = 10),
            firstImage.copy(status = Status.FINISHED, size = 10, downloaded = 10),
        )
        writer.queueImage(secondImage.copy(status = Status.ERROR, size = 20, downloaded = 0))
        writer.queueImage(otherImage.copy(status = Status.ERROR))
        writer.queueImageNotification(firstImage.copy(status = Status.DOWNLOADING, downloaded = 5))

        val dirtyPost = writer.findPost(post.id)
        assertNotNull(dirtyPost)
        assertEquals(1, dirtyPost!!.done)
        assertEquals(Status.FINISHED, writer.findImage(firstImage.id)!!.status)
        assertNull(writer.findImage(99_999L))
        assertNull(writer.findPost(99_999L))
        assertNull(writer.findPostAndImagesNotCompleted(99_999L))

        val snapshot = writer.findPostAndImagesNotCompleted(post.id)!!
        assertEquals(post.id, snapshot.first.id)
        assertFalse(snapshot.second.any { it.id == firstImage.id })
        assertTrue(snapshot.second.any { it.id == secondImage.id })

        val notCompleted = writer.findImagesNotCompleted(post.id)
        assertFalse(notCompleted.any { it.id == firstImage.id })
        assertTrue(notCompleted.any { it.id == secondImage.id })
        assertTrue(writer.findImagesNotCompleted(emptyList()).isEmpty())
        val batch = writer.findImagesNotCompleted(listOf(post.id))
        assertFalse(batch.any { it.id == firstImage.id })
        assertTrue(batch.any { it.id == secondImage.id })

        val allByPost = writer.findImagesByPost(post.id)
        assertEquals(2, allByPost.size)
        assertEquals(Status.FINISHED, allByPost.first { it.id == firstImage.id }.status)

        assertEquals(2, writer.countImagesInError())
        assertEquals(1, writer.countErrorsByPostEntityId(post.id))
        assertEquals(0, writer.countErrorsByPostEntityId(99_999L))

        // A dirty non-error snapshot overrides an error stored in the database and vice versa.
        val errorPost = fixture.savePost(vgPostId = 3, total = 2, status = Status.ERROR, imageCount = 0)
        val errorImage = fixture.saveImages(errorPost.id, 1, status = Status.ERROR).single()
        assertEquals(1, writer.countErrorsByPostEntityId(errorPost.id))
        writer.queueImage(errorImage.copy(status = Status.STOPPED))
        assertEquals(0, writer.countErrorsByPostEntityId(errorPost.id))
        writer.queueImage(errorImage.copy(status = Status.ERROR))
        assertEquals(1, writer.countErrorsByPostEntityId(errorPost.id))

        writer.flushPersistenceAndEvents()
        assertEquals(Status.FINISHED, writer.findImage(firstImage.id)!!.status)
    }

    @Test
    fun `synchronous writes, queue status reconciliation and empty operations behave`() {
        val writer = newWriter()
        val post = fixture.savePost(vgPostId = 10, total = 1, status = Status.PENDING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()

        writer.writePost(post.copy(postTitle = "Written"))
        assertEquals("Written", writer.findPost(post.id)!!.postTitle)
        writer.writePosts(listOf(post.copy(postTitle = "Written posts")))
        assertEquals("Written posts", writer.findPost(post.id)!!.postTitle)
        writer.writeImage(image.copy(downloaded = 7))
        assertEquals(7, writer.findImage(image.id)!!.downloaded)
        writer.writeImages(listOf(image.copy(downloaded = 8)))
        assertEquals(8, writer.findImage(image.id)!!.downloaded)
        writer.writePosts(emptyList())
        writer.writeImages(emptyList())
        writer.updatePostQueueStatuses(emptyMap())
        writer.stopImagesByPostEntityIdsAndIsNotCompleted(emptyList())
        writer.deletePosts(emptyList())

        // Persisted row, no dirty snapshot: update is written and the loaded row is published.
        writer.updatePostQueueStatuses(mapOf(post.id to Status.DOWNLOADING))
        assertEquals(Status.DOWNLOADING, writer.findPost(post.id)!!.status)

        // Same status and terminal statuses are ignored.
        writer.updatePostQueueStatuses(mapOf(post.id to Status.DOWNLOADING))
        writer.updatePostQueueStatuses(mapOf(post.id to Status.PENDING))
        assertEquals(Status.PENDING, writer.findPost(post.id)!!.status)
        writer.updatePostQueueStatuses(mapOf(post.id to Status.DOWNLOADING))
        val terminalPost = fixture.savePost(vgPostId = 12, total = 1, status = Status.STOPPED, imageCount = 1)
        writer.updatePostQueueStatuses(mapOf(terminalPost.id to Status.DOWNLOADING))
        writer.updatePostQueueStatuses(mapOf(99_999L to Status.DOWNLOADING))
        assertEquals(Status.DOWNLOADING, writer.findPost(post.id)!!.status)
        assertEquals(Status.STOPPED, writer.findPost(terminalPost.id)!!.status)

        // Dirty post path updates the buffered snapshot and emits an update.
        val pending = fixture.savePost(vgPostId = 11, total = 1, status = Status.PENDING, imageCount = 1)
        val pendingImage = fixture.dataAccessService.findImagesByPostEntityId(pending.id).single()
        writer.queuePostAndImage(pending.copy(status = Status.PENDING), pendingImage.copy(status = Status.PENDING))
        writer.updatePostQueueStatuses(mapOf(pending.id to Status.DOWNLOADING))
        assertEquals(Status.DOWNLOADING, writer.findPost(pending.id)!!.status)

        writer.flushPersistenceAndEvents()
        assertEquals(Status.DOWNLOADING, writer.findPost(pending.id)!!.status)
    }

    @Test
    fun `finish operations resolve terminal states and reject missing posts`() {
        val writer = newWriter()
        val post = fixture.savePost(vgPostId = 20, total = 2, done = 1, status = Status.DOWNLOADING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()
        writer.queuePostAndImage(post.copy(done = 1), image.copy(status = Status.FINISHED, size = 12, downloaded = 12))

        val finished = writer.finishPost(post.id) { current, errors ->
            current.copy(status = if (errors > 0) Status.ERROR else Status.FINISHED, done = 2)
        }
        assertEquals(Status.FINISHED, finished.status)
        assertEquals(2, finished.done)
        assertEquals(Status.FINISHED, writer.findImage(image.id)!!.status)
        assertNull(writer.findPost(post.id)?.takeIf { it.done != 2 })

        val missing = assertThrows(me.vripper.exception.NotFoundException::class.java) {
            writer.finishPost(99_999L) { current, _ -> current }
        }
        assertEquals("post", missing.resource)
        assertEquals("99999", missing.id)

        assertTrue(writer.finishPosts(emptyList()) { current, _ -> current }.isEmpty())

        val stopped = fixture.savePost(vgPostId = 21, total = 2, done = 1, status = Status.DOWNLOADING)
        val alreadyFinished = fixture.savePost(
            vgPostId = 22,
            total = 1,
            done = 1,
            status = Status.FINISHED,
        )
        val resolved = writer.finishPosts(listOf(stopped.id, alreadyFinished.id, 99_999L)) { current, errors ->
            current.copy(status = if (errors > 0) Status.ERROR else Status.FINISHED)
        }
        assertEquals(listOf(stopped.id), resolved.map { it.id })
        assertEquals(Status.FINISHED, writer.findPost(stopped.id)!!.status)
        assertTrue(
            writer.finishPosts(listOf(alreadyFinished.id)) { current, _ -> current }.isEmpty()
        )
    }

    @Test
    fun `stop and delete commands update buffered snapshots`() {
        val writer = newWriter()
        val post = fixture.savePost(vgPostId = 30, total = 2, status = Status.DOWNLOADING, imageCount = 2)
        val images = fixture.dataAccessService.findImagesByPostEntityId(post.id)
        val secondPost = fixture.savePost(vgPostId = 31, total = 1, status = Status.DOWNLOADING, imageCount = 1)
        val secondImage = fixture.dataAccessService.findImagesByPostEntityId(secondPost.id).single()

        writer.queueImages(
            listOf(
                images[0].copy(status = Status.DOWNLOADING),
                images[1].copy(status = Status.FINISHED),
                secondImage.copy(status = Status.DOWNLOADING),
            )
        )
        writer.queueImageNotification(images[0].copy(status = Status.DOWNLOADING))
        writer.queuePostAndImage(post.copy(status = Status.DOWNLOADING), images[0].copy(status = Status.DOWNLOADING))
        writer.queuePostAndImage(secondPost.copy(status = Status.DOWNLOADING), secondImage.copy(status = Status.DOWNLOADING))

        writer.stopImagesByPostEntityIdAndIsNotCompleted(post.id)
        assertEquals(Status.STOPPED, writer.findImage(images[0].id)!!.status)
        assertEquals(Status.FINISHED, writer.findImage(images[1].id)!!.status)
        assertEquals(Status.DOWNLOADING, writer.findImage(secondImage.id)!!.status)

        writer.stopImagesByPostEntityIdsAndIsNotCompleted(listOf(secondPost.id))
        assertEquals(Status.STOPPED, writer.findImage(secondImage.id)!!.status)

        val third = fixture.savePost(vgPostId = 32, total = 1, status = Status.DOWNLOADING, imageCount = 1)
        val thirdImage = fixture.dataAccessService.findImagesByPostEntityId(third.id).single()
        writer.queueImage(thirdImage.copy(status = Status.DOWNLOADING))
        writer.stopImagesByPostEntityIdAndIsNotCompleted()
        assertEquals(Status.STOPPED, writer.findImage(thirdImage.id)!!.status)

        writer.queueImageNotification(images[0].copy(status = Status.DOWNLOADING))
        writer.deletePosts(listOf(post.id))
        assertNull(writer.findPost(post.id))
        assertNull(writer.findImage(images[0].id))
        assertNull(writer.findImage(images[1].id))
        assertNotNull(writer.findImage(secondImage.id))
        assertEquals(Status.STOPPED, writer.findImage(secondImage.id)!!.status)
        writer.flushPersistenceAndEvents()
        assertNull(writer.findPost(post.id))
        writer.deletePosts(listOf(99_999L))
    }

    @Test
    fun `shutdown flushes inline and can be restarted idempotently`() {
        val writer = PersistenceWriter(
            fixture.postRepository,
            fixture.imageRepository,
            fixture.metadataRepository,
            fixture.postActionRepository,
            EventBus,
        )
        writers.add(writer)
        writer.start()
        writer.start()
        val post = fixture.savePost(vgPostId = 40, total = 1, status = Status.PENDING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()

        writer.queuePostAndImage(post.copy(postTitle = "Shutdown flush"), image.copy(downloaded = 3))
        writer.shutdown()
        // Inline mode after shutdown still processes operations and a second shutdown flushes.
        assertFalse(writer.findPost(post.id)!!.postTitle != "Shutdown flush")
        writer.writePost(post.copy(postTitle = "Inline write"))
        assertEquals("Inline write", writer.findPost(post.id)!!.postTitle)
        writer.shutdown()

        writer.start()
        writer.start()
        writer.queuePostAndImage(post.copy(postTitle = "Restarted"), image.copy(downloaded = 4))
        writer.flushPersistence()
        assertEquals("Restarted", writer.findPost(post.id)!!.postTitle)
        assertEquals(4, writer.findImage(image.id)!!.downloaded)
    }

    @Test
    fun `unstarted writer executes fire-and-forget commands inline`() {
        val writer = PersistenceWriter(
            fixture.postRepository,
            fixture.imageRepository,
            fixture.metadataRepository,
            fixture.postActionRepository,
            EventBus,
        )
        writers.add(writer)
        val post = fixture.savePost(vgPostId = 60, total = 1, status = Status.PENDING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()

        writer.queueImage(image.copy(status = Status.FINISHED, downloaded = 11))

        assertEquals(Status.FINISHED, writer.findImage(image.id)!!.status)
        assertEquals(11, writer.findImage(image.id)!!.downloaded)
    }

    @Test
    fun `writer commands can reenter the writer thread inline`() {
        val post = fixture.savePost(vgPostId = 61, total = 1, status = Status.PENDING, imageCount = 1)
        lateinit var writerRef: PersistenceWriter
        val repository = object : PostRepository by fixture.postRepository {
            override fun update(postEntities: List<PostEntity>) {
                postEntities.firstOrNull()?.let { writerRef.findPost(it.id) }
                fixture.postRepository.update(postEntities)
            }
        }
        val writer = newWriter(postRepository = repository)
        writerRef = writer

        writer.writePost(post.copy(postTitle = "Reentrant"))

        assertEquals("Reentrant", writer.findPost(post.id)!!.postTitle)
    }

    @Test
    fun `fire-and-forget command failures are logged without stopping the writer`() {
        val writer = newWriter()
        val enqueue = PersistenceWriter::class.java.getDeclaredMethod("enqueue", kotlin.jvm.functions.Function0::class.java).apply {
            isAccessible = true
        }

        enqueue.invoke(
            writer,
            object : kotlin.jvm.functions.Function0<Unit> {
                override fun invoke() {
                    throw IllegalStateException("command boom")
                }
            },
        )
        writer.flushPersistence()
        val post = fixture.savePost(vgPostId = 62, total = 1, status = Status.PENDING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()
        writer.writePost(post.copy(postTitle = "Survived"))

        assertEquals("Survived", writer.findPost(post.id)!!.postTitle)
        assertEquals(Status.STOPPED, image.status)
    }

    @Test
    fun `interrupting a caller waiting for a command rethrows and restores the interrupt flag`() {
        val post = fixture.savePost(vgPostId = 63, total = 1, status = Status.PENDING, imageCount = 1)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val repository = object : PostRepository by fixture.postRepository {
            override fun update(postEntities: List<PostEntity>) {
                entered.countDown()
                release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                fixture.postRepository.update(postEntities)
            }
        }
        val writer = newWriter(postRepository = repository)
        val first = Thread { writer.writePost(post.copy(postTitle = "Blocking")) }.also { it.start() }
        assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val interrupted = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val waiting = Thread {
            try {
                writer.findPost(post.id)
            } catch (t: Throwable) {
                interrupted.set(t)
            }
        }.also { it.start() }
        val deadline = System.nanoTime() + 5_000_000_000L
        while (waiting.state != Thread.State.WAITING && System.nanoTime() < deadline) {
            Thread.sleep(5)
        }
        waiting.interrupt()
        waiting.join(5_000)
        try {
            assertTrue(interrupted.get() is InterruptedException)
            assertTrue(waiting.isInterrupted)
        } finally {
            release.countDown()
            first.join(5_000)
        }
        assertTrue(!first.isAlive)
    }

    @Test
    fun `interrupting the idle writer loop stops it cleanly`() {
        val writer = newWriter()
        val field = PersistenceWriter::class.java.getDeclaredField("workerThread").apply { isAccessible = true }
        val thread = field.get(writer) as Thread
        thread.interrupt()
        thread.join(5_000)

        assertTrue(!thread.isAlive)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (field.get(writer) != null && System.nanoTime() < deadline) {
            Thread.sleep(5)
        }
        assertNull(field.get(writer))
    }

    @Test
    fun `shutdown join interruption and commands arriving during final flush are handled`() {
        val post = fixture.savePost(vgPostId = 64, total = 1, status = Status.PENDING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()
        val flushEntered = java.util.concurrent.CountDownLatch(1)
        val releaseFlush = java.util.concurrent.CountDownLatch(1)
        val repository = object : PostRepository by fixture.postRepository {
            override fun update(postEntities: List<PostEntity>) {
                flushEntered.countDown()
                releaseFlush.await(5, java.util.concurrent.TimeUnit.SECONDS)
                fixture.postRepository.update(postEntities)
            }
        }
        val writer = newWriter(postRepository = repository)
        val workerField = PersistenceWriter::class.java.getDeclaredField("workerThread").apply { isAccessible = true }
        writer.queuePostAndImage(post.copy(postTitle = "Flush me"), image.copy(downloaded = 1))
        writer.findPost(post.id)
        val shutdownThread = Thread { writer.shutdown() }.also { it.start() }
        assertTrue(flushEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val deadline = System.nanoTime() + 5_000_000_000L
        while (shutdownThread.state != Thread.State.WAITING && System.nanoTime() < deadline) {
            Thread.sleep(5)
        }
        shutdownThread.interrupt()
        shutdownThread.join(5_000)
        assertFalse(shutdownThread.isAlive)
        writer.queueImageNotification(image.copy(downloaded = 99))
        releaseFlush.countDown()
        val exitDeadline = System.nanoTime() + 5_000_000_000L
        while (workerField.get(writer) != null && System.nanoTime() < exitDeadline) {
            Thread.sleep(5)
        }
        assertNull(workerField.get(writer))
        writer.shutdown()
    }

    @Test
    fun `finishPosts falls back to dirty snapshots when the batch flush fails`() {
        val post = fixture.savePost(vgPostId = 65, total = 1, status = Status.DOWNLOADING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()
        val failOnce = java.util.concurrent.atomic.AtomicBoolean(false)
        val repository = object : PostRepository by fixture.postRepository {
            override fun update(postEntities: List<PostEntity>) {
                if (failOnce.compareAndSet(true, false)) {
                    error("flush failed once")
                }
                fixture.postRepository.update(postEntities)
            }
        }
        val writer = newWriter(postRepository = repository)
        writer.queuePostAndImage(post.copy(done = 1), image.copy(status = Status.FINISHED, downloaded = 2))
        writer.findPost(post.id)
        failOnce.set(true)

        val finished = writer.finishPosts(listOf(post.id)) { current, _ ->
            current.copy(status = Status.FINISHED)
        }

        assertEquals(listOf(post.id), finished.map { it.id })
        assertEquals(Status.FINISHED, writer.findPost(post.id)!!.status)
    }


    private fun revision(repository: PostRepository = fixture.postRepository): Long =
        DatabaseManager.readTransaction { repository.findCurrentRevision() }

    private fun capturePostChanges(): Pair<MutableList<PostChangeEvent>, Job> {
        val events = CopyOnWriteArrayList<PostChangeEvent>()
        val job = CoroutineScope(Dispatchers.Unconfined).launch {
            EventBus.subscribe<PostChangeEvent>().collect { events.add(it) }
        }
        return events to job
    }

    @Test
    fun `queued terminal image updates publish image events`() {
        val writer = newWriter()
        val post = fixture.savePost(vgPostId = 77, total = 2, status = Status.DOWNLOADING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()
        val events = CopyOnWriteArrayList<ImageEvent>()
        val job = CoroutineScope(Dispatchers.Unconfined).launch {
            EventBus.subscribe<ImageEvent>().collect { events.add(it) }
        }
        try {
            writer.queuePostAndImage(
                post.copy(done = 1),
                image.copy(status = Status.FINISHED, size = 10, downloaded = 10),
            )
            writer.flushPersistenceAndEvents()
            val finished = events.flatMap { it.imageEntities }
                .firstOrNull { it.id == image.id && it.status == Status.FINISHED }
            assertNotNull(finished)
            assertEquals(10L, finished!!.downloaded)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `writeNow skips no-ops, persists buffered snapshots and allocates monotonic revisions`() {
        val writer = newWriter()
        val saved = fixture.savePost(vgPostId = 101, total = 2, status = Status.PENDING)
        val post = DatabaseManager.readTransaction { fixture.postRepository.findById(saved.id) }!!
        val (events, job) = capturePostChanges()
        try {
            // A write identical to the persisted row is a no-op: no revision, no event.
            writer.writePost(post)
            assertEquals(0L, revision())
            assertTrue(events.isEmpty())

            // Buffer newer progress without flushing it.
            writer.queuePostAndImage(post.copy(done = 1, downloaded = 10), fixture.saveImages(post.id, 1).single())
            writer.findPost(post.id)

            // A stale no-op write based on the older persisted row must not discard dirty progress.
            writer.writePost(post)
            assertEquals(0L, revision())
            assertTrue(events.isEmpty())
            assertEquals(1, writer.findPost(post.id)!!.done)

            // Writing the same snapshot that is buffered must persist it, not drop it as a no-op.
            writer.writePost(post.copy(done = 1, downloaded = 10))
            assertEquals(1L, revision())
            assertEquals(1, events.size)
            assertEquals(1L, events.single().changes.single().revision)
            assertEquals(1, events.single().changes.single().postEntity!!.done)

            // Flushing the remaining dirty image does not allocate another post revision.
            writer.flushPersistenceAndEvents()
            assertEquals(1L, revision())
            assertEquals(1, events.size)

            // Caller-supplied revisions are ignored; the durable counter stays monotonic.
            writer.writePost(post.copy(postTitle = "Updated", revision = 999))
            assertEquals(2L, revision())
            assertEquals(2L, events.last().changes.single().revision)
            writer.writePost(post.copy(postTitle = "Stale input revision", revision = 0))
            assertEquals(3L, revision())
            assertEquals(3L, events.last().changes.single().revision)
            assertEquals(3L, writer.findPost(post.id)!!.revision)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `snapshot watermark and stop transitions preserve buffered post progress`() {
        val writer = newWriter()
        val post = fixture.savePost(vgPostId = 102, total = 2, status = Status.PENDING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()
        writer.queuePostAndImage(
            post.copy(status = Status.DOWNLOADING, done = 1, downloaded = 5),
            image.copy(status = Status.FINISHED, size = 5, downloaded = 5),
        )

        val dirtySnapshot = writer.createPostStateSnapshot()
        assertEquals(0L, dirtySnapshot.first)
        assertEquals(1, dirtySnapshot.second.single().done)
        assertEquals(Status.DOWNLOADING, dirtySnapshot.second.single().status)

        val (events, job) = capturePostChanges()
        try {
            writer.setDownloadingToStopped()
            assertEquals(1L, revision())
            val persisted = DatabaseManager.readTransaction { fixture.postRepository.findById(post.id) }!!
            assertEquals(Status.STOPPED, persisted.status)
            assertEquals(1, persisted.done)
            assertEquals(5, persisted.downloaded)
            assertEquals(1L, persisted.revision)
            assertEquals(1L, events.last().changes.single().revision)

            // Repeating the stop command is a no-op for posts.
            writer.setDownloadingToStopped()
            assertEquals(1L, revision())
            assertEquals(1, events.size)

            // Queue status reconciliation keeps buffered counters and assigns a new revision.
            writer.queuePostAndImage(
                post.copy(status = Status.DOWNLOADING, done = 2, downloaded = 8),
                image.copy(status = Status.FINISHED, size = 5, downloaded = 5),
            )
            writer.updatePostQueueStatuses(mapOf(post.id to Status.PENDING))
            assertEquals(2L, revision())
            val reconciled = writer.findPost(post.id)!!
            assertEquals(Status.PENDING, reconciled.status)
            assertEquals(2, reconciled.done)
            assertEquals(2L, reconciled.revision)

            // Reconciling an unchanged status must not bump the revision or drop dirty counters.
            writer.queuePostAndImage(
                post.copy(status = Status.PENDING, done = 2, downloaded = 9),
                image.copy(status = Status.FINISHED, size = 5, downloaded = 5),
            )
            writer.updatePostQueueStatuses(mapOf(post.id to Status.PENDING))
            assertEquals(2L, revision())
            val unchanged = writer.createPostStateSnapshot()
            assertEquals(2L, unchanged.first)
            assertEquals(2, unchanged.second.single().done)

            writer.flushPersistence()
            assertEquals(3L, revision())
            assertEquals(3L, writer.findPost(post.id)!!.revision)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `create and delete tombstones share durable revisions across writer restarts`() {
        val writer = newWriter()
        val (events, job) = capturePostChanges()
        try {
            val created = writer.createPosts(
                listOf(
                    PostEntity(
                        postTitle = "Created",
                        threadTitle = "Thread",
                        forum = "Forum",
                        prefixId = "",
                        url = "https://example.com/created",
                        token = "token",
                        vgPostId = 201,
                        vgThreadId = 100,
                        total = 1,
                        hosts = setOf("1"),
                        downloadDirectory = fixture.workDir.toString(),
                        folderName = "created",
                        status = Status.PENDING,
                    ) to listOf(
                        ImageEntity(url = "https://cdn.example/created.jpg", thumbUrl = "t", host = 1, index = 0)
                    )
                )
            ).single()
            assertEquals(1L, created.revision)
            assertEquals(1L, events.single().changes.single().revision)
            assertEquals(created.id, events.single().changes.single().postEntityId)
            assertEquals(created.id, fixture.dataAccessService.findImagesByPostEntityId(created.id).single().postEntityId)

            events.clear()
            writer.deletePosts(listOf(created.id, 99_999L))
            assertEquals(2L, revision())
            val tombstone = events.single().changes.single()
            assertEquals(2L, tombstone.revision)
            assertEquals(created.id, tombstone.postEntityId)
            assertTrue(tombstone.deleted)
            assertNull(tombstone.postEntity)
            assertEquals(2L, writer.createPostStateSnapshot().first)
            assertTrue(writer.createPostStateSnapshot().second.isEmpty())

            // Deleting an already missing post is a no-op and allocates no revision.
            events.clear()
            writer.deletePosts(listOf(created.id))
            assertEquals(2L, revision())
            assertTrue(events.isEmpty())
        } finally {
            job.cancel()
        }

        // A fresh writer/repository instance observes the persisted watermark and continues it.
        val restartedRepository = me.vripper.data.repositories.impl.PostRepositoryImpl()
        val restarted = newWriter(postRepository = restartedRepository)
        assertEquals(2L, revision(restartedRepository))
        assertEquals(2L, restarted.createPostStateSnapshot().first)
        val next = restarted.createPosts(
            listOf(
                PostEntity(
                    postTitle = "After restart",
                    threadTitle = "Thread",
                    forum = "Forum",
                    prefixId = "",
                    url = "https://example.com/after-restart",
                    token = "token",
                    vgPostId = 202,
                    vgThreadId = 100,
                    total = 1,
                    hosts = setOf("1"),
                    downloadDirectory = fixture.workDir.toString(),
                    folderName = "after-restart",
                ) to emptyList()
            )
        ).single()
        assertEquals(3L, next.revision)
        assertEquals(3L, revision(restartedRepository))
    }

    @Test
    fun `published post change payloads are isolated from later caller mutation`() {
        val writer = newWriter()
        val post = fixture.savePost(vgPostId = 103, total = 1, status = Status.PENDING)
        val mutableHosts = mutableSetOf("host-a")
        val (events, job) = capturePostChanges()
        try {
            writer.writePost(post.copy(postTitle = "Isolated", hosts = mutableHosts))
            mutableHosts.add("host-b")

            assertEquals(setOf("host-a"), events.single().changes.single().postEntity!!.hosts)
            assertEquals(setOf("host-a"), writer.findPost(post.id)!!.hosts)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `repository failures propagate to callers and keep buffered snapshots for retry`() {
        val failingPostRepository = object : PostRepository by fixture.postRepository {
            override fun update(postEntity: PostEntity) {
                error("update failed")
            }

            override fun update(postEntities: List<PostEntity>) {
                error("batch update failed")
            }
        }
        val writer = newWriter(postRepository = failingPostRepository)
        val post = fixture.savePost(vgPostId = 50, total = 1, status = Status.PENDING, imageCount = 1)
        val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()

        val error = assertThrows(IllegalStateException::class.java) {
            writer.writePost(post)
        }
        assertTrue(error.message!!.contains("batch update failed"))

        writer.queuePostAndImage(post.copy(postTitle = "Retained"), image.copy(downloaded = 5))
        writer.flushPersistence()
        // The failed flush keeps the dirty snapshot available for the next attempt.
        assertEquals("Retained", writer.findPost(post.id)!!.postTitle)
        assertEquals(5, writer.findImage(image.id)!!.downloaded)
    }
}
