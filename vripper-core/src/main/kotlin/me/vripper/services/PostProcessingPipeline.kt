package me.vripper.services

import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostProcessingAction
import me.vripper.entities.ProcessingState
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.event.PostActionUpdateEvent
import me.vripper.model.AutomationSettings
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.pathString

internal enum class PostProcessingOutcome {
    DISABLED,
    SKIPPED,
    COMPLETED,
}

/**
 * Post-processing state pipeline: turns finished posts into compressed/uncompressed artifacts and
 * persists the processing lifecycle (`PENDING` -> `COMPRESSING` -> `DONE` / `FAILED`).
 */
internal class PostProcessingPipeline(
    private val dataAccessService: DataAccessService,
    private val settingsService: SettingsService,
    private val archiveAdapter: PostActionArchiveAdapter,
    private val eventBus: EventBus,
) {
    fun ensurePostProcessing(postEntityId: Long, settings: AutomationSettings) {
        val desired = settings.postProcessingAction()
        if (desired == PostProcessingAction.NONE) {
            dataAccessService.deletePostAction(postEntityId, PostActionType.POST_PROCESSING)
            return
        }
        val existing = dataAccessService.findPostProcessingAction(postEntityId)
        val saved = if (existing == null) {
            dataAccessService.savePostAction(
                PostActionEntity(
                    postIdRef = postEntityId,
                    type = PostActionType.POST_PROCESSING,
                    processingAction = desired,
                    processingState = ProcessingState.PENDING,
                )
            )
        } else if (existing.processingAction != desired || existing.processingState == ProcessingState.NONE) {
            dataAccessService.updatePostAction(
                existing.copy(
                    processingAction = desired,
                    processingState = ProcessingState.PENDING,
                    lastError = "",
                    missingFields = emptyList(),
                )
            )
        } else {
            existing
        }
        publish(saved)
    }

    fun process(postEntityId: Long, settings: AutomationSettings): PostProcessingOutcome {
        val desired = settings.postProcessingAction()
        if (desired == PostProcessingAction.NONE) {
            dataAccessService.deletePostAction(postEntityId, PostActionType.POST_PROCESSING)
            return PostProcessingOutcome.DISABLED
        }
        val post = runCatching { dataAccessService.findPostByEntityId(postEntityId) }.getOrNull()
            ?: return PostProcessingOutcome.SKIPPED
        if (post.status != Status.FINISHED) return PostProcessingOutcome.SKIPPED
        val existing = dataAccessService.findPostProcessingAction(postEntityId)
        var current = when {
            existing == null -> createPostProcessingAction(postEntityId, desired)
            existing.processingAction != desired -> dataAccessService.updatePostAction(
                existing.copy(
                    processingAction = desired,
                    processingState = ProcessingState.PENDING,
                    lastError = "",
                    missingFields = emptyList(),
                )
            )

            else -> existing
        }
        try {
            val folder = Path.of(post.downloadDirectory, post.folderName)
            val persisted = current.artifactPath
                .takeIf { current.artifactType == ArtifactType.ZIP }
                ?.let { runCatching { Path.of(it) }.getOrNull() }
            val expectedZip = folder.resolveSibling("${folder.fileName}.zip")
            val artifact = when {
                persisted != null && Files.isRegularFile(persisted) -> persisted
                Files.isRegularFile(expectedZip) -> expectedZip
                else -> {
                    if (!folder.exists() || !folder.isDirectory()) {
                        throw IllegalStateException("Post folder does not exist: $folder")
                    }
                    current = dataAccessService.updatePostAction(
                        current.copy(
                            processingState = ProcessingState.COMPRESSING,
                            lastError = "",
                        )
                    )
                    publish(current)
                    archiveAdapter.compress(folder)
                }
            }
            current = dataAccessService.updatePostAction(
                current.copy(
                    artifactPath = artifact.pathString,
                    artifactType = ArtifactType.ZIP,
                    processingState = ProcessingState.DONE,
                    lastError = "",
                )
            )
            publish(current)
            return PostProcessingOutcome.COMPLETED
        } catch (e: Exception) {
            val failed = dataAccessService.updatePostAction(
                current.copy(
                    processingState = ProcessingState.FAILED,
                    lastError = e.message ?: e.toString(),
                )
            )
            publish(failed)
            throw e
        }
    }

    fun artifactExists(action: PostActionEntity): Boolean = archiveAdapter.artifactExists(action)

    private fun createPostProcessingAction(
        postEntityId: Long,
        action: PostProcessingAction,
    ): PostActionEntity {
        return dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = postEntityId,
                type = PostActionType.POST_PROCESSING,
                processingAction = action,
                processingState = ProcessingState.PENDING,
            )
        ).also(::publish)
    }

    private fun publish(action: PostActionEntity) {
        eventBus.publishEvent(PostActionUpdateEvent(action))
    }

    private fun java.nio.file.Path.exists(): Boolean = Files.exists(this)
    private fun java.nio.file.Path.isDirectory(): Boolean = Files.isDirectory(this)
}
