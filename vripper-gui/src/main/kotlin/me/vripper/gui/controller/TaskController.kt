package me.vripper.gui.controller

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.vripper.entities.TaskEntity
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.model.TaskModel
import me.vripper.gui.utils.AppEndpointManager.currentAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.localAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.remoteAppEndpointService
import me.vripper.gui.utils.ChannelFlowBuilder
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.model.StateChangeType
import me.vripper.model.StateStreamEvent
import me.vripper.tasks.TaskStatus
import me.vripper.gui.fx.Controller

class TaskController : Controller() {

    private val taskScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val taskMap = MutableStateFlow<Map<Long, TaskModel>>(emptyMap())
    private val _tasksLoaded = MutableStateFlow(false)

    /** True after the task state stream has delivered its first snapshot. */
    val tasksLoaded: StateFlow<Boolean> = _tasksLoaded

    val tasks: StateFlow<List<TaskModel>> = taskMap
        .map { current ->
            current.values.sortedWith(
                compareByDescending<TaskModel> { it.updatedAt }.thenByDescending { it.id }
            )
        }
        .stateIn(taskScope, SharingStarted.Eagerly, emptyList())

    val runningTask: StateFlow<TaskModel?> = taskMap
        .map { current ->
            current.values
                .filter { it.status == TaskStatus.RUNNING }
                .maxWithOrNull(compareBy<TaskModel> { it.updatedAt }.thenBy { it.id })
        }
        .stateIn(taskScope, SharingStarted.Eagerly, null)

    private val taskChanges = ChannelFlowBuilder.build(
        localAppEndpointService::onTaskChanges,
        remoteAppEndpointService::onTaskChanges,
        "task-state",
    )

    init {
        taskScope.launch {
            taskChanges.collect(::applyStateEvent)
        }
        taskScope.launch {
            GuiEventBus.events.collect { event ->
                when (event) {
                    GuiEventBus.ChangingSession -> {
                        taskMap.value = emptyMap()
                        _tasksLoaded.value = false
                    }

                    else -> {}
                }
            }
        }
    }

    suspend fun dismiss(taskId: Long) {
        GuiErrorReporter.call("tasks.dismiss") { currentAppEndpointService().dismissTask(taskId) }
    }

    suspend fun clearAll() {
        GuiErrorReporter.call("tasks.clear") { currentAppEndpointService().clearTasks() }
    }

    private fun applyStateEvent(event: StateStreamEvent<TaskEntity>) {
        when (event) {
            is StateStreamEvent.Snapshot -> {
                taskMap.value = event.snapshot.items.associate { it.id to mapper(it) }
                _tasksLoaded.value = true
            }

            is StateStreamEvent.Change -> {
                _tasksLoaded.value = true
                val change = event.change
                when (change.type) {
                    StateChangeType.UPSERT -> change.item?.let { task ->
                        taskMap.update { current -> current + (task.id to mapper(task)) }
                    }

                    StateChangeType.DELETED -> taskMap.update { current -> current - change.id }
                    StateChangeType.CLEARED -> taskMap.value = emptyMap()
                }
            }
        }
    }

    private fun mapper(task: TaskEntity): TaskModel {
        return TaskModel(
            id = task.id,
            postEntityId = task.postEntityId,
            relatedPosts = task.relatedPosts,
            name = task.name,
            taskCategory = task.taskCategory,
            description = task.description,
            status = task.status,
            result = task.result,
            createdAt = task.createdAt,
            updatedAt = task.updatedAt,
        )
    }
}
