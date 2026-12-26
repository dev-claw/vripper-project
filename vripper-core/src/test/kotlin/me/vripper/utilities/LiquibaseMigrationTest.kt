package me.vripper.utilities

import liquibase.Contexts
import liquibase.LabelExpression
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.sql.DriverManager

class LiquibaseMigrationTest {

    @Test
    fun `migration 0023 backfills null post revisions`() {
        val databaseFile = Files.createTempFile("vripper-migration-test", ".db")
        val url = "jdbc:sqlite:${databaseFile.toAbsolutePath()}"
        try {
            migrate(url)
            DriverManager.getConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeUpdate(
                        """
                        INSERT INTO POST (
                            DONE, HOSTS, OUTPUT_PATH, POST_ID, STATUS, THREAD_ID,
                            POST_TITLE, THREAD_TITLE, FOLDER_NAME, FORUM, TOTAL, SIZE,
                            DOWNLOADED, URL, TOKEN, REVISION
                        ) VALUES (
                            0, '1', '/tmp', 1, 'STOPPED', 100,
                            'Title', 'Thread', 'folder', 'Forum', 1, -1,
                            0, 'https://example.com', 'token', NULL
                        )
                        """.trimIndent()
                    )
                    // Simulate a database that already ran 0022 before the backfill existed.
                    statement.executeUpdate("DELETE FROM DATABASECHANGELOG WHERE ID = '0023'")
                }
            }

            migrate(url)

            DriverManager.getConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT REVISION FROM POST WHERE POST_ID = 1").use { resultSet ->
                        assertTrue(resultSet.next())
                        assertEquals(0L, resultSet.getLong(1))
                    }
                }
            }
        } finally {
            Files.deleteIfExists(databaseFile)
            Files.deleteIfExists(databaseFile.resolveSibling("${databaseFile.fileName}-wal"))
            Files.deleteIfExists(databaseFile.resolveSibling("${databaseFile.fileName}-shm"))
        }
    }

    private fun migrate(url: String) {
        DriverManager.getConnection(url).use { connection ->
            val database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(JdbcConnection(connection))
            Liquibase(
                "db.changelog-master.xml",
                ClassLoaderResourceAccessor(),
                database,
            ).use { liquibase ->
                liquibase.update(Contexts(), LabelExpression())
            }
        }
    }
}
