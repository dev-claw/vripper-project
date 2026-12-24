package me.vripper.utilities

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExtensionsTest {

    @Test
    fun `formats byte counts`() {
        assertEquals("? Bytes", (-1L).formatSI())
        assertEquals("0 Bytes", 0L.formatSI())
        assertEquals("1023 Bytes", 1023L.formatSI())
        assertEquals("1.0 KiB", 1024L.formatSI())
        assertEquals("1.5 KiB", 1536L.formatSI())
        assertEquals("1.0 MiB", (1024L * 1024).formatSI())
        assertEquals("1.0 GiB", (1024L * 1024 * 1024).formatSI())
    }

    @Test
    fun `computes sha-256 hex digests`() {
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            "hello".hash256(),
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            "".hash256(),
        )
    }

    @Test
    fun `extracts the base url`() {
        assertEquals("https://example.com", "https://example.com/path/to/page?x=1".extractBaseUrl())
        assertEquals("http://example.com:8080", "http://example.com:8080".extractBaseUrl())
        assertEquals("plain text", "plain text".extractBaseUrl())
    }

    @Test
    fun `formats exceptions with stack trace`() {
        val formatted = IllegalStateException("broken", RuntimeException("root")).formatToString()

        assertTrue(formatted.contains("IllegalStateException: broken"))
        assertTrue(formatted.contains("Caused by: java.lang.RuntimeException: root"))
        assertTrue(formatted.contains("\tat "))
    }
}
