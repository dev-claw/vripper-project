package me.vripper.gui

import javafx.application.Application
import javafx.scene.Scene
import javafx.scene.image.Image
import javafx.stage.Stage
import javafx.stage.WindowEvent
import kotlinx.coroutines.*
import me.vripper.gui.components.fragments.PostWorkspaceFragment
import me.vripper.gui.components.views.LoadingView
import me.vripper.gui.controller.WidgetsController
import me.vripper.gui.event.GuiEventBus
import me.vripper.gui.utils.AppThemeManager
import me.vripper.gui.utils.FxThreadMonitor
import me.vripper.gui.utils.TableLayouts
import me.vripper.gui.utils.Watcher
import me.vripper.gui.utils.WidgetSettings
import me.vripper.utilities.AppLock
import me.vripper.utilities.ApplicationProperties.VRIPPER_DIR
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.LoggingConfig
import org.koin.core.context.startKoin
import me.vripper.gui.fx.FX
import me.vripper.gui.fx.find
import kotlin.system.exitProcess


class VripperGuiApplication : Application() {
    private val log by LoggerDelegate()
    private var initialized = false
    private val widgetsController: WidgetsController by lazy { find<WidgetsController>() }
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        APP_INSTANCE = this
        Runtime.getRuntime().addShutdownHook(Thread {
            TableLayouts.flush()
        })
    }

    override fun start(stage: Stage) {
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            log.error("Thread $t threw an exception: ${e.message}", e)
        }

        AppThemeManager.prepare(widgetsController.currentSettings)
        with(stage) {
            width = widgetsController.currentSettings.width
            height = widgetsController.currentSettings.height
            minWidth = 100.0
            minHeight = 100.0
            icons.addAll(
                listOf(
                    Image("icons/16x16.png"),
                    Image("icons/32x32.png"),
                    Image("icons/48x48.png"),
                    Image("icons/64x64.png"),
                    Image("icons/128x128.png"),
                    Image("icons/256x256.png"),
                    Image("icons/512x512.png"),
                    Image("icons/1024x1024.png")
                )
            )
        }
        // Workspace windows are unowned so they can be minimized separately;
        // close them explicitly when the main window goes away.
        stage.setOnCloseRequest {
            PostWorkspaceFragment.closeAll()
        }
        coroutineScope.launch {
            while (isActive) {
                if (!stage.isMaximized) {
                    if (widgetsController.currentSettings.width != stage.width || widgetsController.currentSettings.height != stage.height) {
                        widgetsController.currentSettings.width = stage.width
                        widgetsController.currentSettings.height = stage.height
                        WidgetSettings.update(widgetsController.currentSettings)
                    }
                }
                delay(1_000)
            }
        }
        stage.addEventFilter(WindowEvent.WINDOW_SHOWN) {
            startKoin {
                modules(modules)
            }
            coroutineScope.launch {
                GuiEventBus.publishEvent(GuiEventBus.ApplicationInitialized(parameters.raw))
                initialized = true
            }
        }
        FX.registerPrimaryStage(stage)
        val view = find<LoadingView>()
        view.onBeforeShow()
        stage.titleProperty().apply {
            if (isBound) unbind()
            bind(view.titleProperty)
        }
        stage.scene = Scene(view.root)
        stage.show()
        FxThreadMonitor.start()
        view.callOnDock()
    }

    override fun stop() {
        PostWorkspaceFragment.closeAll()
        TableLayouts.flush()
        WidgetSettings.flush()
        coroutineScope.cancel()
        super.stop()
        exitProcess(0)
    }

    companion object {
        lateinit var APP_INSTANCE: Application
    }
}

fun main(args: Array<String>) {
    LoggingConfig.configure()
    java.util.logging.Logger.getLogger("javafx.scene.control.skin.VirtualFlow").level = java.util.logging.Level.WARNING
    System.setProperty("prism.lcdtext", "false")
    if (System.getProperty("os.name").contains("mac", ignoreCase = true)) {
        System.setProperty("prism.maxTextureSize", "8192")
    }
    val pattern = "(vr:t=)(\\d+)".toPattern()
    val threadId = if (args.isNotEmpty()) {
        val matcher = pattern.matcher(args[0])
        if (!matcher.matches()) {
            System.err.println("Illegal argument ${args[0]}")
            exitProcess(-1)
        }
        matcher.group(2)
    } else {
        null
    }
    val haveTheLock = AppLock.exclusiveLock()
    if (!haveTheLock) {
        if (threadId == null) {
            System.err.println("Another instance is already running in $VRIPPER_DIR")
            exitProcess(-1)
        }
        Watcher.notify(threadId)
        exitProcess(0)
    }
    Watcher.init()
    Application.launch(
        VripperGuiApplication::class.java,
        *if (threadId != null) arrayOf(threadId) else emptyArray<String>()
    )
}
