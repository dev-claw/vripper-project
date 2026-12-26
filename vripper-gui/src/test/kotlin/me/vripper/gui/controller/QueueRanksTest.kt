package me.vripper.gui.controller

import me.vripper.model.QueueRanks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class QueueRanksTest {

    @Test
    fun `rank is the one-based position in the ordered post id list`() {
        val ranks = QueueRanks(listOf(7L, 3L, 9L))

        assertEquals(1L, ranks.rankOf(7L))
        assertEquals(2L, ranks.rankOf(3L))
        assertEquals(3L, ranks.rankOf(9L))
        assertNull(ranks.rankOf(4L))
    }

    @Test
    fun `rank map moves with the ordered list on structural updates`() {
        val ranks = QueueRanks(listOf(7L, 3L))

        assertEquals(mapOf(7L to 1L, 3L to 2L), ranks.ranksByPostId())
        assertEquals(mapOf(3L to 1L), QueueRanks(listOf(3L)).ranksByPostId())
        assertEquals(emptyMap<Long, Long>(), QueueRanks().ranksByPostId())
    }
}
