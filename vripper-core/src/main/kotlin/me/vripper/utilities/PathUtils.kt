package me.vripper.utilities

import me.vripper.entities.ImageEntity
import me.vripper.exception.RenameException
import me.vripper.model.Settings
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlin.io.path.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.pathString


internal object PathUtils {
    private val log by LoggerDelegate()
    private val imageExtensions = listOf("bmp", "gif", "jpg", "jpeg", "png", "webp")
    private val illegalCharacters = Regex("""[.\\/:*?"<>|\p{Cntrl}]""")
    private val windowsReservedNames: Set<String> = buildSet {
        addAll(listOf("CON", "PRN", "AUX", "NUL"))
        (1..9).forEach {
            add("COM$it")
            add("LPT$it")
        }
    }
    private const val MAX_COMPONENT_BYTES = 240
    private val driveLetter = Regex("""[A-Za-z]:\\""")


    /**
     * How [path] is saved, so it still works when the portable app gets another drive letter:
     * relative when it is inside [portableDir], without the drive letter when it is elsewhere on the
     * same drive. Paths on other drives are kept as they are.
     */
    fun toSavedPath(path: String, portableDir: Path? = ApplicationProperties.PORTABLE_DIR): String {
        portableDir ?: return path
        val absolute = runCatching { portableDir.resolve(path).normalize() }.getOrNull() ?: return path
        if (absolute.startsWith(portableDir)) {
            return portableDir.relativize(absolute).invariantSeparatorsPathString.ifEmpty { "." }
        }
        val root = absolute.root
        if (root != portableDir.root || !driveLetter.matches(root.pathString)) return path
        return "/" + root.relativize(absolute).invariantSeparatorsPathString
    }

    /** The full path for a path saved by [toSavedPath]. */
    fun fromSavedPath(path: String, portableDir: Path? = ApplicationProperties.PORTABLE_DIR): String {
        portableDir ?: return path
        val saved = runCatching { Path.of(path) }.getOrNull() ?: return path
        return if (saved.isAbsolute) path else portableDir.resolve(saved).normalize().pathString
    }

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
        var sanitizedPath = path.replace(illegalCharacters, "_")
            .trim()
            .trimEnd('.', ' ')
        if (sanitizedPath.isBlank()) {
            sanitizedPath = "_"
        }
        if (sanitizedPath.substringBefore('.').uppercase() in windowsReservedNames) {
            sanitizedPath = "_$sanitizedPath"
        }
        sanitizedPath = truncateToBytes(sanitizedPath, MAX_COMPONENT_BYTES)
            .trimEnd('.', ' ')
            .ifBlank { "_" }
        log.debug(String.format("%s sanitized to %s", path, sanitizedPath))
        return sanitizedPath
    }

    private fun truncateToBytes(value: String, maxBytes: Int): String {
        if (value.toByteArray(Charsets.UTF_8).size <= maxBytes) {
            return value
        }
        val result = StringBuilder()
        var byteCount = 0
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val codePointBytes = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (byteCount + codePointBytes > maxBytes) {
                break
            }
            result.appendCodePoint(codePoint)
            byteCount += codePointBytes
            index += Character.charCount(codePoint)
        }
        return result.toString()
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