package me.vripper.gui.components

import javafx.geometry.Pos
import javafx.scene.control.Button
import javafx.scene.control.ContentDisplay
import javafx.scene.control.Tooltip
import javafx.scene.layout.StackPane
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/**
 * Wraps a [FontIcon] in a plain region so button skins center it by layout
 * bounds instead of aligning it on the icon font's text baseline.
 */
internal fun iconGraphic(icon: FontIcon): StackPane =
    StackPane(icon).apply {
        alignment = Pos.CENTER
        isMouseTransparent = true
    }

/**
 * Recolors a [FontIcon] without dropping the glyph font family/size that
 * Ikonli stores in the inline style. Passing `null` clears any inline color
 * so the CSS classes on the icon apply again.
 */
internal fun FontIcon.withIconColor(color: String?): FontIcon = apply {
    val declarations = style
        .split(';')
        .map { it.trim() }
        .filter {
            it.isNotEmpty() &&
                    !it.startsWith("-fx-icon-color", ignoreCase = true) &&
                    !it.startsWith("-fx-fill", ignoreCase = true)
        }
        .toMutableList()
    if (color != null) {
        declarations += "-fx-icon-color: $color"
    }
    style = declarations.joinToString("; ", postfix = if (declarations.isEmpty()) "" else ";")
}

/** Shared 14 px row-action / selection / inspector-close icon role. */
internal fun rowActionIcon(feather: Feather): FontIcon =
    FontIcon.of(feather).apply { styleClass.add("vripper-icon-row-action") }

/**
 * Standard table row action button: icon wrapped for baseline-safe centering,
 * shared row-action styling and a tooltip. Callers keep the returned reference
 * when the button visibility must change per row.
 */
internal fun rowActionButton(
    icon: Feather,
    tooltip: String,
    primary: Boolean = false,
    onClick: () -> Unit,
): Button = Button("", iconGraphic(rowActionIcon(icon))).apply {
    contentDisplay = ContentDisplay.GRAPHIC_ONLY
    styleClass.add("vripper-row-action")
    if (primary) styleClass.add("vripper-row-primary")
    this.tooltip = Tooltip(tooltip)
    setOnAction { onClick() }
}

/** Shared 14 px column-chooser icon used by table menus. */
internal fun tableMenuIcon(): FontIcon =
    FontIcon.of(Feather.COLUMNS).apply { styleClass.add("vripper-icon-table-menu") }
