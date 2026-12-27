package me.vripper.host

import com.sun.net.httpserver.HttpServer
import me.vripper.entities.ImageEntity
import me.vripper.exception.HostException
import me.vripper.model.Settings
import me.vripper.services.HTTPService
import me.vripper.services.download.ImageDownloadReporter
import me.vripper.services.download.ImageDownloadRunnable
import me.vripper.utilities.XpathUtils
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.w3c.dom.Node
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import javax.xml.xpath.XPath
import javax.xml.xpath.XPathExpression

class HostXpathFailureTest {

    private lateinit var server: HttpServer
    private lateinit var httpService: HTTPService
    private lateinit var url: String
    private lateinit var savedXPath: XPath
    private var started = false

    @BeforeEach
    fun setUp() {
        HTTPService.cookieStore.clear()
        savedXPath = XpathUtils.xpath
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val bytes = "<html><body><p>fixture</p></body></html>".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        started = true
        url = "http://127.0.0.1:${server.address.port}/page"
        httpService = HTTPService().also { it.buildClientBuilder() }
    }

    @AfterEach
    fun tearDown() {
        XpathUtils.xpath = savedXPath
        httpService.closeClient()
        HTTPService.cookieStore.clear()
        if (started) {
            server.stop(0)
        }
    }

    @Test
    fun `hosts wrap xpath evaluation failures in host exceptions`() {
        installAlwaysThrowingXPath()

        val calls: List<Pair<Host, String>> = listOf(
            ImageBamHost(httpService) to url,
            AcidimgHost(httpService) to url,
            PixxxelsHost(httpService) to url,
            ImageVenueHost(httpService) to url,
            ImageZillaHost(httpService) to url,
            DPicMeHost(httpService) to url,
            TurboImageHost(httpService) to url,
            ViprImHost(httpService) to url,
            PixhostHost(httpService) to url,
            PixRouteHost(httpService) to url,
            PimpandhostHost(httpService) to url.replace("http://", "HTTP://"),
            ImgboxHost(httpService) to url,
            ImgSpiceHost(httpService) to url,
            ImageTwistHost(httpService) to url,
        )

        calls.forEach { (host, target) ->
            assertThrows(HostException::class.java, { host.resolve(context(target)) }, host.hostName)
        }
    }

    @Test
    fun `hosts wrap failures on the second xpath lookup in host exceptions`() {
        installSequentialXPath(null, IllegalStateException("second xpath failure"))
        assertThrows(HostException::class.java) { ImageBamHost(httpService).resolve(context(url)) }

        installSequentialXPath(null, IllegalStateException("second xpath failure"))
        assertThrows(HostException::class.java) { ImageVenueHost(httpService).resolve(context(url)) }

        installSequentialXPath(null, IllegalStateException("second xpath failure"))
        assertThrows(HostException::class.java) { AcidimgHost(httpService).resolve(context(url)) }

        installSequentialXPath(nodeProxy(), IllegalStateException("second xpath failure"))
        assertThrows(HostException::class.java) { PixxxelsHost(httpService).resolve(context(url)) }
    }

    @Test
    fun `hosts wrap unexpected attribute failures`() {
        installSequentialXPath(null, throwingAttributesNode())
        assertThrows(HostException::class.java) { ImageBamHost(httpService).resolve(context(url)) }

        installSequentialXPath(throwingAttributesNode())
        assertThrows(HostException::class.java) { DPicMeHost(httpService).resolve(context(url)) }
    }

    private fun installAlwaysThrowingXPath() {
        val expression = Proxy.newProxyInstance(
            HostXpathFailureTest::class.java.classLoader,
            arrayOf(XPathExpression::class.java),
        ) { _, method, _ ->
            if (method.name == "evaluate") {
                throw IllegalStateException("xpath failure")
            }
            null
        } as XPathExpression
        XpathUtils.xpath = Proxy.newProxyInstance(
            HostXpathFailureTest::class.java.classLoader,
            arrayOf(XPath::class.java),
        ) { _, method, _ ->
            if (method.name == "compile") expression else null
        } as XPath
    }

    private fun installSequentialXPath(vararg results: Any?) {
        val queue = results.toMutableList()
        val expression = Proxy.newProxyInstance(
            HostXpathFailureTest::class.java.classLoader,
            arrayOf(XPathExpression::class.java),
        ) { _, method, _ ->
            if (method.name == "evaluate") {
                val result = if (queue.isEmpty()) null else queue.removeAt(0)
                if (result is Throwable) {
                    throw result
                }
                result
            } else {
                null
            }
        } as XPathExpression
        XpathUtils.xpath = Proxy.newProxyInstance(
            HostXpathFailureTest::class.java.classLoader,
            arrayOf(XPath::class.java),
        ) { _, method, _ ->
            if (method.name == "compile") expression else null
        } as XPath
    }

    private fun nodeProxy(): Node = Proxy.newProxyInstance(
        HostXpathFailureTest::class.java.classLoader,
        arrayOf(Node::class.java),
    ) { _, _, _ -> null } as Node

    private fun throwingAttributesNode(): Node = Proxy.newProxyInstance(
        HostXpathFailureTest::class.java.classLoader,
        arrayOf(Node::class.java),
    ) { _, method, _ ->
        if (method.name == "getAttributes") {
            throw IllegalStateException("attribute failure")
        }
        null
    } as Node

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
