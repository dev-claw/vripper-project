package me.vripper.utilities

import com.sun.net.httpserver.HttpServer
import me.vripper.exception.DownloadException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path

class ApplicationPropertiesTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `resolves base directory for portable and desktop platforms`() {
        assertEquals("/work", ApplicationProperties.resolveBaseDir(true, "Linux", "/work", "/home/user"))
        assertEquals("/home/user", ApplicationProperties.resolveBaseDir(false, "Windows 11", "/work", "/home/user"))
        assertEquals("/home/user/.config", ApplicationProperties.resolveBaseDir(false, "Linux", "/work", "/home/user"))
        assertEquals("/home/user/.config", ApplicationProperties.resolveBaseDir(false, "Mac OS X", "/work", "/home/user"))
        assertEquals("/work", ApplicationProperties.resolveBaseDir(false, "FreeBSD", "/work", "/home/user"))
        assertEquals("/work", ApplicationProperties.resolveBaseDir(false, null, "/work", null))
        assertEquals("", ApplicationProperties.resolveBaseDir(true, "Linux", null, "/home/user"))
    }

    @Test
    fun `reads first line overrides and falls back to defaults for missing or empty files`() {
        assertEquals(ApplicationProperties.DEFAULT_USER_AGENT, ApplicationProperties.readUserAgent(tempDir))
        assertEquals(
            ApplicationProperties.DEFAULT_IMX_SUBDOMAINS.split(",").toSet(),
            ApplicationProperties.readImxSubdomains(tempDir),
        )

        val userAgentFile = tempDir.resolve("user-agent.txt")
        val subdomainsFile = tempDir.resolve("imx-subdomains.txt")
        Files.writeString(userAgentFile, "")
        Files.writeString(subdomainsFile, "")

        assertEquals(ApplicationProperties.DEFAULT_USER_AGENT, ApplicationProperties.readUserAgent(tempDir))
        assertEquals(
            ApplicationProperties.DEFAULT_IMX_SUBDOMAINS.split(",").toSet(),
            ApplicationProperties.readImxSubdomains(tempDir),
        )

        Files.writeString(userAgentFile, "Custom Agent/1.0\nIgnored line\n")
        Files.writeString(subdomainsFile, "a.imx.to,b.imx.to\nignored\n")

        assertEquals("Custom Agent/1.0", ApplicationProperties.readUserAgent(tempDir))
        assertEquals(setOf("a.imx.to", "b.imx.to"), ApplicationProperties.readImxSubdomains(tempDir))
    }

    @Test
    fun `exposes configured imx subdomains and release URL constant`() {
        assertTrue(ApplicationProperties.IMX_SUBDOMAINS.isNotEmpty())
        assertTrue(ApplicationProperties.RELEASE_URL.startsWith("https://api.github.com/"))
    }

    @Test
    fun `compares semantic versions when both values are parseable`() {
        assertTrue(ApplicationProperties.isNewerVersion("7.5.0", "7.4.1"))
        assertTrue(ApplicationProperties.isNewerVersion("7.4.10", "7.4.9"))
        assertTrue(ApplicationProperties.isNewerVersion("v8", "7.9.9"))
        assertFalse(ApplicationProperties.isNewerVersion("7.4.1", "7.5.0"))
        assertFalse(ApplicationProperties.isNewerVersion("7.5.0", "7.5.0"))
        assertFalse(ApplicationProperties.isNewerVersion("8.0.0-nightly.1", "8.0.0"))
    }

    @Test
    fun `falls back to string comparison for non-semantic versions`() {
        assertTrue(ApplicationProperties.isNewerVersion("release-2", "release-1"))
        assertFalse(ApplicationProperties.isNewerVersion("release-1", "release-2"))
        assertFalse(ApplicationProperties.isNewerVersion("same", "same"))
    }

    @Test
    fun `latestVersion reads stable release and ignores prerelease, draft and nightly tags`() {
        val responses = ArrayDeque(
            listOf(
                200 to """{"tag_name":"v7.5.0"}""",
                200 to """{"tag_name":"v7.6.0","prerelease":true}""",
                200 to """{"tag_name":"v7.7.0","draft":true}""",
                200 to """{"tag_name":"v7.8.0-nightly.1"}""",
            )
        )
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/release") { exchange ->
            val (status, body) = responses.removeFirst()
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/release"

            assertEquals("v7.5.0", ApplicationProperties.latestVersion(url))
            assertNull(ApplicationProperties.latestVersion(url))
            assertNull(ApplicationProperties.latestVersion(url))
            assertNull(ApplicationProperties.latestVersion(url))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `latestVersion rejects non-success responses`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/release") { exchange ->
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        server.start()
        try {
            val error = assertThrows(DownloadException::class.java) {
                ApplicationProperties.latestVersion("http://127.0.0.1:${server.address.port}/release")
            }
            assertTrue(error.message!!.contains("Unexpected response code '503'"))
        } finally {
            server.stop(0)
        }
    }
}
