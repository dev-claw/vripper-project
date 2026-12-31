package me.vripper.gui.components.views

import me.vripper.gui.components.TaskQuickFilter
import me.vripper.gui.model.TaskModel
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskPostRef
import me.vripper.tasks.TaskStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class TaskLibrarySupportTest {

    private val created = LocalDateTime.of(2026, 12, 30, 9, 15, 42)
    private val updated = LocalDateTime.of(2026, 12, 30, 14, 8, 21)

    private fun sampleTask(
        id: Long = 42,
        category: TaskCategory = TaskCategory.AUTOMATION,
        status: TaskStatus = TaskStatus.WARNING,
        result: String = "Applied 4 actions\nCould not rename post",
    ) = TaskModel(
        id = id,
        postEntityId = 98765,
        relatedPosts = listOf(
            TaskPostRef(
                postEntityId = 98765,
                url = "https://vipergirls.to/threads/44120",
                title = "FemJoy Malena G — Natural",
            ),
        ),
        name = "Applying post actions",
        taskCategory = category,
        description = "4 actions on post #98765",
        status = status,
        result = result,
        createdAt = created,
        updatedAt = updated,
    )

    @Test
    fun `counts summarize total running waiting success and issues`() {
        val tasks = listOf(
            sampleTask(1, status = TaskStatus.RUNNING),
            sampleTask(2, status = TaskStatus.WAITING),
            sampleTask(3, status = TaskStatus.SUCCESS),
            sampleTask(4, status = TaskStatus.WARNING),
            sampleTask(5, status = TaskStatus.FAILURE),
        )
        assertEquals(
            TaskCounts(total = 5, running = 1, waiting = 1, success = 1, issues = 2),
            countTasks(tasks),
        )
        assertEquals(2, countTasks(tasks).active)
    }

    @Test
    fun `quick filters match active success and issues states`() {
        val running = sampleTask(status = TaskStatus.RUNNING)
        val waiting = sampleTask(status = TaskStatus.WAITING)
        val success = sampleTask(status = TaskStatus.SUCCESS)
        val warning = sampleTask(status = TaskStatus.WARNING)
        val failure = sampleTask(status = TaskStatus.FAILURE)

        listOf(running, waiting, success, warning, failure).forEach {
            assertTrue(matchesTaskQuickFilter(it, TaskQuickFilter.ALL))
        }
        assertTrue(matchesTaskQuickFilter(running, TaskQuickFilter.ACTIVE))
        assertTrue(matchesTaskQuickFilter(waiting, TaskQuickFilter.ACTIVE))
        assertFalse(matchesTaskQuickFilter(success, TaskQuickFilter.ACTIVE))
        assertFalse(matchesTaskQuickFilter(warning, TaskQuickFilter.ACTIVE))
        assertFalse(matchesTaskQuickFilter(failure, TaskQuickFilter.ACTIVE))

        assertTrue(matchesTaskQuickFilter(success, TaskQuickFilter.SUCCESS))
        assertFalse(matchesTaskQuickFilter(running, TaskQuickFilter.SUCCESS))

        assertTrue(matchesTaskQuickFilter(warning, TaskQuickFilter.ISSUES))
        assertTrue(matchesTaskQuickFilter(failure, TaskQuickFilter.ISSUES))
        assertFalse(matchesTaskQuickFilter(waiting, TaskQuickFilter.ISSUES))
    }

    @Test
    fun `search covers task fields category status result and related posts`() {
        val task = sampleTask()
        listOf(
            "Applying",
            "4 actions",
            "Automation",
            "warning",
            "Could not rename",
            "FemJoy",
            "98765",
            "https://",
        ).forEach { query ->
            assertTrue(matchesTaskQuery(task, query), "Expected query '$query' to match")
        }
        assertFalse(matchesTaskQuery(task, "no-such-task"))
        assertTrue(matchesTaskQuery(task, ""))
    }

    @Test
    fun `counts ignore non-matching status names and blank queries`() {
        val task = sampleTask(status = TaskStatus.SUCCESS, result = "")
        assertTrue(matchesTaskQuery(task, "success"))
        assertFalse(matchesTaskQuery(task, "failure"))
        assertFalse(matchesTaskQuery(task, "Automation on queued"))
    }

    @Test
    fun `category glyph mapping covers every task category`() {
        val icons = TaskCategory.entries.associateWith(::taskCategoryIcon)
        assertEquals(
            setOf(
                TaskCategory.AUTOMATION,
                TaskCategory.QUEUE,
                TaskCategory.METADATA,
                TaskCategory.THREAD,
                TaskCategory.RENAME,
                TaskCategory.THANKS,
                TaskCategory.SCAN,
                TaskCategory.PROCESSING,
            ),
            icons.keys,
        )
        assertEquals(icons.size, icons.values.toSet().size)
    }

    @Test
    fun `formatters keep compact table meta and inspector values readable`() {
        val task = sampleTask()
        assertEquals("AUTOMATION · TASK #42", taskKicker(task.taskCategory, task.id))
        assertEquals("Automation · 4 actions on post #98765", taskSubline(task.taskCategory, task.description))
        assertEquals("Automation", taskSubline(task.taskCategory, "  "))
        assertEquals("Applied 4 actions", taskResultPreview(task.result))
        assertEquals("No result yet", taskResultPreview("  \n "))

        assertEquals("2026-12-30", taskDate(updated))
        assertEquals("14:08:21", taskTime(updated))
        assertEquals("2026-12-30 14:08:21", taskTimestamp(updated))
        assertEquals("#98765", formatTaskPostEntity(98765))
        assertEquals("—", formatTaskPostEntity(null))
    }
}
