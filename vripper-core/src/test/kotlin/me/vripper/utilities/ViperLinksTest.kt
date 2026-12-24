package me.vripper.utilities

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ViperLinksTest {

    @Test
    fun `builds thread urls and trims trailing slashes`() {
        assertEquals("https://vipergirls.to/threads/123", ViperLinks.threadUrl("https://vipergirls.to", 123))
        assertEquals("https://proxy.example/threads/123", ViperLinks.threadUrl("https://proxy.example/", 123))
        assertEquals("https://proxy.example/threads/123", ViperLinks.threadUrl("https://proxy.example///", 123))
    }

    @Test
    fun `builds post urls`() {
        assertEquals(
            "https://proxy.example/threads/123?p=456&viewfull=1#post456",
            ViperLinks.postUrl("https://proxy.example/", 123, 456),
        )
    }
}
