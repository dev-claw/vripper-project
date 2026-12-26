package me.vripper.entities

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.LocalDateTime

@Serializable
data class PostEntity(
    val id: Long = -1,
    val postTitle: String,
    val threadTitle: String,
    val forum: String,
    val prefixId: String = "",
    val url: String,
    val token: String,
    val vgPostId: Long,
    val vgThreadId: Long,
    val total: Int,
    val hosts: Set<String>,
    val downloadDirectory: String,
    @Contextual val addedOn: LocalDateTime = LocalDateTime.now(),
    val folderName: String,
    val status: Status = Status.STOPPED,
    val done: Int = 0,
    val size: Long = -1,
    val downloaded: Long = 0,
    val author: String = "",
    val userId: Long = -1,
    val postDate: String = "",
    val edited: String = "",
    val revision: Long = 0,
)
