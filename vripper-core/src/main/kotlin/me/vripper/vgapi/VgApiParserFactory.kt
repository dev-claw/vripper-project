package me.vripper.vgapi

import me.vripper.host.HostRegistry
import me.vripper.services.RetryPolicyService
import me.vripper.services.TaskService

/**
 * Explicit dependency bundle for the ViperGirls feed parsers. Keeps parser construction out
 * of tasks and services through constructor injection instead of Koin service location.
 */
internal class VgApiParserFactory(
    private val retryPolicyService: RetryPolicyService,
    private val feedClient: FeedClient,
    private val taskService: TaskService,
    private val hostRegistry: HostRegistry,
) {
    fun postLookup(siteProxy: String, threadId: Long, postId: Long): PostLookupAPIParser =
        PostLookupAPIParser(
            siteProxy = siteProxy,
            threadId = threadId,
            postId = postId,
            retryPolicyService = retryPolicyService,
            feedClient = feedClient,
            taskService = taskService,
            hostRegistry = hostRegistry,
        )

    fun threadLookup(siteProxy: String, threadId: Long, since: Long = 0): ThreadLookupAPIParser =
        ThreadLookupAPIParser(
            siteProxy = siteProxy,
            threadId = threadId,
            since = since,
            retryPolicyService = retryPolicyService,
            feedClient = feedClient,
            taskService = taskService,
            hostRegistry = hostRegistry,
        )

    fun subscriptions(siteProxy: String): SubscriptionsAPIParser =
        SubscriptionsAPIParser(
            siteProxy = siteProxy,
            retryPolicyService = retryPolicyService,
            feedClient = feedClient,
            taskService = taskService,
            hostRegistry = hostRegistry,
        )
}
