package me.vripper.services.download

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DownloadServiceTest {

    private fun queueElement(imageId: Long, host: Byte) =
        ImageQueueElement(imageId, postEntityId = imageId, host = host)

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
}
