package me.vripper.services

import me.vripper.data.repositories.PostActionRepository
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import java.time.LocalDateTime

internal class PostActionStore(
    private val database: DatabaseExecutor,
    private val postActionRepository: PostActionRepository,
) {
    fun findPostAction(postEntityId: Long): PostActionEntity? {
        return database.readTransaction {
            postActionRepository.findByPostIdAndType(postEntityId, PostActionType.TRIGGER)
        }
    }

    suspend fun findPostActionAsync(postEntityId: Long): PostActionEntity? {
        return database.dbQuery {
            postActionRepository.findByPostIdAndType(postEntityId, PostActionType.TRIGGER)
        }
    }

    fun findPostProcessingAction(postEntityId: Long): PostActionEntity? {
        return database.readTransaction {
            postActionRepository.findByPostIdAndType(postEntityId, PostActionType.POST_PROCESSING)
        }
    }

    fun findAllPostActions(): List<PostActionEntity> {
        return database.readTransaction { postActionRepository.findAll() }
    }

    fun findNonTerminalPostActions(): List<PostActionEntity> {
        return database.readTransaction { postActionRepository.findNonTerminal() }
    }

    fun savePostAction(postAction: PostActionEntity): PostActionEntity {
        return database.writeTransaction { postActionRepository.save(postAction) }
    }

    fun updatePostAction(postAction: PostActionEntity): PostActionEntity {
        val updated = postAction.copy(updatedAt = LocalDateTime.now())
        database.writeTransaction { postActionRepository.update(updated) }
        return updated
    }

    fun deletePostAction(postEntityId: Long, type: PostActionType? = null) {
        database.writeTransaction {
            if (type == null) {
                postActionRepository.deleteByPostId(postEntityId)
            } else {
                postActionRepository.deleteByPostIdAndType(postEntityId, type)
            }
        }
    }
}
