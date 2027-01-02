package me.vripper.gui.components

import atlantafx.base.theme.Styles
import me.vripper.entities.Status
import kotlin.math.roundToInt

/**
 * Presentation of an image's download status in thumbnail strips, tiles and
 * the workspace selection bar. Centralises the label wording, dot colour and
 * thumbnail tint so the filmstrip and the workspace grid cannot drift apart.
 */
data class ImageStatusVisual(
    /** Semantic text style class ([Styles.ACCENT], [Styles.DANGER], ...). */
    val textStyleClass: String,
    /** CSS colour token used for the small status dot. */
    val dotColorToken: String,
    /** ColorAdjust brightness applied to the thumbnail. */
    val brightness: Double,
    /** ColorAdjust saturation applied to the thumbnail. */
    val saturation: Double,
)

/** User-facing status line, including the live percentage while downloading. */
fun imageStatusText(
    status: Status?,
    progress: Double,
    fallbackStatus: String? = null,
): String {
    val percent = (progress.coerceIn(0.0, 1.0) * 100.0).roundToInt()
    return when (status) {
        Status.FINISHED -> "Downloaded"
        Status.DOWNLOADING -> "Downloading $percent%"
        Status.ERROR -> "Error"
        Status.STOPPED -> "Paused"
        Status.PENDING -> "Pending"
        null -> fallbackStatus?.takeIf { it.isNotBlank() } ?: "Pending"
    }
}

/** Dot colour, text tone and thumbnail tint for [status]. */
fun imageStatusVisual(status: Status?): ImageStatusVisual = when (status) {
    Status.DOWNLOADING -> ImageStatusVisual(
        textStyleClass = Styles.ACCENT,
        dotColorToken = "-color-accent-emphasis",
        brightness = -0.20,
        saturation = -0.28,
    )

    Status.ERROR -> ImageStatusVisual(
        textStyleClass = Styles.DANGER,
        dotColorToken = "-color-danger-emphasis",
        brightness = -0.44,
        saturation = -0.65,
    )

    Status.PENDING, Status.STOPPED -> ImageStatusVisual(
        textStyleClass = Styles.WARNING,
        dotColorToken = "-color-warning-emphasis",
        brightness = -0.44,
        saturation = -0.65,
    )

    Status.FINISHED -> ImageStatusVisual(
        textStyleClass = Styles.TEXT_MUTED,
        dotColorToken = "-color-success-emphasis",
        brightness = 0.0,
        saturation = 0.0,
    )

    null -> ImageStatusVisual(
        textStyleClass = Styles.TEXT_MUTED,
        dotColorToken = "-color-fg-muted",
        brightness = -0.44,
        saturation = -0.65,
    )
}
