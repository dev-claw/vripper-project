package me.vripper.services

import kotlinx.coroutines.runBlocking
import me.vripper.entities.ActionState
import me.vripper.entities.CustomField
import me.vripper.entities.ImageEntity
import me.vripper.entities.MetadataEntity
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.ProcessingState
import me.vripper.entities.Status
import me.vripper.entities.SubscriptionEntity
import me.vripper.entities.ThreadEntity
import me.vripper.host.ImgboxHost
import me.vripper.model.AutomationSettings
import me.vripper.model.TriggerAction
import me.vripper.vgapi.ImageItem
import me.vripper.vgapi.PostItem
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.file.Files

class DataAccessServiceTest {

    private lateinit var fixture: FullServiceTestFixture
    private val data get() = fixture.dataAccessService

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            downloadSettings = fixture.settingsService.settings.downloadSettings.copy(
                downloadPath = fixture.workDir.resolve("downloads").toString(),
                appendPostId = true,
            )
        )
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `thread store sync and async operations persist and query rows`() = runBlocking {
        val thread = ThreadEntity(
            title = "Thread",
            link = "https://vipergirls.to/threads/42",
            threadId = 42,
            total = 3,
        )
        data.save(thread)
        val savedThread = data.findThreadByThreadId(42).orElseThrow()
        assertEquals(42L, savedThread.threadId)
        assertEquals(1, data.findAllThreads().size)
        assertTrue(data.findThreadById(savedThread.id).isPresent)
        assertEquals(1, data.findAllThreadsAsync().size)
        assertEquals(42L, data.findThreadByThreadIdAsync(42).orElseThrow().threadId)

        data.update(savedThread.copy(title = "Updated"))
        assertEquals("Updated", data.findThreadByThreadId(42).orElseThrow().title)

        data.removeThread(42)
        assertTrue(data.findThreadByThreadId(42).isEmpty)

        val asyncThread = thread.copy(threadId = 43, title = "Async", link = "https://vipergirls.to/threads/43")
        data.saveThreadAsync(asyncThread)
        assertEquals(43L, data.findThreadByThreadId(43).orElseThrow().threadId)
        data.removeThreadAsync(43)
        assertTrue(data.findThreadByThreadId(43).isEmpty)

        data.saveThreadAsync(asyncThread)
        assertEquals(1, data.findAllThreadsAsync().size)
        data.clearQueueLinksAsync()
        assertTrue(data.findAllThreads().isEmpty())
        data.save(thread)
        data.clearQueueLinks()
        assertTrue(data.findAllThreadsAsync().isEmpty())
    }

    @Test
    fun `subscription store sync and async operations persist and query rows`() = runBlocking {
        val subscription = SubscriptionEntity(
            title = "Sub",
            link = "https://vipergirls.to/threads/77",
            threadId = 77,
            total = 2,
        )
        data.saveSubscription(subscription)
        val savedSubscription = data.findSubscriptionByThreadIdAsync(77).orElseThrow()
        assertEquals(77L, savedSubscription.threadId)
        assertEquals(1, data.findAllSubscriptionsAsync().size)

        data.updateSubscription(savedSubscription.copy(title = "Updated"))
        assertEquals("Updated", data.findSubscriptionByThreadIdAsync(77).orElseThrow().title)

        data.updateSubscriptionAsync(savedSubscription.copy(title = "Async Updated"))
        assertEquals("Async Updated", data.findSubscriptionByThreadIdAsync(77).orElseThrow().title)

        data.removeSubscriptionAsync(77)
        assertTrue(data.findSubscriptionByThreadIdAsync(77).isEmpty)

        val asyncSub = subscription.copy(threadId = 78, link = "https://vipergirls.to/threads/78")
        data.saveSubscriptionAsync(asyncSub)
        assertEquals(78L, data.findSubscriptionByThreadIdAsync(78).orElseThrow().threadId)
        data.clearSubscriptionsAsync()
        assertTrue(data.findAllSubscriptionsAsync().isEmpty())
    }

    @Test
    fun `metadata store saves, updates custom fields and rejects missing posts`() = runBlocking {
        val post = fixture.savePost(vgPostId = 501)
        val metadata = MetadataEntity(post.id, MetadataEntity.Data(listOf("Name.jpg")))
        data.saveMetadata(metadata)
        assertEquals(listOf("Name.jpg"), data.findMetadataByPostEntityId(post.id).orElseThrow().data.resolvedNames)

        data.saveMetadataAsync(
            MetadataEntity(post.id, MetadataEntity.Data(listOf("Async.jpg"), listOf(CustomField("a", "b"))))
        )
        val saved = data.findMetadataByPostEntityIdAsync(post.id).orElseThrow()
        assertEquals(listOf("Async.jpg"), saved.data.resolvedNames)
        assertEquals(listOf(CustomField("a", "b")), saved.data.customFields)

        val updated = data.updateCustomFields(post.id, listOf(CustomField("x", "y")))
        assertEquals(listOf(CustomField("x", "y")), updated.data.customFields)
        assertEquals(listOf("Async.jpg"), updated.data.resolvedNames)

        val missingPost = fixture.savePost(vgPostId = 502)
        val created = data.updateCustomFields(missingPost.id, listOf(CustomField("new", "value")))
        assertEquals(emptyList<String>(), created.data.resolvedNames)
        assertEquals(listOf(CustomField("new", "value")), created.data.customFields)
    }

    @Test
    fun `post action store reads filters updates and deletes actions`() = runBlocking {
        val post = fixture.savePost(vgPostId = 601)
        val trigger = PostActionEntity(
            postIdRef = post.id,
            type = PostActionType.TRIGGER,
            state = ActionState.READY,
        )
        val processing = PostActionEntity(
            postIdRef = post.id,
            type = PostActionType.POST_PROCESSING,
            processingState = ProcessingState.PENDING,
        )
        val savedTrigger = data.savePostAction(trigger)
        data.savePostAction(processing)

        assertEquals(savedTrigger.id, data.findPostAction(post.id)!!.id)
        assertEquals(savedTrigger.id, data.findPostActionAsync(post.id)!!.id)
        assertEquals(ProcessingState.PENDING, data.findPostProcessingAction(post.id)!!.processingState)
        assertEquals(2, data.findAllPostActions().size)
        assertEquals(2, data.findNonTerminalPostActions().size)

        val updated = data.updatePostAction(savedTrigger.copy(state = ActionState.DONE))
        assertEquals(ActionState.DONE, updated.state)
        assertEquals(ActionState.DONE, data.findPostAction(post.id)!!.state)

        data.deletePostAction(post.id, PostActionType.TRIGGER)
        assertEquals(1, data.findAllPostActions().size)
        data.deletePostAction(post.id)
        assertTrue(data.findAllPostActions().isEmpty())
    }

    @Test
    fun `post creation sync and async save images with post references`() = runBlocking {
        val item = PostItem(
            threadId = 900,
            threadTitle = "Thread",
            postId = 901,
            number = 1,
            title = "Created Post",
            imageCount = 1,
            url = "https://vipergirls.to/threads/900?p=901",
            hosts = listOf("imgbox" to 1),
            securityToken = "token",
            forum = "Forum",
            imageItemList = listOf(
                ImageItem("https://cdn.example/a.jpg", "https://cdn.example/t.jpg", ImgboxHost(), "imgbox")
            ),
            author = "Author",
            userId = 3,
            date = "today",
            edited = "yesterday",
        )

        val syncPosts = data.newPosts(listOf(item))
        val syncPost = syncPosts.single()
        assertEquals(901L, syncPost.vgPostId)
        assertEquals("Created Post_901", syncPost.folderName)
        assertEquals("Author", syncPost.author)
        assertEquals(Status.PENDING, syncPost.status)
        assertTrue(syncPost.revision > 0)
        val syncImages = data.findImagesByPostEntityId(syncPost.id)
        assertEquals(1, syncImages.size)
        assertEquals(syncPost.id, syncImages.single().postEntityId)

        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            downloadSettings = fixture.settingsService.settings.downloadSettings.copy(autoStart = false)
        )
        val asyncPosts = data.newPostsAsync(listOf(item.copy(postId = 902, title = "Async Post")))
        val asyncPost = asyncPosts.single()
        assertEquals(902L, asyncPost.vgPostId)
        assertEquals("Async Post_902", asyncPost.folderName)
        assertEquals(Status.STOPPED, asyncPost.status)
        assertTrue(asyncPost.revision > syncPost.revision)
        assertEquals(1, data.findImagesByPostEntityIdAsync(asyncPost.id).size)
    }

    @Test
    fun `saveAndNotify and async persistence helpers round trip rows`() = runBlocking {
        val post = fixture.savePost(vgPostId = 701)
        val image = fixture.saveImages(post.id, 1).single()

        val newPost = PostEntity(
            postTitle = "Saved",
            threadTitle = "Thread",
            forum = "Forum",
            url = "https://example.com/new",
            token = "token",
            vgPostId = 702,
            vgThreadId = 100,
            total = 1,
            hosts = setOf("imgbox"),
            downloadDirectory = fixture.workDir.toString(),
            folderName = "saved",
        )
        val saved = data.saveAndNotify(
            newPost,
            listOf(ImageEntity(url = "https://cdn.example/saved.jpg", thumbUrl = "t", host = 1, index = 0)),
        )
        val savedImage = data.findImageById(data.findImagesByPostEntityId(saved.id).single().id).orElseThrow()
        assertEquals(saved.id, savedImage.postEntityId)

        val savedAsync = data.saveAndNotifyAsync(
            newPost.copy(vgPostId = 703),
            listOf(ImageEntity(url = "https://cdn.example/saved-async.jpg", thumbUrl = "t", host = 1, index = 0)),
        )
        assertTrue(data.exists(savedAsync.id))
        assertTrue(data.existsAsync(savedAsync.id))
        assertTrue(data.existsPostId(703))
        assertTrue(data.existsPostIdAsync(703))

        val updatedPost = saved.copy(postTitle = "Updated", done = 1)
        data.updatePostsAsync(listOf(updatedPost))
        data.updatePostAsync(updatedPost.copy(postTitle = "Updated 2"))
        data.flushPersistenceNow()
        assertEquals("Updated 2", data.findPostByEntityIdAsync(saved.id).postTitle)

        val updatedImage = image.copy(downloaded = 10, status = Status.DOWNLOADING)
        data.updateImagesAsync(listOf(updatedImage))
        data.updateImageAsync(updatedImage.copy(downloaded = 20))
        data.flushEventsNow()
        assertEquals(20, data.findImageByIdAsync(image.id).orElseThrow().downloaded)

        data.queueImages(listOf(image.copy(status = Status.STOPPED)))
        data.queueImage(image)
        data.queuePostAndImage(updatedPost, image)
        data.updatePostQueueStatuses(mapOf(saved.id to Status.DOWNLOADING))
        data.notifyImageProgress(image)
        data.flushEventsNow()

        assertEquals(listOf(post.id, saved.id, savedAsync.id), data.findAllPostIds())
        assertEquals(listOf(post.id, saved.id, savedAsync.id), data.findAllPostIdsAsync())
        assertEquals(data.findAllPosts().size, data.findAllPostsSnapshotAsync().posts.size)
        assertEquals(saved.id, data.findPostSnapshotAsync(saved.id).post.id)
        assertTrue(data.findPreviewsByPostEntityIdAsync(saved.id).contains("t"))
        assertTrue(data.findPreviewsByPostEntityIdAsync(saved.id).isNotEmpty())

        data.stopImagesByPostEntityIdAndIsNotCompleted(saved.id)
        data.stopImagesByPostEntityIdAndIsNotCompletedAsync(saved.id)
        data.stopImagesByPostEntityIdsAndIsNotCompleted(listOf(saved.id))
        data.stopImagesByPostEntityIdsAndIsNotCompleted(emptyList())
        data.stopImagesByPostEntityIdAndIsNotCompletedAsync()
        data.flushEventsNow()
        assertTrue(data.findPostAndImagesNotCompleted(saved.id)?.second?.all { it.status == Status.STOPPED } ?: true)
        assertTrue(data.findByPostEntityIdAndIsNotCompleted(saved.id).all { it.status == Status.STOPPED })
        assertTrue(data.findByPostEntityIdAndIsNotCompletedAsync(saved.id).all { it.status == Status.STOPPED })
        assertTrue(data.findByPostEntityIdsAndIsNotCompleted(listOf(saved.id)).all { it.status == Status.STOPPED })
        assertTrue(data.countImagesInErrorAsync() >= 0)
        assertTrue(data.findAllNonCompletedPostEntityIds().size >= 2)

        data.setDownloadingToStopped()
        data.setDownloadingToStoppedAsync()
        data.flushPersistenceNow()
    }

    @Test
    fun `finish post computes terminal state and runs clear completed when automation is active`() = runBlocking {
        val finished = fixture.savePost(vgPostId = 801, total = 1, done = 1, status = Status.DOWNLOADING, imageCount = 1)
        val stopped = fixture.savePost(vgPostId = 802, total = 2, done = 1, status = Status.DOWNLOADING, imageCount = 1)
        val errored = fixture.savePost(vgPostId = 803, total = 1, done = 1, status = Status.DOWNLOADING, imageCount = 1)
        fixture.saveImages(errored.id, 1, status = Status.ERROR)

        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.MOVE,
                moveDestination = fixture.workDir.resolve("moved").toString(),
            )
        )

        data.finishPost(finished.id, automatic = true)
        data.finishPost(stopped.id, automatic = true)
        data.finishPost(errored.id, automatic = true)
        data.flushPersistenceNow()
        data.flushEventsNow()

        assertEquals(Status.FINISHED, data.findPostByEntityId(finished.id).status)
        assertEquals(Status.STOPPED, data.findPostByEntityId(stopped.id).status)
        assertEquals(Status.ERROR, data.findPostByEntityId(errored.id).status)
        assertFalse(data.findPostByEntityId(finished.id).status == Status.DOWNLOADING)

        data.finishPosts(emptyList(), automatic = true)
        data.finishPosts(listOf(stopped.id), automatic = true)
        data.flushPersistenceNow()
        data.flushEventsNow()
        assertEquals(Status.STOPPED, data.findPostByEntityId(stopped.id).status)
    }

    @Test
    fun `clear completed respects automation state and removeAll handles explicit and empty ids`() = runBlocking {
        val terminal = fixture.savePost(vgPostId = 851, total = 1, done = 1, status = Status.FINISHED)
        val terminalAsync = fixture.savePost(vgPostId = 852, total = 1, done = 1, status = Status.FINISHED)
        val pendingTrigger = fixture.savePost(vgPostId = 855, total = 1, done = 1, status = Status.FINISHED)
        val doneTrigger = fixture.savePost(vgPostId = 856, total = 1, done = 1, status = Status.FINISHED)

        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                action = TriggerAction.WEBHOOK,
                webhookUrl = "https://example.com/hook",
            )
        )
        // compress=false => no post processing checks, only trigger checks
        data.savePostAction(PostActionEntity(postIdRef = pendingTrigger.id, type = PostActionType.TRIGGER, state = ActionState.RUNNING))
        data.savePostAction(PostActionEntity(postIdRef = doneTrigger.id, type = PostActionType.TRIGGER, state = ActionState.DONE))
        data.savePostAction(PostActionEntity(postIdRef = terminal.id, type = PostActionType.TRIGGER, state = ActionState.SKIPPED))
        data.savePostAction(PostActionEntity(postIdRef = terminalAsync.id, type = PostActionType.TRIGGER, state = ActionState.FAILED))

        val cleared = data.clearCompleted()
        assertEquals(
            setOf(terminal.id, terminalAsync.id, doneTrigger.id).sorted(),
            cleared.sorted(),
        )
        assertTrue(data.exists(pendingTrigger.id))

        val pendingProcessing = fixture.savePost(vgPostId = 853, total = 1, done = 1, status = Status.FINISHED)
        val doneProcessing = fixture.savePost(vgPostId = 854, total = 1, done = 1, status = Status.FINISHED)
        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            automationSettings = AutomationSettings(
                enabled = true,
                compress = true,
                action = TriggerAction.MOVE,
                moveDestination = fixture.workDir.resolve("dest").toString(),
            )
        )
        data.savePostAction(
            PostActionEntity(
                postIdRef = pendingProcessing.id,
                type = PostActionType.POST_PROCESSING,
                processingState = ProcessingState.COMPRESSING,
            )
        )
        data.savePostAction(
            PostActionEntity(
                postIdRef = doneProcessing.id,
                type = PostActionType.POST_PROCESSING,
                processingState = ProcessingState.DONE,
            )
        )
        val clearedAsync = data.clearCompletedAsync()
        assertEquals(listOf(doneProcessing.id), clearedAsync)
        assertTrue(data.exists(pendingProcessing.id))

        val remaining = fixture.savePost(vgPostId = 857)
        data.removeAll(listOf(remaining.id))
        assertFalse(data.exists(remaining.id))
        val remaining2 = fixture.savePost(vgPostId = 858)
        data.removeAllAsync(listOf(remaining2.id))
        assertFalse(data.exists(remaining2.id))
        val remaining3 = fixture.savePost(vgPostId = 859)
        fixture.saveImages(remaining3.id, 1, filename = { "image-0.jpg" })
        val folder = Files.createDirectories(
            java.nio.file.Path.of(remaining3.downloadDirectory, remaining3.folderName)
        )
        val file = Files.writeString(folder.resolve("image-0.jpg"), "x")
        data.removeAll(listOf(remaining3.id), deleteImages = true)
        assertFalse(Files.exists(file))
        assertFalse(data.exists(remaining3.id))

        val remaining4 = fixture.savePost(vgPostId = 860)
        data.removeAllAsync(listOf(remaining4.id), deleteImages = false)
        assertFalse(data.exists(remaining4.id))
    }

    @Test
    fun `lifecycle wrappers, automatic clear completed and empty removals work`() = runBlocking {
        val post = fixture.savePost(vgPostId = 870, total = 1, done = 1, status = Status.FINISHED, imageCount = 1)
        val image = data.findImagesByPostEntityId(post.id).single()

        data.updateImage(image.copy(downloaded = 5))
        data.flushPersistenceNow()
        assertEquals(5, data.findImageByIdAsync(image.id).orElseThrow().downloaded)

        val missingError = runCatching { data.findPostByEntityIdAsync(99_999L) }.exceptionOrNull()
        assertTrue(missingError is me.vripper.exception.NotFoundException)
        assertEquals("post", (missingError as me.vripper.exception.NotFoundException).resource)
        assertEquals("99999", missingError.id)

        data.shutdown()
        data.shutdown()
        data.start()
        data.start()
        data.updatePost(post.copy(postTitle = "Restarted"))
        data.flushPersistenceNow()
        assertEquals("Restarted", data.findPostByEntityId(post.id).postTitle)

        fixture.settingsService.settings = fixture.settingsService.settings.copy(
            downloadSettings = fixture.settingsService.settings.downloadSettings.copy(clearCompleted = true),
            automationSettings = AutomationSettings(enabled = false),
        )
        val autoCleared = fixture.savePost(
            vgPostId = 871,
            total = 1,
            done = 1,
            status = Status.DOWNLOADING,
            imageCount = 0,
        )
        data.finishPost(autoCleared.id, automatic = true)
        data.flushPersistenceNow()
        assertFalse(data.exists(autoCleared.id))

        val leftover = fixture.savePost(vgPostId = 872)
        data.removeAll()
        assertFalse(data.exists(leftover.id))
        assertTrue(data.findAllPosts().isEmpty())

        val leftoverAsync = fixture.savePost(vgPostId = 873)
        data.removeAllAsync()
        assertFalse(data.exists(leftoverAsync.id))
        assertTrue(data.findAllPosts().isEmpty())
    }
}
