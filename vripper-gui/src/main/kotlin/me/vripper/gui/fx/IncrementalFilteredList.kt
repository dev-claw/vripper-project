package me.vripper.gui.fx

import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.collections.transformation.TransformationList
import java.util.IdentityHashMap
import java.util.Objects

/**
 * A filtered view over [source] that supports re-evaluating the predicate for a
 * single item via [refreshItem] without rebuilding the whole view.
 *
 * This is used instead of a full predicate reset (as JavaFX [FilteredList]
 * does) when an in-place item mutation may have changed whether that item is
 * visible. A full [setPredicate] still rebuilds the view in O(N), which is
 * expected for user-driven filter/search changes.
 *
 * The visible mapping is kept as source indices in ascending source order, so
 * [getSourceIndex] is O(1) and membership lookups are O(log N).
 */
class IncrementalFilteredList<E>(
    source: ObservableList<E>,
    initialPredicate: (E) -> Boolean = { true },
) : TransformationList<E, E>(source) {

    private var predicate: (E) -> Boolean = initialPredicate
    private var filtered = IntArray(source.size * 3 / 2 + 1)
    private var count = 0
    private val sourceIndexes = IdentityHashMap<E, Int>()

    init {
        rebuildSourceIndexes()
        refilter()
    }

    private val src: ObservableList<out E>
        get() = getSource()

    override val size: Int
        get() = count

    override fun get(index: Int): E {
        if (index < 0 || index >= count) throw IndexOutOfBoundsException("Index $index out of bounds for size $count")
        return src[filtered[index]]
    }

    override fun getSourceIndex(index: Int): Int {
        Objects.checkIndex(index, count)
        return filtered[index]
    }

    override fun getViewIndex(index: Int): Int {
        Objects.checkIndex(index, src.size)
        return java.util.Arrays.binarySearch(filtered, 0, count, index)
    }

    /** Re-evaluates [item] against the current predicate. Returns true when visibility changed. */
    fun refreshItem(item: E): Boolean {
        val sourceIndex = sourceIndexOf(item) ?: return false
        val viewIndex = java.util.Arrays.binarySearch(filtered, 0, count, sourceIndex)
        val matches = predicate(item)
        if (matches) {
            if (viewIndex >= 0) return false
            val insertionPoint = -viewIndex - 1
            beginChange()
            ensureCapacity(count + 1)
            if (insertionPoint < count) {
                System.arraycopy(filtered, insertionPoint, filtered, insertionPoint + 1, count - insertionPoint)
            }
            filtered[insertionPoint] = sourceIndex
            count++
            nextAdd(insertionPoint, insertionPoint + 1)
            endChange()
            return true
        }
        if (viewIndex < 0) return false
        beginChange()
        val tail = count - viewIndex - 1
        if (tail > 0) {
            System.arraycopy(filtered, viewIndex + 1, filtered, viewIndex, tail)
        }
        count--
        nextRemove(viewIndex, item)
        endChange()
        return true
    }

    /** Replaces the predicate and rebuilds the whole view in one change. */
    fun setPredicate(newPredicate: (E) -> Boolean) {
        predicate = newPredicate
        rebuildSourceIndexes()
        refilter()
    }

    private fun sourceIndexOf(item: E): Int? {
        sourceIndexes[item]?.let { return it }
        for (i in 0 until src.size) {
            if (src[i] === item) {
                sourceIndexes[item] = i
                return i
            }
        }
        return null
    }

    private fun rebuildSourceIndexes() {
        sourceIndexes.clear()
        val list = src
        for (i in 0 until list.size) {
            sourceIndexes[list[i]] = i
        }
    }

    private fun ensureCapacity(capacity: Int) {
        if (filtered.size < capacity) {
            filtered = filtered.copyOf(capacity * 3 / 2 + 1)
        }
    }

    private fun findInsertionPoint(sourceIndex: Int): Int {
        val position = java.util.Arrays.binarySearch(filtered, 0, count, sourceIndex)
        return if (position < 0) -position - 1 else position
    }

    private fun shiftIndices(from: Int, delta: Int) {
        for (i in from until count) {
            filtered[i] += delta
        }
    }

    private fun refilter() {
        ensureCapacity(src.size)
        val previous = if (hasListeners()) ArrayList(this) else null
        count = 0
        val list = src
        for (i in 0 until list.size) {
            if (predicate(list[i])) {
                filtered[count++] = i
            }
        }
        if (previous != null) {
            beginChange()
            if (previous.isNotEmpty()) nextRemove(0, previous)
            if (count > 0) nextAdd(0, count)
            endChange()
        }
    }

    override fun sourceChanged(c: ListChangeListener.Change<out E>) {
        ensureCapacity(src.size)
        beginChange()
        try {
            while (c.next()) {
                when {
                    c.wasPermutated() -> permute(c)
                    c.wasUpdated() -> applyUpdate(c)
                    else -> applyAddRemove(c)
                }
            }
        } finally {
            rebuildSourceIndexes()
            endChange()
        }
    }

    private fun permute(c: ListChangeListener.Change<out E>) {
        val from = findInsertionPoint(c.from)
        val to = findInsertionPoint(c.to)
        if (to <= from) return
        val length = to - from
        val mapped = IntArray(length) { c.getPermutation(filtered[from + it]) }
        val order = (0 until length).sortedBy { mapped[it] }
        val permutation = IntArray(length)
        order.forEachIndexed { newPosition, oldPosition ->
            filtered[from + newPosition] = mapped[oldPosition]
            permutation[oldPosition] = newPosition
        }
        nextPermutation(from, to, permutation)
    }

    private fun applyAddRemove(c: ListChangeListener.Change<out E>) {
        val from = findInsertionPoint(c.from)
        val to = findInsertionPoint(c.from + c.removedSize)

        for (i in from until to) {
            nextRemove(from, c.removed[filtered[i] - c.from])
        }
        shiftIndices(to, c.addedSize - c.removedSize)

        var filteredPosition = from
        val iterator = src.listIterator(c.from)
        while (filteredPosition < to && iterator.nextIndex() < c.to) {
            if (predicate(iterator.next())) {
                filtered[filteredPosition] = iterator.previousIndex()
                nextAdd(filteredPosition, filteredPosition + 1)
                filteredPosition++
            }
        }

        if (filteredPosition < to) {
            val tail = count - to
            if (tail > 0) {
                System.arraycopy(filtered, to, filtered, filteredPosition, tail)
            }
            count -= to - filteredPosition
            return
        }

        while (iterator.nextIndex() < c.to) {
            if (predicate(iterator.next())) {
                ensureCapacity(count + 1)
                val tail = count - filteredPosition
                if (tail > 0) {
                    System.arraycopy(filtered, filteredPosition, filtered, filteredPosition + 1, tail)
                }
                filtered[filteredPosition] = iterator.previousIndex()
                count++
                nextAdd(filteredPosition, filteredPosition + 1)
                filteredPosition++
            }
        }
    }

    private fun applyUpdate(c: ListChangeListener.Change<out E>) {
        val sourceFrom = c.from
        val sourceTo = c.to
        val firstFiltered = findInsertionPoint(sourceFrom)
        var lastFiltered = findInsertionPoint(sourceTo)
        val iterator = src.listIterator(sourceFrom)
        var filteredPosition = firstFiltered
        var sourceIndex = sourceFrom
        while (filteredPosition < lastFiltered || sourceIndex < sourceTo) {
            val element = iterator.next()
            if (filteredPosition < count && filtered[filteredPosition] == sourceIndex) {
                if (!predicate(element)) {
                    nextRemove(filteredPosition, element)
                    val tail = count - filteredPosition - 1
                    if (tail > 0) {
                        System.arraycopy(filtered, filteredPosition + 1, filtered, filteredPosition, tail)
                    }
                    count--
                    lastFiltered--
                } else {
                    nextUpdate(filteredPosition)
                    filteredPosition++
                }
            } else if (predicate(element)) {
                nextAdd(filteredPosition, filteredPosition + 1)
                ensureCapacity(count + 1)
                val tail = count - filteredPosition
                if (tail > 0) {
                    System.arraycopy(filtered, filteredPosition, filtered, filteredPosition + 1, tail)
                }
                filtered[filteredPosition] = sourceIndex
                count++
                filteredPosition++
                lastFiltered++
            }
            sourceIndex++
        }
    }
}
