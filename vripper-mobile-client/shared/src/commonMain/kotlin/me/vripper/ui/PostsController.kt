package me.vripper.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.vripper.api.EndpointApi
import me.vripper.data.MovePosition
import me.vripper.data.Post
import me.vripper.data.PostMetadata
import me.vripper.data.QueueProgress
import me.vripper.data.QueueRanks

class PostsController(
    private val api: EndpointApi,
    private val scope: CoroutineScope,
) {
    private val _posts = MutableStateFlow<List<Post>>(emptyList())
    val posts: StateFlow<List<Post>> = _posts.asStateFlow()

    private val _queueProgress = MutableStateFlow(QueueProgress())
    val queueProgress: StateFlow<QueueProgress> = _queueProgress.asStateFlow()

    private val _queueRanks = MutableStateFlow(QueueRanks())
    val queueRanks: StateFlow<QueueRanks> = _queueRanks.asStateFlow()

    private val reducer = PostStateReducer()
    private val metadataNames = mutableMapOf<Long, List<String>>()
    private val renderTrigger = Channel<Unit>(Channel.CONFLATED)

    var isLoading by mutableStateOf(true)
        private set

    var isRefreshing by mutableStateOf(false)
        private set

    var isBusy by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var query by mutableStateOf("")
        private set

    private val previewsCache = mutableMapOf<Long, List<String>>()

    init {
        scope.launch {
            for (ignored in renderTrigger) {
                renderPosts()
            }
        }
        startObservers()
        scope.launch { refreshQueue() }
        scope.observeStream(
            { api.postStateUpdates(reducer) },
            onValue = ::applyUpdate,
            onError = ::postStateStreamError,
        )
    }

    fun onQueryChange(value: String) {
        query = value
    }

    fun clearError() {
        error = null
    }

    fun refresh() {
        scope.launch {
            isRefreshing = true
            try {
                val state = api.getPostState()
                applyUpdate(reducer.applySnapshot(state))
                refreshQueue()
                error = null
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.userMessage("Unable to load posts")
            } finally {
                isRefreshing = false
            }
        }
    }

    fun startAll() = action("Unable to start downloads") { api.startAllPosts() }

    fun stopAll() = action("Unable to stop downloads") { api.stopAllPosts() }

    fun start(postId: Long) = action("Unable to start download") { api.startPosts(listOf(postId)) }

    fun stop(postId: Long) = action("Unable to stop download") { api.stopPosts(listOf(postId)) }

    fun remove(postId: Long) = action("Unable to remove post") { api.removePosts(listOf(postId)) }

    fun rename(postId: Long, name: String) =
        action("Unable to rename post") { api.renamePost(postId, name.trim()) }

    fun renameToFirst(postId: Long) =
        action("Unable to rename post") { api.renameToFirst(listOf(postId)) }

    fun move(postId: Long, position: MovePosition) =
        action("Unable to move post") { api.movePost(postId, position) }

    fun scanLinks(links: String) {
        val input = links.trim()
        if (input.isEmpty()) return
        action("Unable to scan links") { api.scanLinks(input) }
    }

    suspend fun findPreviews(postId: Long): List<String> {
        previewsCache[postId]?.takeIf { it.isNotEmpty() }?.let { return it }
        return try {
            api.findPreviews(postId).also { previews ->
                if (previews.isNotEmpty()) {
                    previewsCache[postId] = previews
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            emptyList()
        }
    }

    fun clearCompleted() = action("Unable to clear finished posts") {
        val removed = api.clearCompletedPosts()
        if (removed.isNotEmpty()) {
            reducer.removeLocal(removed)
            removed.forEach { metadataNames.remove(it) }
            applyUpdate(PostStateUpdate(removedIds = removed))
        }
    }

    private fun action(errorFallback: String, block: suspend () -> Unit) {
        scope.launch {
            isBusy = true
            try {
                block()
                error = null
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.userMessage(errorFallback)
            } finally {
                isBusy = false
            }
        }
    }

    private suspend fun refreshQueue() {
        try {
            val queue = api.getQueueState()
            _queueProgress.value = queue.progress
            _queueRanks.value = queue.ranks
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (error == null) {
                error = t.userMessage("Unable to load posts")
            }
        }
    }

    private fun applyUpdate(update: PostStateUpdate) {
        if (update.snapshot) {
            isLoading = false
            error = null
        }
        update.removedIds.forEach { metadataNames.remove(it) }
        update.upserts.forEach { post ->
            if (post.resolvedNames.isNotEmpty()) {
                metadataNames[post.id] = post.resolvedNames
            }
        }
        renderTrigger.trySend(Unit)
    }

    private suspend fun renderPosts() {
        val current = reducer.postsSnapshot().map { post ->
            val names = metadataNames[post.id]
            if (names != null) post.copy(resolvedNames = names) else post
        }
        _posts.value = current
    }

    private fun startObservers() {
        scope.observeStream(api::onUpdateMetadata, ::applyMetadata, ::streamError)
        scope.observeStream(api::onQueueProgress, onValue = { _queueProgress.value = it })
        scope.observeStream(api::onQueueRanks, onValue = { _queueRanks.value = it })
    }

    private fun postStateStreamError(t: Throwable) {
        isLoading = false
        streamError(t)
    }

    private fun streamError(t: Throwable) {
        error = t.userMessage("Connection to the server was lost")
    }

    private fun applyMetadata(metadata: PostMetadata) {
        error = null
        metadataNames[metadata.postId] = metadata.resolvedNames
        renderTrigger.trySend(Unit)
    }
}
