package me.vripper.data.repositories

import me.vripper.data.repositories.impl.ImageRepositoryImpl
import me.vripper.data.tables.ImageTable
import me.vripper.entities.Status
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ImageRepositoryBulkQueryTest {

    private fun connect() {
        Database.connect("jdbc:sqlite::memory:", "org.sqlite.JDBC")
    }

    private fun insertImage(
        postEntityId: Long,
        status: Status,
        index: Int = 0,
        thumbUrl: String = "https://example.com/$postEntityId-thumb.jpg",
    ) {
        ImageTable.insert {
            it[downloaded] = 0
            it[host] = 1
            it[ImageTable.index] = index
            it[ImageTable.status] = status.name
            it[filename] = ""
            it[size] = 0
            it[url] = "https://example.com/$postEntityId.jpg"
            it[ImageTable.thumbUrl] = thumbUrl
            it[postIdRef] = postEntityId
        }
    }

    @Test
    fun `bulk query returns incomplete images for all requested posts`() {
        connect()
        transaction {
            SchemaUtils.create(ImageTable)
            insertImage(postEntityId = 10, status = Status.STOPPED)
            insertImage(postEntityId = 10, status = Status.FINISHED)
            insertImage(postEntityId = 20, status = Status.PENDING)
            insertImage(postEntityId = 30, status = Status.STOPPED)

            val repository = ImageRepositoryImpl()
            val images = repository.findByPostEntityIdsAndIsNotCompleted(listOf(10, 20))

            assertEquals(setOf(10L, 20L), images.map { it.postEntityId }.toSet())
            assertEquals(2, images.size)
        }
    }

    @Test
    fun `preview query returns up to four non-blank thumbnails in insertion order`() {
        connect()
        transaction {
            SchemaUtils.create(ImageTable)
            insertImage(postEntityId = 10, status = Status.PENDING, index = 0, thumbUrl = "https://example.com/1.jpg")
            insertImage(postEntityId = 10, status = Status.PENDING, index = 1, thumbUrl = "")
            insertImage(postEntityId = 10, status = Status.PENDING, index = 2, thumbUrl = "https://example.com/2.jpg")
            insertImage(postEntityId = 10, status = Status.PENDING, index = 3, thumbUrl = "https://example.com/3.jpg")
            insertImage(postEntityId = 10, status = Status.PENDING, index = 4, thumbUrl = "https://example.com/4.jpg")
            insertImage(postEntityId = 10, status = Status.PENDING, index = 5, thumbUrl = "https://example.com/5.jpg")
            insertImage(postEntityId = 20, status = Status.PENDING, index = 0, thumbUrl = "https://example.com/other.jpg")

            val repository = ImageRepositoryImpl()

            assertEquals(
                listOf(
                    "https://example.com/1.jpg",
                    "https://example.com/2.jpg",
                    "https://example.com/3.jpg",
                    "https://example.com/4.jpg",
                ),
                repository.findPreviewThumbUrlsByPostEntityId(10),
            )
            assertEquals(
                listOf("https://example.com/other.jpg"),
                repository.findPreviewThumbUrlsByPostEntityId(20),
            )
            assertEquals(emptyList<String>(), repository.findPreviewThumbUrlsByPostEntityId(30))
        }
    }

    @Test
    fun `bulk query returns nothing for empty ids`() {
        connect()
        transaction {
            SchemaUtils.create(ImageTable)
            insertImage(postEntityId = 10, status = Status.STOPPED)

            val repository = ImageRepositoryImpl()
            assertEquals(emptyList<Long>(), repository.findByPostEntityIdsAndIsNotCompleted(emptyList()).map { it.postEntityId })
        }
    }

    @Test
    fun `bulk query handles more ids than a single sqlite statement allows`() {
        connect()
        transaction {
            SchemaUtils.create(ImageTable)
            val postIds = (1L..600L).toList()
            postIds.forEach { insertImage(postEntityId = it, status = Status.STOPPED) }

            val repository = ImageRepositoryImpl()
            val images = repository.findByPostEntityIdsAndIsNotCompleted(postIds)
            assertEquals(postIds.toSet(), images.map { it.postEntityId }.toSet())
        }
    }
}
