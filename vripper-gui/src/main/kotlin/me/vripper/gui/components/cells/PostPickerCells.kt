package me.vripper.gui.components.cells

import atlantafx.base.theme.Styles
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.image.ImageView
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import javafx.scene.shape.Rectangle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.vripper.gui.components.rowActionButton
import me.vripper.gui.components.views.formatPostHosts
import me.vripper.gui.components.views.postPreviewCacheKey
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.runLater
import me.vripper.gui.model.ThreadSelectionModel
import me.vripper.gui.utils.Preview
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.showPreviewOnHover
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/** Post column: 42 px thumbnail, title and `#index · by author · date` subline. */
internal class PostPickerPostCell(
    private val scope: CoroutineScope,
    private val preview: Preview,
) : TableCell<ThreadSelectionModel, ThreadSelectionModel>() {

    private var boundPost: ThreadSelectionModel? = null
    private var thumbnailJob: Job? = null
    private var thumbnailUrl: String? = null

    private val thumbnailImage = ImageView().apply {
        fitWidth = THUMB_SIZE
        fitHeight = THUMB_SIZE
        isPreserveRatio = true
        isSmooth = true
        isCache = true
        isVisible = false
    }
    private val thumbnailClip = Rectangle(THUMB_SIZE, THUMB_SIZE).apply {
        arcWidth = 16.0
        arcHeight = 16.0
    }
    private val thumbnailPlaceholder = FontIcon.of(Feather.IMAGE).apply {
        iconSize = 16

    }
    private val thumbnailBox = StackPane(thumbnailImage, thumbnailPlaceholder).apply {
        minWidth = THUMB_SIZE
        prefWidth = THUMB_SIZE
        maxWidth = THUMB_SIZE
        minHeight = THUMB_SIZE
        prefHeight = THUMB_SIZE
        maxHeight = THUMB_SIZE
        alignment = Pos.CENTER
        isFocusTraversable = true
        styleClass.add("vripper-post-thumb")
    }
    private val thumbnailTooltip = Tooltip("No previews")

    private val titleLabel = Label().apply {
        addClass(Typography.ITEM_TITLE)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val indexLabel = sublineLabel()
    private val firstSeparator = sublineSeparator()
    private val authorLabel = sublineLabel()
    private val secondSeparator = sublineSeparator()
    private val dateLabel = sublineLabel()
    private val subline = HBox(4.0).apply {
        alignment = Pos.CENTER_LEFT
        children.addAll(indexLabel, firstSeparator, authorLabel, secondSeparator, dateLabel)
    }
    private val copy = VBox(4.0, titleLabel, subline).apply {
        alignment = Pos.CENTER_LEFT
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
        HBox.setHgrow(this, Priority.ALWAYS)
    }
    private val content = HBox(11.0, thumbnailBox, copy).apply {
        alignment = Pos.CENTER_LEFT
        maxWidth = Double.MAX_VALUE
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.addAll("vripper-table-cell", "vripper-table-first-cell")

        thumbnailImage.clip = thumbnailClip
        thumbnailClip.widthProperty().bind(thumbnailBox.widthProperty())
        thumbnailClip.heightProperty().bind(thumbnailBox.heightProperty())
        Tooltip.install(thumbnailBox, thumbnailTooltip)

        thumbnailBox.showPreviewOnHover(
            preview = preview,
            enabledProvider = { previewSource() != null },
            sourceProvider = { previewSource() },
        )
        thumbnailBox.focusedProperty().addListener { _, _, focused ->
            if (focused) {
                showPreviewAtThumbnail()
            } else {
                preview.cleanup()
            }
        }
    }

    private fun sublineLabel(): Label = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
    }

    private fun sublineSeparator(): Label = Label("·").apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED, "vripper-picker-sep")
    }

    private fun previewSource(): Pair<String, List<String>>? {
        val post = boundPost ?: return null
        val images = post.previewList.filter { it.isNotBlank() }.distinct().take(4)
        if (images.isEmpty()) return null
        return postPreviewCacheKey(post.threadId, post.postId) to images
    }

    private fun showPreviewAtThumbnail() {
        val source = previewSource() ?: return
        val bounds = thumbnailBox.localToScreen(thumbnailBox.boundsInLocal) ?: return
        preview.cleanup()
        preview.previewPopup.apply {
            x = bounds.minX + 20.0
            y = bounds.minY + 10.0
        }
        preview.display(source.first, source.second)
    }

    override fun updateItem(item: ThreadSelectionModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            clear()
            graphic = null
            return
        }
        if (boundPost !== item) {
            bind(item)
        }
        graphic = content
    }

    private fun bind(post: ThreadSelectionModel) {
        clear()
        boundPost = post
        thumbnailTooltip.text = "Hover to preview up to 4 images"
        titleLabel.text = post.title.ifBlank { "Post #${post.index}" }

        val hasAuthor = post.author.isNotBlank()
        val hasDate = post.postDate.isNotBlank()
        indexLabel.text = "#${post.index}"
        authorLabel.text = if (hasAuthor) "by ${post.author.trim()}" else ""
        authorLabel.isVisible = hasAuthor
        authorLabel.isManaged = hasAuthor
        dateLabel.text = post.postDate.trim()
        dateLabel.isVisible = hasDate
        dateLabel.isManaged = hasDate
        firstSeparator.isVisible = hasAuthor || hasDate
        firstSeparator.isManaged = hasAuthor || hasDate
        secondSeparator.isVisible = hasAuthor && hasDate
        secondSeparator.isManaged = hasAuthor && hasDate

        val firstPreview = post.previewList.firstOrNull { it.isNotBlank() }
        if (firstPreview == null) {
            markNoPreviews()
        } else {
            thumbnailBox.styleClass.remove("vripper-post-thumb-empty")
            thumbnailImage.image = null
            thumbnailImage.isVisible = false
            thumbnailPlaceholder.isVisible = true
            loadThumbnail(post, firstPreview)
        }
    }

    private fun markNoPreviews() {
        thumbnailTooltip.text = "No previews"
        thumbnailBox.styleClass.remove("vripper-post-thumb-empty")
        thumbnailBox.styleClass.add("vripper-post-thumb-empty")
        thumbnailImage.image = null
        thumbnailImage.isVisible = false
        thumbnailPlaceholder.isVisible = true
    }

    private fun loadThumbnail(post: ThreadSelectionModel, url: String) {
        if (boundPost === post && thumbnailUrl == url &&
            (thumbnailImage.image != null || thumbnailJob?.isActive == true)
        ) {
            return
        }
        thumbnailJob?.cancel()
        thumbnailUrl = url
        thumbnailJob = scope.launch {
            val bytes = fetchThumbnailBytes(
                postPreviewCacheKey(post.threadId, post.postId),
                url,
            )
            val image = decodeThumbnail(bytes)
            runLater {
                if (boundPost === post && thumbnailUrl == url) {
                    thumbnailImage.image = image
                    thumbnailImage.isVisible = image != null
                    thumbnailPlaceholder.isVisible = image == null
                }
            }
        }
    }

    private fun clear() {
        thumbnailJob?.cancel()
        thumbnailJob = null
        thumbnailUrl = null
        if (boundPost != null) {
            preview.cleanup()
        }
        boundPost = null
        titleLabel.text = ""
        indexLabel.text = ""
        authorLabel.text = ""
        dateLabel.text = ""
        thumbnailImage.image = null
        thumbnailImage.isVisible = false
        thumbnailPlaceholder.isVisible = true
        thumbnailBox.styleClass.remove("vripper-post-thumb-empty")
        thumbnailTooltip.text = "No previews"
    }

    private companion object {
        const val THUMB_SIZE = 42.0
    }
}

/** Images column: image count (or No images) plus the host breakdown. */
internal class PostPickerImagesCell : TableCell<ThreadSelectionModel, ThreadSelectionModel>() {

    private val countLabel = Label().apply {
        addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
    }
    private val suffixLabel = Label("images").apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
    }
    private val noImagesLabel = Label("No images").apply {
        addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
    }
    private val primary = HBox(4.0, countLabel, suffixLabel, noImagesLabel).apply {
        alignment = Pos.BASELINE_LEFT
    }
    private val hostsLabel = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }
    private val content = VBox(4.0, primary, hostsLabel).apply {
        alignment = Pos.CENTER_LEFT
        maxWidth = Double.MAX_VALUE
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: ThreadSelectionModel?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        val hasImages = item.imageCount > 0
        countLabel.text = item.imageCount.toString()
        countLabel.isVisible = hasImages
        countLabel.isManaged = hasImages
        suffixLabel.isVisible = hasImages
        suffixLabel.isManaged = hasImages
        noImagesLabel.isVisible = !hasImages
        noImagesLabel.isManaged = !hasImages
        hostsLabel.text = if (hasImages) formatPostHosts(item.hosts) else "—"
        graphic = content
    }
}

/** Text cell for the optional post columns exposed by the column menu. */
internal class PostPickerTextCell(
    private val mono: Boolean = false,
) : TableCell<ThreadSelectionModel, String>() {

    private val label = Label().apply {
        addClass(Typography.META)
        if (mono) addClass(Typography.MONO)
        maxWidth = Double.MAX_VALUE
        textOverrun = OverrunStyle.ELLIPSIS
    }

    init {
        alignment = Pos.CENTER_LEFT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.add("vripper-table-cell")
    }

    override fun updateItem(item: String?, empty: Boolean) {
        super.updateItem(item, empty)
        if (empty || item == null) {
            graphic = null
            return
        }
        label.text = item.ifBlank { "—" }
        graphic = label
    }
}

/** Row actions: download this post and open its link. */
internal class PostPickerActionsCell(
    private val onDownload: (ThreadSelectionModel) -> Unit,
    private val onOpenLink: (ThreadSelectionModel) -> Unit,
) : TableCell<ThreadSelectionModel, ThreadSelectionModel>() {

    private val downloadButton = rowActionButton(Feather.DOWNLOAD, "Download this post", primary = true) {
        currentPost()?.let(onDownload)
    }
    private val openButton = rowActionButton(Feather.EXTERNAL_LINK, "Open link for this post") {
        currentPost()?.let(onOpenLink)
    }
    private val actions = HBox(2.0, downloadButton, openButton).apply {
        alignment = Pos.CENTER_RIGHT
        styleClass.add("vripper-row-actions")
    }

    init {
        alignment = Pos.CENTER_RIGHT
        contentDisplay = ContentDisplay.GRAPHIC_ONLY
        styleClass.addAll("vripper-table-cell", "vripper-table-actions-cell")
    }

    private fun currentPost(): ThreadSelectionModel? = tableRow?.item ?: item

    override fun updateItem(item: ThreadSelectionModel?, empty: Boolean) {
        super.updateItem(item, empty)
        graphic = if (empty || item == null) null else actions
    }
}
