package me.vripper.model

import kotlinx.serialization.Serializable

/** Coalescable download counters; never carries queue membership. */
@Serializable
data class QueueProgress(
    val running: Int = 0,
    val remaining: Int = 0,
)

/** Ordered post entity ids in the queue; rank is the 1-based position. */
@Serializable
data class QueueRanks(
    val postEntityIds: List<Long> = emptyList(),
) {
    fun rankOf(postEntityId: Long): Long? {
        val index = postEntityIds.indexOf(postEntityId)
        return if (index < 0) null else (index + 1).toLong()
    }

    fun ranksByPostId(): Map<Long, Long> =
        postEntityIds.withIndex().associate { (index, postEntityId) -> postEntityId to (index + 1).toLong() }
}

/** Full queue snapshot returned by `getQueueState()`. */
@Serializable
data class QueueState(
    val progress: QueueProgress = QueueProgress(),
    val ranks: QueueRanks = QueueRanks(),
)
