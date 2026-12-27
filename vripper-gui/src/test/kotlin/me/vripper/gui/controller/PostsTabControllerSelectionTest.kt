package me.vripper.gui.controller

import me.vripper.gui.model.PostModel
import me.vripper.model.Post
import me.vripper.entities.Status
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class PostsTabControllerSelectionTest {

    @Test
    fun `removing a selected batch does not promote another deleted post`() {
        val first = post(1)
        val second = post(2)
        val selected = mutableListOf(first, second)

        val active = pruneDeletedSelection(selected, first, emptySet())

        assertEquals(emptyList<PostModel>(), selected)
        assertNull(active)
    }

    @Test
    fun `selection ignores published models no longer owned by the controller`() {
        val first = post(1)
        val second = post(2)
        val stale = post(3)
        val replaced = post(1)
        val owned = mapOf(1L to first, 2L to second)

        val resolved = resolveSelection(listOf(first, stale, replaced, second), stale, owned)

        assertEquals(listOf(first, second), resolved.posts)
        assertEquals(second, resolved.active)
    }

    @Test
    fun `selection keeps an owned active post and falls back to the last valid post`() {
        val first = post(1)
        val second = post(2)
        val owned = mapOf(1L to first, 2L to second)

        val keepsActive = resolveSelection(listOf(first, second), first, owned)
        assertEquals(first, keepsActive.active)

        val fallsBack = resolveSelection(listOf(first, second), null, owned)
        assertEquals(second, fallsBack.active)

        val empty = resolveSelection(emptyList(), first, owned)
        assertEquals(emptyList<PostModel>(), empty.posts)
        assertNull(empty.active)
    }

    @Test
    fun `batch plan coalesces removals across updates until the next upsert`() {
        val upserted = statePost(4)

        val operations = planPostUpdateOperations(
            listOf(
                PostStateUpdate(removedIds = listOf(1, 2)),
                PostStateUpdate(removedIds = listOf(2, 3)),
                PostStateUpdate(upserts = listOf(upserted)),
                PostStateUpdate(removedIds = listOf(5)),
                PostStateUpdate(snapshot = true),
            )
        )

        assertEquals(
            listOf(
                PostUpdateOperation.Remove(listOf(1, 2, 3)),
                PostUpdateOperation.Upsert(listOf(upserted)),
                PostUpdateOperation.Remove(listOf(5)),
            ),
            operations,
        )
    }

    private fun statePost(id: Long) = Post(
        id = id,
        postTitle = "Post $id",
        threadTitle = "Thread",
        forum = "Forum",
        url = "https://example.com/$id",
        token = "token",
        postId = id,
        threadId = 100,
        total = 1,
        hosts = emptySet(),
        downloadDirectory = "/tmp",
        addedOn = LocalDateTime.of(2026, 1, 1, 0, 0),
        folderName = "post-$id",
        resolvedNames = emptyList(),
        status = Status.FINISHED,
        revision = 1,
    )

    private fun post(id: Long) = PostModel(
        id = id,
        vgPostId = id,
        title = "Post $id",
        progress = 0.0,
        status = "Finished",
        url = "",
        done = 0,
        total = 0,
        hosts = "",
        addedOn = "",
        order = 0,
        path = "",
        folderName = "",
        progressCount = "",
        previewList = emptyList(),
        altTitles = emptyList(),
        vgThreadId = 1,
    )
}