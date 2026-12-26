package me.vripper.services

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.vripper.model.StateChange
import me.vripper.model.StateChangeType
import me.vripper.model.StateSnapshot
import me.vripper.model.StateStreamEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StateStreamTest {
    @Test
    fun `stream emits snapshot first and ordered changes newer than snapshot`() = runBlocking {
        val shared = MutableSharedFlow<StateChange<String>>(extraBufferCapacity = 16)
        val captured = CompletableDeferred<Unit>()
        val flow = stateEventStream(shared) {
            captured.complete(Unit)
            StateSnapshot(3, listOf("a", "b"))
        }
        val events = CoroutineScope(Dispatchers.Unconfined).async {
            flow.take(3).toList()
        }
        captured.await()
        shared.emit(StateChange(3, 1, StateChangeType.DELETED))
        shared.emit(StateChange(4, 2, StateChangeType.UPSERT, "b2"))
        shared.emit(StateChange(5, 3, StateChangeType.UPSERT, "c"))
        val result = withTimeout(2_000) { events.await() }
        assertEquals(StateStreamEvent.Snapshot(StateSnapshot(3, listOf("a", "b"))), result[0])
        assertEquals(StateStreamEvent.Change(StateChange(4, 2, StateChangeType.UPSERT, "b2")), result[1])
        assertEquals(StateStreamEvent.Change(StateChange(5, 3, StateChangeType.UPSERT, "c")), result[2])
    }

    @Test
    fun `stream emits fresh snapshot when a revision gap is detected`() = runBlocking {
        val shared = MutableSharedFlow<StateChange<String>>(extraBufferCapacity = 16)
        val snapshots = ArrayDeque(listOf(
            StateSnapshot(1, listOf("a")),
            StateSnapshot(3, listOf("a", "c")),
        ))
        val flow = stateEventStream(shared) { snapshots.removeFirst() }
        val events = CoroutineScope(Dispatchers.Unconfined).async {
            flow.take(2).toList()
        }
        shared.emit(StateChange(3, 3, StateChangeType.UPSERT, "c"))
        val result = withTimeout(2_000) { events.await() }
        assertEquals(StateStreamEvent.Snapshot(StateSnapshot(1, listOf("a"))), result[0])
        assertEquals(StateStreamEvent.Snapshot(StateSnapshot(3, listOf("a", "c"))), result[1])
    }
}
