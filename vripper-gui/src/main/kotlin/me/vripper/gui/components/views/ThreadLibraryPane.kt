package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.beans.binding.Bindings
import javafx.beans.property.*
import javafx.beans.value.ObservableValue
import javafx.collections.FXCollections
import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.geometry.Side
import javafx.scene.Parent
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.scene.layout.*
import javafx.scene.text.TextAlignment
import javafx.stage.Stage
import javafx.util.Callback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import me.vripper.gui.components.*
import me.vripper.gui.components.cells.*
import me.vripper.gui.controller.ThreadController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.*
import me.vripper.gui.model.ThreadModel
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.TableId
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.openLink
import me.vripper.model.StateChange
import me.vripper.model.StateChangeType
import me.vripper.model.StateStreamEvent
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import kotlin.reflect.KProperty1

/**
 * Per-tab configuration for the shared Thread Library workspace. Thread Library
 * and Subscriptions use the same screen implementation and differ only in data
 * source, wording, icon and whether a manual refresh action is offered.
 */
internal data class ThreadLibraryConfig(
    val pageTitle: String,
    val itemNounSingular: String,
    val itemNounPlural: String,
    val tableId: TableId,
    val pickerOrigin: String,
    val searchInput: StringProperty,
    val quickFilter: ObjectProperty<ThreadQuickFilter>,
    val searchPrompt: String,
    val searchTooltip: String,
    val commandNote: String,
    val emptyIcon: Feather,
    val emptyTitle: String,
    val noMatchTitle: String,
    val emptyGuidance: String,
    val titleIcon: Feather,
    val detailsTitle: String,
    val detailsEmptyTitle: String,
    val detailsEmptyMessage: String,
    val detailsFootnote: String,
    val detailsVisibleProperty: BooleanProperty,
    val clearMenuLabel: String,
    val clearMenuTooltip: String,
    val clearConfirmTitle: String,
    val clearConfirmPrompt: String,
    val removeConfirmTitle: String,
    val removeConfirmPrompt: (Int) -> String,
    val refreshButtonLabel: String? = null,
    val refreshButtonTooltip: String? = null,
)

internal data class ThreadLibrarySource(
    val changes: Flow<StateStreamEvent<ThreadModel>>,
    val delete: suspend (List<Long>) -> Unit,
    val clearAll: suspend () -> Unit,
    val refresh: (suspend () -> Unit)? = null,
)

/**
 * Shared library workspace used by both Thread Library and Subscriptions:
 * page header, counted filters, prioritised persisted table, row actions,
 * adaptive selection bar, closeable details inspector, shared placeholders and
 * the in-workspace post picker host.
 */
internal class ThreadLibraryPane(
    private val config: ThreadLibraryConfig,
    private val source: ThreadLibrarySource,
    private val threadController: ThreadController,
    private val ownerStage: () -> Stage,
    private val isActiveTab: () -> Boolean,
) {

    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val page = VBox()
    private val pickerHost = ThreadPostPickerHost(page, ownerStage, threadController)

    private val items: ObservableList<ThreadModel> = FXCollections.observableArrayList()
    private val filteredItems = SortedFilteredList(items)

    val root: Parent = pickerHost.root
    val totalCountProperty = Bindings.size(items)
    val filteredCountProperty = Bindings.size(filteredItems)

    private val loadingPlaceholder = Label("Loading").apply {
        styleClass.addAll(Typography.SECONDARY, Styles.TEXT_MUTED)
    }
    private val connectionFailurePlaceholder = Label("Connection Failure").apply {
        styleClass.addAll(Typography.SECONDARY, Styles.TEXT_MUTED)
    }
    private val emptyMessage = SimpleStringProperty(config.emptyTitle)
    private val emptyPlaceholder = buildEmptyPlaceholder()

    private val summaryThreads = summaryValueLabel()
    private val summaryOpen = summaryValueLabel()
    private val summaryLocked = summaryValueLabel()
    private val summarySticky = summaryValueLabel()
    private val filterCounts = ThreadQuickFilter.entries.associateWith { SimpleIntegerProperty(0) }

    private val selectedThread = SimpleObjectProperty<ThreadModel?>(null)
    private val detailsPane = ThreadDetailsPane(
        detailsTitle = config.detailsTitle,
        emptyTitle = config.detailsEmptyTitle,
        emptyMessage = config.detailsEmptyMessage,
        footnoteText = config.detailsFootnote,
        itemNounSingular = config.itemNounSingular,
    )
    private val contentRow = HBox()
    private val chooserColumns = mutableListOf<Pair<String, TableColumn<ThreadModel, *>>>()

    private lateinit var tableView: TableView<ThreadModel>
    private lateinit var tablePane: StackPane
    private lateinit var selectionCountLabel: Label
    private lateinit var selectionTitleLabel: Label
    private lateinit var selectPostsButton: Button
    private lateinit var openLinkButton: Button
    private lateinit var removeSelectionButton: Button
    private lateinit var inspectorToggle: ToggleButton

    init {
        config.searchInput.addListener { _, _, _ -> applyThreadFilter() }
        config.quickFilter.addListener { _, _, _ -> applyThreadFilter() }

        page.maxWidth = Double.MAX_VALUE
        page.maxHeight = Double.MAX_VALUE
        page.styleClass.add("vripper-page")
        page.children.addAll(
            buildPageHeader(),
            buildCommandBar(),
            buildContent(),
        )
        VBox.setVgrow(contentRow, Priority.ALWAYS)

        ownerStage().addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (event.code == KeyCode.ESCAPE && isActiveTab() && pickerHost.isOpen) {
                pickerHost.close()
                event.consume()
            }
        }

        detailsPane.onClose = {
            config.detailsVisibleProperty.set(false)
        }
        config.detailsVisibleProperty.onChange { visible ->
            showDetails(visible)
        }
        showDetails(config.detailsVisibleProperty.get())

        tableView.selectionModel.selectedItems.addListener(ListChangeListener {
            updateSelectionState()
        })
        tableView.selectionModel.selectedItemProperty().onChange {
            updateSelectionState()
        }
        updateSelectionState()

        coroutineScope.launch {
            source.changes.collect { event ->
                runLater {
                    when (event) {
                        is StateStreamEvent.Snapshot -> {
                            items.setAll(event.snapshot.items)
                            tableView.placeholder = emptyPlaceholder
                            updateCounts()
                            updateSelectionState()
                        }

                        is StateStreamEvent.Change -> applyChange(event.change)
                    }
                }
            }
        }

        coroutineScope.launch {
            GuiEventBus.events.collect {
                when (it) {
                    GuiEventBus.LocalSession, GuiEventBus.RemoteSession -> runLater {
                        tableView.placeholder = loadingPlaceholder
                    }

                    GuiEventBus.ChangingSession -> runLater {
                        pickerHost.close()
                        tableView.placeholder = loadingPlaceholder
                        items.clear()
                        updateCounts()
                        updateSelectionState()
                    }

                    is GuiEventBus.ConnectionFailure -> runLater {
                        tableView.placeholder = connectionFailurePlaceholder
                    }

                    is GuiEventBus.ConnectionRecovered -> runLater {
                        tableView.placeholder = emptyPlaceholder
                    }

                    else -> {}
                }
            }
        }

        applyThreadFilter()
        tableView.placeholder = loadingPlaceholder
    }

    fun openPostPickerFromHints(threadId: Long, title: String, link: String) {
        val thread = items.firstOrNull { it.threadId == threadId }
        val context = if (thread != null) {
            ThreadPostPickerContext.fromThread(thread)
        } else {
            ThreadPostPickerContext.fromHints(threadId, title, link)
        }
        pickerHost.open(context, config.pickerOrigin)
    }

    private fun buildEmptyPlaceholder(): Region {
        val guidance = Label(config.emptyGuidance).apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            isWrapText = true
            maxWidth = 360.0
            textAlignment = TextAlignment.CENTER
            visibleProperty().bind(
                Bindings.createBooleanBinding(
                    { emptyMessage.get() == config.emptyTitle },
                    emptyMessage,
                )
            )
            managedProperty().bind(visibleProperty())
        }
        return VBox(2.0, EmptyState.create(config.emptyIcon, emptyMessage), guidance).apply {
            alignment = Pos.CENTER
            padding = Insets(24.0)
        }
    }

    private fun buildPageHeader(): Region {
        val title = Label(config.pageTitle).apply {
            addClass(Typography.PAGE_TITLE)
        }
        val summary = HBox(5.0).apply {
            alignment = Pos.CENTER_LEFT
            children.addAll(
                summaryMetric(summaryThreads, config.itemNounPlural),
                summaryDot(),
                summaryMetric(summaryOpen, "open"),
                summaryDot(),
                summaryMetric(summaryLocked, "locked"),
                summaryDot(),
                summaryMetric(summarySticky, "sticky"),
            )
        }
        val titleBox = VBox(2.0, title, summary)

        val clearMenu = ContextMenu().apply {
            AppThemeManager.stylePopup(this)
            items.add(
                MenuItem(config.clearMenuLabel).apply {
                    graphic = FontIcon.of(Feather.TRASH_2).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                    setOnAction { clearAll() }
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
            tooltip(config.clearMenuTooltip)
            setOnAction {
                clearMenu.show(this, Side.BOTTOM, 0.0, 0.0)
            }
        }
        inspectorToggle = buildInspectorToggle()

        val actions = mutableListOf<javafx.scene.Node>()
        if (source.refresh != null && config.refreshButtonLabel != null) {
            actions.add(buildRefreshButton())
        }
        actions.add(moreButton)
        actions.add(inspectorToggle)

        return HBox().apply {
            styleClass.add("vripper-page-head")
            children.addAll(
                titleBox,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                *actions.toTypedArray(),
            )
        }
    }

    private fun buildRefreshButton(): Button {
        val label = config.refreshButtonLabel.orEmpty()
        return Button(
            label,
            iconGraphic(
                FontIcon.of(Feather.REFRESH_CW).apply {
                    iconSize = AppThemeManager.scaledIconSize(14.0)
                    styleClass.add("vripper-icon-header-action")
                }
            ),
        ).apply {
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            minWidth = Region.USE_PREF_SIZE
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD, "vripper-head-btn-outline")
            tooltip(config.refreshButtonTooltip ?: label)
            setOnAction {
                val refresh = source.refresh ?: return@setOnAction
                coroutineScope.launch { refresh() }
            }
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
            tooltip("Toggle details panel [F7]")
            selectedProperty().bindBidirectional(config.detailsVisibleProperty)
        }
    }

    private fun buildCommandBar(): Region {
        val search = buildSearchBox()
        val filters = countedFilterPills(
            ThreadQuickFilter.entries.map { it to it.label },
            config.quickFilter.get() ?: ThreadQuickFilter.ALL,
            count = { filter -> filterCounts.getValue(filter) },
            tooltipFor = { "Show $it ${config.itemNounPlural}" },
        ) { config.quickFilter.set(it) }
        return HBox().apply {
            maxWidth = Double.MAX_VALUE
            styleClass.add("vripper-command-bar")
            children.addAll(
                search,
                filters,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                Label(config.commandNote).apply {
                    addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                },
            )
        }
    }

    private fun buildSearchBox(): Region = tableSearchBox(
        config.searchInput,
        config.searchPrompt,
        config.searchTooltip,
    )

    private fun buildContent(): Region {
        buildTable()
        val selection = buildSelectionBar()
        val chooserMenu = buildColumnChooser()
        val tableMenuButton = Button(
            "",
            iconGraphic(tableMenuIcon()),
        ).apply {
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            styleClass.add("vripper-table-menu")
            tooltip("Show/hide columns")
            setOnAction {
                chooserMenu.show(this, Side.BOTTOM, -190.0, 0.0)
            }
        }

        tablePane = StackPane(tableView, tableMenuButton, selection).apply {
            styleClass.add("vripper-table-pane")
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            StackPane.setAlignment(tableMenuButton, Pos.TOP_RIGHT)
            StackPane.setMargin(tableMenuButton, Insets(6.0, 8.0, 0.0, 0.0))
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
        val table = TableView<ThreadModel>()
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
                val tableRow = TableRow<ThreadModel>()

                tableRow.setOnMouseClicked { event ->
                    if (event.button == MouseButton.PRIMARY && event.clickCount == 2 && tableRow.item != null) {
                        selectPosts(tableRow.item)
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

                val selectItem = MenuItem("Select posts").apply {
                    setOnAction { tableRow.item?.let { selectPosts(it) } }
                    graphic = FontIcon.of(Feather.LIST).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                }
                val urlItem = MenuItem("Open link").apply {
                    setOnAction { tableRow.item?.let { openLink(it.link) } }
                    graphic =
                        FontIcon.of(Feather.EXTERNAL_LINK).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                }
                val removeItem = MenuItem("Remove").apply {
                    setOnAction { deleteSelected() }
                    graphic = FontIcon.of(Feather.TRASH).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                }
                val contextMenu = ContextMenu().apply {
                    AppThemeManager.stylePopup(this)
                    items.addAll(selectItem, urlItem, SeparatorMenuItem(), removeItem)
                }
                tableRow.contextMenuProperty()
                    .bind(tableRow.emptyProperty().map { empty -> if (empty) null else contextMenu })
                tableRow
            }
            addThreadColumns()
        }
        filteredItems.bindTo(tableView)

        ownerStage().addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (!isActiveTab() || pickerHost.isOpen || !tableView.isFocused) return@addEventFilter
            val selected = tableView.selectionModel.selectedItems
            if (selected.isEmpty()) return@addEventFilter
            when (event.code) {
                KeyCode.DELETE -> {
                    deleteSelected()
                    event.consume()
                }

                KeyCode.ENTER -> {
                    (tableView.selectionModel.selectedItem ?: selected.first()).let { selectPosts(it) }
                    event.consume()
                }

                else -> {}
            }
        }
    }

    private fun TableView<ThreadModel>.addThreadColumns() {
        persistedColumn<ThreadModel, ThreadTitleSnapshot>(
            config.tableId,
            "title",
            "TITLE",
            defaultWidth = 360.0,
            valueFactory = Callback { cell ->
                Bindings.createObjectBinding(
                    {
                        ThreadTitleSnapshot(
                            cell.value.title,
                            cell.value.forum,
                            cell.value.starter,
                            cell.value.threadId,
                        )
                    },
                    cell.value.titleProperty,
                    cell.value.forumProperty,
                    cell.value.starterProperty,
                    cell.value.threadIdProperty,
                )
            },
        ) {
            comparator = Comparator { a, b ->
                a?.title.orEmpty().compareTo(b?.title.orEmpty(), ignoreCase = true)
            }
            cellFactory = Callback {
                ThreadTitleCell(config.titleIcon, "Untitled ${config.itemNounSingular}")
            }
            styleClass.add("vripper-thread-first-column")
        }.also { chooserColumns.add("Title" to it) }

        persistedColumn<ThreadModel, ThreadStatusSnapshot>(
            config.tableId,
            "status",
            "STATUS",
            defaultWidth = 108.0,
            valueFactory = Callback { cell ->
                Bindings.createObjectBinding(
                    { ThreadStatusSnapshot(cell.value.open, cell.value.sticky) },
                    cell.value.openProperty,
                    cell.value.stickyProperty,
                )
            },
        ) {
            comparator = Comparator { a, b ->
                val left = statusSortKey(a)
                val right = statusSortKey(b)
                left.compareTo(right)
            }
            cellFactory = Callback { ThreadStatusCell() }
        }.also { chooserColumns.add("Status" to it) }

        persistedColumn<ThreadModel, ThreadPostsSnapshot>(
            config.tableId,
            "posts",
            "POSTS",
            defaultWidth = 152.0,
            valueFactory = Callback { cell ->
                Bindings.createObjectBinding(
                    {
                        ThreadPostsSnapshot(
                            cell.value.total,
                            cell.value.replyCount,
                            cell.value.views,
                        )
                    },
                    cell.value.totalProperty,
                    cell.value.replyCountProperty,
                    cell.value.viewsProperty,
                )
            },
        ) {
            comparator = Comparator { a, b -> (a?.total ?: 0).compareTo(b?.total ?: 0) }
            cellFactory = Callback { ThreadPostsCell() }
        }.also { chooserColumns.add("Posts" to it) }

        persistedColumn<ThreadModel, ThreadActivitySnapshot>(
            config.tableId,
            "activity",
            "LAST ACTIVITY",
            defaultWidth = 172.0,
            valueFactory = Callback { cell ->
                Bindings.createObjectBinding(
                    { ThreadActivitySnapshot(cell.value.lastPost, cell.value.lastPoster) },
                    cell.value.lastPostProperty,
                    cell.value.lastPosterProperty,
                )
            },
        ) {
            comparator = Comparator { a, b -> a?.lastPost.orEmpty().compareTo(b?.lastPost.orEmpty()) }
            cellFactory = Callback { ThreadActivityCell() }
        }.also { chooserColumns.add("Last activity" to it) }

        // Optional raw columns keep every entity field available inline from the
        // persisted column chooser without competing with the default scan path.
        addOptionalLongColumn("recordId", "RECORD ID", "Record ID", ThreadModel::idProperty, 90.0, mono = true)
        addOptionalLongColumn("threadId", "THREAD ID", "Thread ID", ThreadModel::threadIdProperty, 100.0, mono = true) {
            it?.toString().orEmpty()
        }
        addOptionalStringColumn("field-link", "LINK", "Link", ThreadModel::linkProperty, 280.0, mono = true)
        addOptionalStringColumn("field-forum", "FORUM", "Forum", ThreadModel::forumProperty, 140.0)
        addOptionalLongColumn("forumId", "FORUM ID", "Forum ID", ThreadModel::forumIdProperty, 90.0, mono = true)
        addOptionalStringColumn(
            "field-prefix",
            "PREFIX ID",
            "Prefix ID",
            ThreadModel::prefixIdProperty,
            100.0,
            mono = true
        )
        addOptionalStringColumn("field-starter", "STARTER", "Starter", ThreadModel::starterProperty, 130.0)
        addOptionalLongColumn(
            "starterId",
            "STARTER ID",
            "Starter ID",
            ThreadModel::starterIdProperty,
            100.0,
            mono = true
        )
        addOptionalStringColumn("created", "CREATED", "Created", ThreadModel::createdProperty, 150.0)
        addOptionalStringColumn("field-lastPost", "LAST POST", "Last post", ThreadModel::lastPostProperty, 150.0)
        addOptionalLongColumn(
            "lastPostId",
            "LAST POST ID",
            "Last post ID",
            ThreadModel::lastPostIdProperty,
            110.0,
            mono = true
        )
        addOptionalStringColumn(
            "field-lastPoster",
            "LAST POSTER",
            "Last poster",
            ThreadModel::lastPosterProperty,
            130.0
        )
        addOptionalIntColumn("field-replyCount", "REPLIES", "Replies", ThreadModel::replyCountProperty, 90.0)
        addOptionalIntColumn("field-views", "VIEWS", "Views", ThreadModel::viewsProperty, 90.0) {
            it?.let(::formatThreadCount).orEmpty()
        }
        addOptionalBooleanColumn("open", "OPEN", "Open", ThreadModel::openProperty, 80.0)
        addOptionalBooleanColumn("sticky", "STICKY", "Sticky", ThreadModel::stickyProperty, 80.0)
        addOptionalLongColumn(
            "newestPostId",
            "NEWEST POST ID",
            "Newest post ID",
            ThreadModel::newestPostIdProperty,
            110.0,
            mono = true
        ) {
            it?.toString().orEmpty()
        }

        columns.add(
            TableColumn<ThreadModel, ThreadModel>("").apply {
                prefWidth = 76.0
                minWidth = 76.0
                maxWidth = 76.0
                isSortable = false
                isReorderable = false
                isResizable = false
                cellValueFactory = Callback { ReadOnlyObjectWrapper(it.value) }
                cellFactory = Callback {
                    ThreadRowActionsCell(
                        onSelectPosts = { selectPosts(it) },
                        onOpenLink = { openLink(it.link) },
                        itemNoun = config.itemNounSingular,
                    )
                }
                styleClass.add("vripper-thread-actions-column")
            }
        )
    }

    private fun addOptionalColumn(
        id: String,
        header: String,
        menuLabel: String,
        width: Double,
        valueFactory: Callback<TableColumn.CellDataFeatures<ThreadModel, Any>, ObservableValue<Any>>,
        mono: Boolean = false,
        formatter: (Any?) -> String = { it?.toString().orEmpty() },
    ) {
        val column = tableView.persistedColumn(
            config.tableId,
            id,
            header,
            defaultWidth = width,
            defaultVisible = false,
            valueFactory = valueFactory,
        ) {
            cellFactory = Callback {
                ThreadTextCell<Any>(mono = mono, formatter = formatter)
            }
        }
        chooserColumns.add(menuLabel to column)
    }

    private fun addOptionalStringColumn(
        id: String,
        header: String,
        menuLabel: String,
        prop: KProperty1<ThreadModel, ObservableValue<String>>,
        width: Double,
        mono: Boolean = false,
    ) {
        addOptionalColumn(
            id,
            header,
            menuLabel,
            width,
            valueFactory = Callback { cell ->
                Bindings.createObjectBinding<Any>(
                    { prop.call(cell.value).value },
                    prop.call(cell.value),
                )
            },
            mono = mono,
        )
    }

    private fun addOptionalIntColumn(
        id: String,
        header: String,
        menuLabel: String,
        prop: KProperty1<ThreadModel, ObservableValue<Number>>,
        width: Double,
        formatter: (Int?) -> String = { it?.toString().orEmpty() },
    ) {
        addOptionalColumn(
            id,
            header,
            menuLabel,
            width,
            valueFactory = Callback { cell ->
                Bindings.createObjectBinding<Any>(
                    { prop.call(cell.value).value.toInt() },
                    prop.call(cell.value),
                )
            },
            formatter = { (it as? Number)?.toInt()?.let(formatter).orEmpty() },
        )
    }

    private fun addOptionalLongColumn(
        id: String,
        header: String,
        menuLabel: String,
        prop: KProperty1<ThreadModel, ObservableValue<Number>>,
        width: Double,
        mono: Boolean = false,
        formatter: (Long?) -> String = { it?.let(::formatThreadId).orEmpty() },
    ) {
        addOptionalColumn(
            id,
            header,
            menuLabel,
            width,
            valueFactory = Callback { cell ->
                Bindings.createObjectBinding<Any>(
                    { prop.call(cell.value).value.toLong() },
                    prop.call(cell.value),
                )
            },
            mono = mono,
            formatter = { (it as? Number)?.toLong()?.let(formatter).orEmpty() },
        )
    }

    private fun addOptionalBooleanColumn(
        id: String,
        header: String,
        menuLabel: String,
        prop: KProperty1<ThreadModel, ObservableValue<Boolean>>,
        width: Double,
    ) {
        addOptionalColumn(
            id,
            header,
            menuLabel,
            width,
            valueFactory = Callback { cell ->
                Bindings.createObjectBinding<Any>(
                    { prop.call(cell.value).value },
                    prop.call(cell.value),
                )
            },
            formatter = { value ->
                when (value as? Boolean) {
                    true -> "Yes"
                    false -> "No"
                    null -> ""
                }
            },
        )
    }

    private fun statusSortKey(snapshot: ThreadStatusSnapshot?): String = when {
        snapshot == null -> ""
        snapshot.sticky && snapshot.open -> "1 Sticky Open"
        snapshot.sticky -> "2 Sticky Locked"
        snapshot.open -> "3 Open"
        else -> "4 Locked"
    }

    private fun buildColumnChooser(): ContextMenu {
        val menu = ContextMenu()
        AppThemeManager.stylePopup(menu)
        chooserColumns.forEach { (label, column) ->
            val item = CheckMenuItem(label)
            item.selectedProperty().bindBidirectional(column.visibleProperty())
            menu.items.add(item)
        }
        return menu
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

        selectPostsButton = Button(
            "Select posts",
            iconGraphic(
                rowActionIcon(Feather.LIST)
            ),
        ).apply {
            addClass(Styles.ACCENT, Styles.SMALL, "vripper-selection-action")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip("Select posts for the selected ${config.itemNounSingular}")
            setOnAction { selectedThread.get()?.let { selectPosts(it) } }
        }
        openLinkButton = Button(
            "Open link",
            iconGraphic(
                rowActionIcon(Feather.EXTERNAL_LINK)
            ),
        ).apply {
            addClass(Styles.SMALL, "vripper-selection-action")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip("Open link for the selected ${config.itemNounSingular}")
            setOnAction { selectedThread.get()?.let { openLink(it.link) } }
        }
        removeSelectionButton = Button(
            "Remove",
            iconGraphic(
                rowActionIcon(Feather.TRASH)
            ),
        ).apply {
            addClass(Styles.SMALL, "vripper-selection-action", "vripper-selection-remove")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip("Remove selected ${config.itemNounSingular} from the library")
            setOnAction { deleteSelected() }
        }
        val clearButton = Button(
            "",
            iconGraphic(
                rowActionIcon(Feather.X)
            ),
        ).apply {
            addClass(Styles.FLAT, "vripper-selection-clear")
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            tooltip("Clear selection")
            setOnAction { tableView.selectionModel.clearSelection() }
        }

        val bar = HBox().apply {
            maxWidth = Region.USE_PREF_SIZE
            maxHeight = Region.USE_PREF_SIZE
            styleClass.add("vripper-selection-bar")
            children.addAll(
                labelBox,
                selectPostsButton,
                openLinkButton,
                removeSelectionButton,
                clearButton,
            )
        }
        if (::tableView.isInitialized) {
            val hasSelection = Bindings.createBooleanBinding(
                { tableView.selectionModel.selectedItems.isNotEmpty() },
                tableView.selectionModel.selectedItems,
            )
            bar.visibleProperty().bind(hasSelection)
            bar.managedProperty().bind(hasSelection)
        }
        return bar
    }

    private fun applyChange(change: StateChange<ThreadModel>) {
        when (change.type) {
            StateChangeType.UPSERT -> {
                val thread = change.item ?: return
                val existing = items.find { it.threadId == change.id }
                if (existing == null) {
                    items.add(thread)
                } else {
                    existing.updateFrom(thread)
                    filteredItems.refreshItem(existing)
                }
                updateCounts()
                updateSelectionState()
            }

            StateChangeType.DELETED -> {
                items.removeIf { it.threadId == change.id }
                updateCounts()
                updateSelectionState()
            }

            StateChangeType.CLEARED -> {
                items.clear()
                updateCounts()
                updateSelectionState()
            }
        }
    }

    private fun applyThreadFilter() {
        val query = config.searchInput.get().orEmpty().trim()
        val filter = config.quickFilter.get() ?: ThreadQuickFilter.ALL
        emptyMessage.set(
            if (items.isEmpty() && query.isBlank()) {
                config.emptyTitle
            } else {
                config.noMatchTitle
            }
        )
        filteredItems.predicate = { thread ->
            matchesThreadQuery(thread, query) && matchesThreadQuickFilter(thread, filter)
        }
        updateCounts()
    }

    private fun updateCounts() {
        val all = countThreads(items)
        summaryThreads.text = all.total.toString()
        summaryOpen.text = all.open.toString()
        summaryLocked.text = all.locked.toString()
        summarySticky.text = all.sticky.toString()

        val query = config.searchInput.get().orEmpty().trim()
        val matched = if (query.isBlank()) items else items.filter { matchesThreadQuery(it, query) }
        val counts = countThreads(matched)
        filterCounts.getValue(ThreadQuickFilter.ALL).set(counts.total)
        filterCounts.getValue(ThreadQuickFilter.OPEN).set(counts.open)
        filterCounts.getValue(ThreadQuickFilter.LOCKED).set(counts.locked)
        filterCounts.getValue(ThreadQuickFilter.STICKY).set(counts.sticky)
    }

    private fun updateSelectionState() {
        if (!::tableView.isInitialized || !::selectionCountLabel.isInitialized) return
        val selected = tableView.selectionModel.selectedItems.toList()
        val active = tableView.selectionModel.selectedItem ?: selected.lastOrNull()
        selectedThread.set(active)
        val single = selected.size == 1
        val multiple = selected.size > 1
        selectionCountLabel.text = when {
            selected.isEmpty() -> ""
            single -> "1 selected"
            else -> "${selected.size} selected"
        }
        selectionTitleLabel.text = if (single) {
            "· ${active?.title?.ifBlank { "Untitled ${config.itemNounSingular}" }.orEmpty()}"
        } else {
            ""
        }
        selectionTitleLabel.isVisible = single
        selectionTitleLabel.isManaged = single
        selectPostsButton.isVisible = single
        selectPostsButton.isManaged = single
        openLinkButton.isVisible = single
        openLinkButton.isManaged = single
        removeSelectionButton.text = if (multiple) "Remove selected" else "Remove"
        removeSelectionButton.tooltip = Tooltip(
            if (multiple) {
                "Remove selected ${config.itemNounPlural} from the library"
            } else {
                "Remove selected ${config.itemNounSingular} from the library"
            }
        )
        detailsPane.setThread(active)
    }

    private fun showDetails(visible: Boolean) {
        if (visible) {
            if (!contentRow.children.contains(detailsPane)) {
                contentRow.children.add(detailsPane)
            }
            detailsPane.setThread(selectedThread.get())
        } else {
            contentRow.children.remove(detailsPane)
            detailsPane.setThread(null)
        }
    }

    private fun deleteSelected() {
        val threadIdList = tableView.selectionModel.selectedItems.map { it.threadId }
        if (threadIdList.isEmpty()) return
        confirm(
            "",
            config.removeConfirmPrompt(threadIdList.size),
            ButtonType.YES,
            ButtonType.NO,
            owner = ownerStage(),
            title = config.removeConfirmTitle
        ) {
            coroutineScope.launch {
                source.delete(threadIdList)
            }
        }
    }

    private fun clearAll() {
        confirm(
            "",
            config.clearConfirmPrompt,
            ButtonType.YES,
            ButtonType.NO,
            owner = ownerStage(),
            title = config.clearConfirmTitle
        ) {
            coroutineScope.launch {
                source.clearAll()
            }
        }
    }

    private fun selectPosts(thread: ThreadModel) {
        pickerHost.open(ThreadPostPickerContext.fromThread(thread), config.pickerOrigin)
    }

    private companion object {
        const val ROW_HEIGHT = 70.0
    }
}
