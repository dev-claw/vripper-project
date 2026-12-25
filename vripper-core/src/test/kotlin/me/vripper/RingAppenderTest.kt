package me.vripper

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

class RingAppenderTest {

    @Test
    fun `appends logging events to the shared ring buffer and polls them in order`() {
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val ring = RingAppender().apply {
            this.context = context
            start()
        }
        val logger = context.getLogger("RingAppenderTest") as Logger
        val previousAdditive = logger.isAdditive
        val previousLevel = logger.level
        try {
            while (!RingAppender.Static.isEmpty()) {
                RingAppender.Static.poll()
            }
            logger.isAdditive = false
            logger.level = Level.INFO
            logger.addAppender(ring)

            logger.info("first ring event")
            logger.info("second ring event")

            assertFalse(RingAppender.Static.isEmpty())
            val first = RingAppender.Static.poll()
            val second = RingAppender.Static.poll()
            assertNotNull(first)
            assertNotNull(second)
            assertEquals("first ring event", first!!.formattedMessage)
            assertEquals("second ring event", second!!.formattedMessage)
            assertTrue(RingAppender.Static.isEmpty())
            assertNull(RingAppender.Static.poll())
        } finally {
            logger.detachAppender(ring)
            logger.isAdditive = previousAdditive
            logger.level = previousLevel
            ring.stop()
        }
    }
}
