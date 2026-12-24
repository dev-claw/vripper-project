package me.vripper.data.repositories

import me.vripper.data.repositories.impl.TaskRepositoryImpl
import me.vripper.data.tables.TaskTable
import me.vripper.entities.TaskEntity
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskPostRef
import me.vripper.testing.IsolatedDatabase
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class TaskRepositoryRelatedPostsTest {

    @Test
    fun `related posts survive a save and reload`() {
        val database = IsolatedDatabase.connect("jdbc:sqlite::memory:", "org.sqlite.JDBC")
        try {
            transaction {
            SchemaUtils.create(TaskTable)
            val repository = TaskRepositoryImpl()
            val relatedPosts = listOf(
                TaskPostRef(
                    postId = 123,
                    threadId = 456,
                    url = "https://vipergirls.to/threads/456?p=123",
                    title = "Some title",
                ),
                TaskPostRef(
                    postEntityId = 9,
                    postId = 124,
                    threadId = 456,
                    url = "https://vipergirls.to/threads/456?p=124",
                ),
            )

            val saved = repository.save(
                TaskEntity(
                    name = "Queuing posts",
                    taskCategory = TaskCategory.QUEUE,
                    description = "Adding galleries to the download queue",
                    relatedPosts = relatedPosts,
                )
            )
            val reloaded = repository.findById(saved.id)

            assertNotNull(reloaded)
            assertEquals(relatedPosts, reloaded?.relatedPosts)
            }
        } finally {
            database.close()
        }
    }
}
