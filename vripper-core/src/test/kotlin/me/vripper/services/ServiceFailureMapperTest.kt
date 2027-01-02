package me.vripper.services

import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import me.vripper.exception.NotFoundException
import me.vripper.exception.PostParseException
import me.vripper.exception.RenameException
import me.vripper.exception.ValidationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ServiceFailureMapperTest {

    @Test
    fun `service layer exceptions map explicitly to typed endpoint failures`() {
        assertEquals(
            EndpointFailure.Validation("Invalid download path"),
            ServiceFailureMapper.map(ValidationException("Invalid download path")),
        )
        assertEquals(
            EndpointFailure.NotFound(
                "Post with id = 3 does not exist",
                resource = "post",
                id = "3",
            ),
            ServiceFailureMapper.map(
                NotFoundException("Post with id = 3 does not exist", resource = "post", id = "3")
            ),
        )
        assertEquals(
            EndpointFailure.Precondition("Failed to parse thread 7"),
            ServiceFailureMapper.map(PostParseException("Failed to parse thread 7")),
        )
        assertEquals(
            EndpointFailure.Precondition("Failed to move files"),
            ServiceFailureMapper.map(RenameException("Failed to move files", java.io.IOException("disk"))),
        )
    }

    @Test
    fun `existing endpoint failures and wrapped service failures are preserved`() {
        val explicit = EndpointFailure.Conflict("Already exists")
        assertEquals(explicit, ServiceFailureMapper.map(EndpointException(explicit)))
        assertEquals(
            EndpointFailure.Validation("Invalid path"),
            ServiceFailureMapper.map(RuntimeException(ValidationException("Invalid path"))),
        )
    }

    @Test
    fun `unexpected service failures become sanitized internal failures`() {
        val failure = ServiceFailureMapper.map(IllegalStateException("secret detail"))
        assertTrue(failure is EndpointFailure.Internal)
        failure as EndpointFailure.Internal
        assertEquals("Internal server error", failure.message)
        assertNotNull(failure.correlationId)
    }
}
