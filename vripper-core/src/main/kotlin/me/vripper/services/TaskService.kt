package me.vripper.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import me.vripper.data.repositories.TaskRepository
import me.vripper.entities.TaskEntity
import me.vripper.event.*
import me.vripper.tasks.ITask
import me.vripper.tasks.TaskPostRef
import me.vripper.tasks.TaskStatus
import me.vripper.utilities.BenchmarkMetrics
import me.vripper.utilities.DatabaseManager
import me.vripper.utilities.LoggerDelegate
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import java.time.LocalDateTime

internal class TaskService(
    private val taskRepository: TaskRepository,
    private val eventBus: EventBus,
    private val dataAccessService: DataAccessService,
) {
    private var taskRunner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val log by LoggerDelegate()
    private var current = 0

    fun start() {
        if (taskRunner.coroutineContext[Job]?.isActive != true) {
            taskRunner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }
    }

    fun stop() {
        taskRunner.cancel()
    }

    fun submit(task: ITask): Job {
        val taskEntity = runCatching { register(task) }
            .onFailure { log.error("Unable to persist task ${task.title}", it) }
            .getOrNull()

        return taskRunner.launch {
            if (taskEntity != null) {
                runCatching { markRunning(taskEntity.id) }
                    .onFailure { log.error("Unable to mark task ${taskEntity.id} as running", it) }
            }
            increment()
            try {
                task.run()
                if (taskEntity != null) {
                    runCatching { complete(taskEntity.id, task.status, task.result) }
                        .onFailure { log.error("Unable to complete task ${taskEntity.id}", it) }
                }
            } catch (e: CancellationException) {
                log.debug("Task {} cancelled", task.title)
                throw e
            } catch (e: Exception) {
                log.error("Task ${task.title} failed", e)
                if (taskEntity != null) {
                    runCatching {
                        complete(taskEntity.id, TaskStatus.FAILURE, e.message ?: e.toString())
                    }.onFailure { log.error("Unable to mark task ${taskEntity.id} as failed", it) }
                }
            } finally {
                decrement()
            }
        }
    }

    @Synchronized
    fun increment() {
        if (current == 0) {
            eventBus.publishEvent(LoadingTasks(true))
        }
        current += 1
    }

    @Synchronized
    fun decrement() {
        current -= 1
        if (current == 0) {
            eventBus.publishEvent(LoadingTasks(false))
        }
    }

    fun register(task: ITask): TaskEntity {
        val relatedPosts = resolveRelatedPosts(task)
        val taskEntity = TaskEntity(
            postEntityId = task.postEntityId ?: relatedPosts.firstNotNullOfOrNull { it.postEntityId },
            relatedPosts = relatedPosts,
            name = task.title,
            taskCategory = task.category,
            description = task.description,
        )
        val saved = DatabaseManager.writeTransaction { taskRepository.save(taskEntity) }
        log.debug("[{}] Publishing event: TaskCreateEvent for task {}", System.currentTimeMillis(), saved.id)
        eventBus.publishEvent(TaskCreateEvent(saved))
        return saved
    }

    private fun resolveRelatedPosts(task: ITask): List<TaskPostRef> {
        return task.relatedPosts
            .map { ref ->
                if (ref.url.isBlank() && ref.postEntityId != null) {
                    val post = runCatching { dataAccessService.findPostByEntityId(ref.postEntityId) }.getOrNull()
                    if (post == null) {
                        ref
                    } else {
                        ref.copy(
                            postId = ref.postId ?: post.vgPostId,
                            threadId = ref.threadId ?: post.vgThreadId,
                            url = post.url,
                            title = ref.title.ifBlank { post.postTitle },
                        )
                    }
                } else {
                    ref
                }
            }
            .distinctBy {
                it.postEntityId ?: (it.threadId to it.postId) ?: it.url
            }
    }

    fun markRunning(taskId: Long) {
        update(taskId, TaskStatus.RUNNING, "")
    }

    fun complete(taskId: Long, status: TaskStatus, result: String) {
        update(taskId, status, result)
    }

    private fun update(taskId: Long, status: TaskStatus, result: String) {
        val current = DatabaseManager.readTransaction { taskRepository.findById(taskId) } ?: return
        val updated = current.copy(
            status = status,
            result = result,
            updatedAt = LocalDateTime.now(),
        )
        DatabaseManager.writeTransaction { taskRepository.update(updated) }
        log.debug("[{}] Publishing event: TaskUpdateEvent for task {}", System.currentTimeMillis(), taskId)
        eventBus.publishEvent(TaskUpdateEvent(updated))
    }

    fun findAll(): List<TaskEntity> {
        return DatabaseManager.readTransaction { taskRepository.findAll() }
    }

    suspend fun findAllAsync(): List<TaskEntity> {
        return dbQuery { taskRepository.findAll() }
    }

    suspend fun findByPostEntityIdAsync(postEntityId: Long): List<TaskEntity> {
        return dbQuery { taskRepository.findAll().filter { it.postEntityId == postEntityId } }
    }

    fun clear() {
        DatabaseManager.writeTransaction { taskRepository.deleteAll() }
        log.debug("[{}] Publishing event: TaskClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(TaskClearEvent())
    }

    suspend fun clearAsync() {
        DatabaseManager.writeTransactionAsync { taskRepository.deleteAll() }
        log.debug("[{}] Publishing event: TaskClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(TaskClearEvent())
    }

    suspend fun dismissAsync(taskId: Long) {
        DatabaseManager.writeTransactionAsync { taskRepository.deleteById(taskId) }
        log.debug("[{}] Publishing event: TaskDismissEvent for task {}", System.currentTimeMillis(), taskId)
        eventBus.publishEvent(TaskDismissEvent(taskId))
    }

    private suspend fun <T> dbQuery(block: suspend Transaction.() -> T): T {
        if (!BenchmarkMetrics.enabled) {
            return newSuspendedTransaction(Dispatchers.IO) { block() }
        }
        val startedAt = System.nanoTime()
        try {
            return newSuspendedTransaction(Dispatchers.IO) { block() }
        } finally {
            BenchmarkMetrics.recordDb("read-async", System.nanoTime() - startedAt)
        }
    }
}
