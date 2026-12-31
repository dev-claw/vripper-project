package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import javafx.beans.InvalidationListener
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.ContentDisplay
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.layout.*
import me.vripper.gui.components.StatusPillGroup
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.components.populateThreadStatusPills
import me.vripper.gui.components.rowActionIcon
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.tooltip
import me.vripper.gui.model.ThreadModel
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.openLink
import org.kordamp.ikonli.feather.Feather

/** Right-hand details inspector showing all 19 fields of the selected thread. */
class ThreadDetailsPane(
    private val detailsTitle: String = "Thread details",
    private val emptyTitle: String = "No thread selected",
    private val emptyMessage: String = "Select a thread to see all 19 metadata fields.",
    private val footnoteText: String = "All 19 fields from the core ThreadEntity are shown here; " +
            "optional table columns expose the same values inline.",
    private val itemNounSingular: String = "thread",
) : VBox() {

    var onClose: (() -> Unit)? = null

    private val changeListener = InvalidationListener { render() }
    private var boundThread: ThreadModel? = null
    private val fieldLabels = mutableMapOf<String, Label>()

    private val kickerLabel = Label().apply {
        addClass(Typography.OVERLINE)
        styleClass.add("vripper-inspector-kicker")
    }
    private val titleLabel = Label().apply {
        addClass(Typography.HEADING)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val linkLabel = Label().apply {
        addClass(Typography.CAPTION, Typography.MONO)
        styleClass.add("vripper-inspector-link")
        isWrapText = true
        maxWidth = Double.MAX_VALUE
        setOnMouseClicked {
            boundThread?.link?.takeIf { it.isNotBlank() }?.let(::openLink)
        }
    }
    private val chipsBox = StatusPillGroup().apply {
        prefWrapLength = 276.0
    }

    private val contentBox = VBox().apply {
        padding = Insets(10.0, 15.0, 10.0, 15.0)
    }
    private val emptyBox = VBox(4.0).apply {
        alignment = Pos.CENTER
        padding = Insets(28.0, 15.0, 20.0, 15.0)
        children.addAll(
            Label(emptyTitle).apply {
                addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
            },
            Label(emptyMessage).apply {
                addClass(Typography.META, Styles.TEXT_MUTED)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            },
        )
    }

    init {
        minWidth = WIDTH
        prefWidth = WIDTH
        maxWidth = WIDTH
        styleClass.add("vripper-inspector")

        val header = HBox(8.0).apply {
            alignment = Pos.CENTER_LEFT
            minHeight = 38.0
            prefHeight = 38.0
            maxHeight = 38.0
            padding = Insets(0.0, 12.0, 0.0, 16.0)
            styleClass.add("vripper-inspector-head")
            children.add(
                Label(detailsTitle.uppercase(java.util.Locale.ROOT)).apply {
                    addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
                }
            )
            children.add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
            children.add(
                Button(
                    "",
                    iconGraphic(
                        rowActionIcon(Feather.X)
                    ),
                ).apply {
                    addClass(Styles.FLAT)
                    contentDisplay = ContentDisplay.GRAPHIC_ONLY
                    minWidth = 25.0
                    prefWidth = 25.0
                    maxWidth = 25.0
                    minHeight = 25.0
                    prefHeight = 25.0
                    maxHeight = 25.0
                    styleClass.add("vripper-inspector-close")
                    tooltip("Close details panel [F7]")
                    setOnAction { onClose?.invoke() }
                }
            )
        }

        contentBox.children.addAll(kickerLabel, titleLabel, linkLabel, chipsBox)
        VBox.setMargin(titleLabel, Insets(3.0, 0.0, 0.0, 0.0))
        VBox.setMargin(linkLabel, Insets(4.0, 0.0, 0.0, 0.0))
        VBox.setMargin(chipsBox, Insets(7.0, 0.0, 0.0, 0.0))

        addSection(
            "THREAD",
            listOf(
                metaRow("Thread ID", mono = true),
                metaRow("Forum"),
                metaRow("Forum ID", mono = true),
                metaRow("Prefix ID", mono = true),
                metaRow("Starter"),
                metaRow("Starter ID", mono = true),
                metaRow("Created"),
                metaRow("Link", mono = true, link = true),
            ),
        )
        addSection(
            "ACTIVITY",
            listOf(
                metaRow("Posts"),
                metaRow("Replies"),
                metaRow("Views"),
                metaRow("Last post"),
                metaRow("Last poster"),
                metaRow("Last post ID", mono = true),
                metaRow("Newest post ID", mono = true),
            ),
        )
        addSection(
            "STATE",
            listOf(
                metaRow("Open"),
                metaRow("Sticky"),
            ),
        )
        addSection(
            "LOCAL RECORD",
            listOf(metaRow("Record ID", mono = true)),
        )

        val footnote = Label(footnoteText).apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        VBox.setMargin(footnote, Insets(7.0, 0.0, 0.0, 0.0))
        contentBox.children.add(footnote)

        val stack = StackPane(contentBox, emptyBox)
        val scroll = ScrollPane(stack).apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            style = "-fx-background-color: transparent; -fx-border-width: 0; -fx-padding: 0;"
        }
        VBox.setVgrow(scroll, Priority.ALWAYS)
        children.addAll(header, scroll)

        render()
    }

    fun setThread(thread: ThreadModel?) {
        if (boundThread === thread) {
            render()
            return
        }
        boundThread?.removeChangeListener(changeListener)
        boundThread = thread
        boundThread?.addChangeListener(changeListener)
        render()
    }

    private fun addSection(title: String, rows: List<Node>) {
        val rule = Region().apply {
            minHeight = 1.0
            prefHeight = 1.0
            maxHeight = 1.0
            styleClass.add("vripper-inspector-rule")
        }
        VBox.setMargin(rule, Insets(9.0, 0.0, 7.0, 0.0))
        val heading = Label(title).apply {
            addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
        }
        VBox.setMargin(heading, Insets(0.0, 0.0, 5.0, 0.0))
        val group = VBox(4.0).apply { children.addAll(rows) }
        contentBox.children.addAll(rule, heading, group)
    }

    private fun metaRow(key: String, mono: Boolean = false, link: Boolean = false): HBox {
        val keyLabel = Label(key).apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            minWidth = 92.0
            prefWidth = 92.0
            maxWidth = 92.0
        }
        val valueLabel = Label("—").apply {
            addClass(Typography.META)
            if (mono) addClass(Typography.MONO)
            if (link) {
                styleClass.add("vripper-inspector-link")
                setOnMouseClicked {
                    boundThread?.link?.takeIf { it.isNotBlank() }?.let(::openLink)
                }
            }
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        fieldLabels[key] = valueLabel
        return HBox(8.0, keyLabel, valueLabel).apply {
            alignment = Pos.TOP_LEFT
            HBox.setHgrow(valueLabel, Priority.ALWAYS)
        }
    }

    private fun render() {
        val thread = boundThread
        if (thread == null) {
            contentBox.isVisible = false
            contentBox.isManaged = false
            emptyBox.isVisible = true
            emptyBox.isManaged = true
            return
        }
        contentBox.isVisible = true
        contentBox.isManaged = true
        emptyBox.isVisible = false
        emptyBox.isManaged = false

        kickerLabel.text = threadKicker(thread.forum, thread.prefixId)
        titleLabel.text = thread.title.ifBlank { "Untitled $itemNounSingular" }
        linkLabel.text = thread.link.ifBlank { "—" }
        populateThreadStatusPills(chipsBox, open = thread.open, sticky = thread.sticky)

        fieldLabels["Thread ID"]?.text = formatThreadId(thread.threadId)
        fieldLabels["Forum"]?.text = thread.forum.ifBlank { "—" }
        fieldLabels["Forum ID"]?.text = formatThreadId(thread.forumId)
        fieldLabels["Prefix ID"]?.text = thread.prefixId.ifBlank { "—" }
        fieldLabels["Starter"]?.text = thread.starter.ifBlank { "—" }
        fieldLabels["Starter ID"]?.text = formatThreadId(thread.starterId)
        fieldLabels["Created"]?.text = thread.created.ifBlank { "—" }
        fieldLabels["Link"]?.text = thread.link.ifBlank { "—" }

        fieldLabels["Posts"]?.text = "${thread.total} total"
        fieldLabels["Replies"]?.text = formatThreadCount(thread.replyCount)
        fieldLabels["Views"]?.text = formatThreadCount(thread.views)
        fieldLabels["Last post"]?.text = thread.lastPost.ifBlank { "—" }
        fieldLabels["Last poster"]?.text = thread.lastPoster.ifBlank { "—" }
        fieldLabels["Last post ID"]?.text = formatThreadId(thread.lastPostId)
        fieldLabels["Newest post ID"]?.text = formatThreadId(thread.newestPostId)

        fieldLabels["Open"]?.text = if (thread.open) "Yes" else "No"
        fieldLabels["Sticky"]?.text = if (thread.sticky) "Yes" else "No"

        fieldLabels["Record ID"]?.text = formatThreadId(thread.id)
    }

    companion object {
        const val WIDTH = 306.0
    }
}
