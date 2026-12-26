package me.vripper.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.vripper.data.repositories.TaskRepository
import me.vripper.entities.TaskEntity
import me.vripper.event.EventBus
import me.vripper.event.TaskChangeEvent
import me.vripper.model.StateChangeType
import me.vripper.tasks.ITask
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskPostRef
import me.vripper.tasks.TaskResult
import me.vripper.tasks.TaskStatus
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TaskServiceTest {

    private lateinit var fixture: FullServiceTestFixture
    private val service get() = fixture.taskService

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `runs a task and persists successful outcome`() = runBlocking {
        val task = testTask(
            name = "Test task",
            category = TaskCategory.QUEUE,
            description = "Test description",
            result = TaskResult.success("all good"),
        )

        val outcome = service.submitForResult(task).await()

        assertEquals(TaskResult.success("all good"), outcome)
        val saved = service.findAll().single()
        assertEquals("Test task", saved.name)
        assertEquals(TaskCategory.QUEUE, saved.taskCategory)
        assertEquals("Test description", saved.description)
        assertEquals(TaskStatus.SUCCESS, saved.status)
        assertEquals("all good", saved.result)
    }

    @Test
    fun `resolves related posts from stored posts and deduplicates refs`() = runBlocking {
        val post = fixture.savePost(vgPostId = 55, vgThreadId = 100, postTitle = "Stored post")
        val task = testTask(
            name = "Related",
            category = TaskCategory.THREAD,
            description = "Related posts",
            postEntityId = null,
            relatedPosts = listOf(
                TaskPostRef(postEntityId = post.id),
                TaskPostRef(postEntityId = post.id, title = "Duplicate"),
                TaskPostRef(postEntityId = 9999),
                TaskPostRef(postId = 77, threadId = 100),
                TaskPostRef(threadId = 100),
            ),
        )

        val saved = service.register(task)

        assertEquals(post.id, saved.postEntityId)
        assertEquals(4, saved.relatedPosts.size)
        val resolved = saved.relatedPosts.first { it.postEntityId == post.id }
        assertEquals(post.vgPostId, resolved.postId)
        assertEquals(post.vgThreadId, resolved.threadId)
        assertEquals(post.url, resolved.url)
        assertEquals("Stored post", resolved.title)
        assertTrue(saved.relatedPosts.any { it.postEntityId == 9999L && it.url.isBlank() })
        assertTrue(saved.relatedPosts.any { it.postId == 77L && it.threadId == 100L })
        assertTrue(saved.relatedPosts.any { it.threadId == 100L && it.postId == null && it.postEntityId == null })
    }

    @Test
    fun `uses explicit post entity id before related posts`() = runBlocking {
        val task = testTask(
            name = "Explicit",
            category = TaskCategory.RENAME,
            description = "Explicit post",
            postEntityId = 42,
            relatedPosts = listOf(TaskPostRef(postEntityId = 1)),
        )

        val saved = service.register(task)

        assertEquals(42L, saved.postEntityId)
    }

    @Test
    fun `records task failure when task throws`() = runBlocking {
        val task = testTask(
            name = "Throwing",
            category = TaskCategory.SCAN,
            description = "Throws",
            action = { throw IllegalStateException("boom") },
        )

        val outcome = service.submitForResult(task).await()

        assertEquals(TaskResult.failure("boom"), outcome)
        val saved = service.findAll().single()
        assertEquals(TaskStatus.FAILURE, saved.status)
        assertEquals("boom", saved.result)
    }

    @Test
    fun `records failure when task throws without message`() = runBlocking {
        val task = testTask(
            name = "Throwing blank",
            category = TaskCategory.SCAN,
            description = "Throws",
            action = { throw RuntimeException() },
        )

        val outcome = service.submitForResult(task).await()

        assertTrue(outcome.result.contains("RuntimeException"))
        assertEquals(TaskStatus.FAILURE, service.findAll().single().status)
    }

    @Test
    fun `records returned failure result and still completes task`() = runBlocking {
        val task = testTask(
            name = "Returned failure",
            category = TaskCategory.SCAN,
            description = "Fails",
            result = TaskResult.failure("not found"),
        )

        val outcome = service.submitForResult(task).await()

        assertEquals(TaskResult.failure("not found"), outcome)
        val saved = service.findAll().single()
        assertEquals(TaskStatus.FAILURE, saved.status)
        assertEquals("not found", saved.result)
    }

    @Test
    fun `runs task even when registration fails`() = runBlocking {
        val failingRepository = object : TaskRepository {
            override fun save(taskEntity: TaskEntity): TaskEntity = error("repository unavailable")
            override fun update(taskEntity: TaskEntity): Int = 0
            override fun findById(id: Long): TaskEntity? = null
            override fun findAll(): List<TaskEntity> = emptyList()
            override fun deleteById(id: Long): Int = 0
            override fun deleteAll() = Unit
        }
        val failingService = TaskService(failingRepository, EventBus, fixture.dataAccessService)

        val outcome = failingService.submitForResult(
            testTask(
                name = "Unregistered",
                category = TaskCategory.SCAN,
                description = "Unregistered",
                result = TaskResult.success("ran"),
            )
        ).await()

        assertEquals(TaskResult.success("ran"), outcome)
        assertTrue(failingService.findAll().isEmpty())
    }

    @Test
    fun `stop cancels a running task and start restarts the runner`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val task = testTask(
            name = "Waiting",
            category = TaskCategory.SCAN,
            description = "Waits",
            action = {
                started.complete(Unit)
                release.await()
                TaskResult.success()
            },
        )

        val deferred = service.submitForResult(task)
        started.await()
        service.stop()

        assertThrows<CancellationException> {
            runBlocking { deferred.await() }
        }
        assertTrue(service.findAll().single().status == TaskStatus.RUNNING)

        service.start()
        val restarted = service.submitForResult(
            testTask(
                name = "After restart",
                category = TaskCategory.SCAN,
                description = "Runs after restart",
                result = TaskResult.success("ok"),
            )
        ).await()
        assertEquals(TaskStatus.SUCCESS, restarted.status)
    }

    @Test
    fun `increment and decrement publish loading state only on boundaries`() = runBlocking {
        val loadingStarted = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<me.vripper.event.LoadingTasks>().first()
        }
        service.increment()
        assertTrue(loadingStarted.await().loading)

        val loadingStopped = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<me.vripper.event.LoadingTasks>().first()
        }
        service.increment()
        service.decrement()
        service.decrement()

        assertFalse(loadingStopped.await().loading)
    }

    @Test
    fun `updates task lifecycle and emits events`() = runBlocking {
        val created = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<TaskChangeEvent>().first()
        }
        val saved = service.register(
            testTask(name = "Lifecycle", category = TaskCategory.QUEUE, description = "Lifecycle")
        )
        val createdChange = created.await().change
        assertEquals(StateChangeType.UPSERT, createdChange.type)
        assertEquals(saved.id, createdChange.id)
        assertEquals(saved.id, createdChange.item?.id)

        val runningEvent = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<TaskChangeEvent>().first()
        }
        service.markRunning(saved.id)
        val runningChange = runningEvent.await().change
        assertEquals(StateChangeType.UPSERT, runningChange.type)
        assertEquals(TaskStatus.RUNNING, runningChange.item?.status)
        assertEquals(TaskStatus.RUNNING, service.findAll().single().status)

        val completedEvent = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<TaskChangeEvent>().first()
        }
        service.complete(saved.id, TaskStatus.WARNING, "partial")
        val completed = completedEvent.await().change.item!!
        assertEquals(TaskStatus.WARNING, completed.status)
        assertEquals("partial", completed.result)
        assertEquals(TaskStatus.WARNING, service.findAll().single().status)
    }

    @Test
    fun `ignores updates for missing tasks`() {
        service.markRunning(9999)
        service.complete(9999, TaskStatus.SUCCESS, "ignored")

        assertTrue(service.findAll().isEmpty())
    }

    @Test
    fun `finds tasks asynchronously by post entity id and dismisses tasks`() = runBlocking {
        val first = service.register(testTask(name = "First", category = TaskCategory.QUEUE, description = "1", postEntityId = 12))
        val second = service.register(testTask(name = "Second", category = TaskCategory.QUEUE, description = "2", postEntityId = 12))
        val third = service.register(testTask(name = "Third", category = TaskCategory.QUEUE, description = "3", postEntityId = 13))

        assertEquals(3, service.findAllAsync().size)
        assertEquals(setOf(first.id, second.id), service.findByPostEntityIdAsync(12).map { it.id }.toSet())
        assertEquals(listOf(third.id), service.findByPostEntityIdAsync(13).map { it.id })

        val dismissed = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<TaskChangeEvent>().first()
        }
        service.dismissAsync(first.id)
        val dismissedChange = dismissed.await().change
        assertEquals(StateChangeType.DELETED, dismissedChange.type)
        assertEquals(first.id, dismissedChange.id)
        assertFalse(service.findAll().any { it.id == first.id })

        val cleared = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.subscribe<TaskChangeEvent>().first()
        }
        service.clearAsync()
        assertEquals(StateChangeType.CLEARED, cleared.await().change.type)
        assertTrue(service.findAll().isEmpty())

        service.register(testTask(name = "Again", category = TaskCategory.QUEUE, description = "again"))
        service.clear()
        assertTrue(service.findAll().isEmpty())
        assertNull(service.findAll().firstOrNull()?.id)
    }

    private fun testTask(
        name: String,
        category: TaskCategory,
        description: String,
        postEntityId: Long? = null,
        relatedPosts: List<TaskPostRef> = emptyList(),
        result: TaskResult = TaskResult.success(),
        action: suspend () -> TaskResult = { result },
    ): ITask = object : ITask {
        override val title = name
        override val category = category
        override val description = description
        override val postEntityId = postEntityId
        override val relatedPosts = relatedPosts
        override suspend fun run(): TaskResult = action()
    }
}
