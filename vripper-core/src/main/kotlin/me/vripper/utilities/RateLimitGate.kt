package me.vripper.utilities

import java.time.Duration
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal class RateLimitGate(
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private val blockedUntilNanos = ConcurrentHashMap<String, Long>()

    fun remainingMillis(host: String?): Long {
        val key = normalize(host) ?: return 0
        val now = nowNanos()
        val blockedUntil = blockedUntilNanos.computeIfPresent(key) { _, until ->
            if (until - now <= 0) null else until
        } ?: return 0
        val remainingNanos = blockedUntil - now
        return ((remainingNanos + 999_999) / 1_000_000).coerceAtLeast(1)
    }

    fun record(host: String?, delay: Duration) {
        val key = normalize(host) ?: return
        if (delay.isNegative) return
        val nanos = delay.coerceAtMost(RateLimitPolicy.MAX_DELAY).toNanos()
        if (nanos <= 0) return
        val blockedUntil = nowNanos() + nanos
        blockedUntilNanos.merge(key, blockedUntil, ::maxOf)
    }

    fun clear() {
        blockedUntilNanos.clear()
    }

    private fun normalize(host: String?): String? =
        host?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
}
