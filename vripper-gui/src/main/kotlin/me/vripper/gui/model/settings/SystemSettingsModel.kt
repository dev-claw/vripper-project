package me.vripper.gui.model.settings

import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue
import me.vripper.model.LogLevel

class SystemSettingsModel {
    val tempPathProperty = SimpleStringProperty()
    var tempPath: String by tempPathProperty

    val logEntriesProperty = SimpleIntegerProperty()
    var logEntries: Int by logEntriesProperty

    val logLevelProperty = SimpleObjectProperty(LogLevel.INFO)
    var logLevel: LogLevel by logLevelProperty

    val enableProperty = SimpleBooleanProperty()
    var enable: Boolean by enableProperty

    val pollingRateProperty = SimpleIntegerProperty()
    var pollingRate: Int by pollingRateProperty
}
