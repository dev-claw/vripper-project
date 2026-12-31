package me.vripper.gui.components.fragments

import atlantafx.base.theme.Styles
import atlantafx.base.util.IntegerStringConverter
import javafx.geometry.Insets
import javafx.scene.control.Label
import javafx.scene.control.Spinner
import javafx.scene.layout.HBox
import javafx.util.StringConverter
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.*
import me.vripper.gui.model.settings.ImageViewerSettingsModel
import me.vripper.gui.model.settings.WorkspaceSettingsModel
import me.vripper.gui.utils.Typography

class ViewingSettingsFragment : Fragment("Viewing") {

    private val widgetsController: WidgetsController by inject()

    val postWindowSettingsModel = WorkspaceSettingsModel().apply {
        val current = widgetsController.currentSettings.workspaceSettingsModel
        detailsPanelDividerPosition = current.detailsPanelDividerPosition
        windowWidth = current.windowWidth
        windowHeight = current.windowHeight
        windowX = current.windowX
        windowY = current.windowY
        windowMaximized = current.windowMaximized
    }

    /** Set when the user asks to restore the default Post window geometry. */
    var resetPostWindowGeometryRequested = false
        private set

    val imageViewerSettingsModel = ImageViewerSettingsModel().apply {
        val current = widgetsController.currentSettings.imageViewerSettingsModel
        decodedCacheMb = current.decodedCacheMb
        bytePreloadRadius = current.bytePreloadRadius
        bytePreloadConcurrency = current.bytePreloadConcurrency
        decodePreloadConcurrency = current.decodePreloadConcurrency
        diskCacheMb = current.diskCacheMb
        fadeAnimation = current.fadeAnimation
        wheelBehavior = current.wheelBehavior
    }

    override val root = vbox {}

    init {
        with(root) {
            form {
                fieldset("Post window", "Details, photos and automation") {
                    field(
                        "Remembered position & size",
                        "Restores the default 900 × 650 Post window size and clears its remembered position.",
                    ) {
                        button("Reset") {
                            resetPostWindowGeometryRequested = true
                            postWindowSettingsModel.windowWidth = 900.0
                            postWindowSettingsModel.windowHeight = 650.0
                            postWindowSettingsModel.windowX = Double.NaN
                            postWindowSettingsModel.windowY = Double.NaN
                            postWindowSettingsModel.windowMaximized = false
                            postWindowSettingsModel.detailsPanelDividerPosition = 0.7
                        }
                    }
                }
                fieldset("Single-image viewer", "Transitions, mouse wheel and image caches") {
                    field("Transitions") {
                        add(
                            checkbox(
                                "Fade animation when switching images",
                                imageViewerSettingsModel.fadeAnimationProperty
                            )
                        )
                    }
                    field("Mouse wheel") {
                        combobox(
                            imageViewerSettingsModel.wheelBehaviorProperty,
                            listOf(
                                ImageViewerSettingsModel.WHEEL_ZOOM,
                                ImageViewerSettingsModel.WHEEL_NAVIGATE,
                            )
                        ) {
                            converter = object : StringConverter<String>() {
                                override fun toString(mode: String?): String = when (mode) {
                                    ImageViewerSettingsModel.WHEEL_NAVIGATE -> "Browse previous / next"
                                    else -> "Zoom at pointer"
                                }

                                override fun fromString(label: String?): String? = when (label) {
                                    "Browse previous / next" -> ImageViewerSettingsModel.WHEEL_NAVIGATE
                                    "Zoom at pointer" -> ImageViewerSettingsModel.WHEEL_ZOOM
                                    else -> null
                                }
                            }
                        }
                    }
                    field("Decoded frames cache (MB)") {
                        val hint = Label(effectiveLimitText(imageViewerSettingsModel.decodedCacheMb)).apply {
                            addClass(Typography.META, Styles.TEXT_MUTED)
                            HBox.setMargin(this, Insets(0.0, 0.0, 0.0, 8.0))
                        }
                        add(
                            Spinner<Int>(64, 4096, imageViewerSettingsModel.decodedCacheMb).apply {
                                valueProperty().onChange {
                                    imageViewerSettingsModel.decodedCacheMb = it!!
                                    hint.text = effectiveLimitText(it)
                                }
                                isEditable = true
                                IntegerStringConverter.createFor(this)
                            })
                        add(hint)
                    }
                    field("Disk cache (MB)") {
                        add(
                            Spinner<Int>(16, 4096, imageViewerSettingsModel.diskCacheMb).apply {
                                valueProperty().onChange { imageViewerSettingsModel.diskCacheMb = it!! }
                                isEditable = true
                                IntegerStringConverter.createFor(this)
                            })
                    }
                    field("Byte preload radius (images)") {
                        add(
                            Spinner<Int>(0, 20, imageViewerSettingsModel.bytePreloadRadius).apply {
                                valueProperty().onChange { imageViewerSettingsModel.bytePreloadRadius = it!! }
                                isEditable = true
                                IntegerStringConverter.createFor(this)
                            })
                    }
                    field("Byte preload concurrency") {
                        add(
                            Spinner<Int>(1, 8, imageViewerSettingsModel.bytePreloadConcurrency).apply {
                                valueProperty().onChange { imageViewerSettingsModel.bytePreloadConcurrency = it!! }
                                isEditable = true
                                IntegerStringConverter.createFor(this)
                            })
                    }
                    field("Decode preload concurrency") {
                        add(
                            Spinner<Int>(1, 4, imageViewerSettingsModel.decodePreloadConcurrency).apply {
                                valueProperty().onChange { imageViewerSettingsModel.decodePreloadConcurrency = it!! }
                                isEditable = true
                                IntegerStringConverter.createFor(this)
                            })
                    }
                }
            }
        }
    }

    private fun effectiveLimitText(configuredMb: Int): String {
        val configured = configuredMb.coerceAtLeast(0).toLong()
        val effectiveMb = DecodedCacheBudget.effectiveLimitMb(configuredMb)
        val cap = if (effectiveMb < configured) " (JVM heap cap)" else ""
        return "Effective limit: $effectiveMb MB$cap, shared by all open Post windows"
    }
}
