package me.vripper.utilities

import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight runtime metrics enabled with VRIPPER_BENCHMARK=1 or
 * -Dvripper.benchmark=true. Only used for stress/limit testing; when disabled
 * all recording methods are cheap no-ops.
 */
object BenchmarkMetrics {
    private val configuredEnabled: Boolean = System.getenv("VRIPPER_BENCHMARK")
        ?.let { it == "1" || it.equals("true", ignoreCase = true) } == true ||
            System.getProperty("vripper.benchmark")
                ?.let { it == "1" || it.equals("true", ignoreCase = true) } == true

    @Volatile
    internal var enabledOverride: Boolean? = null

    val enabled: Boolean get() = enabledOverride ?: configuredEnabled

    private const val REPORT_INTERVAL_SECONDS = 5L
    private const val RESERVOIR_SIZE = 4096

    private val log = LoggerFactory.getLogger("BENCHMARK")
    private val reporterStarted = AtomicBoolean(false)
    private val dbStats = ConcurrentHashMap<String, Stats>()

    fun ensureReporter() {
        if (!enabled || !reporterStarted.compareAndSet(false, true)) {
            return
        }
        val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread.ofPlatform()
                .daemon(true)
                .name("benchmark-db-reporter")
                .unstarted(runnable)
        }
        executor.scheduleAtFixedRate(::reportDatabase, REPORT_INTERVAL_SECONDS, REPORT_INTERVAL_SECONDS, TimeUnit.SECONDS)
    }

    fun recordDb(operation: String, durationNanos: Long, lockWaitNanos: Long = 0L) {
        if (!enabled) {
            return
        }
        dbStats.computeIfAbsent(operation) { Stats() }.record(durationNanos, lockWaitNanos)
    }

    data class OperationStats(
        val count: Long,
        val totalNanos: Long,
        val maxNanos: Long,
        val p50Nanos: Long,
        val p95Nanos: Long,
        val p99Nanos: Long,
        val lockWaitCount: Long,
        val lockWaitTotalNanos: Long,
        val lockWaitMaxNanos: Long,
    ) {
        val avgNanos: Long get() = if (count == 0L) 0L else totalNanos / count
    }

    /**
     * Returns a stable snapshot of all recorded database operations. Used by the
     * benchmark tool for its JSON report and text summary.
     */
    fun snapshot(): Map<String, OperationStats> =
        dbStats.entries.sortedBy { it.key }.associate { (operation, stats) ->
            operation to stats.snapshot()
        }

    /**
     * Clears all collected statistics. The benchmark tool calls this after seeding so
     * the download-phase numbers are not mixed with dataset creation.
     */
    @Synchronized
    fun reset() {
        dbStats.clear()
        lastReportCounts = emptyMap()
        lastReportAt = 0L
    }

    fun formatDbSummary(snapshot: Map<String, OperationStats>): String {
        if (snapshot.isEmpty()) {
            return "no database activity"
        }
        return snapshot.entries.joinToString(" | ") { (operation, stats) ->
            val waitPart = if (stats.lockWaitCount > 0) {
                String.format(
                    Locale.US,
                    ", lock_wait_avg=%.2fms, lock_wait_max=%.2fms",
                    stats.lockWaitTotalNanos / stats.lockWaitCount / 1_000_000.0,
                    stats.lockWaitMaxNanos / 1_000_000.0,
                )
            } else {
                ""
            }
            String.format(
                Locale.US,
                "%s: calls=%d, avg=%.2fms, p50=%.2fms, p95=%.2fms, p99=%.2fms, max=%.2fms%s",
                operation,
                stats.count,
                stats.avgNanos / 1_000_000.0,
                stats.p50Nanos / 1_000_000.0,
                stats.p95Nanos / 1_000_000.0,
                stats.p99Nanos / 1_000_000.0,
                stats.maxNanos / 1_000_000.0,
                waitPart,
            )
        }
    }

    fun formatDbSummary(): String = formatDbSummary(snapshot())

    private var lastReportCounts = emptyMap<String, Long>()
    private var lastReportAt = 0L

    @Synchronized
    private fun reportDatabase() {
        try {
            val now = System.nanoTime()
            val elapsedSeconds: Double = if (lastReportAt == 0L) {
                REPORT_INTERVAL_SECONDS.toDouble()
            } else {
                (now - lastReportAt) / 1_000_000_000.0
            }
            val counts = dbStats.mapValues { it.value.snapshot().count }
            val rates = counts.entries.joinToString(", ") { (operation, count) ->
                val previous = lastReportCounts[operation] ?: 0L
                String.format(Locale.US, "%s=%.1f/s", operation, (count - previous) / elapsedSeconds.coerceAtLeast(0.001))
            }
            lastReportCounts = counts
            lastReportAt = now
            log.info(
                "[BENCHMARK] db {} | rate: {}",
                formatDbSummary(),
                rates.ifBlank { "n/a" },
            )
        } catch (e: Exception) {
            log.warn("[BENCHMARK] failed to report database metrics", e)
        }
    }

    private class Stats {
        private val count = AtomicLong()
        private val totalNanos = AtomicLong()
        private val maxNanos = AtomicLong()
        private val lockWaitCount = AtomicLong()
        private val lockWaitTotalNanos = AtomicLong()
        private val lockWaitMaxNanos = AtomicLong()
        private val samples = LongArray(RESERVOIR_SIZE)
        private var sampleCount = 0
        private var sampleIndex = 0

        @Synchronized
        fun record(durationNanos: Long, lockWaitNanos: Long) {
            count.incrementAndGet()
            totalNanos.addAndGet(durationNanos)
            maxNanos.accumulateAndGet(durationNanos, ::maxOf)
            if (lockWaitNanos > 0L) {
                lockWaitCount.incrementAndGet()
                lockWaitTotalNanos.addAndGet(lockWaitNanos)
                lockWaitMaxNanos.accumulateAndGet(lockWaitNanos, ::maxOf)
            }
            samples[sampleIndex] = durationNanos
            sampleIndex = (sampleIndex + 1) % RESERVOIR_SIZE
            if (sampleCount < RESERVOIR_SIZE) {
                sampleCount++
            }
        }

        @Synchronized
        fun snapshot(): OperationStats {
            val sorted = if (sampleCount == 0) {
                LongArray(0)
            } else {
                samples.copyOf(sampleCount).also { it.sort() }
            }
            fun percentile(ratio: Double): Long {
                if (sorted.isEmpty()) {
                    return 0L
                }
                val index = ((sorted.size - 1) * ratio).toInt().coerceIn(0, sorted.size - 1)
                return sorted[index]
            }
            return OperationStats(
                count = count.get(),
                totalNanos = totalNanos.get(),
                maxNanos = maxNanos.get(),
                p50Nanos = percentile(0.50),
                p95Nanos = percentile(0.95),
                p99Nanos = percentile(0.99),
                lockWaitCount = lockWaitCount.get(),
                lockWaitTotalNanos = lockWaitTotalNanos.get(),
                lockWaitMaxNanos = lockWaitMaxNanos.get(),
            )
        }
    }
}
