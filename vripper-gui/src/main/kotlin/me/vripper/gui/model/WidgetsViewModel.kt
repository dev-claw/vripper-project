package me.vripper.gui.model

import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleDoubleProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleStringProperty
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue
import me.vripper.gui.model.settings.ImageViewerSettingsModel
import me.vripper.gui.model.settings.WorkspaceSettingsModel
import me.vripper.gui.utils.WidgetSettings.ImageViewerSettings
import me.vripper.gui.utils.WidgetSettings.RemoteSession
import me.vripper.gui.utils.WidgetSettings.WorkspaceSettings

class WidgetsViewModel(
    localSession: Boolean,
    visibleInfoPanel: Boolean,
    visibleThreadDetailsPanel: Boolean,
    visibleSubscriptionDetailsPanel: Boolean,
    visibleTaskDetailsPanel: Boolean,
    visibleLogDetailsPanel: Boolean,
    visibleSidebar: Boolean,
    visibleStatusBarPanel: Boolean,
    darkMode: Boolean,
    theme: String,
    accentColor: String,
    fontFamily: String,
    fontSize: Int,
    infoPanelDividerPosition: Double,
    width: Double,
    height: Double,
    cachePath: String,
    remoteSession: RemoteSession,
    imageViewerSettings: ImageViewerSettings,
    workspaceSettings: WorkspaceSettings,
    postsViewMode: String,
    postsGridTileSize: Double,
    postsPreviewPopup: Boolean,
    postsCondensedRows: Boolean,
) {

    val localSessionProperty = SimpleBooleanProperty(localSession)
    var localSession: Boolean by localSessionProperty

    val visibleInfoPanelProperty = SimpleBooleanProperty(visibleInfoPanel)
    var visibleInfoPanel: Boolean by visibleInfoPanelProperty

    val visibleThreadDetailsPanelProperty = SimpleBooleanProperty(visibleThreadDetailsPanel)
    var visibleThreadDetailsPanel: Boolean by visibleThreadDetailsPanelProperty

    val visibleSubscriptionDetailsPanelProperty = SimpleBooleanProperty(visibleSubscriptionDetailsPanel)
    var visibleSubscriptionDetailsPanel: Boolean by visibleSubscriptionDetailsPanelProperty

    val visibleTaskDetailsPanelProperty = SimpleBooleanProperty(visibleTaskDetailsPanel)
    var visibleTaskDetailsPanel: Boolean by visibleTaskDetailsPanelProperty

    val visibleLogDetailsPanelProperty = SimpleBooleanProperty(visibleLogDetailsPanel)
    var visibleLogDetailsPanel: Boolean by visibleLogDetailsPanelProperty

    val postsViewModeProperty = SimpleStringProperty(postsViewMode)
    var postsViewMode: String by postsViewModeProperty

    val postsGridTileSizeProperty = SimpleDoubleProperty(postsGridTileSize)
    var postsGridTileSize: Double by postsGridTileSizeProperty

    val postsPreviewPopupProperty = SimpleBooleanProperty(postsPreviewPopup)
    var postsPreviewPopup: Boolean by postsPreviewPopupProperty

    val postsCondensedRowsProperty = SimpleBooleanProperty(postsCondensedRows)
    var postsCondensedRows: Boolean by postsCondensedRowsProperty

    val visibleSidebarProperty = SimpleBooleanProperty(visibleSidebar)
    var visibleSidebar: Boolean by visibleSidebarProperty

    val visibleStatusBarPanelProperty = SimpleBooleanProperty(visibleStatusBarPanel)
    var visibleStatusBarPanel: Boolean by visibleStatusBarPanelProperty

    val infoPanelDividerPositionProperty = SimpleDoubleProperty(infoPanelDividerPosition)
    var infoPanelDividerPosition: Double by infoPanelDividerPositionProperty

    val darkModeProperty = SimpleBooleanProperty(darkMode)
    var darkMode: Boolean by darkModeProperty

    val themeProperty = SimpleStringProperty(theme)
    var theme: String by themeProperty

    val accentColorProperty = SimpleStringProperty(accentColor)
    var accentColor: String by accentColorProperty

    val fontFamilyProperty = SimpleStringProperty(fontFamily)
    var fontFamily: String by fontFamilyProperty

    val fontSizeProperty = SimpleIntegerProperty(fontSize)
    var fontSize: Int by fontSizeProperty

    val widthProperty = SimpleDoubleProperty(width)
    var width: Double by widthProperty

    val heightProperty = SimpleDoubleProperty(height)
    var height: Double by heightProperty

    val cachePathProperty = SimpleStringProperty(cachePath)
    var cachePath: String by cachePathProperty

    val remoteSessionModel = RemoteSessionModel(
        remoteSession.host,
        remoteSession.port,
        remoteSession.passPhrase,
        me.vripper.model.RemoteTransport.fromSetting(remoteSession.transport),
    )

    val imageViewerSettingsModel = ImageViewerSettingsModel().apply {
        decodedCacheMb = imageViewerSettings.decodedCacheMb
        bytePreloadRadius = imageViewerSettings.bytePreloadRadius
        bytePreloadConcurrency = imageViewerSettings.bytePreloadConcurrency
        decodePreloadConcurrency = imageViewerSettings.decodePreloadConcurrency
        diskCacheMb = imageViewerSettings.diskCacheMb
        fadeAnimation = imageViewerSettings.fadeAnimation
        filmstripVisible = imageViewerSettings.filmstripVisible
        wheelBehavior = imageViewerSettings.wheelBehavior
        windowWidth = imageViewerSettings.windowWidth
        windowHeight = imageViewerSettings.windowHeight
        windowX = imageViewerSettings.windowX
        windowY = imageViewerSettings.windowY
        windowMaximized = imageViewerSettings.windowMaximized
    }

    val workspaceSettingsModel = WorkspaceSettingsModel().apply {
        browseLayout = workspaceSettings.browseLayout
        detailsPanelVisible = workspaceSettings.detailsPanelVisible
        detailsPanelDividerPosition = workspaceSettings.detailsPanelDividerPosition
        postWindowGridTileSize = workspaceSettings.postWindowGridTileSize
        windowWidth = workspaceSettings.windowWidth
        windowHeight = workspaceSettings.windowHeight
        windowX = workspaceSettings.windowX
        windowY = workspaceSettings.windowY
        windowMaximized = workspaceSettings.windowMaximized
    }
}
