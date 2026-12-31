package me.vripper.gui.components.views

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.vripper.gui.components.fragments.SettingsFragment
import me.vripper.gui.controller.SettingsController
import me.vripper.gui.fx.find
import me.vripper.gui.fx.runLater

/**
 * Single entry point for opening the Settings modal. The sidebar button and
 * the menu item share the same settings fetch + parameter wiring.
 */
internal object SettingsLauncher {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun open(settingsController: SettingsController) {
        scope.launch {
            val downloadSettings = settingsController.findDownloadSettings()
            val connectionSettings = settingsController.findConnectionSettings()
            val viperGirlsSettings = settingsController.findViperGirlsSettings()
            val systemSettings = settingsController.findSystemSettings()
            val automationSettings = settingsController.findAutomationSettings()
            val hostSettings = settingsController.findHostSettings()
            runLater {
                find<SettingsFragment>(
                    mapOf(
                        SettingsFragment::downloadSettings to downloadSettings,
                        SettingsFragment::connectionSettings to connectionSettings,
                        SettingsFragment::viperSettings to viperGirlsSettings,
                        SettingsFragment::systemSettings to systemSettings,
                        SettingsFragment::automationSettings to automationSettings,
                        SettingsFragment::hostSettings to hostSettings,
                    )
                ).openModal()
            }
        }
    }
}
