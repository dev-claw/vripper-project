package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.collections.FXCollections
import javafx.collections.ObservableList
import javafx.event.EventHandler
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.control.cell.TextFieldTableCell
import javafx.scene.input.MouseButton
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import javafx.util.Callback
import kotlinx.coroutines.*
import me.vripper.endpoint.EndpointResult
import me.vripper.entities.Status
import me.vripper.gui.components.cells.PreviewTableCell
import me.vripper.gui.components.cells.ProgressTableCell
import me.vripper.gui.components.cells.StatusTableCell
import me.vripper.gui.components.fragments.PostWorkspaceFragment
import me.vripper.gui.controller.ImageController
import me.vripper.gui.fx.*
import me.vripper.gui.model.ImageModel
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.gui.utils.Preview
import me.vripper.gui.utils.TableId
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.openLink
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

class ImagesTableView : View("Photos") {

    override val root = vbox(alignment = Pos.CENTER_RIGHT) {}
    private val tableView: TableView<ImageModel>
    private val imageController: ImageController by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val items: ObservableList<ImageModel> = FXCollections.observableArrayList()
    val jobs = mutableListOf<Job>()
    @Volatile
    private var selectionToken = 0L
    private var loadJob: Job? = null
    private val preview: Preview = Preview(currentStage!!)

    init {
        with(root) {
            tableView = tableview(items) {
                isTableMenuButtonVisible = true
                addClass(Styles.DENSE, Tweaks.EDGE_TO_EDGE)
                setRowFactory {
                    val tableRow = TableRow<ImageModel>()
                    tableRow.setOnMouseClicked { event ->
                        if (event.clickCount == 2) tableRow.item?.let { openViewer(it) }
                    }
                    val urlItem = MenuItem("Open link").apply {
                        setOnAction {
                            openLink(tableRow.item.url)
                        }
                        graphic = FontIcon.of(Feather.LINK)
                    }
                    val viewerItem = MenuItem("Open in viewer").apply {
                        setOnAction {
                            tableRow.item?.let { openViewer(it) }
                        }
                        graphic = FontIcon.of(Feather.EYE)
                    }
                    val contextMenu = ContextMenu()
                    contextMenu.items.addAll(urlItem, viewerItem)
                    tableRow.contextMenuProperty().bind(
                        tableRow.emptyProperty()
                            .map { empty -> if (empty) null else contextMenu })
                    tableRow
                }
                persistedColumn(TableId.IMAGES, "preview", "Preview", ImageModel::thumbUrlProperty, 100.0) {
                    cellFactory = Callback {
                        val cell = PreviewTableCell<ImageModel, String>()
                        cell.onMouseExited = EventHandler {
                            preview.cleanup()
                        }
                        cell.onMouseMoved = EventHandler {
                            preview.previewPopup.apply {
                                x = it.screenX + 20
                                y = it.screenY + 10
                            }
                        }
                        cell.onMouseEntered = EventHandler { mouseEvent ->
                            preview.cleanup()
                            if (cell.tableRow.item != null && cell.tableRow.item.thumbUrl.isNotEmpty()) {
                                preview.display(
                                    cell.tableRow.item.postEntityId.toString(),
                                    listOf(cell.tableRow.item.thumbUrl)
                                )
                                preview.previewPopup.apply {
                                    x = mouseEvent.screenX + 20
                                    y = mouseEvent.screenY + 10
                                }
                            }
                        }
                        cell
                    }
                }
                persistedColumn(TableId.IMAGES, "index", "Index", ImageModel::indexProperty, 100.0) {
                    sortOrder.add(this)
                    cellFactory = Callback {
                        TextFieldTableCell<ImageModel?, Number?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(TableId.IMAGES, "link", "Link", ImageModel::urlProperty, 200.0) {
                    cellFactory = Callback {
                        TextFieldTableCell<ImageModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(TableId.IMAGES, "progress", "Progress", ImageModel::progressProperty, 100.0) {
                    cellFactory = Callback {
                        val cell = ProgressTableCell<ImageModel>()
                        cell.alignment = Pos.CENTER
                        cell.setOnMouseClick {
                            when (it.clickCount) {
                                1 -> {
                                    this@tableview.requestFocus()
                                    this@tableview.focusModel.focus(cell.tableRow.index)
                                    if (it.button.equals(MouseButton.PRIMARY)) {
                                        this@tableview.selectionModel.clearSelection()
                                        this@tableview.selectionModel.select(cell.tableRow.index)
                                    }
                                }
                            }
                        }
                        cell as TableCell<ImageModel, Number>
                    }
                }
                persistedColumn(TableId.IMAGES, "filename", "Filename", ImageModel::filenameProperty, 150.0) {
                    cellFactory = Callback {
                        TextFieldTableCell<ImageModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(TableId.IMAGES, "status", "Status", ImageModel::statusProperty, 126.0) {
                    cellFactory = Callback {
                        StatusTableCell()
                    }
                }
                persistedColumn(TableId.IMAGES, "size", "Size", ImageModel::sizeProperty, 75.0) {
                    cellFactory = Callback {
                        TextFieldTableCell<ImageModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
                persistedColumn(TableId.IMAGES, "downloaded", "Downloaded", ImageModel::downloadedProperty, 125.0) {
                    cellFactory = Callback {
                        TextFieldTableCell<ImageModel?, String?>().apply { alignment = Pos.CENTER_LEFT }
                    }
                }
            }
        }
        tableView.prefWidthProperty().bind(root.widthProperty())
        tableView.prefHeightProperty().bind(root.heightProperty())
        modalStage?.width = 550.0
    }

    private fun openViewer(item: ImageModel) {
        preview.cleanup()
        coroutineScope.launch {
            val result = imageController.getImageSources(item)
            if (result is EndpointResult.Failure) {
                runLater {
                    alert(
                        Alert.AlertType.ERROR,
                        "Unable to open photo",
                        GuiErrorReporter.message(result.error),
                    )
                }
                return@launch
            }
            val imageSources = (result as EndpointResult.Success).value
            if (imageSources.none { it.key.id == item.id }) {
                return@launch
            }
            val postEntityId = item.postEntityId
            val initialIndex = item.index - 1
            runLater {
                PostWorkspaceFragment.openForPost(postEntityId, initialIndex) {
                    find<PostWorkspaceFragment>(
                        mapOf(
                            PostWorkspaceFragment::sources to imageSources.map { it.value },
                            PostWorkspaceFragment::initialIndex to initialIndex,
                        )
                    )
                }
            }
        }
    }

    private fun photosPlaceholder(text: String = "No content in table", retry: (() -> Unit)? = null): Region =
        VBox(8.0).apply {
            alignment = Pos.CENTER
            val label = Label(text).apply {
                styleClass.addAll(Typography.SECONDARY, Styles.TEXT_MUTED)
                isWrapText = true
            }
            children.add(label)
            if (retry != null) {
                children.add(Button("Retry").apply { action { retry() } })
            }
        }

    fun setPostId(id: Long?) {
        val token = ++selectionToken
        jobs.forEach { it.cancel() }
        jobs.clear()
        loadJob?.cancel()
        loadJob = null
        runLater {
            if (token == selectionToken) items.clear()
        }
        if (id == null) {
            return
        }
        loadJob = coroutineScope.launch {
            val result = imageController.findImages(id)
            runLater {
                if (token != selectionToken) return@runLater
                when (result) {
                    is EndpointResult.Success -> {
                        items.addAll(result.value)
                        tableView.sort()
                        tableView.placeholder = photosPlaceholder()
                    }

                    is EndpointResult.Failure -> {
                        items.clear()
                        tableView.placeholder = photosPlaceholder(
                            "Unable to load photos: ${GuiErrorReporter.message(result.error)}",
                        ) { setPostId(id) }
                    }
                }
            }
        }

        coroutineScope.launch {
            imageController.onUpdateImages(id).collect { image ->
                runLater {
                    if (token != selectionToken) return@runLater
                    val imageModel = items.find { it.id == image.id } ?: return@runLater

                    imageModel.size = image.size
                    imageModel.status = image.status.name
                    imageModel.filename = image.filename
                    imageModel.downloaded = image.downloaded
                    imageModel.progress = imageController.progress(
                        image.size, image.downloaded
                    )
                }
            }
        }.also { jobs.add(it) }

        coroutineScope.launch {
            imageController.onStopped().collect {
                runLater {
                    if (token != selectionToken) return@runLater
                    items.forEach { imageModel ->
                        if (imageModel.status != Status.FINISHED.name) {
                            imageModel.status = Status.STOPPED.name
                        }
                    }
                }
            }
        }.also { jobs.add(it) }
    }
}
