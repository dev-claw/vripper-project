package me.vripper.services

import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.MetadataEntity
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostEntity
import me.vripper.event.EventBus
import me.vripper.event.PostActionUpdateEvent
import me.vripper.model.AutomationSettings
import me.vripper.model.TriggerAction
import me.vripper.utilities.LoggerDelegate
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.io.path.pathString

/**
 * Executes the configured trigger strategy (move, webhook, script) after optional
 * post-processing, persisting the terminal trigger state and publishing action updates.
 */
internal class TriggerPipeline(
    private val dataAccessService: DataAccessService,
    private val settingsService: SettingsService,
    private val archiveAdapter: PostActionArchiveAdapter,
    private val fileSystemAdapter: PostActionFileSystemAdapter,
    private val placeholderResolver: PostActionPlaceholderResolver,
    private val webhookAdapter: PostActionWebhookAdapter,
    private val scriptAdapter: PostActionScriptAdapter,
    private val eventBus: EventBus,
    private val postMutationLock: PostMutationLock,
) {
    private val log by LoggerDelegate()

    fun execute(postEntityId: Long) {
        postMutationLock.withLock(postEntityId) {
            val action = dataAccessService.findPostAction(postEntityId) ?: return@withLock
            val settings = settingsService.settings.automationSettings
            if (!settings.isActive()) {
                publish(dataAccessService.updatePostAction(action.copy(state = ActionState.SKIPPED)))
                return@withLock
            }
            val post = runCatching { dataAccessService.findPostByEntityId(postEntityId) }.getOrNull()
            if (post == null) {
                publish(
                    dataAccessService.updatePostAction(
                        action.copy(state = ActionState.SKIPPED, lastError = "Post no longer exists")
                    )
                )
                return@withLock
            }
            val metadata = dataAccessService.findMetadataByPostEntityId(postEntityId).orElse(null)
            val missing = placeholderResolver.missingFields(settings, metadata)
            if (missing.isNotEmpty()) {
                publish(
                    dataAccessService.updatePostAction(
                        action.copy(state = ActionState.AWAITING_REVIEW, missingFields = missing)
                    )
                )
                return@withLock
            }
            var artifact: Path? = null
            var moved = false
            try {
                var currentPost = post
                artifact = resolveArtifact(postEntityId, post, action)
                if (settings.action == TriggerAction.MOVE) {
                    val destinationDirectory = placeholderResolver.resolveMoveDestination(settings, post, metadata)
                    artifact = fileSystemAdapter.move(artifact, destinationDirectory, settings.moveOverride)
                    moved = true
                    if (!settings.compress) {
                        currentPost = post.copy(
                            downloadDirectory = artifact.parent?.toString() ?: post.downloadDirectory,
                            folderName = artifact.name,
                        )
                        dataAccessService.updatePost(currentPost)
                    }
                }
                val workingDirectory = if (Files.isDirectory(artifact)) {
                    artifact
                } else {
                    Path.of(currentPost.downloadDirectory, currentPost.folderName)
                        .takeIf { Files.isDirectory(it) }
                        ?: artifact.parent
                        ?: Path.of(currentPost.downloadDirectory)
                }
                executeStrategy(settings, currentPost, metadata, artifact, workingDirectory)
                val done = dataAccessService.updatePostAction(
                    action.copy(
                        action = settings.action,
                        state = ActionState.DONE,
                        lastError = "",
                        missingFields = emptyList(),
                        artifactPath = if (settings.action == TriggerAction.MOVE) artifact.pathString else action.artifactPath,
                        artifactType = if (settings.action == TriggerAction.MOVE) {
                            archiveAdapter.artifactTypeOf(artifact)
                        } else {
                            action.artifactType
                        },
                    )
                )
                publish(done)
                if (settingsService.settings.downloadSettings.clearCompleted) {
                    dataAccessService.removeAll(listOf(postEntityId))
                }
            } catch (e: Exception) {
                log.error("Automation failed for post #$postEntityId", e)
                publish(
                    dataAccessService.updatePostAction(
                        action.copy(
                            action = settings.action,
                            state = ActionState.FAILED,
                            lastError = e.message ?: e.toString(),
                            artifactPath = if (settings.action == TriggerAction.MOVE && moved) {
                                artifact?.pathString ?: action.artifactPath
                            } else {
                                action.artifactPath
                            },
                            artifactType = if (settings.action == TriggerAction.MOVE && moved) {
                                artifact?.let(archiveAdapter::artifactTypeOf) ?: action.artifactType
                            } else {
                                action.artifactType
                            },
                        )
                    )
                )
            }
        }
    }

    private fun executeStrategy(
        settings: AutomationSettings,
        post: PostEntity,
        metadata: MetadataEntity?,
        artifact: Path?,
        workingDirectory: Path,
    ) {
        when (settings.action) {
            TriggerAction.WEBHOOK -> webhookAdapter.call(settings, post, metadata, artifact)
            TriggerAction.SCRIPT -> scriptAdapter.run(settings, post, workingDirectory, metadata, artifact)
            else -> Unit
        }
    }

    private fun resolveArtifact(
        postEntityId: Long,
        post: PostEntity,
        action: PostActionEntity? = null,
    ): Path {
        val triggerArtifact = action?.artifactPath
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Path.of(it) }.getOrNull() }
            ?.takeIf { Files.exists(it) }
        val processing = dataAccessService.findPostProcessingAction(postEntityId)
        val persisted = processing?.artifactPath
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Path.of(it) }.getOrNull() }
            ?.takeIf { Files.exists(it) }
        val compressed = if (settingsService.settings.automationSettings.compress) {
            persisted?.takeIf {
                processing?.artifactType == ArtifactType.ZIP && Files.isRegularFile(it)
            }
        } else {
            persisted
        }
        val preferred = if (settingsService.settings.automationSettings.compress) {
            compressed ?: triggerArtifact
        } else {
            triggerArtifact ?: compressed
        }
        return preferred ?: Path.of(post.downloadDirectory, post.folderName)
    }

    private fun publish(action: PostActionEntity) {
        eventBus.publishEvent(PostActionUpdateEvent(action))
    }
}
