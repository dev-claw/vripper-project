package me.vripper.services

import kotlinx.coroutines.runBlocking
import me.vripper.model.ViperSettings
import me.vripper.tasks.TaskStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WatcherServiceTest {

    @Test
    fun `watcher tasks follow independent settings`() {
        val threadsOnly = ViperSettings(watchThreads = true)
        val subscriptionsOnly = ViperSettings(watchSubscriptions = true)
        val both = ViperSettings(watchSubscriptions = true, watchThreads = true)

        assertTrue(WatcherService.hasRunnableWatcherTasks(threadsOnly, authenticated = false))
        assertEquals(
            listOf("Refreshing thread library"),
            WatcherService.watcherTasks(threadsOnly, authenticated = false).map { it.title },
        )

        assertFalse(WatcherService.hasRunnableWatcherTasks(subscriptionsOnly, authenticated = false))
        assertTrue(WatcherService.watcherTasks(subscriptionsOnly, authenticated = false).isEmpty())

        assertTrue(WatcherService.hasRunnableWatcherTasks(subscriptionsOnly, authenticated = true))
        assertEquals(
            listOf("Refreshing subscriptions"),
            WatcherService.watcherTasks(subscriptionsOnly, authenticated = true).map { it.title },
        )

        assertTrue(WatcherService.hasRunnableWatcherTasks(both, authenticated = true))
        assertEquals(
            listOf("Refreshing subscriptions", "Refreshing thread library"),
            WatcherService.watcherTasks(both, authenticated = true).map { it.title },
        )
        assertEquals(
            listOf("Refreshing thread library"),
            WatcherService.watcherTasks(both, authenticated = false).map { it.title },
        )

        assertFalse(WatcherService.hasRunnableWatcherTasks(ViperSettings(), authenticated = true))
    }

    @Test
    fun `descriptor tasks fail clearly without a task factory`() = runBlocking {
        val tasks = WatcherService.watcherTasks(
            ViperSettings(watchThreads = true, watchSubscriptions = true),
            authenticated = true,
            taskFactory = null,
        )
        assertEquals(2, tasks.size)
        tasks.forEach { task ->
            val result = task.run()
            assertEquals(TaskStatus.FAILURE, result.status)
            assertTrue(result.result.contains("requires a configured TaskFactory"))
        }
    }

    @Test
    fun `runs immediately when never checked`() {
        assertEquals(0, WatcherService.watcherNextDelayMs(0, 900_000, 1_000_000))
    }

    @Test
    fun `waits for the remaining interval`() {
        val interval = 900_000L
        val now = 1_000_000L
        assertEquals(interval, WatcherService.watcherNextDelayMs(now, interval, now))
        assertEquals(300_000, WatcherService.watcherNextDelayMs(now - 600_000, interval, now))
        assertEquals(0, WatcherService.watcherNextDelayMs(now - 1_000_000, interval, now))
    }

    @Test
    fun `backs off exponentially up to six hours`() {
        val interval = 900_000L
        assertEquals(0, WatcherService.watcherBackoffMs(0, interval))
        assertEquals(1_800_000, WatcherService.watcherBackoffMs(1, interval))
        assertEquals(3_600_000, WatcherService.watcherBackoffMs(2, interval))
        assertEquals(6 * 60 * 60 * 1000L, WatcherService.watcherBackoffMs(20, interval))
    }
}
