package me.vripper.gui.controller

import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import javafx.collections.FXCollections
import javafx.scene.control.ButtonType
import javafx.scene.control.ContextMenu
import javafx.scene.control.MenuItem
import javafx.scene.control.SeparatorMenuItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import me.vripper.gui.components.PostsPlaceholderState
import me.vripper.gui.components.Shared
import me.vripper.gui.components.fragments.PostWorkspaceFragment
import me.vripper.gui.components.fragments.RenameFragment
import me.vripper.entities.Status
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.matchesStatus
import me.vripper.gui.utils.openFileDirectory
import me.vripper.gui.utils.openLink
import me.vripper.model.Post
import me.vripper.model.QueueState
import me.vripper.services.download.MovePosition
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import me.vripper.gui.fx.*

enum class PostQuickFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    DONE("Done"),
    AUTOMATION("Automation"),
    PAUSED("Paused"),
    ERROR("Error"),
}

/**
 * Shared state and actions for the posts table and grid. Both views render the
 * same [items] list, publish their selection here, and use the same context
 * menu, so switching layouts never loses the current selection.
 */
class PostsTabController : Controller() {

    private val postController: PostController by inject()
    private val widgetsController: WidgetsController by inject()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val items: SortedFilteredList<PostModel> = SortedFilteredList()
    val selectedPosts = FXCollections.observableArrayList<PostModel>()
    val activePostProperty = SimpleObjectProperty<PostModel?>(null)
    var activePost: PostModel? by activePostProperty
    val placeholderStateProperty = SimpleObjectProperty(PostsPlaceholderState.LOADING)
    var placeholderState: PostsPlaceholderState by placeholderStateProperty
    val emptyMessage = SimpleStringProperty("No posts yet")
    val quickFilterProperty = SimpleObjectProperty(PostQuickFilter.ALL)
    var quickFilter: PostQuickFilter by quickFilterProperty

    private var sortRequest: (() -> Unit)? = null
    private val latestQueueState = AtomicReference<QueueState?>()
    private val queueStateUpdateScheduled = AtomicBoolean()
    private val postsById = HashMap<Long, PostModel>()
    private val pendingPostUpdates = ConcurrentHashMap<Long, Post>()
    private val postUpdateScheduled = AtomicBoolean()
    private val previewCache = ConcurrentHashMap<Long, List<String>>()
    private val previewRequests = ConcurrentHashMap<Long, Deferred<List<String>>>()
    private val previewGeneration = AtomicLong()

    init {
        Shared.postsSearchInput.addListener { _, _, _ -> applyFilters() }
        quickFilterProperty.addListener { _, _, _ -> applyFilters() }
        applyFilters()
        observeUpdates()
    }

    private fun applyFilters() {
        val query = Shared.postsSearchInput.get().orEmpty().trim()
        val filter = quickFilterProperty.get() ?: PostQuickFilter.ALL
        emptyMessage.set(
            if (query.isBlank() && filter == PostQuickFilter.ALL) "No posts yet" else "No matching posts"
        )
        items.predicate = { item ->
            matchesQuery(item, query) && matchesQuickFilter(item, filter)
        }
    }

    private fun matchesQuery(item: PostModel, query: String): Boolean =
        query.isBlank() ||
                item.title.contains(query, ignoreCase = true) ||
                item.vgPostId.toString().contains(query) ||
                item.vgThreadId.toString().contains(query) ||
                item.hosts.contains(query, ignoreCase = true) ||
                item.status.contains(query, ignoreCase = true) ||
                item.actionState.contains(query, ignoreCase = true) ||
                item.path.contains(query, ignoreCase = true)

    private fun matchesQuickFilter(item: PostModel, filter: PostQuickFilter): Boolean =
        when (filter) {
            PostQuickFilter.ALL -> true
            PostQuickFilter.ACTIVE -> item.status.matchesStatus(Status.PENDING) ||
                    item.status.matchesStatus(Status.DOWNLOADING)
            PostQuickFilter.DONE -> item.status.matchesStatus(Status.FINISHED)
            PostQuickFilter.AUTOMATION -> item.actionState.uppercase() in setOf(
                "AWAITING_REVIEW", "READY", "RUNNING", "FAILED"
            )
            PostQuickFilter.ERROR -> item.status.matchesStatus(Status.ERROR)
            PostQuickFilter.PAUSED -> item.status.matchesStatus(Status.STOPPED)
        }

    /**
     * Lets the table provide the actual sort operation (its comparator is owned
     * by the TableView). When no table is available the sorted list is sorted
     * with its current comparator.
     */
    fun bindSortRequest(request: () -> Unit) {
        sortRequest = request
    }

    fun requestSort() {
        val request = sortRequest
        if (request != null) {
            request()
            return
        }
        val sortedItems = items.sortedItems
        if (sortedItems.comparatorProperty().isBound) {
            return
        }
        val comparator = sortedItems.comparator ?: return
        // SortedList ignores setting the same comparator value, so clear it
        // first to force a re-sort after item properties have changed.
        sortedItems.comparator = null
        sortedItems.comparator = comparator
    }

    fun setSelection(posts: List<PostModel>, active: PostModel?) {
        val ids = posts.map { it.id }
        if (selectedPosts.map { it.id } != ids) {
            selectedPosts.setAll(posts)
        }
        val resolvedActive = active?.takeIf { post -> post.id in ids } ?: posts.lastOrNull()
        if (activePost?.id != resolvedActive?.id) {
            activePost = resolvedActive
        }
    }

    fun updateActivePost(post: PostModel?) {
        if (activePost?.id != post?.id) {
            activePost = post
        }
    }

    fun selectedPostIds(): Set<Long> = selectedPosts.mapTo(LinkedHashSet()) { it.id }

    fun pruneSelection() {
        val validIds = items.items.mapTo(HashSet()) { it.id }
        val resolvedActive = pruneDeletedSelection(selectedPosts, activePost, validIds)
        if (activePost?.id != resolvedActive?.id) {
            activePost = resolvedActive
        }
    }

    fun removePostsByIds(postIds: Collection<Long>) {
        val deletedIds = postIds.toSet()
        items.items.removeIf { it.id in deletedIds }
        deletedIds.forEach {
            postsById.remove(it)
            previewCache.remove(it)
            previewRequests.remove(it)
        }
        requestSort()
        pruneSelection()
    }

    fun startSelected() {
        val ids = selectedPostIds()
        if (ids.isEmpty()) return
        coroutineScope.launch {
            postController.start(ids.toList())
        }
    }

    fun stopSelected() {
        val ids = selectedPostIds()
        if (ids.isEmpty()) return
        coroutineScope.launch {
            postController.stop(ids.toList())
        }
    }

    fun deleteSelected() {
        val targets = selectedPosts.ifEmpty { listOfNotNull(activePost) }
        if (targets.isEmpty()) return
        val ids = targets.map { it.id }
        confirmWithOption(
            "",
            "Confirm removal of ${ids.size} post${if (ids.size > 1) "s" else ""}?",
            "Also delete the downloaded images from disk",
            ButtonType.YES,
            ButtonType.NO,
            owner = FX.primaryStage,
            title = "Remove posts"
        ) { deleteImages ->
            coroutineScope.launch {
                postController.delete(ids, deleteImages)
                runLater {
                    removePostsByIds(ids)
                }
            }
        }
    }

    fun bulkRenameSelected() {
        val ids = selectedPostIds()
        if (ids.isEmpty()) return
        coroutineScope.launch {
            postController.renameToFirst(ids.toList())
        }
    }

    fun rename(post: PostModel) {
        find<RenameFragment>(
            mapOf(
                RenameFragment::id to post.id,
                RenameFragment::name to post.folderName,
                RenameFragment::altTitles to post.altTitles
            )
        ).openModal()?.apply {
            minWidth = 100.0
            minHeight = 100.0
        }
    }

    fun openOverview(post: PostModel) {
        openViewer(post, 0, startInOverview = true)
    }

    suspend fun findPreviews(postEntityId: Long): List<String> {
        previewCache[postEntityId]?.let { return it }
        previewRequests[postEntityId]?.takeIf { it.isActive }?.let { return it.await() }
        val generation = previewGeneration.get()
        val deferred = coroutineScope.async {
            val previews = postController.findPreviews(postEntityId)
            if (previews.isNotEmpty() && previewGeneration.get() == generation) {
                previewCache[postEntityId] = previews
            }
            previews
        }
        val request = previewRequests.compute(postEntityId) { _, existing ->
            if (existing != null && existing.isActive) existing else deferred
        } ?: deferred
        if (request !== deferred) {
            deferred.cancel()
        }
        deferred.invokeOnCompletion {
            previewRequests.remove(postEntityId, deferred)
        }
        return request.await()
    }

    private fun clearPreviewCache() {
        previewGeneration.incrementAndGet()
        previewCache.clear()
        previewRequests.clear()
    }

    /**
     * Opens the viewer on the image matching the preview currently shown in the
     * grid tile. Falls back to the preview position when the thumbnail URL is
     * not available on the image source.
     */
    fun openPreview(post: PostModel, previewIndex: Int) {
        openViewer(post, previewIndex, startInOverview = false)
    }

    private fun openViewer(post: PostModel, previewIndex: Int, startInOverview: Boolean) {
        coroutineScope.launch {
            val imageSources = postController.getImageSources(post)
            if (imageSources.isEmpty()) return@launch
            val targetIndex = if (startInOverview) {
                0
            } else {
                val previewUrl = post.previewList.getOrNull(previewIndex)
                val matched = if (previewUrl == null) {
                    -1
                } else {
                    imageSources.indexOfFirst { it.thumbUrl == previewUrl }
                }
                if (matched >= 0) matched else previewIndex.coerceIn(0, imageSources.lastIndex)
            }
            runLater {
                PostWorkspaceFragment.openForPost(
                    post.id,
                    targetIndex,
                    startInOverview = startInOverview
                ) {
                    find<PostWorkspaceFragment>(
                        mapOf(
                            PostWorkspaceFragment::sources to imageSources,
                            PostWorkspaceFragment::initialIndex to targetIndex,
                            PostWorkspaceFragment::startInOverview to startInOverview,
                        )
                    )
                }
            }
        }
    }

    fun buildContextMenu(contextPost: () -> PostModel?): ContextMenu {
        val startItem = MenuItem("Start").apply {
            setOnAction { startSelected() }
            graphic = FontIcon.of(Feather.PLAY)
        }
        val stopItem = MenuItem("Stop").apply {
            setOnAction { stopSelected() }
            graphic = FontIcon.of(Feather.SQUARE)
        }
        val renameItem = MenuItem("Rename").apply {
            setOnAction { contextPost()?.let { rename(it) } }
            graphic = FontIcon.of(Feather.EDIT)
        }
        val bulkRenameItem = MenuItem("Auto rename").apply {
            setOnAction { bulkRenameSelected() }
            graphic = FontIcon.of(Feather.EDIT)
        }
        val deleteItem = MenuItem("Delete").apply {
            setOnAction { deleteSelected() }
            graphic = FontIcon.of(Feather.TRASH)
        }
        val locationItem = MenuItem("Open containing folder").apply {
            visibleWhen(widgetsController.currentSettings.localSessionProperty)
            setOnAction { contextPost()?.let { openFileDirectory(it.path) } }
            graphic = FontIcon.of(Feather.FOLDER)
        }
        val urlItem = MenuItem("Open link").apply {
            setOnAction { contextPost()?.let { openLink(it.url) } }
            graphic = FontIcon.of(Feather.LINK)
        }
        val overviewItem = MenuItem("Open overview").apply {
            setOnAction { contextPost()?.let { openOverview(it) } }
            graphic = FontIcon.of(Feather.GRID)
        }
        val moveToTop = MenuItem("Move to top").apply {
            setOnAction { contextPost()?.let { move(it, MovePosition.TOP) } }
            graphic = FontIcon.of(Feather.CHEVRONS_UP)
        }
        val moveUp = MenuItem("Move up").apply {
            setOnAction { contextPost()?.let { move(it, MovePosition.UP) } }
            graphic = FontIcon.of(Feather.CHEVRON_UP)
        }
        val moveDown = MenuItem("Move down").apply {
            setOnAction { contextPost()?.let { move(it, MovePosition.DOWN) } }
            graphic = FontIcon.of(Feather.CHEVRON_DOWN)
        }
        val moveToBottom = MenuItem("Move to bottom").apply {
            setOnAction { contextPost()?.let { move(it, MovePosition.BOTTOM) } }
            graphic = FontIcon.of(Feather.CHEVRONS_DOWN)
        }
        return ContextMenu().apply {
            items.addAll(
                startItem,
                stopItem,
                renameItem,
                bulkRenameItem,
                deleteItem,
                SeparatorMenuItem(),
                locationItem,
                urlItem,
                overviewItem,
                SeparatorMenuItem(),
                moveToTop,
                moveUp,
                moveDown,
                moveToBottom
            )
        }
    }

    private fun move(post: PostModel, direction: MovePosition) {
        coroutineScope.launch {
            postController.moveTo(post.id, direction)
        }
    }

    private fun observeUpdates() {
        postController.updateMetadataFlow.let { flow ->
            coroutineScope.launch {
                flow.collect { metadataEntity ->
                    runLater {
                        val postModel = postsById[metadataEntity.postIdRef] ?: return@runLater
                        postModel.altTitles = FXCollections.observableArrayList(metadataEntity.data.resolvedNames)
                    }
                }
            }
        }

        postController.deletedPostsFlow.let { flow ->
            coroutineScope.launch {
                flow.collect { ids ->
                    runLater {
                        removePostsByIds(ids)
                    }
                }
            }
        }

        postController.updatePostActionsFlow.let { flow ->
            coroutineScope.launch {
                flow.collect { action ->
                    if (action.type != me.vripper.entities.PostActionType.TRIGGER) return@collect
                    runLater {
                        val postModel = postsById[action.postIdRef] ?: return@runLater
                        postModel.actionState = action.state.name
                        postModel.actionError = action.lastError
                        postModel.missingFields = FXCollections.observableArrayList(action.missingFields)
                        // The automation column may be the active sort key.
                        requestSort()
                    }
                }
            }
        }

        postController.updatePostsFlow.let { flow ->
            coroutineScope.launch {
                flow.collect { post ->
                    pendingPostUpdates[post.id] = post
                    schedulePostUpdate()
                }
            }
        }

        postController.queueStateUpdate.let { flow ->
            coroutineScope.launch {
                flow.collect { queueState ->
                    latestQueueState.set(queueState)
                    scheduleQueueStateUpdate()
                }
            }
        }

        postController.newPostsFlow.let { flow ->
            coroutineScope.launch {
                flow.collect { posts ->
                    runLater {
                        items.items.addAll(posts)
                        postsById[posts.id] = posts
                        requestSort()
                    }
                }
            }
        }

        coroutineScope.launch {
            GuiEventBus.events.collect {
                when (it) {
                    GuiEventBus.LocalSession, GuiEventBus.RemoteSession -> {
                        val postModelList = postController.findAllPosts()
                        val queueState = postController.getQueueState()
                        runLater {
                            items.items.addAll(postModelList)
                            postModelList.forEach { postsById[it.id] = it }
                            requestSort()
                            placeholderState = PostsPlaceholderState.EMPTY
                            updateQueueState(queueState)
                        }
                    }

                    GuiEventBus.ChangingSession -> runLater {
                        placeholderState = PostsPlaceholderState.LOADING
                        items.items.clear()
                        postsById.clear()
                        pendingPostUpdates.clear()
                        clearPreviewCache()
                        selectedPosts.clear()
                        activePost = null
                    }

                    is GuiEventBus.RemoteError -> runLater {
                        items.items.clear()
                        postsById.clear()
                        pendingPostUpdates.clear()
                        clearPreviewCache()
                        selectedPosts.clear()
                        activePost = null
                        placeholderState = PostsPlaceholderState.CONNECTION_FAILURE
                    }

                    else -> {}
                }
            }
        }
    }

    private fun scheduleQueueStateUpdate() {
        if (queueStateUpdateScheduled.compareAndSet(false, true)) {
            runLater(::applyLatestQueueState)
        }
    }

    private fun applyLatestQueueState() {
        try {
            latestQueueState.getAndSet(null)?.let(::updateQueueState)
        } finally {
            queueStateUpdateScheduled.set(false)
            if (latestQueueState.get() != null && queueStateUpdateScheduled.compareAndSet(false, true)) {
                runLater(::applyLatestQueueState)
            }
        }
    }

    private fun schedulePostUpdate() {
        if (postUpdateScheduled.compareAndSet(false, true)) {
            runLater(::applyPendingPostUpdates)
        }
    }

    private fun applyPendingPostUpdates() {
        try {
            if (pendingPostUpdates.isEmpty()) {
                return
            }
            val updates = ArrayList<Post>(pendingPostUpdates.size)
            for (key in pendingPostUpdates.keys) {
                pendingPostUpdates.remove(key)?.let(updates::add)
            }
            updates.forEach { post ->
                val postModel = postsById[post.id] ?: return@forEach
                postModel.status = post.status.name
                postModel.progressCount = postController.progressCount(
                    post.total, post.done, post.downloaded
                )
                postModel.done = post.done
                postModel.progress = postController.progress(post.total, post.done)
                postModel.path = post.getDownloadFolder()
                postModel.folderName = post.folderName
                if (post.status != Status.PENDING && post.status != Status.DOWNLOADING) {
                    postModel.order = -1
                }
            }
            // SortedList only re-sorts on structural changes or an explicit
            // sort request. The properties above (progress, status, total...)
            // can be the active sort key, so re-sort after applying updates.
            requestSort()
        } finally {
            postUpdateScheduled.set(false)
            if (pendingPostUpdates.isNotEmpty() && postUpdateScheduled.compareAndSet(false, true)) {
                runLater(::applyPendingPostUpdates)
            }
        }
    }

    private fun updateQueueState(queueState: QueueState) {
        // Progress-only queue events omit the rank list. Queue rank changes only
        // arrive on explicit queue operations (start/stop/move) and session load.
        if (queueState.rank.isEmpty()) {
            return
        }
        val ranksByPostId = queueState.rank.associate { it.postEntityId to it.rank }
        var orderChanged = false
        items.items.forEach { post ->
            val newOrder = ranksByPostId[post.id] ?: -1L
            if (post.order != newOrder) {
                post.order = newOrder
                orderChanged = true
            }
        }
        if (orderChanged) requestSort()
    }
}

internal fun pruneDeletedSelection(
    selectedPosts: MutableList<PostModel>,
    activePost: PostModel?,
    validIds: Set<Long>,
): PostModel? {
    selectedPosts.removeIf { it.id !in validIds }
    return activePost?.takeIf { it.id in validIds } ?: selectedPosts.lastOrNull()
}
