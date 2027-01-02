package me.vripper.gui.utils

import kotlinx.coroutines.runBlocking
import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.EndpointResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EndpointGatewayTest {

    @Test
    fun `attempt wraps successful values`() = runBlocking {
        assertEquals(
            EndpointResult.Success(42),
            EndpointGateway.attempt("test.success", ErrorReporting.NONE) { 42 },
        )
    }

    @Test
    fun `attempt preserves explicit endpoint failures`() = runBlocking {
        val result = EndpointGateway.attempt("test.validation", ErrorReporting.NONE) {
            throw EndpointException(EndpointFailure.Validation("Invalid settings"))
        }
        assertEquals(
            EndpointResult.Failure(EndpointFailure.Validation("Invalid settings")),
            result,
        )
    }

    @Test
    fun `attempt does not infer domain failures from legacy exceptions`() = runBlocking {
        val result = EndpointGateway.attempt("test.legacy", ErrorReporting.NONE) {
            throw NoSuchElementException("gone")
        }
        assertTrue(result is EndpointResult.Failure)
        assertTrue((result as EndpointResult.Failure).error is EndpointFailure.Internal)
    }

    @Test
    fun `attempt hides unexpected failure details behind a correlation id`() = runBlocking {
        val result = EndpointGateway.attempt("test.internal", ErrorReporting.NONE) {
            throw IllegalStateException("secret detail")
        }
        assertTrue(result is EndpointResult.Failure)
        val failure = (result as EndpointResult.Failure).error
        assertTrue(failure is EndpointFailure.Internal)
        failure as EndpointFailure.Internal
        assertEquals("Internal server error", failure.message)
        assertTrue(failure.correlationId != null)
    }
}
