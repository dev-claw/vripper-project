package me.vripper.gui.components.cells

import atlantafx.base.theme.Styles
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.rowActionButton
import me.vripper.gui.components.taskStatusPillSpec
import me.vripper.gui.components.views.*
import me.vripper.gui.fx.addClass
import me.vripper.gui.model.TaskModel
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

class TaskStatusCell : TableCell<TaskModel, TaskModel>() {

    private val pill = StatusPill()

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.addAll("vripper-table-cell", "vripper-table-first-cell")
    }

    override fun updateItem(item: TaskModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        pill.update(taskStatusPillSpec(item.status))
        graphic = pill
    }
}

class TaskTitleCell : TableCell<TaskModel, TaskModel>() {

    private val glyphIcon = FontIcon().apply {
        iconSize = 14
    }
    private val glyph = StackPane(glyphIcon).apply {
        minWidth = 34.0
        prefWidth = 34.0
        maxWidth = 34.0
        minHeight = 34.0
        prefHeight = 34.0
        maxHeight = 34.0
        alignment = Pos.CENTER
        styleClass.add("vripper-glyph")
    }
    private val titleLabel = Label().apply {
        addClass(Typography.ITEM_TITLE)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val sublineLabel = Label().apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val copy = VBox(4.0, titleLabel, sublineLabel).apply {
        alignment = Pos.CENTER_LEFT
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
        HBox.setHgrow(this, Priority.ALWAYS)
    }
    private val content = HBox(11.0, glyph, copy).apply {
        alignment = Pos.CENTER_LEFT
        maxWidth = Double.MAX_VALUE
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: TaskModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        glyphIcon.iconCode = taskCategoryIcon(item.taskCategory)
        titleLabel.text = item.name.ifBlank { "Untitled task" }
        sublineLabel.text = taskSubline(item.taskCategory, item.description)
        graphic = content
    }
}

class TaskResultCell : TableCell<TaskModel, TaskModel>() {

    private val label = Label().apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: TaskModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            tooltip = null
            return
        }
        label.text = taskResultPreview(item.result)
        tooltip = item.result.trim().takeIf { it.isNotEmpty() }?.let(::Tooltip)
        graphic = label
    }
}

class TaskUpdatedCell : TableCell<TaskModel, TaskModel>() {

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

    override fun updateItem(item: TaskModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        dateLabel.text = taskDate(item.updatedAt)
        timeLabel.text = taskTime(item.updatedAt)
        graphic = content
    }
}

class TaskRowActionsCell(
    private val onCopyResult: (TaskModel) -> Unit,
    private val onDismiss: (TaskModel) -> Unit,
) : TableCell<TaskModel, TaskModel>() {

    private val copyButton = rowActionButton(Feather.COPY, "Copy result", primary = true) {
        currentTask()?.let(onCopyResult)
    }
    private val dismissButton = rowActionButton(Feather.X, "Dismiss task") {
        currentTask()?.let(onDismiss)
    }
    private val actions = HBox(2.0, copyButton, dismissButton).apply {
        alignment = Pos.CENTER_RIGHT
        styleClass.add("vripper-row-actions")
    }

    init {
        alignment = Pos.CENTER_RIGHT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.addAll("vripper-table-cell", "vripper-table-actions-cell")
    }

    private fun currentTask(): TaskModel? = tableRow?.item ?: item

    override fun updateItem(item: TaskModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        val hasResult = item.result.isNotBlank()
        copyButton.isVisible = hasResult
        copyButton.isManaged = hasResult
        graphic = actions
    }
}
