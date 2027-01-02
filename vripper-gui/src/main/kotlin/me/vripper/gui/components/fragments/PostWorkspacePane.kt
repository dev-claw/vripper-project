package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.animation.PauseTransition
import javafx.application.Platform
import javafx.beans.InvalidationListener
import javafx.beans.binding.Bindings
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleStringProperty
import javafx.beans.value.ObservableValue
import javafx.collections.FXCollections
import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.geometry.Insets
import javafx.geometry.Orientation
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.control.cell.TextFieldTableCell
import javafx.scene.effect.ColorAdjust
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.input.MouseEvent
import javafx.scene.layout.*
import javafx.scene.text.TextAlignment
import javafx.stage.Stage
import javafx.util.Callback
import javafx.util.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import me.vripper.entities.Status
import me.vripper.gui.components.*
import me.vripper.gui.components.cells.ProgressTableCell
import me.vripper.gui.components.cells.StatusTableCell
import me.vripper.gui.controller.PostController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.*
import me.vripper.gui.model.ImageModel
import me.vripper.gui.utils.*
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The Photos mode workspace: a filterable/sortable virtualized thumbnail grid
 * or table beside a tabbed post details inspector. Owns the live post state, the
 * thumbnail cache and the per-workspace layout/column settings.
 *
 * The owning window supplies the single command bar; this pane contributes its
 * browse controls (Grid/Table, search, Details) through [commandControls] and
 * its filter row directly below.
 */
internal class PostWorkspacePane(
    private val sources: List<ImageSource>,
    private val scope: CoroutineScope,
    private val widgetsController: WidgetsController,
    private val workspaceState: PostWorkspaceState?,
    private val postController: PostController,
    private val stage: Stage,
    private val onActivate: (sourceIndex: Int) -> Unit,
    private val onLayoutChanged: () -> Unit,
    private val onThumbSizeChanged: (Double) -> Unit,
    private val onTitleChanged: (String) -> Unit = {},
    private val onSummaryChanged: (String) -> Unit = {},
) {

    val root = BorderPane()

    /** Highlighted source index, mirrored from the grid/table selection. */
    var browseIndex = 0

    var thumbSize = THUMB_SIZE
        private set

    var layout = "GRID"
        private set

    /** Browse-mode controls inserted into the window's command bar. */
    lateinit var commandControls: Region
        private set

    private enum class ImageFilter(val label: String) {
        ALL("All"),
        DOWNLOADED("Downloaded"),
        ACTIVE("Active"),
        PENDING("Pending"),
        PAUSED("Paused"),
        ERROR("Error"),
    }

    private enum class SortMode(val label: String) {
        INDEX("Index"),
        FILENAME("Filename"),
        STATUS("Status"),
        SIZE("Size"),
    }

    private val allImages: ObservableList<ImageModel>
    private val visibleImages = FXCollections.observableArrayList<ImageModel>()
    private val visibleIndexById = HashMap<Long, Int>()
    private val searchText = SimpleStringProperty("")
    private var statusFilter = ImageFilter.ALL
    private var sortMode = SortMode.INDEX
    private val filterCounts = ImageFilter.entries.associateWith { SimpleIntegerProperty(0) }

    private val listPane = StackPane()
    private val emptyLabel = Label().apply {
        addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
        isVisible = false
        isWrapText = true
        alignment = Pos.CENTER
        maxWidth = 320.0
        textAlignment = TextAlignment.CENTER
    }
    private val selectedName = SimpleStringProperty("No image selected")
    private val selectedMeta = SimpleStringProperty("")
    private var openImageButton: Button? = null
    private var scroll: ScrollPane? = null
    private var grid: VirtualGridView? = null
    private var table: TableView<ImageModel>? = null
    private var details: PostDetailsPane? = null
    private var split: SplitPane? = null
    private var gridToggle: ToggleButton? = null
    private var tableToggle: ToggleButton? = null
    private var detailsToggle: ToggleButton? = null
    private var searchField: TextField? = null
    private var tileSizeControl: Region? = null
    private var tileSizeSlider: Slider? = null
    private var tileSizeLabel: Label? = null
    private var updatingTileSlider = false
    private val thumbImages = HashMap<Long, Image>()
    private val thumbsRequested = HashSet<Long>()
    private val gridCells = mutableSetOf<Region>()
    private val preview = Preview(stage)
    private val fontSizeListener = InvalidationListener { applyThumbSize() }
    private val modelStatusListener = InvalidationListener { onModelStatusChanged() }
    private val observedStatusModels = LinkedHashSet<ImageModel>()
    private var refreshQueued = false
    private var visibleRefreshNeeded = false
    private var disposed = false
    private var applyingDividerPosition = false
    private var dividerDragging = false
    private var dividerWidthListenerInstalled = false
    private val dividerPositionListener = InvalidationListener {
        val pane = split
        val position = pane?.dividers?.firstOrNull()?.position
        val settings = widgetsController.currentSettings.workspaceSettingsModel
        if (!applyingDividerPosition && dividerDragging && pane != null &&
            pane.items.size > 1 && settings.detailsPanelVisible &&
            position != null && position > 0.0 && position < 1.0
        ) {
            settings.detailsPanelDividerPosition = position
        }
    }

    // Debounce so dragging the tile slider does not persist on every pixel.
    private val thumbSizeDebounce = PauseTransition(Duration.millis(300.0)).apply {
        setOnFinished { persistThumbSize() }
    }

    init {
        val settings = widgetsController.currentSettings.workspaceSettingsModel
        thumbSize = settings.postWindowGridTileSize.coerceIn(MIN_THUMB_SIZE, MAX_THUMB_SIZE)
        layout = if (settings.browseLayout == "TABLE") "TABLE" else "GRID"
        allImages = workspaceState?.images ?: FXCollections.observableArrayList()
        commandControls = buildCommandControls()

        val tile = VirtualGridView { visibleImages.size }.apply {
            cellWidth = thumbSize + THUMB_CELL_PADDING * 2.0
            cellHeight = cellWidth + captionHeightFor(widgetsController.currentSettings.fontSize)
            hgap = 8.0
            vgap = 8.0
            cellStyle = THUMB_CELL_STYLE
            selectedCellStyle = THUMB_CELL_SELECTED_STYLE
            cellFactory = { buildGridCell() }
            cellBinder = { cell, index -> bindGridCell(cell, index) }
            onSelect = { index -> selectPhotosIndex(index) }
            onActivate = { index -> activatePhotosIndex(index) }
        }
        val scrollPane = ScrollPane(tile).apply {
            isFitToWidth = true
            isFitToHeight = false
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            padding = Insets(10.0, 12.0, 0.0, 12.0)
            style = "-fx-background-color: transparent;"
        }
        tile.attach(scrollPane)
        grid = tile
        scroll = scrollPane
        widgetsController.currentSettings.fontSizeProperty.addListener(fontSizeListener)

        table = buildTable(visibleImages)
        details = PostDetailsPane(postController, scope, onClose = { closeDetailsPanel() })
        split = SplitPane().apply {
            orientation = Orientation.HORIZONTAL
            items.add(buildListArea())
            addEventFilter(MouseEvent.MOUSE_PRESSED) { event ->
                dividerDragging = isDividerTarget(event.target)
            }
            addEventFilter(MouseEvent.MOUSE_RELEASED) {
                if (dividerDragging) {
                    dividerDragging = false
                    persistDetailsDividerPosition()
                }
            }
        }
        root.center = split
        root.top = buildFilterBar()
        applyLayout()
        updateDetailsPanel()
        installDividerWidthRestore()

        workspaceState?.let { state ->
            state.postModel.addListener { _, _, model ->
                details?.setPostModel(model)
                onTitleChanged(postWindowTitle())
            }
            details?.setPostModel(state.postModel.get())
            state.images.addListener(ListChangeListener {
                runLater {
                    ensureThumbs()
                    rebuildVisibleImages()
                }
            })
        }
        rebuildVisibleImages()
        ensureThumbs()
    }

    /**
     * Selects [sourceIndex] (highlight + scroll into view) without activating it.
     */
    fun selectSourceIndex(sourceIndex: Int) {
        if (sources.isEmpty()) return
        browseIndex = sourceIndex.coerceIn(0, sources.lastIndex)
        highlightTile()
        scrollTileIntoView()
    }

    /** Moves the selection by [delta] within the visible (filtered) list, wrapping. */
    fun selectRelative(delta: Int) {
        if (visibleImages.isEmpty()) return
        val current = visibleIndexForSource(browseIndex)
        val target =
            if (current < 0) 0 else ((current + delta) % visibleImages.size + visibleImages.size) % visibleImages.size
        val model = visibleImages[target]
        val sourceIndex = sources.indexOfFirst { it.imageId == model.id }
        if (sourceIndex < 0) return
        browseIndex = sourceIndex
        highlightTile()
        scrollTileIntoView()
    }

    /** Opens the currently highlighted image in the single-image view. */
    fun activateSelected() {
        val sourceId = sources.getOrNull(browseIndex)?.imageId
        val model = visibleImages.getOrNull(visibleIndexForSource(browseIndex))
            ?: sourceId?.let { workspaceState?.imageById(it) }
            ?: return
        activateModel(model)
    }

    fun focusSearch() {
        searchField?.let {
            it.requestFocus()
            it.selectAll()
        }
    }

    fun setThumbSize(newSize: Double) {
        thumbSize = newSize.coerceIn(MIN_THUMB_SIZE, MAX_THUMB_SIZE)
        onThumbSizeChanged(thumbSize)
        syncTileSizeControl()
        applyThumbSize()
        thumbSizeDebounce.playFromStart()
    }

    private fun persistThumbSize() {
        widgetsController.currentSettings.workspaceSettingsModel.postWindowGridTileSize = thumbSize
    }

    /** Releases the resources held by the Photos pane. */
    fun dispose() {
        disposed = true
        widgetsController.currentSettings.fontSizeProperty.removeListener(fontSizeListener)
        observedStatusModels.forEach { it.statusProperty.removeListener(modelStatusListener) }
        observedStatusModels.clear()
        if (dividerDragging) {
            dividerDragging = false
            persistDetailsDividerPosition()
        }
        detachDividerListeners()
        thumbSizeDebounce.stop()
        persistThumbSize()
        gridCells.forEach(::detachCellBinding)
        gridCells.clear()
        grid?.dispose()
        grid = null
        table = null
        scroll = null
        details = null
        split = null
        thumbImages.clear()
        thumbsRequested.clear()
        visibleIndexById.clear()
        preview.destroy()
    }

    private fun buildCommandControls(): Region {
        val group = ToggleGroup()
        fun layoutToggle(text: String, icon: Feather, selected: Boolean, onClick: () -> Unit) =
            ToggleButton(text, iconGraphic(FontIcon.of(icon).apply { iconSize = 14 })).apply {
                addClass("vripper-seg-btn", Typography.META, Typography.WEIGHT_SEMIBOLD)
                toggleGroup = group
                isSelected = selected
                contentDisplay = ContentDisplay.LEFT
                graphicTextGap = 5.0
                minWidth = Region.USE_PREF_SIZE
                minHeight = 26.0
                prefHeight = 26.0
                maxHeight = 26.0
                setOnAction {
                    if (!isSelected) isSelected = true
                    onClick()
                }
            }
        gridToggle = layoutToggle("Grid", Feather.GRID, layout == "GRID") { setLayout("GRID") }
            .apply { addClass("vripper-seg-first") }
        tableToggle = layoutToggle("Table", Feather.LIST, layout == "TABLE") { setLayout("TABLE") }
            .apply { addClass("vripper-seg-last") }
        gridToggle?.tooltip("Show images as a grid")
        tableToggle?.tooltip("Show images as a table")

        val layoutBox = HBox().apply {
            addClass("vripper-seg")
            alignment = Pos.CENTER_LEFT
            children.addAll(
                gridToggle,
                Region().apply { addClass("vripper-seg-divider") },
                tableToggle,
            )
        }

        searchField = TextField().apply {
            addClass("vripper-search", Typography.META)
            promptText = "Filter filename or index…"
            prefWidth = 190.0
            maxWidth = 260.0
            minWidth = 120.0
            textProperty().bindBidirectional(searchText)
            tooltip("Filter the images in this post by filename or index [/]")
        }
        searchText.addListener { _, _, _ -> scheduleVisibleRefresh() }

        detailsToggle = ToggleButton(
            "Details",
            iconGraphic(
                FontIcon.of(Feather.SIDEBAR).apply {
                    iconSize = 14
                    // The details panel is docked on the right; mirror the glyph.
                    scaleX = -1.0
                }
            )
        ).apply {
            addClass("vripper-cmd-btn", Typography.META, Typography.WEIGHT_SEMIBOLD)
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 5.0
            minWidth = Region.USE_PREF_SIZE
            isSelected = widgetsController.currentSettings.workspaceSettingsModel.detailsPanelVisible
            tooltip("Show or hide the post details panel")
            setOnAction {
                widgetsController.currentSettings.workspaceSettingsModel.detailsPanelVisible = isSelected
                updateDetailsPanel()
            }
        }

        val spacer = Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }
        return HBox(8.0, layoutBox, searchField, spacer, detailsToggle).apply {
            alignment = Pos.CENTER_LEFT
            maxWidth = Double.MAX_VALUE
        }
    }

    private fun buildFilterBar(): Region {
        val chips = countedFilterPills<ImageFilter>(
            options = ImageFilter.entries.map { it to it.label },
            selected = statusFilter,
            count = { filter: ImageFilter -> filterCounts.getValue(filter) },
            tooltipFor = { text: String -> "Show $text images" },
            onSelect = { filter: ImageFilter ->
                statusFilter = filter
                rebuildVisibleImages()
            },
        )

        val sortLabel = Label().apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            text = "Sort"
        }
        val sortButton = MenuButton(sortMode.label).apply {
            addClass(Styles.SMALL)
            contentDisplay = ContentDisplay.TEXT_ONLY
            tooltip("Sort the images in this post")
        }
        SortMode.entries.forEach { mode ->
            sortButton.items.add(MenuItem(mode.label).apply {
                setOnAction {
                    sortMode = mode
                    sortButton.text = mode.label
                    rebuildVisibleImages()
                }
            })
        }
        val sortControl = HBox(5.0, sortLabel, sortButton).apply { alignment = Pos.CENTER_LEFT }

        val tileLabel = Label("Tile").apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
        }
        val slider = Slider(MIN_THUMB_SIZE, MAX_THUMB_SIZE, thumbSize).apply {
            prefWidth = 96.0
            blockIncrement = 8.0
            minWidth = 70.0
            tooltip("Thumbnail size in pixels")
            valueProperty().onChange { value ->
                if (!updatingTileSlider) {
                    setThumbSize(value.toDouble())
                }
            }
        }
        val valueLabel = Label("${thumbSize.roundToInt()} px").apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
            minWidth = 46.0
            alignment = Pos.CENTER_RIGHT
        }
        tileSizeSlider = slider
        tileSizeLabel = valueLabel
        tileSizeControl = HBox(6.0, tileLabel, slider, valueLabel).apply {
            alignment = Pos.CENTER_LEFT
        }

        val spacer = Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }
        return HBox(8.0, chips, spacer, sortControl, tileSizeControl).apply {
            alignment = Pos.CENTER_LEFT
            padding = Insets(6.0, 12.0, 6.0, 12.0)
            style = "-fx-border-color: -color-border-subtle; -fx-border-width: 0 0 1 0;"
        }
    }

    private fun buildSelectionBar(): Region {
        val check = Label(
            "",
            iconGraphic(
                FontIcon.of(Feather.CHECK).apply {
                    iconSize = 11
                    withIconColor("-color-fg-emphasis")
                }
            ),
        ).apply {
            minWidth = 18.0
            minHeight = 18.0
            alignment = Pos.CENTER
            style = "-fx-background-color: -color-accent-emphasis; -fx-background-radius: 99;"
        }
        val name = Label().apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
            textProperty().bind(selectedName)
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            textOverrun = OverrunStyle.ELLIPSIS
        }
        val meta = Label().apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            textProperty().bind(selectedMeta)
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            textOverrun = OverrunStyle.ELLIPSIS
        }
        val copy = HBox(7.0, name, meta).apply {
            alignment = Pos.CENTER_LEFT
            minWidth = 0.0
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        val hint = Label("Double-click or Enter").apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            minWidth = Region.USE_PREF_SIZE
        }
        val open = Button("Open image", iconGraphic(FontIcon.of(Feather.IMAGE).apply { iconSize = 13 })).apply {
            addClass(Styles.SMALL, Styles.ACCENT)
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 5.0
            tooltip("Open the selected image in Viewer mode [Enter]")
            setOnAction { activateSelected() }
        }
        openImageButton = open
        return HBox(8.0, check, copy, hint, open).apply {
            alignment = Pos.CENTER_LEFT
            padding = Insets(6.0, 12.0, 6.0, 12.0)
            style = "-fx-background-color: -color-accent-subtle;" +
                    " -fx-border-color: -color-border-subtle; -fx-border-width: 0 0 1 0;"
        }
    }

    private fun buildListArea(): Region {
        listPane.children.setAll(emptyLabel)
        val selectionBar = buildSelectionBar()
        return VBox(selectionBar, listPane).apply {
            minWidth = 0.0
            VBox.setVgrow(listPane, Priority.ALWAYS)
        }
    }

    private fun setLayout(newLayout: String) {
        if (layout == newLayout) {
            applyLayout()
            return
        }
        preview.cleanup()
        layout = newLayout
        widgetsController.currentSettings.workspaceSettingsModel.browseLayout = newLayout
        applyLayout()
        onLayoutChanged()
    }

    private fun applyLayout() {
        val showGrid = layout != "TABLE"
        if (showGrid) gridToggle?.isSelected = true else tableToggle?.isSelected = true
        listPane.children.setAll(if (showGrid) scroll ?: Region() else table ?: Region(), emptyLabel)
        if (!showGrid) {
            // Table preview cells read the thumbnail map imperatively; catch up
            // when the table is shown after thumbnails loaded in grid mode.
            table?.refresh()
        }
        tileSizeControl?.let {
            it.isVisible = showGrid
            it.isManaged = showGrid
        }
    }

    private fun syncTileSizeControl() {
        updatingTileSlider = true
        tileSizeSlider?.value = thumbSize
        updatingTileSlider = false
        tileSizeLabel?.text = "${thumbSize.roundToInt()} px"
    }

    private fun updateDetailsPanel() {
        val pane = split ?: return
        val panel = details?.root ?: return
        val settings = widgetsController.currentSettings.workspaceSettingsModel
        if (detailsToggle?.isSelected != settings.detailsPanelVisible) {
            detailsToggle?.isSelected = settings.detailsPanelVisible
        }
        val items = pane.items
        if (settings.detailsPanelVisible) {
            if (!items.contains(panel)) items.add(panel)
            restoreDetailsDividerPosition()
        } else if (items.contains(panel)) {
            if (dividerDragging) {
                dividerDragging = false
                persistDetailsDividerPosition()
            }
            detachDividerListeners()
            items.remove(panel)
        }
    }

    private fun closeDetailsPanel() {
        val settings = widgetsController.currentSettings.workspaceSettingsModel
        settings.detailsPanelVisible = false
        detailsToggle?.isSelected = false
        updateDetailsPanel()
    }

    /**
     * Applies the saved split position, then applies it once more after the
     * next layout pulse. SplitPane can normalize a position set before its
     * skin has been laid out, which previously left the divider at 50%.
     */
    private fun restoreDetailsDividerPosition() {
        val pane = split ?: return
        val panel = details?.root ?: return
        val settings = widgetsController.currentSettings.workspaceSettingsModel
        applyDividerPosition(pane, settings.detailsPanelDividerPosition)
        attachDividerListeners()
        Platform.runLater {
            val current = split ?: return@runLater
            val currentPanel = details?.root ?: return@runLater
            if (current !== pane || !current.items.contains(currentPanel) ||
                !widgetsController.currentSettings.workspaceSettingsModel.detailsPanelVisible
            ) {
                return@runLater
            }
            applyDividerPosition(
                current,
                widgetsController.currentSettings.workspaceSettingsModel.detailsPanelDividerPosition,
            )
            attachDividerListeners()
        }
    }

    /**
     * Re-applies the saved ratio when the split gets its real width. The
     * Photos pane is created before its window is laid out, so an early
     * setDividerPositions call can be normalized back to the middle.
     */
    private fun installDividerWidthRestore() {
        val pane = split ?: return
        if (dividerWidthListenerInstalled) return
        dividerWidthListenerInstalled = true
        pane.widthProperty().addListener { _, _, _ ->
            val current = split ?: return@addListener
            val settings = widgetsController.currentSettings.workspaceSettingsModel
            if (!applyingDividerPosition && !dividerDragging &&
                current.items.size > 1 && settings.detailsPanelVisible
            ) {
                applyDividerPosition(current, settings.detailsPanelDividerPosition)
            }
        }
    }

    private fun applyDividerPosition(pane: SplitPane, position: Double) {
        applyingDividerPosition = true
        try {
            pane.setDividerPositions(position.coerceIn(0.05, 0.95))
        } finally {
            applyingDividerPosition = false
        }
    }

    /** Attaches persistence only after the restored position has settled. */
    private fun attachDividerListeners() {
        split?.dividers?.forEach { divider ->
            divider.positionProperty().removeListener(dividerPositionListener)
            divider.positionProperty().addListener(dividerPositionListener)
        }
    }

    private fun detachDividerListeners() {
        split?.dividers?.forEach { divider ->
            divider.positionProperty().removeListener(dividerPositionListener)
        }
    }

    private fun isDividerTarget(target: Any?): Boolean {
        var node = target as? Node
        while (node != null) {
            if (node.styleClass.contains("split-pane-divider")) return true
            node = node.parent
        }
        return false
    }

    /** Stores the live details panel size after a user drag or while closing. */
    private fun persistDetailsDividerPosition() {
        val pane = split ?: return
        if (pane.items.size < 2) return
        val position = pane.dividers.firstOrNull()?.position ?: return
        if (position > 0.0 && position < 1.0) {
            widgetsController.currentSettings.workspaceSettingsModel.detailsPanelDividerPosition = position
        }
    }

    /**
     * A status change only alters the visible list when a status filter is
     * active or the list is sorted by status. Otherwise the tile/table cells
     * update themselves through their property bindings, and only the counts,
     * summary and selection meta need refreshing. Rebuilding the list with
     * `setAll` + recycling the grid on every progress/status event made the
     * whole grid (and the selected tile especially) flicker during downloads.
     */
    private fun onModelStatusChanged() {
        if (statusFilter != ImageFilter.ALL || sortMode == SortMode.STATUS) {
            scheduleVisibleRefresh()
        } else {
            scheduleDerivedRefresh()
        }
    }

    private fun scheduleVisibleRefresh() = scheduleRefresh(rebuild = true)

    private fun scheduleDerivedRefresh() = scheduleRefresh(rebuild = false)

    private fun scheduleRefresh(rebuild: Boolean) {
        if (disposed) return
        if (rebuild) visibleRefreshNeeded = true
        if (refreshQueued) return
        refreshQueued = true
        runLater {
            refreshQueued = false
            val rebuildVisible = visibleRefreshNeeded
            visibleRefreshNeeded = false
            if (disposed) return@runLater
            if (rebuildVisible) rebuildVisibleImages() else refreshDerivedState()
        }
    }

    private fun observeStatusModels() {
        val currentIds = allImages.map { it.id }.toSet()
        val stale = observedStatusModels.filter { it.id !in currentIds }
        stale.forEach {
            it.statusProperty.removeListener(modelStatusListener)
            observedStatusModels.remove(it)
        }
        allImages.forEach { model ->
            if (observedStatusModels.add(model)) {
                model.statusProperty.addListener(modelStatusListener)
            }
        }
    }

    private fun rebuildVisibleImages() {
        if (disposed) return
        observeStatusModels()
        val selectedId = sources.getOrNull(browseIndex)?.imageId
        val query = searchText.get().trim()
        val filtered = allImages.filter { model ->
            matchesFilter(model) && matchesSearch(model, query)
        }
        val sorted = when (sortMode) {
            SortMode.INDEX -> filtered.sortedBy { it.index }
            SortMode.FILENAME -> filtered.sortedBy { it.filename.ifBlank { "Image ${it.index}" }.lowercase() }
            SortMode.STATUS -> filtered.sortedWith(compareBy<ImageModel> { statusRank(it) }.thenBy { it.index })
            SortMode.SIZE -> filtered.sortedWith(compareByDescending<ImageModel> { it.size }.thenBy { it.index })
        }
        val contentChanged = sorted.size != visibleImages.size ||
                sorted.indices.any { visibleImages[it].id != sorted[it].id }
        if (contentChanged) {
            visibleImages.setAll(sorted)
            visibleIndexById.clear()
            sorted.forEachIndexed { index, model -> visibleIndexById[model.id] = index }
            // Rebind the visible cells in place instead of recycling them so
            // updates do not flash the grid / selected tile.
            grid?.refreshKeepingCells()
        }

        val currentVisible = selectedId?.let { visibleIndexById[it] } ?: -1
        if (currentVisible < 0 && visibleImages.isNotEmpty()) {
            val first = visibleImages.first()
            val sourceIndex = sources.indexOfFirst { it.imageId == first.id }
            if (sourceIndex >= 0) browseIndex = sourceIndex
        }
        emptyLabel.isVisible = visibleImages.isEmpty()
        emptyLabel.text = if (allImages.isEmpty()) {
            "No images in this post yet"
        } else if (query.isNotEmpty()) {
            "No images match “$query”"
        } else {
            "No images match the selected filter"
        }
        refreshDerivedState()
        highlightTile()
    }

    private data class ImageStats(
        val total: Int,
        val downloaded: Int,
        val active: Int,
        val pending: Int,
        val paused: Int,
        val error: Int,
    )

    /** Refreshes count badges, summary and selection metadata without touching cells. */
    private fun refreshDerivedState() {
        val stats = collectImageStats()
        refreshCounts(stats)
        updateSelectionBar()
        onSummaryChanged(summaryText(stats))
    }

    private fun matchesFilter(model: ImageModel): Boolean {
        val status = parseStatus(model.status)
        return when (statusFilter) {
            ImageFilter.ALL -> true
            ImageFilter.DOWNLOADED -> status == Status.FINISHED
            ImageFilter.ACTIVE -> status == Status.DOWNLOADING
            ImageFilter.PENDING -> status == Status.PENDING
            ImageFilter.PAUSED -> status == Status.STOPPED
            ImageFilter.ERROR -> status == Status.ERROR
        }
    }

    private fun matchesSearch(model: ImageModel, query: String): Boolean {
        if (query.isEmpty()) return true
        val name = model.filename.ifBlank { "Image ${model.index}" }
        return name.contains(query, ignoreCase = true) ||
                model.index.toString().contains(query, ignoreCase = true) ||
                "image ${model.index}".contains(query, ignoreCase = true)
    }

    private fun statusRank(model: ImageModel): Int = when (parseStatus(model.status)) {
        Status.DOWNLOADING -> 0
        Status.PENDING -> 1
        Status.ERROR -> 2
        Status.STOPPED -> 3
        Status.FINISHED -> 4
        null -> 5
    }

    private fun collectImageStats(): ImageStats {
        var downloaded = 0
        var active = 0
        var pending = 0
        var paused = 0
        var error = 0
        allImages.forEach { model ->
            when (parseStatus(model.status)) {
                Status.FINISHED -> downloaded++
                Status.DOWNLOADING -> active++
                Status.PENDING -> pending++
                Status.STOPPED -> paused++
                Status.ERROR -> error++
                null -> {}
            }
        }
        return ImageStats(
            total = allImages.size,
            downloaded = downloaded,
            active = active,
            pending = pending,
            paused = paused,
            error = error,
        )
    }

    private fun refreshCounts(stats: ImageStats) {
        filterCounts.getValue(ImageFilter.ALL).set(stats.total)
        filterCounts.getValue(ImageFilter.DOWNLOADED).set(stats.downloaded)
        filterCounts.getValue(ImageFilter.ACTIVE).set(stats.active)
        filterCounts.getValue(ImageFilter.PENDING).set(stats.pending)
        filterCounts.getValue(ImageFilter.PAUSED).set(stats.paused)
        filterCounts.getValue(ImageFilter.ERROR).set(stats.error)
    }

    private fun summaryText(stats: ImageStats): String {
        if (stats.total == 0) return "No images"
        val parts = mutableListOf(if (stats.total == 1) "1 image" else "${stats.total} images")
        if (stats.downloaded > 0) parts += "${stats.downloaded} downloaded"
        if (stats.active > 0) parts += "${stats.active} active"
        if (stats.pending > 0) parts += "${stats.pending} pending"
        if (stats.paused > 0) parts += "${stats.paused} paused"
        if (stats.error > 0) parts += "${stats.error} error"
        return parts.joinToString(" · ")
    }

    private fun updateSelectionBar() {
        val sourceId = sources.getOrNull(browseIndex)?.imageId
        val model = sourceId?.let { visibleIndexById[it] }?.let { visibleImages.getOrNull(it) }
        if (model == null) {
            selectedName.set("No image selected")
            selectedMeta.set(if (visibleImages.isEmpty()) "Nothing to open" else "Select an image")
            openImageButton?.isDisable = true
            return
        }
        selectedName.set(model.filename.ifBlank { "Image ${model.index}" })
        val statusText = imageStatusText(parseStatus(model.status), model.progress, model.status)
        val size = model.sizeProperty.get().takeIf { model.size >= 0L }
        selectedMeta.set(
            listOfNotNull("Image ${model.index} of ${allImages.size}", statusText, size)
                .joinToString(" · ")
        )
        openImageButton?.isDisable = false
    }

    /**
     * Table layout of Photos mode. Uses its own column layout (separate from
     * the main images tab) and is virtualized by [TableView].
     */
    private fun buildTable(images: ObservableList<ImageModel>): TableView<ImageModel> {
        val view = TableView(images)
        view.isTableMenuButtonVisible = true
        view.addClass(Styles.DENSE, Tweaks.EDGE_TO_EDGE)
        view.fixedCellSize = TABLE_ROW_HEIGHT
        view.maxWidth = Double.MAX_VALUE
        view.maxHeight = Double.MAX_VALUE
        view.placeholder = Label("No images match the current filter").apply {
            addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
        }
        view.setRowFactory {
            val row = TableRow<ImageModel>()
            row.setOnMouseClicked { event -> if (event.clickCount == 2) row.item?.let { activateModel(it) } }
            row
        }
        view.persistedColumn(
            TableId.WORKSPACE_IMAGES,
            "preview",
            "Preview",
            100.0,
            valueFactory = Callback { it.value.thumbUrlProperty },
        ) {
            setCellFactory {
                object : TableCell<ImageModel, String>() {
                    private val cellView = ImageView().apply {
                        isPreserveRatio = true
                        isSmooth = true
                        isCache = true
                        fitWidth = PREVIEW_IMAGE_SIZE
                        fitHeight = PREVIEW_IMAGE_SIZE
                    }
                    private val cellBox = StackPane(cellView).apply {
                        minWidth = PREVIEW_IMAGE_SIZE
                        prefWidth = PREVIEW_IMAGE_SIZE
                        maxWidth = PREVIEW_IMAGE_SIZE
                        minHeight = PREVIEW_IMAGE_SIZE
                        prefHeight = PREVIEW_IMAGE_SIZE
                        maxHeight = PREVIEW_IMAGE_SIZE
                        alignment = Pos.CENTER
                    }

                    init {
                        cellBox.showPreviewOnHover(preview) {
                            tableRow?.item?.let { model ->
                                model.postEntityId.toString() to listOf(model.thumbUrl)
                            }
                        }
                    }

                    override fun updateItem(item: String?, empty: Boolean) {
                        super.updateItem(item, empty)
                        val model = tableRow?.item
                        graphic = if (empty || model == null) null else cellBox
                        cellView.image = model?.let { thumbImages[it.id] }
                    }
                }
            }
        }
        view.workspaceTextColumn("index", "Index", 100.0) { it.indexProperty }
        view.workspaceTextColumn("link", "Link", 200.0) { it.urlProperty }
        view.persistedColumn(
            TableId.WORKSPACE_IMAGES,
            "progress",
            "Progress",
            100.0,
            valueFactory = Callback { it.value.progressProperty },
        ) {
            setCellFactory {
                ProgressTableCell<ImageModel>().apply {
                    alignment = Pos.CENTER
                } as TableCell<ImageModel, Number>
            }
        }
        view.workspaceTextColumn("filename", "Filename", 150.0) { it.filenameProperty }
        view.persistedColumn(
            TableId.WORKSPACE_IMAGES,
            "status",
            "Status",
            126.0,
            valueFactory = Callback { it.value.statusProperty },
        ) {
            setCellFactory { StatusTableCell() }
        }
        view.workspaceTextColumn("size", "Size", 75.0) { it.sizeProperty }
        view.workspaceTextColumn("downloaded", "Downloaded", 125.0) { it.downloadedProperty }
        view.selectionModel.selectedIndexProperty().onChange { index ->
            if (index != null && index >= 0) selectPhotosIndex(index)
        }
        return view
    }

    private fun TableView<ImageModel>.workspaceTextColumn(
        id: String,
        title: String,
        defaultWidth: Double,
        value: (ImageModel) -> ObservableValue<*>,
    ): TableColumn<ImageModel, Any> = persistedColumn(
        TableId.WORKSPACE_IMAGES,
        id,
        title,
        defaultWidth,
        valueFactory = Callback { data ->
            @Suppress("UNCHECKED_CAST")
            value(data.value) as ObservableValue<Any>
        },
    ) {
        setCellFactory {
            TextFieldTableCell<ImageModel, Any>().apply { alignment = Pos.CENTER_LEFT }
        }
    }

    private fun buildGridCell(): Region {
        val thumbTint = ColorAdjust()
        val thumbView = ImageView().apply {
            isPreserveRatio = true
            isSmooth = true
            isCache = true
            fitWidth = thumbSize
            fitHeight = thumbSize
            effect = thumbTint
        }
        val progressBar = ProgressBar().apply {
            maxWidth = Double.MAX_VALUE
            minHeight = 5.0
            prefHeight = 5.0
            maxHeight = 5.0
            isVisible = false
            isMouseTransparent = true
            style = "-fx-padding: 0; -fx-background-insets: 0; -fx-background-radius: 0;"
        }
        val box = StackPane(thumbView, progressBar).apply {
            alignment = Pos.CENTER
            // Fixed to the tile size so the progress bar stays on the tile
            // regardless of the image aspect ratio or whether the thumb loaded.
            minWidth = thumbSize
            prefWidth = thumbSize
            maxWidth = thumbSize
            minHeight = thumbSize
            prefHeight = thumbSize
            maxHeight = thumbSize
        }
        StackPane.setAlignment(progressBar, Pos.BOTTOM_CENTER)
        val dot = Region().apply {
            minWidth = 6.0
            prefWidth = 6.0
            maxWidth = 6.0
            minHeight = 6.0
            prefHeight = 6.0
            maxHeight = 6.0
            style = "-fx-background-radius: 99; -fx-background-color: -color-fg-muted;"
        }
        val title = Label().apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
            alignment = Pos.CENTER_LEFT
            textOverrun = OverrunStyle.ELLIPSIS
            maxWidth = Double.MAX_VALUE
        }
        val details = Label().apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            alignment = Pos.CENTER_LEFT
            graphic = dot
            graphicTextGap = 4.0
            textOverrun = OverrunStyle.ELLIPSIS
            maxWidth = Double.MAX_VALUE
        }
        val caption = VBox(2.0, title, details).apply {
            alignment = Pos.CENTER_LEFT
            maxWidth = Double.MAX_VALUE
        }
        val tooltip = Tooltip()
        val cell = VBox(box, caption).apply {
            alignment = Pos.CENTER_LEFT
            spacing = 4.0
            isPickOnBounds = true
            style = THUMB_CELL_STYLE
            Tooltip.install(this, tooltip)
            properties["thumbView"] = thumbView
            properties["thumbTint"] = thumbTint
            properties["box"] = box
            properties["progressBar"] = progressBar
            properties["title"] = title
            properties["details"] = details
            properties["dot"] = dot
            properties["tooltip"] = tooltip
        }
        gridCells.add(cell)
        return cell
    }

    private fun bindGridCell(cell: Region, index: Int) {
        val model = visibleImages.getOrNull(index) ?: return
        val thumbView = cell.properties["thumbView"] as ImageView
        if (cell.properties["boundModel"] === model && cell.properties["boundThumbSize"] == thumbSize) {
            // The grid re-binds its visible cells on every layout pass. Leave
            // the bound status content alone and only refresh the (late) thumb.
            val thumb = thumbImages[model.id]
            if (thumbView.image !== thumb) thumbView.image = thumb
            return
        }
        detachCellBinding(cell)
        val box = cell.properties["box"] as StackPane
        val title = cell.properties["title"] as Label
        val details = cell.properties["details"] as Label
        val tooltip = cell.properties["tooltip"] as Tooltip
        thumbView.fitWidth = thumbSize
        thumbView.fitHeight = thumbSize
        box.minWidth = thumbSize
        box.prefWidth = thumbSize
        box.maxWidth = thumbSize
        box.minHeight = thumbSize
        box.prefHeight = thumbSize
        box.maxHeight = thumbSize
        title.textProperty().unbind()
        title.textProperty().bind(
            Bindings.createStringBinding(
                { model.filename.ifBlank { "Image ${model.index}" } },
                model.filenameProperty,
                model.indexProperty
            )
        )
        details.textProperty().unbind()
        details.textProperty().bind(
            Bindings.createStringBinding(
                {
                    val size = model.sizeProperty.get().takeIf { model.size >= 0L }
                    val statusText = imageStatusText(parseStatus(model.status), model.progress, model.status)
                    listOfNotNull(statusText, size).joinToString(" • ")
                },
                model.statusProperty,
                model.progressProperty,
                model.sizeProperty
            )
        )
        tooltip.textProperty().unbind()
        tooltip.textProperty().bind(
            Bindings.createStringBinding(
                { model.filename.ifBlank { "Image ${model.index}" } },
                model.filenameProperty,
                model.indexProperty
            )
        )
        val statusListener = InvalidationListener { applyTileStatus(cell, model) }
        val progressListener = InvalidationListener { updateTileProgress(cell, model) }
        model.statusProperty.addListener(statusListener)
        model.progressProperty.addListener(progressListener)
        cell.properties["statusListener"] = statusListener
        cell.properties["progressListener"] = progressListener
        cell.properties["boundModel"] = model
        cell.properties["boundThumbSize"] = thumbSize
        applyTileStatus(cell, model)
        thumbView.image = thumbImages[model.id]
    }

    private fun applyTileStatus(cell: Region, model: ImageModel) {
        val status = parseStatus(model.status)
        val progressBar = cell.properties["progressBar"] as ProgressBar
        val details = cell.properties["details"] as Label
        val dot = cell.properties["dot"] as Region
        val thumbTint = cell.properties["thumbTint"] as ColorAdjust
        progressBar.isVisible = status == Status.DOWNLOADING
        progressBar.progress = model.progress.coerceIn(0.0, 1.0)

        val visual = imageStatusVisual(status)
        if (cell.properties["statusTextClass"] != visual.textStyleClass) {
            details.styleClass.removeAll(STATUS_TEXT_CLASSES)
            details.styleClass.add(visual.textStyleClass)
            cell.properties["statusTextClass"] = visual.textStyleClass
        }
        val dotStyle = "-fx-background-radius: 99; -fx-background-color: ${visual.dotColorToken};"
        if (dot.style != dotStyle) dot.style = dotStyle
        if (thumbTint.brightness != visual.brightness) thumbTint.brightness = visual.brightness
        if (thumbTint.saturation != visual.saturation) thumbTint.saturation = visual.saturation
    }

    /** Updates only the progress bar during download ticks; status styling is untouched. */
    private fun updateTileProgress(cell: Region, model: ImageModel) {
        val progressBar = cell.properties["progressBar"] as ProgressBar
        if (progressBar.isVisible) {
            progressBar.progress = model.progress.coerceIn(0.0, 1.0)
        }
    }

    private fun detachCellBinding(cell: Region) {
        val statusListener = cell.properties["statusListener"] as? InvalidationListener
        val progressListener = cell.properties["progressListener"] as? InvalidationListener
        val model = cell.properties["boundModel"] as? ImageModel
        if (model != null) {
            if (statusListener != null) model.statusProperty.removeListener(statusListener)
            if (progressListener != null) model.progressProperty.removeListener(progressListener)
        }
        cell.properties.remove("statusListener")
        cell.properties.remove("progressListener")
        cell.properties.remove("statusTextClass")
        cell.properties.remove("boundModel")
        cell.properties.remove("boundThumbSize")
        (cell.properties["title"] as? Label)?.textProperty()?.unbind()
        (cell.properties["details"] as? Label)?.textProperty()?.unbind()
        (cell.properties["tooltip"] as? Tooltip)?.textProperty()?.unbind()
    }

    private fun visibleIndexForSource(sourceIndex: Int): Int {
        val sourceId = sources.getOrNull(sourceIndex)?.imageId ?: return -1
        return visibleIndexById[sourceId] ?: -1
    }

    private fun selectPhotosIndex(imagesIndex: Int) {
        val model = visibleImages.getOrNull(imagesIndex) ?: return
        val sourceIndex = sources.indexOfFirst { it.imageId == model.id }
        if (sourceIndex < 0) return
        browseIndex = sourceIndex
        grid?.selectedIndex = imagesIndex
        if (table?.selectionModel?.selectedIndex != imagesIndex) {
            table?.selectionModel?.clearAndSelect(imagesIndex)
        }
        updateSelectionBar()
    }

    private fun activatePhotosIndex(imagesIndex: Int) {
        visibleImages.getOrNull(imagesIndex)?.let { activateModel(it) }
    }

    private fun activateModel(model: ImageModel) {
        preview.cleanup()
        val sourceIndex = sources.indexOfFirst { it.imageId == model.id }
        if (sourceIndex >= 0) onActivate(sourceIndex)
    }

    /**
     * Loads every missing thumbnail in the background (bounded concurrency),
     * caching the encoded bytes through [ImageCacheManager]. Each image is
     * requested once.
     */
    private fun ensureThumbs() {
        val pending = allImages.filter { it.thumbUrl.isNotEmpty() && thumbsRequested.add(it.id) }
        if (pending.isEmpty()) return
        val next = AtomicInteger()
        repeat(min(THUMB_CONCURRENCY, pending.size)) {
            scope.launch {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val position = next.getAndIncrement()
                    if (position >= pending.size) break
                    val model = pending[position]
                    val bytes = runCatching {
                        ImageCacheManager.load(model.postEntityId, model.thumbUrl)
                    }.getOrNull() ?: continue
                    if (bytes.isEmpty()) continue
                    currentCoroutineContext().ensureActive()
                    val image = runCatching {
                        ByteArrayInputStream(bytes).use { Image(it) }
                    }.getOrNull() ?: continue
                    runLater {
                        thumbImages[model.id] = image
                        if (layout == "TABLE") table?.refresh() else grid?.refreshVisible()
                    }
                }
            }
        }
    }

    /**
     * Marks the highlighted thumbnail/row as selected (and clears the previous
     * selection). Does not scroll: a plain click must not move the list.
     */
    private fun highlightTile() {
        val imagesIndex = visibleIndexForSource(browseIndex)
        grid?.selectedIndex = imagesIndex
        if (imagesIndex >= 0) {
            if (table?.selectionModel?.selectedIndex != imagesIndex) {
                table?.selectionModel?.clearAndSelect(imagesIndex)
            }
        } else if (table?.selectionModel?.selectedIndex != -1) {
            table?.selectionModel?.clearSelection()
        }
        updateSelectionBar()
    }

    /**
     * Scrolls the highlighted entry into view, and only when it is not already
     * visible; used by keyboard/toolbar navigation, never by a plain click.
     */
    private fun scrollTileIntoView() {
        val imagesIndex = visibleIndexForSource(browseIndex)
        if (imagesIndex < 0) return
        runLater {
            if (layout == "TABLE") {
                table?.scrollTo(imagesIndex)
            } else {
                grid?.scrollToIndex(imagesIndex)
            }
        }
    }

    /**
     * Window title while Photos mode is displayed: the post title (or folder
     * name) rather than information about the image that was last shown.
     */
    fun postWindowTitle(): String {
        val model = workspaceState?.postModel?.get() ?: return "Post window"
        val postTitle = model.title.ifBlank { model.folderName }
        return postTitle.ifBlank { "Post window" }
    }

    data class ThumbnailStats(val count: Int, val bytes: Long)

    /** Approximate memory used by the decoded thumbnails of Photos mode. */
    fun thumbnailStats(): ThumbnailStats {
        var bytes = 0L
        thumbImages.values.forEach { image ->
            bytes += image.width.toLong() * image.height.toLong() * 4L
        }
        return ThumbnailStats(thumbImages.size, bytes)
    }

    private fun applyThumbSize() {
        val side = thumbSize + THUMB_CELL_PADDING * 2.0
        grid?.apply {
            cellWidth = side
            cellHeight = side + captionHeightFor(widgetsController.currentSettings.fontSize)
            refreshKeepingCells()
        }
        syncTileSizeControl()
    }

    private fun captionHeightFor(fontSize: Int): Double =
        THUMB_CAPTION_HEIGHT + max(0.0, (fontSize - AppThemeManager.DEFAULT_FONT_SIZE) * 1.8)

    companion object {
        private const val PREVIEW_IMAGE_SIZE = 64.0
        private const val TABLE_ROW_HEIGHT = 76.0
        const val THUMB_SIZE = 168.0
        const val MIN_THUMB_SIZE = 80.0
        const val MAX_THUMB_SIZE = 400.0

        private const val THUMB_CONCURRENCY = 4
        private const val THUMB_CELL_PADDING = 8.0
        private const val THUMB_CAPTION_HEIGHT = 40.0
        private const val THUMB_CELL_STYLE =
            "-fx-background-color: rgba(128,128,128,0.05);" +
                    "-fx-background-radius: 8; -fx-border-radius: 8;" +
                    "-fx-border-color: transparent; -fx-border-width: 2; -fx-padding: 6;"
        private const val THUMB_CELL_SELECTED_STYLE =
            "-fx-background-color: -color-accent-subtle;" +
                    "-fx-background-radius: 8; -fx-border-radius: 8;" +
                    "-fx-border-color: -color-accent-emphasis; -fx-border-width: 2; -fx-padding: 6;"
        private val STATUS_TEXT_CLASSES = listOf(
            Styles.TEXT_MUTED,
            Styles.ACCENT,
            Styles.DANGER,
            Styles.WARNING,
        )
    }
}
