package me.vripper.services

import me.vripper.event.EventBus
import me.vripper.host.HostRegistry
import me.vripper.host.ImgSpiceHost
import me.vripper.host.ImgboxHost
import me.vripper.services.download.DownloadService
import me.vripper.tasks.SharedSecurityToken
import me.vripper.tasks.TaskFactory
import me.vripper.vgapi.FeedClient
import me.vripper.vgapi.VgApiParserFactory

/**
 * Wires the full production service graph on top of [FullServiceTestFixture]. Network-facing
 * collaborators point at callers' local test servers through [feedUrl]; no external network is
 * used. Callers must close this fixture to stop background coordinator/task threads.
 */
internal class WiredAppFixture(
    feedUrl: String,
) : AutoCloseable {
    val base = FullServiceTestFixture()
    val settingsService get() = base.settingsService
    val data get() = base.dataAccessService
    val taskService get() = base.taskService
    val postActionService: PostActionService
    val downloadService: DownloadService
    val threadCacheService: ThreadCacheService
    val taskFactory: TaskFactory
    val vgAuthService: VGAuthService
    val feedClient: FeedClient
    val parserFactory: VgApiParserFactory
    val hostRegistry = HostRegistry(listOf(ImgboxHost(), ImgSpiceHost()))
    val endpoint: IAppEndpointService

    init {
        vgAuthService = VGAuthService(
            cm = base.httpService,
            eventBus = EventBus,
            taskService = base.taskService,
            settingsService = base.settingsService,
        )
        feedClient = FeedClient(base.httpService, vgAuthService, feedUrl)
        parserFactory = VgApiParserFactory(
            base.retryPolicyService,
            feedClient,
            base.taskService,
            hostRegistry,
        )
        threadCacheService = ThreadCacheService(base.dataAccessService, parserFactory)
        downloadService = DownloadService(
            base.settingsService,
            base.dataAccessService,
            base.retryPolicyService,
            EventBus,
            hostRegistry,
            vgAuthService,
        )
        taskFactory = TaskFactory(
            dataAccessService = base.dataAccessService,
            settingsService = base.settingsService,
            downloadService = downloadService,
            threadCacheService = threadCacheService,
            taskService = base.taskService,
            httpService = base.httpService,
            retryPolicyService = base.retryPolicyService,
            vgAuthService = vgAuthService,
            sharedSecurityToken = SharedSecurityToken(),
            parserFactory = parserFactory,
            eventBus = EventBus,
        )
        postActionService = PostActionService(
            base.dataAccessService,
            base.settingsService,
            taskFactory,
            EventBus,
        )
        endpoint = EndpointGuardedService(
            AppEndpointService(
                downloadService = downloadService,
                dataAccessService = base.dataAccessService,
                threadCacheService = threadCacheService,
                settingsService = base.settingsService,
                vgAuthService = vgAuthService,
                logService = LogService(EventBus),
                taskService = base.taskService,
                taskFactory = taskFactory,
                postActionService = postActionService,
            ),
            ServiceFailureMapper::map,
        )
    }

    fun addProxy(proxy: String) {
        val field = SettingsService::class.java.getDeclaredField("proxies")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val proxies = field.get(settingsService) as MutableSet<String>
        proxies.add(proxy)
    }

    override fun close() {
        runCatching { downloadService.shutdown() }
        base.close()
    }
}
