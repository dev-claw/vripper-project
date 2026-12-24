package me.vripper.listeners

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppLifecycleTest {

    @Test
    fun `starts and stops components in declared order`() {
        val events = mutableListOf<String>()
        val lifecycle = AppLifecycle(
            startables = listOf(
                Startable { events += "start-1" },
                Startable { events += "start-2" },
            ),
            stoppables = listOf(
                Stoppable { events += "stop-1" },
                Stoppable { events += "stop-2" },
            ),
        )

        lifecycle.start()
        lifecycle.stop()

        assertEquals(listOf("start-1", "start-2", "stop-1", "stop-2"), events)
    }
}
