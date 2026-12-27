package me.vripper.web.restendpoints

import kotlinx.coroutines.runBlocking
import me.vripper.entities.TaskEntity
import me.vripper.model.StateSnapshot
import me.vripper.services.IAppEndpointService
import me.vripper.web.restendpoints.domain.TaskRequest
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api")
class TaskRestEndpoint : KoinComponent {

    private val appEndpointService: IAppEndpointService by inject(named("localAppEndpointService"))

    @GetMapping("/tasks")
    @ResponseStatus(value = HttpStatus.OK)
    fun tasks(): StateSnapshot<TaskEntity> {
        return runBlocking { appEndpointService.getTaskState() }
    }

    @PostMapping("/tasks/clear")
    @ResponseStatus(value = HttpStatus.OK)
    fun clearTasks() {
        runBlocking { appEndpointService.clearTasks() }
    }

    @PostMapping("/tasks/dismiss")
    @ResponseStatus(value = HttpStatus.OK)
    fun dismissTask(@RequestBody request: TaskRequest) {
        runBlocking { appEndpointService.dismissTask(request.taskId) }
    }
}
