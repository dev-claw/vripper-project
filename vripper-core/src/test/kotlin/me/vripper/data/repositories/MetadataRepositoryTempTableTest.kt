package me.vripper.data.repositories

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import me.vripper.data.repositories.impl.MetadataRepositoryImpl
import me.vripper.data.tables.MetadataTable
import me.vripper.data.tables.PostTable
import me.vripper.testing.IsolatedDatabase
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class MetadataRepositoryTempTableTest {

    @Test
    fun `bulk delete can run multiple times on a reused pooled connection`(@TempDir dir: Path) {
        val dataSource = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:sqlite:${dir.resolve("test.db")}"
                maximumPoolSize = 1
                minimumIdle = 1
                isAutoCommit = true
            }
        )
        val database = IsolatedDatabase.connect(dataSource)
        try {
            transaction {
                SchemaUtils.create(PostTable, MetadataTable)
                MetadataTable.insert {
                    it[postIdRef] = 10L
                    it[data] = "{}"
                }
            }

            val repository = MetadataRepositoryImpl()
            transaction { repository.deleteAllByPostEntityId(listOf(10L)) }

            transaction {
                MetadataTable.insert {
                    it[postIdRef] = 20L
                    it[data] = "{}"
                }
            }
            transaction { repository.deleteAllByPostEntityId(listOf(20L)) }

            transaction {
                assertEquals(0L, MetadataTable.selectAll().count())
            }
        } finally {
            database.close()
            dataSource.close()
        }
    }
}
