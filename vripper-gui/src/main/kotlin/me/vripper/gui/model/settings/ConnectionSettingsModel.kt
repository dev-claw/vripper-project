package me.vripper.gui.model.settings

import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleStringProperty
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue

class ConnectionSettingsModel {
    val maxThreadsProperty = SimpleIntegerProperty()
    var maxThreads: Int by maxThreadsProperty

    val maxTotalThreadsProperty = SimpleIntegerProperty()
    var maxTotalThreads: Int by maxTotalThreadsProperty

    val timeoutProperty = SimpleIntegerProperty()
    var timeout: Int by timeoutProperty

    val maxAttemptsProperty = SimpleIntegerProperty()
    var maxAttempts: Int by maxAttemptsProperty

    val socks5ProxyHostProperty = SimpleStringProperty()
    var socks5ProxyHost: String by socks5ProxyHostProperty

    val socks5ProxyPortProperty = SimpleIntegerProperty()
    var socks5ProxyPort: Int by socks5ProxyPortProperty
}
