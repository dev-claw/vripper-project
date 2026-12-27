package me.vripper.gui.controller

import kotlinx.coroutines.flow.map
import me.vripper.entities.SubscriptionEntity
import me.vripper.gui.model.ThreadModel
import me.vripper.gui.utils.AppEndpointManager.currentAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.localAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.remoteAppEndpointService
import me.vripper.gui.utils.ChannelFlowBuilder
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.model.StateChange
import me.vripper.model.StateSnapshot
import me.vripper.model.StateStreamEvent
import org.koin.core.component.KoinComponent
import me.vripper.gui.fx.Controller

class SubscriptionController : KoinComponent, Controller() {

    val subscriptionChanges = ChannelFlowBuilder.build(
        { localAppEndpointService.onSubscriptionChanges().map(::stateEventMapper) },
        { remoteAppEndpointService.onSubscriptionChanges().map(::stateEventMapper) },
        "subscription-state",
    )

    private fun stateEventMapper(event: StateStreamEvent<SubscriptionEntity>): StateStreamEvent<ThreadModel> =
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

    private fun threadModelMapper(it: SubscriptionEntity): ThreadModel {
        return ThreadModel(
            it.title,
            it.link,
            it.total,
            it.threadId,
            it.forum,
            it.prefixId,
            it.starter,
            it.lastPost,
            it.lastPoster,
            it.replyCount,
            it.views,
            it.newestPostId,
            it.sticky,
            it.open,
        )
    }

    suspend fun delete(threadIdList: List<Long>) {
        GuiErrorReporter.call("subscriptions.delete") {
            currentAppEndpointService().subscriptionRemove(threadIdList)
        }
    }

    suspend fun clearAll() {
        GuiErrorReporter.call("subscriptions.clear") {
            currentAppEndpointService().subscriptionClear()
        }
    }

    suspend fun refresh() {
        GuiErrorReporter.call("subscriptions.refresh") {
            currentAppEndpointService().refreshSubscriptions()
        }
    }
}
