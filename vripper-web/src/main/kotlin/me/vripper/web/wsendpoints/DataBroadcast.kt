package me.vripper.web.wsendpoints

import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import kotlinx.coroutines.*
import me.vripper.model.StateStreamEvent
import me.vripper.services.IAppEndpointService
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Service

@Service
class DataBroadcast(
    private val template: SimpMessagingTemplate
) : KoinComponent {

    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val appEndpointService: IAppEndpointService by inject(named("localAppEndpointService"))

    @OptIn(FlowPreview::class)
    @PostConstruct
    private fun run() {
        runBlocking {
            appEndpointService.initLogger()
        }
        coroutineScope.launch {
            appEndpointService.onPostChanges().collect {
                template.convertAndSend("/topic/posts", it)
            }
        }

        coroutineScope.launch {
            appEndpointService.onQueueProgress().collect {
                template.convertAndSend("/topic/queue-progress", it)
            }
        }

        coroutineScope.launch {
            appEndpointService.onQueueRanks().collect {
                template.convertAndSend("/topic/queue-ranks", it)
            }
        }

        coroutineScope.launch {
            appEndpointService.onDownloadSpeed().collect {
                template.convertAndSend("/topic/download-speed", it)
            }
        }

        coroutineScope.launch {
            appEndpointService.onVGUserUpdate().collect {
                template.convertAndSend("/topic/vg-username", it)
            }
        }

        coroutineScope.launch {
            appEndpointService.onErrorCountUpdate().collect {
                template.convertAndSend("/topic/error-count", it)
            }
        }

        coroutineScope.launch {
            appEndpointService.onTasksRunning().collect {
                template.convertAndSend("/topic/loading", it)
            }
        }

        coroutineScope.launch {
            appEndpointService.onUpdateImages().collect {
                template.convertAndSend("/topic/images/${it.postEntityId}", listOf(it))
            }
        }

        coroutineScope.launch {
            appEndpointService.onThreadChanges().collect { event ->
                when (event) {
                    is StateStreamEvent.Snapshot -> template.convertAndSend("/topic/threads", event.snapshot)
                    is StateStreamEvent.Change -> template.convertAndSend("/topic/threads", event.change)
                }
            }
        }

        coroutineScope.launch {
            appEndpointService.onSubscriptionChanges().collect { event ->
                when (event) {
                    is StateStreamEvent.Snapshot -> template.convertAndSend("/topic/subscriptions", event.snapshot)
                    is StateStreamEvent.Change -> template.convertAndSend("/topic/subscriptions", event.change)
                }
            }
        }

        coroutineScope.launch {
            appEndpointService.onNewLog()
                .collect {
                    template.convertAndSend("/topic/logs/new", it)
                }
        }

        coroutineScope.launch {
            appEndpointService.onUpdateSettings()
                .collect {
                    template.convertAndSend("/topic/settings/update", it)
                }
        }

        coroutineScope.launch {
            appEndpointService.onTaskChanges().collect { event ->
                when (event) {
                    is StateStreamEvent.Snapshot -> template.convertAndSend("/topic/tasks", event.snapshot)
                    is StateStreamEvent.Change -> template.convertAndSend("/topic/tasks", event.change)
                }
            }
        }
    }

    @PreDestroy
    fun shutdown() {
        coroutineScope.cancel()
    }
}