package me.vripper.gui.model

import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue
import me.vripper.model.RemoteTransport

class RemoteSessionModel(
    host: String,
    port: Int,
    passcode: String,
    transport: RemoteTransport = RemoteTransport.TLS,
) {
    val hostProperty = SimpleStringProperty(host)
    var host: String by hostProperty

    val portProperty = SimpleIntegerProperty(port)
    var port: Int by portProperty

    val passcodeProperty = SimpleStringProperty(passcode)
    var passcode: String by passcodeProperty

    val transportProperty = SimpleObjectProperty(transport)
    var transport: RemoteTransport by transportProperty
}
