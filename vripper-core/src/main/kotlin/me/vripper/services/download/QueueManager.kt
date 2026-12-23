package me.vripper.services.download

import dev.failsafe.Failsafe
import dev.failsafe.RetryPolicy
import me.vripper.entities.Status
import me.vripper.event.ErrorCountEvent
import me.vripper.event.EventBus
import me.vripper.event.QueueStateEvent
import me.vripper.host.Host
import me.vripper.model.ErrorCount
import me.vripper.model.QueueState
import me.vripper.model.Rank
import me.vripper.services.DataAccessService
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import me.vripper.services.download.SharedLock.downloadManagerCondition
import me.vripper.services.download.SharedLock.downloadManagerLock
import me.vripper.services.download.SharedLock.downloadOperationLock
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.downloadRunner
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.withLock

/**
 * One position in the download queue.
 *
 * The queue keeps both kinds of entries in a single ordered sequence. That makes the
 * logical order independent of whether a post's images have already been loaded, so a
 * user can move a deferred post just like a materialized one.
 */
internal sealed interface QueueEntry {
    val postEntityId: Long
}

/**
 * A post waiting in the backlog. Only its identity and image count are retained, so
 * queueing tens of thousands of posts does not load their image rows into memory.
 */
internal data class DeferredPost(
    override val postEntityId: Long,
    val imageCount: Int,
    /**
     * True while a background materializer is loading this post's images. While set, the
     * entry is left in place but skipped by [QueueManager.takeFirstDeferredPostForMaterialization]
     * so two materialization passes cannot pick the same post.
     */
    var materializing: Boolean = false,
) : QueueEntry

/** A post whose images are loaded and can be handed to the scheduler immediately. */
internal data class MaterializedPost(
    override val postEntityId: Long,
    val images: MutableList<ImageQueueElement>,
) : QueueEntry

/**
 * Owns the two-level download queue:
 *
 *  - [DeferredPost] entries are compact backlog markers. They cost a `Long` + `Int` and
 *    are never touched by the scheduler.
 *  - [MaterializedPost] entries hold the actual images that are ready to run.
 *
 * Only a bounded window of posts is materialized at a time (see `DownloadService`), so
 * memory stays proportional to the active working set instead of the whole database.
 *
 * All mutations of the queue are guarded by [downloadManagerLock]. Read-only counters are
 * maintained incrementally (`pendingImageCount`, `deferredImageCount`) so the scheduler
 * never has to flatten the queue just to count it.
 */
internal class QueueManager(
    private val dataAccessService: DataAccessService,
    private val hosts: List<Host>,
    private val settingsService: SettingsService,
    private val retryPolicyService: RetryPolicyService,
    private val eventBus: EventBus
) {
    private val log by LoggerDelegate()
    private val running: MutableList<ImageDownloadRunnable> = mutableListOf()

    /** Ordered logical queue containing both deferred and materialized posts. */
    private val queue: ArrayDeque<QueueEntry> = ArrayDeque()
    private val deferredPostIds: MutableSet<Long> = HashSet()
    private val pendingPostIds: MutableSet<Long> = HashSet()
    private var deferredImageCount: Int = 0
    private var pendingImageCount: Int = 0

    private val errorCountUpdateRequested = AtomicBoolean()
    private val errorCountUpdateRunning = AtomicBoolean()
    private val postStatusUpdateRequested = AtomicBoolean()
    private val postStatusUpdateRunning = AtomicBoolean()
    private val progressReportRequested = AtomicBoolean()
    private val progressReportScheduled = AtomicBoolean()

    internal companion object {
        private const val STOP_POLL_INTERVAL_MS = 50L
        private const val STOP_TIMEOUT_MS = 30_000L
        private const val ERROR_COUNT_REFRESH_DELAY_MS = 250L

        /**
         * Minimum spacing between progress queue-state events. Structural changes (start,
         * stop, move, clear) still publish immediately; this throttle only applies to the
         * per-image hot path, which would otherwise emit millions of events.
         */
        private const val PROGRESS_REPORT_INTERVAL_MS = 100L

        /**
         * Minimum spacing between post-status reconciliation passes. Reconciliation is
         * level-triggered, so a slightly delayed pass observes the same or newer state and
         * still converges; coalescing it keeps the download hot path free of database work.
         */
        private const val POST_STATUS_RECONCILE_INTERVAL_MS = 250L

        private fun createProgressExecutor(): ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread.ofVirtual().name("queue-progress").unstarted(runnable)
            }

        private fun createReconciliationExecutor(): ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread.ofVirtual().name("post-status-reconciliation").unstarted(runnable)
            }
    }

    /**
     * Per-instance schedulers. Keeping them off the companion means a stopped queue (app
     * shutdown, tests) stops its delayed tasks too; a static executor would let a task
     * from an old instance read from a database that has since been closed or replaced.
     */
    @Volatile
    private var progressExecutor: ScheduledExecutorService? = createProgressExecutor()

    @Volatile
    private var reconciliationExecutor: ScheduledExecutorService? = createReconciliationExecutor()

    /** When false, [reportQueueProgress] and reconciliation stop scheduling work. */
    @Volatile
    private var active = true

    /**
     * (Re)enables background progress reporting and post-status reconciliation, creating
     * fresh executors if [shutdown] stopped the previous ones. Idempotent; called from
     * `DownloadService.init()` so an in-process session restart works.
     */
    fun start() {
        synchronized(this) {
            if (progressExecutor == null) {
                progressExecutor = createProgressExecutor()
            }
            if (reconciliationExecutor == null) {
                reconciliationExecutor = createReconciliationExecutor()
            }
            active = true
        }
    }

    /**
     * Stops the queue's background executors and cancels pending progress/reconciliation
     * work. Call on application shutdown (after stopping downloads) and in tests before
     * the database is closed or replaced.
     */
    fun shutdown() {
        synchronized(this) {
            active = false
            progressExecutor?.shutdownNow()
            progressExecutor = null
            reconciliationExecutor?.shutdownNow()
            reconciliationExecutor = null
            progressReportScheduled.set(false)
            progressReportRequested.set(false)
            postStatusUpdateRunning.set(false)
            postStatusUpdateRequested.set(false)
        }
    }

    // ---------------------------------------------------------------------------------
    // Enqueueing
    // ---------------------------------------------------------------------------------

    /**
     * Appends compact backlog entries. Duplicate posts are ignored so a re-entrant
     * "Start All" cannot enqueue the same post twice.
     */
    fun addDeferredPosts(posts: List<DeferredPost>) {
        downloadManagerLock.withLock {
            posts.forEach { post ->
                if (deferredPostIds.add(post.postEntityId)) {
                    queue.addLast(post)
                    deferredImageCount += post.imageCount
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------
    // Backlog inspection and materialization
    // ---------------------------------------------------------------------------------

    fun hasDeferredPosts(): Boolean = downloadManagerLock.withLock { deferredPostIds.isNotEmpty() }

    fun deferredPostCount(): Int = downloadManagerLock.withLock { deferredPostIds.size }

    fun isDeferred(postEntityId: Long): Boolean = downloadManagerLock.withLock { postEntityId in deferredPostIds }

    /** Snapshot of the backlog in logical order. Used by the synchronous fallback only. */
    fun deferredPosts(): List<DeferredPost> = downloadManagerLock.withLock {
        queue.filterIsInstance<DeferredPost>().map { it.copy(materializing = false) }
    }

    /**
     * Marks the first deferred entry as "being loaded" and returns it. The caller must
     * eventually call [completeMaterialization], [discardMaterialization] or
     * [restoreDeferredPostIfMaterializing]; the entry stays in the queue in the meantime so
     * the logical order is preserved.
     */
    fun takeFirstDeferredPostForMaterialization(): DeferredPost? = downloadManagerLock.withLock {
        val deferred = queue.firstOrNull { it is DeferredPost && !it.materializing } as? DeferredPost
        deferred?.also { it.materializing = true }
    }

    fun isMaterializing(postEntityId: Long): Boolean =
        downloadManagerLock.withLock { queue.any { it is DeferredPost && it.postEntityId == postEntityId && it.materializing } }

    fun cancelMaterializingPosts(postEntityIds: Set<Long>) {
        if (postEntityIds.isEmpty()) {
            return
        }
        downloadManagerLock.withLock {
            queue.forEach { entry ->
                if (entry is DeferredPost && entry.postEntityId in postEntityIds) {
                    entry.materializing = false
                }
            }
        }
    }

    fun clearMaterializingPosts() {
        downloadManagerLock.withLock {
            queue.forEach { entry ->
                if (entry is DeferredPost) {
                    entry.materializing = false
                }
            }
        }
    }

    /**
     * Publishes a loaded post to the scheduler, replacing its deferred entry in place.
     * Returns false when stop()/stopAll() removed the entry while it was being loaded.
     */
    fun completeMaterialization(postEntityId: Long, images: List<ImageQueueElement>): Boolean {
        if (images.isEmpty()) {
            return false
        }
        return downloadManagerLock.withLock {
            val index = queue.indexOfFirst { it is DeferredPost && it.postEntityId == postEntityId }
            if (index < 0) {
                false
            } else {
                val deferred = queue[index] as DeferredPost
                if (!deferred.materializing) {
                    false
                } else {
                    deferredPostIds.remove(postEntityId)
                    deferredImageCount -= deferred.imageCount
                    queue[index] = MaterializedPost(postEntityId, images.toMutableList())
                    pendingPostIds.add(postEntityId)
                    pendingImageCount += images.size
                    true
                }
            }
        }
    }

    /**
     * Removes a deferred entry that produced no images (for example a post whose remaining
     * images were all deleted). Returns true when this call removed it.
     */
    fun discardMaterialization(postEntityId: Long): Boolean = downloadManagerLock.withLock {
        val index = queue.indexOfFirst { it is DeferredPost && it.postEntityId == postEntityId }
        if (index < 0) {
            false
        } else {
            val deferred = queue.removeAt(index) as DeferredPost
            deferredPostIds.remove(postEntityId)
            deferredImageCount -= deferred.imageCount
            true
        }
    }

    /**
     * Clears the "loading" flag after an interrupted load. The entry keeps its position,
     * so a subsequent pass retries it in backlog order.
     */
    fun restoreDeferredPostIfMaterializing(post: DeferredPost): Boolean =
        downloadManagerLock.withLock {
            val entry = queue.firstOrNull {
                it is DeferredPost && it.postEntityId == post.postEntityId && it.materializing
            } as? DeferredPost
            if (entry == null) {
                false
            } else {
                entry.materializing = false
                true
            }
        }

    /**
     * Clears the "loading" flag after a failed load and moves the entry to the end of the
     * backlog.
     *
     * Leaving it at the head would block every post behind it: the materializer always
     * picks the first deferred entry, so a single post that keeps failing to load (for
     * example a row that makes deserialization throw) would stall the whole queue.
     * Rotating it to the back lets the remaining posts materialize; the next pass retries
     * it once, so a systemic failure still backs off to one attempt per scheduler tick.
     */
    fun requeueFailedMaterialization(postEntityId: Long): Boolean =
        downloadManagerLock.withLock {
            val index = queue.indexOfFirst {
                it is DeferredPost && it.postEntityId == postEntityId && it.materializing
            }
            if (index < 0) {
                false
            } else {
                val entry = queue.removeAt(index) as DeferredPost
                entry.materializing = false
                queue.addLast(entry)
                true
            }
        }

    /**
     * Replaces a deferred entry with its materialized images while keeping the post's
     * position in the queue. Used by the synchronous fallback materializer.
     */
    fun replaceDeferredWithPending(postEntityId: Long, images: List<ImageQueueElement>): Boolean {
        if (images.isEmpty()) {
            return false
        }
        return downloadManagerLock.withLock {
            val index = queue.indexOfFirst { it is DeferredPost && it.postEntityId == postEntityId }
            if (index < 0) {
                false
            } else {
                val deferred = queue[index] as DeferredPost
                deferredPostIds.remove(postEntityId)
                deferredImageCount -= deferred.imageCount
                queue[index] = MaterializedPost(postEntityId, images.toMutableList())
                pendingPostIds.add(postEntityId)
                pendingImageCount += images.size
                true
            }
        }
    }

    fun removeDeferredPost(postEntityId: Long): Boolean = downloadManagerLock.withLock {
        val index = queue.indexOfFirst { it is DeferredPost && it.postEntityId == postEntityId }
        if (index < 0) {
            false
        } else {
            val deferred = queue.removeAt(index) as DeferredPost
            deferredPostIds.remove(postEntityId)
            deferredImageCount -= deferred.imageCount
            true
        }
    }

    fun removeDeferredPosts(postEntityIds: Set<Long>) {
        if (postEntityIds.isEmpty()) {
            return
        }
        downloadManagerLock.withLock {
            val iterator = queue.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry is DeferredPost && entry.postEntityId in postEntityIds) {
                    iterator.remove()
                    deferredPostIds.remove(entry.postEntityId)
                    deferredImageCount -= entry.imageCount
                }
            }
        }
    }

    fun clearDeferredPosts() {
        downloadManagerLock.withLock {
            queue.removeIf { entry ->
                if (entry is DeferredPost) {
                    deferredPostIds.remove(entry.postEntityId)
                    deferredImageCount -= entry.imageCount
                    true
                } else {
                    false
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------
    // Materialized queue
    // ---------------------------------------------------------------------------------

    /**
     * Removes queued images for the given post (or every post when null). Images that are
     * already running are not touched here; callers detach them separately.
     */
    fun clearPending(postEntityId: Long? = null, report: Boolean = true) {
        downloadManagerLock.withLock {
            val iterator = queue.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry is MaterializedPost && (postEntityId == null || entry.postEntityId == postEntityId)) {
                    pendingImageCount -= entry.images.size
                    pendingPostIds.remove(entry.postEntityId)
                    iterator.remove()
                }
            }
        }
        if (report) {
            reportQueueState()
        }
    }

    fun pending(): List<ImageQueueElement> = downloadManagerLock.withLock {
        queue.filterIsInstance<MaterializedPost>().flatMap { it.images }
    }

    fun pendingSequence(): Sequence<ImageQueueElement> = downloadManagerLock.withLock {
        queue.asSequence()
            .filterIsInstance<MaterializedPost>()
            .flatMap { it.images.asSequence() }
    }

    fun pendingCount(): Int = downloadManagerLock.withLock { pendingImageCount }

    fun pendingPostCount(): Int = downloadManagerLock.withLock { pendingPostIds.size }

    fun isPending(postEntityId: Long): Boolean = downloadManagerLock.withLock { postEntityId in pendingPostIds }

    fun isRunning(postEntityId: Long): Boolean = downloadManagerLock.withLock {
        running.any { it.context.imageEntity.postEntityId == postEntityId }
    }

    // ---------------------------------------------------------------------------------
    // Reordering
    // ---------------------------------------------------------------------------------

    /**
     * Moves a post within the logical queue. Because deferred and materialized posts share
     * the same sequence, this also works for posts whose images have not been loaded yet.
     *
     * Note: posts that are already materialized may still start before a deferred post that
     * was moved above them. That window is bounded by the materialization watermark
     * (a few hundred images), not by the dataset size.
     */
    fun move(postEntityId: Long, position: MovePosition) {
        downloadManagerLock.withLock {
            val index = queue.indexOfFirst { it.postEntityId == postEntityId }
            if (index < 0) {
                return@withLock
            }
            when (position) {
                MovePosition.UP -> {
                    if (index > 0) {
                        Collections.swap(queue, index, index - 1)
                    }
                }

                MovePosition.DOWN -> {
                    if (index < queue.size - 1) {
                        Collections.swap(queue, index, index + 1)
                    }
                }

                MovePosition.TOP -> {
                    if (index > 0) {
                        queue.addFirst(queue.removeAt(index))
                    }
                }

                MovePosition.BOTTOM -> {
                    if (index < queue.size - 1) {
                        queue.addLast(queue.removeAt(index))
                    }
                }
            }
            reportQueueState()
        }
    }

    // ---------------------------------------------------------------------------------
    // Running downloads
    // ---------------------------------------------------------------------------------

    fun runningTotalCount(): Map<Byte, Int> {
        return hosts.associate { host ->
            Pair(
                host.hostId, running.count { it.context.imageEntity.host == host.hostId })
        }
    }

    fun detachRunning(postEntityId: Long? = null): List<ImageDownloadRunnable> {
        val toProcess =
            if (postEntityId != null) running.filter { it.context.imageEntity.postEntityId == postEntityId } else running.toList()
        toProcess.forEach { it.markStopped() }
        running.removeAll(toProcess)
        return toProcess
    }

    fun stopAndAwait(runnables: List<ImageDownloadRunnable>) {
        if (runnables.isEmpty()) {
            return
        }
        runnables.forEach { it.stop() }
        val deadline = System.currentTimeMillis() + STOP_TIMEOUT_MS
        while (runnables.any { !it.context.completed }) {
            if (System.currentTimeMillis() >= deadline) {
                log.warn("Timed out waiting for {} download(s) to stop", runnables.count { !it.context.completed })
                return
            }
            try {
                Thread.sleep(STOP_POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    fun clearRunningRunnable(imageId: Long) {
        running.removeIf { it.context.imageEntity.id == imageId }
    }

    /**
     * Removes accepted images from the pending queue and launches them.
     *
     * The image entity travels with the queue element, so launching does not need a
     * database read while holding [downloadManagerLock]. Callers that build elements by
     * hand (tests, diagnostics) can leave the entity null and fall back to a lookup.
     */
    fun accept(accepted: List<ImageQueueElement>) {
        if (accepted.isEmpty()) {
            return
        }
        downloadManagerLock.withLock {
            log.debug(
                "accept: launching {} image(s) for post(s) {} (perHost={})",
                accepted.size,
                accepted.map { it.postEntityId }.distinct(),
                accepted.groupingBy { it.host }.eachCount()
            )
            val acceptedIds = accepted.mapTo(HashSet()) { it.imageEntityId }
            val iterator = queue.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry is MaterializedPost) {
                    val before = entry.images.size
                    entry.images.removeAll { it.imageEntityId in acceptedIds }
                    pendingImageCount -= before - entry.images.size
                    if (entry.images.isEmpty()) {
                        pendingPostIds.remove(entry.postEntityId)
                        iterator.remove()
                    }
                }
            }
            accepted.forEach { element ->
                try {
                    val image = element.imageEntity
                        ?: dataAccessService.findImageById(element.imageEntityId)
                            .orElseThrow { NoSuchElementException("Image ${element.imageEntityId} no longer exists") }
                    val runnable = ImageDownloadRunnable(image, settingsService.settings.copy())
                    // Register before launching: a fast download can complete inline or on
                    // its virtual thread before launch() returns, and afterJobFinish() must
                    // find the runnable in `running` or it remains stuck forever.
                    running.add(runnable)
                    try {
                        launch(runnable)
                    } catch (e: Exception) {
                        running.removeIf { it.context.imageEntity.id == image.id }
                        throw e
                    }
                    log.debug(
                        "accept: launched image {} (post={}, host={}); running={}",
                        element.imageEntityId, element.postEntityId, element.host, running.size
                    )
                } catch (e: Exception) {
                    log.error("Unable to schedule download for image ${element.imageEntityId}", e)
                }
            }
            reportQueueProgress()
        }
    }

    // ---------------------------------------------------------------------------------
    // Queue snapshots and events
    // ---------------------------------------------------------------------------------

    fun getQueueState(includeRanks: Boolean = true): QueueState {
        return downloadManagerLock.withLock {
            val ranks = if (includeRanks) {
                queue.mapIndexed { index, entry -> Rank(entry.postEntityId, index + 1L) }
            } else {
                emptyList()
            }
            QueueState(running.size, pendingImageCount + deferredImageCount, ranks)
        }
    }

    /**
     * Publishes a queue-state event immediately. Use this for structural changes (start,
     * stop, move, clear) where the user expects instant feedback. Hot-path callers must use
     * [reportQueueProgress] instead.
     */
    internal fun reportQueueState(includeRanks: Boolean = true) {
        // Snapshot and publish under the same lock so concurrent reports cannot be
        // delivered out of order (a stale running/pending state would otherwise
        // become the last one the UI sees).
        downloadManagerLock.withLock {
            val queueState = getQueueState(includeRanks)
            log.debug(
                "[{}] Publishing event: QueueStateEvent(running={}, remaining={})",
                System.currentTimeMillis(),
                queueState.running,
                queueState.remaining
            )
            eventBus.publishEvent(QueueStateEvent(queueState))
        }
        schedulePostStatusReconciliation()
    }

    /**
     * Publishes a rank-less queue-state event at most once per
     * [PROGRESS_REPORT_INTERVAL_MS]. This is the hot path used by the scheduler and the
     * materializer, where one event per image would flood the event bus and the UI.
     */
    fun reportQueueProgress() {
        if (!active) {
            return
        }
        progressReportRequested.set(true)
        if (!progressReportScheduled.compareAndSet(false, true)) {
            return
        }
        val executor = progressExecutor
        if (executor == null) {
            progressReportScheduled.set(false)
            progressReportRequested.set(false)
            return
        }
        try {
            executor.schedule({
                progressReportScheduled.set(false)
                if (progressReportRequested.getAndSet(false)) {
                    reportQueueState(includeRanks = false)
                }
            }, PROGRESS_REPORT_INTERVAL_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            progressReportScheduled.set(false)
            progressReportRequested.set(false)
        }
    }

    // ---------------------------------------------------------------------------------
    // Post status reconciliation
    // ---------------------------------------------------------------------------------

    internal fun awaitPostStatusReconciliation(timeoutMs: Long = 5_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (postStatusUpdateRunning.get() || postStatusUpdateRequested.get()) {
            if (System.currentTimeMillis() >= deadline) {
                log.warn("Timed out waiting for post status reconciliation to complete")
                return
            }
            try {
                Thread.sleep(1)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    /**
     * Coalesces reconciliation requests into at most one database pass per
     * [POST_STATUS_RECONCILE_INTERVAL_MS]. The pass is level-triggered, so delaying it only
     * means it observes newer state, never stale state.
     */
    private fun schedulePostStatusReconciliation() {
        if (!active) {
            return
        }
        postStatusUpdateRequested.set(true)
        if (!postStatusUpdateRunning.compareAndSet(false, true)) {
            return
        }
        val executor = reconciliationExecutor
        if (executor == null) {
            postStatusUpdateRunning.set(false)
            postStatusUpdateRequested.set(false)
            return
        }
        try {
            executor.schedule({
                try {
                    if (postStatusUpdateRequested.getAndSet(false)) {
                        reconcilePostStatuses()
                    }
                } catch (e: Exception) {
                    log.error("Unable to reconcile queued post statuses", e)
                } finally {
                    postStatusUpdateRunning.set(false)
                    if (postStatusUpdateRequested.get()) {
                        schedulePostStatusReconciliation()
                    }
                }
            }, POST_STATUS_RECONCILE_INTERVAL_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            postStatusUpdateRunning.set(false)
            postStatusUpdateRequested.set(false)
        }
    }

    /**
     * Level-triggered reconciliation: derive each active post's status from the scheduler's
     * observed state instead of relying on sticky edge-triggered writes. A post is DOWNLOADING
     * only while at least one of its images is running; queued posts (deferred or
     * materialized) are PENDING. Terminal states are left to finishPost().
     */
    internal fun reconcilePostStatuses() {
        val desiredStatuses = downloadManagerLock.withLock {
            val statuses = LinkedHashMap<Long, Status>()
            // Only materialized posts need reconciliation: they are the ones that can
            // transition between PENDING and DOWNLOADING. Deferred posts were persisted as
            // PENDING when they were queued, so including all 20,000 of them here would add
            // a huge IN-clause query to every reconciliation pass for no benefit.
            queue.forEach { entry ->
                if (entry is MaterializedPost) {
                    statuses.putIfAbsent(entry.postEntityId, Status.PENDING)
                }
            }
            running.forEach { runnable ->
                statuses[runnable.context.imageEntity.postEntityId] = Status.DOWNLOADING
            }
            statuses
        }
        dataAccessService.updatePostQueueStatuses(desiredStatuses)
    }

    // ---------------------------------------------------------------------------------
    // Download lifecycle
    // ---------------------------------------------------------------------------------

    private fun launch(runnable: ImageDownloadRunnable) {
        log.debug("Scheduling a job for ${runnable.context.imageEntity.url}")
        Failsafe.with<Any, RetryPolicy<Any>>(retryPolicyService.buildRetryPolicy("Failed to download ${runnable.context.imageEntity.url}: "))
            .with(downloadRunner).onFailure {
                log.error(
                    "Failed to download ${runnable.context.imageEntity.url} after ${it.attemptCount} tries",
                    it.exception
                )
                val image = runnable.context.imageEntity
                image.status = Status.ERROR
                dataAccessService.updateImage(image)
            }.onComplete {
                afterJobFinish(runnable)
                log.debug(
                    "Finished downloading ${runnable.context.imageEntity.url}"
                )
            }.runAsync(runnable)
    }

    private fun afterJobFinish(imageDownloadRunnable: ImageDownloadRunnable) {
        try {
            val shouldFinishPost = downloadManagerLock.withLock {
                try {
                    val image = imageDownloadRunnable.context.imageEntity
                    clearRunningRunnable(image.id)
                    val finishing = !isPending(image.postEntityId) && !isRunning(image.postEntityId) &&
                        !imageDownloadRunnable.context.stopped
                    log.debug(
                        "afterJobFinish: image {} (post={}, host={}, stopped={}); running={}, finishingPost={}",
                        image.id, image.postEntityId, image.host, imageDownloadRunnable.context.stopped, running.size, finishing
                    )
                    finishing
                } finally {
                    downloadManagerCondition.signal()
                }
            }
            reportQueueProgress()

            if (shouldFinishPost) {
                downloadOperationLock.withLock {
                    val stillFinishing = downloadManagerLock.withLock {
                        !isPending(imageDownloadRunnable.context.imageEntity.postEntityId) &&
                            !isRunning(imageDownloadRunnable.context.imageEntity.postEntityId) &&
                            !imageDownloadRunnable.context.stopped
                    }
                    if (stillFinishing) {
                        dataAccessService.finishPost(imageDownloadRunnable.context.imageEntity.postEntityId, true)
                    }
                }
            }
        } catch (e: Exception) {
            log.error("Error while finalizing download for ${imageDownloadRunnable.context.imageEntity.url}", e)
        } finally {
            scheduleErrorCountUpdate()
        }
    }

    private fun scheduleErrorCountUpdate() {
        errorCountUpdateRequested.set(true)
        if (!errorCountUpdateRunning.compareAndSet(false, true)) {
            return
        }
        Thread.ofVirtual().name("Error count refresh").start {
            try {
                while (errorCountUpdateRequested.getAndSet(false)) {
                    Thread.sleep(ERROR_COUNT_REFRESH_DELAY_MS)
                    try {
                        eventBus.publishEvent(ErrorCountEvent(ErrorCount(dataAccessService.countImagesInError())))
                    } catch (e: Exception) {
                        log.error("Unable to refresh the global error count", e)
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                errorCountUpdateRunning.set(false)
                if (errorCountUpdateRequested.get()) {
                    scheduleErrorCountUpdate()
                }
            }
        }
    }
}
