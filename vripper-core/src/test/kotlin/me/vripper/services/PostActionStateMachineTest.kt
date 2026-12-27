package me.vripper.services

import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.CustomField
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
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

class PostActionStateMachineTest {

    private lateinit var fixture: FullServiceTestFixture
    private lateinit var stateMachine: PostActionStateMachine
    private lateinit var resolver: PostActionPlaceholderResolver
    private val data get() = fixture.dataAccessService
    private val settingsService get() = fixture.settingsService
    private val postProcessingSubmits = CopyOnWriteArrayList<Long>()
    private val postActionSubmits = CopyOnWriteArrayList<Long>()

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        resolver = PostActionPlaceholderResolver(settingsService)
        val archiveAdapter = PostActionArchiveAdapter()
        val postProcessingPipeline = PostProcessingPipeline(data, settingsService, archiveAdapter, EventBus)
        val triggerPipeline = TriggerPipeline(
            dataAccessService = data,
            settingsService = settingsService,
            archiveAdapter = archiveAdapter,
            fileSystemAdapter = PostActionFileSystemAdapter(),
            placeholderResolver = resolver,
            webhookAdapter = PostActionWebhookAdapter(resolver),
            scriptAdapter = PostActionScriptAdapter(resolver),
            eventBus = EventBus,
            postMutationLock = PostMutationLock(),
        )
        stateMachine = PostActionStateMachine(
            dataAccessService = data,
            settingsService = settingsService,
            postProcessingPipeline = postProcessingPipeline,
            triggerPipeline = triggerPipeline,
            placeholderResolver = resolver,
            taskScheduler = object : PostActionTaskScheduler {
                override fun submitPostProcessing(postEntityId: Long) {
                    postProcessingSubmits.add(postEntityId)
                }

                override fun submitPostAction(postEntityId: Long) {
                    postActionSubmits.add(postEntityId)
                }
            },
            eventBus = EventBus,
            postMutationLock = PostMutationLock(),
        )
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `onPostCompleted schedules post processing when compression is enabled`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)

        stateMachine.onPostCompleted(post.id)

        val processing = data.findPostProcessingAction(post.id)
        assertNotNull(processing)
        assertEquals(PostProcessingAction.COMPRESS, processing!!.processingAction)
        assertEquals(ProcessingState.PENDING, processing.processingState)
        assertEquals(listOf(post.id), postProcessingSubmits)
        assertTrue(postActionSubmits.isEmpty())
        assertNull(data.findPostAction(post.id))
    }

    @Test
    fun `onPostCompleted prepares trigger when active without compression`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)

        stateMachine.onPostCompleted(post.id)

        val action = data.findPostAction(post.id)
        assertNotNull(action)
        assertEquals(ActionState.RUNNING, action!!.state)
        assertEquals(1, action.attempts)
        assertEquals(listOf(post.id), postActionSubmits)
        assertTrue(postProcessingSubmits.isEmpty())
    }

    @Test
    fun `onPostCompleted deletes old actions when automation is inactive`() {
        setAutomation(AutomationSettings(enabled = false))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        data.savePostAction(PostActionEntity(postIdRef = post.id, type = PostActionType.TRIGGER))

        stateMachine.onPostCompleted(post.id)

        assertNull(data.findPostAction(post.id))
        assertTrue(postActionSubmits.isEmpty())
        assertTrue(postProcessingSubmits.isEmpty())
    }

    @Test
    fun `processPost prepares trigger after successful processing`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")

        stateMachine.processPost(post.id)

        val processing = data.findPostProcessingAction(post.id)!!
        assertEquals(ProcessingState.DONE, processing.processingState)
        val trigger = data.findPostAction(post.id)!!
        assertEquals(ActionState.RUNNING, trigger.state)
        assertEquals(TriggerAction.MOVE, trigger.action)
        assertEquals(1, trigger.attempts)
        assertEquals(listOf(post.id), postActionSubmits)
    }

    @Test
    fun `processPost clears trigger and optionally removes post when automation is inactive`() {
        settingsService.settings = settingsService.settings.copy(
            downloadSettings = settingsService.settings.downloadSettings.copy(clearCompleted = true),
            automationSettings = AutomationSettings(enabled = false, compress = false),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        data.savePostAction(PostActionEntity(postIdRef = post.id, type = PostActionType.TRIGGER))

        stateMachine.processPost(post.id)

        assertNull(data.findPostAction(post.id))
        assertTrue(runCatching { data.findPostByEntityId(post.id) }.isFailure)
    }

    @Test
    fun `processPost skips missing and unfinished posts`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE))
        stateMachine.processPost(9999)
        val stopped = fixture.savePost(vgPostId = 1, status = Status.STOPPED)

        stateMachine.processPost(stopped.id)

        assertNull(data.findPostProcessingAction(9999))
        assertNull(data.findPostProcessingAction(stopped.id))
        assertNull(data.findPostAction(stopped.id))
    }

    @Test
    fun `reconcileArtifacts resubmits pending processing when compression is enabled`() {
        setAutomation(AutomationSettings(enabled = true, compress = true))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(post.id, ProcessingState.PENDING)
        saveProcessing(fixture.savePost(vgPostId = 2, status = Status.FINISHED, done = 1).id, ProcessingState.COMPRESSING)
        saveProcessing(fixture.savePost(vgPostId = 3, status = Status.FINISHED, done = 1).id, ProcessingState.READY)

        stateMachine.reconcileArtifacts()

        assertEquals(setOf(1L, 2L, 3L), postProcessingSubmits.toSet())
        assertEquals(3, postProcessingSubmits.size)
    }

    @Test
    fun `reconcileArtifacts drops processing when compression is disabled`() {
        setAutomation(AutomationSettings(enabled = true, compress = false, action = TriggerAction.MOVE, mode = AutomationMode.REVIEW))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(post.id, ProcessingState.PENDING)

        stateMachine.reconcileArtifacts()

        assertNull(data.findPostProcessingAction(post.id))
        val trigger = data.findPostAction(post.id)!!
        assertEquals(ActionState.AWAITING_REVIEW, trigger.state)
        assertTrue(postProcessingSubmits.isEmpty())
    }

    @Test
    fun `reconcileArtifacts removes posts when inactive and clearCompleted is enabled`() {
        settingsService.settings = settingsService.settings.copy(
            downloadSettings = settingsService.settings.downloadSettings.copy(clearCompleted = true),
            automationSettings = AutomationSettings(enabled = false, compress = false),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(post.id, ProcessingState.FAILED)

        stateMachine.reconcileArtifacts()

        assertNull(data.findPostProcessingAction(post.id))
        assertTrue(runCatching { data.findPostByEntityId(post.id) }.isFailure)
    }

    @Test
    fun `reconcileArtifacts verifies done zip artifacts and prepares trigger`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE, mode = AutomationMode.REVIEW))
        val validZip = fixture.workDir.resolve("valid.zip")
        Files.writeString(validZip, "zip")

        val complete = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(
            complete.id,
            ProcessingState.DONE,
            artifactPath = validZip.toString(),
            artifactType = ArtifactType.ZIP,
        )
        val missingZip = fixture.savePost(vgPostId = 2, status = Status.FINISHED, done = 1)
        saveProcessing(
            missingZip.id,
            ProcessingState.DONE,
            artifactPath = fixture.workDir.resolve("missing.zip").toString(),
            artifactType = ArtifactType.ZIP,
        )
        val wrongType = fixture.savePost(vgPostId = 3, status = Status.FINISHED, done = 1)
        saveProcessing(
            wrongType.id,
            ProcessingState.DONE,
            artifactPath = fixture.workDir.toString(),
            artifactType = ArtifactType.FOLDER,
        )
        val failed = fixture.savePost(vgPostId = 4, status = Status.FINISHED, done = 1)
        saveProcessing(failed.id, ProcessingState.FAILED)

        stateMachine.reconcileArtifacts()

        assertEquals(ActionState.AWAITING_REVIEW, data.findPostAction(complete.id)!!.state)
        assertEquals(setOf(missingZip.id, wrongType.id), postProcessingSubmits.toSet())
        assertEquals(2, postProcessingSubmits.size)
        assertNull(data.findPostAction(failed.id))
        assertNotNull(data.findPostProcessingAction(failed.id))
    }

    @Test
    fun `reconcileArtifacts drops done processing when compression is disabled`() {
        setAutomation(AutomationSettings(enabled = false, compress = false))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(post.id, ProcessingState.DONE, artifactType = ArtifactType.ZIP)

        stateMachine.reconcileArtifacts()

        assertNull(data.findPostProcessingAction(post.id))
    }

    @Test
    fun `prepare returns null and deletes trigger when inactive`() {
        setAutomation(AutomationSettings(enabled = false, action = TriggerAction.MOVE))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        data.savePostAction(PostActionEntity(postIdRef = post.id, type = PostActionType.TRIGGER))

        assertNull(stateMachine.prepare(post.id))
        assertNull(data.findPostAction(post.id))
    }

    @Test
    fun `prepare waits for pending or failed processing`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE, mode = AutomationMode.REVIEW))
        val pendingPost = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(pendingPost.id, ProcessingState.PENDING)

        val pending = stateMachine.prepare(pendingPost.id)

        assertEquals(ProcessingState.PENDING, pending!!.processingState)
        assertNull(data.findPostAction(pendingPost.id))
        assertEquals(listOf(pendingPost.id), postProcessingSubmits)

        val failedPost = fixture.savePost(vgPostId = 2, status = Status.FINISHED, done = 1)
        saveProcessing(failedPost.id, ProcessingState.FAILED)

        val failed = stateMachine.prepare(failedPost.id)

        assertEquals(ProcessingState.FAILED, failed!!.processingState)
        assertNull(data.findPostAction(failedPost.id))
        assertEquals(listOf(pendingPost.id), postProcessingSubmits)
    }

    @Test
    fun `prepare resubmits when done processing artifact is missing`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE, mode = AutomationMode.REVIEW))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(
            post.id,
            ProcessingState.DONE,
            artifactPath = fixture.workDir.resolve("missing.zip").toString(),
            artifactType = ArtifactType.ZIP,
        )

        val processing = stateMachine.prepare(post.id)

        assertEquals(ProcessingState.DONE, processing!!.processingState)
        assertEquals(listOf(post.id), postProcessingSubmits)
        assertNull(data.findPostAction(post.id))
    }

    @Test
    fun `prepare marks missing post skipped and returns existing trigger`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE))
        val existing = data.savePostAction(
            PostActionEntity(
                postIdRef = 9999,
                type = PostActionType.TRIGGER,
                action = TriggerAction.MOVE,
                state = ActionState.AWAITING_REVIEW,
            )
        )

        val result = stateMachine.prepare(9999)

        assertEquals(existing.id, result!!.id)
        val loaded = data.findPostAction(9999)!!
        assertEquals(ActionState.SKIPPED, loaded.state)
        assertEquals("Post no longer exists", loaded.lastError)
    }

    @Test
    fun `prepare returns existing action without changes when post is not finished`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.STOPPED)
        val existing = data.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.TRIGGER,
                action = TriggerAction.MOVE,
                state = ActionState.AWAITING_REVIEW,
                lastError = "waiting",
            )
        )

        val result = stateMachine.prepare(post.id)

        assertEquals(existing.id, result!!.id)
        assertEquals(ActionState.AWAITING_REVIEW, data.findPostAction(post.id)!!.state)
        assertTrue(postActionSubmits.isEmpty())
    }

    @Test
    fun `prepare creates review action when required fields are missing`() {
        setAutomation(
            AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                mode = AutomationMode.AUTO,
                requiredCustomFields = listOf("approved"),
            )
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)

        val result = stateMachine.prepare(post.id)

        assertEquals(ActionState.AWAITING_REVIEW, result!!.state)
        assertEquals(listOf("approved"), result.missingFields)
        assertTrue(postActionSubmits.isEmpty())
        assertEquals(1, data.findAllPostActions().count { it.type == PostActionType.TRIGGER })
    }

    @Test
    fun `run handles inactive settings missing action running action and missing post`() {
        setAutomation(AutomationSettings(enabled = false, action = TriggerAction.MOVE))
        assertFalse(stateMachine.run(1))

        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        assertFalse(stateMachine.run(post.id))
        val prepared = data.findPostAction(post.id)!!
        assertEquals(ActionState.RUNNING, prepared.state)
        assertEquals(listOf(post.id), postActionSubmits)

        postActionSubmits.clear()
        assertFalse(stateMachine.run(post.id))
        assertTrue(postActionSubmits.isEmpty())

        val missing = 9999L
        assertFalse(stateMachine.run(missing))
    }

    @Test
    fun `processPost prepares existing triggers in resumable states`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        listOf(ActionState.NONE, ActionState.AWAITING_REVIEW, ActionState.READY).forEachIndexed { index, triggerState ->
            val post = fixture.savePost(vgPostId = 100L + index, status = Status.FINISHED, done = 1)
            saveTrigger(post.id, triggerState)
            postActionSubmits.clear()

            stateMachine.processPost(post.id)

            val action = data.findPostAction(post.id)!!
            assertEquals(ActionState.RUNNING, action.state)
            assertEquals(listOf(post.id), postActionSubmits)
        }
    }

    @Test
    fun `run returns false when the post row no longer exists`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        saveTrigger(9999, ActionState.READY)

        assertFalse(stateMachine.run(9999))
        assertTrue(postActionSubmits.isEmpty())
    }

    @Test
    fun `recover leaves non resumable triggers untouched`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 120, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.AWAITING_REVIEW, lastError = "keep")

        stateMachine.recover()

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.AWAITING_REVIEW, action.state)
        assertEquals("keep", action.lastError)
        assertTrue(postActionSubmits.isEmpty())
    }

    @Test
    fun `run rejects posts not finished or with errors`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val stopped = fixture.savePost(vgPostId = 1, status = Status.STOPPED)
        val stoppedAction = saveTrigger(stopped.id, ActionState.READY)

        assertFalse(stateMachine.run(stopped.id))

        val afterStopped = data.findPostAction(stopped.id)!!
        assertEquals(stoppedAction.id, afterStopped.id)
        assertEquals(ActionState.AWAITING_REVIEW, afterStopped.state)
        assertEquals("Post is not ready for automation", afterStopped.lastError)

        val withError = fixture.savePost(vgPostId = 2, status = Status.FINISHED, done = 1)
        fixture.saveImages(withError.id, count = 1, status = Status.ERROR)
        saveTrigger(withError.id, ActionState.READY)

        assertFalse(stateMachine.run(withError.id))

        val afterError = data.findPostAction(withError.id)!!
        assertEquals(ActionState.AWAITING_REVIEW, afterError.state)
        assertEquals("Post is not ready for automation", afterError.lastError)
    }

    @Test
    fun `run blocks when required fields are missing`() {
        setAutomation(
            AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                mode = AutomationMode.AUTO,
                requiredCustomFields = listOf("approved"),
            )
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.READY)

        assertFalse(stateMachine.run(post.id))

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.AWAITING_REVIEW, action.state)
        assertEquals(listOf("approved"), action.missingFields)
    }

    @Test
    fun `run waits for processing when compression is enabled`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(post.id, ProcessingState.PENDING)

        assertFalse(stateMachine.run(post.id))

        assertEquals(listOf(post.id), postProcessingSubmits)
        assertNull(data.findPostAction(post.id))
    }

    @Test
    fun `run submits trigger when everything is ready`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.READY)

        assertTrue(stateMachine.run(post.id))

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.RUNNING, action.state)
        assertEquals(1, action.attempts)
        assertEquals("", action.lastError)
        assertEquals(listOf(post.id), postActionSubmits)
    }

    @Test
    fun `retry resets failed processing and trigger and reschedules processing`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveProcessing(post.id, ProcessingState.FAILED, lastError = "compression failed")
        saveTrigger(post.id, ActionState.FAILED, lastError = "trigger failed")

        assertTrue(stateMachine.retry(post.id))

        val processing = data.findPostProcessingAction(post.id)!!
        assertEquals(ProcessingState.PENDING, processing.processingState)
        assertEquals("", processing.lastError)
        val trigger = data.findPostAction(post.id)!!
        assertEquals(ActionState.READY, trigger.state)
        assertEquals("", trigger.lastError)
        assertEquals(listOf(post.id), postProcessingSubmits)
    }

    @Test
    fun `retry resets trigger and runs it`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.FAILED, lastError = "failed")

        assertTrue(stateMachine.retry(post.id))

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.RUNNING, action.state)
        assertEquals(1, action.attempts)
        assertEquals(listOf(post.id), postActionSubmits)

        assertFalse(stateMachine.retry(9999))
    }

    @Test
    fun `retry returns false when no action exists`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        assertFalse(stateMachine.retry(9999))
    }

    @Test
    fun `skip marks action skipped and removes post when clearCompleted is enabled`() {
        settingsService.settings = settingsService.settings.copy(
            downloadSettings = settingsService.settings.downloadSettings.copy(clearCompleted = true),
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.READY)

        stateMachine.skip(post.id)

        assertNull(data.findPostAction(post.id))
        assertTrue(runCatching { data.findPostByEntityId(post.id) }.isFailure)
    }

    @Test
    fun `skip ignores posts without an action`() {
        stateMachine.skip(9999)

        assertTrue(data.findAllPostActions().isEmpty())
    }

    @Test
    fun `skip persists skipped state when clearCompleted is disabled`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.READY, lastError = "old")

        stateMachine.skip(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.SKIPPED, action.state)
        assertEquals("", action.lastError)
    }

    @Test
    fun `updateCustomFields prepares awaiting review action`() {
        setAutomation(
            AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                mode = AutomationMode.AUTO,
                requiredCustomFields = listOf("approved"),
            )
        )
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.AWAITING_REVIEW)

        stateMachine.updateCustomFields(post.id, listOf(CustomField("approved", "yes")))

        val metadata = data.findMetadataByPostEntityId(post.id).orElseThrow()
        assertEquals(listOf(CustomField("approved", "yes")), metadata.data.customFields)
        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.RUNNING, action.state)
        assertEquals(listOf(post.id), postActionSubmits)
    }

    @Test
    fun `updateCustomFields does not prepare non review actions`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.DONE)

        stateMachine.updateCustomFields(post.id, listOf(CustomField("approved", "yes")))

        assertEquals(ActionState.DONE, data.findPostAction(post.id)!!.state)
        assertTrue(postActionSubmits.isEmpty())
    }

    @Test
    fun `recover resumes running triggers and reconciles processing`() {
        setAutomation(AutomationSettings(enabled = true, compress = true, action = TriggerAction.MOVE, mode = AutomationMode.AUTO))
        val post = fixture.savePost(vgPostId = 1, status = Status.STOPPED)
        saveTrigger(post.id, ActionState.RUNNING, lastError = "old")
        val pendingPost = fixture.savePost(vgPostId = 2, status = Status.FINISHED, done = 1)
        saveProcessing(pendingPost.id, ProcessingState.PENDING)

        stateMachine.recover()

        val resumed = data.findPostAction(post.id)!!
        assertEquals(ActionState.READY, resumed.state)
        assertEquals("Resumed after restart", resumed.lastError)
        assertTrue(postProcessingSubmits.containsAll(listOf(post.id, pendingPost.id)))
        assertTrue(postActionSubmits.isEmpty())
    }

    @Test
    fun `recover does nothing to triggers when automation is inactive`() {
        setAutomation(AutomationSettings(enabled = false, action = TriggerAction.MOVE))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        saveTrigger(post.id, ActionState.READY, lastError = "keep")
        val pendingPost = fixture.savePost(vgPostId = 2, status = Status.FINISHED, done = 1)
        saveProcessing(pendingPost.id, ProcessingState.PENDING)

        stateMachine.recover()

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.READY, action.state)
        assertEquals("keep", action.lastError)
        assertNull(data.findPostProcessingAction(pendingPost.id))
    }

    @Test
    fun `execute delegates to trigger pipeline and skips non terminal actions`() {
        setAutomation(AutomationSettings(enabled = true, action = TriggerAction.MOVE))
        val post = fixture.savePost(vgPostId = 1, status = Status.FINISHED, done = 1)
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")
        saveTrigger(post.id, ActionState.RUNNING)
        setAutomation(
            AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                moveDestination = fixture.workDir.resolve("dest").toString(),
            )
        )

        stateMachine.execute(post.id)

        val action = data.findPostAction(post.id)!!
        assertEquals(ActionState.DONE, action.state)
        assertEquals(fixture.workDir.resolve("dest").resolve(post.folderName).toString(), action.artifactPath)
    }

    private fun setAutomation(settings: AutomationSettings) {
        settingsService.settings = settingsService.settings.copy(automationSettings = settings)
    }

    private fun saveTrigger(
        postEntityId: Long,
        state: ActionState,
        lastError: String = "",
    ): PostActionEntity = data.savePostAction(
        PostActionEntity(
            postIdRef = postEntityId,
            type = PostActionType.TRIGGER,
            action = TriggerAction.MOVE,
            state = state,
            lastError = lastError,
        )
    )

    private fun saveProcessing(
        postEntityId: Long,
        state: ProcessingState,
        artifactPath: String = "",
        artifactType: ArtifactType? = null,
        lastError: String = "",
    ): PostActionEntity = data.savePostAction(
        PostActionEntity(
            postIdRef = postEntityId,
            type = PostActionType.POST_PROCESSING,
            processingAction = PostProcessingAction.COMPRESS,
            processingState = state,
            artifactPath = artifactPath,
            artifactType = artifactType,
            lastError = lastError,
        )
    )
}
