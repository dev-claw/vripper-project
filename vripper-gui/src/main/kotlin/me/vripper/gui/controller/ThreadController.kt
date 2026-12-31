package me.vripper.gui.controller

import kotlinx.coroutines.flow.map
import me.vripper.entities.ThreadEntity
import me.vripper.gui.model.ThreadModel
import me.vripper.gui.model.ThreadSelectionModel
import me.vripper.gui.utils.AppEndpointManager.currentAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.localAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.remoteAppEndpointService
import me.vripper.gui.utils.ChannelFlowBuilder
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.model.StateChange
import me.vripper.model.StateSnapshot
import me.vripper.model.StateStreamEvent
import me.vripper.model.ThreadPostId
import org.koin.core.component.KoinComponent
import me.vripper.gui.fx.Controller

class ThreadController : KoinComponent, Controller() {

    val threadChanges = ChannelFlowBuilder.build(
        { localAppEndpointService.onThreadChanges().map(::stateEventMapper) },
        { remoteAppEndpointService.onThreadChanges().map(::stateEventMapper) },
        "thread-state",
    )

    val newThreadPosts = ChannelFlowBuilder.build(
        localAppEndpointService::onThreadNewPosts,
        remoteAppEndpointService::onThreadNewPosts,
    )

    private fun stateEventMapper(event: StateStreamEvent<ThreadEntity>): StateStreamEvent<ThreadModel> =
        when (event) {
            is StateStreamEvent.Snapshot -> StateStreamEvent.Snapshot(
                StateSnapshot(
                    event.snapshot.revision,
                    event.snapshot.items.map(::threadModelMapper),
                )
            )
            is StateStreamEvent.Change -> StateStreamEvent.Change(
                StateChange(
                    event.change.revision,
                    event.change.id,
                    event.change.type,
                    event.change.item?.let(::threadModelMapper),
                )
            )
        }

    private fun threadModelMapper(it: ThreadEntity): ThreadModel {
        return ThreadModel(
            id = it.id,
            title = it.title,
            link = it.link,
            threadId = it.threadId,
            total = it.total,
            forumId = it.forumId,
            forum = it.forum,
            prefixId = it.prefixId,
            starter = it.starter,
            starterId = it.starterId,
            created = it.created,
            lastPost = it.lastPost,
            lastPostId = it.lastPostId,
            lastPoster = it.lastPoster,
            replyCount = it.replyCount,
            views = it.views,
            open = it.open,
            sticky = it.sticky,
            newestPostId = it.newestPostId,
        )
    }

    suspend fun delete(threadIdList: List<Long>) {
        GuiErrorReporter.call("threads.delete") { currentAppEndpointService().threadRemove(threadIdList) }
    }

    suspend fun clearAll() {
        GuiErrorReporter.call("threads.clear") { currentAppEndpointService().threadClear() }
    }

    /**
     * Loads every selectable post of a thread. The result keeps failures
     * distinct from an empty list so the picker can show a retryable error.
     */
    suspend fun grab(threadId: Long): Result<List<ThreadSelectionModel>> =
        GuiErrorReporter.call("threads.grab") {
            currentAppEndpointService().grab(threadId).map { postItem ->
                ThreadSelectionModel(
                    index = postItem.number,
                    title = postItem.title,
                    url = postItem.url,
                    hosts = postItem.hosts,
                    postId = postItem.postId,
                    threadId = postItem.threadId,
                    previewList = postItem.previews.take(4),
                    prefixId = postItem.prefixId,
                    threadTitle = postItem.threadTitle,
                    imageCount = postItem.imageCount,
                    forum = postItem.forum,
                    author = postItem.author,
                    postDate = postItem.postDate,
                    edited = postItem.edited,
                )
            }
        }

    suspend fun download(selectedItems: List<ThreadSelectionModel>): Result<Unit> =
        GuiErrorReporter.call("threads.download") {
            currentAppEndpointService().download(selectedItems.map {
                ThreadPostId(
                    it.threadId,
                    it.postId
                )
            })
        }
}
