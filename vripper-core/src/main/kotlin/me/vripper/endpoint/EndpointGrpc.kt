package me.vripper.endpoint

import io.grpc.Metadata
import io.grpc.Status
import io.grpc.StatusException
import io.grpc.StatusRuntimeException

/**
 * Maps the canonical [EndpointFailure] model to gRPC statuses plus structured trailer
 * metadata, and back again on the client side.
 */
object EndpointGrpc {
    private const val KEY_PREFIX = "vripper-error-"
    val ERROR_CODE_KEY: Metadata.Key<String> = Metadata.Key.of("${KEY_PREFIX}code", Metadata.ASCII_STRING_MARSHALLER)
    val ERROR_FIELD_KEY: Metadata.Key<String> = Metadata.Key.of("${KEY_PREFIX}field", Metadata.ASCII_STRING_MARSHALLER)
    val ERROR_RESOURCE_KEY: Metadata.Key<String> = Metadata.Key.of("${KEY_PREFIX}resource", Metadata.ASCII_STRING_MARSHALLER)
    val ERROR_ID_KEY: Metadata.Key<String> = Metadata.Key.of("${KEY_PREFIX}id", Metadata.ASCII_STRING_MARSHALLER)
    val ERROR_RETRYABLE_KEY: Metadata.Key<String> = Metadata.Key.of("${KEY_PREFIX}retryable", Metadata.ASCII_STRING_MARSHALLER)
    val ERROR_CORRELATION_KEY: Metadata.Key<String> = Metadata.Key.of("${KEY_PREFIX}correlation-id", Metadata.ASCII_STRING_MARSHALLER)

    fun toStatus(failure: EndpointFailure): Status = when (failure) {
        is EndpointFailure.Validation -> Status.INVALID_ARGUMENT
        is EndpointFailure.NotFound -> Status.NOT_FOUND
        is EndpointFailure.Conflict -> Status.ALREADY_EXISTS
        is EndpointFailure.Precondition -> Status.FAILED_PRECONDITION
        is EndpointFailure.PermissionDenied -> Status.PERMISSION_DENIED
        is EndpointFailure.Unsupported -> Status.UNIMPLEMENTED
        is EndpointFailure.Unavailable -> Status.UNAVAILABLE
        is EndpointFailure.Internal -> Status.INTERNAL
        is EndpointFailure.Tls -> Status.UNAVAILABLE
    }.withDescription(failure.message)

    fun toMetadata(failure: EndpointFailure): Metadata = Metadata().apply {
        put(ERROR_CODE_KEY, failure.code)
        if (failure.retryable) put(ERROR_RETRYABLE_KEY, "true")
        when (failure) {
            is EndpointFailure.Validation -> failure.field?.let { put(ERROR_FIELD_KEY, it) }
            is EndpointFailure.NotFound -> {
                failure.resource?.let { put(ERROR_RESOURCE_KEY, it) }
                failure.id?.let { put(ERROR_ID_KEY, it) }
            }
            is EndpointFailure.Internal -> failure.correlationId?.let { put(ERROR_CORRELATION_KEY, it) }
            else -> Unit
        }
    }

    fun fromThrowable(throwable: Throwable): EndpointFailure {
        var current: Throwable? = throwable
        while (current != null) {
            when (current) {
                is EndpointException -> return current.failure
                is StatusException -> return fromStatus(current.status, current.trailers)
                is StatusRuntimeException -> return fromStatus(current.status, current.trailers)
            }
            current = current.cause
        }
        return EndpointFailures.from(throwable)
    }

    fun fromStatus(status: Status, trailers: Metadata? = null): EndpointFailure {
        val message = status.description?.takeIf { it.isNotBlank() }
            ?: defaultMessage(status.code)
        val explicitCode = trailers?.get(ERROR_CODE_KEY)
        if (explicitCode != null) {
            return when (explicitCode) {
                EndpointFailure.Validation.CODE -> EndpointFailure.Validation(
                    message = message,
                    field = trailers.get(ERROR_FIELD_KEY),
                )

                EndpointFailure.NotFound.CODE -> EndpointFailure.NotFound(
                    message = message,
                    resource = trailers.get(ERROR_RESOURCE_KEY),
                    id = trailers.get(ERROR_ID_KEY),
                )

                EndpointFailure.Conflict.CODE -> EndpointFailure.Conflict(message)
                EndpointFailure.Precondition.CODE -> EndpointFailure.Precondition(message)
                EndpointFailure.PermissionDenied.CODE -> EndpointFailure.PermissionDenied(message)
                EndpointFailure.Unsupported.CODE -> EndpointFailure.Unsupported(message)
                EndpointFailure.Unavailable.CODE -> EndpointFailure.Unavailable(
                    message = message,
                    retryable = trailers.get(ERROR_RETRYABLE_KEY)?.toBooleanStrictOrNull() ?: true,
                )

                EndpointFailure.Internal.CODE -> EndpointFailure.Internal(
                    message = message,
                    correlationId = trailers.get(ERROR_CORRELATION_KEY),
                )

                else -> TlsFailureReason.fromCode(explicitCode)?.let { reason ->
                    EndpointFailure.Tls(message, reason)
                } ?: inferFromStatus(status, message, trailers)
            }
        }
        return inferFromStatus(status, message, trailers)
    }

    private fun inferFromStatus(status: Status, message: String, trailers: Metadata?): EndpointFailure =
        when (status.code) {
            Status.Code.INVALID_ARGUMENT,
            Status.Code.OUT_OF_RANGE -> EndpointFailure.Validation(message)

            Status.Code.NOT_FOUND -> EndpointFailure.NotFound(message)
            Status.Code.ALREADY_EXISTS,
            Status.Code.ABORTED -> EndpointFailure.Conflict(message)

            Status.Code.FAILED_PRECONDITION -> EndpointFailure.Precondition(message)
            Status.Code.PERMISSION_DENIED,
            Status.Code.UNAUTHENTICATED -> EndpointFailure.PermissionDenied(message)

            Status.Code.UNIMPLEMENTED -> EndpointFailure.Unsupported(message)
            Status.Code.UNAVAILABLE,
            Status.Code.DEADLINE_EXCEEDED,
            Status.Code.CANCELLED,
            Status.Code.RESOURCE_EXHAUSTED -> EndpointFailure.Unavailable(message, retryable = true)

            else -> EndpointFailure.Internal(
                message = message,
                correlationId = trailers?.get(ERROR_CORRELATION_KEY),
            )
        }

    private fun defaultMessage(code: Status.Code): String = when (code) {
        Status.Code.UNAVAILABLE -> "Endpoint is unavailable"
        Status.Code.DEADLINE_EXCEEDED -> "Request timed out"
        Status.Code.NOT_FOUND -> "Resource not found"
        Status.Code.INVALID_ARGUMENT -> "Invalid request"
        Status.Code.UNIMPLEMENTED -> "Operation not supported"
        else -> "Unexpected endpoint error"
    }
}
