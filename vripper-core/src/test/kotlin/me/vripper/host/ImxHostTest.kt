package me.vripper.host

import me.vripper.exception.HostException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ImxHostTest {

    private val page = "https://imx.to/i/abc123"
    private val direct = "https://image.imx.to/u/i/2026/12/13/abc123.jpg"
    private val pageLink = "https://imx.to/i/abc123"

    private fun link(thumb: String) = ImxHost.findPattern(thumb, pageLink)

    @Test
    fun `thumb patterns map to the legacy image url`() {
        listOf(
            "https://image.imx.to/u/t/2026/12/13/abc123.jpg",
            "http://image.imx.to/u/t/2026/12/13/abc123.jpg",
            "https://imx.to/u/t/2026/12/13/abc123.jpg",
            "https://t.imx.to/t/2026/12/13/abc123.jpg",
            "https://imx.to/upload/small/2026/12/13/abc123.jpg",
            "https://i.imx.to/t/2026/12/13/abc123.jpg",
            "https://image.imx.to/u/i/2026/12/13/abc123.jpg",
        ).forEach {
            val l = link(it)
            assertEquals(direct, l.imageUrl, it)
            assertEquals(page, l.pageUrl, it)
        }
    }

    @Test
    fun `full size thumb url yields a thumb url`() {
        assertEquals(
            "https://image.imx.to/u/t/2026/12/13/abc123.jpg",
            link("https://image.imx.to/u/i/2026/12/13/abc123.jpg").thumbUrl
        )
    }

    @Test
    fun `unknown pattern is rejected`() {
        assertThrows(HostException::class.java) { link("https://example.com/x.jpg") }
    }
}
