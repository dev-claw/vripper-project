package me.vripper.gui.model.settings

import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue
import me.vripper.model.ProxyType

class ConnectionSettingsModel {
    val maxThreadsProperty = SimpleIntegerProperty()
    var maxThreads: Int by maxThreadsProperty

    val maxTotalThreadsProperty = SimpleIntegerProperty()
    var maxTotalThreads: Int by maxTotalThreadsProperty

    val timeoutProperty = SimpleIntegerProperty()
    var timeout: Int by timeoutProperty

    val maxAttemptsProperty = SimpleIntegerProperty()
    var maxAttempts: Int by maxAttemptsProperty

    val proxyTypeProperty = SimpleObjectProperty(ProxyType.NONE)
    var proxyType: ProxyType by proxyTypeProperty

    val proxyHostProperty = SimpleStringProperty()
    var proxyHost: String by proxyHostProperty

    val proxyPortProperty = SimpleIntegerProperty()
    var proxyPort: Int by proxyPortProperty
}
