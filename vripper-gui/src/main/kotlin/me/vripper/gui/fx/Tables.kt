package me.vripper.gui.fx

import javafx.beans.value.ObservableValue
import javafx.collections.FXCollections
import javafx.collections.ListChangeListener
import javafx.collections.ObservableList
import javafx.collections.transformation.SortedList
import javafx.event.EventTarget
import javafx.scene.control.ListView
import javafx.scene.control.TableColumn
import javafx.scene.control.TableView
import javafx.util.Callback
import me.vripper.gui.utils.TableId
import me.vripper.gui.utils.TableLayouts
import java.util.IdentityHashMap
import kotlin.reflect.KProperty1

class SortedFilteredList<T>(
    val items: ObservableList<T> = FXCollections.observableArrayList(),
    initialPredicate: (T) -> Boolean = { true },
    val filteredItems: IncrementalFilteredList<T> = IncrementalFilteredList(items, initialPredicate),
    val sortedItems: SortedList<T> = SortedList(filteredItems),
) : ObservableList<T> by sortedItems {

    var predicate: ((T) -> Boolean)? = initialPredicate
        set(value) {
            field = value
            if (value != null) {
                filteredItems.setPredicate(value)
            }
        }

    /**
     * Re-evaluates a single item against the current predicate after an
     * in-place mutation whose fields affect the filter. Unrelated rows are
     * untouched; a change is emitted only when the item's visibility flips.
     */
    fun refreshItem(item: T): Boolean = filteredItems.refreshItem(item)

    fun bindTo(tableView: TableView<T>): SortedFilteredList<T> = apply {
        // The TableView must receive the actual SortedList, not this wrapper.
        // TableView only delegates sorting to its items when they are an
        // instance of SortedList. Otherwise it tries to sort the (read-only)
        // list itself on every header click, fails, and reverts the
        // sortOrder/sortType, which breaks column sorting entirely.
        tableView.items = sortedItems
        sortedItems.comparatorProperty().bind(tableView.comparatorProperty())
    }

    fun bindTo(listView: ListView<T>): SortedFilteredList<T> = apply {
        listView.items = this
    }
}

fun <T> EventTarget.tableview(
    items: ObservableList<T>? = null,
    op: TableView<T>.() -> Unit = {},
): TableView<T> {
    val tableView = TableView<T>()
    if (items != null) {
        if (items is SortedFilteredList<T>) {
            items.bindTo(tableView)
        } else {
            tableView.items = items
        }
    }
    addChildIfPossible(tableView)
    op(tableView)
    return tableView
}

fun <T> EventTarget.listview(
    values: ObservableList<T>? = null,
    op: ListView<T>.() -> Unit = {},
): ListView<T> {
    val listView = ListView<T>()
    if (values != null) {
        if (values is SortedFilteredList<T>) {
            values.bindTo(listView)
        } else {
            listView.items = values
        }
    }
    addChildIfPossible(listView)
    op(listView)
    return listView
}

/**
 * Adds a column whose visibility, width and order are persisted under a stable
 * [tableId]/[columnId] pair.
 */
fun <S, T> TableView<S>.persistedColumn(
    tableId: TableId,
    columnId: String,
    title: String,
    prop: KProperty1<S, ObservableValue<T>>,
    defaultWidth: Double,
    defaultVisible: Boolean = true,
    op: TableColumn<S, T>.() -> Unit = {},
): TableColumn<S, T> = persistedColumn(
    tableId = tableId,
    columnId = columnId,
    title = title,
    valueFactory = Callback { prop.call(it.value) },
    defaultWidth = defaultWidth,
    defaultVisible = defaultVisible,
    op = op,
)

/**
 * Adds a column whose visibility, width and order are persisted under a stable
 * [tableId]/[columnId] pair.
 */
fun <S, T> TableView<S>.persistedColumn(
    tableId: TableId,
    columnId: String,
    title: String,
    defaultWidth: Double,
    defaultVisible: Boolean = true,
    valueFactory: Callback<TableColumn.CellDataFeatures<S, T>, ObservableValue<T>>,
    op: TableColumn<S, T>.() -> Unit = {},
): TableColumn<S, T> {
    val state = persistedColumnsState(tableId)
    val column = TableColumn<S, T>(title)
    column.cellValueFactory = valueFactory
    state.columns[column] = PersistedColumnInfo(columnId, state.nextDeclarationIndex++)

    val wasRestoring = state.restoring
    state.restoring = true
    try {
        columns.add(column)
        op(column)
        restorePersistedColumnOrder(state)
    } finally {
        state.restoring = wasRestoring
    }

    val saved = TableLayouts.get(tableId, columnId)
    column.isVisible = saved?.visible ?: defaultVisible
    column.prefWidth = saved?.width ?: defaultWidth
    column.visibleProperty().addListener { _, _, visible ->
        TableLayouts.setVisible(tableId, columnId, visible)
    }
    column.widthProperty().addListener { _, _, width ->
        TableLayouts.setWidth(tableId, columnId, width.toDouble())
    }
    return column
}

private data class PersistedColumnInfo(
    val id: String,
    val declarationIndex: Int,
)

private class PersistedColumnsState(val tableId: TableId) {
    var restoring = false
    var nextDeclarationIndex = 0
    val columns = IdentityHashMap<TableColumn<*, *>, PersistedColumnInfo>()
}

private val persistedColumnsStateKey = Any()

private fun <S> TableView<S>.persistedColumnsState(tableId: TableId): PersistedColumnsState {
    val existing = properties[persistedColumnsStateKey] as? PersistedColumnsState
    if (existing != null) return existing

    val state = PersistedColumnsState(tableId)
    properties[persistedColumnsStateKey] = state
    columns.addListener(ListChangeListener {
        if (state.restoring) return@ListChangeListener
        val ids = columns.mapNotNull { state.columns[it]?.id }
        if (ids.isNotEmpty()) TableLayouts.setOrder(tableId, ids)
    })
    return state
}

private fun <S> TableView<S>.restorePersistedColumnOrder(state: PersistedColumnsState) {
    val slots = columns.indices.filter { columns[it] in state.columns }
    if (slots.size < 2) return

    fun key(column: TableColumn<S, *>): Pair<Double, Int> {
        val info = state.columns[column] ?: return Double.MAX_VALUE to Int.MAX_VALUE
        val savedOrder = TableLayouts.get(state.tableId, info.id)?.order
        return (savedOrder?.toDouble() ?: info.declarationIndex.toDouble()) to info.declarationIndex
    }

    val sorted = slots.map { columns[it] }.sortedWith { left, right ->
        val leftKey = key(left)
        val rightKey = key(right)
        val primary = leftKey.first.compareTo(rightKey.first)
        if (primary != 0) primary else leftKey.second.compareTo(rightKey.second)
    }
    val reordered = columns.toMutableList()
    slots.forEachIndexed { index, slot -> reordered[slot] = sorted[index] }
    if (reordered != columns.toList()) columns.setAll(reordered)
}
