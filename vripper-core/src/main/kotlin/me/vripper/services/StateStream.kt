package me.vripper.services

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import me.vripper.event.EventBus
import me.vripper.event.VripperEvent
import me.vripper.model.StateChange
import me.vripper.model.StateSnapshot
import me.vripper.model.StateStreamEvent

/**
 * Serializes mutations and snapshot capture for one lightweight state domain. Doing the database
 * mutation and event publication under the same lock guarantees that revision order matches
 * mutation order, and a snapshot captured under the lock is coherent with its revision.
 */
internal class StateStream<T>(
    private val eventBus: EventBus,
    private val eventFactory: (StateChange<T>) -> VripperEvent,
) {
    private val lock = ReentrantLock(true)
    private var revision = 0L

    fun mutate(block: () -> StateChange<T>?): StateChange<T>? = lock.withLock {
        val change = block() ?: return@withLock null
        val published = change.copy(revision = revision + 1)
        revision = published.revision
        eventBus.publishEvent(eventFactory(published))
        published
    }

    fun snapshot(read: () -> List<T>): StateSnapshot<T> = lock.withLock {
        StateSnapshot(revision, read())
    }
}

/**
 * Subscribes to live changes before capturing the snapshot, emits the snapshot first and then
 * only changes newer than it. If the live stream loses a revision, a fresh snapshot is emitted
 * on the same stream so clients never apply a gap.
 */
internal fun <T> stateEventStream(
    changes: Flow<StateChange<T>>,
    snapshot: suspend () -> StateSnapshot<T>,
): Flow<StateStreamEvent<T>> = channelFlow {
    val buffered = Channel<StateChange<T>>(Channel.UNLIMITED)
    val streamJob = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            changes.collect { buffered.send(it) }
        } finally {
            buffered.close()
        }
    }
    try {
        val initial = snapshot()
        var currentRevision = initial.revision
        send(StateStreamEvent.Snapshot(initial))
        for (change in buffered) {
            if (change.revision <= currentRevision) {
                continue
            }
            if (change.revision != currentRevision + 1) {
                val fresh = snapshot()
                currentRevision = fresh.revision
                send(StateStreamEvent.Snapshot(fresh))
                if (change.revision <= currentRevision) {
                    continue
                }
            }
            send(StateStreamEvent.Change(change))
            currentRevision = change.revision
        }
    } finally {
        streamJob.cancel()
    }
}
