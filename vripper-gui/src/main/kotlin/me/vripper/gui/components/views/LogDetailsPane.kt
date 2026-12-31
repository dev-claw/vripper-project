package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.layout.*
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.components.logStatusPillSpec
import me.vripper.gui.components.rowActionIcon
import me.vripper.gui.fx.addClass
import me.vripper.gui.model.LogModel
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather

/** Right-hand details inspector for the selected log entry. */
class LogDetailsPane(
    private val onCopy: (LogModel) -> Unit,
) : VBox() {

    var onClose: (() -> Unit)? = null

    private var boundLog: LogModel? = null
    private val fieldLabels = mutableMapOf<String, Label>()

    private val kickerLabel = Label().apply {
        addClass(Typography.OVERLINE)
        styleClass.add("vripper-inspector-kicker")
    }
    private val timestampLabel = Label().apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
    }
    private val levelPill = StatusPill()
    private val messageLabel = Label().apply {
        addClass(Typography.CAPTION, Typography.MONO)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val messageBlock = VBox(messageLabel).apply {
        styleClass.add("vripper-inspector-result")
    }
    private val stackLabel = Label().apply {
        addClass(Typography.CAPTION, Typography.MONO)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val stackBlock = VBox(stackLabel).apply {
        styleClass.add("vripper-inspector-result")
    }
    private val stackNodes = mutableListOf<Node>()

    private val copyButton = Button(
        "",
        iconGraphic(rowActionIcon(Feather.COPY)),
    ).apply {
        addClass(Styles.FLAT)
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        minWidth = 22.0
        prefWidth = 22.0
        maxWidth = 22.0
        minHeight = 22.0
        prefHeight = 22.0
        maxHeight = 22.0
        styleClass.add("vripper-inspector-copy")
        tooltip = Tooltip("Copy full log entry")
        setOnAction { boundLog?.let(onCopy) }
    }

    private val contentBox = VBox().apply {
        padding = Insets(10.0, 15.0, 10.0, 15.0)
    }
    private val emptyBox = VBox(4.0).apply {
        alignment = Pos.CENTER
        padding = Insets(28.0, 15.0, 20.0, 15.0)
        children.addAll(
            Label("No log entry selected").apply {
                addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
            },
            Label("Select a log entry to see the full message, stack trace and metadata.").apply {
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
                Label("Log details".uppercase(java.util.Locale.ROOT)).apply {
                    addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
                }
            )
            children.add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
            children.add(
                Button(
                    "",
                    iconGraphic(rowActionIcon(Feather.X)),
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
                    tooltip = Tooltip("Close details panel [F7]")
                    setOnAction { onClose?.invoke() }
                }
            )
        }

        val levelRow = HBox(8.0, levelPill, timestampLabel).apply {
            alignment = Pos.CENTER_LEFT
        }
        contentBox.children.addAll(kickerLabel, levelRow)
        VBox.setMargin(levelRow, Insets(7.0, 0.0, 0.0, 0.0))

        addSectionRule()
        contentBox.children.add(sectionHeading("MESSAGE", copyButton))
        contentBox.children.add(messageBlock)

        val stackRule = rule()
        val stackHeading = sectionHeading("STACK TRACE")
        stackNodes.addAll(listOf(stackRule, stackHeading, stackBlock))
        contentBox.children.addAll(stackRule, stackHeading, stackBlock)

        addSection(
            "METADATA",
            listOf(
                metaRow("Timestamp"),
                metaRow("Level"),
                metaRow("Logger", mono = true),
                metaRow("Thread"),
                metaRow("Thread ID", mono = true),
                metaRow("Post ID", mono = true),
                metaRow("Sequence", mono = true),
            ),
        )

        val footnote = Label(
            "Log entries are buffered in memory and capped by the maximum event log size setting."
        ).apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        VBox.setMargin(footnote, Insets(9.0, 0.0, 0.0, 0.0))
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

    fun setLog(log: LogModel?) {
        boundLog = log
        render()
    }

    private fun rule(): Region = Region().apply {
        minHeight = 1.0
        prefHeight = 1.0
        maxHeight = 1.0
        styleClass.add("vripper-inspector-rule")
    }

    private fun addSectionRule() {
        val rule = rule()
        VBox.setMargin(rule, Insets(9.0, 0.0, 7.0, 0.0))
        contentBox.children.add(rule)
    }

    private fun sectionHeading(title: String, action: Node? = null): Region {
        val heading = Label(title).apply {
            addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
        }
        return HBox(6.0, heading, Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }).apply {
            alignment = Pos.CENTER_LEFT
            if (action != null) children.add(action)
            VBox.setMargin(this, Insets(0.0, 0.0, 5.0, 0.0))
        }
    }

    private fun addSection(title: String, rows: List<Node>) {
        addSectionRule()
        contentBox.children.add(sectionHeading(title))
        contentBox.children.add(VBox(4.0).apply { children.addAll(rows) })
    }

    private fun metaRow(key: String, mono: Boolean = false): HBox {
        val keyLabel = Label(key).apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            minWidth = 92.0
            prefWidth = 92.0
            maxWidth = 92.0
        }
        val valueLabel = Label("—").apply {
            addClass(Typography.META)
            if (mono) addClass(Typography.MONO)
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
        val log = boundLog
        if (log == null) {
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

        kickerLabel.text = "LOG #${log.sequence}"
        levelPill.update(logStatusPillSpec(log.levelString))
        timestampLabel.text = log.timestamp
        messageLabel.text = log.formattedMessage.trim().ifEmpty { "(empty message)" }

        val stack = log.throwable.trim()
        stackNodes.forEach { node ->
            node.isVisible = stack.isNotEmpty()
            node.isManaged = stack.isNotEmpty()
        }
        stackLabel.text = stack

        fieldLabels["Timestamp"]?.text = log.timestamp.ifBlank { "—" }
        fieldLabels["Level"]?.text = log.levelString.ifBlank { "—" }
        fieldLabels["Logger"]?.text = log.loggerName.ifBlank { "—" }
        fieldLabels["Thread"]?.text = log.threadName.ifBlank { "—" }
        fieldLabels["Thread ID"]?.text = log.threadId?.toString() ?: "—"
        fieldLabels["Post ID"]?.text = log.postId?.toString() ?: "—"
        fieldLabels["Sequence"]?.text = log.sequence.toString()
    }

    companion object {
        const val WIDTH = 306.0
    }
}
