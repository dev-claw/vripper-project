package me.vripper.listeners

import org.koin.core.component.KoinComponent

/** Static compatibility facade used by the desktop GUI and web server. */
object AppManager : KoinComponent {
    fun start() {
        getKoin().get<AppLifecycle>().start()
    }

    fun stop() {
        getKoin().get<AppLifecycle>().stop()
    }
}
