package me.vripper

import me.vripper.data.QueueProgress
import me.vripper.data.QueueRanks
import me.vripper.data.QueueState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SharedCommonTest {

    @Test
    fun example() {
        assertEquals(3, 1 + 2)
    }

    @Test
    fun `queue rank is derived from the ordered post ids`() {
        val state = QueueState(QueueProgress(running = 1, remaining = 2), QueueRanks(listOf(9L, 4L)))

        assertEquals(1L, state.ranks.rankOf(9L))
        assertEquals(2L, state.ranks.rankOf(4L))
        assertNull(state.ranks.rankOf(1L))
    }
}