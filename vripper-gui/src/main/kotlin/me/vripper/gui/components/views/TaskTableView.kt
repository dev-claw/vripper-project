package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.beans.binding.Bindings
import javafx.beans.property.ReadOnlyObjectWrapper
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.geometry.Side
import javafx.scene.control.*
import javafx.scene.input.*
import javafx.scene.layout.*
import javafx.scene.text.TextAlignment
import javafx.util.Callback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import me.vripper.gui.components.*
import me.vripper.gui.components.cells.*
import me.vripper.gui.controller.TaskController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.*
import me.vripper.gui.model.TaskModel
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.TableId
import me.vripper.gui.utils.Typography
import me.vripper.tasks.TaskCategory
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.util.concurrent.atomic.AtomicReference

private data class TaskUpdate(
    val tasks: List<TaskModel>,
    val loaded: Boolean,
)

/**
 * Tasks activity workspace: page header, counted filters, prioritised table,
 * adaptive selection bar and closeable details inspector.
 */
class TaskTableView : View("Tasks") {

    private val taskController: TaskController by inject()
    private val widgetsController: WidgetsController by inject()
    private val mainView: MainView by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val searchInput = Shared.tasksSearchInput
    private val quickFilterProperty = Shared.taskQuickFilter
    private val categoryFilterProperty = Shared.taskCategoryFilter
    private val detailsVisibleProperty = widgetsController.currentSettings.visibleTaskDetailsPanelProperty

    private val filteredItems = SortedFilteredList<TaskModel>()
    private val items: ObservableList<TaskModel> get() = filteredItems.items
    val totalCountProperty = Bindings.size(items)
    private val pendingTasks = AtomicReference<TaskUpdate?>(null)
    private val emptyMessage = SimpleStringProperty("No tasks yet")

    private val loadingPlaceholder = Label("Loading").apply {
        styleClass.addAll(Typography.SECONDARY, Styles.TEXT_MUTED)
    }
    private val connectionFailurePlaceholder = Label("Connection Failure").apply {
        styleClass.addAll(Typography.SECONDARY, Styles.TEXT_MUTED)
    }
    private val emptyPlaceholder = buildEmptyPlaceholder()

    private val summaryTasks = summaryValueLabel()
    private val summaryRunning = summaryValueLabel()
    private val summaryWaiting = summaryValueLabel()
    private val summaryIssues = summaryValueLabel()
    private val filterCounts = TaskQuickFilter.entries.associateWith { SimpleIntegerProperty(0) }

    private val selectedTask = SimpleObjectProperty<TaskModel?>(null)
    private val detailsPane = TaskDetailsPane(onCopyResult = ::copyResult)
    private val contentRow = HBox()
    private val categoryMenuItems = mutableListOf<Pair<TaskCategory?, RadioMenuItem>>()

    private lateinit var tableView: TableView<TaskModel>
    private lateinit var tablePane: StackPane
    private lateinit var selectionCountLabel: Label
    private lateinit var selectionTitleLabel: Label
    private lateinit var copyResultButton: Button
    private lateinit var dismissSelectionButton: Button
    private lateinit var inspectorToggle: ToggleButton
    private lateinit var categorySelectLabel: Label
    private lateinit var categoryMenu: ContextMenu
    private lateinit var statusColumn: TableColumn<TaskModel, TaskModel>
    private lateinit var taskColumn: TableColumn<TaskModel, TaskModel>
    private lateinit var resultColumn: TableColumn<TaskModel, TaskModel>
    private lateinit var updatedColumn: TableColumn<TaskModel, TaskModel>
    private var applyingTasks = false

    override val root = VBox()

    init {
        root.maxWidth = Double.MAX_VALUE
        root.maxHeight = Double.MAX_VALUE
        root.styleClass.add("vripper-page")
        root.children.addAll(
            buildPageHeader(),
            buildCommandBar(),
            buildContent(),
        )
        VBox.setVgrow(contentRow, Priority.ALWAYS)

        searchInput.addListener { _, _, _ -> applyFilter() }
        quickFilterProperty.addListener { _, _, _ -> applyFilter() }
        categoryFilterProperty.addListener { _, _, category ->
            categorySelectLabel.text = categoryLabel(category)
            categoryMenuItems.forEach { (value, item) -> item.isSelected = value == category }
            applyFilter()
        }

        tableView.selectionModel.selectedItems.addListener(ListChangeListener {
            if (!applyingTasks) updateSelectionState()
        })
        tableView.selectionModel.selectedItemProperty().onChange {
            if (!applyingTasks) updateSelectionState()
        }
        detailsPane.onClose = {
            detailsVisibleProperty.set(false)
        }
        detailsVisibleProperty.onChange { visible -> showDetails(visible) }
        showDetails(detailsVisibleProperty.get())

        applyFilter()
        updateSelectionState()
        titleProperty.bind(Bindings.size(filteredItems).map {
            if (it.toLong() > 0) {
                "Tasks (${it.toLong()})"
            } else {
                "Tasks"
            }
        })

        coroutineScope.launch {
            combine(taskController.tasks, taskController.tasksLoaded) { tasks, loaded ->
                TaskUpdate(tasks, loaded)
            }.collect { update ->
                // Coalesce bursts: only the newest task list is applied on the next FX pulse.
                if (pendingTasks.getAndSet(update) == null) {
                    runLater {
                        pendingTasks.getAndSet(null)?.let(::applyTasks)
                    }
                }
            }
        }

        coroutineScope.launch {
            GuiEventBus.events.collect { event ->
                when (event) {
                    GuiEventBus.LocalSession, GuiEventBus.RemoteSession -> runLater {
                        tableView.placeholder = loadingPlaceholder
                    }

                    GuiEventBus.ChangingSession -> runLater {
                        tableView.placeholder = loadingPlaceholder
                        applyTasks(TaskUpdate(emptyList(), loaded = false))
                    }

                    is GuiEventBus.ConnectionFailure -> runLater {
                        tableView.placeholder = connectionFailurePlaceholder
                    }

                    is GuiEventBus.ConnectionRecovered -> runLater {
                        tableView.placeholder = if (taskController.tasksLoaded.value) {
                            emptyPlaceholder
                        } else {
                            loadingPlaceholder
                        }
                    }

                    else -> {}
                }
            }
        }

        tableView.placeholder = loadingPlaceholder
    }

    private fun buildEmptyPlaceholder(): Region {
        val guidance =
            Label("Background work appears here as links are scanned, posts are queued and processed.").apply {
                addClass(Typography.META, Styles.TEXT_MUTED)
                isWrapText = true
                maxWidth = 360.0
                textAlignment = TextAlignment.CENTER
                visibleProperty().bind(
                    Bindings.createBooleanBinding(
                        { emptyMessage.get() == "No tasks yet" },
                        emptyMessage,
                    )
                )
                managedProperty().bind(visibleProperty())
            }
        return VBox(2.0, EmptyState.create(Feather.ACTIVITY, emptyMessage), guidance).apply {
            alignment = Pos.CENTER
            padding = Insets(24.0)
        }
    }

    private fun buildPageHeader(): Region {
        val title = Label("Tasks").apply {
            addClass(Typography.PAGE_TITLE)
        }
        val summary = HBox(5.0).apply {
            alignment = Pos.CENTER_LEFT
            children.addAll(
                summaryMetric(summaryTasks, "tasks"),
                summaryDot(),
                summaryMetric(summaryRunning, "running"),
                summaryDot(),
                summaryMetric(summaryWaiting, "waiting"),
                summaryDot(),
                summaryMetric(summaryIssues, "issues"),
            )
        }
        val titleBox = VBox(2.0, title, summary)

        val clearMenu = ContextMenu().apply {
            AppThemeManager.stylePopup(this)
            items.add(
                MenuItem("Clear tasks").apply {
                    graphic = FontIcon.of(Feather.TRASH_2).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                    setOnAction { clearTasks() }
                }
            )
        }
        val moreButton = Button(
            "",
            iconGraphic(
                FontIcon.of(Feather.MORE_HORIZONTAL).apply {
                    iconSize = 15
                    styleClass.add("vripper-icon-header-action")
                }
            ),
        ).apply {
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            styleClass.add("vripper-head-btn")
            tooltip = Tooltip("More task actions: Clear tasks")
            setOnAction {
                clearMenu.show(this, Side.BOTTOM, 0.0, 0.0)
            }
        }
        inspectorToggle = buildInspectorToggle()

        return HBox().apply {
            styleClass.add("vripper-page-head")
            children.addAll(
                titleBox,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                moreButton,
                inspectorToggle,
            )
        }
    }

    private fun buildInspectorToggle(): ToggleButton {
        val icon = FontIcon.of(Feather.SIDEBAR).apply {
            iconSize = 15
            // The inspector is docked on the right; mirror the left-sidebar glyph.
            scaleX = -1.0
            styleClass.add("vripper-icon-header-action")
        }
        return ToggleButton("", iconGraphic(icon)).apply {
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            styleClass.add("vripper-head-btn")
            tooltip = Tooltip("Toggle details panel [F7]")
            selectedProperty().bindBidirectional(detailsVisibleProperty)
        }
    }

    private fun buildCommandBar(): Region {
        val search = tableSearchBox(
            searchInput,
            "Search tasks, posts, results",
            "Filter tasks by name, description, category, status, result or related posts",
        )
        val filters = countedFilterPills(
            TaskQuickFilter.entries.map { it to it.label },
            quickFilterProperty.get() ?: TaskQuickFilter.ALL,
            count = { filter -> filterCounts.getValue(filter) },
            tooltipFor = { "Show $it tasks" },
        ) { quickFilterProperty.set(it) }
        val categorySelect = buildCategorySelect()
        return HBox().apply {
            maxWidth = Double.MAX_VALUE
            styleClass.add("vripper-command-bar")
            children.addAll(
                search,
                filters,
                categorySelect,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                Label("Newest activity first").apply {
                    addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                },
            )
        }
    }

    private fun buildCategorySelect(): Button {
        categorySelectLabel = Label(categoryLabel(categoryFilterProperty.get())).apply {
            addClass(Typography.META)
        }
        categoryMenu = ContextMenu().apply {
            AppThemeManager.stylePopup(this)
        }
        val group = ToggleGroup()
        (listOf<TaskCategory?>(null) + TaskCategory.entries).forEach { category ->
            val item = RadioMenuItem(category?.displayName ?: "All categories").apply {
                toggleGroup = group
                isSelected = category == categoryFilterProperty.get()
                setOnAction { categoryFilterProperty.set(category) }
            }
            categoryMenuItems.add(category to item)
            categoryMenu.items.add(item)
        }
        val content = HBox(
            6.0,
            categorySelectLabel,
            iconGraphic(
                FontIcon.of(Feather.CHEVRON_DOWN).apply {
                    iconSize = 11
                }
            ),
        ).apply {
            alignment = Pos.CENTER_LEFT
            isMouseTransparent = true
        }
        return Button("", content).apply {
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            styleClass.add("vripper-command-select")
            tooltip = Tooltip("Filter tasks by category")
            setOnAction {
                categoryMenu.show(this, Side.BOTTOM, 0.0, 0.0)
            }
        }
    }

    private fun categoryLabel(category: TaskCategory?): String =
        category?.displayName ?: "All categories"

    private fun buildContent(): Region {
        buildTable()
        val selection = buildSelectionBar()
        tablePane = StackPane(tableView, selection).apply {
            styleClass.add("vripper-table-pane")
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            StackPane.setAlignment(selection, Pos.BOTTOM_CENTER)
            StackPane.setMargin(selection, Insets(0.0, 0.0, 16.0, 0.0))
        }
        HBox.setHgrow(tablePane, Priority.ALWAYS)

        contentRow.children.add(tablePane)
        contentRow.minWidth = 0.0
        contentRow.maxWidth = Double.MAX_VALUE
        contentRow.maxHeight = Double.MAX_VALUE
        return contentRow
    }

    private fun buildTable() {
        val table = TableView<TaskModel>()
        tableView = table
        table.apply {
            isTableMenuButtonVisible = false
            fixedCellSize = ROW_HEIGHT
            addClass(Styles.DENSE, Tweaks.EDGE_TO_EDGE)
            styleClass.add("vripper-table")
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            selectionModel.selectionMode = SelectionMode.MULTIPLE
            setRowFactory {
                val tableRow = TableRow<TaskModel>()

                tableRow.setOnMouseClicked { event ->
                    if (event.button == MouseButton.PRIMARY && event.clickCount == 2 && tableRow.item != null) {
                        openTaskDetails(tableRow.item)
                    }
                }
                tableRow.addEventFilter(MouseEvent.MOUSE_PRESSED) { event ->
                    if (event.button == MouseButton.SECONDARY &&
                        !tableRow.isEmpty &&
                        !selectionModel.isSelected(tableRow.index)
                    ) {
                        selectionModel.clearSelection()
                        selectionModel.select(tableRow.index)
                        selectionModel.focus(tableRow.index)
                    }
                }

                val copyItem = MenuItem("Copy result").apply {
                    setOnAction {
                        tableRow.item?.takeIf { it.result.isNotBlank() }?.let(::copyResult)
                    }
                    graphic = FontIcon.of(Feather.COPY).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                }
                val dismissItem = MenuItem("Dismiss task").apply {
                    setOnAction { tableRow.item?.let(::dismiss) }
                    graphic = FontIcon.of(Feather.X).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                }
                val dismissSelectedItem = MenuItem("Dismiss selected").apply {
                    setOnAction { dismissSelected() }
                    graphic = FontIcon.of(Feather.TRASH_2).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                }
                val contextMenu = ContextMenu().apply {
                    AppThemeManager.stylePopup(this)
                    items.addAll(copyItem, dismissItem, SeparatorMenuItem(), dismissSelectedItem)
                    setOnShowing {
                        copyItem.isDisable = tableRow.item?.result?.isBlank() ?: true
                        dismissSelectedItem.isDisable = selectionModel.selectedItems.size <= 1
                    }
                }
                tableRow.contextMenuProperty()
                    .bind(tableRow.emptyProperty().map { empty -> if (empty) null else contextMenu })
                tableRow
            }
            addTaskColumns()
            @Suppress("UNCHECKED_CAST")
            columnResizePolicy = TaskColumnResizePolicy(
                flexColumn = resultColumn,
                resizableColumns = listOf(statusColumn, taskColumn, updatedColumn),
                minFlexWidth = MIN_RESULT_WIDTH,
            ) as Callback<TableView.ResizeFeatures<*>, Boolean>
        }
        filteredItems.bindTo(tableView)
        updatedColumn.sortType = TableColumn.SortType.DESCENDING
        tableView.sortOrder.add(updatedColumn)

        primaryStage.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (!mainView.isActive("task-tab") || !tableView.isFocused) return@addEventFilter
            val selected = tableView.selectionModel.selectedItems
            if (selected.isEmpty()) return@addEventFilter
            when (event.code) {
                KeyCode.DELETE -> {
                    dismissSelected()
                    event.consume()
                }

                KeyCode.ENTER -> {
                    (tableView.selectionModel.selectedItem ?: selected.first()).let(::openTaskDetails)
                    event.consume()
                }

                else -> {}
            }
        }
    }

    private fun TableView<TaskModel>.addTaskColumns() {
        statusColumn = persistedColumn<TaskModel, TaskModel>(
            TableId.TASKS,
            "status",
            "STATUS",
            defaultWidth = 108.0,
            valueFactory = Callback { ReadOnlyObjectWrapper(it.value) },
        ) {
            comparator = Comparator { a, b ->
                val left = a?.let { taskStatusSortKey(it.status) } ?: -1
                val right = b?.let { taskStatusSortKey(it.status) } ?: -1
                left.compareTo(right)
            }
            cellFactory = Callback { TaskStatusCell() }
            minWidth = 96.0
            maxWidth = 160.0
            styleClass.add("vripper-thread-first-column")
        }

        taskColumn = persistedColumn<TaskModel, TaskModel>(
            TableId.TASKS,
            "task",
            "TASK",
            defaultWidth = 336.0,
            valueFactory = Callback { ReadOnlyObjectWrapper(it.value) },
        ) {
            comparator = Comparator { a, b ->
                val byName = a?.name.orEmpty().compareTo(b?.name.orEmpty(), ignoreCase = true)
                if (byName != 0) byName else compareValues(a?.id, b?.id)
            }
            cellFactory = Callback { TaskTitleCell() }
            minWidth = 240.0
            maxWidth = 520.0
        }

        resultColumn = persistedColumn<TaskModel, TaskModel>(
            TableId.TASKS,
            "result",
            "RESULT",
            defaultWidth = 240.0,
            valueFactory = Callback { ReadOnlyObjectWrapper(it.value) },
        ) {
            comparator = Comparator { a, b ->
                a?.result.orEmpty().compareTo(b?.result.orEmpty(), ignoreCase = true)
            }
            cellFactory = Callback { TaskResultCell() }
            minWidth = MIN_RESULT_WIDTH
            maxWidth = Double.MAX_VALUE
            isResizable = false
        }

        updatedColumn = persistedColumn<TaskModel, TaskModel>(
            TableId.TASKS,
            "updated",
            "UPDATED",
            defaultWidth = 128.0,
            valueFactory = Callback { ReadOnlyObjectWrapper(it.value) },
        ) {
            comparator = Comparator { a, b ->
                val byTime = compareValues(a?.updatedAt, b?.updatedAt)
                if (byTime != 0) byTime else compareValues(a?.id, b?.id)
            }
            cellFactory = Callback { TaskUpdatedCell() }
            minWidth = 112.0
            maxWidth = 180.0
        }

        columns.add(
            TableColumn<TaskModel, TaskModel>("").apply {
                prefWidth = 76.0
                minWidth = 76.0
                maxWidth = 76.0
                isSortable = false
                isReorderable = false
                isResizable = false
                cellValueFactory = Callback { ReadOnlyObjectWrapper(it.value) }
                cellFactory = Callback {
                    TaskRowActionsCell(
                        onCopyResult = ::copyResult,
                        onDismiss = ::dismiss,
                    )
                }
                styleClass.add("vripper-thread-actions-column")
            }
        )
    }

    private fun buildSelectionBar(): HBox {
        selectionCountLabel = Label().apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
        }
        selectionTitleLabel = Label().apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            maxWidth = 240.0
            textOverrun = OverrunStyle.ELLIPSIS
        }
        val labelBox = HBox(4.0, selectionCountLabel, selectionTitleLabel).apply {
            alignment = Pos.CENTER_LEFT
            styleClass.add("vripper-selection-label")
        }

        copyResultButton = Button(
            "Copy result",
            iconGraphic(
                rowActionIcon(Feather.COPY)
            ),
        ).apply {
            addClass(Styles.SMALL, "vripper-selection-action")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip = Tooltip("Copy result for the selected task")
            setOnAction {
                selectedTask.get()?.takeIf { it.result.isNotBlank() }?.let(::copyResult)
            }
        }
        dismissSelectionButton = Button(
            "Dismiss",
            iconGraphic(
                rowActionIcon(Feather.TRASH)
            ),
        ).apply {
            addClass(Styles.SMALL, "vripper-selection-action", "vripper-selection-remove")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip = Tooltip("Dismiss selected task")
            setOnAction { dismissSelected() }
        }
        val clearButton = Button(
            "",
            iconGraphic(
                rowActionIcon(Feather.X)
            ),
        ).apply {
            addClass(Styles.FLAT, "vripper-selection-clear")
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            tooltip = Tooltip("Clear selection")
            setOnAction { tableView.selectionModel.clearSelection() }
        }

        val bar = HBox().apply {
            maxWidth = Region.USE_PREF_SIZE
            maxHeight = Region.USE_PREF_SIZE
            styleClass.add("vripper-selection-bar")
            children.addAll(
                labelBox,
                copyResultButton,
                dismissSelectionButton,
                clearButton,
            )
        }
        val hasSelection = Bindings.createBooleanBinding(
            { tableView.selectionModel.selectedItems.isNotEmpty() },
            tableView.selectionModel.selectedItems,
        )
        bar.visibleProperty().bind(hasSelection)
        bar.managedProperty().bind(hasSelection)
        return bar
    }

    private fun applyFilter() {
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
        filteredItems.predicate = { task ->
            matchesTaskQuery(task, query) &&
                    matchesTaskQuickFilter(task, filter) &&
                    (category == null || task.taskCategory == category)
        }
        updateCounts()
    }

    private fun updateCounts() {
        val summary = countTasks(items)
        summaryTasks.text = summary.total.toString()
        summaryRunning.text = summary.running.toString()
        summaryWaiting.text = summary.waiting.toString()
        summaryIssues.text = summary.issues.toString()

        val query = searchInput.get().orEmpty().trim()
        val category = categoryFilterProperty.get()
        val matched = items.filter { task ->
            matchesTaskQuery(task, query) && (category == null || task.taskCategory == category)
        }
        val counts = countTasks(matched)
        filterCounts.getValue(TaskQuickFilter.ALL).set(counts.total)
        filterCounts.getValue(TaskQuickFilter.ACTIVE).set(counts.active)
        filterCounts.getValue(TaskQuickFilter.SUCCESS).set(counts.success)
        filterCounts.getValue(TaskQuickFilter.ISSUES).set(counts.issues)
    }

    private fun applyTasks(update: TaskUpdate) {
        applyingTasks = true
        val selectedIds = tableView.selectionModel.selectedItems.map { it.id }.toSet()
        tableView.selectionModel.clearSelection()
        items.setAll(update.tasks)
        applyingTasks = false

        if (update.loaded) {
            tableView.placeholder = emptyPlaceholder
        }
        if (selectedIds.isNotEmpty()) {
            val indices = tableView.items.mapIndexedNotNull { index, task ->
                index.takeIf { task.id in selectedIds }
            }
            if (indices.isNotEmpty()) {
                tableView.selectionModel.selectIndices(
                    indices.first(),
                    *indices.drop(1).toIntArray(),
                )
                tableView.selectionModel.focus(indices.first())
            }
        }
        updateCounts()
        updateSelectionState()
    }

    private fun updateSelectionState() {
        if (!::tableView.isInitialized || !::selectionCountLabel.isInitialized) return
        val selected = tableView.selectionModel.selectedItems.toList()
        val active = tableView.selectionModel.selectedItem ?: selected.lastOrNull()
        selectedTask.set(active)
        val single = selected.size == 1
        val multiple = selected.size > 1
        selectionCountLabel.text = when {
            selected.isEmpty() -> ""
            single -> "1 selected"
            else -> "${selected.size} selected"
        }
        selectionTitleLabel.text = if (single) {
            "· ${active?.name?.ifBlank { "Untitled task" }.orEmpty()}"
        } else {
            ""
        }
        selectionTitleLabel.isVisible = single
        selectionTitleLabel.isManaged = single
        val hasResult = single && active?.result?.isNotBlank() == true
        copyResultButton.isVisible = hasResult
        copyResultButton.isManaged = hasResult
        dismissSelectionButton.text = if (multiple) "Dismiss selected" else "Dismiss"
        dismissSelectionButton.tooltip = Tooltip(
            if (multiple) "Dismiss selected tasks" else "Dismiss selected task"
        )
        detailsPane.setTask(active)
    }

    private fun showDetails(visible: Boolean) {
        if (visible) {
            if (!contentRow.children.contains(detailsPane)) {
                contentRow.children.add(detailsPane)
            }
            detailsPane.setTask(selectedTask.get())
        } else {
            contentRow.children.remove(detailsPane)
            detailsPane.setTask(null)
        }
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

    private fun dismiss(task: TaskModel) {
        coroutineScope.launch {
            taskController.dismiss(task.id)
        }
    }

    private fun dismissSelected() {
        val selectedIds = tableView.selectionModel.selectedItems.map { it.id }
        if (selectedIds.isEmpty()) return
        coroutineScope.launch {
            selectedIds.forEach { taskController.dismiss(it) }
        }
    }

    private fun copyResult(task: TaskModel) {
        val result = task.result
        if (result.isBlank()) return
        val content = ClipboardContent().apply { putString(result) }
        Clipboard.getSystemClipboard().setContent(content)
    }

    private fun openTaskDetails(task: TaskModel) {
        if (!detailsVisibleProperty.get()) {
            detailsVisibleProperty.set(true)
        }
        selectedTask.set(task)
        detailsPane.setTask(task)
    }

    private companion object {
        const val ROW_HEIGHT = 70.0
        const val MIN_RESULT_WIDTH = 160.0
    }
}

/**
 * Constrained resize policy for the task table: the result column fills the
 * remaining width while status, task and updated keep their persisted widths.
 */
internal class TaskColumnResizePolicy(
    private val flexColumn: TableColumn<TaskModel, *>,
    private val resizableColumns: List<TableColumn<TaskModel, *>>,
    private val minFlexWidth: Double,
) : ConstrainedColumnResizeBase(), Callback<TableView.ResizeFeatures<TaskModel>, Boolean> {

    override fun call(features: TableView.ResizeFeatures<TaskModel>): Boolean {
        val table = features.table
        val contentWidth = features.contentWidth
        if (!contentWidth.isFinite() || contentWidth <= 0.0) return false
        val visible = table.visibleLeafColumns
        val dragged = features.column
        if (dragged != null) {
            if (dragged !in resizableColumns) return false
            val delta = features.delta ?: 0.0
            val requested = dragged.width + delta
            val othersWidth = visible.filter { it !== flexColumn && it !== dragged }.sumOf { it.width }
            val availableMax = (contentWidth - othersWidth - minFlexWidth).coerceAtLeast(dragged.minWidth)
            val clamped = requested.coerceIn(dragged.minWidth, minOf(dragged.maxWidth, availableMax))
            features.setColumnWidth(dragged, clamped)
        }
        val others = visible.filter { it !== flexColumn }
        val remaining = (contentWidth - others.sumOf { it.width }).coerceAtLeast(minFlexWidth)
        features.setColumnWidth(flexColumn, remaining)
        return dragged != null && dragged in resizableColumns
    }
}
