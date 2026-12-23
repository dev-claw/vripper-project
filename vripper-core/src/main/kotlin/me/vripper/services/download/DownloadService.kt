package me.vripper.services.download

import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.event.StoppedAllEvent
import me.vripper.event.StoppedEvent
import me.vripper.services.DataAccessService
import me.vripper.services.SettingsService
import me.vripper.services.download.SharedLock.downloadManagerCondition
import me.vripper.services.download.SharedLock.downloadManagerLock
import me.vripper.services.download.SharedLock.downloadOperationLock
import me.vripper.utilities.LoggerDelegate
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.withLock

internal class DownloadService(
    private val settingsService: SettingsService,
    private val dataAccessService: DataAccessService,
    private val queueManager: QueueManager,
    private val eventBus: EventBus
) {

    private val log by LoggerDelegate()
    private var downloadMonitorThread: Thread? = null
    private var materializerExecutor: ExecutorService? = null
    private val materializationScheduled = AtomicBoolean()
    private val operationLock = downloadOperationLock

    companion object {
        internal const val MAX_POOL_SIZE = 24
        private const val SCHEDULER_RETRY_DELAY_MS = 1_000L
        private const val SCHEDULER_POLL_MS = 1_000L
        // Keep a small working set in memory. The scheduler requests a refill when the
        // pending queue falls below LOW; the materializer fills up to HIGH.
        private const val PENDING_LOW_WATERMARK_IMAGES = 500
        private const val PENDING_HIGH_WATERMARK_IMAGES = 1_000
        // Also cap the number of pending post groups so datasets made of one-image posts
        // do not turn the queue into an unbounded number of tiny groups.
        private const val PENDING_HIGH_WATERMARK_POSTS = 1_000
        private const val POST_UPDATE_CHUNK_SIZE = 500

        internal fun selectCandidates(
            pending: Iterable<ImageQueueElement>,
            running: Map<Byte, Int>,
            maxGlobalConcurrent: Int,
            maxConcurrentPerHost: Int,
        ): List<ImageQueueElement> {
            if (pending.none()) {
                return emptyList()
            }
            val runningPerHost = running.toMutableMap()
            var totalRunning = runningPerHost.values.sum()
            val globalLimit = if (maxGlobalConcurrent == 0) MAX_POOL_SIZE else maxGlobalConcurrent
            val accepted = ArrayList<ImageQueueElement>()
            for (candidate in pending) {
                if (totalRunning >= globalLimit) {
                    break
                }
                val hostRunning = runningPerHost[candidate.host] ?: 0
                if (hostRunning >= maxConcurrentPerHost) {
                    continue
                }
                accepted.add(candidate)
                runningPerHost[candidate.host] = hostRunning + 1
                totalRunning++
            }
            return accepted
        }
    }

    fun init() {
        halt()
        // A previous shutdown may have stopped the queue's background executors; start()
        // is idempotent and also re-enables them after an in-process restart.
        queueManager.start()
        materializerExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread.ofVirtual().name("Queue Materializer").unstarted(runnable)
        }
        downloadMonitorThread = Thread.ofVirtual().name("Download Monitor").unstarted(Runnable {
            log.info("DownloadManager have been initialized")
            while (!Thread.currentThread().isInterrupted) {
                try {
                    // Database loading happens on the materializer thread, never while
                    // holding downloadManagerLock. The scheduler only consumes ready work.
                    ensureMaterialization()
                    downloadManagerLock.withLock {
                        queueManager.accept(nextAcceptedCandidates())
                        try {
                            downloadManagerCondition.await(SCHEDULER_POLL_MS, TimeUnit.MILLISECONDS)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                        }
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } catch (e: Exception) {
                    log.error("Unexpected error in download scheduler loop; retrying", e)
                    try {
                        Thread.sleep(SCHEDULER_RETRY_DELAY_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
            }
            log.info("Scheduler have been shutdown")
        })
        downloadMonitorThread?.start()
    }

    fun halt() {
        val executor = materializerExecutor
        materializerExecutor = null
        materializationScheduled.set(false)
        executor?.shutdownNow()

        val thread = downloadMonitorThread ?: return
        downloadMonitorThread = null
        if (thread === Thread.currentThread()) {
            thread.interrupt()
            return
        }
        thread.interrupt()
        try {
            thread.join()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Stops all download background work, including the queue's progress and
     * reconciliation schedulers. Called on application stop; [init] sets everything up
     * again if the application is restarted in the same process.
     */
    fun shutdown() {
        halt()
        queueManager.shutdown()
    }

    fun stop(postEntityIds: List<Long>) {
        require(postEntityIds.isNotEmpty()) { "postEntityIds must not be empty; use stopAll() instead" }
        operationLock.withLock {
            val postIdSet = postEntityIds.toSet()
            val toStop = downloadManagerLock.withLock {
                // Cancel both queued and currently-loading entries. A materializer that
                // already passed the database read will observe the cancellation when it
                // tries to publish its group and will discard it.
                queueManager.removeDeferredPosts(postIdSet)
                queueManager.cancelMaterializingPosts(postIdSet)
                val detached = postEntityIds.flatMap { postEntityId ->
                    queueManager.clearPending(postEntityId, report = false)
                    queueManager.detachRunning(postEntityId)
                }
                downloadManagerCondition.signal()
                detached
            }
            queueManager.stopAndAwait(toStop)
            dataAccessService.stopImagesByPostEntityIdsAndIsNotCompleted(postEntityIds)
            // Bulk status reconciliation: one query for error counts and one batched write
            // instead of a read/write transaction per post.
            dataAccessService.finishPosts(postEntityIds)
            queueManager.reportQueueState()
            log.debug(
                "[{}] Publishing event: StoppedEvent for {} posts",
                System.currentTimeMillis(),
                postEntityIds.size
            )
            eventBus.publishEvent(StoppedEvent(postEntityIds))
        }
    }

    fun stopAll() {
        operationLock.withLock {
            val toStop = downloadManagerLock.withLock {
                queueManager.clearDeferredPosts()
                queueManager.clearMaterializingPosts()
                queueManager.clearPending()
                val detached = queueManager.detachRunning()
                downloadManagerCondition.signal()
                detached
            }
            queueManager.stopAndAwait(toStop)
            val postEntityIds = dataAccessService.findAllNonCompletedPostEntityIds()
            dataAccessService.stopImagesByPostEntityIdAndIsNotCompleted()
            // One batched reconciliation instead of one read/write transaction per post.
            // At 20,000 posts this turns a multi-second loop into a handful of queries.
            dataAccessService.finishPosts(postEntityIds)
            queueManager.reportQueueState()
            log.debug("[{}] Publishing event: StoppedAllEvent", System.currentTimeMillis())
            eventBus.publishEvent(StoppedAllEvent())
        }
    }

    fun restartAll(postEntities: List<PostEntity> = emptyList()) {
        // The database may lag behind the in-memory entities because completed images are
        // persisted in batches. Flush first so a no-argument restart sees current counters.
        if (postEntities.isEmpty()) {
            dataAccessService.flushPersistenceNow()
        }
        val posts = if (postEntities.isNotEmpty()) postEntities else dataAccessService.findAllPosts()
        if (posts.isEmpty()) {
            return
        }
        operationLock.withLock {
            val selected = downloadManagerLock.withLock {
                posts.asSequence()
                    .filter { it.done < it.total }
                    .filterNot { post ->
                        queueManager.isPending(post.id) ||
                            queueManager.isRunning(post.id) ||
                            queueManager.isDeferred(post.id) ||
                            queueManager.isMaterializing(post.id)
                    }
                    .distinctBy { it.id }
                    .sortedBy { it.addedOn }
                    .toList()
            }
            if (selected.isEmpty()) {
                log.debug(
                    "Restart: nothing to enqueue (posts={}, pending={}, running={}, deferred={})",
                    posts.size,
                    queueManager.pendingCount(),
                    queueManager.runningTotalCount(),
                    queueManager.deferredPostCount()
                )
                return@withLock
            }
            selected.forEach { it.status = Status.PENDING }
            selected.chunked(POST_UPDATE_CHUNK_SIZE).forEach { chunk ->
                dataAccessService.updatePosts(chunk)
            }
            downloadManagerLock.withLock {
                queueManager.addDeferredPosts(selected.map { post ->
                    DeferredPost(post.id, (post.total - post.done).coerceAtLeast(0))
                })
                // Tests and callers that use restartAll without init() still need an
                // immediately usable pending queue. In a running application the
                // background materializer handles this without blocking Start All.
                if (materializerExecutor == null) {
                    materializeInitialBacklog()
                }
                queueManager.reportQueueState()
                downloadManagerCondition.signal()
            }
            ensureMaterialization()
            log.debug(
                "Restart: queued {} post(s); pending={}, running={}, deferred={}",
                selected.size,
                queueManager.pendingCount(),
                queueManager.runningTotalCount(),
                queueManager.deferredPostCount()
            )
        }
    }

    fun move(postEntityId: Long, position: MovePosition) {
        queueManager.move(postEntityId, position)
    }

    /**
     * Synchronous fallback used by restartAll() when no materializer executor exists
     * (notably unit tests). The normal scheduler path uses [materializeInBackground] so
     * database work never runs under downloadManagerLock. Caller must hold the lock.
     *
     * Entries are replaced in place after the batch is persisted, so the queue keeps the
     * backlog order even though loading and persistence are batched.
     */
    private fun materializeInitialBacklog() {
        if (!queueManager.hasDeferredPosts()) {
            return
        }
        val toMaterialize = ArrayList<Pair<Long, List<ImageQueueElement>>>()
        val imagesToPersist = ArrayList<ImageEntity>()
        var materializedImages = queueManager.pendingCount()
        for (deferred in queueManager.deferredPosts()) {
            if (materializedImages >= PENDING_HIGH_WATERMARK_IMAGES ||
                queueManager.pendingPostCount() >= PENDING_HIGH_WATERMARK_POSTS
            ) {
                break
            }
            val postEntityId = deferred.postEntityId
            val images = try {
                dataAccessService.findByPostEntityIdAndIsNotCompleted(postEntityId)
            } catch (e: Exception) {
                log.error("Unable to load pending images for post {}", postEntityId, e)
                break
            }
            if (images.isEmpty()) {
                // The post was marked PENDING up front; reconcile it now that there is
                // nothing left to enqueue so it cannot stay PENDING forever.
                queueManager.removeDeferredPost(postEntityId)
                dataAccessService.finishPost(postEntityId)
                continue
            }
            images.forEach { image ->
                image.status = Status.PENDING
                image.downloaded = 0
            }
            imagesToPersist.addAll(images)
            toMaterialize.add(
                postEntityId to images.map { image ->
                    ImageQueueElement(image.id, image.postEntityId, image.host, image)
                }
            )
            materializedImages += images.size
        }
        if (toMaterialize.isNotEmpty()) {
            // Persist before touching the queue. If the write fails the entries are still
            // deferred, so the next attempt simply retries them.
            dataAccessService.updateImages(imagesToPersist)
            toMaterialize.forEach { (postEntityId, elements) ->
                queueManager.replaceDeferredWithPending(postEntityId, elements)
            }
            log.debug(
                "Materialized {} post(s) / {} image(s) from backlog; pending={}, deferred={}",
                toMaterialize.size,
                imagesToPersist.size,
                queueManager.pendingCount(),
                queueManager.deferredPostCount()
            )
        }
    }

    /**
     * Requests a refill when the pending queue is running low. Only one materialization
     * task can be active at a time, which preserves backlog order and prevents parallel
     * database scans from fighting over the same posts.
     */
    private fun ensureMaterialization() {
        val executor = materializerExecutor ?: return
        if (!needsMaterialization()) {
            return
        }
        if (!materializationScheduled.compareAndSet(false, true)) {
            return
        }
        try {
            executor.execute(::materializeInBackground)
        } catch (_: RejectedExecutionException) {
            // halt() can race a scheduler tick while shutting down.
            materializationScheduled.set(false)
        }
    }

    private fun needsMaterialization(): Boolean {
        return queueManager.pendingCount() < PENDING_LOW_WATERMARK_IMAGES &&
            queueManager.pendingPostCount() < PENDING_HIGH_WATERMARK_POSTS &&
            queueManager.hasDeferredPosts()
    }

    /**
     * Background producer for the two-level queue. It loads a post's images from SQLite,
     * resets their status, and only takes downloadManagerLock for the final queue mutation.
     * This keeps database latency out of the scheduler's critical section.
     */
    private fun materializeInBackground() {
        var progressed = false
        try {
            while (!Thread.currentThread().isInterrupted &&
                queueManager.pendingCount() < PENDING_HIGH_WATERMARK_IMAGES &&
                queueManager.pendingPostCount() < PENDING_HIGH_WATERMARK_POSTS &&
                queueManager.hasDeferredPosts()
            ) {
                if (!materializeNextPost()) {
                    break
                }
                progressed = true
            }
        } catch (e: Exception) {
            log.error("Unexpected error while materializing the download backlog", e)
        } finally {
            materializationScheduled.set(false)
            downloadManagerLock.withLock { downloadManagerCondition.signal() }
            // A stop or a full scheduler wake may have happened while the final post was
            // being loaded. Re-check the low watermark so the queue cannot drain silently.
            // Only re-arm after progress: a post that keeps failing to load must not turn
            // this into a hot retry loop (the scheduler re-checks once per tick instead).
            if (progressed && needsMaterialization()) {
                ensureMaterialization()
            }
        }
    }

    /**
     * Loads and enqueues exactly one deferred post. Returns false when there is no work
     * left, when the post was cancelled while its images were being read, or when loading
     * failed (in which case the entry is rotated to the back of the backlog).
     */
    private fun materializeNextPost(): Boolean {
        val deferred = queueManager.takeFirstDeferredPostForMaterialization() ?: return false
        val postEntityId = deferred.postEntityId
        try {
            val images = dataAccessService.findByPostEntityIdAndIsNotCompleted(postEntityId)
            if (Thread.currentThread().isInterrupted) {
                queueManager.restoreDeferredPostIfMaterializing(deferred)
                return false
            }
            if (images.isEmpty()) {
                // The post was marked PENDING up front. Reconcile it now that there is
                // nothing left to enqueue so it cannot stay PENDING forever.
                if (queueManager.discardMaterialization(postEntityId)) {
                    dataAccessService.finishPost(postEntityId)
                }
                return true
            }
            images.forEach { image ->
                image.status = Status.PENDING
                image.downloaded = 0
            }
            dataAccessService.updateImages(images)
            val elements = images.map { image ->
                ImageQueueElement(image.id, image.postEntityId, image.host, image)
            }
            val enqueued = queueManager.completeMaterialization(postEntityId, elements)
            if (!enqueued) {
                // stop()/stopAll() won the race. Undo the PENDING reset so the database
                // does not retain a queued state for a post that is no longer active.
                runCatching { dataAccessService.stopImagesByPostEntityIdAndIsNotCompleted(postEntityId) }
                    .onFailure { log.warn("Unable to stop images for cancelled post {}", postEntityId, it) }
                return false
            }
            log.debug(
                "Materialized post {} / {} image(s); pending={}, deferred={}",
                postEntityId,
                elements.size,
                queueManager.pendingCount(),
                queueManager.deferredPostCount()
            )
            queueManager.reportQueueProgress()
            downloadManagerLock.withLock { downloadManagerCondition.signal() }
            return true
        } catch (e: Exception) {
            // Rotate the failed post to the back of the backlog so one row that keeps
            // failing to load cannot block every post behind it.
            log.error(
                "Unable to materialize post {}; moving it to the back of the backlog",
                postEntityId,
                e
            )
            queueManager.requeueFailedMaterialization(postEntityId)
            return false
        }
    }

    private fun nextAcceptedCandidates(): List<ImageQueueElement> {
        // The scheduler must never perform database I/O while holding downloadManagerLock.
        // ensureMaterialization() keeps pending populated from the background producer.
        val connectionSettings = settingsService.settings.connectionSettings
        // Lazy view: the scheduler runs on every queue signal, so materializing the full
        // pending list here would add O(total pending images) allocation under the lock.
        val pending = queueManager.pendingSequence()
        val running = queueManager.runningTotalCount()
        val accepted = selectCandidates(
            pending.asIterable(),
            running,
            connectionSettings.maxGlobalConcurrent,
            connectionSettings.maxConcurrentPerHost,
        )
        if (log.isDebugEnabled) {
            log.debug(
                "Scheduler tick: pending={} (perHost={}), running={}, limits=(global={}, perHost={}), accepted={} (perHost={})",
                queueManager.pendingCount(),
                pending.asIterable().groupingBy { it.host }.eachCount(),
                running,
                connectionSettings.maxGlobalConcurrent,
                connectionSettings.maxConcurrentPerHost,
                accepted.size,
                accepted.groupingBy { it.host }.eachCount(),
            )
        }
        return accepted
    }
}