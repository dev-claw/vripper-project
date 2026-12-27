package me.vripper.services

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.vripper.event.EventBus
import me.vripper.tasks.ITask
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskFactory
import me.vripper.tasks.TaskResult
import me.vripper.tasks.TaskStatus
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.readText

class WatcherServiceIntegrationTest {

    @TempDir
    lateinit var stateDir: Path

    private lateinit var server: HttpServer
    private lateinit var app: WiredAppFixture
    private var watcher: WatcherService? = null
    private var feedResponder: () -> String = { THREAD_METADATA_XML }
    private var siteProxy: String = ""

    @BeforeEach
    fun setUp() {
        feedResponder = { THREAD_METADATA_XML }
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/feed") { exchange ->
            val bytes = feedResponder().toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        siteProxy = "http://127.0.0.1:${server.address.port}"
        app = WiredAppFixture("$siteProxy/feed")
        app.base.retryPolicyService.maxAttempts = 1
        app.addProxy(siteProxy)
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            downloadSettings = settings.downloadSettings.copy(autoStart = false),
            viperSettings = settings.viperSettings.copy(requestLimit = 100),
        )
    }

    @AfterEach
    fun tearDown() {
        runCatching { watcher?.stop() }
        runCatching { app.close() }
        runCatching { server.stop(0) }
    }

    private fun configureWatcher(watchThreads: Boolean = true, watchSubscriptions: Boolean = false) {
        val settings = app.settingsService.settings
        app.settingsService.settings = settings.copy(
            viperSettings = settings.viperSettings.copy(
                watchThreads = watchThreads,
                watchSubscriptions = watchSubscriptions,
                watchIntervalMinutes = 5,
                requestLimit = 100,
            ),
        )
    }

    private fun newWatcher(dir: Path = stateDir): WatcherService =
        WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            dir,
        ).also { watcher = it }

    private fun awaitState(
        service: WatcherService,
        timeoutMs: Long = 10_000,
        predicate: (WatcherState) -> Boolean,
    ): WatcherState {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            val state = service.state()
            if (predicate(state)) {
                return state
            }
            Thread.sleep(20)
        }
        error("Watcher state did not match; state=${service.state()}")
    }

    @Test
    fun `start refreshes runnable tasks immediately and persists reloadable state`() {
        configureWatcher()
        app.base.saveThread(
            threadId = 100,
            title = "Original",
            link = "$siteProxy/threads/100",
            newestPostId = 50,
        )
        val service = newWatcher()

        service.start()
        service.start()
        val stateFile = stateDir.resolve("watcher-state.json")
        val state = awaitState(service) {
            it.lastCheckedEpochMs > 0 && it.lastStatus == "SUCCESS" && Files.exists(stateFile)
        }

        assertEquals("", state.lastError)
        assertEquals(0, state.failureCount)
        assertTrue(Files.exists(stateFile))
        assertTrue(stateFile.readText().contains("\"lastStatus\": \"SUCCESS\""))
        assertEquals("Updated Title", app.data.findThreadByThreadId(100).get().title)

        val reloaded = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            stateDir,
        )
        assertEquals(state, reloaded.state())
        service.stop()
        service.stop()
    }

    @Test
    fun `warning results are persisted without incrementing failure count`() {
        configureWatcher()
        app.base.saveThread(threadId = 100, link = "$siteProxy/threads/100", newestPostId = 50)
        feedResponder = { ERROR_XML }
        val service = newWatcher()

        service.start()
        val state = awaitState(service) { it.lastStatus == "WARNING" }

        assertTrue(state.lastError.contains("rate limited"))
        assertEquals(0, state.failureCount)
    }

    @Test
    fun `failure results increment failure count and survive save errors`() {
        configureWatcher()
        app.base.saveThread(threadId = 100, link = "$siteProxy/threads/100", newestPostId = 50)
        app.base.executeSql("DROP TABLE THREAD")
        val notADirectory = Files.writeString(stateDir.resolve("not-a-dir"), "x")
        val service = newWatcher(notADirectory)

        service.start()
        val state = awaitState(service) { it.lastStatus == "FAILURE" }

        assertEquals(1, state.failureCount)
        assertTrue(state.lastError.isNotBlank())
        assertTrue(Files.isRegularFile(notADirectory))
        assertFalse(Files.exists(notADirectory.resolve("watcher-state.json")))
    }

    @Test
    fun `corrupt state and disabled watcher settings fall back safely`() {
        Files.writeString(stateDir.resolve("watcher-state.json"), "{not json")
        configureWatcher(watchThreads = false, watchSubscriptions = true)
        val service = newWatcher()

        service.start()
        Thread.sleep(100)

        assertEquals(WatcherState(), service.state())
        service.stop()
    }

    @Test
    fun `active backoff delays the next refresh`() {
        configureWatcher()
        app.base.saveThread(threadId = 100, title = "Original", link = "$siteProxy/threads/100")
        Files.writeString(
            stateDir.resolve("watcher-state.json"),
            """
            {
              "lastCheckedEpochMs": ${System.currentTimeMillis()},
              "lastStatus": "FAILURE",
              "lastError": "previous",
              "failureCount": 2
            }
            """.trimIndent(),
        )
        val service = newWatcher()

        service.start()
        Thread.sleep(200)

        assertEquals("previous", service.state().lastError)
        assertEquals(2, service.state().failureCount)
        assertEquals("Original", app.data.findThreadByThreadId(100).get().title)
    }

    @Test
    fun `loop polls while idle and while waiting for a capped interval`() {
        configureWatcher(watchThreads = false)
        val idle = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            stateDir,
            idlePollMillis = 5,
            jitterMillis = 0,
        ).also { watcher = it }
        idle.start()
        Thread.sleep(60)
        assertEquals(WatcherState(), idle.state())
        idle.stop()

        configureWatcher(watchThreads = true)
        val intervalStart = System.currentTimeMillis()
        Files.writeString(
            stateDir.resolve("watcher-state.json"),
            """
            {
              "lastCheckedEpochMs": $intervalStart,
              "lastStatus": "SUCCESS",
              "lastError": "",
              "failureCount": 0
            }
            """.trimIndent(),
        )
        val capped = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            stateDir,
            idlePollMillis = 5,
            jitterMillis = 0,
        ).also { watcher = it }
        capped.start()
        Thread.sleep(60)
        assertEquals(intervalStart, capped.state().lastCheckedEpochMs)
        capped.stop()
    }

    @Test
    fun `loop skips refresh when watcher settings change during the delay`() {
        configureWatcher(watchThreads = true)
        val intervalStart = System.currentTimeMillis()
        val lastChecked = intervalStart - 5 * 60_000L + 1_500L
        Files.writeString(
            stateDir.resolve("watcher-state.json"),
            """
            {
              "lastCheckedEpochMs": $lastChecked,
              "lastStatus": "SUCCESS",
              "lastError": "",
              "failureCount": 0
            }
            """.trimIndent(),
        )
        val service = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            stateDir,
            idlePollMillis = 2_000,
            jitterMillis = 0,
        ).also { watcher = it }

        service.start()
        Thread.sleep(200)
        configureWatcher(watchThreads = false)
        Thread.sleep(1_450)

        assertEquals(lastChecked, service.state().lastCheckedEpochMs)
        assertEquals("SUCCESS", service.state().lastStatus)
        service.stop()
    }

    @Test
    fun `runRefresh returns for empty or overlapping refresh and records provider failures`() = runBlocking {
        configureWatcher(watchThreads = true)
        val calls = AtomicInteger(0)
        val empty = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            stateDir,
            refreshTasksProvider = { _, _, _ ->
                calls.incrementAndGet()
                emptyList()
            },
        )
        empty.runRefresh(app.settingsService.settings.viperSettings)
        assertEquals(1, calls.get())
        assertEquals(0L, empty.state().lastCheckedEpochMs)

        val inFlightField = WatcherService::class.java.getDeclaredField("refreshInFlight").apply { isAccessible = true }
        val inFlight = inFlightField.get(empty) as AtomicBoolean
        inFlight.set(true)
        try {
            empty.runRefresh(app.settingsService.settings.viperSettings)
        } finally {
            inFlight.set(false)
        }
        assertEquals(1, calls.get())

        val failing = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            stateDir,
            refreshTasksProvider = { _, _, _ -> throw IllegalStateException("watcher boom") },
        )
        failing.runRefresh(app.settingsService.settings.viperSettings)
        val state = failing.state()
        assertEquals("FAILURE", state.lastStatus)
        assertEquals("watcher boom", state.lastError)
        assertEquals(1, state.failureCount)
        assertTrue(state.lastCheckedEpochMs > 0)
        assertTrue(Files.exists(stateDir.resolve("watcher-state.json")))
    }

    @Test
    fun `runRefresh cancellation cancels submitted tasks`() = runBlocking {
        configureWatcher(watchThreads = true)
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val service = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            stateDir,
            refreshTasksProvider = { _, _, _ -> listOf(SuspendingWatcherTask(started, cancelled)) },
        )

        val job = launch(Dispatchers.Default) {
            service.runRefresh(app.settingsService.settings.viperSettings)
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        job.cancelAndJoin()

        assertTrue(cancelled.await(5, TimeUnit.SECONDS))
        assertEquals(0L, service.state().lastCheckedEpochMs)
    }

    @Test
    fun `saveState falls back to non atomic move when atomic move is unsupported`() = runBlocking {
        configureWatcher()
        app.base.saveThread(
            threadId = 100,
            title = "Original",
            link = "$siteProxy/threads/100",
            newestPostId = 50,
        )
        val service = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
            stateDir,
            moveAtomically = { _, _ -> throw AtomicMoveNotSupportedException(null, null, null) },
        )

        service.runRefresh(app.settingsService.settings.viperSettings)

        val stateFile = stateDir.resolve("watcher-state.json")
        assertEquals("SUCCESS", service.state().lastStatus)
        assertTrue(Files.exists(stateFile))
        assertTrue(stateFile.readText().contains("\"lastStatus\": \"SUCCESS\""))
    }

    @Test
    fun `default state directory constructor is available`() {
        configureWatcher(watchThreads = false)
        val service = WatcherService(
            app.settingsService,
            app.taskService,
            app.taskFactory,
            app.vgAuthService,
        )
        watcher = service
        service.stop()
    }

    private companion object {
        @JvmStatic
        @BeforeAll
        fun startKoinForRequestLimit() {
            startKoin {
                modules(module {
                    single { EventBus }
                    single {
                        SettingsService(EventBus).apply {
                            settings = settings.copy(
                                viperSettings = settings.viperSettings.copy(requestLimit = 100),
                            )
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

        val THREAD_METADATA_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <forum title="Forum" id="5" />
                <thread id="100" title="Updated Title" prefixid="New" starter="Starter" starterid="3" created="now" lastpost="later" lastpostid="999" lastposter="poster" replycount="1" views="15" open="0" sticky="1" />
                <api version="2" features="" />
            </images>
        """.trimIndent()

        val ERROR_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <error type="auth" details="rate limited" />
            </images>
        """.trimIndent()
    }

    private class SuspendingWatcherTask(
        private val started: CountDownLatch,
        private val cancelled: CountDownLatch,
    ) : ITask {
        override val title = "Suspending watcher task"
        override val category = TaskCategory.THREAD
        override val description = "Suspends until cancelled"

        override suspend fun run(): TaskResult {
            started.countDown()
            try {
                awaitCancellation()
            } finally {
                cancelled.countDown()
            }
        }
    }
}
