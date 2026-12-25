package me.vripper.host

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import me.vripper.entities.ImageEntity
import me.vripper.event.EventBus
import me.vripper.exception.DownloadException
import me.vripper.exception.HostException
import me.vripper.model.Settings
import me.vripper.model.SystemSettings
import me.vripper.services.DownloadSpeedService
import me.vripper.services.HTTPService
import me.vripper.services.download.ImageDownloadReporter
import me.vripper.services.download.ImageDownloadRunnable
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class HostDownloadTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var httpService: HTTPService
    private lateinit var host: ImgboxHost
    private var started = false
    private val sizes = CopyOnWriteArrayList<Long>()
    private val progress = CopyOnWriteArrayList<Long>()
    private val contexts = mutableListOf<ImageDownloadRunnable.Context>()

    @BeforeEach
    fun setUp() {
        HTTPService.cookieStore.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpService = HTTPService().also { it.buildClientBuilder() }
        host = ImgboxHost(httpService, DownloadSpeedService(EventBus))
    }

    @AfterEach
    fun tearDown() {
        contexts.forEach { runCatching { it.clear() } }
        httpService.closeClient()
        HTTPService.cookieStore.clear()
        server.stop(0)
    }

    @Test
    fun `downloads direct image advertised by head`() {
        val payload = "direct-image-bytes".toByteArray()
        route("/direct.jpg", payload, "image/jpeg")

        val url = url("/direct.jpg")
        val context = context(url)
        val downloaded = host.downloadInternal(context)

        assertEquals("direct", downloaded.name)
        assertEquals(ImageMimeType.IMAGE_JPEG, downloaded.type)
        assertArrayEquals(payload, Files.readAllBytes(downloaded.path))
        assertEquals(payload.size.toLong(), context.imageEntity.size)
        assertEquals(payload.size.toLong(), context.imageEntity.downloaded)
        assertEquals(listOf(payload.size.toLong()), sizes)
        assertTrue(progress.isNotEmpty())
        assertEquals(listOf("HEAD", "GET"), context.requests.map { it.method })
        assertEquals("https://vipergirls.to/", context.requests.first().getFirstHeader("Referer").value)
    }

    @Test
    fun `downloads linked image through host resolver`() {
        val payload = byteArrayOf(1, 2, 3, 4)
        route("/page", "<html><body><img id=\"img\" title=\"Linked Title\" src=\"${url("/linked.png")}\"></body></html>".toByteArray(), "text/html")
        route("/linked.png", payload, "image/png")

        val context = context(url("/page"))
        val downloaded = host.downloadInternal(context)

        assertEquals("Linked Title", downloaded.name)
        assertEquals(ImageMimeType.IMAGE_PNG, downloaded.type)
        assertArrayEquals(payload, Files.readAllBytes(downloaded.path))
        assertEquals(listOf("HEAD", "GET", "GET"), context.requests.map { it.method })
    }

    @Test
    fun `head failures and unsupported content types are reported`() {
        route("/missing", ByteArray(0), "text/html", headCode = 404)
        route("/no-type", ByteArray(0), null)
        route("/pdf", ByteArray(0), "application/pdf")
        route("/bad-resolved", "<html><body><p>no image</p></body></html>".toByteArray(), "text/html")

        val missing = assertThrows(HostException::class.java) {
            host.downloadInternal(context(url("/missing")))
        }
        assertTrue(missing.message!!.contains("Unexpected response code: 404"))

        val noType = assertThrows(HostException::class.java) {
            host.downloadInternal(context(url("/no-type")))
        }
        assertTrue(noType.message!!.contains("have no content type"))

        val pdf = assertThrows(HostException::class.java) {
            host.downloadInternal(context(url("/pdf")))
        }
        assertTrue(pdf.message!!.contains("can't process content type application/pdf"))

        assertThrows(HostException::class.java) {
            host.downloadInternal(context(url("/bad-resolved")))
        }
    }

    @Test
    fun `linked image fetch and unsupported download mime types fail`() {
        route("/page", "<html><body><img id=\"img\" title=\"Linked\" src=\"${url("/broken")}\"></body></html>".toByteArray(), "text/html")
        route("/broken", ByteArray(0), "image/png", getCode = 500)
        route("/mismatch", "<html><body><img id=\"img\" title=\"Mismatch\" src=\"${url("/octet")}\"></body></html>".toByteArray(), "text/html")
        route("/octet", byteArrayOf(1), "application/octet-stream")

        val broken = assertThrows(DownloadException::class.java) {
            host.downloadInternal(context(url("/page")))
        }
        assertTrue(broken.message!!.contains("Server returned code 500"))

        val mismatch = assertThrows(HostException::class.java) {
            host.downloadInternal(context(url("/mismatch")))
        }
        assertTrue(mismatch.message!!.contains("Unsupported image type"))
    }

    @Test
    fun `reports periodic progress during a streaming download`() {
        val firstChunk = ByteArray(8) { 1 }
        val secondChunk = ByteArray(8) { 2 }
        val progressReported = CountDownLatch(1)
        server.createContext("/stream.jpg") { exchange ->
            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.responseHeaders.add("Content-Type", "image/jpeg")
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
                return@createContext
            }
            exchange.responseHeaders.add("Content-Type", "image/jpeg")
            exchange.sendResponseHeaders(200, (firstChunk.size + secondChunk.size).toLong())
            exchange.responseBody.write(firstChunk)
            exchange.responseBody.flush()
            progressReported.await(5, TimeUnit.SECONDS)
            exchange.responseBody.write(secondChunk)
            exchange.close()
        }
        if (!started) {
            server.start()
            started = true
        }
        val reporter = object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) = Unit
            override fun onProgress(image: ImageEntity) {
                progress.add(image.downloaded)
                progressReported.countDown()
            }
            override fun onFinished(image: ImageEntity) = Unit
        }
        val context = ImageDownloadRunnable.Context(
            ImageEntity(url = url("/stream.jpg"), thumbUrl = "", host = 6, index = 0, postEntityId = 1),
            Settings(systemSettings = SystemSettings(tempPath = tempDir.resolve("temp").toString())),
            reporter,
        ).also {
            it.init()
            contexts.add(it)
        }

        val downloaded = host.downloadInternal(context)

        assertEquals(firstChunk.size + secondChunk.size, Files.size(downloaded.path).toInt())
        assertTrue(progress.isNotEmpty())
    }

    @Test
    fun `imx downloadInternal resolves and downloads through injected base urls`() {
        val payload = "imx-image".toByteArray()
        route("/i/abc.jpg", payload, "image/png")
        val imx = ImxHost(
            httpServiceDependency = httpService,
            downloadSpeedServiceDependency = DownloadSpeedService(EventBus),
            pageBaseUrl = url("/i/"),
            imageBaseUrl = url("/i/"),
        )
        val context = context(
            url = url("/img-abc.jpg"),
            thumbUrl = "https://image.imx.to/u/t/abc.jpg",
        )

        val downloaded = imx.downloadInternal(context)

        assertEquals("abc", downloaded.name)
        assertEquals(ImageMimeType.IMAGE_PNG, downloaded.type)
        assertArrayEquals(payload, Files.readAllBytes(downloaded.path))
        assertEquals(listOf("GET"), context.requests.map { it.method })
    }

    @Test
    fun `failed downloads remove their temporary file`() {
        server.createContext("/truncated.png") { exchange ->
            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.responseHeaders.add("Content-Type", "image/png")
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
                return@createContext
            }
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.sendResponseHeaders(200, 64)
            exchange.responseBody.write(byteArrayOf(1, 2, 3))
            exchange.responseBody.flush()
            exchange.close()
        }
        if (!started) {
            server.start()
            started = true
        }
        val context = context(url("/truncated.png"))

        assertThrows(Exception::class.java) {
            host.downloadInternal(context)
        }
        val tempDirectory = tempDir.resolve("temp")
        assertTrue(Files.list(tempDirectory).use { files -> files.noneMatch { it.fileName.toString().startsWith("vripper_") } })
    }

    private fun route(
        path: String,
        body: ByteArray,
        contentType: String?,
        headCode: Int = 200,
        getCode: Int = 200,
    ) {
        server.createContext(path) { exchange -> handle(exchange, body, contentType, headCode, getCode) }
        if (!started) {
            server.start()
            started = true
        }
    }

    private fun handle(
        exchange: HttpExchange,
        body: ByteArray,
        contentType: String?,
        headCode: Int,
        getCode: Int,
    ) {
        try {
            contentType?.let { exchange.responseHeaders.add("Content-Type", it) }
            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.sendResponseHeaders(headCode, -1)
                return
            }
            exchange.sendResponseHeaders(getCode, if (body.isEmpty()) -1 else body.size.toLong())
            if (body.isNotEmpty() && getCode / 100 == 2) {
                exchange.responseBody.use { it.write(body) }
            }
        } finally {
            exchange.close()
        }
    }

    private fun url(path: String): String = "http://127.0.0.1:${server.address.port}$path"

    private fun context(url: String, thumbUrl: String = "") = ImageDownloadRunnable.Context(
        ImageEntity(url = url, thumbUrl = thumbUrl, host = 6, index = 0, postEntityId = 1),
        Settings(systemSettings = SystemSettings(tempPath = tempDir.resolve("temp").toString())),
        object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) {
                sizes.add(image.size)
            }

            override fun onProgress(image: ImageEntity) {
                progress.add(image.downloaded)
            }

            override fun onFinished(image: ImageEntity) = Unit
        },
    ).also {
        it.init()
        contexts.add(it)
    }
}
