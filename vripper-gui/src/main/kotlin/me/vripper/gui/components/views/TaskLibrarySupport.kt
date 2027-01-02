package me.vripper.gui.components.views

import me.vripper.gui.components.TaskQuickFilter
import me.vripper.gui.model.TaskModel
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskStatus
import org.kordamp.ikonli.feather.Feather
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class TaskCounts(
    val total: Int = 0,
    val running: Int = 0,
    val waiting: Int = 0,
    val success: Int = 0,
    val issues: Int = 0,
) {
    val active: Int get() = running + waiting
}

internal fun countTasks(tasks: Iterable<TaskModel>): TaskCounts {
    var total = 0
    var running = 0
    var waiting = 0
    var success = 0
    var issues = 0
    tasks.forEach { task ->
        total += 1
        when (task.status) {
            TaskStatus.RUNNING -> running += 1
            TaskStatus.WAITING -> waiting += 1
            TaskStatus.SUCCESS -> success += 1
            TaskStatus.WARNING, TaskStatus.FAILURE -> issues += 1
        }
    }
    return TaskCounts(total, running, waiting, success, issues)
}

internal fun matchesTaskQuickFilter(task: TaskModel, filter: TaskQuickFilter): Boolean =
    when (filter) {
        TaskQuickFilter.ALL -> true
        TaskQuickFilter.ACTIVE -> task.status == TaskStatus.WAITING || task.status == TaskStatus.RUNNING
        TaskQuickFilter.SUCCESS -> task.status == TaskStatus.SUCCESS
        TaskQuickFilter.ISSUES -> task.status == TaskStatus.WARNING || task.status == TaskStatus.FAILURE
    }

internal fun matchesTaskQuery(task: TaskModel, query: String): Boolean {
    if (query.isBlank()) return true
    return task.name.contains(query, ignoreCase = true) ||
            task.description.contains(query, ignoreCase = true) ||
            task.taskCategory.displayName.contains(query, ignoreCase = true) ||
            task.status.name.contains(query, ignoreCase = true) ||
            task.result.contains(query, ignoreCase = true) ||
            task.resolvedRelatedPosts().any { ref ->
                ref.displayLabel().contains(query, ignoreCase = true) ||
                        ref.title.contains(query, ignoreCase = true) ||
                        ref.url.contains(query, ignoreCase = true)
            }
}

internal fun taskCategoryIcon(category: TaskCategory): Feather = when (category) {
    TaskCategory.AUTOMATION -> Feather.ZAP
    TaskCategory.QUEUE -> Feather.LIST
    TaskCategory.METADATA -> Feather.TAG
    TaskCategory.THREAD -> Feather.FILE_TEXT
    TaskCategory.RENAME -> Feather.EDIT_2
    TaskCategory.THANKS -> Feather.HEART
    TaskCategory.SCAN -> Feather.SEARCH
    TaskCategory.PROCESSING -> Feather.PACKAGE
}

internal fun taskKicker(category: TaskCategory, id: Long): String =
    "${category.displayName} · Task #$id".uppercase(Locale.ROOT)

internal fun taskSubline(category: TaskCategory, description: String): String = buildList {
    add(category.displayName)
    if (description.isNotBlank()) add(description.trim())
}.joinToString(" · ")

internal fun taskResultPreview(result: String): String {
    val text = result.trim()
    if (text.isEmpty()) return "No result yet"
    return text.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?: "No result yet"
}

internal fun taskStatusSortKey(status: TaskStatus): Int = when (status) {
    TaskStatus.RUNNING -> 0
    TaskStatus.WAITING -> 1
    TaskStatus.WARNING -> 2
    TaskStatus.FAILURE -> 3
    TaskStatus.SUCCESS -> 4
}

private val TASK_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val TASK_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss")
private val TASK_TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

internal fun taskDate(value: LocalDateTime): String = value.format(TASK_DATE_FORMAT)

internal fun taskTime(value: LocalDateTime): String = value.format(TASK_TIME_FORMAT)

internal fun taskTimestamp(value: LocalDateTime): String = value.format(TASK_TIMESTAMP_FORMAT)

internal fun formatTaskPostEntity(postEntityId: Long?): String =
    postEntityId?.let { "#$it" } ?: "—"
