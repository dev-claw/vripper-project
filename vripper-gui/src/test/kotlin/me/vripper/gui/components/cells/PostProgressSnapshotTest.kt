package me.vripper.gui.components.cells

import me.vripper.entities.Status
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PostProgressSnapshotTest {

    @Test
    fun `snapshot changes identity when a displayed field changes at the same progress`() {
        val base = PostProgressSnapshot(progress = 0.0, status = Status.PENDING, done = 0, total = 0)

        assertNotEquals(base, PostProgressSnapshot(progress = 0.0, status = Status.STOPPED, done = 0, total = 0))
        assertNotEquals(base, PostProgressSnapshot(progress = 0.0, status = Status.PENDING, done = 0, total = 12))
        assertNotEquals(base, PostProgressSnapshot(progress = 0.0, status = Status.PENDING, done = 1, total = 12))
        assertEquals(base, PostProgressSnapshot(progress = 0.0, status = Status.PENDING, done = 0, total = 0))
    }

    @Test
    fun `snapshot compares by progress for column sorting`() {
        val low = PostProgressSnapshot(progress = 0.25, status = Status.DOWNLOADING, done = 1, total = 4)
        val high = PostProgressSnapshot(progress = 0.75, status = Status.DOWNLOADING, done = 3, total = 4)
        val sameProgress = PostProgressSnapshot(progress = 0.25, status = Status.STOPPED, done = 2, total = 8)

        assertTrue(low < high)
        assertEquals(0, low.compareTo(sameProgress))
    }
}
