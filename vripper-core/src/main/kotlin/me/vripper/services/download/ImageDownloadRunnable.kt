package me.vripper.services.download

import dev.failsafe.function.CheckedRunnable
import kotlinx.coroutines.*
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.exception.DownloadException
import me.vripper.exception.HostException
import me.vripper.host.DownloadedImage
import me.vripper.host.HostRegistry
import me.vripper.model.Settings
import me.vripper.services.HTTPService
import me.vripper.services.PostMutationLock
import me.vripper.services.VGAuthService
import me.vripper.utilities.ApplicationProperties
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.PathUtils.getExtension
import me.vripper.utilities.PathUtils.getFileNameWithoutExtension
import me.vripper.utilities.PathUtils.sanitize
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase
import org.apache.hc.client5.http.cookie.Cookie
import org.apache.hc.client5.http.impl.cookie.BasicClientCookie
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.koin.core.context.GlobalContext
import java.nio.file.*
import java.time.Instant
import kotlin.io.path.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.pathString
import kotlin.io.path.readLines

/**
 * Worker-side callback used by [ImageDownloadRunnable.Context] to publish facts to the
 * coordinator. Both host implementations (via [Context.updateSize]/[Context.reportProgress])
 * and the runnable itself (via [Context.reportFinished]) report through this single
 * interface. Implementations must be non-blocking and must not mutate shared state: the
 * coordinator applies the snapshot to the authoritative post/image state.
 */
internal interface ImageDownloadReporter {
    fun onSize(image: ImageEntity)
    fun onProgress(image: ImageEntity)
    fun onFinished(image: ImageEntity)
}

/**
 * One download attempt runner.
 *
 * A worker owns a private [DownloadTask] snapshot and a private [Context]; it never reads
 * or mutates database entities. Size, progress and final result are reported through the
 * [ImageDownloadReporter] / coordinator mailbox instead of writing through
 * `DataAccessService` from the download thread.
 */
internal class ImageDownloadRunnable(
    private val task: DownloadTask,
    reporter: ImageDownloadReporter,
    private val hostRegistry: HostRegistry? = null,
    private val vgAuthService: VGAuthService? = null,
    private val resolvePost: ((Long) -> PostEntity?)? = null,
    private val postMutationLock: PostMutationLock = PostMutationLock.shared,
) : CheckedRunnable {

    class Context(
        val imageEntity: ImageEntity,
        val settings: Settings,
        private val reporter: ImageDownloadReporter,
    ) {
        private val log by LoggerDelegate()
        private var coroutineScope: CoroutineScope? = null
        private val jobs = mutableListOf<Job>()
        val httpContext: HttpClientContext = HttpClientContext.create().apply {
            cookieStore = HTTPService.cookieStore
        }
        val requests = mutableListOf<HttpUriRequestBase>()
        val headers = mutableMapOf<String, String>()

        @Volatile
        var stopped = false

        fun init() {
            coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            ApplicationProperties.VRIPPER_DIR.listDirectoryEntries()
                .filter { it.fileName.pathString.startsWith("cookies") }.forEach { cookiesPath ->
                    loadCookies(cookiesPath).also { cookies ->
                        cookies.forEach { cookie ->
                            if (HTTPService.cookieStore.cookies.find { it.name == cookie.name } == null) {
                                log.info("Applying cookie: ${cookie.name}")
                                HTTPService.cookieStore.addCookie(cookie)
                            } else {
                                log.warn("Cookie already loaded: ${cookie.name}")
                            }
                        }
                    }
                }
        }

        private fun loadCookies(cookiesPath: Path): List<Cookie> {
            return cookiesPath.readLines().map { it.trim() }.filter { it.isNotBlank() }.filter { !it.startsWith("#") }
                .map { line ->
                    val cookieComponents = line.split("\t")
                    BasicClientCookie(cookieComponents[5], cookieComponents[6]).apply {
                        domain = cookieComponents[0]
                        isHttpOnly = cookieComponents[1].toBoolean()
                        path = cookieComponents[2]
                        isSecure = cookieComponents[3].toBoolean()
                        setExpiryDate(Instant.ofEpochSecond(cookieComponents[4].toLong()))
                    }
                }.also {
                    log.info("Found ${it.size} cookies in $cookiesPath")
                }
        }

        @Synchronized
        fun clear() {
            runBlocking {
                requests.forEach { it.abort() }
                requests.clear()
                coroutineScope?.cancel()
                jobs.forEach { job -> job.cancelAndJoin() }
                jobs.clear()
                coroutineScope = null
            }
        }

        fun launchCoroutine(block: suspend CoroutineScope.() -> Unit): Job {
            val scope = coroutineScope
                ?: throw IllegalStateException("Download context has not been initialized")
            return scope.launch(start = CoroutineStart.UNDISPATCHED, block = block).also { job -> jobs.add(job) }
        }

        /** Report the detected image size (header or embedded payload). */
        fun updateSize(size: Long) {
            imageEntity.size = size
            reporter.onSize(imageEntity.copy())
        }

        /** Report a periodic progress snapshot without persisting it. */
        fun reportProgress() {
            reporter.onProgress(imageEntity.copy())
        }

        /** Report the final snapshot (finished, failed or stopped) to the coordinator. */
        fun reportFinished() {
            reporter.onFinished(imageEntity.copy())
        }
    }

    private val log by LoggerDelegate()
    val context = Context(task.image.copy(), task.settings, reporter)

    fun download() {
        if (context.stopped) return
        try {
            context.imageEntity.status = Status.DOWNLOADING
            context.imageEntity.downloaded = 0
            if (context.stopped) return
            val post = task.post
            LogContext.set(threadId = post.vgThreadId, postId = post.vgPostId)
            val auth = vgAuthService ?: runCatching { GlobalContext.get().get<VGAuthService>() }.getOrNull()
            auth?.leaveThanks(post)
            log.debug("Getting image url and name from ${context.imageEntity.url} using ${context.imageEntity.host}")
            val hosts = hostRegistry
                ?: runCatching { GlobalContext.get().get<HostRegistry>() }.getOrNull()
                ?: runCatching { HostRegistry(GlobalContext.get().getAll()) }.getOrNull()
                ?: throw DownloadException("No host registry configured")
            val host = hosts.requireSupported(context.imageEntity.url)
            val downloadedImage = host.downloadInternal(context)
            log.debug("Resolved name for ${context.imageEntity.url}: ${downloadedImage.name}")
            log.debug("Downloaded image {} to {}", context.imageEntity.url, downloadedImage.path)
            if (context.imageEntity.downloaded == context.imageEntity.size && context.imageEntity.size > 0) {
                // Serialize finalization with rename/automation mutations and resolve the
                // current post folder at move time so an in-flight rename cannot split
                // the post across two directories (#463).
                postMutationLock.withLock(context.imageEntity.postEntityId) {
                    val currentPost = resolvePost?.invoke(context.imageEntity.postEntityId) ?: post
                    val downloadDirectory = Path(currentPost.downloadDirectory, currentPost.folderName).pathString
                    context.imageEntity.filename = checkImageTypeAndRename(
                        downloadDirectory,
                        downloadedImage,
                        context.imageEntity.index,
                    )
                    context.imageEntity.status = Status.FINISHED
                }
            } else {
                context.imageEntity.status = Status.ERROR
                Files.deleteIfExists(downloadedImage.path)
            }
        } catch (e: Exception) {
            if (context.stopped) {
                return
            }
            context.imageEntity.status = Status.ERROR
            throw DownloadException(e)
        }
    }

    private fun checkImageTypeAndRename(
        downloadDirectory: String, downloadedImage: DownloadedImage, index: Int
    ): String {
        val existingExtension = getExtension(downloadedImage.name).lowercase()
        val fileNameWithoutExtension = getFileNameWithoutExtension(downloadedImage.name)
        val extension = downloadedImage.type.extension(context.settings.downloadSettings.lowercaseExtensions)
        val filename = if (existingExtension.isBlank()) "${sanitize(downloadedImage.name)}.$extension" else "${
            sanitize(
                fileNameWithoutExtension
            )
        }.$extension"
        return try {
            val downloadDestinationFolder = Path.of(downloadDirectory)
            Files.createDirectories(downloadDestinationFolder)
            val finalFilename = "${
                if (context.settings.downloadSettings.forceOrder) String.format(
                    "%03d_", index + 1
                ) else ""
            }$filename"
            val imageDownloadPath = downloadDestinationFolder.resolve(finalFilename)
            try {
                Files.move(
                    downloadedImage.path,
                    imageDownloadPath,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(downloadedImage.path, imageDownloadPath, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: FileAlreadyExistsException) {
                Files.move(downloadedImage.path, imageDownloadPath, StandardCopyOption.REPLACE_EXISTING)
            }
            finalFilename
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(downloadedImage.path) }
            throw HostException("Failed to rename the image", e)
        }
    }

    override fun run() {
        try {
            context.init()
            if (context.stopped) {
                return
            }
            download()
        } finally {
            LogContext.clear()
            context.clear()
            if (context.stopped && context.imageEntity.status != Status.FINISHED) {
                context.imageEntity.status = Status.STOPPED
            }
        }
    }

    fun markStopped() {
        context.stopped = true
    }

    fun stop() {
        markStopped()
        context.clear()
    }

    fun markFailed() {
        if (context.imageEntity.status != Status.FINISHED) {
            context.imageEntity.status = Status.ERROR
        }
    }

    fun reportFinished() {
        context.reportFinished()
    }
}
