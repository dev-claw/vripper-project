package me.vripper.tasks

import me.vripper.entities.ActionState
import me.vripper.entities.PostEntity
import me.vripper.services.DataAccessService
import me.vripper.services.PostActionService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate

internal class PostActionTask(
    override val postEntityId: Long,
    private val dataAccessService: DataAccessService,
    private val postActionService: PostActionService,
) : ITask {
    private val log by LoggerDelegate()

    override val title = "Applying post actions"

    override val category = TaskCategory.AUTOMATION

    override val description = "Applying post actions to post #$postEntityId"

    override suspend fun run(): TaskResult {
        var post: PostEntity? = null
        return try {
            if (!dataAccessService.exists(postEntityId)) {
                return TaskResult.warning("Post #$postEntityId no longer exists")
            }
            val currentPost = dataAccessService.findPostByEntityId(postEntityId)
            post = currentPost
            LogContext.with(threadId = currentPost.vgThreadId, postId = currentPost.vgPostId) {
                postActionService.execute(postEntityId)
                val action = dataAccessService.findPostAction(postEntityId)
                val result = action?.lastError?.takeIf { it.isNotBlank() }
                    ?: "Automation completed for post #$postEntityId"
                val status = when (action?.state) {
                    ActionState.FAILED -> TaskStatus.FAILURE
                    ActionState.AWAITING_REVIEW -> TaskStatus.WARNING
                    else -> TaskStatus.SUCCESS
                }
                TaskResult(status, result)
            }
        } catch (e: Exception) {
            post?.let { LogContext.set(threadId = it.vgThreadId, postId = it.vgPostId) }
            try {
                log.error("Automation failed for post #$postEntityId", e)
                TaskResult.failure("Automation failed for post #$postEntityId: ${e.message ?: e.toString()}")
            } finally {
                LogContext.clear()
            }
        }
    }
}
