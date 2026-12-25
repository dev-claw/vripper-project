package me.vripper.exception

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class QueueExceptionTest {

    @Test
    fun `constructors preserve message and cause`() {
        val messageOnly = QueueException("message")
        assertEquals("message", messageOnly.message)

        val cause = IllegalStateException("cause")
        val withCause = QueueException("outer", cause)
        assertEquals("outer", withCause.message)
        assertSame(cause, withCause.cause)

        val wrapped = QueueException(cause)
        assertSame(cause, wrapped.cause)
    }
}
