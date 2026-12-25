package me.vripper.services

import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.vripper.model.ViperSettings
import me.vripper.tasks.ITask
import me.vripper.tasks.TaskCategory
import me.vripper.tasks.TaskFactory
import me.vripper.tasks.TaskResult
import me.vripper.tasks.TaskStatus
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import me.vripper.utilities.LoggerDelegate
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

internal class WatcherService(
    private val settingsService: SettingsService,
    private val taskService: TaskService,
    private val taskFactory: TaskFactory,
    private val vgAuthService: VGAuthService,
    stateDir: Path = VRIPPER_DIR,
    private val idlePollMillis: Long = IDLE_POLL_MILLIS,
    private val jitterMillis: Long = JITTER_MILLIS,
    private val moveAtomically: (Path, Path) -> Unit = { source, target ->
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    },
    private val refreshTasksProvider: (ViperSettings, Boolean, TaskFactory) -> List<ITask> = { settings, authenticated, factory ->
        watcherTasks(settings, authenticated, factory)
    },
) {
    private val log by LoggerDelegate()
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val statePath = stateDir.resolve("watcher-state.json")
    private val json = Json {
        encodeDefaults = true
        prettyPrint = true
        ignoreUnknownKeys = true
    }
    private val refreshInFlight = AtomicBoolean(false)
    private var job: Job? = null

    @Volatile
    private var currentState: WatcherState = loadState()

    fun start() {
        if (job?.isActive == true) {
            return
        }
        job = coroutineScope.launch { loop() }
    }

    fun stop() {
        val current = job ?: return
        current.cancel()
        runBlocking { withTimeoutOrNull(STOP_TIMEOUT_MILLIS) { current.join() } }
        job = null
    }

    fun state(): WatcherState = currentState

    private suspend fun loop() {
        while (currentCoroutineContext().isActive) {
            val settings = settingsService.settings.viperSettings
            if (!hasRunnableWatcherTasks(settings, vgAuthService.isAuthenticated())) {
                delay(idlePollMillis.coerceAtLeast(1L).milliseconds)
                continue
            }

            val interval = settings.watchIntervalMinutes.coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES) * 60_000L
            val nextDelay = watcherNextDelayMs(
                lastCheckedEpochMs = currentState.lastCheckedEpochMs,
                intervalMs = interval,
                nowMs = System.currentTimeMillis(),
            )
            val backoff = watcherBackoffMs(currentState.failureCount, interval)
            val wait = maxOf(nextDelay, backoff)
            if (wait > 0) {
                val capped = wait.coerceAtMost(idlePollMillis.coerceAtLeast(1L))
                val jitter = if (wait <= capped && jitterMillis > 0) Random.nextLong(0, jitterMillis) else 0
                delay((capped + jitter).milliseconds)
                if (capped < wait) {
                    continue
                }
            }

            if (!hasRunnableWatcherTasks(settingsService.settings.viperSettings, vgAuthService.isAuthenticated())) {
                continue
            }
            runRefresh(settingsService.settings.viperSettings)
        }
    }

    internal suspend fun runRefresh(settings: ViperSettings) {
        if (!refreshInFlight.compareAndSet(false, true)) {
            return
        }
        val taskJobs = mutableListOf<Job>()
        try {
            val tasks = refreshTasksProvider(settings, vgAuthService.isAuthenticated(), taskFactory)
            if (tasks.isEmpty()) {
                return
            }
            val results = tasks.map { task ->
                val job = taskService.submitForResult(task)
                taskJobs.add(job)
                val result = job.await()
                task to result
            }
            val status = when {
                results.any { it.second.status == TaskStatus.FAILURE } -> TaskStatus.FAILURE
                results.any { it.second.status == TaskStatus.WARNING } -> TaskStatus.WARNING
                else -> TaskStatus.SUCCESS
            }
            val error = results
                .filter { it.second.status == TaskStatus.FAILURE || it.second.status == TaskStatus.WARNING }
                .joinToString("; ") { it.second.result }
                .take(MAX_ERROR_LENGTH)
            currentState = currentState.copy(
                lastCheckedEpochMs = System.currentTimeMillis(),
                lastStatus = status.name,
                lastError = error,
                failureCount = if (status == TaskStatus.FAILURE) currentState.failureCount + 1 else 0,
            )
            saveState()
            log.info("Watcher finished with status {}", status)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                taskJobs.forEach { it.cancelAndJoin() }
            }
            throw e
        } catch (e: Exception) {
            currentState = currentState.copy(
                lastCheckedEpochMs = System.currentTimeMillis(),
                lastStatus = TaskStatus.FAILURE.name,
                lastError = (e.message ?: e.toString()).take(MAX_ERROR_LENGTH),
                failureCount = currentState.failureCount + 1,
            )
            saveState()
            log.error("Watcher failed", e)
        } finally {
            refreshInFlight.set(false)
        }
    }

    private fun loadState(): WatcherState {
        return try {
            if (statePath.exists()) {
                json.decodeFromString(statePath.readText())
            } else {
                WatcherState()
            }
        } catch (e: Exception) {
            log.warn("Unable to read watcher state", e)
            WatcherState()
        }
    }

    private fun saveState() {
        val tmp = statePath.resolveSibling("${statePath.fileName}.tmp")
        try {
            Files.writeString(
                tmp,
                json.encodeToString(currentState),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.SYNC,
            )
            try {
                moveAtomically(tmp, statePath)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, statePath, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            log.error("Unable to save watcher state", e)
        }
    }

    companion object {
        private const val MIN_INTERVAL_MINUTES = 5
        private const val MAX_INTERVAL_MINUTES = 1440
        private const val IDLE_POLL_MILLIS = 60_000L
        private const val JITTER_MILLIS = 30_000L
        private const val MAX_BACKOFF_MILLIS = 6 * 60 * 60 * 1000L
        private const val MAX_ERROR_LENGTH = 1_000
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        internal fun watcherTasks(
            settings: ViperSettings,
            authenticated: Boolean,
            taskFactory: TaskFactory? = null,
        ): List<ITask> = buildList {
            if (settings.watchSubscriptions && authenticated) {
                add(taskFactory?.subscriptions() ?: WatcherTaskDescriptor(
                    title = "Refreshing subscriptions",
                    description = "Refreshing subscribed threads",
                ))
            }
            if (settings.watchThreads) {
                add(taskFactory?.threadRefresh() ?: WatcherTaskDescriptor(
                    title = "Refreshing thread library",
                    description = "Refreshing thread metadata without queueing posts",
                ))
            }
        }

        internal fun hasRunnableWatcherTasks(settings: ViperSettings, authenticated: Boolean): Boolean {
            return settings.watchThreads || (settings.watchSubscriptions && authenticated)
        }

        internal fun watcherNextDelayMs(lastCheckedEpochMs: Long, intervalMs: Long, nowMs: Long): Long {
            if (lastCheckedEpochMs <= 0) {
                return 0
            }
            return (lastCheckedEpochMs + intervalMs - nowMs).coerceAtLeast(0)
        }

        internal fun watcherBackoffMs(failureCount: Int, intervalMs: Long): Long {
            if (failureCount <= 0) {
                return 0
            }
            val factor = 1L shl failureCount.coerceAtMost(6)
            return (intervalMs * factor).coerceAtMost(MAX_BACKOFF_MILLIS)
        }
    }
}

private class WatcherTaskDescriptor(
    override val title: String,
    override val description: String,
) : ITask {
    override val category = TaskCategory.THREAD

    override suspend fun run(): TaskResult =
        TaskResult.failure("Watcher task requires a configured TaskFactory")
}

@Serializable
internal data class WatcherState(
    val lastCheckedEpochMs: Long = 0,
    val lastStatus: String = "",
    val lastError: String = "",
    val failureCount: Int = 0,
)
