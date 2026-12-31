package me.vripper.data.repositories

import me.vripper.data.repositories.impl.PostRepositoryImpl
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.services.FullServiceTestFixture
import me.vripper.utilities.DatabaseManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class PostRepositoryIntegrationTest {

    private lateinit var fixture: FullServiceTestFixture
    private val repository get() = fixture.postRepository

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `saves and finds posts with all fields`() {
        val first = post(vgPostId = 11, postTitle = "First")
        val second = post(vgPostId = 22, postTitle = "Second")

        val saved = DatabaseManager.writeTransaction { repository.save(listOf(first, second)) }

        assertTrue(saved.all { it.id > 0 })
        val loaded = DatabaseManager.readTransaction { repository.findById(saved[0].id) }
        assertNotNull(loaded)
        assertEquals("First", loaded!!.postTitle)
        assertEquals("Thread title", loaded.threadTitle)
        assertEquals("Forum", loaded.forum)
        assertEquals("prefix", loaded.prefixId)
        assertEquals("https://example.com/threads/100?p=11", loaded.url)
        assertEquals("token", loaded.token)
        assertEquals(11L, loaded.vgPostId)
        assertEquals(100L, loaded.vgThreadId)
        assertEquals(2, loaded.total)
        assertEquals(setOf("imgbox (1)", "pixhost (2)"), loaded.hosts)
        assertEquals("/tmp/downloads", loaded.downloadDirectory)
        assertEquals("folder", loaded.folderName)
        assertEquals("Author", loaded.author)
        assertEquals(7L, loaded.userId)
        assertEquals("today", loaded.postDate)
        assertEquals("yesterday", loaded.edited)
        assertEquals(saved[0].addedOn, loaded.addedOn)

        assertEquals(2, DatabaseManager.readTransaction { repository.findAll() }.size)
        assertEquals(listOf(saved[0].id, saved[1].id), DatabaseManager.readTransaction { repository.findAllIds() }.sorted())
        assertEquals(2, DatabaseManager.readTransaction { repository.findByIds(listOf(saved[0].id, saved[1].id, saved[0].id)) }.size)
        assertEquals(emptyList<PostEntity>(), DatabaseManager.readTransaction { repository.findByIds(emptyList()) })
        assertTrue(DatabaseManager.readTransaction { repository.existByPostEntityId(saved[0].id) })
        assertFalse(DatabaseManager.readTransaction { repository.existByPostEntityId(9999) })
        assertTrue(DatabaseManager.readTransaction { repository.existByPostId(22) })
        assertFalse(DatabaseManager.readTransaction { repository.existByPostId(9999) })
        assertNull(DatabaseManager.readTransaction { repository.findById(9999) })
    }

    @Test
    fun `updates single post counters and fields`() {
        val saved = fixture.savePost(vgPostId = 1)
        val updated = saved.copy(
            status = Status.DOWNLOADING,
            done = 3,
            size = 1_000,
            downloaded = 500,
            folderName = "renamed",
            downloadDirectory = "/new/path",
            prefixId = "new-prefix",
            author = "New Author",
            userId = 99,
            postDate = "new date",
            edited = "new edited",
        )

        DatabaseManager.writeTransaction { repository.update(updated) }

        val loaded = DatabaseManager.readTransaction { repository.findById(saved.id) }!!
        assertEquals(Status.DOWNLOADING, loaded.status)
        assertEquals(3, loaded.done)
        assertEquals(1_000, loaded.size)
        assertEquals(500, loaded.downloaded)
        assertEquals("renamed", loaded.folderName)
        assertEquals("/new/path", loaded.downloadDirectory)
        assertEquals("new-prefix", loaded.prefixId)
        assertEquals("New Author", loaded.author)
        assertEquals(99, loaded.userId)
        assertEquals("new date", loaded.postDate)
        assertEquals("new edited", loaded.edited)
    }

    @Test
    fun `updates posts in bulk`() {
        val pending = fixture.savePost(vgPostId = 1, status = Status.PENDING)
        val downloading = fixture.savePost(vgPostId = 2, status = Status.DOWNLOADING)

        val bulk = listOf(
            pending.copy(status = Status.FINISHED, done = 1, size = 200, downloaded = 200, folderName = "f1"),
            downloading.copy(status = Status.ERROR, downloaded = 10, folderName = "f2"),
        )
        DatabaseManager.writeTransaction { repository.update(bulk) }

        val first = DatabaseManager.readTransaction { repository.findById(pending.id) }!!
        assertEquals(Status.FINISHED, first.status)
        assertEquals(1, first.done)
        assertEquals(200, first.size)
        assertEquals("f1", first.folderName)
        val second = DatabaseManager.readTransaction { repository.findById(downloading.id) }!!
        assertEquals(Status.ERROR, second.status)
        assertEquals(10, second.downloaded)
        assertEquals("f2", second.folderName)
    }

    @Test
    fun `reports completed and non completed posts`() {
        val completed = fixture.savePost(vgPostId = 1, status = Status.FINISHED, total = 2, done = 2)
        val finishedShort = fixture.savePost(vgPostId = 2, status = Status.FINISHED, total = 2, done = 1)
        val pending = fixture.savePost(vgPostId = 3, status = Status.PENDING)

        assertEquals(
            listOf(completed.id),
            DatabaseManager.readTransaction { repository.findCompleted() },
        )
        assertEquals(
            listOf(pending.id),
            DatabaseManager.readTransaction { repository.findAllNonCompletedPostEntityIds() },
        )
        assertEquals(Status.FINISHED, DatabaseManager.readTransaction { repository.findById(finishedShort.id) }!!.status)
    }

    @Test
    fun `deletes posts by ids`() {
        val first = fixture.savePost(vgPostId = 1)
        val second = fixture.savePost(vgPostId = 2)

        DatabaseManager.writeTransaction { repository.deleteAll(listOf(first.id)) }
        assertNull(DatabaseManager.readTransaction { repository.findById(first.id) })
        assertNotNull(DatabaseManager.readTransaction { repository.findById(second.id) })

        DatabaseManager.writeTransaction { repository.deleteAll(listOf(second.id)) }
        assertNull(DatabaseManager.readTransaction { repository.findById(second.id) })
        DatabaseManager.writeTransaction { repository.deleteAll(emptyList()) }
        assertEquals(0, DatabaseManager.readTransaction { repository.findAll() }.size)
    }

    @Test
    fun `posts inside the portable app follow it to another location`() {
        val before = fixture.workDir.resolve("before")
        val after = fixture.workDir.resolve("after")
        val elsewhere = fixture.workDir.resolve("elsewhere").toString()
        val original = PostRepositoryImpl(before)
        val moved = PostRepositoryImpl(after)
        fun folderAfterMove(id: Long) =
            DatabaseManager.readTransaction { moved.findById(id) }!!.downloadDirectory

        val inside = before.resolve("downloads/forum").toString()
        val saved = DatabaseManager.writeTransaction {
            original.save(
                listOf(
                    post(vgPostId = 11, postTitle = "Inside").copy(downloadDirectory = inside),
                    post(vgPostId = 22, postTitle = "Elsewhere").copy(downloadDirectory = elsewhere),
                )
            )
        }
        assertEquals(listOf(inside, elsewhere), saved.map { it.downloadDirectory })
        val expected = after.resolve("downloads/forum").toString()
        assertEquals(expected, folderAfterMove(saved[0].id))
        assertEquals(elsewhere, folderAfterMove(saved[1].id))

        DatabaseManager.writeTransaction { original.update(saved[0]) }
        assertEquals(expected, folderAfterMove(saved[0].id))
        DatabaseManager.writeTransaction { original.update(saved) }
        assertEquals(expected, folderAfterMove(saved[0].id))
        assertEquals(elsewhere, folderAfterMove(saved[1].id))
    }

    private fun post(vgPostId: Long, postTitle: String) = PostEntity(
        postTitle = postTitle,
        threadTitle = "Thread title",
        forum = "Forum",
        prefixId = "prefix",
        url = "https://example.com/threads/100?p=$vgPostId",
        token = "token",
        vgPostId = vgPostId,
        vgThreadId = 100,
        total = 2,
        hosts = setOf("imgbox (1)", "pixhost (2)"),
        downloadDirectory = "/tmp/downloads",
        addedOn = LocalDateTime.of(2024, 1, 2, 3, 4, 5),
        folderName = "folder",
        status = if (vgPostId == 11L) Status.STOPPED else Status.FINISHED,
        done = if (vgPostId == 11L) 0 else 2,
        size = 10,
        downloaded = 5,
        author = "Author",
        userId = 7,
        postDate = "today",
        edited = "yesterday",
    )
}
