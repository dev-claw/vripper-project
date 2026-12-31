package me.vripper.gui.components.fragments

import atlantafx.base.util.IntegerStringConverter
import javafx.scene.control.Spinner
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.model.settings.DownloadSettingsModel
import me.vripper.model.DownloadSettings
import me.vripper.gui.fx.*

class DownloadSettingsFragment : Fragment("Download Settings") {

    val downloadSettings: DownloadSettings by param()
    private val widgetsController: WidgetsController by inject()
    val downloadSettingsModel = DownloadSettingsModel()

    override val root = vbox {}

    init {
        downloadSettingsModel.downloadPath = downloadSettings.downloadPath
        downloadSettingsModel.autoStart = downloadSettings.autoStart
        downloadSettingsModel.forceOrder = downloadSettings.forceOrder
        downloadSettingsModel.forumSubfolder = downloadSettings.forumSubDirectory
        downloadSettingsModel.siteSubDirectory = downloadSettings.siteSubDirectory
        downloadSettingsModel.threadSubLocation = downloadSettings.threadSubLocation
        downloadSettingsModel.clearCompleted = downloadSettings.clearCompleted
        downloadSettingsModel.appendPostId = downloadSettings.appendPostId
        downloadSettingsModel.lowercaseExtensions = downloadSettings.lowercaseExtensions
        with(root) {
            form {
                fieldset("Storage", "Where finished downloads are written") {
                    field("Download Path", "Local sessions choose a folder; remote sessions use the server path.") {
                        textfield(downloadSettingsModel.downloadPathProperty) {
                            editableWhen(widgetsController.currentSettings.localSessionProperty.not())
                        }
                        button("Browse") {
                            visibleWhen(widgetsController.currentSettings.localSessionProperty)
                            action {
                                val directory = chooseDirectory(title = "Select download folder")
                                if (directory != null) {
                                    downloadSettingsModel.downloadPathProperty.set(directory.path)
                                }
                            }
                        }
                    }
                }
                fieldset("Behavior", "Queueing and completion defaults") {
                    field("Auto start downloads", "Start queued posts without pressing Start.") {
                        checkbox {
                            bind(downloadSettingsModel.autoStartProperty)
                        }
                    }
                    field("Auto queue thread if post count is below or equal to") {
                        add(Spinner<Int>(1, Int.MAX_VALUE, downloadSettings.autoQueueThreshold).apply {
                            downloadSettingsModel.autoQueueThresholdProperty.bind(valueProperty())
                            isEditable = true
                            IntegerStringConverter.createFor(this)
                        })
                    }
                    field("Clear Finished") {
                        checkbox {
                            bind(downloadSettingsModel.clearCompletedProperty)
                        }
                    }
                }
                fieldset("Organization", "Folder layout and file naming") {
                    field("Organize by category") {
                        checkbox {
                            bind(downloadSettingsModel.forumSubfolderProperty)
                        }
                    }
                    field("Organize by site (prefix)") {
                        checkbox {
                            bind(downloadSettingsModel.siteSubDirectoryProperty)
                        }
                    }
                    field("Organize by thread") {
                        checkbox {
                            bind(downloadSettingsModel.threadSubLocationProperty)
                        }
                    }
                    field("Order images") {
                        checkbox {
                            bind(downloadSettingsModel.forceOrderProperty)
                        }
                    }
                    field("Append post id to download folder") {
                        checkbox {
                            bind(downloadSettingsModel.appendPostIdProperty)
                        }
                    }
                    field("Lowercase file extensions (.jpg instead of .JPG)") {
                        checkbox {
                            bind(downloadSettingsModel.lowercaseExtensionsProperty)
                        }
                    }
                }
            }
        }
    }
}