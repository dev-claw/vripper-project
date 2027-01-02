package me.vripper.gui.components.cells

import javafx.geometry.Pos
import javafx.scene.control.ContentDisplay
import javafx.scene.control.TableCell
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.imageStatusPillSpec

/** Status column cell used by the Post window Photos image table. */
class StatusTableCell<T> : TableCell<T, String>() {

    private val pill = StatusPill()

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
    }

    override fun updateItem(item: String?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        pill.update(imageStatusPillSpec(item))
        graphic = pill
    }
}
