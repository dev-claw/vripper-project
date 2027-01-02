package me.vripper.api

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EndpointAuthInterceptorTest {

    @Test
    fun `token matches the server EndpointAuth vector`() {
        assertEquals(
            "eOnI5S724zBvsu3st65p1BvnAoZ/CGycfMJtgw9GRpA=",
            EndpointAuthInterceptor.token("secret", "EndpointService/getVersion"),
        )
    }

    @Test
    fun `adds vripper-auth header bound to the rpc path`() {
        val receivedPath = AtomicReference<String>()
        val receivedHeader = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            receivedPath.set(exchange.requestURI.path)
            receivedHeader.set(exchange.requestHeaders.getFirst(EndpointAuthInterceptor.AUTH_HEADER))
            exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "application/grpc")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { }
        }
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(EndpointAuthInterceptor("secret"))
                .build()
            val request = Request.Builder()
                .url("http://127.0.0.1:${server.address.port}/EndpointService/getVersion")
                .post(ByteArray(0).toRequestBody("application/grpc".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
            }
            assertEquals("/EndpointService/getVersion", receivedPath.get())
            assertEquals(
                EndpointAuthInterceptor.token("secret", "EndpointService/getVersion"),
                receivedHeader.get(),
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `leaves non grpc requests untouched`() {
        val receivedHeader = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            receivedHeader.set(exchange.requestHeaders.getFirst(EndpointAuthInterceptor.AUTH_HEADER))
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { }
        }
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(EndpointAuthInterceptor("secret"))
                .build()
            val request = Request.Builder()
                .url("http://127.0.0.1:${server.address.port}/health")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
            }
            assertNull(receivedHeader.get())
        } finally {
            server.stop(0)
        }
    }
}
