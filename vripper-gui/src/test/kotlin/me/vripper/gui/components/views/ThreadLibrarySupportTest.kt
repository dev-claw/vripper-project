package me.vripper.gui.components.views

import me.vripper.gui.components.ThreadQuickFilter
import me.vripper.gui.model.ThreadModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ThreadLibrarySupportTest {

    private fun sampleThread() = ThreadModel(
        id = 17,
        title = "FemJoy Malena G — Natural",
        link = "https://vipergirls.to/threads/44120-FemJoy-Malena-G-Natural",
        threadId = 44120,
        total = 137,
        forumId = 42,
        forum = "FemJoy",
        prefixId = "3",
        starter = "MalenaFan",
        starterId = 88231,
        created = "02 Mar 2024 10:14",
        lastPost = "17 Mar 2024 05:58",
        lastPostId = 991203,
        lastPoster = "pixelhunter",
        replyCount = 136,
        views = 42180,
        open = true,
        sticky = false,
        newestPostId = 991203,
    )

    @Test
    fun `counts summarize total open locked and sticky threads`() {
        val threads = listOf(
            sampleThread(),
            sampleThread().also { it.open = false },
            sampleThread().also { it.sticky = true },
            sampleThread().also { it.sticky = true; it.open = false },
        )
        assertEquals(ThreadCounts(total = 4, open = 2, locked = 2, sticky = 2), countThreads(threads))
    }

    @Test
    fun `quick filters match open locked and sticky state`() {
        val open = sampleThread()
        val locked = sampleThread().also { it.open = false }
        val sticky = sampleThread().also { it.sticky = true }

        assertTrue(matchesThreadQuickFilter(open, ThreadQuickFilter.ALL))
        assertTrue(matchesThreadQuickFilter(locked, ThreadQuickFilter.ALL))
        assertTrue(matchesThreadQuickFilter(open, ThreadQuickFilter.OPEN))
        assertFalse(matchesThreadQuickFilter(locked, ThreadQuickFilter.OPEN))
        assertTrue(matchesThreadQuickFilter(locked, ThreadQuickFilter.LOCKED))
        assertFalse(matchesThreadQuickFilter(open, ThreadQuickFilter.LOCKED))
        assertTrue(matchesThreadQuickFilter(sticky, ThreadQuickFilter.STICKY))
        assertFalse(matchesThreadQuickFilter(open, ThreadQuickFilter.STICKY))
    }

    @Test
    fun `search covers text metadata and every id plus created date`() {
        val thread = sampleThread()
        listOf(
            "Malena",
            "vipergirls",
            "FemJoy",
            "3",
            "MalenaFan",
            "pixelhunter",
            "02 Mar 2024",
            "44120",
            "17",
            "42",
            "88231",
            "991203",
        ).forEach { query ->
            assertTrue(matchesThreadQuery(thread, query), "Expected query '$query' to match")
        }
        assertFalse(matchesThreadQuery(thread, "no-such-thread"))
        assertTrue(matchesThreadQuery(thread, ""))
    }

    @Test
    fun `all nineteen entity fields round-trip through the view model`() {
        val original = sampleThread()
        val copy = ThreadModel()
        copy.updateFrom(original)

        assertEquals(17L, copy.id)
        assertEquals("FemJoy Malena G — Natural", copy.title)
        assertEquals("https://vipergirls.to/threads/44120-FemJoy-Malena-G-Natural", copy.link)
        assertEquals(44120L, copy.threadId)
        assertEquals(137, copy.total)
        assertEquals(42L, copy.forumId)
        assertEquals("FemJoy", copy.forum)
        assertEquals("3", copy.prefixId)
        assertEquals("MalenaFan", copy.starter)
        assertEquals(88231L, copy.starterId)
        assertEquals("02 Mar 2024 10:14", copy.created)
        assertEquals("17 Mar 2024 05:58", copy.lastPost)
        assertEquals(991203L, copy.lastPostId)
        assertEquals("pixelhunter", copy.lastPoster)
        assertEquals(136, copy.replyCount)
        assertEquals(42180, copy.views)
        assertTrue(copy.open)
        assertFalse(copy.sticky)
        assertEquals(991203L, copy.newestPostId)
    }

    @Test
    fun `formatters keep compact table meta and full inspector values readable`() {
        assertEquals("42.2k", formatCompactThreadCount(42180))
        assertEquals("999", formatCompactThreadCount(999))
        assertEquals("1.0M", formatCompactThreadCount(1_000_000))
        assertEquals("42,180", formatThreadCount(42180))
        assertEquals("—", formatThreadId(-1))
        assertEquals("—", formatThreadId(0))
        assertEquals("44120", formatThreadId(44120))
        assertEquals("FemJoy · by MalenaFan · #44120", threadSubline("FemJoy", "MalenaFan", 44120))
        assertEquals("FEMJOY · PREFIX 3", threadKicker("FemJoy", "3"))
    }
}
