package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.control.cell.TextFieldTableCell
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.input.MouseButton
import javafx.scene.input.MouseEvent
import javafx.util.Callback
import kotlinx.coroutines.*
import me.vripper.gui.components.PostsPlaceholder
import me.vripper.gui.components.cells.PreviewTableCell
import me.vripper.gui.components.cells.ProgressTableCell
import me.vripper.gui.components.cells.StatusTableCell
import me.vripper.gui.components.fragments.AddLinksFragment
import me.vripper.gui.controller.PostsTabController
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.Preview
import me.vripper.gui.utils.TableId
import me.vripper.gui.utils.displayActionState
import me.vripper.gui.utils.showPostPreviewOnHover
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import me.vripper.gui.fx.*

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class PostsTableView : View("Posts") {

    override val root = vbox {}

    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val postsController: PostsTabController by inject()
    private val mainView: MainView by inject()

    val tableView: TableView<PostModel>
    private val preview: Preview = Preview(currentStage!!)

    private var syncingSelection = false

    init {
        with(root) {
            tableView = tableview(postsController.items) {
                isTableMenuButtonVisible = true
                primaryStage.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
                    if (event.code == KeyCode.DELETE) {
                        if (isCurrentTab() && selectionModel.selectedItems.isNotEmpty() && this.isFocused) {
                            postsController.deleteSelected()
                        }
                    }
                }
                addClass(Styles.DENSE, Tweaks.EDGE_TO_EDGE)
                selectionModel.selectionMode = SelectionMode.MULTIPLE
                setRowFactory {
                    val tableRow = TableRow<PostModel>()
                    tableRow.setOnMouseClicked { event ->
                        if (event.clickCount == 2) tableRow.item?.let { postsController.openOverview(it) }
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
                        }.openModal()?.apply {
                            minWidth = 100.0
                            minHeight = 100.0
                        }
                    }
                })
                persistedColumn(TableId.POSTS, "order", "#", PostModel::orderProperty, 100.0) {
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
                persistedColumn(TableId.POSTS, "preview", "Preview", PostModel::previewListProperty, 100.0) {
                    cellFactory = Callback {
                        val cell = PreviewTableCell<PostModel, ObservableList<String>>()
                        cell.showPostPreviewOnHover(
                            preview = preview,
                            scope = coroutineScope,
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
                persistedColumn(TableId.POSTS, "title", "Title", PostModel::titleProperty, 250.0) {
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(TableId.POSTS, "prefix", "Prefix", PostModel::prefixIdProperty, 120.0)
                persistedColumn(TableId.POSTS, "progress", "Progress", PostModel::progressProperty, 100.0) {
                    cellFactory = Callback {
                        val cell = ProgressTableCell<PostModel>()
                        cell.alignment = Pos.CENTER
                        cell.setOnMouseClick {
                            when (it.button) {
                                MouseButton.SECONDARY -> {
                                    this@tableview.requestFocus()
                                    this@tableview.focusModel.focus(cell.tableRow.index)
                                    if (!this@tableview.selectionModel.isSelected(cell.tableRow.index)) {
                                        this@tableview.selectionModel.clearSelection()
                                        this@tableview.selectionModel.select(cell.tableRow.index)
                                    }
                                }

                                MouseButton.PRIMARY -> {
                                    if (it.clickCount == 1) {
                                        this@tableview.requestFocus()
                                        this@tableview.focusModel.focus(cell.tableRow.index)
                                        if (it.isControlDown) {
                                            if (this@tableview.selectionModel.isSelected(cell.tableRow.index)) {
                                                this@tableview.selectionModel.clearSelection(cell.tableRow.index)
                                            } else {
                                                this@tableview.selectionModel.select(cell.tableRow.index)
                                            }
                                        } else {
                                            this@tableview.selectionModel.clearSelection()
                                            this@tableview.selectionModel.select(cell.tableRow.index)
                                        }
                                    }
                                }

                                else -> {}
                            }
                        }
                        cell as TableCell<PostModel, Number>
                    }
                }
                persistedColumn(TableId.POSTS, "status", "Status", PostModel::statusProperty, 100.0) {
                    cellFactory = Callback {
                        StatusTableCell<PostModel>()
                    }
                }
                persistedColumn(TableId.POSTS, "automation", "Automation", PostModel::actionStateProperty, 140.0) {
                    cellFactory = Callback {
                        object : TableCell<PostModel, String>() {
                            override fun updateItem(item: String?, empty: Boolean) {
                                super.updateItem(item, empty)
                                text = if (empty) null else item?.displayActionState()
                                styleClass.removeAll(
                                    Styles.ACCENT,
                                    Styles.SUCCESS,
                                    Styles.DANGER,
                                    Styles.WARNING,
                                    Styles.TEXT_MUTED,
                                )
                                val style = when (item?.uppercase()) {
                                    "AWAITING_REVIEW" -> Styles.WARNING
                                    "READY", "RUNNING" -> Styles.ACCENT
                                    "DONE" -> Styles.SUCCESS
                                    "FAILED" -> Styles.DANGER
                                    else -> Styles.TEXT_MUTED
                                }
                                styleClass.add(style)
                            }
                        }
                    }
                }
                persistedColumn(TableId.POSTS, "path", "Path", PostModel::pathProperty, 250.0) {
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(TableId.POSTS, "total", "Total", PostModel::progressCountProperty, 150.0) {
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(TableId.POSTS, "hosts", "Hosts", PostModel::hostsProperty, 100.0) {
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(TableId.POSTS, "addedOn", "Added On", PostModel::addedOnProperty, 125.0) {
                    sortType = TableColumn.SortType.DESCENDING
                    sortOrder.add(this)
                    cellFactory = Callback {
                        TextFieldTableCell<PostModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
            }
        }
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

    private fun publishSelection() {
        if (syncingSelection || !root.isVisible) return
        val selected = tableView.selectionModel.selectedItems.toList()
        val active = tableView.selectionModel.selectedItem ?: selected.lastOrNull()
        postsController.setSelection(selected, active)
    }

    private fun isCurrentTab(): Boolean = mainView.root.selectionModel.selectedItem.id == "download-tab"
}
