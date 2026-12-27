package me.vripper.services

import kotlinx.coroutines.flow.Flow
import me.vripper.entities.TaskEntity
import me.vripper.model.StateSnapshot
import me.vripper.model.StateStreamEvent

interface ITaskEndpoint {
    suspend fun getTaskState(): StateSnapshot<TaskEntity>
    suspend fun findTasksByPostEntityId(postEntityId: Long): List<TaskEntity>
    fun onTaskChanges(): Flow<StateStreamEvent<TaskEntity>>
    suspend fun dismissTask(taskId: Long)
    suspend fun clearTasks()
}
