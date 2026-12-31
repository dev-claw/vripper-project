package me.vripper.gui.components.cells

import atlantafx.base.theme.Styles
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.HBox
import javafx.scene.layout.VBox
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.logStatusPillSpec
import me.vripper.gui.components.rowActionButton
import me.vripper.gui.components.views.logMessagePreview
import me.vripper.gui.components.views.logSubline
import me.vripper.gui.components.views.logTimestampDate
import me.vripper.gui.components.views.logTimestampTime
import me.vripper.gui.fx.addClass
import me.vripper.gui.model.LogModel
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather

class LogLevelCell : TableCell<LogModel, LogModel>() {

    private val pill = StatusPill()

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.addAll("vripper-table-cell", "vripper-table-first-cell")
    }

    override fun updateItem(item: LogModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        pill.update(logStatusPillSpec(item.levelString))
        graphic = pill
    }
}

class LogMessageCell : TableCell<LogModel, LogModel>() {

    private val messageLabel = Label().apply {
        addClass(Typography.SECONDARY, Typography.MONO)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val sublineLabel = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED, Typography.MONO)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val content = VBox(4.0, messageLabel, sublineLabel).apply {
        alignment = Pos.CENTER_LEFT
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: LogModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            tooltip = null
            return
        }
        messageLabel.text = logMessagePreview(item)
        sublineLabel.text = logSubline(item)
        sublineLabel.isVisible = sublineLabel.text.isNotEmpty()
        sublineLabel.isManaged = sublineLabel.text.isNotEmpty()
        tooltip = item.formattedMessage.trim().takeIf { it.isNotEmpty() }?.let(::Tooltip)
        graphic = content
    }
}

class LogTimeCell : TableCell<LogModel, LogModel>() {

    private val dateLabel = Label().apply {
        addClass(Typography.META)
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val timeLabel = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val content = VBox(4.0, dateLabel, timeLabel).apply {
        alignment = Pos.CENTER_LEFT
        maxWidth = Double.MAX_VALUE
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: LogModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        dateLabel.text = logTimestampDate(item.timestamp)
        timeLabel.text = logTimestampTime(item.timestamp)
        timeLabel.isVisible = timeLabel.text.isNotEmpty()
        timeLabel.isManaged = timeLabel.text.isNotEmpty()
        graphic = content
    }
}

class LogRowActionsCell(
    private val onShowDetails: (LogModel) -> Unit,
    private val onCopy: (LogModel) -> Unit,
) : TableCell<LogModel, LogModel>() {

    private val detailsButton = rowActionButton(Feather.EYE, "Show log details", primary = true) {
        currentLog()?.let(onShowDetails)
    }
    private val copyButton = rowActionButton(Feather.COPY, "Copy log entry") {
        currentLog()?.let(onCopy)
    }
    private val actions = HBox(2.0, detailsButton, copyButton).apply {
        alignment = Pos.CENTER_RIGHT
        styleClass.add("vripper-row-actions")
    }

    init {
        alignment = Pos.CENTER_RIGHT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.addAll("vripper-table-cell", "vripper-table-actions-cell")
    }

    private fun currentLog(): LogModel? = tableRow?.item ?: item

    override fun updateItem(item: LogModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        graphic = actions
    }
}
