package me.vripper.web.restendpoints

import kotlinx.coroutines.runBlocking
import me.vripper.entities.TaskEntity
import me.vripper.model.StateSnapshot
import me.vripper.model.Subscription
import me.vripper.model.Thread
import me.vripper.services.IAppEndpointService
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api")
class StateRestEndpoint : KoinComponent {

    private val appEndpointService: IAppEndpointService by inject(named("localAppEndpointService"))

    @GetMapping("/thread/state")
    @ResponseStatus(value = HttpStatus.OK)
    fun threadState(): StateSnapshot<Thread> = runBlocking { appEndpointService.getThreadState() }

    @GetMapping("/subscription/state")
    @ResponseStatus(value = HttpStatus.OK)
    fun subscriptionState(): StateSnapshot<Subscription> = runBlocking { appEndpointService.getSubscriptionState() }

    @GetMapping("/task/state")
    @ResponseStatus(value = HttpStatus.OK)
    fun taskState(): StateSnapshot<TaskEntity> = runBlocking { appEndpointService.getTaskState() }
}
