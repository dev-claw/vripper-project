package me.vripper.web.grpc

import io.grpc.ForwardingServerCall
import io.grpc.Metadata
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.Status

/**
 * Maps domain exceptions escaping coroutine handlers into meaningful gRPC statuses.
 * gRPC reports uncaught exceptions as UNKNOWN; this keeps callers from treating
 * expected outcomes such as a missing post as a transport/server failure.
 */
class GrpcServerExceptionInterceptor : ServerInterceptor {

    override fun <ReqT : Any?, RespT : Any?> interceptCall(
        call: ServerCall<ReqT, RespT>,
        headers: Metadata,
        next: ServerCallHandler<ReqT, RespT>,
    ): ServerCall.Listener<ReqT> {
        val forwardingCall = object : ForwardingServerCall.SimpleForwardingServerCall<ReqT, RespT>(call) {
            override fun close(status: Status, trailers: Metadata) {
                super.close(mapServerStatus(status), trailers)
            }
        }
        return next.startCall(forwardingCall, headers)
    }
}

internal fun mapServerStatus(status: Status): Status {
    if (status.code != Status.Code.UNKNOWN) return status
    val cause = generateSequence(status.cause) { it.cause }.firstOrNull { cause ->
        cause is NoSuchElementException || cause is IllegalArgumentException
    } ?: return status
    val mapped = when (cause) {
        is NoSuchElementException -> Status.NOT_FOUND
        is IllegalArgumentException -> Status.INVALID_ARGUMENT
        else -> return status
    }
    val description = cause.message?.takeIf { it.isNotBlank() } ?: status.description
    return mapped.withDescription(description).withCause(cause)
}
