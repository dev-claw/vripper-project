package me.vripper.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import me.vripper.data.repositories.TaskRepository
import me.vripper.entities.TaskEntity
import me.vripper.event.*
import me.vripper.tasks.ITask
import me.vripper.tasks.TaskPostRef
import me.vripper.tasks.TaskResult
import me.vripper.tasks.TaskStatus
import me.vripper.utilities.LoggerDelegate
import java.time.LocalDateTime

/**
 * Template-method runner for [ITask] implementations.
 *
 * The service owns the whole persisted task lifecycle (register -> mark RUNNING ->
 * execute -> complete) and turns both returned [TaskResult]s and thrown exceptions into
 * persisted terminal states. Tasks themselves are stateless and return an immutable
 * [TaskResult].
 */
internal class TaskService(
    private val taskRepository: TaskRepository,
    private val eventBus: EventBus,
    private val dataAccessService: DataAccessService,
    private val database: DatabaseExecutor = DatabaseExecutor(),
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

    fun submit(task: ITask): Job = launchTask(task)

    /** Runs [task] and exposes its immutable result to callers that need to inspect it. */
    fun submitForResult(task: ITask): Deferred<TaskResult> = launchTask(task)

    private fun launchTask(task: ITask): Deferred<TaskResult> {
        val taskEntity = runCatching { register(task) }
            .onFailure { log.error("Unable to persist task ${task.title}", it) }
            .getOrNull()

        return taskRunner.async {
            if (taskEntity != null) {
                runCatching { markRunning(taskEntity.id) }
                    .onFailure { log.error("Unable to mark task ${taskEntity.id} as running", it) }
            }
            increment()
            try {
                val outcome = try {
                    task.run()
                } catch (e: CancellationException) {
                    log.debug("Task {} cancelled", task.title)
                    throw e
                } catch (e: Exception) {
                    log.error("Task ${task.title} failed", e)
                    TaskResult.failure(e.message ?: e.toString())
                }
                if (taskEntity != null) {
                    runCatching { complete(taskEntity.id, outcome.status, outcome.result) }
                        .onFailure { log.error("Unable to complete task ${taskEntity.id}", it) }
                }
                outcome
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
        val saved = database.writeTransaction { taskRepository.save(taskEntity) }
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
        val current = database.readTransaction { taskRepository.findById(taskId) } ?: return
        val updated = current.copy(
            status = status,
            result = result,
            updatedAt = LocalDateTime.now(),
        )
        database.writeTransaction { taskRepository.update(updated) }
        log.debug("[{}] Publishing event: TaskUpdateEvent for task {}", System.currentTimeMillis(), taskId)
        eventBus.publishEvent(TaskUpdateEvent(updated))
    }

    fun findAll(): List<TaskEntity> {
        return database.readTransaction { taskRepository.findAll() }
    }

    suspend fun findAllAsync(): List<TaskEntity> {
        return database.dbQuery { taskRepository.findAll() }
    }

    suspend fun findByPostEntityIdAsync(postEntityId: Long): List<TaskEntity> {
        return database.dbQuery { taskRepository.findAll().filter { it.postEntityId == postEntityId } }
    }

    fun clear() {
        database.writeTransaction { taskRepository.deleteAll() }
        log.debug("[{}] Publishing event: TaskClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(TaskClearEvent())
    }

    suspend fun clearAsync() {
        database.writeTransactionAsync { taskRepository.deleteAll() }
        log.debug("[{}] Publishing event: TaskClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(TaskClearEvent())
    }

    suspend fun dismissAsync(taskId: Long) {
        database.writeTransactionAsync { taskRepository.deleteById(taskId) }
        log.debug("[{}] Publishing event: TaskDismissEvent for task {}", System.currentTimeMillis(), taskId)
        eventBus.publishEvent(TaskDismissEvent(taskId))
    }
}
