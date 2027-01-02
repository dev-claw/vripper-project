package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.beans.binding.Bindings
import javafx.beans.property.ReadOnlyObjectWrapper
import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.geometry.Side
import javafx.scene.control.*
import javafx.scene.control.cell.TextFieldTableCell
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.scene.layout.StackPane
import javafx.util.Callback
import kotlinx.coroutines.*
import me.vripper.gui.components.PostsPlaceholder
import me.vripper.gui.components.cells.*
import me.vripper.gui.components.fragments.AddLinksFragment
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.components.tableMenuIcon
import me.vripper.gui.controller.PostsTabController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.*
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.*
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class PostsTableView : View("Posts") {

    override val root = StackPane()

    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val postsController: PostsTabController by inject()
    private val widgetsController: WidgetsController by inject()
    private val mainView: MainView by inject()

    val tableView: TableView<PostModel>
    private val preview: Preview = Preview(currentStage!!)

    private var syncingSelection = false

    init {
        with(root) {
            tableView = tableview(postsController.items) {
                isTableMenuButtonVisible = false
                primaryStage.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
                    if (event.code == KeyCode.DELETE) {
                        if (isCurrentTab() && selectionModel.selectedItems.isNotEmpty() && this.isFocused) {
                            postsController.deleteSelected()
                            // Match the list/grid handlers: stop the stage-level
                            // event from reaching other global key handlers.
                            event.consume()
                        }
                    }
                }
                addClass(Tweaks.EDGE_TO_EDGE)
                styleClass.add("vripper-table")
                selectionModel.selectionMode = SelectionMode.MULTIPLE
                setRowFactory {
                    val tableRow = TableRow<PostModel>()
                    tableRow.setOnMouseClicked { event ->
                        if (event.clickCount == 2) tableRow.item?.let { postsController.openPostWindow(it) }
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
                    tableRow.contextMenu = postsController.buildContextMenu { tableRow.item }
                    tableRow
                }
                contextMenu = ContextMenu()
                contextMenu.items.addAll(MenuItem("Add links").apply {
                    graphic = FontIcon.of(Feather.PLUS)
                    action {
                        find<AddLinksFragment>().apply {
                            input.clear()
                        }.openModal()
                    }
                })

                persistedColumn(
                    TableId.POSTS,
                    "title",
                    "TITLE",
                    defaultWidth = 360.0,
                    valueFactory = Callback { ReadOnlyObjectWrapper(it.value) },
                ) {
                    comparator = Comparator { a, b ->
                        displayTitle(a).compareTo(displayTitle(b), ignoreCase = true)
                    }
                    cellFactory = Callback {
                        PostsTitleTableCell(
                            scope = coroutineScope,
                            preview = preview,
                            loadPreviews = postsController::findPreviews,
                            isCondensed = { widgetsController.currentSettings.postsCondensedRows },
                            isPreviewPopupEnabled = { widgetsController.currentSettings.postsPreviewPopup },
                        )
                    }
                }
                persistedColumn(TableId.POSTS, "status", "STATUS", PostModel::statusProperty, 135.0) {
                    cellFactory = Callback { PostsStatusPillCell() }
                }
                persistedColumn(
                    TableId.POSTS,
                    "progress",
                    "PROGRESS",
                    defaultWidth = 210.0,
                    valueFactory = Callback { cell ->
                        Bindings.createObjectBinding(
                            {
                                PostProgressSnapshot(
                                    progress = cell.value.progress,
                                    status = parseStatus(cell.value.status),
                                    done = cell.value.done,
                                    total = cell.value.total,
                                )
                            },
                            cell.value.progressProperty,
                            cell.value.statusProperty,
                            cell.value.doneProperty,
                            cell.value.totalProperty,
                        )
                    },
                ) {
                    cellFactory = Callback { PostsProgressTableCell() }
                }
                persistedColumn(TableId.POSTS, "addedOn", "ADDED", PostModel::addedOnProperty, 150.0) {
                    sortType = TableColumn.SortType.DESCENDING
                    sortOrder.add(this)
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }

                // Secondary columns stay available from the table menu without
                // competing with the main scan path on a fresh layout.
                persistedColumn(
                    TableId.POSTS, "order", "#", PostModel::orderProperty, 80.0, defaultVisible = false
                ) {
                    cellFactory = Callback {
                        object : TableCell<PostModel, Number>() {
                            override fun updateItem(item: Number?, empty: Boolean) {
                                super.updateItem(item, empty)
                                text = when {
                                    empty -> null
                                    item == null -> null
                                    item.toLong() == -1L -> "*"
                                    else -> item.toString()
                                }
                                alignment = Pos.CENTER_LEFT
                            }
                        }
                    }
                    comparator = Comparator { a, b ->
                        when {
                            a == null && b == null -> 0
                            a == null -> 1
                            b == null -> -1
                            a.toLong() == -1L && b.toLong() == -1L -> 0
                            a.toLong() == -1L -> if (sortType == TableColumn.SortType.ASCENDING) 1 else -1
                            b.toLong() == -1L -> if (sortType == TableColumn.SortType.ASCENDING) -1 else 1
                            else -> a.toLong().compareTo(b.toLong())
                        }
                    }
                }
                persistedColumn(
                    TableId.POSTS, "preview", "PREVIEW", PostModel::previewListProperty, 100.0, defaultVisible = false
                ) {
                    cellFactory = Callback {
                        val cell = PreviewTableCell<PostModel, ObservableList<String>>()
                        cell.showPostPreviewOnHover(
                            preview = preview,
                            scope = coroutineScope,
                            enabledProvider = { widgetsController.currentSettings.postsPreviewPopup },
                            loadPreviews = postsController::findPreviews,
                            postProvider = { cell.tableRow?.item },
                            onPreviewsLoaded = { id, urls ->
                                val item = cell.tableRow?.item
                                if (item?.id == id) {
                                    item.previewList.setAll(urls)
                                }
                            },
                        )
                        cell
                    }
                }
                persistedColumn(
                    TableId.POSTS, "prefix", "PREFIX", PostModel::prefixIdProperty, 120.0, defaultVisible = false
                )
                persistedColumn(
                    TableId.POSTS,
                    "automation",
                    "AUTOMATION",
                    PostModel::actionStateProperty,
                    140.0,
                    defaultVisible = false
                ) {
                    cellFactory = Callback { AutomationStateBadgeCell() }
                }
                persistedColumn(
                    TableId.POSTS, "path", "PATH", PostModel::pathProperty, 250.0, defaultVisible = false
                ) {
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(
                    TableId.POSTS, "total", "TOTAL", PostModel::progressCountProperty, 150.0, defaultVisible = false
                ) {
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(
                    TableId.POSTS, "hosts", "HOSTS", PostModel::hostsProperty, 100.0, defaultVisible = false
                ) {
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }

            }
        }
        root.styleClass.add("vripper-table-pane")
        root.maxWidth = Double.MAX_VALUE
        root.maxHeight = Double.MAX_VALUE
        val columnChooser = buildColumnChooser()
        val tableMenuButton = Button(
            "",
            iconGraphic(
                tableMenuIcon()
            ),
        ).apply {
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            styleClass.add("vripper-table-menu")
            tooltip("Show/hide columns")
            setOnAction { columnChooser.show(this, Side.BOTTOM, -190.0, 0.0) }
        }
        root.children.add(tableMenuButton)
        StackPane.setAlignment(tableMenuButton, Pos.TOP_RIGHT)
        StackPane.setMargin(tableMenuButton, Insets(6.0, 8.0, 0.0, 0.0))

        postsController.bindSortRequest { tableView.sort() }
        postsController.requestSort()
        tableView.prefHeightProperty().bind(root.heightProperty())
        tableView.placeholder = PostsPlaceholder(
            postsController.placeholderStateProperty,
            postsController.emptyMessage,
        )
        tableView.selectionModel.selectedItems.addListener(ListChangeListener { publishSelection() })
        tableView.selectionModel.selectedItemProperty().onChange { publishSelection() }
        publishSelection()
        applyRowDensity()
        widgetsController.currentSettings.postsCondensedRowsProperty.onChange { applyRowDensity() }
    }

    private fun buildColumnChooser(): ContextMenu {
        val menu = ContextMenu()
        AppThemeManager.stylePopup(menu)
        tableView.columns.filter { it.text.isNotBlank() }.forEach { column ->
            val item = CheckMenuItem(column.text)
            item.selectedProperty().bindBidirectional(column.visibleProperty())
            menu.items.add(item)
        }
        return menu
    }

    private fun applyRowDensity() {
        val condensed = widgetsController.currentSettings.postsCondensedRows
        tableView.fixedCellSize = if (condensed) CONDENSED_ROW_HEIGHT else NORMAL_ROW_HEIGHT
        if (condensed) {
            if (!tableView.styleClass.contains(Styles.DENSE)) tableView.styleClass.add(Styles.DENSE)
        } else {
            tableView.styleClass.remove(Styles.DENSE)
        }
        tableView.refresh()
    }

    fun syncSelectionFromController(requestFocus: Boolean = true) {
        syncingSelection = true
        try {
            val ids = postsController.selectedPostIds()
            val model = postsController.items
            tableView.selectionModel.clearSelection()
            var activeIndex = -1
            val visibleSelection = mutableListOf<PostModel>()
            model.forEachIndexed { index, post ->
                if (post.id in ids) {
                    tableView.selectionModel.select(index)
                    visibleSelection.add(post)
                }
                if (post.id == postsController.activePost?.id) {
                    activeIndex = index
                }
            }
            if (activeIndex < 0 && ids.isNotEmpty()) {
                activeIndex = model.indexOfFirst { it.id in ids }
            }
            if (activeIndex >= 0) {
                tableView.selectionModel.focus(activeIndex)
            }
            if (visibleSelection.size != ids.size) {
                postsController.setSelection(
                    visibleSelection,
                    postsController.activePost?.takeIf { it.id in ids } ?: visibleSelection.lastOrNull()
                )
            }
            if (requestFocus) tableView.requestFocus()
        } finally {
            syncingSelection = false
        }
    }

    fun clearSelection() {
        syncingSelection = true
        try {
            tableView.selectionModel.clearSelection()
            postsController.setSelection(emptyList(), null)
        } finally {
            syncingSelection = false
        }
    }

    /** Hides/cancels the open preview when popups are turned off. */
    fun setPreviewPopupEnabled(enabled: Boolean) {
        if (!enabled) preview.cleanup()
    }

    private fun publishSelection() {
        if (syncingSelection || !root.isVisible) return
        val selected = tableView.selectionModel.selectedItems.toList()
        val active = tableView.selectionModel.selectedItem ?: selected.lastOrNull()
        postsController.setSelection(selected, active)
    }

    private fun displayTitle(post: PostModel?): String =
        post?.title?.ifBlank { post.folderName.ifBlank { "Post ${post.vgPostId}" } }.orEmpty()

    private fun isCurrentTab(): Boolean = mainView.isActive("download-tab")

    private companion object {
        const val NORMAL_ROW_HEIGHT = 70.0
        const val CONDENSED_ROW_HEIGHT = 44.0
    }
}
