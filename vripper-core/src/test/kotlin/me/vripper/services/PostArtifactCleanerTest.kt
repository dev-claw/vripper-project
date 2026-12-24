package me.vripper.services

import me.vripper.entities.ArtifactType
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostActionType
import me.vripper.entities.PostEntity
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class PostArtifactCleanerTest {

    private lateinit var fixture: FullServiceTestFixture
    private lateinit var cleaner: PostArtifactCleaner

    @BeforeEach
    fun setUp() {
        fixture = FullServiceTestFixture()
        cleaner = cleaner { postEntityId ->
            runCatching { fixture.dataAccessService.findPostByEntityId(postEntityId) }.getOrNull()
        }
    }

    @AfterEach
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `deletes matching images and empty folders while preserving other files`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 2, filename = { "image-$it.jpg" })
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image-0.jpg"), "0")
        Files.writeString(folder.resolve("image-1.jpg"), "1")
        Files.writeString(folder.resolve("keep.txt"), "keep")

        cleaner.deletePostImages(listOf(post.id))

        assertTrue(Files.exists(folder))
        assertFalse(Files.exists(folder.resolve("image-0.jpg")))
        assertFalse(Files.exists(folder.resolve("image-1.jpg")))
        assertEquals("keep", Files.readString(folder.resolve("keep.txt")))
    }

    @Test
    fun `deletes empty original folder when all its images match`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 1, filename = { "image.jpg" })
        val folder = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(folder.resolve("image.jpg"), "data")

        cleaner.deletePostImages(listOf(post.id))

        assertFalse(Files.exists(folder))
    }

    @Test
    fun `cleans trigger and processing artifact folders and regular files`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 2, filename = { "a-$it.jpg" })
        val original = Files.createDirectories(Path.of(post.downloadDirectory, post.folderName))
        Files.writeString(original.resolve("a-0.jpg"), "0")
        val triggerFolder = Files.createDirectories(fixture.workDir.resolve("trigger-folder"))
        Files.writeString(triggerFolder.resolve("a-1.jpg"), "1")
        val processingFolder = Files.createDirectories(fixture.workDir.resolve("processing-folder"))
        Files.writeString(processingFolder.resolve("a-1.jpg"), "1")
        Files.writeString(processingFolder.resolve("other.txt"), "other")
        val triggerFile = Files.writeString(fixture.workDir.resolve("trigger-file.zip"), "zip")
        val processingFile = Files.writeString(fixture.workDir.resolve("processing-file.zip"), "zip")

        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.TRIGGER,
                artifactPath = triggerFolder.toString(),
                artifactType = ArtifactType.FOLDER,
            )
        )
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                artifactPath = processingFolder.toString(),
                artifactType = ArtifactType.FOLDER,
            )
        )

        cleaner.deletePostImages(listOf(post.id))

        assertFalse(Files.exists(original))
        assertFalse(Files.exists(triggerFolder))
        assertTrue(Files.exists(processingFolder))
        assertFalse(Files.exists(processingFolder.resolve("a-1.jpg")))
        assertEquals("other", Files.readString(processingFolder.resolve("other.txt")))
        assertTrue(Files.exists(triggerFile))
        assertTrue(Files.exists(processingFile))
    }

    @Test
    fun `deletes non zip artifact archive paths and generated sibling archives`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 1, filename = { "image.jpg" })
        val folder = Path.of(post.downloadDirectory, post.folderName)
        Files.createDirectories(folder.parent)
        val originalZip = Files.writeString(folder.resolveSibling("${post.folderName}.zip"), "zip")
        val tempZip = Files.writeString(folder.resolveSibling("${post.folderName}.zip.tmp"), "tmp")
        val triggerArchive = Files.writeString(fixture.workDir.resolve("trigger.zip"), "zip")
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.TRIGGER,
                artifactPath = triggerArchive.toString(),
                artifactType = ArtifactType.FOLDER,
            )
        )

        cleaner.deletePostImages(listOf(post.id))

        assertFalse(Files.exists(originalZip))
        assertFalse(Files.exists(tempZip))
        assertFalse(Files.exists(triggerArchive))
    }

    @Test
    fun `keeps processing zip and trigger zip artifacts`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 1, filename = { "image.jpg" })
        val folder = Path.of(post.downloadDirectory, post.folderName)
        Files.createDirectories(folder.parent)
        val generatedZip = Files.writeString(folder.resolveSibling("${post.folderName}.zip"), "generated")
        val processingZip = Files.writeString(fixture.workDir.resolve("processing.zip"), "processing")
        val triggerZip = Files.writeString(fixture.workDir.resolve("trigger.zip"), "trigger")
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                artifactPath = processingZip.toString(),
                artifactType = ArtifactType.ZIP,
            )
        )
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.TRIGGER,
                artifactPath = triggerZip.toString(),
                artifactType = ArtifactType.ZIP,
            )
        )

        cleaner.deletePostImages(listOf(post.id))

        assertTrue(Files.exists(generatedZip))
        assertTrue(Files.exists(processingZip))
        assertTrue(Files.exists(triggerZip))
    }

    @Test
    fun `deletes processing zip path when artifact type is not zip and removes generated zip`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 1, filename = { "image.jpg" })
        val folder = Path.of(post.downloadDirectory, post.folderName)
        Files.createDirectories(folder.parent)
        val generatedZip = Files.writeString(folder.resolveSibling("${post.folderName}.zip"), "generated")
        val processingArchive = Files.writeString(fixture.workDir.resolve("processing.zip"), "processing")
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                artifactPath = processingArchive.toString(),
                artifactType = null,
            )
        )

        cleaner.deletePostImages(listOf(post.id))

        assertFalse(Files.exists(generatedZip))
        assertFalse(Files.exists(processingArchive))
    }

    @Test
    fun `deletes regular file original folder and folder artifacts by directory detection`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 1, filename = { "image.jpg" })
        val folder = Path.of(post.downloadDirectory, post.folderName)
        Files.createDirectories(folder.parent)
        Files.writeString(folder, "unexpected file")
        val artifactDir = Files.createDirectories(fixture.workDir.resolve("detected-folder"))
        Files.writeString(artifactDir.resolve("image.jpg"), "data")
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.TRIGGER,
                artifactPath = artifactDir.toString(),
                artifactType = null,
            )
        )

        cleaner.deletePostImages(listOf(post.id))

        assertFalse(Files.exists(folder))
        assertFalse(Files.exists(artifactDir))
    }

    @Test
    fun `ignores missing posts blank artifact paths and malformed paths`() {
        val post = fixture.savePost(vgPostId = 1)
        fixture.saveImages(post.id, count = 1, filename = { "image.jpg" })
        fixture.workDir.resolve("unused.jpg").let { Files.writeString(it, "x") }
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.TRIGGER,
                artifactPath = "",
                artifactType = ArtifactType.ZIP,
            )
        )
        fixture.dataAccessService.savePostAction(
            PostActionEntity(
                postIdRef = post.id,
                type = PostActionType.POST_PROCESSING,
                artifactPath = "bad\u0000path",
                artifactType = ArtifactType.FOLDER,
            )
        )

        cleaner.deletePostImages(listOf(9999, post.id))

        assertTrue(Files.exists(fixture.workDir.resolve("unused.jpg")))
    }

    @Test
    fun `returns safely when repositories fail`() {
        val post = PostEntity(
            postTitle = "t",
            threadTitle = "t",
            forum = "f",
            url = "url",
            token = "token",
            vgPostId = 1,
            vgThreadId = 1,
            total = 0,
            hosts = emptySet(),
            downloadDirectory = fixture.workDir.toString(),
            folderName = "folder",
        )
        val broken = PostArtifactCleaner(
            database = DatabaseExecutor(),
            imageRepository = object : me.vripper.data.repositories.ImageRepository {
                override fun save(imageEntity: me.vripper.entities.ImageEntity) = error("fail")
                override fun save(imageEntities: List<me.vripper.entities.ImageEntity>) = error("fail")
                override fun update(imageEntity: me.vripper.entities.ImageEntity) = error("fail")
                override fun update(imageEntities: List<me.vripper.entities.ImageEntity>) = error("fail")
                override fun findById(id: Long) = error("fail")
                override fun findByPostEntityId(postEntityId: Long) = error("fail")
                override fun findPreviewThumbUrlsByPostEntityId(postEntityId: Long) = error("fail")
                override fun countError() = error("fail")
                override fun findErrorIds() = error("fail")
                override fun countByPostEntityIdAndIsError(postEntityId: Long) = error("fail")
                override fun countErrorsByPostEntityIds(postEntityIds: List<Long>) = error("fail")
                override fun findByPostEntityIdAndIsError(postEntityId: Long) = error("fail")
                override fun findByPostEntityIdAndIsNotCompleted(postEntityId: Long) = error("fail")
                override fun findByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>) = error("fail")
                override fun stopByPostEntityIdAndIsNotCompleted(postEntityId: Long) = error("fail")
                override fun stopByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>) = error("fail")
                override fun stopByPostEntityIdAndIsNotCompleted() = error("fail")
                override fun deleteAllByPostEntityId(postEntityId: Long) = error("fail")
                override fun deleteAllByPostEntityId(postEntityIds: List<Long>) = error("fail")
            },
            postActionRepository = object : me.vripper.data.repositories.PostActionRepository {
                override fun save(postAction: PostActionEntity) = error("fail")
                override fun update(postAction: PostActionEntity) = error("fail")
                override fun findByPostIdAndType(postIdRef: Long, type: PostActionType) = error("fail")
                override fun findAll() = error("fail")
                override fun findNonTerminal() = error("fail")
                override fun deleteByPostId(postIdRef: Long) = error("fail")
                override fun deleteByPostIdAndType(postIdRef: Long, type: PostActionType) = error("fail")
                override fun deleteAllByPostIds(postIds: List<Long>) = error("fail")
            },
            findPost = { postEntityId ->
                if (postEntityId == 1L) post else null
            },
        )

        broken.deletePostImages(listOf(1))

        assertTrue(Files.exists(fixture.workDir))
    }

    private fun cleaner(findPost: (Long) -> PostEntity?): PostArtifactCleaner =
        PostArtifactCleaner(
            database = DatabaseExecutor(),
            imageRepository = fixture.imageRepository,
            postActionRepository = fixture.postActionRepository,
            findPost = findPost,
        )
}
