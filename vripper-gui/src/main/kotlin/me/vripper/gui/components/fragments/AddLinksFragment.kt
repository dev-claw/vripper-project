package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.geometry.HPos
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.input.Clipboard
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.*
import kotlinx.coroutines.*
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.StatusPillSpec
import me.vripper.gui.components.StatusPillTone
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.controller.PostController
import me.vripper.endpoint.failureOrNull
import me.vripper.endpoint.getOrNull
import me.vripper.gui.controller.SettingsController
import me.vripper.gui.fx.*
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.gui.utils.Typography
import me.vripper.utilities.ParsedLinkLine
import me.vripper.utilities.ParsedLinks
import me.vripper.utilities.ViperLinkParser
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

class AddLinksFragment : Fragment("Add links") {

    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val postController: PostController by inject()
    private val settingsController: SettingsController by inject()
    lateinit var input: TextArea

    private var proxies: List<String> = DEFAULT_PROXIES
    private var scanning = false
    private var parsed: ParsedLinks? = null

    private val lineCountLabel = Label("0 lines").apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
    }
    private val summaryHost = HBox(6.0).apply {
        alignment = Pos.CENTER_RIGHT
    }
    private val reviewRows = VBox().apply {
        styleClass.add("vripper-add-links-review-rows")
    }
    private val reviewScroll = ScrollPane().apply {
        isFitToWidth = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
        minHeight = 0.0
        styleClass.add("vripper-add-links-review-scroll")
    }
    private val emptyReview = buildEmptyReview()
    private val footerHint = Label().apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        isWrapText = true
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
        HBox.setHgrow(this, Priority.ALWAYS)
    }
    private val errorLabel = Label().apply {
        addClass(Typography.META)
        isWrapText = true
        minWidth = 0.0
        maxWidth = Double.MAX_VALUE
        HBox.setHgrow(this, Priority.ALWAYS)
    }
    private val errorBanner = HBox(8.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-add-links-error")
        isVisible = false
        isManaged = false
        children.addAll(
            iconGraphic(FontIcon.of(Feather.ALERT_TRIANGLE).apply { styleClass.add("vripper-icon-status") }),
            errorLabel,
        )
    }
    private val pasteButton = Button("Paste", iconGraphic(FontIcon.of(Feather.CLIPBOARD))).apply {
        addClass(Styles.FLAT, Styles.SMALL, "vripper-add-links-tool-btn")
        contentDisplay = ContentDisplay.LEFT
        graphicTextGap = 5.0
        tooltip("Paste links from the clipboard")
        action { pasteFromClipboard() }
    }
    private val clearButton = Button("Clear", iconGraphic(FontIcon.of(Feather.TRASH_2))).apply {
        addClass(Styles.FLAT, Styles.SMALL, "vripper-add-links-tool-btn")
        contentDisplay = ContentDisplay.LEFT
        graphicTextGap = 5.0
        tooltip("Clear pasted links")
        action { clearInput() }
    }
    private val cancelButton = Button("Cancel").apply {
        action { close() }
    }
    private val scanButton = Button("Scan", iconGraphic(FontIcon.of(Feather.SEARCH))).apply {
        addClass(Styles.ACCENT)
        contentDisplay = ContentDisplay.LEFT
        graphicTextGap = 6.0
        minWidth = Region.USE_PREF_SIZE
        isDefaultButton = true
        action { startScan() }
    }

    override val root: VBox = buildRoot()

    init {
        renderPreview()
    }

    override fun onBeforeShow() {
        super.onBeforeShow()
        currentStage?.apply {
            minWidth = 560.0
            minHeight = 560.0
            width = 680.0
            height = 700.0
        }
    }

    override fun onDock() {
        super.onDock()
        renderPreview()
        runLater { input.requestFocus() }
        coroutineScope.launch {
            val loaded = settingsController.getProxies().getOrNull().orEmpty()
            if (loaded.isNotEmpty()) {
                runLater {
                    if (isDocked) {
                        proxies = (loaded + DEFAULT_PROXIES).distinct()
                        renderPreview()
                    }
                }
            }
        }
    }

    override fun onUndock() {
        coroutineScope.cancel()
        super.onUndock()
    }

    private fun buildRoot(): VBox {
        val root = vbox {
            styleClass.add("vripper-add-links-dialog")
            add(buildHero())
            add(buildBody())
            add(buildFooter())
        }
        root.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (event.code == KeyCode.ENTER && event.isControlDown) {
                event.consume()
                startScan()
            }
        }
        return root
    }

    private fun buildHero(): HBox = hbox(12.0) {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-add-links-hero")
        stackpane {
            styleClass.add("vripper-add-links-hero-icon")
            add(
                iconGraphic(
                    FontIcon.of(Feather.LINK_2).apply {
                        iconSize = AppThemeManager.scaledIconSize(20.0)
                    }
                )
            )
        }
        vbox(2.0) {
            HBox.setHgrow(this, Priority.ALWAYS)
            label("Add links") {
                addClass(Typography.PAGE_TITLE)
            }
            label("Paste Viper thread or post links, one per line. Thread links load all posts; a ?p= link queues just that post.") {
                addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
        }
    }

    private fun buildBody(): VBox = vbox(12.0) {
        styleClass.add("vripper-add-links-body")
        VBox.setVgrow(this, Priority.ALWAYS)
        add(buildEditorCard())
        add(buildReviewCard())
        add(errorBanner)
    }

    private fun buildEditorCard(): VBox {
        val toolbar = hbox(8.0) {
            alignment = Pos.CENTER_LEFT
            styleClass.add("vripper-add-links-card-toolbar")
            add(label("Links") { addClass(Typography.OVERLINE, Styles.TEXT_MUTED) })
            add(lineCountLabel)
            add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
            add(pasteButton)
            add(clearButton)
        }
        return vbox {
            styleClass.add("vripper-add-links-card")
            add(toolbar)
            this@AddLinksFragment.input = textarea {
                addClass(Typography.MONO, "vripper-add-links-editor")
                prefHeight = 150.0
                minHeight = 120.0
                isWrapText = false
                promptText =
                    "https://vipergirls.to/threads/101?p=5501&viewfull=1#post5501\nhttps://vipergirls.to/threads/102"
                textProperty().addListener { _, _, _ ->
                    if (!scanning) {
                        hideError()
                        renderPreview()
                    }
                }
            }
            add(hbox(6.0) {
                alignment = Pos.CENTER_LEFT
                styleClass.add("vripper-add-links-hint")
                add(
                    iconGraphic(
                        FontIcon.of(Feather.INFO).apply {
                            iconSize = AppThemeManager.scaledIconSize(12.0)
                            styleClass.add("vripper-add-links-hint-icon")
                        }
                    )
                )
                add(label("Checked against your configured Viper hosts plus vipergirls.to — same rule the Scan task uses.") {
                    addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                    isWrapText = true
                    maxWidth = Double.MAX_VALUE
                })
            })
        }
    }

    private fun buildReviewCard(): VBox {
        val header = hbox(8.0) {
            alignment = Pos.CENTER_LEFT
            styleClass.add("vripper-add-links-review-head")
            add(label("Review") { addClass(Typography.META, Typography.WEIGHT_SEMIBOLD) })
            add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
            add(summaryHost)
        }
        val card = vbox {
            styleClass.add("vripper-add-links-card")
            add(header)
            add(reviewScroll)
            VBox.setVgrow(reviewScroll, Priority.ALWAYS)
        }
        VBox.setVgrow(card, Priority.ALWAYS)
        return card
    }

    private fun buildEmptyReview(): VBox = vbox(7.0) {
        alignment = Pos.CENTER
        minHeight = 130.0
        styleClass.add("vripper-add-links-review-empty")
        add(
            iconGraphic(
                FontIcon.of(Feather.LINK).apply {
                    iconSize = AppThemeManager.scaledIconSize(14.0)
                    styleClass.add("vripper-add-links-hint-icon")
                }
            )
        )
        add(label("Paste one link per line to preview what will be scanned.") {
            addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
        })
    }

    private fun buildFooter(): HBox = hbox(8.0) {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-add-links-footer")
        add(footerHint)
        add(cancelButton)
        add(scanButton)
    }

    private fun pasteFromClipboard() {
        if (scanning) return
        val clipboard = Clipboard.getSystemClipboard()
        if (!clipboard.hasString()) return
        val pasted = clipboard.string?.trim().orEmpty()
        if (pasted.isEmpty()) return
        val existing = input.text.orEmpty()
        input.text = if (existing.isBlank()) pasted else existing.trimEnd() + "\n" + pasted
        input.positionCaret(input.text.length)
        input.requestFocus()
    }

    private fun clearInput() {
        if (scanning) return
        input.clear()
        input.requestFocus()
    }

    private fun startScan() {
        if (scanning) return
        val current = parsed ?: return
        val targets = current.lines.filter {
            it.kind == ParsedLinkLine.Kind.POST || it.kind == ParsedLinkLine.Kind.THREAD
        }
        if (targets.isEmpty()) return
        hideError()
        setScanning(true)
        val links = targets.joinToString("\n") { it.raw }
        coroutineScope.launch {
            val result = postController.scan(links)
            runLater {
                if (!isDocked) return@runLater
                if (result.isSuccess) {
                    close()
                } else {
                    setScanning(false)
                    val error = result.failureOrNull()
                    showError("Couldn’t start the scan: ${error?.let { GuiErrorReporter.message(it) } ?: "unknown error"}")
                }
            }
        }
    }

    private fun setScanning(value: Boolean) {
        scanning = value
        input.isDisable = value
        pasteButton.isDisable = value
        clearButton.isDisable = value
        if (value) {
            scanButton.isDisable = true
            scanButton.text = "Scanning…"
        } else {
            renderPreview()
        }
    }

    private fun showError(message: String) {
        errorLabel.text = message
        errorBanner.isManaged = true
        errorBanner.isVisible = true
    }

    private fun hideError() {
        if (!errorBanner.isVisible && !errorBanner.isManaged) return
        errorBanner.isVisible = false
        errorBanner.isManaged = false
    }

    private fun renderPreview() {
        if (!::input.isInitialized) return
        val result = try {
            ViperLinkParser.parse(input.text.orEmpty(), proxies, lenient = true)
        } catch (e: Exception) {
            null
        }
        if (result == null) {
            parsed = null
            lineCountLabel.text = "0 lines"
            updateSummary(emptyList())
            reviewScroll.content = emptyReview
            footerHint.text = "Couldn’t parse the links — check the input · Esc cancels"
            scanButton.text = "Scan"
            scanButton.isDisable = true
            return
        }
        parsed = result
        val rows = result.lines
        val ready = rows.count {
            it.kind == ParsedLinkLine.Kind.POST || it.kind == ParsedLinkLine.Kind.THREAD
        }
        val duplicates = rows.count { it.kind == ParsedLinkLine.Kind.DUPLICATE }
        val ignored = rows.count { it.kind == ParsedLinkLine.Kind.INVALID }
        lineCountLabel.text = "${rows.size} ${if (rows.size == 1) "line" else "lines"}"
        if (rows.isEmpty()) {
            updateSummary(listOf(StatusPillSpec("Waiting for links", StatusPillTone.NEUTRAL)))
            reviewScroll.content = emptyReview
            footerHint.text = "Paste one link per line · Ctrl+Enter scans · Esc cancels"
            scanButton.text = "Scan"
            scanButton.isDisable = true
            return
        }
        val pills = mutableListOf<StatusPillSpec>()
        if (ready > 0) pills += StatusPillSpec("$ready ready", StatusPillTone.SUCCESS)
        if (duplicates > 0) {
            pills += StatusPillSpec(
                "$duplicates ${if (duplicates == 1) "duplicate" else "duplicates"}",
                StatusPillTone.NEUTRAL,
            )
        }
        if (ignored > 0) pills += StatusPillSpec("$ignored ignored", StatusPillTone.WARNING)
        updateSummary(pills)
        reviewRows.children.clear()
        rows.forEach { reviewRows.children.add(buildRow(it)) }
        reviewScroll.content = reviewRows
        val skipped = duplicates + ignored
        scanButton.isDisable = ready == 0
        if (ready > 0) {
            scanButton.text = "Scan $ready ${if (ready == 1) "link" else "links"}"
            footerHint.text = "Only the $ready ready ${if (ready == 1) "link is" else "links are"} scanned" +
                    (if (skipped > 0) " · $skipped skipped" else "") +
                    " · Ctrl+Enter scans · Esc cancels"
        } else {
            scanButton.text = "Scan"
            footerHint.text = "No valid links yet — fix or remove the ignored lines · Esc cancels"
        }
    }

    private fun updateSummary(specs: List<StatusPillSpec>) {
        summaryHost.children.clear()
        specs.forEach { spec ->
            summaryHost.children.add(StatusPill().apply { update(spec) })
        }
    }

    private fun buildRow(line: ParsedLinkLine): GridPane {
        val title: String
        val pillSpec: StatusPillSpec
        val icon: Feather
        val toneClass: String
        when (line.kind) {
            ParsedLinkLine.Kind.POST -> {
                title = "Thread ${line.threadId} · post ${line.postId}"
                pillSpec = StatusPillSpec("Post", StatusPillTone.ACCENT)
                icon = Feather.CHECK
                toneClass = "success"
            }

            ParsedLinkLine.Kind.THREAD -> {
                title = "Thread ${line.threadId}"
                pillSpec = StatusPillSpec("Thread", StatusPillTone.ACCENT)
                icon = Feather.CHECK
                toneClass = "success"
            }

            ParsedLinkLine.Kind.DUPLICATE -> {
                title = "Duplicate of line ${line.duplicateOfLine}"
                pillSpec = StatusPillSpec("Duplicate", StatusPillTone.NEUTRAL)
                icon = Feather.COPY
                toneClass = "muted"
            }

            ParsedLinkLine.Kind.INVALID -> {
                title = line.invalidReason ?: "Not a valid link"
                pillSpec = StatusPillSpec("Ignored", StatusPillTone.WARNING)
                icon = Feather.ALERT_TRIANGLE
                toneClass = "warning"
            }
        }
        val skipped = line.kind == ParsedLinkLine.Kind.DUPLICATE || line.kind == ParsedLinkLine.Kind.INVALID
        val iconTile = StackPane(
            iconGraphic(FontIcon.of(icon).apply { styleClass.add("vripper-icon-status") })
        ).apply {
            styleClass.add("vripper-add-links-row-icon")
            styleClass.add("vripper-add-links-row-icon-$toneClass")
        }
        val pill = StatusPill().apply { update(pillSpec) }
        val titleLabel = Label(title).apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
            if (skipped) addClass(Styles.TEXT_MUTED)
            isWrapText = false
            textOverrun = OverrunStyle.ELLIPSIS
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
        }
        val urlLabel = Label(line.raw).apply {
            addClass(Typography.CAPTION, Typography.MONO, Styles.TEXT_MUTED)
            isWrapText = false
            textOverrun = OverrunStyle.ELLIPSIS
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
            tooltip(line.raw)
        }
        val textBox = VBox(1.0, titleLabel, urlLabel).apply {
            minWidth = 0.0
            maxWidth = Double.MAX_VALUE
        }
        val lineLabel = Label("line ${line.lineNumber}").apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        }
        return GridPane().apply {
            styleClass.add("vripper-add-links-row")
            if (skipped) styleClass.add("vripper-add-links-row-skipped")
            hgap = 8.0
            alignment = Pos.CENTER_LEFT
            columnConstraints.add(ColumnConstraints().apply {
                minWidth = 22.0
                prefWidth = 22.0
                maxWidth = 22.0
            })
            columnConstraints.add(ColumnConstraints().apply {
                minWidth = 84.0
                prefWidth = 84.0
                maxWidth = 84.0
            })
            columnConstraints.add(ColumnConstraints().apply {
                hgrow = Priority.ALWAYS
                minWidth = 0.0
            })
            columnConstraints.add(ColumnConstraints().apply {
                halignment = HPos.RIGHT
                minWidth = Region.USE_PREF_SIZE
            })
            add(iconTile, 0, 0)
            add(pill, 1, 0)
            add(textBox, 2, 0)
            add(lineLabel, 3, 0)
        }
    }

    private companion object {
        val DEFAULT_PROXIES = listOf("https://vipergirls.to")
    }
}
