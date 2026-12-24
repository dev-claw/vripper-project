package me.vripper.vgapi

import me.vripper.host.HostRegistry
import me.vripper.host.ImgboxHost
import me.vripper.host.ImgSpiceHost
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory

class VgApiResponseHandlerEdgeCasesTest {

    @Test
    fun `filters unsupported, duplicate and thumbnail images`() {
        val handler = ThreadLookupAPIResponseHandler(
            "https://proxy.example",
            hostRegistry = HostRegistry(listOf(ImgboxHost(), ImgSpiceHost())),
        )
        parse(THREAD_XML, handler)
        val result = handler.result

        assertEquals("", result.error)
        assertEquals("12345", result.securityToken)
        assertEquals("Forum", result.forum)
        assertEquals(999L, result.newestPostId)
        assertEquals(setOf("since", "etag", "metadata"), result.apiFeatures)

        val post = result.postItemList.single()
        assertEquals(10L, post.postId)
        assertEquals("Thread", post.title)
        assertEquals(2, post.imageCount)
        assertEquals(setOf("imgbox" to 1, "imgspice" to 1), post.hosts.toSet())
        assertEquals(
            listOf(
                "https://imgbox.com/a" to "",
                "https://imgspice.com/b" to "https://thumbs.example/b.jpg",
            ),
            post.imageItemList.map { it.mainLink to it.thumbLink },
        )
        assertEquals(listOf("imgbox", "imgspice"), post.imageItemList.map { it.host.hostName })
        assertEquals(
            setOf(
                "https://imgbox.com/a",
                "https://imgspice.com/b",
                "https://unknown.example/c",
                "https://imgbox.com/dup",
            ),
            handler.seenLinks(),
        )
    }

    @Test
    fun `parses subscriptions edge cases with defaults`() {
        val handler = SubscriptionsAPIResponseHandler("https://proxy.example/")
        parse(SUBSCRIPTIONS_XML, handler)
        val result = handler.result

        assertEquals("", result.error)
        assertEquals(2, result.apiVersion)
        assertEquals(setOf("subscriptions", "metadata"), result.apiFeatures)
        assertEquals(1, result.threadItemList.size)

        val thread = result.threadItemList.single()
        assertEquals(7L, thread.threadId)
        assertEquals("", thread.securityToken)
        assertEquals(-1L, thread.starterId)
        assertEquals(0, thread.views)
        assertEquals(0, thread.summaryPosts)
        assertEquals(0L, thread.newestPostId)
        assertEquals(true, thread.open)
        assertEquals(true, thread.sticky)
        assertEquals("https://proxy.example/threads/7", thread.url)
        assertTrue(thread.postItemList.isEmpty())
    }

    private fun parse(xml: String, handler: org.xml.sax.helpers.DefaultHandler) {
        ByteArrayInputStream(xml.toByteArray()).use {
            SAXParserFactory.newInstance().newSAXParser().parse(it, handler)
        }
    }

    private companion object {
        private val THREAD_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <user hash="12345" />
                <forum title="Forum" id="5" />
                <thread id="100" title="Thread" starter="Starter" starterid="3" created="now" lastpostid="999" replycount="1" />
                <post id="10" number="1" title="" author="Author" userid="4" date="today" edited="yesterday">
                    <image type="directlinked" thumb_url="https://thumbs.example/a.jpg" main_url="http://imgbox.com/a" host="imgbox.com" duplicate="0" />
                    <image type="linked" thumb_url="https://thumbs.example/b.jpg" main_url="https://imgspice.com/b" host="UNKNOWN" duplicate="0" />
                    <image type="linked" thumb_url="https://thumbs.example/c.jpg" main_url="https://unknown.example/c" host="unknown.example" duplicate="0" />
                    <image type="linked" thumb_url="https://thumbs.example/d.jpg" main_url="https://imgbox.com/dup" host="imgbox.com" duplicate="1" />
                    <image type="thumbnail" thumb_url="https://thumbs.example/e.jpg" main_url="https://imgbox.com/thumb" host="imgbox.com" />
                </post>
                <post id="11" number="2">
                    <image type="linked" main_url="https://unknown.example/c" host="unknown.example" />
                </post>
                <summary posts="0" images="0" newest_postid="0" />
                <api version="2" features=" since , etag ,, metadata " />
            </images>
        """.trimIndent()

        private val SUBSCRIPTIONS_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <images>
                <user hash="x" />
                <subscriptions count="2">
                    <thread id="-1" title="Ignored" />
                    <thread id="7" title="T" lastpostid="0" replycount="5" views="bad" starterid="bad" open="" sticky="yes" forum="Forum" forumid="5" />
                </subscriptions>
                <api version="2" features=" subscriptions , metadata ,, " />
            </images>
        """.trimIndent()
    }
}
