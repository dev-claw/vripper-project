package me.vripper.data.repositories

import me.vripper.entities.ImageEntity
import me.vripper.entities.Status
import me.vripper.services.FullServiceTestFixture
import me.vripper.utilities.DatabaseManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class ImageRepositoryIntegrationTest {

    private lateinit var fixture: FullServiceTestFixture
    private val repository get() = fixture.imageRepository

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `saves single and batches images`() {
        val post = fixture.savePost(vgPostId = 1)
        val single = ImageEntity(
            url = "https://example.com/single.jpg",
            thumbUrl = "https://example.com/single-thumb.jpg",
            host = 2,
            index = 5,
            postEntityId = post.id,
            size = 123,
            downloaded = 45,
            status = Status.ERROR,
            filename = "single.jpg",
        )

        val saved = DatabaseManager.writeTransaction { repository.save(single) }
        assertTrue(saved.id > 0)
        val loaded = DatabaseManager.readTransaction { repository.findById(saved.id) }.orElseThrow()
        assertEquals(single.copy(id = saved.id), loaded)
        assertTrue(DatabaseManager.readTransaction { repository.findById(9999) }.isEmpty)

        DatabaseManager.writeTransaction {
            repository.save(
                listOf(
                    ImageEntity(
                        url = "https://example.com/2.jpg",
                        thumbUrl = "",
                        host = 1,
                        index = 1,
                        postEntityId = post.id,
                        status = Status.FINISHED,
                        filename = "2.jpg",
                    ),
                    ImageEntity(
                        url = "https://example.com/3.jpg",
                        thumbUrl = "https://example.com/3-thumb.jpg",
                        host = 1,
                        index = 2,
                        postEntityId = post.id,
                        status = Status.PENDING,
                        filename = "3.jpg",
                    ),
                )
            )
        }
        assertEquals(3, DatabaseManager.readTransaction { repository.findByPostEntityId(post.id) }.size)
    }

    @Test
    fun `finds preview thumbs in order and ignores blank thumbnails`() {
        val post = fixture.savePost(vgPostId = 1)
        databaseImages(post.id)

        val previews = DatabaseManager.readTransaction { repository.findPreviewThumbUrlsByPostEntityId(post.id) }

        assertEquals(
            listOf(
                "https://example.com/thumb-0.jpg",
                "https://example.com/thumb-1.jpg",
                "https://example.com/thumb-3.jpg",
                "https://example.com/thumb-4.jpg",
            ),
            previews,
        )
    }

    @Test
    fun `counts and finds errors per post`() {
        val first = fixture.savePost(vgPostId = 1)
        val second = fixture.savePost(vgPostId = 2)
        fixture.saveImages(first.id, count = 3, status = Status.FINISHED)
        fixture.saveImages(first.id, count = 1, status = Status.ERROR)
        fixture.saveImages(second.id, count = 2, status = Status.ERROR)

        assertEquals(3, DatabaseManager.readTransaction { repository.countError() })
        assertEquals(3, DatabaseManager.readTransaction { repository.findErrorIds() }.size)
        assertEquals(1, DatabaseManager.readTransaction { repository.countByPostEntityIdAndIsError(first.id) })
        assertEquals(2, DatabaseManager.readTransaction { repository.countByPostEntityIdAndIsError(second.id) })
        assertEquals(
            mapOf(first.id to 1, second.id to 2),
            DatabaseManager.readTransaction { repository.countErrorsByPostEntityIds(listOf(first.id, second.id)) },
        )
        assertEquals(
            emptyMap<Long, Int>(),
            DatabaseManager.readTransaction { repository.countErrorsByPostEntityIds(emptyList()) },
        )
        assertEquals(
            mapOf(first.id to 1),
            DatabaseManager.readTransaction { repository.countErrorsByPostEntityIds(listOf(first.id, 9999)) },
        )
        assertEquals(1, DatabaseManager.readTransaction { repository.findByPostEntityIdAndIsError(first.id) }.size)
    }

    @Test
    fun `finds incomplete images and stops them per post and globally`() {
        val first = fixture.savePost(vgPostId = 1)
        val second = fixture.savePost(vgPostId = 2)
        fixture.saveImages(first.id, count = 1, status = Status.FINISHED)
        fixture.saveImages(first.id, count = 2, status = Status.DOWNLOADING)
        fixture.saveImages(second.id, count = 1, status = Status.PENDING)
        fixture.saveImages(second.id, count = 1, status = Status.FINISHED)

        assertEquals(2, DatabaseManager.readTransaction { repository.findByPostEntityIdAndIsNotCompleted(first.id) }.size)
        assertEquals(
            3,
            DatabaseManager.readTransaction { repository.findByPostEntityIdsAndIsNotCompleted(listOf(first.id, second.id)) }.size,
        )
        assertEquals(
            emptyList<ImageEntity>(),
            DatabaseManager.readTransaction { repository.findByPostEntityIdsAndIsNotCompleted(emptyList()) },
        )

        assertEquals(
            2,
            DatabaseManager.writeTransaction { repository.stopByPostEntityIdAndIsNotCompleted(first.id) },
        )
        assertTrue(
            DatabaseManager.readTransaction { repository.findByPostEntityIdAndIsNotCompleted(first.id) }
                .all { it.status == Status.STOPPED },
        )

        assertEquals(
            1,
            DatabaseManager.writeTransaction { repository.stopByPostEntityIdsAndIsNotCompleted(listOf(second.id)) },
        )
        assertEquals(
            0,
            DatabaseManager.writeTransaction { repository.stopByPostEntityIdsAndIsNotCompleted(emptyList()) },
        )
        assertEquals(
            1,
            DatabaseManager.writeTransaction { repository.findByPostEntityIdAndIsNotCompleted(second.id) }
                .count { it.status == Status.STOPPED },
        )
    }

    @Test
    fun `stops all incomplete images globally`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 2, status = Status.PENDING)
        val finished = DatabaseManager.writeTransaction {
            repository.save(
                ImageEntity(
                    url = "https://example.com/done.jpg",
                    thumbUrl = "",
                    host = 1,
                    index = 9,
                    postEntityId = post.id,
                    status = Status.FINISHED,
                    filename = "done.jpg",
                )
            )
        }

        val updated = DatabaseManager.writeTransaction { repository.stopByPostEntityIdAndIsNotCompleted() }

        assertEquals(2, updated)
        val images = DatabaseManager.readTransaction { repository.findByPostEntityId(post.id) }
        assertEquals(2, images.count { it.status == Status.STOPPED })
        assertEquals(Status.FINISHED, images.single { it.id == finished.id }.status)
    }

    @Test
    fun `updates single and multiple images`() {
        val post = fixture.savePost(vgPostId = 1)
        val images = fixture.saveImages(post.id, count = 2)
        val first = images[0].copy(
            status = Status.FINISHED,
            downloaded = 100,
            size = 100,
            filename = "renamed.jpg",
        )
        val second = images[1].copy(
            status = Status.ERROR,
            downloaded = 5,
            size = 10,
            filename = "error.jpg",
        )

        DatabaseManager.writeTransaction { repository.update(first) }
        assertEquals(
            first,
            DatabaseManager.readTransaction { repository.findById(first.id) }.orElseThrow(),
        )

        DatabaseManager.writeTransaction { repository.update(listOf(second)) }
        assertEquals(
            second,
            DatabaseManager.readTransaction { repository.findById(second.id) }.orElseThrow(),
        )
    }

    @Test
    fun `deletes images by post entity id`() {
        val first = fixture.savePost(vgPostId = 1)
        val second = fixture.savePost(vgPostId = 2)
        fixture.saveImages(first.id, count = 2)
        fixture.saveImages(second.id, count = 1)

        DatabaseManager.writeTransaction { repository.deleteAllByPostEntityId(first.id) }
        assertFalse(DatabaseManager.readTransaction { repository.findByPostEntityId(first.id) }.isNotEmpty())
        assertEquals(1, DatabaseManager.readTransaction { repository.findByPostEntityId(second.id) }.size)

        DatabaseManager.writeTransaction { repository.deleteAllByPostEntityId(listOf(second.id)) }
        assertTrue(DatabaseManager.readTransaction { repository.findByPostEntityId(second.id) }.isEmpty())
    }

    private fun databaseImages(postEntityId: Long) {
        DatabaseManager.writeTransaction {
            repository.save(
                listOf(
                    ImageEntity(
                        url = "https://example.com/0.jpg",
                        thumbUrl = "https://example.com/thumb-0.jpg",
                        host = 1,
                        index = 0,
                        postEntityId = postEntityId,
                    ),
                    ImageEntity(
                        url = "https://example.com/1.jpg",
                        thumbUrl = "https://example.com/thumb-1.jpg",
                        host = 1,
                        index = 1,
                        postEntityId = postEntityId,
                    ),
                    ImageEntity(
                        url = "https://example.com/2.jpg",
                        thumbUrl = "",
                        host = 1,
                        index = 2,
                        postEntityId = postEntityId,
                    ),
                    ImageEntity(
                        url = "https://example.com/3.jpg",
                        thumbUrl = "https://example.com/thumb-3.jpg",
                        host = 1,
                        index = 3,
                        postEntityId = postEntityId,
                    ),
                    ImageEntity(
                        url = "https://example.com/4.jpg",
                        thumbUrl = "https://example.com/thumb-4.jpg",
                        host = 1,
                        index = 4,
                        postEntityId = postEntityId,
                    ),
                )
            )
        }
    }
}
