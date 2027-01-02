package me.vripper.gui.components

import me.vripper.entities.Status
import me.vripper.gui.utils.displayStatusLabel
import me.vripper.gui.utils.parseStatus

/** Maps an image's download status to the shared status pill component. */
internal fun imageStatusPillSpec(rawStatus: String): StatusPillSpec {
    val status = parseStatus(rawStatus)
    val text = when (status) {
        Status.PENDING -> "Pending"
        Status.DOWNLOADING -> "Downloading"
        Status.FINISHED -> "Downloaded"
        Status.STOPPED -> "Paused"
        Status.ERROR -> "Error"
        null -> rawStatus.displayStatusLabel()
    }
    return StatusPillSpec(text, statusPillTone(status), icon = statusPillIcon(status))
}
