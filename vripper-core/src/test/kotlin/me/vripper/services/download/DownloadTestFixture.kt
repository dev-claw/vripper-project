package me.vripper.services.download

import me.vripper.data.repositories.impl.ImageRepositoryImpl
import me.vripper.data.repositories.impl.MetadataRepositoryImpl
import me.vripper.data.repositories.impl.PostActionRepositoryImpl
import me.vripper.data.repositories.impl.PostRepositoryImpl
import me.vripper.data.repositories.impl.SubscriptionRepositoryImpl
import me.vripper.data.repositories.impl.ThreadRepositoryImpl
import me.vripper.data.tables.ImageTable
import me.vripper.data.tables.PostRevisionTable
import me.vripper.data.tables.PostTable
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.event.EventBus
import me.vripper.host.HostRegistry
import me.vripper.model.DownloadSettings
import me.vripper.model.Settings
import me.vripper.model.SystemSettings
import me.vripper.services.DataAccessService
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import me.vripper.testing.IsolatedDatabase
import me.vripper.utilities.DatabaseManager
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.Comparator

/**
 * Shared SQLite + service wiring for coordinator/persistence regression tests. Each fixture
 * owns a temporary database file and tears down both actors before removing the file.
 */
internal class DownloadTestFixture(
    hostRegistry: HostRegistry? = null,
) : AutoCloseable {
    val workDir: Path = Files.createTempDirectory("vripper-test-files")
    private val databaseFile: Path = workDir.resolve("test.db")
    private val isolatedDatabase: IsolatedDatabase = IsolatedDatabase.connect("jdbc:sqlite:${databaseFile.toAbsolutePath()}")
    val postRepository = PostRepositoryImpl()
    val imageRepository = ImageRepositoryImpl()
    val settingsService: SettingsService
    val retryPolicyService = RetryPolicyService()
    val dataAccessService: DataAccessService
    val downloadService: DownloadService

    init {
        transaction { SchemaUtils.create(PostTable, PostRevisionTable, ImageTable) }

        settingsService = SettingsService(EventBus)
        settingsService.settings = Settings(
            downloadSettings = DownloadSettings(downloadPath = workDir.resolve("downloads").toString()),
            systemSettings = SystemSettings(tempPath = workDir.resolve("temp").toString()),
        )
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
        downloadService = DownloadService(
            settingsService,
            dataAccessService,
            retryPolicyService,
            EventBus,
            hostRegistry,
        )
    }

    fun savePost(
        vgPostId: Long,
        host: Byte,
        imageCount: Int = 1,
        addedOn: LocalDateTime = LocalDateTime.now(),
        done: Int = 0,
        total: Int = imageCount,
    ): PostEntity {
        val post = PostEntity(
            postTitle = "post $vgPostId",
            threadTitle = "thread",
            forum = "forum",
            url = "https://example.com/thread/$vgPostId",
            token = "token",
            vgPostId = vgPostId,
            vgThreadId = 1,
            total = total,
            hosts = setOf("$host"),
            downloadDirectory = workDir.resolve("downloads").toString(),
            folderName = "folder-$vgPostId",
            addedOn = addedOn,
            done = done,
        )
        return DatabaseManager.writeTransaction {
            val saved = postRepository.save(listOf(post)).first()
            imageRepository.save(
                (0 until imageCount).map { index ->
                    ImageEntity(
                        url = "https://example.com/$vgPostId-$index.jpg",
                        thumbUrl = "https://example.com/$vgPostId-$index-thumb.jpg",
                        host = host,
                        index = index,
                        postEntityId = saved.id,
                    )
                }
            )
            saved
        }
    }

    override fun close() {
        downloadService.awaitPostStatusReconciliation()
        downloadService.shutdown()
        dataAccessService.shutdown()
        isolatedDatabase.close()
        runCatching {
            Files.walk(workDir).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }
}
