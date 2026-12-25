package me.vripper.services

import kotlinx.coroutines.runBlocking
import me.vripper.entities.ActionState
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.ProcessingState
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.model.AutomationSettings
import me.vripper.model.TriggerAction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class PostDeletionServiceTest {

    private lateinit var fixture: FullServiceTestFixture
    private lateinit var writer: PersistenceWriter
    private lateinit var deletion: PostDeletionService
    private val database = DatabaseExecutor()

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        writer = PersistenceWriter(
            fixture.postRepository,
            fixture.imageRepository,
            fixture.metadataRepository,
            fixture.postActionRepository,
            EventBus,
        ).also { it.start() }
        val cleaner = PostArtifactCleaner(
            database = database,
            imageRepository = fixture.imageRepository,
            postActionRepository = fixture.postActionRepository,
            findPost = { id -> runCatching { fixture.dataAccessService.findPostByEntityId(id) }.getOrNull() },
        )
        deletion = PostDeletionService(
            fixture.settingsService,
            database,
            writer,
            fixture.postRepository,
            fixture.postActionRepository,
            cleaner,
            EventBus,
        )
    }

    @AfterEach
    fun tearDown() {
        runCatching { writer.shutdown() }
        fixture.close()
    }

    private fun postWithFile(vgPostId: Long): Pair<Long, Path> {
        val post = fixture.savePost(vgPostId = vgPostId, total = 1, imageCount = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        val file = Files.writeString(folder.resolve("image-0.jpg"), "data")
        return post.id to file
    }

    @Test
    fun `remove and removeAsync support default flags, image deletion and empty ids`() = runBlocking {
        val (keptId, keptFile) = postWithFile(1)
        deletion.remove(listOf(keptId))
        assertFalse(fixture.dataAccessService.exists(keptId))
        assertTrue(Files.exists(keptFile))

        val (deletedId, deletedFile) = postWithFile(2)
        deletion.remove(listOf(deletedId), deleteImages = true)
        assertFalse(fixture.dataAccessService.exists(deletedId))
        assertFalse(Files.exists(deletedFile))

        val (asyncKeptId, asyncKeptFile) = postWithFile(3)
        deletion.removeAsync(listOf(asyncKeptId))
        assertFalse(fixture.dataAccessService.exists(asyncKeptId))
        assertTrue(Files.exists(asyncKeptFile))

        val (asyncDeletedId, asyncDeletedFile) = postWithFile(4)
        deletion.removeAsync(listOf(asyncDeletedId), deleteImages = true)
        assertFalse(fixture.dataAccessService.exists(asyncDeletedId))
        assertFalse(Files.exists(asyncDeletedFile))

        val (allSyncId, allSyncFile) = postWithFile(5)
        val (allSyncTwoId, _) = postWithFile(6)
        deletion.removeAll()
        assertFalse(fixture.dataAccessService.exists(allSyncId))
        assertFalse(fixture.dataAccessService.exists(allSyncTwoId))
        assertTrue(Files.exists(allSyncFile))

        val (allAsyncId, _) = postWithFile(7)
        val (allAsyncTwoId, _) = postWithFile(8)
        deletion.removeAllAsync()
        assertFalse(fixture.dataAccessService.exists(allAsyncId))
        assertFalse(fixture.dataAccessService.exists(allAsyncTwoId))

        val (explicitSyncId, explicitSyncFile) = postWithFile(9)
        deletion.removeAll(listOf(explicitSyncId), deleteImages = true)
        assertFalse(fixture.dataAccessService.exists(explicitSyncId))
        assertFalse(Files.exists(explicitSyncFile))

        val (explicitAsyncId, explicitAsyncFile) = postWithFile(10)
        deletion.removeAllAsync(listOf(explicitAsyncId), deleteImages = true)
        assertFalse(fixture.dataAccessService.exists(explicitAsyncId))
        assertFalse(Files.exists(explicitAsyncFile))
    }

    @Test
    fun `clearCompleted honors processing and trigger automation state`() = runBlocking {
        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                compress = true,
                action = TriggerAction.MOVE,
                moveDestination = fixture.workDir.resolve("moved").toString(),
            ),
        )
        val pendingProcessing = fixture.savePost(vgPostId = 11, total = 1, done = 1, status = Status.FINISHED)
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = pendingProcessing.id,
                type = PostActionType.POST_PROCESSING,
                processingState = ProcessingState.PENDING,
            )
        )
        val doneProcessing = fixture.savePost(vgPostId = 12, total = 1, done = 1, status = Status.FINISHED)
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = doneProcessing.id,
                type = PostActionType.POST_PROCESSING,
                processingState = ProcessingState.DONE,
            )
        )
        val failedProcessing = fixture.savePost(vgPostId = 13, total = 1, done = 1, status = Status.FINISHED)
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = failedProcessing.id,
                type = PostActionType.POST_PROCESSING,
                processingState = ProcessingState.FAILED,
            )
        )
        val noneProcessing = fixture.savePost(vgPostId = 14, total = 1, done = 1, status = Status.FINISHED)
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = noneProcessing.id,
                type = PostActionType.POST_PROCESSING,
                processingState = ProcessingState.NONE,
            )
        )
        val missingProcessing = fixture.savePost(vgPostId = 15, total = 1, done = 1, status = Status.FINISHED)
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = missingProcessing.id,
                type = PostActionType.TRIGGER,
                state = ActionState.NONE,
            )
        )

        val cleared = deletion.clearCompleted()
        assertFalse(cleared.contains(pendingProcessing.id))
        assertTrue(cleared.containsAll(listOf(doneProcessing.id, failedProcessing.id, noneProcessing.id, missingProcessing.id)))
        assertTrue(fixture.dataAccessService.exists(pendingProcessing.id))

        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                compress = false,
                action = TriggerAction.WEBHOOK,
                webhookUrl = "https://example.com/hook",
            ),
        )
        val noneTrigger = fixture.savePost(vgPostId = 16, total = 1, done = 1, status = Status.FINISHED)
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = noneTrigger.id,
                type = PostActionType.TRIGGER,
                state = ActionState.NONE,
            )
        )
        val clearedAsync = deletion.clearCompletedAsync()
        assertTrue(clearedAsync.contains(noneTrigger.id))
        assertFalse(fixture.dataAccessService.exists(noneTrigger.id))

        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            automationSettings = AutomationSettings(enabled = false, compress = false),
        )
        val inactive = fixture.savePost(vgPostId = 18, total = 1, done = 1, status = Status.FINISHED)
        val asyncCleared = deletion.clearCompletedAsync(deleteImages = true)
        assertTrue(asyncCleared.contains(inactive.id))
        assertFalse(fixture.dataAccessService.exists(inactive.id))
    }
}
