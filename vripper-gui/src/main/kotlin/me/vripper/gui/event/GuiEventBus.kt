package me.vripper.gui.event

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object GuiEventBus {

    private val _events = MutableSharedFlow<GUIEvent>(0, Int.MAX_VALUE, BufferOverflow.DROP_OLDEST)
    val events = _events.asSharedFlow()

    suspend fun publishEvent(event: GUIEvent) {
        _events.emit(event)
    }

    fun tryPublishEvent(event: GUIEvent): Boolean {
        return _events.tryEmit(event)
    }

    data class ApplicationInitialized(val args: List<String>) : GUIEvent
    object ChangingSession : GUIEvent
    object LocalSession : GUIEvent
    object RemoteSession : GUIEvent
    object Undefined : GUIEvent
    data class RemoteError(
        val source: String,
        val message: String,
        val kind: ErrorKind = ErrorKind.UNEXPECTED,
    ) : GUIEvent

    data class ConnectionFailure(val source: String, val message: String) : GUIEvent
    data class ConnectionRecovered(val source: String) : GUIEvent

    /** Transient confirmation shown in the status bar, for example after queueing posts. */
    data class StatusMessage(val message: String) : GUIEvent
}

enum class ErrorKind {
    TRANSPORT,
    DOMAIN,
    UNEXPECTED,
}

sealed interface GUIEvent