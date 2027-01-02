package me.vripper.services

import me.vripper.event.EventBus
import me.vripper.exception.ValidationException
import me.vripper.model.AutomationSettings
import me.vripper.model.ConnectionSettings
import me.vripper.model.DownloadSettings
import me.vripper.model.ProxyType
import me.vripper.model.Settings
import me.vripper.model.SystemSettings
import me.vripper.model.TriggerAction
import me.vripper.model.ViperSettings
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SettingsValidationTest {

    @TempDir
    lateinit var tempDir: Path

    private val service = SettingsService(EventBus)

    @Test
    fun `accepts valid default settings`() {
        assertDoesNotThrow { service.check(settings()) }
    }

    @Test
    fun `validates download path`() {
        assertValidationError("does not exist") {
            settings(download = DownloadSettings(downloadPath = tempDir.resolve("missing").toString()))
        }
        val file = Files.writeString(tempDir.resolve("file.txt"), "x")
        assertValidationError("directory") {
            settings(download = DownloadSettings(downloadPath = file.toString()))
        }
        assertValidationError("invalid") {
            settings(download = DownloadSettings(downloadPath = "bad\u0000path"))
        }
    }

    @Test
    fun `validates download concurrency and timeout settings`() {
        assertValidationError("auto queue") {
            settings(download = DownloadSettings(downloadPath = tempDir.toString(), autoQueueThreshold = -1))
        }
        assertValidationError("max global") {
            settings(connection = ConnectionSettings(maxGlobalConcurrent = -1))
        }
        assertValidationError("max global") {
            settings(connection = ConnectionSettings(maxGlobalConcurrent = 25))
        }
        assertValidationError("max concurrent") {
            settings(connection = ConnectionSettings(maxConcurrentPerHost = 0))
        }
        assertValidationError("max concurrent") {
            settings(connection = ConnectionSettings(maxConcurrentPerHost = 5))
        }
        assertValidationError("timeout") {
            settings(connection = ConnectionSettings(timeout = 0))
        }
        assertValidationError("timeout") {
            settings(connection = ConnectionSettings(timeout = 301))
        }
        assertValidationError("attempts") {
            settings(connection = ConnectionSettings(maxAttempts = 0))
        }
        assertValidationError("attempts") {
            settings(connection = ConnectionSettings(maxAttempts = 11))
        }
    }

    @Test
    fun `validates proxy settings`() {
        assertValidationError("Proxy host") {
            settings(connection = ConnectionSettings(proxyType = ProxyType.HTTP, proxyHost = ""))
        }
        assertValidationError("scheme") {
            settings(connection = ConnectionSettings(proxyType = ProxyType.SOCKS5, proxyHost = "http://proxy"))
        }
        assertValidationError("port") {
            settings(connection = ConnectionSettings(proxyType = ProxyType.HTTP, proxyHost = "127.0.0.1", proxyPort = 0))
        }
        assertValidationError("port") {
            settings(connection = ConnectionSettings(proxyType = ProxyType.HTTPS, proxyHost = "127.0.0.1", proxyPort = 65536))
        }
        assertDoesNotThrow {
            service.check(
                settings(
                    connection = ConnectionSettings(
                        proxyType = ProxyType.HTTP,
                        proxyHost = "127.0.0.1",
                        proxyPort = 8080,
                    ),
                ),
            )
        }
    }

    @Test
    fun `validates system and viper settings`() {
        assertValidationError("event log") {
            settings(system = SystemSettings(maxEventLog = 9))
        }
        assertValidationError("event log") {
            settings(system = SystemSettings(maxEventLog = 10_001))
        }
        assertValidationError("polling") {
            settings(system = SystemSettings(clipboardPollingRate = 499))
        }
        assertValidationError("rate limit") {
            settings(viper = ViperSettings(requestLimit = 0))
        }
        assertValidationError("rate limit") {
            settings(viper = ViperSettings(requestLimit = 6))
        }
        assertValidationError("likes percentage") {
            settings(viper = ViperSettings(thanksThreshold = -1))
        }
        assertValidationError("likes percentage") {
            settings(viper = ViperSettings(thanksThreshold = 101))
        }
        assertValidationError("interval") {
            settings(viper = ViperSettings(watchSubscriptions = true, watchIntervalMinutes = 4))
        }
        assertValidationError("interval") {
            settings(viper = ViperSettings(watchThreads = true, watchIntervalMinutes = 1441))
        }
        assertDoesNotThrow {
            service.check(
                settings(
                    viper = ViperSettings(
                        watchSubscriptions = true,
                        watchThreads = true,
                        watchIntervalMinutes = 1440,
                    ),
                ),
            )
        }
    }

    @Test
    fun `validates automation settings only when enabled`() {
        assertDoesNotThrow {
            service.check(settings(automation = AutomationSettings(enabled = false, action = TriggerAction.MOVE)))
        }
        assertValidationError("move destination") {
            settings(automation = AutomationSettings(enabled = true, action = TriggerAction.MOVE))
        }
        assertDoesNotThrow {
            service.check(
                settings(
                    automation = AutomationSettings(
                        enabled = true,
                        action = TriggerAction.MOVE,
                        moveDestination = tempDir.toString(),
                    ),
                ),
            )
        }
        assertValidationError("webhook") {
            settings(automation = AutomationSettings(enabled = true, action = TriggerAction.WEBHOOK))
        }
        assertValidationError("webhook") {
            settings(
                automation = AutomationSettings(
                    enabled = true,
                    action = TriggerAction.WEBHOOK,
                    webhookUrl = "http://exa mple.com",
                ),
            )
        }
        assertDoesNotThrow {
            service.check(
                settings(
                    automation = AutomationSettings(
                        enabled = true,
                        action = TriggerAction.WEBHOOK,
                        webhookUrl = "https://example.com/hook",
                    ),
                ),
            )
        }
        assertValidationError("script") {
            settings(
                automation = AutomationSettings(
                    enabled = true,
                    action = TriggerAction.SCRIPT,
                    scriptPath = "bad\u0000path",
                ),
            )
        }
        assertValidationError("script") {
            settings(automation = AutomationSettings(enabled = true, action = TriggerAction.SCRIPT))
        }
        assertValidationError("script") {
            settings(
                automation = AutomationSettings(
                    enabled = true,
                    action = TriggerAction.SCRIPT,
                    scriptPath = tempDir.resolve("missing.sh").toString(),
                ),
            )
        }
        val script = Files.writeString(tempDir.resolve("script.sh"), "echo hi")
        assertValidationError("custom field") {
            settings(
                automation = AutomationSettings(
                    enabled = true,
                    action = TriggerAction.SCRIPT,
                    scriptPath = script.toString(),
                    requiredCustomFields = listOf(" "),
                ),
            )
        }
        assertDoesNotThrow {
            service.check(
                settings(
                    automation = AutomationSettings(
                        enabled = true,
                        action = TriggerAction.SCRIPT,
                        scriptPath = script.toString(),
                        requiredCustomFields = listOf("approved"),
                    ),
                ),
            )
        }
    }

    private fun assertValidationError(expectedMessagePart: String, build: () -> Settings) {
        val error = assertThrows(ValidationException::class.java) {
            service.check(build())
        }
        assertTrue(
            error.message.orEmpty().contains(expectedMessagePart, ignoreCase = true),
            "Expected '${error.message}' to contain '$expectedMessagePart'",
        )
    }

    private fun settings(
        download: DownloadSettings = DownloadSettings(downloadPath = tempDir.toString()),
        connection: ConnectionSettings = ConnectionSettings(),
        viper: ViperSettings = ViperSettings(),
        system: SystemSettings = SystemSettings(),
        automation: AutomationSettings = AutomationSettings(),
    ): Settings = Settings(
        downloadSettings = download,
        connectionSettings = connection,
        viperSettings = viper,
        systemSettings = system,
        automationSettings = automation,
    )
}
