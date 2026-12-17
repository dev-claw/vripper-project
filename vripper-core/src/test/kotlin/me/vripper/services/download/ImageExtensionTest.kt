package me.vripper.services.download

import me.vripper.host.ImageMimeType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ImageExtensionTest {
    @Test
    fun `uppercase by default`() {
        assertEquals("JPG", ImageDownloadRunnable.extensionFor(ImageMimeType.IMAGE_JPEG, false))
        assertEquals("WEBP", ImageDownloadRunnable.extensionFor(ImageMimeType.IMAGE_WEBP, false))
    }

    @Test
    fun `lowercase when the setting is on, for every type`() {
        val expected = mapOf(
            ImageMimeType.IMAGE_BMP to "bmp",
            ImageMimeType.IMAGE_GIF to "gif",
            ImageMimeType.IMAGE_JPEG to "jpg",
            ImageMimeType.IMAGE_PNG to "png",
            ImageMimeType.IMAGE_WEBP to "webp",
            ImageMimeType.IMAGE_SVG to "svg",
        )
        assertEquals(ImageMimeType.entries.toSet(), expected.keys)
        expected.forEach { (type, ext) -> assertEquals(ext, ImageDownloadRunnable.extensionFor(type, true)) }
    }
}
