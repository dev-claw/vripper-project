package me.vripper.services

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * Per-key reentrant lock used by synchronous post mutation paths. Entries are reference
 * counted and removed once no thread holds or waits for the key, avoiding both the
 * `String.intern()` global table and an unbounded map of locks in huge libraries.
 */
internal class KeyedReentrantLock<K : Any> {
    private class Entry {
        val lock = ReentrantLock()
        var users = 0
    }

    private val entries = ConcurrentHashMap<K, Entry>()

    fun <T> withLock(key: K, block: () -> T): T {
        val entry = entries.compute(key) { _, existing ->
            val value = existing ?: Entry()
            value.users++
            value
        }!!
        try {
            entry.lock.lock()
            try {
                return block()
            } finally {
                entry.lock.unlock()
            }
        } finally {
            entries.computeIfPresent(key) { _, existing ->
                if (existing === entry) {
                    existing.users--
                    if (existing.users == 0) null else existing
                } else {
                    existing
                }
            }
        }
    }
}

/**
 * Shared per-post lock for automation and post-editing mutations. Both
 * [PostActionService] and [RenameTask] use the same instance so a rename cannot
 * interleave with automation moving or zipping the same post.
 */
internal class PostMutationLock {
    private val locks = KeyedReentrantLock<Long>()

    fun <T> withLock(postEntityId: Long, block: () -> T): T =
        locks.withLock(postEntityId, block)

    companion object {
        val shared = PostMutationLock()
    }
}

/**
 * Suspending keyed mutex for endpoint operations that must be serialized per key
 * (for example concurrent thread grabs) without blocking unrelated keys.
 */
internal class KeyedMutex<K : Any> {
    private class Entry {
        val mutex = Mutex()
        var users = 0
    }

    private val entries = ConcurrentHashMap<K, Entry>()

    suspend fun <T> withLock(key: K, block: suspend () -> T): T {
        val entry = entries.compute(key) { _, existing ->
            val value = existing ?: Entry()
            value.users++
            value
        }!!
        try {
            entry.mutex.lock()
            try {
                return block()
            } finally {
                entry.mutex.unlock()
            }
        } finally {
            entries.computeIfPresent(key) { _, existing ->
                if (existing === entry) {
                    existing.users--
                    if (existing.users == 0) null else existing
                } else {
                    existing
                }
            }
        }
    }
}

/**
 * Coroutine operation gate that combines keyed shared access with exclusive global
 * operations. Different keys may execute concurrently; operations that touch the same key
 * are serialized; exclusive operations wait for all active shared operations and block new
 * ones until they finish. Used by the endpoint facade so unrelated posts/threads no longer
 * block on one global mutex while bulk operations keep their old serialization guarantee.
 */
internal class ScopedGate<K : Comparable<K>> {
    private class KeyLock {
        val mutex = Mutex()
        var users = 0
    }

    private class Held<K>(val key: K, val entry: KeyLock)

    private val stateLock = Any()
    private val keyLocks = HashMap<K, KeyLock>()
    private var activeShared = 0
    private var exclusive = false
    private var waitingExclusive = 0
    private var stateVersion = CompletableDeferred<Unit>()

    suspend fun <T> withShared(key: K, block: suspend () -> T): T =
        withShared(listOf(key), block)

    suspend fun <T> withShared(keys: Collection<K>, block: suspend () -> T): T {
        val sortedKeys = keys.distinct().sorted()
        if (sortedKeys.isEmpty()) return block()

        reserveShared()
        val held = ArrayList<Held<K>>(sortedKeys.size)
        try {
            for (key in sortedKeys) {
                val entry = synchronized(stateLock) {
                    keyLocks.getOrPut(key) { KeyLock() }.also { it.users++ }
                }
                try {
                    entry.mutex.lock()
                    held.add(Held(key, entry))
                } catch (e: Throwable) {
                    releaseKeyEntry(key, entry)
                    throw e
                }
            }
            return block()
        } finally {
            for (index in held.indices.reversed()) {
                val item = held[index]
                item.entry.mutex.unlock()
                releaseKeyEntry(item.key, item.entry)
            }
            releaseShared()
        }
    }

    suspend fun <T> withExclusive(block: suspend () -> T): T {
        var acquired = false
        synchronized(stateLock) { waitingExclusive++ }
        try {
            while (true) {
                val wait = synchronized(stateLock) {
                    if (!exclusive && activeShared == 0) {
                        waitingExclusive--
                        exclusive = true
                        acquired = true
                        null
                    } else {
                        stateVersion
                    }
                }
                if (wait == null) break
                wait.await()
            }
            return block()
        } finally {
            synchronized(stateLock) {
                if (acquired) {
                    exclusive = false
                } else {
                    waitingExclusive--
                }
                signalStateChangeLocked()
            }
        }
    }

    private suspend fun reserveShared() {
        while (true) {
            var acquired = false
            val wait = synchronized(stateLock) {
                if (!exclusive && waitingExclusive == 0) {
                    activeShared++
                    acquired = true
                    null
                } else {
                    stateVersion
                }
            }
            if (acquired) return
            wait!!.await()
        }
    }

    private fun releaseShared() {
        synchronized(stateLock) {
            activeShared--
            if (activeShared == 0) {
                signalStateChangeLocked()
            }
        }
    }

    private fun releaseKeyEntry(key: K, entry: KeyLock) {
        synchronized(stateLock) {
            entry.users--
            if (entry.users == 0 && keyLocks[key] === entry) {
                keyLocks.remove(key)
            }
        }
    }

    private fun signalStateChangeLocked() {
        val previous = stateVersion
        stateVersion = CompletableDeferred()
        previous.complete(Unit)
    }
}
