package me.vripper.listeners

import me.vripper.services.WiredAppFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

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

    @Test
    fun `AppManager delegates start and stop through Koin`() {
        val events = mutableListOf<String>()
        val lifecycle = AppLifecycle(
            startables = listOf(Startable { events += "start" }),
            stoppables = listOf(Stoppable { events += "stop" }),
        )
        startKoin { modules(module { single { lifecycle } }) }
        try {
            AppManager.start()
            AppManager.stop()
        } finally {
            stopKoin()
        }

        assertEquals(listOf("start", "stop"), events)
    }

    @Test
    fun `event collectors can be started twice before stopping`() {
        WiredAppFixture("http://127.0.0.1:1/feed").use { app ->
            val collectors = AppEventCollectors(
                me.vripper.event.EventBus,
                app.postActionService,
                emptyList(),
            )

            collectors.start()
            collectors.start()
            collectors.stop()
            collectors.stop()
        }
    }
}
