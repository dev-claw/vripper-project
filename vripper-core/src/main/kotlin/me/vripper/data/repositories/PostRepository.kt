package me.vripper.data.repositories

import me.vripper.entities.PostEntity

internal interface PostRepository {
    fun save(postEntities: List<PostEntity>): List<PostEntity>
    fun findById(id: Long): PostEntity?
    fun findByIds(ids: List<Long>): List<PostEntity>
    fun findCompleted(): List<Long>
    fun findAll(): List<PostEntity>
    fun findAllIds(): List<Long>
    fun existByPostEntityId(postEntityId: Long): Boolean
    fun existByPostId(postId: Long): Boolean
    fun update(postEntity: PostEntity)
    fun update(postEntities: List<PostEntity>)
    fun deleteAll(postEntityIds: List<Long>)
    fun findAllNonCompletedPostEntityIds(): List<Long>

    /** Current durable watermark of the global post-state revision counter. */
    fun findCurrentRevision(): Long

    /** Allocates and returns the next globally monotonic post-state revision. */
    fun allocateRevision(): Long
}
