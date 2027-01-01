package me.vripper.gui.utils

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.vripper.gui.model.WidgetsViewModel
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import me.vripper.utilities.LoggerDelegate
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.io.path.pathString

object WidgetSettings {

    private val log by LoggerDelegate()
    private val WIDGETS_CONFIG_PATH = VRIPPER_DIR.resolve("widgets-config.json")

    private const val SAVE_DEBOUNCE_MS = 250L

    private val saveRequests = Channel<Unit>(Channel.CONFLATED)
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var latestSettings: WidgetsViewModel? = null

    init {
        saveScope.launch {
            for (ignored in saveRequests) {
                delay(SAVE_DEBOUNCE_MS)
                while (saveRequests.tryReceive().isSuccess) {
                    // Coalesce every save requested during the debounce window.
                }
                writeLatest()
            }
        }
    }

    private val json = Json {
        prettyPrint = true
        allowSpecialFloatingPointValues = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    data class RemoteSession(
        val host: String = "",
        val port: Int = 30000,
        val passPhrase: String = "",
        val transport: String = "TLS",
    )

    @Serializable
    data class ImageViewerSettings(
        val decodedCacheMb: Int = 512,
        val bytePreloadRadius: Int = 3,
        val bytePreloadConcurrency: Int = 2,
        val decodePreloadConcurrency: Int = 1,
        val diskCacheMb: Int = 512,
        val fadeAnimation: Boolean = true,
        val filmstripVisible: Boolean = true,
        val wheelBehavior: String = "ZOOM",
        val windowWidth: Double = 800.0,
        val windowHeight: Double = 600.0,
        val windowX: Double = Double.NaN,
        val windowY: Double = Double.NaN,
        val windowMaximized: Boolean = false,
    )

    @Serializable
    data class WorkspaceSettings(
        val browseLayout: String = "GRID",
        val detailsPanelVisible: Boolean = true,
        val detailsPanelDividerPosition: Double = 0.7,
        @SerialName("overviewGridTileSize")
        val postWindowGridTileSize: Double = 168.0,
        val windowWidth: Double = 900.0,
        val windowHeight: Double = 650.0,
        val windowX: Double = Double.NaN,
        val windowY: Double = Double.NaN,
        val windowMaximized: Boolean = false,
    )

    @Serializable
    data class WidgetsSettings(
        val localSession: Boolean = true,
        val visibleInfoPanel: Boolean = true,
        val visibleThreadDetailsPanel: Boolean = true,
        val visibleSubscriptionDetailsPanel: Boolean = true,
        val visibleTaskDetailsPanel: Boolean = true,
        val visibleLogDetailsPanel: Boolean = true,
        val visibleSidebar: Boolean = true,
        val visibleStatusBarPanel: Boolean = true,
        val darkMode: Boolean = false,
        val theme: String = "CupertinoLight",
        val accentColor: String = "",
        val fontFamily: String = "",
        val fontSize: Int = 14,
        val infoPanelDividerPosition: Double = 0.7,
        val width: Double = 1366.0,
        val height: Double = 768.0,
        val cachePath: String = VRIPPER_DIR.resolve("previews").pathString,
        val remoteSession: RemoteSession = RemoteSession(),
        val imageViewerSettings: ImageViewerSettings = ImageViewerSettings(),
        val workspaceSettings: WorkspaceSettings = WorkspaceSettings(),
        val postsViewMode: String = "TABLE",
        val postsGridTileSize: Double = 200.0,
        val postsPreviewPopup: Boolean = true,
        val postsCondensedRows: Boolean = false,
    )

    fun loadSettings(): WidgetsSettings {
        if (!Files.exists(WIDGETS_CONFIG_PATH)) {
            return WidgetsSettings()
        }
        return try {
            json.decodeFromString<WidgetsSettings>(Files.readString(WIDGETS_CONFIG_PATH))
        } catch (e: Exception) {
            log.error("Unable to read $WIDGETS_CONFIG_PATH; using defaults", e)
            WidgetsSettings()
        }
    }

    fun update(currentSettings: WidgetsViewModel) {
        latestSettings = currentSettings
        saveRequests.trySend(Unit)
    }

    /**
     * Writes the latest queued settings synchronously. Intended for application
     * shutdown, where the debounced background save may not get a chance to run.
     */
    fun flush() {
        writeLatest()
    }

    @Synchronized
    private fun writeLatest() {
        val currentSettings = latestSettings ?: return
        val serialized = json.encodeToString(
            WidgetsSettings(
                localSession = currentSettings.localSession,
                visibleInfoPanel = currentSettings.visibleInfoPanel,
                visibleThreadDetailsPanel = currentSettings.visibleThreadDetailsPanel,
                visibleSubscriptionDetailsPanel = currentSettings.visibleSubscriptionDetailsPanel,
                visibleTaskDetailsPanel = currentSettings.visibleTaskDetailsPanel,
                visibleLogDetailsPanel = currentSettings.visibleLogDetailsPanel,
                visibleSidebar = currentSettings.visibleSidebar,
                visibleStatusBarPanel = currentSettings.visibleStatusBarPanel,
                darkMode = currentSettings.darkMode,
                theme = currentSettings.theme,
                accentColor = currentSettings.accentColor,
                fontFamily = currentSettings.fontFamily,
                fontSize = currentSettings.fontSize,
                infoPanelDividerPosition = currentSettings.infoPanelDividerPosition,
                width = currentSettings.width,
                height = currentSettings.height,
                cachePath = currentSettings.cachePath,
                remoteSession = RemoteSession(
                    host = currentSettings.remoteSessionModel.host,
                    port = currentSettings.remoteSessionModel.port,
                    passPhrase = currentSettings.remoteSessionModel.passcode,
                    transport = currentSettings.remoteSessionModel.transport.setting,
                ),
                imageViewerSettings = ImageViewerSettings(
                    decodedCacheMb = currentSettings.imageViewerSettingsModel.decodedCacheMb,
                    bytePreloadRadius = currentSettings.imageViewerSettingsModel.bytePreloadRadius,
                    bytePreloadConcurrency = currentSettings.imageViewerSettingsModel.bytePreloadConcurrency,
                    decodePreloadConcurrency = currentSettings.imageViewerSettingsModel.decodePreloadConcurrency,
                    diskCacheMb = currentSettings.imageViewerSettingsModel.diskCacheMb,
                    fadeAnimation = currentSettings.imageViewerSettingsModel.fadeAnimation,
                    filmstripVisible = currentSettings.imageViewerSettingsModel.filmstripVisible,
                    wheelBehavior = currentSettings.imageViewerSettingsModel.wheelBehavior,
                    windowWidth = currentSettings.imageViewerSettingsModel.windowWidth,
                    windowHeight = currentSettings.imageViewerSettingsModel.windowHeight,
                    windowX = currentSettings.imageViewerSettingsModel.windowX,
                    windowY = currentSettings.imageViewerSettingsModel.windowY,
                    windowMaximized = currentSettings.imageViewerSettingsModel.windowMaximized,
                ),
                workspaceSettings = WorkspaceSettings(
                    browseLayout = currentSettings.workspaceSettingsModel.browseLayout,
                    detailsPanelVisible = currentSettings.workspaceSettingsModel.detailsPanelVisible,
                    detailsPanelDividerPosition = currentSettings.workspaceSettingsModel.detailsPanelDividerPosition,
                    postWindowGridTileSize = currentSettings.workspaceSettingsModel.postWindowGridTileSize,
                    windowWidth = currentSettings.workspaceSettingsModel.windowWidth,
                    windowHeight = currentSettings.workspaceSettingsModel.windowHeight,
                    windowX = currentSettings.workspaceSettingsModel.windowX,
                    windowY = currentSettings.workspaceSettingsModel.windowY,
                    windowMaximized = currentSettings.workspaceSettingsModel.windowMaximized,
                ),
                postsViewMode = currentSettings.postsViewMode,
                postsGridTileSize = currentSettings.postsGridTileSize,
                postsPreviewPopup = currentSettings.postsPreviewPopup,
                postsCondensedRows = currentSettings.postsCondensedRows,
            )
        )
        try {
            WIDGETS_CONFIG_PATH.parent?.let { Files.createDirectories(it) }
            val temp = Files.createTempFile(
                WIDGETS_CONFIG_PATH.parent ?: java.nio.file.Path.of("."),
                WIDGETS_CONFIG_PATH.fileName.toString(),
                ".tmp",
            )
            try {
                Files.writeString(temp, serialized)
                try {
                    Files.move(
                        temp,
                        WIDGETS_CONFIG_PATH,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp, WIDGETS_CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (e: Exception) {
            log.error("Unable to save widget settings to $WIDGETS_CONFIG_PATH", e)
        }
    }
}
