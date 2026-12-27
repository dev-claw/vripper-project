package me.vripper.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import me.vripper.data.repositories.TaskRepository
import me.vripper.entities.TaskEntity
import me.vripper.event.EventBus
import me.vripper.event.LoadingTasks
import me.vripper.event.TaskChangeEvent
import me.vripper.model.StateChange
import me.vripper.model.StateChangeType
import me.vripper.model.StateSnapshot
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
    private val stream = StateStream<TaskEntity>(eventBus) { TaskChangeEvent(it) }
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
        return stream.mutate {
            val saved = database.writeTransaction { taskRepository.save(taskEntity) }
            log.debug("[{}] Publishing task upsert for task {}", System.currentTimeMillis(), saved.id)
            StateChange(0, saved.id, StateChangeType.UPSERT, saved)
        }!!.item!!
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
        stream.mutate {
            val updated = database.writeTransaction {
                val current = taskRepository.findById(taskId) ?: return@writeTransaction null
                val candidate = current.copy(
                    status = status,
                    result = result,
                    updatedAt = LocalDateTime.now(),
                )
                if (taskRepository.update(candidate) == 0) null else candidate
            } ?: return@mutate null
            log.debug("[{}] Publishing task upsert for task {}", System.currentTimeMillis(), taskId)
            StateChange(0, updated.id, StateChangeType.UPSERT, updated)
        }
    }

    fun createSnapshot(): StateSnapshot<TaskEntity> =
        stream.snapshot { database.readTransaction { taskRepository.findAll() } }

    suspend fun createSnapshotAsync(): StateSnapshot<TaskEntity> =
        withContext(Dispatchers.IO) { createSnapshot() }

    fun findAll(): List<TaskEntity> = createSnapshot().items

    suspend fun findAllAsync(): List<TaskEntity> = createSnapshotAsync().items

    suspend fun findByPostEntityIdAsync(postEntityId: Long): List<TaskEntity> =
        createSnapshotAsync().items.filter { it.postEntityId == postEntityId }

    fun clear() {
        stream.mutate {
            database.writeTransaction { taskRepository.deleteAll() }
            log.debug("[{}] Publishing task clear", System.currentTimeMillis())
            StateChange<TaskEntity>(0, 0, StateChangeType.CLEARED)
        }
    }

    suspend fun clearAsync() {
        withContext(Dispatchers.IO) { clear() }
    }

    suspend fun dismissAsync(taskId: Long) {
        withContext(Dispatchers.IO) {
            stream.mutate {
                val affected = database.writeTransaction { taskRepository.deleteById(taskId) }
                if (affected == 0) return@mutate null
                log.debug("[{}] Publishing task delete for task {}", System.currentTimeMillis(), taskId)
                StateChange<TaskEntity>(0, taskId, StateChangeType.DELETED)
            }
        }
    }
}
