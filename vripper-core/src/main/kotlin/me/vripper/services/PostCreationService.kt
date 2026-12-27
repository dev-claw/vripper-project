package me.vripper.services

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.utilities.PathUtils
import me.vripper.utilities.PathUtils.sanitize
import me.vripper.vgapi.PostItem
import kotlin.io.path.pathString

/**
 * Builds new posts and their images and persists them through the single revision-owning
 * [PersistenceWriter]. Initial status is chosen atomically at creation time so auto-started
 * posts are created as PENDING rather than briefly appearing STOPPED.
 */
internal class PostCreationService(
    private val settingsService: SettingsService,
    private val persistenceWriter: PersistenceWriter,
) {
    private val newPostsMutex = Mutex()

    fun saveAndNotify(postEntity: PostEntity, images: List<ImageEntity>): PostEntity =
        persistenceWriter.createPosts(listOf(postEntity to images)).first()

    suspend fun saveAndNotifyAsync(postEntity: PostEntity, images: List<ImageEntity>): PostEntity =
        withContext(Dispatchers.IO) { saveAndNotify(postEntity, images) }

    @Synchronized
    fun newPosts(postItems: List<PostItem>): List<PostEntity> {
        val posts = buildPosts(postItems)
        return persistenceWriter.createPosts(posts)
    }

    suspend fun newPostsAsync(postItems: List<PostItem>): List<PostEntity> =
        newPostsMutex.withLock {
            withContext(Dispatchers.IO) { newPosts(postItems) }
        }

    private fun buildPosts(postItems: List<PostItem>): List<Pair<PostEntity, List<ImageEntity>>> {
        val settings = settingsService.settings
        val initialStatus = if (settings.downloadSettings.autoStart) Status.PENDING else Status.STOPPED
        return postItems.map { postItem ->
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
                status = initialStatus,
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
            postEntity to imageEntities
        }
    }
}
