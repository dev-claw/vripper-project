package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.beans.binding.Bindings
import javafx.beans.property.*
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
import kotlinx.coroutines.*
import me.vripper.endpoint.EndpointResult
import me.vripper.gui.components.*
import me.vripper.gui.components.cells.LogLevelCell
import me.vripper.gui.components.cells.LogMessageCell
import me.vripper.gui.components.cells.LogRowActionsCell
import me.vripper.gui.components.cells.LogTimeCell
import me.vripper.gui.controller.LogController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GUIEvent
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.*
import me.vripper.gui.model.LogModel
import me.vripper.gui.utils.AppEndpointManager
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.TableId
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

private const val INITIAL_LOG_RETRY_DELAY_MS = 250L
private const val MAX_LOG_RETRY_DELAY_MS = 5_000L

/**
 * Logs workspace: shared page header, command bar with counted level filters
 * and ID filters, follow-tail table, adaptive selection bar and closeable
 * details inspector.
 */
class LogTableView : View("Logs") {

    private val logController: LogController by inject()
    private val widgetsController: WidgetsController by inject()
    private val mainView: MainView by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val searchInput = Shared.logsSearchInput
    private val threadIdInput = Shared.logsThreadIdInput
    private val postIdInput = Shared.logsPostIdInput
    private val quickFilterProperty = Shared.logQuickFilter
    private val detailsVisibleProperty = widgetsController.currentSettings.visibleLogDetailsPanelProperty

    private val filteredItems = SortedFilteredList<LogModel>()
    private val items: ObservableList<LogModel> get() = filteredItems.items
    val totalCountProperty = Bindings.size(items)

    private val loadingPlaceholder = Label("Loading").apply {
        styleClass.addAll(Typography.SECONDARY, Styles.TEXT_MUTED)
    }
    private val connectionFailurePlaceholder = Label("Connection Failure").apply {
        styleClass.addAll(Typography.SECONDARY, Styles.TEXT_MUTED)
    }
    private val emptyMessage = SimpleStringProperty("No logs yet")
    private val emptyPlaceholder = buildEmptyPlaceholder()

    private val summaryTotal = summaryValueLabel()
    private val summaryErrors = summaryValueLabel()
    private val summaryWarnings = summaryValueLabel()
    private val summaryInfo = summaryValueLabel()
    private val filterCounts = LogQuickFilter.entries.associateWith { SimpleIntegerProperty(0) }

    private val selectedLog = SimpleObjectProperty<LogModel?>(null)
    private val detailsPane = LogDetailsPane(onCopy = ::copyLog)
    private val contentRow = HBox()
    private val followTail = SimpleBooleanProperty(true)

    @Volatile
    private var maxLogEvent = 100
    private var sessionInitJob: Job? = null

    private lateinit var tableView: TableView<LogModel>
    private lateinit var tablePane: StackPane
    private lateinit var selectionCountLabel: Label
    private lateinit var selectionTitleLabel: Label
    private lateinit var showDetailsButton: Button
    private lateinit var copySelectionButton: Button
    private lateinit var followLabel: Label
    private lateinit var levelColumn: TableColumn<LogModel, LogModel>
    private lateinit var messageColumn: TableColumn<LogModel, LogModel>
    private lateinit var timeColumn: TableColumn<LogModel, LogModel>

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

        searchInput.addListener { _, _, _ -> applyLogFilter() }
        threadIdInput.addListener { _, _, _ -> applyLogFilter() }
        postIdInput.addListener { _, _, _ -> applyLogFilter() }
        quickFilterProperty.addListener { _, _, _ -> applyLogFilter() }

        tableView.selectionModel.selectedItems.addListener(ListChangeListener {
            updateSelectionState()
        })
        tableView.selectionModel.selectedItemProperty().onChange {
            updateSelectionState()
        }
        detailsPane.onClose = { detailsVisibleProperty.set(false) }
        detailsVisibleProperty.onChange { visible -> showDetails(visible) }
        showDetails(detailsVisibleProperty.get())

        applyLogFilter()
        updateSelectionState()
        titleProperty.bind(Bindings.size(filteredItems).map {
            if (it.toLong() > 0) {
                "Log (${it.toLong()})"
            } else {
                "Log"
            }
        })

        tableView.placeholder = loadingPlaceholder
        tableView.addEventFilter(ScrollEvent.SCROLL) { event ->
            if (event.deltaY > 0) {
                followTail.set(false)
            }
        }
        tableView.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            when (event.code) {
                KeyCode.UP, KeyCode.PAGE_UP, KeyCode.HOME -> followTail.set(false)
                else -> {}
            }
        }
        followTail.addListener { _, _, follow ->
            if (follow) {
                scrollToBottom()
            }
            syncFollowLabel()
        }
        syncFollowLabel()
        tableView.skinProperty().onChange {
            runLater {
                (tableView.lookup(".scroll-bar:vertical") as? ScrollBar)?.let { scrollBar ->
                    scrollBar.addEventFilter(MouseEvent.MOUSE_PRESSED) {
                        followTail.set(false)
                    }
                }
            }
        }

        logController.newLogs.let { flow ->
            coroutineScope.launch {
                flow.collect {
                    runLater {
                        while (items.isNotEmpty() && items.size >= maxLogEvent.coerceAtLeast(1)) {
                            items.removeFirst()
                        }
                        items.add(it)
                        updateCounts()
                        if (followTail.get()) {
                            scrollToBottom()
                        }
                    }
                }
            }
        }

        logController.updateSettings.let { flow ->
            coroutineScope.launch {
                flow.collect {
                    maxLogEvent = it.systemSettings.maxEventLog
                    runLater {
                        while (items.size > maxLogEvent.coerceAtLeast(1)) {
                            items.removeFirst()
                        }
                        updateCounts()
                    }
                }
            }
        }

        coroutineScope.launch {
            GuiEventBus.events.collect {
                when (it) {
                    GuiEventBus.LocalSession, GuiEventBus.RemoteSession -> {
                        sessionInitJob?.cancel()
                        val session = it
                        sessionInitJob = coroutineScope.launch {
                            initializeLogSession(session)
                        }
                    }

                    GuiEventBus.ChangingSession -> {
                        sessionInitJob?.cancel()
                        runLater {
                            items.clear()
                            followTail.set(true)
                            applyLogFilter()
                            tableView.placeholder = loadingPlaceholder
                        }
                    }

                    is GuiEventBus.ConnectionFailure -> runLater {
                        if (items.isEmpty()) {
                            tableView.placeholder = connectionFailurePlaceholder
                        }
                    }

                    is GuiEventBus.ConnectionRecovered -> {
                        val session = AppEndpointManager.currentAppState()
                        if (session == GuiEventBus.LocalSession || session == GuiEventBus.RemoteSession) {
                            sessionInitJob?.cancel()
                            sessionInitJob = coroutineScope.launch {
                                runLater { tableView.placeholder = loadingPlaceholder }
                                initializeLogSession(session)
                            }
                        }
                    }

                    else -> {}
                }
            }
        }
    }

    private fun buildPageHeader(): Region {
        val title = Label("Logs").apply {
            addClass(Typography.PAGE_TITLE)
        }
        val summary = HBox(5.0).apply {
            alignment = Pos.CENTER_LEFT
            children.addAll(
                summaryMetric(summaryTotal, "events"),
                summaryDot(),
                summaryMetric(summaryErrors, "errors"),
                summaryDot(),
                summaryMetric(summaryWarnings, "warnings"),
                summaryDot(),
                summaryMetric(summaryInfo, "info"),
            )
        }
        val titleBox = VBox(2.0, title, summary)

        val clearMenu = ContextMenu().apply {
            AppThemeManager.stylePopup(this)
            items.add(
                MenuItem("Clear logs").apply {
                    graphic = FontIcon.of(Feather.TRASH_2).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                    setOnAction { clearLogs() }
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
            tooltip = Tooltip("More log actions: Clear logs")
            setOnAction {
                clearMenu.show(this, Side.BOTTOM, 0.0, 0.0)
            }
        }
        val inspectorToggle = buildInspectorToggle()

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
            "Search logs",
            "Filter logs by message, logger, thread, level or ID",
        )
        val filters = countedFilterPills(
            LogQuickFilter.entries.map { it to it.label },
            quickFilterProperty.get() ?: LogQuickFilter.ALL,
            count = { filter -> filterCounts.getValue(filter) },
            tooltipFor = { "Show $it logs" },
        ) { quickFilterProperty.set(it) }
        val threadFilter = buildIdFilter(threadIdInput, "Thread ID", "Filter logs by thread ID")
        val postFilter = buildIdFilter(postIdInput, "Post ID", "Filter logs by post ID")
        val followToggle = buildFollowToggle()
        return HBox().apply {
            maxWidth = Double.MAX_VALUE
            styleClass.add("vripper-command-bar")
            children.addAll(
                search,
                filters,
                threadFilter,
                postFilter,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                followToggle,
            )
        }
    }

    private fun buildIdFilter(
        property: javafx.beans.property.StringProperty,
        prompt: String,
        tooltip: String
    ): TextField =
        TextField().apply {
            textProperty().bindBidirectional(property)
            promptText = prompt
            addClass(Styles.SMALL, "vripper-command-input")
            prefWidth = 106.0
            minWidth = 84.0
            maxWidth = 130.0
            this.tooltip = Tooltip(tooltip)
        }

    private fun buildFollowToggle(): ToggleButton {
        followLabel = Label("Follow tail").apply {
            addClass(Typography.META)
        }
        val content = HBox(
            5.0,
            iconGraphic(rowActionIcon(Feather.ARROW_DOWN)),
            followLabel,
        ).apply {
            alignment = Pos.CENTER
            isMouseTransparent = true
        }
        return ToggleButton("", content).apply {
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            addClass("vripper-chip")
            minWidth = Region.USE_PREF_SIZE
            isSelected = followTail.get()
            selectedProperty().bindBidirectional(followTail)
            tooltip = Tooltip("Follow new log entries automatically")
        }
    }

    private fun syncFollowLabel() {
        if (!::followLabel.isInitialized) return
        val following = followTail.get()
        followLabel.styleClass.remove(Typography.WEIGHT_SEMIBOLD)
        if (following) followLabel.styleClass.add(Typography.WEIGHT_SEMIBOLD)
    }

    private fun buildEmptyPlaceholder(): Region {
        val guidance = Label(
            "Log events stream here while a local or remote session is active. Run a download or refresh a library to see activity."
        ).apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            isWrapText = true
            maxWidth = 380.0
            textAlignment = TextAlignment.CENTER
            visibleProperty().bind(
                Bindings.createBooleanBinding(
                    { emptyMessage.get() == "No logs yet" },
                    emptyMessage,
                )
            )
            managedProperty().bind(visibleProperty())
        }
        return VBox(2.0, EmptyState.create(Feather.TERMINAL, emptyMessage), guidance).apply {
            alignment = Pos.CENTER
            padding = Insets(24.0)
        }
    }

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
        val table = TableView<LogModel>()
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
                val tableRow = TableRow<LogModel>()
                tableRow.setOnMouseClicked { event ->
                    if (event.button == MouseButton.PRIMARY && event.clickCount == 2 && tableRow.item != null) {
                        openLog(tableRow.item)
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
                val detailsItem = MenuItem("Show details").apply {
                    graphic = FontIcon.of(Feather.EYE).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                    setOnAction { tableRow.item?.let(::openLog) }
                }
                val copyItem = MenuItem("Copy log entry").apply {
                    graphic = FontIcon.of(Feather.COPY).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                    setOnAction { tableRow.item?.let(::copyLog) }
                }
                val copySelectedItem = MenuItem("Copy selected").apply {
                    graphic = FontIcon.of(Feather.CLIPBOARD).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                    setOnAction { copySelected() }
                }
                val contextMenu = ContextMenu().apply {
                    AppThemeManager.stylePopup(this)
                    items.addAll(detailsItem, copyItem, SeparatorMenuItem(), copySelectedItem)
                    setOnShowing {
                        copySelectedItem.isDisable = selectionModel.selectedItems.size <= 1
                    }
                }
                tableRow.contextMenuProperty()
                    .bind(tableRow.emptyProperty().map { empty -> if (empty) null else contextMenu })
                tableRow
            }
            addLogColumns()
            @Suppress("UNCHECKED_CAST")
            columnResizePolicy = LogColumnResizePolicy(
                flexColumn = messageColumn,
                resizableColumns = listOf(levelColumn, timeColumn),
                minFlexWidth = MIN_MESSAGE_WIDTH,
            ) as Callback<TableView.ResizeFeatures<*>, Boolean>
        }
        filteredItems.bindTo(tableView)

        primaryStage.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (!mainView.isActive("log-tab") || !tableView.isFocused) return@addEventFilter
            val selected = tableView.selectionModel.selectedItems
            if (selected.isEmpty()) return@addEventFilter
            when (event.code) {
                KeyCode.ENTER -> {
                    (tableView.selectionModel.selectedItem ?: selected.first()).let(::openLog)
                    event.consume()
                }

                else -> {}
            }
        }
    }

    private fun TableView<LogModel>.addLogColumns() {
        levelColumn = persistedColumn<LogModel, LogModel>(
            TableId.LOGS,
            "level",
            "LEVEL",
            defaultWidth = 112.0,
            valueFactory = Callback { ReadOnlyObjectWrapper(it.value) },
        ) {
            comparator = Comparator { a, b ->
                val left = a?.let { logStatusSortKey(it.levelString) } ?: -1
                val right = b?.let { logStatusSortKey(it.levelString) } ?: -1
                left.compareTo(right)
            }
            cellFactory = Callback { LogLevelCell() }
            minWidth = 96.0
            maxWidth = 160.0
            styleClass.add("vripper-thread-first-column")
        }

        messageColumn = persistedColumn<LogModel, LogModel>(
            TableId.LOGS,
            "message",
            "MESSAGE",
            defaultWidth = 520.0,
            valueFactory = Callback { ReadOnlyObjectWrapper(it.value) },
        ) {
            comparator = Comparator { a, b ->
                a?.formattedMessage.orEmpty().compareTo(b?.formattedMessage.orEmpty(), ignoreCase = true)
            }
            cellFactory = Callback { LogMessageCell() }
            minWidth = MIN_MESSAGE_WIDTH
            maxWidth = Double.MAX_VALUE
            isResizable = false
        }

        timeColumn = persistedColumn<LogModel, LogModel>(
            TableId.LOGS,
            "time",
            "TIME",
            defaultWidth = 142.0,
            valueFactory = Callback { ReadOnlyObjectWrapper(it.value) },
        ) {
            comparator = Comparator { a, b ->
                a?.timestamp.orEmpty().compareTo(b?.timestamp.orEmpty())
            }
            cellFactory = Callback { LogTimeCell() }
            minWidth = 120.0
            maxWidth = 190.0
        }

        columns.add(
            TableColumn<LogModel, LogModel>("").apply {
                prefWidth = 76.0
                minWidth = 76.0
                maxWidth = 76.0
                isSortable = false
                isReorderable = false
                isResizable = false
                cellValueFactory = Callback { ReadOnlyObjectWrapper(it.value) }
                cellFactory = Callback {
                    LogRowActionsCell(
                        onShowDetails = { item ->
                            selectItem(item)
                            openLog(item)
                        },
                        onCopy = ::copyLog,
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

        showDetailsButton = Button(
            "Show details",
            iconGraphic(rowActionIcon(Feather.EYE)),
        ).apply {
            addClass(Styles.SMALL, "vripper-selection-action")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip = Tooltip("Show details for the selected log entry")
            setOnAction {
                selectedLog.get()?.let(::openLog)
            }
        }
        copySelectionButton = Button(
            "Copy",
            iconGraphic(rowActionIcon(Feather.COPY)),
        ).apply {
            addClass(Styles.SMALL, "vripper-selection-action")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip = Tooltip("Copy selected log entry")
            setOnAction { copySelected() }
        }
        val clearButton = Button(
            "",
            iconGraphic(rowActionIcon(Feather.X)),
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
                showDetailsButton,
                copySelectionButton,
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

    private suspend fun initializeLogSession(session: GUIEvent) {
        var retryDelay = INITIAL_LOG_RETRY_DELAY_MS
        while (currentCoroutineContext().isActive &&
            AppEndpointManager.currentAppState() == session
        ) {
            when (val result = logController.getMaxEventLog()) {
                is EndpointResult.Success -> {
                    maxLogEvent = result.value
                    break
                }

                is EndpointResult.Failure -> if (!result.error.retryable) return
            }
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(MAX_LOG_RETRY_DELAY_MS)
        }

        retryDelay = INITIAL_LOG_RETRY_DELAY_MS
        while (currentCoroutineContext().isActive &&
            AppEndpointManager.currentAppState() == session
        ) {
            when (val result = logController.initLogger()) {
                is EndpointResult.Success -> break
                is EndpointResult.Failure -> if (!result.error.retryable) return
            }
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(MAX_LOG_RETRY_DELAY_MS)
        }

        if (AppEndpointManager.currentAppState() == session) {
            runLater {
                tableView.placeholder = emptyPlaceholder
            }
        }
    }

    private fun applyLogFilter() {
        val query = searchInput.get().orEmpty().trim()
        val threadId = threadIdInput.get().orEmpty().trim()
        val postId = postIdInput.get().orEmpty().trim()
        val filter = quickFilterProperty.get() ?: LogQuickFilter.ALL
        emptyMessage.set(
            if (query.isBlank() && threadId.isBlank() && postId.isBlank() && filter == LogQuickFilter.ALL) {
                "No logs yet"
            } else {
                "No matching logs"
            }
        )
        filteredItems.predicate = { log: LogModel ->
            matchesLogQuery(log, query) &&
                    matchesLogQuickFilter(log, filter) &&
                    matchesLogId(log.threadId, threadId) &&
                    matchesLogId(log.postId, postId)
        }
        updateCounts()
        updateSelectionState()
        if (followTail.get()) {
            scrollToBottom()
        }
    }

    private fun updateCounts() {
        val summary = countLogs(items)
        summaryTotal.text = summary.total.toString()
        summaryErrors.text = summary.errors.toString()
        summaryWarnings.text = summary.warnings.toString()
        summaryInfo.text = summary.info.toString()

        val query = searchInput.get().orEmpty().trim()
        val threadId = threadIdInput.get().orEmpty().trim()
        val postId = postIdInput.get().orEmpty().trim()
        val matched = items.filter { log ->
            matchesLogQuery(log, query) &&
                    matchesLogId(log.threadId, threadId) &&
                    matchesLogId(log.postId, postId)
        }
        val counts = countLogs(matched)
        filterCounts.getValue(LogQuickFilter.ALL).set(counts.total)
        filterCounts.getValue(LogQuickFilter.ERRORS).set(counts.errors)
        filterCounts.getValue(LogQuickFilter.WARNINGS).set(counts.warnings)
        filterCounts.getValue(LogQuickFilter.INFO).set(counts.info)
        filterCounts.getValue(LogQuickFilter.DEBUG).set(counts.debug)
    }

    private fun updateSelectionState() {
        if (!::tableView.isInitialized || !::selectionCountLabel.isInitialized) return
        val selected = tableView.selectionModel.selectedItems.toList()
        val active = tableView.selectionModel.selectedItem ?: selected.lastOrNull()
        selectedLog.set(active)
        val single = selected.size == 1
        val multiple = selected.size > 1
        selectionCountLabel.text = when {
            selected.isEmpty() -> ""
            single -> "1 selected"
            else -> "${selected.size} selected"
        }
        selectionTitleLabel.text = if (single && active != null) {
            "· ${active.levelString.uppercase()} ${logMessagePreview(active)}"
        } else {
            ""
        }
        selectionTitleLabel.isVisible = single
        selectionTitleLabel.isManaged = single
        showDetailsButton.isVisible = single
        showDetailsButton.isManaged = single
        copySelectionButton.text = if (multiple) "Copy selected" else "Copy"
        copySelectionButton.tooltip = Tooltip(
            if (multiple) "Copy selected log entries" else "Copy selected log entry"
        )
        detailsPane.setLog(active)
    }

    private fun showDetails(visible: Boolean) {
        if (visible) {
            if (!contentRow.children.contains(detailsPane)) {
                contentRow.children.add(detailsPane)
            }
            detailsPane.setLog(selectedLog.get())
        } else {
            contentRow.children.remove(detailsPane)
            detailsPane.setLog(null)
        }
    }

    private fun selectItem(item: LogModel) {
        val index = tableView.items.indexOf(item)
        if (index >= 0) {
            tableView.selectionModel.clearSelection()
            tableView.selectionModel.select(index)
            tableView.selectionModel.focus(index)
        }
    }

    private fun clearLogs() {
        confirm(
            "",
            "Are you sure you want to clear all logs",
            ButtonType.YES,
            ButtonType.NO,
            owner = primaryStage,
            title = "Clear logs"
        ) {
            items.clear()
            followTail.set(true)
            applyLogFilter()
            tableView.placeholder = emptyPlaceholder
        }
    }

    private fun scrollToBottom() {
        if (tableView.items.isNotEmpty()) {
            tableView.scrollTo(tableView.items.size - 1)
        }
    }

    private fun openLog(item: LogModel) {
        if (!detailsVisibleProperty.get()) {
            detailsVisibleProperty.set(true)
        }
        selectedLog.set(item)
        detailsPane.setLog(item)
    }

    private fun copySelected() {
        val selected = tableView.selectionModel.selectedItems.toList()
        if (selected.isEmpty()) return
        val content = ClipboardContent()
        content.putString(selected.joinToString("\n") { logPlainText(it) })
        Clipboard.getSystemClipboard().setContent(content)
    }

    private fun copyLog(item: LogModel) {
        val content = ClipboardContent()
        content.putString(logPlainText(item))
        Clipboard.getSystemClipboard().setContent(content)
    }

    private companion object {
        const val ROW_HEIGHT = 70.0
        const val MIN_MESSAGE_WIDTH = 220.0
    }
}

/**
 * Constrained resize policy for the log table: the message column fills the
 * remaining width while level and time keep their persisted widths.
 */
internal class LogColumnResizePolicy(
    private val flexColumn: TableColumn<LogModel, *>,
    private val resizableColumns: List<TableColumn<LogModel, *>>,
    private val minFlexWidth: Double,
) : ConstrainedColumnResizeBase(), Callback<TableView.ResizeFeatures<LogModel>, Boolean> {

    override fun call(features: TableView.ResizeFeatures<LogModel>): Boolean {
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
