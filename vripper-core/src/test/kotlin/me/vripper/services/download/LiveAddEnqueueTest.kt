package me.vripper.services.download

import me.vripper.data.repositories.impl.ImageRepositoryImpl
import me.vripper.data.repositories.impl.MetadataRepositoryImpl
import me.vripper.data.repositories.impl.PostActionRepositoryImpl
import me.vripper.data.repositories.impl.PostRepositoryImpl
import me.vripper.data.repositories.impl.SubscriptionRepositoryImpl
import me.vripper.data.repositories.impl.ThreadRepositoryImpl
import me.vripper.data.tables.ImageTable
import me.vripper.data.tables.PostTable
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.services.DataAccessService
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import me.vripper.utilities.DatabaseManager
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.file.Files

class LiveAddEnqueueTest {

    private lateinit var dataAccessService: DataAccessService
    private lateinit var queueManager: QueueManager
    private lateinit var downloadService: DownloadService
    private lateinit var databaseFile: java.nio.file.Path
    private val postRepository = PostRepositoryImpl()
    private val imageRepository = ImageRepositoryImpl()

    @BeforeEach
    fun setUp() {
        databaseFile = Files.createTempFile("vripper-live-add", ".db")
        val database = Database.connect("jdbc:sqlite:${databaseFile.toAbsolutePath()}")
        val field = DatabaseManager::class.java.getDeclaredField("database")
        field.isAccessible = true
        field.set(DatabaseManager, database)
        transaction { SchemaUtils.create(PostTable, ImageTable) }

        val settingsService = SettingsService(EventBus)
        dataAccessService = DataAccessService(
            settingsService,
            postRepository,
            imageRepository,
            ThreadRepositoryImpl(),
            SubscriptionRepositoryImpl(),
            MetadataRepositoryImpl(),
            PostActionRepositoryImpl(),
            EventBus,
        )
        queueManager = QueueManager(dataAccessService, emptyList(), settingsService, RetryPolicyService(), EventBus)
        downloadService = DownloadService(settingsService, dataAccessService, queueManager, EventBus)
    }

    @AfterEach
    fun tearDown() {
        val field = DatabaseManager::class.java.getDeclaredField("database")
        field.isAccessible = true
        field.set(DatabaseManager, null)
        Files.deleteIfExists(databaseFile)
    }

    @Test
    fun `newly added posts are enqueued even while other posts are already queued`() {
        val first = savePost(vgPostId = 1, host = 1)
        val second = savePost(vgPostId = 2, host = 2)

        downloadService.restartAll(listOf(first))
        assertTrue(queueManager.pending().any { it.postEntityId == first.id })

        downloadService.restartAll(listOf(second))
        val pending = queueManager.pending()
        assertTrue(pending.any { it.postEntityId == first.id })
        assertTrue(pending.any { it.postEntityId == second.id })
        assertEquals(2, pending.size)
    }

    @Test
    fun `deferred post is reconciled to pending instead of staying downloading`() {
        val running = savePost(vgPostId = 1, host = 1)
        val queued = savePost(vgPostId = 2, host = 1)

        downloadService.restartAll(listOf(running, queued))

        val stale = dataAccessService.findPostByEntityId(queued.id)
        stale.status = Status.DOWNLOADING
        dataAccessService.updatePost(stale)

        downloadService.move(queued.id, MovePosition.TOP)
        queueManager.reconcilePostStatuses()

        assertEquals(Status.PENDING, dataAccessService.findPostByEntityId(queued.id).status)
    }

    private fun savePost(vgPostId: Long, host: Byte): PostEntity {
        val post = PostEntity(
            postTitle = "post $vgPostId",
            threadTitle = "thread",
            forum = "forum",
            url = "https://example.com/thread/$vgPostId",
            token = "token",
            vgPostId = vgPostId,
            vgThreadId = 1,
            total = 1,
            hosts = setOf("$host"),
            downloadDirectory = "/tmp",
            folderName = "folder-$vgPostId",
        )
        return DatabaseManager.writeTransaction {
            val saved = postRepository.save(listOf(post)).first()
            imageRepository.save(
                listOf(
                    ImageEntity(
                        url = "https://example.com/$vgPostId.jpg",
                        thumbUrl = "https://example.com/$vgPostId-thumb.jpg",
                        host = host,
                        index = 0,
                        postEntityId = saved.id,
                    )
                )
            )
            saved
        }
    }
}
