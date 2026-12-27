package me.vripper.gui.controller

import me.vripper.gui.model.WidgetsViewModel
import me.vripper.gui.utils.WidgetSettings
import me.vripper.gui.utils.WidgetSettings.loadSettings
import me.vripper.gui.fx.Controller
import me.vripper.gui.fx.onChange

class WidgetsController : Controller() {

    var currentSettings: WidgetsViewModel = loadSettings().let {
        WidgetsViewModel(
            it.localSession,
            it.visibleInfoPanel,
            it.visibleToolbarPanel,
            it.visibleStatusBarPanel,
            it.darkMode,
            it.theme,
            it.accentColor,
            it.fontFamily,
            it.fontSize,
            it.infoPanelDividerPosition,
            it.width,
            it.height,
            it.cachePath,
            it.postsTableColumns,
            it.imagesTableColumns,
            it.threadsTableColumns,
            it.logsTableColumns,
            it.threadSelectionColumns,
            it.remoteSession,
            it.postsTableColumnsWidth,
            it.imagesTableColumnsWidth,
            it.threadsTableColumnsWidth,
            it.threadSelectionColumnsWidth,
            it.logsTableColumnsWidth,
            it.imageViewerSettings,
            it.workspaceSettings,
            it.postsViewMode,
            it.postsGridTileSize,
            it.postsPreviewPopup,
            it.subscriptionsTableColumns,
            it.subscriptionsTableColumnsWidth,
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
        currentSettings.postsColumnsModel.previewProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.progressProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.addedOnProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.hostsProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.orderProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.pathProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.statusProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.titleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.automationProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.totalProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.previewProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.progressProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.addedOnProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.hostsProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.orderProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.pathProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.statusProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.titleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.automationProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.totalProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsModel.previewProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsModel.indexProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsModel.linkProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsModel.progressProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsModel.filenameProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsModel.statusProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsModel.sizeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsModel.downloadedProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsWidthModel.previewProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsWidthModel.indexProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsWidthModel.linkProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsWidthModel.progressProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsWidthModel.filenameProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsWidthModel.statusProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsWidthModel.sizeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.imagesColumnsWidthModel.downloadedProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.titleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.linkProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.countProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.titleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.linkProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.countProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.forumProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.starterProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.lastPostProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.lastPosterProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.replyCountProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.viewsProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.forumProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.starterProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.lastPostProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.lastPosterProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.replyCountProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.viewsProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsModel.previewProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsModel.indexProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsModel.titleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsModel.linkProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsModel.hostsProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsWidthModel.previewProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsWidthModel.indexProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsWidthModel.titleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsWidthModel.linkProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsWidthModel.hostsProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsModel.prefixProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.postsColumnsWidthModel.prefixProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsModel.prefixProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadsColumnsWidthModel.prefixProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsModel.prefixProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.threadSelectionColumnsWidthModel.prefixProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.titleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.countProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.forumProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.starterProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.lastPostProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.lastPosterProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.replyCountProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.viewsProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsModel.prefixProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.titleProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.countProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.forumProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.starterProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.lastPostProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.lastPosterProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.replyCountProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.viewsProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.subscriptionsColumnsWidthModel.prefixProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsModel.timeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsModel.threadNameProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsModel.loggerNameProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsModel.levelStringProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsModel.messageProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsWidthModel.timeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsWidthModel.threadNameProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsWidthModel.loggerNameProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsWidthModel.levelStringProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.logsColumnsWidthModel.messageProperty.onChange {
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
        currentSettings.workspaceImagesColumnsModel.previewProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsModel.indexProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsModel.linkProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsModel.progressProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsModel.filenameProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsModel.statusProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsModel.sizeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsModel.downloadedProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsWidthModel.previewProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsWidthModel.indexProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsWidthModel.linkProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsWidthModel.progressProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsWidthModel.filenameProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsWidthModel.statusProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsWidthModel.sizeProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
        currentSettings.workspaceImagesColumnsWidthModel.downloadedProperty.onChange {
            WidgetSettings.update(currentSettings)
        }
    }
}