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
            EventBus.subscribe<PostChangeEvent>().first()
        }

        EventBus.publishEvent(SettingsUpdateEvent(me.vripper.model.Settings(viperSettings = me.vripper.model.ViperSettings(requestLimit = 100))))
        EventBus.publishEvent(PostChangeEvent(listOf(PostStateChange(1, 1L, deleted = true), PostStateChange(1, 2L, deleted = true))))

        assertEquals(listOf(1L, 2L), received.await().changes.map { it.postEntityId })
    }

    @Test
    fun `filters out events of other types`() = runBlocking {
        val received = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<ThreadDeleteEvent>().first()
        }

        EventBus.publishEvent(PostChangeEvent(listOf(PostStateChange(1, 99L, deleted = true))))
        EventBus.publishEvent(ThreadDeleteEvent(42L))
        EventBus.publishEvent(PostChangeEvent(listOf(PostStateChange(1, 100L, deleted = true))))

        assertEquals(42L, received.await().threadId)
    }
}
