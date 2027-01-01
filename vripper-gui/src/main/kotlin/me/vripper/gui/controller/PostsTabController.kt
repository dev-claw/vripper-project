package me.vripper.gui.controller

import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import javafx.collections.FXCollections
import javafx.scene.control.ButtonType
import javafx.scene.control.ContextMenu
import javafx.scene.control.MenuItem
import javafx.scene.control.SeparatorMenuItem
import kotlinx.coroutines.*
import me.vripper.entities.Status
import me.vripper.endpoint.EndpointResult
import me.vripper.endpoint.getOrNull
import me.vripper.gui.components.PostsPlaceholderState
import me.vripper.gui.components.Shared
import me.vripper.gui.components.fragments.BulkRenameReviewFragment
import me.vripper.gui.components.fragments.PostWorkspaceFragment
import me.vripper.gui.components.views.PostInfoView
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.*
import me.vripper.gui.model.PostModel
import me.vripper.gui.utils.*
import me.vripper.model.Post
import me.vripper.model.QueueRanks
import me.vripper.services.download.MovePosition
import org.kordamp.ikonli.feather.Feather
import org.kordamp.ikonli.javafx.FontIcon
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class PostStatusFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    DONE("Done"),
    PAUSED("Paused"),
    ERROR("Error"),
}

data class PostsSummary(
    val totalPosts: Int = 0,
    val downloading: Int = 0,
    val queued: Int = 0,
    val completed: Int = 0,
    val paused: Int = 0,
    val errors: Int = 0,
    val doneImages: Int = 0,
    val totalImages: Int = 0,
) {
    val activePosts: Int
        get() = downloading + queued

    val progress: Double
        get() = if (totalImages <= 0) 0.0 else (doneImages.toDouble() / totalImages).coerceIn(0.0, 1.0)

    val remainingImages: Int
        get() = (totalImages - doneImages).coerceAtLeast(0)
}

internal fun postMatchesQuery(item: PostModel, query: String): Boolean =
    query.isBlank() ||
            item.title.contains(query, ignoreCase = true) ||
            item.vgPostId.toString().contains(query) ||
            item.vgThreadId.toString().contains(query) ||
            item.hosts.contains(query, ignoreCase = true) ||
            item.status.contains(query, ignoreCase = true) ||
            item.actionState.contains(query, ignoreCase = true) ||
            item.path.contains(query, ignoreCase = true)

internal fun postMatchesQuickFilter(item: PostModel, filter: PostStatusFilter): Boolean =
    when (filter) {
        PostStatusFilter.ALL -> true
        PostStatusFilter.ACTIVE -> item.status.matchesStatus(Status.PENDING) ||
                item.status.matchesStatus(Status.DOWNLOADING)

        PostStatusFilter.DONE -> item.status.matchesStatus(Status.FINISHED)
        PostStatusFilter.ERROR -> item.status.matchesStatus(Status.ERROR)
        PostStatusFilter.PAUSED -> item.status.matchesStatus(Status.STOPPED)
    }

internal fun countPostsByFilter(
    posts: Iterable<PostModel>,
    query: String = "",
): Map<PostStatusFilter, Int> {
    val normalized = query.trim()
    val counts = PostStatusFilter.entries.associateWithTo(LinkedHashMap()) { 0 }.toMutableMap()
    posts.forEach { post ->
        if (!postMatchesQuery(post, normalized)) return@forEach
        counts[PostStatusFilter.ALL] = counts.getValue(PostStatusFilter.ALL) + 1
        val filter = quickFilterForStatus(parseStatus(post.status)) ?: return@forEach
        counts[filter] = counts.getValue(filter) + 1
    }
    return counts
}

private fun quickFilterForStatus(status: Status?): PostStatusFilter? = when (status) {
    Status.PENDING, Status.DOWNLOADING -> PostStatusFilter.ACTIVE
    Status.FINISHED -> PostStatusFilter.DONE
    Status.STOPPED -> PostStatusFilter.PAUSED
    Status.ERROR -> PostStatusFilter.ERROR
    null -> null
}

internal fun summarizePosts(posts: Iterable<PostModel>): PostsSummary {
    var totalPosts = 0
    var downloading = 0
    var queued = 0
    var completed = 0
    var paused = 0
    var errors = 0
    var doneImages = 0
    var totalImages = 0
    posts.forEach { post ->
        totalPosts++
        doneImages += post.done
        totalImages += post.total
        when (parseStatus(post.status)) {
            Status.PENDING -> queued++
            Status.DOWNLOADING -> downloading++
            Status.FINISHED -> completed++
            Status.STOPPED -> paused++
            Status.ERROR -> errors++
            null -> {}
        }
    }
    return PostsSummary(
        totalPosts = totalPosts,
        downloading = downloading,
        queued = queued,
        completed = completed,
        paused = paused,
        errors = errors,
        doneImages = doneImages,
        totalImages = totalImages,
    )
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
    val quickFilterProperty = SimpleObjectProperty(PostStatusFilter.ALL)
    var quickFilter: PostStatusFilter by quickFilterProperty
    val summaryProperty = SimpleObjectProperty(PostsSummary())
    var summary: PostsSummary by summaryProperty
    val filterCountsProperty = SimpleObjectProperty<Map<PostStatusFilter, Int>>(
        PostStatusFilter.entries.associateWith { 0 }
    )
    val filterCounts: Map<PostStatusFilter, Int> get() = filterCountsProperty.get()
    val canPauseSelectionProperty = SimpleBooleanProperty(false)

    private var sortRequest: (() -> Unit)? = null
    private val postsById = HashMap<Long, PostModel>()
    private val postUpdates = UpdateBatcher(::runLater, ::applyPostUpdates)
    private val previewCache = ConcurrentHashMap<Long, List<String>>()
    private val previewRequests = ConcurrentHashMap<Long, Deferred<List<String>>>()
    private val previewGeneration = AtomicLong()

    private var filterQuery: String? = null
    private val matchedPostIds = HashSet<Long>()
    private val matchedFilterCounts = PostStatusFilter.entries.associateWithTo(LinkedHashMap()) { 0 }
    private val selectedPostIdsCache = LinkedHashSet<Long>()
    private var selectedActiveCount = 0

    private var summaryTotalPosts = 0
    private var summaryDownloading = 0
    private var summaryQueued = 0
    private var summaryCompleted = 0
    private var summaryPaused = 0
    private var summaryErrors = 0
    private var summaryDoneImages = 0
    private var summaryTotalImages = 0

    private data class PostAggregate(
        val status: Status?,
        val done: Int,
        val total: Int,
        val matched: Boolean,
        val filterMatched: Boolean,
    )

    init {
        Shared.postsSearchInput.addListener { _, _, _ -> applyFilters() }
        quickFilterProperty.addListener { _, _, _ -> applyFilters() }
        applyFilters()
        observeUpdates()
    }

    private fun applyFilters() {
        val query = Shared.postsSearchInput.get().orEmpty().trim()
        val filter = quickFilterProperty.get() ?: PostStatusFilter.ALL
        emptyMessage.set(
            if (query.isBlank() && filter == PostStatusFilter.ALL) "No posts yet" else "No matching posts"
        )
        items.predicate = { item ->
            postMatchesQuery(item, query) && postMatchesQuickFilter(item, filter)
        }
        if (query != filterQuery) {
            filterQuery = query
            rebuildQueryCounts(query)
        }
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
        // Views can briefly publish models that were removed from the list while
        // JavaFX adjusts its selection model. Only track rows still owned by this controller.
        val resolved = resolveSelection(posts, active, postsById)
        val selectionChanged = selectedPosts != resolved.posts
        if (selectionChanged) {
            selectedPosts.setAll(resolved.posts)
        }
        if (activePost?.id != resolved.active?.id) {
            activePost = resolved.active
        }
        if (selectionChanged) {
            updateSelectionMetrics(resolved.posts)
        }
    }

    fun selectedPostIds(): Set<Long> = LinkedHashSet(selectedPostIdsCache)

    fun pruneSelection() {
        val resolvedActive = pruneDeletedSelection(selectedPosts, activePost, postsById.keys)
        if (activePost?.id != resolvedActive?.id) {
            activePost = resolvedActive
        }
        updateSelectionMetrics(selectedPosts)
    }

    fun removePostsByIds(postIds: Collection<Long>) {
        removePostsByIdsInternal(postIds)
        publishAggregates()
    }

    private fun removePostsByIdsInternal(postIds: Collection<Long>) {
        val deletedIds = postIds.toSet()
        if (deletedIds.isEmpty()) return
        // Drop ownership before mutating the observable list so selection listeners
        // triggered by the removal cannot promote a deleted row.
        deletedIds.forEach { id ->
            postsById.remove(id)?.let(::removePostAggregate)
            previewCache.remove(id)
            previewRequests.remove(id)
        }
        items.items.removeIf { it.id in deletedIds }
        requestSort()
        pruneSelection()
    }

    fun startPosts(posts: Collection<PostModel>) {
        val ids = posts.mapTo(LinkedHashSet()) { it.id }
        if (ids.isEmpty()) return
        coroutineScope.launch {
            postController.start(ids.toList())
        }
    }

    fun stopPosts(posts: Collection<PostModel>) {
        val ids = posts.mapTo(LinkedHashSet()) { it.id }
        if (ids.isEmpty()) return
        coroutineScope.launch {
            postController.stop(ids.toList())
        }
    }

    fun startPost(post: PostModel) = startPosts(listOf(post))

    fun stopPost(post: PostModel) = stopPosts(listOf(post))

    fun startSelected() = startPosts(selectedPosts)

    fun stopSelected() = stopPosts(selectedPosts)

    fun openFolderSelected() {
        val post = activePost ?: selectedPosts.lastOrNull() ?: return
        if (widgetsController.currentSettings.localSession) {
            openFileDirectory(post.path)
        }
    }

    fun renameSelected() {
        val post = activePost ?: selectedPosts.lastOrNull() ?: return
        rename(post)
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
        val targets = selectedPosts.ifEmpty { listOfNotNull(activePost) }
        if (targets.isEmpty()) return
        if (targets.size == 1) {
            val post = targets.single()
            widgetsController.currentSettings.visibleInfoPanel = true
            find<PostInfoView>().autoRenamePost(post)
            return
        }
        val items = planBulkRenameForPosts(targets)
        find<BulkRenameReviewFragment>(
            mapOf(BulkRenameReviewFragment::items to items)
        ).openModal()?.apply {
            minWidth = 420.0
            minHeight = 180.0
        }
    }

    fun rename(post: PostModel) {
        widgetsController.currentSettings.visibleInfoPanel = true
        find<PostInfoView>().focusRename(post)
    }

    fun openPostWindow(post: PostModel) {
        openPostWindowInternal(post, 0, startInPhotos = true)
    }

    suspend fun findPreviews(postEntityId: Long): List<String> {
        previewCache[postEntityId]?.let { return it }
        previewRequests[postEntityId]?.takeIf { it.isActive }?.let { return it.await() }
        val generation = previewGeneration.get()
        val deferred = coroutineScope.async {
            val previews = postController.findPreviews(postEntityId).getOrNull().orEmpty()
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

    private fun openPostWindowInternal(post: PostModel, previewIndex: Int, startInPhotos: Boolean) {
        coroutineScope.launch {
            val imageSources = postController.getImageSources(post)
            if (imageSources is EndpointResult.Failure) {
                runLater {
                    me.vripper.gui.fx.alert(
                        javafx.scene.control.Alert.AlertType.ERROR,
                        "Unable to open post",
                        me.vripper.gui.utils.GuiErrorReporter.message(imageSources.error),
                    )
                }
                return@launch
            }
            val list = (imageSources as EndpointResult.Success).value
            if (list.isEmpty()) return@launch
            val targetIndex = if (startInPhotos) {
                0
            } else {
                val previewUrl = post.previewList.getOrNull(previewIndex)
                val matched = if (previewUrl == null) {
                    -1
                } else {
                    list.indexOfFirst { it.thumbUrl == previewUrl }
                }
                if (matched >= 0) matched else previewIndex.coerceIn(0, list.lastIndex)
            }
            runLater {
                PostWorkspaceFragment.openForPost(
                    post.id,
                    targetIndex,
                    startInPhotos = startInPhotos
                ) {
                    find<PostWorkspaceFragment>(
                        mapOf(
                            PostWorkspaceFragment::sources to list,
                            PostWorkspaceFragment::initialIndex to targetIndex,
                            PostWorkspaceFragment::startInPhotos to startInPhotos,
                        )
                    )
                }
            }
        }
    }

    fun buildContextMenu(contextPost: () -> PostModel?): ContextMenu {
        fun menuIcon(feather: Feather): FontIcon = FontIcon.of(feather).apply {
            iconSize = AppThemeManager.scaledIconSize(18.0)
        }

        val startItem = MenuItem("Start selected").apply {
            setOnAction { startSelected() }
            graphic = menuIcon(Feather.PLAY)
        }
        val stopItem = MenuItem("Stop selected").apply {
            setOnAction { stopSelected() }
            graphic = menuIcon(Feather.SQUARE)
        }
        val renameItem = MenuItem("Rename post…").apply {
            setOnAction { contextPost()?.let { rename(it) } }
            graphic = menuIcon(Feather.EDIT)
        }
        val bulkRenameItem = MenuItem("Auto rename selected").apply {
            setOnAction { bulkRenameSelected() }
            graphic = menuIcon(Feather.EDIT)
        }
        val deleteItem = MenuItem("Remove selected").apply {
            setOnAction { deleteSelected() }
            graphic = menuIcon(Feather.TRASH)
        }
        val locationItem = MenuItem("Open folder for this post").apply {
            visibleWhen(widgetsController.currentSettings.localSessionProperty)
            setOnAction { contextPost()?.let { openFileDirectory(it.path) } }
            graphic = menuIcon(Feather.FOLDER)
        }
        val urlItem = MenuItem("Open link for this post").apply {
            setOnAction { contextPost()?.let { openLink(it.url) } }
            graphic = menuIcon(Feather.LINK)
        }
        val postWindowItem = MenuItem("Open post window").apply {
            setOnAction { contextPost()?.let { openPostWindow(it) } }
            graphic = menuIcon(Feather.GRID)
        }
        val moveToTop = MenuItem("Move this post to top").apply {
            setOnAction { contextPost()?.let { move(it, MovePosition.TOP) } }
            graphic = menuIcon(Feather.CHEVRONS_UP)
        }
        val moveUp = MenuItem("Move this post up").apply {
            setOnAction { contextPost()?.let { move(it, MovePosition.UP) } }
            graphic = menuIcon(Feather.CHEVRON_UP)
        }
        val moveDown = MenuItem("Move this post down").apply {
            setOnAction { contextPost()?.let { move(it, MovePosition.DOWN) } }
            graphic = menuIcon(Feather.CHEVRON_DOWN)
        }
        val moveToBottom = MenuItem("Move this post to bottom").apply {
            setOnAction { contextPost()?.let { move(it, MovePosition.BOTTOM) } }
            graphic = menuIcon(Feather.CHEVRONS_DOWN)
        }
        return ContextMenu().apply {
            AppThemeManager.stylePopup(this)
            items.addAll(
                startItem,
                stopItem,
                bulkRenameItem,
                deleteItem,
                SeparatorMenuItem(),
                renameItem,
                locationItem,
                urlItem,
                postWindowItem,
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

        postController.updatePostActionsFlow.let { flow ->
            coroutineScope.launch {
                flow.collect { action ->
                    if (action.type != me.vripper.entities.PostActionType.TRIGGER) return@collect
                    runLater {
                        val postModel = postsById[action.postIdRef] ?: return@runLater
                        val before = snapshotPost(postModel)
                        postModel.actionState = action.state.name
                        postModel.actionError = action.lastError
                        postModel.missingFields = FXCollections.observableArrayList(action.missingFields)
                        val membershipChanged = applyPostMutation(postModel, before)
                        // Search matches actionState, so refresh only this row when its visibility flips.
                        if (membershipChanged) {
                            items.refreshItem(postModel)
                        }
                        publishAggregates()
                        // The automation column may be the active sort key.
                        requestSort()
                    }
                }
            }
        }

        postController.queueRanks.let { flow ->
            coroutineScope.launch {
                flow.collect { ranks ->
                    runLater { updateQueueRanks(ranks) }
                }
            }
        }

        postController.postStateUpdates.let { flow ->
            coroutineScope.launch {
                flow.collect(postUpdates::add)
            }
        }

        coroutineScope.launch {
            GuiEventBus.events.collect {
                when (it) {
                    GuiEventBus.LocalSession, GuiEventBus.RemoteSession -> {
                        // Seed the shared rank state; the state flow applies it to rows.
                        postController.getQueueState()
                    }

                    GuiEventBus.ChangingSession -> runLater {
                        placeholderState = PostsPlaceholderState.LOADING
                        items.items.clear()
                        postsById.clear()
                        clearPreviewCache()
                        selectedPosts.clear()
                        activePost = null
                        updateSelectionMetrics(emptyList())
                        resetAggregates()
                        publishAggregates()
                    }

                    is GuiEventBus.ConnectionFailure -> runLater {
                        placeholderState = PostsPlaceholderState.CONNECTION_FAILURE
                    }

                    is GuiEventBus.ConnectionRecovered -> runLater {
                        if (placeholderState == PostsPlaceholderState.CONNECTION_FAILURE) {
                            placeholderState = PostsPlaceholderState.EMPTY
                        }
                    }

                    else -> {}
                }
            }
        }
    }

    private fun applyPostUpdates(updates: List<PostStateUpdate>) {
        val membershipChanged = ArrayList<PostModel>()
        planPostUpdateOperations(updates).forEach { operation ->
            when (operation) {
                is PostUpdateOperation.Remove -> removePostsByIdsInternal(operation.ids)
                is PostUpdateOperation.Upsert -> {
                    val added = ArrayList<PostModel>()
                    operation.posts.forEach { post ->
                        upsertPostModel(post, added)?.let(membershipChanged::add)
                    }
                    if (added.isNotEmpty()) {
                        items.items.addAll(added)
                    }
                }
            }
        }
        if (updates.any { it.snapshot }) {
            placeholderState = PostsPlaceholderState.EMPTY
        }
        membershipChanged.forEach { items.refreshItem(it) }
        publishAggregates()
        // Sorting walks the whole list, so do it once per batch rather than once per post.
        requestSort()
    }

    private fun rebuildQueryCounts(query: String) {
        matchedPostIds.clear()
        PostStatusFilter.entries.forEach { matchedFilterCounts[it] = 0 }
        postsById.values.forEach { post ->
            if (postMatchesQuery(post, query)) {
                matchedPostIds.add(post.id)
                adjustMatchedFilterCounts(parseStatus(post.status), 1)
            }
        }
        publishFilterCounts()
    }

    private fun adjustMatchedFilterCounts(status: Status?, delta: Int) {
        matchedFilterCounts[PostStatusFilter.ALL] =
            (matchedFilterCounts[PostStatusFilter.ALL] ?: 0) + delta
        quickFilterForStatus(status)?.let { filter ->
            matchedFilterCounts[filter] = (matchedFilterCounts[filter] ?: 0) + delta
        }
    }

    private fun resetAggregates() {
        matchedPostIds.clear()
        PostStatusFilter.entries.forEach { matchedFilterCounts[it] = 0 }
        summaryTotalPosts = 0
        summaryDownloading = 0
        summaryQueued = 0
        summaryCompleted = 0
        summaryPaused = 0
        summaryErrors = 0
        summaryDoneImages = 0
        summaryTotalImages = 0
    }

    private fun publishAggregates() {
        publishSummary()
        publishFilterCounts()
    }

    private fun publishSummary() {
        val updated = PostsSummary(
            totalPosts = summaryTotalPosts,
            downloading = summaryDownloading,
            queued = summaryQueued,
            completed = summaryCompleted,
            paused = summaryPaused,
            errors = summaryErrors,
            doneImages = summaryDoneImages,
            totalImages = summaryTotalImages,
        )
        if (summaryProperty.get() != updated) {
            summaryProperty.set(updated)
        }
    }

    private fun publishFilterCounts() {
        val counts = PostStatusFilter.entries.associateWith { matchedFilterCounts[it] ?: 0 }
        if (filterCountsProperty.get() != counts) {
            filterCountsProperty.set(counts)
        }
    }

    private fun snapshotPost(post: PostModel): PostAggregate = PostAggregate(
        status = parseStatus(post.status),
        done = post.done,
        total = post.total,
        matched = post.id in matchedPostIds,
        filterMatched = postMatchesQuickFilter(
            post,
            quickFilterProperty.get() ?: PostStatusFilter.ALL,
        ),
    )

    private fun addSummaryPost(post: PostModel, status: Status? = parseStatus(post.status)) {
        summaryTotalPosts++
        summaryDoneImages += post.done
        summaryTotalImages += post.total
        adjustSummaryStatus(status, 1)
    }

    private fun removeSummaryPost(post: PostModel, status: Status? = parseStatus(post.status)) {
        summaryTotalPosts--
        summaryDoneImages -= post.done
        summaryTotalImages -= post.total
        adjustSummaryStatus(status, -1)
    }

    private fun adjustSummaryStatus(status: Status?, delta: Int) {
        when (status) {
            Status.PENDING -> summaryQueued += delta
            Status.DOWNLOADING -> summaryDownloading += delta
            Status.FINISHED -> summaryCompleted += delta
            Status.STOPPED -> summaryPaused += delta
            Status.ERROR -> summaryErrors += delta
            null -> {}
        }
    }

    private fun addPostAggregate(post: PostModel) {
        addSummaryPost(post)
        val matches = postMatchesQuery(post, filterQuery.orEmpty())
        if (matches) {
            matchedPostIds.add(post.id)
            adjustMatchedFilterCounts(parseStatus(post.status), 1)
        }
    }

    private fun removePostAggregate(post: PostModel) {
        removeSummaryPost(post)
        if (matchedPostIds.remove(post.id)) {
            adjustMatchedFilterCounts(parseStatus(post.status), -1)
        }
    }

    /**
     * Applies the aggregate delta for an in-place [PostModel] mutation and returns
     * whether the post's membership in the active search or quick filter changed.
     */
    private fun applyPostMutation(post: PostModel, before: PostAggregate): Boolean {
        val afterStatus = parseStatus(post.status)
        val nowFilterMatched = postMatchesQuickFilter(
            post,
            quickFilterProperty.get() ?: PostStatusFilter.ALL,
        )
        summaryDoneImages += post.done - before.done
        summaryTotalImages += post.total - before.total
        if (before.status != afterStatus) {
            adjustSummaryStatus(before.status, -1)
            adjustSummaryStatus(afterStatus, 1)
        }
        if (before.matched) {
            matchedPostIds.remove(post.id)
            adjustMatchedFilterCounts(before.status, -1)
        }
        val nowMatched = postMatchesQuery(post, filterQuery.orEmpty())
        if (nowMatched) {
            matchedPostIds.add(post.id)
            adjustMatchedFilterCounts(afterStatus, 1)
        }
        if (post.id in selectedPostIdsCache) {
            val wasActive = isActiveStatus(before.status)
            val nowActive = isActiveStatus(afterStatus)
            if (wasActive != nowActive) {
                selectedActiveCount += if (nowActive) 1 else -1
                canPauseSelectionProperty.set(selectedActiveCount > 0)
            }
        }
        return before.matched != nowMatched || before.filterMatched != nowFilterMatched
    }

    private fun isActiveStatus(status: Status?): Boolean =
        status == Status.PENDING || status == Status.DOWNLOADING

    private fun updateSelectionMetrics(posts: List<PostModel>) {
        selectedPostIdsCache.clear()
        var active = 0
        posts.forEach { post ->
            selectedPostIdsCache.add(post.id)
            if (isActiveStatus(parseStatus(post.status))) active++
        }
        selectedActiveCount = active
        canPauseSelectionProperty.set(active > 0)
    }

    /**
     * Inserts a new post model into [added] or mutates the existing one in place.
     * Returns the existing model when its filter membership flipped so the
     * caller can refresh just that row.
     */
    private fun upsertPostModel(post: Post, added: MutableList<PostModel>): PostModel? {
        val existing = postsById[post.id]
        if (existing == null) {
            val model = postController.toModel(post).also {
                it.order = postController.queueRanks.value.rankOf(post.id) ?: -1L
            }
            postsById[post.id] = model
            added += model
            addPostAggregate(model)
            return null
        }
        val before = snapshotPost(existing)
        existing.vgPostId = post.postId
        existing.vgThreadId = post.threadId
        existing.title = post.postTitle
        existing.status = post.status.name
        existing.progressCount = postController.progressCount(
            post.total, post.done, post.downloaded
        )
        existing.done = post.done
        existing.total = post.total
        existing.progress = postController.progress(post.total, post.done)
        existing.path = post.getDownloadFolder()
        existing.folderName = post.folderName
        return if (applyPostMutation(existing, before)) existing else null
    }

    private fun updateQueueRanks(ranks: QueueRanks) {
        if (applyQueueRanks(items.items, ranks)) {
            requestSort()
        }
    }

    private fun applyQueueRanks(
        posts: Iterable<PostModel>,
        ranks: QueueRanks = postController.queueRanks.value,
    ): Boolean {
        val ranksByPostId = ranks.ranksByPostId()
        var changed = false
        posts.forEach { post ->
            val rank = ranksByPostId[post.id] ?: -1L
            if (post.order != rank) {
                post.order = rank
                changed = true
            }
        }
        return changed
    }
}

internal data class SelectionResolution(
    val posts: List<PostModel>,
    val active: PostModel?,
)

internal fun resolveSelection(
    posts: List<PostModel>,
    active: PostModel?,
    ownedPosts: Map<Long, PostModel>,
): SelectionResolution {
    val validPosts = posts.filter { ownedPosts[it.id] === it }
    val resolvedActive = active?.let { selected ->
        validPosts.firstOrNull { it.id == selected.id }
    } ?: validPosts.lastOrNull()
    return SelectionResolution(validPosts, resolvedActive)
}

internal sealed interface PostUpdateOperation {
    data class Remove(val ids: List<Long>) : PostUpdateOperation
    data class Upsert(val posts: List<Post>) : PostUpdateOperation
}

/**
 * Coalesces removals that belong to the same UI update batch so JavaFX never sees a
 * selected row disappear while another row from the same batch is still selectable.
 */
internal fun planPostUpdateOperations(updates: List<PostStateUpdate>): List<PostUpdateOperation> {
    val operations = ArrayList<PostUpdateOperation>()
    val pendingRemovedIds = LinkedHashSet<Long>()
    fun flushRemovals() {
        if (pendingRemovedIds.isNotEmpty()) {
            operations += PostUpdateOperation.Remove(pendingRemovedIds.toList())
            pendingRemovedIds.clear()
        }
    }
    updates.forEach { update ->
        pendingRemovedIds.addAll(update.removedIds)
        if (update.upserts.isNotEmpty()) {
            flushRemovals()
            operations += PostUpdateOperation.Upsert(update.upserts)
        }
    }
    flushRemovals()
    return operations
}

internal fun pruneDeletedSelection(
    selectedPosts: MutableList<PostModel>,
    activePost: PostModel?,
    validIds: Set<Long>,
): PostModel? {
    selectedPosts.removeIf { it.id !in validIds }
    return activePost?.takeIf { it.id in validIds } ?: selectedPosts.lastOrNull()
}
