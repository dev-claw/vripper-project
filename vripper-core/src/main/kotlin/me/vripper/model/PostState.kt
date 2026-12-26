package me.vripper.model

import kotlinx.serialization.Serializable

/**
 * Immutable revisioned post snapshot. [revision] is the global post-state watermark at which
 * the snapshot was captured; every post in [posts] has a revision at or below it.
 */
@Serializable
data class PostState(
    val revision: Long = 0,
    val posts: List<Post> = emptyList(),
)

/**
 * Single change-stream payload for posts. An upsert carries an immutable [post] snapshot; a
 * delete carries [deleted] = true and no post. Revisions are globally monotonic and durable.
 */
@Serializable
data class PostChange(
    val revision: Long,
    val postEntityId: Long,
    val deleted: Boolean = false,
    val post: Post? = null,
)
