package me.vripper.endpoint

import io.grpc.Status
import io.grpc.StatusException
import me.vripper.exception.ValidationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.SocketTimeoutException

class EndpointFailureMappingTest {

    @Test
    fun `explicit endpoint failures are preserved`() {
        val explicit = EndpointFailure.Precondition("Task failed")
        assertEquals(explicit, EndpointFailures.from(EndpointException(explicit)))
    }

    @Test
    fun `legacy domain exceptions are not inferred and become unexpected failures`() {
        val legacyExceptions = listOf(
            ValidationException("Invalid download path"),
            NoSuchElementException("Post with id = 3 does not exist"),
            IllegalArgumentException("bad input"),
            IllegalStateException("secret detail"),
        )
        legacyExceptions.forEach { legacy ->
            val failure = EndpointFailures.from(legacy)
            assertTrue(failure is EndpointFailure.Internal, "Expected Internal for ${legacy::class.simpleName}")
            failure as EndpointFailure.Internal
            assertEquals("Internal server error", failure.message)
            assertNotNull(failure.correlationId)
        }
    }

    @Test
    fun `technical transport failures remain unavailable`() {
        val failure = EndpointFailures.from(SocketTimeoutException("offline"))
        assertEquals(EndpointFailure.Unavailable("offline"), failure)
    }

    @Test
    fun `result helpers preserve success and failure values`() {
        val success = EndpointResult.Success(7)
        assertEquals(7, success.getOrNull())
        assertEquals(null, success.failureOrNull())
        assertEquals(EndpointResult.Success(8), success.map { it + 1 })

        val failure: EndpointResult<Int> = EndpointResult.Failure(EndpointFailure.Conflict("Exists"))
        assertEquals(null, failure.getOrNull())
        assertEquals(EndpointFailure.Conflict("Exists"), failure.failureOrNull())
        assertTrue(failure.map { it + 1 } is EndpointResult.Failure)
    }

    @Test
    fun `TLS failures round-trip with their specific reason code`() {
        val failure = EndpointFailure.Tls(
            "Server certificate not valid after Mar 1, 2026",
            TlsFailureReason.EXPIRED,
        )
        val exception = StatusException(
            EndpointGrpc.toStatus(failure),
            EndpointGrpc.toMetadata(failure),
        )
        assertEquals(Status.Code.UNAVAILABLE, EndpointGrpc.toStatus(failure).code)
        assertEquals(failure, EndpointGrpc.fromThrowable(exception))
        assertEquals("TLS_CERTIFICATE_EXPIRED", failure.code)
        assertEquals(TlsFailureReason.HOSTNAME_MISMATCH, TlsFailureReason.fromCode("TLS_HOSTNAME_MISMATCH"))
    }

    @Test
    fun `status trailer details are preserved for transport exceptions`() {
        val failure = EndpointFailure.Validation("Path is missing", field = "downloadPath")
        val transport = StatusException(
            EndpointGrpc.toStatus(failure),
            EndpointGrpc.toMetadata(failure),
        )
        assertEquals(failure, EndpointGrpc.fromThrowable(transport))
        assertEquals(
            EndpointFailure.Unavailable("Offline"),
            EndpointGrpc.fromThrowable(Status.UNAVAILABLE.withDescription("Offline").asRuntimeException()),
        )
    }
}
