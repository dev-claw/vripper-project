package me.vripper.gui.utils

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class TableLayoutsTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `prefix visibility and width survive save and reload for every table`() {
        val path = tempDir.resolve("ui-state.json")
        val tables = listOf(
            TableId.POSTS,
            TableId.THREADS,
            TableId.THREAD_SELECTION,
            TableId.SUBSCRIPTIONS,
            TableId.TASKS,
        )
        val store = TableLayouts.forTesting(path)
        tables.forEachIndexed { index, table ->
            store.setVisible(table, "prefix", false)
            store.setWidth(table, "prefix", 140.0 + index)
        }
        store.flush()

        val reloaded = TableLayouts.forTesting(path)
        tables.forEachIndexed { index, table ->
            val state = reloaded.get(table, "prefix")
            assertEquals(false, state?.visible, "visibility for ${table.key}")
            assertEquals(140.0 + index, state?.width, "width for ${table.key}")
        }
    }

    @Test
    fun `column order survives save and reload without disturbing other state`() {
        val path = tempDir.resolve("ui-state.json")
        val store = TableLayouts.forTesting(path)
        store.setVisible(TableId.POSTS, "prefix", false)
        store.setWidth(TableId.POSTS, "prefix", 140.0)
        store.setOrder(TableId.POSTS, listOf("title", "prefix", "order"))
        store.flush()

        val reloaded = TableLayouts.forTesting(path)
        assertEquals(0, reloaded.get(TableId.POSTS, "title")?.order)
        assertEquals(1, reloaded.get(TableId.POSTS, "prefix")?.order)
        assertEquals(2, reloaded.get(TableId.POSTS, "order")?.order)
        assertEquals(false, reloaded.get(TableId.POSTS, "prefix")?.visible)
        assertEquals(140.0, reloaded.get(TableId.POSTS, "prefix")?.width)

        reloaded.setOrder(TableId.POSTS, listOf("order", "title", "prefix"))
        reloaded.flush()

        val reordered = TableLayouts.forTesting(path)
        assertEquals(0, reordered.get(TableId.POSTS, "order")?.order)
        assertEquals(1, reordered.get(TableId.POSTS, "title")?.order)
        assertEquals(2, reordered.get(TableId.POSTS, "prefix")?.order)
        assertEquals(false, reordered.get(TableId.POSTS, "prefix")?.visible)
        assertEquals(140.0, reordered.get(TableId.POSTS, "prefix")?.width)
    }

    @Test
    fun `unknown top-level UI state fields are preserved`() {
        val path = tempDir.resolve("ui-state.json")
        Files.writeString(
            path,
            """
            {
              "version": 1,
              "tables": {
                "posts": {
                  "prefix": {"visible": false, "width": 140.0}
                }
              },
              "windowState": {
                "maximized": true,
                "recentFiles": ["a", "b"]
              }
            }
            """.trimIndent(),
        )

        val store = TableLayouts.forTesting(path)
        assertEquals(false, store.get(TableId.POSTS, "prefix")?.visible)
        store.setWidth(TableId.POSTS, "prefix", 150.0)
        store.flush()

        val root = Json.parseToJsonElement(Files.readString(path)).jsonObject
        val windowState = Json.parseToJsonElement(
            """{"maximized":true,"recentFiles":["a","b"]}""",
        )
        assertEquals(windowState, root["windowState"])

        val reloaded = TableLayouts.forTesting(path)
        assertEquals(false, reloaded.get(TableId.POSTS, "prefix")?.visible)
        assertEquals(150.0, reloaded.get(TableId.POSTS, "prefix")?.width)
    }

    @Test
    fun `corrupt layout file is backed up and falls back to defaults`() {
        val path = tempDir.resolve("ui-state.json")
        Files.writeString(path, "{broken")

        val store = TableLayouts.forTesting(path)

        assertNull(store.get(TableId.POSTS, "prefix"))
        assertTrue(Files.exists(tempDir.resolve("ui-state.json.corrupt")))
        assertFalse(Files.exists(path))
    }
}
