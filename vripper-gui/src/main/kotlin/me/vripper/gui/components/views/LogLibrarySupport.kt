package me.vripper.gui.components.views

import me.vripper.gui.components.LogQuickFilter
import me.vripper.gui.model.LogModel
import java.util.Locale

internal data class LogCounts(
    val total: Int = 0,
    val errors: Int = 0,
    val warnings: Int = 0,
    val info: Int = 0,
    val debug: Int = 0,
)

internal fun logLevelKey(level: String): String = level.uppercase(Locale.ROOT)

internal fun countLogs(logs: Iterable<LogModel>): LogCounts {
    var total = 0
    var errors = 0
    var warnings = 0
    var info = 0
    var debug = 0
    logs.forEach { log ->
        total += 1
        when (logLevelKey(log.levelString)) {
            "ERROR", "FATAL" -> errors += 1
            "WARN", "WARNING" -> warnings += 1
            "INFO" -> info += 1
            "DEBUG", "TRACE" -> debug += 1
        }
    }
    return LogCounts(total, errors, warnings, info, debug)
}

internal fun matchesLogQuickFilter(log: LogModel, filter: LogQuickFilter): Boolean {
    val level = logLevelKey(log.levelString)
    return when (filter) {
        LogQuickFilter.ALL -> true
        LogQuickFilter.ERRORS -> level == "ERROR" || level == "FATAL"
        LogQuickFilter.WARNINGS -> level == "WARN" || level == "WARNING"
        LogQuickFilter.INFO -> level == "INFO"
        LogQuickFilter.DEBUG -> level == "DEBUG" || level == "TRACE"
    }
}

internal fun matchesLogQuery(log: LogModel, query: String): Boolean {
    if (query.isBlank()) return true
    return log.formattedMessage.contains(query, ignoreCase = true) ||
            log.loggerName.contains(query, ignoreCase = true) ||
            log.threadName.contains(query, ignoreCase = true) ||
            log.levelString.contains(query, ignoreCase = true) ||
            log.throwable.contains(query, ignoreCase = true) ||
            log.threadId?.toString()?.contains(query, ignoreCase = true) == true ||
            log.postId?.toString()?.contains(query, ignoreCase = true) == true
}

internal fun matchesLogId(value: Long?, query: String): Boolean =
    query.isBlank() || value?.toString() == query

internal fun logStatusSortKey(level: String): Int = when (logLevelKey(level)) {
    "ERROR", "FATAL" -> 0
    "WARN", "WARNING" -> 1
    "INFO" -> 2
    "DEBUG", "TRACE" -> 3
    else -> 4
}

internal fun logTimestampDate(timestamp: String): String {
    val trimmed = timestamp.trim()
    if (trimmed.isEmpty()) return "—"
    val cut = trimmed.indexOfFirst { it == ' ' || it == 'T' }
    return if (cut > 0) trimmed.substring(0, cut) else trimmed
}

internal fun logTimestampTime(timestamp: String): String {
    val trimmed = timestamp.trim()
    val cut = trimmed.indexOfFirst { it == ' ' || it == 'T' }
    if (cut < 0 || cut == trimmed.lastIndex) return ""
    return trimmed.substring(cut + 1)
}

internal fun logMessagePreview(log: LogModel): String {
    val text = log.formattedMessage.trim()
    if (text.isEmpty()) return "(empty message)"
    return text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "(empty message)"
}

internal fun logSubline(log: LogModel): String = buildList {
    if (log.loggerName.isNotBlank()) add(log.loggerName)
    if (log.threadName.isNotBlank()) add(log.threadName)
    log.threadId?.let { add("thread #$it") }
    log.postId?.let { add("post #$it") }
    if (log.throwable.isNotBlank()) add("stack trace")
}.joinToString(" · ")

internal fun logPlainText(log: LogModel): String = buildString {
    append(log.timestamp)
    append(' ')
    append(log.levelString)
    append(' ')
    append(log.loggerName)
    append(" [")
    append(log.threadName)
    append(']')
    log.threadId?.let { append(" [thread=").append(it).append(']') }
    log.postId?.let { append(" [post=").append(it).append(']') }
    append(' ')
    append(log.formattedMessage)
    if (log.throwable.isNotBlank()) {
        append('\n')
        append(log.throwable.trimEnd())
    }
}
