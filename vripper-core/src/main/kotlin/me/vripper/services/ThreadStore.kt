package me.vripper.services

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.vripper.data.repositories.ThreadRepository
import me.vripper.entities.ThreadEntity
import me.vripper.event.EventBus
import me.vripper.event.ThreadChangeEvent
import me.vripper.model.StateChange
import me.vripper.model.StateChangeType
import me.vripper.model.StateSnapshot
import me.vripper.utilities.LoggerDelegate
import java.util.Optional

internal class ThreadStore(
    private val database: DatabaseExecutor,
    private val threadRepository: ThreadRepository,
    private val eventBus: EventBus,
) {
    private val log by LoggerDelegate()
    private val stream = StateStream<ThreadEntity>(eventBus) { ThreadChangeEvent(it) }

    fun save(threadEntity: ThreadEntity) {
        stream.mutate {
            val saved = database.writeTransaction { threadRepository.save(threadEntity) }
            log.debug("[{}] Publishing thread upsert for thread {}", System.currentTimeMillis(), saved.threadId)
            StateChange(0, saved.threadId, StateChangeType.UPSERT, saved)
        }
    }

    suspend fun saveThreadAsync(threadEntity: ThreadEntity) =
        withContext(Dispatchers.IO) { save(threadEntity) }

    fun update(threadEntity: ThreadEntity) {
        stream.mutate {
            val affected = database.writeTransaction { threadRepository.update(threadEntity) }
            if (affected == 0) return@mutate null
            log.debug("[{}] Publishing thread upsert for thread {}", System.currentTimeMillis(), threadEntity.threadId)
            StateChange(0, threadEntity.threadId, StateChangeType.UPSERT, threadEntity)
        }
    }

    fun removeThread(threadId: Long) {
        stream.mutate {
            val affected = database.writeTransaction { threadRepository.deleteByThreadId(threadId) }
            if (affected == 0) return@mutate null
            log.debug("[{}] Publishing thread delete for thread {}", System.currentTimeMillis(), threadId)
            StateChange<ThreadEntity>(0, threadId, StateChangeType.DELETED)
        }
    }

    suspend fun removeThreadAsync(threadId: Long) {
        withContext(Dispatchers.IO) { removeThread(threadId) }
    }

    fun clearQueueLinks() {
        stream.mutate {
            database.writeTransaction { threadRepository.deleteAll() }
            log.debug("[{}] Publishing thread clear", System.currentTimeMillis())
            StateChange<ThreadEntity>(0, 0, StateChangeType.CLEARED)
        }
    }

    suspend fun clearQueueLinksAsync() {
        withContext(Dispatchers.IO) { clearQueueLinks() }
    }

    fun createSnapshot(): StateSnapshot<ThreadEntity> =
        stream.snapshot { database.readTransaction { threadRepository.findAll() } }

    suspend fun createSnapshotAsync(): StateSnapshot<ThreadEntity> =
        withContext(Dispatchers.IO) { createSnapshot() }

    fun findAllThreads(): List<ThreadEntity> = createSnapshot().items

    suspend fun findAllThreadsAsync(): List<ThreadEntity> = createSnapshotAsync().items

    fun findThreadById(id: Long): Optional<ThreadEntity> {
        return database.readTransaction { threadRepository.findById(id) }
    }

    fun findThreadByThreadId(threadId: Long): Optional<ThreadEntity> {
        return database.readTransaction { threadRepository.findByThreadId(threadId) }
    }

    suspend fun findThreadByThreadIdAsync(threadId: Long): Optional<ThreadEntity> {
        return database.dbQuery { threadRepository.findByThreadId(threadId) }
    }
}
