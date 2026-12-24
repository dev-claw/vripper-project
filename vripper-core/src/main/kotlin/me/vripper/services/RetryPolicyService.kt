package me.vripper.services

import dev.failsafe.RetryPolicy
import dev.failsafe.function.ContextualSupplier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.RateLimitPolicy
import java.time.Duration
import kotlin.time.toKotlinDuration

internal class RetryPolicyService {
    private val log by LoggerDelegate()
    var maxAttempts: Int = 3

    fun <T> buildRetryPolicy(message: String): RetryPolicy<T> {
        return RetryPolicy.builder<T>()
            .withMaxAttempts(maxAttempts)
            .withDelayFn(ContextualSupplier<T, Duration> { ctx ->
                RateLimitPolicy.delayFor(ctx.getLastException<Throwable>(), ctx.attemptCount)
            })
            .onFailedAttempt {
                log.warn(message + "#${it.attemptCount} tries failed", it.lastException)
            }.build()
    }

    suspend fun <T> retry(message: String, block: suspend () -> T): T {
        var attempt = 1
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn(message + "#${attempt} tries failed", e)
                if (attempt >= maxAttempts) {
                    throw e
                }
                delay(RateLimitPolicy.delayFor(e, attempt).toKotlinDuration())
                attempt++
            }
        }
    }
}
