package me.vripper.services

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class KeyedLockTest {

    @Test
    fun `post mutation lock is reentrant and serializes the same post`() = runBlocking {
        val lock = PostMutationLock()
        val enteredFirst = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val firstFinished = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()

        val first = launch(Dispatchers.Default) {
            lock.withLock(42L) {
                lock.withLock(42L) {
                    val now = active.incrementAndGet()
                    maxActive.updateAndGet { maxOf(it, now) }
                    enteredFirst.countDown()
                    assertTrue(releaseFirst.await(2, TimeUnit.SECONDS))
                    active.decrementAndGet()
                }
            }
            firstFinished.complete(Unit)
        }

        withTimeout(1_000) { while (enteredFirst.count > 0L) delay(5) }
        val second = launch(Dispatchers.Default) {
            lock.withLock(42L) {
                val now = active.incrementAndGet()
                maxActive.updateAndGet { maxOf(it, now) }
                secondEntered.complete(Unit)
                active.decrementAndGet()
            }
        }
        delay(50)
        assertFalse(secondEntered.isCompleted)
        assertEquals(1, active.get())

        releaseFirst.countDown()
        withTimeout(1_000) { firstFinished.await() }
        withTimeout(1_000) { secondEntered.await() }
        first.join()
        second.join()
        assertEquals(1, maxActive.get())
    }

    @Test
    fun `scoped gate allows different keys concurrently`() = runBlocking {
        val gate = ScopedGate<String>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()

        val first = launch {
            gate.withShared("post-1") {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        withTimeout(1_000) { firstEntered.await() }

        val second = launch {
            gate.withShared("post-2") {
                secondEntered.complete(Unit)
            }
        }
        withTimeout(1_000) { secondEntered.await() }
        releaseFirst.complete(Unit)
        first.join()
        second.join()
    }

    @Test
    fun `scoped gate serializes the same key`() = runBlocking {
        val gate = ScopedGate<String>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()

        val first = launch {
            gate.withShared("same") {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        withTimeout(1_000) { firstEntered.await() }

        val second = launch {
            gate.withShared("same") {
                secondEntered.complete(Unit)
            }
        }
        delay(50)
        assertFalse(secondEntered.isCompleted)
        releaseFirst.complete(Unit)
        withTimeout(1_000) { secondEntered.await() }
        first.join()
        second.join()
    }

    @Test
    fun `exclusive operation waits for shared and blocks new shared work`() = runBlocking {
        val gate = ScopedGate<String>()
        val sharedEntered = CompletableDeferred<Unit>()
        val releaseShared = CompletableDeferred<Unit>()
        val exclusiveEntered = CompletableDeferred<Unit>()
        val releaseExclusive = CompletableDeferred<Unit>()
        val laterSharedEntered = CompletableDeferred<Unit>()

        val shared = launch {
            gate.withShared("post-1") {
                sharedEntered.complete(Unit)
                releaseShared.await()
            }
        }
        withTimeout(1_000) { sharedEntered.await() }

        val exclusive = launch {
            gate.withExclusive {
                exclusiveEntered.complete(Unit)
                releaseExclusive.await()
            }
        }
        delay(50)
        assertFalse(exclusiveEntered.isCompleted)

        val laterShared = launch {
            gate.withShared("post-2") {
                laterSharedEntered.complete(Unit)
            }
        }
        delay(50)
        assertTrue(withTimeoutOrNull(100) { laterSharedEntered.await() } == null)

        releaseShared.complete(Unit)
        withTimeout(1_000) { exclusiveEntered.await() }
        assertFalse(laterSharedEntered.isCompleted)

        releaseExclusive.complete(Unit)
        withTimeout(1_000) { laterSharedEntered.await() }
        shared.join()
        exclusive.join()
        laterShared.join()
    }
}
