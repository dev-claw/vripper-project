package me.vripper.gui.controller

import kotlinx.coroutines.flow.map
import me.vripper.gui.model.LogModel
import me.vripper.endpoint.EndpointResult
import me.vripper.gui.utils.EndpointGateway
import me.vripper.gui.utils.ErrorReporting
import me.vripper.gui.utils.AppEndpointManager.localAppEndpointService
import me.vripper.gui.utils.AppEndpointManager.remoteAppEndpointService
import me.vripper.gui.utils.ChannelFlowBuilder
import me.vripper.model.LogEntry
import me.vripper.gui.fx.Controller

class LogController : Controller() {

    val newLogs = ChannelFlowBuilder.build(
        { localAppEndpointService.onNewLog().map(::mapper) },
        { remoteAppEndpointService.onNewLog().map(::mapper) }
    )

    val updateSettings =
        ChannelFlowBuilder.build(
            localAppEndpointService::onUpdateSettings,
            remoteAppEndpointService::onUpdateSettings
        )

    private fun mapper(it: LogEntry): LogModel {
        return LogModel(
            it.sequence,
            it.timestamp,
            it.threadName,
            it.loggerName,
            it.levelString,
            it.formattedMessage,
            it.throwable,
            it.threadId,
            it.postId,
        )
    }

    suspend fun initLogger(): EndpointResult<Unit> =
        EndpointGateway.call("logs.init", ErrorReporting.NONE) { initLogger() }

    suspend fun getMaxEventLog(): EndpointResult<Int> =
        EndpointGateway.call("logs.maxEventLog", ErrorReporting.NONE) {
            getSettings().systemSettings.maxEventLog
        }
}