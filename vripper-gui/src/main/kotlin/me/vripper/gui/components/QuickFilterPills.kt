package me.vripper.gui.components

import atlantafx.base.theme.Styles
import javafx.beans.binding.Bindings
import javafx.beans.value.ObservableValue
import javafx.geometry.Pos
import javafx.scene.control.ContentDisplay
import javafx.scene.control.Label
import javafx.scene.control.ToggleButton
import javafx.scene.control.ToggleGroup
import javafx.scene.layout.HBox
import javafx.scene.layout.Region
import me.vripper.gui.fx.*
import me.vripper.gui.utils.Typography

fun <T> quickFilterPills(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
): HBox {
    require(options.isNotEmpty()) { "Quick filter options must not be empty" }

    val group = ToggleGroup()
    val toggles = options.mapIndexed { index, (value, text) ->
        ToggleButton(text).apply {
            userData = value
            toggleGroup = group
            addClass(Styles.SMALL)
            when (index) {
                0 -> addClass(Styles.LEFT_PILL)
                options.lastIndex -> addClass(Styles.RIGHT_PILL)
                else -> addClass(Styles.CENTER_PILL)
            }
        }
    }

    val first = toggles.first()
    group.selectedToggleProperty().onChange { toggle ->
        if (toggle == null) {
            first.isSelected = true
        } else {
            @Suppress("UNCHECKED_CAST")
            onSelect(toggle.userData as T)
        }
    }
    (toggles.firstOrNull { it.userData == selected } ?: first).isSelected = true

    val labelNode = Label(label).apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
        alignment = Pos.CENTER
        maxHeight = Double.MAX_VALUE
    }

    val pillBox = HBox(*toggles.toTypedArray()).apply {
        spacing = 0.0
        alignment = Pos.CENTER_LEFT
    }

    return HBox(6.0, labelNode, pillBox).apply {
        alignment = Pos.CENTER_LEFT
    }
}

/**
 * Compact segmented filter chips with a live count, for example `Active 3`.
 * The options share one visual group with a subtle active background, matching
 * the proposed command bar rather than separate bordered pill buttons.
 */
fun <T> countedFilterPills(
    options: List<Pair<T, String>>,
    selected: T,
    count: (T) -> ObservableValue<out Number>,
    tooltipFor: (String) -> String = { "Show $it downloads" },
    onSelect: (T) -> Unit,
): HBox {
    require(options.isNotEmpty()) { "Quick filter options must not be empty" }

    val group = ToggleGroup()
    val toggles = options.map { (value, text) ->
        val nameLabel = Label(text).apply {
            addClass(Typography.META)
        }
        val countLabel = Label().apply {
            addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD, "vripper-chip-count")
        }
        val countValue = count(value)
        countLabel.textProperty().bind(
            Bindings.createStringBinding({ countValue.value.toString() }, countValue)
        )
        val graphicNode = HBox(5.0, nameLabel, countLabel).apply {
            alignment = Pos.CENTER
            isMouseTransparent = true
        }
        val toggle = ToggleButton().apply {
            addClass("vripper-chip")
            userData = value
            toggleGroup = group
            graphic = graphicNode
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            minWidth = Region.USE_PREF_SIZE
            tooltip(tooltipFor(text))
            selectedProperty().addListener { _, _, selected ->
                nameLabel.styleClass.remove(Typography.WEIGHT_SEMIBOLD)
                if (selected) nameLabel.styleClass.add(Typography.WEIGHT_SEMIBOLD)
            }
        }
        toggle
    }

    val first = toggles.first()
    group.selectedToggleProperty().onChange { toggle ->
        if (toggle == null) {
            first.isSelected = true
        } else {
            @Suppress("UNCHECKED_CAST")
            onSelect(toggle.userData as T)
        }
    }
    (toggles.firstOrNull { it.userData == selected } ?: first).isSelected = true

    return HBox(*toggles.toTypedArray()).apply {
        spacing = 3.0
        alignment = Pos.CENTER_LEFT
    }
}
