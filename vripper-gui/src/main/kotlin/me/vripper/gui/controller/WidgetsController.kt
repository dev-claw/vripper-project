package me.vripper.gui.controller

import me.vripper.gui.fx.Controller
import me.vripper.gui.fx.onChange
import me.vripper.gui.model.WidgetsViewModel
import me.vripper.gui.utils.WidgetSettings
import me.vripper.gui.utils.WidgetSettings.loadSettings

class WidgetsController : Controller() {

    var currentSettings: WidgetsViewModel = loadSettings().let {
        WidgetsViewModel(
            localSession = it.localSession,
            visibleInfoPanel = it.visibleInfoPanel,
            visibleToolbarPanel = it.visibleToolbarPanel,
            visibleStatusBarPanel = it.visibleStatusBarPanel,
            darkMode = it.darkMode,
            theme = it.theme,
            accentColor = it.accentColor,
            fontFamily = it.fontFamily,
            fontSize = it.fontSize,
            infoPanelDividerPosition = it.infoPanelDividerPosition,
            width = it.width,
            height = it.height,
            cachePath = it.cachePath,
            remoteSession = it.remoteSession,
            imageViewerSettings = it.imageViewerSettings,
            workspaceSettings = it.workspaceSettings,
            postsViewMode = it.postsViewMode,
            postsGridTileSize = it.postsGridTileSize,
            postsPreviewPopup = it.postsPreviewPopup,
        )
    }

    init {
        currentSettings.localSessionProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.visibleInfoPanelProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsViewModeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsPreviewPopupProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsGridTileSizeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.visibleToolbarPanelProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.visibleStatusBarPanelProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.darkModeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.themeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.accentColorProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.fontFamilyProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.fontSizeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.remoteSessionModel.hostProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.remoteSessionModel.portProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.remoteSessionModel.passcodeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.cachePathProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceSettingsModel.browseLayoutProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceSettingsModel.detailsPanelVisibleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceSettingsModel.detailsPanelDividerPositionProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceSettingsModel.overviewGridTileSizeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
    }
}
