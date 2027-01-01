package me.vripper.services

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.time.sample
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import me.vripper.entities.*
import me.vripper.event.*
import me.vripper.model.*
import me.vripper.services.download.DownloadService
import me.vripper.services.download.MovePosition
import me.vripper.tasks.TaskFactory
import me.vripper.tasks.TaskStatus
import me.vripper.tls.ServerTlsRuntime
import me.vripper.utilities.ApplicationProperties
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.ProtocolVersion
import me.vripper.utilities.extractBaseUrl
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.time.Duration
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.pathString
import kotlin.jvm.optionals.getOrNull
import java.nio.file.Path as NioPath

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class AppEndpointService(
    private val downloadService: DownloadService,
    private val dataAccessService: DataAccessService,
    private val threadCacheService: ThreadCacheService,
    private val settingsService: SettingsService,
    private val vgAuthService: VGAuthService,
    private val logService: LogService,
    private val taskService: TaskService,
    private val taskFactory: TaskFactory,
    private val postActionService: PostActionService,
) : IAppEndpointService {

    private val log by LoggerDelegate()
    private val json = Json { ignoreUnknownKeys = true }
    private val postGate = ScopedGate<Long>()
    private val threadGate = ScopedGate<Long>()

    override suspend fun scanLinks(postLinks: String, origin: IPostCommandEndpoint.ScanOrigin) {
        taskFactory.submit(taskFactory.scanLinks(postLinks, origin))
    }

    override suspend fun restartAll(postEntityIds: List<Long>) {
        // An empty selection means "all posts" in DownloadService, so it is a bulk operation.
        if (postEntityIds.isEmpty()) {
            postGate.withExclusive {
                downloadService.restartAll()
            }
            return
        }
        postGate.withShared(postEntityIds) {
            val posts = postEntityIds.mapNotNull { postEntityId ->
                if (dataAccessService.existsAsync(postEntityId)) {
                    dataAccessService.findPostByEntityIdAsync(postEntityId)
                } else {
                    null
                }
            }
            // Never pass an empty list here: DownloadService treats it as "restart all".
            if (posts.isNotEmpty()) {
                downloadService.restartAll(posts)
            }
        }
    }

    override suspend fun download(posts: List<ThreadPostId>) {
        posts.map {
            val thread = dataAccessService.findThreadByThreadIdAsync(it.threadId).getOrNull()
            val subscription = if (thread == null) {
                dataAccessService.findSubscriptionByThreadIdAsync(it.threadId).getOrNull()
            } else {
                null
            }
            val siteProxy = (thread?.link ?: subscription?.link)?.extractBaseUrl()
                ?: settingsService.settings.viperSettings.host
            PostIdentifier(siteProxy, it.threadId, it.postId)
        }.also {
            taskFactory.submit(taskFactory.queueItems(it))
        }
    }

    override suspend fun stopAll(postEntityIds: List<Long>) {
        if (postEntityIds.isEmpty()) {
            postGate.withExclusive {
                downloadService.stopAll()
            }
        } else {
            postGate.withShared(postEntityIds) {
                downloadService.stop(postEntityIds)
            }
        }
    }

    override suspend fun remove(postEntityIds: List<Long>, deleteImages: Boolean) {
        if (postEntityIds.isEmpty()) {
            postGate.withExclusive {
                dataAccessService.removeAllAsync(postEntityIds, deleteImages)
            }
        } else {
            postGate.withShared(postEntityIds) {
                downloadService.stop(postEntityIds)
                dataAccessService.removeAllAsync(postEntityIds, deleteImages)
            }
        }
    }

    override suspend fun clearCompleted(deleteImages: Boolean): List<Long> {
        return postGate.withExclusive {
            dataAccessService.clearCompletedAsync(deleteImages)
        }
    }

    override suspend fun refreshSubscriptions() {
        taskFactory.submit(taskFactory.subscriptions())
    }

    override suspend fun grab(threadId: Long): List<PostSelection> {
        return threadGate.withShared(threadId) {
            try {
                val thread = dataAccessService.findThreadByThreadIdAsync(threadId).getOrNull()
                val subscription = if (thread == null) {
                    dataAccessService.findSubscriptionByThreadIdAsync(threadId).getOrNull()
                } else {
                    null
                }
                val siteProxy = (thread?.link ?: subscription?.link)?.extractBaseUrl()
                    ?: settingsService.settings.viperSettings.host
                val threadLookupResult = threadCacheService.loadThenCache(threadId, siteProxy)
                if (threadLookupResult.error.isNotBlank()) {
                    throw EndpointException(
                        EndpointFailure.Precondition(
                            "Error occurred for threadId = $threadId, ${threadLookupResult.error}"
                        )
                    )
                }
                threadLookupResult.postItemList.map { postItem ->
                    PostSelection(
                        postItem.threadId,
                        postItem.threadTitle,
                        postItem.postId,
                        postItem.number,
                        postItem.title,
                        postItem.imageCount,
                        postItem.url,
                        postItem.hosts.joinToString(", ") { "${it.first} (${it.second})" },
                        postItem.forum,
                        postItem.prefixId,
                        postItem.imageItemList.map { it.thumbLink },
                        postItem.author,
                        postItem.date,
                        postItem.edited,
                    )
                }.ifEmpty {
                    throw EndpointException(
                        EndpointFailure.Precondition(
                            "Nothing found for threadId = $threadId"
                        )
                    )
                }
            } catch (e: EndpointException) {
                log.error(e.message)
                throw e
            } catch (e: Exception) {
                log.error(e.message)
                throw e
            }
        }
    }

    override suspend fun threadRemove(threadIdList: List<Long>) {
        threadGate.withShared(threadIdList) {
            threadIdList.forEach {
                dataAccessService.removeThreadAsync(it)
            }
        }
    }

    override suspend fun threadClear() {
        threadGate.withExclusive {
            dataAccessService.clearQueueLinksAsync()
        }
    }

    override suspend fun renameToFirst(postEntityIds: List<Long>) {
        postEntityIds.forEach { postEntityId ->
            val metadata = dataAccessService.findMetadataByPostEntityIdAsync(postEntityId).orElse(null)
            metadata?.data?.resolvedNames?.firstOrNull()?.let { rename(postEntityId, it) }
        }
    }

    override suspend fun rename(postEntityId: Long, newName: String) {
        if (newName.isBlank()) {
            throw EndpointException(
                EndpointFailure.Validation("Folder name cannot be empty", field = "name")
            )
        }
        if (!dataAccessService.exists(postEntityId)) {
            throw postNotFound(postEntityId)
        }
        val result = taskService.submitForResult(taskFactory.rename(postEntityId, newName)).await()
        when (result.status) {
            TaskStatus.SUCCESS -> Unit
            TaskStatus.WARNING -> throw EndpointException(
                EndpointFailure.NotFound(
                    result.result.ifBlank { "Post with id = $postEntityId does not exist" },
                    resource = "post",
                    id = postEntityId.toString(),
                )
            )

            TaskStatus.FAILURE -> throw EndpointException(
                EndpointFailure.Precondition(
                    result.result.ifBlank { "Failed to rename post #$postEntityId" }
                )
            )

            else -> Unit
        }
    }

    override suspend fun findPostAction(postEntityId: Long): PostActionEntity? =
        dataAccessService.findPostActionAsync(postEntityId)

    override suspend fun findAllPostActions(): List<PostActionEntity> =
        withContext(Dispatchers.IO) { dataAccessService.findAllPostActions() }

    override suspend fun runPostAction(postEntityId: Long) {
        postActionService.run(postEntityId)
    }

    override suspend fun retryPostAction(postEntityId: Long) {
        postActionService.retry(postEntityId)
    }

    override suspend fun skipPostAction(postEntityId: Long) {
        postActionService.skip(postEntityId)
    }

    override suspend fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>) {
        postActionService.updateCustomFields(postEntityId, customFields)
    }

    override fun onPostChanges(): Flow<PostChange> =
        EventBus.subscribe<PostChangeEvent>()
            .flatMapConcat { event -> event.changes.asFlow() }
            .map { change ->
                if (change.deleted) {
                    PostChange(
                        revision = change.revision,
                        postEntityId = change.postEntityId,
                        deleted = true,
                        post = null,
                    )
                } else {
                    val postEntity = change.postEntity
                        ?: throw IllegalStateException("Upsert post change without post entity")
                    PostChange(
                        revision = change.revision,
                        postEntityId = change.postEntityId,
                        deleted = false,
                        post = mapper(postEntity, null, null),
                    )
                }
            }


    override fun onUpdateMetadata(): Flow<Metadata> =
        EventBus.subscribe<MetadataUpdateEvent>().map { it.metadataEntity }


    override suspend fun getPostState(): PostState {
        val snapshot = dataAccessService.findAllPostsSnapshotAsync()
        val metadataByPost = snapshot.metadata.associateBy { it.postIdRef }
        val actionsByPost = withContext(Dispatchers.IO) { dataAccessService.findAllPostActions() }
            .associateBy { it.postIdRef }
        return PostState(
            revision = snapshot.revision,
            posts = snapshot.posts.map { postEntity ->
                mapper(
                    postEntity,
                    metadataByPost[postEntity.id],
                    actionsByPost[postEntity.id]
                )
            },
        )
    }

    private fun mapper(
        postEntity: PostEntity,
        metadata: MetadataEntity?,
        action: PostActionEntity?,
    ): Post {
        return Post(
            postEntity.id,
            postEntity.postTitle,
            postEntity.threadTitle,
            postEntity.forum,
            postEntity.prefixId,
            postEntity.url,
            postEntity.token,
            postEntity.vgPostId,
            postEntity.vgThreadId,
            postEntity.total,
            postEntity.hosts,
            postEntity.downloadDirectory,
            postEntity.addedOn,
            postEntity.folderName,
            postEntity.status,
            postEntity.done,
            postEntity.size,
            postEntity.downloaded,
            metadata?.data?.resolvedNames ?: emptyList(),
            metadata?.data?.customFields ?: emptyList(),
            action?.state ?: ActionState.NONE,
            action?.lastError ?: "",
            action?.missingFields ?: emptyList(),
            postEntity.author,
            postEntity.userId,
            postEntity.postDate,
            postEntity.edited,
            postEntity.revision,
        )
    }

    override suspend fun findPost(postEntityId: Long): Post {
        val snapshot = dataAccessService.findPostSnapshotAsync(postEntityId)
        val action = dataAccessService.findPostActionAsync(postEntityId)
        return mapper(snapshot.post, snapshot.metadata, action)
    }

    override suspend fun findImagesByPostEntityId(postEntityId: Long): List<Image> {
        return dataAccessService.findImagesByPostEntityIdAsync(postEntityId)
    }

    override suspend fun findPreviewsByPostEntityId(postEntityId: Long): List<String> {
        return dataAccessService.findPreviewsByPostEntityIdAsync(postEntityId)
    }

    override fun onUpdateImagesByPostEntityId(postEntityId: Long): Flow<Image> =
        EventBus.subscribe<ImageEvent>().map {
            it.imageEntities.filter { imageEntity: Image -> imageEntity.postEntityId == postEntityId }
        }.filter { it.isNotEmpty() }.flatMapConcat { it.asFlow() }

    override fun onUpdateImages(): Flow<Image> =
        EventBus.subscribe<ImageEvent>().flatMapConcat { it.imageEntities.asFlow() }

    override fun onStopped(): Flow<Long> = merge(
        EventBus.subscribe<StoppedEvent>().flatMapConcat { it.postIds.asFlow() },
        EventBus.subscribe<StoppedAllEvent>().map { StoppedEvent.ALL_POSTS_ID }
    )

    override fun onUpdatePostActions(): Flow<PostActionEntity> =
        EventBus.subscribe<PostActionUpdateEvent>().map { it.postActionEntity }

    override fun onNewLog() = EventBus.subscribe<LogCreateEvent>().map { it.logEntryEntity }

    override suspend fun initLogger() = logService.init()

    override fun onThreadChanges(): Flow<StateStreamEvent<Thread>> =
        stateEventStream(
            EventBus.subscribe<ThreadChangeEvent>().map { it.change },
            { dataAccessService.createThreadSnapshotAsync() },
        )

    override suspend fun getThreadState(): StateSnapshot<Thread> =
        dataAccessService.createThreadSnapshotAsync()

    override fun onThreadNewPosts(): Flow<ThreadNewPostsEvent> =
        EventBus.subscribe<ThreadNewPostsEvent>()

    override fun onSubscriptionChanges(): Flow<StateStreamEvent<Subscription>> =
        stateEventStream(
            EventBus.subscribe<SubscriptionChangeEvent>().map { it.change },
            { dataAccessService.createSubscriptionSnapshotAsync() },
        )

    override suspend fun getSubscriptionState(): StateSnapshot<Subscription> =
        dataAccessService.createSubscriptionSnapshotAsync()

    override suspend fun subscriptionRemove(threadIdList: List<Long>) {
        threadIdList.forEach { dataAccessService.removeSubscriptionAsync(it) }
    }

    override suspend fun subscriptionClear() {
        dataAccessService.clearSubscriptionsAsync()
    }

    override fun onDownloadSpeed(): Flow<DownloadSpeed> =
        EventBus.subscribe<DownloadSpeedEvent>().map { it.downloadSpeed }

    override fun onVGUserUpdate(): Flow<String> =
        EventBus.subscribe<VGUserLoginEvent>().map { it.username }

    override fun onQueueProgress(): Flow<QueueProgress> =
        EventBus.subscribe<QueueProgressEvent>().map { it.progress }

    override fun onQueueRanks(): Flow<QueueRanks> =
        EventBus.subscribe<QueueRanksEvent>().map { it.ranks }

    override suspend fun getQueueState(): QueueState {
        return downloadService.getQueueState()
    }

    override fun onErrorCountUpdate(): Flow<ErrorCount> =
        EventBus.subscribe<ErrorCountEvent>().map { it.errorCount }

    override fun onTasksRunning(): Flow<Boolean> =
        EventBus.subscribe<LoadingTasks>().sample(Duration.ofMillis(500)).map { it.loading }

    override fun onTaskChanges(): Flow<StateStreamEvent<TaskEntity>> =
        stateEventStream(
            EventBus.subscribe<TaskChangeEvent>().map { it.change },
            { taskService.createSnapshotAsync() },
        )

    override suspend fun getTaskState(): StateSnapshot<TaskEntity> = taskService.createSnapshotAsync()

    override suspend fun findTasksByPostEntityId(postEntityId: Long): List<TaskEntity> =
        taskService.findByPostEntityIdAsync(postEntityId)

    override suspend fun dismissTask(taskId: Long) = taskService.dismissAsync(taskId)

    override suspend fun clearTasks() = taskService.clearAsync()

    override suspend fun getSettings(): Settings = settingsService.settings

    override suspend fun saveSettings(settings: Settings) = settingsService.newSettings(settings)

    override suspend fun getProxies(): List<String> = settingsService.getProxies()

    override fun onUpdateSettings(): Flow<Settings> =
        EventBus.subscribe<SettingsUpdateEvent>().map { it.settings }

    override suspend fun loggedInUser(): String = vgAuthService.loggedUser

    override suspend fun getVersion(): VersionInfo =
        VersionInfo(
            version = ApplicationProperties.VERSION,
            protocolVersion = ProtocolVersion.CURRENT,
        )

    override suspend fun getServerInfo(): ServerInfo {
        val appDir = VRIPPER_DIR
        val database = appDir.resolve("vripper.db")
        val logFile = appDir.resolve("vripper.log")
        val settingsFile = appDir.resolve("config.json")
        val runtime = Runtime.getRuntime()
        val gcBeans = ManagementFactory.getGarbageCollectorMXBeans()
        val settings = settingsService.settings
        return ServerInfo(
            version = ApplicationProperties.VERSION.trim(),
            applicationFolder = appDir.pathString,
            databasePath = database.pathString,
            databaseExists = Files.isRegularFile(database),
            databaseSize = fileSize(database),
            logPath = logFile.pathString,
            logExists = Files.isRegularFile(logFile),
            logSize = fileSize(logFile),
            settingsPath = settingsFile.pathString,
            settingsExists = Files.isRegularFile(settingsFile),
            settingsSize = fileSize(settingsFile),
            downloadPath = settings.downloadSettings.downloadPath,
            tempPath = settings.systemSettings.tempPath,
            operatingSystem = "${System.getProperty("os.name")} ${System.getProperty("os.version")} " +
                    "(${System.getProperty("os.arch")})",
            javaVersion = System.getProperty("java.version"),
            javaVendor = System.getProperty("java.vendor"),
            uptimeMillis = ManagementFactory.getRuntimeMXBean().uptime,
            threadCount = ManagementFactory.getThreadMXBean().threadCount,
            heapUsed = runtime.totalMemory() - runtime.freeMemory(),
            heapCommitted = runtime.totalMemory(),
            heapMax = runtime.maxMemory(),
            processors = runtime.availableProcessors(),
            gcCount = gcBeans.sumOf { it.collectionCount.coerceAtLeast(0) },
            gcTimeMillis = gcBeans.sumOf { it.collectionTime.coerceAtLeast(0) },
            tlsEnabled = ServerTlsRuntime.certificate != null,
            tlsCertificateSubject = ServerTlsRuntime.certificate?.subject.orEmpty(),
            tlsCertificateIssuer = ServerTlsRuntime.certificate?.issuer.orEmpty(),
            tlsCertificateNotAfter = ServerTlsRuntime.certificate?.notAfter?.toEpochMilli() ?: 0L,
            tlsCertificateFingerprint = ServerTlsRuntime.certificate?.fingerprintSha256.orEmpty(),
            tlsCertificateSans = ServerTlsRuntime.certificate?.subjectAltNames.orEmpty(),
        )
    }

    private fun fileSize(path: NioPath): Long =
        runCatching { if (Files.isRegularFile(path)) Files.size(path) else 0L }.getOrDefault(0L)

    override suspend fun move(postEntityId: Long, position: MovePosition) {
        downloadService.move(postEntityId, position)
    }

    override fun downloadImage(downloadRequest: DownloadRequest): Flow<ImageChunk> = flow {
        val imageEntity = dataAccessService.findImageByIdAsync(downloadRequest.imageId)
            .orElseThrow {
                EndpointException(
                    EndpointFailure.NotFound(
                        "Image with id = ${downloadRequest.imageId} does not exist",
                        resource = "image",
                        id = downloadRequest.imageId.toString(),
                    )
                )
            }
        val postEntity = dataAccessService.findPostByEntityIdAsync(imageEntity.postEntityId)
        val filePath = Path(postEntity.downloadDirectory)
            .resolve(postEntity.folderName)
            .resolve(imageEntity.filename)

        if (imageEntity.filename.isBlank() || !filePath.exists()) {
            emit(
                ImageChunk(
                    missing = true,
                    imageId = downloadRequest.imageId,
                    offset = 0,
                    data = ByteArray(0),
                    isLast = true
                )
            )
            return@flow
        }

        val chunkSize = 256 * 1024
        val totalSize = Files.size(filePath)
        if (totalSize == 0L) {
            emit(
                ImageChunk(
                    missing = false,
                    imageId = downloadRequest.imageId,
                    offset = 0,
                    data = ByteArray(0),
                    isLast = true
                )
            )
            return@flow
        }

        Files.newInputStream(filePath).use { input ->
            val buffer = ByteArray(chunkSize)
            var offset = 0L
            while (true) {
                val read = input.read(buffer)
                if (read == -1) {
                    break
                }
                offset += read
                val isLast = offset >= totalSize
                emit(
                    ImageChunk(
                        missing = false,
                        imageId = downloadRequest.imageId,
                        offset = offset - read,
                        data = buffer.copyOf(read),
                        isLast = isLast
                    )
                )
                if (isLast) {
                    break
                }
            }
        }
    }

    override fun connectionState(): String {
        return ""
    }

    private fun postNotFound(postEntityId: Long): EndpointException = EndpointException(
        EndpointFailure.NotFound(
            "Post with id = $postEntityId does not exist",
            resource = "post",
            id = postEntityId.toString(),
        )
    )

    override suspend fun connect(host: String, port: Int, passPhrase: String, transport: RemoteTransport) {
    }

    override suspend fun disconnect() {
    }
}