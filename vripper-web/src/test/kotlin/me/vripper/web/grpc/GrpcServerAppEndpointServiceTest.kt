package me.vripper.web.grpc

import kotlinx.coroutines.runBlocking
import me.vripper.model.VersionInfo
import me.vripper.proto.EndpointServiceOuterClass
import me.vripper.services.IAppEndpointService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.lang.reflect.Proxy

class GrpcServerAppEndpointServiceTest {

    @Test
    fun `getVersion publishes app version and protocol revision`() = runBlocking {
        val delegate = Proxy.newProxyInstance(
            IAppEndpointService::class.java.classLoader,
            arrayOf(IAppEndpointService::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getVersion" -> VersionInfo(version = "7.8.0", protocolVersion = 7)
                else -> throw UnsupportedOperationException("Unexpected call: ${method.name}")
            }
        } as IAppEndpointService
        startKoin {
            modules(
                module {
                    single(qualifier = named("localAppEndpointService")) { delegate }
                }
            )
        }
        try {
            val response = GrpcServerAppEndpointService().getVersion(
                EndpointServiceOuterClass.EmptyRequest.getDefaultInstance()
            )

            assertEquals("7.8.0", response.version)
            assertEquals(7, response.protocolVersion)
        } finally {
            stopKoin()
        }
    }
}
