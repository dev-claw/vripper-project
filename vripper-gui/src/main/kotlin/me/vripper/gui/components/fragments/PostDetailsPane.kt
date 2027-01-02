package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.beans.InvalidationListener
import javafx.beans.binding.Bindings
import javafx.collections.ListChangeListener
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.vripper.entities.CustomField
import me.vripper.entities.Status
import me.vripper.gui.components.*
import me.vripper.gui.controller.PostController
import me.vripper.gui.fx.FormGrid
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.tooltip
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.*
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import kotlin.math.roundToInt

/**
 * Details inspector for the post currently open in the workspace. A pinned
 * summary keeps the post identity, aggregate progress and Start/Stop visible;
 * metadata and automation live in separate tabs underneath.
 */
class PostDetailsPane(
    private val postController: PostController,
    private val scope: CoroutineScope,
    private val onClose: () -> Unit = {},
) {

    private var model: PostModel? = null
    private val namingSection = PostNamingSection(scope, postController).apply {
        maxWidth = Double.MAX_VALUE
    }

    private val link = valueField()
    private val author = valueField()
    private val title = valueField()
    private val altTitles = valueField()
    private val status = valueField()
    private val queuePosition = valueField()
    private val path = valueField().apply { styleClass.add(Typography.MONO) }
    private val total = valueField()
    private val hosts = valueField()
    private val prefix = valueField()
    private val addedOn = valueField()
    private val automation = valueField()
    private val missingFields = valueField()
    private val actionError = valueField()
    private val customFieldsEditor = TextArea().apply {
        styleClass.add(Typography.SECONDARY)
        prefRowCount = 4
        promptText = "name=value, one per line"
    }
    private val startButton = Button("Start", iconGraphic(FontIcon.of(Feather.PLAY).apply { iconSize = 13 })).apply {
        addClass(Styles.SMALL)
        contentDisplay = ContentDisplay.LEFT
        graphicTextGap = 5.0
        maxWidth = Double.MAX_VALUE
        setOnAction { model?.let { scope.launch { postController.start(listOf(it.id)) } } }
    }
    private val stopButton = Button("Stop", iconGraphic(FontIcon.of(Feather.SQUARE).apply { iconSize = 13 })).apply {
        addClass(Styles.SMALL)
        contentDisplay = ContentDisplay.LEFT
        graphicTextGap = 5.0
        maxWidth = Double.MAX_VALUE
        setOnAction { model?.let { scope.launch { postController.stop(listOf(it.id)) } } }
    }
    private val saveFieldsButton =
        Button("Save fields", iconGraphic(FontIcon.of(Feather.SAVE).apply { iconSize = 13 })).apply {
            addClass(Styles.SMALL)
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 5.0
            setOnAction {
                val current = model ?: return@setOnAction
                val fields = customFieldsEditor.text.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it.contains("=") }
                    .map {
                        val name = it.substringBefore("=").trim()
                        val value = it.substringAfter("=").trim()
                        CustomField(name, value)
                    }
                    .toList()
                scope.launch { postController.updateCustomFields(current.id, fields) }
            }
        }
    private val runButton = Button("Run action", iconGraphic(FontIcon.of(Feather.PLAY).apply { iconSize = 13 })).apply {
        addClass(Styles.SMALL)
        contentDisplay = ContentDisplay.LEFT
        graphicTextGap = 5.0
        setOnAction { model?.let { scope.launch { postController.runAction(it.id) } } }
    }
    private val retryButton =
        Button("Retry action", iconGraphic(FontIcon.of(Feather.REFRESH_CW).apply { iconSize = 13 })).apply {
            addClass(Styles.SMALL)
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 5.0
            setOnAction { model?.let { scope.launch { postController.retryAction(it.id) } } }
        }
    private val skipButton =
        Button("Skip action", iconGraphic(FontIcon.of(Feather.SKIP_FORWARD).apply { iconSize = 13 })).apply {
            addClass(Styles.SMALL)
            contentDisplay = ContentDisplay.LEFT
            graphicTextGap = 5.0
            setOnAction { model?.let { scope.launch { postController.skipAction(it.id) } } }
        }

    // Pinned inspector summary.
    private val summaryTitle = Label().apply {
        addClass(Typography.HEADING)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
    }
    private val summarySub = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        maxWidth = Double.MAX_VALUE
        textOverrun = javafx.scene.control.OverrunStyle.ELLIPSIS
    }
    private val summaryProgressText = Label().apply {
        addClass(Typography.META)
    }
    private val summaryPercent = Label().apply {
        addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
    }
    private val summaryProgress = ProgressBar().apply {
        maxWidth = Double.MAX_VALUE
        prefHeight = 6.0
        minHeight = 6.0
        maxHeight = 6.0
        style = "-fx-padding: 0;"
    }
    private val summaryStatusListener = InvalidationListener { updateProgressStyle() }
    private val summaryMetaLeft = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
    }
    private val summaryMetaRight = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
    }

    // Automation reminder card.
    private val cardTitle = Label().apply {
        addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
        maxWidth = Double.MAX_VALUE
    }
    private val cardSub = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        maxWidth = Double.MAX_VALUE
        textOverrun = javafx.scene.control.OverrunStyle.ELLIPSIS
    }
    private val reviewButton = Button("Review").apply {
        addClass(Styles.SMALL)
        minWidth = Region.USE_PREF_SIZE
        setOnAction { selectTab(showMetadata = false) }
    }
    private val automationCard = HBox(
        8.0,
        iconGraphic(FontIcon.of(Feather.ALERT_TRIANGLE).apply {
            iconSize = 15
            withIconColor("-color-warning-emphasis")
        }),
        VBox(1.0, cardTitle, cardSub).apply {
            minWidth = 0.0
            HBox.setHgrow(this, Priority.ALWAYS)
        },
        reviewButton,
    ).apply {
        alignment = Pos.CENTER_LEFT
        isVisible = false
        isManaged = false
        style = "-fx-background-color: -color-warning-subtle; -fx-background-radius: 8;" +
                " -fx-border-radius: 8; -fx-border-color: -color-border-default;" +
                " -fx-border-width: 1; -fx-padding: 8;"
    }

    // Inspector tabs.
    private val tabGroup = ToggleGroup()
    private val metadataTab = toggleTab("Metadata", selected = true)
    private val automationBadge = StatusPill().apply {
        isVisible = false
        isManaged = false
    }
    private val automationTab = toggleTab("Automation", selected = false).apply {
        contentDisplay = ContentDisplay.RIGHT
        graphicTextGap = 5.0
        graphic = automationBadge
    }

    private val metadataScroll = buildMetadataScroll()
    private val automationScroll = buildAutomationScroll()
    private val contentStack = StackPane(metadataScroll, automationScroll).apply {
        maxWidth = Double.MAX_VALUE
        maxHeight = Double.MAX_VALUE
        style = "-fx-background-color: transparent;"
    }

    val root: Region = VBox(
        buildHeader(),
        buildSummary(),
        buildTabBar(),
        contentStack,
        automationCard,
    ).apply {
        id = "post_details_panel"
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
        maxHeight = Double.MAX_VALUE
        styleClass.add("vripper-inspector")
        VBox.setVgrow(contentStack, Priority.ALWAYS)
        VBox.setMargin(automationCard, Insets(8.0, 12.0, 10.0, 12.0))
    }

    private val customFieldsListener = ListChangeListener<CustomField> {
        updateCustomFieldsText()
    }
    private val missingFieldsListener = ListChangeListener<String> {
        updateAutomationBadge()
        updateAutomationCard()
    }
    private val actionStateListener = InvalidationListener {
        updateAutomationCard()
    }
    private val actionErrorListener = InvalidationListener {
        updateAutomationCard()
    }

    init {
        metadataTab.toggleGroup = tabGroup
        automationTab.toggleGroup = tabGroup
        metadataTab.setOnAction { selectTab(showMetadata = true) }
        automationTab.setOnAction { selectTab(showMetadata = false) }
        selectTab(showMetadata = true)
        updateActionButtons()
    }

    private fun toggleTab(text: String, selected: Boolean): ToggleButton =
        ToggleButton(text).apply {
            addClass(Styles.FLAT, Typography.SECONDARY)
            isSelected = selected
            selectedProperty().addListener { _, _, _ -> refreshTabStyle(this) }
            refreshTabStyle(this)
        }

    private fun refreshTabStyle(tab: ToggleButton) {
        val selected = tab.isSelected
        val border = if (selected) "-color-accent-emphasis" else "transparent"
        tab.style = "-fx-background-color: transparent; -fx-background-radius: 0;" +
                " -fx-border-color: transparent transparent $border transparent;" +
                " -fx-border-width: 0 0 2 0; -fx-padding: 5 2 5 2;"
        tab.styleClass.remove(Typography.WEIGHT_SEMIBOLD)
        if (selected) tab.styleClass.add(Typography.WEIGHT_SEMIBOLD)
    }

    private fun selectTab(showMetadata: Boolean) {
        metadataTab.isSelected = showMetadata
        automationTab.isSelected = !showMetadata
        metadataScroll.isVisible = showMetadata
        metadataScroll.isManaged = showMetadata
        automationScroll.isVisible = !showMetadata
        automationScroll.isManaged = !showMetadata
    }

    private fun buildHeader(): Region {
        val overline = Label("DETAILS").apply {
            addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
        }
        val close = Button(
            "",
            iconGraphic(rowActionIcon(Feather.X)),
        ).apply {
            addClass(Styles.FLAT, "vripper-inspector-close")
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            tooltip("Hide the details panel")
            setOnAction { onClose() }
        }
        return HBox(overline, Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }, close).apply {
            alignment = Pos.CENTER_LEFT
            padding = Insets(4.0, 8.0, 4.0, 14.0)
            styleClass.add("vripper-inspector-head")
        }
    }

    private fun buildSummary(): Region {
        val progressRow = HBox(
            summaryProgressText,
            Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
            summaryPercent,
        ).apply {
            alignment = Pos.CENTER_LEFT
        }
        val metaRow = HBox(
            summaryMetaLeft,
            Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
            summaryMetaRight,
        ).apply {
            alignment = Pos.CENTER_LEFT
        }
        HBox.setHgrow(startButton, Priority.ALWAYS)
        HBox.setHgrow(stopButton, Priority.ALWAYS)
        val actions = HBox(6.0, startButton, stopButton).apply {
            alignment = Pos.CENTER_LEFT
        }
        return VBox(4.0, summaryTitle, summarySub, progressRow, summaryProgress, metaRow, actions).apply {
            padding = Insets(10.0, 14.0, 10.0, 14.0)
            styleClass.add("vripper-inspector-divider")
        }
    }

    private fun buildTabBar(): Region {
        return HBox(14.0, metadataTab, automationTab).apply {
            alignment = Pos.CENTER_LEFT
            padding = Insets(0.0, 14.0, 0.0, 14.0)
            styleClass.add("vripper-inspector-divider")
        }
    }

    private fun buildMetadataScroll(): ScrollPane {
        val postGrid = FormGrid().apply {
            padding = Insets(0.0)
            hgap = 10.0
            vgap = 5.0
            addRow(fieldLabel("Post Link:"), link)
            addRow(fieldLabel("Author:"), author)
            addRow(fieldLabel("Title:"), title)
            addRow(fieldLabel("More titles:"), altTitles)
            addRow(fieldLabel("Added On:"), addedOn)
        }
        val downloadGrid = FormGrid().apply {
            padding = Insets(0.0)
            hgap = 10.0
            vgap = 5.0
            addRow(fieldLabel("Status:"), status)
            addRow(fieldLabel("Queue position:"), queuePosition)
            addRow(fieldLabel("Total:"), total)
            addRow(fieldLabel("Hosts:"), hosts)
            addRow(fieldLabel("Prefix:"), prefix)
        }
        val storageGrid = FormGrid().apply {
            padding = Insets(0.0)
            hgap = 10.0
            vgap = 5.0
            addRow(fieldLabel("Path:"), path)
        }
        val storageContent = VBox(6.0, namingSection, storageGrid).apply {
            maxWidth = Double.MAX_VALUE
        }
        val content = VBox(
            10.0,
            metadataGroup("POST", postGrid),
            metadataGroup("DOWNLOAD", downloadGrid),
            metadataGroup("STORAGE & NAMING", storageContent),
        ).apply {
            padding = Insets(8.0, 14.0, 10.0, 14.0)
        }
        return ScrollPane(content).apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            style = "-fx-background-color: transparent;"
        }
    }

    private fun metadataGroup(title: String, content: javafx.scene.Node): Region =
        VBox(
            4.0,
            Label(title).apply {
                addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
            },
            content,
        )

    private fun buildAutomationScroll(): ScrollPane {
        val grid = FormGrid().apply {
            padding = Insets(0.0)
            hgap = 10.0
            vgap = 5.0
            addRow(fieldLabel("Automation:"), automation)
            addRow(fieldLabel("Missing fields:"), missingFields)
            addRow(fieldLabel("Action error:"), actionError)
            addRow(fieldLabel("Custom fields:"), customFieldsEditor)
        }
        val buttons = FlowPane(
            6.0,
            6.0,
            saveFieldsButton,
            runButton,
            retryButton,
            skipButton,
        ).apply {
            alignment = Pos.CENTER_LEFT
        }
        val content = VBox(10.0, grid, buttons).apply {
            padding = Insets(8.0, 14.0, 10.0, 14.0)
        }
        return ScrollPane(content).apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            maxWidth = Double.MAX_VALUE
            maxHeight = Double.MAX_VALUE
            style = "-fx-background-color: transparent;"
        }
    }

    fun setPostModel(model: PostModel?) {
        if (this.model === model) return
        clearBindings()
        this.model = model
        if (model == null) {
            listOf(
                link, author, title, altTitles, status, queuePosition, path, total,
                hosts, prefix, addedOn, automation, missingFields, actionError,
            ).forEach {
                it.text = ""
            }
            customFieldsEditor.text = ""
            listOf(summaryTitle, summarySub, summaryProgressText, summaryPercent, summaryMetaLeft, summaryMetaRight)
                .forEach { it.text = "" }
            summaryProgress.progress = 0.0
            namingSection.bindModel(null)
            updateProgressStyle()
            updateAutomationBadge()
            updateAutomationCard()
            updateActionButtons()
            return
        }
        link.textProperty().bind(model.urlProperty)
        author.textProperty().bind(model.authorProperty)
        title.textProperty().bind(model.titleProperty)
        altTitles.textProperty().bind(
            Bindings.createStringBinding(
                { model.altTitles.joinToString(", ") },
                model.altTitlesProperty
            )
        )
        status.textProperty().bind(
            Bindings.createStringBinding(
                { model.status.displayStatusLabel() },
                model.statusProperty
            )
        )
        queuePosition.textProperty().bind(
            Bindings.createStringBinding(
                { if (model.order > 0) "#${model.order}" else "—" },
                model.orderProperty
            )
        )
        path.textProperty().bind(model.pathProperty)
        total.textProperty().bind(model.progressCountProperty)
        hosts.textProperty().bind(model.hostsProperty)
        prefix.textProperty().bind(model.prefixIdProperty)
        addedOn.textProperty().bind(model.addedOnProperty)
        automation.textProperty().bind(
            Bindings.createStringBinding(
                {
                    model.actionState.displayActionState()
                },
                model.actionStateProperty
            )
        )
        missingFields.textProperty().bind(
            Bindings.createStringBinding(
                { if (model.missingFields.isEmpty()) "None" else model.missingFields.joinToString(", ") },
                model.missingFieldsProperty
            )
        )
        actionError.textProperty().bind(model.actionErrorProperty)

        summaryTitle.textProperty().bind(
            Bindings.createStringBinding(
                { model.title.ifBlank { model.folderName } },
                model.titleProperty,
                model.folderNameProperty
            )
        )
        summarySub.textProperty().bind(
            Bindings.createStringBinding(
                {
                    val authorText = model.author.ifBlank { "Unknown author" }
                    val totalText = if (model.total == 1) "1 image" else "${model.total} images"
                    val hostsText = model.hosts.trim()
                    listOfNotNull(authorText, totalText, hostsText.ifBlank { null }).joinToString(" · ")
                },
                model.authorProperty,
                model.totalProperty,
                model.hostsProperty
            )
        )
        summaryProgressText.textProperty().bind(
            Bindings.createStringBinding(
                { "${model.done} of ${model.total} downloaded" },
                model.doneProperty,
                model.totalProperty
            )
        )
        summaryPercent.textProperty().bind(
            Bindings.createStringBinding(
                { "${(model.progress.coerceIn(0.0, 1.0) * 100.0).roundToInt()}%" },
                model.progressProperty
            )
        )
        summaryProgress.progressProperty().bind(model.progressProperty)
        summaryMetaLeft.textProperty().bind(
            Bindings.createStringBinding(
                {
                    val statusText = model.status.displayStatusLabel()
                    val queue = if (model.order > 0) "Queue #${model.order}" else "Queue —"
                    "$statusText · $queue"
                },
                model.statusProperty,
                model.orderProperty
            )
        )
        summaryMetaRight.textProperty().bind(
            Bindings.createStringBinding(
                {
                    val count = model.progressCount
                    if (count.isBlank()) "Total —" else "Total $count"
                },
                model.progressCountProperty
            )
        )

        model.customFieldsProperty.addListener(customFieldsListener)
        model.missingFieldsProperty.addListener(missingFieldsListener)
        model.actionStateProperty.addListener(actionStateListener)
        model.actionErrorProperty.addListener(actionErrorListener)
        model.statusProperty.addListener(summaryStatusListener)
        namingSection.bindModel(model)
        updateProgressStyle()
        updateCustomFieldsText()
        updateAutomationBadge()
        updateAutomationCard()
        updateActionButtons()
    }

    private fun updateCustomFieldsText() {
        customFieldsEditor.text = model?.customFields?.joinToString("\n") { "${it.name}=${it.value}" }.orEmpty()
    }

    private fun updateAutomationBadge() {
        val missing = model?.missingFields?.size ?: 0
        automationBadge.update(StatusPillSpec(missing.toString(), StatusPillTone.WARNING))
        automationBadge.isVisible = missing > 0
        automationBadge.isManaged = missing > 0
    }

    private fun updateAutomationCard() {
        val current = model
        if (current == null) {
            automationCard.isVisible = false
            automationCard.isManaged = false
            return
        }
        val missing = current.missingFields
        val stateVisible = current.actionState.isActionStateVisible()
        val hasError = current.actionError.isNotBlank()
        val visible = missing.isNotEmpty() || stateVisible || hasError
        automationCard.isVisible = visible
        automationCard.isManaged = visible
        if (!visible) return
        cardTitle.text = "Automation · ${current.actionState.displayActionState()}"
        cardSub.text = when {
            missing.isNotEmpty() -> "${missing.size} missing: ${missing.joinToString(", ")}"
            hasError -> current.actionError
            else -> "No missing fields"
        }
    }

    private fun updateActionButtons() {
        val disabled = model == null
        startButton.isDisable = disabled
        stopButton.isDisable = disabled
        saveFieldsButton.isDisable = disabled
        runButton.isDisable = disabled
        retryButton.isDisable = disabled
        skipButton.isDisable = disabled
        reviewButton.isDisable = disabled
    }

    private fun clearBindings() {
        listOf(
            link, author, title, altTitles, status, queuePosition, path, total,
            hosts, prefix, addedOn, automation, missingFields, actionError,
        ).forEach {
            it.textProperty().unbind()
        }
        listOf(
            summaryTitle, summarySub, summaryProgressText, summaryPercent, summaryMetaLeft, summaryMetaRight,
        ).forEach {
            it.textProperty().unbind()
        }
        summaryProgress.progressProperty().unbind()
        model?.customFieldsProperty?.removeListener(customFieldsListener)
        model?.missingFieldsProperty?.removeListener(missingFieldsListener)
        model?.actionStateProperty?.removeListener(actionStateListener)
        model?.actionErrorProperty?.removeListener(actionErrorListener)
        model?.statusProperty?.removeListener(summaryStatusListener)
    }

    private fun updateProgressStyle() {
        summaryProgress.styleClass.removeAll(Styles.SUCCESS, Styles.DANGER, Styles.WARNING)
        when (parseStatus(model?.status.orEmpty())) {
            Status.FINISHED -> summaryProgress.styleClass.add(Styles.SUCCESS)
            Status.ERROR -> summaryProgress.styleClass.add(Styles.DANGER)
            Status.STOPPED -> summaryProgress.styleClass.add(Styles.WARNING)
            else -> {}
        }
    }

    private fun fieldLabel(text: String) = Label(text).apply {
        styleClass.addAll(Typography.SECONDARY, Styles.TEXT_MUTED)
        alignment = Pos.CENTER_LEFT
        minWidth = Region.USE_PREF_SIZE
    }

    private fun valueField() = TextField().apply {
        styleClass.add(Typography.SECONDARY)
        isEditable = false
        alignment = Pos.CENTER_LEFT
        minWidth = 0.0
        prefWidth = 0.0
        maxWidth = Double.MAX_VALUE
        // Look like a label but keep text selection/copy support.
        style = "-fx-background-color: transparent; -fx-background-insets: 0; -fx-padding: 0;"
    }
}
