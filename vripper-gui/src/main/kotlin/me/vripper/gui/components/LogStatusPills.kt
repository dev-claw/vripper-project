package me.vripper.gui.components

import org.kordamp.ikonli.feather.Feather
import java.util.Locale

/** Maps a log level string to the shared status pill component. */
internal fun logStatusPillSpec(level: String): StatusPillSpec {
    val key = level.uppercase(Locale.ROOT)
    val (tone, icon) = when (key) {
        "ERROR", "FATAL" -> StatusPillTone.DANGER to Feather.ALERT_OCTAGON
        "WARN", "WARNING" -> StatusPillTone.WARNING to Feather.ALERT_TRIANGLE
        "INFO" -> StatusPillTone.ACCENT to Feather.INFO
        "DEBUG", "TRACE" -> StatusPillTone.NEUTRAL to Feather.CODE
        else -> StatusPillTone.NEUTRAL to Feather.MESSAGE_SQUARE
    }
    val label = when (key) {
        "WARNING" -> "WARN"
        "DEBUG", "TRACE" -> "DEBUG"
        else -> key
    }
    return StatusPillSpec(label, tone, icon = icon)
}
