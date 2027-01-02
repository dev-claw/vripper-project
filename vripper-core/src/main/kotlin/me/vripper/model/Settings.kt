package me.vripper.model

import kotlinx.serialization.Serializable
import me.vripper.entities.PostProcessingAction
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import java.nio.file.Files
import kotlin.io.path.pathString

enum class HostName {
    IMX
}

enum class HostSettingKey(val type: SettingType) {
    TRY_TO_FETCH_ORIGINAL_FILENAME(SettingType.BOOLEAN)
}

enum class SettingType {
    STRING, BOOLEAN, INT
}

@Serializable
data class Settings(
    val connectionSettings: ConnectionSettings = ConnectionSettings(),
    val downloadSettings: DownloadSettings = DownloadSettings(),
    val viperSettings: ViperSettings = ViperSettings(),
    val systemSettings: SystemSettings = SystemSettings(),
    val hostSettings: Map<HostName, Map<HostSettingKey, String>> = mapOf(
        HostName.IMX to mapOf(HostSettingKey.TRY_TO_FETCH_ORIGINAL_FILENAME to "false")
    ),
    val automationSettings: AutomationSettings = AutomationSettings()
)

@Serializable
data class ViperSettings(
    val login: Boolean = false,
    val username: String = "",
    val password: String = "",
    val thanks: Boolean = false,
    val host: String = "https://vipergirls.to",
    val requestLimit: Long = 2,
    val fetchMetadata: Boolean = false,
    val watchSubscriptions: Boolean = false,
    val watchIntervalMinutes: Int = 15,
    val watchThreads: Boolean = false,
    /** Percentage of a post's images that must be downloaded before thanks are sent. 0 sends them right away. */
    val thanksThreshold: Int = 0,
)

@Serializable
data class DownloadSettings(
    val downloadPath: String = VRIPPER_DIR.resolve("downloads").also { Files.createDirectories(it) }.pathString,
    val autoStart: Boolean = true,
    val autoQueueThreshold: Int = 1,
    val forceOrder: Boolean = false,
    val forumSubDirectory: Boolean = false,
    val siteSubDirectory: Boolean = false,
    val threadSubLocation: Boolean = false,
    val clearCompleted: Boolean = false,
    val appendPostId: Boolean = false,
    val lowercaseExtensions: Boolean = false
)

@Serializable
data class ConnectionSettings(
    val maxConcurrentPerHost: Int = 2,
    val maxGlobalConcurrent: Int = 0,
    val timeout: Int = 30,
    val maxAttempts: Int = 3,
    val proxyType: ProxyType = ProxyType.NONE,
    val proxyHost: String = "",
    val proxyPort: Int = 1080,
)

@Serializable
enum class ProxyType {
    NONE, SOCKS5, HTTP, HTTPS
}

@Serializable
enum class LogLevel {
    TRACE, DEBUG, INFO, WARN, ERROR, OFF
}

@Serializable
data class SystemSettings(
    val tempPath: String = VRIPPER_DIR.resolve("temp").also { Files.createDirectories(it) }.pathString,
    val enableClipboardMonitoring: Boolean = false,
    val clipboardPollingRate: Int = 500,
    val maxEventLog: Int = 1_000,
    val logLevel: LogLevel = LogLevel.INFO,
)

@Serializable
data class AutomationSettings(
    val enabled: Boolean = false,
    val mode: AutomationMode = AutomationMode.REVIEW,
    val compress: Boolean = false,
    val action: TriggerAction = TriggerAction.NONE,
    val moveDestination: String = "",
    val moveOverride: Boolean = false,
    val webhookUrl: String = "",
    val webhookMethod: WebhookMethod = WebhookMethod.POST,
    val webhookPayload: String = "",
    val scriptPath: String = "",
    val scriptArguments: String = "",
    val requiredCustomFields: List<String> = emptyList(),
) {
    fun isActive(): Boolean = enabled && action != TriggerAction.NONE

    fun hasPostProcessing(): Boolean = compress

    fun postProcessingAction(): PostProcessingAction =
        if (compress) PostProcessingAction.COMPRESS else PostProcessingAction.NONE
}

enum class AutomationMode {
    AUTO, REVIEW
}

enum class TriggerAction {
    NONE, MOVE, WEBHOOK, SCRIPT
}

enum class WebhookMethod {
    GET, POST
}

