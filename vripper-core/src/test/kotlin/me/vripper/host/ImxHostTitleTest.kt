package me.vripper.host

import com.sun.net.httpserver.HttpServer
import me.vripper.entities.ImageEntity
import me.vripper.model.Settings
import me.vripper.services.HTTPService
import me.vripper.services.download.ImageDownloadReporter
import me.vripper.services.download.ImageDownloadRunnable
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URLDecoder

class ImxHostTitleTest {

    private lateinit var server: HttpServer
    private lateinit var httpService: HTTPService

    /** The continue value the fake page accepts; any other value gets the page without a title. */
    private var acceptedValue = "Continue to your image..."

    @BeforeEach
    fun setUp() {
        HTTPService.cookieStore.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/i/abc") { exchange ->
            val form = URLDecoder.decode(exchange.requestBody.readBytes().decodeToString(), "UTF-8")
            val body = if (exchange.requestMethod == "POST" && form == "imgContinue=$acceptedValue") {
                """<html><body><div class="img-title"> original.jpg </div></body></html>"""
            } else {
                """<html><body><form><input name="imgContinue" value="$acceptedValue"></form></body></html>"""
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        httpService = HTTPService().also { it.buildClientBuilder() }
    }

    @AfterEach
    fun tearDown() {
        httpService.closeClient()
        HTTPService.cookieStore.clear()
        server.stop(0)
    }

    @Test
    fun `title takes a single request`() {
        val context = context()

        assertEquals("original.jpg", ImxHost(httpService).fetchTitle(pageUrl(), context))
        assertEquals(listOf("POST"), context.requests.map { it.method })
    }

    @Test
    fun `falls back to the value on the page when the direct post gives no title`() {
        acceptedValue = "Something else"
        val context = context()

        assertEquals("original.jpg", ImxHost(httpService).fetchTitle(pageUrl(), context))
        assertEquals(listOf("POST", "GET", "POST"), context.requests.map { it.method })
    }

    private fun pageUrl() = "http://127.0.0.1:${server.address.port}/i/abc"

    private fun context() = ImageDownloadRunnable.Context(
        ImageEntity(url = pageUrl(), thumbUrl = "", host = 8, index = 0, postEntityId = 1),
        Settings(),
        object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) = Unit
            override fun onProgress(image: ImageEntity) = Unit
            override fun onFinished(image: ImageEntity) = Unit
        },
    )
}
