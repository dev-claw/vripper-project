package me.vripper.services

import me.vripper.data.repositories.PostActionRepository
import me.vripper.data.repositories.PostRepository
import me.vripper.entities.ActionState
import me.vripper.entities.PostActionType
import me.vripper.entities.ProcessingState
import me.vripper.event.ErrorCountEvent
import me.vripper.event.EventBus
import me.vripper.event.PostDeleteEvent
import me.vripper.model.ErrorCount
import me.vripper.utilities.LoggerDelegate

/**
 * Owns post removal and automation-aware clearing: flushes buffered download state,
 * optionally deletes downloaded artifacts, removes rows through the persistence writer,
 * and publishes the standard delete/error-count events.
 */
internal class PostDeletionService(
    private val settingsService: SettingsService,
    private val database: DatabaseExecutor,
    private val persistenceWriter: PersistenceWriter,
    private val postRepository: PostRepository,
    private val postActionRepository: PostActionRepository,
    private val postArtifactCleaner: PostArtifactCleaner,
    private val eventBus: EventBus,
) {
    private val log by LoggerDelegate()

    fun remove(postEntityIds: List<Long>, deleteImages: Boolean = false) {
        // Make sure no batched snapshot can resurrect rows after they are deleted.
        persistenceWriter.flushPersistence()
        if (deleteImages) {
            postArtifactCleaner.deletePostImages(postEntityIds)
        }
        persistenceWriter.deletePosts(postEntityIds)
        publishPostDeleteEvent(postEntityIds)
        publishErrorCountEvent(persistenceWriter.countImagesInError())
    }

    suspend fun removeAsync(postEntityIds: List<Long>, deleteImages: Boolean = false) {
        persistenceWriter.flushPersistence()
        if (deleteImages) {
            postArtifactCleaner.deletePostImages(postEntityIds)
        }
        database.io { persistenceWriter.deletePosts(postEntityIds) }
        publishPostDeleteEvent(postEntityIds)
        publishErrorCountEvent(database.io { persistenceWriter.countImagesInError() })
    }

    private fun publishPostDeleteEvent(postEntityIds: List<Long>) {
        log.debug("[{}] Publishing event: PostDeleteEvent for {} posts", System.currentTimeMillis(), postEntityIds.size)
        eventBus.publishEvent(PostDeleteEvent(postEntityIds = postEntityIds))
    }

    private fun publishErrorCountEvent(errorCount: Int) {
        log.debug("[{}] Publishing event: ErrorCountEvent after post deletion", System.currentTimeMillis())
        eventBus.publishEvent(ErrorCountEvent(ErrorCount(errorCount)))
    }

    fun clearCompleted(deleteImages: Boolean = false): List<Long> {
        val completed = database.readTransaction {
            postRepository.findCompleted().filter { isActionTerminal(it) }
        }
        remove(completed, deleteImages)
        return completed
    }

    suspend fun clearCompletedAsync(deleteImages: Boolean = false): List<Long> {
        val completed = database.dbQuery {
            postRepository.findCompleted().filter { isActionTerminal(it) }
        }
        removeAsync(completed, deleteImages)
        return completed
    }

    private fun isActionTerminal(postEntityId: Long): Boolean {
        val automation = settingsService.settings.automationSettings
        if (automation.hasPostProcessing()) {
            val processing = postActionRepository.findByPostIdAndType(
                postEntityId,
                PostActionType.POST_PROCESSING,
            )
            if (processing != null &&
                processing.processingState != ProcessingState.DONE &&
                processing.processingState != ProcessingState.FAILED &&
                processing.processingState != ProcessingState.NONE
            ) {
                return false
            }
        }
        if (automation.isActive()) {
            val trigger = postActionRepository.findByPostIdAndType(
                postEntityId,
                PostActionType.TRIGGER,
            ) ?: return true
            return trigger.state == ActionState.DONE ||
                trigger.state == ActionState.FAILED ||
                trigger.state == ActionState.SKIPPED ||
                trigger.state == ActionState.NONE
        }
        return true
    }

    fun removeAll(postEntityIds: List<Long> = emptyList(), deleteImages: Boolean = false) {
        val ids = if (postEntityIds.isNotEmpty()) {
            postEntityIds
        } else {
            database.readTransaction { postRepository.findAllIds() }
        }
        remove(ids, deleteImages)
    }

    suspend fun removeAllAsync(postEntityIds: List<Long> = emptyList(), deleteImages: Boolean = false) {
        val ids = if (postEntityIds.isNotEmpty()) {
            postEntityIds
        } else {
            database.dbQuery { postRepository.findAllIds() }
        }
        removeAsync(ids, deleteImages)
    }
}
