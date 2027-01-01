package me.vripper.gui.controller

import me.vripper.endpoint.EndpointResult
import me.vripper.gui.utils.AppEndpointManager.currentAppEndpointService
import me.vripper.gui.utils.EndpointGateway
import me.vripper.gui.utils.ErrorReporting
import me.vripper.gui.utils.AppEndpointManager.localAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.remoteAppEndpointService
import me.vripper.gui.utils.ChannelFlowBuilder
import me.vripper.gui.fx.Controller

class StatusBarController : Controller() {
    suspend fun loggedInUser(): EndpointResult<String> =
        EndpointGateway.call("status.user", ErrorReporting.NONE) { loggedInUser() }

    fun connectionState(): String {
        return runCatching { currentAppEndpointService().connectionState() }.getOrElse { "" }
    }

    suspend fun getVersion(): EndpointResult<String> =
        EndpointGateway.call("status.version", ErrorReporting.NONE) { getVersion().version }

    val vgUserUpdate = ChannelFlowBuilder.build(
        localAppEndpointService::onVGUserUpdate,
        remoteAppEndpointService::onVGUserUpdate,
    )

    val tasksRunning = ChannelFlowBuilder.build(
        localAppEndpointService::onTasksRunning,
        remoteAppEndpointService::onTasksRunning,
    )

    val downloadSpeed = ChannelFlowBuilder.build(
        localAppEndpointService::onDownloadSpeed,
        remoteAppEndpointService::onDownloadSpeed,
    )

    val queueProgress = ChannelFlowBuilder.build(
        localAppEndpointService::onQueueProgress,
        remoteAppEndpointService::onQueueProgress,
    )

    val errorCountUpdate = ChannelFlowBuilder.build(
        localAppEndpointService::onErrorCountUpdate,
        remoteAppEndpointService::onErrorCountUpdate
    )
}