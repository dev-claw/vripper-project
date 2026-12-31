package me.vripper.services

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import me.vripper.event.EventBus
import me.vripper.event.SettingsUpdateEvent
import me.vripper.model.ConnectionSettings
import me.vripper.model.DownloadSettings
import me.vripper.model.ProxyType
import me.vripper.model.Settings
import me.vripper.model.SystemSettings
import me.vripper.model.ViperSettings
import me.vripper.utilities.md5Hex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

class SettingsServiceTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `init creates proxies file and restores defaults`() {
        val service = SettingsService(EventBus, tempDir)

        service.init()

        val proxies = service.getProxies()
        assertTrue(proxies.contains("https://vipergirls.to"))
        assertTrue(proxies.contains("https://viper.to"))
        assertTrue(Files.exists(tempDir.resolve("proxies.json")))
        assertEquals("[]", Files.readString(tempDir.resolve("proxies.json")).trim())
        assertTrue(Files.exists(tempDir.resolve("config.json")))
        assertEquals("https://vipergirls.to", service.settings.viperSettings.host)
    }

    @Test
    fun `init reads custom proxies and tolerates corrupt custom proxies`() {
        Files.writeString(tempDir.resolve("proxies.json"), """["https://custom.proxy"]""")
        val service = SettingsService(EventBus, tempDir)

        service.init()

        assertTrue(service.getProxies().contains("https://custom.proxy"))

        Files.writeString(tempDir.resolve("proxies.json"), "{not json")
        val fallback = SettingsService(EventBus, tempDir)
        fallback.init()
        assertTrue(fallback.getProxies().contains("https://vipergirls.to"))
        assertFalse(fallback.getProxies().contains("https://custom.proxy"))
    }

    @Test
    fun `restore migrates legacy watchThreads and socks5 proxy settings`() {
        Files.writeString(
            tempDir.resolve("config.json"),
            """
            {
              "viperSettings": {"watchSubscriptions": true},
              "connectionSettings": {
                "socks5ProxyHost": " 127.0.0.1 ",
                "socks5ProxyPort": 1088
              }
            }
            """.trimIndent(),
        )
        val service = SettingsService(EventBus, tempDir)

        service.init()

        assertTrue(service.settings.viperSettings.watchThreads)
        assertEquals(ProxyType.SOCKS5, service.settings.connectionSettings.proxyType)
        assertEquals("127.0.0.1", service.settings.connectionSettings.proxyHost)
        assertEquals(1088, service.settings.connectionSettings.proxyPort)
    }

    @Test
    fun `restore maps blank legacy socks5 host to no proxy`() {
        Files.writeString(
            tempDir.resolve("config.json"),
            """
            {
              "connectionSettings": {
                "socks5ProxyHost": "  ",
                "socks5ProxyPort": 1088
              }
            }
            """.trimIndent(),
        )
        val service = SettingsService(EventBus, tempDir)

        service.init()

        assertEquals(ProxyType.NONE, service.settings.connectionSettings.proxyType)
        assertEquals("", service.settings.connectionSettings.proxyHost)
        assertEquals(1088, service.settings.connectionSettings.proxyPort)
    }

    @Test
    fun `restore replaces unknown viper host and invalid config falls back to defaults`() {
        Files.writeString(
            tempDir.resolve("config.json"),
            """{"viperSettings":{"host":"https://not-a-proxy.example"}}""",
        )
        val service = SettingsService(EventBus, tempDir)
        service.init()
        assertEquals("https://vipergirls.to", service.settings.viperSettings.host)

        Files.writeString(tempDir.resolve("config.json"), "{broken")
        val corrupt = SettingsService(EventBus, tempDir)
        corrupt.init()
        assertEquals(Settings().viperSettings, corrupt.settings.viperSettings)

        Files.writeString(
            tempDir.resolve("config.json"),
            """{"downloadSettings":{"downloadPath":"${tempDir.resolve("missing")}"}}""",
        )
        val invalid = SettingsService(EventBus, tempDir)
        invalid.init()
        assertEquals("https://vipergirls.to", invalid.settings.viperSettings.host)
        assertTrue(Files.isDirectory(Path.of(invalid.settings.downloadSettings.downloadPath)))
    }

    @Test
    fun `folders inside the portable app follow it to another location`() {
        val before = Files.createDirectories(tempDir.resolve("before"))
        val after = Files.createDirectories(tempDir.resolve("after"))
        val elsewhere = Files.createDirectories(tempDir.resolve("elsewhere"))
        listOf(before, after).forEach { Files.createDirectories(it.resolve("vripper/downloads")) }
        val service = SettingsService(EventBus, before, before)
        service.init()
        service.newSettings(
            Settings(
                downloadSettings = DownloadSettings(downloadPath = before.resolve("vripper/downloads").toString()),
                systemSettings = SystemSettings(tempPath = elsewhere.toString()),
            )
        )
        assertEquals(before.resolve("vripper/downloads").toString(), service.settings.downloadSettings.downloadPath)

        Files.copy(before.resolve("config.json"), after.resolve("config.json"))
        val moved = SettingsService(EventBus, after, after)
        moved.init()

        assertEquals(after.resolve("vripper/downloads").toString(), moved.settings.downloadSettings.downloadPath)
        assertEquals(elsewhere.toString(), moved.settings.systemSettings.tempPath)
    }

    @Test
    fun `newSettings hashes changed passwords without rehashing and clears credentials when disabled`() {
        val service = SettingsService(EventBus, tempDir)
        val received = CopyOnWriteArrayList<Settings>()
        val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.events.collect { event ->
                if (event is SettingsUpdateEvent) received.add(event.settings)
            }
        }
        try {
            val base = Settings(
                downloadSettings = DownloadSettings(downloadPath = tempDir.toString()),
                viperSettings = ViperSettings(
                    login = true,
                    username = "user",
                    password = "secret",
                    thanks = true,
                    watchThreads = true,
                    watchIntervalMinutes = 15,
                ),
            )
            service.newSettings(base)

            assertEquals(md5Hex("secret"), service.settings.viperSettings.password)
            assertEquals("user", service.settings.viperSettings.username)
            assertEquals(1, received.size)
            assertEquals(service.settings, received.last())

            val samePassword = service.settings.copy(
                viperSettings = service.settings.viperSettings.copy(username = "other"),
            )
            service.newSettings(samePassword)
            assertEquals(md5Hex("secret"), service.settings.viperSettings.password)
            assertEquals("other", service.settings.viperSettings.username)

            service.newSettings(
                service.settings.copy(
                    viperSettings = service.settings.viperSettings.copy(login = false),
                ),
            )
            assertEquals("", service.settings.viperSettings.username)
            assertEquals("", service.settings.viperSettings.password)
            assertFalse(service.settings.viperSettings.thanks)
            assertFalse(service.settings.viperSettings.login)
            assertTrue(Files.readString(tempDir.resolve("config.json")).contains("\"login\": false"))
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `unwritable config directory is handled gracefully`() {
        val notADirectory = Files.writeString(tempDir.resolve("file"), "x")
        val service = SettingsService(EventBus, notADirectory)

        service.init()
        service.newSettings(
            service.settings.copy(
                downloadSettings = DownloadSettings(downloadPath = tempDir.toString()),
            ),
        )

        assertEquals(tempDir.toString(), service.settings.downloadSettings.downloadPath)
    }
}
