package me.vripper.host

import me.vripper.entities.ImageEntity
import me.vripper.exception.HostException
import me.vripper.model.Settings
import me.vripper.services.download.ImageDownloadReporter
import me.vripper.services.download.ImageDownloadRunnable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ImxHostResolveTest {

    private val host = ImxHost()

    @Test
    fun `resolves generation urls from all supported thumbnail formats`() {
        val cases = mapOf(
            "https://image.imx.to/u/t/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://imx.to/u/t/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://t.imx.to/t/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://imx.to/upload/small/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://i.imx.to/t/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
            "https://image.imx.to/u/i/abc.jpg" to "https://image.imx.to/u/i/abc.jpg",
        )

        cases.forEach { (thumbUrl, expectedImageUrl) ->
            val context = context(
                url = "http://imx.to/img-abc.jpg",
                thumbUrl = thumbUrl,
            )

            assertEquals("abc" to expectedImageUrl, host.resolve(context), "thumb url $thumbUrl")
        }
    }

    @Test
    fun `normalizes http and extracts title from thumbnail when original filename fetching is disabled`() {
        val context = context(
            url = "http://imx.to/i/abc",
            thumbUrl = "http://i.imx.to/t/abc.jpg",
        )

        assertEquals("abc" to "https://image.imx.to/u/i/abc.jpg", host.resolve(context))
    }

    @Test
    fun `rejects unsupported thumbnail formats`() {
        val context = context(
            url = "https://imx.to/i/abc",
            thumbUrl = "https://unsupported.example/abc.jpg",
        )

        assertThrows(HostException::class.java) {
            host.resolve(context)
        }
    }

    private fun context(url: String, thumbUrl: String) = ImageDownloadRunnable.Context(
        ImageEntity(url = url, thumbUrl = thumbUrl, host = 8, index = 0, postEntityId = 1),
        Settings(),
        object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) = Unit
            override fun onProgress(image: ImageEntity) = Unit
            override fun onFinished(image: ImageEntity) = Unit
        },
    )
}
