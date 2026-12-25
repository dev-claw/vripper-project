package me.vripper.services

import me.vripper.entities.ActionState
import me.vripper.entities.Status
import me.vripper.model.AutomationMode
import me.vripper.model.AutomationSettings
import me.vripper.model.TriggerAction
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files

class PostActionServiceTest {

    @Test
    fun `facade delegates lifecycle methods and scheduler submits processing and action tasks`() {
        val app = WiredAppFixture("http://127.0.0.1:1/feed")
        try {
            val baseSettings = app.settingsService.settings
            app.settingsService.settings = baseSettings.copy(
                downloadSettings = baseSettings.downloadSettings.copy(autoStart = false),
                automationSettings = AutomationSettings(
                    enabled = true,
                    compress = true,
                    action = TriggerAction.MOVE,
                    mode = AutomationMode.REVIEW,
                    moveDestination = app.base.workDir.resolve("dest").toString(),
                ),
            )
            val compressed = app.base.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
            val folder = app.base.workDir.resolve("downloads").resolve(compressed.folderName)
            Files.createDirectories(folder)
            Files.writeString(folder.resolve("image.jpg"), "data")

            app.postActionService.onPostCompleted(compressed.id)
            assertNotNull(app.data.findPostProcessingAction(compressed.id))
            awaitFinishedTask(app, TaskCategory.PROCESSING)
            app.postActionService.reconcileArtifacts()
            app.postActionService.recover()
            app.postActionService.processPost(compressed.id)

            app.settingsService.settings = baseSettings.copy(
                downloadSettings = baseSettings.downloadSettings.copy(autoStart = false),
                automationSettings = AutomationSettings(
                    enabled = true,
                    compress = false,
                    action = TriggerAction.MOVE,
                    mode = AutomationMode.AUTO,
                    moveDestination = app.base.workDir.resolve("dest").toString(),
                ),
            )
            val moved = app.base.savePost(vgPostId = 2, status = Status.FINISHED, done = 1)
            val movedFolder = app.base.workDir.resolve("downloads").resolve(moved.folderName)
            Files.createDirectories(movedFolder)
            Files.writeString(movedFolder.resolve("image.jpg"), "data")

            val prepared = app.postActionService.prepare(moved.id)
            assertNotNull(prepared)
            assertEquals(ActionState.RUNNING, app.data.findPostAction(moved.id)!!.state)
            awaitFinishedTask(app, TaskCategory.AUTOMATION)
            assertEquals(ActionState.DONE, app.data.findPostAction(moved.id)!!.state)

            app.postActionService.updateCustomFields(moved.id, emptyList())
            app.postActionService.skip(moved.id)
            assertEquals(ActionState.SKIPPED, app.data.findPostAction(moved.id)!!.state)
            app.postActionService.run(moved.id)
            app.postActionService.retry(moved.id)
            kotlinx.coroutines.runBlocking { app.postActionService.execute(moved.id) }
            assertTrue(app.taskService.findAll().isNotEmpty())
        } finally {
            app.close()
        }
    }

    private fun awaitFinishedTask(app: WiredAppFixture, category: TaskCategory) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            val tasks = app.taskService.findAll()
            if (tasks.any { it.taskCategory == category } &&
                tasks.none { it.status == TaskStatus.WAITING || it.status == TaskStatus.RUNNING }
            ) {
                return
            }
            Thread.sleep(20)
        }
        error("Task $category did not finish; tasks=${app.taskService.findAll()}")
    }
}
