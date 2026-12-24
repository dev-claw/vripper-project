package me.vripper.host

import com.sun.net.httpserver.HttpServer
import me.vripper.entities.ImageEntity
import me.vripper.exception.HostException
import me.vripper.model.Settings
import me.vripper.services.HTTPService
import me.vripper.services.download.ImageDownloadReporter
import me.vripper.services.download.ImageDownloadRunnable
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

class HostResolveTest {

    private lateinit var server: HttpServer
    private lateinit var httpService: HTTPService
    private val pages = ConcurrentHashMap<String, String>()
    private var started = false

    @BeforeEach
    fun setUp() {
        HTTPService.cookieStore.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = pages[exchange.requestURI.path]
            if (body == null) {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
                return@createContext
            }
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        httpService = HTTPService().also { it.buildClientBuilder() }
    }

    @AfterEach
    fun tearDown() {
        httpService.closeClient()
        HTTPService.cookieStore.clear()
        if (started) {
            server.stop(0)
        }
    }

    @Test
    fun `resolves imgbox title and source`() {
        val url = page("/imgbox", """<html><body><img id="img" title="Box Title" src="https://cdn.example/box.jpg"></body></html>""")

        assertEquals("Box Title" to "https://cdn.example/box.jpg", ImgboxHost(httpService).resolve(context(url)))
    }

    @Test
    fun `imgbox trims title whitespace`() {
        val url = page("/imgbox-spaces", """<html><body><img id="img" title="  Box Title  " src="https://cdn.example/box.jpg"></body></html>""")

        assertEquals("Box Title" to "https://cdn.example/box.jpg", ImgboxHost(httpService).resolve(context(url)))
    }

    @Test
    fun `imgbox missing image throws host exception`() {
        val url = page("/imgbox-missing", """<html><body><p>nothing</p></body></html>""")

        assertThrows(HostException::class.java) {
            ImgboxHost(httpService).resolve(context(url))
        }
    }

    @Test
    fun `resolves imgspice with fallback file name`() {
        val url = page("/imgspice", """<html><body><img id="imgpreview" alt="  " src="https://cdn.example/spice.jpg"></body></html>""")

        assertEquals("spice.jpg" to "https://cdn.example/spice.jpg", ImgSpiceHost(httpService).resolve(context(url)))
    }

    @Test
    fun `resolves pixhost image`() {
        val url = page("/pixhost", """<html><body><img id="image" alt="Pix Title" src="https://cdn.example/pix.jpg"></body></html>""")

        assertEquals("Pix Title" to "https://cdn.example/pix.jpg", PixhostHost(httpService).resolve(context(url)))
    }

    @Test
    fun `resolves pixroute image`() {
        val url = page("/pixroute", """<html><body><img id="imgpreview" alt="Route Title" src="https://cdn.example/route.jpg"></body></html>""")

        assertEquals("Route Title" to "https://cdn.example/route.jpg", PixRouteHost(httpService).resolve(context(url)))
    }

    @Test
    fun `resolves dpic image with fallback file name`() {
        val url = page("/dpic", """<html><body><img id="pic" src="https://cdn.example/dpic.jpg"></body></html>""")

        assertEquals("dpic.jpg" to "https://cdn.example/dpic.jpg", DPicMeHost(httpService).resolve(context(url)))
    }

    @Test
    fun `resolves imagetwist image and sets referer`() {
        val url = page("/imagetwist", """<html><body><img class="img-fluid" alt="Twist Title" src="https://cdn.example/twist.jpg"></body></html>""")
        val context = context(url)

        assertEquals("Twist Title" to "https://cdn.example/twist.jpg", ImageTwistHost(httpService).resolve(context))
        assertEquals("https://imagetwist.com/", context.headers["Referer"])
    }

    @Test
    fun `resolves imagevenue with continue page`() {
        val url = page(
            "/imagevenue",
            """<html><body>
                <a title="Continue to ImageVenue" href="#">Continue</a>
                <a data-toggle="full"><img id="main-image" alt="Venue Title" src="https://cdn.example/venue.jpg"></a>
            </body></html>""",
        )

        assertEquals("Venue Title" to "https://cdn.example/venue.jpg", ImageVenueHost(httpService).resolve(context(url)))
    }

    @Test
    fun `resolves imagezilla and rewrites show path to images`() {
        val url = page("/show/imagezilla", """<html><body><img id="photo" title="Zilla Title"></body></html>""")

        assertEquals(
            "Zilla Title" to url.replace("show/", "images/"),
            ImageZillaHost(httpService).resolve(context(url)),
        )
    }

    @Test
    fun `resolves imagebam without continue link`() {
        val url = page("/imagebam", """<html><body><img class="main-image" alt="Bam Title" src="https://cdn.example/bam.jpg"></body></html>""")

        assertEquals("Bam Title" to "https://cdn.example/bam.jpg", ImageBamHost(httpService).resolve(context(url)))
    }

    @Test
    fun `resolves turboimagehost title and image`() {
        val url = page(
            "/turbo",
            """<html><body>
                <div class="titleFullS"><h1>Turbo Title</h1></div>
                <img id="imageid" src="https://cdn.example/turbo.jpg">
            </body></html>""",
        )

        assertEquals("Turbo Title" to "https://cdn.example/turbo.jpg", TurboImageHost(httpService).resolve(context(url)))
    }

    @Test
    fun `turboimagehost falls back to url file name without title`() {
        val url = page("/turbo", """<html><body><img id="imageid" src="https://cdn.example/turbo.jpg"></body></html>""")

        assertEquals("turbo" to "https://cdn.example/turbo.jpg", TurboImageHost(httpService).resolve(context(url)))
    }

    @Test
    fun `resolves viprim image and sets referer`() {
        val url = page("/vipr", """<html><body><img class="img-responsive" alt="Vipr Title" src="https://cdn.example/vipr.jpg"></body></html>""")
        val context = context(url)

        assertEquals("Vipr Title" to "https://cdn.example/vipr.jpg", ViprImHost(httpService).resolve(context))
        assertEquals("https://vipr.im/", context.headers["Referer"])
    }

    @Test
    fun `resolves acidimg after submitting the continue form`() {
        val url = page(
            "/acidimg",
            """<html><body>
                <input id="continuebutton" type="submit" value="Continue">
                <img class="centred" alt="Acid Title" src="https://cdn.example/acid.jpg">
            </body></html>""",
        )
        val context = context(url)

        assertEquals("Acid Title" to "https://cdn.example/acid.jpg", AcidimgHost(httpService).resolve(context))
        assertEquals(2, context.requests.size)
    }

    @Test
    fun `resolves imagebam after accepting the continue link`() {
        val url = page(
            "/imagebam-continue",
            """<html><body>
                <a href="#">Continue to image</a>
                <img class="main-image" alt="Bam Title" src="https://cdn.example/bam.jpg">
            </body></html>""",
        )

        assertEquals("Bam Title" to "https://cdn.example/bam.jpg", ImageBamHost(httpService).resolve(context(url)))
    }

    @Test
    fun `resolves pixxxels title and download link`() {
        val url = page(
            "/pixxxels",
            """<html><body><main>
                <div>
                    <div></div>
                    <div></div>
                    <div><div><h6>Pixxxels Title</h6></div></div>
                </div>
                <a id="download" href="https://cdn.example/pixxxels.jpg">Download</a>
            </main></body></html>""",
        )

        assertEquals(
            "Pixxxels Title" to "https://cdn.example/pixxxels.jpg",
            PixxxelsHost(httpService).resolve(context(url)),
        )
    }

    private fun page(path: String, html: String): String {
        pages[path] = html
        if (!started) {
            server.start()
            started = true
        }
        return "http://127.0.0.1:${server.address.port}$path"
    }

    private fun context(url: String) = ImageDownloadRunnable.Context(
        ImageEntity(url = url, thumbUrl = "", host = 0, index = 0, postEntityId = 1),
        Settings(),
        object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) = Unit
            override fun onProgress(image: ImageEntity) = Unit
            override fun onFinished(image: ImageEntity) = Unit
        },
    )
}
