package me.vripper.model

import me.vripper.entities.PostEntity
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskPostRef
import me.vripper.tasks.toTaskPostRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.time.LocalDateTime

class ModelHelpersTest {

    @Test
    fun `image chunks compare payload contents and hash consistently`() {
        val first = ImageChunk(missing = false, imageId = 7, offset = 10, data = byteArrayOf(1, 2, 3), isLast = true)
        val same = ImageChunk(missing = false, imageId = 7, offset = 10, data = byteArrayOf(1, 2, 3), isLast = true)

        assertEquals(first, first)
        assertEquals(first, same)
        assertEquals(first.hashCode(), same.hashCode())
        assertNotEquals(first, first.copy(data = byteArrayOf(1, 2, 4)))
        assertNotEquals(first, first.copy(missing = true))
        assertNotEquals(first, first.copy(imageId = 8))
        assertNotEquals(first, first.copy(offset = 11))
        assertNotEquals(first, first.copy(isLast = false))
    }

    @Test
    fun `task post refs prefer post id then entity then thread and include tooltip details`() {
        assertEquals("Post #55", TaskPostRef(postId = 55, postEntityId = 1, threadId = 100).displayLabel())
        assertEquals("Post #1", TaskPostRef(postEntityId = 1, threadId = 100).displayLabel())
        assertEquals("Thread #100", TaskPostRef(threadId = 100).displayLabel())
        assertEquals("https://example.com", TaskPostRef(url = "https://example.com").displayLabel())

        val tooltip = TaskPostRef(postId = 55, url = "https://example.com/post", title = "Post Title").displayTooltip()
        assertEquals("Post #55\nPost Title\nhttps://example.com/post", tooltip)
        assertEquals("Post #55", TaskPostRef(postId = 55).displayTooltip())
        assertFalse(TaskPostRef().displayTooltip().isNotEmpty())

        val post = PostEntity(
            id = 3,
            postTitle = "Entity Title",
            threadTitle = "Thread",
            forum = "Forum",
            url = "https://example.com/threads/9?p=4",
            token = "token",
            vgPostId = 4,
            vgThreadId = 9,
            total = 1,
            hosts = setOf("1"),
            downloadDirectory = "/tmp",
            folderName = "folder",
        )
        val ref = post.toTaskPostRef()
        assertEquals(3, ref.postEntityId)
        assertEquals(4, ref.postId)
        assertEquals(9, ref.threadId)
        assertEquals("Entity Title", ref.title)
        assertTrue(ref.displayTooltip().contains("https://example.com/threads/9?p=4"))
    }

    @Test
    fun `post resolves its download folder from directory and folder name`() {
        val post = Post(
            postTitle = "Post",
            threadTitle = "Thread",
            forum = "Forum",
            url = "https://example.com/threads/1",
            token = "token",
            postId = 1,
            threadId = 2,
            total = 1,
            hosts = setOf("imgbox.com"),
            downloadDirectory = "downloads",
            addedOn = LocalDateTime.of(2026, 1, 1, 12, 0),
            folderName = "folder",
            resolvedNames = emptyList(),
        )

        assertEquals(Path.of("downloads", "folder").toString(), post.getDownloadFolder())
    }

    @Test
    fun `queue ranks derive one-based positions from the ordered post ids`() {
        val ranks = QueueRanks(listOf(7L, 3L, 9L))

        assertEquals(1L, ranks.rankOf(7L))
        assertEquals(2L, ranks.rankOf(3L))
        assertEquals(3L, ranks.rankOf(9L))
        assertEquals(null, ranks.rankOf(4L))
        assertEquals(mapOf(7L to 1L, 3L to 2L, 9L to 3L), ranks.ranksByPostId())
        assertEquals(QueueState(QueueProgress(), QueueRanks()), QueueState())
    }

    @Test
    fun `task categories display human readable names`() {
        assertEquals("Queue", TaskCategory.QUEUE.toString())
        assertEquals("Automation", TaskCategory.AUTOMATION.toString())
    }
}
