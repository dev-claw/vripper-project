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
import me.vripper.event.EventBus
import me.vripper.services.DataAccessService
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import me.vripper.utilities.DatabaseManager
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime

/**
 * Shared SQLite + service wiring for coordinator/persistence regression tests. Each fixture
 * owns a temporary database file and tears down both actors before removing the file.
 */
internal class DownloadTestFixture : AutoCloseable {
    private val databaseFile: Path = Files.createTempFile("vripper-test", ".db")
    val postRepository = PostRepositoryImpl()
    val imageRepository = ImageRepositoryImpl()
    val dataAccessService: DataAccessService
    val downloadService: DownloadService

    init {
        val database = Database.connect("jdbc:sqlite:${databaseFile.toAbsolutePath()}")
        setDatabase(database)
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
        downloadService = DownloadService(settingsService, dataAccessService, RetryPolicyService(), EventBus)
    }

    fun savePost(
        vgPostId: Long,
        host: Byte,
        imageCount: Int = 1,
        addedOn: LocalDateTime = LocalDateTime.now(),
        done: Int = 0,
    ): PostEntity {
        val post = PostEntity(
            postTitle = "post $vgPostId",
            threadTitle = "thread",
            forum = "forum",
            url = "https://example.com/thread/$vgPostId",
            token = "token",
            vgPostId = vgPostId,
            vgThreadId = 1,
            total = imageCount,
            hosts = setOf("$host"),
            downloadDirectory = "/tmp",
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
        setDatabase(null)
        Files.deleteIfExists(databaseFile)
    }

    private fun setDatabase(database: Database?) {
        val field = DatabaseManager::class.java.getDeclaredField("database")
        field.isAccessible = true
        field.set(DatabaseManager, database)
    }
}
