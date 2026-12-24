package me.vripper.services

import dev.failsafe.RetryPolicy
import dev.failsafe.function.ContextualSupplier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.RateLimitPolicy
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.toKotlinDuration

internal data class RetryConfig(
    val maxAttempts: Int = 3,
)

internal class RetryPolicyService(
    initialMaxAttempts: Int = RetryConfig().maxAttempts,
) {
    private val log by LoggerDelegate()
    private val config = AtomicReference(RetryConfig(initialMaxAttempts.coerceAtLeast(1)))

    var maxAttempts: Int
        get() = config.get().maxAttempts
        set(value) = configure(value)

    /**
     * Replaces the immutable retry snapshot atomically. New policies/retries observe the
     * new value; already built policies and in-flight loops keep their snapshot.
     */
    fun configure(maxAttempts: Int) {
        config.set(RetryConfig(maxAttempts.coerceAtLeast(1)))
    }

    fun snapshot(): RetryConfig = config.get()

    fun <T> buildRetryPolicy(message: String): RetryPolicy<T> {
        val attempts = config.get().maxAttempts
        return RetryPolicy.builder<T>()
            .withMaxAttempts(attempts)
            .withDelayFn(ContextualSupplier<T, Duration> { ctx ->
                RateLimitPolicy.delayFor(ctx.getLastException<Throwable>(), ctx.attemptCount)
            })
            .onFailedAttempt {
                log.warn(message + "#${it.attemptCount} tries failed", it.lastException)
            }.build()
    }

    suspend fun <T> retry(message: String, block: suspend () -> T): T {
        val attempts = config.get().maxAttempts
        var attempt = 1
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn(message + "#${attempt} tries failed", e)
                if (attempt >= attempts) {
                    throw e
                }
                delay(RateLimitPolicy.delayFor(e, attempt).toKotlinDuration())
                attempt++
            }
        }
    }
}
