package me.vripper.gui.components

import atlantafx.base.theme.Styles
import javafx.beans.property.StringProperty
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.TextField
import javafx.scene.control.Tooltip
import javafx.scene.layout.Region
import javafx.scene.layout.StackPane
import me.vripper.gui.fx.addClass
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

fun searchField(
    property: StringProperty,
    prompt: String,
    tooltip: String,
    prefWidth: Double = 240.0,
): TextField = TextField().apply {
    this.promptText = prompt
    Tooltip.install(this, Tooltip(tooltip))
    textProperty().bindBidirectional(property)
    minWidth = 150.0
    this.prefWidth = prefWidth
    maxWidth = 360.0
}

/**
 * Shared search box used by the redesigned table surfaces (Downloads, Thread
 * Library, post picker). Geometry and the leading icon colour live in
 * `controls.css` so the surfaces stay aligned.
 */
fun tableSearchBox(
    property: StringProperty,
    prompt: String,
    tooltip: String,
    width: Double = 280.0,
): Region {
    val field = searchField(property, prompt, tooltip, prefWidth = width).apply {
        addClass(Styles.SMALL, "vripper-search-input")
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
    }
    val icon = FontIcon.of(Feather.SEARCH).apply {
        iconSize = 14
        isMouseTransparent = true
    }
    return StackPane(field, icon).apply {
        alignment = Pos.CENTER_LEFT
        StackPane.setMargin(icon, Insets(0.0, 0.0, 0.0, 9.0))
        styleClass.add("vripper-search-box")
        minWidth = 150.0
        prefWidth = width
        maxWidth = width
        minHeight = 31.0
    }
}
