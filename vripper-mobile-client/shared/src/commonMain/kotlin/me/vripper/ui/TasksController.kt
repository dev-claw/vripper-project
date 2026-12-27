package me.vripper.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.vripper.api.EndpointApi
import me.vripper.data.DownloadTask
import me.vripper.data.StateChangeType
import me.vripper.data.StateStreamEvent

class TasksController(
    private val api: EndpointApi,
    private val scope: CoroutineScope,
) {
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()
    private var revision = 0L

    var isLoading by mutableStateOf(true)
        private set

    var isBusy by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    init {
        scope.observeStream(api::onTaskChanges, ::applyStateEvent, ::streamError)
    }

    fun refresh() {
        scope.launch { loadState() }
    }

    fun clear() {
        scope.launch {
            isBusy = true
            try {
                api.clearTasks()
                error = null
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.userMessage("Unable to clear tasks")
            } finally {
                isBusy = false
            }
        }
    }

    private suspend fun loadState() {
        try {
            val snapshot = api.getTaskState()
            if (snapshot.revision >= revision) {
                revision = snapshot.revision
                _tasks.value = snapshot.items.sortedByDescending { it.updatedAt }
            }
            error = null
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            error = t.userMessage("Unable to load tasks")
        } finally {
            isLoading = false
        }
    }

    private fun applyStateEvent(event: StateStreamEvent<DownloadTask>) {
        when (event) {
            is StateStreamEvent.Snapshot -> {
                revision = event.snapshot.revision
                _tasks.value = event.snapshot.items.sortedByDescending { it.updatedAt }
                isLoading = false
                error = null
            }

            is StateStreamEvent.Change -> {
                error = null
                val change = event.change
                if (change.revision <= revision) return
                revision = change.revision
                when (change.type) {
                    StateChangeType.UPSERT -> change.item?.let(::upsert)
                    StateChangeType.DELETED ->
                        _tasks.update { current -> current.filterNot { it.id == change.id } }

                    StateChangeType.CLEARED -> _tasks.value = emptyList()
                }
            }
        }
    }

    private fun streamError(t: Throwable) {
        isLoading = false
        error = t.userMessage("Connection to the server was lost")
    }

    private fun upsert(task: DownloadTask) {
        _tasks.update { current ->
            val index = current.indexOfFirst { it.id == task.id }
            val updated = if (index == -1) {
                current + task
            } else {
                current.toMutableList().also { it[index] = task }
            }
            updated.sortedByDescending { it.updatedAt }
        }
    }
}
