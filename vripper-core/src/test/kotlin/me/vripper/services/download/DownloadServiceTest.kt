package me.vripper.services.download

import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class DownloadServiceTest {

    private fun queueElement(imageId: Long, host: Byte) =
        ImageQueueElement(imageId, postEntityId = imageId, host = host)

    private fun image(postId: Long) = ImageEntity(
        url = "https://example.com/$postId.jpg",
        thumbUrl = "https://example.com/$postId-thumb.jpg",
        host = 1,
        index = 0,
        postEntityId = postId,
    )

    private fun post(id: Long, addedOn: LocalDateTime) = PostEntity(
        id = id,
        postTitle = "post $id",
        threadTitle = "thread",
        forum = "forum",
        url = "https://example.com/post/$id",
        token = "token",
        vgPostId = id,
        vgThreadId = 1,
        total = 1,
        hosts = emptySet(),
        downloadDirectory = "/tmp",
        folderName = "folder-$id",
        addedOn = addedOn,
    )

    @Test
    fun `empty pending queue selects nothing`() {
        assertTrue(DownloadService.selectCandidates(emptyList(), emptyMap(), 4, 2).isEmpty())
    }

    @Test
    fun `global cap limits total accepted downloads`() {
        val pending = (1L..10L).map { queueElement(it, 1) }

        val accepted = DownloadService.selectCandidates(
            pending,
            emptyMap(),
            maxGlobalConcurrent = 5,
            maxConcurrentPerHost = 100,
        )

        assertEquals((1L..5L).toList(), accepted.map { it.imageEntityId })
    }

    @Test
    fun `per host cap limits each host independently`() {
        val pending = listOf(
            queueElement(1, 1),
            queueElement(2, 2),
            queueElement(3, 1),
            queueElement(4, 2),
            queueElement(5, 1),
        )

        val accepted = DownloadService.selectCandidates(
            pending,
            emptyMap(),
            maxGlobalConcurrent = 100,
            maxConcurrentPerHost = 2,
        )

        assertEquals(listOf(1L, 2L, 3L, 4L), accepted.map { it.imageEntityId })
    }

    @Test
    fun `zero global limit falls back to max pool size`() {
        val pending = (1L..(DownloadService.MAX_POOL_SIZE + 5L)).map { queueElement(it, 1) }

        val accepted = DownloadService.selectCandidates(
            pending,
            emptyMap(),
            maxGlobalConcurrent = 0,
            maxConcurrentPerHost = 100,
        )

        assertEquals(DownloadService.MAX_POOL_SIZE, accepted.size)
    }

    @Test
    fun `already running downloads reduce available capacity`() {
        val pending = (1L..10L).map { queueElement(it, 1) }

        val accepted = DownloadService.selectCandidates(
            pending,
            running = mapOf(1.toByte() to 2),
            maxGlobalConcurrent = 5,
            maxConcurrentPerHost = 10,
        )

        assertEquals((1L..3L).toList(), accepted.map { it.imageEntityId })
    }

    @Test
    fun `stopping downloads restores capacity`() {
        val pending = listOf(queueElement(1, 1))

        val whileRunning = DownloadService.selectCandidates(pending, mapOf(1.toByte() to 2), 2, 2)
        val afterStop = DownloadService.selectCandidates(pending, emptyMap(), 2, 2)

        assertTrue(whileRunning.isEmpty())
        assertEquals(listOf(1L), afterStop.map { it.imageEntityId })
    }

    @Test
    fun `restart skips posts that are pending running or have no incomplete images`() {
        val eligible = post(1, LocalDateTime.of(2024, 1, 1, 0, 0))
        val pending = post(2, LocalDateTime.of(2024, 1, 2, 0, 0))
        val running = post(3, LocalDateTime.of(2024, 1, 3, 0, 0))
        val empty = post(4, LocalDateTime.of(2024, 1, 4, 0, 0))
        val posts = mapOf(
            eligible to listOf(image(1)),
            pending to listOf(image(2)),
            running to listOf(image(3)),
            empty to emptyList(),
        )

        val selected = DownloadService.restartablePosts(
            posts,
            isPending = { it == pending.id },
            isRunning = { it == running.id },
        )

        assertEquals(setOf(eligible), selected.keys)
    }

    @Test
    fun `desired post status is downloading while any image runs`() {
        assertEquals(
            Status.DOWNLOADING,
            QueueManager.desiredPostStatus(hasRunning = true, hasPending = true),
        )
        assertEquals(
            Status.DOWNLOADING,
            QueueManager.desiredPostStatus(hasRunning = true, hasPending = false),
        )
    }

    @Test
    fun `desired post status is pending when queued but not running`() {
        assertEquals(
            Status.PENDING,
            QueueManager.desiredPostStatus(hasRunning = false, hasPending = true),
        )
    }

    @Test
    fun `desired post status is null when neither running nor pending`() {
        assertNull(QueueManager.desiredPostStatus(hasRunning = false, hasPending = false))
    }

    @Test
    fun `restart enqueues posts ordered by addedOn`() {
        val third = post(3, LocalDateTime.of(2024, 1, 3, 0, 0))
        val first = post(1, LocalDateTime.of(2024, 1, 1, 0, 0))
        val second = post(2, LocalDateTime.of(2024, 1, 2, 0, 0))
        val posts = linkedMapOf(
            third to listOf(image(3)),
            first to listOf(image(1)),
            second to listOf(image(2)),
        )

        val ordered = DownloadService.sortForRestart(posts)

        assertEquals(listOf(1L, 2L, 3L), ordered.map { it.key.id })
    }
}
