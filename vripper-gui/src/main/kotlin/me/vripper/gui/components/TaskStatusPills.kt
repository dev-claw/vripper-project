package me.vripper.gui.components

import me.vripper.tasks.TaskStatus
import org.kordamp.ikonli.feather.Feather

/** Maps a task list status to the shared status pill component. */
internal fun taskStatusPillSpec(status: TaskStatus): StatusPillSpec {
    val tone = when (status) {
        TaskStatus.WAITING -> StatusPillTone.NEUTRAL
        TaskStatus.RUNNING -> StatusPillTone.ACCENT
        TaskStatus.SUCCESS -> StatusPillTone.SUCCESS
        TaskStatus.WARNING -> StatusPillTone.WARNING
        TaskStatus.FAILURE -> StatusPillTone.DANGER
    }
    val icon = when (status) {
        TaskStatus.WAITING -> Feather.CLOCK
        TaskStatus.RUNNING -> Feather.ACTIVITY
        TaskStatus.SUCCESS -> Feather.CHECK
        TaskStatus.WARNING -> Feather.ALERT_TRIANGLE
        TaskStatus.FAILURE -> Feather.ALERT_OCTAGON
    }
    val label = status.name.lowercase().replaceFirstChar { it.uppercase() }
    return StatusPillSpec(label, tone, icon = icon)
}
