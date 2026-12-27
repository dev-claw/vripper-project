package me.vripper.utilities

import me.vripper.model.DownloadSettings
import me.vripper.model.Settings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class PathUtilsHelpersTest {

    @Test
    fun `builds download paths from configured subdirectories`(@TempDir tempDir: Path) {
        val base = tempDir.resolve("downloads")
        val settings = Settings(
            downloadSettings = DownloadSettings(
                downloadPath = base.toString(),
                forumSubDirectory = true,
                siteSubDirectory = true,
                threadSubLocation = true,
            ),
        )

        assertEquals(
            base.resolve("Forum").resolve("prefix").resolve("Thread"),
            PathUtils.calculateDownloadPath("Forum", "prefix", "Thread", settings),
        )
        assertEquals(
            base.resolve("Forum"),
            PathUtils.calculateDownloadPath("Forum", "", "", settings),
        )
        assertEquals(
            base,
            PathUtils.calculateDownloadPath("Forum", "prefix", "Thread", Settings(
                downloadSettings = DownloadSettings(downloadPath = base.toString()),
            )),
        )
        assertEquals(
            base,
            PathUtils.calculateDownloadPath("", "", "", settings),
        )
    }

    @Test
    fun `extracts only supported image extensions`() {
        assertEquals("JPG", PathUtils.getExtension("image.JPG"))
        assertEquals("png", PathUtils.getExtension("image.png"))
        assertEquals("", PathUtils.getExtension("image.txt"))
        assertEquals("", PathUtils.getExtension("image"))
        assertEquals("", PathUtils.getExtension(""))
    }

    @Test
    fun `strips the last extension from file names`() {
        assertEquals("image", PathUtils.getFileNameWithoutExtension("image.jpg"))
        assertEquals("image", PathUtils.getFileNameWithoutExtension("image"))
        assertEquals("archive.tar", PathUtils.getFileNameWithoutExtension("archive.tar.gz"))
    }
}
