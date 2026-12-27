package me.vripper.web.grpc

import io.grpc.Status
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class FindPostErrorMappingTest {

    @Test
    fun `missing post is mapped to grpc not found`() {
        val cause = NoSuchElementException("Post with id = 3 does not exist")

        val error = cause.toGrpcNotFound()

        assertEquals(Status.Code.NOT_FOUND, error.status.code)
        assertEquals("Post with id = 3 does not exist", error.status.description)
        assertSame(cause, error.status.cause)
    }
}
