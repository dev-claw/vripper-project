package me.vripper.gui.utils

import me.vripper.gui.model.PostModel
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RenameSupportTest {

    @Test
    fun `preview sanitizes names and keeps the destination in the same parent folder`() {
        val preview = previewRename("/downloads/forum/old folder", " New: Title? ")

        assertTrue(preview.valid)
        assertTrue(preview.normalized)
        assertNull(preview.error)
        assertEquals("New_ Title_", preview.sanitizedName)
        assertEquals("/downloads/forum/New_ Title_", preview.destinationPath)
    }

    @Test
    fun `preview accepts an unchanged safe name`() {
        val preview = previewRename("/downloads/old", "old")

        assertTrue(preview.valid)
        assertFalse(preview.normalized)
        assertEquals("old", preview.sanitizedName)
        assertEquals("/downloads/old", preview.destinationPath)
    }

    @Test
    fun `preview rejects blank names`() {
        val preview = previewRename("/downloads/old", "   ")

        assertFalse(preview.valid)
        assertEquals("", preview.sanitizedName)
        assertEquals("Folder name cannot be empty.", preview.error)
    }

    @Test
    fun `destination path handles root backslash and bare folder paths`() {
        assertEquals("/new", renameDestinationPath("/old", "new"))
        assertEquals("new", renameDestinationPath("old", "new"))
        assertEquals("C:\\downloads\\new", renameDestinationPath("C:\\downloads\\old", "new"))
        assertEquals("new", renameDestinationPath("", "new"))
    }

    @Test
    fun `bulk planning classifies renameable unchanged and skipped rows`() {
        val items = planBulkRename(
            listOf(
                BulkRenameCandidate(1, "old", "New: Title"),
                BulkRenameCandidate(2, "already", "already"),
                BulkRenameCandidate(3, "missing", "  "),
            )
        )

        assertEquals(BulkRenameStatus.RENAME, items[0].status)
        assertEquals("New_ Title", items[0].targetName)
        assertEquals("New: Title", items[0].targetInput)
        assertEquals(BulkRenameStatus.NO_CHANGE, items[1].status)
        assertEquals(BulkRenameStatus.SKIPPED, items[2].status)
        assertNull(items[2].targetName)
        assertEquals(1, bulkRenameCount(items))
    }

    @Test
    fun `bulk planning for posts uses the first non-blank alternate title`() {
        val items = planBulkRenameForPosts(
            listOf(
                post(1, "old", listOf("  ", "First Title", "Second Title")),
                post(2, "none", emptyList()),
            )
        )

        assertEquals("First Title", items[0].targetName)
        assertEquals(BulkRenameStatus.RENAME, items[0].status)
        assertEquals(BulkRenameStatus.SKIPPED, items[1].status)
    }

    private fun post(id: Long, folderName: String, altTitles: List<String>) = PostModel(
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
        path = "/downloads/$folderName",
        folderName = folderName,
        progressCount = "",
        previewList = emptyList(),
        altTitles = altTitles,
        vgThreadId = 1,
    )
}
