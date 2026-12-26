package me.vripper.gui.services

import io.grpc.ConnectivityState
import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import io.grpc.Status as GrpcStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.CustomField
import me.vripper.entities.MetadataEntity
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostProcessingAction
import me.vripper.entities.ProcessingState
import me.vripper.entities.Status
import me.vripper.entities.TaskEntity
import me.vripper.event.ThreadNewPostsEvent
import me.vripper.model.*
import me.vripper.model.DownloadRequest
import me.vripper.model.DownloadSpeed
import me.vripper.model.ErrorCount
import me.vripper.model.ImageChunk
import me.vripper.model.PostSelection
import me.vripper.model.QueueProgress
import me.vripper.model.QueueRanks
import me.vripper.model.QueueState
import me.vripper.model.ThreadPostId
import me.vripper.proto.*
import me.vripper.proto.EndpointServiceOuterClass.*
import me.vripper.proto.LogOuterClass.Log
import me.vripper.services.IPostCommandEndpoint
import me.vripper.services.download.MovePosition
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskPostRef
import me.vripper.tasks.TaskStatus
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal class GrpcEndpointService : IGrpcEndpointService {

    @Volatile
    private var channel: ManagedChannel? = null

    @Volatile
    private var endpointServiceCoroutineStub: EndpointServiceGrpcKt.EndpointServiceCoroutineStub? = null

    private val stub: EndpointServiceGrpcKt.EndpointServiceCoroutineStub
        get() = endpointServiceCoroutineStub
            ?: throw IllegalStateException("gRPC endpoint is not connected")

    private companion object {
        const val MAX_INBOUND_MESSAGE_SIZE = 64 * 1024 * 1024
        const val MIN_SUPPORTED_VERSION = "6.6.0"
    }

    override suspend fun scanLinks(postLinks: String, origin: IPostCommandEndpoint.ScanOrigin) {
        stub.scanLinks(Links.newBuilder().setLinks(postLinks).setOrigin(origin.name).build())
    }

    override suspend fun restartAll(postEntityIds: List<Long>) {
        stub.restartAll(IdList.newBuilder().addAllIds(postEntityIds).build())
    }

    override suspend fun remove(postEntityIds: List<Long>, deleteImages: Boolean) {
        stub.remove(
            IdList.newBuilder()
                .addAllIds(postEntityIds)
                .setDeleteImages(deleteImages)
                .build()
        )
    }

    override suspend fun stopAll(postEntityIds: List<Long>) {
        stub.stopAll(IdList.newBuilder().addAllIds(postEntityIds).build())
    }

    override suspend fun clearCompleted(deleteImages: Boolean): List<Long> {
        return stub.clearCompletedWithOptions(
            EndpointServiceOuterClass.ClearCompletedRequest.newBuilder()
                .setDeleteImages(deleteImages)
                .build()
        ).idsList
    }

    override suspend fun findPost(postEntityId: Long): Post =
        mapper(stub.findPost(Id.newBuilder().setId(postEntityId).build()))

    override suspend fun getPostState(): PostState {
        val state = stub.getPostState(EmptyRequest.getDefaultInstance())
        return PostState(
            revision = state.revision,
            posts = state.postsList.map(::mapper),
        )
    }

    override suspend fun rename(postEntityId: Long, newName: String) {
        stub.rename(
            Rename.newBuilder().setPostId(postEntityId).setName(newName).build()
        )
    }

    override suspend fun renameToFirst(postEntityIds: List<Long>) {
        stub.renameToFirst(RenameToFirst.newBuilder().addAllPostIds(postEntityIds).build())
    }

    override suspend fun findPostAction(postEntityId: Long): PostActionEntity? {
        val action = stub.findPostAction(Id.newBuilder().setId(postEntityId).build())
        return if (action.id == 0L) null else mapper(action)
    }

    override suspend fun findAllPostActions(): List<PostActionEntity> =
        stub.findAllPostActions(EmptyRequest.getDefaultInstance()).postActionsList.map(::mapper)

    override suspend fun runPostAction(postEntityId: Long) {
        stub.runPostAction(Id.newBuilder().setId(postEntityId).build())
    }

    override suspend fun retryPostAction(postEntityId: Long) {
        stub.retryPostAction(Id.newBuilder().setId(postEntityId).build())
    }

    override suspend fun skipPostAction(postEntityId: Long) {
        stub.skipPostAction(Id.newBuilder().setId(postEntityId).build())
    }

    override suspend fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>) {
        stub.updateCustomFields(
            CustomFieldsUpdate.newBuilder()
                .setPostId(postEntityId)
                .addAllCustomFields(customFields.map {
                    MetadataOuterClass.CustomField.newBuilder().setName(it.name).setValue(it.value).build()
                })
                .build()
        )
    }

    override fun onPostChanges(): Flow<PostChange> =
        stub.onPostChanges(EmptyRequest.getDefaultInstance()).map { change ->
            PostChange(
                revision = change.revision,
                postEntityId = change.postEntityId,
                deleted = change.deleted,
                post = if (change.hasPost()) mapper(change.post) else null,
            )
        }


    override fun onUpdateMetadata(): Flow<Metadata> =
        stub.onUpdateMetadata(EmptyRequest.getDefaultInstance()).map { mapper(it) }


    override suspend fun findImagesByPostEntityId(postEntityId: Long): List<Image> =
        stub.findImagesByPostId(
            Id.newBuilder().setId(postEntityId).build()
        ).imagesList.map(::mapper)

    override suspend fun findPreviewsByPostEntityId(postEntityId: Long): List<String> =
        stub.findPreviewsByPostId(
            Id.newBuilder().setId(postEntityId).build()
        ).previewsList


    override fun onUpdateImagesByPostEntityId(postEntityId: Long): Flow<Image> =
        stub.onUpdateImagesByPostId(Id.newBuilder().setId(postEntityId).build()).map(::mapper)

    override fun onUpdateImages(): Flow<Image> =
        stub.onUpdateImages(EmptyRequest.getDefaultInstance()).map(::mapper)


    override fun onStopped(): Flow<Long> =
        stub.onStopped(EmptyRequest.getDefaultInstance()).map { it.id }

    override fun onUpdatePostActions(): Flow<PostActionEntity> =
        stub.onUpdatePostActions(EmptyRequest.getDefaultInstance()).map(::mapper)


    override fun onNewLog(): Flow<LogEntry> =
        stub.onNewLog(EmptyRequest.getDefaultInstance()).map { mapper(it) }

    override suspend fun initLogger() {
        stub.initLogger(EmptyRequest.getDefaultInstance())
    }

    override fun onThreadChanges(): Flow<StateStreamEvent<Thread>> =
        stub.onThreadChanges(EmptyRequest.getDefaultInstance()).map(::mapperThreadEvent)

    override suspend fun getThreadState(): StateSnapshot<Thread> =
        mapperThreadState(stub.getThreadState(EmptyRequest.getDefaultInstance()))

    override fun onThreadNewPosts(): Flow<ThreadNewPostsEvent> =
        stub.onThreadNewPosts(EmptyRequest.getDefaultInstance())
            .map(::mapper)
            .catch { throwable ->
                if (GrpcStatus.fromThrowable(throwable).code == GrpcStatus.Code.UNIMPLEMENTED) {
                    return@catch
                }
                throw throwable
            }

    override suspend fun threadRemove(threadIdList: List<Long>) {
        stub.threadRemove(IdList.newBuilder().addAllIds(threadIdList).build())
    }

    override suspend fun move(postEntityId: Long, position: MovePosition) {
        stub.move(
            MovePositionMessage.newBuilder().setPostEntityId(postEntityId)
                .setPosition(MovePositionEnum.valueOf(position.name)).build()
        )
    }

    override suspend fun threadClear() {
        stub.threadClear(EmptyRequest.getDefaultInstance())
    }

    override fun onSubscriptionChanges(): Flow<StateStreamEvent<Subscription>> =
        stub.onSubscriptionChanges(EmptyRequest.getDefaultInstance()).map(::mapperSubscriptionEvent)

    override suspend fun getSubscriptionState(): StateSnapshot<Subscription> =
        mapperSubscriptionState(stub.getSubscriptionState(EmptyRequest.getDefaultInstance()))

    override suspend fun subscriptionRemove(threadIdList: List<Long>) {
        stub.subscriptionRemove(IdList.newBuilder().addAllIds(threadIdList).build())
    }

    override suspend fun subscriptionClear() {
        stub.subscriptionClear(EmptyRequest.getDefaultInstance())
    }

    override suspend fun refreshSubscriptions() {
        stub.refreshSubscriptions(EmptyRequest.getDefaultInstance())
    }

    override suspend fun grab(threadId: Long): List<PostSelection> =
        stub.grab(Id.newBuilder().setId(threadId).build()).postSelectionListList.map {
            mapper(
                it
            )
        }


    override suspend fun download(posts: List<ThreadPostId>) {
        stub.download(
            ThreadPostIdList.newBuilder().addAllThreadPostIdList(posts.map {
                EndpointServiceOuterClass.ThreadPostId.newBuilder().setThreadId(it.threadId).setPostId(it.postId)
                    .build()
            }).build()
        )
    }

    override fun onDownloadSpeed(): Flow<DownloadSpeed> =
        stub.onDownloadSpeed(EmptyRequest.getDefaultInstance())
            .map { DownloadSpeed(it.speed) }

    override fun onVGUserUpdate(): Flow<String> =
        stub.onVGUserUpdate(EmptyRequest.getDefaultInstance()).map { it.user }

    override fun onQueueProgress(): Flow<QueueProgress> =
        stub.onQueueProgress(EmptyRequest.getDefaultInstance()).map(::mapper)

    override fun onQueueRanks(): Flow<QueueRanks> =
        stub.onQueueRanks(EmptyRequest.getDefaultInstance()).map(::mapper)

    override suspend fun getQueueState(): QueueState =
        mapper(stub.getQueueState(EmptyRequest.getDefaultInstance()))


    override fun onErrorCountUpdate(): Flow<ErrorCount> =
        stub.onErrorCountUpdate(EmptyRequest.getDefaultInstance())
            .map { ErrorCount(it.count) }

    override fun onTasksRunning(): Flow<Boolean> =
        stub.onTasksRunning(EmptyRequest.getDefaultInstance()).map { it.running }

    override suspend fun getTaskState(): StateSnapshot<TaskEntity> =
        mapperTaskState(stub.getTaskState(EmptyRequest.getDefaultInstance()))

    override fun onTaskChanges(): Flow<StateStreamEvent<TaskEntity>> =
        stub.onTaskChanges(EmptyRequest.getDefaultInstance()).map(::mapperTaskEvent)

    override suspend fun findTasksByPostEntityId(postEntityId: Long): List<TaskEntity> =
        stub.findTasksByPostId(Id.newBuilder().setId(postEntityId).build()).tasksList.map(::mapper)

    override suspend fun dismissTask(taskId: Long) {
        stub.dismissTask(Id.newBuilder().setId(taskId).build())
    }

    override suspend fun clearTasks() {
        stub.clearTasks(EmptyRequest.getDefaultInstance())
    }

    override suspend fun getSettings(): Settings =
        mapper(stub.getSettings(EmptyRequest.getDefaultInstance()))

    override suspend fun saveSettings(settings: Settings) {
        stub.saveSettings(settings.toProto())
    }

    override suspend fun getProxies(): List<String> =
        stub.getProxies(EmptyRequest.getDefaultInstance()).proxiesList

    override fun onUpdateSettings(): Flow<Settings> =
        stub.onUpdateSettings(EmptyRequest.getDefaultInstance()).map(::mapper)

    override suspend fun loggedInUser(): String =
        stub.loggedInUser(EmptyRequest.getDefaultInstance()).user

    override suspend fun getVersion(): String =
        stub.getVersion(EmptyRequest.getDefaultInstance()).version

    override suspend fun getServerInfo(): ServerInfo =
        mapper(endpointServiceCoroutineStub!!.getServerInfo(EmptyRequest.getDefaultInstance()))

    override suspend fun dbMigration(): String =
        stub.dbMigration(EmptyRequest.getDefaultInstance()).message

    override fun downloadImage(downloadRequest: DownloadRequest): Flow<ImageChunk> =
        stub.downloadImage(
            EndpointServiceOuterClass
                .DownloadRequest
                .newBuilder()
                .setImageId(downloadRequest.imageId).build()
        ).map { ImageChunk(it.missing, it.imageId, it.offset, it.data.toByteArray(), it.isLast) }

    private fun mapper(info: ServerInfoResponse): ServerInfo =
        ServerInfo(
            version = info.version,
            applicationFolder = info.applicationFolder,
            databasePath = info.databasePath,
            databaseExists = info.databaseExists,
            databaseSize = info.databaseSize,
            logPath = info.logPath,
            logExists = info.logExists,
            logSize = info.logSize,
            settingsPath = info.settingsPath,
            settingsExists = info.settingsExists,
            settingsSize = info.settingsSize,
            downloadPath = info.downloadPath,
            tempPath = info.tempPath,
            operatingSystem = info.operatingSystem,
            javaVersion = info.javaVersion,
            javaVendor = info.javaVendor,
            uptimeMillis = info.uptimeMillis,
            threadCount = info.threadCount,
            heapUsed = info.heapUsed,
            heapCommitted = info.heapCommitted,
            heapMax = info.heapMax,
            processors = info.processors,
            gcCount = info.gcCount,
            gcTimeMillis = info.gcTimeMillis,
        )

    private fun mapper(notification: EndpointServiceOuterClass.ThreadNewPosts): ThreadNewPostsEvent =
        ThreadNewPostsEvent(
            threadId = notification.threadId,
            title = notification.title,
            link = notification.link,
            newPosts = notification.newPosts,
            subscription = notification.subscription,
        )

    private fun mapper(progress: EndpointServiceOuterClass.QueueProgress) =
        QueueProgress(progress.running, progress.remaining)

    private fun mapper(ranks: EndpointServiceOuterClass.QueueRanks) =
        QueueRanks(ranks.postEntityIdsList)

    private fun mapper(queueState: EndpointServiceOuterClass.QueueState) =
        QueueState(mapper(queueState.progress), mapper(queueState.ranks))

    private fun mapper(settings: SettingsOuterClass.Settings): Settings = Settings(
        viperSettings = ViperSettings(
            login = settings.viperSettings.login,
            username = settings.viperSettings.username,
            password = settings.viperSettings.password,
            thanks = settings.viperSettings.thanks,
            host = settings.viperSettings.host,
            requestLimit = settings.viperSettings.requestLimit,
            fetchMetadata = settings.viperSettings.fetchMetadata,
            watchSubscriptions = settings.viperSettings.watchSubscriptions,
            watchIntervalMinutes = settings.viperSettings.watchIntervalMinutes,
            watchThreads = settings.viperSettings.watchThreads,
        ),
        downloadSettings = DownloadSettings(
            downloadPath = settings.downloadSettings.downloadPath,
            autoStart = settings.downloadSettings.autoStart,
            autoQueueThreshold = settings.downloadSettings.autoQueueThreshold,
            forceOrder = settings.downloadSettings.forceOrder,
            forumSubDirectory = settings.downloadSettings.forumSubDirectory,
            siteSubDirectory = settings.downloadSettings.siteSubDirectory,
            threadSubLocation = settings.downloadSettings.threadSubLocation,
            clearCompleted = settings.downloadSettings.clearCompleted,
            appendPostId = settings.downloadSettings.appendPostId,
            lowercaseExtensions = settings.downloadSettings.lowercaseExtensions,
        ),
        connectionSettings = ConnectionSettings(
            maxConcurrentPerHost = settings.connectionSettings.maxConcurrentPerHost,
            maxGlobalConcurrent = settings.connectionSettings.maxGlobalConcurrent,
            timeout = settings.connectionSettings.timeout,
            maxAttempts = settings.connectionSettings.maxAttempts,
            proxyType = runCatching {
                ProxyType.valueOf(settings.connectionSettings.proxyType.ifBlank { ProxyType.NONE.name })
            }.getOrDefault(ProxyType.NONE),
            proxyHost = settings.connectionSettings.proxyHost,
            proxyPort = settings.connectionSettings.proxyPort,
        ),
        systemSettings = SystemSettings(
            tempPath = settings.systemSettings.tempPath,
            enableClipboardMonitoring = settings.systemSettings.enableClipboardMonitoring,
            clipboardPollingRate = settings.systemSettings.clipboardPollingRate,
            maxEventLog = settings.systemSettings.maxEventLog,
            logLevel = runCatching {
                LogLevel.valueOf(settings.systemSettings.logLevel)
            }.getOrDefault(LogLevel.INFO),
        ),
        automationSettings = AutomationSettings(
            enabled = settings.automationSettings.enabled,
            mode = AutomationMode.valueOf(settings.automationSettings.mode.ifBlank { AutomationMode.REVIEW.name }),
            compress = settings.automationSettings.compress,
            action = runCatching {
                TriggerAction.valueOf(settings.automationSettings.action.ifBlank { TriggerAction.NONE.name })
            }.getOrDefault(TriggerAction.NONE),
            moveDestination = settings.automationSettings.moveDestination,
            moveOverride = settings.automationSettings.moveOverride,
            webhookUrl = settings.automationSettings.webhookUrl,
            webhookMethod = WebhookMethod.valueOf(settings.automationSettings.webhookMethod.ifBlank { WebhookMethod.POST.name }),
            webhookPayload = settings.automationSettings.webhookPayload,
            scriptPath = settings.automationSettings.scriptPath,
            scriptArguments = settings.automationSettings.scriptArguments,
            requiredCustomFields = settings.automationSettings.requiredCustomFieldsList,
        ),
        hostSettings = settings.hostSettingsMap.entries.associate {
            val host = HostName.valueOf(it.key)
            val hostSettings = it.value.settingsMap.entries.associate { hostSettingsEntry ->
                val settingKey = HostSettingKey.valueOf(hostSettingsEntry.key)
                settingKey to hostSettingsEntry.value
            }
            host to hostSettings
        }
    )


    private fun Settings.toProto(): SettingsOuterClass.Settings {
        val viperSettings = with(SettingsOuterClass.ViperSettings.newBuilder()) {
            login = this@toProto.viperSettings.login
            username = this@toProto.viperSettings.username
            password = this@toProto.viperSettings.password
            thanks = this@toProto.viperSettings.thanks
            host = this@toProto.viperSettings.host
            requestLimit = this@toProto.viperSettings.requestLimit
            fetchMetadata = this@toProto.viperSettings.fetchMetadata
            watchSubscriptions = this@toProto.viperSettings.watchSubscriptions
            watchIntervalMinutes = this@toProto.viperSettings.watchIntervalMinutes
            watchThreads = this@toProto.viperSettings.watchThreads
            build()
        }

        val downloadSettings = with(SettingsOuterClass.DownloadSettings.newBuilder()) {
            downloadPath = this@toProto.downloadSettings.downloadPath
            autoStart = this@toProto.downloadSettings.autoStart
            autoQueueThreshold = this@toProto.downloadSettings.autoQueueThreshold
            forceOrder = this@toProto.downloadSettings.forceOrder
            forumSubDirectory = this@toProto.downloadSettings.forumSubDirectory
            siteSubDirectory = this@toProto.downloadSettings.siteSubDirectory
            threadSubLocation = this@toProto.downloadSettings.threadSubLocation
            clearCompleted = this@toProto.downloadSettings.clearCompleted
            appendPostId = this@toProto.downloadSettings.appendPostId
            lowercaseExtensions = this@toProto.downloadSettings.lowercaseExtensions
            build()
        }

        val connectionSettings = with(SettingsOuterClass.ConnectionSettings.newBuilder()) {
            maxConcurrentPerHost = this@toProto.connectionSettings.maxConcurrentPerHost
            maxGlobalConcurrent = this@toProto.connectionSettings.maxGlobalConcurrent
            timeout = this@toProto.connectionSettings.timeout
            maxAttempts = this@toProto.connectionSettings.maxAttempts
            proxyType = this@toProto.connectionSettings.proxyType.name
            proxyHost = this@toProto.connectionSettings.proxyHost
            proxyPort = this@toProto.connectionSettings.proxyPort
            build()
        }

        val systemSettings = with(SettingsOuterClass.SystemSettings.newBuilder()) {
            tempPath = this@toProto.systemSettings.tempPath
            enableClipboardMonitoring = this@toProto.systemSettings.enableClipboardMonitoring
            clipboardPollingRate = this@toProto.systemSettings.clipboardPollingRate
            maxEventLog = this@toProto.systemSettings.maxEventLog
            logLevel = this@toProto.systemSettings.logLevel.name
            build()
        }

        val automationSettings = with(SettingsOuterClass.AutomationSettings.newBuilder()) {
            enabled = this@toProto.automationSettings.enabled
            mode = this@toProto.automationSettings.mode.name
            compress = this@toProto.automationSettings.compress
            action = this@toProto.automationSettings.action.name
            moveDestination = this@toProto.automationSettings.moveDestination
            moveOverride = this@toProto.automationSettings.moveOverride
            webhookUrl = this@toProto.automationSettings.webhookUrl
            webhookMethod = this@toProto.automationSettings.webhookMethod.name
            webhookPayload = this@toProto.automationSettings.webhookPayload
            scriptPath = this@toProto.automationSettings.scriptPath
            scriptArguments = this@toProto.automationSettings.scriptArguments
            addAllRequiredCustomFields(this@toProto.automationSettings.requiredCustomFields)
            build()
        }

        return with(SettingsOuterClass.Settings.newBuilder()) {
            this.connectionSettings = connectionSettings
            this.downloadSettings = downloadSettings
            this.viperSettings = viperSettings
            this.systemSettings = systemSettings
            this.automationSettings = automationSettings
            this@toProto.hostSettings.forEach { (hostKey, hostSettings) ->
                val hostSetting = with(SettingsOuterClass.HostSettingsMap.newBuilder()) {
                    hostSettings.forEach { (settingKey, settingValue) ->
                        putSettings(settingKey.name, settingValue)
                    }
                    build()
                }
                putHostSettings(hostKey.name, hostSetting)
            }
            build()
        }
    }

    private fun mapper(postEntity: PostOuterClass.Post): Post {
        return Post(
            id = postEntity.id,
            postTitle = postEntity.postTitle,
            threadTitle = postEntity.threadTitle,
            forum = postEntity.forum,
            prefixId = postEntity.prefixId,
            url = postEntity.url,
            token = postEntity.token,
            postId = postEntity.postId,
            threadId = postEntity.threadId,
            total = postEntity.total,
            hosts = postEntity.hostsList.toSet(),
            downloadDirectory = postEntity.downloadDirectory,
            addedOn = LocalDateTime.parse(postEntity.addedOn, DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            folderName = postEntity.folderName,
            status = Status.valueOf(postEntity.status),
            done = postEntity.done,
            size = postEntity.size,
            downloaded = postEntity.downloaded,
            resolvedNames = postEntity.resolvedNamesList.toList(),
            customFields = postEntity.customFieldsList.map { CustomField(it.name, it.value) },
            actionState = if (postEntity.actionState.isBlank()) ActionState.NONE else ActionState.valueOf(postEntity.actionState),
            actionError = postEntity.actionError,
            missingFields = postEntity.missingFieldsList.toList(),
            author = postEntity.author,
            userId = postEntity.userId,
            postDate = postEntity.postDate,
            edited = postEntity.edited,
            revision = postEntity.revision,
        )
    }

    private fun mapper(image: ImageOuterClass.Image): Image {
        return Image(
            id = image.id,
            url = image.url,
            thumbUrl = image.thumbUrl,
            host = image.host.toByte(),
            index = image.index,
            postEntityId = image.postIdRef,
            size = image.size,
            downloaded = image.downloaded,
            status = Status.valueOf(image.status),
            filename = image.filename,
        )
    }

    private fun mapper(metadata: MetadataOuterClass.Metadata): Metadata {
        return Metadata(
            metadata.postId,
            MetadataEntity.Data(
                metadata.resolvedNamesList,
                metadata.customFieldsList.map { CustomField(it.name, it.value) }
            )
        )
    }

    private fun mapper(action: EndpointServiceOuterClass.PostAction): PostActionEntity {
        val type = runCatching { PostActionType.valueOf(action.type) }
            .getOrDefault(PostActionType.TRIGGER)
        return PostActionEntity(
            id = action.id,
            postIdRef = action.postId,
            type = type,
            action = if (type == PostActionType.TRIGGER) {
                runCatching { TriggerAction.valueOf(action.action.ifBlank { TriggerAction.NONE.name }) }
                    .getOrDefault(TriggerAction.NONE)
            } else {
                TriggerAction.NONE
            },
            state = if (type == PostActionType.TRIGGER) {
                runCatching { ActionState.valueOf(action.state.ifBlank { ActionState.NONE.name }) }
                    .getOrDefault(ActionState.NONE)
            } else {
                ActionState.NONE
            },
            processingAction = if (type == PostActionType.POST_PROCESSING) {
                runCatching { PostProcessingAction.valueOf(action.action) }
                    .getOrDefault(PostProcessingAction.NONE)
            } else {
                PostProcessingAction.NONE
            },
            processingState = if (type == PostActionType.POST_PROCESSING) {
                runCatching { ProcessingState.valueOf(action.state) }
                    .getOrDefault(ProcessingState.NONE)
            } else {
                ProcessingState.NONE
            },
            attempts = action.attempts,
            lastError = action.lastError,
            missingFields = action.missingFieldsList.toList(),
            artifactPath = action.artifactPath,
            artifactType = action.artifactType.takeIf { it.isNotBlank() }
                ?.let { runCatching { ArtifactType.valueOf(it) }.getOrNull() },
            updatedAt = if (action.updatedAt.isBlank()) java.time.LocalDateTime.now() else LocalDateTime.parse(action.updatedAt, DateTimeFormatter.ISO_LOCAL_DATE_TIME),
        )
    }

    private fun mapper(logEntry: Log): LogEntry {
        return LogEntry(
            logEntry.sequence,
            logEntry.timestamp,
            logEntry.threadName,
            logEntry.loggerName,
            logEntry.levelString,
            logEntry.formattedMessage,
            logEntry.throwable,
            logEntry.threadId.takeIf { it > 0 },
            logEntry.postId.takeIf { it > 0 },
        )
    }

    private fun mapperThreadState(state: ThreadState): StateSnapshot<Thread> =
        StateSnapshot(state.revision, state.threadsList.map(::mapper))

    private fun mapperThreadEvent(event: ThreadStreamEvent): StateStreamEvent<Thread> =
        when {
            event.hasSnapshot() -> StateStreamEvent.Snapshot(mapperThreadState(event.snapshot))
            event.hasChange() -> {
                val change = event.change
                StateStreamEvent.Change(
                    StateChange(
                        revision = change.revision,
                        id = change.id,
                        type = me.vripper.model.StateChangeType.valueOf(change.type.name),
                        item = if (change.hasThread()) mapper(change.thread) else null,
                    )
                )
            }
            else -> error("Empty thread stream event")
        }

    private fun mapperSubscriptionState(state: SubscriptionState): StateSnapshot<Subscription> =
        StateSnapshot(state.revision, state.subscriptionsList.map(::mapperSubscription))

    private fun mapperSubscriptionEvent(event: SubscriptionStreamEvent): StateStreamEvent<Subscription> =
        when {
            event.hasSnapshot() -> StateStreamEvent.Snapshot(mapperSubscriptionState(event.snapshot))
            event.hasChange() -> {
                val change = event.change
                StateStreamEvent.Change(
                    StateChange(
                        revision = change.revision,
                        id = change.id,
                        type = me.vripper.model.StateChangeType.valueOf(change.type.name),
                        item = if (change.hasSubscription()) mapperSubscription(change.subscription) else null,
                    )
                )
            }
            else -> error("Empty subscription stream event")
        }

    private fun mapperTaskState(state: TaskState): StateSnapshot<TaskEntity> =
        StateSnapshot(state.revision, state.tasksList.map(::mapper))

    private fun mapperTaskEvent(event: TaskStreamEvent): StateStreamEvent<TaskEntity> =
        when {
            event.hasSnapshot() -> StateStreamEvent.Snapshot(mapperTaskState(event.snapshot))
            event.hasChange() -> {
                val change = event.change
                StateStreamEvent.Change(
                    StateChange(
                        revision = change.revision,
                        id = change.id,
                        type = me.vripper.model.StateChangeType.valueOf(change.type.name),
                        item = if (change.hasTask()) mapper(change.task) else null,
                    )
                )
            }
            else -> error("Empty task stream event")
        }

    private fun mapper(task: Task): TaskEntity {
        return TaskEntity(
            id = task.id,
            postEntityId = task.postEntityId.takeIf { it > 0 },
            relatedPosts = task.relatedPostsList.map { ref ->
                TaskPostRef(
                    postEntityId = ref.postEntityId.takeIf { it > 0 },
                    postId = ref.postId.takeIf { it > 0 },
                    threadId = ref.threadId.takeIf { it > 0 },
                    url = ref.url,
                    title = ref.title,
                )
            },
            name = task.name,
            taskCategory = TaskCategory.valueOf(task.category),
            description = task.description,
            status = TaskStatus.valueOf(task.status),
            result = task.result,
            createdAt = LocalDateTime.parse(task.createdAt, DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            updatedAt = LocalDateTime.parse(task.updatedAt, DateTimeFormatter.ISO_LOCAL_DATE_TIME),
        )
    }

    private fun mapper(thread: ThreadOuterClass.Thread): Thread {
        return Thread(
            thread.id,
            thread.title,
            thread.link,
            thread.threadId,
            thread.total,
            thread.forumId,
            thread.forum,
            thread.prefixId,
            thread.starter,
            thread.starterId,
            thread.created,
            thread.lastPost,
            thread.lastPostId,
            thread.lastPoster,
            thread.replyCount,
            thread.views,
            thread.threadOpen,
            thread.sticky,
            thread.newestPostId,
        )
    }

    private fun mapperSubscription(thread: ThreadOuterClass.Thread): Subscription {
        return Subscription(
            thread.id,
            thread.title,
            thread.link,
            thread.threadId,
            thread.total,
            thread.forumId,
            thread.forum,
            thread.prefixId,
            thread.starter,
            thread.starterId,
            thread.created,
            thread.lastPost,
            thread.lastPostId,
            thread.lastPoster,
            thread.replyCount,
            thread.views,
            thread.threadOpen,
            thread.sticky,
            thread.newestPostId,
        )
    }

    private fun mapper(postSelection: EndpointServiceOuterClass.PostSelection): PostSelection {
        return PostSelection(
            postSelection.threadId,
            postSelection.threadTitle,
            postSelection.postId,
            postSelection.number,
            postSelection.title,
            postSelection.imageCount,
            postSelection.url,
            postSelection.hosts,
            postSelection.forum,
            postSelection.prefixId,
            postSelection.previewsList,
            postSelection.author,
            postSelection.postDate,
            postSelection.edited,
        )
    }

    @Synchronized
    override fun connect(host: String, port: Int, passPhrase: String) {
        disconnect()
        val newChannel = ManagedChannelBuilder.forAddress(host, port)
            .maxInboundMessageSize(MAX_INBOUND_MESSAGE_SIZE)
            .usePlaintext()
            .intercept(ClientE2eEncryptingInterceptor(passPhrase))
            .build()
        channel = newChannel
        endpointServiceCoroutineStub = EndpointServiceGrpcKt.EndpointServiceCoroutineStub(newChannel)
    }

    @Synchronized
    override fun disconnect() {
        val currentChannel = channel
        channel = null
        endpointServiceCoroutineStub = null
        try {
            currentChannel?.shutdownNow()
        } catch (_: Exception) {

        }
    }

    override suspend fun versionCheck(): Boolean? {
        val result = runCatching {
            isAtLeastWithAlphaBeta(getVersion(), MIN_SUPPORTED_VERSION)
        }
        return result.getOrNull()
    }

    fun isAtLeastWithAlphaBeta(actual: String, min: String): Boolean {
        val (actualCore, actualSuffix) = parseVersion(actual) ?: return false
        val (minCore, minSuffix) = parseVersion(min) ?: return false

        val maxLen = maxOf(actualCore.size, minCore.size)
        for (i in 0 until maxLen) {
            val a = actualCore.getOrElse(i) { 0 }
            val m = minCore.getOrElse(i) { 0 }
            if (a != m) return a > m
        }

        return when {
            actualSuffix == null -> true
            minSuffix == null -> false
            else -> actualSuffix.compareTo(minSuffix) >= 0
        }
    }

    private fun parseVersion(version: String): Pair<List<Int>, String?>? {
        val core = version.substringBefore('-').trim()
        if (core.isEmpty()) return null
        val parts = core.split('.').map { it.toIntOrNull() ?: return null }
        val suffix = version.substringAfter('-', "").trim().ifEmpty { null }
        return parts to suffix
    }

    override fun connectionState(): String = channel?.getState(false)?.name ?: ConnectivityState.SHUTDOWN.name
}