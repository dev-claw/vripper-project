package me.vripper.gui.controller

import me.vripper.gui.model.PostModel
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PostsSummaryTest {

    @Test
    fun `summary counts queue states and aggregate image progress`() {
        val posts = listOf(
            post(1, "Downloading", done = 4, total = 10),
            post(2, "Pending", done = 0, total = 6),
            post(3, "Finished", done = 8, total = 8),
            post(4, "Stopped", done = 2, total = 5),
            post(5, "Error", done = 1, total = 3),
        )

        val summary = summarizePosts(posts)

        assertEquals(5, summary.totalPosts)
        assertEquals(1, summary.downloading)
        assertEquals(1, summary.queued)
        assertEquals(2, summary.activePosts)
        assertEquals(1, summary.completed)
        assertEquals(1, summary.paused)
        assertEquals(1, summary.errors)
        assertEquals(15, summary.doneImages)
        assertEquals(32, summary.totalImages)
        assertEquals(17, summary.remainingImages)
        assertEquals(15.0 / 32.0, summary.progress)
    }

    @Test
    fun `filter counts cover statuses and omit automation as a filter`() {
        val posts = listOf(
            post(1, "Downloading"),
            post(2, "Pending"),
            post(3, "Finished"),
            post(4, "Stopped"),
            post(5, "Error"),
        )

        val counts = countPostsByFilter(posts)

        assertEquals(
            setOf("All", "Active", "Done", "Paused", "Error"),
            PostStatusFilter.entries.map { it.label }.toSet()
        )
        assertEquals(5, counts[PostStatusFilter.ALL])
        assertEquals(2, counts[PostStatusFilter.ACTIVE])
        assertEquals(1, counts[PostStatusFilter.DONE])
        assertEquals(1, counts[PostStatusFilter.PAUSED])
        assertEquals(1, counts[PostStatusFilter.ERROR])
    }

    @Test
    fun `filter counts respect the active search query`() {
        val posts = listOf(
            post(1, "Downloading", title = "Alpha set"),
            post(2, "Downloading", title = "Beta set"),
            post(3, "Finished", title = "Alpha done"),
            post(4, "Error", title = "Beta failed"),
        )

        val counts = countPostsByFilter(posts, "alpha")

        assertEquals(2, counts[PostStatusFilter.ALL])
        assertEquals(1, counts[PostStatusFilter.ACTIVE])
        assertEquals(1, counts[PostStatusFilter.DONE])
        assertEquals(0, counts[PostStatusFilter.PAUSED])
        assertEquals(0, counts[PostStatusFilter.ERROR])
        assertTrue(counts.values.sum() >= counts.getValue(PostStatusFilter.ALL))
    }

    @Test
    fun `quick filter membership follows status transitions`() {
        val post = post(1, "Downloading")

        assertTrue(postMatchesQuickFilter(post, PostStatusFilter.ACTIVE))

        post.status = "Finished"

        assertFalse(postMatchesQuickFilter(post, PostStatusFilter.ACTIVE))
        assertTrue(postMatchesQuickFilter(post, PostStatusFilter.DONE))
    }

    private fun post(
        id: Long,
        status: String,
        title: String = "Post $id",
        done: Int = 0,
        total: Int = 0,
    ) = PostModel(
        id = id,
        vgPostId = id,
        title = title,
        progress = if (total > 0) done.toDouble() / total else 0.0,
        status = status,
        url = "https://example.com/$id",
        done = done,
        total = total,
        hosts = "host",
        addedOn = "2026-01-01",
        order = -1,
        path = "/tmp/$id",
        folderName = "post-$id",
        progressCount = "$done/$total",
        previewList = emptyList(),
        altTitles = emptyList(),
        vgThreadId = 1,
    )
}
