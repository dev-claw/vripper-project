package me.vripper.host

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HostHelperMethodsTest {

    @Test
    fun `appends query parameters to pimpandhost urls`() {
        val host = PimpandhostHost()

        assertEquals(
            "https://pimpandhost.com/image/123.html?size=original",
            host.appendUri("https://pimpandhost.com/image/123.html", "size=original"),
        )
        assertEquals(
            "https://pimpandhost.com/image/123.html?foo=bar&size=original",
            host.appendUri("https://pimpandhost.com/image/123.html?foo=bar", "size=original"),
        )
        assertEquals(
            "https://pimpandhost.com/image/123.html?size=original#frag",
            host.appendUri("https://pimpandhost.com/image/123.html#frag", "size=original"),
        )
    }

    @Test
    fun `extracts imx image ids from urls`() {
        val host = ImxHost()

        assertEquals("abc123", host.extractId("https://imx.to/img-abc123.jpg"))
        assertEquals("12345", host.extractId("https://imx.to/12345"))
        assertEquals("name", host.extractId("https://imx.to/path/img-name.png?token=1"))
    }
}
