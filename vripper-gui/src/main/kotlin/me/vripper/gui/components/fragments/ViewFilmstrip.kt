package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.application.Platform
import javafx.geometry.Pos
import javafx.scene.Cursor
import javafx.scene.control.Label
import javafx.scene.control.ProgressBar
import javafx.scene.control.ScrollPane
import javafx.scene.control.Tooltip
import javafx.scene.effect.ColorAdjust
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.input.ScrollEvent
import javafx.scene.layout.Pane
import javafx.scene.layout.Region
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.vripper.entities.Status
import me.vripper.gui.components.imageStatusText
import me.vripper.gui.components.imageStatusVisual
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.runLater
import me.vripper.gui.model.ImageModel
import me.vripper.gui.utils.ImageCacheManager
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.parseStatus
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * The View-mode filmstrip: a compact row of neighbouring images with the same
 * download-state semantics as the Photos mode tiles (full-colour downloaded
 * thumbnails, dimmed downloading/pending/error ones, progress bar and status
 * dot). Clicking an item navigates to it; the active item is highlighted and
 * scrolled into view.
 *
 * Cells and thumbnails are materialised only for the visible window so posts
 * with thousands of images do not build a node per image or fetch every
 * thumbnail up front.
 */
internal class ViewFilmstrip(
    private val sources: List<ImageSource>,
    private val scope: CoroutineScope,
    private val workspaceState: PostWorkspaceState?,
    private val onSelect: (sourceIndex: Int) -> Unit,
    private val onModelUpdated: (ImageSource, ImageModel) -> Unit = { _, _ -> },
) {

    val root: StackPane

    private val totalContentWidth =
        PADDING_SIDE * 2 + sources.size * CELL_WIDTH + maxOf(0, sources.size - 1) * GAP

    private val strip = Pane().apply {
        minWidth = totalContentWidth
        prefWidth = totalContentWidth
        maxWidth = totalContentWidth
        minHeight = HEIGHT
        prefHeight = HEIGHT
        maxHeight = HEIGHT
    }
    private val scrollPane = ScrollPane(strip).apply {
        isFitToWidth = false
        isFitToHeight = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        isPannable = false
        maxWidth = Double.MAX_VALUE
        maxHeight = Double.MAX_VALUE
        style = "-fx-background: transparent; -fx-background-color: transparent; -fx-padding: 0;"
    }

    private val cells = HashMap<Int, Item>()
    private val pool = ArrayDeque<Item>()
    private val imageListener: (ImageModel) -> Unit = { model -> onImageModelUpdated(model) }
    private val thumbImages = LinkedHashMap<Long, Image>(16, 0.75f, true)
    private val thumbsRequested = HashSet<Long>()
    private val thumbQueue = ArrayDeque<Int>()
    private val queuedThumbIndices = HashSet<Int>()
    private val thumbJobs = mutableSetOf<Job>()
    private val sourceIndexById = HashMap<Long, Int>(sources.size * 2).apply {
        sources.forEachIndexed { index, source ->
            if (!containsKey(source.imageId)) put(source.imageId, index)
        }
    }
    private var activeIndex = 0
    private var pendingScrollToActive = false
    private var activeThumbLoads = 0
    private var disposed = false

    private data class Item(
        var index: Int,
        val cell: VBox,
        val thumbView: ImageView,
        val tint: ColorAdjust,
        val progress: ProgressBar,
        val caption: Label,
        val dot: Region,
        val tooltip: Tooltip,
    )

    init {
        val fade = Region().apply {
            addClass("vripper-film-fade")
            isMouseTransparent = true
            maxHeight = Double.MAX_VALUE
        }
        root = StackPane(scrollPane, fade).apply {
            addClass("vripper-filmstrip")
            minHeight = HEIGHT
            prefHeight = HEIGHT
            maxHeight = HEIGHT
            StackPane.setAlignment(fade, Pos.CENTER_RIGHT)
        }

        // Wheel over the filmstrip scrolls the strip itself instead of zooming
        // the main image underneath.
        root.addEventFilter(ScrollEvent.SCROLL) { event ->
            val horizontal = abs(event.deltaX) > abs(event.deltaY)
            val delta = if (horizontal) event.deltaX else event.deltaY
            if (delta != 0.0) {
                val viewport = scrollPane.viewportBounds.width
                val content = totalContentWidth
                val scrollable = content - viewport
                if (scrollable > 0.0) {
                    scrollPane.hvalue = (scrollPane.hvalue + delta / scrollable).coerceIn(0.0, 1.0)
                    event.consume()
                }
            }
        }

        scrollPane.viewportBoundsProperty().addListener { _, _, _ ->
            if (pendingScrollToActive) {
                scrollToActive()
            }
            updateVisibleCells()
        }
        scrollPane.hvalueProperty().addListener { _, _, _ -> updateVisibleCells() }
        root.visibleProperty().addListener { _, _, visible ->
            if (visible) {
                refreshAll()
                updateVisibleCells()
                scrollToActive()
                Platform.runLater {
                    if (!disposed) {
                        updateVisibleCells()
                        scrollToActive()
                    }
                }
            } else {
                clearQueuedThumbs()
            }
        }

        workspaceState?.addImageListener(imageListener)
        refreshAll()
        Platform.runLater { updateVisibleCells() }
    }

    private fun onImageModelUpdated(model: ImageModel) {
        if (disposed) return
        val index = sourceIndexById[model.id] ?: return
        val source = sources[index]
        val hadThumb = source.thumbUrl.isNotEmpty()
        applyModelToSource(source, model)
        onModelUpdated(source, model)
        applyItemState(index)
        if (!hadThumb && source.thumbUrl.isNotEmpty()) {
            requestVisibleThumbs()
        }
    }

    private fun applyModelToSource(source: ImageSource, model: ImageModel) {
        source.updateFileName(model.filename)
        source.downloaded = parseStatus(model.status) == Status.FINISHED
        if (source.thumbUrl.isEmpty() && model.thumbUrl.isNotEmpty()) {
            source.thumbUrl = model.thumbUrl
        }
    }

    private fun buildItem(): Item {
        val tint = ColorAdjust()
        val thumbView = ImageView().apply {
            isPreserveRatio = true
            isSmooth = true
            isCache = true
            fitWidth = IMAGE_WIDTH
            fitHeight = IMAGE_HEIGHT
            effect = tint
        }
        val progress = ProgressBar().apply {
            addClass("vripper-film-progress")
            maxWidth = Double.MAX_VALUE
            minHeight = 4.0
            prefHeight = 4.0
            maxHeight = 4.0
            isVisible = false
            isMouseTransparent = true
        }
        val thumbBox = StackPane(thumbView, progress).apply {
            addClass("vripper-film-thumb")
            minWidth = THUMB_WIDTH
            prefWidth = THUMB_WIDTH
            maxWidth = THUMB_WIDTH
            minHeight = THUMB_HEIGHT
            prefHeight = THUMB_HEIGHT
            maxHeight = THUMB_HEIGHT
            alignment = Pos.CENTER
        }
        StackPane.setAlignment(progress, Pos.BOTTOM_CENTER)
        val dot = Region().apply {
            minWidth = 5.0
            prefWidth = 5.0
            maxWidth = 5.0
            minHeight = 5.0
            prefHeight = 5.0
            maxHeight = 5.0
            style = "-fx-background-radius: 99; -fx-background-color: -color-fg-muted;"
        }
        val caption = Label().apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            alignment = Pos.CENTER_LEFT
            graphic = dot
            graphicTextGap = 4.0
            textOverrun = javafx.scene.control.OverrunStyle.ELLIPSIS
            maxWidth = THUMB_WIDTH
            minWidth = THUMB_WIDTH
            prefWidth = THUMB_WIDTH
        }
        val tooltip = Tooltip()
        val cell = VBox(3.0, thumbBox, caption).apply {
            alignment = Pos.CENTER_LEFT
            minWidth = CELL_WIDTH
            prefWidth = CELL_WIDTH
            maxWidth = CELL_WIDTH
            isPickOnBounds = true
            cursor = Cursor.HAND
            addClass("vripper-film-item")
            Tooltip.install(this, tooltip)
        }
        val item = Item(0, cell, thumbView, tint, progress, caption, dot, tooltip)
        cell.setOnMouseClicked {
            onSelect(item.index)
            it.consume()
        }
        return item
    }

    private fun updateVisibleCells() {
        if (disposed || sources.isEmpty() || !root.isVisible) return
        val viewport = scrollPane.viewportBounds
        if (viewport.width <= 0.0 || viewport.height <= 0.0) return

        val scrollable = (totalContentWidth - viewport.width).coerceAtLeast(0.0)
        val offset = scrollPane.hvalue * scrollable
        val firstVisible = floor((offset - PADDING_SIDE) / (CELL_WIDTH + GAP)).toInt()
        val lastVisible = ceil((offset + viewport.width - PADDING_SIDE) / (CELL_WIDTH + GAP)).toInt()
        val first = (firstVisible - BUFFER).coerceAtLeast(0)
        val last = (lastVisible + BUFFER).coerceAtMost(sources.lastIndex)
        if (last < first) return

        val stale = cells.keys.filter { it < first || it > last }
        stale.forEach { index ->
            cells.remove(index)?.let { item ->
                strip.children.remove(item.cell)
                item.cell.isVisible = false
                pool.addLast(item)
            }
        }
        for (index in first..last) {
            if (cells.containsKey(index)) continue
            val item = pool.removeFirstOrNull() ?: buildItem()
            item.index = index
            item.cell.isVisible = true
            strip.children.add(item.cell)
            item.cell.relocate(PADDING_SIDE + index * (CELL_WIDTH + GAP), PADDING_TOP)
            cells[index] = item
            applyItemState(index)
        }
        requestVisibleThumbs()
    }

    private fun clearQueuedThumbs() {
        thumbQueue.clear()
        queuedThumbIndices.clear()
    }

    private fun requestVisibleThumbs() {
        if (disposed || !root.isVisible) return
        if (thumbQueue.isNotEmpty()) {
            val retained = thumbQueue.filterTo(ArrayDeque<Int>()) { it in cells }
            thumbQueue.clear()
            thumbQueue.addAll(retained)
        }
        queuedThumbIndices.retainAll(cells.keys)
        val ordered = if (activeIndex in cells) {
            listOf(activeIndex) + cells.keys.filter { it != activeIndex }.sorted()
        } else {
            cells.keys.sorted()
        }
        ordered.forEach { index ->
            val source = sources.getOrNull(index) ?: return@forEach
            if (source.thumbUrl.isBlank() || source.postEntityId < 0L) return@forEach
            if (source.imageId in thumbsRequested) return@forEach
            if (queuedThumbIndices.add(index)) {
                thumbQueue.addLast(index)
            }
        }
        pumpThumbLoads()
    }

    private fun pumpThumbLoads() {
        if (disposed) return
        thumbJobs.removeAll { it.isCompleted }
        while (activeThumbLoads < THUMB_CONCURRENCY && thumbQueue.isNotEmpty()) {
            val index = thumbQueue.removeFirst()
            queuedThumbIndices.remove(index)
            if (index !in cells) continue
            val source = sources.getOrNull(index) ?: continue
            val url = source.thumbUrl
            val postId = source.postEntityId
            if (url.isBlank() || postId < 0L) continue
            if (!thumbsRequested.add(source.imageId)) continue
            activeThumbLoads++
            val imageId = source.imageId
            val job = scope.launch {
                val bytes = runCatching { ImageCacheManager.load(postId, url) }.getOrNull()
                val image = bytes?.takeIf { it.isNotEmpty() }?.let { data ->
                    runCatching {
                        ByteArrayInputStream(data).use { Image(it) }
                    }.getOrNull()
                }
                runLater {
                    activeThumbLoads--
                    if (!disposed) {
                        if (image != null) {
                            cacheThumb(imageId, image)
                            applyThumbnailToBound(imageId)
                        } else {
                            // Allow a later visibility/scroll refresh to retry
                            // instead of leaving this thumbnail permanently blank.
                            thumbsRequested.remove(imageId)
                        }
                        pumpThumbLoads()
                    }
                }
            }
            thumbJobs += job
        }
    }

    private fun cacheThumb(imageId: Long, image: Image) {
        thumbImages[imageId] = image
        if (thumbImages.size <= MAX_CACHED_THUMBS) return
        val visibleIds = cells.keys.mapNotNullTo(HashSet<Long>()) { sources.getOrNull(it)?.imageId }
        val iterator = thumbImages.keys.iterator()
        while (thumbImages.size > MAX_CACHED_THUMBS && iterator.hasNext()) {
            val candidate = iterator.next()
            if (candidate == imageId || candidate in visibleIds) continue
            iterator.remove()
            // Allow a later scroll to reload this thumbnail from the disk cache.
            thumbsRequested.remove(candidate)
        }
    }

    private fun applyThumbnailToBound(imageId: Long) {
        for (index in cells.keys) {
            if (sources.getOrNull(index)?.imageId == imageId) {
                applyItemState(index)
                return
            }
        }
    }

    private fun refreshAll() {
        cells.keys.toList().forEach(::applyItemState)
    }

    private fun applyItemState(index: Int) {
        val item = cells[index] ?: return
        val source = sources.getOrNull(index) ?: return
        val model = workspaceState?.imageById(source.imageId)
        val status = model?.let { parseStatus(it.status) }
            ?: if (source.downloaded) Status.FINISHED else Status.PENDING
        val active = index == activeIndex
        val name = model?.filename?.takeIf { it.isNotBlank() }
            ?: source.fileName().ifBlank { "Image ${model?.index ?: (index + 1)}" }
        val size = model?.sizeProperty?.get()?.takeIf { model.size >= 0L }
        val statusText = imageStatusText(status, model?.progress ?: 0.0, model?.status)

        item.cell.styleClass.remove("vripper-film-item-active")
        if (active) {
            item.cell.styleClass.add("vripper-film-item-active")
        }
        item.caption.text = name
        item.tooltip.text = listOfNotNull(name, statusText, size).joinToString("\n")
        item.thumbView.image = thumbImages[source.imageId]
        item.progress.isVisible = status == Status.DOWNLOADING
        item.progress.progress = (model?.progress ?: 0.0).coerceIn(0.0, 1.0)

        val visual = imageStatusVisual(status)
        val textClass = visual.textStyleClass
        item.dot.style = "-fx-background-radius: 99; -fx-background-color: ${visual.dotColorToken};"
        item.tint.brightness = visual.brightness
        item.tint.saturation = visual.saturation
        item.caption.styleClass.removeAll(STATUS_TEXT_CLASSES)
        item.caption.styleClass.remove(Typography.WEIGHT_SEMIBOLD)
        if (active) {
            item.caption.styleClass.add(Typography.WEIGHT_SEMIBOLD)
        } else {
            item.caption.styleClass.add(textClass)
        }
    }

    fun setActive(index: Int) {
        val previous = activeIndex
        activeIndex = index.coerceIn(0, (sources.size - 1).coerceAtLeast(0))
        applyItemState(previous)
        applyItemState(activeIndex)
        scrollToActive()
    }

    private fun scrollToActive() {
        if (sources.isEmpty() || disposed) return
        val scroll = scroll@{
            if (disposed) return@scroll
            val viewport = scrollPane.viewportBounds.width
            val content = totalContentWidth
            val scrollable = content - viewport
            if (viewport <= 0.0) {
                pendingScrollToActive = true
            } else {
                pendingScrollToActive = false
                if (scrollable > 0.0) {
                    val itemStart = PADDING_SIDE + activeIndex * (CELL_WIDTH + GAP)
                    val target = itemStart + CELL_WIDTH / 2.0 - viewport / 2.0
                    scrollPane.hvalue = (target / scrollable).coerceIn(0.0, 1.0)
                }
            }
        }
        scroll()
        Platform.runLater(scroll)
    }

    fun dispose() {
        disposed = true
        workspaceState?.removeImageListener(imageListener)
        clearQueuedThumbs()
        thumbJobs.forEach { it.cancel() }
        thumbJobs.clear()
        cells.values.forEach { strip.children.remove(it.cell) }
        cells.clear()
        pool.clear()
        thumbImages.clear()
        thumbsRequested.clear()
        activeThumbLoads = 0
    }

    companion object {
        const val HEIGHT = 82.0

        // Outer thumbnail box (borders included); the image sits inside the
        // 2 px border as in the mockup, whose 78 x 50 box uses border-box sizing.
        private const val THUMB_WIDTH = 78.0
        private const val THUMB_HEIGHT = 50.0
        private const val IMAGE_WIDTH = THUMB_WIDTH - 4.0
        private const val IMAGE_HEIGHT = THUMB_HEIGHT - 4.0
        private const val CELL_WIDTH = THUMB_WIDTH
        private const val GAP = 6.0
        private const val PADDING_TOP = 7.0
        private const val PADDING_SIDE = 12.0
        private const val BUFFER = 3
        private const val THUMB_CONCURRENCY = 4
        private const val MAX_CACHED_THUMBS = 512
        private val STATUS_TEXT_CLASSES = listOf(
            Styles.TEXT_MUTED,
            Styles.ACCENT,
            Styles.DANGER,
            Styles.WARNING,
        )
    }
}
