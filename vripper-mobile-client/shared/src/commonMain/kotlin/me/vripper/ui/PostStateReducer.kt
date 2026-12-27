package me.vripper.ui

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.vripper.api.EndpointApi
import me.vripper.data.Post
import me.vripper.data.PostChange
import me.vripper.data.PostState

internal data class PostStateUpdate(
    val upserts: List<Post> = emptyList(),
    val removedIds: List<Long> = emptyList(),
    val snapshot: Boolean = false,
)

internal class PostStateReducer {
    private val mutex = Mutex()
    private val posts = LinkedHashMap<Long, Post>()
    private val tombstones = HashMap<Long, Long>()
    private var watermark = 0L
    private var lastSeenRevision = 0L

    suspend fun applySnapshot(state: PostState): PostStateUpdate = mutex.withLock {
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
        PostStateUpdate(upserts = upserts, removedIds = removed, snapshot = true)
    }

    suspend fun isRevisionGap(change: PostChange): Boolean = mutex.withLock {
        change.revision > maxOf(watermark, lastSeenRevision) + 1
    }

    suspend fun applyChange(change: PostChange): PostStateUpdate? = mutex.withLock {
        if (change.revision <= watermark) {
            return@withLock null
        }
        val postEntityId = change.postEntityId
        val postRevision = posts[postEntityId]?.revision ?: 0L
        val tombstoneRevision = tombstones[postEntityId] ?: 0L
        if (change.revision <= maxOf(postRevision, tombstoneRevision)) {
            return@withLock null
        }
        lastSeenRevision = maxOf(lastSeenRevision, change.revision)
        if (change.deleted) {
            val removed = if (posts.remove(postEntityId) != null) listOf(postEntityId) else emptyList()
            tombstones[postEntityId] = change.revision
            return@withLock PostStateUpdate(removedIds = removed)
        }
        val post = change.post ?: return@withLock null
        if (post.id != postEntityId) {
            return@withLock null
        }
        posts[post.id] = post
        tombstones.remove(post.id)
        PostStateUpdate(upserts = listOf(post))
    }

    suspend fun postsSnapshot(): List<Post> = mutex.withLock { posts.values.toList() }

    suspend fun removeLocal(ids: Collection<Long>) = mutex.withLock {
        ids.forEach { id ->
            posts.remove(id)
            tombstones.remove(id)
        }
    }
}

internal fun EndpointApi.postStateUpdates(reducer: PostStateReducer): Flow<PostStateUpdate> = channelFlow {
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
