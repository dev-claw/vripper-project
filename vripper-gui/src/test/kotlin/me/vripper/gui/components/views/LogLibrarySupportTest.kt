package me.vripper.gui.components.views

import me.vripper.gui.components.LogQuickFilter
import me.vripper.gui.model.LogModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LogLibrarySupportTest {

    private fun sampleLog(
        sequence: Long = 10482,
        level: String = "ERROR",
        message: String = "Failed to fetch metadata: HTTP 404 Not Found",
        throwable: String = "java.io.IOException: HTTP 404 Not Found",
        logger: String = "me.vripper.services.PostService",
        threadName: String = "pool-4-thread-2",
        timestamp: String = "2024-03-17 05:58:12.705",
        threadId: Long? = 88412,
        postId: Long? = 49188,
    ) = LogModel(
        sequence = sequence,
        timestamp = timestamp,
        threadName = threadName,
        loggerName = logger,
        levelString = level,
        formattedMessage = message,
        throwable = throwable,
        threadId = threadId,
        postId = postId,
    )

    @Test
    fun `counts summarize total errors warnings info and debug`() {
        val logs = listOf(
            sampleLog(1, level = "ERROR"),
            sampleLog(2, level = "FATAL"),
            sampleLog(3, level = "WARN"),
            sampleLog(4, level = "WARNING"),
            sampleLog(5, level = "INFO"),
            sampleLog(6, level = "DEBUG"),
            sampleLog(7, level = "TRACE"),
            sampleLog(8, level = "AUDIT"),
        )
        assertEquals(
            LogCounts(total = 8, errors = 2, warnings = 2, info = 1, debug = 2),
            countLogs(logs),
        )
    }

    @Test
    fun `quick filters match level families`() {
        val error = sampleLog(level = "FATAL")
        val warning = sampleLog(level = "warning")
        val info = sampleLog(level = "INFO")
        val debug = sampleLog(level = "trace")

        listOf(error, warning, info, debug).forEach {
            assertTrue(matchesLogQuickFilter(it, LogQuickFilter.ALL))
        }
        assertTrue(matchesLogQuickFilter(error, LogQuickFilter.ERRORS))
        assertFalse(matchesLogQuickFilter(warning, LogQuickFilter.ERRORS))
        assertTrue(matchesLogQuickFilter(warning, LogQuickFilter.WARNINGS))
        assertFalse(matchesLogQuickFilter(info, LogQuickFilter.WARNINGS))
        assertTrue(matchesLogQuickFilter(info, LogQuickFilter.INFO))
        assertFalse(matchesLogQuickFilter(debug, LogQuickFilter.INFO))
        assertTrue(matchesLogQuickFilter(debug, LogQuickFilter.DEBUG))
        assertFalse(matchesLogQuickFilter(error, LogQuickFilter.DEBUG))
    }

    @Test
    fun `search covers message logger thread level throwable and ids`() {
        val log = sampleLog()
        listOf(
            "metadata",
            "PostService",
            "pool-4-thread-2",
            "error",
            "IOException",
            "88412",
            "49188",
        ).forEach { query ->
            assertTrue(matchesLogQuery(log, query), "Expected query '$query' to match")
        }
        assertFalse(matchesLogQuery(log, "no-such-log"))
        assertTrue(matchesLogQuery(log, ""))
    }

    @Test
    fun `id filters require exact matches and blank means unset`() {
        assertTrue(matchesLogId(49188, ""))
        assertFalse(matchesLogId(null, "49188"))
        assertTrue(matchesLogId(49188, "49188"))
        assertFalse(matchesLogId(49188, "4918"))
    }

    @Test
    fun `formatters split timestamp and keep plain text copy format`() {
        val log = sampleLog(message = "First line\nsecond line")
        assertEquals("2024-03-17", logTimestampDate(log.timestamp))
        assertEquals("05:58:12.705", logTimestampTime(log.timestamp))
        assertEquals("First line", logMessagePreview(log))
        assertEquals("(empty message)", logMessagePreview(sampleLog(message = "  \n ")))
        assertEquals(
            "me.vripper.services.PostService · pool-4-thread-2 · thread #88412 · post #49188 · stack trace",
            logSubline(log),
        )
        assertEquals(
            "2024-03-17 05:58:12.705 ERROR me.vripper.services.PostService [pool-4-thread-2] " +
                    "[thread=88412] [post=49188] First line\nsecond line\n" +
                    "java.io.IOException: HTTP 404 Not Found",
            logPlainText(log),
        )
    }
}
