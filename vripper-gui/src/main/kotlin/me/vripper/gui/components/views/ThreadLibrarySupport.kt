package me.vripper.gui.components.views

import me.vripper.gui.components.ThreadQuickFilter
import me.vripper.gui.model.ThreadModel
import java.util.Locale

data class ThreadTitleSnapshot(
    val title: String = "",
    val forum: String = "",
    val starter: String = "",
    val threadId: Long = 0,
)

internal data class ThreadCounts(
    val total: Int = 0,
    val open: Int = 0,
    val locked: Int = 0,
    val sticky: Int = 0,
)

internal fun countThreads(threads: Iterable<ThreadModel>): ThreadCounts {
    var total = 0
    var open = 0
    var locked = 0
    var sticky = 0
    threads.forEach { thread ->
        total += 1
        if (thread.open) open += 1 else locked += 1
        if (thread.sticky) sticky += 1
    }
    return ThreadCounts(total, open, locked, sticky)
}

internal fun matchesThreadId(id: Long, query: String): Boolean =
    id > 0 && id.toString().contains(query)

internal fun matchesThreadQuery(thread: ThreadModel, query: String): Boolean {
    if (query.isBlank()) return true
    return thread.title.contains(query, ignoreCase = true) ||
            thread.link.contains(query, ignoreCase = true) ||
            thread.forum.contains(query, ignoreCase = true) ||
            thread.prefixId.contains(query, ignoreCase = true) ||
            thread.starter.contains(query, ignoreCase = true) ||
            thread.lastPoster.contains(query, ignoreCase = true) ||
            thread.created.contains(query, ignoreCase = true) ||
            thread.threadId.toString().contains(query) ||
            matchesThreadId(thread.id, query) ||
            matchesThreadId(thread.forumId, query) ||
            matchesThreadId(thread.starterId, query) ||
            matchesThreadId(thread.lastPostId, query) ||
            matchesThreadId(thread.newestPostId, query)
}

internal fun matchesThreadQuickFilter(thread: ThreadModel, filter: ThreadQuickFilter): Boolean =
    when (filter) {
        ThreadQuickFilter.ALL -> true
        ThreadQuickFilter.OPEN -> thread.open
        ThreadQuickFilter.LOCKED -> !thread.open
        ThreadQuickFilter.STICKY -> thread.sticky
    }

internal fun formatThreadId(id: Long): String = if (id <= 0L) "—" else id.toString()

internal fun formatThreadCount(value: Int): String =
    String.format(Locale.US, "%,d", value)

internal fun formatCompactThreadCount(value: Int): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000.0)
    else -> value.toString()
}

internal fun threadSubline(forum: String, starter: String, threadId: Long): String = buildList {
    if (forum.isNotBlank()) add(forum)
    if (starter.isNotBlank()) add("by $starter")
    if (threadId > 0) add("#$threadId")
}.joinToString(" · ").ifBlank { "—" }

internal fun threadKicker(forum: String, prefixId: String): String = buildList {
    add(forum.ifBlank { "Thread" })
    if (prefixId.isNotBlank()) add("Prefix $prefixId")
}.joinToString(" · ").uppercase(Locale.ROOT)
