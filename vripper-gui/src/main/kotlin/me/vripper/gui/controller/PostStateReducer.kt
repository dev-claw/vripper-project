package me.vripper.gui.controller

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import me.vripper.model.Post
import me.vripper.model.PostChange
import me.vripper.model.PostState
import me.vripper.services.IAppEndpointService

internal data class PostStateUpdate(
    val upserts: List<Post> = emptyList(),
    val removedIds: List<Long> = emptyList(),
    val snapshot: Boolean = false,
)

/**
 * Revision-aware client reducer for post state.
 *
 * Snapshot application is authoritative at its watermark for every local row whose revision
 * is not newer than that watermark. Live changes are rejected when they are stale relative to
 * either the snapshot watermark or an already applied per-id revision/tombstone.
 */
internal class PostStateReducer {
    private val posts = LinkedHashMap<Long, Post>()
    private val tombstones = HashMap<Long, Long>()
    private var watermark = 0L
    private var lastSeenRevision = 0L

    @Synchronized
    fun reset() {
        posts.clear()
        tombstones.clear()
        watermark = 0L
        lastSeenRevision = 0L
    }

    @Synchronized
    fun currentPost(postEntityId: Long): Post? = posts[postEntityId]

    @Synchronized
    fun applySnapshot(state: PostState): PostStateUpdate {
        val snapshotIds = state.posts.mapTo(HashSet()) { it.id }
        val upserts = ArrayList<Post>()
        state.posts.forEach { post ->
            val tombstoneRevision = tombstones[post.id] ?: 0L
            val existing = posts[post.id]
            val newerLocal = (existing != null && existing.revision > state.revision) ||
                tombstoneRevision > state.revision
            if (newerLocal) {
                return@forEach
            }
            // Never let a snapshot overlay with an older per-post revision regress a newer
            // local row (dirty snapshots can carry the revision of their last flush).
            if (existing == null || post.revision >= existing.revision) {
                posts[post.id] = post
                tombstones.remove(post.id)
                upserts.add(post)
            }
        }
        val removed = ArrayList<Long>()
        val iterator = posts.entries.iterator()
        while (iterator.hasNext()) {
            val (id, post) = iterator.next()
            if (id !in snapshotIds && post.revision <= state.revision) {
                iterator.remove()
                removed.add(id)
            }
        }
        tombstones.entries.removeIf { it.value <= state.revision }
        watermark = maxOf(watermark, state.revision)
        lastSeenRevision = maxOf(lastSeenRevision, state.revision)
        return PostStateUpdate(upserts = upserts, removedIds = removed, snapshot = true)
    }

    @Synchronized
    fun isRevisionGap(change: PostChange): Boolean =
        change.revision > maxOf(watermark, lastSeenRevision) + 1

    @Synchronized
    fun applyChange(change: PostChange): PostStateUpdate? {
        if (change.revision <= watermark) {
            return null
        }
        val postEntityId = change.postEntityId
        val postRevision = posts[postEntityId]?.revision ?: 0L
        val tombstoneRevision = tombstones[postEntityId] ?: 0L
        if (change.revision <= maxOf(postRevision, tombstoneRevision)) {
            return null
        }
        lastSeenRevision = maxOf(lastSeenRevision, change.revision)
        if (change.deleted) {
            val removed = if (posts.remove(postEntityId) != null) listOf(postEntityId) else emptyList()
            tombstones[postEntityId] = change.revision
            return PostStateUpdate(removedIds = removed)
        }
        val post = change.post ?: return null
        if (post.id != postEntityId) {
            return null
        }
        posts[post.id] = post
        tombstones.remove(post.id)
        return PostStateUpdate(upserts = listOf(post))
    }
}

/**
 * Single ordered stream of post-state updates for one endpoint session: subscribe to the live
 * change stream first, then fetch the snapshot so no change between snapshot and subscription
 * can be lost. A gap in the global revision sequence triggers a fresh snapshot resync; this
 * avoids depending on the event bus retaining every event.
 */
internal fun IAppEndpointService.postStateFlow(reducer: PostStateReducer): Flow<PostStateUpdate> = channelFlow {
    val changes = Channel<PostChange>(Channel.UNLIMITED)
    val streamJob = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            onPostChanges().collect { change -> changes.send(change) }
        } finally {
            changes.close()
        }
    }
    try {
        send(reducer.applySnapshot(getPostState()))
        for (change in changes) {
            if (reducer.isRevisionGap(change)) {
                send(reducer.applySnapshot(getPostState()))
            }
            reducer.applyChange(change)?.let { send(it) }
        }
    } finally {
        streamJob.cancel()
    }
}
