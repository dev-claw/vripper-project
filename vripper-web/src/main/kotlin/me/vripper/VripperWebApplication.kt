package me.vripper

import me.vripper.listeners.AppManager
import me.vripper.utilities.DatabaseManager
import me.vripper.utilities.LoggingConfig
import org.koin.core.context.startKoin
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.builder.SpringApplicationBuilder

@SpringBootApplication
class VripperWebApplication

fun main(args: Array<String>) {
    System.setProperty("org.springframework.boot.logging.LoggingSystem", "none")
    LoggingConfig.configure()
    startKoin {
        modules(coreModule)
    }
    DatabaseManager.connect()
    AppManager.start()
    SpringApplicationBuilder(VripperWebApplication::class.java).listeners(AppListener()).run(*args)
}