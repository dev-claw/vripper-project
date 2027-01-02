package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.animation.PauseTransition
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleStringProperty
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.input.Clipboard
import javafx.scene.input.ClipboardContent
import javafx.scene.layout.*
import javafx.util.Duration
import kotlinx.coroutines.*
import me.vripper.endpoint.failureOrNull
import me.vripper.endpoint.getOrNull
import me.vripper.gui.components.*
import me.vripper.gui.controller.PostController
import me.vripper.gui.controller.StatusBarController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GUIEvent
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.Fragment
import me.vripper.gui.fx.addClass
import me.vripper.gui.fx.runLater
import me.vripper.gui.tls.TlsSessionRegistry
import me.vripper.gui.utils.*
import me.vripper.model.RemoteTransport
import me.vripper.utilities.ApplicationProperties
import me.vripper.utilities.formatSI
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*
import kotlin.io.path.pathString

/**
 * Read-only system page: health summary, endpoint status, queue, application
 * paths, environment information, JVM health and cache usage. In remote mode
 * the server's paths, environment and JVM are shown separately from the
 * client's own cache and log information. Values are refreshed periodically
 * while the window is open and can be copied as plain text.
 */
class DiagnosticsFragment : Fragment("Diagnostics") {

    private val widgetsController: WidgetsController by inject()
    private val postController: PostController by inject()
    private val statusBarController: StatusBarController by inject()

    private val diagnosticsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null
    private var autoRefreshJob: Job? = null

    private val healthPill = StatusPill()
    private val sessionPill = StatusPill()
    private val updatedLabel = Label("Loading…").apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
    }
    private val searchInput = SimpleStringProperty("")
    private val filtersHost = HBox(3.0).apply { alignment = Pos.CENTER_LEFT }
    private lateinit var copyReportButton: Button
    private lateinit var healthStat: StatTile
    private lateinit var queueStat: StatTile
    private lateinit var heapStat: StatTile
    private lateinit var cacheStat: StatTile
    private val autoRefreshToggle = ToggleButton()
    private val resetCopyTransition = PauseTransition(Duration.seconds(1.5))

    private val scrollContent = VBox(10.0).apply {
        padding = Insets(12.0, 20.0, 14.0, 20.0)
    }
    private val emptyLabel = Label("No fields match your filter.").apply {
        addClass(Typography.SECONDARY, Styles.TEXT_MUTED, "vripper-diag-empty")
        isVisible = false
        isManaged = false
    }

    private val fieldValues = linkedMapOf<String, FieldValue>()
    private val rows = linkedMapOf<String, FieldRow>()
    private val cards = linkedMapOf<String, VBox>()
    private var sectionCounts: Map<String, Int> = emptyMap()
    private var sections: Map<String, List<String>> = emptyMap()
    private var selectedSection: String? = null
    private var statusCardPill: StatusPill? = null

    override val root: BorderPane = BorderPane().apply {
        styleClass.add("vripper-page")
        top = buildTop()
        center = buildScroll()
        bottom = buildFooter()
    }

    override fun onBeforeShow() {
        super.onBeforeShow()
        // Size the stage before openModal() centers it on the owner. Resizing
        // after openModal() returns leaves the original top-left in place.
        currentStage?.apply {
            minWidth = 680.0
            minHeight = 480.0
            width = 900.0
            height = 680.0
        }
    }

    override fun onDock() {
        super.onDock()
        centerOnOwner()
        autoRefreshToggle.isSelected = true
        configureSections(AppEndpointManager.currentAppState() == GuiEventBus.RemoteSession)
        autoRefreshJob?.cancel()
        autoRefreshJob = diagnosticsScope.launch {
            while (isActive) {
                runLater { if (isDocked && autoRefreshToggle.isSelected) refresh() }
                delay(REFRESH_INTERVAL_MS)
            }
        }
    }

    override fun onUndock() {
        autoRefreshJob?.cancel()
        refreshJob?.cancel()
        diagnosticsScope.cancel()
        super.onUndock()
    }

    /**
     * openModal() centers on the scene (content) size; use the stage size so the
     * whole window is centered on the owner, decorations included.
     */
    private fun centerOnOwner() {
        currentStage?.let { stage ->
            val owner = stage.owner
            if (owner == null) {
                stage.centerOnScreen()
            } else {
                stage.x = owner.x + (owner.width - stage.width) / 2
                stage.y = owner.y + (owner.height - stage.height) / 2
            }
        }
    }

    private fun buildTop(): Node = VBox().apply {
        maxWidth = Double.MAX_VALUE
        children.addAll(buildHeader(), buildSummary(), buildCommandBar())
    }

    private fun buildHeader(): Node {
        val actions = HBox(7.0).apply {
            alignment = Pos.CENTER_LEFT
            copyReportButton = headButton(
                "Copy report",
                Feather.COPY,
                "Copy diagnostics as plain text",
                primary = false,
            ) { copyToClipboard() }
            children.addAll(
                headButton("Refresh", Feather.REFRESH_CW, "Refresh diagnostics now", primary = true) { refresh() },
                copyReportButton,
                headButton(
                    "Open data folder",
                    Feather.FOLDER,
                    "Open the VRipper data folder",
                    primary = false
                ) { openDataFolder() },
                Region().apply { styleClass.add("vripper-diag-sep") },
                headButton("Run GC", Feather.CPU, "Runs garbage collection in this application", primary = false) {
                    updatedLabel.text = "Running garbage collection…"
                    diagnosticsScope.launch {
                        System.gc()
                        runLater { if (isDocked) refresh() }
                    }
                },
            )
        }
        val titleRow = HBox(9.0).apply {
            alignment = Pos.CENTER_LEFT
            children.addAll(
                Label("Diagnostics").apply { addClass(Typography.PAGE_TITLE) },
                healthPill,
                sessionPill,
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                actions,
            )
        }
        val metaRow = HBox(8.0).apply {
            alignment = Pos.CENTER_LEFT
            children.addAll(
                metaText("VRipper ${ApplicationProperties.VERSION.trim()}"),
                metaDot(),
                updatedLabel,
                metaDot(),
                metaText("Refreshes every 2s"),
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                metaText("Read-only · safe to share"),
            )
        }
        return VBox(6.0).apply {
            styleClass.addAll("vripper-page-head", "vripper-diag-head")
            maxWidth = Double.MAX_VALUE
            children.addAll(titleRow, metaRow)
        }
    }

    private fun headButton(
        text: String,
        feather: Feather,
        tooltipText: String,
        primary: Boolean,
        action: () -> Unit,
    ): Button = Button(text, headerIcon(feather)).apply {
        contentDisplay = ContentDisplay.LEFT
        graphicTextGap = 6.0
        alignment = Pos.CENTER
        minWidth = Region.USE_PREF_SIZE
        if (primary) {
            addClass(Styles.ACCENT, "vripper-head-btn-text")
        } else {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD, "vripper-head-btn-outline")
        }
        tooltip = Tooltip(tooltipText)
        setOnAction { action() }
    }

    private fun headerIcon(feather: Feather): Node = iconGraphic(
        FontIcon.of(feather).apply {
            iconSize = AppThemeManager.scaledIconSize(14.0)
            styleClass.add("vripper-icon-header-action")
        }
    )

    private fun metaText(text: String): Label = Label(text).apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
    }

    private fun metaDot(): Label = Label("•").apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
    }

    private fun buildSummary(): Node {
        healthStat = statTile("Health")
        queueStat = statTile("Queue")
        heapStat = statTile("Heap memory")
        cacheStat = statTile("Caches")
        return HBox(8.0).apply {
            styleClass.add("vripper-diag-summary")
            maxWidth = Double.MAX_VALUE
            listOf(healthStat, queueStat, heapStat, cacheStat).forEach { tile ->
                HBox.setHgrow(tile.box, Priority.ALWAYS)
                tile.box.maxWidth = Double.MAX_VALUE
                children.add(tile.box)
            }
        }
    }

    private fun statTile(overline: String): StatTile {
        val icon = FontIcon().apply {
            iconSize = AppThemeManager.scaledIconSize(14.0)
            isVisible = false
            isManaged = false
        }
        val value = Label().apply {
            addClass(Typography.ITEM_TITLE)
            textOverrun = OverrunStyle.ELLIPSIS
            maxWidth = Double.MAX_VALUE
        }
        val valueRow = HBox(6.0).apply {
            alignment = Pos.CENTER_LEFT
            children.addAll(icon, value)
        }
        val sub = Label().apply {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            textOverrun = OverrunStyle.ELLIPSIS
            maxWidth = Double.MAX_VALUE
        }
        val meter = ProgressBar(0.0).apply {
            styleClass.add("vripper-diag-meter")
            maxWidth = Double.MAX_VALUE
            isVisible = false
            isManaged = false
        }
        val box = VBox(3.0).apply {
            styleClass.add("vripper-diag-stat")
            minWidth = 0.0
            val overlineLabel = Label(overline).apply {
                addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
            }
            children.addAll(overlineLabel, valueRow, sub, meter)
        }
        return StatTile(box, valueRow, icon, value, sub, meter)
    }

    private fun buildCommandBar(): Node {
        val search = tableSearchBox(
            searchInput,
            "Filter fields…",
            "Filter diagnostics fields by name or value",
            width = 240.0,
        )
        searchInput.addListener { _, _, _ -> applyFilter() }
        return HBox(9.0).apply {
            maxWidth = Double.MAX_VALUE
            styleClass.add("vripper-command-bar")
            children.addAll(search, filtersHost)
        }
    }

    private fun buildScroll(): Node {
        scrollContent.children.add(emptyLabel)
        return ScrollPane().apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            styleClass.add("vripper-diag-scroll")
            content = scrollContent
        }
    }

    private fun buildFooter(): Node {
        val liveDot = Region().apply {
            styleClass.add("vripper-diag-live")
            visibleProperty().bind(autoRefreshToggle.selectedProperty())
            managedProperty().bind(autoRefreshToggle.selectedProperty())
        }
        val autoLabel = Label("Auto-refresh · 2s").apply { addClass(Typography.CAPTION) }
        autoRefreshToggle.apply {
            styleClass.add("vripper-diag-auto")
            graphic = HBox(6.0, liveDot, autoLabel).apply {
                alignment = Pos.CENTER_LEFT
                isMouseTransparent = true
            }
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            isSelected = true
            tooltip = Tooltip("Pause automatic refresh (runs every 2s while open)")
        }
        return HBox(10.0).apply {
            styleClass.add("vripper-diag-footer")
            alignment = Pos.CENTER_LEFT
            children.addAll(
                autoRefreshToggle,
                metaText("Selection is preserved across refreshes"),
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                Label("Esc").apply {
                    addClass(Typography.CAPTION, Typography.MONO, "vripper-kbd")
                },
                metaText("closes"),
            )
        }
    }

    private fun configureSections(remote: Boolean) {
        val wanted = if (remote) REMOTE_SECTIONS else LOCAL_SECTIONS
        if (wanted == sections && rows.isNotEmpty()) return
        sections = wanted
        sectionCounts = wanted.mapValues { it.value.size }
        rows.clear()
        cards.clear()
        statusCardPill = null
        scrollContent.children.setAll(emptyLabel)
        rebuildFilters()
        wanted.forEach { (title, names) ->
            val card = buildCard(title, names)
            cards[title] = card
            scrollContent.children.add(card)
        }
        applyFilter()
    }

    private fun rebuildFilters() {
        filtersHost.children.clear()
        val options = mutableListOf(ALL_FILTER to "All")
        sections.keys.forEach { options += it to it }
        val counts = mutableMapOf(
            ALL_FILTER to SimpleIntegerProperty(sectionCounts.values.sum()),
        )
        sections.keys.forEach { counts[it] = SimpleIntegerProperty(sectionCounts[it] ?: 0) }
        selectedSection = null
        filtersHost.children.add(
            countedFilterPills(
                options = options,
                selected = ALL_FILTER,
                count = { key -> counts.getValue(key) },
                tooltipFor = { name ->
                    if (name == "All") "Show all diagnostics fields" else "Show $name diagnostics fields"
                },
            ) { key ->
                selectedSection = key.takeIf { it != ALL_FILTER }
                applyFilter()
            }
        )
    }

    private fun buildCard(title: String, names: List<String>): VBox {
        val pill = if (title == "Status") {
            StatusPill().also { statusCardPill = it }
        } else {
            StatusPill().apply { update(StatusPillSpec(scopeLabel(title), StatusPillTone.NEUTRAL)) }
        }
        val head = HBox(8.0).apply {
            alignment = Pos.CENTER_LEFT
            styleClass.add("vripper-diag-card-head")
            val icon = FontIcon.of(sectionIcon(title)).apply {
                iconSize = AppThemeManager.scaledIconSize(14.0)
            }
            children.addAll(
                icon,
                Label(title).apply { addClass(Typography.HEADING) },
                Label("${names.size} fields").apply { addClass(Typography.CAPTION, Styles.TEXT_MUTED) },
                Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                pill,
            )
        }
        val fields = VBox().apply {
            styleClass.add("vripper-diag-fields")
        }
        names.forEachIndexed { index, name ->
            val row = FieldRow(name)
            rows[name] = row
            if (index == names.lastIndex) row.node.styleClass.add("vripper-diag-row-last")
            fields.children.add(row.node)
        }
        return VBox().apply {
            styleClass.addAll("vripper-settings-card", "vripper-diag-card")
            maxWidth = Double.MAX_VALUE
            children.addAll(head, fields)
        }
    }

    private fun rebuildCopiedFeedback(button: Button) {
        resetCopyTransition.setOnFinished {
            button.text = "Copy report"
            button.graphic = headerIcon(Feather.COPY)
            button.styleClass.remove("vripper-diag-copied")
        }
        resetCopyTransition.playFromStart()
    }

    private fun refresh() {
        if (!diagnosticsScope.isActive) return
        val state = captureUiState()
        refreshJob?.cancel()
        refreshJob = diagnosticsScope.launch {
            val snapshot = collect(state)
            runLater {
                if (isDocked) apply(snapshot)
            }
        }
    }

    private fun captureUiState(): UiState {
        val settings = widgetsController.currentSettings
        val remote = settings.remoteSessionModel
        return UiState(
            session = AppEndpointManager.currentAppState(),
            remoteHost = remote.host,
            remotePort = remote.port,
            transport = remote.transport,
            workspaces = PostWorkspaceFragment.cacheStats(),
        )
    }

    private suspend fun collect(state: UiState): Snapshot {
        val remote = state.session == GuiEventBus.RemoteSession
        val connectionState = if (remote) {
            runCatching { statusBarController.connectionState() }.getOrNull().orEmpty()
        } else {
            ""
        }
        val queueResult = postController.getQueueState()
        val queue = queueResult.getOrNull()
        val queueError = queueResult.failureOrNull()
        val userResult = statusBarController.loggedInUser()
        val user = userResult.getOrNull().orEmpty()
        val userError = userResult.failureOrNull()
        val serverInfoResult = if (remote) {
            EndpointGateway.call("diagnostics.serverInfo", ErrorReporting.NONE) {
                getServerInfo()
            }
        } else {
            null
        }
        val serverInfo = serverInfoResult?.getOrNull()
        val serverInfoError = serverInfoResult?.failureOrNull()

        val clientDir = ApplicationProperties.VRIPPER_DIR
        val clientLog = clientDir.resolve("vripper.log")
        val widgetSettingsFile = clientDir.resolve("widgets-config.json")
        val cacheDir = clientDir.resolve("cache")
        val database = clientDir.resolve("vripper.db")
        val settingsFile = clientDir.resolve("config.json")
        val dbExists = runCatching { Files.isRegularFile(database) }.getOrDefault(false)

        val sessionReady = when (state.session) {
            GuiEventBus.LocalSession -> true
            GuiEventBus.RemoteSession -> connectionState == "READY"
            else -> false
        }
        val healthy: Boolean
        val overall: String
        if (remote) {
            healthy = sessionReady && serverInfo != null && serverInfo.databaseExists
            overall = when {
                !sessionReady -> "Degraded — endpoint not ready"
                serverInfo == null -> "Degraded — server information unavailable"
                !serverInfo.databaseExists -> "Degraded — server database not found"
                else -> "OK"
            }
        } else {
            healthy = dbExists && sessionReady
            overall = when {
                !dbExists -> "Degraded — database file not found"
                !sessionReady -> "Degraded — endpoint not ready"
                else -> "OK"
            }
        }
        val session = when (state.session) {
            GuiEventBus.LocalSession -> "Local"
            GuiEventBus.RemoteSession -> buildString {
                append("Remote ${state.remoteHost}:${state.remotePort}")
                if (connectionState.isNotBlank()) append(" • $connectionState")
            }

            else -> "Not initialized"
        }
        val queueErrorText = queueError?.let { GuiErrorReporter.message(it) }
        val queuePrimary = queue?.let { "${it.progress.running} running" } ?: "Unavailable"
        val queueSub = queue?.let { "${it.progress.remaining} remaining" }
            ?: queueErrorText ?: "Queue state unavailable"
        val queueText = queue?.let { "${it.progress.running} running • ${it.progress.remaining} remaining" }
            ?: queueErrorText?.let { "Unavailable: $it" } ?: "Unavailable"

        val disk = ImageCacheManager.stats()
        val workspaces = state.workspaces
        val decoded = if (workspaces.windows == 0) {
            "No post windows open"
        } else {
            "${workspaces.decodedFrames} frames • ${workspaces.decodedBytes.formatSI()} / " +
                    "${workspaces.decodedLimitBytes.formatSI()} (${workspaces.windows} window(s))"
        }
        val thumbnails = if (workspaces.windows == 0) {
            "No post windows open"
        } else {
            "${workspaces.thumbnailCount} images • ${workspaces.thumbnailBytes.formatSI()}"
        }
        val runtime = Runtime.getRuntime()
        val gcBeans = ManagementFactory.getGarbageCollectorMXBeans()
        val gcCount = gcBeans.sumOf { it.collectionCount.coerceAtLeast(0) }
        val gcTime = gcBeans.sumOf { it.collectionTime.coerceAtLeast(0) }
        val clientUsed = runtime.totalMemory() - runtime.freeMemory()
        val clientCommitted = runtime.totalMemory()
        val clientMax = runtime.maxMemory()

        val healthDetail = if (healthy) {
            if (remote) "Server database and endpoint ready" else "Database and endpoint ready"
        } else {
            val base = overall.substringAfter("— ", overall).replaceFirstChar { it.uppercase() }
            if (serverInfoError != null && remote) {
                "$base: ${GuiErrorReporter.message(serverInfoError)}"
            } else {
                base
            }
        }

        val values = linkedMapOf<String, FieldValue>()
        values["Overall"] = FieldValue(
            copy = overall,
            primary = "",
            pill = if (healthy) {
                StatusPillSpec("Healthy", StatusPillTone.SUCCESS, Feather.CHECK)
            } else {
                StatusPillSpec("Degraded", StatusPillTone.DANGER, Feather.ALERT_TRIANGLE)
            },
            sub = healthDetail,
        )
        values["Session"] = FieldValue(copy = session)
        values["Queue"] = FieldValue(copy = queueText, primary = queuePrimary, sub = queueSub)
        values["User"] = FieldValue(
            copy = user.ifBlank {
                userError?.let { "Unavailable: ${GuiErrorReporter.message(it)}" } ?: "—"
            }
        )
        values["Open post windows"] = FieldValue(copy = workspaces.windows.toString())
        if (remote) {
            val tls = TlsSessionRegistry.current
            val configuredTransport = state.transport
            values["Transport security"] = FieldValue(
                copy = when {
                    tls != null -> "${tls.tlsVersion} · ${tls.trustDisplay} · ${tls.leaf.displayName} valid until ${tls.leaf.validUntilText()}"
                    configuredTransport == RemoteTransport.TLS -> "TLS configured; no verified session certificate available"
                    else -> "Plain (not encrypted in transit)"
                },
                pill = if (tls != null) {
                    StatusPillSpec("TLS", StatusPillTone.SUCCESS, Feather.LOCK)
                } else if (configuredTransport == RemoteTransport.TLS) {
                    StatusPillSpec("TLS", StatusPillTone.WARNING, Feather.ALERT_TRIANGLE)
                } else {
                    StatusPillSpec("Plain", StatusPillTone.WARNING, Feather.UNLOCK)
                },
            )
            values["Server TLS listener"] = FieldValue(
                copy = serverInfo?.let {
                    if (it.tlsEnabled) {
                        "Direct PEM files · ${it.tlsCertificateSubject} valid until ${formatEpochDate(it.tlsCertificateNotAfter)}"
                    } else {
                        "Plaintext listener (reverse proxy or plaintext deployment)"
                    }
                } ?: "Unavailable",
            )
            values["Version"] = FieldValue(copy = serverInfo?.version ?: "Unavailable")
            values["Application folder"] = configuredPathField(serverInfo?.applicationFolder)
            values["Database"] = serverFileField(
                serverInfo?.databasePath,
                serverInfo?.databaseExists,
                serverInfo?.databaseSize,
            )
            values["Log file"] = serverFileField(
                serverInfo?.logPath,
                serverInfo?.logExists,
                serverInfo?.logSize,
            )
            values["Settings"] = serverFileField(
                serverInfo?.settingsPath,
                serverInfo?.settingsExists,
                serverInfo?.settingsSize,
            )
            values["Download folder"] = configuredPathField(serverInfo?.downloadPath)
            values["Temp folder"] = configuredPathField(serverInfo?.tempPath)
            values["Operating system"] = FieldValue(copy = serverInfo?.operatingSystem ?: "Unavailable")
            values["Java"] = FieldValue(
                copy = serverInfo?.let { "${it.javaVersion} (${it.javaVendor})" } ?: "Unavailable"
            )
            values["Uptime"] = FieldValue(copy = serverInfo?.let { formatUptime(it.uptimeMillis) } ?: "Unavailable")
            values["Threads"] = FieldValue(copy = serverInfo?.threadCount?.toString() ?: "Unavailable")
            values["Heap memory"] = serverInfo?.let { heapField(it.heapUsed, it.heapCommitted, it.heapMax) }
                ?: FieldValue(copy = "Unavailable")
            values["Processors"] = FieldValue(copy = serverInfo?.processors?.toString() ?: "Unavailable")
            values["Garbage collections"] = serverInfo?.let { gcField(it.gcCount, it.gcTimeMillis) }
                ?: FieldValue(copy = "Unavailable")
            values["Widget settings"] = localFileField(widgetSettingsFile)
            values["Client log"] = localFileField(clientLog)
            values["Client heap memory"] = heapField(clientUsed, clientCommitted, clientMax)
            values["Client garbage collections"] = gcField(gcCount, gcTime)
        } else {
            values["Version"] = FieldValue(copy = ApplicationProperties.VERSION.trim())
            values["Application folder"] = FieldValue(
                copy = clientDir.pathString,
                mono = true,
            )
            values["Database"] = localFileField(database)
            values["Log file"] = localFileField(clientLog)
            values["Settings"] = localFileField(settingsFile)
            values["Widget settings"] = localFileField(widgetSettingsFile)
            values["Operating system"] = FieldValue(copy = localOperatingSystem())
            values["Java"] = FieldValue(copy = localJava())
            values["JavaFX"] = FieldValue(copy = localJavaFx())
            values["Uptime"] = FieldValue(copy = formatUptime(ManagementFactory.getRuntimeMXBean().uptime))
            values["Threads"] = FieldValue(copy = ManagementFactory.getThreadMXBean().threadCount.toString())
            values["Heap memory"] = heapField(clientUsed, clientCommitted, clientMax)
            values["Processors"] = FieldValue(copy = runtime.availableProcessors().toString())
            values["Garbage collections"] = gcField(gcCount, gcTime)
        }
        values["Cache folder"] = FieldValue(copy = cacheDir.pathString, mono = true)
        values["Disk cache"] = FieldValue(
            copy = "${disk.entries} entries • ${disk.sizeBytes.formatSI()} / ${disk.limitBytes.formatSI()}",
            primary = "${disk.entries} entries • ${disk.sizeBytes.formatSI()} / ${disk.limitBytes.formatSI()}",
            meter = if (disk.limitBytes > 0) (disk.sizeBytes.toDouble() / disk.limitBytes).toFloat()
                .coerceIn(0f, 1f) else null,
        )
        values["Decoded image cache"] = FieldValue(copy = decoded)
        values["Thumbnails"] = FieldValue(copy = thumbnails)

        val summaryUsed = if (remote && serverInfo != null) serverInfo.heapUsed else clientUsed
        val summaryCommitted = if (remote && serverInfo != null) serverInfo.heapCommitted else clientCommitted
        val summaryMax = if (remote && serverInfo != null) serverInfo.heapMax else clientMax
        val heapSummary = summarizeHeap(summaryUsed, summaryCommitted, summaryMax)
        val diskPercent = if (disk.limitBytes > 0) disk.sizeBytes * 100 / disk.limitBytes else 0
        val diskFraction = if (disk.limitBytes > 0) {
            (disk.sizeBytes.toDouble() / disk.limitBytes).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val cacheSub = buildString {
            append(workspaces.decodedBytes.formatSI()).append(" decoded")
            append(" · ").append(workspaces.thumbnailBytes.formatSI()).append(" thumbs")
            append(" · ").append(diskPercent).append("% of ").append(disk.limitBytes.formatSI())
        }
        val sessionPillText = when (state.session) {
            GuiEventBus.LocalSession -> "Local session"
            GuiEventBus.RemoteSession -> "Remote ${state.remoteHost}:${state.remotePort}"
            else -> "Not initialized"
        }
        return Snapshot(
            values = values,
            healthy = healthy,
            healthDetail = healthDetail,
            remote = remote,
            sessionPillText = sessionPillText,
            queuePrimary = queuePrimary,
            queueSub = queueSub,
            heapSummary = heapSummary,
            cachePrimary = "${disk.sizeBytes.formatSI()} disk",
            cacheSub = cacheSub,
            cacheFraction = diskFraction,
        )
    }

    private fun apply(snapshot: Snapshot) {
        configureSections(snapshot.remote)
        fieldValues.clear()
        fieldValues.putAll(snapshot.values)
        snapshot.values.forEach { (name, value) -> rows[name]?.update(value) }
        healthPill.update(
            if (snapshot.healthy) {
                StatusPillSpec("Healthy", StatusPillTone.SUCCESS, Feather.CHECK)
            } else {
                StatusPillSpec("Degraded", StatusPillTone.DANGER, Feather.ALERT_TRIANGLE)
            }
        )
        sessionPill.update(StatusPillSpec(snapshot.sessionPillText, StatusPillTone.NEUTRAL))
        statusCardPill?.update(
            if (snapshot.healthy) {
                StatusPillSpec("Healthy", StatusPillTone.SUCCESS)
            } else {
                StatusPillSpec("Degraded", StatusPillTone.DANGER)
            }
        )
        applyHealthStat(snapshot)
        queueStat.value.text = snapshot.queuePrimary
        queueStat.sub.text = snapshot.queueSub
        queueStat.meter.isVisible = false
        queueStat.meter.isManaged = false
        heapStat.value.text = snapshot.heapSummary.primary
        heapStat.sub.text = snapshot.heapSummary.sub
        heapStat.meter.progress = snapshot.heapSummary.fraction
        heapStat.meter.isVisible = true
        heapStat.meter.isManaged = true
        cacheStat.value.text = snapshot.cachePrimary
        cacheStat.sub.text = snapshot.cacheSub
        cacheStat.meter.progress = snapshot.cacheFraction
        cacheStat.meter.isVisible = true
        cacheStat.meter.isManaged = true
        updatedLabel.text = "Updated ${LocalTime.now().format(TIME_FORMAT)}"
        applyFilter()
    }

    private fun applyHealthStat(snapshot: Snapshot) {
        val ok = snapshot.healthy
        healthStat.value.text = if (ok) "All checks passed" else "Degraded"
        healthStat.icon.iconCode = if (ok) Feather.CHECK else Feather.ALERT_TRIANGLE
        healthStat.icon.isVisible = true
        healthStat.icon.isManaged = true
        healthStat.sub.text = snapshot.healthDetail
        healthStat.valueRow.styleClass.removeAll("vripper-diag-ok", "vripper-diag-bad")
        healthStat.valueRow.styleClass.add(if (ok) "vripper-diag-ok" else "vripper-diag-bad")
    }

    private fun applyFilter() {
        if (rows.isEmpty()) return
        val query = searchInput.value.trim().lowercase()
        var visibleTotal = 0
        sections.forEach { (title, names) ->
            val sectionAllowed = selectedSection == null || selectedSection == title
            var visibleInCard = 0
            names.forEach { name ->
                val row = rows[name] ?: return@forEach
                val value = fieldValues[name]
                val matches = query.isEmpty() ||
                        name.lowercase().contains(query) ||
                        (value?.copy?.lowercase()?.contains(query) == true)
                val show = sectionAllowed && matches
                row.node.isVisible = show
                row.node.isManaged = show
                if (show) visibleInCard++
            }
            val card = cards[title]
            if (card != null) {
                val showCard = visibleInCard > 0
                card.isVisible = showCard
                card.isManaged = showCard
                if (showCard) visibleTotal += visibleInCard
            }
        }
        emptyLabel.isVisible = visibleTotal == 0
        emptyLabel.isManaged = visibleTotal == 0
    }

    private fun copyToClipboard() {
        val text = buildString {
            appendLine("VRipper ${ApplicationProperties.VERSION.trim()} diagnostics")
            appendLine("Generated ${LocalTime.now().format(TIME_FORMAT)}")
            sections.forEach { (section, names) ->
                appendLine()
                appendLine("== $section ==")
                names.forEach { name ->
                    appendLine("$name: ${fieldValues[name]?.copy.orEmpty()}")
                }
            }
        }
        val content = ClipboardContent().apply { putString(text) }
        Clipboard.getSystemClipboard().setContent(content)
        copyReportButton.text = "Copied"
        copyReportButton.graphic = headerIcon(Feather.CHECK)
        copyReportButton.styleClass.add("vripper-diag-copied")
        rebuildCopiedFeedback(copyReportButton)
    }

    private fun copyField(name: String) {
        val value = fieldValues[name]?.copy ?: return
        val content = ClipboardContent().apply { putString(value) }
        Clipboard.getSystemClipboard().setContent(content)
    }

    private fun openDataFolder() {
        runCatching { openLink(ApplicationProperties.VRIPPER_DIR.toUri().toString()) }
    }

    private fun localFileField(path: Path): FieldValue {
        val exists = runCatching { Files.isRegularFile(path) }.getOrDefault(false)
        val size = if (exists) runCatching { Files.size(path) }.getOrNull() else null
        return fileField(path.pathString, exists, size)
    }

    private fun serverFileField(path: String?, exists: Boolean?, size: Long?): FieldValue =
        fileField(path, exists == true, size)

    private fun fileField(path: String?, exists: Boolean, size: Long?): FieldValue {
        if (path.isNullOrBlank()) return FieldValue(copy = "Unavailable")
        val sizeText = (size ?: 0L).formatSI()
        val copy = if (exists) "$path ($sizeText)" else "$path (missing)"
        return FieldValue(
            copy = copy,
            primary = path,
            mono = true,
            pill = if (exists) {
                StatusPillSpec("Present", StatusPillTone.SUCCESS)
            } else {
                StatusPillSpec("Missing", StatusPillTone.DANGER, Feather.ALERT_TRIANGLE)
            },
            sub = if (exists) sizeText else null,
        )
    }

    private fun configuredPathField(path: String?): FieldValue = when {
        path == null -> FieldValue(copy = "Unavailable")
        path.isBlank() -> FieldValue(copy = "Not configured")
        else -> FieldValue(copy = path, primary = path, mono = true)
    }

    private fun heapField(used: Long, committed: Long, max: Long): FieldValue {
        val percent = if (max in 1 until Long.MAX_VALUE) used * 100 / max else 0
        val maxText = if (max == Long.MAX_VALUE) "unlimited" else max.formatSI()
        val copy = "${used.formatSI()} / ${committed.formatSI()} / $maxText ($percent%)"
        val fraction = if (max in 1 until Long.MAX_VALUE) {
            (used.toDouble() / max).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        return FieldValue(
            copy = copy,
            primary = "${used.formatSI()} / ${committed.formatSI()} / $maxText",
            sub = "$percent%",
            meter = fraction,
            meterOk = fraction < 0.85f,
        )
    }

    private fun summarizeHeap(used: Long, committed: Long, max: Long): HeapSummary {
        val percent = if (max in 1 until Long.MAX_VALUE) used * 100 / max else 0
        val maxText = if (max == Long.MAX_VALUE) "unlimited" else max.formatSI()
        val fraction = if (max in 1 until Long.MAX_VALUE) {
            (used.toDouble() / max).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        return HeapSummary(
            primary = used.formatSI(),
            sub = "$percent% of $maxText max",
            fraction = fraction,
        )
    }

    private fun gcField(count: Long, timeMillis: Long): FieldValue = FieldValue(
        copy = "$count collections • $timeMillis ms",
        primary = "$count collections",
        sub = "$timeMillis ms",
    )

    private fun localOperatingSystem(): String = "${System.getProperty("os.name")} " +
            "${System.getProperty("os.version")} (${System.getProperty("os.arch")})"

    private fun localJava(): String = "${System.getProperty("java.version")} " +
            "(${System.getProperty("java.vendor")})"

    private fun localJavaFx(): String = System.getProperty("javafx.runtime.version")
        ?: System.getProperty("javafx.version")
        ?: "unknown"

    private fun formatUptime(millis: Long): String {
        val totalMinutes = millis / 60_000
        val days = totalMinutes / (24 * 60)
        val hours = (totalMinutes / 60) % 24
        val minutes = totalMinutes % 60
        return buildString {
            if (days > 0) append("${days}d ")
            if (days > 0 || hours > 0) append("${hours}h ")
            append("${minutes}m")
        }
    }

    private fun scopeLabel(title: String): String = when (title) {
        "Application", "Environment" -> "This machine"
        "Caches", "This client", "Client caches" -> "This client"
        "Server" -> "Server"
        else -> "This client"
    }

    private fun sectionIcon(title: String): Feather = when (title) {
        "Status" -> Feather.ACTIVITY
        "Application" -> Feather.FOLDER
        "Environment" -> Feather.CPU
        "Caches", "Client caches" -> Feather.DATABASE
        "Server" -> Feather.HARD_DRIVE
        "This client" -> Feather.MONITOR
        else -> Feather.INFO
    }

    private inner class FieldRow(private val fieldName: String) {
        private val valueBox = HBox(6.0).apply {
            alignment = Pos.CENTER_LEFT
            minWidth = 0.0
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        private val pill = StatusPill()
        private val meter = ProgressBar(0.0).apply {
            styleClass.add("vripper-diag-meter")
            minWidth = 80.0
            prefWidth = 160.0
            maxWidth = 200.0
            isVisible = false
            isManaged = false
        }
        val node: HBox = HBox(10.0).apply {
            styleClass.add("vripper-diag-row")
            alignment = Pos.CENTER_LEFT
            minHeight = 30.0
            val key = Label(fieldName).apply {
                addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                minWidth = 160.0
                prefWidth = 160.0
                maxWidth = 160.0
                textOverrun = OverrunStyle.ELLIPSIS
            }
            val copy = rowActionButton(Feather.COPY, "Copy $fieldName") { copyField(fieldName) }
            copy.styleClass.add("vripper-diag-copy")
            children.addAll(key, valueBox, copy)
        }

        fun update(value: FieldValue) {
            valueBox.children.clear()
            if (value.primary.isNotBlank()) {
                val label = Label(value.primary).apply {
                    addClass(Typography.SECONDARY)
                    if (value.mono) addClass(Typography.MONO)
                    isWrapText = true
                    minWidth = 0.0
                    maxWidth = Double.MAX_VALUE
                    HBox.setHgrow(this, Priority.ALWAYS)
                }
                valueBox.children.add(label)
            }
            if (value.pill != null) {
                pill.update(value.pill)
                valueBox.children.add(pill)
            }
            if (value.sub != null) {
                valueBox.children.add(
                    Label(value.sub).apply {
                        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                        minWidth = Region.USE_PREF_SIZE
                    }
                )
            }
            if (value.meter != null) {
                meter.progress = value.meter.toDouble()
                meter.styleClass.remove("vripper-diag-meter-ok")
                if (value.meterOk) meter.styleClass.add("vripper-diag-meter-ok")
                meter.isVisible = true
                meter.isManaged = true
                valueBox.children.add(meter)
            } else {
                meter.isVisible = false
                meter.isManaged = false
            }
        }
    }

    private data class FieldValue(
        val copy: String,
        val primary: String = copy,
        val sub: String? = null,
        val mono: Boolean = false,
        val pill: StatusPillSpec? = null,
        val meter: Float? = null,
        val meterOk: Boolean = false,
    )

    private class StatTile(
        val box: VBox,
        val valueRow: HBox,
        val icon: FontIcon,
        val value: Label,
        val sub: Label,
        val meter: ProgressBar,
    )

    private data class HeapSummary(
        val primary: String,
        val sub: String,
        val fraction: Double,
    )

    private data class UiState(
        val session: GUIEvent,
        val remoteHost: String,
        val remotePort: Int,
        val transport: RemoteTransport,
        val workspaces: WorkspaceCacheStats,
    )

    private data class Snapshot(
        val values: Map<String, FieldValue>,
        val healthy: Boolean,
        val healthDetail: String,
        val remote: Boolean,
        val sessionPillText: String,
        val queuePrimary: String,
        val queueSub: String,
        val heapSummary: HeapSummary,
        val cachePrimary: String,
        val cacheSub: String,
        val cacheFraction: Double,
    )

    private fun formatEpochDate(epochMillis: Long): String {
        if (epochMillis <= 0L) return "unknown"
        return DATE_FORMAT.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))
    }

    private companion object {
        private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)
        private const val ALL_FILTER = ""
        private const val REFRESH_INTERVAL_MS = 2_000L
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

        private val LOCAL_SECTIONS: Map<String, List<String>> = linkedMapOf(
            "Status" to listOf(
                "Overall",
                "Session",
                "Queue",
                "User",
                "Open post windows",
            ),
            "Application" to listOf(
                "Version",
                "Application folder",
                "Database",
                "Log file",
                "Settings",
                "Widget settings",
            ),
            "Environment" to listOf(
                "Operating system",
                "Java",
                "JavaFX",
                "Uptime",
                "Threads",
                "Heap memory",
                "Processors",
                "Garbage collections",
            ),
            "Caches" to listOf(
                "Cache folder",
                "Disk cache",
                "Decoded image cache",
                "Thumbnails",
            ),
        )

        private val REMOTE_SECTIONS: Map<String, List<String>> = linkedMapOf(
            "Status" to listOf(
                "Overall",
                "Session",
                "Queue",
                "User",
                "Open post windows",
            ),
            "Server" to listOf(
                "Transport security",
                "Server TLS listener",
                "Version",
                "Application folder",
                "Database",
                "Log file",
                "Settings",
                "Download folder",
                "Temp folder",
                "Operating system",
                "Java",
                "Uptime",
                "Threads",
                "Heap memory",
                "Processors",
                "Garbage collections",
            ),
            "This client" to listOf(
                "Widget settings",
                "Client log",
                "Client heap memory",
                "Client garbage collections",
            ),
            "Client caches" to listOf(
                "Cache folder",
                "Disk cache",
                "Decoded image cache",
                "Thumbnails",
            ),
        )
    }
}
