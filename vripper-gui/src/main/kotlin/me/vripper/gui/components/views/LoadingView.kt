package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import javafx.animation.FadeTransition
import javafx.animation.PauseTransition
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ProgressBar
import javafx.scene.control.ProgressIndicator
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyCodeCombination
import javafx.scene.input.KeyCombination
import javafx.scene.input.KeyEvent
import javafx.scene.layout.*
import javafx.util.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterIsInstance
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointResult
import me.vripper.endpoint.TlsFailureReason
import me.vripper.endpoint.failureOrNull
import me.vripper.endpoint.getOrNull
import me.vripper.gui.VripperGuiApplication
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.StatusPillSpec
import me.vripper.gui.components.StatusPillTone
import me.vripper.gui.components.fragments.CertificatesFragment
import me.vripper.gui.components.fragments.SessionFragment
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.*
import me.vripper.gui.utils.*
import me.vripper.listeners.AppManager
import me.vripper.model.RemoteTransport
import me.vripper.model.VersionInfo
import me.vripper.services.IAppEndpointService
import me.vripper.utilities.ApplicationProperties
import me.vripper.utilities.DatabaseManager
import me.vripper.utilities.ProtocolVersion
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.util.concurrent.atomic.AtomicInteger

class LoadingView : View("VRipper") {

    private val widgetsController: WidgetsController by inject()
    private val grpcEndpointService: IAppEndpointService by di("remoteAppEndpointService")
    private val coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runCounter = AtomicInteger(0)
    private val activeRunId = AtomicInteger(0)

    @Volatile
    private var startupArgs: List<String> = emptyList()
    private var startupJob: Job? = null

    private val statusPill = StatusPill()
    private val stepCountLabel = Label()
    private val headlineLabel = Label()
    private val subtitleLabel = Label()
    private val detailLabel = Label()
    private val detailText = Label()
    private val detailBox = VBox(3.0)
    private val contextBox = FlowPane()
    private val stepsBox = VBox(8.0)
    private val actionsRow = HBox(8.0)
    private val loadingStrip = ProgressBar(ProgressIndicator.INDETERMINATE_PROGRESS)
    private val hintBox = FlowPane()
    private lateinit var retryButton: Button
    private lateinit var viewCertificateButton: Button

    private var stripActive = false
    private var stripDelay: PauseTransition? = null
    private var stripFade: FadeTransition? = null

    override val root: BorderPane = buildRoot()

    init {
        DatabaseManager.connect()
        renderState(initialState())
        coroutineScope.launch {
            GuiEventBus.events.filterIsInstance<GuiEventBus.ApplicationInitialized>().collect {
                startupArgs = it.args
                launchStartup(it.args)
            }
        }
        root.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (event.isConsumed) return@addEventFilter
            when {
                KeyCodeCombination(KeyCode.S, KeyCombination.SHIFT_DOWN).match(event) -> {
                    openChangeSession()
                    event.consume()
                }

                KeyCodeCombination(KeyCode.X, KeyCombination.CONTROL_DOWN).match(event) -> {
                    exitApp()
                    event.consume()
                }
            }
        }
    }

    override fun onDock() {
        super.onDock()
        // LoadingView is constructed before Koin starts, so the persisted
        // appearance settings can only be read once the primary window is docked.
        root.scene?.let { scene ->
            AppThemeManager.attach(scene, widgetsController.currentSettings)
        }
    }

    private fun buildRoot(): BorderPane = borderpane {
        styleClass.addAll("vripper-page", "vripper-loading")
        top = buildTopBar()
        center = buildCenter()
    }

    private fun buildTopBar(): HBox = HBox(12.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-loading-top")
        children.add(buildBrand())
        children.add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
        children.add(
            HBox(8.0).apply {
                alignment = Pos.CENTER_RIGHT
                children.add(topAction("Change session", Feather.LINK_2, "Shift+S") { openChangeSession() })
                children.add(topAction("Exit", Feather.X_SQUARE, "Ctrl+X") { exitApp() })
            }
        )
    }

    private fun buildBrand(): HBox = HBox(9.0).apply {
        alignment = Pos.CENTER_LEFT
        imageview("icons/64x64.png") {
            fitWidth = 22.0
            fitHeight = 22.0
            isPreserveRatio = true
        }
        children.add(
            Label("VRipper").apply {
                addClass(Typography.ITEM_TITLE)
            }
        )
        children.add(
            StatusPill().apply {
                update(StatusPillSpec("v${ApplicationProperties.VERSION}", StatusPillTone.NEUTRAL))
            }
        )
    }

    private fun topAction(text: String, icon: Feather, shortcut: String, onClick: () -> Unit): Button =
        Button().apply {
            styleClass.addAll("vripper-head-btn-outline", "vripper-loading-top-action")
            graphic = HBox(6.0).apply {
                alignment = Pos.CENTER
                children.add(
                    iconGraphic(
                        FontIcon.of(icon).apply {
                            styleClass.add("vripper-icon-nav")
                        }
                    )
                )
                children.add(
                    Label(text).apply {
                        addClass(Typography.META, Typography.WEIGHT_SEMIBOLD, "vripper-loading-top-action-text")
                    }
                )
                children.add(
                    Label(shortcut).apply {
                        addClass(Typography.CAPTION, Typography.MONO, "vripper-kbd")
                    }
                )
            }
            tooltip("$text ($shortcut)")
            action { onClick() }
        }

    private fun buildCenter(): VBox = VBox(18.0).apply {
        alignment = Pos.CENTER
        styleClass.add("vripper-loading-center")
        children.add(
            VBox(9.0).apply {
                alignment = Pos.CENTER
                styleClass.add("vripper-loading-lockup")
                imageview("icons/64x64.png") {
                    fitWidth = 68.0
                    fitHeight = 68.0
                    isPreserveRatio = true
                    styleClass.add("vripper-loading-logo")
                }
                children.add(
                    HBox(9.0).apply {
                        alignment = Pos.CENTER
                        children.add(
                            Label("VRipper").apply {
                                addClass(Typography.PAGE_TITLE)
                            }
                        )
                        children.add(
                            StatusPill().apply {
                                update(StatusPillSpec("v${ApplicationProperties.VERSION}", StatusPillTone.ACCENT))
                            }
                        )
                    }
                )
            }
        )
        children.add(buildCard())
        children.add(
            hintBox.apply {
                alignment = Pos.CENTER
                hgap = 6.0
                vgap = 4.0
                maxWidth = Double.MAX_VALUE
                styleClass.add("vripper-loading-hint")
            }
        )
    }

    private fun buildCard(): VBox = VBox().apply {
        styleClass.addAll("vripper-settings-card", "vripper-loading-card")
        minWidth = 0.0
        prefWidth = 540.0
        maxWidth = 540.0
        children.add(
            HBox(10.0).apply {
                alignment = Pos.CENTER_LEFT
                maxWidth = Double.MAX_VALUE
                children.add(statusPill)
                children.add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
                children.add(
                    stepCountLabel.apply {
                        addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD, Styles.TEXT_MUTED)
                    }
                )
            }
        )
        children.add(
            headlineLabel.apply {
                addClass(Typography.HEADING)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
                VBox.setMargin(this, Insets(10.0, 0.0, 0.0, 0.0))
            }
        )
        children.add(
            subtitleLabel.apply {
                addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
                VBox.setMargin(this, Insets(5.0, 0.0, 0.0, 0.0))
            }
        )
        children.add(
            detailBox.apply {
                styleClass.add("vripper-loading-detail")
                maxWidth = Double.MAX_VALUE
                children.addAll(
                    detailLabel.apply {
                        addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
                    },
                    detailText.apply {
                        addClass(Typography.CAPTION, Typography.MONO, "vripper-loading-detail-text")
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    },
                )
                VBox.setMargin(this, Insets(13.0, 0.0, 0.0, 0.0))
            }
        )
        children.add(
            contextBox.apply {
                alignment = Pos.CENTER_LEFT
                hgap = 16.0
                vgap = 4.0
                maxWidth = Double.MAX_VALUE
                styleClass.add("vripper-loading-context")
                VBox.setMargin(this, Insets(11.0, 0.0, 0.0, 0.0))
            }
        )
        children.add(
            stepsBox.apply {
                maxWidth = Double.MAX_VALUE
                VBox.setMargin(this, Insets(15.0, 0.0, 0.0, 0.0))
            }
        )
        children.add(
            loadingStrip.apply {
                styleClass.add("vripper-loading-strip")
                maxWidth = Double.MAX_VALUE
                opacity = 0.0
                isFocusTraversable = false
                VBox.setMargin(this, Insets(16.0, 0.0, 0.0, 0.0))
            }
        )
        children.add(
            actionsRow.apply {
                alignment = Pos.CENTER_LEFT
                styleClass.add("vripper-loading-actions")
                maxWidth = Double.MAX_VALUE
                children.addAll(
                    actionButton("Exit", Feather.X_SQUARE) { exitApp() },
                    Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
                    actionButton("Change session", Feather.LINK_2) { openChangeSession() },
                    actionButton("View certificate", Feather.SHIELD) { openCertificates() }.also {
                        viewCertificateButton = it
                    },
                    actionButton("Retry", Feather.REFRESH_CW, primary = true) { retryStartup() }.also {
                        retryButton = it
                    },
                )
                VBox.setMargin(this, Insets(15.0, 0.0, 0.0, 0.0))
            }
        )
    }

    private fun actionButton(
        text: String,
        icon: Feather,
        primary: Boolean = false,
        onClick: () -> Unit,
    ): Button = Button(text).apply {
        graphic = iconGraphic(FontIcon.of(icon))
        if (primary) addClass(Styles.ACCENT)
        minWidth = Region.USE_PREF_SIZE
        action { onClick() }
    }

    private fun launchStartup(args: List<String>) {
        val runId = runCounter.incrementAndGet()
        activeRunId.set(runId)
        startupJob?.cancel()
        postState(runId, initialState())
        startupJob = coroutineScope.launch {
            runStartup(runId, args)
        }
    }

    private fun retryStartup() {
        launchStartup(startupArgs)
    }

    private suspend fun runStartup(runId: Int, args: List<String>) {
        AppEndpointManager.set(GuiEventBus.ChangingSession)
        runLater {
            runCatching { ClipboardManager.init() }
                .onFailure { GuiErrorReporter.report("clipboard.startup", it) }
        }

        val settings = widgetsController.currentSettings
        val localSession = settings.localSession
        val remoteSettings = settings.remoteSessionModel
        val host = remoteSettings.host
        val port = remoteSettings.port
        val passcode = remoteSettings.passcode
        val transport = remoteSettings.transport
        val target = "$host:$port"

        postState(runId, stoppingState(localSession, target))
        val stopped = EndpointGateway.attempt("startup.stop", ErrorReporting.NONE) { AppManager.stop() }
        if (stopped is EndpointResult.Failure) {
            val detail = "Unable to stop the previous session: ${GuiErrorReporter.message(stopped.error)}"
            postState(runId, stopFailureState(detail, localSession, target))
            return
        }
        EndpointGateway.attempt("startup.disconnect", ErrorReporting.NONE) { grpcEndpointService.disconnect() }

        if (localSession) {
            postState(runId, localStartingState())
            val started = EndpointGateway.attempt("startup.start", ErrorReporting.NONE) { AppManager.start() }
            if (started is EndpointResult.Failure) {
                val detail = "Unable to start the local session: ${GuiErrorReporter.message(started.error)}"
                postState(runId, localStartFailureState(detail))
                return
            }
            postState(runId, openingWorkspaceState())
        } else {
            postState(runId, remoteConnectingState(target))
            val connection = EndpointGateway.attempt("startup.connect", ErrorReporting.NONE) {
                grpcEndpointService.connect(host, port, passcode, transport)
            }
            if (connection is EndpointResult.Failure) {
                val failure = connection.error
                when (failure) {
                    is EndpointFailure.PermissionDenied -> postState(
                        runId,
                        authenticationFailureState(
                            "Authentication failed: ${GuiErrorReporter.message(failure)}",
                            target,
                        ),
                    )

                    is EndpointFailure.Tls -> postState(
                        runId,
                        tlsFailureState(failure, target, host),
                    )

                    else -> {
                        val detail = ": ${GuiErrorReporter.message(failure)}"
                        postState(runId, remoteConnectFailureState("Unable to connect to $host:$port$detail", target))
                    }
                }
                return
            }

            postState(runId, checkingVersionState(target))
            val version = EndpointGateway.attempt("startup.version", ErrorReporting.NONE) {
                val serverVersion = grpcEndpointService.getVersion()
                serverVersion to LoadingViewUtils.versionCheck(
                    server = serverVersion,
                    clientProtocolVersion = ProtocolVersion.CURRENT,
                )
            }
            val check = version.getOrNull()
            if (check == null) {
                val detail = version.failureOrNull()
                    ?.let { ": ${GuiErrorReporter.message(it)}" }
                    .orEmpty()
                EndpointGateway.attempt("startup.disconnect", ErrorReporting.NONE) { grpcEndpointService.disconnect() }
                postState(runId, versionCheckFailureState("Server version check failed$detail", target))
                return
            }
            val mismatch = check.second as? VersionCheckResult.Mismatch
            if (mismatch != null) {
                EndpointGateway.attempt("startup.disconnect", ErrorReporting.NONE) { grpcEndpointService.disconnect() }
                postState(runId, versionMismatchState(mismatch, target))
                return
            }
        }

        val sessionType = if (localSession) GuiEventBus.LocalSession else GuiEventBus.RemoteSession
        AppEndpointManager.set(sessionType)

        runLater {
            replaceWith(find<AppView>())
            AppEndpointManager.coroutineScope.launch {
                GuiEventBus.publishEvent(sessionType)
            }
        }

        if (args.isNotEmpty()) {
            Watcher.notify(args[0])
        }
    }

    private fun postState(runId: Int, state: LoadingState) {
        runLater {
            if (runId == activeRunId.get()) renderState(state)
        }
    }

    private fun renderState(state: LoadingState) {
        statusPill.update(state.pill)
        stepCountLabel.text = state.stepCount
        headlineLabel.text = state.headline
        subtitleLabel.text = state.subtitle
        renderSteps(state.steps)

        val detail = state.detail
        if (detail != null) {
            detailLabel.text = detail.label
            detailText.text = detail.text
            detailBox.styleClass.removeAll(DETAIL_TONE_CLASSES)
            detailBox.styleClass.add(
                when (detail.tone) {
                    DetailTone.DANGER -> "vripper-loading-detail-danger"
                    DetailTone.WARNING -> "vripper-loading-detail-warning"
                }
            )
            show(detailBox, true)
        } else {
            show(detailBox, false)
        }

        renderContext(state.context)
        show(contextBox, state.context.isNotEmpty())
        show(actionsRow, state.showActions)
        if (::viewCertificateButton.isInitialized) {
            show(viewCertificateButton, state.showActions && state.showViewCertificate)
        }
        renderHint(state.hint, state.showShortcutHint)

        if (state.loading) {
            show(loadingStrip, true)
            scheduleStrip()
        } else {
            hideStrip()
            show(loadingStrip, false)
        }

        if (state.showActions && root.scene?.window?.isFocused == true) {
            retryButton.requestFocus()
        }
    }

    private fun renderSteps(steps: List<StartupStep>) {
        stepsBox.children.setAll(steps.map(::buildStepRow))
    }

    private fun buildStepRow(step: StartupStep): HBox = HBox(9.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-loading-step")
        styleClass.add("vripper-loading-step-${step.status.style}")
        val glyph = when (step.status) {
            StepStatus.DONE -> Feather.CHECK
            StepStatus.ACTIVE -> Feather.LOADER
            StepStatus.FAILED -> Feather.ALERT_TRIANGLE
            StepStatus.PENDING -> null
        }
        children.add(
            StackPane().apply {
                styleClass.add("vripper-loading-step-icon")
                if (glyph != null) {
                    children.add(
                        FontIcon.of(glyph).apply {
                            styleClass.add("vripper-icon-meta")
                        }
                    )
                }
            }
        )
        children.add(
            Label(step.label).apply {
                addClass(Typography.META, "vripper-loading-step-label")
                if (step.status == StepStatus.ACTIVE || step.status == StepStatus.FAILED) {
                    addClass(Typography.WEIGHT_SEMIBOLD)
                }
                isWrapText = true
                maxWidth = Double.MAX_VALUE
                HBox.setHgrow(this, Priority.ALWAYS)
            }
        )
        step.detail?.let { detail ->
            children.add(
                Label(detail).apply {
                    addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD, "vripper-loading-step-detail")
                    minWidth = Region.USE_PREF_SIZE
                }
            )
        }
    }

    private fun renderContext(context: List<Pair<String, String>>) {
        contextBox.children.clear()
        context.forEach { (key, value) ->
            contextBox.children.add(
                HBox(5.0).apply {
                    alignment = Pos.CENTER_LEFT
                    children.add(
                        Label(key).apply {
                            addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD, "vripper-loading-context-key")
                        }
                    )
                    children.add(
                        Label(value).apply {
                            addClass(Typography.CAPTION, Styles.TEXT_MUTED, "vripper-loading-context-value")
                        }
                    )
                }
            )
        }
    }

    private fun renderHint(text: String, showShortcuts: Boolean) {
        hintBox.children.clear()
        val hasText = text.isNotBlank()
        if (hasText) {
            hintBox.children.add(
                Label(text).apply {
                    addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                }
            )
        }
        if (showShortcuts) {
            if (hasText) hintBox.children.add(hintDot())
            hintBox.children.add(hintShortcut("Shift+S", "change session"))
            hintBox.children.add(hintDot())
            hintBox.children.add(hintShortcut("Ctrl+X", "exit"))
        }
        show(hintBox, hasText || showShortcuts)
    }

    private fun hintDot(): Label = Label("·").apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
    }

    private fun hintShortcut(key: String, label: String): HBox = HBox(5.0).apply {
        alignment = Pos.CENTER_LEFT
        children.add(
            Label(key).apply {
                addClass(Typography.CAPTION, Typography.MONO, "vripper-kbd")
            }
        )
        children.add(
            Label(label).apply {
                addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            }
        )
    }

    private fun scheduleStrip() {
        if (stripActive) return
        stripActive = true
        stripDelay?.stop()
        stripFade?.stop()
        loadingStrip.opacity = 0.0
        loadingStrip.progress = ProgressIndicator.INDETERMINATE_PROGRESS
        val delay = PauseTransition(Duration.millis(300.0))
        delay.setOnFinished {
            if (stripActive) {
                val fade = FadeTransition(Duration.millis(160.0), loadingStrip).apply {
                    fromValue = 0.0
                    toValue = 1.0
                    play()
                }
                stripFade = fade
            }
        }
        stripDelay = delay
        delay.play()
    }

    private fun hideStrip() {
        stripActive = false
        stripDelay?.stop()
        stripDelay = null
        stripFade?.stop()
        stripFade = null
        loadingStrip.opacity = 0.0
    }

    private fun show(node: Node, visible: Boolean) {
        node.isVisible = visible
        node.isManaged = visible
    }

    private fun initialState(): LoadingState = LoadingState(
        pill = StatusPillSpec("Starting", StatusPillTone.ACCENT, icon = Feather.LOADER),
        stepCount = "Step 1 of 3",
        headline = "Starting VRipper…",
        subtitle = "Preparing the session and workspace.",
        steps = listOf(
            StartupStep("Preparing startup", StepStatus.ACTIVE),
            StartupStep("Start session", StepStatus.PENDING),
            StartupStep("Open workspace", StepStatus.PENDING),
        ),
        loading = true,
        hint = "Startup usually takes a few seconds",
        showShortcutHint = true,
    )

    private fun stoppingState(local: Boolean, target: String): LoadingState = LoadingState(
        pill = StatusPillSpec(
            if (local) "Starting" else "Connecting",
            StatusPillTone.ACCENT,
            icon = Feather.LOADER,
        ),
        stepCount = "Step 1 of 3",
        headline = if (local) "Starting local session…" else "Connecting to $target…",
        subtitle = if (local) {
            "Preparing the local VRipper session and opening your workspace."
        } else {
            "Contacting the remote server and checking its version before opening your workspace."
        },
        steps = listOf(
            StartupStep("Stopping previous session", StepStatus.ACTIVE),
            StartupStep(if (local) "Starting local session" else "Connecting to $target", StepStatus.PENDING),
            StartupStep(if (local) "Opening workspace" else "Checking server version", StepStatus.PENDING),
        ),
        loading = true,
        hint = "Startup usually takes a few seconds",
        showShortcutHint = true,
    )

    private fun localStartingState(): LoadingState = LoadingState(
        pill = StatusPillSpec("Starting", StatusPillTone.ACCENT, icon = Feather.LOADER),
        stepCount = "Step 2 of 3",
        headline = "Starting local session…",
        subtitle = "Starting the local VRipper service and opening your workspace.",
        steps = listOf(
            StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
            StartupStep("Starting local session", StepStatus.ACTIVE),
            StartupStep("Opening workspace", StepStatus.PENDING),
        ),
        loading = true,
        hint = "Startup usually takes a few seconds",
        showShortcutHint = true,
    )

    private fun openingWorkspaceState(): LoadingState = LoadingState(
        pill = StatusPillSpec("Starting", StatusPillTone.ACCENT, icon = Feather.LOADER),
        stepCount = "Step 3 of 3",
        headline = "Opening workspace…",
        subtitle = "The local session is ready. Loading your workspace.",
        steps = listOf(
            StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
            StartupStep("Local session started", StepStatus.DONE, "Done"),
            StartupStep("Opening workspace", StepStatus.ACTIVE),
        ),
        loading = true,
        hint = "Startup usually takes a few seconds",
        showShortcutHint = true,
    )

    private fun remoteConnectingState(target: String): LoadingState = LoadingState(
        pill = StatusPillSpec("Connecting", StatusPillTone.ACCENT, icon = Feather.LOADER),
        stepCount = "Step 2 of 3",
        headline = "Connecting to $target…",
        subtitle = "Contacting the remote server and checking its version before opening your workspace.",
        steps = listOf(
            StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
            StartupStep("Connecting to $target", StepStatus.ACTIVE),
            StartupStep("Checking server version", StepStatus.PENDING),
        ),
        loading = true,
        hint = "Startup usually takes a few seconds",
        showShortcutHint = true,
    )

    private fun checkingVersionState(target: String): LoadingState = LoadingState(
        pill = StatusPillSpec("Connecting", StatusPillTone.ACCENT, icon = Feather.LOADER),
        stepCount = "Step 3 of 3",
        headline = "Checking server version…",
        subtitle = "Connected to $target. Verifying the server meets the minimum version requirement.",
        steps = listOf(
            StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
            StartupStep("Connected to $target", StepStatus.DONE, "Done"),
            StartupStep("Checking server version", StepStatus.ACTIVE),
        ),
        loading = true,
        hint = "Startup usually takes a few seconds",
        showShortcutHint = true,
    )

    private fun stopFailureState(detail: String, local: Boolean, target: String): LoadingState =
        failureState(
            local = local,
            target = target,
            pillText = "Startup failed",
            stepCount = "Step 1 of 3",
            headline = "Unable to stop the previous session",
            subtitle = "VRipper could not shut down the previous session, so it did not start a new one. Review the error message, then retry.",
            steps = listOf(
                StartupStep("Stopping previous session", StepStatus.FAILED, "Failed"),
                StartupStep(if (local) "Starting local session" else "Connecting to $target", StepStatus.PENDING),
                StartupStep(if (local) "Opening workspace" else "Checking server version", StepStatus.PENDING),
            ),
            detailText = detail,
        )

    private fun localStartFailureState(detail: String): LoadingState =
        failureState(
            local = true,
            target = "",
            pillText = "Startup failed",
            stepCount = "Step 2 of 3",
            headline = "Unable to start the local session",
            subtitle = "The local VRipper session did not start. Review the error message, then retry.",
            steps = listOf(
                StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
                StartupStep("Starting local session", StepStatus.FAILED, "Failed"),
                StartupStep("Opening workspace", StepStatus.PENDING),
            ),
            detailText = detail,
        )

    private fun authenticationFailureState(detail: String, target: String): LoadingState =
        failureState(
            local = false,
            target = target,
            pillText = "Authentication failed",
            stepCount = "Step 2 of 3",
            headline = "Unable to authenticate with $target",
            subtitle = "The remote server rejected the passcode. Check the server passcode and try again.",
            steps = listOf(
                StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
                StartupStep("Connecting to $target", StepStatus.FAILED, "Failed"),
                StartupStep("Checking server version", StepStatus.PENDING),
            ),
            detailText = detail,
        )

    private fun tlsFailureState(
        failure: EndpointFailure.Tls,
        target: String,
        host: String,
    ): LoadingState {
        val pillText = when (failure.reason) {
            TlsFailureReason.EXPIRED -> "Certificate expired"
            TlsFailureReason.NOT_YET_VALID -> "Certificate not yet valid"
            TlsFailureReason.UNTRUSTED -> "Untrusted certificate"
            TlsFailureReason.HOSTNAME_MISMATCH -> "Hostname mismatch"
            TlsFailureReason.NOT_TLS_SERVER -> "Not a TLS server"
            TlsFailureReason.HANDSHAKE_FAILED -> "TLS handshake failed"
        }
        val subtitle = when (failure.reason) {
            TlsFailureReason.EXPIRED ->
                "The TLS endpoint certificate is no longer valid. Renew or replace it at the reverse proxy or server, then retry."

            TlsFailureReason.NOT_YET_VALID ->
                "The TLS endpoint certificate is not valid yet. Check the certificate dates and the server clock, then retry."

            TlsFailureReason.UNTRUSTED ->
                "The server certificate is issued by an authority VRipper does not trust. Import the issuing CA in Certificates & trust, then retry."

            TlsFailureReason.HOSTNAME_MISMATCH ->
                "The server certificate does not cover $host. Connect using a hostname or IP listed in the certificate SANs."

            TlsFailureReason.NOT_TLS_SERVER ->
                "The server at $target did not respond as a TLS endpoint. If the server is plaintext, switch this connection to Plain in Change session."

            TlsFailureReason.HANDSHAKE_FAILED ->
                "The TLS handshake with $target failed. Review the TLS error, then retry."
        }
        return LoadingState(
            pill = StatusPillSpec(pillText, StatusPillTone.DANGER, icon = Feather.ALERT_TRIANGLE),
            stepCount = "Step 2 of 3",
            headline = "Secure connection to $target failed",
            subtitle = subtitle,
            steps = listOf(
                StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
                StartupStep("Connecting to $target", StepStatus.FAILED, "TLS failed"),
                StartupStep("Checking server version", StepStatus.PENDING),
            ),
            detail = ErrorDetail("TLS error", failure.message, DetailTone.DANGER),
            context = sessionContext(false, target),
            showActions = true,
            loading = false,
            hint = "View certificate opens Certificates & trust to inspect the chain and replace trust.",
            showShortcutHint = false,
            showViewCertificate = true,
        )
    }

    private fun remoteConnectFailureState(detail: String, target: String): LoadingState =
        failureState(
            local = false,
            target = target,
            pillText = "Connection failed",
            stepCount = "Step 2 of 3",
            headline = "Unable to connect to $target",
            subtitle = "The remote server did not respond. Check that VRipper is running on that machine and that the host and port are correct.",
            steps = listOf(
                StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
                StartupStep("Connecting to $target", StepStatus.FAILED, "Failed"),
                StartupStep("Checking server version", StepStatus.PENDING),
            ),
            detailText = detail,
        )

    private fun versionCheckFailureState(detail: String, target: String): LoadingState =
        failureState(
            local = false,
            target = target,
            pillText = "Version check failed",
            stepCount = "Step 3 of 3",
            headline = "Unable to check the server version",
            subtitle = "Connected to $target, but the server version check did not complete. Review the error message, then retry.",
            steps = listOf(
                StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
                StartupStep("Connected to $target", StepStatus.DONE, "Done"),
                StartupStep("Checking server version", StepStatus.FAILED, "Failed"),
            ),
            detailText = detail,
        )

    private fun versionMismatchState(mismatch: VersionCheckResult.Mismatch, target: String): LoadingState {
        val server = mismatch.server
        val clientVersion = ApplicationProperties.VERSION
        val clientProtocol = mismatch.clientProtocolVersion
        val serverProtocol = if (server.protocolVersion > 0) "v${server.protocolVersion}" else "not reported"
        val subtitle = when (mismatch.reason) {
            VersionMismatchReason.SERVER_TOO_OLD ->
                if (server.protocolVersion <= 0) {
                    "The remote server does not report a protocol version, but this client requires protocol $clientProtocol."
                } else {
                    "The remote server speaks protocol ${server.protocolVersion}, but this client requires protocol $clientProtocol."
                }

            VersionMismatchReason.CLIENT_TOO_OLD ->
                "The remote server speaks protocol ${server.protocolVersion}, but this client uses protocol $clientProtocol."
        }
        val hint = when (mismatch.reason) {
            VersionMismatchReason.SERVER_TOO_OLD ->
                "Update VRipper on the remote server to support protocol $clientProtocol, then retry."

            VersionMismatchReason.CLIENT_TOO_OLD ->
                "Update VRipper on this client to support protocol ${server.protocolVersion}, then retry."
        }
        return LoadingState(
            pill = StatusPillSpec("Protocol mismatch", StatusPillTone.DANGER, icon = Feather.ALERT_TRIANGLE),
            stepCount = "Step 3 of 3",
            headline = "Server protocol mismatch",
            subtitle = subtitle,
            steps = listOf(
                StartupStep("Previous session stopped", StepStatus.DONE, "Done"),
                StartupStep("Connected to $target", StepStatus.DONE, "Done"),
                StartupStep("Checking server version", StepStatus.FAILED, "Failed"),
            ),
            detail = ErrorDetail(
                label = "Protocol comparison",
                text = "Client v$clientVersion · Client protocol v$clientProtocol · " +
                    "Server v${server.version} · Server protocol $serverProtocol",
                tone = DetailTone.WARNING,
            ),
            context = sessionContext(false, target),
            showActions = true,
            loading = false,
            hint = hint,
            showShortcutHint = false,
        )
    }

    private fun failureState(
        local: Boolean,
        target: String,
        pillText: String,
        stepCount: String,
        headline: String,
        subtitle: String,
        steps: List<StartupStep>,
        detailText: String,
    ): LoadingState = LoadingState(
        pill = StatusPillSpec(pillText, StatusPillTone.DANGER, icon = Feather.ALERT_TRIANGLE),
        stepCount = stepCount,
        headline = headline,
        subtitle = subtitle,
        steps = steps,
        detail = ErrorDetail("Error message", detailText, DetailTone.DANGER),
        context = sessionContext(local, target),
        showActions = true,
        loading = false,
        hint = "Retry re-runs the startup sequence without restarting VRipper.",
        showShortcutHint = false,
    )

    private fun sessionContext(local: Boolean, target: String): List<Pair<String, String>> = listOf(
        "Session" to if (local) "Local" else "Remote · $target",
        "Client" to "VRipper ${ApplicationProperties.VERSION}",
    )

    private fun openChangeSession() {
        find<SessionFragment>().openModal()
    }

    private fun openCertificates() {
        find<CertificatesFragment>().openModal(resizable = true)
    }

    private fun exitApp() {
        VripperGuiApplication.APP_INSTANCE.stop()
    }

    private enum class StepStatus(val style: String) {
        PENDING("pending"),
        ACTIVE("active"),
        DONE("done"),
        FAILED("failed"),
    }

    private data class StartupStep(
        val label: String,
        val status: StepStatus,
        val detail: String? = null,
    )

    private enum class DetailTone {
        DANGER,
        WARNING,
    }

    private data class ErrorDetail(
        val label: String,
        val text: String,
        val tone: DetailTone,
    )

    private data class LoadingState(
        val pill: StatusPillSpec,
        val stepCount: String,
        val headline: String,
        val subtitle: String,
        val steps: List<StartupStep>,
        val detail: ErrorDetail? = null,
        val context: List<Pair<String, String>> = emptyList(),
        val showActions: Boolean = false,
        val loading: Boolean = true,
        val hint: String = "",
        val showShortcutHint: Boolean = false,
        val showViewCertificate: Boolean = false,
    )

    private companion object {
        val DETAIL_TONE_CLASSES = listOf(
            "vripper-loading-detail-danger",
            "vripper-loading-detail-warning",
        )
    }
}

sealed interface VersionCheckResult {
    data object Compatible : VersionCheckResult

    data class Mismatch(
        val reason: VersionMismatchReason,
        val server: VersionInfo,
        val clientProtocolVersion: Int,
    ) : VersionCheckResult
}

enum class VersionMismatchReason {
    SERVER_TOO_OLD,
    CLIENT_TOO_OLD,
}

object LoadingViewUtils {

    fun versionCheck(
        server: VersionInfo,
        clientProtocolVersion: Int = ProtocolVersion.CURRENT,
    ): VersionCheckResult {
        val reason = when {
            clientProtocolVersion > server.protocolVersion -> VersionMismatchReason.SERVER_TOO_OLD
            clientProtocolVersion < server.protocolVersion -> VersionMismatchReason.CLIENT_TOO_OLD
            else -> null
        }
        return if (reason == null) {
            VersionCheckResult.Compatible
        } else {
            VersionCheckResult.Mismatch(
                reason = reason,
                server = server,
                clientProtocolVersion = clientProtocolVersion,
            )
        }
    }
}