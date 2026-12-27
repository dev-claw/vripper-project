package me.vripper.gui.controller

import io.grpc.Status
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PostControllerMissingPostTest {

    @Test
    fun `missing post errors are not treated as connection failures`() {
        assertTrue(isMissingPostError(NoSuchElementException("Post with id = 3 does not exist")))
        assertTrue(isMissingPostError(RuntimeException(NoSuchElementException("gone"))))
        assertTrue(isMissingPostError(Status.NOT_FOUND.asException()))
        assertTrue(isMissingPostError(Status.NOT_FOUND.asRuntimeException()))

        assertFalse(isMissingPostError(Status.UNAVAILABLE.asException()))
        assertFalse(isMissingPostError(IllegalStateException("boom")))
    }
}
