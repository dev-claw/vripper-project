package me.vripper.services

import dev.failsafe.RetryPolicy
import dev.failsafe.function.ContextualSupplier
import me.vripper.exception.TooManyRequestsException
import me.vripper.utilities.LoggerDelegate
import java.time.Duration
import java.time.temporal.ChronoUnit
import kotlin.random.Random

internal class RetryPolicyService {
    private val log by LoggerDelegate()
    var maxAttempts: Int = 3

    fun <T> buildRetryPolicy(message: String): RetryPolicy<T> {
        return RetryPolicy.builder<T>().withDelay(2, 5, ChronoUnit.SECONDS).withMaxAttempts(maxAttempts)
            .withDelayFn(ContextualSupplier<T, Duration> { ctx ->
                // Other errors keep the previous random 2-5 s delay
                findTooManyRequests(ctx.getLastException<Throwable>())?.let { rateLimitDelay(it, ctx.attemptCount) }
                    ?: Duration.ofMillis(Random.nextLong(2000, 5001))
            })
            .onFailedAttempt {
                log.warn(message + "#${it.attemptCount} tries failed", it.lastException)
            }.build()
    }

    companion object {
        const val MAX_RATE_LIMIT_DELAY_SECONDS = 60L
        private const val BASE_BACKOFF_SECONDS = 10L

        /** The 429 exception in the cause chain of [e], if any. */
        fun findTooManyRequests(e: Throwable?): TooManyRequestsException? {
            var current = e
            var depth = 0
            while (current != null && depth++ < 10) {
                if (current is TooManyRequestsException) return current
                current = current.cause
            }
            return null
        }

        /** Server's Retry-After if present, else 10 s, 20 s, 40 s... by attempt (1-based); capped at 60 s. */
        fun rateLimitDelay(e: TooManyRequestsException, attempt: Int): Duration {
            val seconds = e.retryAfterSeconds
                ?: (BASE_BACKOFF_SECONDS shl (attempt - 1).coerceIn(0, 10))
            return Duration.ofSeconds(seconds.coerceIn(0, MAX_RATE_LIMIT_DELAY_SECONDS))
        }
    }
}
