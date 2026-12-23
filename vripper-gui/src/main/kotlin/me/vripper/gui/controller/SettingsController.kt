package me.vripper.gui.controller

import me.vripper.gui.model.settings.*
import me.vripper.gui.utils.AppEndpointManager
import me.vripper.gui.utils.GuiErrorReporter
import me.vripper.model.*
import me.vripper.gui.fx.Controller

class SettingsController : Controller() {

    suspend fun findDownloadSettings(): DownloadSettings {
        return GuiErrorReporter.call("settings.download") {
            AppEndpointManager.currentAppEndpointService().getSettings().downloadSettings
        }.getOrDefault(
            DownloadSettings()
        )
    }

    suspend fun findConnectionSettings(): ConnectionSettings {
        return GuiErrorReporter.call("settings.connection") {
            AppEndpointManager.currentAppEndpointService().getSettings().connectionSettings
        }.getOrDefault(ConnectionSettings())
    }

    suspend fun findViperGirlsSettings(): ViperSettings {
        return GuiErrorReporter.call("settings.viper") {
            AppEndpointManager.currentAppEndpointService().getSettings().viperSettings
        }.getOrDefault(ViperSettings())
    }

    suspend fun findSystemSettings(): SystemSettings {
        return GuiErrorReporter.call("settings.system") {
            AppEndpointManager.currentAppEndpointService().getSettings().systemSettings
        }.getOrDefault(SystemSettings())
    }

    suspend fun findAutomationSettings(): AutomationSettings {
        return GuiErrorReporter.call("settings.automation") {
            AppEndpointManager.currentAppEndpointService().getSettings().automationSettings
        }.getOrDefault(AutomationSettings())
    }

    suspend fun findHostSettings(): Map<HostName, Map<HostSettingKey, String>> {
        return GuiErrorReporter.call("settings.host") {
            AppEndpointManager.currentAppEndpointService().getSettings().hostSettings
        }.getOrDefault(emptyMap())
    }

    suspend fun saveNewSettings(
        downloadSettingsModel: DownloadSettingsModel,
        connectionSettingsModel: ConnectionSettingsModel,
        viperSettingsModel: ViperSettingsModel,
        systemSettingsModel: SystemSettingsModel,
        automationSettingsModel: AutomationSettingsModel,
        hostSettingsModel: List<HostSettingsModel>,
    ) {
        GuiErrorReporter.call("settings.save") {
            AppEndpointManager.currentAppEndpointService().saveSettings(
                Settings(
                    downloadSettings = DownloadSettings(
                        downloadSettingsModel.downloadPath,
                        downloadSettingsModel.autoStart,
                        downloadSettingsModel.autoQueueThreshold,
                        downloadSettingsModel.forceOrder,
                        downloadSettingsModel.forumSubfolder,
                        downloadSettingsModel.siteSubDirectory,
                        downloadSettingsModel.threadSubLocation,
                        downloadSettingsModel.clearCompleted,
                        downloadSettingsModel.appendPostId,
                        downloadSettingsModel.lowercaseExtensions
                    ),
                    connectionSettings = ConnectionSettings(
                        connectionSettingsModel.maxThreads,
                        connectionSettingsModel.maxTotalThreads,
                        connectionSettingsModel.timeout,
                        connectionSettingsModel.maxAttempts,
                        connectionSettingsModel.proxyType,
                        connectionSettingsModel.proxyHost,
                        connectionSettingsModel.proxyPort,
                    ),
                    viperSettings = ViperSettings(
                        viperSettingsModel.login,
                        viperSettingsModel.username,
                        viperSettingsModel.password,
                        viperSettingsModel.thanks,
                        viperSettingsModel.host,
                        viperSettingsModel.requestLimit,
                        viperSettingsModel.fetchMetadata,
                        viperSettingsModel.watchSubscriptions,
                        viperSettingsModel.watchIntervalMinutes,
                        viperSettingsModel.watchThreads,
                    ),
                    systemSettings =
                        SystemSettings(
                            systemSettingsModel.tempPath,
                            systemSettingsModel.enable,
                            systemSettingsModel.pollingRate,
                            systemSettingsModel.logEntries,
                            systemSettingsModel.logLevel
                        ),
                    automationSettings = AutomationSettings(
                        enabled = automationSettingsModel.enabled,
                        mode = automationSettingsModel.mode,
                        compress = automationSettingsModel.compress,
                        action = automationSettingsModel.action,
                        moveDestination = automationSettingsModel.moveDestination,
                        moveOverride = automationSettingsModel.moveOverride,
                        webhookUrl = automationSettingsModel.webhookUrl,
                        webhookMethod = automationSettingsModel.webhookMethod,
                        webhookPayload = automationSettingsModel.webhookPayload,
                        scriptPath = automationSettingsModel.scriptPath,
                        scriptArguments = automationSettingsModel.scriptArguments,
                        requiredCustomFields = automationSettingsModel.requiredCustomFields
                            .split(",")
                            .map { it.trim() }
                            .filter { it.isNotEmpty() },
                    ),
                    hostSettings = run {
                        val hostSettingsMap = mutableMapOf<HostName, MutableMap<HostSettingKey, String>>()
                        hostSettingsModel.forEach { model ->
                            val hostName = model.host
                            val settingKey = model.settingKey
                            hostSettingsMap.computeIfAbsent(hostName) { mutableMapOf() }[settingKey] =
                                model.valueProperty.value.toString()
                        }
                        hostSettingsMap
                    }
                )
            )
        }
    }

    suspend fun getProxies(): List<String> {
        return GuiErrorReporter.call("settings.proxies") {
            AppEndpointManager.currentAppEndpointService().getProxies()
        }.getOrDefault(emptyList())
    }
}