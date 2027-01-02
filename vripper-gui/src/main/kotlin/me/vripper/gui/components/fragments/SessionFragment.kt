package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.beans.binding.Bindings
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.*
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.StatusPillSpec
import me.vripper.gui.components.StatusPillTone
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.components.views.AppView
import me.vripper.gui.components.views.LoadingView
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.*
import me.vripper.gui.tls.TlsSessionRegistry
import me.vripper.gui.tls.TrustSource
import me.vripper.gui.tls.TrustedAuthoritiesStore
import me.vripper.gui.utils.AppEndpointManager
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.Typography
import me.vripper.model.RemoteTransport
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/**
 * Dialog for choosing where VRipper runs: a local session on this computer or
 * a remote VRipper server. Remote edits are staged until the user confirms so
 * Cancel/Esc never persists half-typed connection details.
 */
class SessionFragment : Fragment("Change session") {

    private val widgetsController: WidgetsController by inject()
    private val settings get() = widgetsController.currentSettings
    private val remoteModel get() = settings.remoteSessionModel

    private val initialRemote = remoteModel
    private val initialPort = initialRemote.port.takeIf { it in 1..65535 } ?: DEFAULT_REMOTE_PORT
    private val stagedHost = SimpleStringProperty(initialRemote.host)
    private val stagedPort = SimpleStringProperty(initialPort.toString())
    private val stagedPasscode = SimpleStringProperty(initialRemote.passcode)
    private val stagedTransport = SimpleObjectProperty(initialRemote.transport)

    private val sourceGroup = ToggleGroup()
    private val transportGroup = ToggleGroup()
    private val validationRow = HBox(6.0)
    private val validationLabel = Label()
    private val currentPill = StatusPill()
    private val trustPill = StatusPill()
    private val plainNote = VBox(8.0)

    private lateinit var localCard: ToggleButton
    private lateinit var remoteCard: ToggleButton
    private lateinit var localPanel: VBox
    private lateinit var remotePanel: VBox
    private lateinit var hostField: TextField
    private lateinit var portField: TextField
    private lateinit var passcodeField: PasswordField
    private lateinit var tlsCard: ToggleButton
    private lateinit var plainCard: ToggleButton
    private lateinit var trustRow: HBox
    private lateinit var primaryButton: Button
    private var lastRemoteSelection: Boolean? = null

    override val root: VBox = buildRoot()

    init {
        stagedHost.addListener { _, _, _ ->
            updateValidation()
            updateTransportState()
        }
        stagedPort.addListener { _, _, _ ->
            updateValidation()
            updateTransportState()
        }
        resetForOpen()
    }

    override fun onBeforeShow() {
        super.onBeforeShow()
        // Fragments are scoped instances, so refresh the draft and current-session
        // context whenever the dialog is reopened.
        resetForOpen()
        // Size the stage before openModal() centers it on the owner.
        currentStage?.apply {
            minWidth = 560.0
            minHeight = 680.0
            width = 640.0
            height = 780.0
        }
    }

    override fun onDock() {
        super.onDock()
        if (!settings.localSession) {
            runLater { if (isDocked) hostField.requestFocus() }
        }
    }

    private fun buildRoot(): VBox = VBox().apply {
        styleClass.add("vripper-session-dialog")
        children.addAll(buildHero(), buildContent(), buildFooter())
    }

    private fun buildHero(): HBox = HBox(12.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-session-hero")

        children.add(
            StackPane(
                iconGraphic(
                    FontIcon.of(Feather.LINK_2).apply {
                        iconSize = AppThemeManager.scaledIconSize(20.0)
                    }
                )
            ).apply { styleClass.add("vripper-session-hero-icon") }
        )

        children.add(
            VBox(2.0).apply {
                HBox.setHgrow(this, Priority.ALWAYS)
                maxWidth = Double.MAX_VALUE
                children.add(
                    Label("Change session").apply {
                        addClass(Typography.PAGE_TITLE)
                    }
                )
                children.add(
                    Label("Choose where VRipper runs. Switching stops the current session and reloads the workspace.").apply {
                        addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
        )

        children.add(
            currentPill.apply {
                tooltip("Session currently selected in VRipper")
            }
        )
    }

    private fun buildContent(): ScrollPane {
        val content = VBox(12.0).apply {
            styleClass.add("vripper-settings-content")
            maxWidth = Double.MAX_VALUE
            children.addAll(buildSourceCard(), buildTargetPanel())
        }
        return ScrollPane(content).apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            styleClass.add("vripper-settings-scroll")
            VBox.setVgrow(this, Priority.ALWAYS)
        }
    }

    private fun buildSourceCard(): VBox {
        val card = VBox(10.0).apply {
            styleClass.add("vripper-settings-card")
            maxWidth = Double.MAX_VALUE
        }
        card.children.add(
            VBox(2.0).apply {
                children.add(
                    Label("Where should VRipper run?").apply {
                        addClass(Typography.HEADING)
                        isWrapText = true
                    }
                )
                children.add(
                    Label("Local uses this computer. Remote connects the desktop app to a VRipper server.").apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
        )

        localCard = buildSourceCardButton(
            title = "Local session",
            description = "Run VRipper and download on this computer, with no server connection.",
            icon = Feather.HARD_DRIVE,
            id = "localSession",
        )
        remoteCard = buildSourceCardButton(
            title = "Remote server",
            description = "Connect to a VRipper server using its host, port and passcode.",
            icon = Feather.SERVER,
            id = "remoteSession",
        )
        sourceGroup.selectToggle(if (settings.localSession) localCard else remoteCard)

        localCard.setOnAction {
            if (!localCard.isSelected) localCard.isSelected = true
            updateSourceSelection(remote = false, focusHost = false)
        }
        remoteCard.setOnAction {
            if (!remoteCard.isSelected) remoteCard.isSelected = true
            updateSourceSelection(remote = true, focusHost = true)
        }

        val options = GridPane().apply {
            hgap = 10.0
            maxWidth = Double.MAX_VALUE
            columnConstraints.add(
                ColumnConstraints().apply {
                    percentWidth = 50.0
                    hgrow = Priority.ALWAYS
                }
            )
            columnConstraints.add(
                ColumnConstraints().apply {
                    percentWidth = 50.0
                    hgrow = Priority.ALWAYS
                }
            )
            add(localCard, 0, 0)
            add(remoteCard, 1, 0)
            GridPane.setHgrow(localCard, Priority.ALWAYS)
            GridPane.setHgrow(remoteCard, Priority.ALWAYS)
        }
        card.children.add(options)
        return card
    }

    private fun buildSourceCardButton(
        title: String,
        description: String,
        icon: Feather,
        id: String,
    ): ToggleButton {
        val button = ToggleButton().apply {
            this.id = id
            toggleGroup = sourceGroup
            maxWidth = Double.MAX_VALUE
            minWidth = 0.0
            alignment = Pos.TOP_LEFT
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            styleClass.add("vripper-session-source")
            accessibleText = title
            tooltip("$title — $description")
        }
        val iconTile = StackPane(
            iconGraphic(
                FontIcon.of(icon).apply {
                    styleClass.add("vripper-icon-nav")
                }
            )
        ).apply {
            styleClass.add("vripper-session-source-icon")
            maxHeight = Region.USE_PREF_SIZE
        }
        val descriptionLabel = Label(description).apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            isWrapText = true
            minWidth = 0.0
        }
        val textWidth = Bindings.createDoubleBinding(
            { (button.width - 69.0).coerceAtLeast(120.0) },
            button.widthProperty(),
        )
        descriptionLabel.prefWidthProperty().bind(textWidth)
        descriptionLabel.maxWidthProperty().bind(textWidth)
        val copy = VBox(2.0).apply {
            maxWidth = Double.MAX_VALUE
            minWidth = 0.0
            HBox.setHgrow(this, Priority.ALWAYS)
            children.add(
                Label(title).apply {
                    addClass(Typography.ITEM_TITLE, "vripper-session-source-title")
                }
            )
            children.add(descriptionLabel)
        }
        button.graphic = HBox(9.0).apply {
            alignment = Pos.TOP_LEFT
            maxWidth = Double.MAX_VALUE
            minWidth = 0.0
            children.addAll(iconTile, copy)
        }
        return button
    }

    private fun buildTargetPanel(): StackPane {
        hostField = TextField().apply {
            bind(stagedHost)
            promptText = "server.example.com or 192.168.1.20"
            maxWidth = Double.MAX_VALUE
            tooltip("Hostname or IP address of the VRipper server")
            confirmOnEnter()
        }
        portField = TextField().apply {
            bind(stagedPort)
            promptText = DEFAULT_REMOTE_PORT.toString()
            maxWidth = Double.MAX_VALUE
            tooltip("Server gRPC port (default $DEFAULT_REMOTE_PORT)")
            confirmOnEnter()
        }
        passcodeField = PasswordField().apply {
            bind(stagedPasscode)
            promptText = "Server passcode"
            maxWidth = Double.MAX_VALUE
            tooltip("Passphrase configured on the VRipper server")
            confirmOnEnter()
        }
        localPanel = buildLocalPanel()
        remotePanel = buildRemotePanel()
        return StackPane().apply {
            alignment = Pos.TOP_LEFT
            maxWidth = Double.MAX_VALUE
            children.addAll(localPanel, remotePanel)
        }
    }

    private fun buildLocalPanel(): VBox = VBox(10.0).apply {
        styleClass.add("vripper-settings-card")
        maxWidth = Double.MAX_VALUE
        children.add(
            VBox(2.0).apply {
                children.add(
                    Label("Runs on this computer").apply {
                        addClass(Typography.HEADING)
                        isWrapText = true
                    }
                )
                children.add(
                    Label("Downloads, queue history and settings stay on this computer.").apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
        )
        children.add(
            infoRow(
                Feather.FOLDER,
                "Downloads use the local download folder from Settings.",
            )
        )
        children.add(
            infoRow(
                Feather.HARD_DRIVE,
                "No host, port or passcode is needed.",
            )
        )
    }

    private fun buildRemotePanel(): VBox = VBox(12.0).apply {
        maxWidth = Double.MAX_VALUE
        children.addAll(buildConnectionCard(), buildTransportCard())
    }

    private fun buildConnectionCard(): VBox = VBox(10.0).apply {
        styleClass.add("vripper-settings-card")
        maxWidth = Double.MAX_VALUE
        children.add(
            VBox(2.0).apply {
                children.add(
                    Label("Connection details").apply {
                        addClass(Typography.HEADING)
                        isWrapText = true
                    }
                )
                children.add(
                    Label("Enter the address and passcode configured on the VRipper server.").apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
        )
        children.add(
            HBox(10.0).apply {
                alignment = Pos.TOP_LEFT
                children.addAll(
                    fieldColumn("Host", hostField, grow = true),
                    fieldColumn("Port", portField, fixedWidth = 124.0),
                )
            }
        )
        children.add(
            fieldColumn(
                label = "Passcode",
                control = passcodeField,
                grow = true,
                hint = "Must match the passcode configured on the server.",
            )
        )
        children.add(buildValidationRow())
    }

    private fun buildTransportCard(): VBox = VBox(10.0).apply {
        styleClass.add("vripper-settings-card")
        maxWidth = Double.MAX_VALUE
        children.add(
            VBox(2.0).apply {
                children.add(
                    Label("Transport security").apply {
                        addClass(Typography.HEADING)
                        isWrapText = true
                    }
                )
                children.add(
                    Label("TLS encrypts the connection in transit and verifies the server certificate. Plain leaves metadata and status visible on the network.").apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
        )
        tlsCard = buildTransportCardButton(
            title = "Encrypted (TLS)",
            description = "Recommended. Verifies the server certificate and encrypts all traffic.",
            icon = Feather.LOCK,
            transport = RemoteTransport.TLS,
            id = "tlsTransport",
            plain = false,
        )
        plainCard = buildTransportCardButton(
            title = "Plain",
            description = "Not encrypted in transit. Only for a trusted local network.",
            icon = Feather.ALERT_TRIANGLE,
            transport = RemoteTransport.PLAIN,
            id = "plainTransport",
            plain = true,
        )
        transportGroup.selectToggle(
            if (stagedTransport.get() == RemoteTransport.TLS) tlsCard else plainCard
        )
        tlsCard.setOnAction {
            if (!tlsCard.isSelected) tlsCard.isSelected = true
            stagedTransport.set(RemoteTransport.TLS)
            updateTransportState()
        }
        plainCard.setOnAction {
            if (!plainCard.isSelected) plainCard.isSelected = true
            stagedTransport.set(RemoteTransport.PLAIN)
            updateTransportState()
        }
        val options = GridPane().apply {
            hgap = 10.0
            maxWidth = Double.MAX_VALUE
            columnConstraints.add(
                ColumnConstraints().apply {
                    percentWidth = 50.0
                    hgrow = Priority.ALWAYS
                }
            )
            columnConstraints.add(
                ColumnConstraints().apply {
                    percentWidth = 50.0
                    hgrow = Priority.ALWAYS
                }
            )
            add(tlsCard, 0, 0)
            add(plainCard, 1, 0)
            GridPane.setHgrow(tlsCard, Priority.ALWAYS)
            GridPane.setHgrow(plainCard, Priority.ALWAYS)
        }
        children.add(options)
        trustRow = HBox(8.0).apply {
            alignment = Pos.CENTER_LEFT
            children.addAll(
                trustPill,
                Hyperlink("Manage certificates…").apply {
                    addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
                    tooltip("Open Certificates & trust")
                    setOnAction { openCertificates() }
                },
            )
        }
        children.add(trustRow)
        plainNote.apply {
            styleClass.add("vripper-transport-note")
            alignment = Pos.TOP_LEFT
            maxWidth = Double.MAX_VALUE
            children.add(
                HBox(8.0).apply {
                    alignment = Pos.TOP_LEFT
                    maxWidth = Double.MAX_VALUE
                    children.add(
                        iconGraphic(
                            FontIcon.of(Feather.ALERT_TRIANGLE).apply {
                                iconSize = AppThemeManager.scaledIconSize(13.0)
                            }
                        )
                    )
                    children.add(
                        Label("Traffic will not be encrypted in transit. The passcode and payloads are only protected by the legacy message encryption on this connection.").apply {
                            addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD)
                            isWrapText = true
                            maxWidth = Double.MAX_VALUE
                            HBox.setHgrow(this, Priority.ALWAYS)
                        }
                    )
                }
            )
            isVisible = false
            isManaged = false
        }
        children.add(plainNote)
    }

    private fun buildTransportCardButton(
        title: String,
        description: String,
        icon: Feather,
        transport: RemoteTransport,
        id: String,
        plain: Boolean,
    ): ToggleButton {
        val button = ToggleButton().apply {
            this.id = id
            toggleGroup = transportGroup
            maxWidth = Double.MAX_VALUE
            minWidth = 0.0
            alignment = Pos.TOP_LEFT
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            styleClass.add("vripper-session-source")
            if (plain) styleClass.add("vripper-transport-card-plain")
            accessibleText = title
            tooltip("$title — $description")
        }
        val iconTile = StackPane(
            iconGraphic(
                FontIcon.of(icon).apply {
                    styleClass.add("vripper-icon-nav")
                }
            )
        ).apply {
            styleClass.add("vripper-session-source-icon")
            maxHeight = Region.USE_PREF_SIZE
        }
        val descriptionLabel = Label(description).apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            isWrapText = true
            minWidth = 0.0
        }
        val textWidth = Bindings.createDoubleBinding(
            { (button.width - 69.0).coerceAtLeast(120.0) },
            button.widthProperty(),
        )
        descriptionLabel.prefWidthProperty().bind(textWidth)
        descriptionLabel.maxWidthProperty().bind(textWidth)
        val copy = VBox(2.0).apply {
            maxWidth = Double.MAX_VALUE
            minWidth = 0.0
            HBox.setHgrow(this, Priority.ALWAYS)
            children.add(
                Label(title).apply {
                    addClass(Typography.ITEM_TITLE, "vripper-session-source-title")
                }
            )
            children.add(descriptionLabel)
        }
        button.graphic = HBox(9.0).apply {
            alignment = Pos.TOP_LEFT
            maxWidth = Double.MAX_VALUE
            minWidth = 0.0
            children.addAll(iconTile, copy)
        }
        return button
    }

    private fun openCertificates() {
        val stage = find<CertificatesFragment>().openModal(resizable = true)
        stage?.showingProperty()?.addListener { _, _, showing ->
            if (!showing && isDocked) updateTransportState()
        }
    }

    private fun fieldColumn(
        label: String,
        control: Control,
        grow: Boolean = false,
        fixedWidth: Double? = null,
        hint: String? = null,
    ): VBox = VBox(4.0).apply {
        if (grow) {
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
            control.maxWidth = Double.MAX_VALUE
        }
        if (fixedWidth != null) {
            minWidth = fixedWidth
            prefWidth = fixedWidth
            maxWidth = fixedWidth
            control.maxWidth = Double.MAX_VALUE
        }
        children.add(
            Label(label).apply {
                addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
                labelFor = control
            }
        )
        children.add(control)
        if (hint != null) {
            children.add(
                Label(hint).apply {
                    addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                    isWrapText = true
                    maxWidth = Double.MAX_VALUE
                }
            )
        }
    }

    private fun buildValidationRow(): HBox = validationRow.apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-session-validation")
        validationLabel.apply {
            addClass(Typography.META)
            isWrapText = true
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        children.addAll(
            iconGraphic(
                FontIcon.of(Feather.ALERT_TRIANGLE).apply {
                    iconSize = AppThemeManager.scaledIconSize(12.0)
                }
            ),
            validationLabel,
        )
        isVisible = false
        isManaged = false
    }

    private fun infoRow(icon: Feather, text: String): HBox = HBox(8.0).apply {
        alignment = Pos.CENTER_LEFT
        children.add(
            iconGraphic(
                FontIcon.of(icon).apply {
                    styleClass.addAll("vripper-icon-nav", "vripper-session-detail-icon")
                }
            )
        )
        children.add(
            Label(text).apply {
                addClass(Typography.SECONDARY)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
                HBox.setHgrow(this, Priority.ALWAYS)
            }
        )
    }

    private fun TextField.confirmOnEnter() {
        addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            if (event.code == KeyCode.ENTER) {
                event.consume()
                if (!primaryButton.isDisable) switchSession()
            }
        }
    }

    private fun buildFooter(): HBox = HBox(8.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-session-footer")
        children.add(
            Label("Esc cancels · Enter confirms").apply {
                addClass(Typography.CAPTION, Styles.TEXT_MUTED)
            }
        )
        children.add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
        children.add(
            Button("Cancel").apply {
                action { close() }
            }
        )
        primaryButton = Button().apply {
            addClass(Styles.ACCENT)
            isDefaultButton = true
            minWidth = Region.USE_PREF_SIZE
            setOnAction { switchSession() }
        }
        children.add(primaryButton)
    }

    private fun resetForOpen() {
        val remote = remoteModel
        stagedHost.set(remote.host)
        stagedPort.set((remote.port.takeIf { it in 1..65535 } ?: DEFAULT_REMOTE_PORT).toString())
        stagedPasscode.set(remote.passcode)
        stagedTransport.set(remote.transport)
        transportGroup.selectToggle(if (remote.transport == RemoteTransport.TLS) tlsCard else plainCard)

        val local = settings.localSession
        sourceGroup.selectToggle(if (local) localCard else remoteCard)
        currentPill.update(
            StatusPillSpec(
                if (local) "Current · Local" else "Current · Remote",
                StatusPillTone.ACCENT,
                if (local) Feather.HARD_DRIVE else Feather.GLOBE,
            )
        )
        updateSourceSelection(remote = !local, focusHost = false)
    }

    private fun updateSourceSelection(remote: Boolean, focusHost: Boolean) {
        localPanel.isVisible = !remote
        localPanel.isManaged = !remote
        remotePanel.isVisible = remote
        remotePanel.isManaged = remote
        updateValidation()
        updateTransportState()
        if (remote && focusHost) {
            runLater { if (isDocked) hostField.requestFocus() }
        }
    }

    private fun updateTransportState() {
        if (!::trustRow.isInitialized) return
        val tls = stagedTransport.get() == RemoteTransport.TLS
        trustRow.isVisible = tls
        trustRow.isManaged = tls
        plainNote.isVisible = !tls
        plainNote.isManaged = !tls
        if (!tls) return
        val host = stagedHost.get().trim().removeSurrounding("[", "]")
        val port = stagedPort.get().trim().toIntOrNull()
        val current = TlsSessionRegistry.current?.takeIf { it.host == host && (port == null || it.port == port) }
        val failure = TlsSessionRegistry.lastFailure?.takeIf { it.host == host && (port == null || it.port == port) }
        when {
            current != null -> trustPill.update(
                StatusPillSpec(
                    when (current.trustSource) {
                        TrustSource.SYSTEM -> "Trusted via system trust store"
                        TrustSource.IMPORTED -> "Trusted via imported CA · ${current.trustShort}"
                    },
                    StatusPillTone.SUCCESS,
                    Feather.SHIELD,
                )
            )

            failure != null -> trustPill.update(
                StatusPillSpec(
                    "Last attempt failed TLS verification",
                    StatusPillTone.DANGER,
                    Feather.ALERT_TRIANGLE,
                )
            )

            else -> {
                val imported = TrustedAuthoritiesStore.default().list().size
                val detail = if (imported == 0) {
                    "Verifies against the system trust store"
                } else {
                    "Verifies against the system store and $imported imported CA" + if (imported == 1) "" else "s"
                }
                trustPill.update(StatusPillSpec(detail, StatusPillTone.NEUTRAL, Feather.SHIELD))
            }
        }
    }

    private fun updateValidation() {
        val remote = remoteCard.isSelected
        val problem = if (remote) sessionConnectionProblem(stagedHost.get(), stagedPort.get()) else null
        validationLabel.text = problem.orEmpty()
        validationRow.isVisible = problem != null
        validationRow.isManaged = problem != null
        primaryButton.isDisable = problem != null
        if (lastRemoteSelection != remote) {
            lastRemoteSelection = remote
            primaryButton.text = if (remote) "Connect to server" else "Start local session"
            primaryButton.graphic = iconGraphic(FontIcon.of(if (remote) Feather.LOG_IN else Feather.PLAY))
        }
    }

    private fun switchSession() {
        val local = localCard.isSelected
        if (!local) {
            val host = stagedHost.get().trim()
            val portText = stagedPort.get().trim()
            if (sessionConnectionProblem(host, portText) != null) {
                updateValidation()
                return
            }
            remoteModel.host = host
            remoteModel.port = portText.toInt()
            remoteModel.passcode = stagedPasscode.get()
            remoteModel.transport = stagedTransport.get()
        }

        AppEndpointManager.set(GuiEventBus.ChangingSession)
        GuiEventBus.tryPublishEvent(GuiEventBus.ChangingSession)
        runLater {
            find<AppView>().replaceWith(find<LoadingView>())
        }
        runLater {
            settings.localSession = local
            GuiEventBus.tryPublishEvent(GuiEventBus.ApplicationInitialized(emptyList()))
            close()
        }
    }

    private companion object {
        const val DEFAULT_REMOTE_PORT = 30000
    }
}

/** Inline validation for the remote server address; returns the message to show, if any. */
internal fun sessionConnectionProblem(host: String?, portText: String?): String? {
    if (host.isNullOrBlank()) return "Enter a server host or IP address."
    val port = portText?.trim()?.toIntOrNull()
    if (port == null || port !in 1..65535) return "Port must be a number between 1 and 65535."
    return null
}
