package me.vripper.gui.utils

import javafx.application.Platform
import me.vripper.utilities.BenchmarkMetrics
import org.slf4j.LoggerFactory
import java.lang.management.ManagementFactory
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Samples the JavaFX Application Thread while benchmark mode is enabled:
 * - CPU busy percentage of the FX thread
 * - latency of Platform.runLater probes (event queue lag)
 * - latency of application runLater hops
 *
 * Results are logged every 5 seconds on the BENCHMARK logger.
 */
object FxThreadMonitor {
    private const val REPORT_INTERVAL_NANOS = 5_000_000_000L
    private const val PROBE_INTERVAL_NANOS = 50_000_000L
    private const val SAMPLE_SLEEP_MS = 5L

    private val log = LoggerFactory.getLogger("BENCHMARK")
    private val started = AtomicBoolean(false)
    private val pendingProbeSince = AtomicLong(-1L)
    private val runLaterStats = WindowStats()
    private val probeStats = WindowStats()

    fun start() {
        if (!BenchmarkMetrics.enabled) {
            return
        }
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(::startOnFxThread)
            return
        }
        startOnFxThread()
    }

    fun recordRunLater(lagNanos: Long) {
        if (!BenchmarkMetrics.enabled) {
            return
        }
        runLaterStats.record(lagNanos)
    }

    private fun startOnFxThread() {
        if (!started.compareAndSet(false, true)) {
            return
        }
        val fxThreadId = Thread.currentThread().id
        val threadBean = ManagementFactory.getThreadMXBean()
        val cpuTimeSupported = threadBean.isThreadCpuTimeSupported &&
            runCatching {
                if (!threadBean.isThreadCpuTimeEnabled) {
                    threadBean.isThreadCpuTimeEnabled = true
                }
                threadBean.isThreadCpuTimeEnabled
            }.getOrDefault(false)

        Thread.ofPlatform()
            .daemon(true)
            .name("benchmark-fx-monitor")
            .start {
                var lastCpuNanos = if (cpuTimeSupported) threadBean.getThreadCpuTime(fxThreadId) else -1L
                var lastReportAt = System.nanoTime()
                var lastProbeSubmitAt = 0L
                while (!Thread.currentThread().isInterrupted) {
                    val now = System.nanoTime()
                    if (now - lastProbeSubmitAt >= PROBE_INTERVAL_NANOS) {
                        lastProbeSubmitAt = now
                        if (pendingProbeSince.compareAndSet(-1L, now)) {
                            val submittedAt = now
                            Platform.runLater {
                                val pendingSince = pendingProbeSince.getAndSet(-1L)
                                if (pendingSince >= 0L) {
                                    probeStats.record(System.nanoTime() - pendingSince)
                                }
                            }
                        }
                    }
                    if (now - lastReportAt >= REPORT_INTERVAL_NANOS) {
                        val elapsedNanos = now - lastReportAt
                        val cpuNanos = if (cpuTimeSupported) threadBean.getThreadCpuTime(fxThreadId) else -1L
                        val busyPercent = if (lastCpuNanos >= 0L && cpuNanos >= 0L && elapsedNanos > 0L) {
                            (cpuNanos - lastCpuNanos).coerceAtLeast(0L) * 100.0 / elapsedNanos
                        } else {
                            -1.0
                        }
                        val cpuUsedNanos = if (lastCpuNanos >= 0L && cpuNanos >= 0L) {
                            (cpuNanos - lastCpuNanos).coerceAtLeast(0L)
                        } else {
                            -1L
                        }
                        val runLater = runLaterStats.drain()
                        val probe = probeStats.drain()
                        val pendingAge = pendingProbeSince.get().let { since ->
                            if (since >= 0L) (now - since) / 1_000_000.0 else 0.0
                        }
                        log.info(
                            "[BENCHMARK] fx {} | probe: avg={}ms, max={}ms, count={} | runLater: {} tasks/s, avg={}ms, max={}ms | pending_probe_age={}ms",
                            if (busyPercent >= 0.0) {
                                String.format(
                                    Locale.US,
                                    "busy=%.1f%% (cpu=%dms/%dms)",
                                    busyPercent,
                                    cpuUsedNanos / 1_000_000,
                                    elapsedNanos / 1_000_000,
                                )
                            } else {
                                "busy=n/a"
                            },
                            String.format(Locale.US, "%.2f", if (probe.count == 0L) 0.0 else probe.totalNanos / probe.count / 1_000_000.0),
                            String.format(Locale.US, "%.2f", probe.maxNanos / 1_000_000.0),
                            probe.count,
                            String.format(Locale.US, "%.1f", runLater.count / (elapsedNanos / 1_000_000_000.0).coerceAtLeast(0.001)),
                            String.format(Locale.US, "%.2f", if (runLater.count == 0L) 0.0 else runLater.totalNanos / runLater.count / 1_000_000.0),
                            String.format(Locale.US, "%.2f", runLater.maxNanos / 1_000_000.0),
                            String.format(Locale.US, "%.2f", pendingAge),
                        )
                        lastReportAt = now
                        if (cpuTimeSupported) {
                            lastCpuNanos = cpuNanos
                        }
                    }
                    try {
                        Thread.sleep(SAMPLE_SLEEP_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
            }
    }

    private data class WindowSnapshot(val count: Long, val totalNanos: Long, val maxNanos: Long)

    private class WindowStats {
        private var count = 0L
        private var totalNanos = 0L
        private var maxNanos = 0L

        @Synchronized
        fun record(nanos: Long) {
            count++
            totalNanos += nanos
            if (nanos > maxNanos) {
                maxNanos = nanos
            }
        }

        @Synchronized
        fun drain(): WindowSnapshot {
            val snapshot = WindowSnapshot(count, totalNanos, maxNanos)
            count = 0L
            totalNanos = 0L
            maxNanos = 0L
            return snapshot
        }
    }
}
