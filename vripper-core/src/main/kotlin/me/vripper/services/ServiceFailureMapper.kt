package me.vripper.services

import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointFailures
import me.vripper.exception.NotFoundException
import me.vripper.exception.PostParseException
import me.vripper.exception.RenameException
import me.vripper.exception.ValidationException

/**
 * Endpoint-layer translation from service-layer exceptions to the canonical endpoint model.
 *
 * Service classes keep their own domain exceptions; this mapper is the only place that knows
 * how those exceptions map to wire/consumer-facing [EndpointFailure] values. Unrecognised
 * failures are unexpected and become sanitized internal failures with a correlation id.
 */
internal object ServiceFailureMapper {

    fun map(throwable: Throwable): EndpointFailure {
        var current: Throwable? = throwable
        while (current != null) {
            when (current) {
                is EndpointException -> return current.failure
                is ValidationException -> return EndpointFailure.Validation(
                    current.message?.takeIf { it.isNotBlank() } ?: "Invalid input"
                )
                is NotFoundException -> return EndpointFailure.NotFound(
                    current.message ?: "${current.resource} was not found",
                    resource = current.resource,
                    id = current.id,
                )
                is PostParseException -> return EndpointFailure.Precondition(
                    current.message?.takeIf { it.isNotBlank() } ?: "Failed to parse post"
                )
                is RenameException -> return EndpointFailure.Precondition(
                    current.message?.takeIf { it.isNotBlank() } ?: "Failed to rename post"
                )
                else -> Unit
            }
            current = current.cause
        }
        return EndpointFailure.Internal(
            message = "Internal server error",
            correlationId = EndpointFailures.newCorrelationId(),
        )
    }
}
