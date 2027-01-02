package me.vripper.web.grpc

import io.grpc.Metadata
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import me.vripper.endpoint.EndpointAuth
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointGrpc

/**
 * Rejects unauthenticated gRPC calls before the request body is decrypted or dispatched.
 */
class ServerAuthInterceptor(private val passPhrase: String) : ServerInterceptor {

    override fun <ReqT : Any?, RespT : Any?> interceptCall(
        call: ServerCall<ReqT, RespT>,
        headers: Metadata,
        next: ServerCallHandler<ReqT, RespT>,
    ): ServerCall.Listener<ReqT> {
        val provided = headers.get(EndpointAuth.METADATA_KEY)
        if (!EndpointAuth.verify(passPhrase, call.methodDescriptor.fullMethodName, provided)) {
            val failure = EndpointFailure.PermissionDenied("Invalid passcode")
            call.close(EndpointGrpc.toStatus(failure), EndpointGrpc.toMetadata(failure))
            return object : ServerCall.Listener<ReqT>() {}
        }
        return next.startCall(call, headers)
    }
}
