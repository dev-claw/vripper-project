package me.vripper.gui.utils

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Collects updates that arrive while a UI task is still waiting to run and hands them to
 * [apply] together, in arrival order. At most one task is waiting in [schedule] at a time, so
 * a burst of updates costs one UI pass instead of one per update.
 */
internal class UpdateBatcher<T : Any>(
    private val schedule: (() -> Unit) -> Unit,
    private val apply: (List<T>) -> Unit,
) {
    private val pending = ConcurrentLinkedQueue<T>()
    private val scheduled = AtomicBoolean()

    fun add(update: T) {
        pending.add(update)
        if (scheduled.compareAndSet(false, true)) {
            schedule(::drain)
        }
    }

    private fun drain() {
        // Reset before polling: an update added from here on either lands in this batch or
        // schedules the next one, so it can never be left behind.
        scheduled.set(false)
        val batch = generateSequence(pending::poll).toList()
        if (batch.isNotEmpty()) {
            apply(batch)
        }
    }
}
