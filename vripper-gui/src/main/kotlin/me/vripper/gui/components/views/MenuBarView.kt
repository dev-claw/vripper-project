package me.vripper.gui.components.views

import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.scene.control.ButtonType
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyCodeCombination
import javafx.scene.input.KeyCombination
import kotlinx.coroutines.*
import me.vripper.gui.VripperGuiApplication
import me.vripper.gui.components.fragments.*
import me.vripper.gui.controller.*
import me.vripper.gui.utils.AppEndpointManager
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.gui.utils.openLink
import me.vripper.utilities.ApplicationProperties
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import me.vripper.gui.fx.*

class MenuBarView : View() {
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadActiveProperty = SimpleBooleanProperty(false)
    private val postsController: PostsTabController by inject()
    private val widgetsController: WidgetsController by inject()
    private val postController: PostController by inject()
    private val actionBarController: ActionBarController by inject()
    private val settingsController: SettingsController by inject()
    private val running = SimpleIntegerProperty(0)

    override val root = menubar {}

    init {
        with(root) {
            menu("File") {
                item("Add links", KeyCodeCombination(KeyCode.L, KeyCombination.CONTROL_DOWN)).apply {
                    graphic = FontIcon.of(Feather.PLUS)
                    action {
                        find<AddLinksFragment>().apply {
                            input.clear()
                        }.openModal()?.apply {
                            minWidth = 100.0
                            minHeight = 100.0
                        }
                    }
                }
                separator()
                item("Start All", KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN)).apply {
                    graphic = FontIcon.of(Feather.SKIP_FORWARD)
                    disableWhen(downloadActiveProperty)
                    action {
                        coroutineScope.launch {
                            postController.startAll()
                        }
                    }
                }
                item("Stop All", KeyCodeCombination(KeyCode.Q, KeyCombination.CONTROL_DOWN)).apply {
                    graphic = FontIcon.of(Feather.SQUARE)
                    disableWhen(downloadActiveProperty.not())
                    action {
                        coroutineScope.launch {
                            postController.stopAll()
                        }
                    }
                }
                item("Clear", KeyCodeCombination(KeyCode.DELETE, KeyCombination.CONTROL_DOWN)).apply {
                    graphic = FontIcon.of(Feather.TRASH_2)
                    action {
                        confirmWithOption(
                            "",
                            "Confirm removal of finished posts?",
                            "Also delete the downloaded images from disk",
                            ButtonType.YES,
                            ButtonType.NO,
                            owner = primaryStage,
                            title = "Clean finished posts"
                        ) { deleteImages ->
                            coroutineScope.launch {
                                val clearPosts = async { postController.clearPosts(deleteImages) }.await()
                                runLater {
                                    postsController.removePostsByIds(clearPosts)
                                }
                            }
                        }
                    }
                }
                separator()
                item("Settings", KeyCodeCombination(KeyCode.P, KeyCombination.CONTROL_DOWN)).apply {
                    graphic = FontIcon.of(Feather.SETTINGS)
                    action {
                        coroutineScope.launch {
                            val downloadSettings = settingsController.findDownloadSettings()
                            val connectionSettings = settingsController.findConnectionSettings()
                            val viperGirlsSettings = settingsController.findViperGirlsSettings()
                            val systemSettings = settingsController.findSystemSettings()
                            val automationSettings = settingsController.findAutomationSettings()
                            val hostSettings = settingsController.findHostSettings()
                            runLater {
                                find<SettingsFragment>(
                                    mapOf(
                                        SettingsFragment::downloadSettings to downloadSettings,
                                        SettingsFragment::connectionSettings to connectionSettings,
                                        SettingsFragment::viperSettings to viperGirlsSettings,
                                        SettingsFragment::systemSettings to systemSettings,
                                        SettingsFragment::automationSettings to automationSettings,
                                        SettingsFragment::hostSettings to hostSettings,
                                    )
                                ).openModal()
                            }
                        }
                    }
                }
                separator()
                item("Change session", KeyCodeCombination(KeyCode.S, KeyCombination.SHIFT_DOWN)) {
                    graphic = FontIcon.of(Feather.LINK_2)
                    action {
                        find<SessionFragment>().openModal()?.apply {
                            minWidth = 100.0
                            minHeight = 100.0
                        }
                    }
                }
                separator()
                item("Exit", KeyCodeCombination(KeyCode.X, KeyCombination.CONTROL_DOWN)).apply {
                    graphic = FontIcon.of(Feather.X_SQUARE)
                    action {
                        VripperGuiApplication.APP_INSTANCE.stop()
                    }
                }
            }
            menu("View") {
                checkmenuitem(
                    "Toolbar", KeyCodeCombination(KeyCode.F6)
                ).bind(widgetsController.currentSettings.visibleToolbarPanelProperty)
                checkmenuitem(
                    "Info Panel", KeyCodeCombination(KeyCode.F7)
                ).bind(widgetsController.currentSettings.visibleInfoPanelProperty)
                checkmenuitem(
                    "Status Bar", KeyCodeCombination(KeyCode.F8)
                ).bind(widgetsController.currentSettings.visibleStatusBarPanelProperty)
            }
            menu("Help") {
                item("Database migration").apply {
                    graphic = FontIcon.of(Feather.DATABASE)
                    action {
                        confirm(
                            "",
                            "Do you want to import your data from the previous 5.x version?",
                            ButtonType.YES,
                            ButtonType.NO,
                            owner = primaryStage,
                            title = "Database Migration"
                        ) {
                            coroutineScope.launch {
                                val message = GuiErrorReporter.call("migration") {
                                    AppEndpointManager.currentAppEndpointService().dbMigration()
                                }.getOrElse { "Migration failed" }
                                runLater {
                                    information(
                                        header = "",
                                        content = message,
                                        title = "Database migration",
                                        owner = primaryStage,
                                    )
                                }
                            }
                        }

                    }
                }
                separator()
                item("Check for updates").apply {
                    graphic = FontIcon.of(Feather.REFRESH_CCW)
                    action {
                        if (ApplicationProperties.IS_NIGHTLY) {
                            information(
                                header = "",
                                content = "Update checks are disabled for nightly builds.\nCheck the releases page for the latest stable version.",
                                title = "VRipper updates",
                                owner = primaryStage,
                            )
                            return@action
                        }

                        val latestVersion = ApplicationProperties.latestVersion(ApplicationProperties.RELEASE_URL)
                        val currentVersion = ApplicationProperties.VERSION
                        if (latestVersion == null) {
                            information(
                                header = "",
                                content = "No stable release of VRipper is available.",
                                title = "VRipper updates",
                                owner = primaryStage,
                            )
                            return@action
                        }

                        if (ApplicationProperties.isNewerVersion(latestVersion, currentVersion)) {
                            information(
                                header = "",
                                content = "A newer version of VRipper is available \nLatest version is $latestVersion\nDo you want to go to the release page?",
                                title = "VRipper updates",
                                buttons = arrayOf(ButtonType.YES, ButtonType.NO),
                                owner = primaryStage,
                            ) {
                                if (it == ButtonType.YES) {
                                    openLink("https://github.com/dev-claw/vripper-project/releases/tag/$latestVersion")
                                }
                            }
                        } else {
                            information(
                                header = "",
                                content = "You are running the latest version of VRipper.",
                                title = "VRipper updates",
                                owner = primaryStage
                            )
                        }
                    }
                }
                separator()
                item("Diagnostics").apply {
                    graphic = FontIcon.of(Feather.ACTIVITY)
                    action {
                        find<DiagnosticsFragment>().openModal()
                    }
                }
                separator()
                item("About").apply {
                    graphic = FontIcon.of(Feather.INFO)
                    action {
                        find<AboutFragment>().openModal()?.apply {
                            this.minWidth = 100.0
                            this.minHeight = 100.0
                        }
                    }
                }
            }
        }
        downloadActiveProperty.bind(running.greaterThan(0))
        actionBarController.onQueueStateUpdate.let { flow ->
            coroutineScope.launch {
                flow.collect {
                    runLater {
                        running.set(it.running)
                    }
                }
            }
        }

    }
}