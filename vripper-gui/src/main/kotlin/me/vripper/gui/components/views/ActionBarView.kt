package me.vripper.gui.components.views

import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.geometry.Pos
import javafx.geometry.Side
import javafx.scene.control.Button
import javafx.scene.control.ButtonType
import javafx.scene.control.ContextMenu
import javafx.scene.control.MenuItem
import javafx.scene.layout.HBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import me.vripper.endpoint.onSuccess
import me.vripper.gui.components.iconGraphic
import me.vripper.gui.controller.ActionBarController
import me.vripper.gui.controller.PostController
import me.vripper.gui.controller.PostsTabController
import me.vripper.gui.fx.*
import me.vripper.gui.utils.AppThemeManager
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon

/**
 * Queue-wide download commands for the Downloads workspace header. Primary
 * start/stop-all actions are always visible; destructive cleanup stays in the
 * overflow menu so it is harder to trigger by accident.
 */
class ActionBarView : View() {

    private val downloadActiveProperty = SimpleBooleanProperty(true)
    private val postController: PostController by inject()
    private val postsController: PostsTabController by inject()
    private val actionBarController: ActionBarController by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = SimpleIntegerProperty(0)

    override val root = HBox(6.0).apply {
        alignment = Pos.CENTER_LEFT
        children.addAll(buildStartAllButton(), buildStopAllButton(), buildOverflowButton())
    }

    init {
        downloadActiveProperty.bind(running.greaterThan(0))

        coroutineScope.launch {
            actionBarController.queueProgress.collect {
                runLater {
                    running.set(it.running)
                }
            }
        }
    }

    private fun queueButton(
        text: String,
        feather: Feather,
        tooltipText: String,
        action: () -> Unit,
    ): Button {
        val icon = FontIcon.of(feather).apply { iconSize = 14 }
        return Button(text, iconGraphic(icon)).apply {
            contentDisplay = javafx.scene.control.ContentDisplay.LEFT
            graphicTextGap = 6.0
            alignment = Pos.CENTER
            minHeight = 32.0
            prefHeight = 32.0
            maxHeight = 32.0
            tooltip(tooltipText)
            setOnAction { action() }
        }
    }

    private fun buildStartAllButton(): Button =
        queueButton("Start all", Feather.PLAY, "Start all downloads [Ctrl+S]") {
            coroutineScope.launch {
                postController.startAll()
            }
        }.apply {
            disableWhen(downloadActiveProperty)
        }

    private fun buildStopAllButton(): Button =
        queueButton("Stop all", Feather.SQUARE, "Stop all downloads [Ctrl+Q]") {
            coroutineScope.launch {
                postController.stopAll()
            }
        }.apply {
            disableWhen(downloadActiveProperty.not())
        }

    private fun buildOverflowButton(): Button {
        val clearFinished = MenuItem("Clear finished").apply {
            graphic = FontIcon.of(Feather.TRASH_2).apply {
                iconSize = AppThemeManager.scaledIconSize(18.0)
            }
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
        val menu = ContextMenu().apply {
            AppThemeManager.stylePopup(this)
            items.addAll(clearFinished)
        }

        val icon = FontIcon.of(Feather.MORE_HORIZONTAL).apply { iconSize = 15 }
        val overflow = Button("", iconGraphic(icon)).apply {
            contentDisplay = javafx.scene.control.ContentDisplay.GRAPHIC_ONLY
            minWidth = 32.0
            prefWidth = 32.0
            maxWidth = 32.0
            minHeight = 32.0
            prefHeight = 32.0
            maxHeight = 32.0
            tooltip("More queue actions")
            setOnAction { menu.show(this, Side.BOTTOM, 0.0, 0.0) }
        }
        var hovered = false
        fun refreshStyle() {
            val background = if (hovered) "-color-bg-subtle" else "-color-bg-default"
            overflow.style = "-fx-background-color: $background; -fx-background-radius: 7;" +
                    " -fx-border-color: -color-border-default; -fx-border-radius: 7; -fx-border-width: 1;" +
                    " -fx-background-insets: 0; -fx-border-insets: 0; -fx-effect: null;" +
                    " -fx-padding: 0; -fx-cursor: hand;"
        }
        overflow.setOnMouseEntered { hovered = true; refreshStyle() }
        overflow.setOnMouseExited { hovered = false; refreshStyle() }
        refreshStyle()
        return overflow
    }
}
