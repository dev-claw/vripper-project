package me.vripper.gui.utils

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import me.vripper.utilities.LoggerDelegate
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

enum class TableId(val key: String) {
    POSTS("posts"),
    IMAGES("images"),
    THREADS("threads"),
    THREAD_SELECTION("threadSelection"),
    SUBSCRIPTIONS("subscriptions"),
    TASKS("tasks"),
    WORKSPACE_IMAGES("workspaceImages"),
    LOGS("logs"),
}

@Serializable
internal data class ColumnLayout(
    val visible: Boolean? = null,
    val width: Double? = null,
    val order: Int? = null,
)

/**
 * Persists table column layouts keyed by a stable table id and column id.
 *
 * Columns are declared where they are created, so adding a column cannot leave
 * it out of serialization. State is kept in memory as immutable snapshots,
 * written by a single background writer and replaced atomically on disk.
 */
internal class TableLayoutStore(
    private val path: Path,
    private val saveDelayMs: Long = DEFAULT_SAVE_DELAY_MS,
    private val asyncWrites: Boolean = true,
) {
    private val log by LoggerDelegate()
    private val lock = Any()
    private val writeLock = Any()

    @Volatile
    private var tables: Map<String, Map<String, ColumnLayout>> = emptyMap()

    @Volatile
    private var extraFields: Map<String, JsonElement> = emptyMap()

    private var revision = 0L
    private var scheduledSave: ScheduledFuture<*>? = null
    private val writer = if (asyncWrites) {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "table-layout-writer").apply { isDaemon = true }
        }
    } else {
        null
    }

    init {
        val loaded = load()
        tables = loaded.tables
        extraFields = loaded.extraFields
    }

    fun get(tableId: TableId, columnId: String): ColumnLayout? =
        tables[tableId.key]?.get(columnId)

    fun setVisible(tableId: TableId, columnId: String, visible: Boolean) {
        mutate(tableId, columnId) { current ->
            if (current.visible == visible) current else current.copy(visible = visible)
        }
    }

    fun setWidth(tableId: TableId, columnId: String, width: Double) {
        if (!width.isFinite() || width <= 0.0) return
        mutate(tableId, columnId) { current ->
            if (current.width == width) current else current.copy(width = width)
        }
    }

    /** Stores the left-to-right order of the table's persisted columns. */
    fun setOrder(tableId: TableId, columnIds: List<String>) {
        synchronized(lock) {
            val table = tables[tableId.key].orEmpty()
            val updatedTable = table.toMutableMap()
            var changed = false
            columnIds.forEachIndexed { index, columnId ->
                val current = table[columnId] ?: ColumnLayout()
                if (current.order != index) {
                    updatedTable[columnId] = current.copy(order = index)
                    changed = true
                }
            }
            if (!changed) return

            tables = tables.toMutableMap().apply { put(tableId.key, updatedTable) }
            revision++
            scheduleSaveLocked(saveDelayMs)
        }
    }

    private fun mutate(
        tableId: TableId,
        columnId: String,
        transform: (ColumnLayout) -> ColumnLayout,
    ) {
        synchronized(lock) {
            val table = tables[tableId.key].orEmpty()
            val current = table[columnId] ?: ColumnLayout()
            val updated = transform(current)
            if (updated == current) return

            val updatedTable = table.toMutableMap().apply { put(columnId, updated) }
            tables = tables.toMutableMap().apply { put(tableId.key, updatedTable) }
            revision++
            scheduleSaveLocked(saveDelayMs)
        }
    }

    private fun scheduleSaveLocked(delayMs: Long) {
        if (!asyncWrites) return
        scheduledSave?.cancel(false)
        scheduledSave = writer?.schedule({ writeLatest() }, delayMs, TimeUnit.MILLISECONDS)
    }

    /** Writes the newest snapshot synchronously. Safe to call during shutdown. */
    fun flush() {
        synchronized(lock) {
            scheduledSave?.cancel(false)
            scheduledSave = null
        }
        writeLatest()
    }

    private fun writeLatest() {
        synchronized(writeLock) {
            val snapshot: JsonObject
            val snapshotRevision: Long
            synchronized(lock) {
                snapshot = buildJsonObject {
                    put("version", VERSION)
                    put("tables", json.encodeToJsonElement(tablesSerializer, tables))
                    extraFields.forEach { (key, value) -> put(key, value) }
                }
                snapshotRevision = revision
            }
            try {
                atomicWrite(snapshot)
            } catch (e: Exception) {
                log.error("Unable to save UI state to $path", e)
            }
            synchronized(lock) {
                if (snapshotRevision != revision && scheduledSave == null) {
                    scheduleSaveLocked(saveDelayMs)
                }
            }
        }
    }

    private fun atomicWrite(snapshot: JsonObject) {
        path.parent?.let { Files.createDirectories(it) }
        val temp = Files.createTempFile(path.parent ?: Path.of("."), path.fileName.toString(), ".tmp")
        try {
            Files.writeString(temp, json.encodeToString(JsonObject.serializer(), snapshot))
            try {
                Files.move(
                    temp,
                    path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun load(): LoadedState {
        if (!Files.exists(path)) return LoadedState()
        return try {
            val root = json.parseToJsonElement(Files.readString(path)).jsonObject
            val tables = root["tables"]?.let { json.decodeFromJsonElement(tablesSerializer, it) }.orEmpty()
            LoadedState(
                tables = tables,
                extraFields = root.filterKeys { it != "version" && it != "tables" },
            )
        } catch (e: Exception) {
            log.error("Unable to read UI state from $path; falling back to defaults", e)
            backupCorruptFile()
            LoadedState()
        }
    }

    private data class LoadedState(
        val tables: Map<String, Map<String, ColumnLayout>> = emptyMap(),
        val extraFields: Map<String, JsonElement> = emptyMap(),
    )

    private fun backupCorruptFile() {
        try {
            val backup = path.resolveSibling("${path.fileName}.corrupt")
            Files.move(path, backup, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            log.warn("Unable to back up corrupt UI state file $path", e)
        }
    }

    companion object {
        const val VERSION = 1
        const val DEFAULT_SAVE_DELAY_MS = 250L

        private val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private val tablesSerializer = MapSerializer(
            String.serializer(),
            MapSerializer(String.serializer(), ColumnLayout.serializer()),
        )
    }
}

/**
 * Process-wide table layout store. Call [flush] on shutdown.
 */
object TableLayouts {
    private val store = TableLayoutStore(
        path = VRIPPER_DIR.resolve("ui-state.json"),
    )

    internal fun get(tableId: TableId, columnId: String): ColumnLayout? = store.get(tableId, columnId)

    fun setVisible(tableId: TableId, columnId: String, visible: Boolean) {
        store.setVisible(tableId, columnId, visible)
    }

    fun setWidth(tableId: TableId, columnId: String, width: Double) {
        store.setWidth(tableId, columnId, width)
    }

    fun setOrder(tableId: TableId, columnIds: List<String>) {
        store.setOrder(tableId, columnIds)
    }

    fun flush() {
        store.flush()
    }

    internal fun forTesting(path: Path) =
        TableLayoutStore(path, asyncWrites = false)
}
