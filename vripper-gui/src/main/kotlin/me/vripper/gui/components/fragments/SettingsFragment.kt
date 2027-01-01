package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.beans.property.Property
import javafx.beans.property.SimpleStringProperty
import javafx.beans.value.ChangeListener
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import kotlinx.coroutines.*
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointResult
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.components.tableSearchBox
import me.vripper.gui.controller.SettingsController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.*
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.gui.utils.ImageCacheManager
import me.vripper.gui.utils.Typography
import me.vripper.gui.utils.WidgetSettings
import me.vripper.model.*
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

class SettingsFragment : Fragment("Settings") {

    val downloadSettings: DownloadSettings by param()
    val connectionSettings: ConnectionSettings by param()
    val viperSettings: ViperSettings by param()
    val systemSettings: SystemSettings by param()
    val automationSettings: AutomationSettings by param()
    val hostSettings: Map<String, Map<String, String>> by param()
    private val settingsController: SettingsController by inject()
    private val widgetsController: WidgetsController by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private enum class SectionId {
        APPEARANCE, VIEWING, DOWNLOADS, CONNECTION, SYSTEM, AUTOMATION, VIPER, HOSTS
    }

    private enum class SettingsScope { DEVICE, SERVER }

    private data class SettingsSection(
        val id: SectionId,
        val title: String,
        val icon: Feather,
        val scope: SettingsScope,
        val description: String,
        val keywords: String,
        var fragment: Fragment,
    ) {
        val searchText: String
            get() = "$title $description $keywords".lowercase()
    }

    private fun createFragment(id: SectionId): Fragment = when (id) {
        SectionId.APPEARANCE -> find<AppearanceSettingsFragment>()
        SectionId.VIEWING -> find<ViewingSettingsFragment>()
        SectionId.DOWNLOADS -> find<DownloadSettingsFragment>(mapOf(DownloadSettingsFragment::downloadSettings to downloadSettings))
        SectionId.CONNECTION -> find<ConnectionSettingsFragment>(mapOf(ConnectionSettingsFragment::connectionSettings to connectionSettings))
        SectionId.SYSTEM -> find<SystemSettingsFragment>(mapOf(SystemSettingsFragment::systemSettings to systemSettings))
        SectionId.AUTOMATION -> find<AutomationSettingsFragment>(mapOf(AutomationSettingsFragment::automationSettings to automationSettings))
        SectionId.VIPER -> find<ViperSettingsFragment>(mapOf(ViperSettingsFragment::viperSettings to viperSettings))
        SectionId.HOSTS -> find<HostSettingsFragment>(mapOf(HostSettingsFragment::hostSettings to hostSettings))
    }

    private fun buildSection(
        id: SectionId,
        title: String,
        icon: Feather,
        scope: SettingsScope,
        description: String,
        keywords: String,
    ): SettingsSection = SettingsSection(
        id, title, icon, scope, description, keywords, createFragment(id)
    )

    private val sections = listOf(
        buildSection(
            SectionId.APPEARANCE, "Appearance", Feather.SUN, SettingsScope.DEVICE,
            "Theme, accent color and typography for this device.",
            "theme dark light accent color font typography family size",
        ),
        buildSection(
            SectionId.VIEWING, "Viewing", Feather.EYE, SettingsScope.DEVICE,
            "Post window geometry, single-image viewer behavior and caches.",
            "post window reset position size geometry wheel zoom fade cache preload animation",
        ),
        buildSection(
            SectionId.DOWNLOADS, "Downloads", Feather.FOLDER, SettingsScope.SERVER,
            "Storage location, queue behavior and folder organization.",
            "path folder storage auto start queue threshold clear finished organization order post id extension lowercase",
        ),
        buildSection(
            SectionId.CONNECTION, "Connection", Feather.ACTIVITY, SettingsScope.SERVER,
            "Download concurrency, timeouts, retries and proxy routing.",
            "concurrent threads timeout attempts retry proxy http socks host port reliability",
        ),
        buildSection(
            SectionId.SYSTEM, "System", Feather.CLIPBOARD, SettingsScope.SERVER,
            "Temporary storage, logging and clipboard monitoring.",
            "temp path logging log level entries clipboard monitoring polling rate",
        ),
        buildSection(
            SectionId.AUTOMATION, "Automation", Feather.PLAY, SettingsScope.SERVER,
            "Post-processing compression, trigger action and attribute tokens.",
            "compress automation mode review required fields action move webhook script attributes placeholders",
        ),
        buildSection(
            SectionId.VIPER, "Viper", Feather.LINK_2, SettingsScope.SERVER,
            "Forum endpoint, account sign-in and background watchers.",
            "domain host rate limit fetch metadata login username password likes watcher subscriptions interval",
        ),
        buildSection(
            SectionId.HOSTS, "Hosts", Feather.IMAGE, SettingsScope.SERVER,
            "Per-host download overrides supplied by the server.",
            "host settings overrides per host",
        ),
    )

    private fun <T : Fragment> fragmentOf(id: SectionId): T =
        sections.first { it.id == id }.fragment as T

    private val appearanceSettingsFragment get() = fragmentOf<AppearanceSettingsFragment>(SectionId.APPEARANCE)
    private val viewingSettingsFragment get() = fragmentOf<ViewingSettingsFragment>(SectionId.VIEWING)
    private val downloadSettingsFragment get() = fragmentOf<DownloadSettingsFragment>(SectionId.DOWNLOADS)
    private val connectionSettingsFragment get() = fragmentOf<ConnectionSettingsFragment>(SectionId.CONNECTION)
    private val systemSettingsFragment get() = fragmentOf<SystemSettingsFragment>(SectionId.SYSTEM)
    private val automationSettingsFragment get() = fragmentOf<AutomationSettingsFragment>(SectionId.AUTOMATION)
    private val viperSettingsFragment get() = fragmentOf<ViperSettingsFragment>(SectionId.VIPER)
    private val hostSettingsFragment get() = fragmentOf<HostSettingsFragment>(SectionId.HOSTS)

    private var sectionTitle: Label? = null
    private var sectionDescription: Label? = null
    private var sectionHost: StackPane? = null
    private var dirtyDot: Region? = null
    private var dirtyLabel: Label? = null
    private var resetButton: Button? = null
    private var saveButton: Button? = null
    private val queryProperty = SimpleStringProperty("")
    private val navButtons = mutableMapOf<SectionId, ToggleButton>()
    private val navDots = mutableMapOf<SectionId, Region>()
    private val groupHeaders = mutableMapOf<SettingsScope, Pair<Label, List<SettingsSection>>>()
    private val snapshots = mutableMapOf<SectionId, Map<Property<*>, Any?>>()
    private val sectionListeners =
        mutableMapOf<SectionId, MutableList<Pair<Property<*>, ChangeListener<Any?>>>>()
    private var activeSection: SettingsSection? = null
    private var showingPlaceholder = false
    private var completedSuccessfully = false
    private var reverted = false

    override val root = borderpane {
        prefWidth = 940.0
        prefHeight = 620.0
        minWidth = 780.0
        minHeight = 480.0
        styleClass.add("vripper-settings-dialog")

        left = buildSidebar()
        center = buildContent()
        bottom = buildFooter()
    }

    init {
        initializeSnapshots()
        selectSection(sections.first())
    }

    private fun buildSidebar(): Region {
        val group = ToggleGroup()
        return VBox(2.0).apply {
            styleClass.add("vripper-settings-side")
            prefWidth = 214.0
            minWidth = 190.0
            maxWidth = 240.0

            val glyph = StackPane(FontIcon.of(Feather.SLIDERS).apply {
                styleClass.add("vripper-icon-nav")
            }).apply {
                styleClass.add("vripper-settings-side-glyph")
            }
            val brand = VBox(
                Label("Settings").apply { addClass(Typography.ITEM_TITLE) },
                Label("VRipper").apply { addClass(Typography.CAPTION, Styles.TEXT_MUTED) },
            ).apply { spacing = 0.0 }
            children.add(HBox(9.0, glyph, brand).apply {
                alignment = Pos.CENTER_LEFT
                styleClass.add("vripper-settings-side-head")
            })

            val localSession = widgetsController.currentSettings.localSession
            listOf(
                "This device" to SettingsScope.DEVICE,
                (if (localSession) "Application" else "Server") to SettingsScope.SERVER,
            ).forEach { (label, scope) ->
                val items = sections.filter { it.scope == scope }
                val header = Label(label).apply {
                    addClass(Typography.OVERLINE, "vripper-settings-nav-group")
                }
                children.add(header)
                groupHeaders[scope] = header to items
                items.forEach { section ->
                    val dot = Region().apply {
                        styleClass.add("vripper-settings-dirty-dot")
                        isVisible = false
                    }
                    navDots[section.id] = dot
                    val row = HBox(9.0).apply {
                        alignment = Pos.CENTER_LEFT
                        children.add(FontIcon.of(section.icon).apply {
                            styleClass.add("vripper-icon-nav")
                        })
                        children.add(Label(section.title))
                        children.add(Region().apply { HBox.setHgrow(this, Priority.ALWAYS) })
                        children.add(dot)
                    }
                    val button = ToggleButton().apply {
                        toggleGroup = group
                        graphic = row
                        contentDisplay = ContentDisplay.GRAPHIC_ONLY
                        alignment = Pos.CENTER_LEFT
                        maxWidth = Double.MAX_VALUE
                        styleClass.add("vripper-settings-nav-item")
                        setOnAction {
                            isSelected = true
                            showingPlaceholder = false
                            selectSection(section)
                        }
                    }
                    navButtons[section.id] = button
                    children.add(button)
                }
                if (scope == SettingsScope.DEVICE) {
                    children.add(Region().apply { VBox.setMargin(this, Insets(6.0, 0.0, 6.0, 0.0)) })
                }
            }

            children.add(Region().apply { VBox.setVgrow(this, Priority.ALWAYS) })

            val foot = VBox(3.0).apply {
                styleClass.add("vripper-settings-side-foot")
                children.add(Label("This device").apply {
                    addClass(Typography.META, Typography.WEIGHT_SEMIBOLD, Styles.TEXT_MUTED)
                })
                val note = if (localSession) {
                    "preferences stay local. Application settings are saved on this computer when you save."
                } else {
                    "preferences stay local. Server changes are sent to the remote endpoint when you save."
                }
                children.add(Label(note).apply {
                    addClass(Typography.CAPTION, Styles.TEXT_MUTED)
                    isWrapText = true
                    maxWidth = Double.MAX_VALUE
                })
            }
            children.add(foot)
        }
    }

    private fun buildContent(): Region {
        val title = Label().apply { addClass(Typography.PAGE_TITLE) }
        val description = Label().apply {
            addClass(Typography.META, Styles.TEXT_MUTED)
            isWrapText = true
        }
        sectionTitle = title
        sectionDescription = description
        val titles = VBox(3.0, title, description).apply {
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        val search = tableSearchBox(
            queryProperty,
            "Search settings…",
            "Search settings by section, option or keyword",
        )
        val head = HBox(14.0, titles, search).apply {
            alignment = Pos.TOP_LEFT
            styleClass.add("vripper-settings-head")
        }

        val host = StackPane().apply {
            alignment = Pos.TOP_LEFT
            styleClass.add("vripper-settings-content")
        }
        sectionHost = host
        val scroll = ScrollPane(host).apply {
            isFitToWidth = true
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            style = "-fx-background-color: transparent; -fx-border-width: 0;"
            styleClass.add("vripper-settings-scroll")
        }
        VBox.setVgrow(scroll, Priority.ALWAYS)
        queryProperty.onChange { applySearch() }
        return VBox(head, scroll).apply {
            VBox.setVgrow(scroll, Priority.ALWAYS)
        }
    }

    private fun buildFooter(): Region {
        val dot = Region().apply {
            styleClass.add("vripper-settings-dirty-dot")
            isVisible = false
        }
        dirtyDot = dot
        val label = Label().apply { addClass(Typography.META) }
        dirtyLabel = label
        val dirtyBox = HBox(7.0, dot, label).apply { alignment = Pos.CENTER_LEFT }

        val reset = Button("Reset section").apply {
            graphic = iconGraphic(FontIcon.of(Feather.REFRESH_CCW))
            addClass(Styles.FLAT)
            setOnAction { resetActiveSection() }
        }
        resetButton = reset

        val cancel = Button("Cancel").apply {
            setOnAction { cancelAndClose() }
        }

        val save = Button("Save changes").apply {
            graphic = iconGraphic(FontIcon.of(Feather.SAVE))
            addClass(Styles.ACCENT)
            isDefaultButton = true
            setOnAction { saveChanges() }
        }
        saveButton = save

        return HBox(
            10.0,
            dirtyBox,
            reset,
            Region().apply { HBox.setHgrow(this, Priority.ALWAYS) },
            cancel,
            save
        ).apply {
            alignment = Pos.CENTER_LEFT
            maxWidth = Double.MAX_VALUE
            styleClass.add("vripper-settings-footer")
        }
    }

    private fun selectSection(section: SettingsSection) {
        activeSection = section
        showingPlaceholder = false
        sectionTitle?.text = section.title
        sectionDescription?.text = section.description
        sectionHost?.children?.setAll(section.fragment.root)
        navButtons[section.id]?.isSelected = true
        updateDirtyState()
    }

    private fun applySearch() {
        val raw = queryProperty.value.orEmpty().trim()
        val query = raw.lowercase()
        var firstVisible: SettingsSection? = null
        sections.forEach { section ->
            val matches = query.isEmpty() || section.searchText.contains(query)
            navButtons[section.id]?.apply {
                isVisible = matches
                isManaged = matches
            }
            if (matches && firstVisible == null) firstVisible = section
        }
        groupHeaders.forEach { (_, pair) ->
            val (header, items) = pair
            val anyVisible = items.any { navButtons[it.id]?.isVisible == true }
            header.isVisible = anyVisible
            header.isManaged = anyVisible
        }

        val target = firstVisible
        val host = sectionHost ?: return
        if (target == null) {
            showingPlaceholder = true
            host.children.setAll(Label("No settings match \"$raw\"").apply {
                addClass(Typography.META, Styles.TEXT_MUTED)
                styleClass.add("vripper-settings-empty")
            })
            return
        }
        val active = activeSection
        if (showingPlaceholder || active == null || navButtons[active.id]?.isVisible != true) {
            selectSection(target)
        } else {
            showingPlaceholder = false
        }
    }

    private fun saveChanges() {
        saveButton?.isDisable = true
        coroutineScope.launch {
            when (val result = settingsController.saveNewSettings(
                downloadSettingsFragment.downloadSettingsModel,
                connectionSettingsFragment.connectionSettingsModel,
                viperSettingsFragment.viperSettingsModel,
                systemSettingsFragment.systemSettingsModel,
                automationSettingsFragment.automationSettingsModel,
                hostSettingsFragment.hostSettingsModels
            )) {
                is EndpointResult.Success -> {
                    completedSuccessfully = true
                    runLater {
                        commitImageViewerSettings()
                        commitPostWindowSettings()
                        close()
                    }
                }

                is EndpointResult.Failure -> runLater {
                    updateDirtyState()
                    val title = if (result.error is EndpointFailure.Validation) {
                        "Invalid settings"
                    } else {
                        "Unable to save settings"
                    }
                    alert(Alert.AlertType.ERROR, title, GuiErrorReporter.message(result.error))
                }
            }
        }
    }

    private fun cancelAndClose() {
        revertAppearance()
        close()
    }

    override fun handleEscape(): Boolean {
        cancelAndClose()
        return true
    }

    private fun revertAppearance() {
        if (reverted || completedSuccessfully) return
        reverted = true
        val section = sections.first { it.id == SectionId.APPEARANCE }
        val snapshot = snapshots[section.id] ?: return
        if (isModified(snapshot)) {
            restore(snapshot)
            appearanceSettingsFragment.refreshFromSettings()
        }
    }

    private fun resetActiveSection() {
        val section = activeSection ?: return
        val snapshot = snapshots[section.id] ?: return
        if (section.id == SectionId.APPEARANCE) {
            restore(snapshot)
            appearanceSettingsFragment.refreshFromSettings()
            updateDirtyState()
            return
        }
        clearSectionListeners(section.id)
        val replacement = createFragment(section.id)
        section.fragment = replacement
        snapshots[section.id] = snapshotFor(section)
        registerSectionListeners(section)
        if (!showingPlaceholder) {
            sectionHost?.children?.setAll(replacement.root)
        }
        updateDirtyState()
    }

    private fun initializeSnapshots() {
        sections.forEach { section ->
            snapshots[section.id] = snapshotFor(section)
            registerSectionListeners(section)
        }
        updateDirtyState()
    }

    private fun snapshotFor(section: SettingsSection): Map<Property<*>, Any?> = when (section.id) {
        SectionId.APPEARANCE -> appearanceProperties().associateWith { it.value }
        SectionId.VIEWING -> capture(
            (section.fragment as ViewingSettingsFragment).postWindowSettingsModel,
            (section.fragment as ViewingSettingsFragment).imageViewerSettingsModel,
        )

        SectionId.DOWNLOADS -> capture((section.fragment as DownloadSettingsFragment).downloadSettingsModel)
        SectionId.CONNECTION -> capture((section.fragment as ConnectionSettingsFragment).connectionSettingsModel)
        SectionId.SYSTEM -> capture((section.fragment as SystemSettingsFragment).systemSettingsModel)
        SectionId.AUTOMATION -> capture((section.fragment as AutomationSettingsFragment).automationSettingsModel)
        SectionId.VIPER -> capture((section.fragment as ViperSettingsFragment).viperSettingsModel)
        SectionId.HOSTS -> capture((section.fragment as HostSettingsFragment).hostSettingsModels)
    }

    private fun appearanceProperties(): List<Property<*>> = listOf(
        widgetsController.currentSettings.themeProperty,
        widgetsController.currentSettings.darkModeProperty,
        widgetsController.currentSettings.accentColorProperty,
        widgetsController.currentSettings.fontFamilyProperty,
        widgetsController.currentSettings.fontSizeProperty,
    )

    private fun capture(vararg roots: Any): Map<Property<*>, Any?> {
        val result = linkedMapOf<Property<*>, Any?>()
        fun collect(model: Any) {
            var cls: Class<*>? = model.javaClass
            while (cls != null && cls != Any::class.java) {
                cls.declaredFields.forEach { field ->
                    if (field.name.endsWith("Property") &&
                        Property::class.java.isAssignableFrom(field.type)
                    ) {
                        field.isAccessible = true
                        val property = field.get(model) as? Property<*> ?: return@forEach
                        result[property] = property.value
                    }
                }
                cls = cls.superclass
            }
        }
        roots.forEach { root ->
            if (root is Iterable<*>) root.forEach { if (it != null) collect(it) } else collect(root)
        }
        return result
    }

    private fun restore(snapshot: Map<Property<*>, Any?>) {
        snapshot.forEach { (property, value) ->
            @Suppress("UNCHECKED_CAST")
            (property as Property<Any?>).value = value
        }
    }

    private fun isModified(snapshot: Map<Property<*>, Any?>): Boolean =
        snapshot.any { (property, initial) -> !sameValue(property.value, initial) }

    private fun sameValue(a: Any?, b: Any?): Boolean = when {
        a is Double && b is Double && a.isNaN() && b.isNaN() -> true
        a is Float && b is Float && a.isNaN() && b.isNaN() -> true
        else -> a == b
    }

    private fun registerSectionListeners(section: SettingsSection) {
        val snapshot = snapshots[section.id] ?: return
        val listeners = mutableListOf<Pair<Property<*>, ChangeListener<Any?>>>()
        snapshot.keys.forEach { property ->
            @Suppress("UNCHECKED_CAST")
            val anyProperty = property as Property<Any?>
            val listener = ChangeListener<Any?> { _, _, _ -> updateDirtyState() }
            anyProperty.addListener(listener)
            listeners += property to listener
        }
        sectionListeners[section.id] = listeners
    }

    private fun clearSectionListeners(sectionId: SectionId) {
        sectionListeners.remove(sectionId)?.forEach { (property, listener) ->
            @Suppress("UNCHECKED_CAST")
            (property as Property<Any?>).removeListener(listener)
        }
    }

    private fun clearAllListeners() {
        sectionListeners.keys.toList().forEach(::clearSectionListeners)
    }

    private fun updateDirtyState() {
        val save = saveButton ?: return
        val reset = resetButton ?: return
        val dot = dirtyDot ?: return
        val label = dirtyLabel ?: return
        val dirtySections = sections.filter { section ->
            snapshots[section.id]?.let(::isModified) == true
        }
        val dirtyIds = dirtySections.mapTo(mutableSetOf()) { it.id }
        sections.forEach { section ->
            navDots[section.id]?.isVisible = section.id in dirtyIds
        }
        val activeDirty = activeSection?.id in dirtyIds
        reset.isDisable = !activeDirty
        save.isDisable = dirtySections.isEmpty()
        if (dirtySections.isEmpty()) {
            dot.isVisible = false
            label.text = "No unsaved changes"
        } else {
            dot.isVisible = true
            val names = dirtySections.take(2).joinToString(", ") { it.title } +
                    if (dirtySections.size > 2) " +${dirtySections.size - 2}" else ""
            val suffix = if (dirtySections.size == 1) "" else "s"
            label.text = "${dirtySections.size} unsaved change$suffix · $names"
        }
    }

    private fun commitImageViewerSettings() {
        val staged = viewingSettingsFragment.imageViewerSettingsModel
        val target = widgetsController.currentSettings.imageViewerSettingsModel
        target.decodedCacheMb = staged.decodedCacheMb
        target.bytePreloadRadius = staged.bytePreloadRadius
        target.bytePreloadConcurrency = staged.bytePreloadConcurrency
        target.decodePreloadConcurrency = staged.decodePreloadConcurrency
        target.diskCacheMb = staged.diskCacheMb
        target.fadeAnimation = staged.fadeAnimation
        target.wheelBehavior = staged.wheelBehavior
        WidgetSettings.update(widgetsController.currentSettings)
        DecodedCacheBudget.updateLimit(staged.decodedCacheMb)
        ImageCacheManager.resize(staged.diskCacheMb.toLong() * 1024 * 1024)
    }

    private fun commitPostWindowSettings() {
        if (!viewingSettingsFragment.resetPostWindowGeometryRequested) return
        val staged = viewingSettingsFragment.postWindowSettingsModel
        val target = widgetsController.currentSettings.workspaceSettingsModel
        target.detailsPanelDividerPosition = staged.detailsPanelDividerPosition
        target.windowWidth = staged.windowWidth
        target.windowHeight = staged.windowHeight
        target.windowX = staged.windowX
        target.windowY = staged.windowY
        target.windowMaximized = staged.windowMaximized
        WidgetSettings.update(widgetsController.currentSettings)
    }

    override fun onUndock() {
        if (!completedSuccessfully) revertAppearance()
        clearAllListeners()
        coroutineScope.cancel()
    }
}
