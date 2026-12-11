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
import java.util.concurrent.TimeUnit
import kotlin.concurrent.withLock

internal class DownloadService(
    private val settingsService: SettingsService,
    private val dataAccessService: DataAccessService,
    private val queueManager: QueueManager,
    private val eventBus: EventBus
) {

    private val log by LoggerDelegate()
    private var downloadMonitorThread: Thread? = null
    private val operationLock = downloadOperationLock

    companion object {
        internal const val MAX_POOL_SIZE = 24
        private const val SCHEDULER_RETRY_DELAY_MS = 1_000L
        private const val SCHEDULER_POLL_MS = 1_000L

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

        internal fun restartablePosts(
            posts: Map<PostEntity, List<ImageEntity>>,
            isPending: (Long) -> Boolean,
            isRunning: (Long) -> Boolean,
        ): Map<PostEntity, List<ImageEntity>> = posts.filter { (post, images) ->
            images.isNotEmpty() && !isPending(post.id) && !isRunning(post.id)
        }

        internal fun sortForRestart(
            posts: Map<PostEntity, List<ImageEntity>>,
        ): List<Map.Entry<PostEntity, List<ImageEntity>>> = posts.entries.sortedBy { it.key.addedOn }
    }

    fun init() {
        halt()
        downloadMonitorThread = Thread.ofVirtual().name("Download Monitor").unstarted(Runnable {
            log.info("DownloadManager have been initialized")
            while (!Thread.currentThread().isInterrupted) {
                try {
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

    fun stop(postEntityIds: List<Long>) {
        require(postEntityIds.isNotEmpty()) { "postEntityIds must not be empty; use stopAll() instead" }
        operationLock.withLock {
            val toStop = downloadManagerLock.withLock {
                val detached = postEntityIds.flatMap { postEntityId ->
                    queueManager.clearPending(postEntityId)
                    queueManager.detachRunning(postEntityId)
                }
                downloadManagerCondition.signal()
                detached
            }
            queueManager.stopAndAwait(toStop)
            postEntityIds.forEach {
                dataAccessService.stopImagesByPostEntityIdAndIsNotCompleted(it)
                dataAccessService.finishPost(it)
            }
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
                queueManager.clearPending()
                val detached = queueManager.detachRunning()
                downloadManagerCondition.signal()
                detached
            }
            queueManager.stopAndAwait(toStop)
            val postEntityIds = dataAccessService.findAllNonCompletedPostEntityIds()
            dataAccessService.stopImagesByPostEntityIdAndIsNotCompleted()
            postEntityIds.forEach {
                dataAccessService.finishPost(it)
            }
            log.debug("[{}] Publishing event: StoppedAllEvent", System.currentTimeMillis())
            eventBus.publishEvent(StoppedAllEvent())
        }
    }

    fun restartAll(postEntities: List<PostEntity> = emptyList()) {
        val posts = if (postEntities.isNotEmpty()) postEntities else dataAccessService.findAllPosts()
        if (posts.isEmpty()) {
            return
        }
        val imagesByPost = dataAccessService
            .findByPostEntityIdsAndIsNotCompleted(posts.map { it.id })
            .groupBy { it.postEntityId }
        restart(posts.associateWith { imagesByPost[it.id].orEmpty() })
    }

    fun move(postEntityId: Long, position: MovePosition) {
        queueManager.move(postEntityId, position)
    }

    private fun restart(posts: Map<PostEntity, List<ImageEntity>>) {
        operationLock.withLock {
            val toProcess = downloadManagerLock.withLock {
                val selected = restartablePosts(
                    posts,
                    queueManager::isPending,
                    queueManager::isRunning,
                )

                selected.forEach { (post, images) ->
                    post.status = Status.PENDING
                    images.forEach { image ->
                        image.status = Status.PENDING
                        image.downloaded = 0
                    }
                }
                selected
            }

            if (toProcess.isEmpty()) {
                log.debug(
                    "Restart: nothing to enqueue (posts={}, pending={}, running={})",
                    posts.size, queueManager.pendingCount(), queueManager.runningTotalCount()
                )
                return@withLock
            }

            dataAccessService.updatePostsAndImages(
                toProcess.keys.toList(),
                toProcess.values.flatten()
            )

            downloadManagerLock.withLock {
                val queueGroups = sortForRestart(toProcess).map { (post, images) ->
                    images.map { image ->
                        log.debug("Enqueuing a job for ${post.url}")
                        ImageQueueElement(
                            image.id, image.postEntityId, image.host
                        )
                    }
                }
                queueManager.addPendingGroups(queueGroups)
                log.debug(
                    "Restart: enqueued {} image(s) for {} post(s) {}; pending={}, running={}",
                    toProcess.values.sumOf { it.size },
                    toProcess.size,
                    toProcess.keys.map { it.id },
                    queueManager.pendingCount(),
                    queueManager.runningTotalCount()
                )
                downloadManagerCondition.signal()
            }
        }
    }

    private fun nextAcceptedCandidates(): List<ImageQueueElement> {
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