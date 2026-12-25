package me.vripper.services

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class KeyedLockTest {

    @Test
    fun `post mutation lock is reentrant and serializes the same post`() = runBlocking {
        val lock = PostMutationLock()
        val enteredFirst = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val firstFinished = CountDownLatch(1)
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)

        val first = thread(name = "mutation-lock-first") {
            lock.withLock(42L) {
                lock.withLock(42L) {
                    val now = active.incrementAndGet()
                    maxActive.updateAndGet { maxOf(it, now) }
                    enteredFirst.countDown()
                    assertTrue(releaseFirst.await(2, TimeUnit.SECONDS))
                    active.decrementAndGet()
                }
            }
            firstFinished.countDown()
        }

        withTimeout(2_000) { while (enteredFirst.count > 0L) delay(5) }
        val secondEntered = CountDownLatch(1)
        val secondAttempting = CountDownLatch(1)
        val secondThread = AtomicReference<Thread>()
        val second = thread(name = "mutation-lock-second") {
            secondThread.set(Thread.currentThread())
            secondAttempting.countDown()
            lock.withLock(42L) {
                val now = active.incrementAndGet()
                maxActive.updateAndGet { maxOf(it, now) }
                secondEntered.countDown()
                active.decrementAndGet()
            }
        }

        assertTrue(secondAttempting.await(2, TimeUnit.SECONDS))
        withTimeout(2_000) {
            while (secondThread.get()?.state != Thread.State.WAITING) delay(1)
        }
        assertEquals(1L, secondEntered.count)
        assertEquals(1, active.get())

        releaseFirst.countDown()
        assertTrue(firstFinished.await(2, TimeUnit.SECONDS))
        assertTrue(secondEntered.await(2, TimeUnit.SECONDS))
        first.join(2_000)
        second.join(2_000)
        assertFalse(first.isAlive)
        assertFalse(second.isAlive)
        assertEquals(1, maxActive.get())
    }

    @Test
    fun `scoped gate allows different keys concurrently`() = runBlocking {
        val gate = ScopedGate<String>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()

        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("post-1") {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        withTimeout(1_000) { firstEntered.await() }

        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("post-2") {
                secondEntered.complete(Unit)
            }
        }
        withTimeout(1_000) { secondEntered.await() }
        releaseFirst.complete(Unit)
        withTimeout(1_000) { joinAll(first, second) }
    }

    @Test
    fun `scoped gate serializes the same key`() = runBlocking {
        val gate = ScopedGate<String>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()

        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("same") {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        withTimeout(1_000) { firstEntered.await() }

        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("same") {
                secondEntered.complete(Unit)
            }
        }
        assertFalse(secondEntered.isCompleted)
        releaseFirst.complete(Unit)
        withTimeout(1_000) { secondEntered.await() }
        withTimeout(1_000) { joinAll(first, second) }
    }

    @Test
    fun `exclusive operation waits for shared and blocks new shared work`() = runBlocking {
        val gate = ScopedGate<String>()
        val sharedEntered = CompletableDeferred<Unit>()
        val releaseShared = CompletableDeferred<Unit>()
        val exclusiveEntered = CompletableDeferred<Unit>()
        val releaseExclusive = CompletableDeferred<Unit>()
        val laterSharedEntered = CompletableDeferred<Unit>()

        val shared = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("post-1") {
                sharedEntered.complete(Unit)
                releaseShared.await()
            }
        }
        withTimeout(1_000) { sharedEntered.await() }

        val exclusive = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withExclusive {
                exclusiveEntered.complete(Unit)
                releaseExclusive.await()
            }
        }
        assertFalse(exclusiveEntered.isCompleted)

        val laterShared = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("post-2") {
                laterSharedEntered.complete(Unit)
            }
        }
        assertFalse(laterSharedEntered.isCompleted)

        releaseShared.complete(Unit)
        withTimeout(1_000) { shared.join() }
        withTimeout(1_000) { exclusiveEntered.await() }
        assertFalse(laterSharedEntered.isCompleted)

        releaseExclusive.complete(Unit)
        withTimeout(1_000) { laterSharedEntered.await() }
        withTimeout(1_000) { joinAll(shared, exclusive, laterShared) }
    }

    @Test
    fun `keyed mutex serializes the same key and allows different keys`() = runBlocking {
        val mutex = KeyedMutex<String>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        val otherKeyEntered = CompletableDeferred<Unit>()

        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock("same") {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        withTimeout(1_000) { firstEntered.await() }

        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock("same") { secondEntered.complete(Unit) }
        }
        val other = launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock("other") { otherKeyEntered.complete(Unit) }
        }
        withTimeout(1_000) { otherKeyEntered.await() }
        assertFalse(secondEntered.isCompleted)

        releaseFirst.complete(Unit)
        withTimeout(1_000) { secondEntered.await() }
        withTimeout(1_000) { joinAll(first, second, other) }
        @Suppress("UNCHECKED_CAST")
        val entries = KeyedMutex::class.java.getDeclaredField("entries").let {
            it.isAccessible = true
            it.get(mutex) as Map<*, *>
        }
        assertTrue(entries.isEmpty())
    }

    @Test
    fun `keyed reentrant lock releases entries after exceptions and empty key lists pass through`() = runBlocking {
        val lock = KeyedReentrantLock<String>()
        val thrown = runCatching {
            lock.withLock("boom") { error("failure") }
        }
        assertTrue(thrown.isFailure)
        @Suppress("UNCHECKED_CAST")
        val entries = KeyedReentrantLock::class.java.getDeclaredField("entries").let {
            it.isAccessible = true
            it.get(lock) as Map<*, *>
        }
        assertTrue(entries.isEmpty())

        val gate = ScopedGate<String>()
        assertEquals("value", gate.withShared(emptyList()) { "value" })
    }

    @Test
    fun `keyed mutex cleans up when a waiter is cancelled`() = runBlocking {
        val mutex = KeyedMutex<String>()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock("key") {
                entered.complete(Unit)
                release.await()
            }
        }
        withTimeout(1_000) { entered.await() }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock("key") { "never" }
        }
        delay(20)
        waiter.cancelAndJoin()
        assertTrue(waiter.isCancelled)
        release.complete(Unit)
        withTimeout(1_000) { holder.join() }
        @Suppress("UNCHECKED_CAST")
        val entries = KeyedMutex::class.java.getDeclaredField("entries").let {
            it.isAccessible = true
            it.get(mutex) as Map<*, *>
        }
        assertTrue(entries.isEmpty())
        assertEquals("ok", mutex.withLock("key") { "ok" })
    }

    @Test
    fun `scoped gate cleans up a cancelled shared waiter`() = runBlocking {
        val gate = ScopedGate<String>()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("same") {
                entered.complete(Unit)
                release.await()
            }
        }
        withTimeout(1_000) { entered.await() }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("same") { "never" }
        }
        delay(20)
        waiter.cancelAndJoin()
        assertTrue(waiter.isCancelled)
        release.complete(Unit)
        withTimeout(1_000) { holder.join() }
        assertEquals("ok", gate.withShared("same") { "ok" })
    }

    @Test
    fun `scoped gate releases waiting exclusive state when cancelled`() = runBlocking {
        val gate = ScopedGate<String>()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val shared = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared("key") {
                entered.complete(Unit)
                release.await()
            }
        }
        withTimeout(1_000) { entered.await() }
        val exclusive = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withExclusive { error("should not run") }
        }
        delay(20)
        exclusive.cancelAndJoin()
        assertTrue(exclusive.isCancelled)
        release.complete(Unit)
        withTimeout(1_000) { shared.join() }
        assertEquals("exclusive", gate.withExclusive { "exclusive" })
    }

    @Test
    fun `scoped gate locks multiple keys in a stable order without deadlock`() = runBlocking {
        val gate = ScopedGate<String>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared(listOf("b", "a", "b")) {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        withTimeout(1_000) { firstEntered.await() }
        val secondEntered = CompletableDeferred<Unit>()
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.withShared(listOf("a", "b")) { secondEntered.complete(Unit) }
        }
        assertFalse(secondEntered.isCompleted)
        releaseFirst.complete(Unit)
        withTimeout(1_000) { secondEntered.await() }
        withTimeout(1_000) { joinAll(first, second) }
    }
}
