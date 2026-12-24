package me.vripper.tasks

import me.vripper.exception.VripperException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SharedSecurityTokenTest {
    @Test
    fun `fetches once and reuses while fresh`() {
        var now = 0L
        val t = SharedSecurityToken(maxAgeMillis = 1000, clock = { now })
        assertEquals("a", t.current { "a" })
        now = 999
        assertEquals("a", t.current { fail("no fetch expected") })
    }

    @Test
    fun `fetches again once expired`() {
        var now = 0L
        val t = SharedSecurityToken(maxAgeMillis = 1000, clock = { now })
        t.current { "a" }
        now = 1000
        assertEquals("b", t.current { "b" })
    }

    @Test
    fun `refresh replaces dead token`() {
        val t = SharedSecurityToken()
        t.current { "old" }
        assertEquals("new", t.refresh("old") { "new" })
        assertEquals("new", t.current { fail("no fetch expected") })
    }

    @Test
    fun `concurrent callers trigger a single refresh`() {
        val t = SharedSecurityToken()
        t.current { "old" }
        val fetches = AtomicInteger()
        val n = 8
        val pool = Executors.newFixedThreadPool(n)
        val start = CountDownLatch(1)
        val aboutToRefresh = CountDownLatch(n)
        val fetchStarted = CountDownLatch(1)
        val releaseFetch = CountDownLatch(1)
        val futures = (1..n).map {
            pool.submit<String> {
                start.await()
                aboutToRefresh.countDown()
                t.refresh("old") {
                    fetches.incrementAndGet()
                    fetchStarted.countDown()
                    assertTrue(releaseFetch.await(5, TimeUnit.SECONDS))
                    "new"
                }
            }
        }
        try {
            start.countDown()
            assertTrue(aboutToRefresh.await(5, TimeUnit.SECONDS))
            assertTrue(fetchStarted.await(5, TimeUnit.SECONDS))
            releaseFetch.countDown()
            futures.forEach { assertEquals("new", it.get(5, TimeUnit.SECONDS)) }
            assertEquals(1, fetches.get())
        } finally {
            releaseFetch.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `thanks counts only when the reply names the user`() {
        assertTrue(SharedSecurityToken.confirmsThanks("<a href=\"member.php?u=1\">SomeUser</a>", "someuser"))
        assertFalse(SharedSecurityToken.confirmsThanks("", "someuser"))
        assertFalse(SharedSecurityToken.confirmsThanks("<a>Other</a>", "someuser"))
        assertFalse(SharedSecurityToken.confirmsThanks("anything", " "))
        assertTrue(SharedSecurityToken.confirmsThanks("<a href=\"member.php?u=2\">Al</a>", "al"))
        assertFalse(SharedSecurityToken.confirmsThanks("You have already thanked this post", "al"))
    }

    @Test
    fun `thanks confirmation ignores html attributes and hyphenated names`() {
        assertFalse(SharedSecurityToken.confirmsThanks("<a href=\"member.php?u=1\">Other</a>", "member"))
        assertFalse(SharedSecurityToken.confirmsThanks("<a href=\"member.php?u=1\">Al-2</a>", "al"))
        assertTrue(SharedSecurityToken.confirmsThanks("<a href=\"member.php?u=1\">Al</a>", "al"))
    }

    @Test
    fun `thanks confirmation decodes html entities in the username`() {
        assertTrue(SharedSecurityToken.confirmsThanks("<a>O&#039;Brien</a>", "O'Brien"))
        assertTrue(SharedSecurityToken.confirmsThanks("<a>O&#39;Brien</a>", "O'Brien"))
        assertTrue(SharedSecurityToken.confirmsThanks("<a>AT&amp;T</a>", "AT&T"))
        assertTrue(SharedSecurityToken.confirmsThanks("<a>&#x41;l</a>", "Al"))
    }

    @Test
    fun `empty reply means already thanked`() {
        assertTrue(SharedSecurityToken.isAlreadyThankedReply(""))
        assertTrue(SharedSecurityToken.isAlreadyThankedReply(" \n"))
        assertFalse(SharedSecurityToken.isAlreadyThankedReply("<div>thanks</div>"))
    }

    @Test
    fun `dead token detection`() {
        assertTrue(SharedSecurityToken.isDeadTokenResponse(500, ""))
        assertTrue(SharedSecurityToken.isDeadTokenResponse(200, "Invalid security token"))
        assertFalse(SharedSecurityToken.isDeadTokenResponse(200, "<ok/>"))
        assertFalse(SharedSecurityToken.isDeadTokenResponse(404, "not found"))
        assertFalse(SharedSecurityToken.isDeadTokenResponse(502, ""))
    }

    @Test
    fun `extracts token from commented script block`() {
        val html = """
            <html><head><script type="text/javascript">
            <!--
                var SESSIONURL = "";
                var SECURITYTOKEN = "1700000000-0123456789abcdef0123456789abcdef01234567";
                var LOGGEDIN = 1 > 0 ? true : false;
            // -->
            </script></head></html>
        """.trimIndent()
        assertEquals(
            "1700000000-0123456789abcdef0123456789abcdef01234567",
            SharedSecurityToken.extractFromPage(html)
        )
    }

    @Test
    fun `guest empty or missing token is a failure`() {
        assertThrows(VripperException::class.java) { SharedSecurityToken.extractFromPage("var SECURITYTOKEN = \"guest\";") }
        assertThrows(VripperException::class.java) { SharedSecurityToken.extractFromPage("var SECURITYTOKEN = \"\";") }
        assertThrows(VripperException::class.java) { SharedSecurityToken.extractFromPage("<html></html>") }
    }
}
