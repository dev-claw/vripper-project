package me.vripper.web.wsendpoints

import kotlinx.coroutines.runBlocking
import me.vripper.model.*
import me.vripper.services.IAppEndpointService
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.springframework.messaging.handler.annotation.DestinationVariable
import org.springframework.messaging.simp.annotation.SubscribeMapping
import org.springframework.stereotype.Controller

@Controller
class DataController : KoinComponent {
    private val appEndpointService: IAppEndpointService by inject(named("localAppEndpointService"))

    @SubscribeMapping("/queue-progress")
    fun queueProgress(): QueueProgress {
        return runBlocking { appEndpointService.getQueueState().progress }
    }

    @SubscribeMapping("/queue-ranks")
    fun queueRanks(): QueueRanks {
        return runBlocking { appEndpointService.getQueueState().ranks }
    }

    @SubscribeMapping("/download-speed")
    fun downloadSpeed(): DownloadSpeed {
        return DownloadSpeed(0L)
    }

    @SubscribeMapping("/vg-username")
    fun vgUsername(): String {
        return runBlocking { appEndpointService.loggedInUser() }
    }

    @SubscribeMapping("/error-count")
    fun errorCount(): ErrorCount {
        return ErrorCount(0)
    }

    @SubscribeMapping("/posts")
    fun posts(): PostState {
        return runBlocking { appEndpointService.getPostState() }
    }

    @SubscribeMapping("/images/{postId}")
    fun postsDetails(@DestinationVariable("postId") postId: Long): List<Image> {
        return runBlocking { appEndpointService.findImagesByPostEntityId(postId) }
    }

    @SubscribeMapping("/threads")
    fun threads(): StateSnapshot<Thread> {
        return runBlocking { appEndpointService.getThreadState() }
    }

    @SubscribeMapping("/subscriptions")
    fun subscriptions(): StateSnapshot<Subscription> {
        return runBlocking { appEndpointService.getSubscriptionState() }
    }

    @SubscribeMapping("/tasks")
    fun tasks(): StateSnapshot<me.vripper.entities.TaskEntity> {
        return runBlocking { appEndpointService.getTaskState() }
    }
}