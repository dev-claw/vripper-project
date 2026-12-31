package me.vripper.gui.components

import me.vripper.entities.Status
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.displayStatusLabel
import me.vripper.gui.utils.parseStatus

/** Maps a download post's status to the shared status pill component. */
internal fun postStatusPillSpec(post: PostModel, rawStatus: String): StatusPillSpec {
    val status = parseStatus(rawStatus)
    val text = when (status) {
        Status.PENDING -> if (post.order > 0) "Queued #${post.order}" else "Queued"
        Status.DOWNLOADING -> "Downloading"
        Status.FINISHED -> "Done"
        Status.STOPPED -> "Paused"
        Status.ERROR -> "Error"
        null -> rawStatus.displayStatusLabel()
    }
    return StatusPillSpec(text, statusPillTone(status), icon = statusPillIcon(status))
}
