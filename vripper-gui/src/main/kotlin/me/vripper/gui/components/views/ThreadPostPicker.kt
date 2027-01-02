package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.beans.binding.Bindings
import javafx.beans.property.ReadOnlyObjectWrapper
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import javafx.beans.value.ObservableValue
import javafx.collections.FXCollections
import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.geometry.Side
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.scene.layout.*
import javafx.scene.text.TextAlignment
import javafx.stage.Stage
import javafx.util.Callback
import kotlinx.coroutines.*
import me.vripper.gui.components.*
import me.vripper.gui.components.cells.PostPickerActionsCell
import me.vripper.gui.components.cells.PostPickerImagesCell
import me.vripper.gui.components.cells.PostPickerPostCell
import me.vripper.gui.components.cells.PostPickerTextCell
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointResult
import me.vripper.endpoint.onFailure
import me.vripper.endpoint.onSuccess
import me.vripper.gui.controller.ThreadController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.*
import me.vripper.gui.model.ThreadSelectionModel
import me.vripper.gui.utils.*
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import kotlin.reflect.KProperty1

/**
 * In-workspace post picker (drill-in) for a thread. Reuses the library header,
 * command bar, table and selection-bar language and is hosted by
 * [ThreadPostPickerHost] inside Thread Library and Subscriptions.
 */
internal class ThreadPostPicker(
    initialContext: ThreadPostPickerContext,
    private val backLabel: String,
    ownerStage: Stage,
    private val threadController: ThreadController,
    private val onBack: () -> Unit,
) : VBox() {

    private var context = initialContext
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preview = Preview(ownerStage)

    private val posts: ObservableList<ThreadSelectionModel> = FXCollections.observableArrayList()
    private val filtered = SortedFilteredList(posts)
    private val searchInput = SimpleStringProperty("")
    private val currentFilter = SimpleObjectProperty(PostQuickFilter.ALL)
    private val filterCounts = PostQuickFilter.entries.associateWith { SimpleIntegerProperty(0) }
    private val noMatchMessage = SimpleStringProperty("No posts match your search")
    private val noMatchPlaceholder = EmptyState.create(Feather.SEARCH, noMatchMessage)
    private val loadingPlaceholder = VBox(10.0).apply {
        alignment = Pos.CENTER
        padding = Insets(24.0)
        children.add(
            Label("Loading").apply {
                addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
            }
        )
    }

    private val optionalColumns = mutableListOf<TableColumn<ThreadSelectionModel, *>>()
    private val chooserColumns = mutableListOf<Pair<String, TableColumn<ThreadSelectionModel, *>>>()

    private lateinit var tableView: TableView<ThreadSelectionModel>
    private lateinit var postColumn: TableColumn<ThreadSelectionModel, ThreadSelectionModel>
    private lateinit var imagesColumn: TableColumn<ThreadSelectionModel, ThreadSelectionModel>
    private lateinit var actionsColumn: TableColumn<ThreadSelectionModel, ThreadSelectionModel>
    private lateinit var selectionBar: HBox
    private lateinit var selectionCountLabel: Label
    private lateinit var selectionDetailLabel: Label
    private lateinit var selectionDownloadButton: Button
    private lateinit var selectionOpenButton: Button

    private lateinit var kickerLabel: Label
    private lateinit var statusChips: StatusPillGroup
    private lateinit var titleLabel: Label
    private lateinit var countsBox: HBox
    private lateinit var openThreadButton: Button

    private var loadJob: Job? = null
    private var queueInFlight = false

    init {
        maxWidth = Double.MAX_VALUE
        maxHeight = Double.MAX_VALUE
        styleClass.add("vripper-page")

        searchInput.addListener { _, _, _ -> applyFilter() }
        currentFilter.onChange { applyFilter() }

        children.addAll(
            buildHeader(),
            buildCommandBar(),
            buildContent(),
        )
        VBox.setVgrow(children.last(), Priority.ALWAYS)

        renderHeader()
        loadPosts()
        runLater { tableView.requestFocus() }
    }

    fun dispose() {
        loadJob?.cancel()
        loadJob = null
        preview.destroy()
        coroutineScope.cancel()
    }

    private fun buildHeader(): Region {
        val backButton = Button(
            backLabel,
            iconGraphic(
                FontIcon.of(Feather.ARROW_LEFT).apply {
                    iconSize = 13
                }
            ),
        ).apply {
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 5.0
            maxWidth = Region.USE_PREF_SIZE
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD, "vripper-picker-back")
            tooltip("Back to $backLabel [Esc]")
            setOnAction { onBack() }
        }

        kickerLabel = Label().apply {
            addClass(Typography.OVERLINE, "vripper-picker-kicker")
        }
        statusChips = StatusPillGroup().apply {
            prefWrapLength = 220.0
        }
        val kickerRow = HBox(7.0, kickerLabel, statusChips).apply {
            alignment = Pos.CENTER_LEFT
            minWidth = 0.0
        }

        titleLabel = Label().apply {
            addClass(Typography.PAGE_TITLE)
            maxWidth = Double.MAX_VALUE
            textOverrun = OverrunStyle.ELLIPSIS
        }
        countsBox = HBox(4.0).apply {
            alignment = Pos.BASELINE_LEFT
        }

        val titleBlock = VBox(0.0, kickerRow, titleLabel, countsBox).apply {
            alignment = Pos.TOP_LEFT
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        VBox.setMargin(titleLabel, Insets(3.0, 0.0, 0.0, 0.0))
        VBox.setMargin(countsBox, Insets(5.0, 0.0, 0.0, 0.0))

        openThreadButton = Button(
            "Open thread link",
            iconGraphic(
                FontIcon.of(Feather.EXTERNAL_LINK).apply {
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
            tooltip("Open thread link")
            setOnAction { context.link.takeIf { it.isNotBlank() }?.let(::openLink) }
        }

        val titleRow = HBox(16.0, titleBlock, openThreadButton).apply {
            alignment = Pos.TOP_LEFT
            maxWidth = Double.MAX_VALUE
        }
        VBox.setMargin(titleRow, Insets(2.0, 0.0, 0.0, 0.0))

        return VBox(0.0, backButton, titleRow).apply {
            padding = Insets(10.0, 20.0, 12.0, 20.0)
            VBox.setMargin(backButton, Insets(0.0, 0.0, 2.0, -2.0))
        }
    }

    private fun buildCommandBar(): Region {
        val searchBox = tableSearchBox(
            searchInput,
            "Search posts, titles, people, hosts",
            "Filter posts by title, author, hosts, URL, post ID, index, date or edited",
        )

        val filters = countedFilterPills(
            PostQuickFilter.entries.map { it to it.label },
            PostQuickFilter.ALL,
            count = { filter -> filterCounts.getValue(filter) },
            tooltipFor = { "Show $it posts" },
        ) { currentFilter.set(it) }

        return HBox().apply {
            maxWidth = Double.MAX_VALUE
            styleClass.add("vripper-command-bar")
            children.addAll(
                searchBox,
                filters,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                Label("Hover a preview for up to 4 images").apply {
                    addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                },
            )
        }
    }

    private fun buildContent(): Region {
        buildTable()
        selectionBar = buildSelectionBar()
        val chooserMenu = buildColumnChooser()
        val tableMenuButton = Button(
            "",
            iconGraphic(
                tableMenuIcon()
            ),
        ).apply {
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            styleClass.add("vripper-table-menu")
            tooltip("Show/hide columns")
            setOnAction { chooserMenu.show(this, Side.BOTTOM, -190.0, 0.0) }
        }

        val tablePane = StackPane(tableView, tableMenuButton, selectionBar).apply {
            styleClass.add("vripper-table-pane")
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            StackPane.setAlignment(tableMenuButton, Pos.TOP_RIGHT)
            StackPane.setMargin(tableMenuButton, Insets(6.0, 8.0, 0.0, 0.0))
            StackPane.setAlignment(selectionBar, Pos.BOTTOM_CENTER)
            StackPane.setMargin(selectionBar, Insets(0.0, 0.0, 16.0, 0.0))
        }
        return tablePane
    }

    private fun buildTable() {
        val table = TableView<ThreadSelectionModel>()
        tableView = table
        table.apply {
            isTableMenuButtonVisible = false
            fixedCellSize = ROW_HEIGHT
            addClass(Styles.DENSE, Tweaks.EDGE_TO_EDGE)
            styleClass.add("vripper-table")
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            selectionModel.selectionMode = SelectionMode.MULTIPLE
            placeholder = loadingPlaceholder

            setRowFactory {
                val tableRow = TableRow<ThreadSelectionModel>()

                tableRow.setOnMouseClicked { event ->
                    if (event.button == MouseButton.PRIMARY && event.clickCount == 2 && tableRow.item != null) {
                        downloadPosts(listOf(tableRow.item))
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

                val urlItem = MenuItem("Open link").apply {
                    setOnAction { tableRow.item?.let(::openPostLink) }
                    graphic =
                        FontIcon.of(Feather.EXTERNAL_LINK).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                }
                val downloadItem = MenuItem("Download post").apply {
                    setOnAction { tableRow.item?.let { downloadPosts(listOf(it)) } }
                    graphic = FontIcon.of(Feather.DOWNLOAD).apply { iconSize = AppThemeManager.scaledIconSize(14.0) }
                }
                val contextMenu = ContextMenu().apply {
                    AppThemeManager.stylePopup(this)
                    items.addAll(urlItem, downloadItem)
                }
                tableRow.contextMenuProperty()
                    .bind(tableRow.emptyProperty().map { empty -> if (empty) null else contextMenu })
                tableRow
            }

            addPickerColumns()
            @Suppress("UNCHECKED_CAST")
            columnResizePolicy = PostPickerColumnResizePolicy(
                postColumn = postColumn,
                optionalColumns = optionalColumns,
                minPostWidth = MIN_POST_WIDTH,
            ) as Callback<TableView.ResizeFeatures<*>, Boolean>
        }
        filtered.bindTo(table)

        table.selectionModel.selectedItems.addListener(ListChangeListener { updateSelectionState() })
        table.selectionModel.selectedItemProperty().onChange { updateSelectionState() }

        table.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (event.code == KeyCode.ENTER) {
                val selected = table.selectionModel.selectedItems.toList()
                if (selected.isNotEmpty()) {
                    downloadPosts(selected)
                    event.consume()
                }
            }
        }
    }

    private fun addPickerColumns() {
        postColumn = TableColumn<ThreadSelectionModel, ThreadSelectionModel>("POST").apply {
            isSortable = false
            isReorderable = false
            isResizable = false
            minWidth = MIN_POST_WIDTH
            prefWidth = 480.0
            maxWidth = Double.MAX_VALUE
            cellValueFactory = Callback { ReadOnlyObjectWrapper(it.value) }
            cellFactory = Callback { PostPickerPostCell(coroutineScope, preview) }
            styleClass.add("vripper-picker-post-column")
        }
        tableView.columns.add(postColumn)

        imagesColumn = TableColumn<ThreadSelectionModel, ThreadSelectionModel>("IMAGES").apply {
            isSortable = false
            isReorderable = false
            isResizable = false
            minWidth = IMAGES_WIDTH
            prefWidth = IMAGES_WIDTH
            maxWidth = IMAGES_WIDTH
            cellValueFactory = Callback { ReadOnlyObjectWrapper(it.value) }
            cellFactory = Callback { PostPickerImagesCell() }
            styleClass.add("vripper-picker-images-column")
        }
        tableView.columns.add(imagesColumn)

        addOptionalIntColumn(
            PostPickerColumnIds.POST_INDEX,
            "POST INDEX",
            "Post index",
            100.0,
            ThreadSelectionModel::indexProperty,
        )
        addOptionalStringColumn(
            PostPickerColumnIds.PREFIX,
            "PREFIX",
            "Prefix",
            90.0,
            ThreadSelectionModel::prefixIdProperty,
            mono = true,
        )
        addOptionalStringColumn(
            PostPickerColumnIds.URL,
            "URL",
            "URL",
            280.0,
            ThreadSelectionModel::urlProperty,
            mono = true,
        )
        addOptionalStringColumn(
            PostPickerColumnIds.HOSTS,
            "HOSTS",
            "Hosts",
            180.0,
            ThreadSelectionModel::hostsProperty,
        )
        addOptionalStringColumn(
            PostPickerColumnIds.AUTHOR,
            "AUTHOR",
            "Author",
            130.0,
            ThreadSelectionModel::authorProperty,
        )
        addOptionalStringColumn(
            PostPickerColumnIds.POST_DATE,
            "POST DATE",
            "Post date",
            150.0,
            ThreadSelectionModel::postDateProperty,
        )
        addOptionalStringColumn(
            PostPickerColumnIds.EDITED,
            "EDITED",
            "Edited",
            150.0,
            ThreadSelectionModel::editedProperty,
        )
        addOptionalColumn(
            PostPickerColumnIds.POST_ID,
            "POST ID",
            "Post ID",
            110.0,
            mono = true,
            valueFactory = Callback { cell -> SimpleStringProperty(cell.value.postId.toString()) },
        )

        actionsColumn = TableColumn<ThreadSelectionModel, ThreadSelectionModel>().apply {
            isSortable = false
            isReorderable = false
            isResizable = false
            minWidth = ACTIONS_WIDTH
            prefWidth = ACTIONS_WIDTH
            maxWidth = ACTIONS_WIDTH
            cellValueFactory = Callback { ReadOnlyObjectWrapper(it.value) }
            cellFactory = Callback {
                PostPickerActionsCell(
                    onDownload = { downloadPosts(listOf(it)) },
                    onOpenLink = { openPostLink(it) },
                )
            }
            styleClass.add("vripper-picker-actions-column")
        }
        tableView.columns.add(actionsColumn)
    }

    private fun addOptionalColumn(
        id: String,
        header: String,
        menuLabel: String,
        width: Double,
        mono: Boolean = false,
        valueFactory: Callback<TableColumn.CellDataFeatures<ThreadSelectionModel, String>, ObservableValue<String>>,
    ) {
        val column = tableView.persistedColumn(
            TableId.THREAD_SELECTION,
            id,
            header,
            defaultWidth = width,
            defaultVisible = false,
            valueFactory = valueFactory,
        ) {
            isSortable = false
            isReorderable = false
            minWidth = OPTIONAL_MIN_WIDTH
            cellFactory = Callback { PostPickerTextCell(mono = mono) }
        }
        optionalColumns.add(column)
        chooserColumns.add(menuLabel to column)
    }

    private fun addOptionalStringColumn(
        id: String,
        header: String,
        menuLabel: String,
        width: Double,
        prop: KProperty1<ThreadSelectionModel, ObservableValue<String>>,
        mono: Boolean = false,
    ) {
        addOptionalColumn(
            id,
            header,
            menuLabel,
            width,
            mono,
            Callback { cell ->
                val value = prop.call(cell.value)
                Bindings.createStringBinding({ value.value.orEmpty() }, value)
            },
        )
    }

    private fun addOptionalIntColumn(
        id: String,
        header: String,
        menuLabel: String,
        width: Double,
        prop: KProperty1<ThreadSelectionModel, ObservableValue<Number>>,
    ) {
        addOptionalColumn(
            id,
            header,
            menuLabel,
            width,
            mono = false,
            valueFactory = Callback { cell ->
                val value = prop.call(cell.value)
                Bindings.createStringBinding({ value.value.toString() }, value)
            },
        )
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
        selectionDetailLabel = Label().apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            maxWidth = 300.0
            textOverrun = OverrunStyle.ELLIPSIS
        }
        val labelBox = HBox(4.0, selectionCountLabel, selectionDetailLabel).apply {
            alignment = Pos.CENTER_LEFT
            styleClass.add("vripper-selection-label")
        }
        selectionDownloadButton = Button(
            "Download post",
            iconGraphic(
                rowActionIcon(Feather.DOWNLOAD)
            ),
        ).apply {
            addClass(Styles.ACCENT, Styles.SMALL, "vripper-selection-action")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip = Tooltip("Download this post")
            setOnAction { downloadSelection() }
        }
        selectionOpenButton = Button(
            "Open link",
            iconGraphic(
                rowActionIcon(Feather.EXTERNAL_LINK)
            ),
        ).apply {
            addClass(Styles.SMALL, "vripper-selection-action")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip = Tooltip("Open link for the selected post")
            setOnAction { tableView.selectionModel.selectedItems.firstOrNull()?.let(::openPostLink) }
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

        return HBox().apply {
            maxWidth = Region.USE_PREF_SIZE
            maxHeight = Region.USE_PREF_SIZE
            styleClass.add("vripper-selection-bar")
            children.addAll(labelBox, selectionDownloadButton, selectionOpenButton, clearButton)
            isVisible = false
            isManaged = false
        }
    }

    private fun renderHeader() {
        kickerLabel.text = postPickerKicker(context.forum, context.prefixId, context.threadId)
        titleLabel.text = postPickerTitle(context.title, context.forum, context.threadId)
        val open = context.open
        val showChips = open != null
        statusChips.children.clear()
        if (open != null) {
            populateThreadStatusPills(statusChips, open = open, sticky = context.sticky)
        }
        statusChips.isVisible = showChips
        statusChips.isManaged = showChips
        rebuildCounts()
        val hasLink = context.link.isNotBlank()
        openThreadButton.isVisible = hasLink
        openThreadButton.isManaged = hasLink
    }

    private fun rebuildCounts() {
        countsBox.children.clear()
        val parts = mutableListOf<Node>()
        fun addMetric(value: Int, word: String) {
            if (parts.isNotEmpty()) parts.add(countSeparator())
            parts.add(
                Label(formatCompactThreadCount(value)).apply {
                    addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
                }
            )
            parts.add(
                Label(word).apply {
                    addClass(Typography.META, Styles.TEXT_MUTED)
                }
            )
        }
        context.total?.let { addMetric(it, "posts") }
        context.replyCount?.let { addMetric(it, "replies") }
        context.views?.let { addMetric(it, "views") }
        parts.add(
            Label(
                if (parts.isEmpty()) "Choose posts to add to Downloads"
                else "— choose posts to add to Downloads"
            ).apply {
                addClass(Typography.META, Styles.TEXT_MUTED)
            }
        )
        countsBox.children.addAll(parts)
    }

    private fun countSeparator(): Label = Label("·").apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
    }

    private fun loadPosts() {
        loadJob?.cancel()
        posts.clear()
        tableView.placeholder = loadingPlaceholder
        filterCounts.values.forEach { it.set(0) }
        updateSelectionState()
        loadJob = coroutineScope.launch {
            val result = threadController.grab(context.threadId)
            runLater { applyLoadResult(result) }
        }
    }

    private fun applyLoadResult(result: EndpointResult<List<ThreadSelectionModel>>) {
        result.onSuccess { loaded ->
            val sorted = sortPostsForPicker(loaded)
            posts.setAll(sorted)
            context = context.withPayload(sorted)
            renderHeader()
            tableView.placeholder = noMatchPlaceholder
            applyFilter()
            updateSelectionState()
        }.onFailure { error ->
            posts.clear()
            tableView.placeholder = buildErrorPlaceholder(error)
            applyFilter()
            renderHeader()
            updateSelectionState()
        }
    }

    private fun buildErrorPlaceholder(error: EndpointFailure?): Region {
        val detail = error?.let { GuiErrorReporter.message(it) }?.takeIf { it.isNotBlank() }
        val box = VBox(9.0).apply {
            alignment = Pos.CENTER
            padding = Insets(24.0)
        }
        box.children.add(
            Label("Could not load posts").apply {
                addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
            }
        )
        if (detail != null) {
            box.children.add(
                Label(detail).apply {
                    addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                    isWrapText = true
                    maxWidth = 420.0
                    textAlignment = TextAlignment.CENTER
                }
            )
        }
        box.children.add(
            Button(
                "Retry",
                iconGraphic(
                    rowActionIcon(Feather.REFRESH_CW)
                ),
            ).apply {
                addClass(Styles.SMALL)
                contentDisplay = ContentDisplay.LEFT
                graphicTextGap = 6.0
                tooltip("Retry loading posts")
                setOnAction { loadPosts() }
            }
        )
        return box
    }

    private fun applyFilter() {
        val query = searchInput.get().orEmpty().trim()
        val quick = currentFilter.get() ?: PostQuickFilter.ALL
        filtered.predicate = { post ->
            matchesPostQuery(post, query) && matchesPostQuickFilter(post, quick)
        }
        val counts = countPostsForFilter(posts, query)
        filterCounts.getValue(PostQuickFilter.ALL).set(counts.all)
        filterCounts.getValue(PostQuickFilter.WITH_IMAGES).set(counts.withImages)
        filterCounts.getValue(PostQuickFilter.NO_IMAGES).set(counts.noImages)
        noMatchMessage.set(
            when {
                posts.isEmpty() -> "No posts to select"
                query.isBlank() && quick != PostQuickFilter.ALL -> "No posts match this filter"
                else -> "No posts match your search"
            }
        )
        updateSelectionState()
    }

    private fun updateSelectionState() {
        if (!::tableView.isInitialized || !::selectionBar.isInitialized) return
        val selected = tableView.selectionModel.selectedItems.toList()
        if (selected.isEmpty()) {
            selectionBar.isVisible = false
            selectionBar.isManaged = false
            return
        }
        selectionBar.isVisible = true
        selectionBar.isManaged = true
        if (selected.size == 1) {
            val post = selected.first()
            selectionCountLabel.text = "1 selected"
            selectionDetailLabel.text = "· ${post.title.ifBlank { "Post #${post.index}" }}"
            selectionDownloadButton.text = "Download post"
            selectionDownloadButton.tooltip = Tooltip("Download this post")
            selectionOpenButton.isVisible = true
            selectionOpenButton.isManaged = true
        } else {
            val images = sumPostImages(selected)
            selectionCountLabel.text = "${selected.size} selected"
            selectionDetailLabel.text = "· $images ${if (images == 1) "image" else "images"}"
            selectionDownloadButton.text = "Download selected"
            selectionDownloadButton.tooltip = Tooltip("Download selected posts")
            selectionOpenButton.isVisible = false
            selectionOpenButton.isManaged = false
        }
    }

    private fun downloadSelection() {
        downloadPosts(tableView.selectionModel.selectedItems.toList())
    }

    private fun downloadPosts(targets: List<ThreadSelectionModel>) {
        if (targets.isEmpty() || queueInFlight) return
        val images = sumPostImages(targets)
        queueInFlight = true
        coroutineScope.launch {
            val result = threadController.download(targets)
            runLater {
                queueInFlight = false
                if (result.isSuccess) {
                    val remaining = tableView.selectionModel.selectedItems.filterNot { it in targets }
                    tableView.selectionModel.clearSelection()
                    remaining.forEach { tableView.selectionModel.select(it) }
                    GuiEventBus.tryPublishEvent(GuiEventBus.StatusMessage(queuedStatusMessage(targets.size, images)))
                }
            }
        }
    }

    private fun openPostLink(post: ThreadSelectionModel) {
        post.url.takeIf { it.isNotBlank() }?.let(::openLink)
    }

    private companion object {
        const val ROW_HEIGHT = 64.0
        const val IMAGES_WIDTH = 190.0
        const val ACTIONS_WIDTH = 76.0
        const val MIN_POST_WIDTH = 240.0
        const val OPTIONAL_MIN_WIDTH = 70.0
    }
}

/**
 * Hosts the picker over a host view's page without discarding its list state.
 * The page stays alive underneath and is restored when the user goes back.
 */
internal class ThreadPostPickerHost(
    val page: Region,
    private val ownerStage: () -> Stage,
    private val threadController: ThreadController,
) {
    val root = StackPane(page)

    private var picker: ThreadPostPicker? = null
    val isOpen: Boolean get() = picker != null

    init {
        root.maxWidth = Double.MAX_VALUE
        root.maxHeight = Double.MAX_VALUE
        page.maxWidth = Double.MAX_VALUE
        page.maxHeight = Double.MAX_VALUE
    }

    fun open(context: ThreadPostPickerContext, backLabel: String) {
        close()
        val pane = ThreadPostPicker(
            initialContext = context,
            backLabel = backLabel,
            ownerStage = ownerStage(),
            threadController = threadController,
            onBack = ::close,
        )
        picker = pane
        root.children.add(pane)
        page.isVisible = false
        page.isManaged = false
    }

    fun close() {
        val current = picker ?: return
        picker = null
        current.dispose()
        root.children.remove(current)
        page.isVisible = true
        page.isManaged = true
    }
}

/**
 * Constrained resize policy for the picker table: Images and actions stay at
 * their fixed widths, the Post column fills the remaining width, and visible
 * optional columns can be dragged within the remaining space.
 */
internal class PostPickerColumnResizePolicy(
    private val postColumn: TableColumn<ThreadSelectionModel, *>,
    private val optionalColumns: List<TableColumn<ThreadSelectionModel, *>>,
    private val minPostWidth: Double,
) : ConstrainedColumnResizeBase(), Callback<TableView.ResizeFeatures<ThreadSelectionModel>, Boolean> {

    override fun call(features: TableView.ResizeFeatures<ThreadSelectionModel>): Boolean {
        val table = features.table
        val contentWidth = features.contentWidth
        if (!contentWidth.isFinite() || contentWidth <= 0.0) return false
        val visible = table.visibleLeafColumns
        val dragged = features.column
        if (dragged != null) {
            if (dragged !in optionalColumns) return false
            val delta = features.delta ?: 0.0
            val requested = dragged.width + delta
            val othersWidth = visible.filter { it !== postColumn && it !== dragged }.sumOf { it.width }
            val availableMax = (contentWidth - othersWidth - minPostWidth).coerceAtLeast(dragged.minWidth)
            val clamped = requested.coerceIn(dragged.minWidth, minOf(dragged.maxWidth, availableMax))
            features.setColumnWidth(dragged, clamped)
        }
        applyWidths(features, visible, contentWidth)
        return dragged != null && dragged in optionalColumns
    }

    private fun applyWidths(
        features: TableView.ResizeFeatures<ThreadSelectionModel>,
        visible: List<TableColumn<ThreadSelectionModel, *>>,
        contentWidth: Double,
    ) {
        val others = visible.filter { it !== postColumn }
        var remaining = contentWidth - others.sumOf { it.width }
        if (remaining < minPostWidth) {
            var deficit = minPostWidth - remaining
            for (column in optionalColumns.asReversed()) {
                if (column !in visible) continue
                if (deficit <= 0.0) break
                val reducible = (column.width - column.minWidth).coerceAtLeast(0.0)
                val shrink = minOf(deficit, reducible)
                if (shrink > 0.0) {
                    features.setColumnWidth(column, column.width - shrink)
                    deficit -= shrink
                }
            }
            remaining = contentWidth - visible.filter { it !== postColumn }.sumOf { it.width }
        }
        features.setColumnWidth(postColumn, remaining.coerceAtLeast(postColumn.minWidth))
    }
}
