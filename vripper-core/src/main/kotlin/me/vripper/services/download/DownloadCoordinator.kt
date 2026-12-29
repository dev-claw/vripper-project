package me.vripper.services.download

import dev.failsafe.Failsafe
import dev.failsafe.RetryPolicy
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.ErrorCountEvent
import me.vripper.event.EventBus
import me.vripper.event.QueueProgressEvent
import me.vripper.event.QueueRanksEvent
import me.vripper.event.StoppedAllEvent
import me.vripper.event.StoppedEvent
import me.vripper.model.ErrorCount
import me.vripper.model.QueueProgress
import me.vripper.model.QueueRanks
import me.vripper.model.QueueState
import me.vripper.model.Settings
import me.vripper.services.DownloadPersistence
import me.vripper.host.HostRegistry
import me.vripper.services.RetryPolicyService
import me.vripper.services.VGAuthService
import me.vripper.services.SettingsService
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.PathUtils
import me.vripper.utilities.downloadRunner
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Explicit lifecycle of one post in the download queue.
 *
 * The coordinator's ordered post collection is the single source of truth for queue
 * membership, pending counters, ranks and post status. Keeping compact [QUEUED] entries in
 * the same ordered collection as loaded [READY]/[RUNNING] entries is what lets [move]
 * work for posts whose images have not been loaded yet.
 */
internal enum class PostPhase {
    QUEUED,
    LOADING,
    READY,
    RUNNING,
    DONE,
    STOPPED,
}

private enum class ImagePhase { PENDING, RUNNING, DONE }

private enum class TaskState { RUNNING, STOPPING }

private class ImageState(var image: ImageEntity) {
    var phase: ImagePhase = ImagePhase.PENDING
}

private class PostEntry(
    val postEntityId: Long,
    /** Monotonic token that invalidates late materialization/finish facts for this entry. */
    var generation: Long,
    var phase: PostPhase,
    var deferredImageCount: Int,
) {
    var post: PostEntity? = null

    /** Folder chosen by a rename that ran while the post was still being loaded. */
    var renamedFolder: String? = null
    val images: LinkedHashMap<Long, ImageState> = LinkedHashMap()
    var pendingImageCount: Int = 0
    var runningImageCount: Int = 0

    fun isVisibleInQueue(): Boolean =
        phase == PostPhase.QUEUED ||
            phase == PostPhase.LOADING ||
            phase == PostPhase.RUNNING ||
            pendingImageCount > 0
}

/**
 * Coordinator-owned record for one image download.
 *
 * [image], [post], [settings] and [generation] form the frozen snapshot handed to the
 * worker. The mutable lifecycle state and attached worker are coordinator-only and are
 * never read by the worker thread; keeping them on the task avoids a second wrapper
 * object while still making the worker boundary explicit.
 */
internal class DownloadTask(
    val image: ImageEntity,
    val post: PostEntity,
    val settings: Settings,
    val generation: Long,
) {
    private var state: TaskState = TaskState.RUNNING
    private var runnable: ImageDownloadRunnable? = null

    /** Folder the post was renamed to after this task took its snapshot, if any. */
    internal var renamedFolder: String? = null

    internal val isRunning: Boolean get() = state == TaskState.RUNNING
    internal val isStopping: Boolean get() = state == TaskState.STOPPING

    internal fun markStopping() {
        state = TaskState.STOPPING
    }

    internal fun attach(runnable: ImageDownloadRunnable) {
        check(this.runnable == null) { "Download task already has a worker" }
        this.runnable = runnable
    }

    internal fun worker(): ImageDownloadRunnable =
        checkNotNull(runnable) { "Download task has no worker attached" }
}

private sealed interface CoordinatorCommand

private sealed interface CoordinatorControl : CoordinatorCommand

private class RunCommand(val action: () -> Unit) : CoordinatorCommand

private class CallCommand<T>(val action: () -> T, val future: CompletableFuture<T>) : CoordinatorCommand

private class RestartCommand(val posts: List<PostEntity>, val future: CompletableFuture<Unit>) : CoordinatorControl

private class StopCommand(val postEntityIds: List<Long>?, val future: CompletableFuture<Unit>) : CoordinatorControl

private class ShutdownCommand(val future: CompletableFuture<Unit>) : CoordinatorControl

private class PendingStop(
    val postEntityIds: Set<Long>?,
    val future: CompletableFuture<Unit>,
    val stoppingTaskIds: MutableSet<Long>,
    val stoppedEntries: MutableMap<Long, PostEntry>,
)

private data class MaterializationInFlight(val postEntityId: Long, val generation: Long)

private data class LoadedPostResult(
    val postEntityId: Long,
    val generation: Long,
    val post: PostEntity?,
    val images: List<ImageEntity>,
    val error: Throwable?,
)

/**
 * Coalescing timer owned by the coordinator thread. A request marks [requested] and arms a
 * single deadline; later requests before the deadline are folded into the same run.
 * [requested] and [scheduled] are volatile only for the external reconciliation waiter.
 */
private class DeferredTrigger(private val delayNanos: Long) {
    @Volatile
    var requested: Boolean = false
        private set

    @Volatile
    var scheduled: Boolean = false
        private set

    private var dueAtNanos: Long = 0L

    fun request(now: Long = System.nanoTime()) {
        requested = true
        if (scheduled) return
        scheduled = true
        dueAtNanos = now + delayNanos
    }

    fun isDue(now: Long): Boolean = scheduled && now >= dueAtNanos

    /** Clears the deadline and returns whether a request was pending. */
    fun takeIfDue(now: Long): Boolean {
        if (!isDue(now)) return false
        val run = requested
        cancel()
        return run
    }

    fun cancel() {
        requested = false
        scheduled = false
        dueAtNanos = 0L
    }

    fun deadline(): Long = if (scheduled) dueAtNanos else Long.MAX_VALUE
}

/**
 * Single-owner coordinator for the whole download pipeline.
 *
 * All mutations of queue entries, post phases, running-task state and scheduling decisions
 * happen on this coordinator's virtual thread. Database reads (materialization) and HTTP
 * downloads run in workers, but workers only use private snapshots and post facts back to
 * the mailbox. Ordering is therefore provided by the FIFO mailbox instead of the old
 * `downloadManagerLock` / `downloadOperationLock` / per-post intern locks.
 *
 * Generation tokens reject late facts from cancelled work (a materializer load, a stopped
 * download, or an earlier restart of the same post). Progress writes are forwarded to the
 * persistence writer, whose own FIFO mailbox keeps them ordered with terminal updates and
 * `finishPost` barriers.
 */
internal class DownloadCoordinator(
    private val downloadPersistence: DownloadPersistence,
    private val settingsService: SettingsService,
    private val retryPolicyService: RetryPolicyService,
    private val eventBus: EventBus,
    private val hostRegistry: HostRegistry? = null,
    private val vgAuthService: VGAuthService? = null,
) {
    private val log by LoggerDelegate()

    private companion object {
        const val PENDING_LOW_WATERMARK_IMAGES = 500
        const val PENDING_HIGH_WATERMARK_IMAGES = 1_000
        const val PENDING_HIGH_WATERMARK_POSTS = 1_000
        const val POST_UPDATE_CHUNK_SIZE = 500
        const val PROGRESS_REPORT_INTERVAL_NANOS = 100_000_000L
        const val RECONCILE_INTERVAL_NANOS = 250_000_000L
        const val ERROR_COUNT_REFRESH_NANOS = 250_000_000L
        const val MATERIALIZATION_RETRY_NANOS = 1_000_000_000L
        const val STOP_TIMEOUT_NANOS = 30_000_000_000L
    }

    private val mailbox = LinkedBlockingQueue<CoordinatorCommand>()
    @Volatile
    private var actorThread: Thread? = null

    // Ordered post collection + lookup map. Owned exclusively by the coordinator thread.
    private val entries: ArrayList<PostEntry> = ArrayList()
    private val entryByPostId: HashMap<Long, PostEntry> = HashMap()
    private var nextGeneration: Long = 1L

    // Incremental counters so queue snapshots and watermarks never flatten the backlog.
    private var pendingImages: Int = 0
    private var deferredImages: Int = 0
    private var pendingPostCount: Int = 0
    private var runningTaskCount: Int = 0
    private val runningByHost: HashMap<Byte, Int> = HashMap()

    private val activeTasks: HashMap<Long, DownloadTask> = HashMap()

    private var pendingStop: PendingStop? = null
    private var pendingStopDeadlineNanos: Long = 0L
    private val pendingControls: ArrayDeque<CoordinatorControl> = ArrayDeque()
    private var drainingControls: Boolean = false

    private var schedulingEnabled: Boolean = false
    private var materializationInFlight: MaterializationInFlight? = null
    private var materializationPassActive: Boolean = false
    private var materializationRetryAtNanos: Long = 0L
    private var materializerExecutor: ExecutorService? = null

    @Volatile
    private var reconciliationRunning: Boolean = false
    private val reconciliation = DeferredTrigger(RECONCILE_INTERVAL_NANOS)
    private val progressReport = DeferredTrigger(PROGRESS_REPORT_INTERVAL_NANOS)
    private val errorRefresh = DeferredTrigger(ERROR_COUNT_REFRESH_NANOS)

    private var stoppingActor: Boolean = false

    init {
        startActor()
    }

    @Synchronized
    private fun startActor() {
        if (actorThread?.isAlive == true) {
            return
        }
        stoppingActor = false
        val thread = Thread.ofVirtual().name("download-coordinator").unstarted(::runLoop)
        actorThread = thread
        thread.start()
    }

    // ---------------------------------------------------------------------------------
    // Public command surface (called from arbitrary threads)
    // ---------------------------------------------------------------------------------

    fun init() {
        ensureActorStarted()
        call {
            if (schedulingEnabled) {
                return@call
            }
            schedulingEnabled = true
            if (materializerExecutor == null) {
                materializerExecutor = Executors.newSingleThreadExecutor { runnable ->
                    Thread.ofVirtual().name("Queue Materializer").unstarted(runnable)
                }
            }
            materializationRetryAtNanos = 0L
            scheduleDownloadsInternal()
            requestMaterializationInternal()
        }
        log.info("DownloadManager have been initialized")
    }

    /** Stops scheduling and materialization without touching already running downloads. */
    fun halt() {
        if (actorThread?.isAlive != true) {
            return
        }
        call {
            schedulingEnabled = false
            stopMaterializationInternal()
        }
    }

    /**
     * Stops the coordinator thread. All previously queued synchronous commands have already
     * completed because they complete before returning to their callers. Callers that need
     * running downloads stopped should call [stopAll] first (as `AppManager.stop()` does).
     */
    fun shutdown() {
        ensureActorStarted()
        val thread = synchronized(this) { actorThread }
        if (thread == null || !thread.isAlive) {
            return
        }
        val done = CompletableFuture<Unit>()
        mailbox.put(ShutdownCommand(done))
        if (Thread.currentThread() !== thread) {
            try {
                // A pending stop can wait up to STOP_TIMEOUT_NANOS for a wedged worker
                // before the queued Shutdown command is drained; allow that full window
                // (plus a small margin) so shutdown does not return while cleanup is
                // still running on the coordinator thread.
                done.get(STOP_TIMEOUT_NANOS + TimeUnit.SECONDS.toNanos(5L), TimeUnit.NANOSECONDS)
            } catch (_: Exception) {
                // Best-effort shutdown.
            }
            try {
                thread.join(5_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    /**
     * Shuts the actor down after any asynchronous stop/restart control commands that were
     * accepted before this command. Runs on the coordinator thread through the same FIFO
     * mailbox, so cleanup passes never race the actor loop.
     */
    private fun initiateShutdown(future: CompletableFuture<Unit>) {
        stoppingActor = true
        schedulingEnabled = false
        stopMaterializationInternal()
        reconciliation.cancel()
        progressReport.cancel()
        errorRefresh.cancel()
        pendingStopDeadlineNanos = 0L
        future.complete(Unit)
    }

    /**
     * Cancels background materialization and turns any in-flight LOADING entry back into
     * QUEUED. Bumping the generation invalidates a worker that is still finishing its read,
     * so its late result cannot be mistaken for a fresh request started after init().
     */
    private fun stopMaterializationInternal() {
        materializationInFlight = null
        materializationPassActive = false
        materializationRetryAtNanos = 0L
        entries.forEach { entry ->
            if (entry.phase == PostPhase.LOADING) {
                entry.phase = PostPhase.QUEUED
                entry.generation = nextGeneration++
            }
        }
        materializerExecutor?.shutdownNow()
        materializerExecutor = null
    }

    fun stop(postEntityIds: List<Long>) {
        require(postEntityIds.isNotEmpty()) { "postEntityIds must not be empty; use stopAll() instead" }
        submitControl { StopCommand(postEntityIds, it) }
    }

    fun stopAll() {
        submitControl { StopCommand(null, it) }
    }

    fun restartAll(posts: List<PostEntity>) {
        if (posts.isEmpty()) {
            return
        }
        submitControl { RestartCommand(posts, it) }
    }

    private fun submitControl(command: (CompletableFuture<Unit>) -> CoordinatorControl) {
        ensureActorStarted()
        val future = CompletableFuture<Unit>()
        mailbox.put(command(future))
        awaitFuture(future)
    }

    fun move(postEntityId: Long, position: MovePosition) {
        call { moveInternal(postEntityId, position) }
    }

    /**
     * Runs [applyRename] (files and database) on the coordinator thread, then switches the
     * post's in-memory copy to [folderName]. No image can complete in between, so every
     * finished image is moved either by [applyRename] or by [moveToRenamedFolder].
     */
    fun rename(postEntityId: Long, folderName: String, applyRename: () -> Unit) {
        call {
            applyRename()
            listOfNotNull(entryByPostId[postEntityId], pendingStop?.stoppedEntries?.get(postEntityId))
                .forEach { entry ->
                    entry.post = entry.post?.copy(folderName = folderName)
                    if (entry.phase == PostPhase.LOADING) entry.renamedFolder = folderName
                }
            activeTasks.values.filter { it.post.id == postEntityId }.forEach { it.renamedFolder = folderName }
        }
    }

    fun getQueueState(): QueueState {
        return call { QueueState(queueProgressInternal(), queueRanksInternal()) }
    }

    internal fun awaitPostStatusReconciliation(timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (reconciliation.requested || reconciliation.scheduled || reconciliationRunning) {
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

    internal fun reconcilePostStatusesNow() {
        call { runReconciliationNow() }
    }

    // ---------------------------------------------------------------------------------
    // Mailbox plumbing
    // ---------------------------------------------------------------------------------

    @Synchronized
    private fun ensureActorStarted() {
        if (actorThread?.isAlive != true) {
            startActor()
        }
    }

    private fun <T> call(action: () -> T): T {
        ensureActorStarted()
        val future = CompletableFuture<T>()
        try {
            mailbox.put(CallCommand(action, future))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while sending coordinator command")
        }
        return awaitFuture(future)
    }

    private fun <T> awaitFuture(future: CompletableFuture<T>): T {
        try {
            return future.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        }
    }

    private fun postInternal(action: () -> Unit) {
        val thread = actorThread
        if (thread == null || !thread.isAlive) {
            return
        }
        mailbox.offer(RunCommand(action))
    }

    private fun runLoop() {
        try {
            while (true) {
                val timeout = nextTimerDelayNanos()
                val command = if (timeout == Long.MAX_VALUE) {
                    try {
                        mailbox.take()
                    } catch (_: InterruptedException) {
                        break
                    }
                } else if (timeout <= 0L) {
                    mailbox.poll()
                } else {
                    try {
                        mailbox.poll(timeout, TimeUnit.NANOSECONDS)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
                if (command != null) {
                    handleCommand(command)
                    if (stoppingActor) {
                        break
                    }
                } else {
                    runDueTimers(System.nanoTime())
                }
            }
        } finally {
            synchronized(this) {
                if (actorThread === Thread.currentThread()) {
                    actorThread = null
                    stoppingActor = false
                }
            }
        }
    }

    private fun handleCommand(command: CoordinatorCommand) {
        try {
            when (command) {
                is RunCommand -> command.action()
                is CallCommand<*> -> executeCall(command)
                is CoordinatorControl -> {
                    if (hasPendingControls()) {
                        pendingControls.addLast(command)
                    } else {
                        executeControl(command)
                    }
                }
            }
        } catch (e: Exception) {
            log.error("Unexpected error in download coordinator", e)
        }
    }

    private fun executeControl(control: CoordinatorControl) {
        when (control) {
            is RestartCommand -> executeRestart(control)
            is StopCommand -> executeStop(control)
            is ShutdownCommand -> initiateShutdown(control.future)
        }
    }

    private fun <T> executeCall(command: CallCommand<T>) {
        try {
            command.future.complete(command.action())
        } catch (t: Throwable) {
            command.future.completeExceptionally(t)
        }
    }

    private fun hasPendingControls(): Boolean = pendingStop != null || pendingControls.isNotEmpty()

    private fun runPendingControls() {
        if (drainingControls) {
            return
        }
        drainingControls = true
        try {
            while (!stoppingActor && pendingStop == null && pendingControls.isNotEmpty()) {
                executeControl(pendingControls.removeFirst())
                if (stoppingActor) {
                    break
                }
            }
        } finally {
            drainingControls = false
        }
    }

    // ---------------------------------------------------------------------------------
    // Queue operations
    // ---------------------------------------------------------------------------------

    private fun executeRestart(command: RestartCommand) {
        try {
            val selected = command.posts.asSequence()
                .filter { it.done < it.total }
                .filterNot { entryByPostId.containsKey(it.id) }
                .distinctBy { it.id }
                .sortedBy { it.addedOn }
                .toList()
            if (selected.isEmpty()) {
                log.debug("Restart: nothing to enqueue (posts={})", command.posts.size)
                command.future.complete(Unit)
                return
            }
            selected.chunked(POST_UPDATE_CHUNK_SIZE).forEach { chunk ->
                downloadPersistence.updatePosts(chunk.map { it.copy(status = Status.PENDING) })
            }
            selected.forEach { post ->
                val imageCount = (post.total - post.done).coerceAtLeast(0)
                val entry = PostEntry(
                    postEntityId = post.id,
                    generation = nextGeneration++,
                    phase = PostPhase.QUEUED,
                    deferredImageCount = imageCount,
                )
                entries.add(entry)
                entryByPostId[post.id] = entry
                deferredImages += imageCount
            }
            // Without init()/an active background materializer, tests and direct callers
            // expect a ready-to-run queue when restartAll() returns. Materialize the initial
            // backlog in place, exactly like the old synchronous fallback.
            if (!schedulingEnabled) {
                materializeInitialBacklogInternal()
            }
            publishQueueStateInternal()
            if (schedulingEnabled) {
                materializationRetryAtNanos = 0L
                scheduleDownloadsInternal()
                requestMaterializationInternal()
            }
            log.debug(
                "Restart: queued {} post(s); pending={}, running={}, deferred={}",
                selected.size,
                pendingImages,
                runningTaskCount,
                deferredImages,
            )
            command.future.complete(Unit)
        } catch (t: Throwable) {
            command.future.completeExceptionally(t)
        }
    }

    private fun executeStop(command: StopCommand) {
        try {
            // Serialized by the mailbox: remove matching queue entries first (including a
            // compact queued entry that has not been materialized yet), capture loaded
            // snapshots for workers that may still finish, then detach running tasks. The
            // stop future completes asynchronously from finalizeStop() when those tasks
            // post their final facts, so the actor keeps processing its mailbox in between.

            val targetIds = command.postEntityIds?.toSet()
            val stoppingIds = LinkedHashSet<Long>()
            val stoppedEntries = LinkedHashMap<Long, PostEntry>()

            // One compaction pass: detach counters and preserve loaded snapshots so workers
            // that finish while stopping can still be accounted for.
            entries.removeAll { entry ->
                if (targetIds == null || entry.postEntityId in targetIds) {
                    detachEntry(entry, PostPhase.STOPPED)
                    entry.post?.let { stoppedEntries[entry.postEntityId] = entry }
                    true
                } else {
                    false
                }
            }

            activeTasks.forEach { (imageId, active) ->
                val taskPostId = active.image.postEntityId
                if (active.isRunning &&
                    (targetIds == null || taskPostId in targetIds)
                ) {
                    active.markStopping()
                    stoppingIds.add(imageId)
                    runningTaskCount--
                    val host = active.image.host
                    val count = (runningByHost[host] ?: 1) - 1
                    if (count <= 0) runningByHost.remove(host) else runningByHost[host] = count
                    val runnable = active.worker()
                    runnable.markStopped()
                    CompletableFuture.runAsync({ runnable.stop() }, downloadRunner)
                }
            }

            val pending = PendingStop(targetIds, command.future, stoppingIds, stoppedEntries)
            pendingStop = pending
            publishQueueStateInternal()
            if (stoppingIds.isEmpty()) {
                finalizeStop(pending)
            } else {
                // Bound the wait in the same spirit as the old stopAndAwait timeout so a
                // wedged HTTP call cannot hold the coordinator's stop state forever.
                pendingStopDeadlineNanos = System.nanoTime() + STOP_TIMEOUT_NANOS
                scheduleDownloadsInternal()
            }
        } catch (t: Throwable) {
            pendingStop = null
            pendingStopDeadlineNanos = 0L
            command.future.completeExceptionally(t)
            runPendingControls()
        }
    }

    /**
     * Runs on the coordinator thread once every worker detached by the stop has reported.
     * Worker facts (including a FINISHED snapshot that raced the stop) were already queued
     * on the persistence writer from this thread, so the bulk STOPPED update and finishPosts
     * barrier observe them in FIFO order.
     */
    private fun finalizeStop(pending: PendingStop) {
        if (pendingStop !== pending) {
            return
        }
        pendingStop = null
        pendingStopDeadlineNanos = 0L
        try {
            val postEntityIds = pending.postEntityIds?.toList()
                ?: downloadPersistence.findAllNonCompletedPostEntityIds()
            if (pending.postEntityIds == null) {
                downloadPersistence.stopImagesByPostEntityIdAndIsNotCompleted()
            } else {
                downloadPersistence.stopImagesByPostEntityIdsAndIsNotCompleted(postEntityIds)
            }
            downloadPersistence.finishPosts(postEntityIds)
            if (pending.postEntityIds == null) {
                log.debug("[{}] Publishing event: StoppedAllEvent", System.currentTimeMillis())
                eventBus.publishEvent(StoppedAllEvent())
            } else {
                log.debug(
                    "[{}] Publishing event: StoppedEvent for {} posts",
                    System.currentTimeMillis(),
                    postEntityIds.size,
                )
                eventBus.publishEvent(StoppedEvent(postEntityIds))
            }
            pending.stoppedEntries.clear()
            pending.future.complete(Unit)
        } catch (t: Throwable) {
            pending.future.completeExceptionally(t)
        }
        runPendingControls()
        if (schedulingEnabled) {
            scheduleDownloadsInternal()
            requestMaterializationInternal()
        }
    }

    /**
     * Removes [entry] from the ordered backlog and updates the incremental counters. Every
     * entry-removal path (stop, empty materialization, post completion) goes through here so
     * the pending/deferred/deferred-post counters cannot drift.
     */
    private fun removeEntry(entry: PostEntry, phase: PostPhase) {
        entries.remove(entry)
        detachEntry(entry, phase)
    }

    private fun detachEntry(entry: PostEntry, phase: PostPhase) {
        entryByPostId.remove(entry.postEntityId)
        pendingImages -= entry.pendingImageCount
        deferredImages -= entry.deferredImageCount
        if (entry.pendingImageCount > 0) {
            pendingPostCount--
        }
        entry.pendingImageCount = 0
        entry.deferredImageCount = 0
        entry.phase = phase
    }

    private fun moveInternal(postEntityId: Long, position: MovePosition) {
        val visible = entries.withIndex().filter { it.value.isVisibleInQueue() }
        val visiblePos = visible.indexOfFirst { it.value.postEntityId == postEntityId }
        if (visiblePos < 0) {
            return
        }
        val entry = visible[visiblePos].value
        val actualIndex = entries.indexOf(entry)
        when (position) {
            MovePosition.UP -> {
                if (visiblePos > 0) {
                    val previous = visible[visiblePos - 1].value
                    val previousIndex = entries.indexOf(previous)
                    entries[previousIndex] = entry
                    entries[actualIndex] = previous
                }
            }

            MovePosition.DOWN -> {
                if (visiblePos < visible.size - 1) {
                    val next = visible[visiblePos + 1].value
                    val nextIndex = entries.indexOf(next)
                    entries[nextIndex] = entry
                    entries[actualIndex] = next
                }
            }

            MovePosition.TOP -> {
                entries.removeAt(actualIndex)
                val firstVisibleIndex = entries.indexOfFirst { it.isVisibleInQueue() }
                if (firstVisibleIndex < 0) entries.add(entry) else entries.add(firstVisibleIndex, entry)
            }

            MovePosition.BOTTOM -> {
                entries.removeAt(actualIndex)
                val lastVisibleIndex = entries.indexOfLast { it.isVisibleInQueue() }
                if (lastVisibleIndex < 0) entries.add(entry) else entries.add(lastVisibleIndex + 1, entry)
            }
        }
        publishQueueStateInternal()
    }

    private fun queueProgressInternal(): QueueProgress =
        QueueProgress(runningTaskCount, pendingImages + deferredImages)

    private fun queueRanksInternal(): QueueRanks =
        QueueRanks(entries.filter { it.isVisibleInQueue() }.map { it.postEntityId })

    // ---------------------------------------------------------------------------------
    // Materialization
    // ---------------------------------------------------------------------------------

    private fun requestMaterializationInternal() {
        if (!schedulingEnabled) {
            return
        }
        if (materializationInFlight != null) {
            return
        }
        if (materializationRetryAtNanos != 0L) {
            if (System.nanoTime() < materializationRetryAtNanos) {
                return
            }
            materializationRetryAtNanos = 0L
        }
        // The high watermark is enforced even while a materialization pass is active:
        // scheduling/materialization callbacks can request the next post before
        // continueMaterializationInternal() has had a chance to stop the pass.
        if (pendingImages >= PENDING_HIGH_WATERMARK_IMAGES ||
            pendingPostCount >= PENDING_HIGH_WATERMARK_POSTS
        ) {
            materializationPassActive = false
            return
        }
        if (!materializationPassActive) {
            // A pass starts only when we are below the low watermark and there is a
            // compact backlog entry to load.
            if (pendingImages < PENDING_LOW_WATERMARK_IMAGES &&
                entries.any { it.phase == PostPhase.QUEUED }
            ) {
                materializationPassActive = true
            } else {
                return
            }
        }
        val next = entries.firstOrNull { it.phase == PostPhase.QUEUED } ?: run {
            materializationPassActive = false
            return
        }
        val executor = materializerExecutor ?: run {
            materializationPassActive = false
            return
        }
        next.phase = PostPhase.LOADING
        val inFlight = MaterializationInFlight(next.postEntityId, next.generation)
        materializationInFlight = inFlight
        try {
            executor.execute {
                val result = try {
                    val loaded = downloadPersistence.findPostAndImagesNotCompleted(inFlight.postEntityId)
                    if (loaded == null) {
                        LoadedPostResult(inFlight.postEntityId, inFlight.generation, null, emptyList(), null)
                    } else {
                        LoadedPostResult(
                            inFlight.postEntityId,
                            inFlight.generation,
                            loaded.first,
                            loaded.second,
                            null,
                        )
                    }
                } catch (t: Throwable) {
                    LoadedPostResult(inFlight.postEntityId, inFlight.generation, null, emptyList(), t)
                }
                postInternal { handleLoadedPost(result) }
            }
        } catch (_: Exception) {
            materializationInFlight = null
            if (entryByPostId[next.postEntityId] === next && next.phase == PostPhase.LOADING) {
                next.phase = PostPhase.QUEUED
            }
            materializationPassActive = false
            scheduleMaterializationRetryInternal()
        }
    }

    private fun handleLoadedPost(result: LoadedPostResult) {
        val inFlight = materializationInFlight
        if (inFlight == null ||
            inFlight.postEntityId != result.postEntityId ||
            inFlight.generation != result.generation
        ) {
            return
        }
        materializationInFlight = null
        val entry = entryByPostId[result.postEntityId]
        if (entry == null || entry.generation != result.generation || entry.phase != PostPhase.LOADING) {
            materializationPassActive = false
            requestMaterializationInternal()
            return
        }
        if (result.error != null) {
            log.error(
                "Unable to materialize post {}; moving it to the back of the backlog",
                result.postEntityId,
                result.error,
            )
            entry.phase = PostPhase.QUEUED
            entries.remove(entry)
            entries.add(entry)
            publishQueueStateInternal()
            materializationPassActive = false
            scheduleMaterializationRetryInternal()
            return
        }
        val post = result.post
        if (post == null || result.images.isEmpty()) {
            if (post == null) {
                log.warn("Materialization of post {} found no post row", result.postEntityId)
            }
            finishEmptyMaterialization(entry)
            publishQueueStateInternal()
            continueMaterializationInternal()
            return
        }
        if (!schedulingEnabled) {
            entry.phase = PostPhase.QUEUED
            materializationPassActive = false
            return
        }
        val readyImages = prepareReadyImages(result.images)
        // Queue reset before any download result for this post can reach the writer. Both the
        // reset and worker results are enqueued from the coordinator thread in mailbox order.
        downloadPersistence.queueImages(readyImages)
        installLoadedPost(entry, post, readyImages)
        log.debug(
            "Materialized post {} / {} image(s); pending={}, deferred={}",
            result.postEntityId,
            readyImages.size,
            pendingImages,
            deferredImages,
        )
        reportQueueProgressInternal()
        scheduleDownloadsInternal()
        continueMaterializationInternal()
    }

    private fun prepareReadyImages(images: List<ImageEntity>): List<ImageEntity> =
        images.map { it.copy(status = Status.PENDING, downloaded = 0) }

    /**
     * Installs a freshly materialized post into its backlog entry and updates the pending
     * watermarks. Shared by background and synchronous (restartAll fallback) materialization;
     * callers choose whether the reset images are queued or written synchronously.
     */
    private fun installLoadedPost(entry: PostEntry, post: PostEntity, readyImages: List<ImageEntity>) {
        deferredImages -= entry.deferredImageCount
        entry.deferredImageCount = 0
        entry.phase = PostPhase.READY
        entry.post = entry.renamedFolder?.let { post.copy(folderName = it) } ?: post
        entry.renamedFolder = null
        entry.images.clear()
        readyImages.forEach { image -> entry.images[image.id] = ImageState(image) }
        entry.pendingImageCount = readyImages.size
        entry.runningImageCount = 0
        pendingImages += readyImages.size
        pendingPostCount++
    }

    private fun finishEmptyMaterialization(entry: PostEntry) {
        removeEntry(entry, PostPhase.DONE)
        runCatching { downloadPersistence.finishPost(entry.postEntityId) }
            .onFailure { log.error("Unable to finish materialized post {}", entry.postEntityId, it) }
    }

    private fun continueMaterializationInternal() {
        if (!schedulingEnabled) {
            materializationPassActive = false
            return
        }
        if (pendingImages >= PENDING_HIGH_WATERMARK_IMAGES ||
            pendingPostCount >= PENDING_HIGH_WATERMARK_POSTS ||
            entries.none { it.phase == PostPhase.QUEUED }
        ) {
            materializationPassActive = false
            return
        }
        if (materializationPassActive) {
            requestMaterializationInternal()
        }
    }

    private fun scheduleMaterializationRetryInternal() {
        if (!schedulingEnabled) {
            return
        }
        materializationRetryAtNanos = System.nanoTime() + MATERIALIZATION_RETRY_NANOS
    }

    /**
     * Synchronous initial backlog materialization used when `restartAll()` runs without an
     * active scheduler/materializer (tests or direct callers). It preserves backlog order and
     * the same watermarks; loaded entries are replaced in place.
     */
    private fun materializeInitialBacklogInternal() {
        while (pendingImages < PENDING_HIGH_WATERMARK_IMAGES &&
            pendingPostCount < PENDING_HIGH_WATERMARK_POSTS
        ) {
            val entry = entries.firstOrNull { it.phase == PostPhase.QUEUED } ?: break
            entry.phase = PostPhase.LOADING
            val loaded = try {
                downloadPersistence.findPostAndImagesNotCompleted(entry.postEntityId)
            } catch (e: Exception) {
                log.error("Unable to materialize post {}", entry.postEntityId, e)
                entry.phase = PostPhase.QUEUED
                break
            }
            if (loaded == null || loaded.second.isEmpty()) {
                finishEmptyMaterialization(entry)
                continue
            }
            val post = loaded.first
            val readyImages = prepareReadyImages(loaded.second)
            downloadPersistence.updateImages(readyImages)
            installLoadedPost(entry, post, readyImages)
            log.debug(
                "Materialized post {} / {} image(s) from backlog; pending={}, deferred={}",
                entry.postEntityId,
                readyImages.size,
                pendingImages,
                deferredImages,
            )
        }
    }

    // ---------------------------------------------------------------------------------
    // Scheduling and worker lifecycle
    // ---------------------------------------------------------------------------------

    private fun scheduleDownloadsInternal() {
        if (!schedulingEnabled || pendingImages <= 0) {
            return
        }
        // Scheduling preserves queue order: walk entries in rank order and pick pending
        // images while honoring both the global and per-host concurrency caps. This mirrors
        // DownloadService.selectCandidates() (unit-tested as a pure helper) without building
        // an intermediate pending list.
        val connectionSettings = settingsService.settings.connectionSettings
        val globalLimit = if (connectionSettings.maxGlobalConcurrent == 0) {
            DownloadService.MAX_POOL_SIZE
        } else {
            connectionSettings.maxGlobalConcurrent
        }
        if (runningTaskCount >= globalLimit) {
            return
        }
        val runningPerHost = runningByHost.toMutableMap()
        var totalRunning = runningTaskCount
        val accepted = ArrayList<Pair<PostEntry, ImageState>>()
        loop@ for (entry in entries) {
            if (totalRunning >= globalLimit) break
            if (entry.pendingImageCount == 0) continue
            for (imageState in entry.images.values) {
                if (imageState.phase != ImagePhase.PENDING) continue
                if (totalRunning >= globalLimit) break@loop
                val host = imageState.image.host
                val hostRunning = runningPerHost[host] ?: 0
                if (hostRunning >= connectionSettings.maxConcurrentPerHost) continue
                accepted.add(entry to imageState)
                runningPerHost[host] = hostRunning + 1
                totalRunning++
            }
        }
        if (accepted.isEmpty()) {
            return
        }
        val settingsSnapshot = settingsService.settings.copy()
        val launched = ArrayList<DownloadTask>()
        for ((entry, imageState) in accepted) {
            val post = entry.post ?: continue
            val taskImage = imageState.image.copy(status = Status.DOWNLOADING, downloaded = 0)
            imageState.image = taskImage
            imageState.phase = ImagePhase.RUNNING
            entry.pendingImageCount--
            pendingImages--
            if (entry.pendingImageCount == 0) {
                pendingPostCount--
            }
            entry.runningImageCount++
            entry.phase = PostPhase.RUNNING
            val downloadingPost = post.copy(status = Status.DOWNLOADING)
            entry.post = downloadingPost
            // Queue the DOWNLOADING state before launching the worker. The persistence
            // writer's FIFO mailbox keeps this ahead of the worker's size/progress/final
            // facts, which are also forwarded by the coordinator thread.
            downloadPersistence.queuePostAndImage(
                downloadingPost,
                taskImage.copy(status = Status.DOWNLOADING, downloaded = 0),
            )
            val task = DownloadTask(taskImage.copy(), downloadingPost.copy(), settingsSnapshot, entry.generation)
            val runnable = ImageDownloadRunnable(task, reporterFor(task), hostRegistry, vgAuthService)
            task.attach(runnable)
            activeTasks[taskImage.id] = task
            runningTaskCount++
            runningByHost[taskImage.host] = (runningByHost[taskImage.host] ?: 0) + 1
            launched.add(task)
            log.debug(
                "accept: launched image {} (post={}, host={}); running={}",
                taskImage.id,
                entry.postEntityId,
                taskImage.host,
                runningTaskCount,
            )
        }
        launched.forEach(::launchWorker)
        if (launched.isNotEmpty()) {
            reportQueueProgressInternal()
        }
        requestMaterializationInternal()
    }

    /**
     * Builds the single worker-to-coordinator reporting bridge for [task]. Each callback
     * copies the worker-private snapshot and posts it as a mailbox fact.
     */
    private fun reporterFor(task: DownloadTask): ImageDownloadReporter =
        object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) =
                postWorkerFact(task, image, ::handleWorkerSize)

            override fun onProgress(image: ImageEntity) =
                postWorkerFact(task, image, ::handleWorkerProgress)

            override fun onFinished(image: ImageEntity) =
                postWorkerFact(task, image, ::handleWorkerFinished)
        }

    private fun postWorkerFact(
        task: DownloadTask,
        image: ImageEntity,
        handler: (DownloadTask, ImageEntity) -> Unit,
    ) {
        val snapshot = image.copy()
        postInternal { handler(task, snapshot) }
    }

    private fun launchWorker(task: DownloadTask) {
        val runnable = task.worker()
        log.debug("Scheduling a job for ${task.image.url}")
        try {
            Failsafe.with<Any, RetryPolicy<Any>>(
                retryPolicyService.buildRetryPolicy("Failed to download ${task.image.url}: ")
            )
                .with(downloadRunner)
                .onFailure {
                    log.error(
                        "Failed to download ${task.image.url} after ${it.attemptCount} tries",
                        it.exception,
                    )
                    runnable.markFailed()
                }
                .onComplete {
                    runnable.reportFinished()
                    log.debug("Finished downloading ${task.image.url}")
                }
                .runAsync(runnable)
        } catch (t: Throwable) {
            log.error("Unable to schedule download for image ${task.image.id}", t)
            runnable.markFailed()
            runnable.reportFinished()
        }
    }

    private class RunningImageContext(val entry: PostEntry, val imageState: ImageState)

    /**
     * Validates that a size/progress fact still belongs to the current running task and
     * still maps to a live post entry/image slot. This is the single guard shared by all
     * non-terminal worker callbacks.
     */
    private fun runningImageFor(task: DownloadTask): RunningImageContext? {
        val active = activeTasks[task.image.id] ?: return null
        if (active !== task || !task.isRunning) return null
        val entry = entryByPostId[task.image.postEntityId] ?: return null
        if (entry.generation != task.generation) return null
        val imageState = entry.images[task.image.id] ?: return null
        if (imageState.phase != ImagePhase.RUNNING) return null
        return RunningImageContext(entry, imageState)
    }

    private fun handleWorkerSize(task: DownloadTask, snapshot: ImageEntity) {
        val context = runningImageFor(task) ?: return
        val currentPost = context.entry.post ?: return
        val imageState = context.imageState
        val post = addSizeIfUnknown(currentPost, imageState.image.size, snapshot.size)
        context.entry.post = post
        imageState.image.size = snapshot.size
        if (snapshot.downloaded > imageState.image.downloaded) {
            imageState.image.downloaded = snapshot.downloaded
        }
        downloadPersistence.queuePostAndImage(post.copy(), imageState.image.copy())
    }

    private fun addSizeIfUnknown(post: PostEntity, previousSize: Long, reportedSize: Long): PostEntity =
        if (previousSize < 0 && reportedSize > 0) post.copy(size = post.size + reportedSize) else post

    private fun handleWorkerProgress(task: DownloadTask, snapshot: ImageEntity) {
        val imageState = runningImageFor(task)?.imageState ?: return
        imageState.image.downloaded = snapshot.downloaded
        // Progress is UI-visible through ImageEvent but is not marked dirty on disk; the
        // next timed batch only needs completed/failed snapshots and final counters.
        downloadPersistence.notifyImageProgress(snapshot.copy(status = Status.DOWNLOADING))
    }

    /**
     * Applies one worker's final fact on the coordinator thread. All post counters,
     * pending/running counts and terminal decisions are derived here, never written by the
     * worker thread itself.
     */
    private fun handleWorkerFinished(task: DownloadTask, finalImage: ImageEntity) {
        val active = activeTasks[task.image.id]
        if (active !== task) {
            // A late fact from cancelled/older work must not remove a newer task that
            // happens to target the same image id.
            return
        }
        activeTasks.remove(task.image.id)
        moveToRenamedFolder(task, finalImage)
        if (active.isStopping) {
            handleStoppedWorkerFinished(active, finalImage)
            return
        }
        runningTaskCount = (runningTaskCount - 1).coerceAtLeast(0)
        val host = task.image.host
        val hostCount = (runningByHost[host] ?: 1) - 1
        if (hostCount <= 0) runningByHost.remove(host) else runningByHost[host] = hostCount

        val entry = entryByPostId[task.image.postEntityId]
        if (entry != null && entry.generation == task.generation) {
            entry.runningImageCount = (entry.runningImageCount - 1).coerceAtLeast(0)
            val imageState = entry.images[task.image.id]
            val post = entry.post
            if (imageState != null && post != null) {
                if (finalImage.status == Status.FINISHED) {
                    // Preserve FINISHED even if a stop/restart raced the completion. The
                    // update is queued before finishPost(), so the writer's FIFO mailbox
                    // commits both together when this was the last image.
                    val (updatedPost, finished) = markImageFinished(post, imageState, finalImage)
                    entry.post = updatedPost
                    downloadPersistence.queuePostAndImage(updatedPost.copy(), finished)
                } else {
                    entry.post = addSizeIfUnknown(post, imageState.image.size, finalImage.size)
                    val failed = markImageFailed(imageState, finalImage, Status.ERROR)
                    downloadPersistence.queueImage(failed)
                }
                if (entry.pendingImageCount == 0 && entry.runningImageCount == 0) {
                    removeEntry(entry, PostPhase.DONE)
                    try {
                        downloadPersistence.finishPost(post.id, automatic = true)
                    } catch (e: Exception) {
                        log.error("Error while finalizing post {}", post.id, e)
                    }
                    scheduleErrorCountUpdateInternal()
                    scheduleDownloadsInternal()
                    requestMaterializationInternal()
                    publishQueueStateInternal()
                    return
                } else if (entry.runningImageCount == 0) {
                    entry.phase = PostPhase.READY
                }
            } else {
                persistLateImageResult(finalImage)
            }
        } else {
            persistLateImageResult(finalImage)
        }
        scheduleErrorCountUpdateInternal()
        scheduleDownloadsInternal()
        requestMaterializationInternal()
        reportQueueProgressInternal()
    }

    /** The worker saved into the folder from its snapshot; follow a rename that happened since. */
    private fun moveToRenamedFolder(task: DownloadTask, image: ImageEntity) {
        val folderName = task.renamedFolder ?: return
        if (image.status != Status.FINISHED) return
        try {
            PathUtils.rename(listOf(image), task.post.downloadDirectory, task.post.folderName, folderName)
        } catch (e: Exception) {
            log.error("Failed to move image {} to renamed folder {}", image.filename, folderName, e)
        }
    }

    /**
     * Records a succeeded image on the post and its queue slot and returns the FINISHED
     * snapshot to persist. Shared by normal completion and a completion racing a stop.
     */
    private fun markImageFinished(
        post: PostEntity,
        imageState: ImageState?,
        finalImage: ImageEntity,
    ): Pair<PostEntity, ImageEntity> {
        var updatedPost = post
        if (imageState != null) {
            updatedPost = addSizeIfUnknown(updatedPost, imageState.image.size, finalImage.size)
        }
        val finished = finalImage.copy(status = Status.FINISHED)
        updatedPost = updatedPost.copy(
            done = updatedPost.done + 1,
            downloaded = updatedPost.downloaded + finished.size,
        )
        if (imageState != null) {
            imageState.image = finished
            imageState.phase = ImagePhase.DONE
        }
        return updatedPost to finished
    }

    private fun markImageFailed(
        imageState: ImageState,
        finalImage: ImageEntity,
        status: Status,
    ): ImageEntity {
        val failed = finalImage.copy(status = status)
        imageState.image = failed
        imageState.phase = ImagePhase.DONE
        return failed
    }

    private fun persistLateImageResult(finalImage: ImageEntity) {
        if (finalImage.status == Status.FINISHED) {
            runCatching { downloadPersistence.updateImage(finalImage.copy(status = Status.FINISHED)) }
        } else {
            downloadPersistence.queueImage(finalImage.copy(status = Status.ERROR))
        }
    }

    private fun handleStoppedWorkerFinished(active: DownloadTask, finalImage: ImageEntity) {
        val pending = pendingStop
        val postEntityId = active.image.postEntityId
        if (finalImage.status == Status.FINISHED) {
            val entry = pending?.stoppedEntries?.get(postEntityId)
            val post = entry?.post
            if (entry != null && post != null) {
                val imageState = entry.images[active.image.id]
                val (updatedPost, finished) = markImageFinished(post, imageState, finalImage)
                entry.post = updatedPost
                downloadPersistence.queuePostAndImage(updatedPost.copy(), finished)
            } else {
                runCatching { downloadPersistence.updateImage(finalImage.copy(status = Status.FINISHED)) }
            }
        } else {
            // Keep the partial progress, then let finalizeStop() apply the bulk STOPPED update.
            downloadPersistence.queueImage(finalImage.copy(status = Status.STOPPED))
        }
        scheduleErrorCountUpdateInternal()
        if (pending != null) {
            pending.stoppingTaskIds.remove(active.image.id)
            if (pending.stoppingTaskIds.isEmpty()) {
                finalizeStop(pending)
            }
        }
    }

    // ---------------------------------------------------------------------------------
    // Events, reconciliation and timers
    // ---------------------------------------------------------------------------------

    private fun publishQueueStateInternal() {
        publishQueueProgressInternal()
        eventBus.publishEvent(QueueRanksEvent(queueRanksInternal()))
    }

    private fun publishQueueProgressInternal() {
        val progress = queueProgressInternal()
        log.debug(
            "[{}] Publishing event: QueueProgressEvent(running={}, remaining={})",
            System.currentTimeMillis(),
            progress.running,
            progress.remaining,
        )
        eventBus.publishEvent(QueueProgressEvent(progress))
        scheduleReconciliationInternal()
    }

    private fun reportQueueProgressInternal() {
        if (stoppingActor) {
            return
        }
        progressReport.request()
    }

    private fun scheduleReconciliationInternal() {
        reconciliation.request()
    }

    private fun scheduleErrorCountUpdateInternal() {
        errorRefresh.request()
    }

    /**
     * Runs one reconciliation pass immediately and consumes any deferred request/timer.
     * The running flag is raised before the request flags are cleared so
     * awaitPostStatusReconciliation() cannot observe a gap and return early.
     */
    private fun runReconciliationNow() {
        reconciliationRunning = true
        try {
            reconciliation.cancel()
            performReconciliationBody()
        } finally {
            reconciliationRunning = false
        }
    }

    private fun performReconciliationBody() {
        try {
            val desiredStatuses = LinkedHashMap<Long, Status>()
            entries.forEach { entry ->
                if (entry.pendingImageCount > 0 &&
                    (entry.phase == PostPhase.READY || entry.phase == PostPhase.RUNNING)
                ) {
                    desiredStatuses[entry.postEntityId] = Status.PENDING
                }
            }
            activeTasks.values.forEach { active ->
                if (active.isRunning) {
                    desiredStatuses[active.image.postEntityId] = Status.DOWNLOADING
                }
            }
            if (desiredStatuses.isNotEmpty()) {
                downloadPersistence.updatePostQueueStatuses(desiredStatuses)
            }
        } catch (e: Exception) {
            log.error("Unable to reconcile queued post statuses", e)
        }
    }

    private fun nextTimerDelayNanos(): Long {
        val now = System.nanoTime()
        var deadline = minOf(progressReport.deadline(), reconciliation.deadline(), errorRefresh.deadline())
        if (materializationRetryAtNanos != 0L) deadline = minOf(deadline, materializationRetryAtNanos)
        if (pendingStop != null && pendingStopDeadlineNanos != 0L) {
            deadline = minOf(deadline, pendingStopDeadlineNanos)
        }
        if (deadline == Long.MAX_VALUE) return Long.MAX_VALUE
        return deadline - now
    }

    private fun runDueTimers(now: Long) {
        if (progressReport.takeIfDue(now)) {
            publishQueueProgressInternal()
        }
        if (reconciliation.isDue(now)) {
            if (reconciliation.requested) {
                runReconciliationNow()
            } else {
                reconciliation.cancel()
            }
        }
        if (errorRefresh.takeIfDue(now)) {
            try {
                eventBus.publishEvent(ErrorCountEvent(ErrorCount(downloadPersistence.countImagesInError())))
            } catch (e: Exception) {
                log.error("Unable to refresh the global error count", e)
            }
        }
        if (materializationRetryAtNanos != 0L && now >= materializationRetryAtNanos) {
            materializationRetryAtNanos = 0L
            requestMaterializationInternal()
        }
        if (pendingStop != null && pendingStopDeadlineNanos != 0L && now >= pendingStopDeadlineNanos) {
            val pending = pendingStop
            if (pending != null) {
                log.warn(
                    "Timed out waiting for {} download(s) to stop; finalizing stop state",
                    pending.stoppingTaskIds.size,
                )
                finalizeStop(pending)
            }
        }
    }
}
