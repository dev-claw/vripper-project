package me.vripper.gui.components.views

import me.vripper.gui.components.Shared
import me.vripper.gui.controller.ThreadController
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.fx.View
import me.vripper.gui.utils.TableId
import org.kordamp.ikonli.feather.Feather

/**
 * Thread Library tab. Delegates to [ThreadLibraryPane], the shared workspace
 * also used by Subscriptions.
 */
class ThreadTableView : View("Thread Library") {

    private val threadController: ThreadController by inject()
    private val widgetsController: WidgetsController by inject()
    private val mainView: MainView by inject()

    private val pane = ThreadLibraryPane(
        config = ThreadLibraryConfig(
            pageTitle = "Thread Library",
            itemNounSingular = "thread",
            itemNounPlural = "threads",
            tableId = TableId.THREADS,
            pickerOrigin = "Thread Library",
            searchInput = Shared.threadsSearchInput,
            quickFilter = Shared.threadQuickFilter,
            searchPrompt = "Search threads, IDs, people",
            searchTooltip = "Filter threads by title, URL, forum, starter, last poster, created or any ID",
            commandNote = "Metadata refreshes with the watcher",
            emptyIcon = Feather.MESSAGE_SQUARE,
            emptyTitle = "No threads in the library yet",
            noMatchTitle = "No matching threads",
            emptyGuidance = "Threads larger than the auto-queue threshold are saved to the library automatically.",
            titleIcon = Feather.FILE_TEXT,
            detailsTitle = "Thread details",
            detailsEmptyTitle = "No thread selected",
            detailsEmptyMessage = "Select a thread to see all 19 metadata fields.",
            detailsFootnote = "All 19 fields from the core ThreadEntity are shown here; " +
                    "optional table columns expose the same values inline.",
            detailsVisibleProperty = widgetsController.currentSettings.visibleThreadDetailsPanelProperty,
            clearMenuLabel = "Clear library",
            clearMenuTooltip = "More library actions: Clear library",
            clearConfirmTitle = "Clear thread library",
            clearConfirmPrompt = "Are you sure you want to clear the thread library?",
            removeConfirmTitle = "Clean threads",
            removeConfirmPrompt = { count ->
                "Confirm removal of $count thread${if (count > 1) "s" else ""}?"
            },
        ),
        source = ThreadLibrarySource(
            changes = threadController.threadChanges,
            delete = { threadIds -> threadController.delete(threadIds) },
            clearAll = { threadController.clearAll() },
        ),
        threadController = threadController,
        ownerStage = { primaryStage },
        isActiveTab = { mainView.isActive("thread-tab") },
    )

    override val root = pane.root

    val totalCountProperty get() = pane.totalCountProperty

    init {
        titleProperty.bind(pane.filteredCountProperty.map {
            if (it.toLong() > 0) "Thread Library (${it.toLong()})" else "Thread Library"
        })
    }

    fun openPostPickerFromHints(threadId: Long, title: String, link: String) {
        pane.openPostPickerFromHints(threadId, title, link)
    }
}
