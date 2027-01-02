package me.vripper.services

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import me.vripper.event.EventBus
import me.vripper.event.VGUserLoginEvent
import me.vripper.host.DownloadedImage
import me.vripper.host.Host
import me.vripper.host.HostRegistry
import me.vripper.host.ImageMimeType
import me.vripper.model.DownloadSettings
import me.vripper.model.Settings
import me.vripper.model.SystemSettings
import me.vripper.model.ViperSettings
import me.vripper.services.download.DownloadService
import me.vripper.services.download.ImageDownloadRunnable
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskStatus
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class VGAuthServiceTest {

    private lateinit var fixture: FullServiceTestFixture
    private lateinit var authService: VGAuthService
    private var server: HttpServer? = null

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        authService = VGAuthService(
            cm = fixture.httpService,
            eventBus = EventBus,
            taskService = fixture.taskService,
            settingsService = fixture.settingsService,
        )
    }

    @AfterEach
    fun tearDown() {
        server?.stop(0)
        fixture.close()
    }

    @Test
    fun `disabled login clears state and publishes anonymous login event`() = runBlocking {
        val event = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<VGUserLoginEvent>().first()
        }

        authService.authenticate(Settings(viperSettings = ViperSettings(login = false)))

        assertEquals("", event.await().username)
        assertFalse(authService.isAuthenticated())
        assertEquals("", authService.loggedUser)
        assertEquals("anonymous", authService.cacheIdentity())
        assertTrue(authService.createVgContext().cookieStore.cookies.isEmpty())
    }

    @Test
    fun `empty credentials fail without calling the server and publish event`() = runBlocking {
        val event = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<VGUserLoginEvent>().first()
        }

        authService.authenticate(
            Settings(
                viperSettings = ViperSettings(
                    login = true,
                    username = "",
                    password = "hash",
                    host = "http://127.0.0.1:1",
                )
            )
        )

        assertEquals("", event.await().username)
        assertFalse(authService.isAuthenticated())
        assertEquals("anonymous", authService.cacheIdentity())
    }

    @Test
    fun `successful login stores cookies exposes contexts and publishes user`() = runBlocking {
        val requestBodies = CopyOnWriteArrayList<String>()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/login.php") { exchange ->
                requestBodies.add(exchange.requestBody.bufferedReader().readText())
                exchange.responseHeaders.add("Set-Cookie", "vg_userid=42; Path=/")
                exchange.responseHeaders.add("Set-Cookie", "vg_password=secret-hash; Path=/")
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            start()
        }
        val host = "http://127.0.0.1:${server!!.address.port}"
        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            viperSettings = ViperSettings(login = true, username = "alice", password = "hash", host = host),
        )
        val event = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<VGUserLoginEvent>().first()
        }

        authService.authenticate(fixture.settingsService.settings)

        assertEquals("alice", event.await().username)
        assertTrue(authService.isAuthenticated())
        assertEquals("alice", authService.loggedUser)
        assertEquals("user:alice", authService.cacheIdentity())
        assertEquals(1, requestBodies.size)
        assertTrue(requestBodies.single().contains("vb_login_username=alice"))
        assertTrue(requestBodies.single().contains("vb_login_md5password=hash"))
        assertTrue(requestBodies.single().contains("cookieuser=1"))

        val vgContext = authService.createVgContext()
        assertEquals(
            setOf("vg_userid" to "42", "vg_password" to "secret-hash"),
            vgContext.cookieStore.cookies.map { it.name to it.value }.toSet(),
        )
        val clickContext = authService.createClickContext()
        assertEquals(
            setOf("vg_userid" to "42", "vg_password" to "secret-hash"),
            clickContext.cookieStore.cookies.map { it.name to it.value }.toSet(),
        )
        assertTrue(clickContext.cookieStore.cookies.all { it.domain == "viper.click" })
    }

    @Test
    fun `missing session cookies are treated as failed login`() = runBlocking {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/login.php") { exchange ->
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            start()
        }
        val host = "http://127.0.0.1:${server!!.address.port}"
        val event = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<VGUserLoginEvent>().first()
        }

        authService.authenticate(
            Settings(
                viperSettings = ViperSettings(login = true, username = "alice", password = "hash", host = host)
            )
        )

        assertEquals("", event.await().username)
        assertFalse(authService.isAuthenticated())
        assertEquals("anonymous", authService.cacheIdentity())
        assertTrue(authService.createVgContext().cookieStore.cookies.isEmpty())
    }

    @Test
    fun `unexpected status fails login and clears authentication`() = runBlocking {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/login.php") { exchange ->
                exchange.sendResponseHeaders(401, -1)
                exchange.close()
            }
            start()
        }
        val host = "http://127.0.0.1:${server!!.address.port}"
        val event = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<VGUserLoginEvent>().first()
        }

        authService.authenticate(
            Settings(
                viperSettings = ViperSettings(login = true, username = "alice", password = "hash", host = host)
            )
        )

        assertEquals("", event.await().username)
        assertFalse(authService.isAuthenticated())
        assertEquals("", authService.loggedUser)
    }

    @Test
    fun `rate limited login is deferred without clearing state`() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/login.php") { exchange ->
                exchange.responseHeaders.add("Retry-After", "30")
                exchange.sendResponseHeaders(429, -1)
                exchange.close()
            }
            start()
        }
        val host = "http://127.0.0.1:${server!!.address.port}"

        authService.authenticate(
            Settings(
                viperSettings = ViperSettings(login = true, username = "alice", password = "hash", host = host)
            )
        )

        assertFalse(authService.isAuthenticated())
        assertEquals("", authService.loggedUser)
    }

    @Test
    fun `leaveThanks skips when disabled unauthenticated or thanks disabled`() {
        val post = fixture.savePost(vgPostId = 1, status = me.vripper.entities.Status.FINISHED)
        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            viperSettings = ViperSettings(login = false, thanks = true),
        )
        authService.leaveThanks(post)

        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            viperSettings = ViperSettings(login = true, thanks = false),
        )
        authService.leaveThanks(post)

        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            viperSettings = ViperSettings(login = true, thanks = true),
        )
        authService.leaveThanks(post)

        assertTrue(fixture.taskService.findAll().isEmpty())
    }

    @Test
    fun `leaveThanks submits once after successful authentication`() = runBlocking {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/login.php") { exchange ->
                exchange.responseHeaders.add("Set-Cookie", "vg_userid=42; Path=/")
                exchange.responseHeaders.add("Set-Cookie", "vg_password=secret; Path=/")
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            createContext("/post_thanks.php") { exchange ->
                exchange.requestBody.readBytes()
                val body = "<div>Thanks: alice</div>".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            createContext("/") { exchange ->
                val body = "var SECURITYTOKEN = \"abc123\";".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
        val host = "http://127.0.0.1:${server!!.address.port}"
        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            viperSettings = ViperSettings(
                login = true,
                username = "alice",
                password = "hash",
                thanks = true,
                host = host,
            ),
        )
        authService.authenticate(fixture.settingsService.settings)
        assertTrue(authService.isAuthenticated())
        val post = fixture.savePost(vgPostId = 77, status = me.vripper.entities.Status.FINISHED)

        authService.leaveThanks(post)
        authService.leaveThanks(post)

        val deadline = System.nanoTime() + 10_000_000_000L
        var tasks = fixture.taskService.findAll()
        while (System.nanoTime() < deadline &&
            (tasks.isEmpty() || tasks.any { it.status == TaskStatus.RUNNING || it.status == TaskStatus.WAITING })
        ) {
            delay(25)
            tasks = fixture.taskService.findAll()
        }
        assertEquals(1, tasks.size)
        assertEquals(TaskCategory.THANKS, tasks.single().taskCategory)
        assertEquals(TaskStatus.SUCCESS, tasks.single().status)
    }

    @Test
    fun `thanks wait until enough of the post has downloaded and count later retries`() = runBlocking {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/login.php") { exchange ->
                exchange.responseHeaders.add("Set-Cookie", "vg_userid=42; Path=/")
                exchange.responseHeaders.add("Set-Cookie", "vg_password=secret; Path=/")
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            start()
        }
        fixture.settingsService.settings = Settings(
            downloadSettings = DownloadSettings(downloadPath = fixture.workDir.resolve("downloads").toString()),
            systemSettings = SystemSettings(tempPath = fixture.workDir.resolve("temp").toString()),
            viperSettings = ViperSettings(
                login = true,
                username = "alice",
                password = "hash",
                thanks = true,
                thanksThreshold = 75,
                host = "http://127.0.0.1:${server!!.address.port}",
            ),
        )
        authService.authenticate(fixture.settingsService.settings)
        assertTrue(authService.isAuthenticated())

        val workingImages = AtomicInteger(2)
        val host = object : Host("fake", listOf("example.com"), 1) {
            override fun resolve(context: ImageDownloadRunnable.Context): Pair<String, String> = error("unused")

            override fun downloadInternal(context: ImageDownloadRunnable.Context): DownloadedImage {
                check(context.imageEntity.index < workingImages.get()) { "simulated dead image" }
                val directory = Files.createDirectories(fixture.workDir.resolve("temp"))
                val file = Files.write(Files.createTempFile(directory, "fake-", ".tmp"), ByteArray(64))
                context.updateSize(64)
                context.imageEntity.downloaded = 64
                return DownloadedImage("image-${context.imageEntity.index}.jpg", file, ImageMimeType.IMAGE_JPEG)
            }
        }
        val downloads = DownloadService(
            fixture.settingsService,
            fixture.dataAccessService,
            RetryPolicyService().apply { maxAttempts = 1 },
            EventBus,
            HostRegistry(listOf(host)),
            authService,
        )
        suspend fun downloadUntil(postId: Long, done: Int) {
            downloads.restartAll(listOf(fixture.dataAccessService.findPostByEntityId(postId)))
            withTimeout(10_000) {
                while (fixture.dataAccessService.findPostByEntityId(postId).done != done ||
                    downloads.getQueueState().progress.let { it.remaining + it.running } != 0
                ) {
                    delay(20)
                }
            }
        }
        try {
            downloads.init()
            val post = fixture.savePost(vgPostId = 78, total = 4, imageCount = 4)

            downloadUntil(post.id, done = 2)
            assertTrue(fixture.taskService.findAll().none { it.taskCategory == TaskCategory.THANKS })

            workingImages.set(3)
            downloadUntil(post.id, done = 3)
            assertEquals(1, fixture.taskService.findAll().count { it.taskCategory == TaskCategory.THANKS })

            workingImages.set(4)
            downloadUntil(post.id, done = 4)
            assertEquals(1, fixture.taskService.findAll().count { it.taskCategory == TaskCategory.THANKS })
        } finally {
            downloads.shutdown()
        }
    }

    companion object {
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
