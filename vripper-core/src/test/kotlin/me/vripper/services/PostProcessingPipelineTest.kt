package me.vripper.services

import me.vripper.entities.ArtifactType
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostProcessingAction
import me.vripper.entities.ProcessingState
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.model.AutomationSettings
import me.vripper.model.TriggerAction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.file.Files

class PostProcessingPipelineTest {

    private lateinit var fixture: FullServiceTestFixture
    private lateinit var pipeline: PostProcessingPipeline
    private val settingsService get() = fixture.settingsService
    private val data get() = fixture.dataAccessService
    private val compressSettings = AutomationSettings(enabled = true, action = TriggerAction.MOVE, compress = true)

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        pipeline = PostProcessingPipeline(data, settingsService, PostActionArchiveAdapter(), EventBus)
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `ensure deletes processing action when disabled`() {
        val post = fixture.savePost(vgPostId = 1)
        data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = PostProcessingAction.COMPRESS,
                processingState = ProcessingState.PENDING,
            )
        )

        pipeline.ensurePostProcessing(post.id, AutomationSettings(compress = false))

        assertNull(data.findPostProcessingAction(post.id))
    }

    @Test
    fun `ensure creates a pending action and keeps an existing matching one`() {
        val post = fixture.savePost(vgPostId = 1)

        pipeline.ensurePostProcessing(post.id, compressSettings)
        val created = data.findPostProcessingAction(post.id)
        assertNotNull(created)
        assertEquals(PostActionType.POST_PROCESSING, created!!.type)
        assertEquals(PostProcessingAction.COMPRESS, created.processingAction)
        assertEquals(ProcessingState.PENDING, created.processingState)

        val updatedAt = created.updatedAt
        pipeline.ensurePostProcessing(post.id, compressSettings)
        val again = data.findPostProcessingAction(post.id)!!
        assertEquals(created.id, again.id)
        assertEquals(updatedAt, again.updatedAt)
        assertEquals(1, data.findAllPostActions().count { it.type == PostActionType.POST_PROCESSING })
    }

    @Test
    fun `ensure resets state when action differs or state is none`() {
        val post = fixture.savePost(vgPostId = 1)
        val existing = data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = PostProcessingAction.NONE,
                processingState = ProcessingState.DONE,
                lastError = "old",
                missingFields = listOf("cf:x"),
            )
        )

        pipeline.ensurePostProcessing(post.id, compressSettings)

        val updated = data.findPostProcessingAction(post.id)!!
        assertEquals(existing.id, updated.id)
        assertEquals(PostProcessingAction.COMPRESS, updated.processingAction)
        assertEquals(ProcessingState.PENDING, updated.processingState)
        assertEquals("", updated.lastError)
        assertTrue(updated.missingFields.isEmpty())

        data.updatePostAction(updated.copy(processingState = ProcessingState.NONE))
        pipeline.ensurePostProcessing(post.id, compressSettings)
        assertEquals(ProcessingState.PENDING, data.findPostProcessingAction(post.id)!!.processingState)

        data.updatePostAction(updated.copy(processingState = ProcessingState.READY))
        pipeline.ensurePostProcessing(post.id, compressSettings)
        assertEquals(ProcessingState.READY, data.findPostProcessingAction(post.id)!!.processingState)
    }

    @Test
    fun `process returns disabled and deletes processing action when compression is off`() {
        val post = fixture.savePost(vgPostId = 1)
        data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = PostProcessingAction.COMPRESS,
                processingState = ProcessingState.PENDING,
            )
        )

        assertEquals(
            PostProcessingOutcome.DISABLED,
            pipeline.process(post.id, AutomationSettings(compress = false)),
        )
        assertNull(data.findPostProcessingAction(post.id))
    }

    @Test
    fun `process skips missing or unfinished posts`() {
        assertEquals(PostProcessingOutcome.SKIPPED, pipeline.process(9999, compressSettings))

        val stopped = fixture.savePost(vgPostId = 1, status = Status.STOPPED)
        assertEquals(PostProcessingOutcome.SKIPPED, pipeline.process(stopped.id, compressSettings))
        assertNull(data.findPostProcessingAction(stopped.id))
    }

    @Test
    fun `process compresses a finished post folder and persists done artifact`() {
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(
            java.nio.file.Path.of(post.downloadDirectory, post.folderName)
        )
        Files.writeString(folder.resolve("image.jpg"), "image-bytes")

        assertEquals(PostProcessingOutcome.COMPLETED, pipeline.process(post.id, compressSettings))

        val action = data.findPostProcessingAction(post.id)!!
        assertEquals(PostProcessingAction.COMPRESS, action.processingAction)
        assertEquals(ProcessingState.DONE, action.processingState)
        assertEquals(ArtifactType.ZIP, action.artifactType)
        val zip = java.nio.file.Path.of(action.artifactPath)
        assertTrue(Files.isRegularFile(zip))
        assertEquals(folder.resolveSibling("${post.folderName}.zip"), zip)
        assertTrue(pipeline.artifactExists(action))
    }

    @Test
    fun `process reuses existing matching action and updates it when action differs`() {
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(
            java.nio.file.Path.of(post.downloadDirectory, post.folderName)
        )
        Files.writeString(folder.resolve("image.jpg"), "image-bytes")
        val existing = data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = PostProcessingAction.NONE,
                processingState = ProcessingState.NONE,
                lastError = "old",
            )
        )

        assertEquals(PostProcessingOutcome.COMPLETED, pipeline.process(post.id, compressSettings))

        val action = data.findPostProcessingAction(post.id)!!
        assertEquals(existing.id, action.id)
        assertEquals(PostProcessingAction.COMPRESS, action.processingAction)
        assertEquals(ProcessingState.DONE, action.processingState)
        assertEquals("", action.lastError)
    }

    @Test
    fun `process reuses persisted zip artifact`() {
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val persisted = fixture.workDir.resolve("existing.zip")
        Files.writeString(persisted, "zip")
        data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = PostProcessingAction.COMPRESS,
                processingState = ProcessingState.PENDING,
                artifactPath = persisted.toString(),
                artifactType = ArtifactType.ZIP,
            )
        )

        assertEquals(PostProcessingOutcome.COMPLETED, pipeline.process(post.id, compressSettings))

        val action = data.findPostProcessingAction(post.id)!!
        assertEquals(ProcessingState.DONE, action.processingState)
        assertEquals(persisted.toString(), action.artifactPath)
        assertEquals(ArtifactType.ZIP, action.artifactType)
    }

    @Test
    fun `process discovers expected zip sibling when folder is gone`() {
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = java.nio.file.Path.of(post.downloadDirectory, post.folderName)
        Files.createDirectories(folder.parent)
        val expectedZip = folder.resolveSibling("${post.folderName}.zip")
        Files.writeString(expectedZip, "zip")
        data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                processingAction = PostProcessingAction.COMPRESS,
                processingState = ProcessingState.PENDING,
            )
        )

        assertEquals(PostProcessingOutcome.COMPLETED, pipeline.process(post.id, compressSettings))

        val action = data.findPostProcessingAction(post.id)!!
        assertEquals(expectedZip.toString(), action.artifactPath)
        assertEquals(ProcessingState.DONE, action.processingState)
    }

    @Test
    fun `process marks action failed and rethrows when folder is missing`() {
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)

        val error = assertThrows(IllegalStateException::class.java) {
            pipeline.process(post.id, compressSettings)
        }

        assertTrue(error.message!!.contains("Post folder does not exist"))
        val action = data.findPostProcessingAction(post.id)!!
        assertEquals(ProcessingState.FAILED, action.processingState)
        assertTrue(action.lastError.contains("Post folder does not exist"))
        assertFalse(pipeline.artifactExists(action))
    }
}
