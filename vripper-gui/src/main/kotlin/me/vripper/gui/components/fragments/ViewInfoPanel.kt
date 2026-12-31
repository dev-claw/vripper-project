package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.Tooltip
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.fx.addClass
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

internal data class ViewInfoData(
    val fileName: String,
    val postTitle: String,
    val position: String,
    val dimensions: String,
    val format: String,
    val size: String,
    val status: String,
    val explanation: String,
)

/**
 * Compact in-window info sheet opened from the View command bar (or the `I`
 * key). Kept in the viewer scene so theme variables, accent colour and font
 * scaling apply exactly like the rest of the window.
 */
internal class ViewInfoPanel(onClose: () -> Unit) {

    val node = VBox().apply {
        addClass("vripper-info-card")
        minWidth = WIDTH
        prefWidth = WIDTH
        maxWidth = WIDTH
        // Keep the sheet sized to its content so the enclosing StackPane does
        // not stretch it to the full height of the viewer. Leave prefHeight
        // computed (prefHeight = USE_PREF_SIZE resolves to 0 in Region);
        // pin min/max to the computed preferred height instead.
        minHeight = Region.USE_PREF_SIZE
        maxHeight = Region.USE_PREF_SIZE
        spacing = 9.0
        padding = Insets(14.0, 14.0, 14.0, 14.0)
        isVisible = false
        isManaged = false
    }

    private val fileName = valueLabel()
    private val post = valueLabel()
    private val position = valueLabel()
    private val dimensions = valueLabel()
    private val format = valueLabel()
    private val size = valueLabel()
    private val status = valueLabel()
    private val explanation = Label().apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
        minWidth = 0.0
    }

    init {
        val close = Button(
            "",
            iconGraphic(FontIcon.of(Feather.X).apply { iconSize = 12 }),
        ).apply {
            addClass("vripper-icon-btn", "vripper-info-close")
            tooltip = Tooltip("Close image info [Esc]")
            setOnAction { onClose() }
        }
        val header = HBox(8.0).apply {
            alignment = Pos.CENTER_LEFT
            children.addAll(
                Label("Image info").apply {
                    addClass(Typography.ITEM_TITLE)
                    maxWidth = Double.MAX_VALUE
                    HBox.setHgrow(this, Priority.ALWAYS)
                },
                close,
            )
        }
        node.children.addAll(
            header,
            separator(),
            row("File", fileName),
            row("Post", post),
            row("Position", position),
            separator(),
            row("Dimensions", dimensions),
            row("Format", format),
            row("Size", size),
            row("Status", status),
            explanation,
        )
    }

    private fun separator() = Region().apply {
        addClass("vripper-info-sep")
    }

    private fun valueLabel() = Label().apply {
        addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
        minWidth = 0.0
        HBox.setHgrow(this, Priority.ALWAYS)
    }

    private fun row(key: String, value: Label): Region {
        val keyLabel = Label(key).apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            minWidth = KEY_WIDTH
            prefWidth = KEY_WIDTH
            maxWidth = KEY_WIDTH
        }
        return HBox(8.0, keyLabel, value).apply {
            alignment = Pos.TOP_LEFT
            minWidth = 0.0
        }
    }

    fun update(data: ViewInfoData) {
        fileName.text = data.fileName.ifBlank { "—" }
        post.text = data.postTitle.ifBlank { "—" }
        position.text = data.position
        dimensions.text = data.dimensions
        format.text = data.format
        size.text = data.size
        status.text = data.status
        explanation.text = data.explanation
    }

    /** Logical open state, independent of temporary chrome visibility. */
    var isShown: Boolean = false
        private set

    fun setShown(shown: Boolean) {
        isShown = shown
    }

    fun setDisplayed(displayed: Boolean) {
        node.isVisible = displayed
        node.isManaged = displayed
    }

    private companion object {
        private const val WIDTH = 300.0
        private const val KEY_WIDTH = 84.0
    }
}
