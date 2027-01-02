package me.vripper.web.grpc

import io.grpc.Status
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointGrpc
import me.vripper.exception.ValidationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class FindPostErrorMappingTest {

    @Test
    fun `explicit not found failures are mapped to grpc not found`() {
        val cause = EndpointException(
            EndpointFailure.NotFound("Post with id = 3 does not exist", resource = "post", id = "3")
        )
        val status = Status.UNKNOWN.withCause(cause)

        val mapped = mapServerStatus(status)

        assertEquals(Status.Code.NOT_FOUND, mapped.code)
        assertEquals("Post with id = 3 does not exist", mapped.description)
        assertSame(cause, mapped.cause)
    }

    @Test
    fun `explicit validation failures are mapped to invalid argument`() {
        val validation = EndpointException(
            EndpointFailure.Validation("Invalid download path", field = "downloadPath")
        )
        val mapped = mapServerStatus(Status.UNKNOWN.withCause(validation))
        assertEquals(Status.Code.INVALID_ARGUMENT, mapped.code)
        assertEquals("Invalid download path", mapped.description)
    }

    @Test
    fun `explicit endpoint failures preserve their status category`() {
        val precondition = EndpointException(EndpointFailure.Precondition("folder conflict"))
        val mapped = mapServerStatus(Status.UNKNOWN.withCause(precondition))
        assertEquals(Status.Code.FAILED_PRECONDITION, mapped.code)
        assertEquals("folder conflict", mapped.description)
    }

    @Test
    fun `unexpected and legacy exceptions become internal without exposing details`() {
        listOf(
            IllegalStateException("secret detail"),
            ValidationException("Invalid download path"),
            NoSuchElementException("Post with id = 3 does not exist"),
            IllegalArgumentException("bad input"),
        ).forEach { cause ->
            val mapped = mapServerStatus(Status.UNKNOWN.withCause(cause))
            assertEquals(Status.Code.INTERNAL, mapped.code)
            assertEquals("Internal server error", mapped.description)
        }

        val unavailable = Status.UNAVAILABLE.withDescription("offline")
        assertSame(unavailable, mapServerStatus(unavailable))
    }

    @Test
    fun `structured failure details round trip through grpc metadata`() {
        val failures = listOf(
            EndpointFailure.Validation("Path does not exist", field = "downloadPath"),
            EndpointFailure.NotFound("Post is gone", resource = "post", id = "3"),
            EndpointFailure.Conflict("Already exists"),
            EndpointFailure.Precondition("Not allowed"),
            EndpointFailure.PermissionDenied("Denied"),
            EndpointFailure.Unsupported("Not implemented"),
            EndpointFailure.Unavailable("Offline", retryable = true),
            EndpointFailure.Internal("Internal server error", correlationId = "abc-123"),
        )
        failures.forEach { failure ->
            val status = EndpointGrpc.toStatus(failure)
            val decoded = EndpointGrpc.fromStatus(status, EndpointGrpc.toMetadata(failure))
            assertEquals(failure, decoded)
            val transport = io.grpc.StatusException(status, EndpointGrpc.toMetadata(failure))
            assertEquals(failure, EndpointGrpc.fromThrowable(transport))
        }
        assertNotNull(EndpointGrpc.toStatus(failures.first()))
    }
}
