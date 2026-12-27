package me.vripper.vgapi

import com.sun.net.httpserver.HttpServer
import me.vripper.exception.DownloadException
import me.vripper.exception.RateLimitedException
import me.vripper.services.FullServiceTestFixture
import me.vripper.services.VGAuthService
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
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
import java.util.concurrent.CopyOnWriteArrayList

class FeedClientTest {

    private lateinit var fixture: FullServiceTestFixture
    private lateinit var authService: VGAuthService
    private lateinit var server: HttpServer
    private lateinit var client: FeedClient
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    private data class RecordedRequest(
        val query: String,
        val ifNoneMatch: String?,
        val acceptEncoding: String?,
    )

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        authService = VGAuthService(
            cm = fixture.httpService,
            eventBus = me.vripper.event.EventBus,
            taskService = fixture.taskService,
            settingsService = fixture.settingsService,
        )
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    }

    @AfterEach
    fun tearDown() {
        runCatching { server.stop(0) }
        fixture.close()
    }

    @Test
    fun `fetches feed with default parameters and response headers`() {
        server.createContext("/feed") { exchange ->
            requests.add(
                RecordedRequest(
                    exchange.requestURI.rawQuery.orEmpty(),
                    exchange.requestHeaders.getFirst("If-None-Match"),
                    exchange.requestHeaders.getFirst("Accept-Encoding"),
                )
            )
            exchange.responseHeaders.add("ETag", "\"v1\"")
            exchange.responseHeaders.add("X-User-Hash", "hash-1")
            exchange.responseHeaders.add("X-Api-Version", "2")
            val body = "<images/>".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        client = FeedClient(fixture.httpService, authService, "http://127.0.0.1:${server.address.port}/feed")

        val response = client.get(mapOf("threadid" to "42"))

        assertArrayEquals("<images/>".toByteArray(), response.body)
        assertEquals("\"v1\"", response.etag)
        assertEquals("hash-1", response.userHash)
        assertEquals("2", response.apiVersion)
        assertFalse(response.notModified)
        val query = requests.single().query
        assertTrue(query.contains("quotes=skip"))
        assertTrue(query.contains("dedupe=1"))
        assertTrue(query.contains("threadid=42"))
        assertEquals("gzip", requests.single().acceptEncoding)
        assertNull(requests.single().ifNoneMatch)
        assertEquals(response, response.copy())
        assertEquals(response.hashCode(), response.copy().hashCode())
    }

    @Test
    fun `conditional request reuses cached body on 304`() {
        var calls = 0
        server.createContext("/feed") { exchange ->
            calls++
            requests.add(
                RecordedRequest(
                    exchange.requestURI.rawQuery.orEmpty(),
                    exchange.requestHeaders.getFirst("If-None-Match"),
                    exchange.requestHeaders.getFirst("Accept-Encoding"),
                )
            )
            if (calls == 1) {
                exchange.responseHeaders.add("ETag", "\"v1\"")
                val body = "payload".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } else {
                exchange.responseHeaders.add("ETag", "\"v2\"")
                exchange.responseHeaders.add("X-User-Hash", "hash-2")
                exchange.responseHeaders.add("X-Api-Version", "3")
                exchange.sendResponseHeaders(304, -1)
                exchange.close()
            }
        }
        server.start()
        client = FeedClient(fixture.httpService, authService, "http://127.0.0.1:${server.address.port}/feed")

        val first = client.get(mapOf("threadid" to "42"))
        val second = client.get(mapOf("threadid" to "42"))

        assertEquals("\"v1\"", requests[1].ifNoneMatch)
        assertArrayEquals("payload".toByteArray(), second.body)
        assertEquals("\"v2\"", second.etag)
        assertEquals("hash-2", second.userHash)
        assertEquals("3", second.apiVersion)
        assertTrue(second.notModified)
        assertEquals("\"v1\"", first.etag)
        assertNull(first.userHash)
        assertNull(first.apiVersion)
        assertFalse(first.notModified)
    }

    @Test
    fun `responses without etag are not cached`() {
        server.createContext("/feed") { exchange ->
            requests.add(
                RecordedRequest(
                    exchange.requestURI.rawQuery.orEmpty(),
                    exchange.requestHeaders.getFirst("If-None-Match"),
                    exchange.requestHeaders.getFirst("Accept-Encoding"),
                )
            )
            val body = "payload".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        client = FeedClient(fixture.httpService, authService, "http://127.0.0.1:${server.address.port}/feed")

        val first = client.get(mapOf("postid" to "7"))
        val second = client.get(mapOf("postid" to "7"))

        assertNull(first.etag)
        assertNull(requests[1].ifNoneMatch)
        assertFalse(second.notModified)
    }

    @Test
    fun `different parameters use separate cache entries`() {
        server.createContext("/feed") { exchange ->
            requests.add(
                RecordedRequest(
                    exchange.requestURI.rawQuery.orEmpty(),
                    exchange.requestHeaders.getFirst("If-None-Match"),
                    exchange.requestHeaders.getFirst("Accept-Encoding"),
                )
            )
            exchange.responseHeaders.add("ETag", "\"v1\"")
            val body = (exchange.requestURI.rawQuery.orEmpty()).toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        client = FeedClient(fixture.httpService, authService, "http://127.0.0.1:${server.address.port}/feed")

        client.get(mapOf("threadid" to "1"))
        client.get(mapOf("threadid" to "2"))
        client.get(mapOf("threadid" to "1"))

        assertNull(requests[0].ifNoneMatch)
        assertNull(requests[1].ifNoneMatch)
        assertEquals("\"v1\"", requests[2].ifNoneMatch)
    }

    @Test
    fun `invalidate clears cached etags`() {
        server.createContext("/feed") { exchange ->
            requests.add(
                RecordedRequest(
                    exchange.requestURI.rawQuery.orEmpty(),
                    exchange.requestHeaders.getFirst("If-None-Match"),
                    exchange.requestHeaders.getFirst("Accept-Encoding"),
                )
            )
            exchange.responseHeaders.add("ETag", "\"v1\"")
            val body = "payload".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        client = FeedClient(fixture.httpService, authService, "http://127.0.0.1:${server.address.port}/feed")

        client.get(mapOf("threadid" to "1"))
        client.invalidate()
        client.get(mapOf("threadid" to "1"))

        assertNull(requests[1].ifNoneMatch)
    }

    @Test
    fun `304 without cached response fails`() {
        server.createContext("/feed") { exchange ->
            exchange.sendResponseHeaders(304, -1)
            exchange.close()
        }
        server.start()
        client = FeedClient(fixture.httpService, authService, "http://127.0.0.1:${server.address.port}/feed")

        val error = assertThrows(DownloadException::class.java) {
            client.get(mapOf("threadid" to "1"))
        }
        assertTrue(error.message!!.contains("Received 304 without a cached response"))
    }

    @Test
    fun `error response code fails with request details`() {
        server.createContext("/feed") { exchange ->
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }
        server.start()
        client = FeedClient(fixture.httpService, authService, "http://127.0.0.1:${server.address.port}/feed")

        val error = assertThrows(DownloadException::class.java) {
            client.get(mapOf("threadid" to "9"))
        }
        assertTrue(error.message!!.contains("Unexpected response code '500'"))
        assertTrue(error.message!!.contains("threadid=9"))
    }

    @Test
    fun `rate limited feed response is surfaced as rate limit exception`() {
        server.createContext("/feed") { exchange ->
            exchange.responseHeaders.add("Retry-After", "10")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        server.start()
        client = FeedClient(fixture.httpService, authService, "http://127.0.0.1:${server.address.port}/feed")

        assertThrows(RateLimitedException::class.java) {
            client.get(mapOf("threadid" to "1"))
        }
    }

    @Test
    fun `default feed url constructor initializes an empty cache`() {
        client = FeedClient(fixture.httpService, authService)

        client.invalidate()
    }

    @Test
    fun `feed response value equality compares every field`() {
        val base = FeedResponse("body".toByteArray(), "etag", "hash", "2", false)
        assertEquals(base, FeedResponse("body".toByteArray(), "etag", "hash", "2", false))
        assertEquals(base.hashCode(), FeedResponse("body".toByteArray(), "etag", "hash", "2", false).hashCode())
        assertNotEquals(base, base.copy(notModified = true))
        assertNotEquals(base, base.copy(body = "other".toByteArray()))
        assertNotEquals(base, base.copy(etag = "other"))
        assertNotEquals(base, base.copy(userHash = "other"))
        assertNotEquals(base, base.copy(apiVersion = "other"))
        assertEquals(base, base)
        assertNotEquals(base, "other")

        val nullable = FeedResponse(byteArrayOf(1), null, null, null, true)
        assertEquals(nullable, nullable.copy())
        assertEquals(nullable.hashCode(), nullable.copy().hashCode())
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun startKoinForRequestLimit() {
            startKoin {
                modules(module {
                    single { me.vripper.event.EventBus }
                    single {
                        me.vripper.services.SettingsService(me.vripper.event.EventBus).apply {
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
