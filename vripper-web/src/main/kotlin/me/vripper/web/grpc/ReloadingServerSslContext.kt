package me.vripper.web.grpc

import io.grpc.netty.shaded.io.netty.buffer.ByteBufAllocator
import io.grpc.netty.shaded.io.netty.handler.ssl.ApplicationProtocolNegotiator
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSessionContext

/**
 * Server [SslContext] whose delegate can be replaced while the gRPC server is
 * running. New connections pick up the updated certificate/key pair without
 * restarting VRipper; existing connections keep their negotiated session.
 */
class ReloadingServerSslContext(initial: SslContext) : SslContext() {

    private val delegate = AtomicReference(initial)

    fun update(context: SslContext) {
        delegate.set(context)
    }

    override fun isClient(): Boolean = false

    override fun cipherSuites(): List<String> = delegate.get().cipherSuites()

    override fun applicationProtocolNegotiator(): ApplicationProtocolNegotiator =
        delegate.get().applicationProtocolNegotiator()

    override fun newEngine(alloc: ByteBufAllocator): SSLEngine =
        delegate.get().newEngine(alloc)

    override fun newEngine(alloc: ByteBufAllocator, peerHost: String, peerPort: Int): SSLEngine =
        delegate.get().newEngine(alloc, peerHost, peerPort)

    override fun sessionContext(): SSLSessionContext = delegate.get().sessionContext()

    override fun sessionCacheSize(): Long = delegate.get().sessionCacheSize()

    override fun sessionTimeout(): Long = delegate.get().sessionTimeout()
}
