package me.vripper.gui.components

import me.vripper.gui.utils.displayActionState
import me.vripper.gui.utils.isActionStateVisible
import org.kordamp.ikonli.feather.Feather

/** Maps a post automation state to the shared status pill; null when it should be hidden. */
internal fun actionStatePillSpec(actionState: String): StatusPillSpec? {
    if (!actionState.isActionStateVisible()) return null
    val tone = when (actionState.uppercase()) {
        "AWAITING_REVIEW" -> StatusPillTone.WARNING
        "READY", "RUNNING" -> StatusPillTone.ACCENT
        "DONE" -> StatusPillTone.SUCCESS
        "FAILED" -> StatusPillTone.DANGER
        else -> StatusPillTone.NEUTRAL
    }
    return StatusPillSpec(actionState.displayActionState(), tone, icon = Feather.ZAP)
}
