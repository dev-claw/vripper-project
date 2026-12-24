package me.vripper.testing

import me.vripper.utilities.DatabaseManager
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import javax.sql.DataSource

/**
 * Owns an Exposed database connection and restores the process-wide Exposed and [DatabaseManager]
 * globals it replaced when closed. This keeps repository tests independent of execution order.
 */
internal class IsolatedDatabase private constructor(
    val database: Database,
    private val previousDefault: Database?,
    private val previousManaged: Database?,
) : AutoCloseable {

    override fun close() {
        if (TransactionManager.defaultDatabase === database) {
            TransactionManager.defaultDatabase = previousDefault
        }
        runCatching { TransactionManager.closeAndUnregister(database) }
        setManagerDatabase(previousManaged)
    }

    companion object {
        fun connect(jdbcUrl: String, driver: String? = null): IsolatedDatabase {
            val previousDefault = TransactionManager.defaultDatabase
            val previousManaged = managerDatabase()
            val database = if (driver == null) {
                Database.connect(jdbcUrl)
            } else {
                Database.connect(jdbcUrl, driver)
            }
            TransactionManager.defaultDatabase = database
            setManagerDatabase(database)
            return IsolatedDatabase(database, previousDefault, previousManaged)
        }

        fun connect(dataSource: DataSource): IsolatedDatabase {
            val previousDefault = TransactionManager.defaultDatabase
            val previousManaged = managerDatabase()
            val database = Database.connect(dataSource)
            TransactionManager.defaultDatabase = database
            setManagerDatabase(database)
            return IsolatedDatabase(database, previousDefault, previousManaged)
        }

        private fun managerDatabase(): Database? {
            val field = DatabaseManager::class.java.getDeclaredField("database")
            field.isAccessible = true
            return field.get(DatabaseManager) as Database?
        }

        private fun setManagerDatabase(database: Database?) {
            val field = DatabaseManager::class.java.getDeclaredField("database")
            field.isAccessible = true
            field.set(DatabaseManager, database)
        }
    }
}
