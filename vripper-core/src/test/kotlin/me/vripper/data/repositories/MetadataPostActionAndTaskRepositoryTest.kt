package me.vripper.data.repositories

import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.CustomField
import me.vripper.entities.MetadataEntity
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostProcessingAction
import me.vripper.entities.ProcessingState
import me.vripper.entities.TaskEntity
import me.vripper.model.TriggerAction
import me.vripper.services.FullServiceTestFixture
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskPostRef
import me.vripper.tasks.TaskStatus
import me.vripper.utilities.DatabaseManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class MetadataPostActionAndTaskRepositoryTest {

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
    fun `metadata repository inserts updates finds and deletes`() {
        val repository = fixture.metadataRepository
        val post = fixture.savePost(vgPostId = 1)
        val metadata = MetadataEntity(
            postIdRef = post.id,
            data = MetadataEntity.Data(
                resolvedNames = listOf("a.jpg", "b.jpg"),
                customFields = listOf(CustomField("approved", "yes")),
            ),
        )

        DatabaseManager.writeTransaction { repository.save(metadata) }
        assertEquals(metadata, DatabaseManager.readTransaction { repository.findByPostEntityId(post.id) }.orElseThrow())
        assertEquals(listOf(metadata), DatabaseManager.readTransaction { repository.findAll() })

        val updated = metadata.copy(data = MetadataEntity.Data(listOf("c.jpg")))
        DatabaseManager.writeTransaction { repository.save(updated) }
        assertEquals(updated, DatabaseManager.readTransaction { repository.findByPostEntityId(post.id) }.orElseThrow())
        assertEquals(1, DatabaseManager.readTransaction { repository.findAll() }.size)

        assertEquals(1, DatabaseManager.writeTransaction { repository.deleteByPostEntityId(post.id) })
        assertTrue(DatabaseManager.readTransaction { repository.findByPostEntityId(post.id) }.isEmpty)
        assertTrue(DatabaseManager.readTransaction { repository.findByPostEntityId(9999) }.isEmpty)
    }

    @Test
    fun `metadata repository bulk deletes by post ids`() {
        val repository = fixture.metadataRepository
        val first = fixture.savePost(vgPostId = 1)
        val second = fixture.savePost(vgPostId = 2)
        val third = fixture.savePost(vgPostId = 3)
        listOf(first, second, third).forEach { post ->
            DatabaseManager.writeTransaction {
                repository.save(MetadataEntity(post.id, MetadataEntity.Data(emptyList())))
            }
        }

        DatabaseManager.writeTransaction { repository.deleteAllByPostEntityId(listOf(first.id, second.id)) }

        assertTrue(DatabaseManager.readTransaction { repository.findByPostEntityId(first.id) }.isEmpty)
        assertTrue(DatabaseManager.readTransaction { repository.findByPostEntityId(second.id) }.isEmpty)
        assertTrue(DatabaseManager.readTransaction { repository.findByPostEntityId(third.id) }.isPresent)
    }

    @Test
    fun `post action repository round trips trigger and post processing actions`() {
        val repository = fixture.postActionRepository
        val post = fixture.savePost(vgPostId = 1)
        val trigger = PostActionEntity(
            postIdRef = post.id,
            type = PostActionType.TRIGGER,
            action = TriggerAction.MOVE,
            state = ActionState.READY,
            attempts = 2,
            lastError = "last error",
            missingFields = listOf("cf:approved"),
            artifactPath = "/tmp/artifact",
            artifactType = ArtifactType.FOLDER,
            createdAt = LocalDateTime.of(2024, 1, 1, 10, 0),
            updatedAt = LocalDateTime.of(2024, 1, 1, 11, 0),
        )

        val saved = DatabaseManager.writeTransaction { repository.save(trigger) }
        assertTrue(saved.id > 0)
        assertEquals(saved, DatabaseManager.readTransaction { repository.findByPostIdAndType(post.id, PostActionType.TRIGGER) })
        assertNull(DatabaseManager.readTransaction { repository.findByPostIdAndType(post.id, PostActionType.POST_PROCESSING) })

        val processing = DatabaseManager.writeTransaction {
            repository.save(
                PostActionEntity(
                    postIdRef = post.id,
                    type = PostActionType.POST_PROCESSING,
                    processingAction = PostProcessingAction.COMPRESS,
                    processingState = ProcessingState.PENDING,
                )
            )
        }
        assertEquals(
            processing.copy(
                createdAt = processing.createdAt.truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
                updatedAt = processing.updatedAt.truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
            ),
            DatabaseManager.readTransaction { repository.findByPostIdAndType(post.id, PostActionType.POST_PROCESSING) },
        )
        assertEquals(2, DatabaseManager.readTransaction { repository.findAll() }.size)

        val updated = saved.copy(
            action = TriggerAction.WEBHOOK,
            state = ActionState.DONE,
            attempts = 3,
            lastError = "",
            missingFields = emptyList(),
            artifactPath = "",
            artifactType = ArtifactType.ZIP,
        )
        DatabaseManager.writeTransaction { repository.update(updated) }
        val loaded = DatabaseManager.readTransaction { repository.findByPostIdAndType(post.id, PostActionType.TRIGGER) }!!
        assertEquals(TriggerAction.WEBHOOK, loaded.action)
        assertEquals(ActionState.DONE, loaded.state)
        assertEquals(3, loaded.attempts)
        assertEquals(ArtifactType.ZIP, loaded.artifactType)
        assertEquals("", loaded.artifactPath)
        assertTrue(loaded.missingFields.isEmpty())
    }

    @Test
    fun `post action repository finds non terminal actions and deletes by type or post`() {
        val repository = fixture.postActionRepository
        val post = fixture.savePost(vgPostId = 1)
        val triggerReady = DatabaseManager.writeTransaction {
            repository.save(
                PostActionEntity(
                    postIdRef = post.id,
                    type = PostActionType.TRIGGER,
                    action = TriggerAction.MOVE,
                    state = ActionState.READY,
                )
            )
        }
        val triggerDone = fixture.savePost(vgPostId = 2).let { other ->
            DatabaseManager.writeTransaction {
                repository.save(
                    PostActionEntity(
                        postIdRef = other.id,
                        type = PostActionType.TRIGGER,
                        action = TriggerAction.MOVE,
                        state = ActionState.DONE,
                    )
                )
            }
        }
        val processingPending = fixture.savePost(vgPostId = 3).let { other ->
            DatabaseManager.writeTransaction {
                repository.save(
                    PostActionEntity(
                        postIdRef = other.id,
                        type = PostActionType.POST_PROCESSING,
                        processingAction = PostProcessingAction.COMPRESS,
                        processingState = ProcessingState.PENDING,
                    )
                )
            }
        }
        val processingDone = fixture.savePost(vgPostId = 4).let { other ->
            DatabaseManager.writeTransaction {
                repository.save(
                    PostActionEntity(
                        postIdRef = other.id,
                        type = PostActionType.POST_PROCESSING,
                        processingAction = PostProcessingAction.COMPRESS,
                        processingState = ProcessingState.DONE,
                    )
                )
            }
        }

        val nonTerminal = DatabaseManager.readTransaction { repository.findNonTerminal() }
            .map { it.id }
            .toSet()
        assertEquals(setOf(triggerReady.id, processingPending.id), nonTerminal)
        assertEquals(4, DatabaseManager.readTransaction { repository.findAll() }.size)

        DatabaseManager.writeTransaction { repository.deleteByPostIdAndType(post.id, PostActionType.TRIGGER) }
        assertNull(DatabaseManager.readTransaction { repository.findByPostIdAndType(post.id, PostActionType.TRIGGER) })
        DatabaseManager.writeTransaction { repository.deleteByPostId(triggerDone.postIdRef) }
        assertEquals(2, DatabaseManager.readTransaction { repository.findAll() }.size)
        DatabaseManager.writeTransaction {
            repository.deleteAllByPostIds(listOf(processingPending.postIdRef, processingDone.postIdRef))
        }
        assertTrue(DatabaseManager.readTransaction { repository.findAll() }.isEmpty())
    }

    @Test
    fun `task repository saves updates finds and deletes tasks`() {
        val repository = fixture.taskRepository
        val task = TaskEntity(
            postEntityId = 12,
            relatedPosts = listOf(TaskPostRef(postId = 34, threadId = 56, url = "https://example.com", title = "Post")),
            name = "Task name",
            taskCategory = TaskCategory.QUEUE,
            description = "Task description",
            status = TaskStatus.WAITING,
            result = "",
            createdAt = LocalDateTime.of(2024, 1, 1, 10, 0),
            updatedAt = LocalDateTime.of(2024, 1, 1, 10, 0),
        )

        val saved = DatabaseManager.writeTransaction { repository.save(task) }
        assertTrue(saved.id > 0)
        assertEquals(saved, DatabaseManager.readTransaction { repository.findById(saved.id) })
        assertNull(DatabaseManager.readTransaction { repository.findById(9999) })
        assertEquals(listOf(saved), DatabaseManager.readTransaction { repository.findAll() })

        val updated = saved.copy(
            status = TaskStatus.SUCCESS,
            result = "done",
            updatedAt = LocalDateTime.of(2024, 1, 1, 11, 0),
        )
        DatabaseManager.writeTransaction { repository.update(updated) }
        assertEquals(updated, DatabaseManager.readTransaction { repository.findById(saved.id) })

        assertEquals(1, DatabaseManager.writeTransaction { repository.deleteById(saved.id) })
        assertEquals(0, DatabaseManager.writeTransaction { repository.deleteById(saved.id) })
        assertTrue(DatabaseManager.readTransaction { repository.findAll() }.isEmpty())
    }

    @Test
    fun `task repository maps null post entity and blank related posts`() {
        val repository = fixture.taskRepository
        val saved = DatabaseManager.writeTransaction {
            repository.save(
                TaskEntity(
                    name = "Orphan",
                    taskCategory = TaskCategory.SCAN,
                    description = "No posts",
                    status = TaskStatus.WAITING,
                    result = "",
                )
            )
        }

        val loaded = DatabaseManager.readTransaction { repository.findById(saved.id) }
        assertNotNull(loaded)
        assertNull(loaded!!.postEntityId)
        assertTrue(loaded.relatedPosts.isEmpty())
        assertEquals(TaskCategory.SCAN, loaded.taskCategory)

        DatabaseManager.writeTransaction {
            repository.save(
                TaskEntity(
                    postEntityId = 5,
                    relatedPosts = emptyList(),
                    name = "Fallback",
                    taskCategory = TaskCategory.SCAN,
                    description = "Fallback ref",
                    status = TaskStatus.WAITING,
                    result = "",
                )
            )
        }
        val fallback = DatabaseManager.readTransaction { repository.findAll() }
            .first { it.name == "Fallback" }
        assertEquals(listOf(TaskPostRef(postEntityId = 5)), fallback.relatedPosts)

        DatabaseManager.writeTransaction { repository.deleteAll() }
        assertTrue(DatabaseManager.readTransaction { repository.findAll() }.isEmpty())
    }
}
