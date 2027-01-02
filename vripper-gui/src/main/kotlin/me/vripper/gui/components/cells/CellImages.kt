package me.vripper.gui.components.cells

import javafx.scene.image.Image
import kotlinx.coroutines.CancellationException
import me.vripper.gui.utils.ImageCacheManager
import java.io.ByteArrayInputStream

/**
 * Loads thumbnail bytes through the shared image cache, converting any
 * non-cancellation failure to an empty array so cells can show a placeholder.
 */
internal suspend fun fetchThumbnailBytes(cacheKey: String, url: String): ByteArray =
    try {
        ImageCacheManager.loadPreview(cacheKey, url)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ByteArray(0)
    }

/**
 * Decodes cached thumbnail bytes for table/picker cells. Empty or corrupt
 * payloads yield null so callers can show their placeholder instead of
 * throwing inside the image-loading coroutine.
 */
internal fun decodeThumbnail(bytes: ByteArray): Image? {
    if (bytes.isEmpty()) return null
    return runCatching { Image(ByteArrayInputStream(bytes)) }.getOrNull()
}
