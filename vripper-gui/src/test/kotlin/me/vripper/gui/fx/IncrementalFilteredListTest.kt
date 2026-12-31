package me.vripper.gui.fx

import javafx.collections.FXCollections
import javafx.collections.ListChangeListener
import javafx.collections.ObservableListBase
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class IncrementalFilteredListTest {

    private class Item(val id: Int, var keep: Boolean) {
        override fun toString(): String = "Item($id,$keep)"
    }

    private fun changes(list: IncrementalFilteredList<Item>): MutableList<String> {
        val events = mutableListOf<String>()
        list.addListener(ListChangeListener { change ->
            while (change.next()) {
                val kind = when {
                    change.wasPermutated() -> "perm"
                    change.wasUpdated() -> "update"
                    change.wasAdded() && change.wasRemoved() -> "replace"
                    change.wasAdded() -> "add"
                    else -> "remove"
                }
                events += "$kind:${change.from}-${change.to}:${change.removed.map { it.id }}"
            }
        })
        return events
    }

    @Test
    fun `initial view applies predicate and keeps source order`() {
        val source = FXCollections.observableArrayList(
            Item(1, true),
            Item(2, false),
            Item(3, true),
        )
        val list = IncrementalFilteredList(source) { it.keep }

        assertEquals(listOf(1, 3), list.map { it.id })
        assertEquals(2, list.getSourceIndex(1))
        assertEquals(1, list.getViewIndex(2))
        assertEquals(-2, list.getViewIndex(1))
    }

    @Test
    fun `source mutations update the view incrementally`() {
        val source = FXCollections.observableArrayList(
            Item(1, true),
            Item(2, false),
            Item(3, true),
        )
        val list = IncrementalFilteredList(source) { it.keep }
        val events = changes(list)

        source.add(Item(4, true))
        assertEquals(listOf(1, 3, 4), list.map { it.id })
        assertEquals(listOf("add:2-3:[]"), events)

        source.add(1, Item(5, true))
        assertEquals(listOf(1, 5, 3, 4), list.map { it.id })
        assertEquals("add:1-2:[]", events.last())

        source.removeAt(1) // removes 5 again
        assertEquals(listOf(1, 3, 4), list.map { it.id })
        assertEquals("remove:1-1:[5]", events.last())

        source[0] = Item(6, false)
        assertEquals(listOf(3, 4), list.map { it.id })
    }

    @Test
    fun `refreshItem inserts, removes and keeps positions without touching other rows`() {
        val source = FXCollections.observableArrayList(
            Item(1, false),
            Item(2, true),
            Item(3, false),
            Item(4, true),
        )
        val list = IncrementalFilteredList(source) { it.keep }
        val events = changes(list)
        assertEquals(listOf(2, 4), list.map { it.id })

        source[2].keep = true
        assertTrue(list.refreshItem(source[2]))
        assertEquals(listOf(2, 3, 4), list.map { it.id })
        assertEquals(listOf("add:1-2:[]"), events)

        events.clear()
        source[1].keep = false
        assertTrue(list.refreshItem(source[1]))
        assertEquals(listOf(3, 4), list.map { it.id })
        assertEquals(listOf("remove:0-0:[2]"), events)

        events.clear()
        source[2].keep = true
        assertFalse(list.refreshItem(source[2]))
        assertEquals(listOf(3, 4), list.map { it.id })
        assertTrue(events.isEmpty())

        events.clear()
        source[0].keep = false
        assertFalse(list.refreshItem(source[0]))
        assertTrue(events.isEmpty())
    }

    @Test
    fun `setPredicate rebuilds the whole view once`() {
        val source = FXCollections.observableArrayList(
            Item(1, true),
            Item(2, false),
            Item(3, true),
        )
        val list = IncrementalFilteredList(source) { it.keep }
        val events = changes(list)

        list.setPredicate { !it.keep }

        assertEquals(listOf(2), list.map { it.id })
        assertEquals(listOf("replace:0-1:[1, 3]"), events)
    }

    @Test
    fun `sorted list stays ordered across refreshes and source updates`() {
        val source = FXCollections.observableArrayList(
            Item(3, true),
            Item(1, true),
            Item(2, false),
        )
        val sorted = SortedFilteredList(source, initialPredicate = { it.keep })
        sorted.sortedItems.comparator = Comparator { left, right -> left.id.compareTo(right.id) }
        assertEquals(listOf(1, 3), sorted.map { it.id })

        source[2].keep = true
        assertTrue(sorted.refreshItem(source[2]))
        assertEquals(listOf(1, 2, 3), sorted.map { it.id })

        source[1].keep = false
        assertTrue(sorted.refreshItem(source[1]))
        assertEquals(listOf(2, 3), sorted.map { it.id })

        source.add(Item(4, true))
        assertEquals(listOf(2, 3, 4), sorted.map { it.id })
    }

    @Test
    fun `bulk source replacement and clear update the view`() {
        val source = FXCollections.observableArrayList(
            Item(1, true),
            Item(2, false),
            Item(3, true),
        )
        val list = IncrementalFilteredList(source) { it.keep }
        val events = changes(list)

        source.setAll(Item(4, true), Item(5, true))
        assertEquals(listOf(4, 5), list.map { it.id })
        assertTrue(events.isNotEmpty())

        events.clear()
        source.clear()
        assertTrue(list.isEmpty())
        assertTrue(events.isNotEmpty())
    }

    @Test
    fun `source update changes visibility without a predicate reset`() {
        val first = Item(1, true)
        val second = Item(2, true)
        val source = PermutableList<Item>().apply { appendAll(first, second) }
        val list = IncrementalFilteredList(source) { it.keep }
        assertEquals(listOf(1, 2), list.map { it.id })

        first.keep = false
        source.fireUpdate(0)
        assertEquals(listOf(2), list.map { it.id })

        second.keep = false
        source.fireUpdate(1)
        assertTrue(list.isEmpty())

        first.keep = true
        source.fireUpdate(0)
        assertEquals(listOf(1), list.map { it.id })
    }

    @Test
    fun `source permutation reorders visible items`() {
        val source = PermutableList<Item>()
        source.appendAll(Item(1, true), Item(2, false), Item(3, true), Item(4, true))
        val list = IncrementalFilteredList(source) { it.keep }
        assertEquals(listOf(1, 3, 4), list.map { it.id })

        // Move source index 2 (item 3) to the front.
        source.permute(intArrayOf(1, 2, 0, 3))

        assertEquals(listOf(3, 1, 4), list.map { it.id })
    }

    @Test
    fun `removing filtered-out middle items keeps the view consistent`() {
        val source = FXCollections.observableArrayList(
            Item(1, true),
            Item(2, false),
            Item(3, true),
            Item(4, false),
            Item(5, true),
        )
        val list = IncrementalFilteredList(source) { it.keep }
        assertEquals(listOf(1, 3, 5), list.map { it.id })

        // Remove a hidden item in the middle: visible rows must not move.
        source.removeAt(1)
        assertEquals(listOf(1, 3, 5), list.map { it.id })

        // Remove a visible item that now sits at source index 1.
        source.removeAt(1)
        assertEquals(listOf(1, 5), list.map { it.id })

        // Bulk remove a mix of visible and hidden items.
        source.removeAll(listOf(source[0]))
        assertEquals(listOf(5), list.map { it.id })
    }

    @Test
    fun `random mutations and refreshes stay consistent with filtering the source`() {
        val random = java.util.Random(20261230L)
        val source = FXCollections.observableArrayList<Item>()
        val list = IncrementalFilteredList(source) { it.keep }
        var nextId = 1

        fun check() {
            val expected = source.filter { it.keep }.map { it.id }
            assertEquals(expected, list.map { it.id })
            // Every exposed view index must map back to the matching source item.
            for (viewIndex in 0 until list.size) {
                val sourceIndex = list.getSourceIndex(viewIndex)
                assertEquals(source[sourceIndex], list[viewIndex])
                assertEquals(viewIndex, list.getViewIndex(sourceIndex))
            }
        }

        repeat(2000) { step ->
            when (random.nextInt(10)) {
                0, 1, 2 -> {
                    // Add one or more items, some hidden.
                    val batch = List(random.nextInt(1, 4)) {
                        Item(nextId++, random.nextBoolean())
                    }
                    source.addAll(batch)
                }

                3, 4 -> if (source.isNotEmpty()) {
                    val index = random.nextInt(source.size)
                    source.removeAt(index)
                }

                5, 6 -> if (source.isNotEmpty()) {
                    val item = source[random.nextInt(source.size)]
                    item.keep = !item.keep
                    list.refreshItem(item)
                }

                7 -> if (source.isNotEmpty()) {
                    val victims = source.shuffled(random).take(random.nextInt(1, 3))
                    source.removeAll(victims.toSet())
                }

                8 -> {
                    // Bulk replace with a fresh mixed list.
                    source.setAll(List(random.nextInt(0, 8)) {
                        Item(nextId++, random.nextBoolean())
                    })
                }

                else -> if (source.isNotEmpty()) {
                    source.clear()
                }
            }
            check()
        }
    }

    private class PermutableList<T> : ObservableListBase<T>() {
        private val data = ArrayList<T>()

        override val size: Int get() = data.size

        override fun get(index: Int): T = data[index]

        fun appendAll(vararg values: T) {
            beginChange()
            val from = data.size
            values.forEach { data += it }
            nextAdd(from, data.size)
            endChange()
        }

        fun fireUpdate(index: Int) {
            beginChange()
            nextUpdate(index)
            endChange()
        }

        /** [permutation] maps old index -> new index. */
        fun permute(permutation: IntArray) {
            beginChange()
            val copy = data.toList()
            for (oldIndex in copy.indices) {
                data[permutation[oldIndex]] = copy[oldIndex]
            }
            nextPermutation(0, data.size, permutation)
            endChange()
        }
    }
}
