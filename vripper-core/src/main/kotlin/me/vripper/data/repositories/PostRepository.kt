package me.vripper.data.repositories

import me.vripper.entities.PostEntity
import me.vripper.entities.Status

internal interface PostRepository {
    fun save(postEntities: List<PostEntity>): List<PostEntity>
    fun findById(id: Long): PostEntity?
    fun findByIds(ids: List<Long>): List<PostEntity>
    fun findStatusesByIds(ids: List<Long>): Map<Long, Status>
    fun findCompleted(): List<Long>
    fun findAll(): List<PostEntity>
    fun findAllIds(): List<Long>
    fun existByPostEntityId(postEntityId: Long): Boolean
    fun existByPostId(postId: Long): Boolean
    fun setDownloadingToStopped(): Int
    fun deleteByPostEntityId(postEntityId: Long): Int
    fun update(postEntity: PostEntity)
    fun updateQueueStatusesIfActive(postEntityIds: List<Long>, status: Status): Int
    fun update(postEntities: List<PostEntity>)
    fun deleteAll(postEntityIds: List<Long>)
    fun stopAll()
    fun findAllNonCompletedPostEntityIds(): List<Long>
}