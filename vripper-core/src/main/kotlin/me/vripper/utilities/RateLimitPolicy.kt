package me.vripper.utilities

import me.vripper.exception.RateLimitedException
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.random.Random

internal object RateLimitPolicy {
    val BASE_BACKOFF: Duration = Duration.ofSeconds(10)
    val MAX_DELAY: Duration = Duration.ofSeconds(60)
    private const val DEFAULT_MIN_DELAY_MILLIS = 2_000L
    private const val DEFAULT_MAX_DELAY_MILLIS = 5_000L
    private const val MAX_CAUSE_DEPTH = 10
    private const val MAX_BACKOFF_SHIFT = 10

    fun parseRetryAfter(value: String?, now: Instant = Instant.now()): Duration? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        trimmed.toLongOrNull()?.let { seconds ->
            if (seconds < 0) return null
            return Duration.ofSeconds(seconds).coerceAtMost(MAX_DELAY)
        }
        return try {
            val retryAt = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            val delay = Duration.between(now, retryAt)
            when {
                delay.isNegative -> Duration.ZERO
                delay > MAX_DELAY -> MAX_DELAY
                else -> delay
            }
        } catch (_: DateTimeParseException) {
            null
        }
    }

    fun delayFor(error: Throwable?, attempt: Int): Duration {
        val rateLimit = findRateLimit(error)
            ?: return Duration.ofMillis(
                Random.nextLong(DEFAULT_MIN_DELAY_MILLIS, DEFAULT_MAX_DELAY_MILLIS + 1)
            )
        rateLimit.retryAfter?.let { retryAfter ->
            return when {
                retryAfter.isNegative -> Duration.ZERO
                retryAfter > MAX_DELAY -> MAX_DELAY
                else -> retryAfter
            }
        }
        val seconds = BASE_BACKOFF.seconds shl (attempt - 1).coerceIn(0, MAX_BACKOFF_SHIFT)
        return Duration.ofSeconds(seconds.coerceAtMost(MAX_DELAY.seconds))
    }

    fun findRateLimit(error: Throwable?): RateLimitedException? {
        var current = error
        var depth = 0
        while (current != null && depth++ < MAX_CAUSE_DEPTH) {
            if (current is RateLimitedException) return current
            current = current.cause
        }
        return null
    }
}
