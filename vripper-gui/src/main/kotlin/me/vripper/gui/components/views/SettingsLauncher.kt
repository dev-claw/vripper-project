package me.vripper.gui.components.views

import javafx.scene.control.Alert
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.vripper.endpoint.EndpointResult
import me.vripper.gui.components.fragments.SettingsFragment
import me.vripper.gui.controller.SettingsController
import me.vripper.gui.fx.alert
import me.vripper.gui.fx.find
import me.vripper.gui.fx.runLater
import me.vripper.gui.utils.GuiErrorReporter

/**
 * Single entry point for opening the Settings modal. The sidebar button and
 * the menu item share the same settings fetch + parameter wiring.
 */
internal object SettingsLauncher {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun open(settingsController: SettingsController) {
        scope.launch {
            when (val result = settingsController.getSettings()) {
                is EndpointResult.Success -> {
                    val settings = result.value
                    runLater {
                        find<SettingsFragment>(
                            mapOf(
                                SettingsFragment::downloadSettings to settings.downloadSettings,
                                SettingsFragment::connectionSettings to settings.connectionSettings,
                                SettingsFragment::viperSettings to settings.viperSettings,
                                SettingsFragment::systemSettings to settings.systemSettings,
                                SettingsFragment::automationSettings to settings.automationSettings,
                                SettingsFragment::hostSettings to settings.hostSettings,
                            )
                        ).openModal()
                    }
                }

                is EndpointResult.Failure -> runLater {
                    alert(
                        Alert.AlertType.ERROR,
                        "Unable to load settings",
                        "${GuiErrorReporter.message(result.error)}\n\nOpen settings again to retry.",
                    )
                }
            }
        }
    }
}
