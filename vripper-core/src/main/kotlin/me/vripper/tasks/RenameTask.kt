package me.vripper.tasks

import me.vripper.entities.ImageEntity
import me.vripper.services.DataAccessService
import me.vripper.services.PostMutationLock
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.PathUtils
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries

internal class RenameTask(
    override val postEntityId: Long,
    private val newName: String,
    private val dataAccessService: DataAccessService,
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
                dataAccessService.findPostByEntityId(postEntityId).let { post ->
                    LogContext.set(threadId = post.vgThreadId, postId = post.vgPostId)
                    try {
                        val sanitized = PathUtils.sanitize(newName)
                        val oldDir = Path(post.downloadDirectory, post.folderName)
                        val newDir = Path(post.downloadDirectory, sanitized)
                        val rollback = renameDirectory(
                            post.downloadDirectory,
                            post.folderName,
                            sanitized,
                            dataAccessService.findImagesByPostEntityId(postEntityId),
                            oldDir,
                            newDir,
                        )
                        try {
                            dataAccessService.updatePost(post.copy(folderName = sanitized))
                        } catch (e: Exception) {
                            rollback?.let { undo ->
                                runCatching { undo() }.onFailure(e::addSuppressed)
                            }
                            throw e
                        }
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

    /**
     * Moves the post directory contents to the sanitized folder name. Returns a
     * rollback action when the filesystem changed, so a failed database update
     * can restore the old folder instead of leaving disk and DB inconsistent.
     */
    private fun renameDirectory(
        downloadDirectory: String,
        oldFolder: String,
        newFolder: String,
        images: List<ImageEntity>,
        oldDir: Path,
        newDir: Path,
    ): (() -> Unit)? {
        if (!oldDir.exists() || oldDir == newDir) return null
        val caseOnly = Files.exists(newDir) &&
                runCatching { Files.isSameFile(oldDir, newDir) }.getOrDefault(false)
        if (caseOnly) {
            PathUtils.rename(images, downloadDirectory, oldFolder, newFolder)
            return {
                PathUtils.rename(emptyList(), downloadDirectory, newFolder, oldFolder)
            }
        }

        val oldEntries = oldDir.listDirectoryEntries().mapTo(HashSet()) { it.fileName }
        val newDirExisted = Files.isDirectory(newDir)
        val newEntriesBefore = if (newDirExisted) {
            newDir.listDirectoryEntries().mapTo(HashSet()) { it.fileName }
        } else {
            emptySet()
        }
        try {
            PathUtils.rename(images, downloadDirectory, oldFolder, newFolder)
            moveRemainingFiles(oldDir, newDir)
        } catch (e: Exception) {
            rollbackMovedEntries(oldDir, newDir, oldEntries - newEntriesBefore, newDirExisted, e)
            throw e
        }
        return {
            rollbackMovedEntries(oldDir, newDir, oldEntries - newEntriesBefore, newDirExisted, null)
        }
    }

    /**
     * A worker may have just moved a file into the post folder before its finished image row
     * was recorded. Post rename therefore moves every remaining file too, so no image is left
     * behind in the old directory.
     */
    private fun moveRemainingFiles(oldDir: Path, newDir: Path) {
        if (!oldDir.exists() || !Files.isDirectory(newDir) || oldDir == newDir) return
        oldDir.listDirectoryEntries().forEach { entry ->
            val target = newDir.resolve(entry.fileName)
            if (Files.exists(target)) return@forEach
            try {
                Files.move(entry, target, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(entry, target)
            }
        }
        runCatching {
            if (oldDir.listDirectoryEntries().isEmpty()) Files.delete(oldDir)
        }
    }

    /**
     * Best-effort undo of a partially completed directory move. Restores every
     * file that existed in the old directory before the rename and is now in the
     * new directory, then removes the new directory when we created it.
     */
    private fun rollbackMovedEntries(
        oldDir: Path,
        newDir: Path,
        movedNames: Set<Path>,
        newDirExisted: Boolean,
        failure: Exception?,
    ) {
        fun recordRollbackFailure(t: Throwable) {
            if (failure != null) {
                failure.addSuppressed(t)
            } else {
                log.warn("Failed to roll back rename entries in $newDir", t)
            }
        }
        if (movedNames.isNotEmpty() && Files.isDirectory(newDir)) {
            runCatching { Files.createDirectories(oldDir) }
                .onFailure(::recordRollbackFailure)
            movedNames.forEach { name ->
                val moved = newDir.resolve(name)
                val restored = oldDir.resolve(name)
                if (Files.exists(moved) && !Files.exists(restored)) {
                    try {
                        try {
                            Files.move(moved, restored, StandardCopyOption.ATOMIC_MOVE)
                        } catch (_: AtomicMoveNotSupportedException) {
                            Files.move(moved, restored)
                        }
                    } catch (t: Throwable) {
                        recordRollbackFailure(t)
                    }
                }
            }
        }
        if (!newDirExisted && Files.isDirectory(newDir)) {
            runCatching {
                if (newDir.listDirectoryEntries().isEmpty()) Files.delete(newDir)
            }.onFailure(::recordRollbackFailure)
        }
    }
}
