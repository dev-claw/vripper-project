package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import javafx.beans.InvalidationListener
import javafx.beans.binding.Bindings
import javafx.beans.property.SimpleStringProperty
import javafx.collections.ListChangeListener
import javafx.geometry.Insets
import javafx.geometry.Orientation
import javafx.geometry.Pos
import javafx.geometry.Side
import javafx.scene.control.*
import javafx.scene.layout.*
import kotlinx.coroutines.*
import me.vripper.gui.components.*
import me.vripper.gui.components.fragments.AddLinksFragment
import me.vripper.gui.controller.PostStatusFilter
import me.vripper.gui.controller.PostsTabController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.*
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.WidgetSettings
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import kotlin.math.roundToInt

class PostsView : View() {

    override val root: SplitPane = splitpane()

    private val tableFragment: PostsTableView by inject()
    private val listFragment: PostsListView by inject()
    private val gridFragment: PostsGridView by inject()
    private val postInfoView: PostInfoView by inject()
    private val actionBarView: ActionBarView by inject()
    private val postsController: PostsTabController by inject()
    private val widgetsController: WidgetsController by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var tableToggle: ToggleButton
    private lateinit var listToggle: ToggleButton
    private lateinit var gridToggle: ToggleButton
    private lateinit var viewOptionsButton: Button
    private lateinit var viewOptionsMenu: ContextMenu
    private lateinit var condensedRowsItem: CheckMenuItem
    private lateinit var previewPopupsItem: CheckMenuItem
    private lateinit var tileSizeItem: CustomMenuItem
    private val selectionLabelText = SimpleStringProperty("")
    private var observedActivePost: PostModel? = null
    private val activePostDetailListener = InvalidationListener { updateSelectionLabel() }

    init {
        val settings = widgetsController.currentSettings
        val initialTileSize = settings.postsGridTileSize.coerceIn(
            PostsGridView.MIN_TILE_SIZE,
            PostsGridView.MAX_TILE_SIZE,
        )
        settings.postsGridTileSize = initialTileSize
        gridFragment.setTileSize(initialTileSize)
        gridFragment.setPreviewPopupEnabled(settings.postsPreviewPopup)
        listFragment.setPreviewPopupEnabled(settings.postsPreviewPopup)
        tableFragment.setPreviewPopupEnabled(settings.postsPreviewPopup)

        val contentStack = StackPane().apply {
            add(tableFragment)
            add(listFragment)
            add(gridFragment)
        }
        val selectionBar = buildSelectionBar()
        val hasSelection = Bindings.createBooleanBinding(
            { postsController.selectedPosts.isNotEmpty() },
            postsController.selectedPosts,
        )
        selectionBar.visibleProperty().bind(hasSelection)
        selectionBar.managedProperty().bind(hasSelection)
        val content = StackPane(contentStack, selectionBar).apply {
            StackPane.setAlignment(selectionBar, Pos.BOTTOM_CENTER)
            StackPane.setMargin(selectionBar, Insets(0.0, 0.0, 16.0, 0.0))
        }
        VBox.setVgrow(content, Priority.ALWAYS)

        val left = VBox().apply {
            minWidth = 0.0
            styleClass.add("vripper-page")
            children.addAll(
                buildPageHeader(),
                buildQueueStrip(),
                buildCommandBar(),
                content,
            )
            VBox.setVgrow(this, Priority.ALWAYS)
        }

        postInfoView.onClose = {
            widgetsController.currentSettings.visibleInfoPanel = false
        }

        with(root) {
            orientation = Orientation.HORIZONTAL
            add(left)
            if (settings.visibleInfoPanel) {
                add(postInfoView)
                setDividerPositions(settings.infoPanelDividerPosition)
            }
        }

        titleProperty.bind(Bindings.size(postsController.items).map {
            if (it.toLong() > 0) "Download (${it.toLong()})" else "Download"
        })

        postsController.activePostProperty.onChange { post ->
            if (widgetsController.currentSettings.visibleInfoPanel) {
                postInfoView.setPostId(post?.id, post)
            }
        }

        widgetsController.currentSettings.visibleInfoPanelProperty.onChange { visible ->
            showInspector(visible)
        }

        widgetsController.currentSettings.postsGridTileSizeProperty.onChange { value ->
            val size = value.toDouble().coerceIn(PostsGridView.MIN_TILE_SIZE, PostsGridView.MAX_TILE_SIZE)
            if (size != value.toDouble()) {
                widgetsController.currentSettings.postsGridTileSize = size
            }
            gridFragment.setTileSize(size)
        }

        widgetsController.currentSettings.postsPreviewPopupProperty.onChange { enabled ->
            gridFragment.setPreviewPopupEnabled(enabled)
            listFragment.setPreviewPopupEnabled(enabled)
            tableFragment.setPreviewPopupEnabled(enabled)
        }

        widgetsController.currentSettings.postsViewModeProperty.onChange { mode ->
            setMode(
                mode.orEmpty(),
                persist = false
            )
        }
        val initialMode = when (settings.postsViewMode) {
            "GRID" -> "GRID"
            "LIST" -> "LIST"
            else -> "TABLE"
        }
        setMode(initialMode, persist = false)
        bindSelectionObservers()

        coroutineScope.launch {
            var lastDividerPosition = settings.infoPanelDividerPosition
            while (isActive) {
                delay(1_000)
                runLater {
                    val current = widgetsController.currentSettings
                    if (current.visibleInfoPanel && root.items.size > 1) {
                        val dividerPosition = root.dividerPositions.firstOrNull()
                        if (dividerPosition != null && lastDividerPosition != dividerPosition) {
                            lastDividerPosition = dividerPosition
                            current.infoPanelDividerPosition = lastDividerPosition
                            WidgetSettings.update(current)
                        }
                    }
                }
            }
        }
    }

    private fun buildPageHeader(): Region {
        val title = Label("Downloads").apply {
            addClass(Typography.PAGE_TITLE)
        }
        val subtitle = Label().apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            textProperty().bind(
                Bindings.createStringBinding(
                    {
                        val summary = postsController.summary
                        buildString {
                            append(summary.downloading).append(" downloading")
                            append(" · ").append(summary.queued).append(" queued")
                            append(" · ").append(summary.completed).append(" completed")
                        }
                    },
                    postsController.summaryProperty,
                )
            )
        }
        val titleBox = VBox(1.0, title, subtitle)
        val addLinks = Button("Add links", iconGraphic(FontIcon.of(Feather.PLUS))).apply {
            addClass(Styles.ACCENT, "vripper-head-btn-text")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            minWidth = Region.USE_PREF_SIZE
            tooltip("Add links [Ctrl+L]")
            setOnAction { openAddLinks() }
        }
        val queueActions = actionBarView.root
        val inspectorToggle = buildInspectorToggle()
        return HBox().apply {
            styleClass.add("vripper-page-head")
            children.addAll(
                titleBox,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                addLinks,
                queueActions,
                inspectorToggle,
            )
        }
    }

    private fun buildQueueStrip(): Region {
        val queueLabel = Label().apply {
            textProperty().bind(
                Bindings.createStringBinding(
                    { "Queue ${(postsController.summary.progress * 100.0).roundToInt()}%" },
                    postsController.summaryProperty,
                )
            )
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
        }
        val imagesLabel = Label().apply {
            textProperty().bind(
                Bindings.createStringBinding(
                    {
                        val summary = postsController.summary
                        "· ${summary.doneImages} of ${summary.totalImages} images"
                    },
                    postsController.summaryProperty,
                )
            )
            addClass(Typography.META, Styles.TEXT_MUTED)
        }
        val bar = ProgressBar().apply {
            maxWidth = Double.MAX_VALUE
            prefHeight = 5.0
            minHeight = 5.0
            maxHeight = 5.0
            addClass(Styles.SMALL)
            style = "-fx-padding: 0;"
            progressProperty().bind(
                Bindings.createDoubleBinding(
                    { postsController.summary.progress },
                    postsController.summaryProperty,
                )
            )
        }
        HBox.setHgrow(bar, Priority.ALWAYS)
        val remainingLabel = Label().apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            textProperty().bind(
                Bindings.createStringBinding(
                    {
                        val summary = postsController.summary
                        val errorStyle = if (summary.errors > 0) Styles.DANGER else Styles.TEXT_MUTED
                        styleClass.removeAll(Styles.DANGER, Styles.TEXT_MUTED)
                        styleClass.add(errorStyle)
                        "${summary.remainingImages} remaining · ${summary.errors} errors"
                    },
                    postsController.summaryProperty,
                )
            )
        }
        return HBox(10.0, queueLabel, imagesLabel, bar, remainingLabel).apply {
            alignment = Pos.CENTER_LEFT
            padding = Insets(0.0, 20.0, 11.0, 20.0)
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
            selectedProperty().bindBidirectional(widgetsController.currentSettings.visibleInfoPanelProperty)
        }
    }

    private fun buildSearchBox(): Region = tableSearchBox(
        Shared.postsSearchInput,
        "Search downloads",
        "Filter downloads by title, ID, host, status or path",
    )

    private fun buildCommandBar(): Region {
        val search = buildSearchBox()
        val filters = countedFilterPills(
            PostStatusFilter.entries.map { it to it.label },
            postsController.quickFilter,
            count = { filter ->
                Bindings.createIntegerBinding(
                    { postsController.filterCounts[filter] ?: 0 },
                    postsController.filterCountsProperty
                )
            },
        ) { postsController.quickFilter = it }

        val group = ToggleGroup()
        fun viewToggle(feather: Feather, tooltipText: String, action: () -> Unit): ToggleButton {
            val icon = FontIcon.of(feather).apply {
                iconSize = 14
            }
            return ToggleButton().apply {
                addClass("vripper-seg-btn", "vripper-seg-btn-icon")
                graphic = iconGraphic(icon)
                contentDisplay = ContentDisplay.GRAPHIC_ONLY
                toggleGroup = group
                tooltip(tooltipText)
                setOnAction { action() }
            }
        }
        tableToggle = viewToggle(Feather.COLUMNS, "Show downloads as a table") { setMode("TABLE") }
            .apply { addClass("vripper-seg-first") }
        listToggle = viewToggle(Feather.ALIGN_LEFT, "Show downloads as a list") { setMode("LIST") }
        gridToggle = viewToggle(Feather.GRID, "Show downloads as a grid") { setMode("GRID") }
            .apply { addClass("vripper-seg-last") }
        val viewSwitch = HBox().apply {
            addClass("vripper-seg")
            alignment = Pos.CENTER
            children.addAll(tableToggle, listToggle, gridToggle)
        }
        val settings = widgetsController.currentSettings
        viewOptionsMenu = ContextMenu().apply {
            AppThemeManager.stylePopup(this)
        }
        condensedRowsItem = CheckMenuItem("Condensed rows").apply {
            bind(settings.postsCondensedRowsProperty)
        }
        previewPopupsItem = CheckMenuItem("Preview popups on hover").apply {
            bind(settings.postsPreviewPopupProperty)
        }
        val tileRow = HBox(
            8.0,
            Label("Tile size").apply {
                addClass(Typography.META, Styles.TEXT_MUTED)
            },
            gridTileSizeSelector(
                settings.postsGridTileSizeProperty,
                PostsGridView.MIN_TILE_SIZE,
                PostsGridView.MAX_TILE_SIZE,
            ),
        ).apply {
            alignment = Pos.CENTER_LEFT
        }
        tileSizeItem = CustomMenuItem(tileRow, false)
        viewOptionsButton = Button(
            "",
            iconGraphic(FontIcon.of(Feather.SLIDERS).apply { iconSize = 14 }),
        ).apply {
            addClass("vripper-icon-btn")
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            tooltip("View options")
            setOnAction {
                viewOptionsMenu.show(this, Side.BOTTOM, -230.0, 4.0)
            }
        }
        val viewControls = HBox(6.0, viewSwitch, viewOptionsButton).apply {
            alignment = Pos.CENTER_LEFT
        }

        return HBox().apply {
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            styleClass.add("vripper-command-bar")
            children.addAll(
                search,
                filters,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                viewControls,
            )
        }
    }

    /** Shows only the surface-owned view options relevant to the active mode. */
    private fun updateViewOptions(mode: String) {
        val items = mutableListOf<MenuItem>()
        if (mode == "TABLE") {
            items += condensedRowsItem
        }
        items += previewPopupsItem
        if (mode == "GRID") {
            items += SeparatorMenuItem()
            items += tileSizeItem
        }
        viewOptionsMenu.items.setAll(items)
    }

    private fun buildSelectionBar(): Region {
        val canPauseSelection = postsController.canPauseSelectionProperty
        val selectedLabel = Label().apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
            textProperty().bind(selectionLabelText)
            maxWidth = 320.0
            textOverrun = OverrunStyle.ELLIPSIS
        }
        val singleSelection = Bindings.createBooleanBinding(
            { postsController.selectedPosts.size == 1 },
            postsController.selectedPosts,
        )
        val multipleSelection = Bindings.createBooleanBinding(
            { postsController.selectedPosts.size > 1 },
            postsController.selectedPosts,
        )

        fun selectionButton(
            text: String,
            feather: Feather,
            tooltipText: String,
            action: () -> Unit,
        ): Button {
            val icon = FontIcon.of(feather).apply { iconSize = 14 }
            return Button(text, iconGraphic(icon)).apply {
                addClass(Styles.SMALL, "vripper-selection-action")
                contentDisplay = ContentDisplay.LEFT
                graphicTextGap = 6.0
                alignment = Pos.CENTER
                tooltip(tooltipText)
                setOnAction { action() }
            }
        }

        val toggleIcon = FontIcon.of(if (canPauseSelection.get()) Feather.PAUSE else Feather.PLAY).apply {
            iconSize = 14
        }
        val toggleButton = Button("", iconGraphic(toggleIcon)).apply {
            addClass(Styles.SMALL, "vripper-selection-action")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip(
                if (canPauseSelection.get()) "Pause selected downloads" else "Start selected downloads"
            )
            setOnAction {
                if (canPauseSelection.get()) postsController.stopSelected() else postsController.startSelected()
            }
            textProperty().bind(
                Bindings.createStringBinding(
                    { if (canPauseSelection.get()) "Pause" else "Start" },
                    canPauseSelection,
                )
            )
            canPauseSelection.addListener { _, _, pause ->
                toggleIcon.iconCode = if (pause) Feather.PAUSE else Feather.PLAY
                tooltip = Tooltip(
                    if (pause) "Pause selected downloads" else "Start selected downloads"
                )
            }
        }
        val openFolder = selectionButton(
            "Open folder",
            Feather.FOLDER,
            "Open the selected post's folder",
        ) {
            postsController.openFolderSelected()
        }.apply {
            visibleProperty().bind(
                Bindings.and(widgetsController.currentSettings.localSessionProperty, singleSelection)
            )
            managedProperty().bind(visibleProperty())
        }
        val rename = selectionButton(
            "Rename",
            Feather.EDIT,
            "Rename the selected post",
        ) {
            postsController.renameSelected()
        }.apply {
            visibleProperty().bind(singleSelection)
            managedProperty().bind(visibleProperty())
        }
        val autoRename = selectionButton(
            "Auto rename",
            Feather.EDIT,
            "Review and auto rename selected posts from the first post title",
        ) {
            postsController.bulkRenameSelected()
        }.apply {
            visibleProperty().bind(multipleSelection)
            managedProperty().bind(visibleProperty())
        }
        val remove = Button("Remove", iconGraphic(FontIcon.of(Feather.TRASH).apply { iconSize = 14 })).apply {
            addClass(Styles.SMALL, "vripper-selection-action", "vripper-selection-remove")
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            tooltip("Remove selected posts")
            setOnAction { postsController.deleteSelected() }
        }
        val clear = Button("", iconGraphic(FontIcon.of(Feather.X).apply { iconSize = 14 })).apply {
            addClass(Styles.FLAT, "vripper-selection-clear")
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            tooltip("Clear selection")
            setOnAction { clearSelection() }
        }
        return HBox().apply {
            maxWidth = Region.USE_PREF_SIZE
            maxHeight = Region.USE_PREF_SIZE
            styleClass.add("vripper-selection-bar")
            children.addAll(
                selectedLabel,
                toggleButton,
                openFolder,
                rename,
                autoRename,
                remove,
                clear,
            )
        }
    }

    private fun bindSelectionObservers() {
        postsController.selectedPosts.addListener(ListChangeListener {
            updateSelectionLabel()
        })
        postsController.activePostProperty.onChange { post ->
            observeActivePost(post)
            updateSelectionLabel()
        }
        observeActivePost(postsController.activePost)
        updateSelectionLabel()
    }

    private fun observeActivePost(post: PostModel?) {
        if (observedActivePost === post) return
        observedActivePost?.titleProperty?.removeListener(activePostDetailListener)
        observedActivePost?.folderNameProperty?.removeListener(activePostDetailListener)
        observedActivePost = post
        post?.titleProperty?.addListener(activePostDetailListener)
        post?.folderNameProperty?.addListener(activePostDetailListener)
    }

    private fun updateSelectionLabel() {
        val selected = postsController.selectedPosts
        selectionLabelText.set(
            when (selected.size) {
                0 -> ""
                1 -> {
                    val title = postsController.activePost
                        ?.let { it.title.ifBlank { it.folderName } }
                        .orEmpty()
                    buildString {
                        append("1 selected")
                        if (title.isNotBlank()) append(" · ").append(title)
                    }
                }

                else -> "${selected.size} selected"
            }
        )
    }

    private fun openAddLinks() {
        find<AddLinksFragment>().apply {
            input.clear()
        }.openModal()
    }

    private fun showInspector(visible: Boolean) {
        if (visible) {
            if (!root.items.contains(postInfoView.root)) {
                root.items.add(postInfoView.root)
            }
            postInfoView.setPostId(postsController.activePost?.id, postsController.activePost)
            runLater {
                root.setDividerPositions(widgetsController.currentSettings.infoPanelDividerPosition)
            }
        } else {
            postInfoView.setPostId(null)
            root.items.remove(postInfoView.root)
        }
    }

    private fun clearSelection() {
        when {
            tableFragment.root.isVisible -> tableFragment.clearSelection()
            listFragment.root.isVisible -> listFragment.clearSelection()
            gridFragment.root.isVisible -> gridFragment.clearSelection()
        }
    }

    private fun setMode(mode: String, persist: Boolean = true) {
        val normalized = when (mode) {
            "LIST", "GRID" -> mode
            else -> "TABLE"
        }
        val tableMode = normalized == "TABLE"
        val listMode = normalized == "LIST"
        val gridMode = normalized == "GRID"
        tableToggle.isSelected = tableMode
        listToggle.isSelected = listMode
        gridToggle.isSelected = gridMode
        tableFragment.root.isVisible = tableMode
        tableFragment.root.isManaged = tableMode
        listFragment.root.isVisible = listMode
        listFragment.root.isManaged = listMode
        gridFragment.root.isVisible = gridMode
        gridFragment.root.isManaged = gridMode
        if (persist) {
            widgetsController.currentSettings.postsViewMode = normalized
        }
        updateViewOptions(normalized)
        when {
            gridMode -> gridFragment.syncSelectionFromController()
            listMode -> listFragment.syncSelectionFromController()
            else -> tableFragment.syncSelectionFromController()
        }
    }
}
