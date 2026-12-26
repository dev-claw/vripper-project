package me.vripper.services

import kotlinx.coroutines.*
import me.vripper.event.DownloadSpeedEvent
import me.vripper.event.EventBus
import me.vripper.event.QueueProgressEvent
import me.vripper.model.DownloadSpeed
import me.vripper.utilities.LoggerDelegate
import java.util.concurrent.atomic.AtomicLong

internal class DownloadSpeedService(
    private val eventBus: EventBus,
    private val pollRateMs: Long = DOWNLOAD_POLL_RATE.toLong(),
    private val idleResetDelayMs: Long = DOWNLOAD_POLL_RATE + 500L,
) {

    companion object {
        const val DOWNLOAD_POLL_RATE = 2500
    }

    private val log by LoggerDelegate()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bytesCount = AtomicLong(0)
    private var job: Job? = null
    private var queueStateUpdateJob: Job? = null
    private var idleResetJob: Job? = null

    fun init() {
        queueStateUpdateJob?.cancel()
        queueStateUpdateJob = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            eventBus.subscribe<QueueProgressEvent>().collect {
                if (it.progress.running + it.progress.remaining > 0) {
                    idleResetJob?.cancel()
                    idleResetJob = null
                    if (job == null || job?.isActive == false) {
                        job = coroutineScope.launch {
                            eventBus.publishEvent(DownloadSpeedEvent(DownloadSpeed(0L)))
                            while (isActive) {
                                delay(pollRateMs)
                                val newValue = bytesCount.getAndSet(0)
                                val speed = DownloadSpeed(((newValue * 1000) / pollRateMs))
                                log.debug(
                                    "[{}] Publishing event: DownloadSpeedEvent({})",
                                    System.currentTimeMillis(),
                                    speed
                                )
                                eventBus.publishEvent(DownloadSpeedEvent(speed))
                            }
                        }
                    }
                } else {
                    job?.cancel()
                    idleResetJob?.cancel()
                    idleResetJob = coroutineScope.launch {
                        delay(idleResetDelayMs)
                        log.debug("[{}] Publishing event: DownloadSpeedEvent(0)", System.currentTimeMillis())
                        eventBus.publishEvent(DownloadSpeedEvent(DownloadSpeed(0L)))
                    }
                }
            }
        }
    }

    fun halt() {
        queueStateUpdateJob?.cancel()
        job?.cancel()
        idleResetJob?.cancel()
        idleResetJob = null
    }

    fun reportDownloadedBytes(count: Long) {
        bytesCount.addAndGet(count)
    }
}
