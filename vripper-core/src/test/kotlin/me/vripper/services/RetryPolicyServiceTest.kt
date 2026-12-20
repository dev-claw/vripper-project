package me.vripper.services

import me.vripper.exception.DownloadException
import me.vripper.exception.TooManyRequestsException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.time.Duration

class RetryPolicyServiceTest {

    @Test
    fun `retry-after parses seconds only`() {
        assertEquals(30L, TooManyRequestsException.parseRetryAfter("30"))
        assertEquals(5L, TooManyRequestsException.parseRetryAfter(" 5 "))
        assertNull(TooManyRequestsException.parseRetryAfter(null))
        assertNull(TooManyRequestsException.parseRetryAfter(""))
        assertNull(TooManyRequestsException.parseRetryAfter("-3"))
        assertNull(TooManyRequestsException.parseRetryAfter("Wed, 21 Oct 2026 07:28:00 GMT"))
    }

    @Test
    fun `server delay is used and capped at 60 seconds`() {
        assertEquals(Duration.ofSeconds(7), RetryPolicyService.rateLimitDelay(TooManyRequestsException(7), 1))
        assertEquals(Duration.ofSeconds(60), RetryPolicyService.rateLimitDelay(TooManyRequestsException(900), 1))
    }

    @Test
    fun `without retry-after the delay backs off exponentially up to 60 seconds`() {
        val e = TooManyRequestsException(null)
        assertEquals(
            listOf(10L, 20L, 40L, 60L, 60L),
            (1..5).map { RetryPolicyService.rateLimitDelay(e, it).seconds }
        )
    }

    @Test
    fun `429 is found through wrapping exceptions`() {
        val e = TooManyRequestsException(3)
        assertSame(e, RetryPolicyService.findTooManyRequests(DownloadException(e)))
        assertNull(RetryPolicyService.findTooManyRequests(DownloadException("Server returned code 500")))
    }
}
