package me.vripper.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import me.vripper.api.EndpointApi
import me.vripper.data.ForumThread
import me.vripper.data.StateSnapshot
import me.vripper.data.StateStreamEvent

class ThreadsController(
    api: EndpointApi,
    scope: CoroutineScope,
) : ThreadListController(api, scope) {
    override fun observeThreadChanges(): Flow<StateStreamEvent<ForumThread>> = api.onThreadChanges()

    override suspend fun loadThreadState(): StateSnapshot<ForumThread> = api.getThreadState()

    override suspend fun removeThreads(ids: List<Long>) = api.removeThreads(ids)

    override suspend fun clearThreads() = api.clearThreads()

    override val loadErrorMessage = "Unable to load threads"
    override val removeErrorMessage = "Unable to remove threads"
    override val clearErrorMessage = "Unable to clear threads"
}
