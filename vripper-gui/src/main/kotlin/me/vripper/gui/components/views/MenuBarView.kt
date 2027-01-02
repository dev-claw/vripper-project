package me.vripper.gui.components.views

import javafx.beans.binding.Bindings
import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.scene.control.ButtonType
import javafx.scene.control.RadioMenuItem
import javafx.scene.control.ToggleGroup
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyCodeCombination
import javafx.scene.input.KeyCombination
import kotlinx.coroutines.*
import me.vripper.endpoint.onSuccess
import me.vripper.gui.VripperGuiApplication
import me.vripper.gui.components.fragments.*
import me.vripper.gui.controller.*
import me.vripper.gui.fx.*
import me.vripper.gui.utils.AppThemeManager
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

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
                        }.openModal()
                    }
                }
                separator()
                item("Start all", KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN)).apply {
                    graphic = FontIcon.of(Feather.SKIP_FORWARD)
                    disableWhen(downloadActiveProperty)
                    action {
                        coroutineScope.launch {
                            postController.startAll()
                        }
                    }
                }
                item("Stop all", KeyCodeCombination(KeyCode.Q, KeyCombination.CONTROL_DOWN)).apply {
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
                                postController.clearPosts(deleteImages).onSuccess { clearPosts ->
                                    runLater {
                                        postsController.removePostsByIds(clearPosts)
                                    }
                                }
                            }
                        }
                    }
                }
                separator()
                item("Settings", KeyCodeCombination(KeyCode.P, KeyCombination.CONTROL_DOWN)).apply {
                    graphic = FontIcon.of(Feather.SETTINGS)
                    action {
                        SettingsLauncher.open(settingsController)
                    }
                }
                separator()
                item("Change session", KeyCodeCombination(KeyCode.S, KeyCombination.SHIFT_DOWN)) {
                    graphic = FontIcon.of(Feather.LINK_2)
                    action {
                        find<SessionFragment>().openModal()
                    }
                }
                item("Certificates & trust…") {
                    graphic = FontIcon.of(Feather.SHIELD)
                    action {
                        find<CertificatesFragment>().openModal(resizable = true)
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
                val settings = widgetsController.currentSettings

                checkmenuitem(
                    "Navigation sidebar",
                    KeyCodeCombination(KeyCode.B, KeyCombination.CONTROL_DOWN),
                ).bind(settings.visibleSidebarProperty)
                checkmenuitem(
                    "Status bar", KeyCodeCombination(KeyCode.F8)
                ).bind(settings.visibleStatusBarPanelProperty)

                separator()

                menu("Appearance") {
                    val themeItems = linkedMapOf<String, RadioMenuItem>()
                    menu("Theme") {
                        val themeGroup = ToggleGroup()
                        AppThemeManager.THEMES.forEach { option ->
                            themeItems[option.id] = radiomenuitem(option.label, themeGroup).apply {
                                isSelected = settings.theme == option.id
                                setOnAction {
                                    settings.theme = option.id
                                    settings.darkMode = option.dark
                                }
                            }
                        }
                    }
                    settings.themeProperty.addListener { _, _, theme ->
                        themeItems.forEach { (id, item) -> item.isSelected = id == theme }
                    }
                    separator()
                    val minSize = AppThemeManager.MIN_FONT_SIZE
                    val maxSize = AppThemeManager.MAX_FONT_SIZE
                    item("Larger text").apply {
                        disableProperty().bind(
                            Bindings.createBooleanBinding(
                                { settings.fontSize >= maxSize },
                                settings.fontSizeProperty,
                            )
                        )
                        setOnAction { settings.fontSize = (settings.fontSize + 1).coerceAtMost(maxSize) }
                    }
                    item("Smaller text").apply {
                        disableProperty().bind(
                            Bindings.createBooleanBinding(
                                { settings.fontSize <= minSize },
                                settings.fontSizeProperty,
                            )
                        )
                        setOnAction { settings.fontSize = (settings.fontSize - 1).coerceAtLeast(minSize) }
                    }
                    item("Reset text size").apply {
                        disableProperty().bind(
                            Bindings.createBooleanBinding(
                                { settings.fontSize == AppThemeManager.DEFAULT_FONT_SIZE },
                                settings.fontSizeProperty,
                            )
                        )
                        setOnAction { settings.fontSize = AppThemeManager.DEFAULT_FONT_SIZE }
                    }
                }
            }
            menu("Help") {
                item("Keyboard shortcuts", KeyCodeCombination(KeyCode.F1)).apply {
                    graphic = FontIcon.of(Feather.COMMAND)
                    action {
                        find<ShortcutsFragment>().openModal()
                    }
                }
                separator()
                item("Check for updates").apply {
                    graphic = FontIcon.of(Feather.REFRESH_CCW)
                    action {
                        find<UpdateCheckFragment>().openModal()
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
                        find<AboutFragment>().openModal()
                    }
                }
            }
        }
        downloadActiveProperty.bind(running.greaterThan(0))
        actionBarController.queueProgress.let { flow ->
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