package me.vripper.gui.components.views

import me.vripper.gui.components.Shared
import me.vripper.gui.controller.SubscriptionController
import me.vripper.gui.controller.ThreadController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.View
import me.vripper.gui.utils.TableId
import org.kordamp.ikonli.feather.Feather

/**
 * Subscriptions tab. Uses the same shared workspace as Thread Library, with a
 * subscriptions data source, wording, persisted inspector state and manual
 * refresh action.
 */
class SubscriptionTableView : View("Subscriptions") {

    private val subscriptionController: SubscriptionController by inject()
    private val threadController: ThreadController by inject()
    private val widgetsController: WidgetsController by inject()
    private val mainView: MainView by inject()

    private val pane = ThreadLibraryPane(
        config = ThreadLibraryConfig(
            pageTitle = "Subscriptions",
            itemNounSingular = "subscription",
            itemNounPlural = "subscriptions",
            tableId = TableId.SUBSCRIPTIONS,
            pickerOrigin = "Subscriptions",
            searchInput = Shared.subscriptionsSearchInput,
            quickFilter = Shared.subscriptionQuickFilter,
            searchPrompt = "Search subscriptions, IDs, people",
            searchTooltip = "Filter subscriptions by title, URL, forum, starter, last poster, created or any ID",
            commandNote = "Watcher refreshes subscriptions",
            emptyIcon = Feather.RSS,
            emptyTitle = "No subscriptions yet",
            noMatchTitle = "No matching subscriptions",
            emptyGuidance = "Watched threads appear here after refreshing subscriptions.",
            titleIcon = Feather.RSS,
            detailsTitle = "Subscription details",
            detailsEmptyTitle = "No subscription selected",
            detailsEmptyMessage = "Select a subscription to see all 19 metadata fields.",
            detailsFootnote = "All 19 fields from the core SubscriptionEntity are shown here; " +
                    "optional table columns expose the same values inline.",
            detailsVisibleProperty = widgetsController.currentSettings.visibleSubscriptionDetailsPanelProperty,
            clearMenuLabel = "Clear subscriptions",
            clearMenuTooltip = "More subscription actions: Clear subscriptions",
            clearConfirmTitle = "Clear subscriptions",
            clearConfirmPrompt = "Are you sure you want to clear all subscriptions?",
            removeConfirmTitle = "Remove subscriptions",
            removeConfirmPrompt = { count ->
                "Confirm removal of $count subscription${if (count > 1) "s" else ""}?"
            },
            refreshButtonLabel = "Refresh",
            refreshButtonTooltip = "Refresh subscriptions",
        ),
        source = ThreadLibrarySource(
            changes = subscriptionController.subscriptionChanges,
            delete = { threadIds -> subscriptionController.delete(threadIds) },
            clearAll = { subscriptionController.clearAll() },
            refresh = { subscriptionController.refresh() },
        ),
        threadController = threadController,
        ownerStage = { primaryStage },
        isActiveTab = { mainView.isActive("subscription-tab") },
    )

    override val root = pane.root

    val totalCountProperty get() = pane.totalCountProperty

    init {
        titleProperty.bind(pane.filteredCountProperty.map {
            if (it.toLong() > 0) "Subscriptions (${it.toLong()})" else "Subscriptions"
        })
    }

    fun openPostPickerFromHints(threadId: Long, title: String, link: String) {
        pane.openPostPickerFromHints(threadId, title, link)
    }
}
