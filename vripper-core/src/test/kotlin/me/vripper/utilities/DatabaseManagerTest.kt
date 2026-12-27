package me.vripper.utilities

import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import me.vripper.services.DatabaseExecutor
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files

class DatabaseManagerTest {

    private val databaseField = DatabaseManager::class.java.getDeclaredField("database").apply { isAccessible = true }
    private val dataSourceField = DatabaseManager::class.java.getDeclaredField("dataSource").apply { isAccessible = true }

    @Test
    fun `connect migrates the sqlite database and close releases the connection`() = runBlocking {
        withPreservedConnection { cleanup ->
            DatabaseManager.connect()
            cleanup.track(databaseField.get(DatabaseManager) as Database)

            assertTrue(Files.exists(ApplicationProperties.VRIPPER_DIR.resolve("vripper.db")))
            assertNotNull(databaseField.get(DatabaseManager))
            assertNotNull(dataSourceField.get(DatabaseManager))

            DatabaseManager.writeTransaction {
                exec("CREATE TABLE IF NOT EXISTS database_manager_test (id INTEGER PRIMARY KEY, value TEXT)")
                exec("DELETE FROM database_manager_test")
                exec("INSERT INTO database_manager_test (value) VALUES ('sync')")
            }
            val syncValue = DatabaseManager.readTransaction {
                exec("SELECT value FROM database_manager_test") { resultSet ->
                    assertTrue(resultSet.next())
                    resultSet.getString(1)
                }
            }
            assertEquals("sync", syncValue)

            runBlocking {
                DatabaseManager.writeTransactionAsync {
                    exec("INSERT INTO database_manager_test (value) VALUES ('async')")
                }
            }
            val rows = DatabaseManager.readTransaction {
                exec("SELECT COUNT(*) FROM database_manager_test") { resultSet ->
                    assertTrue(resultSet.next())
                    resultSet.getInt(1)
                }
            }
            assertEquals(2, rows)

            DatabaseManager.close()
            assertNull(databaseField.get(DatabaseManager))
            assertNull(dataSourceField.get(DatabaseManager))

            val readError = assertThrows(IllegalStateException::class.java) {
                DatabaseManager.readTransaction { exec("SELECT 1") }
            }
            assertTrue(readError.message!!.contains("Database is not connected"))
            val writeError = assertThrows(IllegalStateException::class.java) {
                DatabaseManager.writeTransaction { exec("SELECT 1") }
            }
            assertTrue(writeError.message!!.contains("Database is not connected"))

            // Closing twice and reconnecting after close must remain safe (session switches).
            DatabaseManager.close()
            DatabaseManager.connect()
            cleanup.track(databaseField.get(DatabaseManager) as Database)
            val persistedValue = DatabaseManager.readTransaction {
                exec("SELECT value FROM database_manager_test") { resultSet ->
                    assertTrue(resultSet.next())
                    resultSet.getString(1)
                }
            }
            assertEquals("sync", persistedValue)
            DatabaseManager.close()
        }
    }

    @Test
    fun `transactions record benchmark metrics when enabled`() = runBlocking {
        withPreservedConnection {
            DatabaseManager.connect()
            val previousOverride = BenchmarkMetrics.enabledOverride
            BenchmarkMetrics.enabledOverride = true
            try {
                DatabaseManager.writeTransaction { exec("SELECT 1") }
                assertThrows(IllegalStateException::class.java) {
                    DatabaseManager.writeTransaction {
                        exec("SELECT 1")
                        error("write failure")
                    }
                }
                DatabaseManager.readTransaction { exec("SELECT 1") }
                assertThrows(IllegalStateException::class.java) {
                    DatabaseManager.readTransaction {
                        exec("SELECT 1")
                        error("read failure")
                    }
                }
                runBlocking {
                    DatabaseExecutor().dbQuery { exec("SELECT 1") }
                }
                assertTrue(BenchmarkMetrics.snapshot().keys.containsAll(setOf("write", "read", "read-async")))
            } finally {
                BenchmarkMetrics.enabledOverride = previousOverride
                BenchmarkMetrics.reset()
            }
        }
    }

    @Test
    fun `transactions propagate statement failures`() {
        withPreservedConnection {
            DatabaseManager.connect()

            assertThrows(IllegalStateException::class.java) {
                DatabaseManager.writeTransaction {
                    error("boom")
                }
            }
            assertThrows(IllegalStateException::class.java) {
                DatabaseManager.readTransaction {
                    error("read boom")
                }
            }
        }
    }

    private class Cleanup(
        private val databaseField: java.lang.reflect.Field,
        private val dataSourceField: java.lang.reflect.Field,
        private val previousDatabase: Database?,
        private val previousDataSource: HikariDataSource?,
        private val previousDefault: Database?,
        private val dbFiles: List<java.nio.file.Path>,
    ) {
        private val createdDatabases = mutableListOf<Database>()

        fun track(database: Database?) {
            if (database != null) createdDatabases.add(database)
        }

        fun run() {
            runCatching { DatabaseManager.close() }
            createdDatabases.forEach { database ->
                val default = TransactionManager.defaultDatabase
                if (default === database) {
                    TransactionManager.defaultDatabase = previousDefault
                }
                runCatching { TransactionManager.closeAndUnregister(database) }
            }
            if (TransactionManager.defaultDatabase !== previousDefault) {
                TransactionManager.defaultDatabase = previousDefault
            }
            databaseField.set(DatabaseManager, previousDatabase)
            dataSourceField.set(DatabaseManager, previousDataSource)
            dbFiles.forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }

    private fun withPreservedConnection(block: (Cleanup) -> Unit) {
        val sqliteDir = ApplicationProperties.VRIPPER_DIR
        val dbFiles = listOf(
            sqliteDir.resolve("vripper.db"),
            sqliteDir.resolve("vripper.db-wal"),
            sqliteDir.resolve("vripper.db-shm"),
        )
        val cleanup = Cleanup(
            databaseField = databaseField,
            dataSourceField = dataSourceField,
            previousDatabase = databaseField.get(DatabaseManager) as Database?,
            previousDataSource = dataSourceField.get(DatabaseManager) as HikariDataSource?,
            previousDefault = TransactionManager.defaultDatabase,
            dbFiles = dbFiles,
        )
        try {
            dbFiles.forEach { Files.deleteIfExists(it) }
            block(cleanup)
        } finally {
            cleanup.run()
        }
    }
}
