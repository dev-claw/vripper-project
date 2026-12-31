package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import javafx.geometry.Pos
import javafx.scene.control.ScrollPane
import javafx.scene.layout.HBox
import javafx.scene.layout.Priority
import javafx.scene.layout.Region
import javafx.scene.layout.VBox
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.fx.*
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/**
 * Read-only reference for the application's real keyboard shortcuts. Menu
 * accelerators are global; view shortcuts apply when their workspace has focus.
 */
class ShortcutsFragment : Fragment("Keyboard shortcuts") {

    override val root = vbox {
        add(buildHero())
        add(buildContent())
        add(buildFooter())
    }

    override fun onBeforeShow() {
        super.onBeforeShow()
        // Size the stage before openModal() centers it on the owner.
        currentStage?.apply {
            minWidth = 640.0
            minHeight = 520.0
            width = 840.0
            height = 700.0
        }
    }

    private fun buildHero(): HBox = hbox(14.0) {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-shortcuts-hero")
        stackpane {
            styleClass.add("vripper-shortcuts-hero-icon")
            add(
                iconGraphic(
                    FontIcon.of(Feather.COMMAND).apply {
                        iconSize = AppThemeManager.scaledIconSize(20.0)
                    }
                )
            )
        }
        vbox(2.0) {
            HBox.setHgrow(this, Priority.ALWAYS)
            label("Keyboard shortcuts") {
                addClass(Typography.PAGE_TITLE)
            }
            label("Every shortcut in VRipper. Menu shortcuts work anywhere; view shortcuts need focus in that view.") {
                addClass(Typography.SECONDARY, Styles.TEXT_MUTED)
                isWrapText = true
            }
        }
    }

    private fun buildContent(): ScrollPane {
        val content = vbox(12.0) {
            styleClass.add("vripper-settings-content")
            add(
                sectionCard(
                    "Menus & app",
                    "Menu accelerators work from anywhere in the main window.",
                    listOf(
                        "Add links" to listOf("Ctrl+L"),
                        "Start all" to listOf("Ctrl+S"),
                        "Stop all" to listOf("Ctrl+Q"),
                        "Clear finished posts" to listOf("Ctrl+Delete"),
                        "Settings" to listOf("Ctrl+P"),
                        "Change session" to listOf("Shift+S"),
                        "Exit" to listOf("Ctrl+X"),
                        "Navigation sidebar" to listOf("Ctrl+B"),
                        "Status bar" to listOf("F8"),
                        "Toggle details panel" to listOf("F7"),
                        "Keyboard shortcuts" to listOf("F1"),
                        "Focus menu bar (Windows · Linux)" to listOf("F10", "Alt"),
                        "Focus menu bar (macOS)" to listOf("Ctrl+F10"),
                    ),
                )
            )
            add(
                sectionCard(
                    "Downloads",
                    "Shortcuts for the table, list and grid views.",
                    listOf(
                        "Remove selected posts" to listOf("Delete"),
                    ),
                )
            )
            add(
                sectionCard(
                    "Thread Library & Subscriptions",
                    "Shortcuts for the shared thread workspace and post picker.",
                    listOf(
                        "Open selected thread's posts" to listOf("Enter"),
                        "Remove selected threads" to listOf("Delete"),
                        "Download selected posts (post picker)" to listOf("Enter"),
                        "Close post picker" to listOf("Esc"),
                    ),
                )
            )
            add(
                sectionCard(
                    "Tasks & Logs",
                    "Shortcuts for task and log rows.",
                    listOf(
                        "Open task or log details" to listOf("Enter"),
                        "Dismiss selected tasks" to listOf("Delete"),
                        "Stop following live logs" to listOf("↑", "PgUp", "Home"),
                    ),
                )
            )
            add(
                sectionCard(
                    "Post window & Viewer",
                    "Photos is the thumbnail grid; Viewer is the single-image view.",
                    listOf(
                        "Previous / next image or tile" to listOf("←", "→"),
                        "First / last image or tile" to listOf("Home", "End"),
                        "Zoom in / out (Viewer) · larger / smaller tiles (Photos)" to listOf("+", "−"),
                        "Fit image (Viewer) / reset tile size (Photos)" to listOf("0"),
                        "Open selected image (Photos)" to listOf("Enter"),
                        "Focus search (Photos)" to listOf("/"),
                        "Toggle info panel (Viewer)" to listOf("I"),
                        "Toggle fullscreen (Viewer)" to listOf("F11"),
                        "Exit fullscreen, close info panel, then close window" to listOf("Esc"),
                    ),
                )
            )
            add(
                sectionCard(
                    "Dialogs & inline rename",
                    "Shortcuts inside dialogs and the folder-name editor.",
                    listOf(
                        "Start scan (Add links)" to listOf("Ctrl+Enter"),
                        "Save folder name (inline rename)" to listOf("Enter"),
                        "Cancel rename / close dialog" to listOf("Esc"),
                    ),
                )
            )
        }
        return scrollpane(fitToWidth = true) {
            hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
            vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
            styleClass.add("vripper-settings-scroll")
            this.content = content
            VBox.setVgrow(this, Priority.ALWAYS)
        }
    }

    private fun buildFooter(): HBox = hbox(12.0) {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-shortcuts-footer")
        label("Esc closes") {
            addClass(Typography.CAPTION, Styles.TEXT_MUTED)
        }
        spacer()
        button("Close") {
            addClass(Styles.ACCENT)
            isDefaultButton = true
            action { close() }
        }
    }

    private fun sectionCard(
        title: String,
        subtitle: String,
        rows: List<Pair<String, List<String>>>,
    ): VBox = vbox(9.0) {
        styleClass.add("vripper-settings-card")
        maxWidth = Double.MAX_VALUE
        vbox(2.0) {
            label(title) {
                addClass(Typography.HEADING)
                isWrapText = true
            }
            label(subtitle) {
                addClass(Typography.META, Styles.TEXT_MUTED)
                isWrapText = true
            }
        }
        rows.forEachIndexed { index, (description, keys) ->
            add(shortcutRow(description, keys, last = index == rows.lastIndex))
        }
    }

    private fun shortcutRow(
        description: String,
        keys: List<String>,
        last: Boolean,
    ): HBox = hbox(12.0) {
        alignment = Pos.CENTER_LEFT
        styleClass.add("vripper-shortcuts-row")
        if (last) styleClass.add("vripper-shortcuts-row-last")
        label(description) {
            addClass(Typography.SECONDARY)
            isWrapText = true
            maxWidth = Double.MAX_VALUE
            HBox.setHgrow(this, Priority.ALWAYS)
        }
        hbox(4.0) {
            alignment = Pos.CENTER_RIGHT
            keys.forEach { key ->
                label(key) {
                    addClass(Typography.CAPTION, Typography.MONO, "vripper-kbd")
                    minWidth = Region.USE_PREF_SIZE
                }
            }
        }
    }
}
