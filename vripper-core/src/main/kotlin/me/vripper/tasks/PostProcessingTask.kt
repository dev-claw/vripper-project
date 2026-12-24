package me.vripper.tasks

import me.vripper.entities.PostEntity
import me.vripper.services.DataAccessService
import me.vripper.services.PostActionService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

internal class PostProcessingTask(
    override val postEntityId: Long,
) : KoinComponent, ITask {
    private val log by LoggerDelegate()
    private val dataAccessService by inject<DataAccessService>()
    private val postActionService by inject<PostActionService>()
    override var status = TaskStatus.WAITING
        private set

    override var result = ""
        private set

    override val title = "Processing post"

    override val category = TaskCategory.PROCESSING

    override val description = "Compressing and processing post #$postEntityId"

    override suspend fun run() {
        status = TaskStatus.RUNNING
        var post: PostEntity? = null
        try {
            if (!dataAccessService.exists(postEntityId)) {
                status = TaskStatus.WARNING
                result = "Post #$postEntityId no longer exists"
                return
            }
            val currentPost = dataAccessService.findPostByEntityId(postEntityId)
            post = currentPost
            LogContext.with(threadId = currentPost.vgThreadId, postId = currentPost.vgPostId) {
                postActionService.processPost(postEntityId)
                val action = dataAccessService.findPostProcessingAction(postEntityId)
                result = action?.lastError?.takeIf { it.isNotBlank() } ?: "Processed post #$postEntityId"
                status = when (action?.processingState) {
                    me.vripper.entities.ProcessingState.FAILED -> TaskStatus.FAILURE
                    else -> TaskStatus.SUCCESS
                }
            }
        } catch (e: Exception) {
            post?.let { LogContext.set(threadId = it.vgThreadId, postId = it.vgPostId) }
            try {
                status = TaskStatus.FAILURE
                result = "Post-processing failed for post #$postEntityId: ${e.message ?: e.toString()}"
                log.error("Post-processing failed for post #$postEntityId", e)
            } finally {
                LogContext.clear()
            }
        }
    }
}
