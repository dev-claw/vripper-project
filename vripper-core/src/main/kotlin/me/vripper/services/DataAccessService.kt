package me.vripper.services

import me.vripper.data.repositories.ImageRepository
import me.vripper.data.repositories.MetadataRepository
import me.vripper.data.repositories.PostActionRepository
import me.vripper.data.repositories.PostRepository
import me.vripper.data.repositories.SubscriptionRepository
import me.vripper.data.repositories.ThreadRepository
import me.vripper.entities.*
import me.vripper.event.*
import me.vripper.model.StateSnapshot
import me.vripper.vgapi.PostItem
import java.util.*

internal data class PostsSnapshot(
    val revision: Long,
    val posts: List<PostEntity>,
    val metadata: List<MetadataEntity>,
)

internal data class PostSnapshot(
    val post: PostEntity,
    val metadata: MetadataEntity?,
)

/**
 * Compatibility façade for persistence callers. Download-pipeline operations delegate to the
 * write-behind [PersistenceWriter] (exposed narrowly through [DownloadPersistence]); post
 * lifecycle, artifact cleanup, metadata/actions, threads, and subscriptions live in focused
 * collaborators so this class stays a thin routing layer.
 */
internal class DataAccessService(
    private val settingsService: SettingsService,
    private val postRepository: PostRepository,
    private val imageRepository: ImageRepository,
    private val threadRepository: ThreadRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val metadataRepository: MetadataRepository,
    private val postActionRepository: PostActionRepository,
    private val eventBus: EventBus,
) : DownloadPersistence {

    private val persistenceWriter = PersistenceWriter(
        postRepository,
        imageRepository,
        metadataRepository,
        postActionRepository,
        eventBus,
    )

    init {
        persistenceWriter.start()
    }

    private val db = DatabaseExecutor()

    private val postArtifactCleaner = PostArtifactCleaner(
        database = db,
        imageRepository = imageRepository,
        postActionRepository = postActionRepository,
        findPost = { id -> runCatching { findPostByEntityId(id) }.getOrNull() },
    )
    private val postCreation = PostCreationService(
        settingsService,
        persistenceWriter,
    )
    private val postDeletion = PostDeletionService(
        settingsService,
        db,
        persistenceWriter,
        postRepository,
        postActionRepository,
        postArtifactCleaner,
        eventBus,
    )
    private val metadataStore = MetadataStore(db, metadataRepository, eventBus)
    private val postActionStore = PostActionStore(db, postActionRepository)
    private val threadStore = ThreadStore(db, threadRepository, eventBus)
    private val subscriptionStore = SubscriptionStore(db, subscriptionRepository, eventBus)

    fun saveAndNotify(postEntity: PostEntity, images: List<ImageEntity>): PostEntity =
        postCreation.saveAndNotify(postEntity, images)

    suspend fun saveAndNotifyAsync(postEntity: PostEntity, images: List<ImageEntity>): PostEntity =
        postCreation.saveAndNotifyAsync(postEntity, images)

    /**
     * Flushes batched download progress synchronously. Call this before reading post or
     * image rows that may have pending in-memory updates (terminal states, restarts,
     * shutdown, tests).
     */
    override fun flushPersistenceNow() {
        persistenceWriter.flushPersistence()
    }

    internal fun flushEventsNow() {
        // Tests and shutdown paths expect "flush" to make all in-memory state observable,
        // including the write-behind buffers.
        persistenceWriter.flushPersistenceAndEvents()
    }

    /**
     * (Re)starts the persistence writer after [shutdown] stopped it. Idempotent; called from
     * `AppManager.start()` because a session switch stops and restarts in the same process.
     */
    internal fun start() {
        persistenceWriter.start()
    }

    /**
     * Flushes pending persistence/events and stops the writer thread. Call this before closing
     * the database (or ending a session) so no delayed flush can write into a database that
     * has already been replaced or closed. [start] restarts it for an in-process restart.
     */
    internal fun shutdown() {
        runCatching { persistenceWriter.shutdown() }
    }

    override fun updatePosts(postEntities: List<PostEntity>) {
        persistenceWriter.writePosts(postEntities)
    }

    suspend fun updatePostsAsync(postEntities: List<PostEntity>) {
        db.io { persistenceWriter.writePosts(postEntities) }
    }

    fun updatePost(postEntity: PostEntity) {
        persistenceWriter.writePost(postEntity)
    }

    suspend fun updatePostAsync(postEntity: PostEntity) {
        db.io { persistenceWriter.writePost(postEntity) }
    }

    fun save(threadEntity: ThreadEntity) = threadStore.save(threadEntity)

    suspend fun saveThreadAsync(threadEntity: ThreadEntity) = threadStore.saveThreadAsync(threadEntity)

    fun update(threadEntity: ThreadEntity) = threadStore.update(threadEntity)

    fun saveSubscription(subscriptionEntity: SubscriptionEntity) =
        subscriptionStore.saveSubscription(subscriptionEntity)

    suspend fun saveSubscriptionAsync(subscriptionEntity: SubscriptionEntity) =
        subscriptionStore.saveSubscriptionAsync(subscriptionEntity)

    fun updateSubscription(subscriptionEntity: SubscriptionEntity) =
        subscriptionStore.updateSubscription(subscriptionEntity)

    suspend fun updateSubscriptionAsync(subscriptionEntity: SubscriptionEntity) =
        subscriptionStore.updateSubscriptionAsync(subscriptionEntity)

    suspend fun removeSubscriptionAsync(threadId: Long) =
        subscriptionStore.removeSubscriptionAsync(threadId)

    suspend fun clearSubscriptionsAsync() = subscriptionStore.clearSubscriptionsAsync()

    suspend fun createSubscriptionSnapshotAsync(): StateSnapshot<SubscriptionEntity> =
        subscriptionStore.createSnapshotAsync()

    suspend fun findAllSubscriptionsAsync(): List<SubscriptionEntity> =
        subscriptionStore.findAllSubscriptionsAsync()

    suspend fun findSubscriptionByThreadIdAsync(threadId: Long): Optional<SubscriptionEntity> =
        subscriptionStore.findSubscriptionByThreadIdAsync(threadId)

    override fun updateImages(imageEntities: List<ImageEntity>) {
        persistenceWriter.writeImages(imageEntities)
    }

    suspend fun updateImagesAsync(imageEntities: List<ImageEntity>) {
        db.io { persistenceWriter.writeImages(imageEntities) }
    }

    /**
     * Queues image resets (materialization) for the next persistence batch instead of
     * synchronously blocking the coordinator on a transaction per post. Commands from the
     * coordinator are ordered in the writer mailbox before any later download result.
     */
    override fun queueImages(imageEntities: List<ImageEntity>) {
        persistenceWriter.queueImages(imageEntities)
    }

    override fun queueImage(imageEntity: ImageEntity) {
        persistenceWriter.queueImage(imageEntity)
    }

    /**
     * Batched post+image update used by the download hot path.
     *
     * The snapshots are queued on the persistence writer and written with the next batch
     * instead of committing one SQLite transaction per downloaded image. Callers that need
     * the row on disk immediately must use [flushPersistenceNow].
     */
    override fun queuePostAndImage(postEntity: PostEntity, imageEntity: ImageEntity) {
        persistenceWriter.queuePostAndImage(postEntity, imageEntity)
    }

    override fun updatePostQueueStatuses(statuses: Map<Long, Status>) {
        persistenceWriter.updatePostQueueStatuses(statuses)
    }

    /** Publishes an image progress snapshot to UI subscribers without marking it dirty. */
    override fun notifyImageProgress(imageEntity: ImageEntity) {
        persistenceWriter.queueImageNotification(imageEntity)
    }

    override fun updateImage(imageEntity: ImageEntity) {
        persistenceWriter.writeImage(imageEntity)
    }

    suspend fun updateImageAsync(imageEntity: ImageEntity) {
        db.io { persistenceWriter.writeImage(imageEntity) }
    }

    fun exists(postEntityId: Long): Boolean {
        return db.readTransaction { postRepository.existByPostEntityId(postEntityId) }
    }

    suspend fun existsAsync(postEntityId: Long): Boolean {
        return db.dbQuery { postRepository.existByPostEntityId(postEntityId) }
    }

    fun existsPostId(postId: Long): Boolean {
        return db.readTransaction { postRepository.existByPostId(postId) }
    }

    suspend fun existsPostIdAsync(postId: Long): Boolean {
        return db.dbQuery { postRepository.existByPostId(postId) }
    }

    fun newPosts(postItems: List<PostItem>): List<PostEntity> = postCreation.newPosts(postItems)

    suspend fun newPostsAsync(postItems: List<PostItem>): List<PostEntity> =
        postCreation.newPostsAsync(postItems)

    private fun resolveTerminalStatus(post: PostEntity, errorCount: Int): PostEntity =
        post.copy(
            status = when {
                errorCount > 0 -> Status.ERROR
                post.done < post.total -> Status.STOPPED
                else -> Status.FINISHED
            }
        )

    override fun finishPost(id: Long, automatic: Boolean) {
        // The writer mailbox serializes this command after every progress update for the post,
        // so the terminal status and counters are computed from the newest authoritative state
        // and committed together with the post's still-dirty image rows.
        val post = persistenceWriter.finishPost(id, ::resolveTerminalStatus)
        if (post.status == Status.FINISHED) {
            onPostsFinished(listOf(post), automatic)
        }
    }

    /**
     * Batched equivalent of [finishPost] for operations that affect many posts at once
     * (Stop All, multi-select stop). The writer flushes prior progress and performs a constant
     * number of queries instead of one read + one write transaction per post.
     */
    override fun finishPosts(postEntityIds: List<Long>, automatic: Boolean) {
        if (postEntityIds.isEmpty()) {
            return
        }
        val finished = persistenceWriter.finishPosts(postEntityIds, ::resolveTerminalStatus)
        onPostsFinished(finished, automatic)
    }

    private fun onPostsFinished(finished: List<PostEntity>, automatic: Boolean) {
        if (finished.isEmpty()) {
            return
        }
        val automation = settingsService.settings.automationSettings
        val clearCompleted = settingsService.settings.downloadSettings.clearCompleted && automatic
        finished.forEach { post ->
            if (automation.isActive() || automation.hasPostProcessing()) {
                eventBus.publishEvent(PostCompletedEvent(post.id))
            } else if (clearCompleted) {
                postDeletion.remove(listOf(post.id))
            }
        }
    }

    fun countErrorsByPostEntityId(postEntityId: Long): Int {
        return persistenceWriter.countErrorsByPostEntityId(postEntityId)
    }

    fun removeThread(threadId: Long) = threadStore.removeThread(threadId)

    suspend fun removeThreadAsync(threadId: Long) = threadStore.removeThreadAsync(threadId)

    fun clearCompleted(deleteImages: Boolean = false): List<Long> =
        postDeletion.clearCompleted(deleteImages)

    suspend fun clearCompletedAsync(deleteImages: Boolean = false): List<Long> =
        postDeletion.clearCompletedAsync(deleteImages)

    fun removeAll(postEntityIds: List<Long> = emptyList(), deleteImages: Boolean = false) =
        postDeletion.removeAll(postEntityIds, deleteImages)

    suspend fun removeAllAsync(postEntityIds: List<Long> = emptyList(), deleteImages: Boolean = false) =
        postDeletion.removeAllAsync(postEntityIds, deleteImages)

    fun stopImagesByPostEntityIdAndIsNotCompleted(postEntityId: Long) {
        persistenceWriter.stopImagesByPostEntityIdAndIsNotCompleted(postEntityId)
    }

    /**
     * Stops every unfinished image belonging to the given posts in one (chunked) update.
     * Used by multi-post stop so the operation does not issue one transaction per post.
     */
    override fun stopImagesByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>) {
        if (postEntityIds.isEmpty()) {
            return
        }
        persistenceWriter.stopImagesByPostEntityIdsAndIsNotCompleted(postEntityIds)
    }

    suspend fun stopImagesByPostEntityIdAndIsNotCompletedAsync(postEntityId: Long) {
        db.io { persistenceWriter.stopImagesByPostEntityIdAndIsNotCompleted(postEntityId) }
    }

    override fun stopImagesByPostEntityIdAndIsNotCompleted() {
        persistenceWriter.stopImagesByPostEntityIdAndIsNotCompleted()
    }

    suspend fun stopImagesByPostEntityIdAndIsNotCompletedAsync() {
        db.io { persistenceWriter.stopImagesByPostEntityIdAndIsNotCompleted() }
    }

    fun saveMetadata(metadataEntity: MetadataEntity) = metadataStore.saveMetadata(metadataEntity)

    suspend fun saveMetadataAsync(metadataEntity: MetadataEntity) =
        metadataStore.saveMetadataAsync(metadataEntity)

    fun clearQueueLinks() = threadStore.clearQueueLinks()

    suspend fun clearQueueLinksAsync() = threadStore.clearQueueLinksAsync()

    fun setDownloadingToStopped() {
        persistenceWriter.setDownloadingToStopped()
    }

    suspend fun setDownloadingToStoppedAsync() {
        db.io { persistenceWriter.setDownloadingToStopped() }
    }

    override fun findAllPosts(): List<PostEntity> {
        return persistenceWriter.findAllPosts()
    }

    suspend fun findAllPostsSnapshotAsync(): PostsSnapshot {
        val (revision, posts) = db.io { persistenceWriter.createPostStateSnapshot() }
        val metadata = db.dbQuery { metadataRepository.findAll() }
        return PostsSnapshot(
            revision = revision,
            posts = posts,
            metadata = metadata,
        )
    }

    suspend fun findPostSnapshotAsync(id: Long): PostSnapshot {
        val post = findPostByEntityIdAsync(id)
        return PostSnapshot(
            post = post,
            metadata = metadataStore.findMetadataByPostEntityIdAsync(id).orElse(null),
        )
    }

    fun findPostByEntityId(id: Long): PostEntity {
        return persistenceWriter.findPost(id)
            ?: throw NoSuchElementException("Post with id = $id does not exist")
    }

    suspend fun findPostByEntityIdAsync(id: Long): PostEntity {
        // The persistence writer overlays its dirty snapshots on top of SQLite, so this
        // read observes buffered download counters even before the next batch flush.
        val post = db.io { persistenceWriter.findPost(id) }
            ?: throw NoSuchElementException("Post with id = $id does not exist")
        return post
    }

    /**
     * Loads a post together with its unfinished images from the same coherent writer
     * snapshot. Used by the coordinator's background materializer.
     */
    override fun findPostAndImagesNotCompleted(postEntityId: Long): Pair<PostEntity, List<ImageEntity>>? {
        return persistenceWriter.findPostAndImagesNotCompleted(postEntityId)
    }

    fun findAllPostIds(): List<Long> {
        return db.readTransaction { postRepository.findAllIds() }
    }

    suspend fun findAllPostIdsAsync(): List<Long> {
        return db.dbQuery { postRepository.findAllIds() }
    }

    fun findImagesByPostEntityId(postEntityId: Long): List<ImageEntity> {
        return persistenceWriter.findImagesByPost(postEntityId)
    }

    suspend fun findImagesByPostEntityIdAsync(postEntityId: Long): List<ImageEntity> {
        return db.io { persistenceWriter.findImagesByPost(postEntityId) }
    }

    suspend fun findPreviewsByPostEntityIdAsync(postEntityId: Long): List<String> {
        return db.dbQuery { imageRepository.findPreviewThumbUrlsByPostEntityId(postEntityId) }
    }

    fun findImageById(id: Long): Optional<ImageEntity> {
        return Optional.ofNullable(persistenceWriter.findImage(id))
    }

    suspend fun findImageByIdAsync(id: Long): Optional<ImageEntity> {
        return db.io { Optional.ofNullable(persistenceWriter.findImage(id)) }
    }

    fun createThreadSnapshot(): StateSnapshot<ThreadEntity> = threadStore.createSnapshot()

    suspend fun createThreadSnapshotAsync(): StateSnapshot<ThreadEntity> = threadStore.createSnapshotAsync()

    fun findAllThreads(): List<ThreadEntity> = threadStore.findAllThreads()

    suspend fun findAllThreadsAsync(): List<ThreadEntity> = threadStore.findAllThreadsAsync()

    fun findThreadById(id: Long): Optional<ThreadEntity> = threadStore.findThreadById(id)

    fun findByPostEntityIdAndIsNotCompleted(postEntityId: Long): List<ImageEntity> {
        return persistenceWriter.findImagesNotCompleted(postEntityId)
    }

    internal suspend fun findByPostEntityIdAndIsNotCompletedAsync(postEntityId: Long): List<ImageEntity> {
        return db.io { persistenceWriter.findImagesNotCompleted(postEntityId) }
    }

    fun findByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>): List<ImageEntity> {
        return persistenceWriter.findImagesNotCompleted(postEntityIds)
    }

    override fun countImagesInError(): Int {
        return persistenceWriter.countImagesInError()
    }

    suspend fun countImagesInErrorAsync(): Int {
        return db.io { persistenceWriter.countImagesInError() }
    }

    fun findThreadByThreadId(threadId: Long): Optional<ThreadEntity> =
        threadStore.findThreadByThreadId(threadId)

    suspend fun findThreadByThreadIdAsync(threadId: Long): Optional<ThreadEntity> =
        threadStore.findThreadByThreadIdAsync(threadId)

    override fun findAllNonCompletedPostEntityIds(): List<Long> {
        return db.readTransaction { postRepository.findAllNonCompletedPostEntityIds() }
    }

    fun findMetadataByPostEntityId(postEntityId: Long): Optional<MetadataEntity> =
        metadataStore.findMetadataByPostEntityId(postEntityId)

    suspend fun findMetadataByPostEntityIdAsync(postEntityId: Long): Optional<MetadataEntity> =
        metadataStore.findMetadataByPostEntityIdAsync(postEntityId)

    fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>): MetadataEntity =
        metadataStore.updateCustomFields(postEntityId, customFields)

    fun findPostAction(postEntityId: Long): PostActionEntity? =
        postActionStore.findPostAction(postEntityId)

    suspend fun findPostActionAsync(postEntityId: Long): PostActionEntity? =
        postActionStore.findPostActionAsync(postEntityId)

    fun findPostProcessingAction(postEntityId: Long): PostActionEntity? =
        postActionStore.findPostProcessingAction(postEntityId)

    fun findAllPostActions(): List<PostActionEntity> = postActionStore.findAllPostActions()

    fun findNonTerminalPostActions(): List<PostActionEntity> = postActionStore.findNonTerminalPostActions()

    fun savePostAction(postAction: PostActionEntity): PostActionEntity =
        postActionStore.savePostAction(postAction)

    fun updatePostAction(postAction: PostActionEntity): PostActionEntity =
        postActionStore.updatePostAction(postAction)

    fun deletePostAction(postEntityId: Long, type: PostActionType? = null) =
        postActionStore.deletePostAction(postEntityId, type)
}
