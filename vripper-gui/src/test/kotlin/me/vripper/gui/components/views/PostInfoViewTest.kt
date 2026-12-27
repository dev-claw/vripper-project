package me.vripper.gui.components.views

import me.vripper.gui.model.PostModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PostInfoViewTest {

    @Test
    fun `clearing the info model resets identifiers and prefix`() {
        val model = PostModel(
            id = 3,
            vgPostId = 123,
            title = "Post",
            progress = 0.5,
            status = "Downloading",
            url = "https://example.com",
            done = 1,
            total = 2,
            hosts = "host",
            addedOn = "2026-01-01",
            order = 4,
            path = "/tmp/post",
            folderName = "post",
            progressCount = "1/2",
            previewList = listOf("preview"),
            altTitles = listOf("Alt"),
            vgThreadId = 9,
            author = "Author",
            postDate = "2026-01-01",
            edited = "2026-01-02",
            prefixId = "PREFIX",
        )

        clearPostInfoModel(model)

        assertEquals(-1L, model.id)
        assertEquals(-1L, model.vgPostId)
        assertEquals(0L, model.vgThreadId)
        assertEquals("", model.title)
        assertEquals("", model.prefixId)
        assertEquals("", model.author)
        assertEquals("", model.postDate)
        assertEquals("", model.edited)
        assertEquals(-1L, model.order)
        assertEquals(0.0, model.progress)
        assertTrue(model.previewList.isEmpty())
        assertTrue(model.altTitles.isEmpty())
    }
}
