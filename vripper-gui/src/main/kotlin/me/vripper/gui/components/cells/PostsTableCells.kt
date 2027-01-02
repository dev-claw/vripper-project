package me.vripper.gui.components.cells

import atlantafx.base.theme.Styles
import javafx.beans.InvalidationListener
import javafx.beans.binding.Bindings
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.image.ImageView
import javafx.scene.layout.*
import javafx.scene.shape.Rectangle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.vripper.entities.Status
import me.vripper.gui.components.AutomationStateBadge
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.postStatusPillSpec
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.runLater
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.Preview
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.isActionStateVisible
import me.vripper.gui.utils.showPostPreviewOnHover
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import kotlin.math.roundToInt

class PostsTitleTableCell(
    private val scope: CoroutineScope,
    private val preview: Preview?,
    private val loadPreviews: suspend (Long) -> List<String>,
    private val isCondensed: () -> Boolean = { false },
    private val isPreviewPopupEnabled: () -> Boolean = { true },
) : TableCell<PostModel, PostModel>() {

    private val thumbnail = ImageView().apply {
        fitWidth = THUMB_WIDTH
        fitHeight = THUMB_HEIGHT
        isPreserveRatio = true
        isSmooth = true
        isCache = true
    }
    private val thumbnailPlaceholder = FontIcon.of(Feather.IMAGE).apply {
        iconSize = 16
    }
    private val thumbnailClip = Rectangle(THUMB_WIDTH, THUMB_HEIGHT).apply {
        arcWidth = 16.0
        arcHeight = 16.0
    }
    private val thumbnailBox = StackPane(thumbnail, thumbnailPlaceholder).apply {
        minWidth = THUMB_WIDTH
        prefWidth = THUMB_WIDTH
        maxWidth = THUMB_WIDTH
        minHeight = THUMB_HEIGHT
        prefHeight = THUMB_HEIGHT
        maxHeight = THUMB_HEIGHT
        alignment = Pos.CENTER
        styleClass.add("vripper-post-thumb")
    }
    private val titleLabel = Label().apply {
        addClass(Typography.ITEM_TITLE)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val metadataLabel = Label().apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
        visibleProperty().bind(textProperty().isNotEmpty())
        managedProperty().bind(visibleProperty())
    }
    private val automationBadge = AutomationStateBadge()
    private val metadataRow = HBox(8.0, metadataLabel, automationBadge).apply {
        alignment = Pos.CENTER_LEFT
        maxWidth = Double.MAX_VALUE
    }
    private val copy = VBox(4.0, titleLabel, metadataRow).apply {
        alignment = Pos.CENTER_LEFT
        minWidth = 0.0
        HBox.setHgrow(this, Priority.ALWAYS)
    }
    private val content = HBox(11.0, thumbnailBox, copy).apply {
        alignment = Pos.CENTER_LEFT
        maxWidth = Double.MAX_VALUE
    }

    private var boundPost: PostModel? = null
    private var thumbnailJob: Job? = null
    private var previewsJob: Job? = null
    private var thumbnailUrl: String? = null
    private val actionStateListener = InvalidationListener {
        boundPost?.let { automationBadge.updateState(it.actionState) }
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.addAll("vripper-table-cell", "vripper-table-first-cell")
        thumbnail.clip = thumbnailClip
        thumbnailClip.widthProperty().bind(thumbnailBox.widthProperty())
        thumbnailClip.heightProperty().bind(thumbnailBox.heightProperty())
        preview?.let { hoverPreview ->
            thumbnailBox.showPostPreviewOnHover(
                preview = hoverPreview,
                scope = scope,
                enabledProvider = isPreviewPopupEnabled,
                loadPreviews = loadPreviews,
                postProvider = { boundPost },
                onPreviewsLoaded = { id, urls ->
                    val current = boundPost
                    if (current?.id == id) {
                        current.previewList.setAll(urls)
                        urls.firstOrNull { it.isNotBlank() }?.let { loadThumbnail(current, it) }
                    }
                },
            )
        }
    }

    override fun updateItem(item: PostModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            clear()
            graphic = null
            return
        }
        if (boundPost !== item) {
            bind(item)
        }
        applyDensity()
        graphic = content
    }

    private fun applyDensity() {
        val condensed = isCondensed()
        val width = if (condensed) CONDENSED_THUMB_WIDTH else THUMB_WIDTH
        val height = if (condensed) CONDENSED_THUMB_HEIGHT else THUMB_HEIGHT
        thumbnail.fitWidth = width
        thumbnail.fitHeight = height
        thumbnailBox.minWidth = width
        thumbnailBox.prefWidth = width
        thumbnailBox.maxWidth = width
        thumbnailBox.minHeight = height
        thumbnailBox.prefHeight = height
        thumbnailBox.maxHeight = height
        metadataRow.isVisible = !condensed
        metadataRow.isManaged = !condensed
        copy.spacing = if (condensed) 0.0 else 4.0
    }

    private fun bind(post: PostModel) {
        clear()
        boundPost = post
        titleLabel.textProperty().bind(
            Bindings.createStringBinding(
                {
                    post.title.ifBlank {
                        post.folderName.ifBlank { "Post ${post.vgPostId}" }
                    }
                },
                post.titleProperty,
                post.folderNameProperty,
            )
        )
        metadataLabel.textProperty().bind(
            Bindings.createStringBinding(
                {
                    listOfNotNull(
                        post.hosts.takeIf { it.isNotBlank() },
                        post.total.takeIf { it > 0 }?.let { "$it images" },
                        post.prefixId.takeIf { it.isNotBlank() }?.let { "prefix: $it" },
                    ).joinToString(" · ")
                },
                post.hostsProperty,
                post.totalProperty,
                post.prefixIdProperty,
            )
        )
        post.actionStateProperty.addListener(actionStateListener)
        automationBadge.updateState(post.actionState)
        tooltip = Tooltip().apply {
            textProperty().bind(titleLabel.textProperty())
        }
        loadThumbnail(post)
    }

    private fun clear() {
        previewsJob?.cancel()
        previewsJob = null
        thumbnailJob?.cancel()
        thumbnailJob = null
        thumbnailUrl = null
        boundPost?.actionStateProperty?.removeListener(actionStateListener)
        boundPost = null
        titleLabel.textProperty().unbind()
        metadataLabel.textProperty().unbind()
        titleLabel.text = ""
        metadataLabel.text = ""
        automationBadge.updateState("")
        tooltip = null
        thumbnail.image = null
        thumbnailPlaceholder.isVisible = true
    }

    private fun loadThumbnail(post: PostModel, url: String? = post.previewList.firstOrNull { it.isNotBlank() }) {
        if (!url.isNullOrBlank()) {
            loadThumbnailImage(post, url)
            return
        }
        previewsJob?.cancel()
        previewsJob = scope.launch {
            val previews = loadPreviews(post.id).filter { it.isNotBlank() }.distinct().take(4)
            if (previews.isEmpty()) return@launch
            runLater {
                if (boundPost === post) {
                    post.previewList.setAll(previews)
                    loadThumbnailImage(post, previews.first())
                }
            }
        }
    }

    private fun loadThumbnailImage(post: PostModel, url: String) {
        if (boundPost === post && thumbnailUrl == url &&
            (thumbnail.image != null || thumbnailJob?.isActive == true)
        ) {
            return
        }
        thumbnailJob?.cancel()
        thumbnailUrl = url
        thumbnailJob = scope.launch {
            val bytes = fetchThumbnailBytes(post.id.toString(), url)
            val image = decodeThumbnail(bytes)
            runLater {
                if (boundPost === post && thumbnailUrl == url) {
                    thumbnail.image = image
                    thumbnailPlaceholder.isVisible = image == null
                }
            }
        }
    }

    private companion object {
        const val THUMB_WIDTH = 42.0
        const val THUMB_HEIGHT = 42.0
        const val CONDENSED_THUMB_WIDTH = 40.0
        const val CONDENSED_THUMB_HEIGHT = 28.0
    }
}

/** Automation-state cell using the shared status pill component. */
class AutomationStateBadgeCell : TableCell<PostModel, String>() {

    private val badge = AutomationStateBadge()

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: String?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null || !item.isActionStateVisible()) {
            graphic = null
            return
        }
        badge.updateState(item)
        graphic = badge
    }
}

class PostsStatusPillCell : TableCell<PostModel, String>() {

    private val pill = StatusPill()
    private var observedPost: PostModel? = null
    private val orderListener = InvalidationListener { renderCurrent() }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: String?, empty: Boolean) {
        super.updateItem(item, empty)
        val post = if (empty || item == null) null else tableRow?.item
        observeOrder(post)
        if (post == null || item == null) {
            graphic = null
            return
        }
        render(post, item)
    }

    private fun observeOrder(post: PostModel?) {
        if (observedPost === post) return
        observedPost?.orderProperty?.removeListener(orderListener)
        observedPost = post
        post?.orderProperty?.addListener(orderListener)
    }

    private fun renderCurrent() {
        val currentItem = item
        val post = if (isEmpty || currentItem == null) null else tableRow?.item
        if (post == null || currentItem == null) {
            graphic = null
            return
        }
        render(post, currentItem)
    }

    private fun render(post: PostModel, item: String) {
        pill.update(postStatusPillSpec(post, item))
        graphic = pill
    }
}

/**
 * Snapshot of everything the progress cell renders. Using a value object (rather
 * than just the progress fraction) makes the table cell refresh when status,
 * done or total changes even when the progress fraction stays identical.
 */
data class PostProgressSnapshot(
    val progress: Double,
    val status: Status?,
    val done: Int,
    val total: Int,
) : Comparable<PostProgressSnapshot> {
    override fun compareTo(other: PostProgressSnapshot): Int = progress.compareTo(other.progress)
}

class PostsProgressTableCell : TableCell<PostModel, PostProgressSnapshot>() {

    private val bar = ProgressBar().apply {
        maxWidth = Double.MAX_VALUE
        prefHeight = 6.0
        minHeight = 6.0
        maxHeight = 6.0
        addClass(Styles.SMALL)
        style = "-fx-padding: 0;"
    }
    private val countLabel = Label().apply {
        addClass(Typography.META)
    }
    private val percentLabel = Label().apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
    }
    private val details =
        HBox(6.0, countLabel, Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }, percentLabel).apply {
            alignment = Pos.CENTER_LEFT
        }
    private val content = VBox(4.0, bar, details).apply {
        alignment = Pos.CENTER_LEFT
        prefWidth = 172.0
        maxWidth = Double.MAX_VALUE
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: PostProgressSnapshot?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        val progress = item.progress.coerceIn(0.0, 1.0)
        bar.progress = progress
        bar.styleClass.removeAll(Styles.SUCCESS, Styles.DANGER, Styles.WARNING)
        when (item.status) {
            Status.FINISHED -> bar.addClass(Styles.SUCCESS)
            Status.ERROR -> bar.addClass(Styles.DANGER)
            Status.STOPPED -> bar.addClass(Styles.WARNING)
            else -> {}
        }
        countLabel.text = if (item.total > 0) "${item.done} / ${item.total} images" else "No images"
        percentLabel.text = "${(progress * 100.0).roundToInt()}%"
        graphic = content
    }
}
