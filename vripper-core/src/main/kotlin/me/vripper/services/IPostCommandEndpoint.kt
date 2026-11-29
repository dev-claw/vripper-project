package me.vripper.services

import me.vripper.entities.CustomField
import me.vripper.entities.PostActionEntity

interface IPostCommandEndpoint {

    enum class ScanOrigin(val str: String) {
        GENERIC("Generic"),
        PASTED("Pasted"),
        CLIPBOARD("Clipboard"),
        DROPPED("Dropped"),
    }

    suspend fun scanLinks(postLinks: String, origin: ScanOrigin = ScanOrigin.GENERIC)
    suspend fun restartAll(postEntityIds: List<Long> = listOf())
    suspend fun remove(postEntityIds: List<Long>, deleteImages: Boolean = false)
    suspend fun stopAll(postEntityIds: List<Long> = emptyList())
    suspend fun clearCompleted(deleteImages: Boolean = false): List<Long>
    suspend fun rename(postEntityId: Long, newName: String)
    suspend fun renameToFirst(postEntityIds: List<Long>)
    suspend fun findPostAction(postEntityId: Long): PostActionEntity?
    suspend fun findAllPostActions(): List<PostActionEntity>
    suspend fun runPostAction(postEntityId: Long)
    suspend fun retryPostAction(postEntityId: Long)
    suspend fun skipPostAction(postEntityId: Long)
    suspend fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>)
}
