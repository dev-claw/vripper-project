package me.vripper.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.vripper.api.EndpointApi
import me.vripper.data.ForumThread
import me.vripper.data.StateChangeType
import me.vripper.data.StateSnapshot
import me.vripper.data.StateStreamEvent
import me.vripper.data.ThreadPostRef
import me.vripper.data.ThreadSelection

abstract class ThreadListController(
    protected val api: EndpointApi,
    protected val scope: CoroutineScope,
) {
    private val _threads = MutableStateFlow<List<ForumThread>>(emptyList())
    val threads: StateFlow<List<ForumThread>> = _threads.asStateFlow()
    private var revision = 0L

    var isLoading by mutableStateOf(true)
        private set

    var isBusy by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var query by mutableStateOf("")
        private set

    init {
        startObservers()
    }

    fun onQueryChange(value: String) {
        query = value
    }

    fun clearError() {
        error = null
    }

    fun refresh() {
        scope.launch { loadState() }
    }

    fun remove(ids: List<Long>) = action(removeErrorMessage) { removeThreads(ids) }

    fun remove(threadId: Long) = remove(listOf(threadId))

    fun clear() = action(clearErrorMessage) { clearThreads() }

    suspend fun grab(threadId: Long): List<ThreadSelection> = api.grabThread(threadId)

    suspend fun download(posts: List<ThreadPostRef>) = api.downloadThreadPosts(posts)

    protected abstract fun observeThreadChanges(): Flow<StateStreamEvent<ForumThread>>
    protected abstract suspend fun loadThreadState(): StateSnapshot<ForumThread>
    protected abstract suspend fun removeThreads(ids: List<Long>)
    protected abstract suspend fun clearThreads()
    protected abstract val loadErrorMessage: String
    protected abstract val removeErrorMessage: String
    protected abstract val clearErrorMessage: String

    private fun action(errorFallback: String, block: suspend () -> Unit) {
        scope.launch {
            isBusy = true
            try {
                block()
                error = null
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.userMessage(errorFallback)
            } finally {
                isBusy = false
            }
        }
    }

    private suspend fun loadState() {
        try {
            val snapshot = loadThreadState()
            if (snapshot.revision >= revision) {
                revision = snapshot.revision
                _threads.value = snapshot.items
            }
            error = null
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            error = t.userMessage(loadErrorMessage)
        } finally {
            isLoading = false
        }
    }

    private fun startObservers() {
        scope.observeStream(::observeThreadChanges, ::applyStateEvent, ::streamError)
    }

    private fun applyStateEvent(event: StateStreamEvent<ForumThread>) {
        when (event) {
            is StateStreamEvent.Snapshot -> {
                revision = event.snapshot.revision
                _threads.value = event.snapshot.items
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
                        _threads.update { current -> current.filterNot { it.threadId == change.id } }

                    StateChangeType.CLEARED -> _threads.value = emptyList()
                }
            }
        }
    }

    private fun streamError(t: Throwable) {
        isLoading = false
        error = t.userMessage("Connection to the server was lost")
    }

    private fun upsert(thread: ForumThread) {
        _threads.update { current ->
            val index = current.indexOfFirst { it.threadId == thread.threadId }
            if (index == -1) {
                current + thread
            } else {
                current.toMutableList().also { it[index] = thread }
            }
        }
    }
}
