package me.vripper.gui.services

import io.grpc.Metadata
import io.grpc.MethodDescriptor
import io.grpc.Server
import io.grpc.ServerBuilder
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.ServerInterceptors
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder
import kotlinx.coroutines.runBlocking
import me.vripper.endpoint.EndpointAuth
import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointGrpc
import me.vripper.proto.EndpointServiceGrpcKt
import me.vripper.model.RemoteTransport
import me.vripper.proto.EndpointServiceOuterClass
import me.vripper.services.EndpointGuardedService
import me.vripper.tls.CertificateInspector
import me.vripper.tls.CertificateParseResult
import me.vripper.gui.tls.TrustSource
import me.vripper.gui.tls.TrustedAuthoritiesStore
import me.vripper.utilities.AesUtils
import me.vripper.utilities.ProtocolVersion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path

class GrpcEndpointServiceTest {

    @Test
    fun `connect fails during connection when server is unreachable`() = runBlocking {
        val unusedPort = ServerSocket(0).use { it.localPort }
        val subject = GrpcEndpointService(connectTimeoutMillis = 2_000)

        val error = assertThrows(EndpointException::class.java) {
            runBlocking {
                subject.connect("127.0.0.1", unusedPort, "passphrase", RemoteTransport.PLAIN)
            }
        }

        assertTrue(error.failure is EndpointFailure.Unavailable)
        assertEquals("SHUTDOWN", subject.connectionState())
    }

    @Test
    fun `connect waits for the server channel and authenticates during connection`() = runBlocking {
        val server = startServer("passphrase")
        try {
            val subject = GrpcEndpointService(connectTimeoutMillis = 2_000)
            subject.connect("127.0.0.1", server.port, "passphrase", RemoteTransport.PLAIN)
            assertEquals("READY", subject.connectionState())
            subject.disconnect()
            assertEquals("SHUTDOWN", subject.connectionState())
        } finally {
            server.shutdownNow()
        }
    }

    @Test
    fun `getVersion maps app version and protocol revision`() = runBlocking {
        val server = startServer("passphrase")
        try {
            val subject = GrpcEndpointService(connectTimeoutMillis = 2_000)
            subject.connect("127.0.0.1", server.port, "passphrase", RemoteTransport.PLAIN)

            val version = subject.getVersion()

            assertEquals("7.7.0", version.version)
            assertEquals(ProtocolVersion.CURRENT, version.protocolVersion)
            subject.disconnect()
        } finally {
            server.shutdownNow()
        }
    }

    @Test
    fun `wrong passcode fails during connection with permission denied`() = runBlocking {
        val server = startServer("correct")
        try {
            val subject = EndpointGuardedService(GrpcEndpointService(connectTimeoutMillis = 2_000))

            val error = assertThrows(EndpointException::class.java) {
                runBlocking {
                    subject.connect("127.0.0.1", server.port, "wrong", RemoteTransport.PLAIN)
                }
            }

            assertTrue(error.failure is EndpointFailure.PermissionDenied)
            assertEquals("Invalid passcode", error.message)
            assertEquals("SHUTDOWN", subject.connectionState())
        } finally {
            server.shutdownNow()
        }
    }

    @Test
    fun `TLS connect succeeds with an imported CA and records the verified chain`() = runBlocking {
        val store = tempStore(importCa = true)
        val server = startTlsServer("passphrase", "server-good")
        try {
            val subject = GrpcEndpointService(
                connectTimeoutMillis = 3_000,
                trustStoreProvider = { store },
            )
            subject.connect("127.0.0.1", server.port, "passphrase", RemoteTransport.TLS)
            assertEquals("READY", subject.connectionState())
            val record = me.vripper.gui.tls.TlsSessionRegistry.current
            assertNotNull(record)
            assertEquals(TrustSource.IMPORTED, record!!.trustSource)
            assertEquals("127.0.0.1", record.host)
            assertTrue(record.leaf.subject.contains("vripper-test.local"))
            subject.disconnect()
            assertEquals("SHUTDOWN", subject.connectionState())
        } finally {
            server.shutdownNow()
        }
    }

    @Test
    fun `TLS connect fails with UNTRUSTED when the issuing CA is not imported`() = runBlocking {
        val store = tempStore(importCa = false)
        val server = startTlsServer("passphrase", "server-good")
        try {
            val subject = GrpcEndpointService(
                connectTimeoutMillis = 3_000,
                trustStoreProvider = { store },
            )
            val error = assertThrows(EndpointException::class.java) {
                runBlocking {
                    subject.connect("127.0.0.1", server.port, "passphrase", RemoteTransport.TLS)
                }
            }
            val failure = error.failure
            assertTrue(failure is EndpointFailure.Tls, "Expected TLS failure but got $failure")
            assertEquals(me.vripper.endpoint.TlsFailureReason.UNTRUSTED, (failure as EndpointFailure.Tls).reason)
            assertNotNull(me.vripper.gui.tls.TlsSessionRegistry.lastFailure)
        } finally {
            server.shutdownNow()
        }
    }

    @Test
    fun `TLS connect fails with HOSTNAME_MISMATCH when the certificate does not cover the host`() = runBlocking {
        val store = tempStore(importCa = true)
        val server = startTlsServer("passphrase", "server-wronghost")
        try {
            val subject = GrpcEndpointService(
                connectTimeoutMillis = 3_000,
                trustStoreProvider = { store },
            )
            val error = assertThrows(EndpointException::class.java) {
                runBlocking {
                    subject.connect("127.0.0.1", server.port, "passphrase", RemoteTransport.TLS)
                }
            }
            val failure = error.failure
            assertTrue(failure is EndpointFailure.Tls, "Expected TLS failure but got $failure")
            assertEquals(
                me.vripper.endpoint.TlsFailureReason.HOSTNAME_MISMATCH,
                (failure as EndpointFailure.Tls).reason,
            )
        } finally {
            server.shutdownNow()
        }
    }

    @Test
    fun `TLS connect against a plaintext server reports NOT_TLS_SERVER`() = runBlocking {
        val store = tempStore(importCa = true)
        val server = startServer("passphrase")
        try {
            val subject = GrpcEndpointService(
                connectTimeoutMillis = 3_000,
                trustStoreProvider = { store },
            )
            val error = assertThrows(EndpointException::class.java) {
                runBlocking {
                    subject.connect("127.0.0.1", server.port, "passphrase", RemoteTransport.TLS)
                }
            }
            val failure = error.failure
            assertTrue(failure is EndpointFailure.Tls, "Expected TLS failure but got $failure")
            assertEquals(
                me.vripper.endpoint.TlsFailureReason.NOT_TLS_SERVER,
                (failure as EndpointFailure.Tls).reason,
            )
        } finally {
            server.shutdownNow()
        }
    }

    private fun resourcePath(name: String): Path =
        Path.of(checkNotNull(javaClass.getResource("/tls/$name")!!).toURI())

    private fun tempStore(importCa: Boolean): TrustedAuthoritiesStore {
        val directory = Files.createTempDirectory("vripper-trust-test")
        val store = TrustedAuthoritiesStore(directory)
        if (importCa) {
            val caBytes = Files.readAllBytes(resourcePath("ca.pem"))
            val parsed = CertificateInspector.parse(caBytes)
            assertTrue(parsed is CertificateParseResult.Success)
            store.add((parsed as CertificateParseResult.Success).parsed.certificate)
        }
        return store
    }

    private fun startTlsServer(passphrase: String, certificateName: String): Server {
        val certificate = resourcePath("$certificateName.pem").toFile()
        val privateKey = resourcePath("$certificateName.key").toFile()
        return NettyServerBuilder.forPort(0)
            .sslContext(GrpcSslContexts.forServer(certificate, privateKey).build())
            .addService(service(passphrase))
            .build()
            .start()
    }

    private fun startServer(passphrase: String): Server =
        ServerBuilder.forPort(0)
            .addService(service(passphrase))
            .build()
            .start()

    private fun service(passphrase: String) =
        ServerInterceptors.intercept(
            ServerInterceptors.useMarshalledMessages(
                TestVersionService().bindService(),
                TestRequestDecryptor(passphrase),
                TestResponseEncryptor(passphrase),
            ),
            TestAuthInterceptor(passphrase),
        )

    private class TestRequestDecryptor(private val passPhrase: String) : MethodDescriptor.Marshaller<InputStream> {
        override fun stream(encryptedStream: InputStream): InputStream =
            ByteArrayInputStream(AesUtils.aesDecrypt(encryptedStream.readBytes(), passPhrase))

        override fun parse(stream: InputStream?): InputStream? = stream
    }

    private class TestResponseEncryptor(private val passPhrase: String) : MethodDescriptor.Marshaller<InputStream> {
        override fun stream(serializedProto: InputStream): InputStream =
            ByteArrayInputStream(AesUtils.aesEncrypt(serializedProto.readBytes(), passPhrase))

        override fun parse(stream: InputStream?): InputStream? = stream
    }

    private class TestVersionService : EndpointServiceGrpcKt.EndpointServiceCoroutineImplBase() {
        override suspend fun getVersion(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.Version =
            EndpointServiceOuterClass.Version.newBuilder()
                .setVersion("7.7.0")
                .setProtocolVersion(ProtocolVersion.CURRENT)
                .build()
    }

    private class TestAuthInterceptor(private val passPhrase: String) : ServerInterceptor {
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
}
