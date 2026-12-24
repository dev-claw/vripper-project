package me.vripper.services.download

import me.vripper.entities.ImageEntity
import me.vripper.entities.PostEntity
import me.vripper.exception.HostException
import me.vripper.host.DownloadedImage
import me.vripper.host.ImageMimeType
import me.vripper.model.DownloadSettings
import me.vripper.model.Settings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.nio.file.Path

class ImageDownloadRunnableTest {

    @TempDir
    lateinit var tempDir: Path

    @BeforeEach
    fun setUp() {
        startKoin { modules(module {}) }
    }

    @AfterEach
    fun tearDown() {
        stopKoin()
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

    private fun runnable(settings: Settings = Settings()) = ImageDownloadRunnable(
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
    )

    private fun rename(runnable: ImageDownloadRunnable, downloadDirectory: Path, stagingPath: Path): String {
        val method = ImageDownloadRunnable::class.java.getDeclaredMethod(
            "checkImageTypeAndRename",
            String::class.java,
            DownloadedImage::class.java,
            Int::class.javaPrimitiveType!!,
        ).apply { isAccessible = true }
        return method.invoke(
            runnable,
            downloadDirectory.toString(),
            DownloadedImage("image.jpg", stagingPath, ImageMimeType.IMAGE_JPEG),
            0,
        ) as String
    }
}