package me.vripper.host

import com.sun.net.httpserver.HttpServer
import me.vripper.entities.ImageEntity
import me.vripper.event.EventBus
import me.vripper.exception.HostException
import me.vripper.model.HostName
import me.vripper.model.HostSettingKey
import me.vripper.model.Settings
import me.vripper.services.DownloadSpeedService
import me.vripper.services.HTTPService
import me.vripper.services.download.ImageDownloadReporter
import me.vripper.services.download.ImageDownloadRunnable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress

class ImxHostResolveTest {

    private val host = ImxHost()

    @Test
    fun `resolves generation urls from all supported thumbnail formats`() {
        val cases = mapOf(
            "https://image.imx.to/u/t/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://imx.to/u/t/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://t.imx.to/t/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://imx.to/upload/small/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://i.imx.to/t/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://image.imx.to/u/i/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
        )

        cases.forEach { (thumbUrl, expectedImageUrl) ->
            val context = context(
                url = "http://imx.to/img-abc.jpg",
                thumbUrl = thumbUrl,
            )

            assertEquals("abc" to expectedImageUrl, host.resolve(context), "thumb url $thumbUrl")
        }
    }

    @Test
    fun `normalizes http and extracts title from thumbnail when original filename fetching is disabled`() {
        val context = context(
            url = "http://imx.to/i/abc",
            thumbUrl = "http://i.imx.to/t/abc.jpg",
        )

        assertEquals("abc" to "https://image.imx.to/u/i/abc.jpg", host.resolve(context))
    }

    @Test
    fun `rejects unsupported thumbnail formats`() {
        val context = context(
            url = "https://imx.to/i/abc",
            thumbUrl = "https://unsupported.example/abc.jpg",
        )

        assertThrows(HostException::class.java) {
            host.resolve(context)
        }
    }

    @Test
    fun `fetches original filename through local page flow and handles missing button and title`() {
        var getBody = """<html><body><input name="imgContinue" value="Continue"></body></html>"""
        var postBody = """<html><body><span class="img-title"> Original Name </span></body></html>"""
        var postStatus = 200
        val requests = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/i/") { exchange ->
            requests.add(exchange.requestMethod)
            val body = if (exchange.requestMethod == "GET") getBody else postBody
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(if (exchange.requestMethod == "POST") postStatus else 200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        val httpService = HTTPService().also { it.buildClientBuilder() }
        val host = ImxHost(
            httpServiceDependency = httpService,
            downloadSpeedServiceDependency = DownloadSpeedService(EventBus),
            pageBaseUrl = "http://127.0.0.1:${server.address.port}/i/",
        )
        val settings = Settings(
            hostSettings = mapOf(
                HostName.IMX to mapOf(HostSettingKey.TRY_TO_FETCH_ORIGINAL_FILENAME to "true")
            )
        )
        try {
            val success = context("http://imx.to/img-abc.jpg", "https://i.imx.to/t/abc.jpg", settings)
            assertEquals("Original Name" to "https://image.imx.to/u/i/abc.jpg", host.resolve(success))
            assertEquals(listOf("GET", "POST"), requests)
            assertEquals(listOf("GET", "POST"), success.requests.map { it.method })

            getBody = """<html><body><input name="imgContinue"></body></html>"""
            postBody = """<html><body><span class="img-title">No Value Name</span></body></html>"""
            val noValue = context("http://imx.to/img-abc.jpg", "https://i.imx.to/t/abc.jpg", settings)
            assertEquals("No Value Name" to "https://image.imx.to/u/i/abc.jpg", host.resolve(noValue))

            getBody = """<html><body><input name="imgContinue" value="Continue"></body></html>"""
            postStatus = 500
            val failedPost = context("http://imx.to/img-abc.jpg", "https://i.imx.to/t/abc.jpg", settings)
            assertEquals("abc" to "https://image.imx.to/u/i/abc.jpg", host.resolve(failedPost))

            postStatus = 200
            postBody = """<html><body><span>no title</span></body></html>"""
            val blankTitle = context("http://imx.to/img-abc.jpg", "https://i.imx.to/t/abc.jpg", settings)
            assertEquals("abc" to "https://image.imx.to/u/i/abc.jpg", host.resolve(blankTitle))

            getBody = """<html><body><span>no button</span></body></html>"""
            val missingButton = context("http://imx.to/img-abc.jpg", "https://i.imx.to/t/abc.jpg", settings)
            assertThrows(HostException::class.java) {
                host.resolve(missingButton)
            }
        } finally {
            server.stop(0)
            httpService.closeClient()
            HTTPService.cookieStore.clear()
        }
    }

    private fun context(url: String, thumbUrl: String, settings: Settings = Settings()) = ImageDownloadRunnable.Context(
        ImageEntity(url = url, thumbUrl = thumbUrl, host = 8, index = 0, postEntityId = 1),
        settings,
        object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) = Unit
            override fun onProgress(image: ImageEntity) = Unit
            override fun onFinished(image: ImageEntity) = Unit
        },
    )
}
