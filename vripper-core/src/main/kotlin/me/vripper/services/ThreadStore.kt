package me.vripper.services

import me.vripper.data.repositories.ThreadRepository
import me.vripper.entities.ThreadEntity
import me.vripper.event.EventBus
import me.vripper.event.ThreadClearEvent
import me.vripper.event.ThreadCreateEvent
import me.vripper.event.ThreadDeleteEvent
import me.vripper.event.ThreadUpdateEvent
import me.vripper.utilities.LoggerDelegate
import java.util.Optional

internal class ThreadStore(
    private val database: DatabaseExecutor,
    private val threadRepository: ThreadRepository,
    private val eventBus: EventBus,
) {
    private val log by LoggerDelegate()

    fun save(threadEntity: ThreadEntity) {
        val savedThread = database.writeTransaction { threadRepository.save(threadEntity) }
        log.debug("[{}] Publishing event: ThreadCreateEvent for thread {}", System.currentTimeMillis(), savedThread.id)
        eventBus.publishEvent(ThreadCreateEvent(savedThread))
    }

    suspend fun saveThreadAsync(threadEntity: ThreadEntity) {
        val savedThread = database.writeTransactionAsync { threadRepository.save(threadEntity) }
        log.debug("[{}] Publishing event: ThreadCreateEvent for thread {}", System.currentTimeMillis(), savedThread.id)
        eventBus.publishEvent(ThreadCreateEvent(savedThread))
    }

    fun update(threadEntity: ThreadEntity) {
        database.writeTransaction { threadRepository.update(threadEntity) }
        log.debug("[{}] Publishing event: ThreadUpdateEvent for thread {}", System.currentTimeMillis(), threadEntity.id)
        eventBus.publishEvent(ThreadUpdateEvent(threadEntity))
    }

    fun removeThread(threadId: Long) {
        database.writeTransaction { threadRepository.deleteByThreadId(threadId) }
        log.debug("[{}] Publishing event: ThreadDeleteEvent for thread {}", System.currentTimeMillis(), threadId)
        eventBus.publishEvent(ThreadDeleteEvent(threadId))
    }

    suspend fun removeThreadAsync(threadId: Long) {
        database.writeTransactionAsync { threadRepository.deleteByThreadId(threadId) }
        log.debug("[{}] Publishing event: ThreadDeleteEvent for thread {}", System.currentTimeMillis(), threadId)
        eventBus.publishEvent(ThreadDeleteEvent(threadId))
    }

    fun clearQueueLinks() {
        database.writeTransaction { threadRepository.deleteAll() }
        log.debug("[{}] Publishing event: ThreadClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(ThreadClearEvent())
    }

    suspend fun clearQueueLinksAsync() {
        database.writeTransactionAsync { threadRepository.deleteAll() }
        log.debug("[{}] Publishing event: ThreadClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(ThreadClearEvent())
    }

    fun findAllThreads(): List<ThreadEntity> {
        return database.readTransaction { threadRepository.findAll() }
    }

    suspend fun findAllThreadsAsync(): List<ThreadEntity> {
        return database.dbQuery { threadRepository.findAll() }
    }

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
