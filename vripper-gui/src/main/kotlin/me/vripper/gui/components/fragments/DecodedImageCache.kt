package me.vripper.gui.components.fragments

import javafx.scene.image.Image

/**
 * Per-viewer LRU map of decoded frames. Memory accounting and eviction are
 * delegated to the process-wide [DecodedCacheBudget], so all open viewers share
 * one limit instead of each getting a private budget. All access is serialized
 * on the budget's lock.
 */
internal class DecodedImageCache {

    private class Frame(
        val image: Image,
        val scale: Double,
        val bytes: Long,
        var lastAccess: Long,
    )

    data class Stats(val frames: Int, val bytes: Long, val limitBytes: Long)

    private val frames = LinkedHashMap<Int, Frame>(16, 0.75f, true)
    private var totalBytes = 0L

    // The index currently on screen; never evicted so the displayed image
    // cannot be dropped by a background preload.
    private var pinned = -1

    // Set once the owning viewer closes; late decodes must not repopulate it.
    private var disposed = false

    init {
        DecodedCacheBudget.register(this)
    }

    fun stats(): Stats = DecodedCacheBudget.withLock {
        Stats(frames.size, totalBytes, DecodedCacheBudget.limitBytesLocked())
    }

    fun pin(index: Int) = DecodedCacheBudget.withLock {
        pinned = index
    }

    fun get(index: Int): Image? = DecodedCacheBudget.withLock {
        frames[index]?.let { frame ->
            frame.lastAccess = DecodedCacheBudget.nextAccessLocked()
            frame.image
        }
    }

    fun scaleOf(index: Int): Double = DecodedCacheBudget.withLock {
        frames[index]?.scale ?: 0.0
    }

    fun contains(index: Int): Boolean = DecodedCacheBudget.withLock {
        frames.containsKey(index)
    }

    fun put(index: Int, image: Image, scale: Double) = DecodedCacheBudget.withLock {
        if (disposed) {
            return@withLock
        }
        val bytes = image.width.toLong() * image.height.toLong() * 4L
        val previous = frames.put(
            index,
            Frame(image, scale, bytes, DecodedCacheBudget.nextAccessLocked()),
        )
        if (previous != null) {
            totalBytes -= previous.bytes
        }
        totalBytes += bytes
        DecodedCacheBudget.evictLocked()
    }

    fun remove(index: Int) = DecodedCacheBudget.withLock {
        frames.remove(index)?.let { totalBytes -= it.bytes }
    }

    fun clear() = DecodedCacheBudget.withLock {
        clearLocked()
    }

    /** Clears and unregisters this cache; call when the owning viewer closes. */
    fun dispose() {
        DecodedCacheBudget.withLock {
            clearLocked()
            disposed = true
        }
        DecodedCacheBudget.unregister(this)
    }

    private fun clearLocked() {
        frames.clear()
        totalBytes = 0L
        pinned = -1
    }

    // ---- called by DecodedCacheBudget with its lock held -------------------

    fun bytesLocked(): Long = totalBytes

    /**
     * Access stamp of the least-recently-used frame that may be evicted, or
     * null when this cache has nothing to give (only its last frame remains).
     */
    fun oldestEvictableAccessLocked(): Long? {
        if (frames.size <= 1) return null
        var oldest: Long? = null
        for ((key, frame) in frames) {
            if (key == pinned) continue
            val current = oldest
            if (current == null || frame.lastAccess < current) {
                oldest = frame.lastAccess
            }
        }
        return oldest
    }

    /** Evicts this cache's least-recently-used evictable frame. */
    fun evictLruLocked(): Boolean {
        if (frames.size <= 1) return false
        var victimKey: Int? = null
        var victimAccess = Long.MAX_VALUE
        for ((key, frame) in frames) {
            if (key == pinned) continue
            if (frame.lastAccess < victimAccess) {
                victimKey = key
                victimAccess = frame.lastAccess
            }
        }
        val key = victimKey ?: return false
        val removed = frames.remove(key) ?: return false
        totalBytes -= removed.bytes
        return true
    }
}
