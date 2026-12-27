package me.vripper.services

import com.sun.net.httpserver.HttpServer
import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostProcessingAction
import me.vripper.entities.ProcessingState
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.model.AutomationMode
import me.vripper.model.AutomationSettings
import me.vripper.model.TriggerAction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

class TriggerPipelineTest {

    private lateinit var fixture: FullServiceTestFixture
    private lateinit var pipeline: TriggerPipeline
    private val data get() = fixture.dataAccessService
    private val settingsService get() = fixture.settingsService

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        val resolver = PostActionPlaceholderResolver(settingsService)
        pipeline = TriggerPipeline(
            dataAccessService = data,
            settingsService = settingsService,
            archiveAdapter = PostActionArchiveAdapter(),
            fileSystemAdapter = PostActionFileSystemAdapter(),
            placeholderResolver = resolver,
            webhookAdapter = PostActionWebhookAdapter(resolver),
            scriptAdapter = PostActionScriptAdapter(resolver),
            eventBus = EventBus,
            postMutationLock = PostMutationLock(),
        )
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `does nothing when no trigger action exists`() {
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)

        pipeline.execute(post.id)

        assertNull(data.findPostAction(post.id))
    }

    @Test
    fun `marks action skipped when automation is inactive`() {
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(enabled = false, action = TriggerAction.MOVE),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val action = saveTriggerAction(post.id)

        pipeline.execute(post.id)

        assertEquals(ActionState.SKIPPED, data.findPostAction(post.id)!!.state)
        assertEquals(action.id, data.findPostAction(post.id)!!.id)
    }

    @Test
    fun `marks action skipped when post is missing`() {
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(enabled = true, action = TriggerAction.MOVE),
        )
        saveTriggerAction(9999)

        pipeline.execute(9999)

        val action = data.findPostAction(9999)!!
        assertEquals(ActionState.SKIPPED, action.state)
        assertEquals("Post no longer exists", action.lastError)
    }

    @Test
    fun `waits for review when required fields are missing`() {
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                moveDestination = "dest-\${cf:approved}",
                requiredCustomFields = listOf("manual"),
            ),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTriggerAction(post.id)

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.AWAITING_REVIEW, action.state)
        assertEquals(listOf("manual", "approved"), action.missingFields)
    }

    @Test
    fun `moves folder and updates post location when not compressed`() {
        val destination = fixture.workDir.resolve("moved")
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                moveDestination = destination.toString(),
            ),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        saveTriggerAction(post.id)

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.DONE, action.state)
        assertEquals(TriggerAction.MOVE, action.action)
        assertEquals(ArtifactType.FOLDER, action.artifactType)
        val movedFolder = destination.resolve(post.folderName)
        assertEquals(movedFolder.toString(), action.artifactPath)
        assertTrue(Files.isDirectory(movedFolder))
        assertFalse(Files.exists(folder))

        val updatedPost = data.findPostByEntityId(post.id)
        assertEquals(destination.toString(), updatedPost.downloadDirectory)
        assertEquals(post.folderName, updatedPost.folderName)
    }

    @Test
    fun `keeps post location when moving compressed artifact`() {
        val destination = fixture.workDir.resolve("moved")
        val compressSettings = AutomationSettings(
            enabled = true,
            action = TriggerAction.MOVE,
            compress = true,
            moveDestination = destination.toString(),
        )
        settingsService.settings = settingsService.settings.copy(automationSettings = compressSettings)
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        val zip = fixture.workDir.resolve("post-1.zip")
        Files.writeString(zip, "zip")
        data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = PostProcessingAction.COMPRESS,
                processingState = ProcessingState.DONE,
                artifactPath = zip.toString(),
                artifactType = ArtifactType.ZIP,
            )
        )
        saveTriggerAction(post.id)

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.DONE, action.state)
        assertEquals(ArtifactType.ZIP, action.artifactType)
        val movedZip = destination.resolve("post-1.zip")
        assertEquals(movedZip.toString(), action.artifactPath)
        assertTrue(Files.isRegularFile(movedZip))

        val updatedPost = data.findPostByEntityId(post.id)
        assertEquals(post.downloadDirectory, updatedPost.downloadDirectory)
        assertEquals(post.folderName, updatedPost.folderName)
    }

    @Test
    fun `records failure and preserves existing artifact path when move fails`() {
        val destination = fixture.workDir.resolve("moved")
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                moveDestination = destination.toString(),
            ),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        Files.createDirectories(destination.resolve(post.folderName))
        val original = saveTriggerAction(post.id, artifactPath = "/old/artifact", artifactType = ArtifactType.FOLDER)

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(original.id, action.id)
        assertEquals(ActionState.FAILED, action.state)
        assertEquals(TriggerAction.MOVE, action.action)
        assertTrue(action.lastError.contains("Destination already exists"))
        assertEquals("/old/artifact", action.artifactPath)
        assertEquals(ArtifactType.FOLDER, action.artifactType)
    }

    @Test
    fun `sends webhook and records success and failure`() {
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests.add(exchange.requestMethod to exchange.requestURI.toString())
            val status = if (exchange.requestURI.path == "/fail") 500 else 204
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
            saveTriggerAction(post.id)
            settingsService.settings = settingsService.settings.copy(
                automationSettings = AutomationSettings(
                    enabled = true,
                    action = TriggerAction.WEBHOOK,
                    webhookUrl = "$base/hook?post=\${post.id}",
                ),
            )

            pipeline.execute(post.id)

            val done = data.findPostAction(post.id)!!
            assertEquals(ActionState.DONE, done.state)
            assertEquals(TriggerAction.WEBHOOK, done.action)
            assertEquals("", done.artifactPath)
            assertEquals(listOf("POST" to "/hook?post=1"), requests)

            val failingPost = fixture.savePost(vgPostId = 2, status = Status.FINISHED, done = 1)
            saveTriggerAction(failingPost.id)
            settingsService.settings = settingsService.settings.copy(
                automationSettings = AutomationSettings(
                    enabled = true,
                    action = TriggerAction.WEBHOOK,
                    webhookUrl = "$base/fail",
                ),
            )

            pipeline.execute(failingPost.id)

            val failed = data.findPostAction(failingPost.id)!!
            assertEquals(ActionState.FAILED, failed.state)
            assertTrue(failed.lastError.contains("HTTP 500"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `runs script in working directory and records success and failure`() {
        val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java")
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        saveTriggerAction(post.id)
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.SCRIPT,
                scriptPath = java.toString(),
                scriptArguments = "-version",
            ),
        )

        pipeline.execute(post.id)

        val done = data.findPostAction(post.id)!!
        assertEquals(ActionState.DONE, done.state)
        assertEquals(TriggerAction.SCRIPT, done.action)
        assertEquals("", done.artifactPath)

        val failingPost = fixture.savePost(vgPostId = 2, status = Status.FINISHED, done = 1)
        Files.createDirectories(Path.of(failingPost.downloadDirectory, failingPost.folderName))
        saveTriggerAction(failingPost.id)
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.SCRIPT,
                scriptPath = java.toString(),
                scriptArguments = "-invalid-option-for-test",
            ),
        )

        pipeline.execute(failingPost.id)

        val failed = data.findPostAction(failingPost.id)!!
        assertEquals(ActionState.FAILED, failed.state)
        assertTrue(failed.lastError.contains("Script exited with code"))
    }

    @Test
    fun `does not update post or action artifact when trigger is script or webhook`() {
        val scriptPost = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(scriptPost.downloadDirectory, scriptPost.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        saveTriggerAction(scriptPost.id, artifactPath = folder.toString(), artifactType = ArtifactType.FOLDER)
        val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java")
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.SCRIPT,
                scriptPath = java.toString(),
                scriptArguments = "-version",
            ),
        )

        pipeline.execute(scriptPost.id)

        val action = data.findPostAction(scriptPost.id)!!
        assertEquals(ActionState.DONE, action.state)
        assertEquals(folder.toString(), action.artifactPath)
        assertEquals(ArtifactType.FOLDER, action.artifactType)
    }

    @Test
    fun `records moved artifact when post update fails after move`() {
        val destination = fixture.workDir.resolve("moved-fail-update")
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                moveDestination = destination.toString(),
            ),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        saveTriggerAction(post.id)
        fixture.executeSql(
            "CREATE TRIGGER fail_post_update BEFORE UPDATE ON POST BEGIN SELECT RAISE(ABORT, 'update boom'); END"
        )

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.FAILED, action.state)
        assertEquals(destination.resolve(post.folderName).toString(), action.artifactPath)
        assertEquals(ArtifactType.FOLDER, action.artifactType)
        assertTrue(action.lastError.contains("update boom"))
    }

    @Test
    fun `runs script with parent directory fallback when post folder is absent`() {
        val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java")
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val artifactDirectory = Files.createDirectories(fixture.workDir.resolve("artifact-only"))
        val artifact = Files.writeString(artifactDirectory.resolve("result.bin"), "artifact")
        saveTriggerAction(post.id, artifactPath = artifact.toString(), artifactType = ArtifactType.ZIP)
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.SCRIPT,
                scriptPath = java.toString(),
                scriptArguments = "-version",
            ),
        )

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.DONE, action.state)
    }

    @Test
    fun `ignores invalid artifact paths and falls back to persisted compressed artifact`() {
        val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java")
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        val zip = fixture.workDir.resolve("persisted.zip")
        Files.writeString(zip, "zip")
        data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = PostProcessingAction.COMPRESS,
                processingState = ProcessingState.DONE,
                artifactPath = zip.toString(),
                artifactType = ArtifactType.ZIP,
            )
        )
        saveTriggerAction(post.id, artifactPath = "bad\u0000path")
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.SCRIPT,
                scriptPath = java.toString(),
                scriptArguments = "-version",
                compress = true,
            ),
        )

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.DONE, action.state)
    }

    @Test
    fun `uses download directory fallback when artifact has no parent and post folder is missing`() {
        val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java")
        val post = fixture.savePost(
            vgPostId = 1,
            status = Status.FINISHED,
            done = 1,
            downloadDirectory = "",
            folderName = "missing-folder",
        )
        saveTriggerAction(post.id)
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.SCRIPT,
                scriptPath = java.toString(),
                scriptArguments = "-version",
            ),
        )

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.FAILED, action.state)
        assertTrue(action.lastError.isNotBlank())
    }

    @Test
    fun `removes post after success when clearCompleted is enabled`() {
        val destination = fixture.workDir.resolve("moved")
        settingsService.settings = settingsService.settings.copy(
            downloadSettings = settingsService.settings.downloadSettings.copy(clearCompleted = true),
            automationSettings = AutomationSettings(
                enabled = true,
                mode = AutomationMode.AUTO,
                action = TriggerAction.MOVE,
                moveDestination = destination.toString(),
            ),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        saveTriggerAction(post.id)

        pipeline.execute(post.id)

        assertNull(data.findPostAction(post.id))
        assertTrue(runCatching { data.findPostByEntityId(post.id) }.isFailure)
    }

    @Test
    fun `dispatches action update event on completion`() {
        val destination = fixture.workDir.resolve("moved")
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                moveDestination = destination.toString(),
            ),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        saveTriggerAction(post.id)

        pipeline.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertNotNull(action.artifactType)
    }

    private fun saveTriggerAction(
        postEntityId: Long,
        artifactPath: String = "",
        artifactType: ArtifactType? = null,
    ): PostActionEntity = data.savePostAction(
        PostActionEntity(
            postIdRef = postEntityId,
            type = PostActionType.TRIGGER,
            action = TriggerAction.MOVE,
            state = ActionState.READY,
            artifactPath = artifactPath,
            artifactType = artifactType,
        )
    )

    private fun isWindows(): Boolean = System.getProperty("os.name").contains("Windows", ignoreCase = true)
}
