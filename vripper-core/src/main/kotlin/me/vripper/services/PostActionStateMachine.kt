package me.vripper.services

import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.CustomField
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.ProcessingState
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.event.PostActionUpdateEvent
import me.vripper.model.AutomationMode
import me.vripper.model.AutomationSettings
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime

internal interface PostActionTaskScheduler {
    fun submitPostProcessing(postEntityId: Long)
    fun submitPostAction(postEntityId: Long)
}

/**
 * Trigger/post-processing state machine. Guards every transition with the shared per-post
 * mutation lock (also used by [me.vripper.tasks.RenameTask]) and delegates filesystem/network
 * work and post-processing lifecycles to the pipelines.
 */
internal class PostActionStateMachine(
    private val dataAccessService: DataAccessService,
    private val settingsService: SettingsService,
    private val postProcessingPipeline: PostProcessingPipeline,
    private val triggerPipeline: TriggerPipeline,
    private val placeholderResolver: PostActionPlaceholderResolver,
    private val taskScheduler: PostActionTaskScheduler,
    private val eventBus: EventBus,
    private val postMutationLock: PostMutationLock,
) {
    fun onPostCompleted(postEntityId: Long) = postMutationLock.withLock(postEntityId) {
        val settings = settingsService.settings.automationSettings
        when {
            settings.hasPostProcessing() -> {
                postProcessingPipeline.ensurePostProcessing(postEntityId, settings)
                taskScheduler.submitPostProcessing(postEntityId)
            }

            settings.isActive() -> prepare(postEntityId)

            else -> dataAccessService.deletePostAction(postEntityId)
        }
    }

    fun processPost(postEntityId: Long) = postMutationLock.withLock(postEntityId) {
        val settings = settingsService.settings.automationSettings
        val outcome = postProcessingPipeline.process(postEntityId, settings)
        if (outcome == PostProcessingOutcome.SKIPPED) {
            return@withLock
        }
        handleTriggerAfterProcessing(postEntityId, settings)
    }

    private fun handleTriggerAfterProcessing(postEntityId: Long, settings: AutomationSettings) {
        if (settings.isActive()) {
            if (shouldPrepareTrigger(dataAccessService.findPostAction(postEntityId))) {
                prepare(postEntityId)
            }
        } else {
            dataAccessService.deletePostAction(postEntityId, PostActionType.TRIGGER)
            if (settingsService.settings.downloadSettings.clearCompleted) {
                dataAccessService.removeAll(listOf(postEntityId))
            }
        }
    }

    fun reconcileArtifacts() {
        val settings = settingsService.settings.automationSettings
        dataAccessService.findAllPostActions()
            .filter { it.type == PostActionType.POST_PROCESSING }
            .forEach { action ->
                postMutationLock.withLock(action.postIdRef) {
                    when (action.processingState) {
                        ProcessingState.PENDING,
                        ProcessingState.COMPRESSING,
                        ProcessingState.READY,
                        -> if (settings.hasPostProcessing()) {
                            taskScheduler.submitPostProcessing(action.postIdRef)
                        } else {
                            dropProcessing(action, settings)
                        }

                        ProcessingState.DONE -> {
                            if (!settings.hasPostProcessing()) {
                                dropProcessing(action, settings)
                            } else {
                                val path = action.artifactPath
                                    .takeIf { it.isNotBlank() }
                                    ?.let { runCatching { Path.of(it) }.getOrNull() }
                                if (action.artifactType != ArtifactType.ZIP ||
                                    path == null || !Files.isRegularFile(path)
                                ) {
                                    taskScheduler.submitPostProcessing(action.postIdRef)
                                } else if (settings.isActive() &&
                                    dataAccessService.findPostAction(action.postIdRef) == null
                                ) {
                                    prepare(action.postIdRef)
                                }
                            }
                        }

                        ProcessingState.FAILED, ProcessingState.NONE -> {
                            if (!settings.hasPostProcessing()) {
                                dropProcessing(action, settings)
                            }
                        }
                    }
                }
            }
    }

    private fun shouldPrepareTrigger(trigger: PostActionEntity?): Boolean =
        trigger == null ||
            trigger.state == ActionState.NONE ||
            trigger.state == ActionState.AWAITING_REVIEW ||
            trigger.state == ActionState.READY

    private fun dropProcessing(action: PostActionEntity, settings: AutomationSettings) {
        dataAccessService.deletePostAction(action.postIdRef, PostActionType.POST_PROCESSING)
        if (settings.isActive()) {
            if (dataAccessService.findPostAction(action.postIdRef) == null) {
                prepare(action.postIdRef)
            }
        } else if (settingsService.settings.downloadSettings.clearCompleted) {
            dataAccessService.deletePostAction(action.postIdRef, PostActionType.TRIGGER)
            dataAccessService.removeAll(listOf(action.postIdRef))
        }
    }

    fun prepare(postEntityId: Long): PostActionEntity? = postMutationLock.withLock(postEntityId) {
        val settings = settingsService.settings.automationSettings
        if (!settings.isActive()) {
            dataAccessService.deletePostAction(postEntityId, PostActionType.TRIGGER)
            return@withLock null
        }
        if (settings.hasPostProcessing()) {
            val processing = dataAccessService.findPostProcessingAction(postEntityId)
            if (processing?.processingState != ProcessingState.DONE) {
                if (processing?.processingState != ProcessingState.FAILED) {
                    postProcessingPipeline.ensurePostProcessing(postEntityId, settings)
                    taskScheduler.submitPostProcessing(postEntityId)
                }
                return@withLock processing
            }
            if (processing != null && !postProcessingPipeline.artifactExists(processing)) {
                taskScheduler.submitPostProcessing(postEntityId)
                return@withLock processing
            }
        }
        val existing = dataAccessService.findPostAction(postEntityId)
        val post = runCatching { dataAccessService.findPostByEntityId(postEntityId) }.getOrNull()
            ?: return@withLock existing?.also {
                dataAccessService.updatePostAction(
                    it.copy(state = ActionState.SKIPPED, lastError = "Post no longer exists")
                )
            }
        if (post.status != Status.FINISHED) {
            return@withLock existing
        }
        val metadata = dataAccessService.findMetadataByPostEntityId(postEntityId).orElse(null)
        val missing = placeholderResolver.missingFields(settings, metadata)
        val state = if (settings.mode == AutomationMode.AUTO && missing.isEmpty()) {
            ActionState.READY
        } else {
            ActionState.AWAITING_REVIEW
        }
        val now = LocalDateTime.now()
        val action = PostActionEntity(
            id = existing?.id ?: -1,
            postIdRef = postEntityId,
            type = PostActionType.TRIGGER,
            action = settings.action,
            state = state,
            attempts = existing?.attempts ?: 0,
            lastError = "",
            missingFields = missing,
            artifactPath = existing?.artifactPath.orEmpty(),
            artifactType = existing?.artifactType,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        val saved = if (existing == null) {
            dataAccessService.savePostAction(action)
        } else {
            dataAccessService.updatePostAction(action)
        }
        publish(saved)
        if (state == ActionState.READY) {
            run(postEntityId)
        }
        saved
    }

    fun run(postEntityId: Long): Boolean = postMutationLock.withLock(postEntityId) {
        val settings = settingsService.settings.automationSettings
        if (!settings.isActive()) {
            return@withLock false
        }
        if (settings.hasPostProcessing()) {
            val processing = dataAccessService.findPostProcessingAction(postEntityId)
            if (processing?.processingState != ProcessingState.DONE ||
                (processing != null && !postProcessingPipeline.artifactExists(processing))
            ) {
                prepare(postEntityId)
                return@withLock false
            }
        }
        val action = dataAccessService.findPostAction(postEntityId)
            ?: run {
                prepare(postEntityId)
                return@withLock false
            }
        if (action.state == ActionState.RUNNING) {
            return@withLock false
        }
        val post = runCatching { dataAccessService.findPostByEntityId(postEntityId) }.getOrNull()
            ?: return@withLock false
        if (post.status != Status.FINISHED || dataAccessService.countErrorsByPostEntityId(postEntityId) > 0) {
            val failed = dataAccessService.updatePostAction(
                action.copy(state = ActionState.AWAITING_REVIEW, lastError = "Post is not ready for automation")
            )
            publish(failed)
            return@withLock false
        }
        val metadata = dataAccessService.findMetadataByPostEntityId(postEntityId).orElse(null)
        val missing = placeholderResolver.missingFields(settings, metadata)
        if (missing.isNotEmpty()) {
            val blocked = dataAccessService.updatePostAction(
                action.copy(state = ActionState.AWAITING_REVIEW, missingFields = missing)
            )
            publish(blocked)
            return@withLock false
        }
        val running = dataAccessService.updatePostAction(
            action.copy(
                state = ActionState.RUNNING,
                attempts = action.attempts + 1,
                lastError = "",
                missingFields = emptyList(),
            )
        )
        publish(running)
        taskScheduler.submitPostAction(postEntityId)
        true
    }

    fun retry(postEntityId: Long): Boolean = postMutationLock.withLock(postEntityId) {
        val settings = settingsService.settings.automationSettings
        if (settings.hasPostProcessing()) {
            val processing = dataAccessService.findPostProcessingAction(postEntityId)
            if (processing?.processingState == ProcessingState.FAILED) {
                dataAccessService.updatePostAction(
                    processing.copy(processingState = ProcessingState.PENDING, lastError = "")
                )
                val trigger = dataAccessService.findPostAction(postEntityId)
                if (trigger?.state == ActionState.FAILED) {
                    dataAccessService.updatePostAction(
                        trigger.copy(state = ActionState.READY, lastError = "")
                    )
                }
                taskScheduler.submitPostProcessing(postEntityId)
                return@withLock true
            }
        }
        val action = dataAccessService.findPostAction(postEntityId) ?: return@withLock false
        val ready = dataAccessService.updatePostAction(
            action.copy(state = ActionState.READY, lastError = "")
        )
        publish(ready)
        run(postEntityId)
    }

    fun skip(postEntityId: Long) = postMutationLock.withLock(postEntityId) {
        val action = dataAccessService.findPostAction(postEntityId) ?: return@withLock
        val skipped = dataAccessService.updatePostAction(
            action.copy(state = ActionState.SKIPPED, lastError = "")
        )
        publish(skipped)
        if (settingsService.settings.downloadSettings.clearCompleted) {
            dataAccessService.removeAll(listOf(postEntityId))
        }
    }

    fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>) =
        postMutationLock.withLock(postEntityId) {
            dataAccessService.updateCustomFields(postEntityId, customFields)
            val action = dataAccessService.findPostAction(postEntityId)
            if (action != null && action.state == ActionState.AWAITING_REVIEW) {
                prepare(postEntityId)
            }
        }

    fun recover() {
        val settings = settingsService.settings.automationSettings
        if (settings.isActive()) {
            dataAccessService.findNonTerminalPostActions()
                .filter { it.type == PostActionType.TRIGGER }
                .forEach { action ->
                    postMutationLock.withLock(action.postIdRef) {
                        when (action.state) {
                            ActionState.RUNNING, ActionState.READY -> {
                                dataAccessService.updatePostAction(
                                    action.copy(state = ActionState.READY, lastError = "Resumed after restart")
                                )
                                prepare(action.postIdRef)
                            }

                            else -> Unit
                        }
                    }
                }
        }
        reconcileArtifacts()
    }

    fun execute(postEntityId: Long) {
        triggerPipeline.execute(postEntityId)
    }

    private fun publish(action: PostActionEntity) {
        eventBus.publishEvent(PostActionUpdateEvent(action))
    }
}
