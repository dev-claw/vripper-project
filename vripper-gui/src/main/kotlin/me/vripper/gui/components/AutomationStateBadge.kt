package me.vripper.gui.components

/**
 * Automation state pill shared by the table, list, and grid post views.
 * Built on the shared [StatusPill] so it matches the Downloads, Thread Library
 * and Post window status pills and inherits theme/accent scaling.
 */
class AutomationStateBadge : StatusPill() {

    init {
        updateState("")
    }

    fun updateState(actionState: String) {
        val spec = actionStatePillSpec(actionState)
        if (spec == null) {
            isVisible = false
            isManaged = false
            update(StatusPillSpec("", StatusPillTone.NEUTRAL))
            return
        }
        isVisible = true
        isManaged = true
        update(spec)
    }
}
