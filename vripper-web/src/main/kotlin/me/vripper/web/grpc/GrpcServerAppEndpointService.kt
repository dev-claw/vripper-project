package me.vripper.web.grpc

import com.google.protobuf.ByteString
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostActionEntity
import me.vripper.entities.SubscriptionEntity
import me.vripper.entities.TaskEntity
import me.vripper.event.ThreadNewPostsEvent
import me.vripper.model.*
import me.vripper.proto.*
import me.vripper.proto.EndpointServiceOuterClass.DownloadSpeed
import me.vripper.proto.EndpointServiceOuterClass.ErrorCount
import me.vripper.proto.ImageOuterClass.Image
import me.vripper.proto.ImagesOuterClass.Images
import me.vripper.proto.LogOuterClass.Log
import me.vripper.services.IAppEndpointService
import me.vripper.services.IPostCommandEndpoint.ScanOrigin
import me.vripper.services.download.MovePosition
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import org.springframework.stereotype.Service
import java.time.format.DateTimeFormatter
import me.vripper.entities.CustomField as EntityCustomField

@Service
class GrpcServerAppEndpointService : EndpointServiceGrpcKt.EndpointServiceCoroutineImplBase(), KoinComponent {

    private val appEndpointService: IAppEndpointService by inject(named("localAppEndpointService"))

    override suspend fun scanLinks(request: EndpointServiceOuterClass.Links): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.scanLinks(request.links, decodeEnum<ScanOrigin>(request.origin, "origin"))
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override fun onPostChanges(request: EndpointServiceOuterClass.EmptyRequest): Flow<PostOuterClass.PostChange> =
        appEndpointService.onPostChanges().map(::mapper)

    override suspend fun getPostState(request: EndpointServiceOuterClass.EmptyRequest): PostOuterClass.PostState =
        mapper(appEndpointService.getPostState())


    override suspend fun restartAll(request: EndpointServiceOuterClass.IdList): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.restartAll(request.idsList)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun stopAll(request: EndpointServiceOuterClass.IdList): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.stopAll(request.idsList)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun findPost(request: EndpointServiceOuterClass.Id): PostOuterClass.Post =
        mapper(appEndpointService.findPost(request.id))

    override suspend fun findImagesByPostId(request: EndpointServiceOuterClass.Id): Images =
        Images.newBuilder().addAllImages(appEndpointService.findImagesByPostEntityId(request.id).map(::mapper)).build()

    override suspend fun findPreviewsByPostId(request: EndpointServiceOuterClass.Id): EndpointServiceOuterClass.Previews =
        EndpointServiceOuterClass.Previews.newBuilder()
            .addAllPreviews(appEndpointService.findPreviewsByPostEntityId(request.id))
            .build()


    override fun onUpdateImages(request: EndpointServiceOuterClass.EmptyRequest): Flow<Image> =
        appEndpointService.onUpdateImages().map(::mapper)

    override fun onUpdateImagesByPostId(request: EndpointServiceOuterClass.Id): Flow<Image> =
        appEndpointService.onUpdateImagesByPostEntityId(request.id).map(::mapper)

    override fun onDownloadSpeed(request: EndpointServiceOuterClass.EmptyRequest): Flow<DownloadSpeed> =
        appEndpointService.onDownloadSpeed().map { DownloadSpeed.newBuilder().setSpeed(it.speed).build() }

    override fun onVGUserUpdate(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.VGUser> =
        appEndpointService.onVGUserUpdate().map { EndpointServiceOuterClass.VGUser.newBuilder().setUser(it).build() }

    override fun onQueueProgress(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.QueueProgress> =
        appEndpointService.onQueueProgress().map(::mapper)

    override fun onQueueRanks(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.QueueRanks> =
        appEndpointService.onQueueRanks().map(::mapper)

    override suspend fun getQueueState(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.QueueState {
        return mapper(appEndpointService.getQueueState())
    }

    override fun onErrorCountUpdate(request: EndpointServiceOuterClass.EmptyRequest): Flow<ErrorCount> =
        appEndpointService.onErrorCountUpdate().map { ErrorCount.newBuilder().setCount(it.count).build() }

    override fun onTasksRunning(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.TasksRunning> =
        appEndpointService.onTasksRunning()
            .map { EndpointServiceOuterClass.TasksRunning.newBuilder().setRunning(it).build() }

    override suspend fun getTaskState(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.TaskState =
        mapperTaskState(appEndpointService.getTaskState())

    override fun onTaskChanges(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.TaskStreamEvent> =
        appEndpointService.onTaskChanges().map(::mapperTaskEvent)

    override suspend fun findTasksByPostId(request: EndpointServiceOuterClass.Id): EndpointServiceOuterClass.Tasks =
        EndpointServiceOuterClass.Tasks.newBuilder()
            .addAllTasks(appEndpointService.findTasksByPostEntityId(request.id).map(::mapper))
            .build()

    override suspend fun dismissTask(request: EndpointServiceOuterClass.Id): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.dismissTask(request.id)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun clearTasks(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.clearTasks()
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override fun onUpdateMetadata(request: EndpointServiceOuterClass.EmptyRequest): Flow<MetadataOuterClass.Metadata> {
        return appEndpointService.onUpdateMetadata().map { mapper(it) }
    }

    override suspend fun remove(request: EndpointServiceOuterClass.IdList): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.remove(request.idsList, request.deleteImages)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun move(request: EndpointServiceOuterClass.MovePositionMessage): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.move(request.postEntityId, MovePosition.valueOf(request.position.name))
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun clearCompleted(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.IdList {
        return EndpointServiceOuterClass.IdList.newBuilder().addAllIds(appEndpointService.clearCompleted()).build()
    }

    override suspend fun clearCompletedWithOptions(request: EndpointServiceOuterClass.ClearCompletedRequest): EndpointServiceOuterClass.IdList {
        return EndpointServiceOuterClass.IdList.newBuilder()
            .addAllIds(appEndpointService.clearCompleted(request.deleteImages))
            .build()
    }

    override suspend fun rename(request: EndpointServiceOuterClass.Rename): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.rename(request.postId, request.name)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun renameToFirst(request: EndpointServiceOuterClass.RenameToFirst): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.renameToFirst(request.postIdsList)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override fun onUpdatePostActions(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.PostAction> =
        appEndpointService.onUpdatePostActions().map(::mapper)

    override suspend fun findPostAction(request: EndpointServiceOuterClass.Id): EndpointServiceOuterClass.PostAction {
        val action = appEndpointService.findPostAction(request.id)
            ?: throw EndpointException(
                EndpointFailure.NotFound(
                    "Post action for post id = ${request.id} does not exist",
                    resource = "post_action",
                    id = request.id.toString(),
                )
            )
        return mapper(action)
    }

    override suspend fun findAllPostActions(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.PostActions =
        EndpointServiceOuterClass.PostActions.newBuilder()
            .addAllPostActions(appEndpointService.findAllPostActions().map(::mapper))
            .build()

    override suspend fun runPostAction(request: EndpointServiceOuterClass.Id): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.runPostAction(request.id)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun retryPostAction(request: EndpointServiceOuterClass.Id): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.retryPostAction(request.id)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun skipPostAction(request: EndpointServiceOuterClass.Id): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.skipPostAction(request.id)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun updateCustomFields(request: EndpointServiceOuterClass.CustomFieldsUpdate): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.updateCustomFields(
            request.postId,
            request.customFieldsList.map { EntityCustomField(it.name, it.value) }
        )
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override fun onStopped(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.Id> {
        return appEndpointService.onStopped().map { EndpointServiceOuterClass.Id.newBuilder().setId(it).build() }
    }

    override fun onNewLog(request: EndpointServiceOuterClass.EmptyRequest): Flow<Log> {
        return appEndpointService.onNewLog().map(::mapper)
    }

    override suspend fun initLogger(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.initLogger()
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override fun onThreadChanges(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.ThreadStreamEvent> =
        appEndpointService.onThreadChanges().map(::mapperThreadEvent)

    override suspend fun getThreadState(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.ThreadState =
        mapperThreadState(appEndpointService.getThreadState())

    override fun onThreadNewPosts(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.ThreadNewPosts> {
        return appEndpointService.onThreadNewPosts().map(::mapper)
    }

    override suspend fun threadRemove(request: EndpointServiceOuterClass.IdList): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.threadRemove(request.idsList)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun threadClear(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.threadClear()
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override fun onSubscriptionChanges(request: EndpointServiceOuterClass.EmptyRequest): Flow<EndpointServiceOuterClass.SubscriptionStreamEvent> =
        appEndpointService.onSubscriptionChanges().map(::mapperSubscriptionEvent)

    override suspend fun getSubscriptionState(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.SubscriptionState =
        mapperSubscriptionState(appEndpointService.getSubscriptionState())

    override suspend fun subscriptionRemove(request: EndpointServiceOuterClass.IdList): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.subscriptionRemove(request.idsList)
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun subscriptionClear(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.subscriptionClear()
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun refreshSubscriptions(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.refreshSubscriptions()
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun grab(request: EndpointServiceOuterClass.Id): EndpointServiceOuterClass.PostSelectionList {
        return EndpointServiceOuterClass.PostSelectionList.newBuilder()
            .addAllPostSelectionList(appEndpointService.grab(request.id).map(::mapper)).build()
    }

    override suspend fun download(request: EndpointServiceOuterClass.ThreadPostIdList): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.download(request.threadPostIdListList.map {
            ThreadPostId(
                it.threadId, it.postId
            )
        })
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun getSettings(request: EndpointServiceOuterClass.EmptyRequest): SettingsOuterClass.Settings {
        return mapper(appEndpointService.getSettings())
    }

    override fun onUpdateSettings(request: EndpointServiceOuterClass.EmptyRequest): Flow<SettingsOuterClass.Settings> {
        return appEndpointService.onUpdateSettings().map(::mapper)
    }

    override suspend fun saveSettings(request: SettingsOuterClass.Settings): EndpointServiceOuterClass.EmptyResponse {
        appEndpointService.saveSettings(
            Settings(
                connectionSettings = ConnectionSettings(
                    maxConcurrentPerHost = request.connectionSettings.maxConcurrentPerHost,
                    maxGlobalConcurrent = request.connectionSettings.maxGlobalConcurrent,
                    timeout = request.connectionSettings.timeout,
                    maxAttempts = request.connectionSettings.maxAttempts,
                    proxyType = decodeEnum(request.connectionSettings.proxyType, "proxyType", ProxyType.NONE),
                    proxyHost = request.connectionSettings.proxyHost,
                    proxyPort = request.connectionSettings.proxyPort,
                ), downloadSettings = DownloadSettings(
                    downloadPath = request.downloadSettings.downloadPath,
                    autoStart = request.downloadSettings.autoStart,
                    autoQueueThreshold = request.downloadSettings.autoQueueThreshold,
                    forceOrder = request.downloadSettings.forceOrder,
                    forumSubDirectory = request.downloadSettings.forumSubDirectory,
                    siteSubDirectory = request.downloadSettings.siteSubDirectory,
                    threadSubLocation = request.downloadSettings.threadSubLocation,
                    clearCompleted = request.downloadSettings.clearCompleted,
                    appendPostId = request.downloadSettings.appendPostId,
                    lowercaseExtensions = request.downloadSettings.lowercaseExtensions,
                ), viperSettings = ViperSettings(
                    login = request.viperSettings.login,
                    username = request.viperSettings.username,
                    password = request.viperSettings.password,
                    thanks = request.viperSettings.thanks,
                    host = request.viperSettings.host,
                    requestLimit = request.viperSettings.requestLimit,
                    fetchMetadata = request.viperSettings.fetchMetadata,
                    watchSubscriptions = request.viperSettings.watchSubscriptions,
                    watchIntervalMinutes = request.viperSettings.watchIntervalMinutes,
                    watchThreads = request.viperSettings.watchThreads,
                    thanksThreshold = request.viperSettings.thanksThreshold,
                ), systemSettings = SystemSettings(
                    tempPath = request.systemSettings.tempPath,
                    enableClipboardMonitoring = request.systemSettings.enableClipboardMonitoring,
                    clipboardPollingRate = request.systemSettings.clipboardPollingRate,
                    maxEventLog = request.systemSettings.maxEventLog,
                    logLevel = decodeEnum(request.systemSettings.logLevel, "logLevel", LogLevel.INFO),
                ), automationSettings = AutomationSettings(
                    enabled = request.automationSettings.enabled,
                    mode = decodeEnum(request.automationSettings.mode, "mode", AutomationMode.REVIEW),
                    compress = request.automationSettings.compress,
                    action = decodeEnum(request.automationSettings.action, "action", TriggerAction.NONE),
                    moveDestination = request.automationSettings.moveDestination,
                    moveOverride = request.automationSettings.moveOverride,
                    webhookUrl = request.automationSettings.webhookUrl,
                    webhookMethod = decodeEnum(request.automationSettings.webhookMethod, "webhookMethod", WebhookMethod.POST),
                    webhookPayload = request.automationSettings.webhookPayload,
                    scriptPath = request.automationSettings.scriptPath,
                    scriptArguments = request.automationSettings.scriptArguments,
                    requiredCustomFields = request.automationSettings.requiredCustomFieldsList,
                ), hostSettings = request.hostSettingsMap.entries.associate { hostSettings ->
                    decodeEnum<HostName>(hostSettings.key, "hostSettings.host") to
                        hostSettings.value.settingsMap.entries.associate {
                            decodeEnum<HostSettingKey>(it.key, "hostSettings.key") to it.value
                        }
                })
        )
        return EndpointServiceOuterClass.EmptyResponse.getDefaultInstance()
    }

    override suspend fun getProxies(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.ProxyList {
        return EndpointServiceOuterClass.ProxyList.newBuilder().addAllProxies(appEndpointService.getProxies()).build()
    }

    override suspend fun loggedInUser(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.LoggedInUser =
        EndpointServiceOuterClass.LoggedInUser.newBuilder().setUser(appEndpointService.loggedInUser()).build()

    override suspend fun getVersion(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.Version {
        val info = appEndpointService.getVersion()
        return EndpointServiceOuterClass.Version.newBuilder()
            .setVersion(info.version)
            .setProtocolVersion(info.protocolVersion)
            .build()
    }

    override suspend fun getServerInfo(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.ServerInfoResponse =
        mapper(appEndpointService.getServerInfo())

    override fun downloadImage(request: EndpointServiceOuterClass.DownloadRequest): Flow<EndpointServiceOuterClass.ImageChunk> {
        return appEndpointService.downloadImage(DownloadRequest(request.imageId)).map {
            with(EndpointServiceOuterClass.ImageChunk.newBuilder()) {
                imageId = it.imageId
                offset = it.offset
                data = ByteString.copyFrom(it.data)
                isLast = it.isLast
                build()
            }
        }
    }


    private inline fun <reified T : Enum<T>> decodeEnum(raw: String, label: String, default: T? = null): T {
        val value = raw.ifBlank {
            default?.name ?: throw EndpointException(
                EndpointFailure.Validation("Missing $label", field = label)
            )
        }
        return try {
            enumValueOf<T>(value)
        } catch (e: IllegalArgumentException) {
            throw EndpointException(
                EndpointFailure.Validation("Invalid $label: '$raw'", field = label),
                e,
            )
        }
    }

    private fun mapper(info: ServerInfo): EndpointServiceOuterClass.ServerInfoResponse {
        return with(EndpointServiceOuterClass.ServerInfoResponse.newBuilder()) {
            version = info.version
            applicationFolder = info.applicationFolder
            databasePath = info.databasePath
            databaseExists = info.databaseExists
            databaseSize = info.databaseSize
            logPath = info.logPath
            logExists = info.logExists
            logSize = info.logSize
            settingsPath = info.settingsPath
            settingsExists = info.settingsExists
            settingsSize = info.settingsSize
            downloadPath = info.downloadPath
            tempPath = info.tempPath
            operatingSystem = info.operatingSystem
            javaVersion = info.javaVersion
            javaVendor = info.javaVendor
            uptimeMillis = info.uptimeMillis
            threadCount = info.threadCount
            heapUsed = info.heapUsed
            heapCommitted = info.heapCommitted
            heapMax = info.heapMax
            processors = info.processors
            gcCount = info.gcCount
            gcTimeMillis = info.gcTimeMillis
            tlsEnabled = info.tlsEnabled
            tlsCertificateSubject = info.tlsCertificateSubject
            tlsCertificateIssuer = info.tlsCertificateIssuer
            tlsCertificateNotAfter = info.tlsCertificateNotAfter
            tlsCertificateFingerprint = info.tlsCertificateFingerprint
            addAllTlsCertificateSans(info.tlsCertificateSans)
            build()
        }
    }

    private fun mapper(progress: QueueProgress): EndpointServiceOuterClass.QueueProgress =
        EndpointServiceOuterClass.QueueProgress.newBuilder()
            .setRunning(progress.running)
            .setRemaining(progress.remaining)
            .build()

    private fun mapper(ranks: QueueRanks): EndpointServiceOuterClass.QueueRanks =
        EndpointServiceOuterClass.QueueRanks.newBuilder()
            .addAllPostEntityIds(ranks.postEntityIds)
            .build()

    private fun mapper(queueState: QueueState): EndpointServiceOuterClass.QueueState =
        EndpointServiceOuterClass.QueueState.newBuilder()
            .setProgress(mapper(queueState.progress))
            .setRanks(mapper(queueState.ranks))
            .build()

    private fun mapper(settings: Settings): SettingsOuterClass.Settings {
        val viperSettings = with(SettingsOuterClass.ViperSettings.newBuilder()) {
            login = settings.viperSettings.login
            username = settings.viperSettings.username
            password = settings.viperSettings.password
            thanks = settings.viperSettings.thanks
            host = settings.viperSettings.host
            requestLimit = settings.viperSettings.requestLimit
            fetchMetadata = settings.viperSettings.fetchMetadata
            thanksThreshold = settings.viperSettings.thanksThreshold
            build()
        }

        val downloadSettings = with(SettingsOuterClass.DownloadSettings.newBuilder()) {
            downloadPath = settings.downloadSettings.downloadPath
            autoStart = settings.downloadSettings.autoStart
            autoQueueThreshold = settings.downloadSettings.autoQueueThreshold
            forceOrder = settings.downloadSettings.forceOrder
            forumSubDirectory = settings.downloadSettings.forumSubDirectory
            siteSubDirectory = settings.downloadSettings.siteSubDirectory
            threadSubLocation = settings.downloadSettings.threadSubLocation
            clearCompleted = settings.downloadSettings.clearCompleted
            appendPostId = settings.downloadSettings.appendPostId
            lowercaseExtensions = settings.downloadSettings.lowercaseExtensions
            build()
        }

        val connectionSettings = with(SettingsOuterClass.ConnectionSettings.newBuilder()) {
            maxConcurrentPerHost = settings.connectionSettings.maxConcurrentPerHost
            maxGlobalConcurrent = settings.connectionSettings.maxGlobalConcurrent
            timeout = settings.connectionSettings.timeout
            maxAttempts = settings.connectionSettings.maxAttempts
            proxyType = settings.connectionSettings.proxyType.name
            proxyHost = settings.connectionSettings.proxyHost
            proxyPort = settings.connectionSettings.proxyPort
            build()
        }

        val systemSettings = with(SettingsOuterClass.SystemSettings.newBuilder()) {
            tempPath = settings.systemSettings.tempPath
            enableClipboardMonitoring = settings.systemSettings.enableClipboardMonitoring
            clipboardPollingRate = settings.systemSettings.clipboardPollingRate
            maxEventLog = settings.systemSettings.maxEventLog
            logLevel = settings.systemSettings.logLevel.name
            build()
        }

        val automationSettings = with(SettingsOuterClass.AutomationSettings.newBuilder()) {
            enabled = settings.automationSettings.enabled
            mode = settings.automationSettings.mode.name
            compress = settings.automationSettings.compress
            action = settings.automationSettings.action.name
            moveDestination = settings.automationSettings.moveDestination
            moveOverride = settings.automationSettings.moveOverride
            webhookUrl = settings.automationSettings.webhookUrl
            webhookMethod = settings.automationSettings.webhookMethod.name
            webhookPayload = settings.automationSettings.webhookPayload
            scriptPath = settings.automationSettings.scriptPath
            scriptArguments = settings.automationSettings.scriptArguments
            addAllRequiredCustomFields(settings.automationSettings.requiredCustomFields)
            build()
        }

        val hostSettings = settings.hostSettings.entries.associate {
            val hostSettings = with(SettingsOuterClass.HostSettingsMap.newBuilder()) {
                this.putAllSettings(it.value.entries.associate { setting ->
                    setting.key.name to setting.value
                })
                build()
            }
            it.key.name to hostSettings
        }

        return with(SettingsOuterClass.Settings.newBuilder()) {
            this.connectionSettings = connectionSettings
            this.downloadSettings = downloadSettings
            this.viperSettings = viperSettings
            this.systemSettings = systemSettings
            this.automationSettings = automationSettings
            this.putAllHostSettings(hostSettings)
            build()
        }
    }

    private fun mapperThreadState(state: StateSnapshot<Thread>): EndpointServiceOuterClass.ThreadState =
        EndpointServiceOuterClass.ThreadState.newBuilder()
            .setRevision(state.revision)
            .addAllThreads(state.items.map(::mapper))
            .build()

    private fun mapperThreadEvent(event: StateStreamEvent<Thread>): EndpointServiceOuterClass.ThreadStreamEvent =
        when (event) {
            is StateStreamEvent.Snapshot -> EndpointServiceOuterClass.ThreadStreamEvent.newBuilder()
                .setSnapshot(mapperThreadState(event.snapshot))
                .build()

            is StateStreamEvent.Change -> EndpointServiceOuterClass.ThreadStreamEvent.newBuilder()
                .setChange(
                    EndpointServiceOuterClass.ThreadChange.newBuilder()
                        .setRevision(event.change.revision)
                        .setId(event.change.id)
                        .setType(EndpointServiceOuterClass.StateChangeType.valueOf(event.change.type.name))
                        .apply { event.change.item?.let { thread = mapper(it) } }
                        .build()
                )
                .build()
        }

    private fun mapperSubscriptionState(state: StateSnapshot<Subscription>): EndpointServiceOuterClass.SubscriptionState =
        EndpointServiceOuterClass.SubscriptionState.newBuilder()
            .setRevision(state.revision)
            .addAllSubscriptions(state.items.map(::mapper))
            .build()

    private fun mapperSubscriptionEvent(event: StateStreamEvent<Subscription>): EndpointServiceOuterClass.SubscriptionStreamEvent =
        when (event) {
            is StateStreamEvent.Snapshot -> EndpointServiceOuterClass.SubscriptionStreamEvent.newBuilder()
                .setSnapshot(mapperSubscriptionState(event.snapshot))
                .build()

            is StateStreamEvent.Change -> EndpointServiceOuterClass.SubscriptionStreamEvent.newBuilder()
                .setChange(
                    EndpointServiceOuterClass.SubscriptionChange.newBuilder()
                        .setRevision(event.change.revision)
                        .setId(event.change.id)
                        .setType(EndpointServiceOuterClass.StateChangeType.valueOf(event.change.type.name))
                        .apply { event.change.item?.let { subscription = mapper(it) } }
                        .build()
                )
                .build()
        }

    private fun mapperTaskState(state: StateSnapshot<TaskEntity>): EndpointServiceOuterClass.TaskState =
        EndpointServiceOuterClass.TaskState.newBuilder()
            .setRevision(state.revision)
            .addAllTasks(state.items.map(::mapper))
            .build()

    private fun mapperTaskEvent(event: StateStreamEvent<TaskEntity>): EndpointServiceOuterClass.TaskStreamEvent =
        when (event) {
            is StateStreamEvent.Snapshot -> EndpointServiceOuterClass.TaskStreamEvent.newBuilder()
                .setSnapshot(mapperTaskState(event.snapshot))
                .build()

            is StateStreamEvent.Change -> EndpointServiceOuterClass.TaskStreamEvent.newBuilder()
                .setChange(
                    EndpointServiceOuterClass.TaskChange.newBuilder()
                        .setRevision(event.change.revision)
                        .setId(event.change.id)
                        .setType(EndpointServiceOuterClass.StateChangeType.valueOf(event.change.type.name))
                        .apply { event.change.item?.let { task = mapper(it) } }
                        .build()
                )
                .build()
        }

    private fun mapper(post: Post): PostOuterClass.Post {
        return with(PostOuterClass.Post.newBuilder()) {
            id = post.id
            postTitle = post.postTitle
            threadTitle = post.threadTitle
            forum = post.forum
            prefixId = post.prefixId
            url = post.url
            token = post.token
            postId = post.postId
            threadId = post.threadId
            total = post.total
            addAllHosts(post.hosts)
            downloadDirectory = post.downloadDirectory
            addedOn = post.addedOn.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            folderName = post.folderName
            status = post.status.name
            done = post.done
            size = post.size
            downloaded = post.downloaded
            addAllResolvedNames(post.resolvedNames)
            addAllCustomFields(post.customFields.map {
                MetadataOuterClass.CustomField.newBuilder().setName(it.name).setValue(it.value).build()
            })
            actionState = post.actionState.name
            actionError = post.actionError
            addAllMissingFields(post.missingFields)
            author = post.author
            userId = post.userId
            postDate = post.postDate
            edited = post.edited
            revision = post.revision

            build()
        }
    }

    private fun mapper(change: PostChange): PostOuterClass.PostChange {
        return with(PostOuterClass.PostChange.newBuilder()) {
            revision = change.revision
            postEntityId = change.postEntityId
            deleted = change.deleted
            change.post?.let { post = mapper(it) }
            build()
        }
    }

    private fun mapper(state: PostState): PostOuterClass.PostState {
        return with(PostOuterClass.PostState.newBuilder()) {
            revision = state.revision
            addAllPosts(state.posts.map(::mapper))
            build()
        }
    }

    private fun mapper(action: PostActionEntity): EndpointServiceOuterClass.PostAction {
        return with(EndpointServiceOuterClass.PostAction.newBuilder()) {
            id = action.id
            postId = action.postIdRef
            type = action.type.name
            when (action.type) {
                me.vripper.entities.PostActionType.POST_PROCESSING -> {
                    this.action = action.processingAction.name
                    state = action.processingState.name
                }

                me.vripper.entities.PostActionType.TRIGGER -> {
                    this.action = action.action.name
                    state = action.state.name
                }
            }
            attempts = action.attempts
            lastError = action.lastError
            addAllMissingFields(action.missingFields)
            artifactPath = action.artifactPath
            artifactType = action.artifactType?.name ?: ""
            updatedAt = action.updatedAt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            build()
        }
    }

    private fun mapper(image: ImageEntity): Image {
        return with(Image.newBuilder()) {
            id = image.id
            url = image.url
            thumbUrl = image.thumbUrl
            host = image.host.toInt()
            index = image.index
            postIdRef = image.postEntityId
            size = image.size
            downloaded = image.downloaded
            status = image.status.name
            filename = image.filename

            build()
        }
    }

    private fun mapper(metadata: Metadata): MetadataOuterClass.Metadata {
        return with(MetadataOuterClass.Metadata.newBuilder()) {
            postId = metadata.postIdRef
            addAllResolvedNames(metadata.data.resolvedNames)
            addAllCustomFields(metadata.data.customFields.map {
                MetadataOuterClass.CustomField.newBuilder().setName(it.name).setValue(it.value).build()
            })

            build()
        }
    }

    private fun mapper(log: LogEntry): Log {
        return with(Log.newBuilder()) {
            timestamp = log.timestamp.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            threadName = log.threadName
            loggerName = log.loggerName
            levelString = log.levelString
            formattedMessage = log.formattedMessage
            throwable = log.throwable
            log.threadId?.let { threadId = it }
            log.postId?.let { postId = it }
            build()
        }
    }

    private fun mapper(task: TaskEntity): EndpointServiceOuterClass.Task {
        return with(EndpointServiceOuterClass.Task.newBuilder()) {
            id = task.id
            task.postEntityId?.let { postEntityId = it }
            name = task.name
            category = task.taskCategory.name
            description = task.description
            status = task.status.name
            result = task.result
            createdAt = task.createdAt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            updatedAt = task.updatedAt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            task.relatedPosts.forEach { ref ->
                addRelatedPosts(
                    EndpointServiceOuterClass.TaskPost.newBuilder().apply {
                        ref.postEntityId?.let { postEntityId = it }
                        ref.postId?.let { postId = it }
                        ref.threadId?.let { threadId = it }
                        url = ref.url
                        title = ref.title
                    }
                )
            }
            build()
        }
    }

    private fun mapper(event: ThreadNewPostsEvent): EndpointServiceOuterClass.ThreadNewPosts {
        return with(EndpointServiceOuterClass.ThreadNewPosts.newBuilder()) {
            threadId = event.threadId
            title = event.title
            link = event.link
            newPosts = event.newPosts
            subscription = event.subscription
            build()
        }
    }

    private fun mapper(thread: Thread): ThreadOuterClass.Thread {
        return with(ThreadOuterClass.Thread.newBuilder()) {
            id = thread.id
            title = thread.title
            link = thread.link
            threadId = thread.threadId
            total = thread.total
            forumId = thread.forumId
            forum = thread.forum
            prefixId = thread.prefixId
            starter = thread.starter
            starterId = thread.starterId
            created = thread.created
            lastPost = thread.lastPost
            lastPostId = thread.lastPostId
            lastPoster = thread.lastPoster
            replyCount = thread.replyCount
            views = thread.views
            threadOpen = thread.open
            sticky = thread.sticky
            newestPostId = thread.newestPostId
            build()
        }
    }

    private fun mapper(subscription: SubscriptionEntity): ThreadOuterClass.Thread {
        return with(ThreadOuterClass.Thread.newBuilder()) {
            id = subscription.id
            title = subscription.title
            link = subscription.link
            threadId = subscription.threadId
            total = subscription.total
            forumId = subscription.forumId
            forum = subscription.forum
            prefixId = subscription.prefixId
            starter = subscription.starter
            starterId = subscription.starterId
            created = subscription.created
            lastPost = subscription.lastPost
            lastPostId = subscription.lastPostId
            lastPoster = subscription.lastPoster
            replyCount = subscription.replyCount
            views = subscription.views
            threadOpen = subscription.open
            sticky = subscription.sticky
            newestPostId = subscription.newestPostId
            build()
        }
    }

    private fun mapper(postSelection: PostSelection): EndpointServiceOuterClass.PostSelection {
        return with(EndpointServiceOuterClass.PostSelection.newBuilder()) {
            threadId = postSelection.threadId
            threadTitle = postSelection.threadTitle
            postId = postSelection.postId
            number = postSelection.number
            title = postSelection.title
            imageCount = postSelection.imageCount
            url = postSelection.url
            hosts = postSelection.hosts
            forum = postSelection.forum
            prefixId = postSelection.prefixId
            addAllPreviews(postSelection.previews)
            author = postSelection.author
            postDate = postSelection.postDate
            edited = postSelection.edited
            build()
        }
    }
}
