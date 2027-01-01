package me.vripper.gui.services

import io.grpc.CallOptions
import io.grpc.Channel
import io.grpc.ClientCall
import io.grpc.ClientInterceptor
import io.grpc.ForwardingClientCall.SimpleForwardingClientCall
import io.grpc.Metadata
import io.grpc.MethodDescriptor
import me.vripper.endpoint.EndpointAuth

/**
 * Adds the per-method shared-secret authentication proof to every outgoing RPC.
 */
class ClientAuthInterceptor(private val passPhrase: String) : ClientInterceptor {

    override fun <ReqT : Any?, RespT : Any?> interceptCall(
        method: MethodDescriptor<ReqT, RespT>,
        callOptions: CallOptions,
        next: Channel,
    ): ClientCall<ReqT, RespT> {
        val delegate = next.newCall(method, callOptions)
        return object : SimpleForwardingClientCall<ReqT, RespT>(delegate) {
            override fun start(responseListener: Listener<RespT>, headers: Metadata) {
                headers.put(EndpointAuth.METADATA_KEY, EndpointAuth.token(passPhrase, method.fullMethodName))
                super.start(responseListener, headers)
            }
        }
    }
}
