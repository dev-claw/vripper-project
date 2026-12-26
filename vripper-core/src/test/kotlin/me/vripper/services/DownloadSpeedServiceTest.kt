package me.vripper.services

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.vripper.event.DownloadSpeedEvent
import me.vripper.event.EventBus
import me.vripper.event.QueueProgressEvent
import me.vripper.model.QueueProgress
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class DownloadSpeedServiceTest {

    @Test
    fun `publishes sampled speed while running and resets after queue idle`() = runBlocking {
        val events = CopyOnWriteArrayList<Long>()
        val scope = CoroutineScope(Dispatchers.Default)
        var collector: Job? = null
        val pollRateMs = 100L
        val idleResetDelayMs = 20L
        val service = DownloadSpeedService(
            EventBus,
            pollRateMs = pollRateMs,
            idleResetDelayMs = idleResetDelayMs,
        )
        try {
            collector = scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                EventBus.subscribe<DownloadSpeedEvent>().collect { events.add(it.downloadSpeed.speed) }
            }
            service.init()
            service.reportDownloadedBytes(pollRateMs * 100)
            EventBus.publishEvent(QueueProgressEvent(QueueProgress(running = 1, remaining = 0)))
            withTimeout(3_000) {
                while (events.none { it > 0 }) delay(5)
            }
            assertEquals(100_000L, events.first { it > 0 })

            events.clear()
            EventBus.publishEvent(QueueProgressEvent(QueueProgress(running = 0, remaining = 0)))
            withTimeout(3_000) {
                while (events.lastOrNull() != 0L) delay(5)
            }
            assertTrue(events.all { it == 0L })
        } finally {
            service.halt()
            collector?.cancel()
            scope.coroutineContext[Job]?.cancel()
        }
    }
}
