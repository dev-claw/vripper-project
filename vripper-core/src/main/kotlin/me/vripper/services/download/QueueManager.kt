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
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.withLock

internal class QueueManager(
    private val dataAccessService: DataAccessService,
    private val hosts: List<Host>,
    private val settingsService: SettingsService,
    private val retryPolicyService: RetryPolicyService,
    private val eventBus: EventBus
) {
    private val log by LoggerDelegate()
    private val running: MutableList<ImageDownloadRunnable> = mutableListOf()
    private val pending: MutableList<MutableList<ImageQueueElement>> = mutableListOf()
    private val errorCountUpdateRequested = AtomicBoolean()
    private val errorCountUpdateRunning = AtomicBoolean()
    private val postStatusUpdateRequested = AtomicBoolean()
    private val postStatusUpdateRunning = AtomicBoolean()

    internal companion object {
        private const val STOP_POLL_INTERVAL_MS = 50L
        private const val STOP_TIMEOUT_MS = 30_000L
        private const val ERROR_COUNT_REFRESH_DELAY_MS = 250L

        internal fun desiredPostStatus(hasRunning: Boolean, hasPending: Boolean): Status? = when {
            hasRunning -> Status.DOWNLOADING
            hasPending -> Status.PENDING
            else -> null
        }
    }

    fun addPendingGroups(imageQueueElementLists: List<List<ImageQueueElement>>) {
        val groupsToAdd = imageQueueElementLists.filter { it.isNotEmpty() }
        if (groupsToAdd.isEmpty()) {
            return
        }
        pending.addAll(groupsToAdd.map { it.toMutableList() })
        log.debug(
            "addPending: {} image(s) for {} post(s); pending={}",
            groupsToAdd.sumOf { it.size },
            groupsToAdd.size,
            pending.sumOf { it.size }
        )
        reportQueueState()
    }

    fun clearPending(postEntityId: Long? = null) {
        val toProcess = if (postEntityId != null) pending.flatten()
            .filter { it.postEntityId == postEntityId } else pending.flatten()
        pending.forEach { it.removeAll(toProcess) }
        pending.removeIf { it.isEmpty() }
        reportQueueState()
    }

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
            pending.forEach {
                it.removeAll(accepted)
            }
            pending.removeIf { it.isEmpty() }
            accepted.forEach { element ->
                try {
                    val image = dataAccessService.findImageById(element.imageEntityId)
                        .orElseThrow { NoSuchElementException("Image ${element.imageEntityId} no longer exists") }
                    val runnable = ImageDownloadRunnable(image, settingsService.settings.copy())
                    launch(runnable)
                    running.add(runnable)
                    log.debug(
                        "accept: launched image {} (post={}, host={}); running={}",
                        element.imageEntityId, element.postEntityId, element.host, running.size
                    )
                } catch (e: Exception) {
                    log.error("Unable to schedule download for image ${element.imageEntityId}", e)
                }
            }
            reportQueueState()
        }
    }

    fun pending(): List<ImageQueueElement> {
        return pending.flatten()
    }

    fun pendingSequence(): Sequence<ImageQueueElement> {
        return pending.asSequence().flatten()
    }

    fun pendingCount(): Int {
        return pending.sumOf { it.size }
    }

    fun isPending(postEntityId: Long): Boolean {
        // Groups are post-scoped, so avoid flattening every pending image on each
        // completion check (this runs twice per finished download under the manager lock).
        return pending.any { group -> group.firstOrNull()?.postEntityId == postEntityId }
    }

    fun isRunning(postEntityId: Long): Boolean {
        return running.any { it.context.imageEntity.postEntityId == postEntityId }
    }

    fun move(postEntityId: Long, position: MovePosition) {
        downloadManagerLock.withLock {
            val index = pending.indexOfFirst { it.first().postEntityId == postEntityId }
            if (index < 0) {
                return@withLock
            }
            when (position) {
                MovePosition.UP -> {
                    if (index > 0) {
                        Collections.swap(pending, index, index - 1)
                    }
                }

                MovePosition.DOWN -> {
                    if (index < pending.size - 1) {
                        Collections.swap(pending, index, index + 1)
                    }
                }

                MovePosition.TOP -> {
                    if (index > 0) {
                        pending.addFirst(pending.removeAt(index))
                    }
                }

                MovePosition.BOTTOM -> {
                    if (index < pending.size - 1) {
                        pending.addLast(pending.removeAt(index))
                    }
                }
            }
            reportQueueState()
        }
    }

    fun getQueueState(): QueueState {
        return downloadManagerLock.withLock {
            val ranks = pending.mapIndexed { index, elements -> Rank(elements.first().postEntityId, index + 1L) }
            QueueState(running.size, pending.sumOf { it.size }, ranks)
        }
    }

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
            reportQueueState()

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

    private fun schedulePostStatusReconciliation() {
        postStatusUpdateRequested.set(true)
        if (!postStatusUpdateRunning.compareAndSet(false, true)) {
            return
        }
        Thread.ofVirtual().name("Post status reconciliation").start {
            try {
                while (postStatusUpdateRequested.getAndSet(false)) {
                    try {
                        reconcilePostStatuses()
                    } catch (e: Exception) {
                        log.error("Unable to reconcile queued post statuses", e)
                    }
                }
            } finally {
                postStatusUpdateRunning.set(false)
                if (postStatusUpdateRequested.get()) {
                    schedulePostStatusReconciliation()
                }
            }
        }
    }

    /**
     * Level-triggered reconciliation: derive each active post's status from the scheduler's
     * observed state instead of relying on sticky edge-triggered writes. A post is DOWNLOADING
     * only while at least one of its images is running; if it still has queued images but none
     * running (e.g. it was deferred by a reorder or by the host/global concurrency cap), it is
     * PENDING. Terminal states are left to finishPost().
     */
    internal fun reconcilePostStatuses() {
        val desiredStatuses = downloadManagerLock.withLock {
            val statuses = LinkedHashMap<Long, Status>()
            // Groups are post-scoped, so one lookup per group is enough. Iterating every
            // pending image here would add O(total images) work to each scheduler event.
            pending.forEach { group ->
                group.firstOrNull()?.let { statuses.putIfAbsent(it.postEntityId, Status.PENDING) }
            }
            running.forEach { runnable ->
                statuses[runnable.context.imageEntity.postEntityId] = Status.DOWNLOADING
            }
            statuses
        }
        dataAccessService.updatePostQueueStatuses(desiredStatuses)
    }

    private fun reportQueueState() {
        // Snapshot and publish under the same lock so concurrent reports cannot be
        // delivered out of order (a stale running/pending state would otherwise
        // become the last one the UI sees).
        downloadManagerLock.withLock {
            val queueState = getQueueState()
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
}