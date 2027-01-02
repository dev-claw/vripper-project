package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.OverrunStyle
import javafx.scene.control.ScrollPane
import javafx.scene.layout.*
import kotlinx.coroutines.*
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.controller.PostController
import me.vripper.endpoint.onFailure
import me.vripper.endpoint.onSuccess
import me.vripper.gui.fx.Fragment
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.runLater
import me.vripper.gui.fx.tooltip
import me.vripper.gui.utils.*
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/**
 * Compact review sheet for multi-select Auto rename. Shows the before -> after
 * list (plus unchanged/skipped rows) and only applies the renameable entries
 * after confirmation, keeping per-post results visible on failure.
 */
internal class BulkRenameReviewFragment : Fragment("Auto rename posts") {

    val items: List<BulkRenameItem> by param()
    private val postController: PostController by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running = false
    private val remainingItems: MutableList<BulkRenameItem> =
        items.filter { it.status == BulkRenameStatus.RENAME }.toMutableList()

    private val errorLabel = Label().apply {
        addClass(Typography.META, "vripper-rename-error")
        isWrapText = true
        maxWidth = Double.MAX_VALUE
        isVisible = false
        isManaged = false
    }
    private val confirmButton = Button().apply {
        addClass(Styles.ACCENT)
        minWidth = Region.USE_PREF_SIZE
        setOnAction { applyRenames() }
    }
    private val cancelButton = Button("Cancel").apply {
        addClass(Styles.FLAT)
        setOnAction { close() }
    }

    override val root: VBox = buildRoot()

    private fun buildRoot(): VBox {
        val rows = VBox(8.0).apply {
            padding = Insets(10.0, 14.0, 10.0, 14.0)
            styleClass.add("vripper-rename-review")
        }
        items.forEach { item -> rows.children.add(buildRow(item)) }
        val scroll = ScrollPane(rows).apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            prefHeight = 260.0
            minHeight = 90.0
            style = "-fx-background-color: transparent; -fx-border-width: 0; -fx-padding: 0;"
        }
        val selected = items.size
        val header = Label("$selected selected · review before apply").apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            padding = Insets(12.0, 14.0, 0.0, 14.0)
        }
        val count = bulkRenameCount(items)
        confirmButton.text = when {
            count == 0 -> "Nothing to rename"
            count == 1 -> "Rename 1 post"
            else -> "Rename $count posts"
        }
        confirmButton.graphic = iconGraphic(rowIcon(Feather.EDIT))
        confirmButton.isDisable = count == 0
        val footer = HBox(8.0).apply {
            alignment = Pos.CENTER_RIGHT
            padding = Insets(10.0, 14.0, 12.0, 14.0)
            styleClass.add("vripper-inspector-divider")
            children.addAll(cancelButton, confirmButton)
        }
        val content = VBox(errorLabel, scroll).apply {
            VBox.setMargin(errorLabel, Insets(10.0, 14.0, 0.0, 14.0))
            VBox.setVgrow(scroll, Priority.ALWAYS)
        }
        return VBox().apply {
            padding = Insets(0.0)
            prefWidth = 540.0
            minWidth = 400.0
            spacing = 0.0
            children.addAll(header, content, footer)
            VBox.setVgrow(content, Priority.ALWAYS)
        }
    }

    private fun buildRow(item: BulkRenameItem): Region {
        val currentText = item.currentName.ifBlank { "—" }
        val targetText = when (item.status) {
            BulkRenameStatus.SKIPPED -> "skipped · no alternate title"
            BulkRenameStatus.NO_CHANGE -> "${item.targetName.orEmpty()} (no change)"
            BulkRenameStatus.RENAME -> "→ ${item.targetName.orEmpty()}"
        }
        val current = Label(currentText).apply {
            addClass(Typography.SECONDARY)
            isWrapText = false
            textOverrun = OverrunStyle.ELLIPSIS
            maxWidth = Double.MAX_VALUE
            minWidth = 0.0
            tooltip(currentText)
        }
        val target = Label(targetText).apply {
            addClass(Typography.META)
            isWrapText = false
            textOverrun = OverrunStyle.ELLIPSIS
            maxWidth = Double.MAX_VALUE
            minWidth = 0.0
            tooltip(targetText)
            if (item.status == BulkRenameStatus.SKIPPED) {
                addClass(Styles.TEXT_MUTED)
            }
        }
        return GridPane().apply {
            hgap = 10.0
            padding = Insets(6.0, 0.0, 6.0, 0.0)
            columnConstraints.add(
                ColumnConstraints().apply {
                    percentWidth = 50.0
                    hgrow = Priority.ALWAYS
                }
            )
            columnConstraints.add(
                ColumnConstraints().apply {
                    percentWidth = 50.0
                    hgrow = Priority.ALWAYS
                }
            )
            add(current, 0, 0)
            add(target, 1, 0)
            styleClass.add("vripper-rename-review-row")
            if (item.status == BulkRenameStatus.SKIPPED) {
                styleClass.add("vripper-rename-review-skip")
            }
        }
    }

    private fun rowIcon(feather: Feather): FontIcon =
        FontIcon.of(feather).apply { iconSize = 13 }

    private fun applyRenames() {
        if (running) return
        val targets = remainingItems.toList()
        if (targets.isEmpty()) return
        running = true
        confirmButton.isDisable = true
        cancelButton.isDisable = true
        confirmButton.text = "Renaming…"
        errorLabel.isVisible = false
        errorLabel.isManaged = false
        scope.launch {
            val succeeded = mutableListOf<Long>()
            val failures = mutableListOf<String>()
            targets.forEach { item ->
                val result = postController.rename(
                    item.id,
                    item.targetInput ?: item.targetName.orEmpty(),
                )
                result
                    .onSuccess { succeeded += item.id }
                    .onFailure { throwable ->
                        failures += "${item.currentName}: ${GuiErrorReporter.message(throwable)}"
                    }
            }
            runLater {
                running = false
                cancelButton.isDisable = false
                val succeededIds = succeeded.toSet()
                remainingItems.removeAll { it.id in succeededIds }
                if (failures.isEmpty()) {
                    close()
                } else {
                    errorLabel.text = failures.joinToString("\n")
                    errorLabel.isVisible = true
                    errorLabel.isManaged = true
                    confirmButton.text = "Retry"
                    confirmButton.isDisable = false
                }
            }
        }
    }

    override fun onUndock() {
        scope.cancel()
    }
}
