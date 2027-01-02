package me.vripper.gui.components

import me.vripper.gui.model.PostModel
import me.vripper.tasks.TaskStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.kordamp.ikonli.feather.Feather

class StatusPillsTest {

    private fun post(status: String, order: Long = 0) = PostModel(
        id = 1,
        vgPostId = 2,
        title = "Sample",
        progress = 0.0,
        status = status,
        url = "",
        done = 0,
        total = 0,
        hosts = "",
        addedOn = "",
        order = order,
        path = "",
        folderName = "",
        progressCount = "",
        previewList = emptyList(),
        altTitles = emptyList(),
        vgThreadId = 0,
    )

    @Test
    fun `thread state maps to shared status pill specs`() {
        val stickyOpen = threadStatusPillSpecs(open = true, sticky = true)
        assertEquals(listOf("Sticky", "Open"), stickyOpen.map { it.text })
        assertEquals(StatusPillTone.WARNING, stickyOpen[0].tone)
        assertEquals(Feather.MAP_PIN, stickyOpen[0].icon)
        assertEquals(StatusPillTone.SUCCESS, stickyOpen[1].tone)
        assertTrue(stickyOpen[1].dot)

        val locked = threadStatusPillSpecs(open = false, sticky = false)
        assertEquals(listOf("Locked"), locked.map { it.text })
        assertEquals(StatusPillTone.NEUTRAL, locked.single().tone)
        assertEquals(Feather.LOCK, locked.single().icon)
    }

    @Test
    fun `download status maps to the same shared status pill specs`() {
        assertEquals(
            StatusPillSpec("Queued #4", StatusPillTone.NEUTRAL, icon = Feather.CLOCK),
            postStatusPillSpec(post("Pending", order = 4), "Pending"),
        )
        assertEquals(
            StatusPillSpec("Downloading", StatusPillTone.ACCENT, icon = Feather.DOWNLOAD),
            postStatusPillSpec(post("Downloading"), "Downloading"),
        )
        assertEquals(
            StatusPillSpec("Done", StatusPillTone.SUCCESS, icon = Feather.CHECK),
            postStatusPillSpec(post("Finished"), "Finished"),
        )
        assertEquals(
            StatusPillSpec("Paused", StatusPillTone.WARNING, icon = Feather.PAUSE),
            postStatusPillSpec(post("Stopped"), "Stopped"),
        )
        assertEquals(
            StatusPillSpec("Error", StatusPillTone.DANGER, icon = Feather.ALERT_TRIANGLE),
            postStatusPillSpec(post("Error"), "Error"),
        )
    }

    @Test
    fun `automation state maps to shared status pills and hides on none`() {
        assertNull(actionStatePillSpec(""))
        assertNull(actionStatePillSpec("NONE"))
        assertEquals(
            StatusPillSpec("Awaiting review", StatusPillTone.WARNING, icon = Feather.ZAP),
            actionStatePillSpec("AWAITING_REVIEW"),
        )
        assertEquals(StatusPillTone.ACCENT, actionStatePillSpec("RUNNING")?.tone)
        assertEquals(StatusPillTone.SUCCESS, actionStatePillSpec("DONE")?.tone)
        assertEquals(StatusPillTone.DANGER, actionStatePillSpec("FAILED")?.tone)
        assertEquals(StatusPillTone.NEUTRAL, actionStatePillSpec("SKIPPED")?.tone)
    }

    @Test
    fun `overview image status uses the shared status pill specs`() {
        assertEquals(
            StatusPillSpec("Pending", StatusPillTone.NEUTRAL, icon = Feather.CLOCK),
            imageStatusPillSpec("Pending"),
        )
        assertEquals(
            StatusPillSpec("Downloading", StatusPillTone.ACCENT, icon = Feather.DOWNLOAD),
            imageStatusPillSpec("Downloading"),
        )
        assertEquals(
            StatusPillSpec("Downloaded", StatusPillTone.SUCCESS, icon = Feather.CHECK),
            imageStatusPillSpec("Finished"),
        )
        assertEquals(
            StatusPillSpec("Paused", StatusPillTone.WARNING, icon = Feather.PAUSE),
            imageStatusPillSpec("Stopped"),
        )
        assertEquals(
            StatusPillSpec("Error", StatusPillTone.DANGER, icon = Feather.ALERT_TRIANGLE),
            imageStatusPillSpec("Error"),
        )
    }

    @Test
    fun `task list status uses the shared status pill specs`() {
        assertEquals(
            StatusPillSpec("Running", StatusPillTone.ACCENT, icon = Feather.ACTIVITY),
            taskStatusPillSpec(TaskStatus.RUNNING),
        )
        assertEquals(
            StatusPillSpec("Waiting", StatusPillTone.NEUTRAL, icon = Feather.CLOCK),
            taskStatusPillSpec(TaskStatus.WAITING),
        )
        assertEquals(
            StatusPillSpec("Warning", StatusPillTone.WARNING, icon = Feather.ALERT_TRIANGLE),
            taskStatusPillSpec(TaskStatus.WARNING),
        )
        assertEquals(
            StatusPillSpec("Failure", StatusPillTone.DANGER, icon = Feather.ALERT_OCTAGON),
            taskStatusPillSpec(TaskStatus.FAILURE),
        )
    }

    @Test
    fun `log level maps to the shared status pill specs`() {
        assertEquals(
            StatusPillSpec("ERROR", StatusPillTone.DANGER, icon = Feather.ALERT_OCTAGON),
            logStatusPillSpec("error"),
        )
        assertEquals(
            StatusPillSpec("FATAL", StatusPillTone.DANGER, icon = Feather.ALERT_OCTAGON),
            logStatusPillSpec("FATAL"),
        )
        assertEquals(
            StatusPillSpec("WARN", StatusPillTone.WARNING, icon = Feather.ALERT_TRIANGLE),
            logStatusPillSpec("warning"),
        )
        assertEquals(
            StatusPillSpec("INFO", StatusPillTone.ACCENT, icon = Feather.INFO),
            logStatusPillSpec("Info"),
        )
        assertEquals(
            StatusPillSpec("DEBUG", StatusPillTone.NEUTRAL, icon = Feather.CODE),
            logStatusPillSpec("trace"),
        )
        assertEquals(
            StatusPillSpec("CUSTOM", StatusPillTone.NEUTRAL, icon = Feather.MESSAGE_SQUARE),
            logStatusPillSpec("custom"),
        )
    }

    @Test
    fun `every status tone resolves to a shared css class`() {
        assertEquals(
            listOf(
                "vripper-status-pill-accent",
                "vripper-status-pill-success",
                "vripper-status-pill-warning",
                "vripper-status-pill-danger",
                "vripper-status-pill-neutral",
            ),
            StatusPillTone.entries.map { it.styleClass },
        )
    }
}
