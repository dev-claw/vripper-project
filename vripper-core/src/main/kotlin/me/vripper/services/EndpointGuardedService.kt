package me.vripper.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointGrpc
import me.vripper.entities.CustomField
import me.vripper.entities.PostActionEntity
import me.vripper.entities.TaskEntity
import me.vripper.event.ThreadNewPostsEvent
import me.vripper.model.*
import me.vripper.services.download.MovePosition

/**
 * Enforces the [IAppEndpointService] failure contract for every operation.
 *
 * Service implementations keep their own exception types. This endpoint-layer boundary
 * translates them through [failureMapper] and throws only [EndpointException] across
 * [IAppEndpointService]. Unexpected failures (including from methods with no explicit error
 * conversion, such as [getVersion]) become sanitized [EndpointFailure.Internal] values.
 * Coroutine cancellation passes through unchanged.
 */
class EndpointGuardedService(
    private val delegate: IAppEndpointService,
    private val failureMapper: (Throwable) -> EndpointFailure = EndpointGrpc::fromThrowable,
) : IAppEndpointService {

    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: EndpointException) {
        throw failure
    } catch (throwable: Throwable) {
        throw EndpointException(failureMapper(throwable), throwable)
    }

    private inline fun <T> guardedDirect(block: () -> T): T = try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: EndpointException) {
        throw failure
    } catch (throwable: Throwable) {
        throw EndpointException(failureMapper(throwable), throwable)
    }

    private fun <T> guardedFlow(block: () -> Flow<T>): Flow<T> =
        flow { emitAll(block()) }.catch { throwable ->
            if (throwable is CancellationException || throwable is EndpointException) throw throwable
            throw EndpointException(failureMapper(throwable), throwable)
        }

    override suspend fun scanLinks(postLinks: String, origin: IPostCommandEndpoint.ScanOrigin) =
        guarded { delegate.scanLinks(postLinks, origin) }

    override suspend fun restartAll(postEntityIds: List<Long>) =
        guarded { delegate.restartAll(postEntityIds) }

    override suspend fun remove(postEntityIds: List<Long>, deleteImages: Boolean) =
        guarded { delegate.remove(postEntityIds, deleteImages) }

    override suspend fun stopAll(postEntityIds: List<Long>) =
        guarded { delegate.stopAll(postEntityIds) }

    override suspend fun clearCompleted(deleteImages: Boolean): List<Long> =
        guarded { delegate.clearCompleted(deleteImages) }

    override suspend fun rename(postEntityId: Long, newName: String) =
        guarded { delegate.rename(postEntityId, newName) }

    override suspend fun renameToFirst(postEntityIds: List<Long>) =
        guarded { delegate.renameToFirst(postEntityIds) }

    override suspend fun findPostAction(postEntityId: Long): PostActionEntity? =
        guarded { delegate.findPostAction(postEntityId) }

    override suspend fun findAllPostActions(): List<PostActionEntity> =
        guarded { delegate.findAllPostActions() }

    override suspend fun runPostAction(postEntityId: Long) =
        guarded { delegate.runPostAction(postEntityId) }

    override suspend fun retryPostAction(postEntityId: Long) =
        guarded { delegate.retryPostAction(postEntityId) }

    override suspend fun skipPostAction(postEntityId: Long) =
        guarded { delegate.skipPostAction(postEntityId) }

    override suspend fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>) =
        guarded { delegate.updateCustomFields(postEntityId, customFields) }

    override suspend fun findPost(postEntityId: Long): Post =
        guarded { delegate.findPost(postEntityId) }

    override suspend fun getPostState(): PostState =
        guarded { delegate.getPostState() }

    override suspend fun findImagesByPostEntityId(postEntityId: Long): List<Image> =
        guarded { delegate.findImagesByPostEntityId(postEntityId) }

    override suspend fun findPreviewsByPostEntityId(postEntityId: Long): List<String> =
        guarded { delegate.findPreviewsByPostEntityId(postEntityId) }

    override fun onPostChanges(): Flow<PostChange> =
        guardedFlow { delegate.onPostChanges() }

    override fun onUpdateMetadata(): Flow<Metadata> =
        guardedFlow { delegate.onUpdateMetadata() }

    override fun onUpdateImagesByPostEntityId(postEntityId: Long): Flow<Image> =
        guardedFlow { delegate.onUpdateImagesByPostEntityId(postEntityId) }

    override fun onUpdateImages(): Flow<Image> =
        guardedFlow { delegate.onUpdateImages() }

    override fun onStopped(): Flow<Long> =
        guardedFlow { delegate.onStopped() }

    override fun onUpdatePostActions(): Flow<PostActionEntity> =
        guardedFlow { delegate.onUpdatePostActions() }

    override fun onThreadChanges(): Flow<StateStreamEvent<Thread>> =
        guardedFlow { delegate.onThreadChanges() }

    override suspend fun getThreadState(): StateSnapshot<Thread> =
        guarded { delegate.getThreadState() }

    override fun onThreadNewPosts(): Flow<ThreadNewPostsEvent> =
        guardedFlow { delegate.onThreadNewPosts() }

    override suspend fun threadRemove(threadIdList: List<Long>) =
        guarded { delegate.threadRemove(threadIdList) }

    override suspend fun threadClear() =
        guarded { delegate.threadClear() }

    override fun onSubscriptionChanges(): Flow<StateStreamEvent<Subscription>> =
        guardedFlow { delegate.onSubscriptionChanges() }

    override suspend fun getSubscriptionState(): StateSnapshot<Subscription> =
        guarded { delegate.getSubscriptionState() }

    override suspend fun subscriptionRemove(threadIdList: List<Long>) =
        guarded { delegate.subscriptionRemove(threadIdList) }

    override suspend fun subscriptionClear() =
        guarded { delegate.subscriptionClear() }

    override suspend fun refreshSubscriptions() =
        guarded { delegate.refreshSubscriptions() }

    override suspend fun grab(threadId: Long): List<PostSelection> =
        guarded { delegate.grab(threadId) }

    override fun onVGUserUpdate(): Flow<String> =
        guardedFlow { delegate.onVGUserUpdate() }

    override suspend fun getSettings(): Settings =
        guarded { delegate.getSettings() }

    override suspend fun saveSettings(settings: Settings) =
        guarded { delegate.saveSettings(settings) }

    override suspend fun getProxies(): List<String> =
        guarded { delegate.getProxies() }

    override fun onUpdateSettings(): Flow<Settings> =
        guardedFlow { delegate.onUpdateSettings() }

    override suspend fun loggedInUser(): String =
        guarded { delegate.loggedInUser() }

    override suspend fun getVersion(): VersionInfo =
        guarded { delegate.getVersion() }

    override suspend fun download(posts: List<ThreadPostId>) =
        guarded { delegate.download(posts) }

    override fun onDownloadSpeed(): Flow<DownloadSpeed> =
        guardedFlow { delegate.onDownloadSpeed() }

    override suspend fun getQueueState(): QueueState =
        guarded { delegate.getQueueState() }

    override fun onQueueProgress(): Flow<QueueProgress> =
        guardedFlow { delegate.onQueueProgress() }

    override fun onQueueRanks(): Flow<QueueRanks> =
        guardedFlow { delegate.onQueueRanks() }

    override fun onErrorCountUpdate(): Flow<ErrorCount> =
        guardedFlow { delegate.onErrorCountUpdate() }

    override fun onTasksRunning(): Flow<Boolean> =
        guardedFlow { delegate.onTasksRunning() }

    override suspend fun move(postEntityId: Long, position: MovePosition) =
        guarded { delegate.move(postEntityId, position) }

    override fun downloadImage(downloadRequest: DownloadRequest): Flow<ImageChunk> =
        guardedFlow { delegate.downloadImage(downloadRequest) }

    override fun onNewLog(): Flow<LogEntry> =
        guardedFlow { delegate.onNewLog() }

    override suspend fun initLogger() =
        guarded { delegate.initLogger() }

    override suspend fun getTaskState(): StateSnapshot<TaskEntity> =
        guarded { delegate.getTaskState() }

    override suspend fun findTasksByPostEntityId(postEntityId: Long): List<TaskEntity> =
        guarded { delegate.findTasksByPostEntityId(postEntityId) }

    override fun onTaskChanges(): Flow<StateStreamEvent<TaskEntity>> =
        guardedFlow { delegate.onTaskChanges() }

    override suspend fun dismissTask(taskId: Long) =
        guarded { delegate.dismissTask(taskId) }

    override suspend fun clearTasks() =
        guarded { delegate.clearTasks() }

    override fun connectionState(): String =
        guardedDirect { delegate.connectionState() }

    override suspend fun getServerInfo(): ServerInfo =
        guarded { delegate.getServerInfo() }

    override suspend fun connect(host: String, port: Int, passPhrase: String, transport: RemoteTransport) =
        guarded { delegate.connect(host, port, passPhrase, transport) }

    override suspend fun disconnect() =
        guarded { delegate.disconnect() }
}
