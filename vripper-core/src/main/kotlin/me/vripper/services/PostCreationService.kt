package me.vripper.services

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.vripper.data.repositories.ImageRepository
import me.vripper.data.repositories.PostRepository
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.event.EventBus
import me.vripper.event.PostCreateEvent
import me.vripper.utilities.PathUtils
import me.vripper.utilities.PathUtils.sanitize
import me.vripper.vgapi.PostItem
import org.jetbrains.exposed.sql.Transaction
import kotlin.io.path.pathString

/**
 * Builds and persists new posts with their image rows. Kept separate from the download
 * persistence path because post creation happens once per post and always runs in a direct
 * write transaction rather than the write-behind queue.
 */
internal class PostCreationService(
    private val settingsService: SettingsService,
    private val database: DatabaseExecutor,
    private val postRepository: PostRepository,
    private val imageRepository: ImageRepository,
    private val eventBus: EventBus,
) {
    private val newPostsMutex = Mutex()

    private fun Transaction.savePostAndImages(
        postEntity: PostEntity,
        images: List<ImageEntity>,
    ): PostEntity {
        val savedPost = postRepository.save(listOf(postEntity)).first()
        imageRepository.save(images.map { it.copy(postEntityId = savedPost.id) })
        return savedPost
    }

    fun saveAndNotify(postEntity: PostEntity, images: List<ImageEntity>): PostEntity {
        val savedPost = database.writeTransaction { savePostAndImages(postEntity, images) }
        eventBus.publishEvent(PostCreateEvent(listOf(savedPost)))
        return savedPost
    }

    suspend fun saveAndNotifyAsync(postEntity: PostEntity, images: List<ImageEntity>): PostEntity {
        val savedPost = database.writeTransactionAsync { savePostAndImages(postEntity, images) }
        eventBus.publishEvent(PostCreateEvent(listOf(savedPost)))
        return savedPost
    }

    private fun Transaction.saveNewPosts(
        posts: Map<PostEntity, List<ImageEntity>>,
    ): List<PostEntity> {
        val imagesByVgPostId = posts.entries.associate { (postEntity, images) ->
            postEntity.vgPostId to images
        }
        val savedPosts = postRepository.save(posts.keys.toList())
        savedPosts.forEach { postEntity ->
            imagesByVgPostId[postEntity.vgPostId]?.let { images ->
                imageRepository.save(images.map { it.copy(postEntityId = postEntity.id) })
            }
        }
        return savedPosts
    }

    @Synchronized
    fun newPosts(postItems: List<PostItem>): List<PostEntity> {
        val posts = buildPosts(postItems)
        val savedPosts = database.writeTransaction { saveNewPosts(posts) }
        eventBus.publishEvent(PostCreateEvent(savedPosts))
        return savedPosts
    }

    suspend fun newPostsAsync(postItems: List<PostItem>): List<PostEntity> {
        val savedPosts = newPostsMutex.withLock {
            val posts = buildPosts(postItems)
            database.writeTransactionAsync { saveNewPosts(posts) }
        }
        eventBus.publishEvent(PostCreateEvent(savedPosts))
        return savedPosts
    }

    private fun buildPosts(postItems: List<PostItem>): Map<PostEntity, List<ImageEntity>> {
        val settings = settingsService.settings
        return postItems.associate { postItem ->
            val postEntity = PostEntity(
                postTitle = postItem.title,
                url = postItem.url,
                token = postItem.securityToken,
                vgPostId = postItem.postId,
                vgThreadId = postItem.threadId,
                total = postItem.imageCount,
                hosts = postItem.hosts.map { "${it.first} (${it.second})" }.toSet(),
                threadTitle = postItem.threadTitle,
                forum = postItem.forum,
                prefixId = postItem.prefixId,
                author = postItem.author,
                userId = postItem.userId,
                postDate = postItem.date,
                edited = postItem.edited,
                downloadDirectory = PathUtils.calculateDownloadPath(
                    postItem.forum,
                    postItem.prefixId,
                    postItem.threadTitle,
                    settings
                ).pathString,
                folderName = if (settings.downloadSettings.appendPostId) "${sanitize(postItem.title)}_${postItem.postId}" else sanitize(
                    postItem.title
                )
            )
            val imageEntities = postItem.imageItemList.mapIndexed { index, imageItem ->
                ImageEntity(
                    url = imageItem.mainLink,
                    thumbUrl = imageItem.thumbLink,
                    host = imageItem.host.hostId,
                    index = index,
                )
            }
            Pair(postEntity, imageEntities)
        }
    }
}
