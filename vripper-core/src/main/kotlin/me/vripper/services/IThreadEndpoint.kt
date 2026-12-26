package me.vripper.services

import kotlinx.coroutines.flow.Flow
import me.vripper.event.ThreadNewPostsEvent
import me.vripper.model.PostSelection
import me.vripper.model.StateSnapshot
import me.vripper.model.StateStreamEvent
import me.vripper.model.Subscription
import me.vripper.model.Thread

interface IThreadEndpoint {
    fun onThreadChanges(): Flow<StateStreamEvent<Thread>>
    suspend fun getThreadState(): StateSnapshot<Thread>
    fun onThreadNewPosts(): Flow<ThreadNewPostsEvent>
    suspend fun threadRemove(threadIdList: List<Long>)
    suspend fun threadClear()

    fun onSubscriptionChanges(): Flow<StateStreamEvent<Subscription>>
    suspend fun getSubscriptionState(): StateSnapshot<Subscription>
    suspend fun subscriptionRemove(threadIdList: List<Long>)
    suspend fun subscriptionClear()
    suspend fun refreshSubscriptions()
    suspend fun grab(threadId: Long): List<PostSelection>
}
