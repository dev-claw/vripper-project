package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.FileChooser
import kotlinx.coroutines.*
import me.vripper.endpoint.getOrNull
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.StatusPillSpec
import me.vripper.gui.components.StatusPillTone
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.*
import me.vripper.gui.tls.*
import me.vripper.gui.utils.*
import me.vripper.model.RemoteTransport
import me.vripper.model.ServerInfo
import me.vripper.tls.CertificateInfo
import me.vripper.tls.CertificateInspector
import me.vripper.tls.CertificateParseResult
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*

/**
 * Certificates & trust manager: shows the certificate presented by the current
 * remote TLS endpoint, the imported trust anchors under
 * `${VRIPPER_DIR}/trust/ca`, and where TLS terminates for the connection.
 */
class CertificatesFragment : Fragment("Certificates & trust") {

    private val widgetsController: WidgetsController by inject()
    private val settings get() = widgetsController.currentSettings

    private val heroPill = StatusPill()
    private val verifiedPill = StatusPill()
    private val currentBody = VBox(9.0)
    private val caList = VBox(8.0)
    private val endpointBody = VBox(9.0)
    private val endpointModePill = StatusPill()
    private val messageIcon = FontIcon()
    private val messageRow = HBox(8.0)
    private val messageLabel = Label()

    private var scope: CoroutineScope? = null
    private var serverInfoRequest: Job? = null
    private var serverInfo: ServerInfo? = null
    private var serverInfoTarget: String? = null

    override val root: BorderPane = BorderPane().apply {
        styleClass.add("vripper-page")
        top = buildHero()
        center = buildScroll()
        bottom = buildFooter()
    }

    override fun onBeforeShow() {
        super.onBeforeShow()
        currentStage?.apply {
            minWidth = 720.0
            minHeight = 600.0
            width = 880.0
            height = 780.0
        }
    }

    override fun onDock() {
        super.onDock()
        centerOnOwner()
        val target = remoteTargetKey()
        if (target == null || target != serverInfoTarget) {
            serverInfo = null
            serverInfoTarget = null
        }
        refreshAll()
        if (target != null && AppEndpointManager.currentAppState() == GuiEventBus.RemoteSession) {
            val currentScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            serverInfoRequest?.cancel()
            serverInfoRequest = currentScope.launch {
                val result = EndpointGateway.call("certificates.serverInfo", ErrorReporting.NONE) {
                    getServerInfo()
                }
                val info = result.getOrNull()
                runLater {
                    if (isDocked) {
                        serverInfo = info
                        serverInfoTarget = target
                        refreshAll()
                    }
                }
            }
        }
    }

    private fun remoteTargetKey(): String? {
        if (settings.localSession) return null
        val remote = settings.remoteSessionModel
        return "${remote.transport}:${remote.host}:${remote.port}"
    }

    override fun onUndock() {
        serverInfoRequest?.cancel()
        serverInfoRequest = null
        scope?.cancel()
        scope = null
        super.onUndock()
    }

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

    private fun buildHero(): HBox = HBox(12.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-session-hero")
        children.add(
            StackPane(
                iconGraphic(
                    FontIcon.of(Feather.SHIELD).apply {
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
                    Label("Certificates & trust").apply {
                        addClass(Typography.PAGE_TITLE)
                    }
                )
                children.add(
                    Label("TLS encrypts remote sessions in transit. VRipper verifies server certificates against trusted authorities on every connection — renewed certificates keep working.").apply {
                        addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
        )
        children.add(heroPill)
    }

    private fun buildScroll(): ScrollPane {
        val content = VBox(12.0).apply {
            styleClass.add("vripper-settings-content")
            maxWidth = Double.MAX_VALUE
            children.addAll(buildCurrentCard(), buildAuthoritiesCard(), buildEndpointCard())
        }
        return ScrollPane(content).apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            styleClass.add("vripper-settings-scroll")
        }
    }

    private fun buildCurrentCard(): VBox = VBox(10.0).apply {
        styleClass.add("vripper-settings-card")
        maxWidth = Double.MAX_VALUE
        children.add(
            HBox(10.0).apply {
                alignment = Pos.TOP_LEFT
                maxWidth = Double.MAX_VALUE
                children.add(
                    VBox(2.0).apply {
                        maxWidth = Double.MAX_VALUE
                        HBox.setHgrow(this, Priority.ALWAYS)
                        children.add(
                            Label("Current remote connection").apply {
                                addClass(Typography.HEADING)
                                isWrapText = true
                            }
                        )
                        children.add(
                            Label("Certificate presented by the TLS endpoint during the last successful connection.").apply {
                                addClass(Typography.META, Styles.TEXT_MUTED)
                                isWrapText = true
                                maxWidth = Double.MAX_VALUE
                            }
                        )
                    }
                )
                children.add(verifiedPill)
            }
        )
        children.add(currentBody)
    }

    private fun buildAuthoritiesCard(): VBox = VBox(10.0).apply {
        styleClass.add("vripper-settings-card")
        maxWidth = Double.MAX_VALUE
        children.add(
            cardHead(
                "Trusted authorities",
                "Trust is granted to a certificate authority, not pinned to a single leaf certificate — so server renewals keep working without re-importing anything.",
            )
        )
        children.add(caList)
        children.add(
            infoLine(
                Feather.CHECK,
                "System trust store is always used for public CAs (Let’s Encrypt, DigiCert, …).",
            )
        )
        children.add(
            HBox(10.0).apply {
                alignment = Pos.CENTER_LEFT
                maxWidth = Double.MAX_VALUE
                children.add(
                    Button("Import CA certificate…").apply {
                        graphic = iconGraphic(
                            FontIcon.of(Feather.UPLOAD).apply {
                                iconSize = AppThemeManager.scaledIconSize(13.0)
                            }
                        )
                        contentDisplay = ContentDisplay.LEFT
                        graphicTextGap = 6.0
                        minWidth = Region.USE_PREF_SIZE
                        setOnAction { importCertificate() }
                    }
                )
                children.add(
                    Label("PEM or CRT · replacing a CA replaces trust for every connection using it").apply {
                        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                        HBox.setHgrow(this, Priority.ALWAYS)
                    }
                )
            }
        )
        messageIcon.iconCode = Feather.INFO
        messageIcon.iconSize = AppThemeManager.scaledIconSize(13.0)
        messageLabel.apply {
            addClass(Typography.META, Typography.WEIGHT_SEMIBOLD)
            isWrapText = true
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        messageRow.apply {
            alignment = Pos.TOP_LEFT
            maxWidth = Double.MAX_VALUE
            children.addAll(iconGraphic(messageIcon), messageLabel)
            isVisible = false
            isManaged = false
        }
        children.add(messageRow)
    }

    private fun buildEndpointCard(): VBox = VBox(10.0).apply {
        styleClass.add("vripper-settings-card")
        maxWidth = Double.MAX_VALUE
        children.add(
            HBox(10.0).apply {
                alignment = Pos.TOP_LEFT
                maxWidth = Double.MAX_VALUE
                children.add(
                    VBox(2.0).apply {
                        maxWidth = Double.MAX_VALUE
                        HBox.setHgrow(this, Priority.ALWAYS)
                        children.add(
                            Label("TLS endpoint").apply {
                                addClass(Typography.HEADING)
                                isWrapText = true
                            }
                        )
                        children.add(
                            Label("Where TLS terminates for this remote connection.").apply {
                                addClass(Typography.META, Styles.TEXT_MUTED)
                                isWrapText = true
                                maxWidth = Double.MAX_VALUE
                            }
                        )
                    }
                )
                children.add(endpointModePill)
            }
        )
        children.add(endpointBody)
    }

    private fun cardHead(title: String, subtitle: String): VBox = VBox(2.0).apply {
        maxWidth = Double.MAX_VALUE
        children.add(
            Label(title).apply {
                addClass(Typography.HEADING)
                isWrapText = true
            }
        )
        children.add(
            Label(subtitle).apply {
                addClass(Typography.META, Styles.TEXT_MUTED)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
        )
    }

    private fun infoLine(icon: Feather, text: String): HBox = HBox(8.0).apply {
        alignment = Pos.TOP_LEFT
        maxWidth = Double.MAX_VALUE
        children.add(
            iconGraphic(
                FontIcon.of(icon).apply {
                    iconSize = AppThemeManager.scaledIconSize(13.0)
                    styleClass.addAll("vripper-icon-nav", "vripper-cert-info-icon")
                }
            )
        )
        children.add(
            Label(text).apply {
                addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
                HBox.setHgrow(this, Priority.ALWAYS)
            }
        )
    }

    private fun refreshAll() {
        refreshCurrent()
        refreshAuthorities()
        refreshEndpoint()
    }

    private fun refreshCurrent() {
        currentBody.children.clear()
        val current = TlsSessionRegistry.current
        val failure = TlsSessionRegistry.lastFailure
        when {
            settings.localSession -> {
                verifiedPill.update(StatusPillSpec("No TLS session", StatusPillTone.NEUTRAL, Feather.LOCK))
                heroPill.update(StatusPillSpec("No TLS session", StatusPillTone.NEUTRAL, Feather.LOCK))
                currentBody.children.add(
                    Label("Local session — there is no remote TLS connection.").apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }

            current != null -> {
                verifiedPill.update(StatusPillSpec("Verified", StatusPillTone.SUCCESS, Feather.CHECK))
                heroPill.update(
                    StatusPillSpec("${current.tlsVersion} · Verified", StatusPillTone.SUCCESS, Feather.LOCK)
                )
                currentBody.children.add(
                    targetLine(current.host, current.port, StatusPillSpec(current.tlsVersion, StatusPillTone.NEUTRAL))
                )
                currentBody.children.add(
                    kvGrid(
                        listOf(
                            "Subject" to current.leaf.subject,
                            "Issuer" to current.leaf.issuer,
                            "Valid until" to "${current.leaf.validUntilText()} · ${daysLeftText(current.leaf)}",
                            "SANs" to sansText(current.leaf),
                            "Trust source" to current.trustDisplay,
                            "SHA-256 fingerprint" to current.leaf.fingerprintSha256,
                        )
                    )
                )
            }

            failure != null -> {
                val label = failureLabel(failure)
                verifiedPill.update(StatusPillSpec(label, StatusPillTone.DANGER, Feather.ALERT_TRIANGLE))
                heroPill.update(StatusPillSpec("Certificate check failed", StatusPillTone.DANGER, Feather.ALERT_TRIANGLE))
                currentBody.children.add(
                    targetLine(failure.host, failure.port, StatusPillSpec("Not verified", StatusPillTone.DANGER))
                )
                currentBody.children.add(
                    Label(failure.message).apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
                val leaf = failure.leaf
                if (leaf != null) {
                    currentBody.children.add(
                        kvGrid(
                            listOf(
                                "Subject" to leaf.subject,
                                "Issuer" to leaf.issuer,
                                "Valid until" to "${leaf.validUntilText()} · ${daysLeftText(leaf)}",
                                "SANs" to sansText(leaf),
                                "Trust source" to "Not trusted",
                                "SHA-256 fingerprint" to leaf.fingerprintSha256,
                            )
                        )
                    )
                }
            }

            else -> {
                verifiedPill.update(StatusPillSpec("No TLS session", StatusPillTone.NEUTRAL, Feather.LOCK))
                heroPill.update(StatusPillSpec("No TLS session", StatusPillTone.NEUTRAL, Feather.LOCK))
                val message = if (settings.remoteSessionModel.transport == RemoteTransport.PLAIN) {
                    "This remote connection is configured as Plain, so no server certificate is presented."
                } else {
                    "No verified TLS connection yet. Connect to a remote server over TLS to inspect its certificate."
                }
                currentBody.children.add(
                    Label(message).apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
        }
    }

    private fun targetLine(host: String, port: Int, pill: StatusPillSpec): HBox = HBox(8.0).apply {
        alignment = Pos.CENTER_LEFT
        children.add(
            iconGraphic(
                FontIcon.of(Feather.SERVER).apply {
                    iconSize = AppThemeManager.scaledIconSize(13.0)
                    styleClass.add("vripper-icon-nav")
                }
            )
        )
        children.add(
            Label("$host:$port").apply {
                addClass(Typography.META, Typography.MONO)
            }
        )
        children.add(StatusPill().apply { update(pill) })
    }

    private fun kvGrid(entries: List<Pair<String, String>>): GridPane = GridPane().apply {
        hgap = 16.0
        vgap = 9.0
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
        entries.forEachIndexed { index, (key, value) ->
            val cell = VBox(2.0).apply {
                maxWidth = Double.MAX_VALUE
                children.add(
                    Label(key).apply {
                        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                    }
                )
                children.add(
                    Label(value).apply {
                        addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
                        if (key == "Subject" || key == "Issuer" || key == "SANs" || key == "SHA-256 fingerprint") {
                            addClass(Typography.MONO)
                        }
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
            add(cell, index % 2, index / 2)
        }
    }

    private fun refreshAuthorities() {
        caList.children.clear()
        val authorities = TrustedAuthoritiesStore.default().list()
        if (authorities.isEmpty()) {
            caList.children.add(
                Label("No imported authorities. Public CAs are trusted through the system trust store.").apply {
                    addClass(Typography.META, Styles.TEXT_MUTED)
                    isWrapText = true
                    maxWidth = Double.MAX_VALUE
                }
            )
            return
        }
        val current = TlsSessionRegistry.current
        authorities.forEach { authority ->
            caList.children.add(buildAuthorityRow(authority, current))
        }
    }

    private fun buildAuthorityRow(authority: TrustedAuthority, current: TlsConnectionRecord?): HBox {
        val info = authority.info
        val usedByCurrent = current != null &&
            current.matchedAuthorityFingerprint == info.fingerprintSha256
        val usage = when {
            usedByCurrent -> "used by ${current!!.host}"
            info.isExpired() -> "expired"
            else -> "not used by current connection"
        }
        val meta = "Imported ${formatDate(authority.importedAt)} · expires ${info.validUntilText()} · $usage"
        return HBox(10.0).apply {
            alignment = Pos.CENTER_LEFT
            styleClass.add("vripper-ca-row")
            maxWidth = Double.MAX_VALUE
            children.add(
                StackPane(
                    iconGraphic(
                        FontIcon.of(Feather.SHIELD).apply {
                            iconSize = AppThemeManager.scaledIconSize(13.0)
                        }
                    )
                ).apply {
                    styleClass.add("vripper-ca-icon")
                    maxHeight = Region.USE_PREF_SIZE
                }
            )
            children.add(
                VBox(2.0).apply {
                    maxWidth = Double.MAX_VALUE
                    minWidth = 0.0
                    HBox.setHgrow(this, Priority.ALWAYS)
                    children.add(
                        Label(info.displayName).apply {
                            addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD)
                        }
                    )
                    children.add(
                        Label(meta).apply {
                            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                            isWrapText = true
                            maxWidth = Double.MAX_VALUE
                        }
                    )
                }
            )
            children.add(
                Button("Remove").apply {
                    graphic = iconGraphic(
                        FontIcon.of(Feather.TRASH_2).apply {
                            iconSize = AppThemeManager.scaledIconSize(12.0)
                        }
                    )
                    contentDisplay = ContentDisplay.LEFT
                    graphicTextGap = 5.0
                    minWidth = Region.USE_PREF_SIZE
                    addClass(Typography.META)
                    tooltip("Remove ${info.displayName} from trusted authorities")
                    setOnAction { removeAuthority(authority, usedByCurrent) }
                }
            )
        }
    }

    private fun refreshEndpoint() {
        endpointBody.children.clear()
        val current = TlsSessionRegistry.current
        val failure = TlsSessionRegistry.lastFailure
        val target = remoteTargetKey()
        val info = serverInfo?.takeIf { target != null && serverInfoTarget == target }
        val leaf = current?.leaf ?: failure?.leaf
        val direct = info?.tlsEnabled == true
        val behindProxy = !direct && (current != null || failure != null)
        when {
            target == null -> {
                endpointModePill.update(StatusPillSpec("Not connected", StatusPillTone.NEUTRAL, Feather.SERVER))
                endpointBody.children.add(
                    Label("Local session — no TLS endpoint is involved.").apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }

            direct -> {
                endpointModePill.update(StatusPillSpec("Direct · PEM files", StatusPillTone.ACCENT, Feather.SERVER))
                endpointBody.children.add(
                    Label("TLS terminates in the VRipper server using operator-provided PEM certificate and key files.").apply {
                        addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
                if (leaf != null) {
                    endpointBody.children.add(
                        tileRow(
                            endpointTile(
                                title = "Leaf certificate",
                                pill = if (leaf.isExpired()) {
                                    StatusPillSpec("Expired", StatusPillTone.DANGER, Feather.ALERT_TRIANGLE)
                                } else {
                                    StatusPillSpec("Valid", StatusPillTone.SUCCESS, Feather.CHECK)
                                },
                                value = leaf.displayName,
                                meta = "Valid until ${leaf.validUntilText()} · ${daysLeftText(leaf)} · served from the server’s PEM files",
                            ),
                            endpointTile(
                                title = "Issuing CA",
                                pill = StatusPillSpec("Chain", StatusPillTone.NEUTRAL),
                                value = leaf.issuer,
                                meta = current?.trustDisplay ?: "Trust not verified",
                            ),
                        )
                    )
                }
                endpointBody.children.add(
                    infoLine(
                        Feather.CHECK,
                        "Certificate files are watched: replacing them takes effect without a restart, and clients need no re-trust while the new leaf is signed by the same CA.",
                    )
                )
            }

            behindProxy -> {
                endpointModePill.update(StatusPillSpec("Behind proxy", StatusPillTone.ACCENT, Feather.GLOBE))
                endpointBody.children.add(
                    Label("TLS terminates at the reverse proxy in front of the VRipper server (Traefik). The server itself stays plaintext on the internal network.").apply {
                        addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
                if (leaf != null) {
                    val issuerFromSystem = current?.trustSource == TrustSource.SYSTEM
                    val issuerPill = when {
                        current == null -> StatusPillSpec("Not verified", StatusPillTone.DANGER, Feather.ALERT_TRIANGLE)
                        issuerFromSystem -> StatusPillSpec("System", StatusPillTone.SUCCESS, Feather.CHECK)
                        else -> StatusPillSpec("Imported", StatusPillTone.NEUTRAL, Feather.SHIELD)
                    }
                    endpointBody.children.add(
                        tileRow(
                            endpointTile(
                                title = "Leaf certificate",
                                pill = if (leaf.isExpired()) {
                                    StatusPillSpec("Expired", StatusPillTone.DANGER, Feather.ALERT_TRIANGLE)
                                } else {
                                    StatusPillSpec("Valid", StatusPillTone.SUCCESS, Feather.CHECK)
                                },
                                value = leaf.displayName,
                                meta = "Valid until ${leaf.validUntilText()} · ${daysLeftText(leaf)} · terminated at the reverse proxy",
                            ),
                            endpointTile(
                                title = "Issuing CA",
                                pill = issuerPill,
                                value = leaf.issuer,
                                meta = when {
                                    current == null -> "Connection failed TLS verification"
                                    issuerFromSystem -> "Renewed automatically by the proxy · chain in the system trust store"
                                    else -> current.trustDisplay
                                },
                            ),
                        )
                    )
                }
                endpointBody.children.add(
                    infoLine(
                        Feather.CHECK,
                        "Traefik terminates TLS and forwards HTTP/2 (h2c) to the VRipper server; renewals stay at the proxy and need no client action or server TLS config.",
                    )
                )
            }

            else -> {
                endpointModePill.update(StatusPillSpec("Not connected", StatusPillTone.NEUTRAL, Feather.SERVER))
                endpointBody.children.add(
                    Label("Connect to a remote TLS server to see where TLS terminates (reverse proxy or direct PEM listener).").apply {
                        addClass(Typography.META, Styles.TEXT_MUTED)
                        isWrapText = true
                        maxWidth = Double.MAX_VALUE
                    }
                )
            }
        }
    }

    private fun tileRow(vararg tiles: VBox): HBox = HBox(10.0).apply {
        maxWidth = Double.MAX_VALUE
        children.addAll(tiles.toList())
        tiles.forEach { HBox.setHgrow(it, Priority.ALWAYS) }
    }

    private fun endpointTile(
        title: String,
        pill: StatusPillSpec,
        value: String,
        meta: String,
    ): VBox = VBox(4.0).apply {
        styleClass.add("vripper-ca-row")
        maxWidth = Double.MAX_VALUE
        HBox.setHgrow(this, Priority.ALWAYS)
        children.add(
            HBox(8.0).apply {
                alignment = Pos.CENTER_LEFT
                maxWidth = Double.MAX_VALUE
                children.add(
                    Label(title).apply {
                        addClass(Typography.CAPTION, Typography.WEIGHT_SEMIBOLD)
                        HBox.setHgrow(this, Priority.ALWAYS)
                        maxWidth = Double.MAX_VALUE
                    }
                )
                children.add(StatusPill().apply { update(pill) })
            }
        )
        children.add(
            Label(value).apply {
                addClass(Typography.SECONDARY, Typography.WEIGHT_SEMIBOLD, Typography.MONO)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
        )
        children.add(
            Label(meta).apply {
                addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
        )
    }

    private fun buildFooter(): HBox = HBox(8.0).apply {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-session-footer")
        children.add(
            Label("Esc closes · Trust changes apply on the next connection").apply {
                addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                isWrapText = true
            }
        )
        children.add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
        children.add(
            Button("Close").apply {
                addClass(Styles.ACCENT)
                minWidth = Region.USE_PREF_SIZE
                setOnAction { close() }
            }
        )
    }

    private fun importCertificate() {
        val selected = chooseFile(
            title = "Import CA certificate",
            filters = arrayOf(
                FileChooser.ExtensionFilter("Certificate files", "*.pem", "*.crt", "*.cer", "*.cert"),
                FileChooser.ExtensionFilter("All files", "*"),
            ),
            owner = currentStage,
        ).firstOrNull() ?: return
        when (val result = CertificateInspector.parseFile(selected.toPath())) {
            is CertificateParseResult.Failure -> showMessage(result.message, error = true)
            is CertificateParseResult.Success -> {
                val parsed = result.parsed
                val info = parsed.info
                val now = Instant.now()
                if (info.isExpired(now)) {
                    showMessage("This certificate expired on ${info.validUntilText()} and was not imported.", error = true)
                    return
                }
                if (info.isNotYetValid(now)) {
                    showMessage(
                        "This certificate is not valid until ${formatDate(info.notBefore)} and was not imported.",
                        error = true,
                    )
                    return
                }
                val store = TrustedAuthoritiesStore.default()
                if (store.list().any { it.info.fingerprintSha256 == info.fingerprintSha256 }) {
                    showMessage("${info.displayName} is already in Trusted authorities.", error = false)
                    return
                }
                val kind = when {
                    info.isCertificateAuthority -> "CA certificate"
                    info.isSelfSigned -> "self-signed certificate"
                    else -> "leaf certificate"
                }
                val warning = if (info.isCertificateAuthority) {
                    "Importing this CA trusts every certificate it signs for every VRipper connection."
                } else {
                    "This is a single certificate, not a CA. Trust is granted to this exact certificate; replacing it requires importing the new one."
                }
                val content = buildString {
                    appendLine("Subject: ${info.subject}")
                    appendLine("Issuer: ${info.issuer}")
                    appendLine("Valid: ${info.validityRangeText()}")
                    appendLine("SHA-256: ${info.fingerprintSha256}")
                    appendLine()
                    append(warning)
                }
                val importButton = ButtonType("Import", ButtonBar.ButtonData.OK_DONE)
                confirm(
                    header = "Import $kind?",
                    content = content,
                    confirmButton = importButton,
                    cancelButton = ButtonType.CANCEL,
                    owner = currentStage,
                    title = "Import CA certificate",
                ) {
                    val outcome = runCatching { store.add(parsed.certificate) }
                    outcome.onSuccess { imported ->
                        if (imported.alreadyPresent) {
                            showMessage("${info.displayName} is already in Trusted authorities.", error = false)
                        } else {
                            showMessage("Imported ${info.displayName}. Trust changes apply on the next connection.", error = false)
                        }
                        refreshAuthorities()
                    }.onFailure { failure ->
                        showMessage(
                            "Unable to store the certificate: ${failure.message ?: "write failed"}",
                            error = true,
                        )
                    }
                }
            }
        }
    }

    private fun removeAuthority(authority: TrustedAuthority, usedByCurrent: Boolean) {
        val content = buildString {
            append("${authority.info.displayName} will be removed from trusted authorities.")
            if (usedByCurrent) {
                append(" The current connection uses this authority; it will fail verification on the next connection until imported again.")
            }
            append(" Connections issued by this authority will fail TLS verification.")
        }
        val removeButton = ButtonType("Remove", ButtonBar.ButtonData.OK_DONE)
        confirm(
            header = "Remove trusted authority?",
            content = content,
            confirmButton = removeButton,
            cancelButton = ButtonType.CANCEL,
            owner = currentStage,
            title = "Remove trusted authority",
        ) {
            val removed = TrustedAuthoritiesStore.default().remove(authority)
            if (removed) {
                showMessage("Removed ${authority.info.displayName}. Trust changes apply on the next connection.", error = false)
            } else {
                showMessage("Unable to remove ${authority.info.displayName}.", error = true)
            }
            refreshAll()
        }
    }

    private fun showMessage(text: String, error: Boolean) {
        messageLabel.text = text
        messageIcon.iconCode = if (error) Feather.ALERT_TRIANGLE else Feather.CHECK
        messageRow.styleClass.removeAll("vripper-cert-message-error", "vripper-cert-message-success")
        messageRow.styleClass.add(
            if (error) "vripper-cert-message-error" else "vripper-cert-message-success"
        )
        messageRow.isVisible = true
        messageRow.isManaged = true
    }

    private fun failureLabel(failure: TlsFailedAttempt): String = when (failure.reason) {
        me.vripper.endpoint.TlsFailureReason.EXPIRED -> "Certificate expired"
        me.vripper.endpoint.TlsFailureReason.NOT_YET_VALID -> "Certificate not yet valid"
        me.vripper.endpoint.TlsFailureReason.UNTRUSTED -> "Untrusted certificate"
        me.vripper.endpoint.TlsFailureReason.HOSTNAME_MISMATCH -> "Hostname mismatch"
        me.vripper.endpoint.TlsFailureReason.NOT_TLS_SERVER -> "Not a TLS server"
        me.vripper.endpoint.TlsFailureReason.HANDSHAKE_FAILED -> "TLS handshake failed"
    }

    private fun daysLeftText(info: CertificateInfo): String {
        val now = Instant.now()
        if (info.isExpired(now)) return "expired"
        if (info.isNotYetValid(now)) return "not valid yet"
        val days = info.daysLeft(now)
        return if (days <= 0) "expires today" else "$days days left"
    }

    private fun sansText(info: CertificateInfo): String =
        info.subjectAltNames.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "none"

    private fun formatDate(instant: Instant): String =
        DATE_FORMAT.format(instant)

    private companion object {
        val DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH).withZone(ZoneId.systemDefault())
    }
}
