package me.vripper.gui.utils

import me.vripper.gui.model.PostModel
import me.vripper.utilities.FolderNames

/** Pure preview/validation model for the inline post rename editor. */
internal data class RenamePreview(
    val rawName: String,
    val sanitizedName: String,
    val destinationPath: String,
    val normalized: Boolean,
    val valid: Boolean,
    val error: String?,
)

/**
 * Computes the sanitized folder name and destination path shown before a rename
 * is committed. Uses the same [FolderNames.sanitize] rules as the core task.
 */
internal fun previewRename(currentPath: String, rawName: String): RenamePreview {
    val trimmed = rawName.trim()
    if (trimmed.isBlank()) {
        return RenamePreview(
            rawName = rawName,
            sanitizedName = "",
            destinationPath = "",
            normalized = false,
            valid = false,
            error = "Folder name cannot be empty.",
        )
    }
    val sanitized = FolderNames.sanitize(trimmed)
    return RenamePreview(
        rawName = rawName,
        sanitizedName = sanitized,
        destinationPath = renameDestinationPath(currentPath, sanitized),
        normalized = sanitized != trimmed,
        valid = true,
        error = null,
    )
}

internal fun renameDestinationPath(currentPath: String, sanitizedName: String): String {
    val normalizedPath = currentPath.trimEnd('/', '\\')
    if (normalizedPath.isBlank()) return sanitizedName
    val slash = normalizedPath.lastIndexOf('/')
    val backslash = normalizedPath.lastIndexOf('\\')
    val separatorIndex = maxOf(slash, backslash)
    if (separatorIndex < 0) return sanitizedName
    val separator = if (backslash > slash) '\\' else '/'
    val parent = normalizedPath.substring(0, separatorIndex)
    return when {
        parent.isBlank() && separatorIndex == 0 -> "$separator$sanitizedName"
        parent.isBlank() -> sanitizedName
        else -> "$parent$separator$sanitizedName"
    }
}

internal enum class BulkRenameStatus {
    RENAME,
    NO_CHANGE,
    SKIPPED,
}

internal data class BulkRenameCandidate(
    val id: Long,
    val currentName: String,
    val altTitle: String?,
)

internal data class BulkRenameItem(
    val id: Long,
    val currentName: String,
    val targetInput: String?,
    val targetName: String?,
    val status: BulkRenameStatus,
)

internal fun planBulkRename(candidates: List<BulkRenameCandidate>): List<BulkRenameItem> =
    candidates.map { candidate ->
        val raw = candidate.altTitle?.trim().orEmpty()
        if (raw.isBlank()) {
            BulkRenameItem(
                id = candidate.id,
                currentName = candidate.currentName,
                targetInput = null,
                targetName = null,
                status = BulkRenameStatus.SKIPPED,
            )
        } else {
            val sanitized = FolderNames.sanitize(raw)
            BulkRenameItem(
                id = candidate.id,
                currentName = candidate.currentName,
                targetInput = raw,
                targetName = sanitized,
                status = if (sanitized == candidate.currentName) {
                    BulkRenameStatus.NO_CHANGE
                } else {
                    BulkRenameStatus.RENAME
                },
            )
        }
    }

internal fun planBulkRenameForPosts(posts: List<PostModel>): List<BulkRenameItem> =
    planBulkRename(
        posts.map { post ->
            BulkRenameCandidate(
                id = post.id,
                currentName = post.folderName,
                altTitle = post.altTitles.firstOrNull { it.isNotBlank() },
            )
        }
    )

internal fun bulkRenameCount(items: List<BulkRenameItem>): Int =
    items.count { it.status == BulkRenameStatus.RENAME }
