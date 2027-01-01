package me.vripper.services

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

class EndpointGuardedServiceTest {

    @Test
    fun `unexpected failures from any endpoint method become sanitized internal failures`() = runBlocking {
        val delegate = Proxy.newProxyInstance(
            IAppEndpointService::class.java.classLoader,
            arrayOf(IAppEndpointService::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getVersion" -> throw IllegalStateException("secret detail")
                "onUpdateSettings" -> throw IllegalStateException("stream setup detail")
                "onNewLog" -> flow<Any> { throw IllegalStateException("stream collection detail") }
                else -> throw UnsupportedOperationException("Unexpected call: ${method.name}")
            }
        } as IAppEndpointService
        val guarded = EndpointGuardedService(delegate)

        val callError = assertThrows(EndpointException::class.java) {
            runBlocking { guarded.getVersion() }
        }
        val callFailure = callError.failure
        assertTrue(callFailure is EndpointFailure.Internal)
        callFailure as EndpointFailure.Internal
        assertEquals("Internal server error", callFailure.message)
        assertNotNull(callFailure.correlationId)

        val setupError = assertThrows(EndpointException::class.java) {
            runBlocking { guarded.onUpdateSettings().collect { } }
        }
        assertTrue(setupError.failure is EndpointFailure.Internal)

        val collectionError = assertThrows(EndpointException::class.java) {
            runBlocking { guarded.onNewLog().collect { } }
        }
        assertTrue(collectionError.failure is EndpointFailure.Internal)
    }

    @Test
    fun `expected endpoint failures are preserved unchanged`() = runBlocking {
        val expected = EndpointFailure.Validation("Invalid settings", field = "downloadPath")
        val delegate = Proxy.newProxyInstance(
            IAppEndpointService::class.java.classLoader,
            arrayOf(IAppEndpointService::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getSettings" -> throw EndpointException(expected)
                else -> throw UnsupportedOperationException("Unexpected call: ${method.name}")
            }
        } as IAppEndpointService
        val guarded = EndpointGuardedService(delegate)

        val error = assertThrows(EndpointException::class.java) {
            runBlocking { guarded.getSettings() }
        }
        assertEquals(expected, error.failure)
    }
}
