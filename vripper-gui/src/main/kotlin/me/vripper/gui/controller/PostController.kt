package me.vripper.gui.controller

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import me.vripper.entities.CustomField
import me.vripper.entities.Status
import me.vripper.gui.components.fragments.BytesImageSource
import me.vripper.gui.components.fragments.ImageSource
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.fx.Controller
import me.vripper.gui.model.PostModel
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointGrpc
import me.vripper.endpoint.EndpointResult
import me.vripper.endpoint.map
import me.vripper.endpoint.onSuccess
import me.vripper.gui.utils.AppEndpointManager
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.gui.utils.EndpointGateway
import me.vripper.gui.utils.ErrorReporting
import me.vripper.gui.utils.AppEndpointManager.localAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.remoteAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.sessionUpdates
import me.vripper.gui.utils.ChannelFlowBuilder
import me.vripper.model.DownloadRequest
import me.vripper.model.Post
import me.vripper.model.QueueRanks
import me.vripper.model.QueueState
import me.vripper.services.IPostCommandEndpoint
import me.vripper.services.download.MovePosition
import me.vripper.utilities.formatSI
import java.time.format.DateTimeFormatter

class PostController : Controller() {

    private val dateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private val postStateReducer = PostStateReducer()
    private val _postStateUpdates = MutableSharedFlow<PostStateUpdate>(
        replay = 1,
        extraBufferCapacity = 512,
    )
    internal val postStateUpdates: SharedFlow<PostStateUpdate> = _postStateUpdates.asSharedFlow()

    val updateMetadataFlow = ChannelFlowBuilder.build(
        localAppEndpointService::onUpdateMetadata,
        remoteAppEndpointService::onUpdateMetadata,
    )

    val updatePostActionsFlow = ChannelFlowBuilder.build(
        localAppEndpointService::onUpdatePostActions,
        remoteAppEndpointService::onUpdatePostActions,
    )

    private val queueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueRanksUpdates = ChannelFlowBuilder.build(
        localAppEndpointService::onQueueRanks,
        remoteAppEndpointService::onQueueRanks,
    )
    private val _queueRanks = MutableStateFlow(QueueRanks())
    val queueRanks: StateFlow<QueueRanks> = _queueRanks.asStateFlow()

    init {
        queueScope.launch {
            queueRanksUpdates.collect { _queueRanks.value = it }
        }
        queueScope.launch {
            ChannelFlowBuilder.build(
                { localAppEndpointService.postStateFlow(postStateReducer) },
                { remoteAppEndpointService.postStateFlow(postStateReducer) },
                "post-state",
            ).collect { update -> _postStateUpdates.emit(update) }
        }
        queueScope.launch {
            sessionUpdates.collect { event ->
                if (event != GuiEventBus.LocalSession && event != GuiEventBus.RemoteSession) {
                    _queueRanks.value = QueueRanks()
                    postStateReducer.reset()
                }
            }
        }
    }

    suspend fun scan(postLinks: String): EndpointResult<Unit> {
        return EndpointGateway.call("posts.scan", ErrorReporting.NONE) {
            scanLinks(postLinks, IPostCommandEndpoint.ScanOrigin.PASTED)
        }
    }

    suspend fun start(postEntityIdList: List<Long>) {
        EndpointGateway.command("posts.start") { restartAll(postEntityIdList) }
    }

    suspend fun startAll() {
        EndpointGateway.command("posts.startAll") { restartAll() }
    }

    suspend fun delete(postEntityIdList: List<Long>, deleteImages: Boolean = false) {
        EndpointGateway.command("posts.delete") { remove(postEntityIdList, deleteImages) }
    }

    suspend fun stop(postEntityIdList: List<Long>) {
        EndpointGateway.command("posts.stop") { stopAll(postEntityIdList) }
    }

    suspend fun clearPosts(deleteImages: Boolean = false): EndpointResult<List<Long>> {
        return EndpointGateway.call("posts.clearCompleted") {
            clearCompleted(deleteImages)
        }
    }

    suspend fun stopAll() {
        EndpointGateway.command("posts.stopAll") { stopAll() }
    }

    suspend fun find(postEntityId: Long): PostModel? {
        val result = EndpointGateway.call("posts.find", ErrorReporting.NONE) {
            findPost(postEntityId)
        }
        return when (result) {
            is EndpointResult.Success -> mapper(result.value)
            is EndpointResult.Failure -> {
                if (result.error !is EndpointFailure.NotFound) {
                    GuiErrorReporter.reportFailure("posts.find", result.error)
                }
                null
            }
        }
    }

    suspend fun findPreviews(postEntityId: Long): EndpointResult<List<String>> {
        return EndpointGateway.call("posts.previews", ErrorReporting.NONE) {
            findPreviewsByPostEntityId(postEntityId)
        }
    }

    suspend fun getQueueState(): EndpointResult<QueueState> {
        return EndpointGateway.call("queue.state", ErrorReporting.NONE) {
            getQueueState()
        }.onSuccess { _queueRanks.value = it.ranks }
    }

    suspend fun rename(postEntityId: Long, value: String): EndpointResult<Unit> {
        return EndpointGateway.call("posts.rename", ErrorReporting.NONE) {
            rename(postEntityId, value)
        }
    }

    suspend fun renameToFirst(postEntityIds: List<Long>): EndpointResult<Unit> {
        return EndpointGateway.call("posts.renameToFirst", ErrorReporting.NONE) {
            renameToFirst(postEntityIds)
        }
    }

    suspend fun runAction(postEntityId: Long) {
        EndpointGateway.command("posts.action.run") { runPostAction(postEntityId) }
    }

    suspend fun retryAction(postEntityId: Long) {
        EndpointGateway.command("posts.action.retry") { retryPostAction(postEntityId) }
    }

    suspend fun skipAction(postEntityId: Long) {
        EndpointGateway.command("posts.action.skip") { skipPostAction(postEntityId) }
    }

    suspend fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>) {
        EndpointGateway.command("posts.customFields") { updateCustomFields(postEntityId, customFields) }
    }

    suspend fun moveTo(postEntityId: Long, position: MovePosition) {
        EndpointGateway.command("posts.move") { move(postEntityId, position) }
    }

    fun toModel(post: Post): PostModel = mapper(post)

    private fun mapper(post: Post): PostModel {
        return PostModel(
            post.id,
            post.postId,
            post.postTitle,
            progress(post.total, post.done),
            post.status.name,
            post.url,
            post.done,
            post.total,
            post.hosts.joinToString(separator = ", "),
            post.addedOn.format(dateTimeFormatter),
            -1,
            post.getDownloadFolder(),
            post.folderName,
            progressCount(post.total, post.done, post.downloaded),
            emptyList(),
            post.resolvedNames,
            post.threadId,
            post.customFields,
            post.actionState.name,
            post.actionError,
            post.missingFields,
            post.author,
            post.postDate,
            post.edited,
            post.prefixId,
        )
    }

    fun progressCount(total: Int, done: Int, downloaded: Long): String {
        return "${done}/${total} (${downloaded.formatSI()})"
    }

    fun progress(total: Int, done: Int): Double {
        return if (done == 0 && total == 0) 0.0 else (done.toDouble() / total)
    }

    suspend fun getImageSources(item: PostModel): EndpointResult<List<ImageSource>> {
        return EndpointGateway.call("images.findAll", ErrorReporting.NONE) {
            findImagesByPostEntityId(item.id)
        }.map { imageEntities ->
            imageEntities.map { imageEntity ->
                BytesImageSource(
                    imageEntity.id,
                    imageEntity.filename,
                    imageEntity.thumbUrl,
                    imageEntity.postEntityId,
                    imageEntity.status == Status.FINISHED
                ) {
                    AppEndpointManager.currentAppEndpointService().downloadImage(DownloadRequest(imageEntity.id))
                }
            }
        }
    }
}

internal fun isMissingPostError(throwable: Throwable): Boolean =
    EndpointGrpc.fromThrowable(throwable) is EndpointFailure.NotFound
