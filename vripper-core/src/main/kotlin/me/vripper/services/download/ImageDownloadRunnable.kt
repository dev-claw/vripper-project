package me.vripper.services.download

import dev.failsafe.function.CheckedRunnable
import kotlinx.coroutines.*
import me.vripper.entities.ImageEntity
import me.vripper.entities.Status
import me.vripper.exception.DownloadException
import me.vripper.exception.HostException
import me.vripper.host.DownloadedImage
import me.vripper.host.Host
import me.vripper.host.ImageMimeType
import me.vripper.model.Settings
import me.vripper.services.DataAccessService
import me.vripper.services.HTTPService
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
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.*
import kotlin.io.path.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.pathString
import kotlin.io.path.readLines

internal class ImageDownloadRunnable(
    imageEntity: ImageEntity, settings: Settings
) : KoinComponent, CheckedRunnable {

    class Context(val imageEntity: ImageEntity, val settings: Settings) {

        private val log by LoggerDelegate()
        private lateinit var coroutineScope: CoroutineScope
        private val jobs = mutableListOf<Job>()
        val httpContext: HttpClientContext = HttpClientContext.create().apply {
            cookieStore = HTTPService.cookieStore
        }
        val requests = mutableListOf<HttpUriRequestBase>()
        val headers = mutableMapOf<String, String>()
        @Volatile
        var completed = false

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
                coroutineScope.cancel()
                jobs.forEach { job -> job.cancelAndJoin() }
                jobs.clear()
            }
        }

        fun launchCoroutine(block: suspend CoroutineScope.() -> Unit): Job {
            return coroutineScope.launch(block = block).also { job -> jobs.add(job) }
        }
    }

    private val log by LoggerDelegate()
    private val dataAccessService: DataAccessService by inject()
    private val vgAuthService: VGAuthService by inject()
    private val hosts: List<Host> = getKoin().getAll()
    val context = Context(imageEntity, settings)

    fun download() {
        if (context.stopped) return
        try {
            context.imageEntity.status = Status.DOWNLOADING
            context.imageEntity.downloaded = 0
            synchronized(context.imageEntity.postEntityId.toString().intern()) {
                if (context.stopped) return
                val post = dataAccessService.findPostByEntityId(context.imageEntity.postEntityId)
                post.status = Status.DOWNLOADING
                dataAccessService.updatePostAndImage(post, context.imageEntity)
                LogContext.set(threadId = post.vgThreadId, postId = post.vgPostId)
                vgAuthService.leaveThanks(post)
            }
            log.debug("Getting image url and name from ${context.imageEntity.url} using ${context.imageEntity.host}")
            val host = hosts.first { it.isSupported(context.imageEntity.url) }
            val downloadedImage = host.downloadInternal(context)
            log.debug("Resolved name for ${context.imageEntity.url}: ${downloadedImage.name}")
            log.debug("Downloaded image {} to {}", context.imageEntity.url, downloadedImage.path)
            synchronized(context.imageEntity.postEntityId.toString().intern()) {
                val post = dataAccessService.findPostByEntityId(context.imageEntity.postEntityId)
                val downloadDirectory = Path(post.downloadDirectory, post.folderName).pathString
                if (context.imageEntity.downloaded == context.imageEntity.size && context.imageEntity.size > 0) {
                    context.imageEntity.filename = checkImageTypeAndRename(
                        downloadDirectory, downloadedImage, context.imageEntity.index
                    )
                    context.imageEntity.status = Status.FINISHED
                    post.done += 1
                    post.downloaded += context.imageEntity.size
                    dataAccessService.updatePostAndImage(post, context.imageEntity)
                } else {
                    context.imageEntity.status = Status.ERROR
                    Files.deleteIfExists(downloadedImage.path)
                }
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
        val extension = when (downloadedImage.type) {
            ImageMimeType.IMAGE_BMP -> "BMP"
            ImageMimeType.IMAGE_GIF -> "GIF"
            ImageMimeType.IMAGE_JPEG -> "JPG"
            ImageMimeType.IMAGE_PNG -> "PNG"
            ImageMimeType.IMAGE_WEBP -> "WEBP"
            ImageMimeType.IMAGE_SVG -> "SVG"
        }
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
        context.completed = false
        var imagePersistedAsFinished = false
        try {
            context.init()
            if (context.stopped) {
                return
            }
            download()
            imagePersistedAsFinished = context.imageEntity.status == Status.FINISHED
        } finally {
            LogContext.clear()
            context.completed = true
            context.clear()
            if (context.stopped && context.imageEntity.status != Status.FINISHED) {
                context.imageEntity.status = Status.STOPPED
            }
            if (!imagePersistedAsFinished || context.imageEntity.status != Status.FINISHED) {
                dataAccessService.updateImage(context.imageEntity)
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

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false
        val that = other as ImageDownloadRunnable
        return context.imageEntity.id == that.context.imageEntity.id
    }

    override fun hashCode(): Int {
        return Objects.hash(context.imageEntity.id)
    }
}