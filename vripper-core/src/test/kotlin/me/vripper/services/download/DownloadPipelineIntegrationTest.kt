package me.vripper.services.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.ErrorCountEvent
import me.vripper.event.EventBus
import me.vripper.event.QueueRanksEvent
import me.vripper.event.StoppedAllEvent
import me.vripper.event.StoppedEvent
import me.vripper.host.DownloadedImage
import me.vripper.host.Host
import me.vripper.host.HostRegistry
import me.vripper.host.ImageMimeType
import me.vripper.model.ConnectionSettings
import me.vripper.model.QueueState
import me.vripper.tasks.RenameTask
import me.vripper.tasks.TaskStatus
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DownloadPipelineIntegrationTest {

    private var fixture: DownloadTestFixture? = null

    @AfterEach
    fun tearDown() {
        runCatching { fixture?.close() }
    }

    private fun fixtureWithHost(host: Host): DownloadTestFixture =
        DownloadTestFixture(HostRegistry(listOf(host))).also {
            fixture = it
            it.retryPolicyService.maxAttempts = 1
        }

    private fun awaitPost(
        fixture: DownloadTestFixture,
        postEntityId: Long,
        timeoutMs: Long = 10_000,
        predicate: (PostEntity) -> Boolean,
    ): PostEntity {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            val post = fixture.dataAccessService.findPostByEntityId(postEntityId)
            if (predicate(post)) return post
            Thread.sleep(20)
        }
        error("Post $postEntityId did not reach expected state: ${fixture.dataAccessService.findPostByEntityId(postEntityId)}")
    }

    private fun awaitQueueState(
        fixture: DownloadTestFixture,
        timeoutMs: Long = 10_000,
        predicate: (QueueState) -> Boolean,
    ): QueueState {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            val state = fixture.downloadService.getQueueState()
            if (predicate(state)) return state
            Thread.sleep(20)
        }
        error("Queue state did not match: ${fixture.downloadService.getQueueState()}")
    }

    private fun awaitCondition(
        timeoutMs: Long = 10_000,
        message: () -> String,
        predicate: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            if (predicate()) return
            Thread.sleep(10)
        }
        error(message())
    }

    private fun writeSuccessfulImage(
        context: ImageDownloadRunnable.Context,
        name: String = "image-${context.imageEntity.index}.jpg",
        size: Int = 64,
        type: ImageMimeType = ImageMimeType.IMAGE_JPEG,
    ): DownloadedImage {
        val tempDirectory = Path.of(context.settings.systemSettings.tempPath)
        Files.createDirectories(tempDirectory)
        val staging = Files.createTempFile(tempDirectory, "fake-", ".tmp")
        Files.write(staging, ByteArray(size) { 7 })
        context.updateSize(size.toLong())
        context.imageEntity.downloaded = size / 2L
        context.reportProgress()
        context.imageEntity.downloaded = size.toLong()
        return DownloadedImage(name, staging, type)
    }

    @Test
    fun `init downloads all images, updates persistence and runs timers idempotently`() {
        val host = FakeHost { context, _ -> writeSuccessfulImage(context) }
        val fixture = fixtureWithHost(host)
        val post = fixture.savePost(vgPostId = 1, host = 1, imageCount = 2)

        val errorEvents = CopyOnWriteArrayList<ErrorCountEvent>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.collect { event -> if (event is ErrorCountEvent) errorEvents.add(event) }
        }
        try {
            fixture.downloadService.init()
            fixture.downloadService.init()
            fixture.downloadService.restartAll(listOf(post))

            val finished = awaitPost(fixture, post.id) { it.status == Status.FINISHED && it.done == 2 }
            assertEquals(127L, finished.size)
            assertEquals(128L, finished.downloaded)
            assertEquals(0, fixture.downloadService.getQueueState().progress.remaining)
            assertEquals(0, fixture.downloadService.getQueueState().progress.running)

            val images = fixture.dataAccessService.findImagesByPostEntityId(post.id)
            assertEquals(2, images.size)
            assertTrue(images.all { it.status == Status.FINISHED && it.size == 64L && it.downloaded == 64L })
            assertEquals(setOf("image-0.JPG", "image-1.JPG"), images.map { it.filename }.toSet())
            images.forEach { image ->
                val file = fixture.workDir.resolve("downloads").resolve(post.folderName).resolve(image.filename)
                assertTrue(Files.exists(file), "Expected downloaded file $file")
            }

            // Wait for the coordinator's deferred error refresh timer rather than sleeping.
            awaitCondition(message = { "Coordinator did not emit a deferred error count event" }) {
                errorEvents.isNotEmpty()
            }
            fixture.downloadService.awaitPostStatusReconciliation()
            fixture.downloadService.halt()
            assertEquals(0, fixture.downloadService.getQueueState().progress.remaining)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `failed downloads mark post and image as error and refresh error count`() {
        val host = FakeHost { _, _ -> throw IllegalStateException("simulated failure") }
        val fixture = fixtureWithHost(host)
        val post = fixture.savePost(vgPostId = 2, host = 1)

        val errorEvents = CopyOnWriteArrayList<ErrorCountEvent>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.collect { event -> if (event is ErrorCountEvent) errorEvents.add(event) }
        }
        try {
            fixture.downloadService.init()
            fixture.downloadService.restartAll(listOf(post))

            val finished = awaitPost(fixture, post.id) { it.status == Status.ERROR }
            assertEquals(0, finished.done)
            val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()
            assertEquals(Status.ERROR, image.status)
            awaitQueueState(fixture) { it.progress.remaining == 0 && it.progress.running == 0 }
            awaitCondition(message = { "Expected a deferred error count event with count 1, got $errorEvents" }) {
                errorEvents.any { it.errorCount.count == 1 }
            }
            assertEquals(1, fixture.dataAccessService.countImagesInError())
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `per host limit serializes downloads and preserves queue progress`() {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val host = FakeHost { context, _ ->
            val current = active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, current) }
            try {
                Thread.sleep(30)
                writeSuccessfulImage(context)
            } finally {
                active.decrementAndGet()
            }
        }
        val fixture = fixtureWithHost(host)
        val settings = fixture.settingsService.settings
        fixture.settingsService.settings = settings.copy(
            connectionSettings = ConnectionSettings(maxConcurrentPerHost = 1, maxGlobalConcurrent = 0),
            downloadSettings = settings.downloadSettings.copy(lowercaseExtensions = true),
        )
        val post = fixture.savePost(vgPostId = 3, host = 1, imageCount = 2)

        fixture.downloadService.init()
        fixture.downloadService.restartAll(listOf(post))

        awaitPost(fixture, post.id) { it.status == Status.FINISHED && it.done == 2 }
        assertEquals(1, maxActive.get())
        val filenames = fixture.dataAccessService.findImagesByPostEntityId(post.id).map { it.filename }.toSet()
        assertEquals(setOf("image-0.jpg", "image-1.jpg"), filenames)
    }

    @Test
    fun `renaming a downloading post keeps all its images in the new folder`() {
        val secondStarted = CountDownLatch(1)
        val renamed = CountDownLatch(1)
        val host = FakeHost { context, invocation ->
            if (invocation == 2) {
                secondStarted.countDown()
                check(renamed.await(10, TimeUnit.SECONDS))
            }
            writeSuccessfulImage(context)
        }
        val fixture = fixtureWithHost(host)
        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            connectionSettings = ConnectionSettings(maxConcurrentPerHost = 1),
        )
        val post = fixture.savePost(vgPostId = 4, host = 1, imageCount = 3)

        fixture.downloadService.init()
        fixture.downloadService.restartAll(listOf(post))
        assertTrue(secondStarted.await(10, TimeUnit.SECONDS))
        val result = runBlocking {
            RenameTask(post.id, "renamed", fixture.dataAccessService, fixture.downloadService).run()
        }
        renamed.countDown()

        assertEquals(TaskStatus.SUCCESS, result.status)
        val finished = awaitPost(fixture, post.id) { it.status == Status.FINISHED && it.done == 3 }
        val downloads = fixture.workDir.resolve("downloads")
        assertEquals(
            setOf("image-0.JPG", "image-1.JPG", "image-2.JPG"),
            downloads.resolve("renamed").toFile().list().orEmpty().toSet(),
        )
        assertEquals("renamed", finished.folderName)
        assertTrue(Files.notExists(downloads.resolve(post.folderName)))
    }

    @Test
    fun `stopAll stops a running download and queued posts`() {
        val started = CountDownLatch(1)
        val host = FakeHost { context, _ ->
            started.countDown()
            while (!context.stopped) {
                Thread.sleep(5)
            }
            throw IllegalStateException("worker stopped")
        }
        val fixture = fixtureWithHost(host)
        val settings = fixture.settingsService.settings
        fixture.settingsService.settings = settings.copy(
            connectionSettings = ConnectionSettings(maxGlobalConcurrent = 1, maxConcurrentPerHost = 1),
        )
        val running = fixture.savePost(vgPostId = 4, host = 1)
        val queued = fixture.savePost(vgPostId = 5, host = 1)

        val stoppedAll = CopyOnWriteArrayList<StoppedAllEvent>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.collect { event -> if (event is StoppedAllEvent) stoppedAll.add(event) }
        }
        try {
            fixture.downloadService.init()
            fixture.downloadService.restartAll(listOf(running, queued))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            awaitQueueState(fixture) { it.progress.running == 1 && it.progress.remaining >= 1 }

            fixture.downloadService.stopAll()

            assertEquals(Status.STOPPED, fixture.dataAccessService.findPostByEntityId(running.id).status)
            assertEquals(Status.STOPPED, fixture.dataAccessService.findPostByEntityId(queued.id).status)
            assertTrue(
                fixture.dataAccessService.findImagesByPostEntityId(running.id).all { it.status == Status.STOPPED }
            )
            assertTrue(
                fixture.dataAccessService.findImagesByPostEntityId(queued.id).all { it.status == Status.STOPPED }
            )
            val state = fixture.downloadService.getQueueState()
            assertEquals(0, state.progress.running)
            assertEquals(0, state.progress.remaining)
            assertTrue(state.ranks.postEntityIds.isEmpty())
            assertEquals(1, stoppedAll.size)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `stop keeps an image that raced to completion before stopping finishes`() {
        val started = CountDownLatch(1)
        val host = FakeHost { context, _ ->
            started.countDown()
            while (!context.stopped) {
                Thread.sleep(5)
            }
            writeSuccessfulImage(context, name = "raced.jpg", size = 32)
        }
        val fixture = fixtureWithHost(host)
        val post = fixture.savePost(vgPostId = 6, host = 1)

        val stopped = CopyOnWriteArrayList<StoppedEvent>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.collect { event -> if (event is StoppedEvent) stopped.add(event) }
        }
        try {
            fixture.downloadService.init()
            fixture.downloadService.restartAll(listOf(post))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            awaitQueueState(fixture) { it.progress.running == 1 }

            fixture.downloadService.stop(listOf(post.id))

            val finished = fixture.dataAccessService.findPostByEntityId(post.id)
            assertEquals(Status.FINISHED, finished.status)
            assertEquals(1, finished.done)
            val image = fixture.dataAccessService.findImagesByPostEntityId(post.id).single()
            assertEquals(Status.FINISHED, image.status)
            assertEquals("raced.JPG", image.filename)
            assertTrue(fixture.workDir.resolve("downloads").resolve(post.folderName).resolve("raced.JPG").toFile().exists())
            assertTrue(stopped.any { post.id in it.postIds })
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `move reorders visible queue entries and ignores unknown posts`() {
        val host = FakeHost { context, _ -> writeSuccessfulImage(context) }
        val fixture = fixtureWithHost(host)
        val first = fixture.savePost(vgPostId = 11, host = 1)
        val second = fixture.savePost(vgPostId = 12, host = 1)
        val third = fixture.savePost(vgPostId = 13, host = 1)
        fixture.downloadService.restartAll(listOf(first, second, third))

        fun ranks() = fixture.downloadService.getQueueState().ranks.postEntityIds

        assertEquals(listOf(first.id, second.id, third.id), ranks())
        fixture.downloadService.move(second.id, MovePosition.UP)
        assertEquals(listOf(second.id, first.id, third.id), ranks())
        fixture.downloadService.move(second.id, MovePosition.UP)
        assertEquals(listOf(second.id, first.id, third.id), ranks())
        fixture.downloadService.move(first.id, MovePosition.DOWN)
        assertEquals(listOf(second.id, third.id, first.id), ranks())
        fixture.downloadService.move(first.id, MovePosition.DOWN)
        assertEquals(listOf(second.id, third.id, first.id), ranks())
        fixture.downloadService.move(third.id, MovePosition.TOP)
        assertEquals(listOf(third.id, second.id, first.id), ranks())
        fixture.downloadService.move(third.id, MovePosition.BOTTOM)
        assertEquals(listOf(second.id, first.id, third.id), ranks())
        fixture.downloadService.move(9999, MovePosition.TOP)
        assertEquals(listOf(second.id, first.id, third.id), ranks())
    }

    @Test
    fun `rank updates are published as posts leave the queue`() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val releaseSecond = CountDownLatch(1)
        val host = FakeHost { context, invocation ->
            when (invocation) {
                1 -> {
                    firstStarted.countDown()
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS))
                }
                2 -> {
                    secondStarted.countDown()
                    assertTrue(releaseSecond.await(5, TimeUnit.SECONDS))
                }
            }
            writeSuccessfulImage(context)
        }
        val fixture = fixtureWithHost(host)
        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            connectionSettings = ConnectionSettings(maxGlobalConcurrent = 1, maxConcurrentPerHost = 1),
        )
        val first = fixture.savePost(vgPostId = 30, host = 1)
        val second = fixture.savePost(vgPostId = 31, host = 1)
        val rankEvents = CopyOnWriteArrayList<List<Long>>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.filterIsInstance<QueueRanksEvent>().collect { rankEvents.add(it.ranks.postEntityIds) }
        }
        try {
            fixture.downloadService.init()
            fixture.downloadService.restartAll(listOf(first, second))
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
            assertEquals(
                listOf(first.id, second.id),
                fixture.downloadService.getQueueState().ranks.postEntityIds,
            )

            releaseFirst.countDown()
            assertTrue(secondStarted.await(5, TimeUnit.SECONDS))
            awaitCondition(
                message = {
                    "Expected ranks to drop the finished post, got " +
                        fixture.downloadService.getQueueState().ranks.postEntityIds
                },
            ) {
                fixture.downloadService.getQueueState().ranks.postEntityIds == listOf(second.id)
            }
            assertTrue(rankEvents.any { it == listOf(second.id) })

            releaseSecond.countDown()
            awaitQueueState(fixture) {
                it.progress.remaining == 0 && it.ranks.postEntityIds.isEmpty()
            }
            assertTrue(rankEvents.any { it.isEmpty() })
        } finally {
            releaseFirst.countDown()
            releaseSecond.countDown()
            collector.cancel()
        }
    }

    @Test
    fun `restart helpers handle completed posts, missing images and missing post rows`() {
        val host = FakeHost { context, _ -> writeSuccessfulImage(context) }
        val fixture = fixtureWithHost(host)
        val completed = fixture.savePost(vgPostId = 21, host = 1, done = 1)
        fixture.downloadService.restartAll(listOf(completed))
        assertTrue(fixture.downloadService.getQueueState().ranks.postEntityIds.isEmpty())

        val missingImages = fixture.savePost(vgPostId = 22, host = 1, imageCount = 0, total = 1)
        fixture.downloadService.init()
        fixture.downloadService.restartAll(listOf(missingImages))
        awaitPost(fixture, missingImages.id) { it.status == Status.STOPPED }
        awaitQueueState(fixture) { it.progress.remaining == 0 }

        val ghost = PostEntity(
            id = 99_999L,
            postTitle = "ghost",
            threadTitle = "thread",
            forum = "forum",
            url = "https://example.com/ghost",
            token = "token",
            vgPostId = 99,
            vgThreadId = 1,
            total = 1,
            hosts = setOf("1"),
            downloadDirectory = fixture.workDir.toString(),
            folderName = "ghost",
        )
        fixture.downloadService.restartAll(listOf(ghost))
        awaitQueueState(fixture) { it.progress.remaining == 0 && it.ranks.postEntityIds.isEmpty() }

        val queued = fixture.savePost(vgPostId = 23, host = 1)
        fixture.downloadService.halt()
        fixture.downloadService.restartAll()
        assertEquals(listOf(queued.id), fixture.downloadService.getQueueState().ranks.postEntityIds)

        assertThrows(IllegalArgumentException::class.java) {
            fixture.downloadService.stop(emptyList())
        }
        assertEquals(listOf(queued.id), fixture.downloadService.getQueueState().ranks.postEntityIds)
    }

    private class FakeHost(
        private val onDownload: (ImageDownloadRunnable.Context, Int) -> DownloadedImage,
    ) : Host("fake", listOf("example.com"), 1) {
        private val invocations = AtomicInteger(0)

        override fun resolve(context: ImageDownloadRunnable.Context): Pair<String, String> =
            error("FakeHost does not resolve HTML pages")

        override fun downloadInternal(context: ImageDownloadRunnable.Context): DownloadedImage =
            onDownload(context, invocations.incrementAndGet())
    }
}
