package me.vripper.utilities

import me.vripper.entities.ImageEntity
import me.vripper.exception.RenameException
import me.vripper.model.Settings
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.*
import kotlin.io.path.Path
import kotlin.io.path.listDirectoryEntries


internal object PathUtils {
    private val log by LoggerDelegate()
    private val imageExtensions = listOf("bmp", "gif", "jpg", "jpeg", "png", "webp")


    fun calculateDownloadPath(
        forum: String, prefixId: String, threadTitle: String, settings: Settings
    ): Path {
        var downloadDirectory = Path.of(settings.downloadSettings.downloadPath)
        if (settings.downloadSettings.forumSubDirectory && forum.isNotBlank()) {
            downloadDirectory = downloadDirectory.resolve(sanitize(forum))
        }
        if (settings.downloadSettings.siteSubDirectory && prefixId.isNotBlank()) {
            downloadDirectory = downloadDirectory.resolve(sanitize(prefixId))
        }
        if (settings.downloadSettings.threadSubLocation && threadTitle.isNotBlank()) {
            downloadDirectory = downloadDirectory.resolve(sanitize(threadTitle))
        }
        return downloadDirectory
    }

    @Throws(RenameException::class)
    fun rename(
        imageEntityList: List<ImageEntity>,
        downloadDirectory: String,
        oldFolder: String,
        newFolder: String
    ) {
        val currentDownloadDirectory = Path(downloadDirectory, oldFolder)
        val newDownloadDirectory = Path(downloadDirectory, sanitize(newFolder))
        val currentName = currentDownloadDirectory.fileName.toString()
        val newName = newDownloadDirectory.fileName.toString()
        if (currentName == newName) {
            return
        }
        val targetIsSameFile = Files.exists(newDownloadDirectory) &&
            Files.exists(currentDownloadDirectory) &&
            Files.isSameFile(currentDownloadDirectory, newDownloadDirectory)
        if (currentName.equals(newName, ignoreCase = true) &&
            (!Files.exists(newDownloadDirectory) || targetIsSameFile)
        ) {
            renameCaseOnly(currentDownloadDirectory, newDownloadDirectory)
            return
        }
        try {
            Files.createDirectories(newDownloadDirectory)
            imageEntityList.filter { it.filename.isNotBlank() }.forEach {
                Files.move(
                    currentDownloadDirectory.resolve(it.filename),
                    newDownloadDirectory.resolve(it.filename),
                    StandardCopyOption.ATOMIC_MOVE
                )
            }
            if (currentDownloadDirectory.listDirectoryEntries().isEmpty()) {
                try {
                    Files.delete(currentDownloadDirectory)
                } catch (e: Exception) {
                    log.error("Failed to delete directory $currentDownloadDirectory", e)
                }
            }
        } catch (e: IOException) {
            throw RenameException(
                String.format(
                    "Failed to move files from %s to %s", currentDownloadDirectory, newDownloadDirectory
                ),
                e
            )
        }
    }

    private fun renameCaseOnly(currentDirectory: Path, newDirectory: Path) {
        val tempDirectory = currentDirectory.resolveSibling(".vripper-rename-${UUID.randomUUID()}")
        try {
            Files.move(currentDirectory, tempDirectory)
            try {
                Files.move(tempDirectory, newDirectory)
            } catch (e: IOException) {
                try {
                    Files.move(tempDirectory, currentDirectory)
                } catch (rollback: IOException) {
                    e.addSuppressed(rollback)
                }
                throw e
            }
        } catch (e: IOException) {
            throw RenameException(
                String.format("Failed to rename %s to %s", currentDirectory, newDirectory),
                e
            )
        }
    }

    /**
     * Will sanitize the image name and remove extension
     *
     * @param path
     * @return Sanitized local path string
     */
    fun sanitize(path: String): String {
        val sanitizedPath = FolderNames.sanitize(path)
        log.debug(String.format("%s sanitized to %s", path, sanitizedPath))
        return sanitizedPath
    }

    fun getExtension(fileName: String): String {
        val extension = if (fileName.contains(".")) fileName.substring(fileName.lastIndexOf(".") + 1) else ""
        return if (!imageExtensions.contains(extension.lowercase())) {
            ""
        } else {
            extension
        }
    }

    fun getFileNameWithoutExtension(fileName: String): String {
        return if (fileName.contains(".")) fileName.substring(
            0,
            fileName.lastIndexOf(".")
        ) else fileName
    }
}