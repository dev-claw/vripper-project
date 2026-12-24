package me.vripper.tasks

import me.vripper.services.DataAccessService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.PathUtils
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.io.path.Path
import kotlin.io.path.exists

internal class RenameTask(
    override val postEntityId: Long,
    private val newName: String,
) : KoinComponent, ITask {
    private val log by LoggerDelegate()
    private val dataAccessService by inject<DataAccessService>()
    override var status = TaskStatus.WAITING
        private set

    override var result = ""
        private set

    override val title = "Renaming post"

    override val category = TaskCategory.RENAME

    override val description = "Renaming post #$postEntityId to \"$newName\""

    override suspend fun run() {
        status = TaskStatus.RUNNING
        try {
            synchronized(postEntityId.toString().intern()) {
                if (!dataAccessService.exists(postEntityId)) {
                    status = TaskStatus.WARNING
                    result = "Post #$postEntityId no longer exists"
                    return
                }
                dataAccessService.findPostByEntityId(postEntityId).let { post ->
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
                        post.folderName = PathUtils.sanitize(newName)
                        dataAccessService.updatePost(post)
                    } finally {
                        LogContext.clear()
                    }
                }
                status = TaskStatus.SUCCESS
                result = "Renamed post #$postEntityId to \"$newName\""
            }
        } catch (e: Exception) {
            status = TaskStatus.FAILURE
            result = "Failed to rename post #$postEntityId: ${e.message ?: e.toString()}"
            log.error("Failed to rename post #$postEntityId", e)
        }
    }
}
