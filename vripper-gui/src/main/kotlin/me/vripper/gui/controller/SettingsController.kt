package me.vripper.gui.controller

import me.vripper.endpoint.EndpointResult
import me.vripper.gui.fx.Controller
import me.vripper.gui.model.settings.*
import me.vripper.gui.utils.EndpointGateway
import me.vripper.gui.utils.ErrorReporting
import me.vripper.model.*

class SettingsController : Controller() {

    suspend fun getSettings(): EndpointResult<Settings> =
        EndpointGateway.call("settings.load", ErrorReporting.NONE) {
            getSettings()
        }

    suspend fun saveNewSettings(
        downloadSettingsModel: DownloadSettingsModel,
        connectionSettingsModel: ConnectionSettingsModel,
        viperSettingsModel: ViperSettingsModel,
        systemSettingsModel: SystemSettingsModel,
        automationSettingsModel: AutomationSettingsModel,
        hostSettingsModel: List<HostSettingsModel>,
    ): EndpointResult<Unit> =
        EndpointGateway.call("settings.save", ErrorReporting.NONE) {
            saveSettings(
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
                        viperSettingsModel.thanksThreshold,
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

    suspend fun getProxies(): EndpointResult<List<String>> =
        EndpointGateway.call("settings.proxies", ErrorReporting.GLOBAL) {
            getProxies()
        }
}
