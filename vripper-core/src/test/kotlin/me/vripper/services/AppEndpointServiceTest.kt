package me.vripper.services

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.vripper.entities.CustomField
import me.vripper.entities.ImageEntity
import me.vripper.entities.LogEntryEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.MetadataEntity
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.Status
import me.vripper.entities.SubscriptionEntity
import me.vripper.entities.TaskEntity
import me.vripper.entities.ThreadEntity
import me.vripper.event.DownloadSpeedEvent
import me.vripper.event.ErrorCountEvent
import me.vripper.event.EventBus
import me.vripper.event.ImageEvent
import me.vripper.event.LoadingTasks
import me.vripper.event.LogCreateEvent
import me.vripper.event.MetadataUpdateEvent
import me.vripper.event.PostActionUpdateEvent
import me.vripper.event.PostChangeEvent
import me.vripper.event.PostStateChange
import me.vripper.event.QueueProgressEvent
import me.vripper.event.QueueRanksEvent
import me.vripper.event.SettingsUpdateEvent
import me.vripper.event.StoppedAllEvent
import me.vripper.event.StoppedEvent
import me.vripper.event.SubscriptionChangeEvent
import me.vripper.event.TaskChangeEvent
import me.vripper.event.ThreadChangeEvent
import me.vripper.event.ThreadNewPostsEvent
import me.vripper.model.StateChange
import me.vripper.model.StateChangeType
import me.vripper.model.StateStreamEvent
import me.vripper.event.VGUserLoginEvent
import me.vripper.event.VripperEvent
import me.vripper.model.DownloadRequest
import me.vripper.model.DownloadSpeed
import me.vripper.model.ErrorCount
import me.vripper.model.QueueProgress
import me.vripper.model.QueueRanks
import me.vripper.model.QueueState
import me.vripper.model.Settings
import me.vripper.model.ViperSettings
import me.vripper.model.ThreadIdentifier
import me.vripper.model.ThreadPostId
import me.vripper.services.download.MovePosition
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskStatus
import me.vripper.utilities.ApplicationProperties
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.Timestamp
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList

class AppEndpointServiceTest {

    private lateinit var server: HttpServer
    private lateinit var app: WiredAppFixture
    private val feedQueries = CopyOnWriteArrayList<String>()

    @BeforeEach
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        startFeed(POST_XML)
        server.start()
        app = WiredAppFixture("http://127.0.0.1:${server.address.port}/feed")
    }

    @AfterEach
    fun tearDown() {
        runCatching { app.close() }
        runCatching { server.stop(0) }
    }

    private fun startFeed(body: String) {
        runCatching { server.removeContext("/feed") }
        server.createContext("/feed") { exchange ->
            feedQueries.add(exchange.requestURI.rawQuery.orEmpty())
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    private suspend fun awaitTask(predicate: (TaskEntity) -> Boolean): TaskEntity {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            val task = app.taskService.findAll().firstOrNull(predicate)
            if (task != null && task.status != TaskStatus.WAITING && task.status != TaskStatus.RUNNING) {
                return task
            }
            delay(20)
        }
        error("Task did not finish; tasks=${app.taskService.findAll()}")
    }

    private suspend fun <T> expectEvent(flow: kotlinx.coroutines.flow.Flow<T>, event: VripperEvent): T {
        val deferred = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).async(
            start = CoroutineStart.UNDISPATCHED
        ) {
            withTimeout(2_000) { flow.first() }
        }
        EventBus.publishEvent(event)
        return deferred.await()
    }

    @Test
    fun `post query methods map metadata and actions`() = runBlocking {
        val post = app.base.savePost(
            vgPostId = 5,
            vgThreadId = 9,
            status = Status.FINISHED,
            imageCount = 2,
        )
        val metadata = app.base.saveMetadata(
            post.id,
            resolvedNames = listOf("Resolved"),
            customFields = listOf(CustomField("field", "value")),
        )
        val action = PostActionEntity(
            postIdRef = post.id,
            type = PostActionType.TRIGGER,
            state = me.vripper.entities.ActionState.READY,
            lastError = "warn",
            missingFields = listOf("name"),
        )
        val savedAction = app.data.savePostAction(action)

        val loaded = app.endpoint.findPost(post.id)
        assertEquals(post.id, loaded.id)
        assertEquals(5, loaded.postId)
        assertEquals(9, loaded.threadId)
        assertEquals(listOf("Resolved"), loaded.resolvedNames)
        assertEquals(metadata.data.customFields, loaded.customFields)
        assertEquals(savedAction.state, loaded.actionState)
        assertEquals("warn", loaded.actionError)
        assertEquals(listOf("name"), loaded.missingFields)
        assertEquals("Author", loaded.author)
        assertEquals(7, loaded.userId)

        val all = app.endpoint.getPostState()
        assertEquals(listOf(post.id), all.posts.map { it.id })

        val images = app.endpoint.findImagesByPostEntityId(post.id)
        assertEquals(2, images.size)
        assertEquals(listOf("https://example.com/thumb-0.jpg", "https://example.com/thumb-1.jpg"),
            app.endpoint.findPreviewsByPostEntityId(post.id))
        assertTrue(app.endpoint.findPostAction(post.id) != null)
        assertEquals(1, app.endpoint.findAllPostActions().size)
        assertNull(app.endpoint.findPostAction(999))
    }

    @Test
    fun `post action commands delegate to the service`() = runBlocking {
        val post = app.base.savePost(vgPostId = 6, status = Status.FINISHED)
        app.endpoint.updateCustomFields(post.id, listOf(CustomField("cf", "value")))
        app.endpoint.skipPostAction(post.id)
        app.endpoint.retryPostAction(post.id)
        app.endpoint.runPostAction(post.id)
        assertTrue(app.endpoint.findAllPostActions().none { it.postIdRef == post.id && it.state == me.vripper.entities.ActionState.SKIPPED })
    }

    @Test
    fun `post change flow emits revisioned upserts and tombstones`() = runBlocking {
        val post = app.base.savePost(vgPostId = 8)
        val upsertEvent = PostChangeEvent(
            listOf(PostStateChange(revision = 3, postEntityId = post.id, postEntity = post.copy(revision = 3)))
        )
        val upsert = expectEvent(app.endpoint.onPostChanges(), upsertEvent)
        assertEquals(3, upsert.revision)
        assertEquals(post.id, upsert.postEntityId)
        assertFalse(upsert.deleted)
        assertEquals(post.id, upsert.post!!.id)
        assertEquals(3, upsert.post!!.revision)
        assertTrue(upsert.post!!.resolvedNames.isEmpty())
        assertEquals(me.vripper.entities.ActionState.NONE, upsert.post!!.actionState)

        val deleteEvent = PostChangeEvent(
            listOf(
                PostStateChange(revision = 4, postEntityId = 11L, deleted = true),
                PostStateChange(revision = 4, postEntityId = 12L, deleted = true),
            )
        )
        val deleted = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).async(
            start = CoroutineStart.UNDISPATCHED
        ) { withTimeout(2_000) { app.endpoint.onPostChanges().take(2).toList() } }
        EventBus.publishEvent(deleteEvent)
        assertEquals(listOf(11L, 12L), deleted.await().map { it.postEntityId })
        assertTrue(deleted.await().all { it.deleted && it.post == null })
    }

    @Test
    fun `live post changes and snapshots share durable revisions`() = runBlocking {
        val upsertDeferred = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).async(
            start = CoroutineStart.UNDISPATCHED
        ) { withTimeout(2_000) { app.endpoint.onPostChanges().first() } }
        val saved = app.data.saveAndNotify(
            PostEntity(
                postTitle = "Live post",
                threadTitle = "Thread",
                forum = "Forum",
                url = "https://example.com/live",
                token = "token",
                vgPostId = 99,
                vgThreadId = 100,
                total = 1,
                hosts = setOf("1"),
                downloadDirectory = app.base.workDir.toString(),
                folderName = "live",
                status = Status.PENDING,
            ),
            listOf(ImageEntity(url = "https://cdn.example/live.jpg", thumbUrl = "t", host = 1, index = 0)),
        )
        val upsert = upsertDeferred.await()
        assertEquals(saved.revision, upsert.revision)
        assertEquals(saved.id, upsert.postEntityId)
        assertFalse(upsert.deleted)
        assertEquals(saved.id, upsert.post!!.id)
        assertEquals(Status.PENDING, upsert.post!!.status)
        assertEquals(upsert.revision, upsert.post!!.revision)
        val stateAfterCreate = app.endpoint.getPostState()
        assertTrue(stateAfterCreate.revision >= saved.revision)
        assertEquals(listOf(saved.id), stateAfterCreate.posts.map { it.id })

        val tombstoneDeferred = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).async(
            start = CoroutineStart.UNDISPATCHED
        ) { withTimeout(2_000) { app.endpoint.onPostChanges().filter { it.deleted }.first() } }
        app.endpoint.remove(listOf(saved.id))
        val tombstone = tombstoneDeferred.await()
        assertTrue(tombstone.revision > upsert.revision)
        assertEquals(saved.id, tombstone.postEntityId)
        assertTrue(tombstone.deleted)
        assertNull(tombstone.post)
        val stateAfterDelete = app.endpoint.getPostState()
        assertEquals(tombstone.revision, stateAfterDelete.revision)
        assertTrue(stateAfterDelete.posts.isEmpty())
    }

    @Test
    fun `post state snapshot carries watermark and metadata`() = runBlocking {
        val post = app.base.savePost(vgPostId = 9)
        app.base.saveMetadata(post.id, resolvedNames = listOf("Name"))
        val state = app.endpoint.getPostState()
        assertEquals(post.id, state.posts.single().id)
        assertEquals(listOf("Name"), state.posts.single().resolvedNames)
        assertEquals(0L, state.revision)
    }

    @Test
    fun `metadata flow emits expected values`() = runBlocking {
        val metadata = MetadataEntity(5, MetadataEntity.Data(listOf("a")))
        assertEquals(metadata, expectEvent(app.endpoint.onUpdateMetadata(), MetadataUpdateEvent(metadata)))
    }

    @Test
    fun `image and stopped flows filter and merge events`() = runBlocking {
        val postA = app.base.savePost(vgPostId = 21)
        val postB = app.base.savePost(vgPostId = 22)
        val imagesA = app.base.saveImages(postA.id, 1)
        val imagesB = app.base.saveImages(postB.id, 1)

        val filtered = expectEvent(
            app.endpoint.onUpdateImagesByPostEntityId(postA.id),
            ImageEvent(imagesB + imagesA),
        )
        assertEquals(imagesA.single().id, filtered.id)

        val allDeferred = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).async(
            start = CoroutineStart.UNDISPATCHED
        ) { withTimeout(2_000) { app.endpoint.onUpdateImages().take(2).toList() } }
        EventBus.publishEvent(ImageEvent(imagesA))
        EventBus.publishEvent(ImageEvent(imagesB))
        assertEquals(listOf(imagesA.single().id, imagesB.single().id), allDeferred.await().map { it.id })

        val stoppedDeferred = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).async(
            start = CoroutineStart.UNDISPATCHED
        ) { withTimeout(2_000) { app.endpoint.onStopped().take(3).toList() } }
        EventBus.publishEvent(StoppedEvent(listOf(4L, 5L)))
        EventBus.publishEvent(StoppedAllEvent())
        assertEquals(listOf(4L, 5L, -1L), stoppedDeferred.await())

        val action = PostActionEntity(postIdRef = postA.id)
        assertEquals(action, expectEvent(app.endpoint.onUpdatePostActions(), PostActionUpdateEvent(action)))

        val log = LogEntryEntity(1, "now", "main", "logger", "INFO", "msg", "")
        assertEquals(log, expectEvent(app.endpoint.onNewLog(), LogCreateEvent(log)))
    }

    @Test
    fun `thread and subscription change streams emit snapshots and ordered changes`() = runBlocking {
        val thread = ThreadEntity(title = "T", link = "https://vipergirls.to/threads/1", threadId = 1)
        val upsert = StateChange(1, thread.threadId, StateChangeType.UPSERT, thread)
        assertEquals(
            StateStreamEvent.Change(upsert),
            expectEvent(app.endpoint.onThreadChanges().drop(1), ThreadChangeEvent(upsert)),
        )
        val delete = StateChange<ThreadEntity>(1, 1, StateChangeType.DELETED)
        assertEquals(
            StateStreamEvent.Change(delete),
            expectEvent(app.endpoint.onThreadChanges().drop(1), ThreadChangeEvent(delete)),
        )
        val clear = StateChange<ThreadEntity>(1, 0, StateChangeType.CLEARED)
        assertEquals(
            StateStreamEvent.Change(clear),
            expectEvent(app.endpoint.onThreadChanges().drop(1), ThreadChangeEvent(clear)),
        )

        val newPosts = ThreadNewPostsEvent(1, "T", "link", 2, true)
        assertEquals(newPosts, expectEvent(app.endpoint.onThreadNewPosts(), newPosts))

        val sub = SubscriptionEntity(title = "S", link = "link", threadId = 2)
        val subUpsert = StateChange(1, sub.threadId, StateChangeType.UPSERT, sub)
        assertEquals(
            StateStreamEvent.Change(subUpsert),
            expectEvent(app.endpoint.onSubscriptionChanges().drop(1), SubscriptionChangeEvent(subUpsert)),
        )
        val subDelete = StateChange<SubscriptionEntity>(1, 2, StateChangeType.DELETED)
        assertEquals(
            StateStreamEvent.Change(subDelete),
            expectEvent(app.endpoint.onSubscriptionChanges().drop(1), SubscriptionChangeEvent(subDelete)),
        )
        val subClear = StateChange<SubscriptionEntity>(1, 0, StateChangeType.CLEARED)
        assertEquals(
            StateStreamEvent.Change(subClear),
            expectEvent(app.endpoint.onSubscriptionChanges().drop(1), SubscriptionChangeEvent(subClear)),
        )
    }

    @Test
    fun `download settings and task flows emit expected values`() = runBlocking {
        val speed = DownloadSpeed(123)
        assertEquals(speed, expectEvent(app.endpoint.onDownloadSpeed(), DownloadSpeedEvent(speed)))

        val user = expectEvent(app.endpoint.onVGUserUpdate(), VGUserLoginEvent("alice"))
        assertEquals("alice", user)

        val progress = QueueProgress(1, 2)
        assertEquals(progress, expectEvent(app.endpoint.onQueueProgress(), QueueProgressEvent(progress)))
        val ranks = QueueRanks(listOf(4L, 5L))
        assertEquals(ranks, expectEvent(app.endpoint.onQueueRanks(), QueueRanksEvent(ranks)))

        val error = ErrorCount(3)
        assertEquals(error, expectEvent(app.endpoint.onErrorCountUpdate(), ErrorCountEvent(error)))

        val task = TaskEntity(name = "Task", taskCategory = TaskCategory.SCAN, description = "desc")
        val taskUpsert = StateChange(1, task.id, StateChangeType.UPSERT, task)
        assertEquals(
            StateStreamEvent.Change(taskUpsert),
            expectEvent(app.endpoint.onTaskChanges().drop(1), TaskChangeEvent(taskUpsert)),
        )
        val taskDelete = StateChange<TaskEntity>(1, 9, StateChangeType.DELETED)
        assertEquals(
            StateStreamEvent.Change(taskDelete),
            expectEvent(app.endpoint.onTaskChanges().drop(1), TaskChangeEvent(taskDelete)),
        )
        val taskClear = StateChange<TaskEntity>(1, 0, StateChangeType.CLEARED)
        assertEquals(
            StateStreamEvent.Change(taskClear),
            expectEvent(app.endpoint.onTaskChanges().drop(1), TaskChangeEvent(taskClear)),
        )

        val settings = Settings(viperSettings = ViperSettings(requestLimit = 100))
        assertEquals(settings, expectEvent(app.endpoint.onUpdateSettings(), SettingsUpdateEvent(settings)))
    }

    @Test
    fun `settings and metadata queries work`() = runBlocking {
        val settings = Settings()
        app.settingsService.settings = settings
        assertEquals(settings, app.endpoint.getSettings())
        assertEquals(app.vgAuthService.loggedUser, app.endpoint.loggedInUser())
        assertEquals(ApplicationProperties.VERSION, app.endpoint.getVersion())
        app.addProxy("https://custom.proxy")
        assertTrue(app.endpoint.getProxies().contains("https://custom.proxy"))
        assertEquals("", app.endpoint.connectionState())

        val info = app.endpoint.getServerInfo()
        assertEquals(ApplicationProperties.VERSION.trim(), info.version)
        assertEquals(settings.downloadSettings.downloadPath, info.downloadPath)
        assertEquals(settings.systemSettings.tempPath, info.tempPath)
        assertTrue(info.processors > 0)
        assertTrue(info.heapMax > 0)
        assertTrue(info.javaVersion.isNotBlank())
        assertTrue(info.operatingSystem.isNotBlank())
    }

    @Test
    fun `saveSettings validates settings before writing`() = runBlocking {
        val invalid = Settings(
            downloadSettings = me.vripper.model.DownloadSettings(downloadPath = "/definitely/missing/path")
        )
        assertThrows(me.vripper.exception.ValidationException::class.java) {
            runBlocking { app.endpoint.saveSettings(invalid) }
        }
        Unit
    }

    @Test
    fun `saveSettings persists valid settings and initLogger is idempotent`() = runBlocking {
        val downloadPath = Files.createDirectories(app.base.workDir.resolve("saved-downloads"))
        val valid = Settings(
            downloadSettings = me.vripper.model.DownloadSettings(downloadPath = downloadPath.toString()),
            viperSettings = ViperSettings(requestLimit = 5),
        )

        app.endpoint.saveSettings(valid)
        app.endpoint.initLogger()
        app.endpoint.initLogger()

        assertEquals(downloadPath.toString(), app.settingsService.settings.downloadSettings.downloadPath)
        assertEquals(5, app.settingsService.settings.viperSettings.requestLimit)
    }

    @Test
    fun `thread subscription and queue command methods mutate storage`() = runBlocking {
        app.base.saveThread(threadId = 1, title = "One")
        app.base.saveThread(threadId = 2, title = "Two")
        app.base.saveSubscription(threadId = 10, title = "Sub")
        app.base.saveSubscription(threadId = 11, title = "Sub2")

        assertEquals(listOf(1L, 2L), app.endpoint.getThreadState().items.map { it.threadId }.sorted())
        assertEquals(listOf(10L, 11L), app.endpoint.getSubscriptionState().items.map { it.threadId }.sorted())

        app.endpoint.threadRemove(listOf(1))
        assertEquals(listOf(2L), app.endpoint.getThreadState().items.map { it.threadId })

        app.endpoint.threadClear()
        assertTrue(app.endpoint.getThreadState().items.isEmpty())

        app.endpoint.subscriptionRemove(listOf(10))
        assertEquals(listOf(11L), app.endpoint.getSubscriptionState().items.map { it.threadId })

        app.endpoint.subscriptionClear()
        assertTrue(app.endpoint.getSubscriptionState().items.isEmpty())
    }

    @Test
    fun `scan links task is submitted and handles blank input`() = runBlocking {
        app.endpoint.scanLinks("   ", me.vripper.services.IPostCommandEndpoint.ScanOrigin.PASTED)

        val task = awaitTask { it.taskCategory == TaskCategory.SCAN }
        assertEquals(TaskStatus.WARNING, task.status)
        assertEquals("No links to scan", task.result)
    }

    @Test
    fun `download submits queue task using thread and subscription site proxies`() = runBlocking {
        app.data.save(
            ThreadEntity(title = "T", link = "https://vipergirls.to/threads/50", threadId = 50)
        )
        app.data.saveSubscription(
            SubscriptionEntity(title = "S", link = "https://vipergirls.to/threads/51", threadId = 51)
        )

        app.endpoint.download(listOf(ThreadPostId(50, 500), ThreadPostId(51, 510), ThreadPostId(52, 520)))

        val task = awaitTask { it.taskCategory == TaskCategory.QUEUE }
        assertEquals(3, task.relatedPosts.size)
        assertTrue(task.relatedPosts.all { it.url.startsWith("https://vipergirls.to/threads/") })
    }

    @Test
    fun `default endpoint arguments and selected restart cover public interface`() = runBlocking {
        val endpoint: IPostCommandEndpoint = app.endpoint
        endpoint.scanLinks("   ")
        endpoint.restartAll()
        endpoint.remove(emptyList())
        endpoint.stopAll()
        assertTrue(endpoint.clearCompleted().isEmpty())

        val completed = app.base.savePost(vgPostId = 70, status = Status.FINISHED, done = 1)
        endpoint.restartAll(listOf(completed.id))
        assertEquals(Status.FINISHED, app.data.findPostByEntityId(completed.id).status)

        MetadataService(app.taskFactory).fetchMetadata(completed)
    }

    @Test
    fun `restart stop remove and clear completed handle empty and selected posts`() = runBlocking {
        app.endpoint.restartAll(emptyList())
        app.endpoint.restartAll(listOf(999L))
        val post = app.base.savePost(vgPostId = 30, status = Status.FINISHED)
        app.endpoint.stopAll(emptyList())
        app.endpoint.stopAll(listOf(post.id))
        app.endpoint.remove(listOf(post.id), deleteImages = true)
        assertTrue(app.endpoint.getPostState().posts.isEmpty())

        val post2 = app.base.savePost(vgPostId = 31, status = Status.FINISHED, done = 1)
        val removed = app.endpoint.clearCompleted(deleteImages = false)
        assertTrue(removed.contains(post2.id))
        assertTrue(app.endpoint.getPostState().posts.isEmpty())
    }

    @Test
    fun `rename and renameToFirst schedule rename task`() = runBlocking {
        val post = app.base.savePost(vgPostId = 40, folderName = "old-folder")
        app.base.saveMetadata(post.id, resolvedNames = listOf("New: Name?"))

        app.endpoint.renameToFirst(listOf(post.id))
        val task = awaitTask { it.taskCategory == TaskCategory.RENAME }
        assertEquals(TaskStatus.SUCCESS, task.status)
        val updated = app.data.findPostByEntityId(post.id)
        assertFalse(updated.folderName == "old-folder")
        assertFalse(updated.folderName.contains(":"))
        assertFalse(updated.folderName.contains("?"))
    }

    @Test
    fun `renameToFirst ignores posts without resolved names`() = runBlocking {
        val post = app.base.savePost(vgPostId = 41, folderName = "keep")
        app.endpoint.renameToFirst(listOf(post.id, 999L))
        assertEquals("keep", app.data.findPostByEntityId(post.id).folderName)
        assertTrue(app.taskService.findAll().none { it.taskCategory == TaskCategory.RENAME })
    }

    @Test
    fun `grab parses thread results from local feed`() = runBlocking {
        val result = app.endpoint.grab(100)
        assertEquals(1, result.size)
        assertEquals(55L, result.single().postId)
        assertEquals(100L, result.single().threadId)
        assertEquals("Post 55", result.single().title)
        assertEquals("imgbox (1)", result.single().hosts)
        assertEquals(listOf("https://thumbs.example/a.jpg"), result.single().previews)
        assertTrue(feedQueries.single().contains("threadid=100") || feedQueries.single().contains("limit="))
    }

    @Test
    fun `grab uses an existing thread and skips subscription lookup`() = runBlocking {
        app.base.saveThread(
            threadId = 100,
            title = "Existing",
            link = "https://vipergirls.to/threads/100",
        )
        app.base.saveSubscription(
            threadId = 100,
            title = "Existing sub",
            link = "https://other.example/threads/100",
        )

        val result = app.endpoint.grab(100)

        assertEquals(1, result.size)
        assertEquals(55L, result.single().postId)
        assertTrue(feedQueries.single().contains("threadid=100") || feedQueries.single().contains("limit="))
    }

    @Test
    fun `grab surfaces parser errors and empty results`() = runBlocking {
        startFeed(EMPTY_THREAD_XML)
        val error = assertThrows(me.vripper.exception.PostParseException::class.java) {
            runBlocking { app.endpoint.grab(77) }
        }
        assertTrue(error.message!!.contains("77"))
    }

    @Test
    fun `grab throws when result has error element`() = runBlocking {
        startFeed(ERROR_XML)
        val error = assertThrows(me.vripper.exception.PostParseException::class.java) {
            runBlocking { app.endpoint.grab(88) }
        }
        assertTrue(error.message!!.contains("rate limited"))
    }

    @Test
    fun `downloadImage reports missing and empty files and streams chunks`() = runBlocking {
        val missingError = assertThrows(NoSuchElementException::class.java) {
            runBlocking { app.endpoint.downloadImage(DownloadRequest(999)).toList() }
        }
        assertTrue(missingError.message!!.contains("999"))

        val post = app.base.savePost(vgPostId = 50, folderName = "folder")
        val images = app.base.saveImages(post.id, 3)
        val folder = app.base.workDir.resolve("downloads").resolve("folder")
        Files.createDirectories(folder)
        val missingImage = images[0]
        val emptyImage = images[1]
        val largeImage = images[2]
        val emptyPath = folder.resolve(emptyImage.filename)
        Files.write(emptyPath, ByteArray(0))
        val largePath = folder.resolve(largeImage.filename)
        val largeData = ByteArray(256 * 1024 + 10) { (it % 251).toByte() }
        Files.write(largePath, largeData)

        val missingChunk = app.endpoint.downloadImage(DownloadRequest(missingImage.id)).toList().single()
        assertTrue(missingChunk.missing)
        assertTrue(missingChunk.isLast)
        assertEquals(0L, missingChunk.offset)
        assertTrue(missingChunk.data.isEmpty())

        val emptyChunk = app.endpoint.downloadImage(DownloadRequest(emptyImage.id)).toList().single()
        assertFalse(emptyChunk.missing)
        assertTrue(emptyChunk.isLast)
        assertTrue(emptyChunk.data.isEmpty())

        val chunks = app.endpoint.downloadImage(DownloadRequest(largeImage.id)).toList()
        assertEquals(2, chunks.size)
        assertFalse(chunks[0].isLast)
        assertEquals(0L, chunks[0].offset)
        assertEquals(256 * 1024, chunks[0].data.size)
        assertTrue(chunks[1].isLast)
        assertEquals((256 * 1024).toLong(), chunks[1].offset)
        assertEquals(10, chunks[1].data.size)
        assertTrue(chunks.flatMap { it.data.toList() } == largeData.toList())
    }

    @Test
    fun `downloadImage treats blank filename as missing`() = runBlocking {
        val post = app.base.savePost(vgPostId = 51, folderName = "blank")
        val image = app.base.saveImages(post.id, 1, filename = { "" }).single()
        val chunk = app.endpoint.downloadImage(DownloadRequest(image.id)).toList().single()
        assertTrue(chunk.missing)
        assertTrue(chunk.isLast)
    }

    @Test
    fun `move delegates to download service`() = runBlocking {
        val post = app.base.savePost(vgPostId = 60, status = Status.FINISHED)
        app.endpoint.move(post.id, MovePosition.TOP)
    }

    @Test
    fun `tasks endpoint queries and dismisses tasks`() = runBlocking {
        app.endpoint.scanLinks("", me.vripper.services.IPostCommandEndpoint.ScanOrigin.GENERIC)
        val task = awaitTask { it.taskCategory == TaskCategory.SCAN }
        assertEquals(listOf(task.id), app.endpoint.getTaskState().items.map { it.id })
        assertTrue(app.endpoint.findTasksByPostEntityId(999).isEmpty())

        app.endpoint.dismissTask(task.id)
        assertTrue(app.endpoint.getTaskState().items.isEmpty())

        app.endpoint.clearTasks()
        assertTrue(app.endpoint.getTaskState().items.isEmpty())
    }

    @Test
    fun `queue state is exposed from download service`() = runBlocking {
        val state = app.endpoint.getQueueState()
        assertEquals(0, state.progress.running)
        assertEquals(0, state.progress.remaining)
        assertTrue(state.ranks.postEntityIds.isEmpty())
    }

    @Test
    fun `refreshSubscriptions and subscriptions endpoints submit and store task results`() = runBlocking {
        startFeed(SUBSCRIPTIONS_XML)
        app.endpoint.refreshSubscriptions()
        val task = awaitTask { it.taskCategory == TaskCategory.THREAD && it.name == "Refreshing subscriptions" }
        assertEquals(TaskStatus.SUCCESS, task.status)
        assertEquals(listOf(7L, 8L), app.endpoint.getSubscriptionState().items.map { it.threadId }.sorted())
    }

    @Test
    fun `dbMigration reports when old database is absent`() = runBlocking {
        cleanupLegacyH2()
        val result = app.endpoint.dbMigration()
        assertEquals("Old database not found, nothing to do", result)
    }

    @Test
    fun `dbMigration imports legacy posts images metadata and threads idempotently`() = runBlocking {
        cleanupLegacyH2()
        try {
            createLegacyH2()
            val first = app.endpoint.dbMigration()
            assertEquals("Successfully imported 1 posts and 1 threads", first)

            val imported = app.endpoint.getPostState().posts.single()
            assertEquals(1001L, imported.postId)
            assertEquals(501L, imported.threadId)
            assertEquals("Legacy Post", imported.postTitle)
            assertEquals("Legacy Thread", imported.threadTitle)
            assertEquals("Forum", imported.forum)
            assertEquals("https://vipergirls.to/threads/501?p=1001", imported.url)
            assertEquals("token", imported.token)
            assertEquals(setOf("imgbox", "pixhost"), imported.hosts)
            assertEquals("legacy-dir", imported.downloadDirectory)
            assertEquals("legacy-folder", imported.folderName)
            assertEquals(Status.STOPPED, imported.status)
            assertEquals(2, imported.done)
            assertEquals(3, imported.total)
            assertEquals(1024L, imported.size)
            assertEquals(512L, imported.downloaded)

            val image = app.endpoint.findImagesByPostEntityId(imported.id).single()
            assertEquals("https://cdn.example/legacy.jpg", image.url)
            assertEquals("https://cdn.example/legacy-thumb.jpg", image.thumbUrl)
            assertEquals(2.toByte(), image.host)
            assertEquals(0, image.index)
            assertEquals(Status.FINISHED, image.status)
            assertEquals(1024L, image.size)
            assertEquals(1024L, image.downloaded)
            assertEquals("legacy.jpg", image.filename)

            val metadata = app.data.findMetadataByPostEntityId(imported.id).orElseThrow()
            assertEquals(listOf("Legacy Name"), metadata.data.resolvedNames)
            assertEquals(listOf(CustomField("cf", "v")), metadata.data.customFields)

            val thread = app.endpoint.getThreadState().items.single()
            assertEquals(501L, thread.threadId)
            assertEquals("Legacy Thread", thread.title)
            assertEquals("https://vipergirls.to/threads/501", thread.link)
            assertEquals(7, thread.total)

            assertEquals("Nothing to do, everything was imported", app.endpoint.dbMigration())
            assertEquals(1, app.endpoint.getPostState().posts.size)
            assertEquals(1, app.endpoint.getThreadState().items.size)
        } finally {
            cleanupLegacyH2()
        }
    }

    private fun legacyH2Url(ifExists: Boolean): String {
        val suffix = if (ifExists) ";IFEXISTS=TRUE" else ""
        return "jdbc:h2:file:${ApplicationProperties.VRIPPER_DIR}/vripper;DB_CLOSE_DELAY=-1$suffix"
    }

    private fun cleanupLegacyH2() {
        runCatching {
            DriverManager.getConnection(legacyH2Url(ifExists = false)).use { connection ->
                connection.createStatement().use { it.execute("DROP ALL OBJECTS") }
                connection.createStatement().use { it.execute("SHUTDOWN") }
            }
        }
        listOf("vripper.mv.db", "vripper.trace.db", "vripper.lock.db").forEach { name ->
            runCatching { Files.deleteIfExists(ApplicationProperties.VRIPPER_DIR.resolve(name)) }
        }
    }

    private fun createLegacyH2() {
        DriverManager.getConnection(legacyH2Url(ifExists = false)).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE post (
                        DONE INT, HOSTS VARCHAR, OUTPUT_PATH VARCHAR, POST_ID BIGINT, STATUS VARCHAR,
                        THREAD_ID BIGINT, POST_TITLE VARCHAR, THREAD_TITLE VARCHAR, FORUM VARCHAR,
                        TOTAL INT, SIZE BIGINT, DOWNLOADED BIGINT, URL VARCHAR, TOKEN VARCHAR,
                        ADDED_AT TIMESTAMP, FOLDER_NAME VARCHAR
                    )
                    """.trimIndent()
                )
                statement.execute(
                    """
                    CREATE TABLE image (
                        POST_ID BIGINT, DOWNLOADED BIGINT, HOST TINYINT, "INDEX" INT, STATUS VARCHAR,
                        SIZE BIGINT, URL VARCHAR, THUMB_URL VARCHAR, FILENAME VARCHAR
                    )
                    """.trimIndent()
                )
                statement.execute("CREATE TABLE metadata (POST_ID BIGINT, DATA CLOB)")
                statement.execute("CREATE TABLE thread (TOTAL INT, URL VARCHAR, THREAD_ID BIGINT, TITLE VARCHAR)")
            }
            connection.prepareStatement(
                """
                INSERT INTO post (DONE, HOSTS, OUTPUT_PATH, POST_ID, STATUS, THREAD_ID, POST_TITLE,
                    THREAD_TITLE, FORUM, TOTAL, SIZE, DOWNLOADED, URL, TOKEN, ADDED_AT, FOLDER_NAME)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            ).use { statement ->
                statement.setInt(1, 2)
                statement.setString(2, "imgbox;pixhost;")
                statement.setString(3, "legacy-dir")
                statement.setLong(4, 1001L)
                statement.setString(5, "STOPPED")
                statement.setLong(6, 501L)
                statement.setString(7, "Legacy Post")
                statement.setString(8, "Legacy Thread")
                statement.setString(9, "Forum")
                statement.setInt(10, 3)
                statement.setLong(11, 1024L)
                statement.setLong(12, 512L)
                statement.setString(13, "https://vipergirls.to/threads/501?p=1001")
                statement.setString(14, "token")
                statement.setTimestamp(15, Timestamp.valueOf(LocalDateTime.of(2024, 1, 2, 3, 4, 5)))
                statement.setString(16, "legacy-folder")
                statement.executeUpdate()
            }
            connection.prepareStatement(
                """
                INSERT INTO image (POST_ID, DOWNLOADED, HOST, "INDEX", STATUS, SIZE, URL, THUMB_URL, FILENAME)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            ).use { statement ->
                statement.setLong(1, 1001L)
                statement.setLong(2, 1024L)
                statement.setByte(3, 2)
                statement.setInt(4, 0)
                statement.setString(5, "FINISHED")
                statement.setLong(6, 1024L)
                statement.setString(7, "https://cdn.example/legacy.jpg")
                statement.setString(8, "https://cdn.example/legacy-thumb.jpg")
                statement.setString(9, "legacy.jpg")
                statement.executeUpdate()
            }
            connection.prepareStatement("INSERT INTO metadata (POST_ID, DATA) VALUES (?, ?)").use { statement ->
                statement.setLong(1, 1001L)
                statement.setString(
                    2,
                    """{"resolvedNames":["Legacy Name"],"customFields":[{"name":"cf","value":"v"}]}"""
                )
                statement.executeUpdate()
            }
            connection.prepareStatement(
                "INSERT INTO thread (TOTAL, URL, THREAD_ID, TITLE) VALUES (?, ?, ?, ?)"
            ).use { statement ->
                statement.setInt(1, 7)
                statement.setString(2, "https://vipergirls.to/threads/501")
                statement.setLong(3, 501L)
                statement.setString(4, "Legacy Thread")
                statement.executeUpdate()
            }
        }
    }

    private companion object {
        private val POST_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <user hash="token" />
                <forum title="Forum" id="5" />
                <thread id="100" title="Thread" starter="Starter" starterid="3" created="now" lastpostid="999" replycount="1" />
                <post id="55" number="1" title="Post 55" author="Author" userid="4" date="today" edited="yesterday">
                    <image type="linked" thumb_url="https://thumbs.example/a.jpg" main_url="https://imgbox.com/a" host="imgbox.com" duplicate="0" />
                </post>
                <api version="2" features="" />
            </images>
        """.trimIndent()

        private val EMPTY_THREAD_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <thread id="77" title="Empty" />
                <api version="2" features="" />
            </images>
        """.trimIndent()

        private val ERROR_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <error type="auth" details="rate limited" />
            </images>
        """.trimIndent()

        private val SUBSCRIPTIONS_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <subscriptions count="2">
                    <thread id="7" title="One" lastpostid="70" replycount="5" forum="Forum" forumid="5" />
                    <thread id="8" title="Two" lastpostid="80" replycount="1" forum="Forum" forumid="5" />
                </subscriptions>
                <api version="2" features="subscriptions" />
            </images>
        """.trimIndent()

        @JvmStatic
        @BeforeAll
        fun startKoinForRequestLimit() {
            startKoin {
                modules(module {
                    single { EventBus }
                    single {
                        SettingsService(EventBus).apply {
                            settings = settings.copy(viperSettings = settings.viperSettings.copy(requestLimit = 100))
                        }
                    }
                })
            }
        }

        @JvmStatic
        @AfterAll
        fun stopKoinForRequestLimit() {
            stopKoin()
        }
    }
}
