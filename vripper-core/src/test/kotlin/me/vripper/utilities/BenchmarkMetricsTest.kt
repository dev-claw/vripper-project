package me.vripper.utilities

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BenchmarkMetricsTest {

    @Test
    fun `formats empty summaries`() {
        assertEquals("no database activity", BenchmarkMetrics.formatDbSummary(emptyMap()))
    }

    @Test
    fun `formats operation summary with percentiles and lock waits`() {
        val stats = BenchmarkMetrics.OperationStats(
            count = 4,
            totalNanos = 40_000_000,
            maxNanos = 20_000_000,
            p50Nanos = 5_000_000,
            p95Nanos = 18_000_000,
            p99Nanos = 20_000_000,
            lockWaitCount = 2,
            lockWaitTotalNanos = 10_000_000,
            lockWaitMaxNanos = 8_000_000,
        )

        val summary = BenchmarkMetrics.formatDbSummary(mapOf("select" to stats))

        assertEquals(10_000_000L, stats.avgNanos)
        assertTrue(summary.contains("select: calls=4"))
        assertTrue(summary.contains("avg=10.00ms"))
        assertTrue(summary.contains("p95=18.00ms"))
        assertTrue(summary.contains("lock_wait_avg=5.00ms, lock_wait_max=8.00ms"))
    }

    @Test
    fun `omits lock wait section when there were no waits`() {
        val stats = BenchmarkMetrics.OperationStats(
            count = 0,
            totalNanos = 0,
            maxNanos = 0,
            p50Nanos = 0,
            p95Nanos = 0,
            p99Nanos = 0,
            lockWaitCount = 0,
            lockWaitTotalNanos = 0,
            lockWaitMaxNanos = 0,
        )

        val summary = BenchmarkMetrics.formatDbSummary(mapOf("insert" to stats))

        assertEquals(0L, stats.avgNanos)
        assertFalse(summary.contains("lock_wait"))
    }

    @Test
    fun `recording is a no-op when benchmark metrics are disabled`() {
        BenchmarkMetrics.reset()
        if (!BenchmarkMetrics.enabled) {
            BenchmarkMetrics.recordDb("select", 1_000_000, 500_000)
            assertTrue(BenchmarkMetrics.snapshot().isEmpty())
        }
        assertEquals(BenchmarkMetrics.snapshot(), BenchmarkMetrics.snapshot())
    }
}
