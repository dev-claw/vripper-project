package me.vripper.services

import com.sun.net.httpserver.HttpServer
import me.vripper.exception.RateLimitedException
import me.vripper.model.ProxyType
import org.apache.hc.client5.http.classic.methods.HttpGet
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.apache.hc.client5.http.protocol.RedirectLocations
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration

class HTTPServiceTest {
    private lateinit var server: HttpServer
    private lateinit var service: HTTPService

    @BeforeEach
    fun setUp() {
        HTTPService.cookieStore.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        service = HTTPService().also { it.buildClientBuilder() }
    }

    @AfterEach
    fun tearDown() {
        service.closeClient()
        HTTPService.cookieStore.clear()
        server.stop(0)
    }

    @Test
    fun `429 records gate and blocks the next request to the host`() {
        var requests = 0
        server.createContext("/limited") { exchange ->
            requests++
            exchange.responseHeaders.add("Retry-After", "30")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/limited"

        val first = assertThrows<RateLimitedException> {
            service.execute(HttpGet(url), HttpClientContext.create()) { it.code }
        }
        assertEquals(Duration.ofSeconds(30), first.retryAfter)

        val second = assertThrows<RateLimitedException> {
            service.execute(HttpGet(url), HttpClientContext.create()) { it.code }
        }
        assertTrue(second.retryAfter!! > Duration.ZERO)
        assertTrue(second.retryAfter!! <= Duration.ofSeconds(30))
        assertEquals(1, requests)
    }

    @Test
    fun `successful responses are passed to the caller`() {
        server.createContext("/ok") { exchange ->
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/ok"

        val code = service.execute(HttpGet(url), HttpClientContext.create()) { it.code }

        assertEquals(200, code)
    }

    @Test
    fun `gate rejection skips beforeSend`() {
        server.createContext("/limited") { exchange ->
            exchange.responseHeaders.add("Retry-After", "30")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/limited"
        var beforeSendCalls = 0

        assertThrows<RateLimitedException> {
            service.execute(HttpGet(url), HttpClientContext.create(), beforeSend = { beforeSendCalls++ }) { it.code }
        }
        assertEquals(1, beforeSendCalls)

        assertThrows<RateLimitedException> {
            service.execute(HttpGet(url), HttpClientContext.create(), beforeSend = { beforeSendCalls++ }) { it.code }
        }
        assertEquals(1, beforeSendCalls)
    }

    @Test
    fun `http proxy routes requests through the configured proxy`() {
        var requestedUri: String? = null
        val proxy = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        proxy.createContext("/") { exchange ->
            requestedUri = exchange.requestURI.toString()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        proxy.start()
        val proxied = HTTPService()
        try {
            proxied.buildRequestConfig(10)
            proxied.buildConnectionConfig(10)
            proxied.buildConnectionPool(
                proxyType = ProxyType.HTTP,
                proxyHost = "127.0.0.1",
                proxyPort = proxy.address.port,
            )
            proxied.buildClientBuilder()

            val code = proxied.execute(HttpGet("http://target.invalid/ok"), HttpClientContext.create()) { it.code }

            assertEquals(200, code)
            assertEquals("http://target.invalid/ok", requestedUri)
        } finally {
            proxied.closeClient()
            proxied.stop()
            proxy.stop(0)
        }
    }

    @Test
    fun `redirected responses are attributed to the redirect target host`() {
        val context = HttpClientContext.create().apply {
            redirectLocations = RedirectLocations().also {
                it.add(URI.create("https://cdn.example.test/image.jpg"))
            }
        }
        val request = HttpGet("https://imx.to/i/abc")

        assertEquals("cdn.example.test", rateLimitHost(request, context))
    }
}
