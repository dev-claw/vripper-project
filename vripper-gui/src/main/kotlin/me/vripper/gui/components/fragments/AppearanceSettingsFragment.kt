package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import atlantafx.base.util.IntegerStringConverter
import javafx.collections.FXCollections
import javafx.geometry.Pos
import javafx.scene.control.Button
import javafx.scene.control.ColorPicker
import javafx.scene.control.ComboBox
import javafx.scene.control.Label
import javafx.scene.control.Spinner
import javafx.scene.layout.HBox
import javafx.scene.layout.Region
import javafx.scene.paint.Color
import javafx.scene.text.Font
import javafx.util.StringConverter
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.Typography
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import me.vripper.gui.fx.*
import java.util.Locale
import kotlin.math.roundToInt

class AppearanceSettingsFragment : Fragment("Appearance") {

    private val widgetsController: WidgetsController by inject()
    private val settings get() = widgetsController.currentSettings

    private val themeOptions = AppThemeManager.THEMES

    private val accentPresets = listOf(
        "#007aff" to "Blue",
        "#8250df" to "Purple",
        "#bf3989" to "Pink",
        "#c4432b" to "Coral",
        "#1a7f37" to "Green",
        "#bc4c00" to "Orange",
    )

    private lateinit var themeSelector: ComboBox<AppThemeManager.ThemeOption>
    private lateinit var accentPicker: ColorPicker
    private lateinit var fontFamilySelector: ComboBox<String>
    private lateinit var fontSizeSelector: Spinner<Int>
    private val accentSwatchButtons = mutableListOf<Pair<String, Button>>()
    private var syncing = false

    override val root = vbox {}

    init {
        with(root) {
            form {
                fieldset("Theme", "Window chrome and base palette") {
                    field("Color theme", "Selects the light or dark variant of the interface.") {
                        add(buildThemeSelector())
                    }
                    field("Accent color", "Used for selected rows, primary buttons and focus rings.") {
                        add(buildAccentSelector())
                    }
                }
                fieldset("Typography", "Applies to every screen and table") {
                    field("Font family", "Choose any installed family, or keep the platform default.") {
                        add(buildFontFamilySelector())
                    }
                    field("Font size", "Base size (8–28). Tables, lists and dialogs scale in relative steps.") {
                        add(buildFontSizeSelector())
                    }
                }
            }
        }
    }

    /** Re-syncs the controls after the dialog restores a cancelled / reset Appearance. */
    fun refreshFromSettings() {
        syncing = true
        themeSelector.value = themeOptions.firstOrNull { it.id == settings.theme } ?: themeOptions.first()
        accentPicker.value = settings.accentColor
            .takeIf { it.isNotBlank() }
            ?.let { runCatching { Color.web(it) }.getOrNull() }
            ?: Color.web("#007aff")
        fontFamilySelector.value = settings.fontFamily
            .takeIf { it.isNotBlank() && it in fontFamilySelector.items }
            ?: DEFAULT_FONT_FAMILY
        fontSizeSelector.valueFactory.value =
            settings.fontSize.coerceIn(AppThemeManager.MIN_FONT_SIZE, AppThemeManager.MAX_FONT_SIZE)
        syncing = false
        updateAccentSelection()
    }

    private fun buildThemeSelector(): ComboBox<AppThemeManager.ThemeOption> {
        val selector = ComboBox(FXCollections.observableArrayList(themeOptions))
        selector.converter = object : StringConverter<AppThemeManager.ThemeOption>() {
            override fun toString(theme: AppThemeManager.ThemeOption?): String = theme?.label ?: ""
            override fun fromString(label: String?): AppThemeManager.ThemeOption? =
                themeOptions.firstOrNull { it.label == label }
        }
        selector.value = themeOptions.firstOrNull { it.id == settings.theme } ?: themeOptions.first()
        selector.valueProperty().onChange { theme ->
            if (!syncing && theme != null) {
                settings.theme = theme.id
                settings.darkMode = theme.dark
            }
        }
        themeSelector = selector
        return selector
    }

    private fun buildAccentSelector(): Region {
        val picker = ColorPicker().apply {
            value = settings.accentColor
                .takeIf { it.isNotBlank() }
                ?.let { runCatching { Color.web(it) }.getOrNull() }
                ?: Color.web("#007aff")
            valueProperty().onChange { color ->
                if (!syncing && color != null) {
                    settings.accentColor = color.toHex()
                    updateAccentSelection()
                }
            }
        }
        accentPicker = picker

        val swatches = HBox(6.0).apply {
            alignment = Pos.CENTER_LEFT
            accentPresets.forEach { (value, name) ->
                val button = Button(null, colorSwatch(value)).apply {
                    tooltip(name)
                    addClass(Styles.FLAT)
                    styleClass.add("vripper-accent-swatch-btn")
                    setOnAction {
                        syncing = true
                        picker.value = Color.web(value)
                        syncing = false
                        settings.accentColor = value
                        updateAccentSelection()
                    }
                }
                accentSwatchButtons += value to button
                children.add(button)
            }
        }

        val reset = Button(null, FontIcon.of(Feather.REFRESH_CCW)).apply {
            tooltip("Use the theme's default accent color")
            addClass(Styles.FLAT)
            setOnAction {
                syncing = true
                picker.value = Color.web("#007aff")
                syncing = false
                settings.accentColor = ""
                updateAccentSelection()
            }
        }

        updateAccentSelection()
        return HBox(8.0, swatches, picker, reset).apply {
            alignment = Pos.CENTER_LEFT
        }
    }

    private fun updateAccentSelection() {
        accentSwatchButtons.forEach { (value, button) ->
            val selected = settings.accentColor.equals(value, ignoreCase = true)
            button.pseudoClassStateChanged(SELECTED, selected)
        }
    }

    private fun buildFontFamilySelector(): ComboBox<String> {
        val families = FXCollections.observableArrayList(listOf(DEFAULT_FONT_FAMILY) + Font.getFamilies())
        val selector = ComboBox(families)
        selector.visibleRowCount = 15
        selector.value = settings.fontFamily.takeIf { it.isNotBlank() && it in families } ?: DEFAULT_FONT_FAMILY
        selector.valueProperty().onChange { family ->
            if (!syncing && family != null) {
                settings.fontFamily = if (family == DEFAULT_FONT_FAMILY) "" else family
            }
        }
        fontFamilySelector = selector
        return selector
    }

    private fun buildFontSizeSelector(): HBox {
        val spinner = Spinner<Int>(
            AppThemeManager.MIN_FONT_SIZE,
            AppThemeManager.MAX_FONT_SIZE,
            settings.fontSize.coerceIn(AppThemeManager.MIN_FONT_SIZE, AppThemeManager.MAX_FONT_SIZE)
        )
        spinner.isEditable = true
        IntegerStringConverter.createFor(spinner)
        spinner.valueProperty().onChange { size ->
            if (!syncing && size != null) {
                settings.fontSize = size
            }
        }
        fontSizeSelector = spinner
        val preview = HBox(10.0).apply {
            alignment = Pos.CENTER_LEFT
            styleClass.add("vripper-settings-type-preview")
            children.addAll(
                Label("Heading").apply { addClass(Typography.HEADING) },
                Label("Item title").apply { addClass(Typography.ITEM_TITLE) },
                Label("Meta").apply { addClass(Typography.META, Styles.TEXT_MUTED) },
            )
        }
        return HBox(10.0, spinner, preview).apply { alignment = Pos.CENTER_LEFT }
    }

    private fun colorSwatch(value: String): Region = Region().apply {
        style = "-fx-background-color: $value; -fx-background-radius: 4;"
        prefWidth = 18.0
        prefHeight = 18.0
        minWidth = 18.0
        minHeight = 18.0
    }

    private fun Color.toHex(): String = String.format(
        Locale.ROOT,
        "#%02x%02x%02x",
        (red * 255).roundToInt().coerceIn(0, 255),
        (green * 255).roundToInt().coerceIn(0, 255),
        (blue * 255).roundToInt().coerceIn(0, 255),
    )

    private companion object {
        const val DEFAULT_FONT_FAMILY = "System default"
        val SELECTED = javafx.css.PseudoClass.getPseudoClass("selected")
    }
}
