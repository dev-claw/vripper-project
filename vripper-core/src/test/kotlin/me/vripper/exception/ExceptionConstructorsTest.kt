package me.vripper.exception

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class ExceptionConstructorsTest {

    @Test
    fun `vripper exception preserves message and cause`() {
        val cause = IllegalStateException("cause")

        assertEquals("message", VripperException("message").message)
        assertNull(VripperException("message").cause)
        assertSame(cause, VripperException(cause).cause)
        assertEquals(cause.toString(), VripperException(cause).message)
    }

    @Test
    fun `post parse exception preserves message and cause`() {
        val cause = IllegalArgumentException("cause")

        assertEquals("message", PostParseException("message").message)
        assertNull(PostParseException("message").cause)
        val withCause = PostParseException("outer", cause)
        assertEquals("outer", withCause.message)
        assertSame(cause, withCause.cause)
        assertSame(cause, PostParseException(cause).cause)
    }

    @Test
    fun `html processor exception wraps its cause`() {
        val cause = RuntimeException("html")
        val exception = HtmlProcessorException(cause)

        assertSame(cause, exception.cause)
        assertEquals(cause.toString(), exception.message)
        assertNull(HtmlProcessorException(null).cause)
    }
}
