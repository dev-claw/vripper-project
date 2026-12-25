package me.vripper.utilities

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import me.vripper.model.LogLevel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.nio.file.Files

class LoggingConfigTest {

    @Test
    fun `configures logback appenders and applies every log level`() {
        val previousLevel = LoggingConfig.currentLevel()
        try {
            LoggingConfig.setLevel(LogLevel.DEBUG)
            assertEquals(LogLevel.DEBUG, LoggingConfig.currentLevel())

            LoggingConfig.configure()
            LoggingConfig.configure()

            val logger = LoggerFactory.getLogger("me.vripper") as Logger
            val expected = mapOf(
                LogLevel.TRACE to Level.TRACE,
                LogLevel.DEBUG to Level.DEBUG,
                LogLevel.INFO to Level.INFO,
                LogLevel.WARN to Level.WARN,
                LogLevel.ERROR to Level.ERROR,
                LogLevel.OFF to Level.OFF,
            )
            expected.forEach { (level, logbackLevel) ->
                LoggingConfig.setLevel(level)
                assertEquals(level, LoggingConfig.currentLevel())
                assertEquals(logbackLevel, logger.level)
            }

            logger.info("logging configuration smoke test")
            assertTrue(Files.isDirectory(ApplicationProperties.VRIPPER_DIR))
        } finally {
            LoggingConfig.setLevel(previousLevel)
        }
    }

    @Test
    fun `file appender returns null when the log directory cannot be created`(@org.junit.jupiter.api.io.TempDir tempDir: java.nio.file.Path) {
        val context = LoggerFactory.getILoggerFactory() as ch.qos.logback.classic.LoggerContext
        val notDirectory = Files.writeString(tempDir.resolve("not-a-directory"), "x")

        assertEquals(null, LoggingConfig.fileAppender(context, notDirectory))
    }
}
