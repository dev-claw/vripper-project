package me.vripper.gui.components.views

import me.vripper.gui.components.PostQuickFilter
import me.vripper.gui.model.ThreadModel
import me.vripper.gui.model.ThreadSelectionModel
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ThreadPostPickerSupportTest {

    private fun samplePost(
        index: Int = 41,
        postId: Long = 991203L,
        imageCount: Int = 12,
        title: String = "FemJoy Malena G — Natural set 04",
    ) = ThreadSelectionModel(
        index = index,
        title = title,
        url = "https://vipergirls.to/threads/44120-FemJoy#post991203",
        hosts = "imx.to, pixhost.to",
        postId = postId,
        threadId = 44120L,
        previewList = listOf("https://imx.to/t/1.jpg", "https://pixhost.to/t/2.jpg"),
        prefixId = "3",
        threadTitle = "FemJoy Malena G — Natural",
        imageCount = imageCount,
        forum = "FemJoy",
        author = "MalenaFan",
        postDate = "17 Mar 2024 05:58",
        edited = "17 Mar 2024 06:12 by moderator",
    )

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
    fun `all fourteen post fields round-trip through the view model`() {
        val post = samplePost()
        assertEquals(41, post.index)
        assertEquals("FemJoy Malena G — Natural set 04", post.title)
        assertEquals("https://vipergirls.to/threads/44120-FemJoy#post991203", post.url)
        assertEquals("imx.to, pixhost.to", post.hosts)
        assertEquals(991203L, post.postId)
        assertEquals(44120L, post.threadId)
        assertEquals(2, post.previewList.size)
        assertEquals("3", post.prefixId)
        assertEquals("FemJoy Malena G — Natural", post.threadTitle)
        assertEquals(12, post.imageCount)
        assertEquals("FemJoy", post.forum)
        assertEquals("MalenaFan", post.author)
        assertEquals("17 Mar 2024 05:58", post.postDate)
        assertEquals("17 Mar 2024 06:12 by moderator", post.edited)
    }

    @Test
    fun `search covers title author hosts url post id index date and edited`() {
        val post = samplePost()
        listOf(
            "Natural set",
            "malenafan",
            "pixhost",
            "vipergirls",
            "991203",
            "41",
            "17 Mar 2024",
            "moderator",
        ).forEach { query ->
            assertTrue(matchesPostQuery(post, query), "Expected query '$query' to match")
        }
        assertFalse(matchesPostQuery(post, "no-such-post"))
        assertTrue(matchesPostQuery(post, "  "))
    }

    @Test
    fun `image filters and counts follow the current search query`() {
        val withImages = samplePost(index = 41, postId = 1, imageCount = 4)
        val noImages = samplePost(index = 40, postId = 2, imageCount = 0, title = "Thread guide")
        val posts = listOf(withImages, noImages)

        assertTrue(matchesPostQuickFilter(withImages, PostQuickFilter.ALL))
        assertTrue(matchesPostQuickFilter(withImages, PostQuickFilter.WITH_IMAGES))
        assertFalse(matchesPostQuickFilter(withImages, PostQuickFilter.NO_IMAGES))
        assertTrue(matchesPostQuickFilter(noImages, PostQuickFilter.NO_IMAGES))
        assertFalse(matchesPostQuickFilter(noImages, PostQuickFilter.WITH_IMAGES))

        assertEquals(PostFilterCounts(all = 2, withImages = 1, noImages = 1), countPostsForFilter(posts, ""))
        assertEquals(PostFilterCounts(all = 1, withImages = 0, noImages = 1), countPostsForFilter(posts, "guide"))
    }

    @Test
    fun `posts sort newest index first with post id as tiebreaker`() {
        val older = samplePost(index = 38, postId = 10)
        val sameIndexHighId = samplePost(index = 41, postId = 21)
        val sameIndexLowId = samplePost(index = 41, postId = 11)
        val sorted = sortPostsForPicker(listOf(older, sameIndexLowId, sameIndexHighId))
        assertEquals(listOf(21L, 11L, 10L), sorted.map { it.postId })
        assertEquals(listOf(41, 41, 38), sorted.map { it.index })
    }

    @Test
    fun `hosts subline kicker title and image sums format for the picker`() {
        assertEquals("imx.to · pixhost.to", formatPostHosts(" imx.to, , pixhost.to "))
        assertEquals("—", formatPostHosts(" "))
        assertEquals("FEMJOY · PREFIX 3 · THREAD #44120", postPickerKicker("FemJoy", "3", 44120))
        assertEquals("THREAD #44120", postPickerKicker("", "", 44120))
        assertEquals("FemJoy Malena G — Natural", postPickerTitle("FemJoy Malena G — Natural", "FemJoy", 44120))
        assertEquals("Thread #44120", postPickerTitle("", "FemJoy", 44120))
        assertEquals(16, sumPostImages(listOf(samplePost(imageCount = 12), samplePost(imageCount = 4))))
    }

    @Test
    fun `queued status message pluralizes posts and images`() {
        assertEquals("Queued 1 post · 1 image", queuedStatusMessage(1, 1))
        assertEquals("Queued 2 posts · 22 images", queuedStatusMessage(2, 22))
    }

    @Test
    fun `picker context carries thread fields and fills missing payload values`() {
        val fromThread = ThreadPostPickerContext.fromThread(sampleThread())
        assertEquals(44120L, fromThread.threadId)
        assertEquals("FemJoy Malena G — Natural", fromThread.title)
        assertEquals("FemJoy", fromThread.forum)
        assertEquals("3", fromThread.prefixId)
        assertEquals(137, fromThread.total)
        assertEquals(136, fromThread.replyCount)
        assertEquals(42180, fromThread.views)
        assertEquals(true, fromThread.open)
        assertFalse(fromThread.sticky)

        val hints = ThreadPostPickerContext.fromHints(
            44120L,
            title = "Notification title",
            link = "https://example.test/thread"
        )
        val filled = hints.withPayload(listOf(samplePost(index = 41), samplePost(index = 40, postId = 2)))
        assertEquals("Notification title", filled.title)
        assertEquals("https://example.test/thread", filled.link)
        assertEquals("FemJoy", filled.forum)
        assertEquals("3", filled.prefixId)
        assertEquals(2, filled.total)
        assertEquals(1, filled.replyCount)
        assertEquals(null, filled.views)

        val payloadTitle = ThreadPostPickerContext.fromHints(44120L).withPayload(listOf(samplePost()))
        assertEquals("FemJoy Malena G — Natural", payloadTitle.title)
        assertEquals("FemJoy", payloadTitle.forum)
        assertEquals("3", payloadTitle.prefixId)
    }

    @Test
    fun `picker preview key separates threads and posts`() {
        val key = postPreviewCacheKey(44120L, 991203L)
        assertNotEquals(key, postPreviewCacheKey(44120L, 991204L))
        assertNotEquals(key, postPreviewCacheKey(44121L, 991203L))
    }

    @Test
    fun `new optional column ids are unique`() {
        val ids = listOf(
            PostPickerColumnIds.POST_INDEX,
            PostPickerColumnIds.PREFIX,
            PostPickerColumnIds.URL,
            PostPickerColumnIds.HOSTS,
            PostPickerColumnIds.AUTHOR,
            PostPickerColumnIds.POST_DATE,
            PostPickerColumnIds.EDITED,
            PostPickerColumnIds.POST_ID,
        )
        assertEquals(ids.size, ids.toSet().size)
    }
}
