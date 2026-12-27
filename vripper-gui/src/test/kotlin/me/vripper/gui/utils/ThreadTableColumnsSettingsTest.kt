package me.vripper.gui.utils

import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleDoubleProperty
import javafx.scene.control.TableColumn
import me.vripper.gui.fx.rememberLayout
import me.vripper.gui.model.ThreadSelectionColumnsModel
import me.vripper.gui.model.ThreadSelectionColumnsWidthModel
import me.vripper.gui.model.ThreadsColumnsModel
import me.vripper.gui.model.ThreadsColumnsWidthModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ThreadTableColumnsSettingsTest {

    @Test
    fun `thread and subscription columns retain each value`() {
        assertEquals(
            WidgetSettings.ThreadsTableColumns(
                title = true, link = false, count = true, forum = false, starter = true,
                lastPost = false, lastPoster = true, replyCount = false, views = true, prefix = false,
            ),
            WidgetSettings.threadsTableColumns(
                ThreadsColumnsModel(
                    title = true, link = false, count = true, forum = false, starter = true,
                    lastPost = false, lastPoster = true, replyCount = false, views = true, prefix = false,
                )
            )
        )
        assertEquals(
            WidgetSettings.ThreadsTableColumnsWidth(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0),
            WidgetSettings.threadsTableColumnsWidth(
                ThreadsColumnsWidthModel(
                    title = 1.0, link = 2.0, count = 3.0, forum = 4.0, starter = 5.0,
                    lastPost = 6.0, lastPoster = 7.0, replyCount = 8.0, views = 9.0, prefix = 10.0,
                )
            )
        )
    }

    @Test
    fun `thread selection columns retain each value`() {
        assertEquals(
            WidgetSettings.ThreadSelectionTableColumns(
                preview = true, index = false, title = true, link = false, hosts = true, prefix = false,
            ),
            WidgetSettings.threadSelectionTableColumns(
                ThreadSelectionColumnsModel(
                    preview = true, index = false, title = true, link = false, hosts = true, prefix = false,
                )
            )
        )
        assertEquals(
            WidgetSettings.ThreadSelectionTableColumnsWidth(1.0, 2.0, 3.0, 4.0, 5.0, 6.0),
            WidgetSettings.threadSelectionTableColumnsWidth(
                ThreadSelectionColumnsWidthModel(
                    preview = 1.0, index = 2.0, title = 3.0, link = 4.0, hosts = 5.0, prefix = 6.0,
                )
            )
        )
    }

    @Test
    fun `column restores its saved layout and saves changes`() {
        val visible = SimpleBooleanProperty(false)
        val width = SimpleDoubleProperty(222.0)
        val column = TableColumn<Any, Any>("Prefix")

        column.rememberLayout(visible, width)

        assertEquals(false, column.isVisible)
        assertEquals(222.0, column.prefWidth)
        column.isVisible = true
        assertEquals(true, visible.get())
    }
}
