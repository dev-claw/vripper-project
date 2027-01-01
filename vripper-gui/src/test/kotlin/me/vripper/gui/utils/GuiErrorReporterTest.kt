package me.vripper.gui.utils

import io.grpc.Status
import me.vripper.endpoint.EndpointException
import me.vripper.endpoint.EndpointFailure
import me.vripper.gui.event.ErrorKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GuiErrorReporterTest {

    @Test
    fun `transport errors are classified separately from domain and unexpected errors`() {
        assertEquals(ErrorKind.TRANSPORT, GuiErrorReporter.classify(Status.UNAVAILABLE.asException()))
        assertEquals(ErrorKind.TRANSPORT, GuiErrorReporter.classify(Status.DEADLINE_EXCEEDED.asRuntimeException()))
        assertEquals(ErrorKind.DOMAIN, GuiErrorReporter.classify(Status.NOT_FOUND.asException()))
        assertEquals(
            ErrorKind.DOMAIN,
            GuiErrorReporter.classify(EndpointException(EndpointFailure.NotFound("gone"))),
        )
        assertEquals(ErrorKind.UNEXPECTED, GuiErrorReporter.classify(NoSuchElementException("gone")))
        assertEquals(ErrorKind.UNEXPECTED, GuiErrorReporter.classify(Status.UNKNOWN.asException()))
        assertEquals(ErrorKind.UNEXPECTED, GuiErrorReporter.classify(IllegalStateException("boom")))
    }

    @Test
    fun `only transport stream failures are connection failures`() {
        assertFalse(GuiErrorReporter.isConnectionFailure(Status.UNAVAILABLE.asException(), streamFailure = false))
        assertTrue(GuiErrorReporter.isConnectionFailure(Status.UNAVAILABLE.asException(), streamFailure = true))
        assertFalse(GuiErrorReporter.isConnectionFailure(Status.NOT_FOUND.asException(), streamFailure = true))
        assertFalse(GuiErrorReporter.isConnectionFailure(Status.UNKNOWN.asException(), streamFailure = true))
    }
}
