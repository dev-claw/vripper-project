package me.vripper.utilities

import ch.qos.logback.classic.AsyncAppender
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.encoder.PatternLayoutEncoder
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.ConsoleAppender
import ch.qos.logback.core.rolling.RollingFileAppender
import ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy
import ch.qos.logback.core.util.FileSize
import me.vripper.RingAppender
import me.vripper.model.LogLevel
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import org.slf4j.LoggerFactory
import java.nio.file.Files

object LoggingConfig {

    private const val PATTERN =
        "%d{HH:mm:ss.SSS} [%thread] %-5level %logger{36}%replace( [threadId=%X{threadId}]){' \\[threadId=\\]', ''}%replace( [postId=%X{postId}]){' \\[postId=\\]', ''} - %msg%n"
    private const val APP_LOGGER = "me.vripper"
    private const val QUEUE_SIZE = 2048
    private val QUIET_LOGGERS = listOf(
        "Exposed",
        "org.springframework.web.socket.config.WebSocketMessageBrokerStats",
        "org.apache.hc.client5.http",
        "org.apache.hc.client5.http.wire",
    )

    private val lock = Any()
    private var configured = false
    private var level: LogLevel = LogLevel.INFO

    fun configure() {
        synchronized(lock) {
            if (configured) {
                return
            }
            val context = LoggerFactory.getILoggerFactory() as? LoggerContext ?: return
            context.reset()

            val console = ConsoleAppender<ILoggingEvent>().apply {
                this.context = context
                name = "STDOUT"
                encoder = encoder(context)
                start()
            }
            val file = fileAppender(context)
            val ring = RingAppender().apply {
                this.context = context
                name = "RING"
                start()
            }

            context.getLogger(Logger.ROOT_LOGGER_NAME).apply {
                detachAndStopAllAppenders()
                level = Level.INFO
                addAppender(async(context, "ASYNC-STDOUT", console))
                file?.let { addAppender(async(context, "ASYNC-FILE", it)) }
                addAppender(async(context, "ASYNC-RING", ring))
            }
            QUIET_LOGGERS.forEach { context.getLogger(it).level = Level.OFF }

            configured = true
            applyLevel(context)
        }
    }

    fun setLevel(newLevel: LogLevel) {
        synchronized(lock) {
            level = newLevel
            if (!configured) {
                return
            }
            val context = LoggerFactory.getILoggerFactory() as? LoggerContext ?: return
            applyLevel(context)
        }
    }

    fun currentLevel(): LogLevel = level

    private fun applyLevel(context: LoggerContext) {
        context.getLogger(APP_LOGGER).level = level.toLogback()
    }

    private fun LogLevel.toLogback(): Level = when (this) {
        LogLevel.TRACE -> Level.TRACE
        LogLevel.DEBUG -> Level.DEBUG
        LogLevel.INFO -> Level.INFO
        LogLevel.WARN -> Level.WARN
        LogLevel.ERROR -> Level.ERROR
        LogLevel.OFF -> Level.OFF
    }

    private fun encoder(context: LoggerContext): PatternLayoutEncoder =
        PatternLayoutEncoder().apply {
            this.context = context
            pattern = PATTERN
            start()
        }

    private fun async(
        context: LoggerContext,
        name: String,
        appender: ch.qos.logback.core.Appender<ILoggingEvent>,
    ): AsyncAppender = AsyncAppender().apply {
        this.context = context
        this.name = name
        queueSize = QUEUE_SIZE
        discardingThreshold = 0
        isIncludeCallerData = false
        addAppender(appender)
        start()
    }

    internal fun fileAppender(
        context: LoggerContext,
        directory: java.nio.file.Path = VRIPPER_DIR,
    ): RollingFileAppender<ILoggingEvent>? {
        return try {
            Files.createDirectories(directory)
            val logFile = directory.resolve("vripper.log")
            val rollingPolicy = SizeAndTimeBasedRollingPolicy<ILoggingEvent>().apply {
                this.context = context
                fileNamePattern = "${directory.resolve("vripper")}.%d{yyyy-MM-dd}.%i.log.gz"
                setMaxFileSize(FileSize.valueOf("10MB"))
                maxHistory = 5
            }
            RollingFileAppender<ILoggingEvent>().apply {
                this.context = context
                name = "FILE"
                file = logFile.toString()
                encoder = encoder(context)
                this.rollingPolicy = rollingPolicy
                rollingPolicy.setParent(this)
                rollingPolicy.start()
                start()
            }
        } catch (_: Exception) {
            null
        }
    }
}
