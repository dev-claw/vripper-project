package me.vripper.web.grpc

import io.grpc.Status
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class FindPostErrorMappingTest {

    @Test
    fun `missing post is mapped to grpc not found`() {
        val cause = NoSuchElementException("Post with id = 3 does not exist")
        val status = Status.UNKNOWN.withCause(cause)

        val mapped = mapServerStatus(status)

        assertEquals(Status.Code.NOT_FOUND, mapped.code)
        assertEquals("Post with id = 3 does not exist", mapped.description)
        assertSame(cause, mapped.cause)
    }

    @Test
    fun `invalid argument is mapped and existing statuses are preserved`() {
        val invalid = Status.UNKNOWN.withCause(IllegalArgumentException("bad input"))
        assertEquals(Status.Code.INVALID_ARGUMENT, mapServerStatus(invalid).code)

        val failed = Status.UNKNOWN.withCause(IllegalStateException("folder conflict"))
        assertEquals(Status.Code.FAILED_PRECONDITION, mapServerStatus(failed).code)
        assertEquals("folder conflict", mapServerStatus(failed).description)

        val unavailable = Status.UNAVAILABLE.withDescription("offline")
        assertSame(unavailable, mapServerStatus(unavailable))
    }
}
