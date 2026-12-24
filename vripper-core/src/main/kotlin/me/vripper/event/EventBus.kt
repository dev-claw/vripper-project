package me.vripper.event

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filterIsInstance

object EventBus {

    private val _events = MutableSharedFlow<VripperEvent>(0, BUFFER_CAPACITY, BufferOverflow.DROP_OLDEST)
    val events = _events.asSharedFlow()

    fun publishEvent(event: VripperEvent) {
        _events.tryEmit(event)
    }

    /** Typed subscription helper; preserves the existing drop-oldest buffer semantics. */
    inline fun <reified T : VripperEvent> subscribe(): Flow<T> =
        events.filterIsInstance<T>()

    private const val BUFFER_CAPACITY = 256
}
