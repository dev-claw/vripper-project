package me.vripper.services

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.vripper.event.EventBus
import me.vripper.event.SettingsUpdateEvent
import me.vripper.exception.ValidationException
import me.vripper.model.ProxyType
import me.vripper.model.Settings
import me.vripper.model.TriggerAction
import me.vripper.utilities.ApplicationProperties
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import me.vripper.utilities.LoggingConfig
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.PathUtils
import me.vripper.utilities.md5Hex
import java.io.FileWriter
import java.nio.file.*
import kotlin.io.path.readText

class SettingsService(
    private val eventBus: EventBus,
    configDir: Path = VRIPPER_DIR,
    private val portableDir: Path? = ApplicationProperties.PORTABLE_DIR,
) {

    private val log by LoggerDelegate()
    private val configPath = configDir.resolve("config.json")
    private val customProxiesPath = configDir.resolve("proxies.json")
    private val proxies: MutableSet<String> = HashSet()

    private val json = Json {
        encodeDefaults = true
        prettyPrint = true
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    var settings = Settings()

    fun init() {
        loadViperProxies()
        restore()
        LoggingConfig.setLevel(settings.systemSettings.logLevel)
        eventBus.publishEvent(SettingsUpdateEvent(settings))
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun loadViperProxies() {
        try {
            SettingsService::class.java.getResourceAsStream("/proxies.json")?.use {
                val defaultProxies: List<String> = json.decodeFromStream(it)
                val customProxies: List<String> = if (customProxiesPath.toFile()
                        .exists() && Files.isRegularFile(customProxiesPath)
                ) {
                    try {
                        json.decodeFromString(
                            customProxiesPath.readText()
                        )
                    } catch (e: Exception) {
                        log.error("Failed to read custom proxies", e)
                        emptyList()
                    }
                } else {
                    try {
                        FileWriter(customProxiesPath.toFile()).use { fw ->
                            fw.append("[]").append(System.lineSeparator())
                            fw.flush()
                        }
                    } catch (e: Exception) {
                        log.warn(
                            "Unable to create " + customProxiesPath.toFile().absolutePath, e
                        )
                    }
                    emptyList()
                }

                proxies.addAll(defaultProxies)
                proxies.addAll(customProxies)
            }
        } catch (e: Exception) {
            log.error("Failed to load vipergirls proxies list", e)
        }
        proxies.add("https://vipergirls.to")
    }

    fun getProxies(): List<String> {
        return ArrayList(proxies)
    }

    fun newSettings(settings: Settings) {
        check(settings)
        val viperSettings = if (settings.viperSettings.login) {
            if (this.settings.viperSettings.password != settings.viperSettings.password) {
                settings.viperSettings.copy(password = md5Hex(settings.viperSettings.password))
            } else {
                settings.viperSettings
            }
        } else {
            settings.viperSettings.copy(username = "", password = "", thanks = false, login = false)
        }
        this.settings = settings.copy(viperSettings = viperSettings)
        save()
        LoggingConfig.setLevel(this.settings.systemSettings.logLevel)
        eventBus.publishEvent(SettingsUpdateEvent(this@SettingsService.settings))
    }

    private fun restore() {
        try {
            if (configPath.toFile().exists()) {
                val rawSettings = configPath.readText()
                val config = json.parseToJsonElement(rawSettings)
                settings = json.decodeFromString<Settings>(rawSettings)
                    .mapFolders { PathUtils.fromSavedPath(it, portableDir) }
                val viperConfig = config.jsonObject["viperSettings"]?.jsonObject
                if (viperConfig != null && !viperConfig.containsKey("watchThreads")) {
                    settings = settings.copy(
                        viperSettings = settings.viperSettings.copy(
                            watchThreads = settings.viperSettings.watchSubscriptions
                        )
                    )
                }
                val connectionConfig = config.jsonObject["connectionSettings"]?.jsonObject
                if (connectionConfig != null && !connectionConfig.containsKey("proxyHost")) {
                    val legacyHost = connectionConfig["socks5ProxyHost"]?.jsonPrimitive?.contentOrNull
                    val legacyPort = connectionConfig["socks5ProxyPort"]?.jsonPrimitive?.intOrNull
                    if (legacyHost != null || legacyPort != null) {
                        val host = legacyHost?.trim().orEmpty()
                        settings = settings.copy(
                            connectionSettings = settings.connectionSettings.copy(
                                proxyType = if (host.isNotBlank()) ProxyType.SOCKS5 else ProxyType.NONE,
                                proxyHost = host,
                                proxyPort = legacyPort ?: settings.connectionSettings.proxyPort,
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            log.error("Failed to restore user settings", e)
            settings = Settings()
        }
        if (!proxies.contains(settings.viperSettings.host)) {
            val viperSetting = settings.viperSettings.copy(host = "https://vipergirls.to")
            settings = settings.copy(viperSettings = viperSetting)
        }
        try {
            check(settings)
        } catch (e: ValidationException) {
            log.error("Your settings are invalid, using default settings", e)
            settings = Settings()
        }
        save()
    }

    private fun Settings.mapFolders(transform: (String) -> String): Settings = copy(
        downloadSettings = downloadSettings.copy(downloadPath = transform(downloadSettings.downloadPath)),
        systemSettings = systemSettings.copy(tempPath = transform(systemSettings.tempPath)),
    )

    private fun save() {
        try {
            Files.writeString(
                configPath,
                json.encodeToString(settings.mapFolders { PathUtils.toSavedPath(it, portableDir) }),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.SYNC
            )
        } catch (e: Exception) {
            log.error("Failed to store user settings", e)
        }
    }

    @Throws(ValidationException::class)
    fun check(settings: Settings) {
        val path: Path = try {
            Paths.get(settings.downloadSettings.downloadPath)
        } catch (_: InvalidPathException) {
            throw ValidationException(
                String.format(
                    "%s is invalid", settings.downloadSettings.downloadPath
                )
            )
        }
        if (!Files.exists(path)) {
            throw ValidationException(
                String.format(
                    "%s does not exist", settings.downloadSettings.downloadPath
                )
            )
        } else if (!Files.isDirectory(path)) {
            throw ValidationException(
                String.format(
                    "%s is not a directory", settings.downloadSettings.downloadPath
                )
            )
        }

        if (settings.downloadSettings.autoQueueThreshold < 0) {
            throw ValidationException("Invalid auto queue settings, value must be a positive integer")
        }

        if (settings.connectionSettings.maxGlobalConcurrent < 0 || settings.connectionSettings.maxGlobalConcurrent > 24) {
            throw ValidationException(
                "Invalid max global concurrent download settings, values must be in [0,24]"
            )
        }
        if (settings.connectionSettings.maxConcurrentPerHost < 1 || settings.connectionSettings.maxConcurrentPerHost > 4) {
            throw ValidationException("Invalid max concurrent download settings, values must be in [1,4]")
        }
        if (settings.connectionSettings.timeout < 1 || settings.connectionSettings.timeout > 300) {
            throw ValidationException(
                "Invalid connection timeout settings, values must be in [1,300]"
            )
        }
        if (settings.connectionSettings.maxAttempts < 1 || settings.connectionSettings.maxAttempts > 10) {
            throw ValidationException("Invalid maximum attempts settings, values must be in [1,10]")
        }
        if (settings.connectionSettings.proxyType != ProxyType.NONE) {
            if (settings.connectionSettings.proxyHost.isBlank()) {
                throw ValidationException("Proxy host must not be empty when a proxy type is selected")
            }
            if (settings.connectionSettings.proxyHost.contains("://")) {
                throw ValidationException("Proxy host must not include a scheme, select the proxy type instead")
            }
            if (settings.connectionSettings.proxyPort !in 1..65535) {
                throw ValidationException("Invalid proxy port settings, values must be in [1,65535]")
            }
        }
        if (settings.systemSettings.maxEventLog < 10 || settings.systemSettings.maxEventLog > 10000) {
            throw ValidationException(
                "Invalid maximum event log record settings, values must be in [100,10000]"
            )
        }
        if (settings.systemSettings.clipboardPollingRate < 500) {
            throw ValidationException(
                "Invalid clipboard monitoring polling rate settings, values must be >= 500"
            )
        }

        if (settings.viperSettings.requestLimit < 1 || settings.viperSettings.requestLimit > 5) {
            throw ValidationException(
                "Invalid request rate limit, values must be in [1,5]"
            )
        }

        if ((settings.viperSettings.watchSubscriptions || settings.viperSettings.watchThreads) &&
            (settings.viperSettings.watchIntervalMinutes !in 5..1440)
        ) {
            throw ValidationException(
                "Invalid watcher interval, values must be in [5,1440] minutes"
            )
        }

        val automation = settings.automationSettings
        if (automation.enabled) {
            if (automation.action == TriggerAction.MOVE && automation.moveDestination.isBlank()) {
                throw ValidationException("Automation move destination must not be empty")
            }
            if (automation.action == TriggerAction.WEBHOOK) {
                if (automation.webhookUrl.isBlank()) {
                    throw ValidationException("Automation webhook URL must not be empty")
                }
                try {
                    java.net.URI.create(automation.webhookUrl)
                } catch (_: IllegalArgumentException) {
                    throw ValidationException("Automation webhook URL is invalid")
                }
            }
            if (automation.action == TriggerAction.SCRIPT) {
                if (automation.scriptPath.isBlank()) {
                    throw ValidationException("Automation script path must not be empty")
                }
                val scriptPath = try {
                    Paths.get(automation.scriptPath)
                } catch (_: InvalidPathException) {
                    throw ValidationException("Automation script path is invalid")
                }
                if (!Files.isRegularFile(scriptPath)) {
                    throw ValidationException("Automation script does not exist: ${automation.scriptPath}")
                }
            }
            if (automation.requiredCustomFields.any { it.isBlank() }) {
                throw ValidationException("Automation custom field names must not be empty")
            }
        }
    }
}