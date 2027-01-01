package me.vripper.gui.components

import javafx.geometry.HPos
import javafx.geometry.Pos
import javafx.geometry.VPos
import javafx.scene.control.Label
import javafx.scene.layout.FlowPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Pane
import javafx.scene.layout.Region
import me.vripper.entities.Status
import me.vripper.gui.fx.addClass
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/** Semantic colour families supported by the shared status pill. */
enum class StatusPillTone(val styleClass: String) {
    ACCENT("vripper-status-pill-accent"),
    SUCCESS("vripper-status-pill-success"),
    WARNING("vripper-status-pill-warning"),
    DANGER("vripper-status-pill-danger"),
    NEUTRAL("vripper-status-pill-neutral"),
}

/** Content for one status pill: text, colour family, and an optional leading icon or dot. */
data class StatusPillSpec(
    val text: String,
    val tone: StatusPillTone,
    val icon: Feather? = null,
    val dot: Boolean = false,
)

/** Semantic colour family for a download [Status]; unknown statuses stay neutral. */
internal fun statusPillTone(status: Status?): StatusPillTone = when (status) {
    Status.DOWNLOADING -> StatusPillTone.ACCENT
    Status.FINISHED -> StatusPillTone.SUCCESS
    Status.ERROR -> StatusPillTone.DANGER
    Status.STOPPED -> StatusPillTone.WARNING
    Status.PENDING, null -> StatusPillTone.NEUTRAL
}

/** Leading glyph for a download [Status]; shared by post and image status pills. */
internal fun statusPillIcon(status: Status?): Feather = when (status) {
    Status.PENDING -> Feather.CLOCK
    Status.DOWNLOADING -> Feather.DOWNLOAD
    Status.FINISHED -> Feather.CHECK
    Status.ERROR -> Feather.ALERT_TRIANGLE
    Status.STOPPED -> Feather.PAUSE
    null -> Feather.CLOCK
}

/**
 * Shared status pill used by Downloads, Thread Library, the post picker and the
 * details inspector. Geometry, typography and tone colours live in
 * `controls.css` under `.vripper-status-pill*`.
 */
open class StatusPill : HBox(5.0) {

    private val icon = FontIcon().apply {
        styleClass.add("vripper-icon-status")
    }
    private val dot = Region().apply {
        styleClass.add("vripper-status-pill-dot")
    }
    private val label = Label().apply {
        addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD)
        minWidth = Region.USE_PREF_SIZE
    }

    init {
        alignment = Pos.CENTER_LEFT
        minWidth = Region.USE_PREF_SIZE
        maxWidth = Region.USE_PREF_SIZE
        styleClass.add("vripper-status-pill")
    }

    fun update(spec: StatusPillSpec) {
        label.text = spec.text
        styleClass.removeAll(TONE_STYLE_CLASSES)
        styleClass.add(spec.tone.styleClass)
        children.clear()
        if (spec.icon != null) {
            icon.iconCode = spec.icon
            children.add(icon)
        }
        if (spec.dot) children.add(dot)
        children.add(label)
    }

    private companion object {
        val TONE_STYLE_CLASSES = StatusPillTone.entries.map { it.styleClass }
    }
}

/**
 * Wrapping container for one or more status pills. A single status stays on one
 * line; multiple values wrap onto additional lines when the available width is
 * too narrow, such as in a resizable table column.
 */
class StatusPillGroup : FlowPane() {

    init {
        alignment = Pos.CENTER_LEFT
        rowValignment = VPos.CENTER
        columnHalignment = HPos.LEFT
        hgap = 5.0
        vgap = 4.0
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
        prefWrapLength = 280.0
        styleClass.add("vripper-status-pills")
    }
}

internal fun populateStatusPills(container: Pane, specs: List<StatusPillSpec>) {
    container.children.clear()
    container.children.addAll(specs.map { spec -> StatusPill().apply { update(spec) } })
}
