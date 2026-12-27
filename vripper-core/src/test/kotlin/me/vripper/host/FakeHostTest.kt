package me.vripper.host

import me.vripper.entities.ImageEntity
import me.vripper.event.EventBus
import me.vripper.model.Settings
import me.vripper.model.SystemSettings
import me.vripper.services.DownloadSpeedService
import me.vripper.services.download.ImageDownloadReporter
import me.vripper.services.download.ImageDownloadRunnable
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class FakeHostTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `resolves embedded payload name and reports generated image size`() {
        val speedService = DownloadSpeedService(EventBus)
        val host = FakeHost(downloadSpeedServiceDependency = speedService)
        val url = "fake://cdn/image.png?kb=1"
        val context = context(url)

        assertEquals("image", host.resolve(context).first)
        assertEquals(url, host.resolve(context).second)
        assertTrue(host.isSupported(url))
        assertTrue(host.isSupported("fake://anything"))

        val downloaded = host.downloadInternal(context)

        assertEquals("image", downloaded.name)
        assertEquals(ImageMimeType.IMAGE_PNG, downloaded.type)
        assertTrue(Files.exists(downloaded.path))
        assertEquals(tempDir.resolve("temp"), downloaded.path.parent)
        val bytes = Files.readAllBytes(downloaded.path)
        assertTrue(bytes.size >= 1_024)
        assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), bytes.copyOfRange(0, 4))
        assertEquals(bytes.size.toLong(), context.imageEntity.size)
        assertEquals(bytes.size.toLong(), context.imageEntity.downloaded)
    }

    @Test
    fun `invalid and zero sizes fall back to bounded payloads`() {
        val speedService = DownloadSpeedService(EventBus)
        val host = FakeHost(downloadSpeedServiceDependency = speedService)

        val zero = host.downloadInternal(context("fake://cdn/zero.png?kb=0"))
        val invalid = host.downloadInternal(context("fake://cdn/invalid.png?kb=not-a-number"))

        assertTrue(Files.size(zero.path) >= 1_024)
        assertTrue(Files.size(zero.path) < 50 * 1_024)
        assertTrue(Files.size(invalid.path) >= 50 * 1_024)
    }

    @Test
    fun `small payloads skip png padding when no room for a comment chunk`() {
        val speedService = DownloadSpeedService(EventBus)
        val host = FakeHost(downloadSpeedServiceDependency = speedService)
        val padPng = FakeHost::class.java.getDeclaredMethod("padPng", ByteArray::class.java, Int::class.javaPrimitiveType).apply {
            isAccessible = true
        }
        val base = byteArrayOf(1, 2, 3)

        val padded = padPng.invoke(host, base, base.size + 12 + 7) as ByteArray

        assertArrayEquals(base, padded)
    }

    private fun context(url: String) = ImageDownloadRunnable.Context(
        ImageEntity(url = url, thumbUrl = "", host = 16, index = 0, postEntityId = 1),
        Settings(systemSettings = SystemSettings(tempPath = tempDir.resolve("temp").toString())),
        object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) = Unit
            override fun onProgress(image: ImageEntity) = Unit
            override fun onFinished(image: ImageEntity) = Unit
        },
    )
}
