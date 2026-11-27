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
import me.vripper.utilities.DatabaseManager
import me.vripper.utilities.LoggerDelegate
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.min

internal class DownloadService(
    private val settingsService: SettingsService,
    private val dataAccessService: DataAccessService,
    private val queueManager: QueueManager,
    private val eventBus: EventBus
) {

    private val maxPoolSize: Int = 24
    private val log by LoggerDelegate()
    private var downloadMonitorThread: Thread? = null
    private val operationLock = ReentrantLock()

    private companion object {
        private const val SCHEDULER_RETRY_DELAY_MS = 1_000L
    }

    fun init() {
        halt()
        downloadMonitorThread = Thread.ofVirtual().name("Download Monitor").unstarted(Runnable {
            log.info("DownloadManager have been initialized")
            while (!Thread.currentThread().isInterrupted) {
                try {
                    downloadManagerLock.withLock {
                        val candidates = getCandidates()
                        val canRunPerHost = canRun(candidates.keys)
                        val accepted = candidates.entries.flatMap {
                            it.value.take(canRunPerHost[it.key] ?: 0)
                        }
                        queueManager.accept(accepted)
                        try {
                            downloadManagerCondition.await()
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
                postEntityIds.flatMap { postEntityId ->
                    queueManager.clearPending(postEntityId)
                    queueManager.detachRunning(postEntityId)
                }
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
                queueManager.detachRunning()
            }
            queueManager.stopAndAwait(toStop)
            dataAccessService.findAllNonCompletedPostEntityIds().forEach {
                dataAccessService.stopImagesByPostEntityIdAndIsNotCompleted(it)
                dataAccessService.finishPost(it)
            }
            log.debug("[{}] Publishing event: StoppedAllEvent", System.currentTimeMillis())
            eventBus.publishEvent(StoppedAllEvent())
        }
    }

    fun restartAll(postEntities: List<PostEntity> = emptyList()) {
        if (postEntities.isNotEmpty()) {
            restart(postEntities.associateWith { dataAccessService.findByPostEntityIdAndIsNotCompleted(it.id) })
        } else {
            restart(
                dataAccessService.findAllPosts()
                    .associateWith { dataAccessService.findByPostEntityIdAndIsNotCompleted(it.id) })
        }
    }

    fun move(postEntityId: Long, position: MovePosition) {
        queueManager.move(postEntityId, position)
    }

    private fun restart(posts: Map<PostEntity, List<ImageEntity>>) {
        operationLock.withLock {
            val toProcess = downloadManagerLock.withLock {
                val selected = posts.filter { (post, images) ->
                    images.isNotEmpty() &&
                        !queueManager.isPending(post.id) &&
                        !queueManager.isRunning(post.id)
                }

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
                return@withLock
            }

            DatabaseManager.writeTransaction {
                dataAccessService.updatePosts(
                    toProcess.keys.toList()
                )
                dataAccessService.updateImages(
                    toProcess.values.flatten()
                )
            }

            downloadManagerLock.withLock {
                toProcess.entries.sortedBy { it.key.addedOn }.forEach { (post, images) ->
                    images.map { image ->
                        log.debug("Enqueuing a job for ${post.url}")
                        ImageQueueElement(
                            image.id, image.postEntityId, image.host
                        )
                    }.also { queueManager.addPending(it) }
                }
                downloadManagerCondition.signal()
            }
        }
    }

    private fun canRun(hosts: Set<Byte>): Map<Byte, Int> {
        val runningSnapshot = queueManager.runningTotalCount().toMutableMap()
        return hosts.associateWith {
            val totalRunning = runningSnapshot.values.sum()
            val canRunGlobally =
                if (settingsService.settings.connectionSettings.maxGlobalConcurrent == 0) maxPoolSize - totalRunning else settingsService.settings.connectionSettings.maxGlobalConcurrent - totalRunning
            val canRunPerHost =
                settingsService.settings.connectionSettings.maxConcurrentPerHost - (runningSnapshot[it] ?: 0)
            val min = min(canRunGlobally, canRunPerHost)
            val actual = if (min < 0) 0 else min
            runningSnapshot[it] = (runningSnapshot[it] ?: 0) + actual
            actual
        }
    }

    private fun getCandidates(): Map<Byte, List<ImageQueueElement>> {
        return queueManager.pending().groupBy { it.host }
    }
}