package me.vripper.host

import me.vripper.services.HTTPService
import me.vripper.services.DownloadSpeedService
import me.vripper.services.download.ImageDownloadRunnable
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32
import javax.imageio.ImageIO
import kotlin.math.sqrt

/**
 * Self-contained host for benchmark runs. Image URLs carry the desired payload
 * size, and the payload is generated once and served from memory. No network or
 * external process is involved.
 */
internal class FakeHost(
    httpServiceDependency: HTTPService? = null,
    downloadSpeedServiceDependency: DownloadSpeedService? = null,
) : Host("fake", listOf("fake://"), 16, httpServiceDependency, downloadSpeedServiceDependency) {

    companion object {
        private const val DEFAULT_IMAGE_KB = 50
        private const val MAX_IMAGE_KB = 100_000
        private val payloads = ConcurrentHashMap<Int, ByteArray>()
        private val imageSizePattern = Regex("""[?&]kb=(\d+)""")
    }

    override fun resolve(
        context: ImageDownloadRunnable.Context
    ): Pair<String, String> = Pair(getDefaultImageName(context.imageEntity.url), context.imageEntity.url)

    override fun downloadInternal(context: ImageDownloadRunnable.Context): DownloadedImage {
        val imageKb = imageSizePattern.find(context.imageEntity.url)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
            ?.coerceIn(1, MAX_IMAGE_KB)
            ?: DEFAULT_IMAGE_KB
        val payload = payloads.computeIfAbsent(imageKb) { buildPng(it * 1024) }
        return saveEmbeddedPayload(context, payload, ImageMimeType.IMAGE_PNG)
    }

    private fun buildPng(targetSize: Int): ByteArray {
        val base = buildBaseImage(targetSize)
        return if (base.size >= targetSize) base else padPng(base, targetSize)
    }

    private fun buildBaseImage(targetSize: Int): ByteArray {
        val dimension = sqrt(targetSize / 3.0).toInt().coerceIn(1, 512)
        val image = BufferedImage(dimension, dimension, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until dimension) {
            for (x in 0 until dimension) {
                val red = x * 255 / dimension
                val green = y * 255 / dimension
                val blue = (x + y) * 255 / (dimension * 2)
                image.setRGB(x, y, (red shl 16) or (green shl 8) or blue)
            }
        }
        return ByteArrayOutputStream().use { output ->
            ImageIO.write(image, "png", output)
            output.toByteArray()
        }
    }

    private fun padPng(base: ByteArray, targetSize: Int): ByteArray {
        val keyword = "Comment".toByteArray(Charsets.ISO_8859_1)
        val dataSize = targetSize - base.size - 12
        if (dataSize <= keyword.size) {
            return base
        }
        val data = ByteArray(dataSize)
        keyword.copyInto(data)
        data[keyword.size] = 0
        for (index in keyword.size + 1 until data.size) {
            data[index] = ('a'.code + index % 26).toByte()
        }
        val type = "tEXt".toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply {
            update(type)
            update(data)
        }.value.toInt()

        val output = ByteArrayOutputStream(targetSize)
        output.write(base, 0, 8)
        var offset = 8
        while (offset < base.size) {
            val length = readInt(base, offset)
            val chunkEnd = offset + 12 + length
            val chunkType = String(base, offset + 4, 4, Charsets.US_ASCII)
            if (chunkType == "IEND") {
                output.writeInt(data.size)
                output.write(type)
                output.write(data)
                output.writeInt(crc)
            }
            output.write(base, offset, chunkEnd - offset)
            offset = chunkEnd
        }
        return output.toByteArray()
    }

    private fun readInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun ByteArrayOutputStream.writeInt(value: Int) {
        write(value ushr 24)
        write(value ushr 16)
        write(value ushr 8)
        write(value)
    }
}
