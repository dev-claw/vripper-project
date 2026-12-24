package me.vripper.host

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ImageMimeTypeTest {

    @Test
    fun `uses uppercase extension by default`() {
        ImageMimeType.entries.forEach { type ->
            assertEquals(type.defaultExtension, type.extension(false))
        }
    }

    @Test
    fun `uses lowercase extension when requested`() {
        val expected = mapOf(
            ImageMimeType.IMAGE_BMP to "bmp",
            ImageMimeType.IMAGE_GIF to "gif",
            ImageMimeType.IMAGE_JPEG to "jpg",
            ImageMimeType.IMAGE_PNG to "png",
            ImageMimeType.IMAGE_WEBP to "webp",
            ImageMimeType.IMAGE_SVG to "svg",
        )
        assertEquals(ImageMimeType.entries.toSet(), expected.keys)
        expected.forEach { (type, extension) ->
            assertEquals(extension, type.extension(true))
        }
    }
}
