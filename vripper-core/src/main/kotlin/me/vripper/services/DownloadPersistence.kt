package me.vripper.services

import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status

/**
 * Narrow persistence contract consumed by the download pipeline. Keeping this separate from
 * the broader DataAccessService facade makes the coordinator's actual storage requirements
 * explicit and prevents unrelated post/library operations from leaking into the pipeline.
 */
internal interface DownloadPersistence {
    fun flushPersistenceNow()
    fun findAllPosts(): List<PostEntity>
    fun findPost(postEntityId: Long): PostEntity?
    fun findPostAndImagesNotCompleted(postEntityId: Long): Pair<PostEntity, List<ImageEntity>>?
    fun findAllNonCompletedPostEntityIds(): List<Long>

    fun updatePosts(postEntities: List<PostEntity>)
    fun updateImages(imageEntities: List<ImageEntity>)
    fun updateImage(imageEntity: ImageEntity)
    fun updatePostQueueStatuses(statuses: Map<Long, Status>)
    fun queueImages(imageEntities: List<ImageEntity>)
    fun queueImage(imageEntity: ImageEntity)
    fun queuePostAndImage(postEntity: PostEntity, imageEntity: ImageEntity)
    fun notifyImageProgress(imageEntity: ImageEntity)

    fun finishPost(id: Long, automatic: Boolean = false)
    fun finishPosts(postEntityIds: List<Long>, automatic: Boolean = false)
    fun stopImagesByPostEntityIdAndIsNotCompleted()
    fun stopImagesByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>)

    fun countImagesInError(): Int
}
