package me.vripper.gui.components

import atlantafx.base.theme.Styles
import javafx.beans.property.DoubleProperty
import javafx.geometry.Pos
import javafx.scene.control.Label
import javafx.scene.control.Slider
import javafx.scene.layout.HBox
import javafx.scene.layout.Region
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.onChange
import me.vripper.gui.fx.tooltip
import me.vripper.gui.utils.Typography

fun gridTileSizeSelector(property: DoubleProperty, min: Double, max: Double): Region {
    val current = property.get().coerceIn(min, max)
    property.set(current)
    val valueLabel = Label("${current.toInt()} px").apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
        minWidth = 42.0
        alignment = Pos.CENTER_RIGHT
    }
    val slider = Slider(min, max, current).apply {
        prefWidth = 150.0
        blockIncrement = 10.0
        tooltip("Post tile size in pixels")
    }
    slider.valueProperty().onChange { value ->
        val size = value.toDouble().coerceIn(min, max)
        valueLabel.text = "${size.toInt()} px"
        if (!slider.isValueChanging) {
            property.set(size)
        }
    }
    slider.valueChangingProperty().onChange { changing ->
        if (!changing) {
            property.set(slider.value.coerceIn(min, max))
        }
    }
    return HBox(8.0, slider, valueLabel).apply {
        alignment = Pos.CENTER_LEFT
    }
}
