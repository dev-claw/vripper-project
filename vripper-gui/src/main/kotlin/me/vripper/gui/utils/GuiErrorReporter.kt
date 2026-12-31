package me.vripper.gui.utils

import io.grpc.Status
import io.grpc.StatusException
import io.grpc.StatusRuntimeException
import kotlinx.coroutines.CancellationException
import me.vripper.gui.event.ErrorKind
import me.vripper.gui.event.GuiEventBus
import me.vripper.utilities.LoggerDelegate

object GuiErrorReporter {

    private val log by LoggerDelegate()

    @Volatile
    private var connectionDown = false

    fun report(
        source: String,
        throwable: Throwable,
        streamFailure: Boolean = false,
    ) {
        if (AppEndpointManager.currentAppState() == GuiEventBus.ChangingSession && isExpectedShutdown(throwable)) {
            log.debug("Ignoring expected gRPC shutdown error during session change: $source")
            return
        }
        val message = describe(throwable)
        val kind = classify(throwable)
        log.error("Endpoint error [$source]: $message", throwable)
        GuiEventBus.tryPublishEvent(GuiEventBus.RemoteError(source, message, kind))
        if (isConnectionFailure(throwable, streamFailure)) {
            publishConnectionFailure(source, message)
        }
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
            if (reportErrors) {
                report(source, t)
            } else {
                log.debug("Endpoint error [$source]: ${describe(t)}", t)
            }
            Result.failure(t)
        }
    }

    fun message(throwable: Throwable): String = describe(throwable)

    private fun isExpectedShutdown(throwable: Throwable): Boolean {
        return generateSequence(throwable) { it.cause }.any { cause ->
            val status = when (cause) {
                is StatusRuntimeException -> cause.status
                is StatusException -> cause.status
                else -> null
            }
            status?.code == Status.Code.UNAVAILABLE && status.description == "Channel shutdownNow invoked"
        }
    }

    private fun describe(throwable: Throwable): String {
        val statusDescription = when (throwable) {
            is StatusRuntimeException -> throwable.status.let { status ->
                status.description?.takeIf { it.isNotBlank() }?.let { "${status.code.name}: $it" }
                    ?: status.code.name
            }

            is StatusException -> throwable.status.let { status ->
                status.description?.takeIf { it.isNotBlank() }?.let { "${status.code.name}: $it" }
                    ?: status.code.name
            }

            else -> null
        }
        return statusDescription
            ?.takeIf { it.isNotBlank() }
            ?: throwable.message?.takeIf { it.isNotBlank() }
            ?: throwable::class.simpleName
            ?: "Unknown error"
    }

    internal fun isConnectionFailure(throwable: Throwable, streamFailure: Boolean): Boolean =
        streamFailure && classify(throwable) == ErrorKind.TRANSPORT

    internal fun classify(throwable: Throwable): ErrorKind {
        val status = generateSequence(throwable) { it.cause }
            .mapNotNull { cause ->
                when (cause) {
                    is StatusException -> cause.status
                    is StatusRuntimeException -> cause.status
                    else -> null
                }
            }
            .firstOrNull()
        return when (status?.code) {
            Status.Code.UNAVAILABLE,
            Status.Code.DEADLINE_EXCEEDED -> ErrorKind.TRANSPORT

            Status.Code.NOT_FOUND,
            Status.Code.ALREADY_EXISTS,
            Status.Code.INVALID_ARGUMENT,
            Status.Code.FAILED_PRECONDITION,
            Status.Code.OUT_OF_RANGE,
            Status.Code.PERMISSION_DENIED,
            Status.Code.UNAUTHENTICATED,
            Status.Code.UNIMPLEMENTED -> ErrorKind.DOMAIN

            else -> {
                val domainCause = generateSequence(throwable) { it.cause }.any { cause ->
                    cause is NoSuchElementException || cause is IllegalArgumentException
                }
                if (domainCause) ErrorKind.DOMAIN else ErrorKind.UNEXPECTED
            }
        }
    }
}
