package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.geometry.Pos
import javafx.scene.control.Button
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.VBox
import kotlinx.coroutines.*
import me.vripper.gui.components.StatusPill
import me.vripper.gui.components.StatusPillSpec
import me.vripper.gui.components.StatusPillTone
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.fx.*
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.openLink
import me.vripper.utilities.ApplicationProperties
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/**
 * Single-surface update check dialog: runs the GitHub release lookup off the
 * FX thread and renders every outcome (checking, available, up to date,
 * nightly, no stable release, network error) in one stateful window.
 */
class UpdateCheckFragment : Fragment("VRipper updates") {

    private enum class Outcome { CHECKING, AVAILABLE, UP_TO_DATE, NIGHTLY, NO_RELEASE, ERROR }

    private val checkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var checkJob: Job? = null
    private var releaseUrl: String = RELEASES_PAGE_URL

    private val heroPill = StatusPill()
    private val installedPill = StatusPill().apply {
        update(
            StatusPillSpec(
                if (ApplicationProperties.IS_NIGHTLY) "Nightly" else "Stable",
                if (ApplicationProperties.IS_NIGHTLY) StatusPillTone.WARNING else StatusPillTone.SUCCESS,
            )
        )
    }
    private val latestVersionLabel = Label("…").apply {
        addClass(Typography.ITEM_TITLE, Typography.MONO)
    }
    private val latestPill = StatusPill()
    private val checkedLabel = Label("Checking…").apply {
        addClass(Typography.META, Styles.TEXT_MUTED)
    }
    private val stateIcon = FontIcon.of(Feather.REFRESH_CW).apply {
        iconSize = AppThemeManager.scaledIconSize(17.0)
    }
    private val stateIconTile = iconGraphic(stateIcon).apply {
        styleClass.addAll("vripper-update-state-icon", STATE_ICON_NEUTRAL)
    }
    private val stateTitleLabel = Label("Checking for updates…").apply {
        addClass(Typography.HEADING)
        isWrapText = true
    }
    private val stateTextLabel = Label("Contacting GitHub to read the latest stable release.").apply {
        addClass(Typography.SECONDARY)
        isWrapText = true
        maxWidth = Double.MAX_VALUE
        minHeight = javafx.scene.layout.Region.USE_PREF_SIZE
    }
    private val hintLabel = Label("Esc closes").apply {
        addClass(Typography.CAPTION, Styles.TEXT_MUTED)
    }
    private val actionsHost = HBox(8.0).apply {
        alignment = Pos.CENTER_RIGHT
    }

    private val closeButton: Button = Button("Close").apply {
        action { close() }
    }
    private val checkButton: Button = Button("Check again").apply {
        graphic = iconGraphic(FontIcon.of(Feather.REFRESH_CW))
        action { startCheck() }
    }
    private val openButton: Button = Button("Open release page").apply {
        graphic = iconGraphic(FontIcon.of(Feather.EXTERNAL_LINK))
        action { openLink(releaseUrl) }
    }

    override val root = vbox {
        add(buildHero())
        add(buildContent())
        add(buildFooter())
    }

    override fun onBeforeShow() {
        super.onBeforeShow()
        // Size the stage before openModal() centers it on the owner.
        currentStage?.apply {
            minWidth = 480.0
            minHeight = 380.0
            width = 560.0
            height = 430.0
        }
    }

    override fun onDock() {
        super.onDock()
        startCheck()
    }

    override fun onUndock() {
        checkJob?.cancel()
        checkScope.cancel()
        super.onUndock()
    }

    private fun buildHero(): HBox = hbox(12.0) {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-update-hero")
        imageview("icons/64x64.png") {
            fitWidth = 44.0
            fitHeight = 44.0
            isPreserveRatio = true
        }
        vbox(2.0) {
            HBox.setHgrow(this, Priority.ALWAYS)
            label("VRipper updates") {
                addClass(Typography.PAGE_TITLE)
            }
            label("Checking the latest stable release on GitHub") {
                addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
            }
        }
        add(heroPill)
    }

    private fun buildContent(): ScrollPane {
        val content = vbox(12.0) {
            styleClass.add("vripper-settings-content")
            add(buildVersionCard())
            add(buildStateCard())
            label("Update checks read the latest stable release from api.github.com/repos/dev-claw/vripper-project/releases/latest.") {
                addClass(Typography.META, Styles.TEXT_MUTED)
                isWrapText = true
                maxWidth = Double.MAX_VALUE
            }
        }
        return scrollpane(fitToWidth = true) {
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            styleClass.add("vripper-settings-scroll")
            this.content = content
            VBox.setVgrow(this, Priority.ALWAYS)
        }
    }

    private fun buildVersionCard(): VBox {
        val installed = vbox(5.0) {
            label("Installed") {
                addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
            }
            label("v${ApplicationProperties.VERSION}") {
                addClass(Typography.ITEM_TITLE, Typography.MONO)
            }
            add(installedPill)
        }
        HBox.setHgrow(installed, Priority.ALWAYS)
        val latest = vbox(5.0) {
            label("Latest") {
                addClass(Typography.OVERLINE, Styles.TEXT_MUTED)
            }
            add(latestVersionLabel)
            add(latestPill)
        }
        HBox.setHgrow(latest, Priority.ALWAYS)
        val arrow = FontIcon.of(Feather.ARROW_RIGHT).apply {
            styleClass.add("vripper-update-arrow")
            iconSize = AppThemeManager.scaledIconSize(15.0)
        }
        val row = hbox(10.0) {
            alignment = Pos.CENTER_LEFT
            add(installed)
            add(iconGraphic(arrow))
            add(latest)
            add(checkedLabel)
        }
        return vbox {
            styleClass.add("vripper-settings-card")
            add(row)
        }
    }

    private fun buildStateCard(): HBox = hbox(12.0) {
        alignment = Pos.TOP_LEFT
        styleClass.add("vripper-settings-card")
        add(stateIconTile)
        val copy = vbox(3.0) {
            add(stateTitleLabel)
            add(stateTextLabel)
        }
        HBox.setHgrow(copy, Priority.ALWAYS)
        add(copy)
    }

    private fun buildFooter(): HBox = hbox(8.0) {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-update-footer")
        add(hintLabel)
        val spacer = javafx.scene.layout.Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }
        add(spacer)
        add(actionsHost)
    }

    private fun startCheck() {
        if (ApplicationProperties.IS_NIGHTLY) {
            applyState(Outcome.NIGHTLY, null)
            return
        }
        checkJob?.cancel()
        applyState(Outcome.CHECKING, null)
        checkJob = checkScope.launch {
            val result = try {
                val latest = ApplicationProperties.latestVersion(ApplicationProperties.RELEASE_URL)
                when {
                    latest == null -> Outcome.NO_RELEASE to null
                    ApplicationProperties.isNewerVersion(latest, ApplicationProperties.VERSION) ->
                        Outcome.AVAILABLE to latest

                    else -> Outcome.UP_TO_DATE to latest
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Outcome.ERROR to null
            }
            runLater {
                if (isDocked) applyState(result.first, result.second)
            }
        }
    }

    private fun applyState(outcome: Outcome, latest: String?) {
        when (outcome) {
            Outcome.CHECKING -> showState(
                pill = StatusPillSpec("Checking…", StatusPillTone.NEUTRAL, Feather.REFRESH_CW),
                icon = Feather.REFRESH_CW,
                iconTone = STATE_ICON_NEUTRAL,
                latest = "…",
                latestPill = StatusPillSpec("Checking", StatusPillTone.NEUTRAL),
                title = "Checking for updates…",
                text = "Contacting GitHub to read the latest stable release.",
                hint = "Esc closes",
                checked = "Checking…",
                url = RELEASES_PAGE_URL,
            ) {
                actionsHost.children.setAll(closeButton)
                setPrimary(closeButton, false)
                clearDefaultButtons()
            }

            Outcome.AVAILABLE -> {
                val version = latest.orEmpty()
                showState(
                    pill = StatusPillSpec("Update available", StatusPillTone.ACCENT, Feather.DOWNLOAD),
                    icon = Feather.DOWNLOAD,
                    iconTone = STATE_ICON_ACCENT,
                    latest = version,
                    latestPill = StatusPillSpec("Newer", StatusPillTone.ACCENT),
                    title = "A newer version is available",
                    text = "VRipper $version is published on GitHub. Choose “Open release page” to read the release notes and download the installer for your platform.",
                    hint = "Esc closes · Enter opens the release page",
                    checked = "Checked just now",
                    url = RELEASE_TAG_URL + version,
                ) {
                    checkButton.text = "Check again"
                    setPrimary(checkButton, false)
                    openButton.text = "Open release page"
                    setPrimary(openButton, true)
                    actionsHost.children.setAll(checkButton, closeButton, openButton)
                    setDefault(openButton)
                }
            }

            Outcome.UP_TO_DATE -> {
                val current = latest?.takeIf { it.isNotBlank() } ?: "v${ApplicationProperties.VERSION}"
                showState(
                    pill = StatusPillSpec("Up to date", StatusPillTone.SUCCESS, Feather.CHECK),
                    icon = Feather.CHECK,
                    iconTone = STATE_ICON_SUCCESS,
                    latest = current,
                    latestPill = StatusPillSpec("Current", StatusPillTone.SUCCESS),
                    title = "You are running the latest version",
                    text = "VRipper ${ApplicationProperties.VERSION} is the newest stable release. No update is required.",
                    hint = "Esc closes · Enter checks again",
                    checked = "Checked just now",
                    url = RELEASES_PAGE_URL,
                ) {
                    checkButton.text = "Check again"
                    setPrimary(checkButton, true)
                    actionsHost.children.setAll(closeButton, checkButton)
                    setDefault(checkButton)
                }
            }

            Outcome.NIGHTLY -> showState(
                pill = StatusPillSpec("Nightly build", StatusPillTone.WARNING, Feather.INFO),
                icon = Feather.INFO,
                iconTone = STATE_ICON_WARNING,
                latest = "—",
                latestPill = StatusPillSpec("Not checked", StatusPillTone.NEUTRAL),
                title = "Update checks are disabled for nightly builds",
                text = "Nightly builds are not compared with stable releases. Open the releases page if you want to switch to a stable version.",
                hint = "Esc closes · Enter opens the releases page",
                checked = "Not checked",
                url = RELEASES_PAGE_URL,
            ) {
                openButton.text = "Open releases page"
                setPrimary(openButton, true)
                actionsHost.children.setAll(closeButton, openButton)
                setDefault(openButton)
            }

            Outcome.NO_RELEASE -> showState(
                pill = StatusPillSpec("No stable release", StatusPillTone.WARNING, Feather.INFO),
                icon = Feather.INFO,
                iconTone = STATE_ICON_WARNING,
                latest = "—",
                latestPill = StatusPillSpec("None", StatusPillTone.NEUTRAL),
                title = "No stable release is available",
                text = "GitHub did not return a published stable release for VRipper. Open the releases page to browse all builds, or try again later.",
                hint = "Esc closes · Enter opens the releases page",
                checked = "Checked just now",
                url = RELEASES_PAGE_URL,
            ) {
                openButton.text = "Open releases page"
                setPrimary(openButton, true)
                actionsHost.children.setAll(closeButton, openButton)
                setDefault(openButton)
            }

            Outcome.ERROR -> showState(
                pill = StatusPillSpec("Check failed", StatusPillTone.DANGER, Feather.ALERT_TRIANGLE),
                icon = Feather.ALERT_TRIANGLE,
                iconTone = STATE_ICON_DANGER,
                latest = "—",
                latestPill = StatusPillSpec("Unavailable", StatusPillTone.NEUTRAL),
                title = "Couldn’t check for updates",
                text = "VRipper couldn’t reach GitHub to read the latest release (network error or timeout). Check your connection and try again.",
                hint = "Esc closes · Enter retries the check",
                checked = "Check failed",
                url = RELEASES_PAGE_URL,
            ) {
                checkButton.text = "Retry"
                setPrimary(checkButton, true)
                actionsHost.children.setAll(closeButton, checkButton)
                setDefault(checkButton)
            }
        }
    }

    private fun showState(
        pill: StatusPillSpec,
        icon: Feather,
        iconTone: String,
        latest: String,
        latestPill: StatusPillSpec,
        title: String,
        text: String,
        hint: String,
        checked: String,
        url: String,
        configureActions: () -> Unit,
    ) {
        heroPill.update(pill)
        stateIcon.iconCode = icon
        stateIconTile.styleClass.removeAll(STATE_ICON_TONES)
        stateIconTile.styleClass.add(iconTone)
        latestVersionLabel.text = latest
        this.latestPill.update(latestPill)
        stateTitleLabel.text = title
        stateTextLabel.text = text
        hintLabel.text = hint
        checkedLabel.text = checked
        releaseUrl = url
        configureActions()
    }

    private fun setPrimary(button: Button, primary: Boolean) {
        if (primary) {
            if (Styles.ACCENT !in button.styleClass) button.styleClass.add(Styles.ACCENT)
        } else {
            button.styleClass.remove(Styles.ACCENT)
        }
    }

    private fun clearDefaultButtons() {
        closeButton.isDefaultButton = false
        checkButton.isDefaultButton = false
        openButton.isDefaultButton = false
    }

    private fun setDefault(button: Button) {
        clearDefaultButtons()
        button.isDefaultButton = true
    }

    private companion object {
        const val RELEASES_PAGE_URL = "https://github.com/dev-claw/vripper-project/releases"
        const val RELEASE_TAG_URL = "https://github.com/dev-claw/vripper-project/releases/tag/"
        const val STATE_ICON_ACCENT = "vripper-update-state-icon-accent"
        const val STATE_ICON_SUCCESS = "vripper-update-state-icon-success"
        const val STATE_ICON_WARNING = "vripper-update-state-icon-warning"
        const val STATE_ICON_DANGER = "vripper-update-state-icon-danger"
        const val STATE_ICON_NEUTRAL = "vripper-update-state-icon-neutral"
        val STATE_ICON_TONES = listOf(
            STATE_ICON_ACCENT,
            STATE_ICON_SUCCESS,
            STATE_ICON_WARNING,
            STATE_ICON_DANGER,
            STATE_ICON_NEUTRAL,
        )
    }
}
