package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.animation.FadeTransition
import javafx.animation.PauseTransition
import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.value.ChangeListener
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.image.Image
import javafx.scene.input.*
import javafx.scene.layout.*
import javafx.scene.text.TextAlignment
import javafx.stage.Stage
import javafx.util.Duration
import kotlinx.coroutines.*
import me.vripper.entities.Status
import me.vripper.endpoint.getOrNull
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.components.withIconColor
import me.vripper.gui.controller.ImageController
import me.vripper.gui.controller.PostController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.FX
import me.vripper.gui.fx.Fragment
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.runLater
import me.vripper.gui.model.ImageModel
import me.vripper.gui.model.settings.ImageViewerSettingsModel
import me.vripper.gui.utils.AppEndpointManager
import me.vripper.gui.utils.ImageDecodeUtils
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.WidgetSettings
import me.vripper.utilities.LoggerDelegate
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/** Aggregate in-memory cache usage of the open Post windows. */
data class WorkspaceCacheStats(
    val windows: Int = 0,
    val decodedFrames: Int = 0,
    val decodedBytes: Long = 0L,
    val decodedLimitBytes: Long = 0L,
    val thumbnailCount: Int = 0,
    val thumbnailBytes: Long = 0L,
)

class PostWorkspaceFragment : Fragment("Post window") {

    val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val sources: List<ImageSource> by param()
    val initialIndex: Int by param()

    // Opened from the post list: start on Photos instead of Viewer.
    val startInPhotos: Boolean by param(false)

    // Used by the refresh action to re-query the current download state.
    private val imageController: ImageController by inject()
    private val postController: PostController by inject()
    private val widgetsController: WidgetsController by inject()
    private val logger by LoggerDelegate()

    // Shared live state for this post, consumed by the filmstrip and Photos mode.
    private val workspaceState: PostWorkspaceState? = sources.firstOrNull()
        ?.postEntityId
        ?.takeIf { it >= 0 }
        ?.let { PostWorkspaceState(it, imageController, postController) }

    private val indexProperty = SimpleIntegerProperty(
        initialIndex.coerceIn(0, (sources.size - 1).coerceAtLeast(0))
    )

    // True while the thumbnail grid is shown; drives the status bar labels.
    private val browseModeProperty = SimpleBooleanProperty(false)

    // Window size/position persistence and restore.
    private val windowGeometry = WindowGeometryController(
        primaryStage = { FX.primaryStage },
        settings = { widgetsController.currentSettings.workspaceSettingsModel },
        persist = { WidgetSettings.update(widgetsController.currentSettings) }
    )

    // The image display surface (nodes + minimap) is owned by this component;
    // the fields below alias the nodes it builds so the view logic can use them
    // directly.
    private val canvas = ImageCanvasPane()
    private val imageView = canvas.imageView

    // Client-side viewer preferences (memory bounds and preloading).
    private val viewerSettings = WidgetSettings.loadSettings().imageViewerSettings

    // Owns the encoded-byte fetch, decoded-frame cache and speculative preloads.
    private val pipeline = ImageLoadPipeline(
        sources = sources,
        viewerSettings = viewerSettings,
        currentIndex = { indexProperty.get() },
        requestToken = { latestRequest }
    )

    // Deep-zoom state machine for the currently displayed image.
    private val deepZoom: DeepZoomController = DeepZoomController(
        pipeline = pipeline,
        scope = coroutineScope,
        imageView = imageView,
        currentIndex = { indexProperty.get() },
        missingPlaceholder = { missingPlaceholder },
        desiredDisplayScale = { viewZoom.desiredDisplayScale() },
        windowReady = { root.width > 1.0 && root.height > 1.0 },
        hasSources = { sources.isNotEmpty() },
        onDeepImageApplied = { viewZoom.applyZoom() }
    )

    // Zoom/fit/minimap presentation state for the view mode.
    private val viewZoom: ViewZoomController = ViewZoomController(
        canvas = canvas,
        pipeline = pipeline,
        currentIndex = { indexProperty.get() },
        missingPlaceholder = { missingPlaceholder },
        availableSize = {
            val toolbarH = if (toolbar.isVisible) toolbar.layoutBounds.height else 0.0
            val statusH = if (statusBar.isVisible) statusBar.layoutBounds.height else 0.0
            val filmstripH = if (filmstrip.root.isVisible && filmstrip.root.isManaged) {
                ViewFilmstrip.HEIGHT
            } else {
                0.0
            }
            (root.width - SCROLLBAR_ALLOWANCE) to
                    (root.height - toolbarH - statusH - filmstripH - SCROLLBAR_ALLOWANCE)
        },
        outputScale = { root.scene?.window?.outputScaleX?.takeIf { it > 0.0 } ?: 1.0 },
        maxZoom = MAX_ZOOM,
        onZoomControls = { z, f ->
            // While browsing, the slider drives the thumbnail size; an async
            // image decode must not push the view zoom back into it.
            if (!browseMode) updateZoomDisplay(z, f)
        },
        onTitleRefresh = { refreshTitle() },
        onZoomApplied = { immediate ->
            deepZoom.update(immediate)
            canvas.refreshMinimapViewport()
            refreshStatusBar()
        }
    )

    private val infoPanel = ViewInfoPanel { setInfoVisible(false) }

    // Filmstrip lives under the canvas while Viewer mode is active. It reuses
    // the same download-state semantics as the Photos tiles.
    private val filmstrip = ViewFilmstrip(
        sources = sources,
        scope = coroutineScope,
        workspaceState = workspaceState,
        onSelect = { sourceIndex ->
            if (sourceIndex == indexProperty.get() && imageView.image === missingPlaceholder) {
                reloadCurrent()
            } else {
                navigateTo(sourceIndex)
            }
        },
        onModelUpdated = { source, model -> onSourceModelUpdated(source, model) },
    )
    private val viewColumn = VBox(canvas.centerStack, filmstrip.root).apply {
        VBox.setVgrow(canvas.centerStack, Priority.ALWAYS)
    }
    private val viewArea = StackPane(viewColumn, infoPanel.node).apply {
        StackPane.setAlignment(infoPanel.node, Pos.TOP_RIGHT)
        StackPane.setMargin(infoPanel.node, Insets(12.0, 12.0, 0.0, 0.0))
    }
    private val recoveryUi = buildRecoveryUi()

    private var toolbar: HBox
    private val scrollPane = canvas.scrollPane
    private var zoomSlider: Slider
    private var zoomOutButton: Button
    private var zoomInButton: Button
    private var zoomReadout: Label
    private var fitButton: ToggleButton
    private var fillButton: ToggleButton
    private var viewControls: HBox
    private var viewSpacer: Region
    private var positionLabel: Label
    private var filmstripToggle: ToggleButton
    private var infoToggle: ToggleButton
    private var fullscreenButton: Button
    private var hintLabel: Label
    private var statusFileNameLabel: Label
    private var statusFactsLabel: Label
    private var statusSummaryLabel: Label
    private var statusHintsLabel: Label
    private var statusViewBox: HBox
    private var statusLeftStack: StackPane
    private var sourceLabel: Label
    private var statusBar: VBox
    private var progressBar: ProgressBar
    private var postTitle = ""
    private var recoveryWasDownloaded = false
    private var attachedStage: Stage? = null
    private var chromeHidden = false
    private var pointerNearEdge = false
    private var fullscreenActive = false
    private var expectingFullscreenExit = false
    private var nativeFullscreenExitAt = Long.MIN_VALUE
    private val fullscreenHideTransition = PauseTransition(Duration.millis(1600.0)).apply {
        setOnFinished {
            if (attachedStage?.isFullScreen == true && !pointerNearEdge) {
                setChromeHidden(true)
            }
        }
    }
    private val fullScreenListener = ChangeListener<Boolean> { _, _, isFullscreen ->
        onFullScreenChanged(isFullscreen)
    }
    private val filmstripSettingListener = ChangeListener<Boolean> { _, _, visible ->
        filmstripToggle.isSelected = visible
        updateFilmstripVisibility()
    }
    private val wheelBehaviorListener = ChangeListener<String> { _, _, _ ->
        updateHintText()
    }

    private data class RecoveryUi(
        val card: VBox,
        val iconBox: StackPane,
        val icon: FontIcon,
        val title: Label,
        val body: Label,
        val retryButton: Button,
        val nextButton: Button,
        val photosButton: Button,
    )

    private data class SourcePresentation(
        val icon: Feather,
        val text: String,
        val explanation: String,
    )

    // Photos mode: a read-only details panel plus a virtualized grid or a
    // table of every image. Double-clicking an entry switches back to Viewer
    // mode focused on that image. Built lazily on first use.
    private var viewToggle: ToggleButton
    private var browseToggle: ToggleButton
    private var browseSlot: HBox? = null
    private var browseSeparator: Region? = null
    private var workspacePane: PostWorkspacePane? = null
    private var browseMode = false
    private var browseSummary = ""

    // Guards the zoom slider against feedback loops while it is updated
    // programmatically.
    private var updatingZoomControls = false

    // Sentinel for "no image available"; the single instance is owned by the
    // pipeline so identity comparisons stay valid.
    private val missingPlaceholder: Image get() = pipeline.missingPlaceholder

    private var navigationJob: Job? = null
    private var latestRequest = 0

    // Index an in-flight navigation is loading, or -1 when nothing is loading.
    // A resize rebuild must reload this index rather than the still-displayed
    // previous one, otherwise enlarging the window mid-navigation would cancel
    // the navigation and bring the old image back.
    private var navigationTarget = -1

    // Set once an image has actually been displayed. Resize rebuilds are gated
    // on this so they cannot race the initial load (whose target is not settled
    // until the first layout pass).
    private var imageShown = false

    // Debounce so a continuous resize does not trigger a reload on every frame.
    private val resizeDebounce = PauseTransition(Duration.millis(250.0)).apply {
        setOnFinished { rebuildCacheForCurrentSize() }
    }

    // Show the loading bar only if a load takes longer than this, so quick loads
    // (cached images) never flash it.
    private val loadingDebounce = PauseTransition(Duration.millis(300.0)).apply {
        setOnFinished { showLoadingBar() }
    }

    override val root = BorderPane().apply {
        center = viewArea
        BorderPane.setAlignment(viewArea, Pos.CENTER)

        fun toolSeparator() = Region().apply {
            addClass("vripper-tool-sep")
        }

        fun segmentedBox(buttons: List<ToggleButton>): HBox {
            val group = ToggleGroup()
            buttons.forEachIndexed { index, button ->
                button.toggleGroup = group
                button.addClass("vripper-seg-btn")
                if (index == 0) button.addClass("vripper-seg-first")
                if (index == buttons.lastIndex) button.addClass("vripper-seg-last")
                button.minWidth = Region.USE_PREF_SIZE
                button.minHeight = 26.0
                button.prefHeight = 26.0
                button.maxHeight = 26.0
                button.contentDisplay = ContentDisplay.LEFT
                button.graphicTextGap = 5.0
            }
            return HBox().apply {
                addClass("vripper-seg")
                alignment = Pos.CENTER_LEFT
                buttons.forEachIndexed { index, button ->
                    if (index > 0) {
                        children += Region().apply { addClass("vripper-seg-divider") }
                    }
                    children += button
                }
            }
        }

        fun modeToggle(text: String, feather: Feather, tooltipText: String, action: () -> Unit) =
            ToggleButton(text, iconGraphic(FontIcon.of(feather).apply { iconSize = 14 })).apply {
                addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
                tooltip = Tooltip(tooltipText)
                setOnAction {
                    if (!isSelected) {
                        isSelected = true
                    } else {
                        action()
                    }
                }
            }

        browseToggle = modeToggle(
            "Photos",
            Feather.GRID,
            "Photos: details and all images",
        ) { setMode(browse = true) }
        viewToggle = modeToggle(
            "Viewer",
            Feather.EYE,
            "Single-image viewer",
        ) { setMode(browse = false) }.apply { isSelected = true }
        val modeBox = segmentedBox(listOf(browseToggle, viewToggle))

        fun iconButton(feather: Feather, tooltipText: String, action: () -> Unit) =
            Button("", iconGraphic(FontIcon.of(feather).apply { iconSize = 14 })).apply {
                addClass("vripper-icon-btn")
                tooltip = Tooltip(tooltipText)
                setOnAction { action() }
            }

        val prevButton = iconButton(Feather.ARROW_LEFT, "Previous image [Left]") { navigate(-1) }
        val nextButton = iconButton(Feather.ARROW_RIGHT, "Next image [Right]") { navigate(1) }

        positionLabel = Label().apply {
            addClass("vripper-pos-chip", Typography.CAPTION, Typography.WEIGHT_SEMIBOLD)
            alignment = Pos.CENTER
            minWidth = Region.USE_PREF_SIZE
            maxWidth = Region.USE_PREF_SIZE
        }

        zoomOutButton = iconButton(Feather.ZOOM_OUT, "Zoom out [−]") { zoomOut() }
        zoomSlider = Slider(viewZoom.fitZoom * 100.0, MAX_ZOOM * 100.0, viewZoom.zoom * 100.0).apply {
            addClass("vripper-zoom-slider")
            minWidth = 64.0
            prefWidth = 112.0
            maxWidth = 112.0
            blockIncrement = 10.0
        }
        zoomReadout = Label().apply {
            addClass("vripper-zoom-readout", Typography.CAPTION, Typography.WEIGHT_BOLD)
            alignment = Pos.CENTER_RIGHT
            text = "${(viewZoom.zoom * 100.0).roundToInt()}%"
        }
        zoomInButton = iconButton(Feather.ZOOM_IN, "Zoom in [+]") { zoomIn() }
        val zoomBox = HBox(4.0, zoomOutButton, zoomSlider, zoomReadout, zoomInButton).apply {
            addClass("vripper-zoom-group")
            alignment = Pos.CENTER
        }

        fitButton = ToggleButton("Fit").apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
            tooltip = Tooltip("Fit to window [0]")
            setOnAction { viewZoom.setZoom(viewZoom.fitZoom) }
        }
        fillButton = ToggleButton("100%").apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
            tooltip = Tooltip("Actual size (100%)")
            setOnAction { viewZoom.setZoom(1.0) }
        }
        val presetBox = segmentedBox(listOf(fitButton, fillButton))

        filmstripToggle = ToggleButton(
            "Filmstrip",
            iconGraphic(FontIcon.of(Feather.FILM).apply { iconSize = 14 }),
        ).apply {
            addClass("vripper-film-toggle", Typography.META, Typography.WEIGHT_SEMIBOLD)
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 5.0
            minWidth = Region.USE_PREF_SIZE
            isSelected = widgetsController.currentSettings.imageViewerSettingsModel.filmstripVisible
            tooltip = Tooltip("Show or hide the image filmstrip")
            setOnAction {
                widgetsController.currentSettings.imageViewerSettingsModel.filmstripVisible = isSelected
                WidgetSettings.update(widgetsController.currentSettings)
                updateFilmstripVisibility()
            }
        }
        infoToggle = ToggleButton("", iconGraphic(FontIcon.of(Feather.INFO).apply { iconSize = 14 })).apply {
            addClass("vripper-icon-btn")
            tooltip = Tooltip("Image info [I]")
            setOnAction { setInfoVisible(isSelected) }
        }
        fullscreenButton = Button(
            "",
            iconGraphic(FontIcon.of(Feather.MAXIMIZE).apply { iconSize = 14 }),
        ).apply {
            addClass("vripper-icon-btn")
            tooltip = Tooltip("Fullscreen [F11]")
            setOnAction { toggleFullScreen() }
        }

        viewControls = HBox(
            8.0,
            zoomBox,
            presetBox,
            toolSeparator(),
            filmstripToggle,
            infoToggle,
            fullscreenButton,
        ).apply {
            alignment = Pos.CENTER_LEFT
        }
        viewSpacer = Region().apply {
            minWidth = 0.0
            HBox.setHgrow(this, Priority.ALWAYS)
        }

        val slotSeparator = toolSeparator()
        browseSeparator = slotSeparator
        val slot = HBox(8.0, slotSeparator).apply {
            alignment = Pos.CENTER_LEFT
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
            isVisible = false
            isManaged = false
        }
        browseSlot = slot

        toolbar = HBox(8.0).apply {
            addClass("vripper-cmd-bar")
            alignment = Pos.CENTER_LEFT
            children.addAll(
                modeBox,
                toolSeparator(),
                HBox(2.0, prevButton, positionLabel, nextButton).apply {
                    alignment = Pos.CENTER_LEFT
                },
                slot,
                viewSpacer,
                viewControls,
            )
        }
        top = toolbar

        hintLabel = Label().apply {
            addClass(Typography.CAPTION, "vripper-hint-pill")
            isMouseTransparent = true
        }
        updateHintText()
        canvas.centerStack.children.add(hintLabel)
        StackPane.setAlignment(hintLabel, Pos.BOTTOM_LEFT)
        StackPane.setMargin(hintLabel, Insets(0.0, 0.0, 10.0, 12.0))

        statusFileNameLabel = Label().apply {
            addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD)
            minWidth = 0.0
            maxWidth = 260.0
            textOverrun = OverrunStyle.ELLIPSIS
        }
        statusFactsLabel = Label().apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            textOverrun = OverrunStyle.ELLIPSIS
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        statusViewBox = HBox(6.0, statusFileNameLabel, statusFactsLabel).apply {
            alignment = Pos.CENTER_LEFT
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
        }
        statusSummaryLabel = Label().apply {
            addClass(Typography.CAPTION)
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            textOverrun = OverrunStyle.ELLIPSIS
            isVisible = false
            isManaged = false
        }
        statusLeftStack = StackPane(statusViewBox, statusSummaryLabel).apply {
            alignment = Pos.CENTER_LEFT
            StackPane.setAlignment(statusViewBox, Pos.CENTER_LEFT)
            StackPane.setAlignment(statusSummaryLabel, Pos.CENTER_LEFT)
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        statusHintsLabel = Label(VIEW_HINTS).apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            minWidth = Region.USE_PREF_SIZE
            maxWidth = Region.USE_PREF_SIZE
        }
        sourceLabel = Label().apply {
            addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD, "vripper-source-chip")
            minWidth = Region.USE_PREF_SIZE
            maxWidth = Region.USE_PREF_SIZE
            contentDisplay = ContentDisplay.LEFT
        }
        val statusRight = HBox(8.0, statusHintsLabel, sourceLabel).apply {
            alignment = Pos.CENTER_RIGHT
            minWidth = Region.USE_PREF_SIZE
        }
        val bar = HBox(10.0, statusLeftStack, statusRight).apply {
            addClass("vripper-status-row")
        }
        bar.widthProperty().addListener { _, _, width ->
            val showHints = width.toDouble() >= HINTS_MIN_BAR_WIDTH
            statusHintsLabel.isVisible = showHints
            statusHintsLabel.isManaged = showHints
        }
        // Thin indeterminate bar pinned to the very bottom of the window (below
        // the status info), shown only while an image is taking a while to load
        // (not for quick loads). Its 3px height is always reserved so
        // showing/hiding it never resizes the viewer.
        progressBar = ProgressBar().apply {
            addClass("vripper-loading-strip")
            isVisible = false
            // Stretch to the window width, but keep the *preferred* width
            // finite: a MAX_VALUE pref width propagates up through the VBox and
            // BorderPane and makes the whole scene prefer an unbounded width,
            // which sizes the viewer stage to the full display width.
            maxWidth = Double.MAX_VALUE
            minHeight = 3.0
            prefHeight = 3.0
            maxHeight = 3.0
        }
        val bottomBar = VBox(bar, progressBar).apply {
            addClass("vripper-status-bar")
        }
        bottom = bottomBar
        statusBar = bottomBar

        zoomSlider.valueProperty().addListener { _, _, value ->
            if (updatingZoomControls || browseMode) return@addListener
            viewZoom.setZoom(value.toDouble() / 100.0)
        }

        // Re-evaluate whenever container size or chrome size changes.
        layoutBoundsProperty().addListener { _, _, _ -> scheduleResize() }
        toolbar.layoutBoundsProperty().addListener { _, _, _ -> scheduleResize() }
        statusBar.layoutBoundsProperty().addListener { _, _, _ -> scheduleResize() }
        filmstrip.root.layoutBoundsProperty().addListener { _, _, _ -> scheduleResize() }

        // Re-evaluate whenever the image changes (so it works on prev/next)
        imageView.imageProperty().addListener { _, _, _ -> scheduleResize() }

        // Keep the minimap viewport box in sync while panning/zooming.
        scrollPane.hvalueProperty().addListener { _, _, _ -> viewZoom.refreshMinimapViewport() }
        scrollPane.vvalueProperty().addListener { _, _, _ -> viewZoom.refreshMinimapViewport() }
        scrollPane.viewportBoundsProperty().addListener { _, _, _ -> viewZoom.refreshMinimapViewport() }
        imageView.boundsInParentProperty().addListener { _, _, _ -> viewZoom.refreshMinimapViewport() }

        indexProperty.addListener { _, _, newIndex ->
            updatePositionLabel()
            filmstrip.setActive(newIndex.toInt())
            updateHintVisibility()
        }

        isFocusTraversable = true

        // Keyboard shortcuts (captured before child controls handle them). The
        // navigation and zoom shortcuts dispatch to the active mode: the image
        // viewer, or the thumbnail grid while browsing.
        addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            when (event.code) {
                KeyCode.LEFT -> {
                    navigate(-1)
                    event.consume()
                }

                KeyCode.RIGHT -> {
                    navigate(1)
                    event.consume()
                }

                KeyCode.HOME -> {
                    selectIndex(0)
                    event.consume()
                }

                KeyCode.END -> {
                    if (sources.isNotEmpty()) selectIndex(sources.size - 1)
                    event.consume()
                }

                KeyCode.PLUS, KeyCode.ADD, KeyCode.EQUALS -> {
                    zoomIn()
                    event.consume()
                }

                KeyCode.MINUS, KeyCode.SUBTRACT -> {
                    zoomOut()
                    event.consume()
                }

                KeyCode.DIGIT0 -> {
                    if (browseMode) setThumbSize(PostWorkspacePane.THUMB_SIZE) else viewZoom.setZoom(viewZoom.fitZoom)
                    event.consume()
                }

                KeyCode.ENTER -> {
                    if (browseMode) {
                        workspacePane?.activateSelected()
                        event.consume()
                    }
                }

                KeyCode.SLASH -> {
                    if (browseMode && scene?.focusOwner !is TextInputControl) {
                        workspacePane?.focusSearch()
                        event.consume()
                    }
                }

                KeyCode.I -> {
                    if (!browseMode) {
                        setInfoVisible(!infoPanel.isShown)
                        event.consume()
                    }
                }

                KeyCode.F11 -> {
                    if (!browseMode) {
                        toggleFullScreen()
                        event.consume()
                    }
                }

                else -> {}
            }
        }

        // Scroll wheel / trackpad over the image. In the default Zoom mode,
        // wheel zooms around the pointer and Shift+wheel (or horizontal
        // scrolling) browses; in Navigate mode the wheel browses previous/next.
        // Gestures over the chrome and the filmstrip are left to those controls.
        addEventFilter(ScrollEvent.SCROLL) { event ->
            if (browseMode) return@addEventFilter
            if (isWithin(event.target, toolbar) ||
                isWithin(event.target, statusBar) ||
                isWithin(event.target, filmstrip.root) ||
                isWithin(event.target, infoPanel.node)
            ) return@addEventFilter

            if (!wheelZooms()) {
                val delta = event.deltaY.takeIf { it != 0.0 } ?: event.deltaX
                when {
                    delta > 0 -> navigate(-1)
                    delta < 0 -> navigate(1)
                }
                event.consume()
                return@addEventFilter
            }

            val horizontal = abs(event.deltaX) > abs(event.deltaY)
            if (event.isShiftDown || horizontal) {
                val delta = if (event.isShiftDown) {
                    event.deltaY.takeIf { it != 0.0 } ?: event.deltaX
                } else {
                    event.deltaX
                }
                when {
                    delta > 0 -> navigate(-1)
                    delta < 0 -> navigate(1)
                }
            } else if (event.deltaY != 0.0) {
                val factor = exp(event.deltaY * WHEEL_ZOOM_SENSITIVITY).coerceIn(0.5, 2.0)
                viewZoom.setZoomAt(viewZoom.zoom * factor, event.sceneX, event.sceneY)
            }
            event.consume()
        }

        // Double-click toggles between fit and actual size (100%).
        scrollPane.addEventFilter(MouseEvent.MOUSE_CLICKED) { event ->
            if (browseMode || event.button != MouseButton.PRIMARY || event.clickCount != 2) return@addEventFilter
            if (imageView.image == null || imageView.image === missingPlaceholder) return@addEventFilter
            if (viewZoom.isAtFit()) viewZoom.setZoom(1.0) else viewZoom.setZoom(viewZoom.fitZoom)
            event.consume()
        }

        // In fullscreen the chrome hides until the pointer touches the top or
        // bottom edge; leaving the edge hides it again after a short pause.
        addEventFilter(MouseEvent.MOUSE_MOVED) { event ->
            val stage = attachedStage
            if (stage?.isFullScreen != true) return@addEventFilter
            val height = scene?.height ?: layoutBounds.height
            val nearEdge = event.sceneY <= EDGE_REVEAL || event.sceneY >= height - EDGE_REVEAL
            if (nearEdge) {
                pointerNearEdge = true
                fullscreenHideTransition.stop()
                if (chromeHidden) setChromeHidden(false)
            } else if (pointerNearEdge) {
                pointerNearEdge = false
                if (!chromeHidden) fullscreenHideTransition.playFromStart()
            }
        }

        // Stop speculative preloading while the user is dragging (panning), so a
        // background decode/download cannot steal CPU from the render thread and
        // make panning stutter. Preloading resumes on release.
        scrollPane.addEventFilter(MouseEvent.MOUSE_PRESSED) { suspendPreloads() }
        scrollPane.addEventFilter(MouseEvent.MOUSE_RELEASED) { resumePreloads() }

        updatePositionLabel()
        filmstrip.setActive(indexProperty.get())
        configureZoomControls(browse = false)
        updateHintVisibility()
    }

    private fun suspendPreloads() {
        // Let in-flight downloads finish instead of resetting their gRPC
        // streams; speculative decodes check this flag and are skipped.
        pipeline.suspendPreloads()
    }

    private fun resumePreloads() {
        pipeline.resumePreloads(indexProperty.get())
    }

    init {
        // Applied after `root` has been assigned: visibility changes schedule a
        // layout/fit refresh that reads the root pane.
        updateFilmstripVisibility()
        // The scene has not been laid out yet. Start from the default decode
        // size rather than the full display, which would keep every image
        // decoded at (e.g.) 4K even in a small window. The first layout pass
        // then raises the target and triggers a rebuild if the window is larger.
        pipeline.markBuiltForDefault(ImageLoadPipeline.DEFAULT_DECODE_SIZE)
        startLoading()
        val request = ++latestRequest
        // The caller's index may be stale (e.g. the image list changed between
        // opening the table row and creating the viewer).
        val startIndex = if (sources.isEmpty()) -1 else initialIndex.coerceIn(0, sources.lastIndex)
        navigationTarget = startIndex
        navigationJob = coroutineScope.launch {
            if (startIndex < 0) {
                runLater { stopLoading() }
                return@launch
            }
            try {
                val image = pipeline.loadImageFor(startIndex)
                runLater {
                    if (request != latestRequest) return@runLater
                    showImage(startIndex, image)
                    pipeline.preloadAround(startIndex)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("Failed to load the initial image", e)
                runLater {
                    if (request != latestRequest) return@runLater
                    imageShown = true
                    stopLoading()
                }
            }
        }
        workspaceState?.let { state ->
            state.postModel.addListener { _, _, model ->
                val loaded = model?.run { title.ifBlank { folderName } }.orEmpty()
                if (loaded.isNotBlank()) {
                    postTitle = loaded
                    if (browseMode) {
                        workspacePane?.let { pane ->
                            val postWindowTitle = pane.postWindowTitle()
                            if (title != postWindowTitle) title = postWindowTitle
                        }
                    } else {
                        refreshTitle()
                        refreshInfoPanel()
                    }
                }
            }
            state.start()
        }
        if (startInPhotos) {
            setMode(browse = true)
        }
    }

    private fun navigate(delta: Int) {
        if (sources.isEmpty()) return
        if (browseMode) {
            // While browsing, next/previous move the highlighted thumbnail
            // instead of loading an image.
            workspacePane?.selectRelative(delta)
            return
        }
        val newIndex = ((indexProperty.get() + delta) % sources.size + sources.size) % sources.size
        navigateTo(newIndex)
    }

    /**
     * Selects an absolute index: highlights the tile while browsing, or opens
     * the image in view mode otherwise.
     */
    private fun selectIndex(index: Int) {
        if (sources.isEmpty()) return
        if (browseMode) {
            workspacePane?.selectSourceIndex(index)
        } else {
            navigateTo(index)
        }
    }

    private fun navigateTo(newIndex: Int) {
        if (sources.isEmpty()) return
        if (newIndex == indexProperty.get()) return
        navigationTarget = newIndex
        deepZoom.reset()
        startLoading()
        val request = ++latestRequest
        // Cancel any in-flight navigation so a slow decode cannot overwrite a
        // newer selection (and so we do not hold several large bitmaps at once).
        navigationJob?.cancel()
        // Do not cancel the preload scope here: in-flight preloads are already
        // downloading from the server, and cancelling them resets the gRPC
        // stream mid-transfer. Queued preloads from older requests bail out on
        // latestRequest; running ones finish and warm the cache.
        // Decode straight at the current zoom (if zoomed in) so the new image is
        // sharp from the first frame rather than blurred-then-sharpened.
        // If the current image is at its fit zoom, the destination is re-fitted
        // as well. Passing that zoom as the required scale would force a
        // full-resolution decode when leaving a small image (whose fit zoom is
        // 1.0) for a much larger one, which then gets badly downscaled by
        // ImageView. A viewport-sized decode is enough for a fit display;
        // deep zoom still decodes a sharper copy if the user is zoomed in.
        val atFit = viewZoom.isAtFit()
        val minScale = if (atFit) 0.0 else viewZoom.desiredDisplayScale()
        navigationJob = coroutineScope.launch {
            val source = sources[newIndex]
            // A background download may have completed since the viewer opened;
            // fetch the file name if it was not known yet. Run it alongside the
            // image load so navigation is not delayed.
            val modelDeferred = if (source.fileName().isBlank()) {
                async { modelById(source.imageId) }
            } else {
                null
            }
            val image = pipeline.loadImageFor(newIndex, minScale = minScale)
            val model = modelDeferred?.await()
            if (!isActive) return@launch
            runLater {
                if (request != latestRequest) return@runLater
                if (model != null) applyModelState(model, source)
                showImage(newIndex, image, resetZoom = false, immediateDeepZoom = true)
            }
            pipeline.preloadAround(newIndex)
        }
    }

    /**
     * Opens [index] in view mode after selecting it in browse mode. The
     * previously displayed image is cleared immediately so it cannot linger
     * while the selected one is decoded and loaded.
     */
    private fun chooseFromBrowse(index: Int) {
        workspacePane?.let {
            it.browseIndex = index
        }
        setMode(browse = false)
        // The window may have been opened before this image finished
        // downloading; switching to the same index would otherwise keep the
        // "not downloaded yet" placeholder forever.
        if (index == indexProperty.get() && imageView.image === missingPlaceholder) {
            reloadCurrent()
        }
    }

    /**
     * Shows Photos and highlights [index], switching modes if the window is
     * currently displaying the single-image Viewer.
     */
    private fun showPhotos(index: Int) {
        if (sources.isEmpty()) return
        setMode(browse = true)
        workspacePane?.selectSourceIndex(index.coerceIn(0, sources.lastIndex))
    }

    /**
     * Shows the single-image Viewer at [index], leaving Photos first when that
     * is the mode currently displayed.
     */
    private fun showViewerAt(index: Int) {
        if (sources.isEmpty()) return
        val target = index.coerceIn(0, sources.lastIndex)
        if (browseMode) {
            // setMode(false) navigates to the browse selection itself.
            workspacePane?.browseIndex = target
            setMode(browse = false)
        } else if (target != indexProperty.get()) {
            navigateTo(target)
        }
        if (target == indexProperty.get() && imageView.image === missingPlaceholder) {
            reloadCurrent()
        }
    }

    /**
     * Switches between the single-image Viewer mode and the Photos (browse)
     * mode.
     */
    private fun setMode(browse: Boolean) {
        if (browseMode == browse) return
        browseMode = browse
        browseModeProperty.set(browse)
        viewToggle.isSelected = !browse
        browseToggle.isSelected = browse
        if (browse) {
            setInfoVisible(false)
            attachedStage?.let { stage ->
                if (stage.isFullScreen) setFullScreen(stage, false)
            }
            val pane = workspacePane ?: PostWorkspacePane(
                sources = sources,
                scope = coroutineScope,
                widgetsController = widgetsController,
                workspaceState = workspaceState,
                postController = postController,
                stage = currentStage!!,
                onActivate = { sourceIndex -> chooseFromBrowse(sourceIndex) },
                onLayoutChanged = {
                    if (browseMode) configureZoomControls(browse = true)
                },
                onThumbSizeChanged = {},
                onTitleChanged = { updatedTitle ->
                    if (browseMode && title != updatedTitle) title = updatedTitle
                },
                onSummaryChanged = { summary ->
                    browseSummary = summary
                    if (browseMode) statusSummaryLabel.text = summary
                }
            ).also { workspacePane = it }
            pane.selectSourceIndex(indexProperty.get().coerceIn(0, max(0, sources.size - 1)))
            viewZoom.hideMinimap()
            root.center = pane.root
            configureZoomControls(browse = true)
            configureStatusBar(browse = true)
            title = pane.postWindowTitle()
            updateHintVisibility()
        } else {
            val target = workspacePane?.browseIndex ?: indexProperty.get()
            root.center = viewArea
            configureZoomControls(browse = false)
            configureStatusBar(browse = false)
            if (target in sources.indices && target != indexProperty.get()) {
                imageView.image = null
                setRecoveryVisible(false)
                navigateTo(target)
                refreshTitle()
            } else if (imageView.image === missingPlaceholder &&
                sources.getOrNull(target)?.downloaded == true &&
                !recoveryWasDownloaded
            ) {
                // The download finished while Photos was open: reload the
                // file instead of keeping the stale "Not downloaded yet" card.
                reloadCurrent()
                refreshTitle()
            } else if (pipeline.targetOutgrewCache()) {
                // The window was enlarged while browsing and the rebuild was
                // deferred; re-decode now that an image is displayed again.
                rebuildCacheForCurrentSize()
                refreshTitle()
            } else {
                viewZoom.refreshMinimapSize()
                refreshTitle()
            }
            refreshStatusBar()
            updateHintVisibility()
            updateFilmstripVisibility()
        }
    }

    /**
     * The command bar shows the Viewer controls only in Viewer mode. In Photos
     * mode the browse controls (Grid/Table, search, Details) take their place;
     * tile sizing lives beside the status filters instead.
     */
    private fun configureZoomControls(browse: Boolean) {
        val showViewerControls = !browse
        listOf<Node>(viewControls, viewSpacer, positionLabel).forEach { control ->
            control.isVisible = showViewerControls
            control.isManaged = showViewerControls
        }
        browseSlot?.let { slot ->
            slot.isVisible = browse
            slot.isManaged = browse
            if (browse) {
                workspacePane?.let { pane ->
                    if (slot.children.lastOrNull() !== pane.commandControls) {
                        val separator = browseSeparator
                        if (separator != null) {
                            slot.children.setAll(separator, pane.commandControls)
                        } else {
                            slot.children.setAll(pane.commandControls)
                        }
                        HBox.setHgrow(pane.commandControls, Priority.ALWAYS)
                    }
                }
            }
        }
        if (!browse) {
            updateZoomDisplay(viewZoom.zoom, viewZoom.fitZoom)
        }
    }

    private fun zoomIn() {
        if (browseMode) {
            val pane = workspacePane ?: return
            pane.setThumbSize(pane.thumbSize * ZOOM_STEP)
        } else {
            viewZoom.zoomIn(ZOOM_STEP)
        }
    }

    private fun zoomOut() {
        if (browseMode) {
            val pane = workspacePane ?: return
            pane.setThumbSize(pane.thumbSize / ZOOM_STEP)
        } else {
            viewZoom.zoomOut(ZOOM_STEP)
        }
    }

    /**
     * Resizes the thumbnail tiles. Bounded so the grid stays usable, and kept
     * in sync with the zoom slider through the workspace pane callback.
     */
    private fun setThumbSize(newSize: Double) {
        workspacePane?.setThumbSize(newSize)
    }

    /**
     * Returns the current model for [imageId], preferring the shared live state
     * and falling back to a query before that state has loaded.
     */
    private suspend fun modelById(imageId: Long): ImageModel? {
        workspaceState?.imageById(imageId)?.let { return it }
        if (sources.isEmpty()) return null
        val postId = sources.first().postEntityId
        if (postId < 0) return null
        return imageController.findImages(postId)
            .getOrNull()
            ?.firstOrNull { it.id == imageId }
    }

    /**
     * Applies the refreshed backend state to a source (file name, thumbnail URL
     * and download flag).
     */
    private fun applyModelState(model: ImageModel, source: ImageSource) {
        source.updateFileName(model.filename)
        source.downloaded = model.status == Status.FINISHED.name
        if (source.thumbUrl.isEmpty() && model.thumbUrl.isNotEmpty()) {
            source.thumbUrl = model.thumbUrl
        }
    }

    /**
     * Reloads the currently displayed image even though the index has not
     * changed.
     */
    private fun reloadCurrent() {
        val index = indexProperty.get()
        if (index !in sources.indices) return
        // A refresh explicitly targets the displayed image, superseding any
        // navigation that was still loading.
        navigationTarget = index
        startLoading()
        val request = ++latestRequest
        navigationJob?.cancel()
        pipeline.cancelPreloads()
        val minScale = viewZoom.desiredDisplayScale()
        navigationJob = coroutineScope.launch {
            val image = pipeline.loadImageFor(index, minScale = minScale)
            if (!isActive) return@launch
            runLater {
                if (request != latestRequest) return@runLater
                showImage(index, image, animate = false, resetZoom = false)
            }
            pipeline.preloadAround(index)
        }
    }

    private fun showImage(
        index: Int,
        image: Image,
        animate: Boolean = true,
        resetZoom: Boolean = true,
        immediateDeepZoom: Boolean = false
    ) {
        stopLoading()
        imageShown = true
        navigationTarget = -1
        pipeline.pin(index)
        val displayed = deepZoom.displayedImage(index, image)
        imageView.image = displayed
        indexProperty.set(index)
        // Show a recovery card instead of a blank canvas, distinguishing "not
        // downloaded yet" from a downloaded file that has since been deleted,
        // moved or renamed.
        val missing = displayed === missingPlaceholder
        updateRecoveryCard(missing)
        viewZoom.refreshMinimapSize()
        // Title and zoom are refreshed once the display size is known.
        viewZoom.recomputeFit(resetToFit = resetZoom, immediateDeepZoom = immediateDeepZoom)

        if (!animate || !widgetsController.currentSettings.imageViewerSettingsModel.fadeAnimation) {
            imageView.opacity = 1.0
            return
        }

        imageView.opacity = 0.0
        FadeTransition(Duration.millis(120.0), imageView).apply {
            toValue = 1.0
            play()
        }
    }

    /**
     * Sets the Post window title from the current post. The image facts live in
     * the status bar and the zoom in the command bar instead.
     */
    private fun refreshTitle() {
        // While browsing, the title comes from the Photos pane.
        if (browseMode) return
        title = postTitle.ifBlank { "Post window" }
    }

    /**
     * Updates the bottom status bar with the current image's name, format,
     * dimensions and file size.
     */
    private fun refreshStatusBar() {
        if (browseMode) return
        refreshSourceLabel()
        refreshInfoPanel()
        val index = indexProperty.get()
        val fileName = sources.getOrNull(index)?.fileName().orEmpty()
        statusFileNameLabel.text = fileName
        val missing = imageView.image === missingPlaceholder
        if (fileName.isBlank() || missing) {
            // With no image there is nothing meaningful to report beyond the
            // name; the recovery card and source chip explain why.
            statusFactsLabel.text = ""
            statusFactsLabel.isVisible = false
            statusFactsLabel.isManaged = false
            return
        }
        val size = viewZoom.currentSourceSize()
        val dimensions = if (size != null && size.first > 0 && size.second > 0) {
            "${size.first} × ${size.second}"
        } else {
            "?"
        }
        val info = pipeline.encodedInfo(index)
        val format = info?.format ?: "?"
        val byteSize = info?.byteSize?.let { ImageDecodeUtils.formatSize(it) } ?: "?"
        statusFactsLabel.text = "· $format · $dimensions · $byteSize"
        statusFactsLabel.isVisible = true
        statusFactsLabel.isManaged = true
    }

    private fun configureStatusBar(browse: Boolean) {
        statusViewBox.isVisible = !browse
        statusViewBox.isManaged = !browse
        statusSummaryLabel.isVisible = browse
        statusSummaryLabel.isManaged = browse
        sourceLabel.isVisible = !browse
        sourceLabel.isManaged = !browse
        statusHintsLabel.text = if (browse) BROWSE_HINTS else VIEW_HINTS
        if (browse) statusSummaryLabel.text = browseSummary
    }

    private fun updatePositionLabel() {
        positionLabel.text = if (sources.isEmpty()) {
            "0 of 0"
        } else {
            "${indexProperty.get().coerceIn(0, sources.lastIndex) + 1} of ${sources.size}"
        }
    }

    private fun updateZoomDisplay(zoom: Double, fitZoom: Double) {
        updatingZoomControls = true
        zoomSlider.min = fitZoom * 100.0
        zoomSlider.max = MAX_ZOOM * 100.0
        zoomSlider.value = zoom * 100.0
        zoomReadout.text = "${(zoom * 100.0).roundToInt()}%"
        val atFit = abs(zoom - fitZoom) < 1e-6
        val actual = viewZoom.isActualSize()
        fitButton.isSelected = atFit
        fillButton.isSelected = !atFit && actual
        if (!fitButton.isSelected && !fillButton.isSelected) {
            fitButton.toggleGroup?.selectToggle(null)
        }
        updatingZoomControls = false
    }

    /**
     * Tells the user where the displayed pixels come from. The viewer only ever
     * reads the downloaded file (local disk or the server, streamed over gRPC);
     * the web-hosted image is never shown in view mode, only as a browse-mode
     * thumbnail.
     */
    private fun refreshSourceLabel() {
        val source = sources.getOrNull(indexProperty.get())
        val missing = imageView.image === missingPlaceholder
        val presentation = sourcePresentation(source, missing)
        if (sourceLabel.text != presentation.text) {
            sourceLabel.text = presentation.text
            val icon = FontIcon.of(presentation.icon).apply { iconSize = 12 }
            icon.withIconColor(
                if (missing && source?.downloaded == true) "-color-danger-emphasis" else null
            )
            sourceLabel.graphic = iconGraphic(icon)
        }
        if (sourceLabel.tooltip?.text != presentation.explanation) {
            sourceLabel.tooltip = Tooltip(presentation.explanation)
        }
    }

    private fun sourcePresentation(source: ImageSource?, missing: Boolean): SourcePresentation {
        // `downloaded` mirrors the persisted status: true means the download
        // completed at some point. If the bytes are nevertheless unavailable,
        // the file has been deleted or moved since then, which is a different
        // situation from "not downloaded yet".
        val wasDownloaded = source?.downloaded == true
        val local = AppEndpointManager.currentAppState() != GuiEventBus.RemoteSession
        val location = if (local) "on this computer" else "on the server"
        return when {
            missing && wasDownloaded -> SourcePresentation(
                Feather.ALERT_TRIANGLE,
                "Missing or moved",
                "This image was downloaded, but the file is no longer available $location. " +
                        "It may have been deleted, moved or renamed.",
            )

            missing -> SourcePresentation(
                Feather.CLOUD_OFF,
                "Not downloaded",
                "This image has not been downloaded yet, so there is no " +
                        "local or server copy to show. The web-hosted image is not used here.",
            )

            local -> SourcePresentation(
                Feather.HARD_DRIVE,
                "Downloaded · local",
                "Viewing the downloaded file stored on this computer, " +
                        "not the image hosted on the web.",
            )

            else -> SourcePresentation(
                Feather.SERVER,
                "Downloaded · server",
                "Viewing the file downloaded on the server and streamed " +
                        "over gRPC, not the image hosted on the web.",
            )
        }
    }

    private fun refreshInfoPanel() {
        if (!infoPanel.isShown) return
        val index = indexProperty.get()
        val source = sources.getOrNull(index)
        val missing = imageView.image === missingPlaceholder
        val presentation = sourcePresentation(source, missing)
        val size = if (missing) null else viewZoom.currentSourceSize()
        val dimensions = if (size != null && size.first > 0 && size.second > 0) {
            "${size.first} × ${size.second}"
        } else {
            "—"
        }
        val info = if (missing) null else pipeline.encodedInfo(index)
        val format = info?.format?.takeIf { it.isNotBlank() } ?: "—"
        val byteSize = info?.byteSize?.let { ImageDecodeUtils.formatSize(it) } ?: "—"
        infoPanel.update(
            ViewInfoData(
                fileName = source?.fileName().orEmpty(),
                postTitle = postTitle,
                position = if (sources.isEmpty()) {
                    "0 of 0"
                } else {
                    "${index.coerceIn(0, sources.lastIndex) + 1} of ${sources.size}"
                },
                dimensions = dimensions,
                format = format,
                size = byteSize,
                status = presentation.text,
                explanation = presentation.explanation,
            )
        )
    }

    private fun setInfoVisible(shown: Boolean) {
        infoPanel.setShown(shown)
        infoPanel.setDisplayed(shown)
        infoToggle.isSelected = shown
        if (shown) refreshInfoPanel()
    }

    private fun updateHintVisibility() {
        hintLabel.isVisible = !browseMode &&
                !chromeHidden &&
                imageView.image != null &&
                imageView.image !== missingPlaceholder
    }

    private fun updateHintText() {
        hintLabel.text = if (wheelZooms()) {
            "Scroll zoom · Drag pan · ← → browse"
        } else {
            "Scroll browse · Drag pan · ← → browse"
        }
    }

    private fun updateFilmstripVisibility() {
        val visible = widgetsController.currentSettings.imageViewerSettingsModel.filmstripVisible
        val shown = visible && !chromeHidden && !browseMode
        filmstrip.root.isVisible = shown
        filmstrip.root.isManaged = shown
        scheduleResize()
    }

    private fun nextDownloadedIndex(): Int? {
        if (sources.size <= 1) return null
        val current = indexProperty.get().coerceIn(0, sources.lastIndex)
        for (step in 1 until sources.size) {
            val candidate = (current + step) % sources.size
            if (sources[candidate].downloaded) return candidate
        }
        return null
    }

    private fun buildRecoveryUi(): RecoveryUi {
        val icon = FontIcon().apply { iconSize = 18 }
        val iconBox = StackPane(icon).apply {
            alignment = Pos.CENTER
            minWidth = 40.0
            prefWidth = 40.0
            maxWidth = 40.0
            minHeight = 40.0
            prefHeight = 40.0
            maxHeight = 40.0
            addClass("vripper-recovery-icon")
        }
        val title = Label().apply {
            addClass(Typography.HEADING)
            alignment = Pos.CENTER
            textAlignment = TextAlignment.CENTER
        }
        val body = Label().apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            isWrapText = true
            textAlignment = TextAlignment.LEFT
            maxWidth = Double.MAX_VALUE
        }

        fun actionButton(text: String, feather: Feather, primary: Boolean, action: () -> Unit) =
            Button(text, iconGraphic(FontIcon.of(feather).apply { iconSize = 13 })).apply {
                addClass(Styles.SMALL)
                if (primary) addClass(Styles.ACCENT)
                contentDisplay = ContentDisplay.LEFT
                graphicTextGap = 5.0
                maxWidth = Double.MAX_VALUE
                setOnAction { action() }
            }

        val retryButton = actionButton("Retry load", Feather.REFRESH_CW, true) {
            reloadCurrent()
        }
        val nextButton = actionButton("Next downloaded image", Feather.ARROW_RIGHT, true) {
            nextDownloadedIndex()?.let { navigateTo(it) }
        }
        val photosButton = actionButton("Open Photos", Feather.GRID, false) {
            showPhotos(indexProperty.get())
        }
        val actions = VBox(6.0, nextButton, retryButton, photosButton).apply {
            alignment = Pos.CENTER
            maxWidth = Double.MAX_VALUE
        }
        val card = VBox(8.0, iconBox, title, body, actions).apply {
            alignment = Pos.CENTER
            padding = Insets(16.0, 16.0, 14.0, 16.0)
            minWidth = 0.0
            prefWidth = 300.0
            maxWidth = 300.0
            // Keep the card sized to its content: the enclosing StackPane would
            // otherwise stretch it to the full height of the viewer. Leave
            // prefHeight computed (setting it to USE_PREF_SIZE would resolve to
            // 0 in Region.prefHeight and clip the wrapped message); pin only
            // min/max to the computed preferred height.
            minHeight = Region.USE_PREF_SIZE
            maxHeight = Region.USE_PREF_SIZE
            addClass("vripper-recovery")
            isVisible = false
            isManaged = false
        }
        canvas.centerStack.children.add(card)
        StackPane.setAlignment(card, Pos.CENTER)
        return RecoveryUi(card, iconBox, icon, title, body, retryButton, nextButton, photosButton)
    }

    private fun updateRecoveryCard(missing: Boolean) {
        if (!missing) {
            recoveryWasDownloaded = false
            setRecoveryVisible(false)
            return
        }
        val source = sources.getOrNull(indexProperty.get())
        val wasDownloaded = source?.downloaded == true
        recoveryWasDownloaded = wasDownloaded
        val local = AppEndpointManager.currentAppState() != GuiEventBus.RemoteSession
        val location = if (local) "on this computer" else "on the server"
        if (wasDownloaded) {
            recoveryUi.icon.iconCode = Feather.ALERT_TRIANGLE
            recoveryUi.icon.withIconColor("-color-danger-emphasis")
            recoveryUi.iconBox.styleClass.remove("vripper-recovery-icon-danger")
            recoveryUi.iconBox.styleClass.add("vripper-recovery-icon-danger")
            recoveryUi.title.text = "Missing or moved"
            recoveryUi.body.text = "Downloaded before, but no longer available $location. " +
                    "It may have been moved, renamed or deleted."
            setRecoveryButtonVisible(recoveryUi.retryButton, true)
            setRecoveryButtonVisible(recoveryUi.nextButton, false)
        } else {
            recoveryUi.icon.iconCode = Feather.CLOUD_OFF
            recoveryUi.icon.withIconColor("-color-accent-emphasis")
            recoveryUi.iconBox.styleClass.remove("vripper-recovery-icon-danger")
            recoveryUi.title.text = "Not downloaded yet"
            recoveryUi.body.text = "No local or server copy yet. Follow progress in Photos " +
                    "or jump to the next available image."
            setRecoveryButtonVisible(recoveryUi.retryButton, false)
            setRecoveryButtonVisible(recoveryUi.nextButton, nextDownloadedIndex() != null)
        }
        setRecoveryButtonVisible(recoveryUi.photosButton, true)
        setRecoveryVisible(true)
    }

    private fun setRecoveryButtonVisible(button: Button, visible: Boolean) {
        button.isVisible = visible
        button.isManaged = visible
    }

    private fun setRecoveryVisible(visible: Boolean) {
        recoveryUi.card.isVisible = visible
        recoveryUi.card.isManaged = visible
        updateHintVisibility()
    }

    private fun onSourceModelUpdated(source: ImageSource, model: ImageModel) {
        val isCurrent = sources.getOrNull(indexProperty.get()) === source
        if (isCurrent && !browseMode) {
            refreshStatusBar()
        }
        if (recoveryUi.card.isVisible && imageView.image === missingPlaceholder) {
            val becameAvailable = isCurrent && !browseMode && source.downloaded && !recoveryWasDownloaded
            if (becameAvailable) {
                // The download finished while this image was being viewed as
                // "Not downloaded yet": load the new file instead of leaving a
                // stale recovery card on screen.
                recoveryWasDownloaded = true
                reloadCurrent()
            } else if (!isCurrent || !browseMode) {
                updateRecoveryCard(true)
            }
        }
    }

    private fun onFullScreenChanged(isFullscreen: Boolean) {
        val wasFullscreen = fullscreenActive
        fullscreenActive = isFullscreen
        if (isFullscreen) {
            nativeFullscreenExitAt = Long.MIN_VALUE
            fullscreenHideTransition.stop()
            pointerNearEdge = false
            setChromeHidden(true)
        } else {
            if (wasFullscreen && !expectingFullscreenExit) {
                // Some window managers exit native fullscreen on Escape before
                // JavaFX delivers the key event. Remember that so the same Esc
                // press does not fall through to the window's close handler.
                nativeFullscreenExitAt = System.nanoTime()
            }
            expectingFullscreenExit = false
            fullscreenHideTransition.stop()
            pointerNearEdge = false
            setChromeHidden(false)
        }
        fullscreenButton.graphic = iconGraphic(
            FontIcon.of(if (isFullscreen) Feather.MINIMIZE else Feather.MAXIMIZE).apply { iconSize = 14 }
        )
        fullscreenButton.tooltip = Tooltip(if (isFullscreen) "Exit fullscreen [Esc]" else "Fullscreen [F11]")
    }

    private fun setFullScreen(stage: Stage, fullScreen: Boolean) {
        if (!fullScreen && stage.isFullScreen) {
            expectingFullscreenExit = true
        }
        stage.isFullScreen = fullScreen
    }

    private fun toggleFullScreen() {
        val stage = attachedStage ?: currentStage ?: return
        setFullScreen(stage, !stage.isFullScreen)
    }

    private fun setChromeHidden(hidden: Boolean) {
        if (chromeHidden == hidden) return
        chromeHidden = hidden
        val visible = !hidden
        toolbar.isVisible = visible
        toolbar.isManaged = visible
        statusBar.isVisible = visible
        statusBar.isManaged = visible
        infoPanel.setDisplayed(visible && infoPanel.isShown)
        updateFilmstripVisibility()
        updateHintVisibility()
        scheduleResize()
    }

    private fun scheduleResize() {
        runLater {
            updateDecodeTarget()
            viewZoom.recomputeFit(resetToFit = false)
        }
    }

    /**
     * Starts the loading indicator. The bar is only shown if the load is still
     * running after a short delay, so fast (cached) loads never flash it.
     */
    private fun startLoading() {
        loadingDebounce.playFromStart()
    }

    private fun stopLoading() {
        loadingDebounce.stop()
        progressBar.isVisible = false
    }

    private fun showLoadingBar() {
        progressBar.isVisible = true
    }

    /**
     * Maximum size, in device pixels, an image will ever be displayed at.
     * Decoding to this size keeps native texture memory bounded regardless of
     * the source resolution while remaining crisp for the current display.
     * Must be called on the FX thread.
     */
    private fun updateDecodeTarget() {
        val w = root.width
        val h = root.height
        // No layout yet: image loads fall back to DEFAULT_DECODE_SIZE. Do not
        // ratchet the target up to the full screen before the window has a size.
        if (w <= 1.0 || h <= 1.0) return
        val window = root.scene?.window
        val outputScale = window?.outputScaleX?.takeIf { it > 0.0 } ?: 1.0
        val targetWidth = w * outputScale
        val targetHeight = h * outputScale

        // Ratchet: never decode below the largest size we have needed so far.
        // Otherwise images loaded while the window is small would stay small
        // after it is enlarged again. If the window grew, the cached images may
        // now be too small: re-decode them once the resize settles.
        if (pipeline.growDecodeTarget(targetWidth, targetHeight)) {
            resizeDebounce.playFromStart()
        }
    }

    /**
     * Re-decodes the currently displayed image (and its neighbours) at the
     * current, larger decode target. Called after a resize stops growing.
     */
    private fun rebuildCacheForCurrentSize() {
        if (sources.isEmpty()) return
        // In browse mode nothing from the decoded-frame cache is displayed:
        // rebuilding it would only clear/warm bitmaps in the background.
        if (browseMode) return
        // Do not race the initial load: until an image has been shown the
        // target is still being settled by the first layout pass. A rebuild is
        // scheduled again once the image is displayed.
        if (!imageShown) return
        if (pipeline.decodeWidth <= 0.0 || pipeline.decodeHeight <= 0.0) return
        // A navigation may still be loading (indexProperty lags until the image
        // is shown): rebuild its target, not the image still on screen.
        val current = if (navigationTarget in sources.indices) navigationTarget else indexProperty.get()
        navigationTarget = current
        pipeline.markBuiltForCurrentTarget()
        pipeline.clearCache()

        val request = ++latestRequest
        // Read the display scale on the FX thread, like the other load paths.
        val minScale = viewZoom.desiredDisplayScale()
        navigationJob?.cancel()
        pipeline.cancelPreloads()
        navigationJob = coroutineScope.launch {
            val source = sources[current]
            // A rebuild may replace an in-flight navigation, so pick up the
            // file name / download state it would have refreshed.
            val modelDeferred = if (source.fileName().isBlank()) {
                async { modelById(source.imageId) }
            } else {
                null
            }
            val image = pipeline.loadImageFor(current, minScale = minScale)
            val model = modelDeferred?.await()
            if (!isActive) return@launch
            runLater {
                if (request != latestRequest) return@runLater
                if (model != null) applyModelState(model, source)
                showImage(current, image, animate = false, resetZoom = false)
            }
            pipeline.preloadAround(current)
        }
    }

    private fun isWithin(target: Any?, ancestor: Node): Boolean {
        var node = target as? Node
        while (node != null) {
            if (node === ancestor) return true
            node = node.parent
        }
        return false
    }

    override fun handleEscape(): Boolean {
        val stage = attachedStage ?: currentStage
        if (stage?.isFullScreen == true) {
            setFullScreen(stage, false)
            return true
        }
        if (wasNativeFullScreenExit()) {
            // The Esc press itself already left fullscreen at the window-manager
            // level; consume it instead of closing the window as well.
            nativeFullscreenExitAt = Long.MIN_VALUE
            return true
        }
        if (infoPanel.isShown) {
            setInfoVisible(false)
            return true
        }
        return false
    }

    private fun wasNativeFullScreenExit(): Boolean =
        nativeFullscreenExitAt != Long.MIN_VALUE &&
                System.nanoTime() - nativeFullscreenExitAt < NATIVE_FULLSCREEN_EXIT_GRACE_NS

    private fun wheelZooms(): Boolean =
        widgetsController.currentSettings.imageViewerSettingsModel.wheelBehavior !=
                ImageViewerSettingsModel.WHEEL_NAVIGATE

    override fun onDock() {
        val stage = root.scene?.window as? Stage
        if (stage != null) {
            windowGeometry.attach(stage)
            attachedStage = stage
            fullscreenActive = stage.isFullScreen
            // Let the viewer own the Escape fullscreen exit (it also collapses
            // the info sheet first), and keep JavaFX's built-in exit hint out
            // of the chrome-less fullscreen view.
            stage.fullScreenExitHint = ""
            stage.fullScreenExitKeyCombination = KeyCombination.NO_MATCH
            stage.fullScreenProperty().addListener(fullScreenListener)
        }
        widgetsController.currentSettings.imageViewerSettingsModel.filmstripVisibleProperty
            .addListener(filmstripSettingListener)
        widgetsController.currentSettings.imageViewerSettingsModel.wheelBehaviorProperty
            .addListener(wheelBehaviorListener)
        updateHintText()
        filmstripToggle.isSelected = widgetsController.currentSettings.imageViewerSettingsModel.filmstripVisible
        updateFilmstripVisibility()
        // Ensure the viewer has focus so keyboard shortcuts work immediately.
        runLater { root.requestFocus() }
    }

    override fun onUndock() {
        sources.firstOrNull()?.let { openWindows.remove(it.postEntityId, this) }
        windowGeometry.detach()
        widgetsController.currentSettings.imageViewerSettingsModel.filmstripVisibleProperty
            .removeListener(filmstripSettingListener)
        widgetsController.currentSettings.imageViewerSettingsModel.wheelBehaviorProperty
            .removeListener(wheelBehaviorListener)
        attachedStage?.let { stage ->
            stage.fullScreenProperty().removeListener(fullScreenListener)
            if (stage.isFullScreen) stage.isFullScreen = false
        }
        attachedStage = null
        fullscreenActive = false
        expectingFullscreenExit = false
        nativeFullscreenExitAt = Long.MIN_VALUE
        fullscreenHideTransition.stop()
        resizeDebounce.stop()
        loadingDebounce.stop()
        deepZoom.reset()
        navigationJob?.cancel()
        // Invalidate runLater callbacks scheduled by loads that were in flight:
        // the fragment is closing and they must not touch the detached UI.
        latestRequest++
        filmstrip.dispose()
        pipeline.dispose()
        coroutineScope.cancel()
        imageView.image = null
        workspacePane?.dispose()
        workspacePane = null
        workspaceState?.stop()
    }

    /** In-memory cache usage of this window; called on the FX thread. */
    private fun localCacheStats(): WorkspaceCacheStats {
        val decoded = pipeline.decodedCacheStats()
        val thumbs = workspacePane?.thumbnailStats()
        return WorkspaceCacheStats(
            windows = 1,
            decodedFrames = decoded.frames,
            decodedBytes = decoded.bytes,
            decodedLimitBytes = decoded.limitBytes,
            thumbnailCount = thumbs?.count ?: 0,
            thumbnailBytes = thumbs?.bytes ?: 0L,
        )
    }

    companion object {
        // One Post window per post. Different posts may be open at the same
        // time. Accessed on the JavaFX application thread only.
        private val openWindows = ConcurrentHashMap<Long, PostWorkspaceFragment>()

        /**
         * Opens (or re-focuses) the Post window for [postEntityId].
         *
         * Must be called on the JavaFX application thread. If a Post window for
         * that post is already showing it is restored from the minimized state,
         * brought to the front and navigated to [initialIndex]; otherwise
         * [create] is invoked to build a fresh window, which is then shown
         * non-modally so it can be minimized.
         */
        fun openForPost(
            postEntityId: Long,
            initialIndex: Int,
            startInPhotos: Boolean = false,
            create: () -> PostWorkspaceFragment
        ) {
            val existing = openWindows[postEntityId]
            if (existing != null) {
                val stage = existing.windowGeometry.stage
                if (stage != null && stage.isShowing) {
                    if (stage.isIconified) stage.isIconified = false
                    stage.toFront()
                    stage.requestFocus()
                    if (startInPhotos) {
                        existing.showPhotos(initialIndex)
                    } else {
                        existing.showViewerAt(initialIndex)
                    }
                    return
                }
                // Stale entry (window already gone): drop it and rebuild below.
                openWindows.remove(postEntityId, existing)
            }
            val window = create()
            openWindows[postEntityId] = window
            window.openWindow(owner = null)
        }

        /**
         * Closes every open Post window. Post windows are unowned so they can be
         * minimized independently, which means they would otherwise survive the
         * main window and keep the application alive.
         */
        fun closeAll() {
            openWindows.values.toList().forEach { it.close() }
            openWindows.clear()
        }

        /**
         * Aggregates the in-memory caches of every open Post window.
         * Must be called on the JavaFX application thread.
         */
        fun cacheStats(): WorkspaceCacheStats {
            var windows = 0
            var decodedFrames = 0
            var decodedBytes = 0L
            var thumbnailCount = 0
            var thumbnailBytes = 0L
            openWindows.values.forEach { window ->
                val stats = window.localCacheStats()
                windows++
                decodedFrames += stats.decodedFrames
                decodedBytes += stats.decodedBytes
                thumbnailCount += stats.thumbnailCount
                thumbnailBytes += stats.thumbnailBytes
            }
            return WorkspaceCacheStats(
                windows = windows,
                decodedFrames = decodedFrames,
                decodedBytes = decodedBytes,
                // One shared budget for all windows, not a per-window sum.
                decodedLimitBytes = if (windows == 0) 0L else DecodedCacheBudget.currentLimitBytes(),
                thumbnailCount = thumbnailCount,
                thumbnailBytes = thumbnailBytes,
            )
        }

        private const val MAX_ZOOM = 4.0
        private const val ZOOM_STEP = 1.25

        // Wheel zoom sensitivity (scroll delta -> zoom factor) and the
        // top/bottom reveal band used for fullscreen chrome.
        private const val WHEEL_ZOOM_SENSITIVITY = 0.004
        private const val EDGE_REVEAL = 44.0

        // Hide the status-bar hint text when the window gets too narrow.
        private const val HINTS_MIN_BAR_WIDTH = 640.0
        private const val VIEW_HINTS = "← → browse · 0 fit · F11 fullscreen"
        private const val NATIVE_FULLSCREEN_EXIT_GRACE_NS = 500_000_000L
        private const val BROWSE_HINTS = "Double-click or Enter opens · +/− tile size · 0 reset · Esc closes"

        // No scrollbars: the image is panned by dragging (and via the minimap).
        private const val SCROLLBAR_ALLOWANCE = 0.0
    }
}
