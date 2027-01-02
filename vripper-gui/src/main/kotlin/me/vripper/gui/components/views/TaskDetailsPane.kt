package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.layout.*
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.components.rowActionIcon
import me.vripper.gui.components.taskStatusPillSpec
import me.vripper.gui.fx.addClass
import me.vripper.gui.model.TaskModel
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.openLink
import me.vripper.tasks.TaskPostRef
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/** Right-hand details inspector for the selected task. */
class TaskDetailsPane(
    private val onCopyResult: (TaskModel) -> Unit,
) : VBox() {

    var onClose: (() -> Unit)? = null

    private var boundTask: TaskModel? = null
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
    private val statusPill = StatusPill()
    private val descriptionLabel = Label().apply {
        addClass(Typography.META)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val resultLabel = Label().apply {
        addClass(Typography.CAPTION, Typography.MONO)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val resultBlock = VBox(resultLabel).apply {
        styleClass.add("vripper-inspector-result")
    }
    private val resultCopyButton = Button(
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
        tooltip = Tooltip("Copy full result")
        setOnAction {
            boundTask?.takeIf { it.result.isNotBlank() }?.let(onCopyResult)
        }
    }
    private val relatedBox = VBox(4.0)

    private val contentBox = VBox().apply {
        padding = Insets(10.0, 15.0, 10.0, 15.0)
    }
    private val emptyBox = VBox(4.0).apply {
        alignment = Pos.CENTER
        padding = Insets(28.0, 15.0, 20.0, 15.0)
        children.addAll(
            Label("No task selected").apply {
                addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
            },
            Label("Select a task to see its result, related posts and metadata.").apply {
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
                Label("Task details".uppercase(java.util.Locale.ROOT)).apply {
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
                    tooltip = Tooltip("Close details panel [F7]")
                    setOnAction { onClose?.invoke() }
                }
            )
        }

        contentBox.children.addAll(kickerLabel, titleLabel, statusPill, descriptionLabel)
        VBox.setMargin(titleLabel, Insets(3.0, 0.0, 0.0, 0.0))
        VBox.setMargin(statusPill, Insets(7.0, 0.0, 0.0, 0.0))
        VBox.setMargin(descriptionLabel, Insets(7.0, 0.0, 0.0, 0.0))

        addSectionRule()
        contentBox.children.add(sectionHeading("RESULT", resultCopyButton))
        contentBox.children.add(resultBlock)

        addSectionRule()
        contentBox.children.add(sectionHeading("RELATED POSTS"))
        contentBox.children.add(relatedBox)

        addSection(
            "METADATA",
            listOf(
                metaRow("Task ID", mono = true),
                metaRow("Category"),
                metaRow("Status"),
                metaRow("Post entity", mono = true),
                metaRow("Created"),
                metaRow("Updated"),
            ),
        )

        val footnote = Label(
            "Dismissing removes this task record only; it does not cancel work that is already running."
        ).apply {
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

    fun setTask(task: TaskModel?) {
        boundTask = task
        render()
    }

    private fun addSectionRule() {
        val rule = Region().apply {
            minHeight = 1.0
            prefHeight = 1.0
            maxHeight = 1.0
            styleClass.add("vripper-inspector-rule")
        }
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

    private fun renderRelatedPosts(posts: List<TaskPostRef>) {
        relatedBox.children.clear()
        if (posts.isEmpty()) {
            relatedBox.children.add(
                Label("No related posts").apply {
                    addClass(Typography.META, Styles.TEXT_MUTED)
                }
            )
            return
        }
        posts.forEach { ref ->
            val linkLabel = Label(ref.displayLabel()).apply {
                addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
                tooltip = Tooltip(ref.displayTooltip())
            }
            if (ref.url.isNotBlank()) {
                linkLabel.addClass("vripper-inspector-link")
                linkLabel.graphic = iconGraphic(
                    FontIcon.of(Feather.EXTERNAL_LINK).apply {
                        styleClass.add("vripper-icon-status")
                    }
                )
                linkLabel.contentDisplay = ContentDisplay.LEFT
                linkLabel.graphicTextGap = 5.0
                linkLabel.isFocusTraversable = true
                linkLabel.setOnMouseClicked { openLink(ref.url) }
                linkLabel.setOnKeyPressed { event ->
                    if (event.code == KeyCode.ENTER || event.code == KeyCode.SPACE) {
                        openLink(ref.url)
                        event.consume()
                    }
                }
            } else {
                linkLabel.addClass(Styles.TEXT_MUTED)
            }
            val row = VBox(2.0, linkLabel)
            if (ref.title.isNotBlank()) {
                row.children.add(
                    Label(ref.title).apply {
                        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
            row.styleClass.add("vripper-inspector-post")
            relatedBox.children.add(row)
        }
    }

    private fun render() {
        val task = boundTask
        if (task == null) {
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

        kickerLabel.text = taskKicker(task.taskCategory, task.id)
        titleLabel.text = task.name.ifBlank { "Untitled task" }
        statusPill.update(taskStatusPillSpec(task.status))
        val description = task.description.trim()
        descriptionLabel.text = description
        descriptionLabel.isVisible = description.isNotEmpty()
        descriptionLabel.isManaged = description.isNotEmpty()

        val result = task.result.trim()
        resultLabel.text = result.ifBlank { "No result yet" }
        resultCopyButton.isVisible = result.isNotEmpty()
        resultCopyButton.isManaged = result.isNotEmpty()
        renderRelatedPosts(task.resolvedRelatedPosts())

        fieldLabels["Task ID"]?.text = task.id.toString()
        fieldLabels["Category"]?.text = task.taskCategory.displayName
        fieldLabels["Status"]?.text = taskStatusPillSpec(task.status).text
        fieldLabels["Post entity"]?.text = formatTaskPostEntity(task.postEntityId)
        fieldLabels["Created"]?.text = taskTimestamp(task.createdAt)
        fieldLabels["Updated"]?.text = taskTimestamp(task.updatedAt)
    }

    companion object {
        const val WIDTH = 306.0
    }
}
