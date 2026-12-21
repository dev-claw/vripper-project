package me.vripper.utilities

import me.vripper.exception.DownloadException
import me.vripper.exception.HostException
import me.vripper.exception.RateLimitedException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class RateLimitPolicyTest {

    @Test
    fun `parses retry-after seconds and clamps to maximum`() {
        assertEquals(Duration.ofSeconds(5), RateLimitPolicy.parseRetryAfter("5"))
        assertEquals(Duration.ofSeconds(5), RateLimitPolicy.parseRetryAfter(" 5 "))
        assertEquals(Duration.ofSeconds(60), RateLimitPolicy.parseRetryAfter("3600"))
        assertEquals(Duration.ZERO, RateLimitPolicy.parseRetryAfter("0"))
    }

    @Test
    fun `ignores invalid retry-after values`() {
        assertNull(RateLimitPolicy.parseRetryAfter(null))
        assertNull(RateLimitPolicy.parseRetryAfter(""))
        assertNull(RateLimitPolicy.parseRetryAfter("-5"))
        assertNull(RateLimitPolicy.parseRetryAfter("not-a-date"))
    }

    @Test
    fun `parses retry-after http-date`() {
        val now = Instant.parse("2026-12-21T12:00:00Z")
        assertEquals(
            Duration.ofSeconds(30),
            RateLimitPolicy.parseRetryAfter("Mon, 21 Dec 2026 12:00:30 GMT", now),
        )
        assertEquals(
            Duration.ofSeconds(60),
            RateLimitPolicy.parseRetryAfter("Mon, 21 Dec 2026 12:05:00 GMT", now),
        )
        assertEquals(
            Duration.ZERO,
            RateLimitPolicy.parseRetryAfter("Mon, 21 Dec 2026 11:59:00 GMT", now),
        )
    }

    @Test
    fun `uses retry-after when present`() {
        assertEquals(Duration.ofSeconds(12), RateLimitPolicy.delayFor(RateLimitedException(Duration.ofSeconds(12)), 1))
        assertEquals(Duration.ofSeconds(12), RateLimitPolicy.delayFor(RateLimitedException(Duration.ofSeconds(12)), 5))
        assertEquals(Duration.ofSeconds(60), RateLimitPolicy.delayFor(RateLimitedException(Duration.ofSeconds(120)), 1))
        assertEquals(Duration.ZERO, RateLimitPolicy.delayFor(RateLimitedException(Duration.ofSeconds(-1)), 1))
    }

    @Test
    fun `backs off exponentially when retry-after is absent`() {
        val error = RateLimitedException()
        assertEquals(Duration.ofSeconds(10), RateLimitPolicy.delayFor(error, 1))
        assertEquals(Duration.ofSeconds(20), RateLimitPolicy.delayFor(error, 2))
        assertEquals(Duration.ofSeconds(40), RateLimitPolicy.delayFor(error, 3))
        assertEquals(Duration.ofSeconds(60), RateLimitPolicy.delayFor(error, 4))
        assertEquals(Duration.ofSeconds(60), RateLimitPolicy.delayFor(error, 5))
    }

    @Test
    fun `finds rate limit exception in cause chain`() {
        val error = RuntimeException("wrapper", IllegalStateException(RateLimitedException(Duration.ofSeconds(7))))
        assertEquals(Duration.ofSeconds(7), RateLimitPolicy.delayFor(error, 1))
    }

    @Test
    fun `finds rate limit exception wrapped in host or download exceptions`() {
        val hostError = HostException("host error", RateLimitedException(Duration.ofSeconds(9)))
        assertEquals(Duration.ofSeconds(9), RateLimitPolicy.delayFor(hostError, 1))

        val downloadError = DownloadException(RateLimitedException(Duration.ofSeconds(11)))
        assertEquals(Duration.ofSeconds(11), RateLimitPolicy.delayFor(downloadError, 1))
    }

    @Test
    fun `uses random delay in range for other errors`() {
        repeat(20) {
            val delay = RateLimitPolicy.delayFor(RuntimeException("boom"), 1)
            assertTrue(delay >= Duration.ofSeconds(2))
            assertTrue(delay <= Duration.ofSeconds(5))
        }
    }
}
