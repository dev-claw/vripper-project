package me.vripper.tasks

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import me.vripper.entities.ActionState
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.event.EventBus
import me.vripper.event.ThreadNewPostsEvent
import me.vripper.model.AutomationSettings
import me.vripper.model.PostIdentifier
import me.vripper.model.ThreadIdentifier
import me.vripper.model.TriggerAction
import me.vripper.services.IPostCommandEndpoint
import me.vripper.services.SettingsService
import me.vripper.services.WiredAppFixture
import me.vripper.utilities.PathUtils
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class VgTasksTest {

    private lateinit var server: HttpServer
    private lateinit var app: WiredAppFixture
    private var feedResponder: (String) -> String = { ERROR_XML }
    private var pageResponder: (String) -> Pair<Int, String> = { 404 to "" }
    private val feedQueries = CopyOnWriteArrayList<String>()

    @BeforeEach
    fun setUp() {
        feedResponder = { ERROR_XML }
        pageResponder = { 404 to "" }
        feedQueries.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/feed") { exchange ->
            val query = exchange.requestURI.rawQuery.orEmpty()
            feedQueries.add(query)
            val bytes = feedResponder(query).toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/threads/") { exchange ->
            val (code, body) = pageResponder(exchange.requestURI.toString())
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(code, if (code == 204) -1 else bytes.size.toLong())
            if (code != 204 && bytes.isNotEmpty()) {
                exchange.responseBody.use { it.write(bytes) }
            } else {
                exchange.close()
            }
        }
        server.start()
        app = WiredAppFixture("http://127.0.0.1:${server.address.port}/feed")
        app.base.retryPolicyService.maxAttempts = 1
        app.addProxy("https://vipergirls.to")
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            downloadSettings = settings.downloadSettings.copy(autoStart = false),
        )
    }

    @AfterEach
    fun tearDown() {
        runCatching { app.close() }
        runCatching { server.stop(0) }
    }

    private suspend fun awaitTask(
        timeoutMs: Long = 10_000,
        predicate: (me.vripper.entities.TaskEntity) -> Boolean,
    ): me.vripper.entities.TaskEntity {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            val task = app.taskService.findAll().firstOrNull(predicate)
            if (task != null && task.status != TaskStatus.WAITING && task.status != TaskStatus.RUNNING) {
                return task
            }
            delay(20)
        }
        error("Task did not finish; tasks=${app.taskService.findAll()}")
    }

    private fun threadLookupTask(vararg identifiers: ThreadIdentifier): ThreadLookupTask =
        app.taskFactory.threadLookup(identifiers.toList(), app.settingsService.settings)

    // ------------------------------------------------------------------------
    @Test
    fun `task result default constructor argument is empty`() {
        assertEquals("", me.vripper.tasks.TaskResult(me.vripper.tasks.TaskStatus.SUCCESS).result)
    }

    // ScanLinksTask
    // ------------------------------------------------------------------------

    @Test
    fun `scan links reports blank input and origin descriptions`() = runBlocking {
        val origins = mapOf(
            IPostCommandEndpoint.ScanOrigin.GENERIC to "Scanning links",
            IPostCommandEndpoint.ScanOrigin.PASTED to "Scanning pasted links",
            IPostCommandEndpoint.ScanOrigin.CLIPBOARD to "Scanning clipboard links",
            IPostCommandEndpoint.ScanOrigin.DROPPED to "Scanning dropped links",
        )
        origins.forEach { (origin, expected) ->
            val task = app.taskFactory.scanLinks("", origin)
            assertEquals(expected, task.description)
            assertEquals("Scanning links", task.title)
            assertEquals(TaskCategory.SCAN, task.category)
        }

        val result = app.taskFactory.scanLinks("   \n  ", IPostCommandEndpoint.ScanOrigin.GENERIC).run()
        assertEquals(TaskStatus.WARNING, result.status)
        assertEquals("No links to scan", result.result)
    }

    @Test
    fun `scan links classifies invalid links and keeps scanning`() = runBlocking {
        val result = app.taskFactory.scanLinks(
            """
                https://unknown.example/threads/1
                https://vipergirls.to/not-a-thread
                https://vipergirls.to/threads/abc
                https://vipergirls.to/threads/100
            """.trimIndent(),
            IPostCommandEndpoint.ScanOrigin.PASTED,
        ).run()

        assertEquals(TaskStatus.WARNING, result.status)
        assertTrue(result.result.startsWith("Found 1 thread(s) and 0 post(s)"))
        assertTrue(result.result.contains("Ignored 3 invalid link(s):"))
        assertTrue(result.result.contains("https://unknown.example/threads/1"))
        assertTrue(result.result.contains("https://vipergirls.to/not-a-thread"))
        assertTrue(result.result.contains("https://vipergirls.to/threads/abc"))

        awaitTask { it.taskCategory == TaskCategory.THREAD && it.description == "Loading 1 thread(s)" }
        Unit
    }

    @Test
    fun `scan links reports unexpected parsing failures`() = runBlocking {
        val result = app.taskFactory.scanLinks(
            "https://vipergirls.to/threads/999999999999999999999999999999",
            IPostCommandEndpoint.ScanOrigin.PASTED,
        ).run()

        assertEquals(TaskStatus.FAILURE, result.status)
        assertTrue(result.result.contains("For input string"))
    }

    @Test
    fun `scan links submits thread and post lookup tasks`() = runBlocking {
        feedResponder = { ERROR_XML }

        val result = app.taskFactory.scanLinks(
            """
                https://vipergirls.to/threads/100
                https://vipergirls.to/threads/100?p=55&viewfull=1#post55
            """.trimIndent(),
            IPostCommandEndpoint.ScanOrigin.CLIPBOARD,
        ).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertEquals("Found 1 thread(s) and 1 post(s)", result.result)
        awaitTask { it.taskCategory == TaskCategory.THREAD }
        awaitTask { it.taskCategory == TaskCategory.QUEUE }
        Unit
    }

    // ------------------------------------------------------------------------
    // QueueItemsTask
    // ------------------------------------------------------------------------

    @Test
    fun `queue items skips posts already loaded`() = runBlocking {
        app.base.savePost(vgPostId = 55)
        val task = app.taskFactory.queueItems(listOf(PostIdentifier("https://vipergirls.to", 100, 55)))

        assertEquals("Adding galleries to the download queue", task.description)
        assertEquals("Queuing posts", task.title)
        assertEquals(TaskCategory.QUEUE, task.category)
        val ref = task.relatedPosts.single()
        assertEquals(55L, ref.postId)
        assertEquals(100L, ref.threadId)
        assertEquals("https://vipergirls.to/threads/100?p=55&viewfull=1#post55", ref.url)

        val result = task.run()
        assertEquals(TaskStatus.WARNING, result.status)
        assertTrue(result.result.contains("Processed 0 of 1 URL(s)"))
        assertTrue(result.result.contains("Already loaded: #55"))
    }

    @Test
    fun `queue items reports feed errors malformed responses missing and empty posts`() = runBlocking {
        val item = PostIdentifier("https://vipergirls.to", 100, 55)

        feedResponder = { ERROR_XML }
        val protocolError = app.taskFactory.queueItems(listOf(item)).run()
        assertEquals(TaskStatus.WARNING, protocolError.status)
        assertTrue(protocolError.result.contains("Error loading https://vipergirls.to/threads/100?p=55&viewfull=1#post55: rate limited"))

        feedResponder = { EMPTY_THREAD_100_XML }
        val empty = app.taskFactory.queueItems(listOf(item)).run()
        assertEquals(TaskStatus.WARNING, empty.status)
        assertTrue(empty.result.contains("Nothing found for https://vipergirls.to/threads/100?p=55&viewfull=1#post55"))

        feedResponder = { POST_XML }
        val missingPost = app.taskFactory.queueItems(
            listOf(PostIdentifier("https://vipergirls.to", 100, 999))
        ).run()
        assertEquals(TaskStatus.WARNING, missingPost.status)
        assertTrue(missingPost.result.contains("Unable to load https://vipergirls.to/threads/100?p=999&viewfull=1#post999"))

        feedResponder = { MALFORMED_XML }
        val malformed = app.taskFactory.queueItems(listOf(item)).run()
        assertEquals(TaskStatus.WARNING, malformed.status)
        assertTrue(malformed.result.contains("Failed to load https://vipergirls.to/threads/100?p=55&viewfull=1#post55"))
    }

    @Test
    fun `queue items saves resolved post and formats summary`() = runBlocking {
        feedResponder = { POST_XML }
        val result = app.taskFactory.queueItems(
            listOf(PostIdentifier("https://vipergirls.to", 100, 55))
        ).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.startsWith("Processed 1 of 1 URL(s) - Added: 1, Already loaded: 0, Failed: 0"))
        assertTrue(result.result.contains("  - #55 \"Post 55\" (1 image(s))"))
        assertTrue(app.data.existsPostId(55))
    }

    @Test
    fun `queue items reports mixed results with details`() = runBlocking {
        app.base.savePost(vgPostId = 55)
        feedResponder = { POST_XML }

        val result = app.taskFactory.queueItems(
            listOf(
                PostIdentifier("https://vipergirls.to", 100, 55),
                PostIdentifier("https://vipergirls.to", 100, 999),
            )
        ).run()

        assertEquals(TaskStatus.WARNING, result.status)
        assertTrue(result.result.startsWith("Processed 0 of 2 URL(s) - Added: 0, Already loaded: 1, Failed: 1"))
        assertTrue(result.result.contains("Already loaded: #55"))
        assertTrue(result.result.contains("  - #999: Unable to load"))
    }

    @Test
    fun `queue items reports empty input and database failures`() = runBlocking {
        val empty = app.taskFactory.queueItems(emptyList()).run()
        assertEquals(TaskStatus.WARNING, empty.status)
        assertTrue(empty.result.endsWith("No posts matched the requested URLs"))

        feedResponder = { POST_XML }
        app.base.executeSql(
            "CREATE TRIGGER fail_post_insert BEFORE INSERT ON POST BEGIN SELECT RAISE(ABORT, 'post insert boom'); END"
        )
        val insertFailure = app.taskFactory.queueItems(
            listOf(PostIdentifier("https://vipergirls.to", 100, 55))
        ).run()
        assertEquals(TaskStatus.FAILURE, insertFailure.status)
        assertTrue(insertFailure.result.startsWith("Failed to save 1 of 1 post(s):"))
        assertTrue(insertFailure.result.contains("post insert boom"))

        app.base.executeSql("DROP TABLE POST")
        val outerFailure = app.taskFactory.queueItems(
            listOf(PostIdentifier("https://vipergirls.to", 100, 55))
        ).run()
        assertEquals(TaskStatus.FAILURE, outerFailure.status)
        assertTrue(outerFailure.result.contains("POST"))
    }

    @Test
    fun `queue items uses cached thread lookup without refetching feed`() = runBlocking {
        feedResponder = { POST_XML }
        val cached = app.threadCacheService.loadThenCache(100, "https://vipergirls.to")
        assertEquals(1, cached.postItemList.size)
        feedQueries.clear()

        val result = app.taskFactory.queueItems(
            listOf(PostIdentifier("https://vipergirls.to", 100, 55))
        ).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(feedQueries.isEmpty())
        assertTrue(app.data.existsPostId(55))
    }

    @Test
    fun `queue items can resubmit when autoStart is enabled`() = runBlocking {
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            downloadSettings = settings.downloadSettings.copy(autoStart = true),
        )
        feedResponder = { POST_XML }

        val result = app.taskFactory.queueItems(
            listOf(PostIdentifier("https://vipergirls.to", 100, 55))
        ).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(app.data.existsPostId(55))
    }

    // ------------------------------------------------------------------------
    // SubscriptionsTask
    // ------------------------------------------------------------------------

    @Test
    fun `subscriptions task imports updates removes and emits new post event`() = runBlocking {
        val existing = app.base.saveSubscription(
            threadId = 8,
            title = "Old",
            link = "https://vipergirls.to/threads/8",
            newestPostId = 50,
            total = 2,
            replyCount = 1,
        )
        app.base.saveSubscription(threadId = 9, title = "Stale")
        feedResponder = { SUBSCRIPTIONS_XML }
        val eventDeferred = CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000) { EventBus.subscribe<ThreadNewPostsEvent>().first() }
        }

        val result = app.taskFactory.subscriptions().run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.startsWith("Imported 1, refreshed 1, removed 1, failed 0"))
        assertTrue(result.result.contains("New subscriptions:\n  - #7"))
        assertTrue(result.result.contains("Removed subscriptions:\n  - #9"))

        val saved = app.endpoint.getSubscriptionState().items.associateBy { it.threadId }
        assertEquals(setOf(7L, 8L), saved.keys)
        assertEquals(existing.id, saved.getValue(8).id)
        assertEquals("Two", saved.getValue(8).title)
        assertEquals("https://vipergirls.to/threads/8", saved.getValue(8).link)
        assertEquals(6, saved.getValue(8).total)
        assertEquals(80, saved.getValue(8).newestPostId)
        assertEquals("Starter", saved.getValue(8).starter)
        assertEquals(7, saved.getValue(8).forumId)
        assertEquals("Forum", saved.getValue(8).forum)
        assertEquals(true, saved.getValue(8).sticky)
        assertEquals("New", saved.getValue(7).prefixId)
        assertEquals("lastposter", saved.getValue(7).lastPoster)
        assertEquals(11, saved.getValue(7).views)

        val event = eventDeferred.await()
        assertEquals(8L, event.threadId)
        assertEquals("Two", event.title)
        assertEquals(4, event.newPosts)
        assertTrue(event.subscription)
        assertEquals("https://vipergirls.to/threads/8", event.link)
    }

    @Test
    fun `subscriptions task is idempotent and handles no changes`() = runBlocking {
        feedResponder = { SUBSCRIPTIONS_XML }
        val first = app.taskFactory.subscriptions().run()
        assertEquals(TaskStatus.SUCCESS, first.status)

        val second = app.taskFactory.subscriptions().run()
        assertEquals(TaskStatus.SUCCESS, second.status)
        assertTrue(second.result.startsWith("Imported 0, refreshed 0, removed 0, failed 0"))
    }

    @Test
    fun `subscriptions task summarizes more than ten imports`() = runBlocking {
        val entries = (1..13).joinToString("") { index ->
            val id = if (index == 13) 12 else index
            """<thread id="$id" title="T$id" lastpostid="$id" replycount="0" forum="F" forumid="1" />"""
        }
        feedResponder = {
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><images>" +
                "<subscriptions count=\"13\">$entries</subscriptions>" +
                "<api version=\"2\" features=\"subscriptions\" /></images>"
        }

        val result = app.taskFactory.subscriptions().run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.startsWith("Imported 12, refreshed 0, removed 0, failed 0"))
        assertTrue(result.result.contains("... and 2 more"))
        assertEquals(12, app.endpoint.getSubscriptionState().items.size)
    }

    @Test
    fun `subscriptions task reports protocol warnings and failures`() = runBlocking {
        feedResponder = { ERROR_XML }
        val warning = app.taskFactory.subscriptions().run()
        assertEquals(TaskStatus.WARNING, warning.status)
        assertTrue(warning.result.contains("Unable to load subscriptions: rate limited"))

        feedResponder = { "<images><broken></images>" }
        val failure = app.taskFactory.subscriptions().run()
        assertEquals(TaskStatus.FAILURE, failure.status)
        assertTrue(failure.result.isNotBlank())
    }

    @Test
    fun `subscriptions task falls back to existing title and skips event without previous post id`() = runBlocking {
        val existing = app.base.saveSubscription(
            threadId = 8,
            title = "Keep Title",
            link = "https://vipergirls.to/threads/8",
            newestPostId = 0,
            total = 2,
            replyCount = 1,
        )
        feedResponder = {
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><images>" +
                "<subscriptions count=\"1\">" +
                "<thread id=\"8\" title=\"\" lastpostid=\"80\" replycount=\"5\" forum=\"Forum\" forumid=\"7\" />" +
                "</subscriptions><api version=\"2\" features=\"subscriptions\" /></images>"
        }
        val noEvent = app.taskFactory.subscriptions().run()
        assertEquals(TaskStatus.SUCCESS, noEvent.status)
        val updated = app.endpoint.getSubscriptionState().items.single()
        assertEquals(existing.id, updated.id)
        assertEquals("", updated.title)
        assertEquals(80, updated.newestPostId)

        app.data.updateSubscription(updated.copy(title = "Keep Title", newestPostId = 50))
        val eventDeferred = CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000) { EventBus.subscribe<ThreadNewPostsEvent>().first() }
        }
        val result = app.taskFactory.subscriptions().run()
        assertEquals(TaskStatus.SUCCESS, result.status)
        val event = eventDeferred.await()
        assertEquals(8L, event.threadId)
        assertEquals("Keep Title", event.title)
    }

    @Test
    fun `subscriptions task reports per thread write and delete failures`() = runBlocking {
        app.base.saveSubscription(threadId = 9, title = "Stale")
        app.base.executeSql(
            "CREATE TRIGGER fail_sub_insert BEFORE INSERT ON SUBSCRIPTION BEGIN SELECT RAISE(ABORT, 'insert boom'); END"
        )
        feedResponder = { SUBSCRIPTIONS_XML }
        val writeFailure = app.taskFactory.subscriptions().run()
        assertEquals(TaskStatus.WARNING, writeFailure.status)
        assertTrue(writeFailure.result.contains("Failed:"))
        assertTrue(writeFailure.result.contains("thread #7:"))
        assertTrue(writeFailure.result.contains("insert boom"))

        app.base.executeSql("DROP TRIGGER fail_sub_insert")
        app.base.saveSubscription(threadId = 9, title = "Stale")
        app.base.executeSql(
            "CREATE TRIGGER fail_sub_delete BEFORE DELETE ON SUBSCRIPTION BEGIN SELECT RAISE(ABORT, 'delete boom'); END"
        )
        feedResponder = {
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><images>" +
                "<subscriptions count=\"0\"></subscriptions>" +
                "<api version=\"2\" features=\"subscriptions\" /></images>"
        }
        val deleteFailure = app.taskFactory.subscriptions().run()
        assertEquals(TaskStatus.WARNING, deleteFailure.status)
        assertTrue(deleteFailure.result.contains("thread #9:"))
        assertTrue(deleteFailure.result.contains("delete boom"))
    }

    // ------------------------------------------------------------------------
    // ThreadRefreshTask
    // ------------------------------------------------------------------------

    @Test
    fun `thread refresh updates metadata and emits new post event`() = runBlocking {
        app.base.saveThread(
            threadId = 100,
            title = "Original",
            link = "https://vipergirls.to/threads/100",
            newestPostId = 50,
            total = 1,
            replyCount = 0,
        )
        feedResponder = { THREAD_METADATA_XML }
        val eventDeferred = CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000) { EventBus.subscribe<ThreadNewPostsEvent>().first() }
        }

        val result = app.taskFactory.threadRefresh().run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.startsWith("Refreshed 1 thread(s), failed 0"))
        val thread = app.endpoint.getThreadState().items.single()
        assertEquals("Updated Title", thread.title)
        assertEquals(999, thread.newestPostId)
        assertEquals(2, thread.total)
        assertEquals(1, thread.replyCount)
        assertEquals("Forum", thread.forum)
        assertEquals(15, thread.views)
        assertEquals(false, thread.open)
        assertEquals(true, thread.sticky)

        val event = eventDeferred.await()
        assertEquals(100L, event.threadId)
        assertEquals("Updated Title", event.title)
        assertEquals("https://vipergirls.to/threads/100", event.link)
        assertEquals(1, event.newPosts)
        assertFalse(event.subscription)
    }

    @Test
    fun `thread refresh without previous post id does not emit new post event`() = runBlocking {
        app.base.saveThread(
            threadId = 100,
            title = "Original",
            link = "https://vipergirls.to/threads/100",
            newestPostId = 0,
            total = 1,
        )
        feedResponder = { THREAD_METADATA_XML }

        val result = app.taskFactory.threadRefresh().run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        val thread = app.endpoint.getThreadState().items.single()
        assertEquals(999, thread.newestPostId)
    }

    @Test
    fun `thread refresh handles empty library protocol errors and malformed xml`() = runBlocking {
        val empty = app.taskFactory.threadRefresh().run()
        assertEquals(TaskStatus.SUCCESS, empty.status)
        assertTrue(empty.result.startsWith("Refreshed 0 thread(s), failed 0"))

        app.base.saveThread(
            threadId = 100,
            title = "Original",
            link = "https://vipergirls.to/threads/100",
            newestPostId = 50,
        )
        feedResponder = { ERROR_XML }
        val warning = app.taskFactory.threadRefresh().run()
        assertEquals(TaskStatus.WARNING, warning.status)
        assertTrue(warning.result.contains("Refreshed 0 thread(s), failed 1"))
        assertTrue(warning.result.contains("thread #100: rate limited"))

        feedResponder = { MALFORMED_XML }
        val malformed = app.taskFactory.threadRefresh().run()
        assertEquals(TaskStatus.WARNING, malformed.status)
        assertTrue(malformed.result.contains("Refreshed 0 thread(s), failed 1"))
    }

    // ------------------------------------------------------------------------
    // ThreadLookupTask
    // ------------------------------------------------------------------------

    @Test
    fun `thread lookup saves new large threads for later`() = runBlocking {
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            downloadSettings = settings.downloadSettings.copy(autoQueueThreshold = 0),
        )
        feedResponder = { POST_XML }

        val task = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100))
        assertEquals("Loading 1 thread(s)", task.description)
        val result = task.run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.startsWith("Processed 1 thread(s) - Queued: 0, Saved: 1, Already queued: 0, Failed: 0"))
        assertTrue(result.result.contains("Saved for later:\n  - thread #100 (1 post(s))"))
        val thread = app.endpoint.getThreadState().items.single()
        assertEquals(100, thread.threadId)
        assertEquals("Thread", thread.title)
        assertEquals(999, thread.newestPostId)
    }

    @Test
    fun `thread lookup queues new small threads`() = runBlocking {
        feedResponder = { query ->
            if (query.contains("postid=")) POST_XML else POST_XML
        }

        val result = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.startsWith("Processed 1 thread(s) - Queued: 1, Saved: 0, Already queued: 0, Failed: 0"))
        assertTrue(result.result.contains("Queued:\n  - thread #100 (1 post(s))"))
        awaitTask { it.taskCategory == TaskCategory.QUEUE }
        assertTrue(app.data.existsPostId(55))
    }

    @Test
    fun `thread lookup reports empty and protocol error results for new threads`() = runBlocking {
        feedResponder = { EMPTY_THREAD_100_XML }
        val empty = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()
        assertEquals(TaskStatus.WARNING, empty.status)
        assertTrue(empty.result.contains("thread #100: Nothing found for https://vipergirls.to/threads/100"))
        app.threadCacheService.invalidate()

        feedResponder = { ERROR_XML }
        val protocol = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()
        assertEquals(TaskStatus.WARNING, protocol.status)
        assertTrue(protocol.result.contains("thread #100: Error loading https://vipergirls.to/threads/100: rate limited"))
        app.threadCacheService.invalidate()

        feedResponder = { MALFORMED_XML }
        val malformed = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()
        assertEquals(TaskStatus.WARNING, malformed.status)
        assertTrue(malformed.result.contains("thread #100: Error when processing https://vipergirls.to/threads/100"))
    }

    @Test
    fun `thread lookup deduplicates thread identifiers`() = runBlocking {
        feedResponder = { ERROR_XML }
        val task = threadLookupTask(
            ThreadIdentifier("https://vipergirls.to", 100),
            ThreadIdentifier("https://vipergirls.to", 100),
        )
        assertEquals("Loading 1 thread(s)", task.description)
        val result = task.run()
        assertTrue(result.result.startsWith("Processed 1 thread(s)"))
    }

    @Test
    fun `thread lookup handles existing threads with new since paging`() = runBlocking {
        app.base.saveThread(
            threadId = 100,
            title = "Old",
            link = "https://vipergirls.to/threads/100",
            newestPostId = 50,
            total = 1,
        )
        feedResponder = { query -> if (query.contains("postid=")) POST_XML else POST_XML }

        val result = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.startsWith("Processed 1 thread(s) - Queued: 1, Saved: 0, Already queued: 0, Failed: 0"))
        assertTrue(feedQueries.any { it.contains("since=50") })
        awaitTask { it.taskCategory == TaskCategory.QUEUE }
        assertTrue(app.data.existsPostId(55))
        assertEquals(999, app.endpoint.getThreadState().items.single().newestPostId)
    }

    @Test
    fun `thread lookup marks existing threads up to date when posts are already loaded`() = runBlocking {
        app.base.saveThread(
            threadId = 100,
            title = "Old",
            link = "https://vipergirls.to/threads/100",
            newestPostId = 50,
            total = 1,
        )
        app.base.savePost(vgPostId = 55)
        feedResponder = { POST_XML }

        val result = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.startsWith("Processed 1 thread(s) - Queued: 0, Saved: 0, Already queued: 1, Failed: 0"))
        assertTrue(result.result.contains("Already queued: #100"))
    }

    @Test
    fun `thread lookup marks existing threads up to date when response has no posts`() = runBlocking {
        app.base.saveThread(
            threadId = 100,
            title = "Old",
            link = "https://vipergirls.to/threads/100",
            newestPostId = 50,
            total = 1,
        )
        feedResponder = { EMPTY_THREAD_100_XML }

        val result = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertTrue(result.result.contains("Already queued: #100"))
    }

    @Test
    fun `thread lookup reloads existing threads without newest post and reports errors`() = runBlocking {
        app.base.saveThread(
            threadId = 100,
            title = "Old",
            link = "https://vipergirls.to/threads/100",
            newestPostId = 0,
        )
        app.base.savePost(vgPostId = 55)
        feedResponder = { POST_XML }

        val upToDate = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()
        assertEquals(TaskStatus.SUCCESS, upToDate.status)
        assertTrue(upToDate.result.contains("Already queued: #100"))
        app.threadCacheService.invalidate()

        feedResponder = { ERROR_XML }
        val error = threadLookupTask(ThreadIdentifier("https://vipergirls.to", 100)).run()
        assertEquals(TaskStatus.WARNING, error.status)
        assertTrue(error.result.contains("Error loading https://vipergirls.to/threads/100: rate limited"))
    }

    // ------------------------------------------------------------------------
    // RenameTask
    // ------------------------------------------------------------------------

    @Test
    fun `rename task works with the shared default mutation lock`() = runBlocking {
        val post = app.base.savePost(vgPostId = 4, folderName = "old")
        val task = RenameTask(post.id, "fresh", app.data)

        val result = task.run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertEquals("fresh", app.data.findPostByEntityId(post.id).folderName)
    }

    @Test
    fun `rename task warns when post is missing`() = runBlocking {
        val result = app.taskFactory.rename(999, "New").run()
        assertEquals(TaskStatus.WARNING, result.status)
        assertEquals("Post #999 no longer exists", result.result)
    }

    @Test
    fun `rename task moves files and updates folder name`() = runBlocking {
        val post = app.base.savePost(vgPostId = 1, folderName = "old-folder")
        val image = app.base.saveImages(post.id, 1, filename = { "image-0.jpg" }).single()
        val downloads = app.base.workDir.resolve("downloads")
        val oldDir = downloads.resolve("old-folder")
        Files.createDirectories(oldDir)
        Files.write(oldDir.resolve(image.filename), byteArrayOf(1, 2, 3))
        val sanitized = PathUtils.sanitize("New: Folder?")

        val task = app.taskFactory.rename(post.id, "New: Folder?")
        assertEquals("Renaming post #${post.id} to \"New: Folder?\"", task.description)
        assertEquals(TaskCategory.RENAME, task.category)
        val result = task.run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertEquals("Renamed post #${post.id} to \"New: Folder?\"", result.result)
        assertFalse(Files.exists(oldDir))
        assertTrue(Files.exists(downloads.resolve(sanitized).resolve("image-0.jpg")))
        assertEquals(sanitized, app.data.findPostByEntityId(post.id).folderName)
    }

    @Test
    fun `rename task moves leftover files not yet recorded on an image row`() = runBlocking {
        val post = app.base.savePost(vgPostId = 5, folderName = "old")
        val image = app.base.saveImages(post.id, 1, filename = { "image-0.jpg" }).single()
        val downloads = app.base.workDir.resolve("downloads")
        val oldDir = downloads.resolve("old")
        Files.createDirectories(oldDir)
        Files.write(oldDir.resolve(image.filename), byteArrayOf(1))
        Files.write(oldDir.resolve("leftover.jpg"), byteArrayOf(2))

        val result = app.taskFactory.rename(post.id, "renamed").run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertFalse(Files.exists(oldDir))
        assertTrue(Files.exists(downloads.resolve("renamed").resolve("image-0.jpg")))
        assertTrue(Files.exists(downloads.resolve("renamed").resolve("leftover.jpg")))
    }

    @Test
    fun `rename task rolls back moved files when a later file cannot move`() = runBlocking {
        val post = app.base.savePost(vgPostId = 6, folderName = "old")
        app.base.saveImages(post.id, 2, filename = { if (it == 0) "a.jpg" else "z.jpg" })
        val downloads = app.base.workDir.resolve("downloads")
        val oldDir = downloads.resolve("old")
        val newDir = downloads.resolve("blocked")
        Files.createDirectories(oldDir)
        Files.write(oldDir.resolve("a.jpg"), byteArrayOf(1))
        Files.write(oldDir.resolve("z.jpg"), byteArrayOf(2))
        Files.createDirectories(newDir.resolve("z.jpg"))

        val result = app.taskFactory.rename(post.id, "blocked").run()

        assertEquals(TaskStatus.FAILURE, result.status)
        assertEquals("old", app.data.findPostByEntityId(post.id).folderName)
        assertTrue(Files.exists(oldDir.resolve("a.jpg")))
        assertTrue(Files.exists(oldDir.resolve("z.jpg")))
        assertFalse(Files.exists(newDir.resolve("a.jpg")))
    }

    @Test
    fun `rename task updates folder name without existing directory`() = runBlocking {
        val post = app.base.savePost(vgPostId = 2, folderName = "old")
        val result = app.taskFactory.rename(post.id, "fresh").run()
        assertEquals(TaskStatus.SUCCESS, result.status)
        assertEquals("fresh", app.data.findPostByEntityId(post.id).folderName)
    }

    @Test
    fun `rename task reports failure on filesystem conflict`() = runBlocking {
        val post = app.base.savePost(vgPostId = 3, folderName = "old")
        val image = app.base.saveImages(post.id, 1, filename = { "image-0.jpg" }).single()
        val downloads = app.base.workDir.resolve("downloads")
        val oldDir = downloads.resolve("old")
        Files.createDirectories(oldDir)
        Files.write(oldDir.resolve(image.filename), byteArrayOf(1))
        val sanitized = PathUtils.sanitize("blocked")
        Files.write(downloads.resolve(sanitized), byteArrayOf(1))

        val result = app.taskFactory.rename(post.id, "blocked").run()

        assertEquals(TaskStatus.FAILURE, result.status)
        assertTrue(result.result.contains("Failed to rename post #${post.id}"))
        assertEquals("old", app.data.findPostByEntityId(post.id).folderName)
    }

    // ------------------------------------------------------------------------
    // LeaveThanksTask factory
    // ------------------------------------------------------------------------

    @Test
    fun `leave thanks factory creates a task that skips unauthenticated posts`() = runBlocking {
        val post = app.base.savePost(vgPostId = 77)
        val task = app.taskFactory.leaveThanks(post, false, HttpClientContext.create())

        assertEquals("Thanking post #77", task.description)
        val result = task.run()
        assertEquals(TaskStatus.WARNING, result.status)
        assertEquals("Skipped: not authenticated with ViperGirls", result.result)
    }

    // ------------------------------------------------------------------------
    // PostActionTask / PostProcessingTask
    // ------------------------------------------------------------------------

    @Test
    fun `post action and processing tasks handle missing posts`() = runBlocking {
        val action = app.taskFactory.postAction(999, app.postActionService).run()
        assertEquals(TaskStatus.WARNING, action.status)
        assertEquals("Post #999 no longer exists", action.result)

        val processing = app.taskFactory.postProcessing(999, app.postActionService).run()
        assertEquals(TaskStatus.WARNING, processing.status)
        assertEquals("Post #999 no longer exists", processing.result)
    }

    @Test
    fun `post action and processing tasks complete when automation is disabled`() = runBlocking {
        val post = app.base.savePost(vgPostId = 10)

        val actionTask = app.taskFactory.postAction(post.id, app.postActionService)
        assertEquals("Applying post actions", actionTask.title)
        assertEquals(TaskCategory.AUTOMATION, actionTask.category)
        assertEquals("Applying post actions to post #${post.id}", actionTask.description)
        val action = actionTask.run()
        assertEquals(TaskStatus.SUCCESS, action.status)
        assertEquals("Automation completed for post #${post.id}", action.result)

        val processingTask = app.taskFactory.postProcessing(post.id, app.postActionService)
        assertEquals("Processing post", processingTask.title)
        assertEquals(TaskCategory.PROCESSING, processingTask.category)
        assertEquals("Compressing and processing post #${post.id}", processingTask.description)
        val processing = processingTask.run()
        assertEquals(TaskStatus.SUCCESS, processing.status)
        assertEquals("Processed post #${post.id}", processing.result)
    }

    @Test
    fun `post action task reports failed action state`() = runBlocking {
        val post = app.base.savePost(vgPostId = 11)
        app.data.savePostAction(
            me.vripper.entities.PostActionEntity(
                postIdRef = post.id,
                type = me.vripper.entities.PostActionType.TRIGGER,
                state = me.vripper.entities.ActionState.FAILED,
                lastError = "boom",
            )
        )

        val result = app.taskFactory.postAction(post.id, app.postActionService).run()

        assertEquals(TaskStatus.SUCCESS, result.status)
    }

    @Test
    fun `post action task reports execution failure review warning and errors`() = runBlocking {
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.WEBHOOK,
                webhookUrl = "http://[bad",
                webhookPayload = "{}",
            ),
        )
        val post = app.base.savePost(vgPostId = 12, status = me.vripper.entities.Status.FINISHED, done = 1)
        val action = PostActionEntity(
            postIdRef = post.id,
            type = PostActionType.TRIGGER,
            action = TriggerAction.WEBHOOK,
            state = ActionState.READY,
        )
        val savedAction = app.data.savePostAction(action)

        val failed = app.taskFactory.postAction(post.id, app.postActionService).run()
        assertEquals(TaskStatus.FAILURE, failed.status)
        assertTrue(failed.result.isNotBlank())
        assertEquals(ActionState.FAILED, app.data.findPostAction(post.id)!!.state)

        app.data.updatePostAction(
            savedAction.copy(state = ActionState.READY, lastError = "", missingFields = emptyList())
        )
        app.settingsService.settings = app.settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.WEBHOOK,
                webhookUrl = "http://127.0.0.1:1/hook",
                webhookPayload = "{}",
                requiredCustomFields = listOf("missing-field"),
            ),
        )
        val review = app.taskFactory.postAction(post.id, app.postActionService).run()
        assertEquals(TaskStatus.WARNING, review.status)
        assertTrue(review.result.contains("Automation completed for post #${post.id}"))
        assertEquals(ActionState.AWAITING_REVIEW, app.data.findPostAction(post.id)!!.state)

        app.base.executeSql("DROP TABLE POST_ACTION")
        val error = app.taskFactory.postAction(post.id, app.postActionService).run()
        assertEquals(TaskStatus.FAILURE, error.status)
        assertTrue(error.result.startsWith("Automation failed for post #${post.id}:"))
    }

    @Test
    fun `post processing task reports failed state and processing errors`() = runBlocking {
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                compress = true,
                action = TriggerAction.MOVE,
                moveDestination = app.base.workDir.resolve("moved").toString(),
            ),
        )
        val stopped = app.base.savePost(vgPostId = 13, status = me.vripper.entities.Status.STOPPED)
        app.data.savePostAction(
            me.vripper.entities.PostActionEntity(
                postIdRef = stopped.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = me.vripper.entities.PostProcessingAction.COMPRESS,
                processingState = me.vripper.entities.ProcessingState.FAILED,
                lastError = "processing boom",
            )
        )
        val reportedFailure = app.taskFactory.postProcessing(stopped.id, app.postActionService).run()
        assertEquals(TaskStatus.FAILURE, reportedFailure.status)
        assertEquals("processing boom", reportedFailure.result)

        val finished = app.base.savePost(vgPostId = 14, status = me.vripper.entities.Status.FINISHED, done = 1)
        val error = app.taskFactory.postProcessing(finished.id, app.postActionService).run()
        assertEquals(TaskStatus.FAILURE, error.status)
        assertTrue(error.result.startsWith("Post-processing failed for post #${finished.id}:"))
    }

    // ------------------------------------------------------------------------
    // FetchMetadataTask
    // ------------------------------------------------------------------------

    @Test
    fun `fetch metadata stores unique titles before links and ignores dictionary words`() = runBlocking {
        val post = app.base.savePost(
            vgPostId = 55,
            vgThreadId = 100,
            url = "http://127.0.0.1:${server.address.port}/threads/100?p=55",
        )
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            viperSettings = settings.viperSettings.copy(fetchMetadata = true),
        )
        pageResponder = { path ->
            assertTrue(path.contains("/threads/100"))
            assertTrue(path.contains("p=55"))
            200 to """
                <html><body>
                    <div id="post_message_55">
                        <div>Title One</div>
                        <div>Title Two</div>
                        <div>Title One</div>
                        <div>Download link</div>
                        <a href="#">Ignored anchor</a>
                        <div>After anchor</div>
                    </div>
                </body></html>
            """.trimIndent()
        }

        val task = app.taskFactory.fetchMetadata(post)
        assertEquals("Fetching metadata", task.title)
        assertEquals(TaskCategory.METADATA, task.category)
        assertEquals(post.id, task.postEntityId)
        assertEquals("Fetching metadata for post #55", task.description)
        assertEquals(listOf("Post #55"), task.relatedPosts.map { it.displayLabel() })

        val result = task.run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertEquals("Fetched metadata for post #55: 2 title(s)", result.result)
        val metadata = app.data.findMetadataByPostEntityId(post.id).orElseThrow()
        assertEquals(listOf("Title One", "Title Two"), metadata.data.resolvedNames)
    }

    @Test
    fun `task factory runs tasks for result and schedules metadata when enabled`() = runBlocking {
        val posted = app.taskFactory.submitForResult(
            app.taskFactory.scanLinks(" ", IPostCommandEndpoint.ScanOrigin.GENERIC)
        ).await()
        assertEquals(TaskStatus.WARNING, posted.status)

        val post = app.base.savePost(
            vgPostId = 59,
            vgThreadId = 100,
            url = "http://127.0.0.1:${server.address.port}/threads/100?p=59",
        )
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            viperSettings = settings.viperSettings.copy(fetchMetadata = true),
        )
        pageResponder = {
            200 to """
                <html><body>
                    <div id="post_message_59"><div>Title One</div></div>
                </body></html>
            """.trimIndent()
        }

        app.taskFactory.scheduleMetadataFetch(post)

        awaitTask { it.taskCategory == TaskCategory.METADATA && it.description == "Fetching metadata for post #59" }
        assertEquals(listOf("Title One"), app.data.findMetadataByPostEntityId(post.id).orElseThrow().data.resolvedNames)
    }

    @Test
    fun `fetch metadata is skipped when disabled`() = runBlocking {
        val post = app.base.savePost(vgPostId = 56)
        val task = app.taskFactory.fetchMetadata(post)

        val result = task.run()

        assertEquals(TaskStatus.WARNING, result.status)
        assertEquals("Fetching metadata is disabled", result.result)
        assertTrue(app.data.findMetadataByPostEntityId(post.id).isEmpty)
    }

    @Test
    fun `fetch metadata fails when the post content is missing`() = runBlocking {
        val post = app.base.savePost(
            vgPostId = 57,
            vgThreadId = 100,
            url = "http://127.0.0.1:${server.address.port}/threads/100?p=57",
        )
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            viperSettings = settings.viperSettings.copy(fetchMetadata = true),
        )
        pageResponder = { 200 to "<html><body><div id=\"post_message_999\">Wrong post</div></body></html>" }

        val result = app.taskFactory.fetchMetadata(post).run()

        assertEquals(TaskStatus.FAILURE, result.status)
        assertEquals("Failed to fetch metadata for post #57: Unable to locate post content", result.result)
    }

    @Test
    fun `fetch metadata reports HTTP failures`() = runBlocking {
        val post = app.base.savePost(
            vgPostId = 58,
            vgThreadId = 100,
            url = "http://127.0.0.1:${server.address.port}/threads/100?p=58",
        )
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            viperSettings = settings.viperSettings.copy(fetchMetadata = true),
        )
        pageResponder = { 500 to "server error" }

        val result = app.taskFactory.fetchMetadata(post).run()

        assertEquals(TaskStatus.FAILURE, result.status)
        assertTrue(result.result.startsWith("Failed to fetch metadata for post #58:"))
        assertTrue(result.result.contains("Unexpected response code '500'"))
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

        private val THREAD_METADATA_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <forum title="Forum" id="5" />
                <thread id="100" title="Updated Title" prefixid="New" starter="Starter" starterid="3" created="now" lastpost="later" lastpostid="999" lastposter="poster" replycount="1" views="15" open="0" sticky="1" />
                <api version="2" features="" />
            </images>
        """.trimIndent()

        private val EMPTY_THREAD_100_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <thread id="100" title="Thread" />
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
                    <thread id="7" title="One" lastpostid="70" replycount="5" forum="Forum" forumid="7" prefixid="New" starter="Starter" starterid="3" created="now" lastpost="latest" lastposter="lastposter" views="11" open="1" sticky="0" />
                    <thread id="8" title="Two" lastpostid="80" replycount="5" forum="Forum" forumid="7" prefixid="New" starter="Starter" starterid="3" created="now" lastpost="latest" lastposter="lastposter" views="11" open="1" sticky="1" />
                </subscriptions>
                <api version="2" features="subscriptions" />
            </images>
        """.trimIndent()

        private val MALFORMED_XML = "<images><unclosed></images>"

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
