package me.vripper.event

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EventBusTest {

    @Test
    fun `delivers events to typed subscribers`() = runBlocking {
        val received = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<PostDeleteEvent>().first()
        }

        EventBus.publishEvent(SettingsUpdateEvent(me.vripper.model.Settings(viperSettings = me.vripper.model.ViperSettings(requestLimit = 100))))
        EventBus.publishEvent(PostDeleteEvent(listOf(1L, 2L)))

        assertEquals(listOf(1L, 2L), received.await().postEntityIds)
    }

    @Test
    fun `filters out events of other types`() = runBlocking {
        val received = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<ThreadDeleteEvent>().first()
        }

        EventBus.publishEvent(PostDeleteEvent(listOf(99L)))
        EventBus.publishEvent(ThreadDeleteEvent(42L))
        EventBus.publishEvent(PostDeleteEvent(listOf(100L)))

        assertEquals(42L, received.await().threadId)
    }
}
