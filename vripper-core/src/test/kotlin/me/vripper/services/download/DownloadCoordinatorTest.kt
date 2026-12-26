package me.vripper.services.download

import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.event.QueueProgressEvent
import me.vripper.host.FakeHost
import me.vripper.host.HostRegistry
import me.vripper.model.ConnectionSettings
import me.vripper.model.DownloadSettings
import me.vripper.model.Settings
import me.vripper.model.SystemSettings
import me.vripper.services.DownloadPersistence
import me.vripper.services.DownloadSpeedService
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class DownloadCoordinatorTest {

    @TempDir
    lateinit var tempDir: Path

    private fun testSettings(): Settings = Settings(
        downloadSettings = DownloadSettings(downloadPath = tempDir.resolve("downloads").toString()),
        systemSettings = SystemSettings(tempPath = tempDir.resolve("temp").toString()),
    )

    private fun newCoordinator(
        persistence: FakePersistence,
        hostRegistry: HostRegistry? = null,
        modifySettings: (Settings) -> Settings = { it },
    ): DownloadCoordinator {
        val settingsService = SettingsService(EventBus)
        settingsService.settings = modifySettings(testSettings())
        return DownloadCoordinator(
            downloadPersistence = persistence,
            settingsService = settingsService,
            retryPolicyService = RetryPolicyService().apply { maxAttempts = 1 },
            eventBus = EventBus,
            hostRegistry = hostRegistry,
        )
    }

    private fun newPost(id: Long, total: Int = 1) = PostEntity(
        id = id,
        postTitle = "post $id",
        threadTitle = "thread",
        forum = "forum",
        url = "https://example.com/thread/$id",
        token = "token",
        vgPostId = id,
        vgThreadId = 1,
        total = total,
        hosts = setOf("1"),
        downloadDirectory = tempDir.resolve("downloads").toString(),
        folderName = "folder-$id",
        addedOn = LocalDateTime.of(2024, 1, 1, 0, 0).plusSeconds(id),
    )

    private fun newImage(postId: Long, imageId: Long) = ImageEntity(
        id = imageId,
        url = "https://example.com/$postId-$imageId.jpg",
        thumbUrl = "https://example.com/$postId-$imageId-thumb.jpg",
        host = 1,
        index = 0,
        postEntityId = postId,
    )

    private fun awaitTrue(timeoutMs: Long = 5_000, predicate: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            if (predicate()) return
            Thread.sleep(10)
        }
        error("Condition was not met within ${timeoutMs}ms")
    }

    @Test
    fun `restart reports persistence errors, stop keeps unrelated entries and stop failure propagates`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        try {
            coordinator.restartAll(emptyList())

            val first = newPost(1)
            persistence.posts[first.id] = first to listOf(newImage(first.id, 10))
            persistence.updatePostsFailure = IllegalStateException("update boom")
            val restartError = assertThrows(IllegalStateException::class.java) {
                coordinator.restartAll(listOf(first))
            }
            assertEquals("update boom", restartError.message)
            persistence.updatePostsFailure = null

            val second = newPost(2)
            persistence.posts[second.id] = second to listOf(newImage(second.id, 20))
            coordinator.restartAll(listOf(first, second))
            assertEquals(listOf(first.id, second.id), coordinator.getQueueState().ranks.postEntityIds)

            coordinator.stop(listOf(second.id))
            assertEquals(listOf(first.id), coordinator.getQueueState().ranks.postEntityIds)
            assertEquals(listOf(second.id), persistence.finishPostsCalls.flatten())

            persistence.finishPostsFailure = IllegalStateException("finish boom")
            val stopError = assertThrows(IllegalStateException::class.java) {
                coordinator.stop(listOf(first.id))
            }
            assertEquals("finish boom", stopError.message)

            coordinator.shutdown()
            coordinator.halt()
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `init rejects duplicate materialization and halt invalidates a loading entry`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val findStarted = CountDownLatch(1)
        val releaseFind = CountDownLatch(1)
        val first = newPost(1)
        persistence.posts[first.id] = first to listOf(newImage(first.id, 10))
        persistence.findHook = {
            findStarted.countDown()
            releaseFind.await(5, TimeUnit.SECONDS)
            first to emptyList()
        }
        val second = newPost(2)
        persistence.posts[second.id] = second to listOf(newImage(second.id, 20))
        try {
            coordinator.init()
            coordinator.restartAll(listOf(first))
            assertTrue(findStarted.await(5, TimeUnit.SECONDS))

            // Requesting another post while materialization is in flight must coalesce.
            coordinator.restartAll(listOf(second))
            coordinator.halt()
            releaseFind.countDown()

            assertEquals(
                setOf(first.id, second.id),
                coordinator.getQueueState().ranks.postEntityIds.toSet(),
            )
        } finally {
            releaseFind.countDown()
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `materialization failures are retried and eventually complete`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val post = newPost(3)
        val calls = AtomicInteger(0)
        persistence.findHook = {
            if (calls.incrementAndGet() == 1) {
                throw IllegalStateException("load boom")
            }
            post to emptyList()
        }
        try {
            coordinator.init()
            coordinator.restartAll(listOf(post))

            awaitTrue {
                persistence.findCalls.get() >= 1 && persistence.finishedPosts.contains(post.id)
            }
            assertTrue(coordinator.getQueueState().ranks.postEntityIds.isEmpty())
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `reconciliation waiter times out and responds to interruption while a pass is running`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val reconciliationStarted = CountDownLatch(1)
        val releaseReconciliation = CountDownLatch(1)
        persistence.updateStatusesHook = {
            reconciliationStarted.countDown()
            releaseReconciliation.await(5, TimeUnit.SECONDS)
        }
        val post = newPost(4)
        persistence.posts[post.id] = post to listOf(newImage(post.id, 40))
        try {
            coordinator.restartAll(listOf(post))
            assertTrue(reconciliationStarted.await(5, TimeUnit.SECONDS))

            coordinator.awaitPostStatusReconciliation(timeoutMs = 20)

            val waiter = Thread {
                coordinator.awaitPostStatusReconciliation(timeoutMs = 5_000)
            }
            waiter.start()
            Thread.sleep(30)
            waiter.interrupt()
            waiter.join(5_000)
            assertTrue(!waiter.isAlive)
            releaseReconciliation.countDown()
            coordinator.awaitPostStatusReconciliation(timeoutMs = 2_000)
        } finally {
            releaseReconciliation.countDown()
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `synchronous materialization failure keeps the post queued`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val post = newPost(10)
        persistence.posts[post.id] = post to listOf(newImage(post.id, 100))
        persistence.findHook = { throw IllegalStateException("synchronous find boom") }
        try {
            coordinator.restartAll(listOf(post))

            assertEquals(listOf(post.id), coordinator.getQueueState().ranks.postEntityIds)
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `background materialization finishes posts whose row disappeared`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val post = newPost(11)
        persistence.findHook = { null }
        try {
            coordinator.init()
            coordinator.restartAll(listOf(post))

            awaitTrue { persistence.finishedPosts.contains(post.id) }
            assertTrue(coordinator.getQueueState().ranks.postEntityIds.isEmpty())
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `rejected materialization executor is retried after the retry delay`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val post = newPost(12)
        persistence.posts[post.id] = post to emptyList()
        val executorField = privateField("materializerExecutor")
        try {
            coordinator.init()
            val realExecutor = executorField.get(coordinator) as ExecutorService
            executorField.set(coordinator, RejectingExecutor())
            coordinator.restartAll(listOf(post))
            executorField.set(coordinator, realExecutor)

            awaitTrue(timeoutMs = 8_000) { persistence.finishedPosts.contains(post.id) }
            assertTrue(coordinator.getQueueState().ranks.postEntityIds.isEmpty())
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `materialization continues to the next queued post and skips hosts at zero concurrency`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence) { settings ->
            settings.copy(connectionSettings = ConnectionSettings(maxConcurrentPerHost = 0))
        }
        val first = newPost(13)
        val second = newPost(14)
        persistence.posts[first.id] = first to listOf(newImage(first.id, 130))
        persistence.posts[second.id] = second to listOf(newImage(second.id, 140))
        try {
            coordinator.init()
            coordinator.restartAll(listOf(first, second))

            awaitTrue { persistence.findCalls.get() >= 2 }
            val state = coordinator.getQueueState()
            assertEquals(setOf(first.id, second.id), state.ranks.postEntityIds.toSet())
            assertEquals(2, state.progress.remaining)
            assertEquals(0, state.progress.running)
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `worker completion logs finish failures and leaves the queue clean`() {
        val persistence = FakePersistence()
        val speedService = DownloadSpeedService(EventBus)
        val coordinator = newCoordinator(
            persistence,
            hostRegistry = HostRegistry(listOf(FakeHost(downloadSpeedServiceDependency = speedService))),
            modifySettings = { settings ->
                settings.copy(connectionSettings = ConnectionSettings(maxConcurrentPerHost = 1, maxGlobalConcurrent = 1))
            },
        )
        val post = newPost(15).copy(hosts = setOf("fake"))
        val image = newImage(post.id, 150).copy(host = 16, url = "fake://cdn/150.png?kb=1")
        persistence.posts[post.id] = post to listOf(image)
        persistence.finishPostFailure = IllegalStateException("finish post boom")
        try {
            coordinator.init()
            coordinator.restartAll(listOf(post))

            awaitTrue { persistence.finishPostAttempts.get() >= 1 }
            assertTrue(coordinator.getQueueState().ranks.postEntityIds.isEmpty())
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `reconciliation includes running tasks and logs status update failures`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val post = newPost(16)
        val image = newImage(post.id, 160)
        val task = DownloadTask(image, post, testSettings(), generation = 1)
        val activeTasks = privateField("activeTasks").get(coordinator) as MutableMap<Long, DownloadTask>
        activeTasks[image.id] = task
        try {
            coordinator.reconcilePostStatusesNow()

            assertEquals(mapOf(post.id to Status.DOWNLOADING), persistence.statusUpdates.last())

            persistence.updateStatusesFailure = IllegalStateException("statuses boom")
            coordinator.reconcilePostStatusesNow()
            assertEquals(1, persistence.statusUpdates.size)
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `error count refresh timer logs persistence failures`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        persistence.countImagesInErrorFailure = IllegalStateException("count errors boom")
        try {
            privateMethod("scheduleErrorCountUpdateInternal").invoke(coordinator)
            coordinator.getQueueState()

            awaitTrue(timeoutMs = 3_000) { persistence.countImagesInErrorCalls.get() >= 1 }
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `late worker results are persisted through their fallback paths`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val post = newPost(17)
        val image = newImage(post.id, 170)
        val settings = testSettings()
        val task = DownloadTask(image, post, settings, generation = 1)
        val activeTasks = privateField("activeTasks").get(coordinator) as MutableMap<Long, DownloadTask>
        val handleWorkerFinished = privateMethod(
            "handleWorkerFinished",
            DownloadTask::class.java,
            ImageEntity::class.java,
        )
        try {
            activeTasks[image.id] = task
            handleWorkerFinished.invoke(
                coordinator,
                task,
                image.copy(status = Status.FINISHED, size = 100, downloaded = 100),
            )
            assertTrue(persistence.updatedImages.any { it.id == image.id && it.status == Status.FINISHED })

            activeTasks[image.id] = task
            handleWorkerFinished.invoke(
                coordinator,
                task,
                image.copy(status = Status.ERROR, downloaded = 5),
            )
            assertTrue(persistence.queuedImages.any { it.id == image.id && it.status == Status.ERROR })

            val other = DownloadTask(image, post, settings, generation = 2)
            handleWorkerFinished.invoke(coordinator, other, image.copy(status = Status.FINISHED))

            activeTasks[image.id] = task
            privateMethod("handleStoppedWorkerFinished", DownloadTask::class.java, ImageEntity::class.java).invoke(
                coordinator,
                task,
                image.copy(status = Status.FINISHED, size = 50, downloaded = 50),
            )
            assertEquals(2, persistence.updatedImages.count { it.id == image.id && it.status == Status.FINISHED })
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `late result for a missing image slot uses image fallback`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val post = newPost(18)
        val loadedImage = newImage(post.id, 180)
        persistence.posts[post.id] = post to listOf(loadedImage)
        val settings = testSettings()
        val lateImage = newImage(post.id, 181)
        val task = DownloadTask(lateImage, post, settings, generation = 1)
        val activeTasks = privateField("activeTasks").get(coordinator) as MutableMap<Long, DownloadTask>
        try {
            coordinator.restartAll(listOf(post))
            activeTasks[lateImage.id] = task
            privateMethod("handleWorkerFinished", DownloadTask::class.java, ImageEntity::class.java).invoke(
                coordinator,
                task,
                lateImage.copy(status = Status.FINISHED, size = 10, downloaded = 10),
            )

            assertTrue(persistence.updatedImages.any { it.id == lateImage.id && it.status == Status.FINISHED })
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `caller and shutdown interruptions restore interrupt state and stay best effort`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val releaseUpdate = CountDownLatch(1)
        val updateStarted = CountDownLatch(1)
        persistence.updatePostsHook = {
            updateStarted.countDown()
            releaseUpdate.await(5, TimeUnit.SECONDS)
        }
        val post = newPost(19)
        val restartError = AtomicReference<Throwable?>()
        val waiterError = AtomicReference<Throwable?>()
        val waiterInterrupted = AtomicBoolean(false)
        try {
            val restart = Thread {
                try {
                    coordinator.restartAll(listOf(post))
                } catch (t: Throwable) {
                    restartError.set(t)
                }
            }.also { it.start() }
            assertTrue(updateStarted.await(5, TimeUnit.SECONDS))

            val waiter = Thread {
                try {
                    coordinator.getQueueState()
                } catch (t: Throwable) {
                    waiterError.set(t)
                    waiterInterrupted.set(Thread.currentThread().isInterrupted)
                }
            }.also { it.start() }
            awaitThreadState(waiter, Thread.State.WAITING)
            waiter.interrupt()
            waiter.join(5_000)
            assertTrue(waiterError.get() is InterruptedException)
            assertTrue(waiterInterrupted.get())

            val shutdown = Thread { coordinator.shutdown() }.also { it.start() }
            awaitThreadState(shutdown, Thread.State.TIMED_WAITING)
            shutdown.interrupt()
            releaseUpdate.countDown()
            restart.join(5_000)
            shutdown.join(5_000)

            assertFalse(restart.isAlive)
            assertFalse(shutdown.isAlive)
            assertTrue(restartError.get() == null)
        } finally {
            releaseUpdate.countDown()
            runCatching { coordinator.shutdown() }
        }
    }

    @Test
    fun `pre interrupted caller fails to send commands`() {
        val coord = newCoordinator(FakePersistence())
        val error = AtomicReference<Throwable?>()
        val interrupted = AtomicBoolean(false)
        try {
            val thread = Thread {
                Thread.currentThread().interrupt()
                try {
                    coord.getQueueState()
                } catch (t: Throwable) {
                    error.set(t)
                    interrupted.set(Thread.currentThread().isInterrupted)
                }
            }.also { it.start() }
            thread.join(5_000)

            assertTrue(error.get() is IllegalStateException)
            assertTrue(interrupted.get())
        } finally {
            runCatching { coord.shutdown() }
        }
    }

    @Test
    fun `actor lifecycle handles idle wakeups timers and repeated start`() {
        val coordinator = newCoordinator(FakePersistence())
        val actorField = privateField("actorThread")
        try {
            val actor = actorField.get(coordinator) as Thread
            awaitThreadState(actor, Thread.State.WAITING)
            privateMethod("startActor").invoke(coordinator)
            actor.interrupt()
            actor.join(5_000)
            assertFalse(actor.isAlive)

            privateMethod("postInternal", kotlin.jvm.functions.Function0::class.java).invoke(
                coordinator,
                object : kotlin.jvm.functions.Function0<Unit> {
                    override fun invoke() = Unit
                },
            )
        } finally {
            runCatching { coordinator.shutdown() }
        }

        val timerCoordinator = newCoordinator(FakePersistence())
        val timerActorField = privateField("actorThread")
        try {
            val timerActor = timerActorField.get(timerCoordinator) as Thread
            awaitThreadState(timerActor, Thread.State.WAITING)
            val subscribed = CountDownLatch(1)
            val event = CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.UNDISPATCHED) {
                EventBus.events
                    .onSubscription { subscribed.countDown() }
                    .filterIsInstance<QueueProgressEvent>()
                    .first()
            }
            assertTrue(subscribed.await(5, TimeUnit.SECONDS))
            val progressReport = privateFieldOf(timerCoordinator, "progressReport")!!
            val request = progressReport.javaClass.getDeclaredMethod("request", Long::class.javaPrimitiveType).apply {
                isAccessible = true
            }
            request.invoke(progressReport, System.nanoTime() - 1_000_000_000L)
            timerCoordinator.getQueueState()
            assertEquals(0, kotlinx.coroutines.runBlocking { withTimeout(5_000) { event.await() } }.progress.running)

            val pollCoordinator = newCoordinator(FakePersistence())
            val post = newPost(20)
            try {
                pollCoordinator.restartAll(listOf(post))
                val pollActor = privateFieldOf(pollCoordinator, "actorThread") as Thread
                awaitThreadState(pollActor, Thread.State.TIMED_WAITING)
                pollActor.interrupt()
                pollActor.join(5_000)
                assertFalse(pollActor.isAlive)
            } finally {
                runCatching { pollCoordinator.shutdown() }
            }
        } finally {
            runCatching { timerCoordinator.shutdown() }
        }
        assertTrue(timerActorField.get(timerCoordinator) == null)
    }

    @Test
    fun `stop failure while detaching an unattached active task is reported`() {
        val persistence = FakePersistence()
        val coordinator = newCoordinator(persistence)
        val post = newPost(21)
        val image = newImage(post.id, 210)
        val task = DownloadTask(image, post, testSettings(), generation = 1)
        val activeTasks = privateField("activeTasks").get(coordinator) as MutableMap<Long, DownloadTask>
        activeTasks[image.id] = task
        privateField("runningTaskCount").setInt(coordinator, 1)
        try {
            val error = assertThrows(IllegalStateException::class.java) {
                coordinator.stop(listOf(post.id))
            }
            assertTrue(error.message!!.contains("no worker attached"))
        } finally {
            runCatching { coordinator.shutdown() }
        }
    }

    private fun awaitThreadState(thread: Thread, expected: Thread.State, timeoutMs: Long = 5_000) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            if (thread.state == expected) return
            Thread.sleep(5)
        }
        error("Thread did not reach $expected; state=${thread.state}")
    }

    private fun privateField(name: String) = DownloadCoordinator::class.java.getDeclaredField(name).apply {
        isAccessible = true
    }

    private fun privateFieldOf(coordinator: DownloadCoordinator, name: String): Any? =
        privateField(name).get(coordinator)

    private fun privateMethod(name: String, vararg parameterTypes: Class<*>) =
        DownloadCoordinator::class.java.getDeclaredMethod(name, *parameterTypes).apply {
            isAccessible = true
        }

    private class RejectingExecutor : AbstractExecutorService() {
        override fun execute(command: Runnable?) {
            throw RejectedExecutionException("materializer rejected")
        }

        override fun shutdown() = Unit

        override fun shutdownNow(): MutableList<Runnable> = mutableListOf()

        override fun isShutdown(): Boolean = false

        override fun isTerminated(): Boolean = false

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
    }

    private class FakePersistence : DownloadPersistence {
        val posts = linkedMapOf<Long, Pair<PostEntity, List<ImageEntity>>>()
        val finishedPosts = CopyOnWriteArrayList<Long>()
        val finishPostsCalls = CopyOnWriteArrayList<List<Long>>()
        val findCalls = AtomicInteger(0)
        val finishPostAttempts = AtomicInteger(0)
        val countImagesInErrorCalls = AtomicInteger(0)
        val pairedImages = CopyOnWriteArrayList<Pair<PostEntity, ImageEntity>>()
        val queuedImages = CopyOnWriteArrayList<ImageEntity>()
        val updatedImages = CopyOnWriteArrayList<ImageEntity>()
        val statusUpdates = CopyOnWriteArrayList<Map<Long, Status>>()

        @Volatile
        var updatePostsFailure: Throwable? = null

        @Volatile
        var finishPostsFailure: Throwable? = null

        @Volatile
        var finishPostFailure: Throwable? = null

        @Volatile
        var countImagesInErrorFailure: Throwable? = null

        @Volatile
        var updateStatusesFailure: Throwable? = null

        @Volatile
        var findHook: (() -> Pair<PostEntity, List<ImageEntity>>?)? = null

        @Volatile
        var updateStatusesHook: (() -> Unit)? = null

        @Volatile
        var updatePostsHook: (() -> Unit)? = null

        override fun flushPersistenceNow() = Unit

        override fun findAllPosts(): List<PostEntity> = posts.values.map { it.first }

        override fun findPostAndImagesNotCompleted(postEntityId: Long): Pair<PostEntity, List<ImageEntity>>? {
            findCalls.incrementAndGet()
            findHook?.let { return it() }
            return posts[postEntityId]
        }

        override fun findAllNonCompletedPostEntityIds(): List<Long> = posts.keys.toList()

        override fun updatePosts(postEntities: List<PostEntity>) {
            updatePostsFailure?.let { throw it }
            updatePostsHook?.invoke()
        }

        override fun updateImages(imageEntities: List<ImageEntity>) = Unit

        override fun updateImage(imageEntity: ImageEntity) {
            updatedImages.add(imageEntity)
        }

        override fun updatePostQueueStatuses(statuses: Map<Long, Status>) {
            updateStatusesFailure?.let { throw it }
            updateStatusesHook?.invoke()
            statusUpdates.add(statuses.toMap())
        }

        override fun queueImages(imageEntities: List<ImageEntity>) = Unit

        override fun queueImage(imageEntity: ImageEntity) {
            queuedImages.add(imageEntity)
        }

        override fun queuePostAndImage(postEntity: PostEntity, imageEntity: ImageEntity) {
            pairedImages.add(postEntity to imageEntity)
        }

        override fun notifyImageProgress(imageEntity: ImageEntity) = Unit

        override fun finishPost(id: Long, automatic: Boolean) {
            finishPostAttempts.incrementAndGet()
            finishPostFailure?.let { throw it }
            finishedPosts.add(id)
        }

        override fun finishPosts(postEntityIds: List<Long>, automatic: Boolean) {
            finishPostsFailure?.let { throw it }
            finishPostsCalls.add(postEntityIds)
        }

        override fun stopImagesByPostEntityIdAndIsNotCompleted() = Unit

        override fun stopImagesByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>) = Unit

        override fun countImagesInError(): Int {
            countImagesInErrorCalls.incrementAndGet()
            countImagesInErrorFailure?.let { throw it }
            return 0
        }
    }
}
