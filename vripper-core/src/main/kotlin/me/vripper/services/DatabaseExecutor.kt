package me.vripper.services

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.vripper.utilities.BenchmarkMetrics
import me.vripper.utilities.DatabaseManager
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction

/**
 * Shared transaction/IO plumbing for the persistence collaborators. Keeps benchmark metrics
 * and blocking/suspending dispatch in one place so DataAccessService and its collaborators do
 * not each reimplement transaction wrappers.
 */
internal class DatabaseExecutor {
    suspend fun <T> dbQuery(block: suspend Transaction.() -> T): T {
        if (!BenchmarkMetrics.enabled) {
            return newSuspendedTransaction(Dispatchers.IO) { block() }
        }
        val startedAt = System.nanoTime()
        try {
            return newSuspendedTransaction(Dispatchers.IO) { block() }
        } finally {
            BenchmarkMetrics.recordDb("read-async", System.nanoTime() - startedAt)
        }
    }

    fun <T> writeTransaction(block: Transaction.() -> T): T =
        DatabaseManager.writeTransaction(block)

    fun <T> readTransaction(block: Transaction.() -> T): T =
        DatabaseManager.readTransaction(block)

    suspend fun <T> writeTransactionAsync(block: Transaction.() -> T): T =
        DatabaseManager.writeTransactionAsync(block)

    suspend fun <T> io(block: () -> T): T =
        withContext(Dispatchers.IO) { block() }
}
