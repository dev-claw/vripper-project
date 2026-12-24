package me.vripper

import me.vripper.data.repositories.*
import me.vripper.data.repositories.impl.*
import me.vripper.event.EventBus
import me.vripper.host.*
import me.vripper.listeners.AppEventCollectors
import me.vripper.listeners.AppLifecycle
import me.vripper.listeners.SettingsApplier
import me.vripper.listeners.Startable
import me.vripper.listeners.Stoppable
import me.vripper.services.*
import me.vripper.services.download.DownloadService
import me.vripper.tasks.SharedSecurityToken
import me.vripper.tasks.TaskFactory
import me.vripper.vgapi.FeedClient
import me.vripper.vgapi.VgApiParserFactory
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module

val coreModule = module {
    single<EventBus> {
        EventBus
    }
    single<SettingsService> {
        SettingsService(get())
    }
    single<LogService> {
        LogService(get())
    }
    single<ImageRepository> {
        ImageRepositoryImpl()
    }
    single<PostRepository> {
        PostRepositoryImpl()
    }
    single<MetadataRepository> {
        MetadataRepositoryImpl()
    }
    single<PostActionRepository> {
        PostActionRepositoryImpl()
    }
    single<ThreadRepository> {
        ThreadRepositoryImpl()
    }
    single<SubscriptionRepository> {
        SubscriptionRepositoryImpl()
    }
    single<TaskRepository> {
        TaskRepositoryImpl()
    }
    single<DataAccessService> {
        DataAccessService(get(), get(), get(), get(), get(), get(), get(), get())
    }
    single<DatabaseExecutor> {
        DatabaseExecutor()
    }
    single<TaskService> {
        TaskService(get(), get(), get(), get())
    }
    single<RetryPolicyService> {
        RetryPolicyService()
    }
    single<HTTPService> {
        HTTPService()
    }
    single<SharedSecurityToken> {
        SharedSecurityToken()
    }
    single<VGAuthService> {
        VGAuthService(get(), get(), get(), get(), get(), get())
    }
    single<FeedClient> {
        FeedClient(get(), get())
    }
    single<HostRegistry> {
        HostRegistry(getAll())
    }
    single<VgApiParserFactory> {
        VgApiParserFactory(get(), get(), get(), get())
    }
    single<ThreadCacheService> {
        ThreadCacheService(get(), get())
    }
    single<DownloadService> {
        DownloadService(get(), get(), get(), get(), get(), get())
    }
    single<DownloadSpeedService> {
        DownloadSpeedService(get())
    }
    single<TaskFactory> {
        TaskFactory(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
    }
    single<PostActionService> {
        PostActionService(get(), get(), get(), get())
    }
    single<WatcherService> {
        WatcherService(get(), get(), get(), get())
    }

    single<AppEndpointService> {
        AppEndpointService(get(), get(), get(), get(), get(), get(), get(), get(), get())
    }

    single((named("localAppEndpointService"))) {
        AppEndpointService(get(), get(), get(), get(), get(), get(), get(), get(), get())
    } bind IAppEndpointService::class

    single<MetadataService> {
        MetadataService(get())
    }
    single<AppLifecycle> {
        val eventBus = get<EventBus>()
        val dataAccessService = get<DataAccessService>()
        val settingsService = get<SettingsService>()
        val vgAuthService = get<VGAuthService>()
        val feedClient = get<FeedClient>()
        val downloadSpeedService = get<DownloadSpeedService>()
        val httpService = get<HTTPService>()
        val taskService = get<TaskService>()
        val retryPolicyService = get<RetryPolicyService>()
        val threadCacheService = get<ThreadCacheService>()
        val downloadService = get<DownloadService>()
        val postActionService = get<PostActionService>()
        val watcherService = get<WatcherService>()
        val settingsAppliers = listOf(
            SettingsApplier { settings ->
                httpService.updateSettings(settings.connectionSettings)
                vgAuthService.authenticate(settings)
                feedClient.invalidate()
                retryPolicyService.configure(settings.connectionSettings.maxAttempts)
                threadCacheService.invalidate()
                postActionService.recover()
            },
        )
        val collectors = AppEventCollectors(eventBus, postActionService, settingsAppliers)
        AppLifecycle(
            startables = listOf(
                Startable { dataAccessService.start() },
                Startable { taskService.start() },
                Startable { httpService.start() },
                collectors,
                Startable { dataAccessService.setDownloadingToStopped() },
                Startable { dataAccessService.stopImagesByPostEntityIdAndIsNotCompleted() },
                Startable { settingsService.init() },
                Startable { postActionService.recover() },
                Startable { downloadSpeedService.init() },
                Startable { downloadService.init() },
                Startable { watcherService.start() },
            ),
            stoppables = listOf(
                collectors,
                Stoppable { downloadService.halt() },
                Stoppable { downloadService.stopAll() },
                Stoppable { downloadService.shutdown() },
                Stoppable { dataAccessService.shutdown() },
                Stoppable { downloadSpeedService.halt() },
                Stoppable { watcherService.stop() },
                Stoppable { taskService.stop() },
                Stoppable { httpService.stop() },
            ),
        )
    }
    single {
        AcidimgHost(get(), get())
    } bind Host::class
    single {
        DPicMeHost(get(), get())
    } bind Host::class
    single {
        FakeHost(get(), get())
    } bind Host::class
    single {
        ImageBamHost(get(), get())
    } bind Host::class
    single {
        ImageTwistHost(get(), get())
    } bind Host::class
    single {
        ImageVenueHost(get(), get())
    } bind Host::class
    single {
        ImageZillaHost(get(), get())
    } bind Host::class
    single {
        ImgboxHost(get(), get())
    } bind Host::class
    single {
        ImgSpiceHost(get(), get())
    } bind Host::class
    single {
        ImxHost(get(), get())
    } bind Host::class
    single {
        PimpandhostHost(get(), get())
    } bind Host::class
    single {
        PixhostHost(get(), get())
    } bind Host::class
    single {
        PixRouteHost(get(), get())
    } bind Host::class
    single {
        PixxxelsHost(get(), get())
    } bind Host::class
    single {
        PostImgHost(get(), get())
    } bind Host::class
    single {
        TurboImageHost(get(), get())
    } bind Host::class
    single {
        ViprImHost(get(), get())
    } bind Host::class
}