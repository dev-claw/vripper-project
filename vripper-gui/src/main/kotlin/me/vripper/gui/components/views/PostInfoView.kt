package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import javafx.beans.binding.Bindings
import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.value.ObservableValue
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.geometry.Side
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.layout.*
import javafx.scene.shape.Rectangle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filter
import me.vripper.entities.Status
import me.vripper.gui.components.PostNamingSection
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.components.rowActionIcon
import me.vripper.gui.controller.PostController
import me.vripper.gui.controller.PostsTabController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.View
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.runLater
import me.vripper.gui.fx.tooltip
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.*
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

class PostInfoView : View() {
    private val postController: PostController by inject()
    private val postsController: PostsTabController by inject()
    private val widgetsController: WidgetsController by inject()
    private val coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val namingSection = PostNamingSection(coroutineScope, postController)
    private val postModel: PostModel = PostModel(
        -1, -1, "", 0.0, "", "", 0, 0, "", "", -1, "", "", "", emptyList(), emptyList(), 0
    )

    @Volatile
    private var selectionToken = 0L
    private var detailJob: Job? = null
    private var postUpdatesJob: Job? = null
    private var metadataUpdatesJob: Job? = null
    private var queueUpdatesJob: Job? = null
    private var coverJob: Job? = null
    private val hasPost = SimpleBooleanProperty(false)
    private val loadingPost = SimpleBooleanProperty(false)

    private val coverImage = ImageView().apply {
        isPreserveRatio = true
        isSmooth = true
        isCache = true
    }
    private val coverPlaceholder = FontIcon.of(Feather.IMAGE).apply {
        iconSize = 32
        styleClass.addAll(Styles.TEXT_MUTED, "vripper-icon-thumb")
    }
    private lateinit var cover: StackPane

    var onClose: (() -> Unit)? = null

    override val root = VBox().apply {
        id = "postinfo_panel"
        minWidth = 280.0
        prefWidth = 306.0
        styleClass.add("vripper-inspector")
    }

    init {
        val titleText = Bindings.createStringBinding(
            {
                when {
                    hasPost.get() && postModel.title.isNotBlank() -> postModel.title
                    hasPost.get() && postModel.folderName.isNotBlank() -> postModel.folderName
                    hasPost.get() -> "Post ${postModel.vgPostId}"
                    loadingPost.get() -> "Loading…"
                    else -> "No download selected"
                }
            },
            hasPost,
            loadingPost,
            postModel.titleProperty,
            postModel.folderNameProperty,
        )
        val subtitleText = Bindings.createStringBinding(
            {
                when {
                    hasPost.get() -> listOfNotNull(
                        postModel.hosts.takeIf { it.isNotBlank() },
                        postModel.total.takeIf { it > 0 }?.let { "$it images" },
                        postModel.prefixId.takeIf { it.isNotBlank() },
                        postModel.author.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { "Download details" }

                    loadingPost.get() -> "Loading download details…"
                    else -> "Select a download to see its details"
                }
            },
            hasPost,
            loadingPost,
            postModel.hostsProperty,
            postModel.totalProperty,
            postModel.prefixIdProperty,
            postModel.authorProperty,
        )
        val statusText = Bindings.createStringBinding(
            { postModel.status.ifBlank { "—" }.displayStatusLabel() },
            postModel.statusProperty,
        )
        val progressText = Bindings.createStringBinding(
            {
                if (postModel.total > 0) {
                    "${postModel.done} / ${postModel.total} · ${
                        (postModel.progress.coerceIn(
                            0.0,
                            1.0
                        ) * 100.0).roundToInt()
                    }%"
                } else {
                    "—"
                }
            },
            postModel.doneProperty,
            postModel.totalProperty,
            postModel.progressProperty,
        )
        val progressNote = Bindings.createStringBinding(
            {
                buildList {
                    val remaining = (postModel.total - postModel.done).coerceAtLeast(0)
                    if (remaining > 0) add("$remaining images left")
                    if (postModel.order > 0) add("Queue #${postModel.order}")
                    if (isEmpty()) add(postModel.progressCount.ifBlank { postModel.status.displayStatusLabel() })
                }.joinToString(" · ")
            },
            postModel.totalProperty,
            postModel.doneProperty,
            postModel.orderProperty,
            postModel.progressCountProperty,
            postModel.statusProperty,
        )

        // Header
        val header = HBox(8.0).apply {
            alignment = Pos.CENTER_LEFT
            minHeight = 38.0
            prefHeight = 38.0
            maxHeight = 38.0
            padding = Insets(0.0, 12.0, 0.0, 16.0)
            styleClass.add("vripper-inspector-head")
            children.add(
                Label("DETAILS").apply {
                    addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
                }
            )
            children.add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
            children.add(
                Button(
                    "",
                    iconGraphic(rowActionIcon(Feather.X)),
                ).apply {
                    addClass(Styles.FLAT, "vripper-inspector-close")
                    contentDisplay = ContentDisplay.GRAPHIC_ONLY
                    minWidth = 25.0
                    prefWidth = 25.0
                    maxWidth = 25.0
                    minHeight = 25.0
                    prefHeight = 25.0
                    maxHeight = 25.0
                    tooltip("Close details panel [F7]")
                    setOnAction { onClose?.invoke() }
                }
            )
        }

        // Cover preview
        val coverBadge = Label().apply {
            textProperty().bind(
                Bindings.createStringBinding(
                    {
                        when {
                            postModel.total > 0 -> "${postModel.total} images"
                            postModel.progressCount.isNotBlank() -> postModel.progressCount
                            else -> ""
                        }
                    },
                    postModel.totalProperty,
                    postModel.progressCountProperty,
                )
            )
            addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD)
            style = "-fx-background-color: rgba(4,7,12,0.66); -fx-background-radius: 6;" +
                    " -fx-padding: 4 8 4 8; -fx-text-fill: white;"
        }
        coverBadge.visibleProperty().bind(coverBadge.textProperty().isNotEmpty)
        cover = StackPane(coverImage, coverPlaceholder, coverBadge).apply {
            alignment = Pos.CENTER
            minHeight = DEFAULT_COVER_HEIGHT
            prefHeight = DEFAULT_COVER_HEIGHT
            maxHeight = DEFAULT_COVER_HEIGHT
            minWidth = 0.0
            prefWidth = 0.0
            maxWidth = Double.MAX_VALUE
            padding = Insets(COVER_PADDING)
            style = "-fx-background-color: -color-bg-subtle; -fx-background-radius: 8;" +
                    " -fx-border-color: -color-border-subtle; -fx-border-radius: 8; -fx-border-width: 1;"
        }
        cover.clip = Rectangle().apply {
            widthProperty().bind(cover.widthProperty())
            heightProperty().bind(cover.heightProperty())
            arcWidth = 16.0
            arcHeight = 16.0
        }
        cover.widthProperty().addListener { _, _, _ -> updateCoverLayout() }
        StackPane.setAlignment(coverBadge, Pos.BOTTOM_RIGHT)
        StackPane.setMargin(coverBadge, Insets(0.0, 8.0, 8.0, 0.0))
        updateCoverLayout()

        val titleLabel = Label().apply {
            addClass(Typography.HEADING)
            textProperty().bind(titleText)
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        val subtitleLabel = Label().apply {
            addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
            textProperty().bind(subtitleText)
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }

        // Progress
        val statusLabel = Label().apply {
            addClass(Typography.SECONDARY)
            textProperty().bind(statusText)
        }
        val progressValueLabel = Label().apply {
            addClass(Typography.SECONDARY, Typography.WEIGHT_BOLD)
            textProperty().bind(progressText)
        }
        val progressRow =
            HBox(8.0, statusLabel, Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }, progressValueLabel).apply {
                alignment = Pos.CENTER_LEFT
            }
        val progressBar = ProgressBar().apply {
            progressProperty().bind(postModel.progressProperty)
            maxWidth = Double.MAX_VALUE
            prefHeight = 7.0
            minHeight = 7.0
            maxHeight = 7.0
            style = "-fx-padding: 0;"
        }

        fun styleProgressBar() {
            progressBar.styleClass.removeAll(Styles.SUCCESS, Styles.DANGER, Styles.WARNING)
            when (parseStatus(postModel.status)) {
                Status.FINISHED -> progressBar.styleClass.add(Styles.SUCCESS)
                Status.ERROR -> progressBar.styleClass.add(Styles.DANGER)
                Status.STOPPED -> progressBar.styleClass.add(Styles.WARNING)
                else -> {}
            }
        }
        styleProgressBar()
        postModel.statusProperty.addListener { _, _, _ -> styleProgressBar() }
        val progressNoteLabel = Label().apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            textProperty().bind(progressNote)
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }

        // Actions
        val primaryButton = Button().apply {
            addClass(Styles.SMALL)
            maxWidth = Double.MAX_VALUE
            minHeight = 30.0
            contentDisplay = javafx.scene.control.ContentDisplay.LEFT
            graphicTextGap = 6.0
        }
        val openButton = Button().apply {
            addClass(Styles.SMALL)
            maxWidth = Double.MAX_VALUE
            minHeight = 30.0
            contentDisplay = javafx.scene.control.ContentDisplay.LEFT
            graphicTextGap = 6.0
        }
        val moreButton = Button("", iconGraphic(FontIcon.of(Feather.MORE_HORIZONTAL))).apply {
            addClass(Styles.FLAT, Styles.SMALL)
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            minWidth = 30.0
            minHeight = 30.0
            tooltip("More actions")
            setOnAction {
                if (postModel.id > 0) {
                    postsController.buildContextMenu { postModel }.show(this, Side.BOTTOM, 0.0, 0.0)
                }
            }
        }
        HBox.setHgrow(primaryButton, Priority.ALWAYS)
        HBox.setHgrow(openButton, Priority.ALWAYS)

        fun openFolderOrLink() {
            val local = widgetsController.currentSettings.localSession
            if (local) {
                if (postModel.path.isNotBlank()) openFileDirectory(postModel.path)
            } else if (postModel.url.isNotBlank()) {
                openLink(postModel.url)
            }
        }

        fun updateActions() {
            val status = parseStatus(postModel.status)
            val local = widgetsController.currentSettings.localSession
            val active = status == Status.PENDING || status == Status.DOWNLOADING
            val finished = status == Status.FINISHED
            primaryButton.text = when {
                active -> "Pause"
                finished -> if (local) "Open folder" else "Open link"
                else -> "Start"
            }
            primaryButton.graphic = iconGraphic(
                FontIcon.of(
                    when {
                        active -> Feather.PAUSE
                        finished -> if (local) Feather.FOLDER else Feather.LINK
                        else -> Feather.PLAY
                    }
                ).apply { iconSize = 13 }
            )
            primaryButton.setOnAction {
                if (postModel.id <= 0) return@setOnAction
                when {
                    active -> postsController.stopPost(postModel)
                    finished -> openFolderOrLink()
                    else -> postsController.startPost(postModel)
                }
            }
            openButton.text = if (local) "Open folder" else "Open link"
            openButton.graphic = iconGraphic(
                FontIcon.of(if (local) Feather.FOLDER else Feather.LINK).apply { iconSize = 13 }
            )
            openButton.setOnAction { if (postModel.id > 0) openFolderOrLink() }
            val showSecondary = !finished && postModel.id > 0
            openButton.isVisible = showSecondary
            openButton.isManaged = showSecondary
            primaryButton.isDisable = postModel.id <= 0
            moreButton.isDisable = postModel.id <= 0
        }
        updateActions()
        postModel.statusProperty.addListener { _, _, _ -> updateActions() }
        widgetsController.currentSettings.localSessionProperty.addListener { _, _, _ -> updateActions() }
        val actionsRow = HBox(6.0, primaryButton, openButton, moreButton).apply {
            alignment = Pos.CENTER_LEFT
        }

        val rule = Region().apply {
            minHeight = 1.0
            prefHeight = 1.0
            maxHeight = 1.0
            styleClass.add("vripper-inspector-rule")
        }
        val namingTitle = Label("STORAGE & NAMING").apply {
            addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
        }
        val namingRule = Region().apply {
            minHeight = 1.0
            prefHeight = 1.0
            maxHeight = 1.0
            styleClass.add("vripper-inspector-rule")
        }
        val sectionTitle = Label("DOWNLOAD INFO").apply {
            addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
        }

        val sourceLabel = Label().apply {
            addClass(Typography.SECONDARY, "vripper-inspector-link")
            textProperty().bind(
                Bindings.createStringBinding(
                    { postModel.url.ifBlank { "—" } },
                    postModel.urlProperty,
                )
            )
            isWrapText = true
            maxWidth = Double.MAX_VALUE
            setOnMouseClicked {
                if (postModel.url.isNotBlank()) openLink(postModel.url)
            }
        }
        val hostLabel = Label().apply {
            addClass(Typography.SECONDARY)
            textProperty().bind(
                Bindings.createStringBinding(
                    {
                        val hosts = postModel.hosts
                        when {
                            hosts.isBlank() -> "—"
                            postModel.total > 0 -> "$hosts (${postModel.total} images)"
                            else -> hosts
                        }
                    },
                    postModel.hostsProperty,
                    postModel.totalProperty,
                )
            )
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        val pathLabel = Label().apply {
            addClass(Typography.META, Typography.MONO)
            textProperty().bind(
                Bindings.createStringBinding(
                    { postModel.path.ifBlank { "—" } },
                    postModel.pathProperty,
                )
            )
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        val queueLabel = Label().apply {
            addClass(Typography.SECONDARY)
            textProperty().bind(
                Bindings.createStringBinding(
                    {
                        val order = postModel.order
                        if (order > 0) {
                            val summary = postsController.summary
                            val totalQueued = summary.queued + summary.downloading
                            if (totalQueued > 0) "#$order of $totalQueued" else "#$order"
                        } else {
                            "—"
                        }
                    },
                    postModel.orderProperty,
                    postsController.summaryProperty,
                )
            )
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        val addedLabel = Label().apply {
            addClass(Typography.SECONDARY)
            textProperty().bind(
                Bindings.createStringBinding(
                    { postModel.addedOn.ifBlank { "—" } },
                    postModel.addedOnProperty,
                )
            )
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }

        fun metaRow(name: String, value: Node): HBox {
            val keyLabel = Label(name).apply {
                addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                minWidth = 86.0
                prefWidth = 86.0
                maxWidth = 86.0
            }
            return HBox(8.0, keyLabel, value).apply {
                alignment = Pos.TOP_LEFT
                HBox.setHgrow(value, Priority.ALWAYS)
            }
        }

        val hostRow = metaRow("Host", hostLabel)
        val sourceRow = metaRow("Source", sourceLabel)
        val pathRow = metaRow("Saved to", pathLabel)
        val queueRow = metaRow("Queue", queueLabel)
        val addedRow = metaRow("Added", addedLabel)

        fun conditionalRow(name: String, property: ObservableValue<String>): HBox {
            val value = Label().apply {
                addClass(Typography.SECONDARY)
                textProperty().bind(
                    Bindings.createStringBinding({ property.value.ifBlank { "—" } }, property)
                )
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
            val row = metaRow(name, value)
            row.visibleProperty().bind(Bindings.createBooleanBinding({ property.value.isNotBlank() }, property))
            row.managedProperty().bind(row.visibleProperty())
            return row
        }

        val authorRow = conditionalRow("Author", postModel.authorProperty)
        val postedRow = conditionalRow("Posted", postModel.postDateProperty)
        val editedRow = conditionalRow("Edited", postModel.editedProperty)
        val prefixRow = conditionalRow("Prefix", postModel.prefixIdProperty)
        val altTitlesLabel = Label().apply {
            addClass(Typography.SECONDARY)
            textProperty().bind(
                Bindings.createStringBinding(
                    { postModel.altTitles.joinToString(", ") },
                    postModel.altTitlesProperty,
                )
            )
            isWrapText = true
            maxWidth = Double.MAX_VALUE
        }
        val altTitlesRow = metaRow("Other titles", altTitlesLabel).apply {
            visibleProperty().bind(
                Bindings.createBooleanBinding(
                    { postModel.altTitles.isNotEmpty() },
                    postModel.altTitlesProperty
                )
            )
            managedProperty().bind(visibleProperty())
        }

        val contentVBox = VBox().apply {
            padding = Insets(14.0, 15.0, 12.0, 15.0)
            children.addAll(
                cover,
                titleLabel,
                subtitleLabel,
                progressRow,
                progressBar,
                progressNoteLabel,
                actionsRow,
                rule,
                namingTitle,
                namingSection,
                namingRule,
                sectionTitle,
                sourceRow,
                hostRow,
                pathRow,
                queueRow,
                addedRow,
                authorRow,
                postedRow,
                editedRow,
                prefixRow,
                altTitlesRow,
            )
        }
        VBox.setMargin(titleLabel, Insets(12.0, 0.0, 0.0, 0.0))
        VBox.setMargin(subtitleLabel, Insets(3.0, 0.0, 12.0, 0.0))
        VBox.setMargin(progressRow, Insets(0.0, 0.0, 6.0, 0.0))
        VBox.setMargin(progressNoteLabel, Insets(5.0, 0.0, 0.0, 0.0))
        VBox.setMargin(actionsRow, Insets(12.0, 0.0, 0.0, 0.0))
        VBox.setMargin(rule, Insets(14.0, 0.0, 11.0, 0.0))
        VBox.setMargin(namingTitle, Insets(0.0, 0.0, 7.0, 0.0))
        VBox.setMargin(namingSection, Insets(0.0, 0.0, 12.0, 0.0))
        VBox.setMargin(namingRule, Insets(0.0, 0.0, 11.0, 0.0))
        VBox.setMargin(sectionTitle, Insets(0.0, 0.0, 7.0, 0.0))
        for (row in listOf(
            sourceRow,
            hostRow,
            pathRow,
            queueRow,
            addedRow,
            authorRow,
            postedRow,
            editedRow,
            prefixRow,
            altTitlesRow
        )) {
            VBox.setMargin(row, Insets(4.0, 0.0, 0.0, 0.0))
        }
        val scroll = ScrollPane(contentVBox).apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            style = "-fx-background-color: transparent; -fx-border-width: 0; -fx-padding: 0;"
        }
        VBox.setVgrow(scroll, Priority.ALWAYS)

        val photosButton = Button("Open post window", iconGraphic(FontIcon.of(Feather.IMAGE))).apply {
            addClass(Styles.SMALL)
            maxWidth = Double.MAX_VALUE
            minHeight = 30.0
            alignment = Pos.CENTER
            contentDisplay = javafx.scene.control.ContentDisplay.LEFT
            graphicTextGap = 6.0
            setOnAction {
                if (postModel.id > 0) postsController.openPostWindow(postModel)
            }
        }
        HBox.setHgrow(photosButton, Priority.ALWAYS)
        val footer = HBox(photosButton).apply {
            maxWidth = Double.MAX_VALUE
            padding = Insets(10.0, 15.0, 12.0, 15.0)
            style = "-fx-border-color: -color-border-subtle; -fx-border-width: 1 0 0 0;"
        }

        namingSection.bindModel(postModel)
        root.children.addAll(header, scroll, footer)
    }

    fun focusRename(post: PostModel) {
        if (postModel.id != post.id || !hasPost.get()) {
            setPostId(post.id, post)
        }
        runLater { namingSection.focusEditor() }
    }

    fun autoRenamePost(post: PostModel) {
        if (postModel.id != post.id || !hasPost.get()) {
            setPostId(post.id, post)
        }
        runLater { namingSection.autoRename() }
    }

    fun setPostId(id: Long?, initial: PostModel? = null) {
        namingSection.resetForPost()
        detailJob?.cancel()
        postUpdatesJob?.cancel()
        metadataUpdatesJob?.cancel()
        queueUpdatesJob?.cancel()
        coverJob?.cancel()
        detailJob = null
        postUpdatesJob = null
        metadataUpdatesJob = null
        queueUpdatesJob = null
        coverJob = null
        val token = ++selectionToken

        if (id == null) {
            loadingPost.set(false)
            hasPost.set(false)
            clearPostModel()
            resetCover()
            return
        }

        loadingPost.set(true)
        hasPost.set(false)
        resetCover()
        if (initial != null) {
            applySnapshot(initial, id)
            hasPost.set(true)
            loadingPost.set(false)
        } else {
            clearPostModel()
        }

        val initialPreviews = initial?.previewList
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()
        coverJob = coroutineScope.launch {
            val previews = if (initialPreviews.isNotEmpty()) {
                initialPreviews
            } else {
                try {
                    postsController.findPreviews(id)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            val url = previews.firstOrNull { it.isNotBlank() } ?: return@launch
            val bytes = try {
                ImageCacheManager.load(id, url)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                ByteArray(0)
            }
            val image = if (bytes.isEmpty()) null else runCatching { Image(ByteArrayInputStream(bytes)) }.getOrNull()
            runLater {
                if (token != selectionToken) return@runLater
                postModel.previewList.setAll(previews)
                coverImage.image = image
                updateCoverLayout()
            }
        }

        detailJob = coroutineScope.launch {
            val model: PostModel? = postController.find(id)
            if (token != selectionToken) {
                return@launch
            }
            if (model == null) {
                if (initial == null) {
                    runLater {
                        if (token == selectionToken && !hasPost.get()) {
                            loadingPost.set(false)
                            clearPostModel()
                            resetCover()
                        }
                    }
                }
                return@launch
            }
            runLater {
                if (token != selectionToken) return@runLater
                applySnapshot(model, id)
                hasPost.set(true)
                loadingPost.set(false)
            }
        }

        postUpdatesJob = coroutineScope.launch {
            postController.postStateUpdates.collect { update ->
                val post = update.upserts.firstOrNull { it.id == id } ?: return@collect
                runLater {
                    if (token != selectionToken) return@runLater
                    postModel.status = post.status.stringValue.lowercase().replaceFirstChar { it.uppercase() }
                    postModel.progressCount = postController.progressCount(
                        post.total, post.done, post.downloaded
                    )
                    postModel.done = post.done
                    postModel.progress = postController.progress(
                        post.total, post.done
                    )
                    postModel.path = post.getDownloadFolder()
                    postModel.folderName = post.folderName
                }
            }
        }

        metadataUpdatesJob = coroutineScope.launch {
            postController.updateMetadataFlow.filter { it.postIdRef == id }.collect {
                runLater {
                    if (token != selectionToken) return@runLater
                    postModel.altTitles.setAll(it.data.resolvedNames)
                }
            }
        }

        queueUpdatesJob = coroutineScope.launch {
            postController.queueRanks.collect { ranks ->
                val rank = ranks.rankOf(id) ?: -1L
                runLater {
                    if (token != selectionToken) return@runLater
                    postModel.order = rank
                }
            }
        }
    }

    private fun applySnapshot(model: PostModel, id: Long) {
        postModel.apply {
            this.id = model.id
            this.vgPostId = model.vgPostId
            this.vgThreadId = model.vgThreadId
            this.title = model.title
            this.progress = model.progress
            this.status = model.status.lowercase().replaceFirstChar { it.uppercase() }
            this.url = model.url
            this.done = model.done
            this.total = model.total
            this.hosts = model.hosts
            this.addedOn = model.addedOn
            this.prefixId = model.prefixId
            this.order = postController.queueRanks.value.rankOf(id) ?: model.order
            this.path = model.path
            this.folderName = model.folderName
            this.progressCount = model.progressCount
            this.previewList.setAll(model.previewList)
            this.altTitles.setAll(model.altTitles)
            this.author = model.author
            this.postDate = model.postDate
            this.edited = model.edited
        }
    }

    private fun clearPostModel() {
        clearPostInfoModel(postModel)
    }

    private fun resetCover() {
        coverImage.image = null
        updateCoverLayout()
    }

    private fun updateCoverLayout() {
        if (!::cover.isInitialized) return
        val image = coverImage.image
        val hasImage = image != null && image.width > 0.0 && image.height > 0.0
        val maxInnerWidth = ((cover.width.takeIf { it > 0.0 } ?: DEFAULT_COVER_WIDTH) - COVER_PADDING * 2)
            .coerceAtLeast(1.0)
        if (!hasImage) {
            coverImage.isVisible = false
            coverPlaceholder.isVisible = true
            setCoverHeight(DEFAULT_COVER_HEIGHT)
            return
        }
        val imageAspect = image!!.height / image.width
        val uncappedHeight = maxInnerWidth * imageAspect
        val displayWidth: Double
        val displayHeight: Double
        if (uncappedHeight > MAX_COVER_IMAGE_HEIGHT) {
            displayHeight = MAX_COVER_IMAGE_HEIGHT
            displayWidth = displayHeight / imageAspect
        } else {
            displayWidth = maxInnerWidth
            displayHeight = uncappedHeight
        }
        coverImage.fitWidth = displayWidth
        coverImage.fitHeight = displayHeight
        coverImage.isVisible = true
        coverPlaceholder.isVisible = false
        setCoverHeight(displayHeight + COVER_PADDING * 2)
    }

    private fun setCoverHeight(height: Double) {
        if (cover.minHeight == height && cover.prefHeight == height && cover.maxHeight == height) return
        cover.minHeight = height
        cover.prefHeight = height
        cover.maxHeight = height
    }

    private companion object {
        const val DEFAULT_COVER_WIDTH = 276.0
        const val DEFAULT_COVER_HEIGHT = 210.0
        const val MAX_COVER_IMAGE_HEIGHT = 420.0
        const val COVER_PADDING = 10.0
    }
}

internal fun clearPostInfoModel(postModel: PostModel) {
    postModel.apply {
        this.id = -1
        this.vgPostId = -1
        this.vgThreadId = 0
        this.title = ""
        this.progress = 0.0
        this.status = ""
        this.url = ""
        this.done = 0
        this.total = 0
        this.hosts = ""
        this.addedOn = ""
        this.order = -1
        this.path = ""
        this.folderName = ""
        this.progressCount = ""
        this.previewList.clear()
        this.altTitles.clear()
        this.author = ""
        this.postDate = ""
        this.edited = ""
        this.prefixId = ""
    }
}
