package me.vripper.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import me.vripper.api.EndpointApi
import me.vripper.data.ForumThread
import me.vripper.data.StateSnapshot
import me.vripper.data.StateStreamEvent

class SubscriptionsController(
    api: EndpointApi,
    scope: CoroutineScope,
) : ThreadListController(api, scope) {
    override fun observeThreadChanges(): Flow<StateStreamEvent<ForumThread>> =
        api.onSubscriptionChanges()

    override suspend fun loadThreadState(): StateSnapshot<ForumThread> = api.getSubscriptionState()

    override suspend fun removeThreads(ids: List<Long>) = api.removeSubscriptions(ids)

    override suspend fun clearThreads() = api.clearSubscriptions()

    override val loadErrorMessage = "Unable to load subscriptions"
    override val removeErrorMessage = "Unable to remove subscriptions"
    override val clearErrorMessage = "Unable to clear subscriptions"
}
