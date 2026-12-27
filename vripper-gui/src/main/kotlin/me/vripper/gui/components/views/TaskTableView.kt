package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.beans.binding.Bindings
import javafx.beans.property.SimpleStringProperty
import javafx.collections.FXCollections
import javafx.collections.ObservableList
import javafx.collections.transformation.FilteredList
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Alert
import javafx.scene.control.Button
import javafx.scene.control.ButtonType
import javafx.scene.control.ContentDisplay
import javafx.scene.control.Hyperlink
import javafx.scene.control.Label
import javafx.scene.control.ListCell
import javafx.scene.control.ScrollPane
import javafx.scene.control.TextArea
import javafx.scene.control.Tooltip
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.vripper.gui.components.EmptyState
import me.vripper.gui.components.Shared
import me.vripper.gui.components.TaskQuickFilter
import me.vripper.gui.components.quickFilterPills
import me.vripper.gui.controller.TaskController
import me.vripper.gui.fx.*
import me.vripper.gui.model.TaskModel
import me.vripper.gui.utils.openLink
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskPostRef
import me.vripper.tasks.TaskStatus
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.util.concurrent.atomic.AtomicReference
import javafx.util.Callback
import java.util.function.Predicate

private class CategoryChoice(val category: TaskCategory?, val label: String) {
    override fun toString(): String = label
}

class TaskTableView : View() {

    private val taskController: TaskController by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val searchInput = Shared.tasksSearchInput
    private val quickFilterProperty = Shared.taskQuickFilter
    private val categoryFilterProperty = Shared.taskCategoryFilter
    private val items: ObservableList<TaskModel> = FXCollections.observableArrayList()
    private val filteredItems = FilteredList(items)
    private val pendingTasks = AtomicReference<List<TaskModel>?>(null)
    private val emptyMessage = SimpleStringProperty("No tasks yet")
    private val emptyState = EmptyState.create(Feather.ACTIVITY, emptyMessage).apply {
        visibleProperty().bind(Bindings.isEmpty(filteredItems))
    }

    override val root = vbox {
        hbox {
            padding = Insets(8.0)
            spacing = 8.0
            alignment = Pos.CENTER_LEFT
            button("Clear tasks", FontIcon.of(Feather.TRASH_2)) {
                action { clearTasks() }
            }
            label("Category") {
                styleClass.add(Styles.TEXT_MUTED)
            }
            val categories = listOf(CategoryChoice(null, "All categories")) +
                    TaskCategory.entries.map { CategoryChoice(it, it.displayName) }
            combobox<CategoryChoice> {
                items = FXCollections.observableArrayList(categories)
                value = categories.firstOrNull { it.category == categoryFilterProperty.get() } ?: categories.first()
                valueProperty().addListener { _, _, selected ->
                    categoryFilterProperty.set(selected?.category)
                }
            }
            spacer()
            add(
                quickFilterPills(
                    "Status",
                    TaskQuickFilter.entries.map { it to it.label },
                    quickFilterProperty.get(),
                ) { quickFilterProperty.set(it) }
            )
        }
        stackpane {
            vgrow = Priority.ALWAYS
            // A virtualized list builds cards only for the rows on screen. Building one card per
            // task on every update kept thousands of card nodes alive and froze the UI.
            add(listview(filteredItems) {
                styleClass.add(Tweaks.EDGE_TO_EDGE)
                style = "-fx-background-color: transparent;"
                placeholder = Region()
                isFocusTraversable = false
                cellFactory = Callback { TaskCell() }
                selectionModel.selectedIndexProperty().addListener { _, _, index ->
                    if (index.toInt() >= 0) runLater { selectionModel.clearSelection() }
                }
            })
            add(emptyState)
        }
    }

    init {
        searchInput.addListener { _, _, _ -> applyTaskFilter() }
        quickFilterProperty.addListener { _, _, _ -> applyTaskFilter() }
        categoryFilterProperty.addListener { _, _, _ -> applyTaskFilter() }
        applyTaskFilter()
        titleProperty.bind(Bindings.size(filteredItems).map {
            if (it.toLong() > 0) {
                "Tasks (${it.toLong()})"
            } else {
                "Tasks"
            }
        })

        coroutineScope.launch {
            taskController.tasks.collect { tasks ->
                // Coalesce bursts: only the newest task list is applied on the next FX pulse.
                if (pendingTasks.getAndSet(tasks) == null) {
                    runLater { pendingTasks.getAndSet(null)?.let { items.setAll(it) } }
                }
            }
        }
    }

    private fun applyTaskFilter() {
        val query = searchInput.get().orEmpty().trim()
        val filter = quickFilterProperty.get() ?: TaskQuickFilter.ALL
        val category = categoryFilterProperty.get()
        emptyMessage.set(
            if (query.isBlank() && filter == TaskQuickFilter.ALL && category == null) {
                "No tasks yet"
            } else {
                "No matching tasks"
            }
        )
        filteredItems.predicate = Predicate { task ->
            matchesQuery(task, query) &&
                    matchesQuickFilter(task, filter) &&
                    (category == null || task.taskCategory == category)
        }
    }

    private fun matchesQuery(task: TaskModel, query: String): Boolean =
        query.isBlank() ||
                task.name.contains(query, ignoreCase = true) ||
                task.description.contains(query, ignoreCase = true) ||
                task.taskCategory.displayName.contains(query, ignoreCase = true) ||
                task.status.name.contains(query, ignoreCase = true) ||
                task.result.contains(query, ignoreCase = true) ||
                task.resolvedRelatedPosts().any { ref ->
                    ref.displayLabel().contains(query, ignoreCase = true) ||
                            ref.title.contains(query, ignoreCase = true) ||
                            ref.url.contains(query, ignoreCase = true)
                }

    private fun matchesQuickFilter(task: TaskModel, filter: TaskQuickFilter): Boolean =
        when (filter) {
            TaskQuickFilter.ALL -> true
            TaskQuickFilter.ACTIVE -> task.status == TaskStatus.WAITING || task.status == TaskStatus.RUNNING
            TaskQuickFilter.SUCCESS -> task.status == TaskStatus.SUCCESS
            TaskQuickFilter.ISSUES -> task.status == TaskStatus.WARNING || task.status == TaskStatus.FAILURE
        }

    private fun clearTasks() {
        confirm(
            "",
            "Are you sure you want to clear all tasks",
            ButtonType.YES,
            ButtonType.NO,
            owner = primaryStage,
            title = "Clear tasks"
        ) {
            coroutineScope.launch {
                taskController.clearAll()
            }
        }
    }

    private inner class TaskCell : ListCell<TaskModel>() {
        // Created once per cell; its width follows the cell so wrapped text never widens the list.
        private val holder = StackPane().apply {
            minWidth = 0.0
            padding = Insets(4.0, 0.0, 4.0, 0.0)
        }

        init {
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            style = "-fx-background-color: transparent; -fx-padding: 0 8 0 8;"
            prefWidth = 0.0
            holder.prefWidthProperty().bind(widthProperty().subtract(16.0))
            holder.maxWidthProperty().bind(holder.prefWidthProperty())
        }

        override fun updateItem(item: TaskModel?, empty: Boolean) {
            super.updateItem(item, empty)
            if (empty || item == null) {
                holder.children.clear()
                graphic = null
            } else {
                holder.children.setAll(taskCard(item))
                graphic = holder
            }
        }
    }

    private fun taskCard(task: TaskModel): Node {
        val dismiss = Button("", FontIcon.of(Feather.X)).apply {
            styleClass.addAll(Styles.FLAT, Styles.SMALL)
            tooltip = Tooltip("Dismiss task")
            setOnAction {
                coroutineScope.launch { taskController.dismiss(task.id) }
            }
        }
        val title = Label(task.name).apply {
            addClass(Styles.TEXT_BOLD)
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        val category = Label(task.taskCategory.displayName).apply {
            addClass(Styles.TEXT_SMALL)
            style = "-fx-background-color: -color-bg-subtle; -fx-background-radius: 8; -fx-padding: 1 7 1 7;"
        }
        val status = Label(statusLabel(task.status)).apply {
            addClass(Styles.TEXT_SMALL, Styles.TEXT_BOLD)
            styleClass.add(statusStyle(task.status))
            minWidth = Region.USE_PREF_SIZE
        }
        val updated = Label(task.updatedAtFormatted()).apply {
            addClass(Styles.TEXT_SMALL, Styles.TEXT_MUTED)
            minWidth = Region.USE_PREF_SIZE
        }
        val header = HBox(8.0, statusIcon(task.status), title, category, status, updated, dismiss).apply {
            alignment = Pos.CENTER_LEFT
        }

        val body = VBox(4.0).apply {
            padding = Insets(0.0, 0.0, 0.0, 26.0)
        }
        if (task.description.isNotBlank()) {
            body.children.add(Label(task.description).apply {
                isWrapText = true
                addClass(Styles.TEXT_SMALL)
                maxWidth = Double.MAX_VALUE
            })
        }
        val relatedPosts = task.resolvedRelatedPosts()
        if (relatedPosts.isNotEmpty()) {
            body.children.add(relatedPostsRow(task, relatedPosts))
        }
        val resultText = task.result.trim()
        if (resultText.isNotBlank()) {
            val cropped = resultText.length > MAX_INLINE_RESULT_CHARS || resultText.lines().size > MAX_INLINE_RESULT_LINES
            val preview = if (cropped) {
                resultText.take(MAX_INLINE_RESULT_CHARS).trimEnd().trimEnd('\n') + "…"
            } else {
                resultText
            }
            body.children.add(Label(preview).apply {
                isWrapText = true
                addClass(Styles.TEXT_SMALL, Styles.TEXT_MUTED)
                maxWidth = Double.MAX_VALUE
            })
            if (cropped) {
                body.children.add(Hyperlink("Show full result").apply {
                    addClass(Styles.SMALL)
                    setOnAction { showResultDialog(task) }
                })
            }
        }

        return VBox(6.0, header, body).apply {
            maxWidth = Double.MAX_VALUE
            padding = Insets(10.0, 12.0, 10.0, 12.0)
            style = "-fx-background-color: -color-bg-default; " +
                    "-fx-border-color: -color-border-default -color-border-default -color-border-default ${statusColor(task.status)}; " +
                    "-fx-border-width: 1 1 1 4; -fx-border-radius: 6; -fx-background-radius: 6;"
        }
    }

    private fun relatedPostsRow(task: TaskModel, posts: List<TaskPostRef>): Node {
        val row = HBox(8.0).apply {
            alignment = Pos.CENTER_LEFT
        }
        row.children.add(Label("Posts:").apply {
            addClass(Styles.TEXT_SMALL, Styles.TEXT_MUTED)
        })
        posts.take(MAX_INLINE_POSTS).forEach { ref ->
            row.children.add(relatedPostNode(ref))
        }
        val hidden = posts.size - MAX_INLINE_POSTS
        if (hidden > 0) {
            row.children.add(Hyperlink("+$hidden more").apply {
                addClass(Styles.SMALL)
                tooltip = Tooltip("Show all ${posts.size} related posts")
                setOnAction { showRelatedPostsDialog(task) }
            })
        }
        return row
    }

    private fun relatedPostNode(ref: TaskPostRef): Node {
        val text = shortened(ref.displayLabel(), MAX_INLINE_POST_LABEL_CHARS)
        val tooltipText = ref.displayTooltip()
        return if (ref.url.isNotBlank()) {
            Hyperlink(text).apply {
                addClass(Styles.SMALL)
                tooltip = Tooltip(tooltipText)
                setOnAction { openLink(ref.url) }
            }
        } else {
            Label(text).apply {
                addClass(Styles.TEXT_SMALL, Styles.TEXT_MUTED)
                tooltip = Tooltip(tooltipText)
            }
        }
    }

    private fun showRelatedPostsDialog(task: TaskModel) {
        val posts = task.resolvedRelatedPosts()
        val list = VBox(8.0).apply {
            padding = Insets(8.0)
        }
        posts.forEach { ref ->
            val link = if (ref.url.isNotBlank()) {
                Hyperlink(ref.displayLabel()).apply {
                    tooltip = Tooltip(ref.displayTooltip())
                    setOnAction { openLink(ref.url) }
                }
            } else {
                Label(ref.displayLabel()).apply {
                    addClass(Styles.TEXT_MUTED)
                    tooltip = Tooltip(ref.displayTooltip())
                }
            }
            list.children.add(
                if (ref.title.isBlank()) {
                    link
                } else {
                    VBox(2.0, link, Label(ref.title).apply {
                        isWrapText = true
                        maxWidth = 520.0
                        addClass(Styles.TEXT_SMALL, Styles.TEXT_MUTED)
                    })
                }
            )
        }
        val scroll = ScrollPane(list).apply {
            isFitToWidth = true
            prefViewportWidth = 540.0
            prefViewportHeight = minOf(380.0, 60.0 + 36.0 * posts.size)
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
        }
        taskDialog(
            "Related posts",
            "${task.name} — ${posts.size} related post(s)",
            scroll,
        ).showAndWait()
    }

    private fun showResultDialog(task: TaskModel) {
        val textArea = TextArea(task.result).apply {
            isEditable = false
            isWrapText = true
            prefWidth = 640.0
            prefHeight = 360.0
            style = "-fx-font-family: monospace;"
        }
        taskDialog(
            "Task result",
            "${task.name} — ${statusLabel(task.status)}",
            textArea,
        ).showAndWait()
    }

    private fun taskDialog(title: String, header: String, content: Node): Alert =
        Alert(Alert.AlertType.INFORMATION).apply {
            this.title = title
            headerText = header
            isResizable = true
            initOwner(primaryStage)
            dialogPane.content = content
            dialogPane.minWidth = 480.0
        }

    private fun shortened(text: String, maxChars: Int): String =
        if (text.length <= maxChars) text else text.take(maxChars - 1).trimEnd() + "…"

    private fun statusIcon(status: TaskStatus): Node {
        val icon = when (status) {
            TaskStatus.WAITING -> Feather.CLOCK
            TaskStatus.RUNNING -> Feather.ACTIVITY
            TaskStatus.SUCCESS -> Feather.CHECK
            TaskStatus.WARNING -> Feather.ALERT_TRIANGLE
            TaskStatus.FAILURE -> Feather.ALERT_OCTAGON
        }
        return FontIcon.of(icon).apply {
            styleClass.add(statusStyle(status))
        }
    }

    private fun statusLabel(status: TaskStatus): String =
        status.name.lowercase().replaceFirstChar { it.uppercase() }

    private fun statusStyle(status: TaskStatus): String =
        when (status) {
            TaskStatus.WAITING -> Styles.TEXT_MUTED
            TaskStatus.RUNNING -> Styles.ACCENT
            TaskStatus.SUCCESS -> Styles.SUCCESS
            TaskStatus.WARNING -> Styles.WARNING
            TaskStatus.FAILURE -> Styles.DANGER
        }

    private fun statusColor(status: TaskStatus): String =
        when (status) {
            TaskStatus.WAITING -> "-color-fg-muted"
            TaskStatus.RUNNING -> "-color-accent-emphasis"
            TaskStatus.SUCCESS -> "-color-success-emphasis"
            TaskStatus.WARNING -> "-color-warning-emphasis"
            TaskStatus.FAILURE -> "-color-danger-emphasis"
        }

    private companion object {
        private const val MAX_INLINE_POSTS = 3
        private const val MAX_INLINE_POST_LABEL_CHARS = 52
        private const val MAX_INLINE_RESULT_CHARS = 260
        private const val MAX_INLINE_RESULT_LINES = 3
    }
}
