package me.vripper.gui.components.views

import atlantafx.base.theme.Styles
import javafx.beans.binding.Bindings
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.value.ObservableValue
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.*
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.controller.PostsTabController
import me.vripper.gui.controller.SettingsController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.*
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

enum class NavGroup(val label: String) {
    WORK("Work"),
    LIBRARY("Library"),
    MONITOR("Monitor"),
}

enum class MainPage(
    val id: String,
    val label: String,
    val icon: Feather,
    val group: NavGroup,
) {
    DOWNLOADS("download-tab", "Downloads", Feather.DOWNLOAD, NavGroup.WORK),
    THREADS("thread-tab", "Thread Library", Feather.FILE_TEXT, NavGroup.LIBRARY),
    SUBSCRIPTIONS("subscription-tab", "Subscriptions", Feather.RSS, NavGroup.LIBRARY),
    TASKS("task-tab", "Tasks", Feather.ACTIVITY, NavGroup.MONITOR),
    LOGS("log-tab", "Logs", Feather.DATABASE, NavGroup.MONITOR),
}

internal fun sidebarCountText(count: Number?): String =
    count?.toInt()?.takeIf { it > 0 }?.toString().orEmpty()

class MainView : View("Center view") {

    private val threadTableView: ThreadTableView by inject()
    private val subscriptionTableView: SubscriptionTableView by inject()
    private val logTableView: LogTableView by inject()
    private val taskTableView: TaskTableView by inject()
    private val postsView: PostsView by inject()
    private val postsController: PostsTabController by inject()
    private val settingsController: SettingsController by inject()
    private val widgetsController: WidgetsController by inject()

    val activePageProperty = SimpleObjectProperty(MainPage.DOWNLOADS)
    var activePage: MainPage by activePageProperty

    private val contentStack = StackPane()
    private val navGroup = ToggleGroup()
    private val pages = linkedMapOf(
        MainPage.DOWNLOADS to postsView,
        MainPage.THREADS to threadTableView,
        MainPage.SUBSCRIPTIONS to subscriptionTableView,
        MainPage.TASKS to taskTableView,
        MainPage.LOGS to logTableView,
    )
    private val navButtons = linkedMapOf<MainPage, ToggleButton>()
    private var syncingNavigation = false
    private var shortcutScene: Scene? = null
    private lateinit var sidebar: VBox

    override val root = BorderPane().apply {
        sidebar = buildSidebar()
        left = sidebar
        center = contentStack
        style = "-fx-background-color: -color-bg-default;"
        maxWidth = Double.MAX_VALUE
        maxHeight = Double.MAX_VALUE
        // MainView is placed in AppView's VBox; without this it only takes its preferred height.
        VBox.setVgrow(this, Priority.ALWAYS)
    }

    init {
        val settings = widgetsController.currentSettings
        applySidebarVisibility(settings.visibleSidebar)
        settings.visibleSidebarProperty.onChange { applySidebarVisibility(it) }
        pages.forEach { (page, view) ->
            val node = view.root
            node.id = page.id
            contentStack.children.add(node)
        }
        navGroup.selectedToggleProperty().addListener { _, _, selected ->
            // Clicking the active ToggleButton would deselect it; keep one page selected.
            if (!syncingNavigation && selected == null) {
                navButtons[activePage]?.isSelected = true
            }
        }
        activePageProperty.addListener { _, _, page ->
            showPage(page ?: MainPage.DOWNLOADS)
        }
        showPage(activePage)
        root.sceneProperty().onChange { scene ->
            if (scene != null) installSceneShortcuts(scene)
        }
    }

    private fun installSceneShortcuts(scene: Scene) {
        if (shortcutScene === scene) return
        shortcutScene = scene
        // F7 is global and page-aware rather than a View-menu entry: it toggles
        // the active workspace's inspector and matches the in-page toggle
        // tooltip on every page.
        scene.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
            // The scene outlives session switches/replacements; ignore the
            // filter while this MainView is detached so it cannot double-toggle.
            if (root.scene !== scene) return@addEventFilter
            if (event.code == KeyCode.F7 && !event.isConsumed) {
                toggleActiveDetailsPanel()
                event.consume()
            }
        }
    }

    private fun toggleActiveDetailsPanel() {
        val settings = widgetsController.currentSettings
        when (activePage) {
            MainPage.DOWNLOADS -> settings.visibleInfoPanel = !settings.visibleInfoPanel
            MainPage.THREADS -> settings.visibleThreadDetailsPanel = !settings.visibleThreadDetailsPanel
            MainPage.SUBSCRIPTIONS ->
                settings.visibleSubscriptionDetailsPanel = !settings.visibleSubscriptionDetailsPanel

            MainPage.TASKS -> settings.visibleTaskDetailsPanel = !settings.visibleTaskDetailsPanel
            MainPage.LOGS -> settings.visibleLogDetailsPanel = !settings.visibleLogDetailsPanel
        }
    }

    fun navigateTo(pageId: String): Boolean {
        val page = MainPage.entries.firstOrNull { it.id == pageId } ?: return false
        activePage = page
        return true
    }

    fun isActive(pageId: String): Boolean = activePage.id == pageId

    private fun showPage(page: MainPage) {
        syncingNavigation = true
        try {
            pages.forEach { (candidate, view) ->
                val visible = candidate == page
                view.root.isVisible = visible
                view.root.isManaged = visible
            }
            navButtons[page]?.let {
                if (!it.isSelected) it.isSelected = true
            }
        } finally {
            syncingNavigation = false
        }
    }

    private fun applySidebarVisibility(visible: Boolean) {
        root.left = if (visible) sidebar else null
    }

    private fun buildSidebar(): VBox = VBox().apply {
        prefWidth = SIDEBAR_WIDTH
        minWidth = SIDEBAR_WIDTH
        maxWidth = SIDEBAR_WIDTH
        maxHeight = Double.MAX_VALUE
        addClass(Styles.BG_SUBTLE, "vripper-sidebar")
        children.add(buildBrand())

        NavGroup.entries.forEach { group ->
            children.add(Label(group.label.uppercase()).apply {
                addClass(Typography.OVERLINE, Styles.TEXT_MUTED, "vripper-nav-group-label")
            })
            MainPage.entries.filter { it.group == group }.forEach { page ->
                children.add(buildNavButton(page).also {
                    VBox.setMargin(it, Insets(0.0, 8.0, 2.0, 8.0))
                })
            }
        }

        children.add(Region().apply { VBox.setVgrow(this, Priority.ALWAYS) })

        children.add(
            Button(
                "Settings",
                iconGraphic(FontIcon.of(Feather.SETTINGS).apply {
                    styleClass.add("vripper-icon-nav")
                }),
            ).apply {
                maxWidth = Double.MAX_VALUE
                alignment = Pos.CENTER_LEFT
                contentDisplay = ContentDisplay.LEFT
                graphicTextGap = 10.0
                addClass(Styles.FLAT, "vripper-sidebar-settings")
                tooltip("Open settings [Ctrl+P]")
                setOnAction { SettingsLauncher.open(settingsController) }
            }
        )
        VBox.setMargin(children.last(), Insets(0.0, 8.0, 10.0, 8.0))
    }

    private fun buildBrand(): HBox = HBox(9.0).apply {
        alignment = Pos.CENTER_LEFT
        padding = Insets(12.0, 12.0, 10.0, 12.0)
        children.add(ImageView(Image("icons/32x32.png")).apply {
            fitWidth = 24.0
            fitHeight = 24.0
            isPreserveRatio = true
        })
        children.add(VBox(0.0).apply {
            children.add(Label("VRipper").apply {
                addClass(Typography.HEADING)
            })
            children.add(Label("Desktop").apply {
                addClass(Typography.META, Styles.TEXT_MUTED)
            })
        })
    }

    private fun buildNavButton(page: MainPage): ToggleButton {
        val icon = FontIcon.of(page.icon).apply { styleClass.add("vripper-icon-nav") }
        val label = Label(page.label).apply {
            graphic = iconGraphic(icon)
            graphicTextGap = 9.0
            contentDisplay = ContentDisplay.LEFT
            maxWidth = Double.MAX_VALUE
            addClass("vripper-nav-title")
        }
        val countLabel = Label().apply {
            addClass(
                Typography.CAPTION,
                Typography.WEIGHT_SEMIBOLD,
                Styles.TEXT_MUTED,
                "vripper-nav-count",
            )
            textProperty().bind(navCountBinding(page))
            visibleProperty().bind(textProperty().isNotEmpty)
            managedProperty().bind(visibleProperty())
        }
        if (page == MainPage.DOWNLOADS) {
            val active = Bindings.createBooleanBinding(
                { postsController.summary.activePosts > 0 },
                postsController.summaryProperty,
            )
            active.addListener { _, _, hot -> applyCountStyle(countLabel, hot) }
            applyCountStyle(countLabel, active.get())
        }
        val content = HBox(8.0, label, Region().apply { HBox.setHgrow(this, Priority.ALWAYS) }, countLabel).apply {
            alignment = Pos.CENTER_LEFT
            prefWidth = SIDEBAR_WIDTH - 36.0
        }

        val button = ToggleButton().apply {
            userData = page
            graphic = content
            contentDisplay = ContentDisplay.GRAPHIC_ONLY
            maxWidth = Double.MAX_VALUE
            alignment = Pos.CENTER_LEFT
            addClass(Styles.FLAT, "vripper-nav-item")
            toggleGroup = navGroup
            tooltip("Open ${page.label}")
        }
        navButtons[page] = button
        button.selectedProperty().addListener { _, _, selected ->
            syncNavWeight(button, selected)
            if (!syncingNavigation && selected) {
                activePage = page
            }
        }
        syncNavWeight(button, false)
        return button
    }

    private fun navCountBinding(page: MainPage): ObservableValue<String> =
        when (page) {
            MainPage.DOWNLOADS -> Bindings.createStringBinding(
                { sidebarCountText(postsController.summary.activePosts) },
                postsController.summaryProperty,
            )

            MainPage.THREADS -> countBinding(threadTableView.totalCountProperty)
            MainPage.SUBSCRIPTIONS -> countBinding(subscriptionTableView.totalCountProperty)
            MainPage.TASKS -> countBinding(taskTableView.totalCountProperty)
            MainPage.LOGS -> countBinding(logTableView.totalCountProperty)
        }

    private fun countBinding(count: ObservableValue<Number>): ObservableValue<String> =
        Bindings.createStringBinding({ sidebarCountText(count.value) }, count)

    private fun applyCountStyle(label: Label, hot: Boolean) {
        if (hot) {
            if (!label.styleClass.contains(HOT_COUNT_CLASS)) label.styleClass.add(HOT_COUNT_CLASS)
        } else {
            label.styleClass.remove(HOT_COUNT_CLASS)
        }
    }

    /**
     * Selected/hover colours and icon tint live in controls.css; only the
     * semantic bold typography role is toggled here.
     */
    private fun syncNavWeight(button: ToggleButton, selected: Boolean) {
        val content = button.graphic as? HBox ?: return
        val label = content.children.firstOrNull() as? Label ?: return
        label.styleClass.remove(Typography.WEIGHT_BOLD)
        if (selected) label.styleClass.add(Typography.WEIGHT_BOLD)
    }

    private companion object {
        const val SIDEBAR_WIDTH = 216.0
        const val HOT_COUNT_CLASS = "vripper-nav-count-hot"
    }
}
