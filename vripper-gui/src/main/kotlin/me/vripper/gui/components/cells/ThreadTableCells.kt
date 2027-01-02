package me.vripper.gui.components.cells

import atlantafx.base.theme.Styles
import javafx.beans.binding.Bindings
import javafx.geometry.Pos
import javafx.scene.control.ContentDisplay
import javafx.scene.control.Label
import javafx.scene.control.OverrunStyle
import javafx.scene.control.TableCell
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import me.vripper.gui.components.StatusPillGroup
import me.vripper.gui.components.populateThreadStatusPills
import me.vripper.gui.components.rowActionButton
import me.vripper.gui.components.views.ThreadTitleSnapshot
import me.vripper.gui.components.views.formatCompactThreadCount
import me.vripper.gui.components.views.threadSubline
import me.vripper.gui.fx.addClass
import me.vripper.gui.model.ThreadModel
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

class ThreadTitleCell(
    icon: Feather = Feather.FILE_TEXT,
    private val untitledLabel: String = "Untitled thread",
) : TableCell<ThreadModel, ThreadTitleSnapshot>() {

    private val glyphIcon = FontIcon.of(icon).apply {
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
        styleClass.addAll("vripper-table-cell", "vripper-table-first-cell")
    }

    override fun updateItem(item: ThreadTitleSnapshot?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        titleLabel.text = item.title.ifBlank { untitledLabel }
        sublineLabel.text = threadSubline(item.forum, item.starter, item.threadId)
        graphic = content
    }
}

class ThreadStatusCell : TableCell<ThreadModel, ThreadStatusSnapshot>() {

    private val pills = StatusPillGroup().apply {
        prefWrapLengthProperty().bind(
            Bindings.createDoubleBinding(
                { (widthProperty().get() - 16.0).coerceAtLeast(0.0) },
                widthProperty(),
            )
        )
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: ThreadStatusSnapshot?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        populateThreadStatusPills(pills, open = item.open, sticky = item.sticky)
        graphic = pills
    }
}

class ThreadPostsCell : TableCell<ThreadModel, ThreadPostsSnapshot>() {

    private val countLabel = Label().apply {
        addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
    }
    private val suffixLabel = Label("posts").apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
    }
    private val primary = HBox(4.0, countLabel, suffixLabel).apply {
        alignment = Pos.BASELINE_LEFT
    }
    private val meta = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val content = VBox(4.0, primary, meta).apply {
        alignment = Pos.CENTER_LEFT
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: ThreadPostsSnapshot?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        countLabel.text = item.total.toString()
        meta.text = "${item.replyCount} replies · ${formatCompactThreadCount(item.views)} views"
        graphic = content
    }
}

class ThreadActivityCell : TableCell<ThreadModel, ThreadActivitySnapshot>() {

    private val dateLabel = Label().apply {
        addClass(Typography.META)
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val posterLabel = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val content = VBox(4.0, dateLabel, posterLabel).apply {
        alignment = Pos.CENTER_LEFT
        maxWidth = Double.MAX_VALUE
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: ThreadActivitySnapshot?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        dateLabel.text = item.lastPost.ifBlank { "—" }
        posterLabel.text = item.lastPoster.ifBlank { "—" }
        graphic = content
    }
}

class ThreadRowActionsCell(
    private val onSelectPosts: (ThreadModel) -> Unit,
    private val onOpenLink: (ThreadModel) -> Unit,
    itemNoun: String = "thread",
) : TableCell<ThreadModel, ThreadModel>() {

    private val selectButton = rowActionButton(
        Feather.LIST,
        "Select posts for this $itemNoun",
        primary = true,
    ) {
        currentThread()?.let(onSelectPosts)
    }
    private val openButton = rowActionButton(Feather.EXTERNAL_LINK, "Open link for this $itemNoun") {
        currentThread()?.let(onOpenLink)
    }
    private val actions = HBox(2.0, selectButton, openButton).apply {
        alignment = Pos.CENTER_RIGHT
        styleClass.add("vripper-row-actions")
    }

    init {
        alignment = Pos.CENTER_RIGHT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.addAll("vripper-table-cell", "vripper-table-actions-cell")
    }

    private fun currentThread(): ThreadModel? = tableRow?.item ?: item

    override fun updateItem(item: ThreadModel?, empty: Boolean) {
        super.updateItem(item, empty)
        graphic = if (empty || item == null) null else actions
    }
}

class ThreadTextCell<T>(
    private val mono: Boolean = false,
    private val formatter: (T?) -> String = { it?.toString().orEmpty() },
) : TableCell<ThreadModel, T>() {

    private val label = Label().apply {
        addClass(Typography.META)
        if (mono) addClass(Typography.MONO)
        textOverrun = OverrunStyle.ELLIPSIS
        maxWidth = Double.MAX_VALUE
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: T?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        label.text = formatter(item)
        graphic = label
    }
}

data class ThreadStatusSnapshot(val open: Boolean, val sticky: Boolean)

data class ThreadPostsSnapshot(val total: Int, val replyCount: Int, val views: Int)

data class ThreadActivitySnapshot(val lastPost: String, val lastPoster: String)
