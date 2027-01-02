package me.vripper.services

import me.vripper.exception.NotFoundException
import me.vripper.data.repositories.ImageRepository
import me.vripper.data.repositories.MetadataRepository
import me.vripper.data.repositories.PostActionRepository
import me.vripper.data.repositories.PostRepository
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.event.ImageEvent
import me.vripper.event.PostChangeEvent
import me.vripper.event.PostStateChange
import me.vripper.services.PersistenceWriter.Companion.PERSISTENCE_FLUSH_INTERVAL_MS
import me.vripper.utilities.DatabaseManager
import me.vripper.utilities.LoggerDelegate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Single-owner writer for download progress and post/image state changes.
 *
 * Every post mutation is assigned a durable, globally monotonic revision inside the same
 * database transaction that writes the post rows. After the transaction commits, immutable
 * [PostStateChange] rows are published through [PostChangeEvent]. This makes the change
 * stream a faithful record of persisted post state and lets clients reduce snapshots and
 * live changes by revision.
 *
 * All mutating commands are executed in FIFO order on one writer thread:
 *
 *  - Hot-path progress updates only replace the latest snapshot in the in-memory dirty maps
 *    ([dirtyPosts] / [dirtyImages]) and coalesce image events. They never touch SQLite.
 *  - A timed batch (every [PERSISTENCE_FLUSH_INTERVAL_MS]) writes every dirty post/image in a
 *    single transaction, allocating one revision for the batch.
 *  - Commands that must observe earlier hot-path updates (`finishPost`, `finishPosts`, queue
 *    status reconciliation, creation, deletion, reads used to materialize a post) are queued
 *    on the same mailbox. Because the writer is single-threaded, they naturally see every
 *    update queued before them and cannot be reordered with a background batch flush.
 *  - Callers that need a read barrier can use [flushPersistence] or [flushPersistenceAndEvents].
 *
 * The dirty maps are owned exclusively by the writer thread. Other threads only read/write
 * them through mailbox commands, except when the writer has not been started (tests/shutdown),
 * where the same command body runs inline while holding [stateLock].
 */
internal class PersistenceWriter(
    private val postRepository: PostRepository,
    private val imageRepository: ImageRepository,
    private val metadataRepository: MetadataRepository,
    private val postActionRepository: PostActionRepository,
    private val eventBus: EventBus,
) {
    private val log by LoggerDelegate()

    private companion object {
        private const val PERSISTENCE_FLUSH_INTERVAL_MS = 200L
        private const val EVENT_FLUSH_INTERVAL_MS = 100L
        private val PERSISTENCE_FLUSH_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(PERSISTENCE_FLUSH_INTERVAL_MS)
        private val EVENT_FLUSH_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(EVENT_FLUSH_INTERVAL_MS)
    }

    private class WriterCommand(
        val run: () -> Any?,
        val future: CompletableFuture<Any?>?,
    )

    // The mailbox is guarded only for cross-thread hand-off; all domain state and all
    // database access below belongs to the single writer thread. `stateLock` is never held
    // while waiting for a database call, only while enqueueing/dequeueing commands.
    private val stateLock = ReentrantLock()
    private val hasCommand = stateLock.newCondition()
    private val commands = ArrayDeque<WriterCommand>()

    /** Latest dirty snapshots, coalesced by entity id. Owned by the writer thread. */
    private val dirtyPosts = LinkedHashMap<Long, PostEntity>()
    private val dirtyImages = LinkedHashMap<Long, ImageEntity>()

    /**
     * Folder names last committed through an explicit post write (rename, automation
     * layout). Download hot-path snapshots carry a frozen post copy and must never
     * overwrite these values while they are being queued or flushed.
     */
    private val authoritativeFolderNames = HashMap<Long, String>()

    /** Coalesced image events. They are drained on a faster timer than persistence. */
    private val pendingImageUpdates = LinkedHashMap<Long, ImageEntity>()

    private var persistenceDueAtNanos = 0L
    private var eventsDueAtNanos = 0L
    private var stopping = false
    @Volatile
    private var workerThread: Thread? = null

    fun start() {
        stateLock.withLock {
            if (workerThread?.isAlive == true) {
                return
            }
            stopping = false
            workerThread = Thread.ofVirtual().name("persistence-writer").start(::runLoop)
        }
    }

    fun shutdown() {
        val thread = stateLock.withLock {
            stopping = true
            hasCommand.signalAll()
            workerThread
        }
        if (thread == null || !thread.isAlive) {
            // The worker was already stopped (for example a second shutdown or a writer
            // used only through inline fallback). Flush whatever is still dirty inline.
            stateLock.withLock {
                flushPersistenceInternal()
                flushEventsInternal()
            }
            return
        }
        if (thread !== Thread.currentThread()) {
            try {
                thread.join(10_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    /**
     * Shared mailbox dispatch used by both fire-and-forget and synchronous calls.
     *
     * - On the writer thread the action runs inline, avoiding self-deadlock.
     * - Without a live writer (before start or after shutdown) the action runs inline under
     *   [stateLock] so direct/repository callers still work and no command is lost.
     * - Otherwise the action is queued FIFO; synchronous callers wait on its future.
     */
    private fun submit(action: () -> Any?, awaitResult: Boolean): Any? {
        if (Thread.currentThread() === workerThread) {
            return action()
        }
        val future = if (awaitResult) CompletableFuture<Any?>() else null
        val queued = stateLock.withLock {
            val current = workerThread
            if (current == null || !current.isAlive) {
                return@withLock false
            }
            commands.addLast(WriterCommand(action, future))
            hasCommand.signal()
            true
        }
        if (!queued) {
            return stateLock.withLock {
                if (awaitResult) {
                    action()
                } else {
                    executeCommand(WriterCommand(action, null))
                    null
                }
            }
        }
        if (future == null) {
            return null
        }
        try {
            return future.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        }
    }

    private fun enqueue(action: () -> Unit) {
        submit(action, awaitResult = false)
    }

    private fun <T> call(action: () -> T): T {
        @Suppress("UNCHECKED_CAST")
        return submit(action, awaitResult = true) as T
    }

    private fun runLoop() {
        try {
            while (true) {
                var command: WriterCommand? = null
                var flushAndExit = false
                stateLock.withLock {
                    while (true) {
                        // Commands always win over shutdown/timers, so a command enqueued
                        // before shutdown or during the final flush is never dropped.
                        if (commands.isNotEmpty()) {
                            command = commands.removeFirst()
                            break
                        }
                        if (stopping) {
                            flushAndExit = true
                            break
                        }
                        val waitNanos = waitNanosUntilNextFlush()
                        if (waitNanos <= 0L) {
                            break
                        }
                        try {
                            if (waitNanos == Long.MAX_VALUE) {
                                hasCommand.await()
                            } else {
                                hasCommand.awaitNanos(waitNanos)
                            }
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            stopping = true
                        }
                    }
                }
                if (command != null) {
                    executeCommand(command)
                    continue
                }
                if (flushAndExit) {
                    // Drain the final dirty snapshots/events before stopping so a session
                    // switch never leaves progress only in memory. Re-check for commands
                    // that arrived while the flush was running before unregistering; once
                    // workerThread is null, new callers execute inline under stateLock.
                    flushPersistenceInternal()
                    flushEventsInternal()
                    val exit = stateLock.withLock {
                        if (commands.isEmpty()) {
                            if (workerThread === Thread.currentThread()) {
                                workerThread = null
                            }
                            hasCommand.signalAll()
                            true
                        } else {
                            false
                        }
                    }
                    if (exit) {
                        break
                    }
                    continue
                }
                runDueTimedWork()
            }
        } finally {
            stateLock.withLock {
                if (workerThread === Thread.currentThread()) {
                    workerThread = null
                }
                hasCommand.signalAll()
            }
        }
    }

    private fun executeCommand(command: WriterCommand) {
        try {
            val result = command.run()
            command.future?.complete(result)
        } catch (t: Throwable) {
            val future = command.future
            if (future != null) {
                future.completeExceptionally(t)
            } else {
                log.error("Persistence writer command failed", t)
            }
        }
    }

    private fun waitNanosUntilNextFlush(): Long {
        val now = System.nanoTime()
        var deadline = Long.MAX_VALUE
        if (persistenceDueAtNanos != 0L) {
            deadline = minOf(deadline, persistenceDueAtNanos)
        }
        if (eventsDueAtNanos != 0L) {
            deadline = minOf(deadline, eventsDueAtNanos)
        }
        if (deadline == Long.MAX_VALUE) {
            return Long.MAX_VALUE
        }
        return deadline - now
    }

    private fun runDueTimedWork() {
        val now = System.nanoTime()
        if (persistenceDueAtNanos != 0L && now >= persistenceDueAtNanos) {
            flushPersistenceInternal()
        }
        if (eventsDueAtNanos != 0L && now >= eventsDueAtNanos) {
            flushEventsInternal()
        }
    }

    private fun markDirty() {
        if (persistenceDueAtNanos == 0L) {
            persistenceDueAtNanos = System.nanoTime() + PERSISTENCE_FLUSH_INTERVAL_NANOS
        }
    }

    private fun markEvents() {
        if (eventsDueAtNanos == 0L) {
            eventsDueAtNanos = System.nanoTime() + EVENT_FLUSH_INTERVAL_NANOS
        }
    }

    private fun stageDirtyPost(post: PostEntity) {
        val folderName = authoritativeFolderNames[post.id] ?: post.folderName
        val snapshot = if (folderName == post.folderName) post else post.copy(folderName = folderName)
        dirtyPosts[snapshot.id] = snapshot.copy(hosts = snapshot.hosts.toSet())
    }

    private fun stageDirtyAndNotifyImage(image: ImageEntity) {
        val snapshot = image.copy()
        dirtyImages[image.id] = snapshot
        pendingImageUpdates[image.id] = snapshot
    }

    private fun stageDirtyAndNotifyImages(images: List<ImageEntity>) {
        images.forEach { image ->
            val snapshot = image.copy()
            dirtyImages[image.id] = snapshot
            pendingImageUpdates[image.id] = snapshot
        }
    }

    private fun markDirtyAndEvents() {
        markDirty()
        markEvents()
    }

    private fun notifyImage(image: ImageEntity) {
        pendingImageUpdates[image.id] = image.copy()
        markEvents()
    }

    private fun notifyImages(images: List<ImageEntity>) {
        images.forEach { pendingImageUpdates[it.id] = it.copy() }
        if (images.isNotEmpty()) {
            markEvents()
        }
    }

    private fun publishPostChanges(posts: List<PostEntity>) {
        if (posts.isEmpty()) return
        val changes = posts.map { post ->
            PostStateChange(
                revision = post.revision,
                postEntityId = post.id,
                deleted = false,
                postEntity = post,
            )
        }
        log.debug(
            "[{}] Publishing event: PostChangeEvent with {} upsert(s), revision={}",
            System.currentTimeMillis(),
            changes.size,
            posts.maxOf { it.revision },
        )
        eventBus.publishEvent(PostChangeEvent(changes))
    }

    private fun publishPostDeletes(changes: List<PostStateChange>) {
        if (changes.isEmpty()) return
        log.debug(
            "[{}] Publishing event: PostChangeEvent with {} tombstone(s), revision={}",
            System.currentTimeMillis(),
            changes.size,
            changes.first().revision,
        )
        eventBus.publishEvent(PostChangeEvent(changes))
    }

    // ---------------------------------------------------------------------------------
    // Hot-path write-behind updates
    // ---------------------------------------------------------------------------------

    fun queuePostAndImage(post: PostEntity, image: ImageEntity) {
        enqueue {
            stageDirtyPost(post)
            stageDirtyAndNotifyImage(image)
            markDirtyAndEvents()
        }
    }

    fun queueImage(image: ImageEntity) {
        enqueue {
            stageDirtyAndNotifyImage(image)
            markDirtyAndEvents()
        }
    }

    fun queueImages(images: List<ImageEntity>) {
        if (images.isEmpty()) return
        enqueue {
            stageDirtyAndNotifyImages(images)
            markDirtyAndEvents()
        }
    }

    /** Publishes an image progress event without marking the image dirty on disk. */
    fun queueImageNotification(image: ImageEntity) {
        enqueue { notifyImage(image) }
    }

    // ---------------------------------------------------------------------------------
    // FIFO synchronous writes
    // ---------------------------------------------------------------------------------

    fun writePost(post: PostEntity) {
        writeNow(listOf(post), emptyList())
    }

    fun writePosts(posts: List<PostEntity>) {
        writeNow(posts, emptyList())
    }

    fun writeImages(images: List<ImageEntity>) = writeNow(emptyList(), images)

    fun writeImage(image: ImageEntity) = writeNow(emptyList(), listOf(image))

    fun flushPersistence() {
        call { flushPersistenceInternal() }
    }

    fun flushPersistenceAndEvents() {
        call {
            flushPersistenceInternal()
            flushEventsInternal()
        }
    }

    /**
     * Creates posts and their images atomically under the single writer, assigning the next
     * durable revision and emitting immutable upsert snapshots. The initial status is taken
     * from the entity supplied by [PostCreationService] so creation never exposes a transient
     * STOPPED state for auto-started posts.
     */
    fun createPosts(posts: List<Pair<PostEntity, List<ImageEntity>>>): List<PostEntity> {
        if (posts.isEmpty()) {
            return emptyList()
        }
        return call {
            val saved = DatabaseManager.writeTransaction {
                val revision = postRepository.allocateRevision()
                val toSave = posts.map { (post, _) ->
                    post.copy(
                        revision = revision,
                        hosts = post.hosts.toSet(),
                    )
                }
                val savedPosts = postRepository.save(toSave)
                savedPosts.forEachIndexed { index, savedPost ->
                    val images = posts[index].second.map { it.copy(postEntityId = savedPost.id) }
                    if (images.isNotEmpty()) {
                        imageRepository.save(images)
                    }
                }
                savedPosts
            }
            publishPostChanges(saved)
            saved
        }
    }

    /**
     * Synchronous write-through used by non-download callers and terminal repair paths.
     * Dirty snapshots are removed only after the transaction succeeds, so a failed write
     * leaves the buffered snapshot available for the next timed batch.
     */
    private fun writeNow(posts: List<PostEntity>, images: List<ImageEntity>) {
        if (posts.isEmpty() && images.isEmpty()) return
        call {
            val currentById = if (posts.isNotEmpty()) {
                DatabaseManager.readTransaction {
                    postRepository.findByIds(posts.map { it.id })
                }.associateBy { it.id }
            } else {
                emptyMap()
            }
            val changedPosts = posts.filter { post ->
                val normalized = post.copy(hosts = post.hosts.toSet())
                val current = currentById[post.id]
                current == null || current.copy(revision = normalized.revision) != normalized
            }
            val revisedPosts = if (changedPosts.isNotEmpty()) {
                DatabaseManager.writeTransaction {
                    val revision = postRepository.allocateRevision()
                    val revised = changedPosts.map {
                        it.copy(revision = revision, hosts = it.hosts.toSet())
                    }
                    postRepository.update(revised)
                    revised
                }
            } else {
                emptyList()
            }
            if (images.isNotEmpty()) {
                DatabaseManager.writeTransaction { imageRepository.update(images) }
            }
            posts.forEach { authoritativeFolderNames[it.id] = it.folderName }
            val writtenIds = changedPosts.mapTo(HashSet()) { it.id }
            posts.forEach { post ->
                val normalized = post.copy(hosts = post.hosts.toSet())
                val dirty = dirtyPosts[post.id]
                // A no-op write of an older snapshot must not discard a newer buffered
                // snapshot. Only clear dirty state that was written or is identical to it.
                if (post.id in writtenIds || dirty == null || dirty == normalized) {
                    dirtyPosts.remove(post.id)
                }
            }
            images.forEach { dirtyImages.remove(it.id) }
            publishPostChanges(revisedPosts)
            if (images.isNotEmpty()) notifyImages(images)
        }
    }

    /** Returns true when the dirty snapshots are persisted (or there was nothing to write). */
    private fun flushPersistenceInternal(): Boolean {
        if (dirtyPosts.isEmpty() && dirtyImages.isEmpty()) {
            persistenceDueAtNanos = 0L
            return true
        }
        val posts = dirtyPosts.values.toList()
        val images = dirtyImages.values.toList()
        dirtyPosts.clear()
        dirtyImages.clear()
        return try {
            var revisedPosts: List<PostEntity> = emptyList()
            if (posts.isNotEmpty() || images.isNotEmpty()) {
                revisedPosts = DatabaseManager.writeTransaction {
                    val revised = if (posts.isNotEmpty()) {
                        val revision = postRepository.allocateRevision()
                        posts.map { it.copy(revision = revision) }.also { postRepository.update(it) }
                    } else {
                        emptyList()
                    }
                    if (images.isNotEmpty()) {
                        imageRepository.update(images)
                    }
                    revised
                }
            }
            persistenceDueAtNanos = 0L
            publishPostChanges(revisedPosts)
            true
        } catch (e: Exception) {
            // Keep the snapshots so the next flush retries instead of losing completed
            // download progress.
            posts.forEach { dirtyPosts.putIfAbsent(it.id, it) }
            images.forEach { dirtyImages.putIfAbsent(it.id, it) }
            persistenceDueAtNanos = System.nanoTime() + PERSISTENCE_FLUSH_INTERVAL_NANOS
            log.error(
                "Unable to persist {} post(s) / {} image(s); retrying on the next flush",
                posts.size,
                images.size,
                e,
            )
            false
        }
    }

    private fun flushEventsInternal() {
        val images = pendingImageUpdates.values.toList()
        pendingImageUpdates.clear()
        eventsDueAtNanos = 0L
        if (images.isNotEmpty()) {
            log.debug("[{}] Publishing event: ImageEvent for {} images", System.currentTimeMillis(), images.size)
            eventBus.publishEvent(ImageEvent(images))
        }
    }

    // ---------------------------------------------------------------------------------
    // Coherent reads through the writer mailbox
    // ---------------------------------------------------------------------------------

    fun findPost(id: Long): PostEntity? = call { currentPost(id) }

    /** Returns the current durable watermark together with a coherent post list. */
    fun createPostStateSnapshot(): Pair<Long, List<PostEntity>> = call {
        val (watermark, rows) = DatabaseManager.readTransaction {
            postRepository.findCurrentRevision() to postRepository.findAll()
        }
        val merged = LinkedHashMap<Long, PostEntity>()
        rows.forEach { merged[it.id] = it }
        dirtyPosts.values.forEach { merged[it.id] = it.copy() }
        watermark to merged.values.toList()
    }

    fun findAllPosts(): List<PostEntity> = call {
        val rows = DatabaseManager.readTransaction { postRepository.findAll() }
        val merged = LinkedHashMap<Long, PostEntity>()
        rows.forEach { merged[it.id] = it }
        dirtyPosts.values.forEach { merged[it.id] = it.copy() }
        merged.values.toList()
    }

    /** Reads an image row with the latest dirty snapshot taking precedence over SQLite. */
    fun findImage(id: Long): ImageEntity? = call {
        dirtyImages[id]?.copy()
            ?: DatabaseManager.readTransaction { imageRepository.findById(id).orElse(null) }
    }

    /**
     * Coherent snapshot of a post and its still-unfinished images in one mailbox turn.
     * Used by the coordinator's materializer so the row counters and image statuses come
     * from the same logical point in time.
     */
    fun findPostAndImagesNotCompleted(postEntityId: Long): Pair<PostEntity, List<ImageEntity>>? = call {
        val post = currentPost(postEntityId) ?: return@call null
        post to findImagesNotCompletedInternal(postEntityId)
    }

    fun findImagesNotCompleted(postEntityId: Long): List<ImageEntity> = call {
        findImagesNotCompletedInternal(postEntityId)
    }

    fun findImagesNotCompleted(postEntityIds: List<Long>): List<ImageEntity> = call {
        if (postEntityIds.isEmpty()) {
            return@call emptyList()
        }
        val ids = postEntityIds.toSet()
        val rows = DatabaseManager.readTransaction {
            imageRepository.findByPostEntityIdsAndIsNotCompleted(postEntityIds)
        }
        mergeImages(rows, dirtyFilter = { it.postEntityId in ids }, includeFinishedDirty = false)
    }

    fun findImagesByPost(postEntityId: Long): List<ImageEntity> = call {
        val rows = DatabaseManager.readTransaction { imageRepository.findByPostEntityId(postEntityId) }
        mergeImages(rows, dirtyFilter = { it.postEntityId == postEntityId }, includeFinishedDirty = true)
    }

    private fun currentPost(id: Long): PostEntity? {
        val dirty = dirtyPosts[id]
        return if (dirty != null) {
            dirty.copy()
        } else {
            DatabaseManager.readTransaction { postRepository.findById(id) }
        }
    }

    private fun findImagesNotCompletedInternal(postEntityId: Long): List<ImageEntity> {
        val rows = DatabaseManager.readTransaction {
            imageRepository.findByPostEntityIdAndIsNotCompleted(postEntityId)
        }
        return mergeImages(
            rows,
            dirtyFilter = { it.postEntityId == postEntityId },
            includeFinishedDirty = false,
        )
    }

    /**
     * Overlays dirty image snapshots on database rows. Queries that look for unfinished
     * images drop dirty FINISHED rows (they no longer match SQL's status filter); full
     * history queries keep every dirty row.
     */
    private fun mergeImages(
        databaseRows: List<ImageEntity>,
        dirtyFilter: (ImageEntity) -> Boolean,
        includeFinishedDirty: Boolean,
    ): List<ImageEntity> {
        val merged = LinkedHashMap<Long, ImageEntity>()
        databaseRows.forEach { merged[it.id] = it }
        dirtyImages.values.forEach { image ->
            if (!dirtyFilter(image)) return@forEach
            if (!includeFinishedDirty && image.status == Status.FINISHED) {
                merged.remove(image.id)
            } else {
                merged[image.id] = image.copy()
            }
        }
        return merged.values.sortedBy { it.id }
    }

    fun countErrorsByPostEntityId(postEntityId: Long): Int = call {
        countErrorsForPost(postEntityId)
    }

    fun countImagesInError(): Int = call {
        if (dirtyImages.isEmpty()) {
            return@call DatabaseManager.readTransaction { imageRepository.countError() }
        }
        val databaseErrorIds = DatabaseManager.readTransaction { imageRepository.findErrorIds() }
        countErrors(databaseErrorIds, dirtyFilter = { true })
    }

    private fun countErrorsForPost(postEntityId: Long): Int {
        val databaseErrorIds = DatabaseManager.readTransaction {
            imageRepository.findByPostEntityIdAndIsError(postEntityId)
        }.map { it.id }
        return countErrors(databaseErrorIds, dirtyFilter = { it.postEntityId == postEntityId })
    }

    /**
     * Rebuilds an error set from database error ids plus dirty snapshots: a dirty row
     * overrides its on-disk status even when the database row is still ERROR.
     */
    private fun countErrors(
        databaseErrorIds: Collection<Long>,
        dirtyFilter: (ImageEntity) -> Boolean,
    ): Int {
        val errorIds = databaseErrorIds.toHashSet()
        errorIds.removeAll(dirtyImages.keys)
        dirtyImages.values.forEach { image ->
            if (image.status == Status.ERROR && dirtyFilter(image)) {
                errorIds.add(image.id)
            }
        }
        return errorIds.size
    }

    // ---------------------------------------------------------------------------------
    // Queue status reconciliation and terminal transitions
    // ---------------------------------------------------------------------------------

    fun updatePostQueueStatuses(statuses: Map<Long, Status>) {
        if (statuses.isEmpty()) return
        call {
            val currentById = LinkedHashMap<Long, PostEntity>()
            val missingIds = statuses.keys.filter { dirtyPosts[it] == null }
            if (missingIds.isNotEmpty()) {
                DatabaseManager.readTransaction { postRepository.findByIds(missingIds) }
                    .forEach { currentById[it.id] = it }
            }
            statuses.keys.forEach { id ->
                dirtyPosts[id]?.let { currentById[id] = it.copy() }
            }
            val changed = statuses.mapNotNull { (postEntityId, desired) ->
                val current = currentById[postEntityId] ?: return@mapNotNull null
                if (current.status != desired &&
                    (current.status == Status.PENDING || current.status == Status.DOWNLOADING)
                ) {
                    current.copy(status = desired)
                } else {
                    null
                }
            }
            if (changed.isEmpty()) {
                return@call
            }
            val updated = DatabaseManager.writeTransaction {
                val revision = postRepository.allocateRevision()
                changed.map { it.copy(revision = revision) }.also { postRepository.update(it) }
            }
            updated.forEach { dirtyPosts.remove(it.id) }
            publishPostChanges(updated)
        }
    }

    /**
     * Atomically finalizes one post on the writer thread. All earlier queued updates for the
     * post/image are visible here because they were processed by the same FIFO mailbox before
     * this command. The post row and its still-dirty image rows are committed together.
     *
     * The [resolve] callback decides the terminal status from the authoritative counters and
     * error count; it must not call back into DataAccessService/PersistenceWriter.
     */
    fun finishPost(id: Long, resolve: (PostEntity, Int) -> PostEntity): PostEntity = call {
        val post = dirtyPosts[id]?.copy()
            ?: DatabaseManager.readTransaction { postRepository.findById(id) }
            ?: throw NotFoundException("Post with id = $id does not exist", resource = "post", id = id.toString())
        val errorCount = countErrorsForPost(id)
        val resolved = resolve(post, errorCount)
        val images = dirtyImages.values.filter { it.postEntityId == id }.map { it.copy() }
        val revised = DatabaseManager.writeTransaction {
            val revision = postRepository.allocateRevision()
            val updated = resolved.copy(revision = revision)
            postRepository.update(updated)
            if (images.isNotEmpty()) {
                imageRepository.update(images)
            }
            updated
        }
        dirtyPosts.remove(id)
        images.forEach { dirtyImages.remove(it.id) }
        publishPostChanges(listOf(revised))
        if (images.isNotEmpty()) {
            notifyImages(images)
        }
        revised
    }

    /**
     * Bulk terminal transition used by Stop / Stop All. Flushes earlier progress first so the
     * single batched read/write sees current counters/statuses, then resolves every non-finished
     * post in one transaction.
     */
    fun finishPosts(
        postEntityIds: List<Long>,
        resolve: (PostEntity, Int) -> PostEntity,
    ): List<PostEntity> = call {
        if (postEntityIds.isEmpty()) {
            return@call emptyList()
        }
        val flushed = flushPersistenceInternal()
        val ids = postEntityIds.distinct()
        val posts = if (flushed) {
            DatabaseManager.readTransaction { postRepository.findByIds(ids) }
                .filter { it.status != Status.FINISHED }
        } else {
            // If the batch flush failed, dirty snapshots are still authoritative; read them
            // through the same overlay instead of resolving terminal states from stale rows.
            ids.mapNotNull { currentPost(it) }.filter { it.status != Status.FINISHED }
        }
        if (posts.isEmpty()) {
            return@call emptyList()
        }
        val errorCounts = if (flushed) {
            DatabaseManager.readTransaction {
                imageRepository.countErrorsByPostEntityIds(posts.map { it.id })
            }
        } else {
            posts.associate { it.id to countErrorsForPost(it.id) }
        }
        val resolved = posts.map { post ->
            resolve(post.copy(), errorCounts[post.id] ?: 0)
        }
        val updated = DatabaseManager.writeTransaction {
            val revision = postRepository.allocateRevision()
            resolved.map { it.copy(revision = revision) }
                .also { postRepository.update(it) }
        }
        updated.forEach { dirtyPosts.remove(it.id) }
        publishPostChanges(updated)
        updated.filter { it.status == Status.FINISHED }
    }

    /** Stops every PENDING/DOWNLOADING post through the single revision-owning writer. */
    fun setDownloadingToStopped() {
        call {
            val updated = DatabaseManager.writeTransaction {
                val rows = postRepository.findByIds(postRepository.findAllIds())
                val merged = LinkedHashMap<Long, PostEntity>()
                rows.forEach { merged[it.id] = it }
                dirtyPosts.values.forEach { dirty ->
                    merged[dirty.id] = dirty.copy()
                }
                val current = merged.values.filter {
                    it.status == Status.DOWNLOADING || it.status == Status.PENDING
                }
                if (current.isEmpty()) {
                    emptyList()
                } else {
                    val revision = postRepository.allocateRevision()
                    current.map { it.copy(status = Status.STOPPED, revision = revision) }
                        .also { postRepository.update(it) }
                }
            }
            updated.forEach { dirtyPosts.remove(it.id) }
            publishPostChanges(updated)
        }
    }

    // ---------------------------------------------------------------------------------
    // Bulk stop / delete commands that must stay ordered with pending progress
    // ---------------------------------------------------------------------------------

    fun stopImagesByPostEntityIdAndIsNotCompleted(postEntityId: Long) {
        stopImages(setOf(postEntityId)) {
            imageRepository.stopByPostEntityIdAndIsNotCompleted(postEntityId)
        }
    }

    fun stopImagesByPostEntityIdsAndIsNotCompleted(postEntityIds: List<Long>) {
        if (postEntityIds.isEmpty()) return
        stopImages(postEntityIds.toSet()) {
            imageRepository.stopByPostEntityIdsAndIsNotCompleted(postEntityIds)
        }
    }

    fun stopImagesByPostEntityIdAndIsNotCompleted() {
        stopImages(null) {
            imageRepository.stopByPostEntityIdAndIsNotCompleted()
        }
    }

    private fun stopImages(postEntityIds: Set<Long>?, stopUnfinished: () -> Int) {
        call {
            DatabaseManager.writeTransaction { stopUnfinished() }
            alignDirtyImagesStopped(postEntityIds)
        }
    }

    /**
     * The bulk SQL update in `ImageRepository.stop...` only sees committed rows. Any
     * FINISHED image keeps its terminal state, while unfinished dirty/event snapshots are
     * rewritten to STOPPED so the next flush or UI event cannot reintroduce an active status.
     */
    private fun alignDirtyImagesStopped(postEntityIds: Set<Long>?) {
        alignImageMapStopped(dirtyImages, postEntityIds)
        alignImageMapStopped(pendingImageUpdates, postEntityIds)
    }

    private fun alignImageMapStopped(
        images: MutableMap<Long, ImageEntity>,
        postEntityIds: Set<Long>?,
    ) {
        images.replaceAll { _, image ->
            if ((postEntityIds == null || image.postEntityId in postEntityIds) && image.status != Status.FINISHED) {
                image.copy(status = Status.STOPPED)
            } else {
                image
            }
        }
    }

    fun deletePosts(postEntityIds: List<Long>) {
        if (postEntityIds.isEmpty()) return
        val deletedIds = postEntityIds.distinct()
        val deletedIdSet = deletedIds.toSet()
        call {
            val (revision, removedIds) = DatabaseManager.writeTransaction {
                val existing = postRepository.findByIds(deletedIds).map { it.id }
                val allocated = if (existing.isNotEmpty()) postRepository.allocateRevision() else 0L
                postActionRepository.deleteAllByPostIds(deletedIds)
                metadataRepository.deleteAllByPostEntityId(deletedIds)
                imageRepository.deleteAllByPostEntityId(deletedIds)
                postRepository.deleteAll(deletedIds)
                allocated to existing
            }
            // Drop buffered snapshots only after the delete commits; a failed delete must
            // not discard unflushed progress for rows that still exist.
            deletedIdSet.forEach { dirtyPosts.remove(it) }
            deletedIdSet.forEach { authoritativeFolderNames.remove(it) }
            dirtyImages.entries.removeIf { it.value.postEntityId in deletedIdSet }
            pendingImageUpdates.entries.removeIf { it.value.postEntityId in deletedIdSet }
            if (removedIds.isNotEmpty()) {
                publishPostDeletes(
                    removedIds.map { id ->
                        PostStateChange(
                            revision = revision,
                            postEntityId = id,
                            deleted = true,
                            postEntity = null,
                        )
                    }
                )
            }
        }
    }
}
