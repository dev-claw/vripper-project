package me.vripper.gui.components

import javafx.scene.layout.Pane
import org.kordamp.ikonli.feather.Feather

/** Maps thread state to shared status pill specs, in display order. */
internal fun threadStatusPillSpecs(open: Boolean, sticky: Boolean): List<StatusPillSpec> = buildList {
    if (sticky) {
        add(StatusPillSpec("Sticky", StatusPillTone.WARNING, icon = Feather.MAP_PIN))
    }
    add(
        if (open) {
            StatusPillSpec("Open", StatusPillTone.SUCCESS, dot = true)
        } else {
            StatusPillSpec("Locked", StatusPillTone.NEUTRAL, icon = Feather.LOCK)
        }
    )
}

internal fun populateThreadStatusPills(container: Pane, open: Boolean, sticky: Boolean) {
    populateStatusPills(container, threadStatusPillSpecs(open, sticky))
}
