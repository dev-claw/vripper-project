package me.vripper.gui.components.fragments

import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.min

/**
 * Process-wide budget shared by every [DecodedImageCache] (one per open viewer
 * window). The configured value is never rewritten: the effective limit is
 * `min(configured, maxHeap / 4)` and applies to all windows together, so a new
 * viewer cannot double the memory the previous one was allowed to use.
 */
internal object DecodedCacheBudget {

    private const val MB = 1024L * 1024L

    private val lock = Any()
    // Weak keys so a viewer that closes without calling dispose() cannot be
    // pinned forever by the global registry.
    private val caches: MutableSet<DecodedImageCache> =
        Collections.newSetFromMap(WeakHashMap())

    private var limitBytes = 0L
    private var accessCounter = 0L

    /**
     * The limit that will actually be used for [configuredMb]. Values are not
     * clamped in the settings; only this effective computation caps them.
     */
    fun effectiveLimitBytes(configuredMb: Int): Long {
        val configured = configuredMb.coerceAtLeast(0).toLong() * MB
        val maxHeap = Runtime.getRuntime().maxMemory()
        return if (maxHeap == Long.MAX_VALUE) configured else min(configured, maxHeap / 4)
    }

    fun effectiveLimitMb(configuredMb: Int): Long = effectiveLimitBytes(configuredMb) / MB

    /** Applies a new configured value and evicts immediately if it shrank. */
    fun updateLimit(configuredMb: Int) = withLock {
        limitBytes = effectiveLimitBytes(configuredMb)
        evictLocked()
    }

    fun currentLimitBytes(): Long = withLock { limitBytes }

    fun register(cache: DecodedImageCache) = withLock {
        caches.add(cache)
    }

    fun unregister(cache: DecodedImageCache) = withLock {
        caches.remove(cache)
    }

    internal fun <T> withLock(block: () -> T): T = synchronized(lock) { block() }

    internal fun nextAccessLocked(): Long = ++accessCounter

    internal fun limitBytesLocked(): Long = limitBytes

    /**
     * Evicts the globally least-recently-used frame until the shared total fits
     * the limit. Each cache always keeps its last frame (and never drops the
     * pinned one), so an image larger than the whole budget can still be shown.
     */
    internal fun evictLocked() {
        while (totalBytesLocked() > limitBytes) {
            var victimCache: DecodedImageCache? = null
            var victimAccess = Long.MAX_VALUE
            for (cache in caches) {
                val access = cache.oldestEvictableAccessLocked() ?: continue
                if (access < victimAccess) {
                    victimAccess = access
                    victimCache = cache
                }
            }
            if (victimCache?.evictLruLocked() != true) {
                return
            }
        }
    }

    private fun totalBytesLocked(): Long = caches.sumOf { it.bytesLocked() }
}
