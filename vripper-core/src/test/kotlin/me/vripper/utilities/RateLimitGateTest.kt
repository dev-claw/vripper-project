package me.vripper.utilities

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Duration

class RateLimitGateTest {
    private val nanosPerMilli = 1_000_000L

    @Test
    fun `blocks host for recorded delay`() {
        var now = 0L
        val gate = RateLimitGate { now }

        assertEquals(0, gate.remainingMillis("imx.to"))
        gate.record("imx.to", Duration.ofSeconds(10))
        assertEquals(10_000, gate.remainingMillis("imx.to"))

        now += 4_000 * nanosPerMilli
        assertEquals(6_000, gate.remainingMillis("imx.to"))

        now += 6_000 * nanosPerMilli
        assertEquals(0, gate.remainingMillis("imx.to"))
    }

    @Test
    fun `keeps the longest active block and clamps to maximum`() {
        val gate = RateLimitGate { 0L }

        gate.record("imx.to", Duration.ofSeconds(10))
        gate.record("imx.to", Duration.ofSeconds(3))
        assertEquals(10_000, gate.remainingMillis("imx.to"))

        gate.record("imx.to", Duration.ofSeconds(20))
        assertEquals(20_000, gate.remainingMillis("imx.to"))

        gate.record("imx.to", Duration.ofSeconds(300))
        assertEquals(RateLimitPolicy.MAX_DELAY.toMillis(), gate.remainingMillis("imx.to"))
    }

    @Test
    fun `tracks normalized hosts independently and ignores blank hosts`() {
        val gate = RateLimitGate { 0L }

        gate.record("IMX.TO", Duration.ofSeconds(5))
        gate.record("acidimg.cc", Duration.ofSeconds(15))
        gate.record(null, Duration.ofSeconds(30))
        gate.record("", Duration.ofSeconds(30))

        assertEquals(5_000, gate.remainingMillis("imx.to"))
        assertEquals(5_000, gate.remainingMillis(" Imx.To "))
        assertEquals(15_000, gate.remainingMillis("ACIDIMG.CC"))
        assertEquals(0, gate.remainingMillis(null))
        assertEquals(0, gate.remainingMillis(""))
    }

    @Test
    fun `rounds sub-millisecond blocks up`() {
        val gate = RateLimitGate { 0L }

        gate.record("imx.to", Duration.ofNanos(500_000))

        assertEquals(1, gate.remainingMillis("imx.to"))
    }

    @Test
    fun `clear resets all hosts`() {
        val gate = RateLimitGate { 0L }

        gate.record("imx.to", Duration.ofSeconds(5))
        gate.clear()

        assertEquals(0, gate.remainingMillis("imx.to"))
    }
}
