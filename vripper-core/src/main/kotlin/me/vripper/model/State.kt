package me.vripper.model

enum class StateChangeType {
    UPSERT,
    DELETED,
    CLEARED,
}

/** Coherent point-in-time snapshot of a lightweight state domain. */
data class StateSnapshot<T>(
    val revision: Long,
    val items: List<T>,
)

/**
 * Ordered, lightweight state change. [id] is the domain change key (the thread id for threads
 * and subscriptions, the entity id for tasks). Revisions are monotonic per domain for the
 * lifetime of the current stream/server session.
 */
data class StateChange<T>(
    val revision: Long,
    val id: Long,
    val type: StateChangeType,
    val item: T? = null,
)

sealed interface StateStreamEvent<out T> {
    data class Snapshot<T>(val snapshot: StateSnapshot<T>) : StateStreamEvent<T>
    data class Change<T>(val change: StateChange<T>) : StateStreamEvent<T>
}
