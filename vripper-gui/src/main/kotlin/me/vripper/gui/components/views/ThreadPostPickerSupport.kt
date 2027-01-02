package me.vripper.gui.components.views

import me.vripper.gui.components.PostQuickFilter
import me.vripper.gui.model.ThreadModel
import me.vripper.gui.model.ThreadSelectionModel
import java.util.*

/**
 * Header context for the in-workspace post picker. Built from the library's
 * [ThreadModel] when the picker is opened from a row, or from notification
 * hints when a thread is not in the current list yet. Missing fields are filled
 * from the loaded `PostSelection` payload where possible.
 */
internal data class ThreadPostPickerContext(
    val threadId: Long,
    val title: String = "",
    val link: String = "",
    val forum: String = "",
    val prefixId: String = "",
    val total: Int? = null,
    val replyCount: Int? = null,
    val views: Int? = null,
    val open: Boolean? = null,
    val sticky: Boolean = false,
) {
    fun withPayload(posts: List<ThreadSelectionModel>): ThreadPostPickerContext {
        val post = posts.firstOrNull()
        val loadedCount = posts.size.takeIf { it > 0 }
        val resolvedTotal = total ?: loadedCount
        val resolvedReplyCount = replyCount ?: loadedCount?.let { (it - 1).coerceAtLeast(0) }
        if (post == null) {
            return copy(total = resolvedTotal, replyCount = resolvedReplyCount)
        }
        return copy(
            title = title.ifBlank { post.threadTitle },
            forum = forum.ifBlank { post.forum },
            prefixId = prefixId.ifBlank { post.prefixId },
            total = resolvedTotal,
            replyCount = resolvedReplyCount,
        )
    }

    companion object {
        fun fromThread(thread: ThreadModel): ThreadPostPickerContext = ThreadPostPickerContext(
            threadId = thread.threadId,
            title = thread.title,
            link = thread.link,
            forum = thread.forum,
            prefixId = thread.prefixId,
            total = thread.total,
            replyCount = thread.replyCount,
            views = thread.views,
            open = thread.open,
            sticky = thread.sticky,
        )

        fun fromHints(threadId: Long, title: String = "", link: String = ""): ThreadPostPickerContext =
            ThreadPostPickerContext(threadId = threadId, title = title, link = link)
    }
}

/** Persisted column ids for optional post-picker columns, distinct from the legacy modal ids. */
internal object PostPickerColumnIds {
    const val POST_INDEX = "postIndex"
    const val PREFIX = "prefixId"
    const val URL = "url"
    const val HOSTS = "postHosts"
    const val AUTHOR = "author"
    const val POST_DATE = "postDate"
    const val EDITED = "edited"
    const val POST_ID = "postId"
}

internal data class PostFilterCounts(
    val all: Int = 0,
    val withImages: Int = 0,
    val noImages: Int = 0,
)

internal fun matchesPostQuery(post: ThreadSelectionModel, query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return post.title.contains(needle, ignoreCase = true) ||
            post.author.contains(needle, ignoreCase = true) ||
            post.hosts.contains(needle, ignoreCase = true) ||
            post.url.contains(needle, ignoreCase = true) ||
            post.postId.toString().contains(needle) ||
            post.index.toString().contains(needle) ||
            post.postDate.contains(needle, ignoreCase = true) ||
            post.edited.contains(needle, ignoreCase = true)
}

internal fun matchesPostQuickFilter(post: ThreadSelectionModel, filter: PostQuickFilter): Boolean =
    when (filter) {
        PostQuickFilter.ALL -> true
        PostQuickFilter.WITH_IMAGES -> post.imageCount > 0
        PostQuickFilter.NO_IMAGES -> post.imageCount <= 0
    }

internal fun countPostsForFilter(
    posts: Iterable<ThreadSelectionModel>,
    query: String,
): PostFilterCounts {
    var all = 0
    var withImages = 0
    var noImages = 0
    posts.forEach { post ->
        if (matchesPostQuery(post, query)) {
            all += 1
            if (post.imageCount > 0) withImages += 1 else noImages += 1
        }
    }
    return PostFilterCounts(all, withImages, noImages)
}

internal fun sortPostsForPicker(posts: List<ThreadSelectionModel>): List<ThreadSelectionModel> =
    posts.sortedWith(
        compareByDescending<ThreadSelectionModel> { it.index }
            .thenByDescending { it.postId }
    )

internal fun sumPostImages(posts: Iterable<ThreadSelectionModel>): Int =
    posts.sumOf { it.imageCount }

internal fun formatPostHosts(hosts: String): String =
    hosts.split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
        .ifBlank { "—" }

internal fun postPickerKicker(forum: String, prefixId: String, threadId: Long): String = buildList {
    if (forum.isNotBlank()) add(forum.trim())
    if (prefixId.isNotBlank()) add("Prefix ${prefixId.trim()}")
    if (threadId > 0L) add("Thread #$threadId")
}.joinToString(" · ").ifBlank { "Thread" }.uppercase(Locale.ROOT)

internal fun postPickerTitle(threadTitle: String, forum: String, threadId: Long): String =
    threadTitle.ifBlank {
        if (threadId > 0L) "Thread #$threadId" else forum.ifBlank { "Thread" }
    }

/**
 * Namespaced, collision-free cache key for a picker post's hover previews.
 * The thread/post pair is encoded as a string instead of bit-packing into a
 * [Long], so ids outside the 32-bit forum-id range can never collide.
 */
internal fun postPreviewCacheKey(threadId: Long, postId: Long): String =
    "thread-post:$threadId:$postId"

internal fun queuedStatusMessage(posts: Int, images: Int): String {
    val postWord = if (posts == 1) "post" else "posts"
    val imageWord = if (images == 1) "image" else "images"
    return "Queued $posts $postWord · $images $imageWord"
}
