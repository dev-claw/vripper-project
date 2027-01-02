package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import javafx.geometry.Pos
import javafx.scene.control.Label
import javafx.scene.layout.HBox
import me.vripper.gui.fx.addClass
import me.vripper.gui.utils.Typography

/**
 * Shared header metric primitives used by the Thread Library, Tasks and Logs
 * pages so their summary rows stay visually identical.
 */
internal fun summaryValueLabel(): Label = Label("0").apply {
    addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
}

internal fun summaryMetric(value: Label, word: String): HBox =
    HBox(3.0, value, Label(word).apply { addClass(Typography.META, Styles.TEXT_MUTED) }).apply {
        alignment = Pos.BASELINE_LEFT
    }

internal fun summaryDot(): Label = Label("·").apply {
    addClass(Typography.META, Styles.TEXT_MUTED)
}
