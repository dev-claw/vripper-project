package me.vripper.utilities

import me.vripper.model.PostIdentifier
import me.vripper.model.ThreadIdentifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ViperLinkParserTest {

    private val proxies = listOf("https://vipergirls.to", "https://planetviper.club")

    @Test
    fun `classifies post thread duplicate and invalid lines`() {
        val input = """
            https://vipergirls.to/threads/101?p=5501&viewfull=1#post5501

            https://planetviper.club/threads/103?p=7001&viewfull=1#post7001
            https://vipergirls.to/threads/102
            https://vipergirls.to/threads/101?p=5501&viewfull=1#post5501
            https://example.com/threads/999
            https://vipergirls.to/not-a-thread
        """.trimIndent()

        val parsed = ViperLinkParser.parse(input, proxies)

        assertEquals(6, parsed.lines.size)
        assertEquals(
            listOf(
                ParsedLinkLine.Kind.POST,
                ParsedLinkLine.Kind.POST,
                ParsedLinkLine.Kind.THREAD,
                ParsedLinkLine.Kind.DUPLICATE,
                ParsedLinkLine.Kind.INVALID,
                ParsedLinkLine.Kind.INVALID,
            ),
            parsed.lines.map { it.kind },
        )
        assertEquals(
            listOf(1, 3, 4),
            parsed.lines.filter { it.kind != ParsedLinkLine.Kind.INVALID && it.kind != ParsedLinkLine.Kind.DUPLICATE }
                .map { it.lineNumber })
        val duplicate = parsed.lines[3]
        assertEquals(1, duplicate.duplicateOfLine)
        assertEquals(101L, duplicate.threadId)
        assertEquals(5501L, duplicate.postId)
        assertEquals(ViperLinkParser.INVALID_HOST, parsed.lines[4].invalidReason)
        assertEquals(ViperLinkParser.INVALID_THREAD, parsed.lines[5].invalidReason)

        assertEquals(
            listOf(
                PostIdentifier("https://vipergirls.to", 101, 5501),
                PostIdentifier("https://planetviper.club", 103, 7001),
            ),
            parsed.posts,
        )
        assertEquals(listOf(ThreadIdentifier("https://vipergirls.to", 102)), parsed.threads)
        assertEquals(
            listOf("https://example.com/threads/999", "https://vipergirls.to/not-a-thread"),
            parsed.invalid,
        )
    }

    @Test
    fun `lenient parsing marks overflowing ids invalid instead of throwing`() {
        val input = "https://vipergirls.to/threads/999999999999999999999999999999"

        assertThrows<NumberFormatException> { ViperLinkParser.parse(input, proxies) }

        val parsed = ViperLinkParser.parse(input, proxies, lenient = true)
        assertTrue(parsed.posts.isEmpty())
        assertTrue(parsed.threads.isEmpty())
        assertEquals(ViperLinkParser.INVALID_ID, parsed.lines.single().invalidReason)
    }

    @Test
    fun `blank input yields no rows`() {
        val parsed = ViperLinkParser.parse("  \n\n ", proxies)
        assertTrue(parsed.lines.isEmpty())
        assertTrue(parsed.posts.isEmpty())
        assertTrue(parsed.threads.isEmpty())
        assertTrue(parsed.invalid.isEmpty())
    }
}
