package me.vripper.gui.components.views

import javafx.beans.binding.Bindings

import atlantafx.base.theme.Styles
import atlantafx.base.theme.Tweaks
import javafx.beans.property.SimpleStringProperty
import javafx.collections.FXCollections
import javafx.collections.ObservableList
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.layout.Priority
import javafx.scene.layout.VBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.vripper.gui.components.EmptyState
import me.vripper.gui.components.Shared
import me.vripper.gui.components.fragments.ThreadSelectionTableFragment
import me.vripper.gui.controller.SubscriptionController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.model.ThreadModel
import me.vripper.gui.utils.openLink
import me.vripper.model.StateChange
import me.vripper.model.StateChangeType
import me.vripper.model.StateStreamEvent
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import me.vripper.gui.fx.*

class SubscriptionTableView : View("Subscriptions") {

    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val subscriptionController: SubscriptionController by inject()
    private val widgetsController: WidgetsController by inject()
    private val mainView: MainView by inject()
    private val tableView: TableView<ThreadModel>
    private val searchInput = Shared.subscriptionsSearchInput
    private val items: ObservableList<ThreadModel> = FXCollections.observableArrayList()
    private val filteredItems = SortedFilteredList(items)
    private val loadingPlaceholder = Label("Loading")
    private val connectionFailurePlaceholder = Label("Connection Failure")
    private val emptyMessage = SimpleStringProperty("No subscriptions yet")
    private val emptyPlaceholder = EmptyState.create(Feather.RSS, emptyMessage)

    override val root = vbox {}

    init {
        searchInput.addListener { _, _, _ -> applySubscriptionFilter() }
        applySubscriptionFilter()
        with(root) {
            hbox {
                padding = Insets(8.0)
                spacing = 8.0
                alignment = Pos.CENTER_LEFT
                button("Refresh subscriptions", FontIcon.of(Feather.REFRESH_CW)) {
                    action { refreshSubscriptions() }
                }
                button("Clear subscriptions", FontIcon.of(Feather.TRASH_2)) {
                    action { clearSubscriptions() }
                }
                spacer()
            }
            tableView = tableview(filteredItems) {
                isTableMenuButtonVisible = true
                primaryStage.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
                    if (event.code == KeyCode.DELETE) {
                        if (isCurrentTab() && selectionModel.selectedItems.isNotEmpty() && this.isFocused) {
                            deleteSelected()
                        }
                    }
                }
                addClass(Styles.DENSE, Tweaks.EDGE_TO_EDGE)
                selectionModel.selectionMode = SelectionMode.MULTIPLE
                setRowFactory {
                    val tableRow = TableRow<ThreadModel>()
                    tableRow.setOnMouseClicked {
                        if (it.clickCount == 2 && tableRow.item != null) {
                            selectPosts(tableRow.item.threadId)
                        }
                    }
                    val selectItem = MenuItem("Select posts").apply {
                        setOnAction { selectPosts(tableRow.item.threadId) }
                        graphic = FontIcon.of(Feather.MENU)
                    }
                    val urlItem = MenuItem("Open link").apply {
                        setOnAction { openLink(tableRow.item.link) }
                        graphic = FontIcon.of(Feather.LINK)
                    }
                    val contextMenu = ContextMenu(selectItem, urlItem)
                    tableRow.contextMenuProperty()
                        .bind(tableRow.emptyProperty().map { empty -> if (empty) null else contextMenu })
                    tableRow
                }
                val visible = widgetsController.currentSettings.subscriptionsColumnsModel
                val widths = widgetsController.currentSettings.subscriptionsColumnsWidthModel
                column("Title", ThreadModel::titleProperty) {
                    rememberLayout(visible.titleProperty, widths.titleProperty)
                }
                column("Count", ThreadModel::totalProperty) {
                    rememberLayout(visible.countProperty, widths.countProperty)
                }
                column("Forum", ThreadModel::forumProperty) {
                    rememberLayout(visible.forumProperty, widths.forumProperty)
                }
                column("Prefix", ThreadModel::prefixIdProperty) {
                    rememberLayout(visible.prefixProperty, widths.prefixProperty)
                }
                column("Starter", ThreadModel::starterProperty) {
                    rememberLayout(visible.starterProperty, widths.starterProperty)
                }
                column("Last post", ThreadModel::lastPostProperty) {
                    rememberLayout(visible.lastPostProperty, widths.lastPostProperty)
                }
                column("Last poster", ThreadModel::lastPosterProperty) {
                    rememberLayout(visible.lastPosterProperty, widths.lastPosterProperty)
                }
                column("Replies", ThreadModel::replyCountProperty) {
                    rememberLayout(visible.replyCountProperty, widths.replyCountProperty)
                }
                column("Views", ThreadModel::viewsProperty) {
                    rememberLayout(visible.viewsProperty, widths.viewsProperty)
                }
            }
            tableView.maxHeight = Double.MAX_VALUE
            VBox.setVgrow(tableView, Priority.ALWAYS)
        }

        titleProperty.bind(Bindings.size(filteredItems).map {
            if (it.toLong() > 0) "Subscriptions (${it.toLong()})" else "Subscriptions"
        })
        tableView.placeholder = loadingPlaceholder

        coroutineScope.launch {
            subscriptionController.subscriptionChanges.collect { event ->
                runLater {
                    when (event) {
                        is StateStreamEvent.Snapshot -> {
                            items.setAll(event.snapshot.items)
                            tableView.placeholder = emptyPlaceholder
                        }

                        is StateStreamEvent.Change -> applyChange(event.change)
                    }
                }
            }
        }

        coroutineScope.launch {
            GuiEventBus.events.collect {
                when (it) {
                    GuiEventBus.LocalSession, GuiEventBus.RemoteSession -> runLater {
                        tableView.placeholder = loadingPlaceholder
                    }

                    GuiEventBus.ChangingSession -> runLater {
                        tableView.placeholder = loadingPlaceholder
                        items.clear()
                    }

                    is GuiEventBus.RemoteError -> runLater {
                        items.clear()
                        tableView.placeholder = connectionFailurePlaceholder
                    }

                    else -> {}
                }
            }
        }
    }

    private fun applyChange(change: StateChange<ThreadModel>) {
        when (change.type) {
            StateChangeType.UPSERT -> {
                val subscription = change.item ?: return
                val existing = items.find { it.threadId == change.id }
                if (existing == null) {
                    items.add(subscription)
                } else {
                    existing.title = subscription.title
                    existing.link = subscription.link
                    existing.total = subscription.total
                    existing.forum = subscription.forum
                    existing.prefixId = subscription.prefixId
                    existing.starter = subscription.starter
                    existing.lastPost = subscription.lastPost
                    existing.lastPoster = subscription.lastPoster
                    existing.replyCount = subscription.replyCount
                    existing.views = subscription.views
                    existing.newestPostId = subscription.newestPostId
                    existing.sticky = subscription.sticky
                    existing.open = subscription.open
                }
            }

            StateChangeType.DELETED -> items.removeIf { it.threadId == change.id }
            StateChangeType.CLEARED -> items.clear()
        }
    }

    private fun applySubscriptionFilter() {
        val query = searchInput.get().orEmpty().trim()
        emptyMessage.set(if (query.isBlank()) "No subscriptions yet" else "No matching subscriptions")
        filteredItems.predicate = { subscription ->
            query.isBlank() ||
                    subscription.title.contains(query, ignoreCase = true) ||
                    subscription.link.contains(query, ignoreCase = true) ||
                    subscription.forum.contains(query, ignoreCase = true) ||
                    subscription.prefixId.contains(query, ignoreCase = true) ||
                    subscription.starter.contains(query, ignoreCase = true) ||
                    subscription.lastPoster.contains(query, ignoreCase = true) ||
                    subscription.threadId.toString().contains(query)
        }
    }

    private fun isCurrentTab(): Boolean = mainView.root.selectionModel.selectedItem.id == "subscription-tab"

    private fun deleteSelected() {
        val threadIdList = tableView.selectionModel.selectedItems.map { it.threadId }
        confirm(
            "",
            "Confirm removal of ${threadIdList.size} subscription${if (threadIdList.size > 1) "s" else ""}?",
            ButtonType.YES,
            ButtonType.NO,
            owner = primaryStage,
            title = "Remove subscriptions"
        ) {
            coroutineScope.launch { subscriptionController.delete(threadIdList) }
        }
    }

    private fun refreshSubscriptions() {
        coroutineScope.launch { subscriptionController.refresh() }
    }

    private fun clearSubscriptions() {
        confirm(
            "",
            "Are you sure you want to clear all subscriptions?",
            ButtonType.YES,
            ButtonType.NO,
            owner = primaryStage,
            title = "Clear subscriptions"
        ) {
            coroutineScope.launch { subscriptionController.clearAll() }
        }
    }

    private fun selectPosts(threadId: Long) {
        find<ThreadSelectionTableFragment>(mapOf(ThreadSelectionTableFragment::threadId to threadId)).openModal()
            ?.apply {
                minWidth = 100.0
                minHeight = 100.0
            }
    }
}
