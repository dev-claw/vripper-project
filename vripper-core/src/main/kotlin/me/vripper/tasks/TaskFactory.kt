package me.vripper.tasks

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import me.vripper.entities.PostEntity
import me.vripper.event.EventBus
import me.vripper.model.PostIdentifier
import me.vripper.model.Settings
import me.vripper.model.ThreadIdentifier
import me.vripper.services.DataAccessService
import me.vripper.services.HTTPService
import me.vripper.services.IPostCommandEndpoint
import me.vripper.services.PostActionService
import me.vripper.services.PostMutationLock
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import me.vripper.services.TaskService
import me.vripper.services.ThreadCacheService
import me.vripper.services.VGAuthService
import me.vripper.services.download.DownloadService
import me.vripper.vgapi.VgApiParserFactory
import org.apache.hc.client5.http.protocol.HttpClientContext

/**
 * Explicit construction and submission point for tasks. Tasks receive their
 * collaborators through constructors instead of resolving them through Koin.
 */
internal class TaskFactory(
    private val dataAccessService: DataAccessService,
    private val settingsService: SettingsService,
    private val downloadService: DownloadService,
    private val threadCacheService: ThreadCacheService,
    private val taskService: TaskService,
    private val httpService: HTTPService,
    private val retryPolicyService: RetryPolicyService,
    private val vgAuthService: VGAuthService,
    private val sharedSecurityToken: SharedSecurityToken,
    private val parserFactory: VgApiParserFactory,
    private val eventBus: EventBus,
    private val postMutationLock: PostMutationLock = PostMutationLock.shared,
) {
    fun submit(task: ITask): Job = taskService.submit(task)

    fun submitForResult(task: ITask): Deferred<TaskResult> = taskService.submitForResult(task)

    fun scanLinks(postLinks: String, origin: IPostCommandEndpoint.ScanOrigin): ScanLinksTask =
        ScanLinksTask(postLinks, origin, settingsService, this)

    fun queueItems(items: List<PostIdentifier>): QueueItemsTask =
        QueueItemsTask(
            items,
            dataAccessService,
            settingsService,
            downloadService,
            threadCacheService,
            parserFactory,
            this,
        )

    fun threadLookup(threadIdentifiers: List<ThreadIdentifier>, settings: Settings): ThreadLookupTask =
        ThreadLookupTask(threadIdentifiers, settings, dataAccessService, threadCacheService, this)

    fun subscriptions(): SubscriptionsTask =
        SubscriptionsTask(dataAccessService, settingsService, parserFactory, eventBus)

    fun threadRefresh(): ThreadRefreshTask =
        ThreadRefreshTask(dataAccessService, threadCacheService, eventBus)

    fun fetchMetadata(postEntity: PostEntity): FetchMetadataTask =
        FetchMetadataTask(
            postEntity,
            settingsService,
            vgAuthService,
            httpService,
            retryPolicyService,
            dataAccessService,
        )

    fun scheduleMetadataFetch(postEntity: PostEntity) {
        if (!settingsService.settings.viperSettings.fetchMetadata) {
            return
        }
        submit(fetchMetadata(postEntity))
    }

    fun leaveThanks(
        postEntity: PostEntity,
        authenticated: Boolean,
        context: HttpClientContext,
    ): LeaveThanksTask =
        LeaveThanksTask(
            postEntity,
            authenticated,
            context,
            httpService,
            retryPolicyService,
            settingsService,
            sharedSecurityToken,
        )

    fun rename(postEntityId: Long, newName: String): RenameTask =
        RenameTask(postEntityId, newName, dataAccessService, downloadService, postMutationLock)

    fun postAction(postEntityId: Long, postActionService: PostActionService): PostActionTask =
        PostActionTask(postEntityId, dataAccessService, postActionService)

    fun postProcessing(postEntityId: Long, postActionService: PostActionService): PostProcessingTask =
        PostProcessingTask(postEntityId, dataAccessService, postActionService)
}
