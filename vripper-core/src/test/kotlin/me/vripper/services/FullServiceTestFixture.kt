package me.vripper.services

import me.vripper.data.repositories.impl.ImageRepositoryImpl
import me.vripper.data.repositories.impl.MetadataRepositoryImpl
import me.vripper.data.repositories.impl.PostActionRepositoryImpl
import me.vripper.data.repositories.impl.PostRepositoryImpl
import me.vripper.data.repositories.impl.SubscriptionRepositoryImpl
import me.vripper.data.repositories.impl.TaskRepositoryImpl
import me.vripper.data.repositories.impl.ThreadRepositoryImpl
import me.vripper.data.tables.ImageTable
import me.vripper.data.tables.MetadataTable
import me.vripper.data.tables.PostActionTable
import me.vripper.data.tables.PostRevisionTable
import me.vripper.data.tables.PostTable
import me.vripper.data.tables.SubscriptionTable
import me.vripper.data.tables.TaskTable
import me.vripper.data.tables.ThreadTable
import me.vripper.entities.CustomField
import me.vripper.entities.ImageEntity
import me.vripper.entities.MetadataEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.entities.SubscriptionEntity
import me.vripper.entities.ThreadEntity
import me.vripper.event.EventBus
import me.vripper.testing.IsolatedDatabase
import me.vripper.utilities.DatabaseManager
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.Comparator

/**
 * Full SQLite + service wiring for service/integration tests. Owns a temporary database and a
 * temporary work directory; callers must close it to stop the persistence writer and clean up.
 */
internal class FullServiceTestFixture : AutoCloseable {
    private val databaseFile: Path = Files.createTempFile("vripper-full-test", ".db")
    private val isolatedDatabase: IsolatedDatabase = IsolatedDatabase.connect("jdbc:sqlite:${databaseFile.toAbsolutePath()}")
    private val database: Database get() = isolatedDatabase.database
    val workDir: Path = Files.createTempDirectory("vripper-full-test-files")
    val postRepository = PostRepositoryImpl()
    val imageRepository = ImageRepositoryImpl()
    val threadRepository = ThreadRepositoryImpl()
    val subscriptionRepository = SubscriptionRepositoryImpl()
    val metadataRepository = MetadataRepositoryImpl()
    val postActionRepository = PostActionRepositoryImpl()
    val taskRepository = TaskRepositoryImpl()
    val settingsService = SettingsService(EventBus)
    val dataAccessService: DataAccessService
    val taskService: TaskService
    val httpService = HTTPService().also { it.buildClientBuilder() }
    val retryPolicyService = RetryPolicyService()

    init {
        HTTPService.cookieStore.clear()
        transaction(database) {
            SchemaUtils.create(
                PostTable,
                PostRevisionTable,
                ImageTable,
                MetadataTable,
                PostActionTable,
                ThreadTable,
                SubscriptionTable,
                TaskTable,
            )
        }

        dataAccessService = DataAccessService(
            settingsService,
            postRepository,
            imageRepository,
            threadRepository,
            subscriptionRepository,
            metadataRepository,
            postActionRepository,
            EventBus,
        )
        taskService = TaskService(taskRepository, EventBus, dataAccessService)
    }

    fun savePost(
        vgPostId: Long = 1,
        vgThreadId: Long = 100,
        postTitle: String = "Post $vgPostId",
        threadTitle: String = "Thread",
        forum: String = "Forum",
        prefixId: String = "",
        url: String = "https://example.com/threads/$vgThreadId?p=$vgPostId",
        token: String = "token",
        total: Int = 1,
        done: Int = 0,
        status: Status = Status.STOPPED,
        downloadDirectory: String = workDir.resolve("downloads").toString(),
        folderName: String = "post-$vgPostId",
        host: Byte = 1,
        addedOn: LocalDateTime = LocalDateTime.now(),
        imageCount: Int = 0,
    ): PostEntity {
        val post = PostEntity(
            postTitle = postTitle,
            threadTitle = threadTitle,
            forum = forum,
            prefixId = prefixId,
            url = url,
            token = token,
            vgPostId = vgPostId,
            vgThreadId = vgThreadId,
            total = total,
            hosts = setOf("$host"),
            downloadDirectory = downloadDirectory,
            addedOn = addedOn,
            folderName = folderName,
            status = status,
            done = done,
            author = "Author",
            userId = 7,
            postDate = "today",
            edited = "yesterday",
        )
        val saved = DatabaseManager.writeTransaction {
            postRepository.save(listOf(post)).first()
        }
        if (imageCount > 0) {
            saveImages(saved.id, imageCount, host)
        }
        return saved
    }

    fun saveImages(
        postEntityId: Long,
        count: Int,
        host: Byte = 1,
        status: Status = Status.STOPPED,
        filename: (Int) -> String = { index -> "image-$index.jpg" },
        thumbUrl: (Int) -> String = { index -> "https://example.com/thumb-$index.jpg" },
    ): List<ImageEntity> {
        val images = (0 until count).map { index ->
            ImageEntity(
                url = "https://example.com/$postEntityId-$index.jpg",
                thumbUrl = thumbUrl(index),
                host = host,
                index = index,
                postEntityId = postEntityId,
                status = status,
                filename = filename(index),
            )
        }
        DatabaseManager.writeTransaction {
            imageRepository.save(images)
        }
        return DatabaseManager.readTransaction {
            imageRepository.findByPostEntityId(postEntityId)
        }
    }

    fun saveMetadata(
        postEntityId: Long,
        resolvedNames: List<String> = emptyList(),
        customFields: List<CustomField> = emptyList(),
    ): MetadataEntity {
        val metadata = MetadataEntity(
            postIdRef = postEntityId,
            data = MetadataEntity.Data(resolvedNames, customFields),
        )
        dataAccessService.saveMetadata(metadata)
        return metadata
    }

    fun saveThread(
        threadId: Long = 100,
        title: String = "Thread",
        link: String = "https://vipergirls.to/threads/$threadId",
        newestPostId: Long = 0,
        total: Int = 1,
        replyCount: Int = 0,
    ): ThreadEntity {
        val thread = ThreadEntity(
            title = title,
            link = link,
            threadId = threadId,
            total = total,
            newestPostId = newestPostId,
            replyCount = replyCount,
        )
        dataAccessService.save(thread)
        return dataAccessService.findThreadByThreadId(threadId).orElseThrow()
    }

    fun executeSql(sql: String) {
        transaction(database) {
            exec(sql)
        }
    }

    fun saveSubscription(
        threadId: Long = 100,
        title: String = "Subscription",
        link: String = "https://vipergirls.to/threads/$threadId",
        newestPostId: Long = 0,
        total: Int = 1,
        replyCount: Int = 0,
    ): SubscriptionEntity {
        val subscription = SubscriptionEntity(
            title = title,
            link = link,
            threadId = threadId,
            total = total,
            newestPostId = newestPostId,
            replyCount = replyCount,
        )
        dataAccessService.saveSubscription(subscription)
        return DatabaseManager.readTransaction {
            subscriptionRepository.findByThreadId(threadId)
        }.orElseThrow()
    }

    override fun close() {
        runCatching { taskService.stop() }
        runCatching { dataAccessService.shutdown() }
        runCatching { httpService.closeClient() }
        runCatching { HTTPService.cookieStore.clear() }
        runCatching { isolatedDatabase.close() }
        Files.deleteIfExists(databaseFile)
        Files.deleteIfExists(Path.of("$databaseFile-wal"))
        Files.deleteIfExists(Path.of("$databaseFile-shm"))
        runCatching {
            Files.walk(workDir).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }
}
