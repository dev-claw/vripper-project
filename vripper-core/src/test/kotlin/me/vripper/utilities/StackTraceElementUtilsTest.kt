package me.vripper.utilities

import ch.qos.logback.classic.spi.ThrowableProxy
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StackTraceElementUtilsTest {

    @Test
    fun `formats message, stack frames and nested causes`() {
        val throwable = IllegalStateException(
            "outer failure",
            IllegalArgumentException("inner failure"),
        )

        val formatted = StackTraceElementUtils.format(ThrowableProxy(throwable))

        assertTrue(formatted.contains("java.lang.IllegalStateException: outer failure"))
        assertTrue(formatted.contains("StackTraceElementUtilsTest"))
        assertTrue(formatted.contains("Caused by: java.lang.IllegalArgumentException: inner failure"))
    }
}
