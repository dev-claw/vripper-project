package me.vripper.web.grpc

import io.grpc.*
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointFailures
import me.vripper.endpoint.EndpointGrpc
import me.vripper.utilities.LoggerDelegate

/**
 * Maps failures escaping endpoint handlers into the canonical gRPC status plus
 * structured `vripper-error-*` trailers. Unexpected exceptions become a sanitised
 * INTERNAL failure with a correlation id logged server-side.
 */
class GrpcServerExceptionInterceptor : ServerInterceptor {

    private val log by LoggerDelegate()

    override fun <ReqT : Any?, RespT : Any?> interceptCall(
        call: ServerCall<ReqT, RespT>,
        headers: Metadata,
        next: ServerCallHandler<ReqT, RespT>,
    ): ServerCall.Listener<ReqT> {
        val forwardingCall = object : ForwardingServerCall.SimpleForwardingServerCall<ReqT, RespT>(call) {
            override fun close(status: Status, trailers: Metadata) {
                if (status.code != Status.Code.UNKNOWN) {
                    super.close(status, trailers)
                    return
                }
                val cause = status.cause
                if (cause == null) {
                    super.close(status, trailers)
                    return
                }
                val failure = EndpointFailures.from(cause)
                val safeFailure = if (failure is EndpointFailure.Internal) {
                    val correlationId = failure.correlationId ?: EndpointFailures.newCorrelationId()
                    log.error("Unhandled endpoint failure [{}]", correlationId, cause)
                    EndpointFailure.Internal("Internal server error", correlationId)
                } else {
                    failure
                }
                val mapped = EndpointGrpc.toStatus(safeFailure).withCause(cause)
                trailers.merge(EndpointGrpc.toMetadata(safeFailure))
                super.close(mapped, trailers)
            }
        }
        return next.startCall(forwardingCall, headers)
    }
}

internal fun mapServerStatus(status: Status): Status {
    if (status.code != Status.Code.UNKNOWN) return status
    val cause = status.cause ?: return status
    return EndpointGrpc.toStatus(EndpointFailures.from(cause)).withCause(cause)
}
