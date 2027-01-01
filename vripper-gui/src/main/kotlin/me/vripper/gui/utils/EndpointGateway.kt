package me.vripper.gui.utils

import kotlinx.coroutines.CancellationException
import me.vripper.endpoint.EndpointGrpc
import me.vripper.endpoint.EndpointResult
import me.vripper.services.IAppEndpointService

enum class ErrorReporting {
    /** Publish a global error banner and connection state for background/command failures. */
    GLOBAL,

    /** The caller presents the failure inline (forms, dialogs, pickers). */
    NONE,
}

/**
 * Single GUI boundary over the current local or remote [IAppEndpointService].
 * Every failure leaves this object as a canonical [EndpointFailure].
 */
object EndpointGateway {

    suspend fun <T> call(
        source: String,
        reporting: ErrorReporting = ErrorReporting.GLOBAL,
        service: IAppEndpointService = AppEndpointManager.currentAppEndpointService(),
        block: suspend IAppEndpointService.() -> T,
    ): EndpointResult<T> = attempt(source, reporting) { service.block() }

    /** Normalises any non-endpoint operation (startup, connection lifecycle) into the same failure model. */
    suspend fun <T> attempt(
        source: String,
        reporting: ErrorReporting = ErrorReporting.GLOBAL,
        block: suspend () -> T,
    ): EndpointResult<T> {
        return try {
            EndpointResult.Success(block())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            val failure = EndpointGrpc.fromThrowable(throwable)
            when {
                reporting == ErrorReporting.NONE -> GuiErrorReporter.logSuppressed(source, failure, throwable)
                GuiErrorReporter.isExpectedShutdown(throwable) -> GuiErrorReporter.logSuppressed(source, failure, throwable)
                else -> GuiErrorReporter.reportFailure(source, failure, cause = throwable)
            }
            EndpointResult.Failure(failure)
        }
    }

    /** Runs a command whose only outcome is success/failure reported through the gateway policy. */
    suspend fun command(
        source: String,
        reporting: ErrorReporting = ErrorReporting.GLOBAL,
        service: IAppEndpointService = AppEndpointManager.currentAppEndpointService(),
        block: suspend IAppEndpointService.() -> Unit,
    ) {
        call(source, reporting, service, block)
    }
}
