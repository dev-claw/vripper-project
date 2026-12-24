package me.vripper

import me.vripper.data.repositories.*
import me.vripper.data.repositories.impl.*
import me.vripper.event.EventBus
import me.vripper.host.*
import me.vripper.services.*
import me.vripper.services.download.DownloadService
import me.vripper.services.download.QueueManager
import me.vripper.tasks.SharedSecurityToken
import me.vripper.vgapi.FeedClient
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
    single<TaskService> {
        TaskService(get(), get(), get())
    }
    single<PostActionService> {
        PostActionService(get(), get(), get(), get())
    }
    single<DataAccessService> {
        DataAccessService(get(), get(), get(), get(), get(), get(), get(), get())
    }
    single<RetryPolicyService> {
        RetryPolicyService()
    }
    single<HTTPService> {
        HTTPService()
    }
    single<VGAuthService> {
        VGAuthService(get(), get(), get(), get())
    }
    single<SharedSecurityToken> {
        SharedSecurityToken()
    }
    single<FeedClient> {
        FeedClient(get(), get())
    }
    single<ThreadCacheService> {
        ThreadCacheService(get())
    }
    single<WatcherService> {
        WatcherService(get(), get(), get())
    }
    single<QueueManager> {
        QueueManager(get(), getAll(), get(), get(), get())
    }
    single<DownloadService> {
        DownloadService(get(), get(), get(), get())
    }
    single<DownloadSpeedService> {
        DownloadSpeedService(get())
    }

    single<AppEndpointService> {
        AppEndpointService(get(), get(), get(), get(), get(), get(), get(), get(), get())
    }

    single((named("localAppEndpointService"))) {
        AppEndpointService(get(), get(), get(), get(), get(), get(), get(), get(), get())
    } bind IAppEndpointService::class

    single<MetadataService> {
        MetadataService(get(), get())
    }
    single {
        AcidimgHost()
    } bind Host::class
    single {
        DPicMeHost()
    } bind Host::class
    single {
        FakeHost()
    } bind Host::class
    single {
        ImageBamHost()
    } bind Host::class
    single {
        ImageTwistHost()
    } bind Host::class
    single {
        ImageVenueHost()
    } bind Host::class
    single {
        ImageZillaHost()
    } bind Host::class
    single {
        ImgboxHost()
    } bind Host::class
    single {
        ImgSpiceHost()
    } bind Host::class
    single {
        ImxHost()
    } bind Host::class
    single {
        PimpandhostHost()
    } bind Host::class
    single {
        PixhostHost()
    } bind Host::class
    single {
        PixRouteHost()
    } bind Host::class
    single {
        PixxxelsHost()
    } bind Host::class
    single {
        PostImgHost()
    } bind Host::class
    single {
        TurboImageHost()
    } bind Host::class
    single {
        ViprImHost()
    } bind Host::class
}