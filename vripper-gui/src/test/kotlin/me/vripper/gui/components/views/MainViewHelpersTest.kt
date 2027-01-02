package me.vripper.gui.components.views

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MainViewHelpersTest {

    @Test
    fun `sidebar count text shows positive counts`() {
        assertEquals("12", sidebarCountText(12))
        assertEquals("230", sidebarCountText(230L))
        assertEquals("3", sidebarCountText(3))
    }

    @Test
    fun `sidebar count text hides zero and missing counts`() {
        assertEquals("", sidebarCountText(0))
        assertEquals("", sidebarCountText(-1))
        assertEquals("", sidebarCountText(null))
    }

    @Test
    fun `navigation groups keep stable page ids`() {
        assertEquals(
            listOf("download-tab", "thread-tab", "subscription-tab", "task-tab", "log-tab"),
            MainPage.entries.map { it.id },
        )
        assertEquals(
            NavGroup.entries,
            MainPage.entries.map { it.group }.distinct(),
        )
        assertEquals(NavGroup.WORK, MainPage.DOWNLOADS.group)
        assertEquals(
            listOf(NavGroup.LIBRARY, NavGroup.LIBRARY), listOf(
                MainPage.THREADS.group,
                MainPage.SUBSCRIPTIONS.group,
            )
        )
        assertEquals(
            listOf(NavGroup.MONITOR, NavGroup.MONITOR), listOf(
                MainPage.TASKS.group,
                MainPage.LOGS.group,
            )
        )
    }
}
