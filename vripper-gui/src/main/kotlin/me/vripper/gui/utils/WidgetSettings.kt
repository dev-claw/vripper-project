package me.vripper.gui.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.vripper.gui.model.PostsColumnsModel
import me.vripper.gui.model.PostsColumnsWidthModel
import me.vripper.gui.model.ThreadSelectionColumnsModel
import me.vripper.gui.model.ThreadSelectionColumnsWidthModel
import me.vripper.gui.model.ThreadsColumnsModel
import me.vripper.gui.model.ThreadsColumnsWidthModel
import me.vripper.gui.model.WidgetsViewModel
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import java.nio.file.Files
import kotlin.io.path.pathString

object WidgetSettings {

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
    data class ThreadSelectionTableColumns(
        val preview: Boolean = true,
        val index: Boolean = true,
        val title: Boolean = true,
        val link: Boolean = true,
        val hosts: Boolean = true,
        val prefix: Boolean = true,
    )

    @Serializable
    data class ThreadSelectionTableColumnsWidth(
        val preview: Double = 100.0,
        val index: Double = 100.0,
        val title: Double = 200.0,
        val link: Double = 200.0,
        val hosts: Double = 100.0,
        val prefix: Double = 120.0,
    )

    @Serializable
    data class LogsTableColumns(
        val time: Boolean = true,
        val threadName: Boolean = true,
        val loggerName: Boolean = true,
        val levelString: Boolean = true,
        val message: Boolean = true,
    )

    @Serializable
    data class LogsTableColumnsWidth(
        val time: Double = 150.0,
        val threadName: Double = 200.0,
        val loggerName: Double = 200.0,
        val levelString: Double = 200.0,
        val message: Double = 300.0,
    )

    @Serializable
    data class ThreadsTableColumns(
        val title: Boolean = true,
        val link: Boolean = true,
        val count: Boolean = true,
        val forum: Boolean = true,
        val starter: Boolean = true,
        val lastPost: Boolean = true,
        val lastPoster: Boolean = true,
        val replyCount: Boolean = true,
        val views: Boolean = true,
        val prefix: Boolean = true,
    )

    @Serializable
    data class ThreadsTableColumnsWidth(
        val title: Double = 350.0,
        val link: Double = 350.0,
        val count: Double = 100.0,
        val forum: Double = 150.0,
        val starter: Double = 150.0,
        val lastPost: Double = 150.0,
        val lastPoster: Double = 150.0,
        val replyCount: Double = 100.0,
        val views: Double = 100.0,
        val prefix: Double = 120.0,
    )

    @Serializable
    data class PostsTableColumns(
        val preview: Boolean = true,
        val title: Boolean = true,
        val progress: Boolean = true,
        val status: Boolean = true,
        val automation: Boolean = true,
        val path: Boolean = true,
        val total: Boolean = true,
        val hosts: Boolean = true,
        val addedOn: Boolean = true,
        val order: Boolean = true,
        val prefix: Boolean = true,
    )

    @Serializable
    data class PostsTableColumnsWidth(
        val preview: Double = 100.0,
        val title: Double = 250.0,
        val progress: Double = 100.0,
        val status: Double = 100.0,
        val automation: Double = 140.0,
        val path: Double = 250.0,
        val total: Double = 150.0,
        val hosts: Double = 100.0,
        val addedOn: Double = 125.0,
        val order: Double = 100.0,
        val prefix: Double = 120.0,
    )

    @Serializable
    data class ImagesTableColumns(
        val preview: Boolean = true,
        val index: Boolean = true,
        val link: Boolean = true,
        val progress: Boolean = true,
        val filename: Boolean = true,
        val status: Boolean = true,
        val size: Boolean = true,
        val downloaded: Boolean = true,
    )

    @Serializable
    data class ImagesTableColumnsWidth(
        val preview: Double = 100.0,
        val index: Double = 100.0,
        val link: Double = 200.0,
        val progress: Double = 100.0,
        val filename: Double = 150.0,
        val status: Double = 100.0,
        val size: Double = 75.0,
        val downloaded: Double = 125.0,
    )

    @Serializable
    data class RemoteSession(
        val host: String = "",
        val port: Int = 30000,
        val passPhrase: String = "",
    )

    @Serializable
    data class ImageViewerSettings(
        val decodedCacheMb: Int = 512,
        val bytePreloadRadius: Int = 3,
        val bytePreloadConcurrency: Int = 2,
        val decodePreloadConcurrency: Int = 1,
        val diskCacheMb: Int = 512,
        val fadeAnimation: Boolean = true,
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
        val overviewGridTileSize: Double = 200.0,
        val imagesTableColumns: ImagesTableColumns = ImagesTableColumns(),
        val imagesTableColumnsWidth: ImagesTableColumnsWidth = ImagesTableColumnsWidth(),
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
        val visibleToolbarPanel: Boolean = true,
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
        val postsTableColumns: PostsTableColumns = PostsTableColumns(),
        val imagesTableColumns: ImagesTableColumns = ImagesTableColumns(),
        val threadsTableColumns: ThreadsTableColumns = ThreadsTableColumns(),
        val logsTableColumns: LogsTableColumns = LogsTableColumns(),
        val threadSelectionColumns: ThreadSelectionTableColumns = ThreadSelectionTableColumns(),
        val remoteSession: RemoteSession = RemoteSession(),
        val postsTableColumnsWidth: PostsTableColumnsWidth = PostsTableColumnsWidth(),
        val imagesTableColumnsWidth: ImagesTableColumnsWidth = ImagesTableColumnsWidth(),
        val threadsTableColumnsWidth: ThreadsTableColumnsWidth = ThreadsTableColumnsWidth(),
        val threadSelectionColumnsWidth: ThreadSelectionTableColumnsWidth = ThreadSelectionTableColumnsWidth(),
        val logsTableColumnsWidth: LogsTableColumnsWidth = LogsTableColumnsWidth(),
        val imageViewerSettings: ImageViewerSettings = ImageViewerSettings(),
        val workspaceSettings: WorkspaceSettings = WorkspaceSettings(),
        val postsViewMode: String = "TABLE",
        val postsGridTileSize: Double = 200.0,
        val postsPreviewPopup: Boolean = true,
        val subscriptionsTableColumns: ThreadsTableColumns = ThreadsTableColumns(),
        val subscriptionsTableColumnsWidth: ThreadsTableColumnsWidth = ThreadsTableColumnsWidth(
            title = 360.0,
            count = 70.0,
            forum = 160.0,
            starter = 140.0,
            lastPost = 140.0,
            lastPoster = 140.0,
            replyCount = 80.0,
            views = 80.0,
        ),
    )

    fun loadSettings(): WidgetsSettings {
        if (!Files.exists(WIDGETS_CONFIG_PATH)) {
            return WidgetsSettings()
        }
        return (json.decodeFromString(Files.readString(WIDGETS_CONFIG_PATH)) as WidgetsSettings)
    }

    fun update(currentSettings: WidgetsViewModel) {
        latestSettings = currentSettings
        saveRequests.trySend(Unit)
    }

    internal fun postsTableColumns(model: PostsColumnsModel) = PostsTableColumns(
        preview = model.preview,
        title = model.title,
        progress = model.progress,
        status = model.status,
        automation = model.automation,
        path = model.path,
        total = model.total,
        hosts = model.hosts,
        addedOn = model.addedOn,
        order = model.order,
        prefix = model.prefix,
    )

    internal fun postsTableColumnsWidth(model: PostsColumnsWidthModel) = PostsTableColumnsWidth(
        preview = model.preview,
        title = model.title,
        progress = model.progress,
        status = model.status,
        automation = model.automation,
        path = model.path,
        total = model.total,
        hosts = model.hosts,
        addedOn = model.addedOn,
        order = model.order,
        prefix = model.prefix,
    )

    internal fun threadsTableColumns(model: ThreadsColumnsModel) = ThreadsTableColumns(
        title = model.title,
        link = model.link,
        count = model.count,
        forum = model.forum,
        starter = model.starter,
        lastPost = model.lastPost,
        lastPoster = model.lastPoster,
        replyCount = model.replyCount,
        views = model.views,
        prefix = model.prefix,
    )

    internal fun threadsTableColumnsWidth(model: ThreadsColumnsWidthModel) = ThreadsTableColumnsWidth(
        title = model.title,
        link = model.link,
        count = model.count,
        forum = model.forum,
        starter = model.starter,
        lastPost = model.lastPost,
        lastPoster = model.lastPoster,
        replyCount = model.replyCount,
        views = model.views,
        prefix = model.prefix,
    )

    internal fun threadSelectionTableColumns(model: ThreadSelectionColumnsModel) = ThreadSelectionTableColumns(
        preview = model.preview,
        index = model.index,
        title = model.title,
        link = model.link,
        hosts = model.hosts,
        prefix = model.prefix,
    )

    internal fun threadSelectionTableColumnsWidth(model: ThreadSelectionColumnsWidthModel) = ThreadSelectionTableColumnsWidth(
        preview = model.preview,
        index = model.index,
        title = model.title,
        link = model.link,
        hosts = model.hosts,
        prefix = model.prefix,
    )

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
        Files.writeString(
            WIDGETS_CONFIG_PATH, json.encodeToString(
                WidgetsSettings(
                    currentSettings.localSession,
                    currentSettings.visibleInfoPanel,
                    currentSettings.visibleToolbarPanel,
                    currentSettings.visibleStatusBarPanel,
                    currentSettings.darkMode,
                    currentSettings.theme,
                    currentSettings.accentColor,
                    currentSettings.fontFamily,
                    currentSettings.fontSize,
                    currentSettings.infoPanelDividerPosition,
                    currentSettings.width,
                    currentSettings.height,
                    currentSettings.cachePath,
                    postsTableColumns(currentSettings.postsColumnsModel),
                    ImagesTableColumns(
                        currentSettings.imagesColumnsModel.preview,
                        currentSettings.imagesColumnsModel.index,
                        currentSettings.imagesColumnsModel.link,
                        currentSettings.imagesColumnsModel.progress,
                        currentSettings.imagesColumnsModel.filename,
                        currentSettings.imagesColumnsModel.status,
                        currentSettings.imagesColumnsModel.size,
                        currentSettings.imagesColumnsModel.downloaded,
                    ),
                    threadsTableColumns(currentSettings.threadsColumnsModel),
                    LogsTableColumns(
                        currentSettings.logsColumnsModel.time,
                        currentSettings.logsColumnsModel.threadName,
                        currentSettings.logsColumnsModel.loggerName,
                        currentSettings.logsColumnsModel.levelString,
                        currentSettings.logsColumnsModel.message,
                    ),
                    threadSelectionTableColumns(currentSettings.threadSelectionColumnsModel),
                    RemoteSession(
                        currentSettings.remoteSessionModel.host,
                        currentSettings.remoteSessionModel.port,
                        currentSettings.remoteSessionModel.passcode
                    ),
                    postsTableColumnsWidth(currentSettings.postsColumnsWidthModel),
                    ImagesTableColumnsWidth(
                        currentSettings.imagesColumnsWidthModel.preview,
                        currentSettings.imagesColumnsWidthModel.index,
                        currentSettings.imagesColumnsWidthModel.link,
                        currentSettings.imagesColumnsWidthModel.progress,
                        currentSettings.imagesColumnsWidthModel.filename,
                        currentSettings.imagesColumnsWidthModel.status,
                        currentSettings.imagesColumnsWidthModel.size,
                        currentSettings.imagesColumnsWidthModel.downloaded,
                    ),
                    threadsTableColumnsWidth(currentSettings.threadsColumnsWidthModel),
                    threadSelectionTableColumnsWidth(currentSettings.threadSelectionColumnsWidthModel),
                    LogsTableColumnsWidth(
                        currentSettings.logsColumnsWidthModel.time,
                        currentSettings.logsColumnsWidthModel.threadName,
                        currentSettings.logsColumnsWidthModel.loggerName,
                        currentSettings.logsColumnsWidthModel.levelString,
                        currentSettings.logsColumnsWidthModel.message,
                    ),
                    ImageViewerSettings(
                        currentSettings.imageViewerSettingsModel.decodedCacheMb,
                        currentSettings.imageViewerSettingsModel.bytePreloadRadius,
                        currentSettings.imageViewerSettingsModel.bytePreloadConcurrency,
                        currentSettings.imageViewerSettingsModel.decodePreloadConcurrency,
                        currentSettings.imageViewerSettingsModel.diskCacheMb,
                        currentSettings.imageViewerSettingsModel.fadeAnimation,
                        currentSettings.imageViewerSettingsModel.windowWidth,
                        currentSettings.imageViewerSettingsModel.windowHeight,
                        currentSettings.imageViewerSettingsModel.windowX,
                        currentSettings.imageViewerSettingsModel.windowY,
                        currentSettings.imageViewerSettingsModel.windowMaximized,
                    ),
                    WorkspaceSettings(
                        currentSettings.workspaceSettingsModel.browseLayout,
                        currentSettings.workspaceSettingsModel.detailsPanelVisible,
                        currentSettings.workspaceSettingsModel.detailsPanelDividerPosition,
                        currentSettings.workspaceSettingsModel.overviewGridTileSize,
                        ImagesTableColumns(
                            currentSettings.workspaceImagesColumnsModel.preview,
                            currentSettings.workspaceImagesColumnsModel.index,
                            currentSettings.workspaceImagesColumnsModel.link,
                            currentSettings.workspaceImagesColumnsModel.progress,
                            currentSettings.workspaceImagesColumnsModel.filename,
                            currentSettings.workspaceImagesColumnsModel.status,
                            currentSettings.workspaceImagesColumnsModel.size,
                            currentSettings.workspaceImagesColumnsModel.downloaded,
                        ),
                        ImagesTableColumnsWidth(
                            currentSettings.workspaceImagesColumnsWidthModel.preview,
                            currentSettings.workspaceImagesColumnsWidthModel.index,
                            currentSettings.workspaceImagesColumnsWidthModel.link,
                            currentSettings.workspaceImagesColumnsWidthModel.progress,
                            currentSettings.workspaceImagesColumnsWidthModel.filename,
                            currentSettings.workspaceImagesColumnsWidthModel.status,
                            currentSettings.workspaceImagesColumnsWidthModel.size,
                            currentSettings.workspaceImagesColumnsWidthModel.downloaded,
                        ),
                        currentSettings.workspaceSettingsModel.windowWidth,
                        currentSettings.workspaceSettingsModel.windowHeight,
                        currentSettings.workspaceSettingsModel.windowX,
                        currentSettings.workspaceSettingsModel.windowY,
                        currentSettings.workspaceSettingsModel.windowMaximized,
                    ),
                    currentSettings.postsViewMode,
                    currentSettings.postsGridTileSize,
                    currentSettings.postsPreviewPopup,
                    threadsTableColumns(currentSettings.subscriptionsColumnsModel),
                    threadsTableColumnsWidth(currentSettings.subscriptionsColumnsWidthModel),
                )
            )
        )
    }

}