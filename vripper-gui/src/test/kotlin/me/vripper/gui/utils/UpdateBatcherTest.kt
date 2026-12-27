package me.vripper.gui.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class UpdateBatcherTest {

    private val uiTasks = ArrayDeque<() -> Unit>()
    private val batches = mutableListOf<List<Int>>()
    private val batcher = UpdateBatcher<Int>(uiTasks::addLast, batches::add)

    @Test
    fun `a burst of updates is applied once in arrival order`() {
        (1..500).forEach(batcher::add)

        assertEquals(1, uiTasks.size)
        uiTasks.removeFirst()()
        assertEquals(listOf((1..500).toList()), batches)
    }

    @Test
    fun `an update after a drain schedules a new batch`() {
        batcher.add(1)
        uiTasks.removeFirst()()
        batcher.add(2)
        uiTasks.removeFirst()()

        assertEquals(listOf(listOf(1), listOf(2)), batches)
    }

    @Test
    fun `no update is lost when added while batches are applied`() {
        val ui = Executors.newSingleThreadExecutor()
        val applied = mutableListOf<Int>()
        val concurrent = UpdateBatcher<Int>({ ui.execute(it) }, applied::addAll)

        val writers = (0 until 4).map { writer ->
            thread { repeat(10_000) { concurrent.add(writer * 10_000 + it) } }
        }
        writers.forEach(Thread::join)
        ui.shutdown()

        assertEquals(true, ui.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals((0 until 40_000).toList(), applied.sorted())
    }
}
