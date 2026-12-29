package me.vripper.tasks

import me.vripper.services.DataAccessService
import me.vripper.services.PostMutationLock
import me.vripper.services.download.DownloadService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.PathUtils
import kotlin.io.path.Path
import kotlin.io.path.exists

internal class RenameTask(
    override val postEntityId: Long,
    private val newName: String,
    private val dataAccessService: DataAccessService,
    private val downloadService: DownloadService,
    private val postMutationLock: PostMutationLock = PostMutationLock.shared,
) : ITask {
    private val log by LoggerDelegate()

    override val title = "Renaming post"

    override val category = TaskCategory.RENAME

    override val description = "Renaming post #$postEntityId to \"$newName\""

    override suspend fun run(): TaskResult {
        return try {
            postMutationLock.withLock(postEntityId) {
                if (!dataAccessService.exists(postEntityId)) {
                    return@withLock TaskResult.warning("Post #$postEntityId no longer exists")
                }
                val folderName = PathUtils.sanitize(newName)
                downloadService.rename(postEntityId, folderName) {
                    val post = dataAccessService.findPostByEntityId(postEntityId)
                    LogContext.set(threadId = post.vgThreadId, postId = post.vgPostId)
                    try {
                        if (Path(post.downloadDirectory, post.folderName).exists()) {
                            PathUtils.rename(
                                dataAccessService.findImagesByPostEntityId(postEntityId),
                                post.downloadDirectory,
                                post.folderName,
                                newName
                            )
                        }
                        dataAccessService.updatePost(
                            post.copy(folderName = folderName)
                        )
                    } finally {
                        LogContext.clear()
                    }
                }
                TaskResult.success("Renamed post #$postEntityId to \"$newName\"")
            }
        } catch (e: Exception) {
            log.error("Failed to rename post #$postEntityId", e)
            TaskResult.failure("Failed to rename post #$postEntityId: ${e.message ?: e.toString()}")
        }
    }
}
