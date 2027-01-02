package me.vripper.gui.components.views

import atlantafx.base.controls.Notification
import atlantafx.base.theme.Styles
import atlantafx.base.util.Animations
import javafx.event.EventHandler
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.Button
import javafx.scene.layout.Region
import javafx.scene.layout.StackPane
import javafx.scene.layout.VBox
import javafx.util.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.vripper.event.ThreadNewPostsEvent
import me.vripper.gui.controller.ThreadController
import me.vripper.gui.fx.View
import me.vripper.gui.fx.runLater
import org.kordamp.ikonli.javafx.FontIcon
import org.kordamp.ikonli.material2.Material2OutlinedMZ

private const val MAX_VISIBLE_NOTIFICATIONS = 5

class NotificationHost : View() {

    private val threadController: ThreadController by inject()
    private val mainView: MainView by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val container = VBox().apply {
        spacing = 10.0
        alignment = Pos.TOP_RIGHT
        isFillWidth = false
        isPickOnBounds = false
        maxWidth = Region.USE_PREF_SIZE
        maxHeight = Region.USE_PREF_SIZE
    }
    private val notifications = mutableMapOf<Long, Notification>()

    override val root = StackPane().apply {
        isPickOnBounds = false
        alignment = Pos.TOP_RIGHT
        children.add(container)
        StackPane.setMargin(container, Insets(10.0, 10.0, 0.0, 0.0))
    }

    init {
        coroutineScope.launch {
            threadController.newThreadPosts.collect { event ->
                runLater { show(event) }
            }
        }
    }

    private fun show(event: ThreadNewPostsEvent) {
        notifications[event.threadId]?.let { existing ->
            existing.message = message(event)
            return
        }

        lateinit var notification: Notification
        val dismiss: () -> Unit = {
            val out = Animations.slideOutUp(notification, Duration.millis(250.0))
            out.setOnFinished {
                container.children.remove(notification)
                notifications.remove(event.threadId, notification)
            }
            out.playFromStart()
        }
        notification = Notification(message(event), FontIcon(Material2OutlinedMZ.NOTIFICATIONS)).apply {
            styleClass.addAll(Styles.ACCENT, Styles.ELEVATED_1)
            prefHeight = Region.USE_PREF_SIZE
            maxHeight = Region.USE_PREF_SIZE
            onClose = EventHandler { dismiss() }
            setPrimaryActions(
                Button("Open").apply {
                    setOnAction {
                        dismiss()
                        openThread(event)
                    }
                }
            )
        }

        while (notifications.size >= MAX_VISIBLE_NOTIFICATIONS) {
            val oldestId = notifications.keys.firstOrNull() ?: break
            notifications.remove(oldestId)?.let { oldest ->
                container.children.remove(oldest)
            }
        }

        notifications[event.threadId] = notification
        container.children.add(notification)
        Animations.slideInDown(notification, Duration.millis(250.0)).playFromStart()
    }

    private fun openThread(event: ThreadNewPostsEvent) {
        if (event.subscription) {
            mainView.navigateTo("subscription-tab")
            find<SubscriptionTableView>().openPostPickerFromHints(
                event.threadId,
                event.title,
                event.link,
            )
        } else {
            mainView.navigateTo("thread-tab")
            find<ThreadTableView>().openPostPickerFromHints(
                event.threadId,
                event.title,
                event.link,
            )
        }
    }

    private fun message(event: ThreadNewPostsEvent): String {
        val posts = if (event.newPosts == 1) "1 new post" else "${event.newPosts} new posts"
        return "$posts in ${event.title}"
    }
}
