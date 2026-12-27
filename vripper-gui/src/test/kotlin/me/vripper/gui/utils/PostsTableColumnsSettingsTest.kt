package me.vripper.gui.utils

import me.vripper.gui.model.PostsColumnsModel
import me.vripper.gui.model.PostsColumnsWidthModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PostsTableColumnsSettingsTest {

    @Test
    fun `post column visibility settings retain each column value`() {
        val columns = WidgetSettings.postsTableColumns(
            PostsColumnsModel(
                preview = false,
                title = true,
                progress = false,
                status = true,
                automation = false,
                path = true,
                total = false,
                hosts = true,
                addedOn = false,
                order = true,
                prefix = false,
            )
        )

        assertEquals(false, columns.preview)
        assertEquals(true, columns.title)
        assertEquals(false, columns.progress)
        assertEquals(true, columns.status)
        assertEquals(false, columns.automation)
        assertEquals(true, columns.path)
        assertEquals(false, columns.total)
        assertEquals(true, columns.hosts)
        assertEquals(false, columns.addedOn)
        assertEquals(true, columns.order)
        assertEquals(false, columns.prefix)
    }

    @Test
    fun `post column width settings retain each column value`() {
        val columns = WidgetSettings.postsTableColumnsWidth(
            PostsColumnsWidthModel(
                preview = 101.0,
                title = 202.0,
                progress = 303.0,
                status = 404.0,
                automation = 505.0,
                path = 606.0,
                total = 707.0,
                hosts = 808.0,
                addedOn = 909.0,
                order = 1001.0,
                prefix = 1102.0,
            )
        )

        assertEquals(101.0, columns.preview)
        assertEquals(202.0, columns.title)
        assertEquals(303.0, columns.progress)
        assertEquals(404.0, columns.status)
        assertEquals(505.0, columns.automation)
        assertEquals(606.0, columns.path)
        assertEquals(707.0, columns.total)
        assertEquals(808.0, columns.hosts)
        assertEquals(909.0, columns.addedOn)
        assertEquals(1001.0, columns.order)
        assertEquals(1102.0, columns.prefix)
    }
}