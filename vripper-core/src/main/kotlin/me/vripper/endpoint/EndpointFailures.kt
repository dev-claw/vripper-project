package me.vripper.endpoint

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.UUID

/**
 * Canonicalises endpoint exceptions and technical transport failures into [EndpointFailure].
 *
 * Domain exceptions are intentionally not inferred: implementations must throw
 * [EndpointException] explicitly. Anything else is an unexpected internal failure.
 */
object EndpointFailures {

    fun from(throwable: Throwable): EndpointFailure {
        var current: Throwable? = throwable
        while (current != null) {
            when (current) {
                is EndpointException -> return current.failure
                is SocketTimeoutException, is ConnectException -> return EndpointFailure.Unavailable(
                    current.message?.takeIf { it.isNotBlank() } ?: "Endpoint is unavailable",
                )

                is IOException -> return EndpointFailure.Unavailable(
                    current.message?.takeIf { it.isNotBlank() } ?: "I/O failure",
                )
            }
            current = current.cause
        }
        return EndpointFailure.Internal(
            message = "Internal server error",
            correlationId = newCorrelationId(),
        )
    }

    fun newCorrelationId(): String = UUID.randomUUID().toString()
}
