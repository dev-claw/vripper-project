package me.vripper.data.repositories

import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType

internal interface PostActionRepository {
    fun save(postAction: PostActionEntity): PostActionEntity
    fun findByPostIdAndType(postIdRef: Long, type: PostActionType): PostActionEntity?
    fun findAll(): List<PostActionEntity>
    fun findNonTerminal(): List<PostActionEntity>
    fun update(postAction: PostActionEntity)
    fun deleteByPostId(postIdRef: Long)
    fun deleteByPostIdAndType(postIdRef: Long, type: PostActionType)
    fun deleteAllByPostIds(postIds: List<Long>)
}
