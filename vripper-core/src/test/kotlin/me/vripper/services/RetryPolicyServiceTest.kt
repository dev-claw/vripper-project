package me.vripper.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.vripper.exception.RateLimitedException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

class RetryPolicyServiceTest {

    @Test
    fun `returns result when a retry succeeds`() {
        val service = RetryPolicyService().apply { maxAttempts = 3 }
        var attempts = 0

        val result = runBlocking {
            service.retry("test") {
                attempts++
                if (attempts < 3) {
                    throw RateLimitedException(Duration.ZERO)
                }
                "ok"
            }
        }

        assertEquals("ok", result)
        assertEquals(3, attempts)
    }

    @Test
    fun `stops after max attempts`() {
        val service = RetryPolicyService().apply { maxAttempts = 3 }
        var attempts = 0

        assertThrows<RateLimitedException> {
            runBlocking {
                service.retry("test") {
                    attempts++
                    throw RateLimitedException(Duration.ZERO)
                }
            }
        }

        assertEquals(3, attempts)
    }

    @Test
    fun `does not retry cancellation`() {
        val service = RetryPolicyService().apply { maxAttempts = 3 }
        var attempts = 0

        assertThrows<CancellationException> {
            runBlocking {
                service.retry("test") {
                    attempts++
                    throw CancellationException("stop")
                }
            }
        }

        assertEquals(1, attempts)
    }
}
