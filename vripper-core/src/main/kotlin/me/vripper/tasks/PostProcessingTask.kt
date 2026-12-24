package me.vripper.tasks

import me.vripper.entities.PostEntity
import me.vripper.entities.ProcessingState
import me.vripper.services.DataAccessService
import me.vripper.services.PostActionService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate

internal class PostProcessingTask(
    override val postEntityId: Long,
    private val dataAccessService: DataAccessService,
    private val postActionService: PostActionService,
) : ITask {
    private val log by LoggerDelegate()

    override val title = "Processing post"

    override val category = TaskCategory.PROCESSING

    override val description = "Compressing and processing post #$postEntityId"

    override suspend fun run(): TaskResult {
        var post: PostEntity? = null
        return try {
            if (!dataAccessService.exists(postEntityId)) {
                return TaskResult.warning("Post #$postEntityId no longer exists")
            }
            val currentPost = dataAccessService.findPostByEntityId(postEntityId)
            post = currentPost
            LogContext.with(threadId = currentPost.vgThreadId, postId = currentPost.vgPostId) {
                postActionService.processPost(postEntityId)
                val action = dataAccessService.findPostProcessingAction(postEntityId)
                val result = action?.lastError?.takeIf { it.isNotBlank() } ?: "Processed post #$postEntityId"
                val status = when (action?.processingState) {
                    ProcessingState.FAILED -> TaskStatus.FAILURE
                    else -> TaskStatus.SUCCESS
                }
                TaskResult(status, result)
            }
        } catch (e: Exception) {
            post?.let { LogContext.set(threadId = it.vgThreadId, postId = it.vgPostId) }
            try {
                log.error("Post-processing failed for post #$postEntityId", e)
                TaskResult.failure("Post-processing failed for post #$postEntityId: ${e.message ?: e.toString()}")
            } finally {
                LogContext.clear()
            }
        }
    }
}
