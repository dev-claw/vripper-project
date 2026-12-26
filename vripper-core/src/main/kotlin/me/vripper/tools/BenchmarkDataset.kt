package me.vripper.tools

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.vripper.coreModule
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.event.EventBus
import me.vripper.host.FakeHost
import me.vripper.services.DataAccessService
import me.vripper.services.DownloadSpeedService
import me.vripper.services.SettingsService
import me.vripper.services.download.DownloadService
import me.vripper.utilities.BenchmarkMetrics
import me.vripper.utilities.DatabaseManager
import me.vripper.utilities.LoggingConfig
import me.vripper.vgapi.ImageItem
import me.vripper.vgapi.PostItem
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.absolute
import kotlin.io.path.pathString
import kotlin.math.max
import kotlin.system.exitProcess

private const val FORUM = "Benchmark"
private const val DEFAULT_POSTS = 100
private const val DEFAULT_IMAGES_PER_POST = 10
private const val DEFAULT_IMAGE_KB = 50
private const val DEFAULT_TIMEOUT_SECONDS = 600
private const val DEFAULT_STOP_AFTER_SECONDS = 5
private const val DEFAULT_LIVE_ADD_AFTER_SECONDS = 2
private const val DEFAULT_SEED_BATCH_SIZE = 1_000
private const val POLL_INTERVAL_MS = 250L
private const val PROGRESS_INTERVAL_NANOS = 5_000_000_000L
private const val SEED_CHUNK_SIZE = 250

private val log = LoggerFactory.getLogger("BenchmarkDataset")

private enum class Scenario(val cliName: String) {
    FULL("full"),
    STOP("stop"),
    RESTART("restart"),
    LIVE_ADD("live-add");

    companion object {
        fun parse(value: String): Scenario = when (value.lowercase()) {
            "full" -> FULL
            "stop" -> STOP
            "restart", "stop-restart" -> RESTART
            "live-add", "live_add", "liveadd" -> LIVE_ADD
            else -> throw IllegalArgumentException("--scenario must be one of: full, stop, restart, live-add")
        }
    }
}

private data class Options(
    val posts: Int = DEFAULT_POSTS,
    val imagesPerPost: Int = DEFAULT_IMAGES_PER_POST,
    val imageKb: Int = DEFAULT_IMAGE_KB,
    val dataDir: Path = Path.of("vripper-benchmark").absolute().normalize(),
    val downloadDir: Path? = null,
    val clear: Boolean = false,
    val seedOnly: Boolean = false,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    val skipConfirm: Boolean = false,
    val scenario: Scenario = Scenario.FULL,
    val stopAfterSeconds: Int = DEFAULT_STOP_AFTER_SECONDS,
    val liveAddPosts: Int? = null,
    val liveAddAfterSeconds: Int = DEFAULT_LIVE_ADD_AFTER_SECONDS,
    val reportPath: Path? = null,
    val maxConcurrent: Int? = null,
    val maxPerHost: Int? = null,
    val seedBatchSize: Int = DEFAULT_SEED_BATCH_SIZE,
)

private data class ParsedOptions(
    val options: Options,
    val provided: Set<String>,
)

private val promptedOptionKeys = setOf(
    "posts",
    "images",
    "imageKb",
    "dataDir",
    "downloadDir",
    "timeoutSeconds",
    "clear",
    "seedOnly",
)

fun main(args: Array<String>) {
    val parsed = try {
        parseOptions(args)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        printUsage()
        exitProcess(2)
    }
    if (parsed == null) {
        printUsage()
        return
    }
    val options = try {
        resolveInteractive(parsed)
    } catch (e: IllegalStateException) {
        System.err.println(e.message)
        exitProcess(2)
    }

    val downloadDir = (options.downloadDir ?: options.dataDir.resolve("downloads")).absolute().normalize()
    val exitCode = runBenchmark(options, downloadDir)
    if (exitCode != 0) {
        exitProcess(exitCode)
    }
}

private fun runBenchmark(options: Options, downloadDir: Path): Int {
    System.setProperty("vripper.dir", options.dataDir.pathString)
    System.setProperty("vripper.benchmark", "true")
    System.setProperty("java.awt.headless", "true")
    LoggingConfig.configure()

    Files.createDirectories(downloadDir)
    startKoin { modules(coreModule) }

    var downloadService: DownloadService? = null
    var dataAccessServiceRef: DataAccessService? = null
    var downloadSpeedService: DownloadSpeedService? = null
    var eventCounter: EventCounter? = null
    try {
        DatabaseManager.connect()
        val koin = GlobalContext.get()
        val settingsService = koin.get<SettingsService>()
        settingsService.init()
        applySettings(settingsService, options, downloadDir)

        val dataAccessService = koin.get<DataAccessService>()
        dataAccessServiceRef = dataAccessService
        val fakeHost = koin.get<FakeHost>()

        if (options.clear) {
            val benchmarkPostIds = dataAccessService.findAllPosts()
                .filter { it.forum == FORUM }
                .map { it.id }
            if (benchmarkPostIds.isNotEmpty()) {
                dataAccessService.removeAll(benchmarkPostIds, true)
            }
        }

        val existingPosts = dataAccessService.findAllPosts()
        val postIdBase = max(
            9_000_000_000L,
            (existingPosts.maxOfOrNull { it.vgPostId } ?: 0L) + 1
        )
        val seedStartedAt = System.nanoTime()
        val savedPosts = seedPostsInChunks(
            dataAccessService = dataAccessService,
            postIdBase = postIdBase,
            postStartIndex = 0,
            postCount = options.posts,
            options = options,
            fakeHost = fakeHost,
        )
        val seedDuration = System.nanoTime() - seedStartedAt
        val imageCount = savedPosts.sumOf { it.total }
        println(
            "Seeded ${savedPosts.size} posts / $imageCount images into " +
                "${options.dataDir.resolve("vripper.db")} in ${formatDuration(seedDuration)}"
        )
        println("Seed database metrics: ${BenchmarkMetrics.formatDbSummary()}")

        if (options.seedOnly) {
            println("Data directory: ${options.dataDir}")
            println("Start VRipper with -Dvripper.dir=${options.dataDir} to inspect or download these posts.")
            return 0
        }

        // Separate the download-phase numbers from dataset creation.
        BenchmarkMetrics.reset()
        val eventBus = koin.get<EventBus>()
        downloadService = koin.get<DownloadService>()
        downloadSpeedService = koin.get<DownloadSpeedService>()
        downloadSpeedService.init()
        downloadService.init()

        val events = EventCounter(eventBus).also { it.start() }
        eventCounter = events
        val memory = MemoryTracker()
        val gcBefore = GcSnapshot.capture()
        val savedPostIds = savedPosts.mapTo(mutableSetOf()) { it.id }
        val downloadStartedAt = System.nanoTime()

        fun fetchProgress(): ProgressSnapshot =
            ProgressSnapshot(dataAccessService.findAllPosts().filter { it.id in savedPostIds })

        var timedOut = false
        var completedAtNanos = 0L
        var stopDurationNanos = 0L
        var restartDurationNanos: Long? = null
        var liveAddSeedDurationNanos: Long? = null
        var liveAddedPosts = 0
        val verificationFailures = mutableListOf<String>()

        when (options.scenario) {
            Scenario.FULL -> {
                downloadService.restartAll(savedPosts)
                val result = pollProgress(
                    label = "download",
                    fetch = { fetchProgress() },
                    deadlineNanos = System.nanoTime() + options.timeoutSeconds * 1_000_000_000L,
                    phaseStartedAtNanos = downloadStartedAt,
                    memory = memory,
                )
                timedOut = result.timedOut
                completedAtNanos = System.nanoTime()
            }

            Scenario.LIVE_ADD -> {
                downloadService.restartAll(savedPosts)
                val liveAddCount = options.liveAddPosts ?: max(1, options.posts / 10)
                val liveAddAt = downloadStartedAt + options.liveAddAfterSeconds * 1_000_000_000L
                val preResult = pollProgress(
                    label = "download",
                    fetch = { fetchProgress() },
                    deadlineNanos = System.nanoTime() + options.timeoutSeconds * 1_000_000_000L,
                    phaseStartedAtNanos = downloadStartedAt,
                    memory = memory,
                    stopAtNanos = liveAddAt,
                    stopWhenComplete = false,
                )
                timedOut = preResult.timedOut
                if (timedOut) {
                    completedAtNanos = System.nanoTime()
                } else {
                    val addStartedAt = System.nanoTime()
                    val addedPosts = seedPostsInChunks(
                        dataAccessService = dataAccessService,
                        postIdBase = postIdBase,
                        postStartIndex = options.posts,
                        postCount = liveAddCount,
                        options = options,
                        fakeHost = fakeHost,
                    )
                    liveAddSeedDurationNanos = System.nanoTime() - addStartedAt
                    liveAddedPosts = addedPosts.size
                    savedPostIds += addedPosts.map { it.id }
                    downloadService.restartAll(addedPosts)
                    println(
                        "Live-added ${addedPosts.size} posts / ${addedPosts.sumOf { it.total }} images " +
                            "at ${formatDuration(addStartedAt - downloadStartedAt)} " +
                            "(seed ${formatDuration(liveAddSeedDurationNanos)})"
                    )
                    val result = pollProgress(
                        label = "download",
                        fetch = { fetchProgress() },
                        deadlineNanos = System.nanoTime() + options.timeoutSeconds * 1_000_000_000L,
                        phaseStartedAtNanos = downloadStartedAt,
                        memory = memory,
                    )
                    timedOut = result.timedOut
                    completedAtNanos = System.nanoTime()
                }
            }

            Scenario.STOP, Scenario.RESTART -> {
                downloadService.restartAll(savedPosts)
                val stopAt = downloadStartedAt + options.stopAfterSeconds * 1_000_000_000L
                val result = pollProgress(
                    label = "download",
                    fetch = { fetchProgress() },
                    deadlineNanos = System.nanoTime() + options.timeoutSeconds * 1_000_000_000L,
                    phaseStartedAtNanos = downloadStartedAt,
                    memory = memory,
                    stopAtNanos = stopAt,
                )
                timedOut = result.timedOut
                if (timedOut) {
                    completedAtNanos = System.nanoTime()
                } else {
                    if (result.snapshot.isComplete && !result.stoppedAtTime) {
                        println("Note: all posts completed before the stop window; stop path still exercised.")
                    }
                    val stopStartedAt = System.nanoTime()
                    downloadService.stopAll()
                    stopDurationNanos = System.nanoTime() - stopStartedAt
                    completedAtNanos = System.nanoTime()
                    val stoppedSnapshot = fetchProgress()
                    println(
                        "Stopped at ${formatDuration(stopStartedAt - downloadStartedAt)} " +
                            "(stop took ${formatDuration(stopDurationNanos)}): " +
                            "${stoppedSnapshot.finishedPosts} finished, " +
                            "${stoppedSnapshot.activePosts} interrupted, " +
                            "${stoppedSnapshot.errorPosts} error"
                    )
                    verificationFailures += verifyStopState(
                        dataAccessService,
                        savedPostIds.toSet(),
                        stoppedSnapshot,
                        downloadService!!,
                    )
                    if (options.scenario == Scenario.RESTART) {
                        val restartStartedAt = System.nanoTime()
                        downloadService.restartAll(stoppedSnapshot.posts)
                        val restartResult = pollProgress(
                            label = "restart",
                            fetch = { fetchProgress() },
                            deadlineNanos = restartStartedAt + options.timeoutSeconds * 1_000_000_000L,
                            phaseStartedAtNanos = restartStartedAt,
                            memory = memory,
                        )
                        timedOut = restartResult.timedOut
                        restartDurationNanos = System.nanoTime() - restartStartedAt
                        completedAtNanos = System.nanoTime()
                    }
                }
            }
        }

        // Make sure nothing is left running before the final snapshot, including on timeout.
        downloadService.halt()
        downloadService.stopAll()
        val finalSnapshot = fetchProgress()
        val downloadDurationNanos = (completedAtNanos - downloadStartedAt).coerceAtLeast(0L)
        val dbSnapshot = BenchmarkMetrics.snapshot()
        val gcAfter = GcSnapshot.capture().delta(gcBefore)
        events.stop()
        eventCounter = null
        val eventCounts = events.snapshot()
        memory.sample()

        if (!timedOut) {
            verificationFailures += when (options.scenario) {
                Scenario.STOP -> verifyStopState(
                    dataAccessService,
                    savedPostIds.toSet(),
                    finalSnapshot,
                    downloadService!!,
                )

                else -> verifyFull(dataAccessService, savedPostIds.toSet(), finalSnapshot)
            }
        }

        val finished = finalSnapshot.finishedPosts
        val errors = finalSnapshot.errorPosts
        val incomplete = finalSnapshot.posts.size - finished - errors
        val durationText = formatDuration(downloadDurationNanos)
        println(
            "Download result: $finished finished, $errors error, " +
                "$incomplete incomplete in $durationText"
        )
        if (restartDurationNanos != null) {
            println("Restart to completion: ${formatDuration(restartDurationNanos)}")
        }
        if (liveAddSeedDurationNanos != null) {
            println("Live-added posts: $liveAddedPosts (seed ${formatDuration(liveAddSeedDurationNanos)})")
        }
        println(
            "Images: ${finalSnapshot.finishedImages}/${finalSnapshot.totalImages} finished " +
                "(${String.format(java.util.Locale.US, "%.1f", ratePerSecond(finalSnapshot.finishedImages.toLong(), downloadDurationNanos))} images/s)"
        )
        println(
            "Downloaded ${formatBytes(finalSnapshot.downloadedBytes)} " +
                "(${formatRate(finalSnapshot.downloadedBytes, downloadDurationNanos)})"
        )
        val rssText = memory.rssPeakKb()?.let { ", rss_peak=${formatBytes(it * 1024)}" } ?: ""
        println(
            "Memory: used=${formatBytes(memory.usedBytes())}, " +
                "peak_used=${formatBytes(memory.peakUsedBytes())}, " +
                "max=${formatBytes(memory.maxBytes())}$rssText"
        )
        println("GC: ${gcAfter.count} collections, ${gcAfter.timeMs} ms")
        println(
            "Events: " +
                (if (eventCounts.isEmpty()) "none" else eventCounts.entries.joinToString(", ") { "${it.key}=${it.value}" })
        )
        println("Database metrics: ${BenchmarkMetrics.formatDbSummary(dbSnapshot)}")

        if (verificationFailures.isNotEmpty()) {
            println("Verification FAILED:")
            verificationFailures.forEach { println("  - $it") }
        } else if (!timedOut) {
            println("Verification: OK")
        }
        if (timedOut) {
            println("Timed out after ${options.timeoutSeconds}s; remaining posts were stopped.")
        }

        if (options.reportPath != null) {
            val report = buildReport(
                options = options,
                settingsService = settingsService,
                seedDurationNanos = seedDuration,
                downloadDurationNanos = downloadDurationNanos,
                stopDurationNanos = stopDurationNanos,
                restartDurationNanos = restartDurationNanos,
                liveAddSeedDurationNanos = liveAddSeedDurationNanos,
                liveAddedPosts = liveAddedPosts,
                snapshot = finalSnapshot,
                timedOut = timedOut,
                verificationFailures = verificationFailures,
                memory = memory,
                gc = gcAfter,
                events = eventCounts,
                db = dbSnapshot,
            )
            writeReport(options.reportPath, report)
            println("Report written to ${options.reportPath}")
        }

        return when {
            timedOut -> 1
            errors > 0 -> 1
            verificationFailures.isNotEmpty() -> 1
            else -> 0
        }
    } catch (e: Exception) {
        log.error("Benchmark dataset failed", e)
        return 1
    } finally {
        runCatching { eventCounter?.stop() }
        runCatching { downloadService?.halt() }
        runCatching { downloadService?.stopAll() }
        runCatching { downloadService?.shutdown() }
        runCatching { dataAccessServiceRef?.shutdown() }
        runCatching { downloadSpeedService?.halt() }
        runCatching { DatabaseManager.close() }
        runCatching { stopKoin() }
    }
}

private fun applySettings(settingsService: SettingsService, options: Options, downloadDir: Path) {
    val current = settingsService.settings
    var updated = current
    var changed = false
    if (Path.of(current.downloadSettings.downloadPath).absolute().normalize() != downloadDir) {
        updated = updated.copy(
            downloadSettings = updated.downloadSettings.copy(downloadPath = downloadDir.pathString)
        )
        changed = true
    }
    if (options.maxConcurrent != null || options.maxPerHost != null) {
        val connection = updated.connectionSettings
        updated = updated.copy(
            connectionSettings = connection.copy(
                maxGlobalConcurrent = options.maxConcurrent ?: connection.maxGlobalConcurrent,
                maxConcurrentPerHost = options.maxPerHost ?: connection.maxConcurrentPerHost,
            )
        )
        changed = true
    }
    if (changed) {
        settingsService.newSettings(updated)
    }
}

private fun seedPostsInChunks(
    dataAccessService: DataAccessService,
    postIdBase: Long,
    postStartIndex: Int,
    postCount: Int,
    options: Options,
    fakeHost: FakeHost,
): List<PostEntity> {
    val saved = ArrayList<PostEntity>(postCount)
    var offset = 0
    while (offset < postCount) {
        val chunkCount = minOf(SEED_CHUNK_SIZE, postCount - offset)
        val postItems = buildPostItems(
            postIdBase = postIdBase,
            postStartIndex = postStartIndex + offset,
            postCount = chunkCount,
            options = options,
            fakeHost = fakeHost,
        )
        saved += seedPosts(dataAccessService, postItems, options.seedBatchSize)
        offset += chunkCount
    }
    return saved
}

private fun seedPosts(
    dataAccessService: DataAccessService,
    postItems: List<PostItem>,
    batchSize: Int,
): List<PostEntity> {
    if (postItems.isEmpty()) {
        return emptyList()
    }
    val saved = ArrayList<PostEntity>(postItems.size)
    postItems.chunked(batchSize.coerceAtLeast(1)).forEach { chunk ->
        saved += dataAccessService.newPosts(chunk)
    }
    return saved
}

private fun buildPostItems(
    postIdBase: Long,
    postStartIndex: Int,
    postCount: Int,
    options: Options,
    fakeHost: FakeHost,
): List<PostItem> {
    return (0 until postCount).map { offset ->
        val postIndex = postStartIndex + offset
        val postId = postIdBase + postIndex
        val number = postIndex + 1
        val title = "Benchmark post $number"
        val images = (0 until options.imagesPerPost).map { imageIndex ->
            val imageName = String.format("%04d.png", imageIndex + 1)
            val imageUrl = "fake://benchmark/$postId/$imageName?kb=${options.imageKb}"
            ImageItem(
                mainLink = imageUrl,
                thumbLink = imageUrl,
                host = fakeHost,
            )
        }
        PostItem(
            threadId = postId,
            threadTitle = "Benchmark thread $number",
            postId = postId,
            number = number,
            title = title,
            imageCount = options.imagesPerPost,
            url = "fake://benchmark/post/$postId",
            hosts = listOf("fake" to options.imagesPerPost),
            securityToken = "benchmark-$postId",
            forum = FORUM,
            imageItemList = images,
            author = "benchmark",
            userId = -1,
        )
    }
}

private data class ProgressSnapshot(
    val posts: List<PostEntity>,
) {
    val finishedPosts: Int get() = posts.count { it.status == Status.FINISHED }
    val errorPosts: Int get() = posts.count { it.status == Status.ERROR }
    val activePosts: Int get() = posts.size - finishedPosts - errorPosts
    val finishedImages: Int get() = posts.sumOf { it.done }
    val totalImages: Int get() = posts.sumOf { it.total }
    val downloadedBytes: Long get() = posts.sumOf { it.downloaded }
    val isComplete: Boolean get() = posts.isNotEmpty() && finishedPosts + errorPosts == posts.size
}

private data class PollResult(
    val snapshot: ProgressSnapshot,
    val timedOut: Boolean,
    val stoppedAtTime: Boolean,
)

private fun pollProgress(
    label: String,
    fetch: () -> ProgressSnapshot,
    deadlineNanos: Long,
    phaseStartedAtNanos: Long,
    memory: MemoryTracker,
    stopAtNanos: Long? = null,
    stopWhenComplete: Boolean = true,
): PollResult {
    var lastProgressAt = phaseStartedAtNanos
    while (true) {
        val now = System.nanoTime()
        val snapshot = fetch()
        memory.sample()
        val complete = snapshot.isComplete
        if (stopWhenComplete && complete) {
            return PollResult(snapshot, timedOut = false, stoppedAtTime = false)
        }
        if (now >= deadlineNanos) {
            return PollResult(snapshot, timedOut = true, stoppedAtTime = false)
        }
        if (stopAtNanos != null && now >= stopAtNanos) {
            return PollResult(snapshot, timedOut = false, stoppedAtTime = true)
        }
        if (now - lastProgressAt >= PROGRESS_INTERVAL_NANOS) {
            lastProgressAt = now
            val elapsedNanos = now - phaseStartedAtNanos
            println(
                "Progress [$label]: ${snapshot.finishedPosts} finished, ${snapshot.errorPosts} error, " +
                    "${snapshot.activePosts} active | " +
                    "images ${snapshot.finishedImages}/${snapshot.totalImages} | " +
                    "${formatBytes(snapshot.downloadedBytes)} " +
                    "(${formatRate(snapshot.downloadedBytes, elapsedNanos)}) | " +
                    "heap ${formatBytes(memory.usedBytes())}/${formatBytes(memory.maxBytes())} | " +
                    "${formatDuration(elapsedNanos)} elapsed"
            )
        }
        try {
            Thread.sleep(POLL_INTERVAL_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return PollResult(snapshot, timedOut = true, stoppedAtTime = false)
        }
    }
}

private fun verifyFull(
    dataAccessService: DataAccessService,
    savedPostIds: Set<Long>,
    snapshot: ProgressSnapshot,
): List<String> {
    val failures = mutableListOf<String>()
    if (snapshot.posts.isEmpty()) {
        failures += "no benchmark posts found"
        return failures
    }
    if (snapshot.finishedPosts != snapshot.posts.size) {
        failures += "${snapshot.posts.size - snapshot.finishedPosts} post(s) not FINISHED " +
            "(statuses=${snapshot.posts.groupingBy { it.status }.eachCount()})"
    }
    if (snapshot.errorPosts > 0) {
        failures += "${snapshot.errorPosts} post(s) in ERROR"
    }
    val badCounters = snapshot.posts.filter { it.status == Status.FINISHED && it.done != it.total }
    if (badCounters.isNotEmpty()) {
        failures += "${badCounters.size} finished post(s) have done != total " +
            "(first id=${badCounters.first().id}, done=${badCounters.first().done}, total=${badCounters.first().total})"
    }
    if (snapshot.posts.any { it.downloaded <= 0L }) {
        failures += "${snapshot.posts.count { it.downloaded <= 0L }} post(s) report downloaded <= 0"
    }
    val invalidCounters = snapshot.posts.filter { it.done < 0 || it.done > it.total }
    if (invalidCounters.isNotEmpty()) {
        failures += "${invalidCounters.size} post(s) have out-of-range counters " +
            "(first id=${invalidCounters.first().id}, done=${invalidCounters.first().done}, total=${invalidCounters.first().total})"
    }
    val unfinishedImages = dataAccessService.findByPostEntityIdsAndIsNotCompleted(savedPostIds.toList())
    if (unfinishedImages.isNotEmpty()) {
        failures += "${unfinishedImages.size} image(s) not FINISHED " +
            "(statuses=${unfinishedImages.groupingBy { it.status }.eachCount()})"
    }
    return failures
}

private fun verifyStopState(
    dataAccessService: DataAccessService,
    savedPostIds: Set<Long>,
    snapshot: ProgressSnapshot,
    downloadService: DownloadService,
): List<String> {
    val failures = mutableListOf<String>()
    val activePosts = snapshot.posts.filter { it.status == Status.PENDING || it.status == Status.DOWNLOADING }
    if (activePosts.isNotEmpty()) {
        failures += "${activePosts.size} post(s) remain PENDING/DOWNLOADING after stop " +
            "(first id=${activePosts.first().id}, status=${activePosts.first().status})"
    }
    val unfinishedImages = dataAccessService.findByPostEntityIdsAndIsNotCompleted(savedPostIds.toList())
    val activeImages = unfinishedImages.filter { it.status == Status.PENDING || it.status == Status.DOWNLOADING }
    if (activeImages.isNotEmpty()) {
        failures += "${activeImages.size} image(s) remain PENDING/DOWNLOADING after stop " +
            "(statuses=${activeImages.groupingBy { it.status }.eachCount()})"
    }
    val queueState = downloadService.getQueueState()
    if (queueState.progress.running != 0 || queueState.progress.remaining != 0) {
        failures += "queue not empty after stop: running=${queueState.progress.running}, remaining=${queueState.progress.remaining}"
    }
    return failures
}

private class EventCounter(private val eventBus: EventBus) {
    private val counts = ConcurrentHashMap<String, AtomicLong>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    fun start() {
        if (job != null) {
            return
        }
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            eventBus.events.collect { event ->
                val name = event.javaClass.simpleName.ifEmpty { event.javaClass.name }
                counts.computeIfAbsent(name) { AtomicLong() }.incrementAndGet()
            }
        }
    }

    fun snapshot(): Map<String, Long> =
        counts.entries.sortedBy { it.key }.associate { it.key to it.value.get() }

    fun stop() {
        job?.let { job ->
            runBlocking { job.cancelAndJoin() }
        }
        job = null
        scope.cancel()
    }
}

private class MemoryTracker {
    private val runtime = Runtime.getRuntime()
    private var peakUsedBytes = 0L
    private var rssPeakKb: Long? = null
    private var rssChecked = false
    private var rssSupported = true

    fun sample() {
        val used = usedBytes()
        if (used > peakUsedBytes) {
            peakUsedBytes = used
        }
        val rss = readRssKb() ?: return
        val current = rssPeakKb
        if (current == null || rss > current) {
            rssPeakKb = rss
        }
    }

    fun usedBytes(): Long = runtime.totalMemory() - runtime.freeMemory()
    fun maxBytes(): Long = runtime.maxMemory()
    fun peakUsedBytes(): Long = peakUsedBytes.coerceAtLeast(usedBytes())
    fun rssPeakKb(): Long? = rssPeakKb

    private fun readRssKb(): Long? {
        if (!rssSupported) {
            return null
        }
        if (!rssChecked) {
            rssChecked = true
            if (!Files.isReadable(Path.of("/proc/self/status"))) {
                rssSupported = false
                return null
            }
        }
        return try {
            Files.readAllLines(Path.of("/proc/self/status"))
                .firstOrNull { it.startsWith("VmRSS:") }
                ?.substringAfter("VmRSS:")
                ?.trim()
                ?.substringBefore(' ')
                ?.toLongOrNull()
        } catch (_: Exception) {
            rssSupported = false
            null
        }
    }
}

private data class GcSnapshot(val count: Long, val timeMs: Long) {
    fun delta(since: GcSnapshot): GcSnapshot =
        GcSnapshot((count - since.count).coerceAtLeast(0L), (timeMs - since.timeMs).coerceAtLeast(0L))

    companion object {
        fun capture(): GcSnapshot {
            val beans = ManagementFactory.getGarbageCollectorMXBeans()
            return GcSnapshot(
                count = beans.sumOf { it.collectionCount.coerceAtLeast(0).toLong() },
                timeMs = beans.sumOf { it.collectionTime.coerceAtLeast(0).toLong() },
            )
        }
    }
}

private fun buildReport(
    options: Options,
    settingsService: SettingsService,
    seedDurationNanos: Long,
    downloadDurationNanos: Long,
    stopDurationNanos: Long,
    restartDurationNanos: Long?,
    liveAddSeedDurationNanos: Long?,
    liveAddedPosts: Int,
    snapshot: ProgressSnapshot,
    timedOut: Boolean,
    verificationFailures: List<String>,
    memory: MemoryTracker,
    gc: GcSnapshot,
    events: Map<String, Long>,
    db: Map<String, BenchmarkMetrics.OperationStats>,
): Map<String, Any?> {
    val finished = snapshot.finishedPosts
    val errors = snapshot.errorPosts
    val incomplete = snapshot.posts.size - finished - errors
    val report = linkedMapOf<String, Any?>(
        "scenario" to options.scenario.cliName,
        "postsRequested" to options.posts,
        "imagesPerPost" to options.imagesPerPost,
        "imageKb" to options.imageKb,
        "postCount" to snapshot.posts.size,
        "totalImages" to snapshot.totalImages,
        "seedSeconds" to roundSeconds(seedDurationNanos),
        "downloadSeconds" to roundSeconds(downloadDurationNanos),
        "stopSeconds" to roundSeconds(stopDurationNanos),
        "finishedPosts" to finished,
        "errorPosts" to errors,
        "incompletePosts" to incomplete,
        "finishedImages" to snapshot.finishedImages,
        "downloadedBytes" to snapshot.downloadedBytes,
        "imagesPerSecond" to roundDouble(ratePerSecond(snapshot.finishedImages.toLong(), downloadDurationNanos)),
        "bytesPerSecond" to roundDouble(ratePerSecond(snapshot.downloadedBytes, downloadDurationNanos)),
        "timedOut" to timedOut,
        "verified" to (!timedOut && verificationFailures.isEmpty()),
        "verificationFailures" to verificationFailures,
        "heapUsedBytes" to memory.usedBytes(),
        "heapPeakUsedBytes" to memory.peakUsedBytes(),
        "heapMaxBytes" to memory.maxBytes(),
        "rssPeakKb" to memory.rssPeakKb(),
        "gcCount" to gc.count,
        "gcTimeMs" to gc.timeMs,
        "events" to events,
        "db" to db.mapValues { (_, stats) ->
            linkedMapOf(
                "count" to stats.count,
                "avgMs" to roundMs(stats.avgNanos),
                "p50Ms" to roundMs(stats.p50Nanos),
                "p95Ms" to roundMs(stats.p95Nanos),
                "p99Ms" to roundMs(stats.p99Nanos),
                "maxMs" to roundMs(stats.maxNanos),
                "lockWaitCount" to stats.lockWaitCount,
                "lockWaitAvgMs" to roundMs(
                    if (stats.lockWaitCount == 0L) 0L else stats.lockWaitTotalNanos / stats.lockWaitCount
                ),
                "lockWaitMaxMs" to roundMs(stats.lockWaitMaxNanos),
            )
        },
        "effectiveMaxConcurrent" to settingsService.settings.connectionSettings.maxGlobalConcurrent,
        "effectiveMaxPerHost" to settingsService.settings.connectionSettings.maxConcurrentPerHost,
        "seedBatchSize" to options.seedBatchSize,
    )
    if (restartDurationNanos != null) {
        report["restartSeconds"] = roundSeconds(restartDurationNanos)
    }
    if (liveAddSeedDurationNanos != null) {
        report["liveAddSeedSeconds"] = roundSeconds(liveAddSeedDurationNanos)
        report["liveAddedPosts"] = liveAddedPosts
        report["liveAddAfterSeconds"] = options.liveAddAfterSeconds
    }
    if (options.scenario == Scenario.STOP || options.scenario == Scenario.RESTART) {
        report["stopAfterSeconds"] = options.stopAfterSeconds
    }
    return report
}

private fun writeReport(path: Path, report: Map<String, Any?>) {
    path.parent?.let { Files.createDirectories(it) }
    Files.writeString(path, toJson(report) + "\n")
}

private fun toJson(value: Any?): String = when (value) {
    null -> "null"
    is Boolean -> value.toString()
    is Number -> if (value.toDouble().isFinite()) value.toString() else "null"
    is String -> "\"${escapeJson(value)}\""
    is Map<*, *> -> value.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (key, entryValue) ->
        "\"${escapeJson(key.toString())}\":${toJson(entryValue)}"
    }
    is Iterable<*> -> value.joinToString(prefix = "[", postfix = "]", separator = ",") { toJson(it) }
    else -> "\"${escapeJson(value.toString())}\""
}

private fun escapeJson(value: String): String = buildString(value.length) {
    for (ch in value) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append(String.format("\\u%04x", ch.code)) else append(ch)
        }
    }
}

private fun parseOptions(args: Array<String>): ParsedOptions? {
    var options = Options()
    val provided = mutableSetOf<String>()
    var index = 0
    while (index < args.size) {
        when (val argument = args[index]) {
            "--help", "-h" -> return null
            "--posts" -> {
                options = options.copy(posts = positiveInt(args.requireValue(++index, argument), argument))
                provided += "posts"
            }
            "--images" -> {
                options = options.copy(imagesPerPost = positiveInt(args.requireValue(++index, argument), argument))
                provided += "images"
            }
            "--image-kb" -> {
                options = options.copy(imageKb = positiveInt(args.requireValue(++index, argument), argument))
                provided += "imageKb"
            }
            "--data-dir" -> {
                options = options.copy(dataDir = Path.of(args.requireValue(++index, argument)).absolute().normalize())
                provided += "dataDir"
            }
            "--download-dir" -> {
                options = options.copy(
                    downloadDir = Path.of(args.requireValue(++index, argument)).absolute().normalize()
                )
                provided += "downloadDir"
            }
            "--timeout-seconds" -> {
                options = options.copy(timeoutSeconds = positiveInt(args.requireValue(++index, argument), argument))
                provided += "timeoutSeconds"
            }
            "--clear" -> {
                options = options.copy(clear = true)
                provided += "clear"
            }
            "--no-clear" -> {
                options = options.copy(clear = false)
                provided += "clear"
            }
            "--seed-only" -> {
                options = options.copy(seedOnly = true)
                provided += "seedOnly"
            }
            "--download" -> {
                options = options.copy(seedOnly = false)
                provided += "seedOnly"
            }
            "--scenario" -> {
                options = options.copy(
                    scenario = Scenario.parse(args.requireValue(++index, argument))
                )
            }
            "--stop-after-seconds" -> {
                options = options.copy(
                    stopAfterSeconds = positiveInt(args.requireValue(++index, argument), argument)
                )
            }
            "--live-add-posts" -> {
                options = options.copy(
                    liveAddPosts = positiveInt(args.requireValue(++index, argument), argument)
                )
            }
            "--live-add-after-seconds" -> {
                options = options.copy(
                    liveAddAfterSeconds = positiveInt(args.requireValue(++index, argument), argument)
                )
            }
            "--report" -> {
                options = options.copy(
                    reportPath = Path.of(args.requireValue(++index, argument)).absolute().normalize()
                )
            }
            "--max-concurrent" -> {
                options = options.copy(
                    maxConcurrent = boundedInt(args.requireValue(++index, argument), argument, 0, 24)
                )
            }
            "--max-per-host" -> {
                options = options.copy(
                    maxPerHost = boundedInt(args.requireValue(++index, argument), argument, 1, 4)
                )
            }
            "--seed-batch-size" -> {
                options = options.copy(
                    seedBatchSize = positiveInt(args.requireValue(++index, argument), argument)
                )
            }
            "--yes" -> options = options.copy(skipConfirm = true)
            else -> throw IllegalArgumentException("Unknown argument: $argument")
        }
        index++
    }
    return ParsedOptions(options, provided)
}

private fun resolveInteractive(parsed: ParsedOptions): Options {
    val reader = BufferedReader(InputStreamReader(System.`in`))
    val provided = parsed.provided
    var options = parsed.options

    if (promptedOptionKeys.any { it !in provided }) {
        println("VRipper benchmark dataset")
        println("Answer the prompts below; press Enter to accept the default in brackets.")
        println()
    }

    if ("dataDir" !in provided) {
        options = options.copy(
            dataDir = promptPath(reader, "Benchmark data directory", options.dataDir)
        )
    }
    if ("posts" !in provided) {
        options = options.copy(posts = promptInt(reader, "How many fake posts to add", options.posts))
    }
    if ("images" !in provided) {
        options = options.copy(
            imagesPerPost = promptInt(reader, "How many fake images per post", options.imagesPerPost)
        )
    }
    if ("imageKb" !in provided) {
        options = options.copy(imageKb = promptInt(reader, "Fake image size in KB", options.imageKb))
    }
    val defaultDownloadDir = options.downloadDir ?: options.dataDir.resolve("downloads")
    if ("downloadDir" !in provided) {
        options = options.copy(
            downloadDir = promptPath(reader, "Download folder stored in posts", defaultDownloadDir)
        )
    }
    if ("timeoutSeconds" !in provided) {
        options = options.copy(
            timeoutSeconds = promptInt(reader, "Download timeout in seconds", options.timeoutSeconds)
        )
    }
    if ("clear" !in provided) {
        options = options.copy(
            clear = promptYesNo(reader, "Clear previous benchmark posts first", false)
        )
    }
    if ("seedOnly" !in provided) {
        options = options.copy(
            seedOnly = promptYesNo(reader, "Seed only (skip downloading now)", false)
        )
    }
    val resolved = options.copy(
        downloadDir = (options.downloadDir ?: options.dataDir.resolve("downloads")).absolute().normalize()
    )
    if (!resolved.skipConfirm) {
        printSummary(resolved)
        if (!promptYesNo(reader, "Proceed", true)) {
            println("Aborted.")
            exitProcess(0)
        }
    }
    return resolved
}

private fun promptLine(reader: BufferedReader, label: String, default: String): String {
    print("$label [$default]: ")
    System.out.flush()
    val line = reader.readLine() ?: run {
        println()
        throw IllegalStateException(
            "No interactive input available. Run from a terminal or pass all options on the command line."
        )
    }
    return line.trim().ifEmpty { default }
}

private fun promptInt(reader: BufferedReader, label: String, default: Int): Int {
    while (true) {
        val value = promptLine(reader, label, default.toString()).toIntOrNull()
        if (value != null && value > 0) {
            return value
        }
        println("Enter a positive integer.")
    }
}

private fun promptPath(reader: BufferedReader, label: String, default: Path): Path {
    while (true) {
        val raw = promptLine(reader, label, default.pathString)
        try {
            return Path.of(raw).absolute().normalize()
        } catch (_: Exception) {
            println("Enter a valid path.")
        }
    }
}

private fun promptYesNo(reader: BufferedReader, label: String, default: Boolean): Boolean {
    val hint = if (default) "Y/n" else "y/N"
    while (true) {
        print("$label [$hint]: ")
        System.out.flush()
        val line = reader.readLine()
        if (line == null) {
            println()
            throw IllegalStateException(
                "No interactive input available. Run from a terminal or pass all options on the command line."
            )
        }
        when (line.trim().lowercase()) {
            "" -> return default
            "y", "yes" -> return true
            "n", "no" -> return false
            else -> println("Enter y or n.")
        }
    }
}

private fun printSummary(options: Options) {
    val downloadDir = options.downloadDir ?: options.dataDir.resolve("downloads")
    val scenarioDetails = buildString {
        append(options.scenario.cliName)
        when (options.scenario) {
            Scenario.STOP -> append(", stop after ${options.stopAfterSeconds}s")
            Scenario.RESTART -> append(", stop after ${options.stopAfterSeconds}s then restart")
            Scenario.LIVE_ADD -> append(
                ", add ${options.liveAddPosts ?: max(1, options.posts / 10)} posts after ${options.liveAddAfterSeconds}s"
            )
            Scenario.FULL -> Unit
        }
    }
    println(
        """
        Summary
          data directory: ${options.dataDir}
          database:       ${options.dataDir.resolve("vripper.db")}
          posts:          ${options.posts}
          images/post:    ${options.imagesPerPost}
          fake image:     ${options.imageKb} KB
          download root:  $downloadDir
          mode:           ${if (options.seedOnly) "seed only" else "download now"}
          scenario:       $scenarioDetails
          clear existing: ${if (options.clear) "yes" else "no"}
          seed batch:     ${options.seedBatchSize}
          max concurrent: ${options.maxConcurrent ?: "keep setting"}
          max per host:   ${options.maxPerHost ?: "keep setting"}
          report:         ${options.reportPath ?: "(none)"}
        """.trimIndent()
    )
}

private fun Array<String>.requireValue(index: Int, argument: String): String {
    if (index >= size) {
        throw IllegalArgumentException("$argument requires a value")
    }
    return this[index]
}

private fun positiveInt(value: String, argument: String): Int {
    return value.toIntOrNull()?.takeIf { it > 0 }
        ?: throw IllegalArgumentException("$argument must be a positive integer")
}

private fun boundedInt(value: String, argument: String, min: Int, max: Int): Int {
    return value.toIntOrNull()?.takeIf { it in min..max }
        ?: throw IllegalArgumentException("$argument must be an integer in $min..$max")
}

private fun formatDuration(nanos: Long): String {
    return String.format(java.util.Locale.US, "%.2fs", nanos / 1_000_000_000.0)
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f GiB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f MiB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.2f KiB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

private fun formatRate(bytes: Long, nanos: Long): String {
    if (nanos <= 0L) {
        return "n/a"
    }
    return "${formatBytes((bytes * 1_000_000_000L) / nanos)}/s"
}

private fun ratePerSecond(count: Long, nanos: Long): Double {
    if (nanos <= 0L) {
        return 0.0
    }
    return count * 1_000_000_000.0 / nanos
}

private fun roundMs(nanos: Long): Double = Math.round(nanos / 1_000_000.0 * 1000.0) / 1000.0
private fun roundSeconds(nanos: Long): Double = Math.round(nanos / 1_000_000_000.0 * 1000.0) / 1000.0
private fun roundDouble(value: Double): Double = Math.round(value * 100.0) / 100.0

private fun printUsage() {
    println(
        """
        Usage: BenchmarkDataset [options]

        Run with no options to answer interactive prompts.

        Options:
          --posts N                 Posts to create (default: $DEFAULT_POSTS)
          --images N                Images per post (default: $DEFAULT_IMAGES_PER_POST)
          --image-kb N              Fake image size in KB (default: $DEFAULT_IMAGE_KB)
          --data-dir PATH           Benchmark data directory (default: ./vripper-benchmark)
          --download-dir PATH       Download directory (default: <data-dir>/downloads)
          --timeout-seconds N       Maximum wait per download phase (default: $DEFAULT_TIMEOUT_SECONDS)
          --clear                   Remove previous benchmark posts first
          --no-clear                Keep previous benchmark posts
          --seed-only               Add posts without downloading
          --download                Add posts and download them now
          --scenario NAME           full (default), stop, restart, or live-add
          --stop-after-seconds N    Stop window for stop/restart scenarios (default: $DEFAULT_STOP_AFTER_SECONDS)
          --live-add-posts N        Posts added during live-add (default: posts / 10)
          --live-add-after-seconds N Delay before live-add seeding (default: $DEFAULT_LIVE_ADD_AFTER_SECONDS)
          --max-concurrent N        Override max global concurrent downloads (0..24)
          --max-per-host N          Override max concurrent downloads per host (1..4)
          --seed-batch-size N       Posts per seed transaction (default: $DEFAULT_SEED_BATCH_SIZE)
          --report PATH             Write a JSON report to PATH
          --yes                     Skip the final confirmation
          --help                    Show this help

        Set VRIPPER_BENCHMARK=1 to enable periodic DB/FX diagnostics while running
        the GUI; the benchmark tool enables the same metrics automatically.
        Unspecified core options are prompted for interactively. The tool uses the
        normal DataAccessService API and downloads through the in-memory FakeHost.
        No server is started.
        """.trimIndent()
    )
}
