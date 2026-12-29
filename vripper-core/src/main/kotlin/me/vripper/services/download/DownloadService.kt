package me.vripper.services.download

import me.vripper.entities.PostEntity
import me.vripper.event.EventBus
import me.vripper.model.QueueState
import me.vripper.host.HostRegistry
import me.vripper.services.DataAccessService
import me.vripper.services.RetryPolicyService
import me.vripper.services.VGAuthService
import me.vripper.services.SettingsService

/**
 * Public entry point of the download pipeline.
 *
 * This class is intentionally a thin adapter: all queue state, scheduling, materialization
 * and worker coordination lives in [DownloadCoordinator], which processes every command on
 * one coordinator thread. Keeping the adapter free of locks preserves the existing API
 * (`init`, `halt`, `shutdown`, `restartAll`, `stop`, `stopAll`, `move`) and event contracts
 * while the coordinator owns the ordering guarantees.
 */
internal class DownloadService(
    settingsService: SettingsService,
    dataAccessService: DataAccessService,
    retryPolicyService: RetryPolicyService,
    eventBus: EventBus,
    hostRegistry: HostRegistry? = null,
    vgAuthService: VGAuthService? = null,
) {
    private val coordinator = DownloadCoordinator(
        downloadPersistence = dataAccessService,
        settingsService = settingsService,
        retryPolicyService = retryPolicyService,
        eventBus = eventBus,
        hostRegistry = hostRegistry,
        vgAuthService = vgAuthService,
    )
    private val dataAccessService = dataAccessService

    companion object {
        internal const val MAX_POOL_SIZE = 24

        /**
         * Pure candidate-selection rule used by the coordinator scheduler and kept here so
         * the scheduling policy remains easy to unit test. The coordinator applies the same
         * global and per-host limits while materializing image states into worker tasks.
         */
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
        coordinator.init()
    }

    /**
     * Stops scheduling and materialization while leaving already-running downloads alive
     * so they can still report their results to the coordinator.
     */
    fun halt() {
        coordinator.halt()
    }

    /**
     * Stops the coordinator after any pending stop/cleanup work has drained. Callers that
     * need running downloads stopped should call [stopAll] first (as `AppManager.stop()`
     * does).
     */
    fun shutdown() {
        coordinator.shutdown()
    }

    fun stop(postEntityIds: List<Long>) {
        require(postEntityIds.isNotEmpty()) { "postEntityIds must not be empty; use stopAll() instead" }
        coordinator.stop(postEntityIds)
    }

    fun stopAll() {
        coordinator.stopAll()
    }

    fun restartAll(postEntities: List<PostEntity> = emptyList()) {
        // The persistence writer batches completed counters. Flush before a no-argument
        // restart so selection sees the current `done` values instead of a lagging row.
        if (postEntities.isEmpty()) {
            dataAccessService.flushPersistenceNow()
        }
        val posts = if (postEntities.isNotEmpty()) postEntities else dataAccessService.findAllPosts()
        if (posts.isEmpty()) {
            return
        }
        coordinator.restartAll(posts)
    }

    fun move(postEntityId: Long, position: MovePosition) {
        coordinator.move(postEntityId, position)
    }

    /** Renames a post's folder without racing its running downloads. */
    fun rename(postEntityId: Long, folderName: String, applyRename: () -> Unit) {
        coordinator.rename(postEntityId, folderName, applyRename)
    }

    fun getQueueState(): QueueState {
        return coordinator.getQueueState()
    }

    /** Test/diagnostic hook: waits until the delayed status reconciliation pass ran. */
    internal fun awaitPostStatusReconciliation(timeoutMs: Long = 5_000L) {
        coordinator.awaitPostStatusReconciliation(timeoutMs)
    }

    /** Test/diagnostic hook: runs the post-status reconciliation immediately. */
    internal fun reconcilePostStatuses() {
        coordinator.reconcilePostStatusesNow()
    }
}
