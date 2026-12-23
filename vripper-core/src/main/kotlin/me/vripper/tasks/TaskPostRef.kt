package me.vripper.tasks

import kotlinx.serialization.Serializable
import me.vripper.entities.PostEntity

/**
 * A post (or posts) a task is working on. Kept explicit on the task so the UI can show
 * what the task is about and link back to the forum instead of guessing from free text.
 */
@Serializable
data class TaskPostRef(
    val postEntityId: Long? = null,
    val postId: Long? = null,
    val threadId: Long? = null,
    val url: String = "",
    val title: String = "",
) {
    fun displayLabel(): String = when {
        postId != null -> "Post #$postId"
        postEntityId != null -> "Post #$postEntityId"
        threadId != null -> "Thread #$threadId"
        else -> url
    }

    fun displayTooltip(): String = buildString {
        append(displayLabel())
        if (title.isNotBlank()) {
            append('\n')
            append(title)
        }
        if (url.isNotBlank()) {
            append('\n')
            append(url)
        }
    }
}

internal fun PostEntity.toTaskPostRef(): TaskPostRef = TaskPostRef(
    postEntityId = id,
    postId = vgPostId,
    threadId = vgThreadId,
    url = url,
    title = postTitle,
)
