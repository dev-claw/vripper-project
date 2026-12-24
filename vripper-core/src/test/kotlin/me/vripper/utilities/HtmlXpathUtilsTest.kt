package me.vripper.utilities

import me.vripper.exception.XpathException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class HtmlXpathUtilsTest {

    @Test
    fun `cleans html from text and streams`() {
        val html = "<html><body><div id='target'>value</div><p class='item'>one</p><p class='item'>two</p></body></html>"

        val fromText = HtmlUtils.clean(html)
        val fromStream = HtmlUtils.clean(ByteArrayInputStream(html.toByteArray()))

        assertEquals("value", XpathUtils.getAsNode(fromText, "//div[@id='target']")!!.textContent)
        assertEquals("value", XpathUtils.getAsNode(fromStream, "//div[@id='target']")!!.textContent)
        assertEquals(2, XpathUtils.getAsNodeList(fromText, "//p[@class='item']").length)
    }

    @Test
    fun `returns null when a node does not match`() {
        val document = HtmlUtils.clean("<html><body><div id='target'>value</div></body></html>")

        assertNull(XpathUtils.getAsNode(document, "//div[@id='missing']"))
    }

    @Test
    fun `wraps invalid xpath expressions`() {
        val document = HtmlUtils.clean("<html><body></body></html>")

        assertThrows(XpathException::class.java) {
            XpathUtils.getAsNode(document, "//*[")
        }
        assertThrows(XpathException::class.java) {
            XpathUtils.getAsNodeList(document, "//*[")
        }
        assertThrows(XpathException::class.java) {
            XpathUtils.getAsNode(document, null)
        }
    }
}
