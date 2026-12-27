package me.vripper.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import me.vripper.data.DownloadTask
import me.vripper.data.ForumThread
import me.vripper.data.StateChange
import me.vripper.data.StateChangeType
import me.vripper.data.StateSnapshot
import me.vripper.data.StateStreamEvent

class StateControllersTest {
    private val threadChanges = MutableSharedFlow<StateStreamEvent<ForumThread>>(extraBufferCapacity = 16)
    private val taskChanges = MutableSharedFlow<StateStreamEvent<DownloadTask>>(extraBufferCapacity = 16)
    private var threadState = StateSnapshot<ForumThread>()
    private var taskState = StateSnapshot<DownloadTask>()

    private val api = object : FakeEndpointApi() {
        override suspend fun getThreadState(): StateSnapshot<ForumThread> = threadState
        override fun onThreadChanges(): Flow<StateStreamEvent<ForumThread>> = threadChanges
        override suspend fun getSubscriptionState(): StateSnapshot<ForumThread> = threadState
        override fun onSubscriptionChanges(): Flow<StateStreamEvent<ForumThread>> = threadChanges
        override suspend fun getTaskState(): StateSnapshot<DownloadTask> = taskState
        override fun onTaskChanges(): Flow<StateStreamEvent<DownloadTask>> = taskChanges
        override suspend fun removeThreads(ids: List<Long>) = Unit
        override suspend fun clearThreads() = Unit
        override suspend fun removeSubscriptions(ids: List<Long>) = Unit
        override suspend fun clearSubscriptions() = Unit
        override suspend fun clearTasks() = Unit
    }

    private fun thread(
        threadId: Long,
        entityId: Long = threadId + 1000,
        title: String = "T$threadId",
    ) = ForumThread(
        id = entityId,
        title = title,
        link = "https://example.invalid/threads/$threadId",
        threadId = threadId,
        total = 1,
    )

    private fun task(id: Long, status: String = "RUNNING", updatedAt: String = "2026-01-01T00:00:00") =
        DownloadTask(
            id = id,
            name = "Task $id",
            category = "SCAN",
            description = "",
            status = status,
            result = "",
            createdAt = updatedAt,
            updatedAt = updatedAt,
        )

    @Test
    fun `thread state applies snapshots, ordered changes, clears and ignores stale updates`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = ThreadsController(api, scope)
        try {
            threadChanges.emit(StateStreamEvent.Snapshot(StateSnapshot(2, listOf(thread(1)))))
            assertEquals(listOf(1L), controller.threads.value.map { it.threadId })

            threadChanges.emit(
                StateStreamEvent.Change(StateChange(3, 2, StateChangeType.UPSERT, thread(2)))
            )
            assertEquals(listOf(1L, 2L), controller.threads.value.map { it.threadId })

            threadChanges.emit(
                StateStreamEvent.Change(StateChange(2, 3, StateChangeType.UPSERT, thread(3)))
            )
            assertEquals(listOf(1L, 2L), controller.threads.value.map { it.threadId })

            threadChanges.emit(StateStreamEvent.Change(StateChange(4, 1, StateChangeType.DELETED)))
            assertEquals(listOf(2L), controller.threads.value.map { it.threadId })

            threadChanges.emit(StateStreamEvent.Change(StateChange(5, 0, StateChangeType.CLEARED)))
            assertEquals(emptyList(), controller.threads.value)

            // A refresh snapshot older than the last seen change must not regress state.
            threadState = StateSnapshot(4, listOf(thread(9)))
            controller.refresh()
            assertEquals(emptyList(), controller.threads.value)

            threadState = StateSnapshot(6, listOf(thread(7)))
            controller.refresh()
            assertEquals(listOf(7L), controller.threads.value.map { it.threadId })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `task state applies snapshots, ordered changes and ignores stale refresh snapshots`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = TasksController(api, scope)
        try {
            taskChanges.emit(
                StateStreamEvent.Snapshot(
                    StateSnapshot(1, listOf(task(1, updatedAt = "2026-01-01T00:00:00")))
                )
            )
            assertEquals(listOf(1L), controller.tasks.value.map { it.id })

            taskChanges.emit(
                StateStreamEvent.Change(
                    StateChange(2, 2, StateChangeType.UPSERT, task(2, updatedAt = "2026-01-02T00:00:00"))
                )
            )
            assertEquals(listOf(2L, 1L), controller.tasks.value.map { it.id })

            taskChanges.emit(
                StateStreamEvent.Change(
                    StateChange(2, 3, StateChangeType.UPSERT, task(3, updatedAt = "2026-01-03T00:00:00"))
                )
            )
            assertEquals(listOf(2L, 1L), controller.tasks.value.map { it.id })

            taskChanges.emit(
                StateStreamEvent.Change(
                    StateChange(3, 2, StateChangeType.UPSERT, task(2, status = "FINISHED"))
                )
            )
            assertEquals("FINISHED", controller.tasks.value.first { it.id == 2L }.status)

            taskState = StateSnapshot(2, listOf(task(5)))
            controller.refresh()
            assertEquals(listOf(2L, 1L), controller.tasks.value.map { it.id })

            taskChanges.emit(StateStreamEvent.Change(StateChange(4, 2, StateChangeType.DELETED)))
            assertEquals(listOf(1L), controller.tasks.value.map { it.id })

            taskChanges.emit(StateStreamEvent.Change(StateChange(5, 0, StateChangeType.CLEARED)))
            assertEquals(emptyList(), controller.tasks.value)
        } finally {
            scope.cancel()
        }
    }
}
