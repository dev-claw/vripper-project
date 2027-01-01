package me.vripper.web.grpc

import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import io.grpc.Metadata
import io.grpc.MethodDescriptor
import io.grpc.Server
import io.grpc.ServerBuilder
import io.grpc.ServerInterceptors
import io.grpc.Status
import io.grpc.StatusException
import kotlinx.coroutines.runBlocking
import me.vripper.endpoint.EndpointAuth
import me.vripper.endpoint.EndpointGrpc
import me.vripper.proto.EndpointServiceGrpc
import me.vripper.proto.EndpointServiceGrpcKt
import me.vripper.proto.EndpointServiceOuterClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger

class ServerAuthInterceptorTest {

    @Test
    fun `missing or invalid auth proof is rejected before the handler runs`() = runBlocking {
        val calls = AtomicInteger()
        val server = startServer(calls)
        try {
            val channel = channel(server.port)
            try {
                val stub = EndpointServiceGrpcKt.EndpointServiceCoroutineStub(channel)
                val request = EndpointServiceOuterClass.EmptyRequest.getDefaultInstance()
                val method = EndpointServiceGrpc.getGetVersionMethod().fullMethodName

                assertRejected {
                    runBlocking { stub.getVersion(request) }
                }
                assertRejected {
                    runBlocking {
                        stub.getVersion(
                            request,
                            headers(EndpointAuth.token("wrong", method)),
                        )
                    }
                }
                assertEquals(0, calls.get())

                val response = stub.getVersion(request, headers(EndpointAuth.token("secret", method)))
                assertEquals("7.7.0", response.version)
                assertEquals(1, calls.get())
            } finally {
                channel.shutdownNow()
            }
        } finally {
            server.shutdownNow()
        }
    }

    @Test
    fun `production interceptor chain rejects wrong passphrase before request decryption`() = runBlocking {
        val calls = AtomicInteger()
        val decryptAttempts = AtomicInteger()
        val server = startProductionServer(calls, decryptAttempts)
        try {
            val channel = channel(server.port)
            try {
                val stub = EndpointServiceGrpcKt.EndpointServiceCoroutineStub(channel)
                val request = EndpointServiceOuterClass.EmptyRequest.getDefaultInstance()
                val method = EndpointServiceGrpc.getGetVersionMethod().fullMethodName

                assertRejected {
                    runBlocking {
                        stub.getVersion(request, headers(EndpointAuth.token("wrong", method)))
                    }
                }
                assertEquals(0, calls.get())
                assertEquals(0, decryptAttempts.get())
            } finally {
                channel.shutdownNow()
            }
        } finally {
            server.shutdownNow()
        }
    }

    private fun startProductionServer(calls: AtomicInteger, decryptAttempts: AtomicInteger): Server =
        ServerBuilder.forPort(0)
            .addService(
                ServerInterceptors.intercept(
                    ServerInterceptors.useMarshalledMessages(
                        TestVersionService(calls).bindService(),
                        countingRequestMarshaller(decryptAttempts),
                        ServerResponseEncryptor("secret"),
                    ),
                    GrpcServerExceptionInterceptor(),
                    ServerAuthInterceptor("secret"),
                )
            )
            .build()
            .start()

    private fun countingRequestMarshaller(decryptAttempts: AtomicInteger): MethodDescriptor.Marshaller<InputStream> =
        object : MethodDescriptor.Marshaller<InputStream> {
            override fun stream(value: InputStream): InputStream {
                decryptAttempts.incrementAndGet()
                throw AssertionError("Request decryption ran before authentication")
            }

            override fun parse(stream: InputStream?): InputStream? = stream
        }

    private fun assertRejected(block: () -> Unit) {
        val error = assertThrows(StatusException::class.java) { block() }
        assertEquals(Status.Code.PERMISSION_DENIED, error.status.code)
        assertEquals("Invalid passcode", error.status.description)
        assertEquals(
            "PERMISSION_DENIED",
            error.trailers?.get(EndpointGrpc.ERROR_CODE_KEY),
        )
    }

    private fun headers(token: String): Metadata = Metadata().apply {
        put(EndpointAuth.METADATA_KEY, token)
    }

    private fun channel(port: Int): ManagedChannel =
        ManagedChannelBuilder.forAddress("127.0.0.1", port)
            .usePlaintext()
            .build()

    private fun startServer(calls: AtomicInteger): Server =
        ServerBuilder.forPort(0)
            .addService(
                ServerInterceptors.intercept(
                    TestVersionService(calls).bindService(),
                    ServerAuthInterceptor("secret"),
                )
            )
            .build()
            .start()

    private class TestVersionService(private val calls: AtomicInteger) :
        EndpointServiceGrpcKt.EndpointServiceCoroutineImplBase() {
        override suspend fun getVersion(request: EndpointServiceOuterClass.EmptyRequest): EndpointServiceOuterClass.Version {
            calls.incrementAndGet()
            return EndpointServiceOuterClass.Version.newBuilder().setVersion("7.7.0").build()
        }
    }
}
