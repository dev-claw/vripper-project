package me.vripper.gui.controller

import me.vripper.gui.model.PostModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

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