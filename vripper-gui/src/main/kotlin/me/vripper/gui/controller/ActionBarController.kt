package me.vripper.gui.controller

import me.vripper.gui.utils.AppEndpointManager.localAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.remoteAppEndpointService
import me.vripper.gui.utils.ChannelFlowBuilder
import me.vripper.gui.fx.Controller

class ActionBarController : Controller() {

    val queueProgress = ChannelFlowBuilder.build(
        localAppEndpointService::onQueueProgress,
        remoteAppEndpointService::onQueueProgress
    )
}