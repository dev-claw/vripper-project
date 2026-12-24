package me.vripper.vgapi

import com.sun.net.httpserver.HttpServer
import me.vripper.exception.PostParseException
import me.vripper.host.HostRegistry
import me.vripper.host.ImgboxHost
import me.vripper.host.ImgSpiceHost
import me.vripper.services.FullServiceTestFixture
import me.vripper.services.RetryPolicyService
import me.vripper.services.VGAuthService
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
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

class VgApiParsersTest {

    private lateinit var fixture: FullServiceTestFixture
    private lateinit var server: HttpServer
    private lateinit var feedClient: FeedClient
    private lateinit var parserFactory: VgApiParserFactory
    private val queries = CopyOnWriteArrayList<String>()
    private val hostRegistry = HostRegistry(listOf(ImgboxHost(), ImgSpiceHost()))
    private val retryPolicyService = RetryPolicyService().apply { maxAttempts = 1 }

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        val auth = VGAuthService(
            cm = fixture.httpService,
            eventBus = me.vripper.event.EventBus,
            taskService = fixture.taskService,
            settingsService = fixture.settingsService,
        )
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/feed") { exchange ->
            val query = exchange.requestURI.rawQuery.orEmpty()
            queries.add(query)
            val body = when {
                query.contains("postid=55") -> POST_XML
                query.contains("subscriptions=1") -> SUBSCRIPTIONS_XML
                query.contains("since=100") -> PAGE_TWO_XML
                query.contains("threadid=200") -> ERROR_XML
                query.contains("threadid=300") -> MALFORMED_XML
                else -> PAGE_ONE_XML
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        feedClient = FeedClient(
            fixture.httpService,
            auth,
            "http://127.0.0.1:${server.address.port}/feed",
        )
        parserFactory = VgApiParserFactory(retryPolicyService, feedClient, fixture.taskService, hostRegistry)
    }

    @AfterEach
    fun tearDown() {
        runCatching { server.stop(0) }
        fixture.close()
    }

    @Test
    fun `thread lookup parser collects pages and aggregates posts`() {
        val parser = parserFactory.threadLookup("https://proxy.example", threadId = 100)

        val result = parser.parse()

        assertEquals("", result.error)
        assertEquals(100L, result.threadId)
        assertEquals(2, result.postItemList.size)
        assertEquals(listOf(10L, 11L), result.postItemList.map { it.postId })
        assertEquals(3, result.summaryImages)
        assertEquals(999L, result.pagerAfter)
        assertEquals(0L, result.pagerNextAfter)
        assertTrue(!result.pagerMore)
        assertEquals(2, result.pagerPagePosts)
        assertEquals(setOf("since", "etag"), result.apiFeatures)
        assertEquals(2, queries.size)
        assertTrue(queries[0].contains("limit=500"))
        assertTrue(!queries[0].contains("since="))
        assertTrue(queries[1].contains("since=100"))
    }

    @Test
    fun `thread lookup metadata requests a single page`() {
        val parser = parserFactory.threadLookup("https://proxy.example", threadId = 100, since = 50)

        val result = parser.parseMetadata()

        assertEquals("", result.error)
        assertEquals(1, result.postItemList.size)
        assertEquals(1, queries.size)
        assertTrue(queries.single().contains("since=50"))
        assertTrue(queries.single().contains("limit=1"))
    }

    @Test
    fun `thread lookup returns protocol errors from service and throws on malformed xml`() {
        val errorResult = parserFactory.threadLookup("https://proxy.example", threadId = 200).parse()
        assertEquals("rate limited", errorResult.error)
        assertEquals("auth", errorResult.errorType)

        assertThrows(PostParseException::class.java) {
            parserFactory.threadLookup("https://proxy.example", threadId = 300).parse()
        }
    }

    @Test
    fun `thread lookup wraps transport failures in PostParseException`() {
        server.removeContext("/feed")
        server.createContext("/feed") { exchange ->
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }

        assertThrows(PostParseException::class.java) {
            parserFactory.threadLookup("https://proxy.example", threadId = 100).parse()
        }
        assertThrows(PostParseException::class.java) {
            parserFactory.threadLookup("https://proxy.example", threadId = 100).parseMetadata()
        }
    }

    @Test
    fun `post lookup parser parses single post and validates requested thread`() {
        val result = parserFactory.postLookup("https://proxy.example", threadId = 100, postId = 55).parse()

        assertNotNull(result)
        assertEquals("", result!!.error)
        assertEquals(listOf(55L), result.postItemList.map { it.postId })
        assertEquals("Post 55", result.postItemList.single().title)
        val query = queries.single()
        assertTrue(query.contains("postid=55"))
        assertTrue(!query.contains("threadid="))
    }

    @Test
    fun `post lookup parser reports mismatched thread and wraps malformed responses`() {
        val mismatch = parserFactory.postLookup("https://proxy.example", threadId = 999, postId = 55).parse()

        assertNotNull(mismatch)
        assertEquals("Response thread id 100 does not match requested 999", mismatch!!.error)
        assertEquals("protocol", mismatch.errorType)

        server.removeContext("/feed")
        server.createContext("/feed") { exchange ->
            val bytes = MALFORMED_XML.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        assertThrows(PostParseException::class.java) {
            parserFactory.postLookup("https://proxy.example", threadId = 100, postId = 55).parse()
        }
    }

    @Test
    fun `subscriptions parser parses list and protocol errors`() {
        val result = parserFactory.subscriptions("https://proxy.example").parse()

        assertEquals("", result.error)
        assertEquals(2, result.apiVersion)
        assertEquals(2, result.threadItemList.size)
        assertEquals(listOf(7L, 8L), result.threadItemList.map { it.threadId })
        assertEquals(6, result.threadItemList[0].summaryPosts)
        assertTrue(queries.single().contains("subscriptions=1"))

        server.removeContext("/feed")
        server.createContext("/feed") { exchange ->
            val bytes = ERROR_OR_MALFORMED_SUBSCRIPTIONS_XML.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        val error = parserFactory.subscriptions("https://proxy.example").parse()
        assertEquals("protocol", error.errorType)
        assertTrue(error.error.contains("missing subscriptions"))
    }

    @Test
    fun `subscriptions parser wraps malformed xml and transport failures`() {
        server.removeContext("/feed")
        server.createContext("/feed") { exchange ->
            val bytes = MALFORMED_XML.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        assertThrows(PostParseException::class.java) {
            parserFactory.subscriptions("https://proxy.example").parse()
        }

        server.removeContext("/feed")
        server.createContext("/feed") { exchange ->
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }
        assertThrows(PostParseException::class.java) {
            parserFactory.subscriptions("https://proxy.example").parse()
        }
    }

    @Test
    fun `collectThreadPages stops on error after collecting pages`() {
        var calls = 0
        val result = collectThreadPages(threadId = 100, since = 0) { _, _ ->
            calls++
            if (calls == 1) {
                threadItem(
                    posts = listOf(postItem(10)),
                    pagerMore = true,
                    pagerNextAfter = 50,
                )
            } else {
                threadItem(
                    error = "page failed",
                    errorType = "server",
                    pagerMore = true,
                    pagerNextAfter = 100,
                )
            }
        }

        assertEquals(2, calls)
        assertEquals("page failed", result.error)
        assertEquals("server", result.errorType)
        assertEquals(listOf(10L), result.postItemList.map { it.postId })
        assertEquals(1, result.pagerPagePosts)
        assertTrue(!result.pagerMore)
    }

    @Test
    fun `collectThreadPages returns first page error unchanged`() {
        val result = collectThreadPages(threadId = 100, since = 0) { _, _ ->
            threadItem(error = "failed", errorType = "auth")
        }

        assertEquals("failed", result.error)
        assertEquals("auth", result.errorType)
    }

    @Test
    fun `collectThreadPages rejects non advancing pagination`() {
        val result = collectThreadPages(threadId = 100, since = 50) { _, _ ->
            threadItem(
                posts = listOf(postItem(10)),
                pagerMore = true,
                pagerNextAfter = 50,
            )
        }

        assertEquals("Paging did not advance past post 50 for thread 100", result.error)
        assertEquals("paging", result.errorType)
        assertEquals(1, result.pagerPagePosts)
    }

    @Test
    fun `collectThreadPages stops at page limit`() {
        var page = 0
        val result = collectThreadPages(threadId = 100, since = 0) { _, _ ->
            page++
            threadItem(
                posts = listOf(postItem(page.toLong())),
                pagerMore = true,
                pagerNextAfter = page.toLong(),
            )
        }

        assertEquals(1000, page)
        assertEquals("Thread 100 exceeded 1000 pages", result.error)
        assertEquals("paging", result.errorType)
        assertEquals(1000, result.postItemList.size)
        assertEquals(1000, result.pagerPagePosts)
    }

    @Test
    fun `collectThreadPages returns single page summary and all posts`() {
        val result = collectThreadPages(threadId = 100, since = 0) { _, _ ->
            threadItem(
                posts = listOf(postItem(10), postItem(11)),
                pagerAfter = 5,
                pagerMore = false,
            )
        }

        assertEquals("", result.error)
        assertEquals(listOf(10L, 11L), result.postItemList.map { it.postId })
        assertEquals(2, result.summaryImages)
        assertEquals(5, result.pagerAfter)
        assertTrue(!result.pagerMore)
    }

    private fun threadItem(
        posts: List<PostItem> = emptyList(),
        error: String = "",
        errorType: String = "",
        pagerAfter: Long = 0,
        pagerNextAfter: Long = 0,
        pagerMore: Boolean = false,
    ) = ThreadItem(
        threadId = 100,
        title = "Thread",
        securityToken = "token",
        forum = "Forum",
        postItemList = posts,
        error = error,
        errorType = errorType,
        pagerAfter = pagerAfter,
        pagerNextAfter = pagerNextAfter,
        pagerMore = pagerMore,
    )

    private fun postItem(id: Long) = PostItem(
        threadId = 100,
        threadTitle = "Thread",
        postId = id,
        number = 1,
        title = "Post $id",
        imageCount = 1,
        url = "https://proxy.example/threads/100?p=$id",
        hosts = listOf("imgbox" to 1),
        securityToken = "token",
        forum = "Forum",
        imageItemList = emptyList(),
    )

    private companion object {
        private val PAGE_ONE_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <user hash="token" />
                <forum title="Forum" id="5" />
                <thread id="100" title="Thread" starter="Starter" starterid="3" created="now" lastpostid="999" replycount="1" />
                <post id="10" number="1" title="" author="Author" userid="4" date="today" edited="yesterday">
                    <image type="linked" thumb_url="https://thumbs.example/a.jpg" main_url="https://imgbox.com/a" host="imgbox.com" duplicate="0" />
                </post>
                <summary posts="2" images="2" newest_postid="999" />
                <pager after="999" next_after="100" more="1" limit="500" page_posts="1" />
                <api version="2" features="since, etag" />
            </images>
        """.trimIndent()

        private val PAGE_TWO_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <thread id="100" title="Thread" lastpostid="1000" />
                <post id="11" number="2" title="Post 11" author="Author" userid="4">
                    <image type="directlinked" thumb_url="https://thumbs.example/b.jpg" main_url="https://imgspice.com/b" host="imgspice.com" />
                    <image type="linked" thumb_url="https://thumbs.example/c.jpg" main_url="https://imgbox.com/c" host="imgbox.com" />
                </post>
                <pager after="1000" next_after="0" more="0" limit="500" page_posts="1" />
                <api version="2" features="since, etag" />
            </images>
        """.trimIndent()

        private val POST_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <user hash="token" />
                <forum title="Forum" id="5" />
                <thread id="100" title="Thread" />
                <post id="55" number="1" title="Post 55" author="Author" userid="4">
                    <image type="linked" thumb_url="https://thumbs.example/a.jpg" main_url="https://imgbox.com/a" host="imgbox.com" />
                </post>
                <api version="2" features="" />
            </images>
        """.trimIndent()

        private val SUBSCRIPTIONS_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <subscriptions count="2">
                    <thread id="7" title="One" lastpostid="70" replycount="5" forum="Forum" forumid="5" />
                    <thread id="8" title="Two" lastpostid="80" replycount="1" forum="Forum" forumid="5" />
                </subscriptions>
                <api version="2" features="subscriptions" />
            </images>
        """.trimIndent()

        private val ERROR_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <error type="auth" details="rate limited" />
            </images>
        """.trimIndent()

        private val ERROR_OR_MALFORMED_SUBSCRIPTIONS_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <api version="2" features="" />
            </images>
        """.trimIndent()

        private val MALFORMED_XML = "<images><unclosed></images>"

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
