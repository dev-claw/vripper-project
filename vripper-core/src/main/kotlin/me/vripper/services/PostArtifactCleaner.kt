package me.vripper.services

import me.vripper.data.repositories.ImageRepository
import me.vripper.data.repositories.PostActionRepository
import me.vripper.entities.ArtifactType
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostEntity
import java.nio.file.Files
import java.nio.file.Path

/**
 * Deletes downloaded post files and processed artifacts without touching post rows.
 * A post folder is removed only when it becomes empty; remaining files (metadata,
 * subtitles, ...) keep the folder in place. Zip artifacts produced by post processing
 * are kept even though they contain the same images.
 */
internal class PostArtifactCleaner(
    private val database: DatabaseExecutor,
    private val imageRepository: ImageRepository,
    private val postActionRepository: PostActionRepository,
    private val findPost: (Long) -> PostEntity?,
) {
    private class PostArtifacts(
        val processing: PostActionEntity?,
        val trigger: PostActionEntity?,
        val processingPath: Path?,
        val triggerPath: Path?,
    )

    fun deletePostImages(postEntityIds: List<Long>) {
        postEntityIds.forEach { postEntityId ->
            val post = findPost(postEntityId) ?: return@forEach
            val filenames = runCatching {
                database.readTransaction {
                    imageRepository.findByPostEntityId(postEntityId)
                        .map { it.filename }
                        .filter { it.isNotBlank() }
                        .toSet()
                }
            }.getOrDefault(emptySet())
            val processing = findAction(postEntityId, PostActionType.POST_PROCESSING)
            val trigger = findAction(postEntityId, PostActionType.TRIGGER)
            val artifacts = PostArtifacts(
                processing = processing,
                trigger = trigger,
                processingPath = resolveArtifactPath(processing),
                triggerPath = resolveArtifactPath(trigger),
            )
            val originalFolder = runCatching {
                Path.of(post.downloadDirectory, post.folderName)
            }.getOrNull() ?: return@forEach
            deletePostFolders(originalFolder, filenames, artifacts)
            deletePostArchives(originalFolder, post.folderName, artifacts)
        }
    }

    private fun findAction(postEntityId: Long, type: PostActionType): PostActionEntity? =
        runCatching {
            database.readTransaction {
                postActionRepository.findByPostIdAndType(postEntityId, type)
            }
        }.getOrNull()

    private fun resolveArtifactPath(action: PostActionEntity?): Path? =
        action?.artifactPath
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Path.of(it) }.getOrNull() }

    private fun deletePostFolders(
        originalFolder: Path,
        filenames: Set<String>,
        artifacts: PostArtifacts,
    ) {
        val folders = listOfNotNull(
            originalFolder,
            artifacts.triggerPath?.takeIf {
                artifacts.trigger?.artifactType == ArtifactType.FOLDER || Files.isDirectory(it)
            },
            artifacts.processingPath?.takeIf {
                artifacts.processing?.artifactType == ArtifactType.FOLDER || Files.isDirectory(it)
            },
        ).distinct()
        folders.forEach { folder ->
            when {
                Files.isDirectory(folder) -> deleteMatchingFilesAndEmptyFolder(folder, filenames)
                Files.isRegularFile(folder) -> runCatching { Files.deleteIfExists(folder) }
            }
        }
    }

    private fun deleteMatchingFilesAndEmptyFolder(folder: Path, filenames: Set<String>) {
        runCatching {
            Files.newDirectoryStream(folder).use { stream ->
                stream.forEach { path ->
                    if (Files.isRegularFile(path) && path.fileName.toString() in filenames) {
                        runCatching { Files.deleteIfExists(path) }
                    }
                }
            }
        }
        runCatching {
            val empty = Files.newDirectoryStream(folder).use { !it.iterator().hasNext() }
            if (empty) {
                Files.deleteIfExists(folder)
            }
        }
    }

    private fun deletePostArchives(
        originalFolder: Path,
        folderName: String,
        artifacts: PostArtifacts,
    ) {
        val keepProcessingZip = artifacts.processing?.artifactType == ArtifactType.ZIP
        val keepTriggerZip = artifacts.trigger?.artifactType == ArtifactType.ZIP
        listOfNotNull(
            artifacts.processingPath?.takeUnless { keepProcessingZip },
            artifacts.triggerPath?.takeUnless { keepTriggerZip },
        )
            .distinct()
            .filter { Files.isRegularFile(it) }
            .forEach { runCatching { Files.deleteIfExists(it) } }
        if (!keepProcessingZip) {
            runCatching {
                Files.deleteIfExists(originalFolder.resolveSibling("$folderName.zip"))
            }
        }
        runCatching {
            Files.deleteIfExists(originalFolder.resolveSibling("$folderName.zip.tmp"))
        }
    }
}
