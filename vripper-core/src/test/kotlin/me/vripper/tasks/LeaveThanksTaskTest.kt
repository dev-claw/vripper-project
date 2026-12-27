package me.vripper.tasks

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import me.vripper.entities.PostEntity
import me.vripper.event.EventBus
import me.vripper.model.Settings
import me.vripper.model.ViperSettings
import me.vripper.services.HTTPService
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class LeaveThanksTaskTest {

    private lateinit var server: HttpServer
    private lateinit var httpService: HTTPService
    private lateinit var settingsService: SettingsService
    private val tokenRequests = AtomicInteger(0)
    private val tokenBodies = ArrayDeque<String>()
    private var tokenPageCode = 200
    private var tokenPageBody = """<html><script>var SECURITYTOKEN = "token-1";</script></html>"""
    private var thanksCode = 200
    private var thanksBody = """<a href="member.php?u=1">alice</a>"""
    private val thanksResponses = ArrayDeque<Pair<Int, String>>()
    private val thanksRequests = CopyOnWriteArrayList<String>()

    @BeforeEach
    fun setUp() {
        HTTPService.cookieStore.clear()
        tokenRequests.set(0)
        tokenBodies.clear()
        tokenPageCode = 200
        tokenPageBody = """<html><script>var SECURITYTOKEN = "token-1";</script></html>"""
        thanksCode = 200
        thanksBody = """<a href="member.php?u=1">alice</a>"""
        thanksResponses.clear()
        thanksRequests.clear()

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            if (exchange.requestURI.path == "/post_thanks.php") {
                val body = exchange.requestBody.bufferedReader().use { it.readText() }
                thanksRequests.add(body)
                val (code, responseBody) = thanksResponses.pollFirst() ?: (thanksCode to thanksBody)
                val bytes = responseBody.toByteArray()
                exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) {
                    exchange.responseBody.use { it.write(bytes) }
                } else {
                    exchange.close()
                }
            } else {
                tokenRequests.incrementAndGet()
                val body = tokenBodies.pollFirst() ?: tokenPageBody
                val bytes = body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(tokenPageCode, if (tokenPageCode == 204 || bytes.isEmpty()) -1 else bytes.size.toLong())
                if (tokenPageCode != 204 && bytes.isNotEmpty()) {
                    exchange.responseBody.use { it.write(bytes) }
                } else {
                    exchange.close()
                }
            }
        }
        server.start()
        httpService = HTTPService().also { it.buildClientBuilder() }
        settingsService = SettingsService(EventBus).apply {
            settings = Settings(
                viperSettings = ViperSettings(
                    login = true,
                    username = "alice",
                    thanks = true,
                    host = "http://127.0.0.1:${server.address.port}",
                    requestLimit = 100,
                )
            )
        }
    }

    @AfterEach
    fun tearDown() {
        httpService.closeClient()
        HTTPService.cookieStore.clear()
        server.stop(0)
    }

    private fun task(
        authenticated: Boolean = true,
        sharedToken: SharedSecurityToken = SharedSecurityToken(),
        maxAttempts: Int = 1,
    ): LeaveThanksTask =
        LeaveThanksTask(
            postEntity = post(),
            authenticated = authenticated,
            context = HttpClientContext.create(),
            cm = httpService,
            retryPolicyService = RetryPolicyService(maxAttempts),
            settingsService = settingsService,
            sharedToken = sharedToken,
        )

    private fun post() = PostEntity(
        id = 5,
        postTitle = "Title",
        threadTitle = "Thread",
        forum = "Forum",
        url = "https://vipergirls.to/threads/100?p=55",
        token = "token",
        vgPostId = 55,
        vgThreadId = 100,
        total = 1,
        hosts = setOf("imgbox"),
        downloadDirectory = "/tmp",
        folderName = "folder",
    )

    @Test
    fun `task metadata and skip conditions`() = runBlocking {
        val task = task(authenticated = false)
        assertEquals("Thanking post", task.title)
        assertEquals(TaskCategory.THANKS, task.category)
        assertEquals(5L, task.postEntityId)
        assertEquals("Thanking post #55", task.description)
        assertEquals(listOf("Post #55"), task.relatedPosts.map { it.displayLabel() })

        val notAuthenticated = task.run()
        assertEquals(TaskStatus.WARNING, notAuthenticated.status)
        assertEquals("Skipped: not authenticated with ViperGirls", notAuthenticated.result)

        settingsService.settings = settingsService.settings.copy(
            viperSettings = settingsService.settings.viperSettings.copy(login = false),
        )
        val notLoggedIn = task(authenticated = true).run()
        assertEquals("Skipped: not authenticated with ViperGirls", notLoggedIn.result)

        settingsService.settings = settingsService.settings.copy(
            viperSettings = settingsService.settings.viperSettings.copy(login = true, thanks = false),
        )
        val thanksDisabled = task(authenticated = true).run()
        assertEquals("Skipped: leaving thanks is disabled", thanksDisabled.result)
        assertEquals(0, tokenRequests.get())
        assertTrue(thanksRequests.isEmpty())
    }

    @Test
    fun `confirmed thanks fetches token and posts the form`() = runBlocking {
        val result = task().run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertEquals("Thanked post #55", result.result)
        assertEquals(1, tokenRequests.get())
        val body = thanksRequests.single()
        assertTrue(body.contains("do=post_thanks_add"))
        assertTrue(body.contains("using_ajax=1"))
        assertTrue(body.contains("p=55"))
        assertTrue(body.contains("securitytoken=token-1"))
    }

    @Test
    fun `dead token refreshes and retries once`() = runBlocking {
        tokenBodies.add("""<html><script>var SECURITYTOKEN = "token-old";</script></html>""")
        tokenBodies.add("""<html><script>var SECURITYTOKEN = "token-new";</script></html>""")
        thanksResponses.add(200 to "security token invalid")
        thanksResponses.add(200 to "alice")

        val result = task().run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertEquals("Thanked post #55", result.result)
        assertEquals(2, tokenRequests.get())
        assertEquals(2, thanksRequests.size)
        assertTrue(thanksRequests[0].contains("securitytoken=token-old"))
        assertTrue(thanksRequests[1].contains("securitytoken=token-new"))
    }

    @Test
    fun `already thanked reply refreshes and succeeds`() = runBlocking {
        tokenBodies.add("""<html><script>var SECURITYTOKEN = "token-old";</script></html>""")
        tokenBodies.add("""<html><script>var SECURITYTOKEN = "token-new";</script></html>""")
        thanksBody = ""

        val result = task().run()

        assertEquals(TaskStatus.SUCCESS, result.status)
        assertEquals("Already thanked post #55", result.result)
        assertEquals(2, tokenRequests.get())
        assertEquals(2, thanksRequests.size)
    }

    @Test
    fun `dead token after refresh fails`() = runBlocking {
        tokenPageBody = """<html><script>var SECURITYTOKEN = "token-1";</script></html>"""
        thanksCode = 500
        thanksBody = "error"

        val result = task().run()

        assertEquals(TaskStatus.FAILURE, result.status)
        assertTrue(result.result.contains("Security token still rejected after refresh"))
        assertEquals(2, tokenRequests.get())
        assertEquals(2, thanksRequests.size)
    }

    @Test
    fun `unconfirmed reply fails`() = runBlocking {
        thanksBody = "<div>Thanks</div>"

        val result = task().run()

        assertEquals(TaskStatus.FAILURE, result.status)
        assertTrue(result.result.contains("did not confirm the thanks"))
        assertEquals(1, thanksRequests.size)
    }

    @Test
    fun `unexpected thanks status fails`() = runBlocking {
        thanksCode = 404
        thanksBody = "not found"

        val result = task().run()

        assertEquals(TaskStatus.FAILURE, result.status)
        assertTrue(result.result.contains("Unexpected response code '404'"))
    }

    @Test
    fun `token page failures fail the task`() = runBlocking {
        tokenPageCode = 500
        tokenPageBody = "server down"
        val httpError = task().run()
        assertEquals(TaskStatus.FAILURE, httpError.status)
        assertTrue(httpError.result.contains("Unexpected response code '500'"))

        tokenPageCode = 204
        tokenPageBody = ""
        val emptyPage = task().run()
        assertEquals(TaskStatus.FAILURE, emptyPage.status)
        assertTrue(emptyPage.result.contains("Empty forum page"))
        assertTrue(thanksRequests.isEmpty())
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
