package me.vripper.services

import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.LoadingCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.vripper.data.repositories.ImageRepository
import me.vripper.data.repositories.MetadataRepository
import me.vripper.data.repositories.PostActionRepository
import me.vripper.data.repositories.PostRepository
import me.vripper.data.repositories.SubscriptionRepository
import me.vripper.data.repositories.ThreadRepository
import me.vripper.entities.*
import me.vripper.event.*
import me.vripper.model.ErrorCount
import me.vripper.utilities.BenchmarkMetrics
import me.vripper.utilities.DatabaseManager
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.PathUtils
import me.vripper.utilities.PathUtils.sanitize
import me.vripper.vgapi.PostItem
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import java.nio.file.Files
import java.nio.file.Path
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.io.path.pathString

internal data class PostsSnapshot(
    val posts: List<PostEntity>,
    val metadata: List<MetadataEntity>,
)

internal data class PostSnapshot(
    val post: PostEntity,
    val metadata: MetadataEntity?,
)

internal class DataAccessService(
    private val settingsService: SettingsService,
    private val postRepository: PostRepository,
    private val imageRepository: ImageRepository,
    private val threadRepository: ThreadRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val metadataRepository: MetadataRepository,
    private val postActionRepository: PostActionRepository,
    private val eventBus: EventBus,
) {

    private val log by LoggerDelegate()
    private val newPostsMutex = Mutex()
    private val postUpdateLock = ReentrantLock(true)
    private val pendingPostUpdates = ConcurrentHashMap<Long, PostEntity>()
    private val pendingImageUpdates = ConcurrentHashMap<Long, ImageEntity>()
    private val eventFlushScheduled = AtomicBoolean()

    /**
     * Write-behind buffers for the download hot path.
     *
     * Every completed image used to commit its own SQLite transaction (image row + post
     * counters), which dominates the runtime of a multi-million-image run. Instead, the
     * latest snapshot of each dirty post/image is kept here and written in batches.
     *
     * Ordering rule: the map always holds the *latest* snapshot, and synchronous writers
     * ([updatePost], [updateImage], [updateImages], [updatePosts]) take
     * [persistenceFlushLock] and remove the entry before writing, so an older batched
     * snapshot can never overwrite a newer synchronous write.
     */
    private val pendingPostPersists = ConcurrentHashMap<Long, PostEntity>()
    private val pendingImagePersists = ConcurrentHashMap<Long, ImageEntity>()
    private val persistenceFlushScheduled = AtomicBoolean()
    private val persistenceFlushLock = ReentrantLock(true)

    private companion object {
        private const val MAX_CACHED_POSTS = 10_000L
        private const val EVENT_FLUSH_INTERVAL_MS = 100L

        /** How often batched download progress is written to SQLite. */
        private const val PERSISTENCE_FLUSH_INTERVAL_MS = 200L
    }

    /**
     * Per-instance background flushers.
     *
     * Keeping them out of the companion prevents a stale instance's scheduled flush from
     * writing into a database that a newer instance has since opened (which happens in
     * tests and during a controlled restart).
     */
    @Volatile
    private var eventFlushExecutor: ScheduledExecutorService? = createEventFlushExecutor()

    @Volatile
    private var persistenceExecutor: ScheduledExecutorService? = createPersistenceExecutor()

    private fun createEventFlushExecutor(): ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread.ofVirtual().name("event-flush").unstarted(runnable)
        }

    private fun createPersistenceExecutor(): ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread.ofVirtual().name("persistence-flush").unstarted(runnable)
        }

    private val postEntityIdCache: LoadingCache<Long, PostEntity> =
        Caffeine.newBuilder()
            .expireAfterAccess(5, TimeUnit.MINUTES)
            .maximumSize(MAX_CACHED_POSTS)
            .build { id -> loadPost(id) }

    /**
     * Loads a post row for [postEntityIdCache].
     *
     * The download hot path mutates the counters (`done`, `downloaded`) of the cached
     * instance in memory and persists them through the write-behind buffer, so SQLite can
     * be one flush interval behind. Reading the row directly on a cache miss therefore
     * returns stale counters, and the next `done++` would be based on that stale value.
     * With more posts than [MAX_CACHED_POSTS] this happens constantly: `restartAll()`
     * caches 20,000 posts, half of them are evicted immediately, and posts whose images
     * download concurrently used to end up STOPPED with `done < total` even though every
     * image was FINISHED (a permanently stuck queue).
     *
     * The dirty-snapshot map always holds the newest state of a post with unflushed
     * progress, and [persistenceFlushLock] makes an in-flight batch visible, so together
     * they are authoritative. The lock order matches every other writer
     * ([persistenceFlushLock] before [postUpdateLock]); the cache loader is never invoked
     * while holding [postUpdateLock].
     */
    private fun loadPost(postEntityId: Long): PostEntity? {
        persistenceFlushLock.withLock {
            pendingPostPersists[postEntityId]?.let { return it.copy() }
            return readTransaction { postRepository.findById(postEntityId) }
        }
    }

    private suspend fun <T> dbQuery(block: suspend Transaction.() -> T): T {
        if (!BenchmarkMetrics.enabled) {
            return newSuspendedTransaction(Dispatchers.IO) { block() }
        }
        val startedAt = System.nanoTime()
        try {
            return newSuspendedTransaction(Dispatchers.IO) { block() }
        } finally {
            BenchmarkMetrics.recordDb("read-async", System.nanoTime() - startedAt)
        }
    }

    private fun <T> writeTransaction(block: Transaction.() -> T): T =
        DatabaseManager.writeTransaction(block)

    private fun <T> readTransaction(block: Transaction.() -> T): T =
        DatabaseManager.readTransaction(block)

    private suspend fun <T> writeTransactionAsync(block: Transaction.() -> T): T =
        DatabaseManager.writeTransactionAsync(block)

    private inline fun <T> withPostUpdateLock(block: () -> T): T = postUpdateLock.withLock(block)

    fun saveAndNotify(postEntity: PostEntity, images: List<ImageEntity>): PostEntity {
        val savedPost = writeTransaction {
            val savedPost = postRepository.save(listOf(postEntity)).first()
            imageRepository.save(images.map { it.copy(postEntityId = savedPost.id) })
            savedPost
        }
        eventBus.publishEvent(PostCreateEvent(listOf(savedPost)))
        return savedPost
    }

    suspend fun saveAndNotifyAsync(postEntity: PostEntity, images: List<ImageEntity>): PostEntity {
        val savedPost = writeTransactionAsync {
            val savedPost = postRepository.save(listOf(postEntity)).first()
            imageRepository.save(images.map { it.copy(postEntityId = savedPost.id) })
            savedPost
        }
        eventBus.publishEvent(PostCreateEvent(listOf(savedPost)))
        return savedPost
    }

    private fun persistPosts(postEntities: List<PostEntity>) {
        postRepository.update(postEntities)
    }

    private fun notifyPostsUpdated(postEntities: List<PostEntity>) {
        postEntities.forEach { postEntity ->
            postEntityIdCache.put(postEntity.id, postEntity)
            pendingPostUpdates[postEntity.id] = postEntity.copy()
        }
        scheduleEventFlush()
    }

    private fun notifyImagesUpdated(imageEntities: List<ImageEntity>) {
        imageEntities.forEach { imageEntity ->
            pendingImageUpdates[imageEntity.id] = imageEntity.copy()
        }
        scheduleEventFlush()
    }

    private fun scheduleEventFlush() {
        if (!eventFlushScheduled.compareAndSet(false, true)) {
            return
        }
        val executor = eventFlushExecutor
        if (executor == null) {
            eventFlushScheduled.set(false)
            return
        }
        try {
            executor.schedule(::flushPendingEvents, EVENT_FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            eventFlushScheduled.set(false)
        }
    }

    @Synchronized
    private fun flushPendingEvents() {
        eventFlushScheduled.set(false)
        val posts = drain(pendingPostUpdates)
        val images = drain(pendingImageUpdates)
        if (posts.isNotEmpty()) {
            log.debug("[{}] Publishing event: PostUpdateEvent for {} posts", System.currentTimeMillis(), posts.size)
            eventBus.publishEvent(PostUpdateEvent(posts))
        }
        if (images.isNotEmpty()) {
            log.debug("[{}] Publishing event: ImageEvent for {} images", System.currentTimeMillis(), images.size)
            eventBus.publishEvent(ImageEvent(images))
        }
        if (pendingPostUpdates.isNotEmpty() || pendingImageUpdates.isNotEmpty()) {
            scheduleEventFlush()
        }
    }

    private fun <T> drain(updates: ConcurrentHashMap<Long, T>): List<T> {
        if (updates.isEmpty()) {
            return emptyList()
        }
        val drained = ArrayList<T>(updates.size)
        for (key in updates.keys) {
            updates.remove(key)?.let(drained::add)
        }
        return drained
    }

    // ---------------------------------------------------------------------------------
    // Write-behind persistence
    // ---------------------------------------------------------------------------------

    private fun schedulePersistenceFlush() {
        if (!persistenceFlushScheduled.compareAndSet(false, true)) {
            return
        }
        val executor = persistenceExecutor
        if (executor == null) {
            persistenceFlushScheduled.set(false)
            return
        }
        try {
            executor.schedule(::flushPersistence, PERSISTENCE_FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            persistenceFlushScheduled.set(false)
        }
    }

    /**
     * Writes every dirty post/image snapshot in a single transaction (per chunk, see
     * [persistPosts]/[persistImages]). Draining happens under [postUpdateLock] so a
     * concurrent [updatePostAndImage] cannot be split between the drain and the write.
     */
    private fun flushPersistence() {
        persistenceFlushScheduled.set(false)
        persistenceFlushLock.withLock {
            withPostUpdateLock {
                val posts = drain(pendingPostPersists)
                val images = drain(pendingImagePersists)
                if (posts.isEmpty() && images.isEmpty()) {
                    return@withPostUpdateLock
                }
                try {
                    writeTransaction {
                        if (posts.isNotEmpty()) {
                            persistPosts(posts)
                        }
                        if (images.isNotEmpty()) {
                            persistImages(images)
                        }
                    }
                } catch (e: Exception) {
                    // Keep the snapshots so the next flush retries instead of losing
                    // completed-download progress.
                    posts.forEach { pendingPostPersists.putIfAbsent(it.id, it) }
                    images.forEach { pendingImagePersists.putIfAbsent(it.id, it) }
                    log.error(
                        "Unable to persist {} post(s) / {} image(s); retrying on the next flush",
                        posts.size,
                        images.size,
                        e
                    )
                }
            }
        }
        if (pendingPostPersists.isNotEmpty() || pendingImagePersists.isNotEmpty()) {
            schedulePersistenceFlush()
        }
    }

    /**
     * Flushes batched download progress synchronously. Call this before reading post or
     * image rows that may have pending in-memory updates (terminal states, restarts,
     * shutdown, tests).
     */
    internal fun flushPersistenceNow() {
        flushPersistence()
    }

    internal fun flushEventsNow() {
        // Tests and shutdown paths expect "flush" to make all in-memory state observable,
        // including the write-behind buffers.
        flushPersistence()
        flushPendingEvents()
    }

    /**
     * (Re)creates the background flushers if [shutdown] stopped them. Idempotent; called
     * from `AppManager.start()` because a session switch stops and restarts in the same
     * process.
     */
    internal fun start() {
        synchronized(this) {
            if (eventFlushExecutor == null) {
                eventFlushExecutor = createEventFlushExecutor()
            }
            if (persistenceExecutor == null) {
                persistenceExecutor = createPersistenceExecutor()
            }
        }
    }

    /**
     * Flushes pending persistence/events and stops the background flushers. Call this
     * before closing the database (or ending a session) so no delayed flush can write
     * into a database that has already been replaced or closed. [start] re-creates the
     * executors for an in-process restart.
     */
    internal fun shutdown() {
        synchronized(this) {
            runCatching { flushPersistence() }
            runCatching { flushPendingEvents() }
            eventFlushScheduled.set(false)
            persistenceFlushScheduled.set(false)
            eventFlushExecutor?.shutdownNow()
            eventFlushExecutor = null
            persistenceExecutor?.shutdownNow()
            persistenceExecutor = null
        }
    }

    private fun clearPendingPersistence(postEntityIds: Set<Long>) {
        postEntityIds.forEach { pendingPostPersists.remove(it) }
        pendingImagePersists.entries.removeIf { it.value.postEntityId in postEntityIds }
    }

    fun updatePosts(postEntities: List<PostEntity>) {
        persistenceFlushLock.withLock {
            withPostUpdateLock {
                postEntities.forEach { pendingPostPersists.remove(it.id) }
                writeTransaction { persistPosts(postEntities) }
                notifyPostsUpdated(postEntities)
            }
        }
    }

    suspend fun updatePostsAsync(postEntities: List<PostEntity>) {
        withContext(Dispatchers.IO) {
            persistenceFlushLock.withLock {
                withPostUpdateLock {
                    postEntities.forEach { pendingPostPersists.remove(it.id) }
                    writeTransaction { persistPosts(postEntities) }
                    notifyPostsUpdated(postEntities)
                }
            }
        }
    }

    fun updatePost(postEntity: PostEntity) {
        persistenceFlushLock.withLock {
            withPostUpdateLock {
                pendingPostPersists.remove(postEntity.id)
                writeTransaction { postRepository.update(postEntity) }
                notifyPostsUpdated(listOf(postEntity))
            }
        }
    }

    suspend fun updatePostAsync(postEntity: PostEntity) {
        withContext(Dispatchers.IO) {
            persistenceFlushLock.withLock {
                withPostUpdateLock {
                    pendingPostPersists.remove(postEntity.id)
                    writeTransaction { postRepository.update(postEntity) }
                    notifyPostsUpdated(listOf(postEntity))
                }
            }
        }
    }

    fun save(threadEntity: ThreadEntity) {
        val savedThread = writeTransaction { threadRepository.save(threadEntity) }
        log.debug("[{}] Publishing event: ThreadCreateEvent for thread {}", System.currentTimeMillis(), savedThread.id)
        eventBus.publishEvent(ThreadCreateEvent(savedThread))
    }

    suspend fun saveThreadAsync(threadEntity: ThreadEntity) {
        val savedThread = writeTransactionAsync { threadRepository.save(threadEntity) }
        log.debug("[{}] Publishing event: ThreadCreateEvent for thread {}", System.currentTimeMillis(), savedThread.id)
        eventBus.publishEvent(ThreadCreateEvent(savedThread))
    }

    fun update(threadEntity: ThreadEntity) {
        writeTransaction { threadRepository.update(threadEntity) }
        log.debug("[{}] Publishing event: ThreadUpdateEvent for thread {}", System.currentTimeMillis(), threadEntity.id)
        eventBus.publishEvent(ThreadUpdateEvent(threadEntity))
    }

    fun saveSubscription(subscriptionEntity: SubscriptionEntity) {
        val saved = writeTransaction { subscriptionRepository.save(subscriptionEntity) }
        log.debug("[{}] Publishing event: SubscriptionCreateEvent for thread {}", System.currentTimeMillis(), saved.threadId)
        eventBus.publishEvent(SubscriptionCreateEvent(saved))
    }

    suspend fun saveSubscriptionAsync(subscriptionEntity: SubscriptionEntity) {
        val saved = writeTransactionAsync { subscriptionRepository.save(subscriptionEntity) }
        log.debug("[{}] Publishing event: SubscriptionCreateEvent for thread {}", System.currentTimeMillis(), saved.threadId)
        eventBus.publishEvent(SubscriptionCreateEvent(saved))
    }

    fun updateSubscription(subscriptionEntity: SubscriptionEntity) {
        writeTransaction { subscriptionRepository.update(subscriptionEntity) }
        log.debug("[{}] Publishing event: SubscriptionUpdateEvent for thread {}", System.currentTimeMillis(), subscriptionEntity.threadId)
        eventBus.publishEvent(SubscriptionUpdateEvent(subscriptionEntity))
    }

    suspend fun updateSubscriptionAsync(subscriptionEntity: SubscriptionEntity) {
        writeTransactionAsync { subscriptionRepository.update(subscriptionEntity) }
        log.debug("[{}] Publishing event: SubscriptionUpdateEvent for thread {}", System.currentTimeMillis(), subscriptionEntity.threadId)
        eventBus.publishEvent(SubscriptionUpdateEvent(subscriptionEntity))
    }

    suspend fun removeSubscriptionAsync(threadId: Long) {
        writeTransactionAsync { subscriptionRepository.deleteByThreadId(threadId) }
        log.debug("[{}] Publishing event: SubscriptionDeleteEvent for thread {}", System.currentTimeMillis(), threadId)
        eventBus.publishEvent(SubscriptionDeleteEvent(threadId))
    }

    suspend fun clearSubscriptionsAsync() {
        writeTransactionAsync { subscriptionRepository.deleteAll() }
        log.debug("[{}] Publishing event: SubscriptionClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(SubscriptionClearEvent())
    }

    suspend fun findAllSubscriptionsAsync(): List<SubscriptionEntity> {
        return dbQuery { subscriptionRepository.findAll() }
    }

    suspend fun findSubscriptionByThreadIdAsync(threadId: Long): Optional<SubscriptionEntity> {
        return dbQuery { subscriptionRepository.findByThreadId(threadId) }
    }

    private fun persistImages(imageEntities: List<ImageEntity>) {
        imageRepository.update(imageEntities)
    }

    fun updateImages(imageEntities: List<ImageEntity>) {
        persistenceFlushLock.withLock {
            imageEntities.forEach { pendingImagePersists.remove(it.id) }
            writeTransaction { persistImages(imageEntities) }
        }
        notifyImagesUpdated(imageEntities)
    }

    suspend fun updateImagesAsync(imageEntities: List<ImageEntity>) {
        withContext(Dispatchers.IO) {
            persistenceFlushLock.withLock {
                imageEntities.forEach { pendingImagePersists.remove(it.id) }
                writeTransaction { persistImages(imageEntities) }
            }
        }
        notifyImagesUpdated(imageEntities)
    }

    fun updatePostsAndImages(postEntities: List<PostEntity>, imageEntities: List<ImageEntity>) {
        if (postEntities.isEmpty() && imageEntities.isEmpty()) {
            return
        }
        persistenceFlushLock.withLock {
            withPostUpdateLock {
                postEntities.forEach { pendingPostPersists.remove(it.id) }
                imageEntities.forEach { pendingImagePersists.remove(it.id) }
                writeTransaction {
                    if (postEntities.isNotEmpty()) {
                        persistPosts(postEntities)
                    }
                    if (imageEntities.isNotEmpty()) {
                        persistImages(imageEntities)
                    }
                }
                if (postEntities.isNotEmpty()) {
                    notifyPostsUpdated(postEntities)
                }
            }
        }
        if (imageEntities.isNotEmpty()) {
            notifyImagesUpdated(imageEntities)
        }
    }

    /**
     * Batched post+image update used by the download hot path.
     *
     * The snapshots are written by the write-behind flusher (every
     * [PERSISTENCE_FLUSH_INTERVAL_MS]) instead of committing one SQLite transaction per
     * downloaded image. Callers that need the row on disk immediately must use
     * [flushPersistenceNow].
     */
    fun updatePostAndImage(postEntity: PostEntity, imageEntity: ImageEntity) {
        withPostUpdateLock {
            pendingPostPersists[postEntity.id] = postEntity.copy()
            pendingImagePersists[imageEntity.id] = imageEntity.copy()
        }
        notifyPostsUpdated(listOf(postEntity))
        notifyImagesUpdated(listOf(imageEntity))
        schedulePersistenceFlush()
    }

    fun updatePostQueueStatuses(statuses: Map<Long, Status>) {
        if (statuses.isEmpty()) {
            return
        }
        withPostUpdateLock {
            // Reconciliation runs on every queue-state change. Read only id/status first (single
            // short-lived query, no global write lock) and skip the write entirely when the
            // scheduler state already matches the database. This keeps the download hot path
            // free of unnecessary write transactions and cache churn.
            val currentStatuses = readTransaction { postRepository.findStatusesByIds(statuses.keys.toList()) }
            val changedStatuses = statuses.filter { (postEntityId, desired) ->
                val current = currentStatuses[postEntityId] ?: return@filter false
                current != desired && (current == Status.PENDING || current == Status.DOWNLOADING)
            }
            if (changedStatuses.isEmpty()) {
                return@withPostUpdateLock
            }
            writeTransaction {
                changedStatuses.entries.groupBy { it.value }.forEach { (status, entries) ->
                    postRepository.updateQueueStatusesIfActive(entries.map { it.key }, status)
                }
            }
            // Never reload these rows into the cache here. A post may have batched progress
            // (done/downloaded counters) that is not on disk yet, and replacing the cached
            // instance would silently drop those counters. Active posts are already cached,
            // so update their status in place and keep the write-behind snapshot aligned.
            changedStatuses.forEach { (postEntityId, status) ->
                // The dirty snapshot must be aligned even when the post is not cached
                // (large libraries evict entries): otherwise the next flush would write the
                // old status back over the row we just updated.
                pendingPostPersists.computeIfPresent(postEntityId) { _, snapshot ->
                    if (snapshot.status == Status.PENDING || snapshot.status == Status.DOWNLOADING) {
                        snapshot.copy(status = status)
                    } else {
                        snapshot
                    }
                }
                val cached = postEntityIdCache.getIfPresent(postEntityId) ?: return@forEach
                if (cached.status == Status.PENDING || cached.status == Status.DOWNLOADING) {
                    cached.status = status
                    pendingPostUpdates[postEntityId] = cached.copy()
                }
            }
            scheduleEventFlush()
        }
    }

    fun updateImage(imageEntity: ImageEntity, persist: Boolean = true) {
        if (persist) {
            persistenceFlushLock.withLock {
                pendingImagePersists.remove(imageEntity.id)
                writeTransaction {
                    imageRepository.update(imageEntity)
                }
            }
        }
        notifyImagesUpdated(listOf(imageEntity))
    }

    suspend fun updateImageAsync(imageEntity: ImageEntity, persist: Boolean = true) {
        if (persist) {
            withContext(Dispatchers.IO) {
                persistenceFlushLock.withLock {
                    pendingImagePersists.remove(imageEntity.id)
                    writeTransaction { imageRepository.update(imageEntity) }
                }
            }
        }
        notifyImagesUpdated(listOf(imageEntity))
    }

    fun exists(postEntityId: Long): Boolean {
        if (postEntityIdCache.getIfPresent(postEntityId) != null) {
            return true
        }
        return readTransaction { postRepository.existByPostEntityId(postEntityId) }
    }

    suspend fun existsAsync(postEntityId: Long): Boolean {
        if (postEntityIdCache.getIfPresent(postEntityId) != null) {
            return true
        }
        return dbQuery { postRepository.existByPostEntityId(postEntityId) }
    }

    fun existsPostId(postId: Long): Boolean {
        return readTransaction { postRepository.existByPostId(postId) }
    }

    suspend fun existsPostIdAsync(postId: Long): Boolean {
        return dbQuery { postRepository.existByPostId(postId) }
    }

    @Synchronized
    fun newPosts(postItems: List<PostItem>): List<PostEntity> {
        val posts = buildPosts(postItems)
        val imagesByVgPostId = posts.entries.associate { (postEntity, images) ->
            postEntity.vgPostId to images
        }
        val savedPosts = writeTransaction {
            val savedPosts = postRepository.save(posts.keys.toList())
            savedPosts.forEach { postEntity ->
                imagesByVgPostId[postEntity.vgPostId]?.let { images ->
                    imageRepository.save(images.map { it.copy(postEntityId = postEntity.id) })
                }
            }
            savedPosts
        }
        eventBus.publishEvent(PostCreateEvent(savedPosts))
        return savedPosts
    }

    suspend fun newPostsAsync(postItems: List<PostItem>): List<PostEntity> {
        val savedPosts = newPostsMutex.withLock {
            val posts = buildPosts(postItems)
            val imagesByVgPostId = posts.entries.associate { (postEntity, images) ->
                postEntity.vgPostId to images
            }
            writeTransactionAsync {
                val savedPosts = postRepository.save(posts.keys.toList())
                savedPosts.forEach { postEntity ->
                    imagesByVgPostId[postEntity.vgPostId]?.let { images ->
                        imageRepository.save(images.map { it.copy(postEntityId = postEntity.id) })
                    }
                }
                savedPosts
            }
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

    fun finishPost(id: Long, automatic: Boolean = false) {
        // The cached instance is authoritative: the download hot path mutates its counters
        // in memory and the write-behind buffer lags behind (see loadPost()). Reading the
        // row here would classify a fully downloaded post from stale counters.
        val post = findPostByEntityId(id)
        val errorCount = countErrorsByPostEntityId(id)
        when {
            errorCount > 0 -> {
                post.status = Status.ERROR
                persistPostWithPendingImages(post)
            }

            post.done < post.total -> {
                post.status = Status.STOPPED
                persistPostWithPendingImages(post)
            }

            else -> {
                post.status = Status.FINISHED
                persistPostWithPendingImages(post)
                val automation = settingsService.settings.automationSettings
                when {
                    automation.isActive() || automation.hasPostProcessing() -> eventBus.publishEvent(PostCompletedEvent(post.id))
                    settingsService.settings.downloadSettings.clearCompleted && automatic -> remove(listOf(post.id))
                }
            }
        }
    }

    /**
     * Writes a post row together with the not-yet-flushed snapshots of its images in one
     * transaction.
     *
     * When a post reaches a terminal state we must persist its final image rows as well,
     * otherwise a crash could leave a FINISHED post with PENDING image rows. Flushing the
     * whole buffer here would instead commit one transaction per post (and race with other
     * posts' progress), so only this post's snapshots are drained.
     */
    private fun persistPostWithPendingImages(postEntity: PostEntity) {
        persistenceFlushLock.withLock {
            withPostUpdateLock {
                pendingPostPersists.remove(postEntity.id)
                val images = pendingImagePersists.values.filter { it.postEntityId == postEntity.id }
                images.forEach { pendingImagePersists.remove(it.id) }
                writeTransaction {
                    postRepository.update(postEntity)
                    if (images.isNotEmpty()) {
                        imageRepository.update(images)
                    }
                }
                notifyPostsUpdated(listOf(postEntity))
                if (images.isNotEmpty()) {
                    notifyImagesUpdated(images)
                }
            }
        }
    }

    /**
     * Batched equivalent of [finishPost] for operations that affect many posts at once
     * (Stop All, multi-select stop). It performs a constant number of queries instead of
     * one read + one write transaction per post, which is what made stopping 20,000 posts
     * take several seconds.
     */
    fun finishPosts(postEntityIds: List<Long>, automatic: Boolean = false) {
        if (postEntityIds.isEmpty()) {
            return
        }
        flushPersistenceNow()
        val posts = readTransaction { postRepository.findByIds(postEntityIds.distinct()) }
            .filter { it.status != Status.FINISHED }
        if (posts.isEmpty()) {
            return
        }
        val errorCounts = readTransaction { imageRepository.countErrorsByPostEntityIds(posts.map { it.id }) }
        val finished = ArrayList<PostEntity>()
        posts.forEach { post ->
            when {
                (errorCounts[post.id] ?: 0) > 0 -> post.status = Status.ERROR
                post.done < post.total -> post.status = Status.STOPPED
                else -> {
                    post.status = Status.FINISHED
                    finished.add(post)
                }
            }
        }
        persistenceFlushLock.withLock {
            withPostUpdateLock {
                posts.forEach { pendingPostPersists.remove(it.id) }
                writeTransaction { persistPosts(posts) }
                posts.forEach { postEntityIdCache.put(it.id, it) }
                posts.forEach { pendingPostUpdates[it.id] = it.copy() }
                scheduleEventFlush()
            }
        }
        val automation = settingsService.settings.automationSettings
        finished.forEach { post ->
            when {
                automation.isActive() || automation.hasPostProcessing() ->
                    eventBus.publishEvent(PostCompletedEvent(post.id))

                settingsService.settings.downloadSettings.clearCompleted && automatic ->
                    remove(listOf(post.id))
            }
        }
    }

    fun countErrorsByPostEntityId(postEntityId: Long): Int {
        return readTransaction { imageRepository.countByPostEntityIdAndIsError(postEntityId) }
    }

    private fun remove(postEntityIds: List<Long>, deleteImages: Boolean = false) {
        // Make sure no batched snapshot can resurrect rows after they are deleted.
        flushPersistenceNow()
        if (deleteImages) {
            deletePostImages(postEntityIds)
        }
        writeTransaction {
            postActionRepository.deleteAllByPostIds(postEntityIds)
            metadataRepository.deleteAllByPostEntityId(postEntityIds)
            imageRepository.deleteAllByPostEntityId(postEntityIds)
            postRepository.deleteAll(postEntityIds)
        }
        postEntityIdCache.invalidateAll(postEntityIds)
        synchronized(this) {
            val deletedIds = postEntityIds.toSet()
            clearPendingPersistence(deletedIds)
            deletedIds.forEach { pendingPostUpdates.remove(it) }
            pendingImageUpdates.entries.removeIf { it.value.postEntityId in deletedIds }
            log.debug("[{}] Publishing event: PostDeleteEvent for {} posts", System.currentTimeMillis(), postEntityIds.size)
            eventBus.publishEvent(PostDeleteEvent(postEntityIds = postEntityIds))
        }
        log.debug("[{}] Publishing event: ErrorCountEvent after post deletion", System.currentTimeMillis())
        eventBus.publishEvent(ErrorCountEvent(ErrorCount(countImagesInError())))
    }

    private suspend fun removeAsync(postEntityIds: List<Long>, deleteImages: Boolean = false) {
        flushPersistenceNow()
        if (deleteImages) {
            deletePostImages(postEntityIds)
        }
        writeTransactionAsync {
            postActionRepository.deleteAllByPostIds(postEntityIds)
            metadataRepository.deleteAllByPostEntityId(postEntityIds)
            imageRepository.deleteAllByPostEntityId(postEntityIds)
            postRepository.deleteAll(postEntityIds)
        }
        postEntityIdCache.invalidateAll(postEntityIds)
        synchronized(this) {
            val deletedIds = postEntityIds.toSet()
            clearPendingPersistence(deletedIds)
            deletedIds.forEach { pendingPostUpdates.remove(it) }
            pendingImageUpdates.entries.removeIf { it.value.postEntityId in deletedIds }
            log.debug("[{}] Publishing event: PostDeleteEvent for {} posts", System.currentTimeMillis(), postEntityIds.size)
            eventBus.publishEvent(PostDeleteEvent(postEntityIds = postEntityIds))
        }
        log.debug("[{}] Publishing event: ErrorCountEvent after post deletion", System.currentTimeMillis())
        eventBus.publishEvent(ErrorCountEvent(ErrorCount(countImagesInErrorAsync())))
    }

    /**
     * Deletes the downloaded image files for the given posts. A post folder is
     * removed only when it becomes empty; any remaining files (metadata,
     * subtitles, ...) keep the folder in place. Zip artifacts produced by post
     * processing are kept, even though they contain the same images.
     */
    private fun deletePostImages(postEntityIds: List<Long>) {
        postEntityIds.forEach { postEntityId ->
            val post = runCatching { findPostByEntityId(postEntityId) }.getOrNull() ?: return@forEach
            val filenames = runCatching {
                readTransaction {
                    imageRepository.findByPostEntityId(postEntityId)
                        .map { it.filename }
                        .filter { it.isNotBlank() }
                        .toSet()
                }
            }.getOrDefault(emptySet())
            val processing = runCatching { findPostProcessingAction(postEntityId) }.getOrNull()
            val trigger = runCatching { findPostAction(postEntityId) }.getOrNull()
            val processingArtifact = processing?.artifactPath
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Path.of(it) }.getOrNull() }
            val triggerArtifact = trigger?.artifactPath
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Path.of(it) }.getOrNull() }
            val originalFolder = runCatching {
                Path.of(post.downloadDirectory, post.folderName)
            }.getOrNull() ?: return@forEach
            val folders = listOfNotNull(
                originalFolder,
                triggerArtifact?.takeIf { trigger?.artifactType == ArtifactType.FOLDER || Files.isDirectory(it) },
                processingArtifact?.takeIf { processing?.artifactType == ArtifactType.FOLDER || Files.isDirectory(it) },
            ).distinct()
            folders.forEach { folder ->
                when {
                    Files.isDirectory(folder) -> {
                        runCatching {
                            Files.newDirectoryStream(folder).use { stream ->
                                stream.forEach { path ->
                                    if (Files.isRegularFile(path) && path.fileName.toString() in filenames) {
                                        runCatching { Files.deleteIfExists(path) }
                                    }
                                }
                            }
                        }
                        runCatching {
                            val empty = Files.newDirectoryStream(folder).use { !it.iterator().hasNext() }
                            if (empty) {
                                Files.deleteIfExists(folder)
                            }
                        }
                    }

                    Files.isRegularFile(folder) -> runCatching { Files.deleteIfExists(folder) }
                }
            }
            val keepProcessingZip = processing?.artifactType == ArtifactType.ZIP
            val keepTriggerZip = trigger?.artifactType == ArtifactType.ZIP
            listOfNotNull(
                processingArtifact?.takeUnless { keepProcessingZip },
                triggerArtifact?.takeUnless { keepTriggerZip },
            )
                .distinct()
                .filter { Files.isRegularFile(it) }
                .forEach { runCatching { Files.deleteIfExists(it) } }
            if (!keepProcessingZip) {
                runCatching {
                    Files.deleteIfExists(originalFolder.resolveSibling("${post.folderName}.zip"))
                }
            }
            runCatching {
                Files.deleteIfExists(originalFolder.resolveSibling("${post.folderName}.zip.tmp"))
            }
        }
    }

    fun removeThread(threadId: Long) {
        writeTransaction { threadRepository.deleteByThreadId(threadId) }
        log.debug("[{}] Publishing event: ThreadDeleteEvent for thread {}", System.currentTimeMillis(), threadId)
        eventBus.publishEvent(ThreadDeleteEvent(threadId))
    }

    suspend fun removeThreadAsync(threadId: Long) {
        writeTransactionAsync { threadRepository.deleteByThreadId(threadId) }
        log.debug("[{}] Publishing event: ThreadDeleteEvent for thread {}", System.currentTimeMillis(), threadId)
        eventBus.publishEvent(ThreadDeleteEvent(threadId))
    }

    fun clearCompleted(deleteImages: Boolean = false): List<Long> {
        val completed = readTransaction {
            postRepository.findCompleted().filter { isActionTerminal(it) }
        }
        remove(completed, deleteImages)
        return completed
    }

    suspend fun clearCompletedAsync(deleteImages: Boolean = false): List<Long> {
        val completed = dbQuery {
            postRepository.findCompleted().filter { isActionTerminal(it) }
        }
        removeAsync(completed, deleteImages)
        return completed
    }

    private fun isActionTerminal(postEntityId: Long): Boolean {
        val automation = settingsService.settings.automationSettings
        if (automation.hasPostProcessing()) {
            val processing = postActionRepository.findByPostIdAndType(
                postEntityId,
                PostActionType.POST_PROCESSING,
            )
            if (processing != null &&
                processing.processingState != ProcessingState.DONE &&
                processing.processingState != ProcessingState.FAILED &&
                processing.processingState != ProcessingState.NONE
            ) {
                return false
            }
        }
        if (automation.isActive()) {
            val trigger = postActionRepository.findByPostIdAndType(
                postEntityId,
                PostActionType.TRIGGER,
            ) ?: return true
            return trigger.state == ActionState.DONE ||
                trigger.state == ActionState.FAILED ||
                trigger.state == ActionState.SKIPPED ||
                trigger.state == ActionState.NONE
        }
        return true
    }

    fun removeAll(postEntityIds: List<Long> = emptyList(), deleteImages: Boolean = false) {
        remove(if (postEntityIds.isNotEmpty()) postEntityIds else findAllPostIds(), deleteImages)
    }

    suspend fun removeAllAsync(postEntityIds: List<Long> = emptyList(), deleteImages: Boolean = false) {
        removeAsync(if (postEntityIds.isNotEmpty()) postEntityIds else findAllPostIdsAsync(), deleteImages)
    }

    fun stopImagesByPostEntityIdAndIsNotCompleted(postEntityId: Long) {
        writeTransaction { imageRepository.stopByPostEntityIdAndIsNotCompleted(postEntityId) }
    }

    /**
     * Stops every unfinished image belonging to the given posts in one (chunked) update.
     * Used by multi-post stop so the operation does not issue one transaction per post.
     */
    fun stopImagesByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>) {
        if (postEntityIds.isEmpty()) {
            return
        }
        writeTransaction { imageRepository.stopByPostEntityIdsAndIsNotCompleted(postEntityIds) }
    }

    suspend fun stopImagesByPostEntityIdAndIsNotCompletedAsync(postEntityId: Long) {
        writeTransactionAsync { imageRepository.stopByPostEntityIdAndIsNotCompleted(postEntityId) }
    }

    fun stopImagesByPostEntityIdAndIsNotCompleted() {
        writeTransaction { imageRepository.stopByPostEntityIdAndIsNotCompleted() }
    }

    suspend fun stopImagesByPostEntityIdAndIsNotCompletedAsync() {
        writeTransactionAsync { imageRepository.stopByPostEntityIdAndIsNotCompleted() }
    }

    fun saveMetadata(metadataEntity: MetadataEntity) {
        writeTransaction { metadataRepository.save(metadataEntity) }
        log.debug(
            "[{}] Publishing event: MetadataUpdateEvent for post {}",
            System.currentTimeMillis(),
            metadataEntity.postIdRef
        )
        eventBus.publishEvent(MetadataUpdateEvent(metadataEntity))
    }

    suspend fun saveMetadataAsync(metadataEntity: MetadataEntity) {
        writeTransactionAsync { metadataRepository.save(metadataEntity) }
        log.debug(
            "[{}] Publishing event: MetadataUpdateEvent for post {}",
            System.currentTimeMillis(),
            metadataEntity.postIdRef
        )
        eventBus.publishEvent(MetadataUpdateEvent(metadataEntity))
    }

    fun clearQueueLinks() {
        writeTransaction { threadRepository.deleteAll() }
        log.debug("[{}] Publishing event: ThreadClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(ThreadClearEvent())
    }

    suspend fun clearQueueLinksAsync() {
        writeTransactionAsync { threadRepository.deleteAll() }
        log.debug("[{}] Publishing event: ThreadClearEvent", System.currentTimeMillis())
        eventBus.publishEvent(ThreadClearEvent())
    }

    fun setDownloadingToStopped() {
        writeTransaction { postRepository.setDownloadingToStopped() }
    }

    suspend fun setDownloadingToStoppedAsync() {
        writeTransactionAsync { postRepository.setDownloadingToStopped() }
    }

    fun findAllPosts(): List<PostEntity> {
        return readTransaction { postRepository.findAll() }
    }

    suspend fun findAllPostsSnapshotAsync(): PostsSnapshot {
        return dbQuery {
            PostsSnapshot(
                posts = postRepository.findAll(),
                metadata = metadataRepository.findAll(),
            )
        }
    }

    suspend fun findPostSnapshotAsync(id: Long): PostSnapshot {
        val post = findPostByEntityIdAsync(id)
        return dbQuery {
            PostSnapshot(
                post = post,
                metadata = metadataRepository.findByPostEntityId(id).orElse(null),
            )
        }
    }

    fun findPostByEntityId(id: Long): PostEntity {
        return postEntityIdCache.get(id) ?: throw NoSuchElementException("Post with id = $id does not exist")
    }

    suspend fun findPostByEntityIdAsync(id: Long): PostEntity {
        postEntityIdCache.getIfPresent(id)?.let { return it }
        // Same loader as the cache: consult the write-behind buffer before SQLite so a
        // cache miss here cannot put a row with lagging counters into the cache and
        // overwrite the authoritative in-memory progress (see loadPost).
        val post = withContext(Dispatchers.IO) { loadPost(id) }
            ?: throw NoSuchElementException("Post with id = $id does not exist")
        postEntityIdCache.put(id, post)
        return post
    }

    fun findAllPostIds(): List<Long> {
        return readTransaction { postRepository.findAllIds() }
    }

    suspend fun findAllPostIdsAsync(): List<Long> {
        return dbQuery { postRepository.findAllIds() }
    }

    fun findImagesByPostEntityId(postEntityId: Long): List<ImageEntity> {
        return readTransaction { imageRepository.findByPostEntityId(postEntityId) }
    }

    suspend fun findImagesByPostEntityIdAsync(postEntityId: Long): List<ImageEntity> {
        return dbQuery { imageRepository.findByPostEntityId(postEntityId) }
    }

    suspend fun findPreviewsByPostEntityIdAsync(postEntityId: Long): List<String> {
        return dbQuery { imageRepository.findPreviewThumbUrlsByPostEntityId(postEntityId) }
    }

    fun findImageById(id: Long): Optional<ImageEntity> {
        return readTransaction { imageRepository.findById(id) }
    }

    suspend fun findImageByIdAsync(id: Long): Optional<ImageEntity> {
        return dbQuery { imageRepository.findById(id) }
    }

    fun findAllThreads(): List<ThreadEntity> {
        return readTransaction { threadRepository.findAll() }
    }

    suspend fun findAllThreadsAsync(): List<ThreadEntity> {
        return dbQuery { threadRepository.findAll() }
    }

    fun findThreadById(id: Long): Optional<ThreadEntity> {
        return readTransaction {
            threadRepository.findById(id)
        }
    }

    fun findByPostEntityIdAndIsNotCompleted(postEntityId: Long): List<ImageEntity> {
        return readTransaction { imageRepository.findByPostEntityIdAndIsNotCompleted(postEntityId) }
    }

    fun findByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>): List<ImageEntity> {
        return readTransaction { imageRepository.findByPostEntityIdsAndIsNotCompleted(postEntityIds) }
    }

    fun countImagesInError(): Int {
        return readTransaction { imageRepository.countError() }
    }

    suspend fun countImagesInErrorAsync(): Int {
        return dbQuery { imageRepository.countError() }
    }

    fun findThreadByThreadId(threadId: Long): Optional<ThreadEntity> {
        return readTransaction { threadRepository.findByThreadId(threadId) }
    }

    suspend fun findThreadByThreadIdAsync(threadId: Long): Optional<ThreadEntity> {
        return dbQuery { threadRepository.findByThreadId(threadId) }
    }

    fun findAllNonCompletedPostEntityIds(): List<Long> {
        return readTransaction { postRepository.findAllNonCompletedPostEntityIds() }
    }

    fun findMetadataByPostEntityId(postEntityId: Long): Optional<MetadataEntity> {
        return readTransaction { metadataRepository.findByPostEntityId(postEntityId) }
    }

    suspend fun findMetadataByPostEntityIdAsync(postEntityId: Long): Optional<MetadataEntity> {
        return dbQuery { metadataRepository.findByPostEntityId(postEntityId) }
    }

    fun updateCustomFields(postEntityId: Long, customFields: List<CustomField>): MetadataEntity {
        val metadata = writeTransaction {
            val existing = metadataRepository.findByPostEntityId(postEntityId).orElse(null)
            val data = existing?.data?.copy(customFields = customFields)
                ?: MetadataEntity.Data(emptyList(), customFields)
            metadataRepository.save(MetadataEntity(postEntityId, data))
        }
        eventBus.publishEvent(MetadataUpdateEvent(metadata))
        return metadata
    }

    fun findPostAction(postEntityId: Long): PostActionEntity? {
        return readTransaction {
            postActionRepository.findByPostIdAndType(postEntityId, PostActionType.TRIGGER)
        }
    }

    suspend fun findPostActionAsync(postEntityId: Long): PostActionEntity? {
        return dbQuery {
            postActionRepository.findByPostIdAndType(postEntityId, PostActionType.TRIGGER)
        }
    }

    fun findPostProcessingAction(postEntityId: Long): PostActionEntity? {
        return readTransaction {
            postActionRepository.findByPostIdAndType(postEntityId, PostActionType.POST_PROCESSING)
        }
    }

    fun findAllPostActions(): List<PostActionEntity> {
        return readTransaction { postActionRepository.findAll() }
    }

    fun findNonTerminalPostActions(): List<PostActionEntity> {
        return readTransaction { postActionRepository.findNonTerminal() }
    }

    fun savePostAction(postAction: PostActionEntity): PostActionEntity {
        return writeTransaction { postActionRepository.save(postAction) }
    }

    fun updatePostAction(postAction: PostActionEntity): PostActionEntity {
        val updated = postAction.copy(updatedAt = java.time.LocalDateTime.now())
        writeTransaction { postActionRepository.update(updated) }
        return updated
    }

    fun deletePostAction(postEntityId: Long, type: PostActionType? = null) {
        writeTransaction {
            if (type == null) {
                postActionRepository.deleteByPostId(postEntityId)
            } else {
                postActionRepository.deleteByPostIdAndType(postEntityId, type)
            }
        }
    }
}
