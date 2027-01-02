package me.vripper.gui.utils

import io.grpc.Status
import io.grpc.StatusException
import io.grpc.StatusRuntimeException
import kotlinx.coroutines.CancellationException
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointGrpc
import me.vripper.gui.event.ErrorKind
import me.vripper.gui.event.GuiEventBus
import me.vripper.utilities.LoggerDelegate

/**
 * Presents canonical [EndpointFailure]s to the GUI. This object no longer classifies
 * raw transport exceptions; [EndpointGateway] and [ChannelFlowBuilder] normalise them.
 */
object GuiErrorReporter {

    private val log by LoggerDelegate()

    @Volatile
    private var connectionDown = false

    fun report(
        source: String,
        throwable: Throwable,
        streamFailure: Boolean = false,
    ) {
        if (isExpectedShutdown(throwable)) {
            log.debug("Ignoring expected gRPC shutdown error during session change: $source")
            return
        }
        reportFailure(source, EndpointGrpc.fromThrowable(throwable), streamFailure, throwable)
    }

    fun reportFailure(
        source: String,
        failure: EndpointFailure,
        streamFailure: Boolean = false,
        cause: Throwable? = null,
    ) {
        val message = message(failure)
        val kind = classify(failure)
        log.error("Endpoint error [$source]: $message", cause)
        GuiEventBus.tryPublishEvent(GuiEventBus.RemoteError(source, message, kind))
        if (isConnectionFailure(failure, streamFailure)) {
            publishConnectionFailure(source, message)
        }
    }

    internal fun logSuppressed(source: String, failure: EndpointFailure, cause: Throwable?) {
        log.debug("Endpoint error (handled locally) [$source]: ${message(failure)}", cause)
    }

    @Synchronized
    private fun publishConnectionFailure(source: String, message: String) {
        if (connectionDown) return
        connectionDown = true
        GuiEventBus.tryPublishEvent(GuiEventBus.ConnectionFailure(source, message))
    }

    fun reportStreamValue(source: String) {
        if (!connectionDown) return
        synchronized(this) {
            if (!connectionDown) return
            connectionDown = false
            GuiEventBus.tryPublishEvent(GuiEventBus.ConnectionRecovered(source))
        }
    }

    @Synchronized
    fun resetConnectionState() {
        connectionDown = false
    }

    suspend fun <T> call(source: String, reportErrors: Boolean = true, block: suspend () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val failure = EndpointGrpc.fromThrowable(t)
            if (reportErrors) {
                if (!isExpectedShutdown(t)) {
                    reportFailure(source, failure, cause = t)
                }
            } else {
                logSuppressed(source, failure, t)
            }
            Result.failure(t)
        }
    }

    fun message(failure: EndpointFailure): String = when (failure) {
        is EndpointFailure.Internal -> failure.correlationId
            ?.let { "${failure.message} (ref: $it)" }
            ?: failure.message

        else -> failure.message
    }

    fun message(throwable: Throwable): String = message(EndpointGrpc.fromThrowable(throwable))

    internal fun isExpectedShutdown(throwable: Throwable): Boolean {
        if (AppEndpointManager.currentAppState() != GuiEventBus.ChangingSession) return false
        return generateSequence(throwable) { it.cause }.any { cause ->
            val status = when (cause) {
                is StatusRuntimeException -> cause.status
                is StatusException -> cause.status
                else -> null
            }
            status?.code == Status.Code.UNAVAILABLE && status.description == "Channel shutdownNow invoked"
        }
    }

    internal fun isConnectionFailure(throwable: Throwable, streamFailure: Boolean): Boolean =
        streamFailure && classify(throwable) == ErrorKind.TRANSPORT

    internal fun isConnectionFailure(failure: EndpointFailure, streamFailure: Boolean): Boolean =
        streamFailure && classify(failure) == ErrorKind.TRANSPORT

    internal fun classify(throwable: Throwable): ErrorKind =
        classify(EndpointGrpc.fromThrowable(throwable))

    internal fun classify(failure: EndpointFailure): ErrorKind = when (failure) {
        is EndpointFailure.Unavailable,
        is EndpointFailure.Tls -> ErrorKind.TRANSPORT
        is EndpointFailure.Validation,
        is EndpointFailure.NotFound,
        is EndpointFailure.Conflict,
        is EndpointFailure.Precondition,
        is EndpointFailure.PermissionDenied,
        is EndpointFailure.Unsupported -> ErrorKind.DOMAIN

        is EndpointFailure.Internal -> ErrorKind.UNEXPECTED
    }
}
