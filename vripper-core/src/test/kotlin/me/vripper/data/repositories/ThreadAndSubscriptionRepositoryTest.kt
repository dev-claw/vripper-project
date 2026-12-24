package me.vripper.data.repositories

import me.vripper.entities.SubscriptionEntity
import me.vripper.entities.ThreadEntity
import me.vripper.services.FullServiceTestFixture
import me.vripper.utilities.DatabaseManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class ThreadAndSubscriptionRepositoryTest {

    private lateinit var fixture: FullServiceTestFixture

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `saves finds updates and deletes threads`() {
        val repository = fixture.threadRepository
        val thread = thread(101, "Thread title")

        val saved = DatabaseManager.writeTransaction { repository.save(thread) }
        assertTrue(saved.id > 0)

        val loaded = DatabaseManager.readTransaction { repository.findById(saved.id) }.orElseThrow()
        assertEquals(thread.copy(id = saved.id), loaded)
        assertEquals(
            saved,
            DatabaseManager.readTransaction { repository.findByThreadId(101) }.orElseThrow(),
        )
        assertTrue(DatabaseManager.readTransaction { repository.findByThreadId(999) }.isEmpty)
        assertTrue(DatabaseManager.readTransaction { repository.findById(999) }.isEmpty)
        assertEquals(listOf(saved), DatabaseManager.readTransaction { repository.findAll() })

        val updated = saved.copy(
            title = "Updated",
            total = 10,
            link = "https://vipergirls.to/threads/101-updated",
            forumId = 9,
            forum = "Updated forum",
            prefixId = "updated-prefix",
            starter = "Starter",
            starterId = 8,
            created = "created",
            lastPost = "lastpost",
            lastPostId = 777,
            lastPoster = "Poster",
            replyCount = 9,
            views = 100,
            open = false,
            sticky = true,
            newestPostId = 777,
        )
        DatabaseManager.writeTransaction { repository.update(updated) }
        assertEquals(updated, DatabaseManager.readTransaction { repository.findById(saved.id) }.orElseThrow())

        assertEquals(1, DatabaseManager.writeTransaction { repository.deleteByThreadId(101) })
        assertEquals(0, DatabaseManager.writeTransaction { repository.deleteByThreadId(101) })
        assertEquals(0, DatabaseManager.readTransaction { repository.findAll() }.size)
    }

    @Test
    fun `deletes all threads`() {
        val repository = fixture.threadRepository
        DatabaseManager.writeTransaction {
            repository.save(thread(1, "First"))
            repository.save(thread(2, "Second"))
        }

        DatabaseManager.writeTransaction { repository.deleteAll() }

        assertTrue(DatabaseManager.readTransaction { repository.findAll() }.isEmpty())
    }

    @Test
    fun `saves finds updates and deletes subscriptions`() {
        val repository = fixture.subscriptionRepository
        val subscription = subscription(201, "Subscription title")

        val saved = DatabaseManager.writeTransaction { repository.save(subscription) }
        assertTrue(saved.id > 0)
        assertEquals(
            subscription.copy(id = saved.id),
            DatabaseManager.readTransaction { repository.findByThreadId(201) }.orElseThrow(),
        )
        assertTrue(DatabaseManager.readTransaction { repository.findByThreadId(999) }.isEmpty)
        assertEquals(listOf(saved), DatabaseManager.readTransaction { repository.findAll() })

        val updated = saved.copy(
            title = "Updated",
            total = 10,
            link = "https://vipergirls.to/threads/201-updated",
            forumId = 9,
            forum = "Updated forum",
            prefixId = "updated-prefix",
            starter = "Starter",
            starterId = 8,
            created = "created",
            lastPost = "lastpost",
            lastPostId = 888,
            lastPoster = "Poster",
            replyCount = 9,
            views = 100,
            open = false,
            sticky = true,
            newestPostId = 888,
        )
        DatabaseManager.writeTransaction { repository.update(updated) }
        assertEquals(updated, DatabaseManager.readTransaction { repository.findByThreadId(201) }.orElseThrow())

        assertEquals(1, DatabaseManager.writeTransaction { repository.deleteByThreadId(201) })
        assertEquals(0, DatabaseManager.writeTransaction { repository.deleteByThreadId(201) })
        assertNull(DatabaseManager.readTransaction { repository.findAll().firstOrNull() })
    }

    @Test
    fun `deletes all subscriptions`() {
        val repository = fixture.subscriptionRepository
        DatabaseManager.writeTransaction {
            repository.save(subscription(1, "First"))
            repository.save(subscription(2, "Second"))
        }

        DatabaseManager.writeTransaction { repository.deleteAll() }

        assertTrue(DatabaseManager.readTransaction { repository.findAll() }.isEmpty())
        assertFalse(DatabaseManager.readTransaction { repository.findByThreadId(1) }.isPresent)
    }

    private fun thread(threadId: Long, title: String) = ThreadEntity(
        title = title,
        link = "https://vipergirls.to/threads/$threadId",
        threadId = threadId,
        total = 3,
        forumId = 4,
        forum = "Forum",
        prefixId = "prefix",
        starter = "Starter",
        starterId = 5,
        created = "created",
        lastPost = "lastpost",
        lastPostId = 77,
        lastPoster = "Poster",
        replyCount = 2,
        views = 50,
        open = true,
        sticky = false,
        newestPostId = 77,
    )

    private fun subscription(threadId: Long, title: String) = SubscriptionEntity(
        title = title,
        link = "https://vipergirls.to/threads/$threadId",
        threadId = threadId,
        total = 3,
        forumId = 4,
        forum = "Forum",
        prefixId = "prefix",
        starter = "Starter",
        starterId = 5,
        created = "created",
        lastPost = "lastpost",
        lastPostId = 77,
        lastPoster = "Poster",
        replyCount = 2,
        views = 50,
        open = true,
        sticky = false,
        newestPostId = 77,
    )
}
