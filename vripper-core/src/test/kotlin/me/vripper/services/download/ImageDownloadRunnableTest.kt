package me.vripper.services.download

import kotlinx.coroutines.awaitCancellation
import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.entities.Status
import me.vripper.exception.DownloadException
import me.vripper.exception.HostException
import me.vripper.host.DownloadedImage
import me.vripper.host.Host
import me.vripper.host.HostRegistry
import me.vripper.host.ImageMimeType
import me.vripper.model.DownloadSettings
import me.vripper.model.Settings
import me.vripper.services.HTTPService
import me.vripper.utilities.ApplicationProperties
import org.apache.hc.client5.http.classic.methods.HttpGet
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.nio.file.Path
import java.util.*

class ImageDownloadRunnableTest {

    @TempDir
    lateinit var tempDir: Path

    @BeforeEach
    fun setUp() {
        startKoin { modules(module {}) }
    }

    @AfterEach
    fun tearDown() {
        runCatching { stopKoin() }
        HTTPService.cookieStore.clear()
    }

    @Test
    fun `failed final move deletes the staging file`() {
        val downloadDirectory = Files.createDirectory(tempDir.resolve("download"))
        val conflictingDirectory = Files.createDirectory(downloadDirectory.resolve("image.JPG"))
        Files.write(conflictingDirectory.resolve("existing"), byteArrayOf(1))
        val stagingPath = Files.write(tempDir.resolve("staging"), "payload".toByteArray())
        val runnable = runnable()

        val failure = assertThrows(InvocationTargetException::class.java) {
            rename(runnable, downloadDirectory, stagingPath)
        }

        assertTrue(failure.cause is HostException)
        assertFalse(Files.exists(stagingPath))
    }

    @Test
    fun `final move replaces an existing image`() {
        val downloadDirectory = Files.createDirectory(tempDir.resolve("download"))
        val destination = Files.write(downloadDirectory.resolve("image.JPG"), "old".toByteArray())
        val stagingPath = Files.write(tempDir.resolve("staging"), "new".toByteArray())
        val runnable = runnable()

        val filename = rename(runnable, downloadDirectory, stagingPath)

        assertEquals("image.JPG", filename)
        assertEquals("new", Files.readString(destination))
        assertFalse(Files.exists(stagingPath))
    }

    @Test
    fun `uses lowercase extension when configured`() {
        val downloadDirectory = Files.createDirectory(tempDir.resolve("download"))
        val stagingPath = Files.write(tempDir.resolve("staging"), "payload".toByteArray())
        val runnable = runnable(Settings(downloadSettings = DownloadSettings(lowercaseExtensions = true)))

        val filename = rename(runnable, downloadDirectory, stagingPath)

        assertEquals("image.jpg", filename)
    }

    @Test
    fun `context loads cookie files and clears coroutine resources`() {
        val cookiesDir = ApplicationProperties.VRIPPER_DIR
        val cookieName = "test-cookie-${UUID.randomUUID()}"
        val cookieFile = cookiesDir.resolve("cookies-${UUID.randomUUID()}.txt")
        Files.writeString(
            cookieFile,
            buildString {
                appendLine("# comment")
                appendLine()
                appendLine(".example.com\tTRUE\t/\tFALSE\t4102444800\t$cookieName\tfirst")
                appendLine(".example.com\tTRUE\t/\tTRUE\t4102444800\t$cookieName\tsecond")
            },
        )
        HTTPService.cookieStore.clear()
        try {
            val runnable = runnable()
            val context = runnable.context
            assertThrows(IllegalStateException::class.java) {
                context.launchCoroutine { }
            }

            context.init()
            val loaded = HTTPService.cookieStore.cookies.filter { it.name == cookieName }
            assertEquals(1, loaded.size)
            assertEquals("first", loaded.single().value)

            val job = context.launchCoroutine { awaitCancellation() }
            val request = HttpGet("http://127.0.0.1/never-requested")
            context.requests.add(request)
            context.clear()
            context.clear()

            assertTrue(job.isCancelled)
            assertTrue(context.requests.isEmpty())
            assertThrows(IllegalStateException::class.java) {
                context.launchCoroutine { }
            }
        } finally {
            Files.deleteIfExists(cookieFile)
            HTTPService.cookieStore.clear()
        }
    }

    @Test
    fun `download reports failure when no host registry is available`() {
        stopKoin()
        val runnable = runnable()

        val error = assertThrows(DownloadException::class.java) {
            runnable.run()
        }

        assertTrue(error.cause?.message?.contains("No host registry") == true)
        assertEquals(Status.ERROR, runnable.context.imageEntity.status)
    }

    @Test
    fun `download deletes staging file and marks error when progress is incomplete`() {
        val staging = Files.createTempFile(tempDir, "staging", ".tmp")
        Files.writeString(staging, "payload")
        val host = object : Host("fake", listOf("example.com"), 1) {
            override fun resolve(context: ImageDownloadRunnable.Context): Pair<String, String> =
                error("unused")

            override fun downloadInternal(context: ImageDownloadRunnable.Context): DownloadedImage =
                DownloadedImage("image.jpg", staging, ImageMimeType.IMAGE_JPEG)
        }
        val runnable = runnable(hostRegistry = HostRegistry(listOf(host)))

        runnable.run()

        assertEquals(Status.ERROR, runnable.context.imageEntity.status)
        assertFalse(Files.exists(staging))
    }

    @Test
    fun `finalization resolves the current post folder so a completed rename is not split`() {
        val oldFolder = Files.createDirectory(tempDir.resolve("folder"))
        val newFolder = Files.createDirectory(tempDir.resolve("renamed"))
        val staging = Files.createTempFile(tempDir, "staging", ".tmp")
        Files.writeString(staging, "payload")
        val host = object : Host("fake", listOf("example.com"), 1) {
            override fun resolve(context: ImageDownloadRunnable.Context): Pair<String, String> =
                error("unused")

            override fun downloadInternal(context: ImageDownloadRunnable.Context): DownloadedImage {
                context.updateSize(7)
                context.imageEntity.downloaded = 7
                return DownloadedImage("image.jpg", staging, ImageMimeType.IMAGE_JPEG)
            }
        }
        val currentPost = PostEntity(
            id = 1,
            postTitle = "post",
            threadTitle = "thread",
            forum = "forum",
            url = "https://example.com/thread/1",
            token = "token",
            vgPostId = 1,
            vgThreadId = 1,
            total = 1,
            hosts = setOf("1"),
            downloadDirectory = tempDir.toString(),
            folderName = "renamed",
        )
        val runnable = runnable(hostRegistry = HostRegistry(listOf(host)), resolvePost = { currentPost })

        runnable.run()

        assertEquals(Status.FINISHED, runnable.context.imageEntity.status)
        assertEquals("image.JPG", runnable.context.imageEntity.filename)
        assertTrue(Files.exists(newFolder.resolve("image.JPG")))
        assertTrue(Files.list(oldFolder).use { it.count() == 0L })
    }

    @Test
    fun `run exits without downloading when stopped during init and force order prefixes names`() {
        val stoppedRunnable = runnable()
        stoppedRunnable.markStopped()
        stoppedRunnable.run()
        assertEquals(Status.STOPPED, stoppedRunnable.context.imageEntity.status)

        val downloadDirectory = Files.createDirectory(tempDir.resolve("download-order"))
        val stagingPath = Files.write(tempDir.resolve("staging-order"), "payload".toByteArray())
        val runnable = runnable(
            Settings(downloadSettings = DownloadSettings(forceOrder = true, lowercaseExtensions = true))
        )

        val filename = rename(
            runnable,
            downloadDirectory,
            stagingPath,
            DownloadedImage("noext", stagingPath, ImageMimeType.IMAGE_JPEG),
        )

        assertEquals("001_noext.jpg", filename)
    }

    private fun runnable(
        settings: Settings = Settings(),
        hostRegistry: HostRegistry? = null,
        resolvePost: ((Long) -> PostEntity?)? = null,
    ) = ImageDownloadRunnable(
        DownloadTask(
            image = ImageEntity(
                url = "https://example.com/image.jpg",
                thumbUrl = "https://example.com/image-thumb.jpg",
                host = 1,
                index = 0,
                postEntityId = 1,
            ),
            post = PostEntity(
                postTitle = "post",
                threadTitle = "thread",
                forum = "forum",
                url = "https://example.com/thread/1",
                token = "token",
                vgPostId = 1,
                vgThreadId = 1,
                total = 1,
                hosts = setOf("1"),
                downloadDirectory = tempDir.toString(),
                folderName = "folder",
            ),
            settings = settings,
            generation = 1L,
        ),
        object : ImageDownloadReporter {
            override fun onSize(image: ImageEntity) = Unit
            override fun onProgress(image: ImageEntity) = Unit
            override fun onFinished(image: ImageEntity) = Unit
        },
        hostRegistry = hostRegistry,
        resolvePost = resolvePost,
    )

    private fun rename(
        runnable: ImageDownloadRunnable,
        downloadDirectory: Path,
        stagingPath: Path,
        downloadedImage: DownloadedImage = DownloadedImage("image.jpg", stagingPath, ImageMimeType.IMAGE_JPEG),
        index: Int = 0,
    ): String {
        val method = ImageDownloadRunnable::class.java.getDeclaredMethod(
            "checkImageTypeAndRename",
            String::class.java,
            DownloadedImage::class.java,
            Int::class.javaPrimitiveType!!,
        ).apply { isAccessible = true }
        return method.invoke(
            runnable,
            downloadDirectory.toString(),
            downloadedImage,
            index,
        ) as String
    }
}