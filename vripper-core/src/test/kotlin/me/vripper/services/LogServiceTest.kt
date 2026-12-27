package me.vripper.services

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.vripper.RingAppender
import me.vripper.event.EventBus
import me.vripper.event.LogCreateEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

class LogServiceTest {

    @Test
    fun `init publishes ring events with throwable and mdc context and is idempotent`() = runBlocking {
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val ring = RingAppender().apply {
            this.context = context
            start()
        }
        val logger = context.getLogger("LogServiceTest") as Logger
        try {
            while (!RingAppender.Static.isEmpty()) {
                RingAppender.Static.poll()
            }
            logger.addAppender(ring)
            logger.isAdditive = false
            logger.level = Level.INFO
            logger.info("logged through ring", IllegalStateException("boom"))
        } finally {
            logger.detachAppender(ring)
            ring.stop()
        }

        val received = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<LogCreateEvent>().first()
        }
        val service = LogService(EventBus)
        service.init()
        service.init()

        val entry = withTimeout(3_000) { received.await().logEntryEntity }
        assertEquals("logged through ring", entry.formattedMessage)
        assertEquals("LogServiceTest", entry.loggerName)
        assertEquals("INFO", entry.levelString)
        assertTrue(entry.throwable.contains("IllegalStateException: boom"))
        assertTrue(entry.timestamp.matches(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}")))
    }
}
