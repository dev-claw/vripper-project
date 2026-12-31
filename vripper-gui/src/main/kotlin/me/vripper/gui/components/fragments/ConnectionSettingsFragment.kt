package me.vripper.gui.components.fragments

import javafx.collections.FXCollections
import javafx.scene.control.Spinner
import me.vripper.gui.model.settings.ConnectionSettingsModel
import me.vripper.model.ConnectionSettings
import me.vripper.model.ProxyType
import me.vripper.gui.fx.*

class ConnectionSettingsFragment : Fragment("Connection Settings") {

    val connectionSettings: ConnectionSettings by param()
    val connectionSettingsModel = ConnectionSettingsModel()

    override val root = vbox {}

    init {
        connectionSettingsModel.proxyType = connectionSettings.proxyType
        connectionSettingsModel.proxyHost = connectionSettings.proxyHost
        connectionSettingsModel.proxyPort = connectionSettings.proxyPort
        with(root) {
            form {
                fieldset("Concurrency", "Parallel download limits") {
                    field("Concurrent downloads per host") {
                        add(Spinner<Int>(1, 4, connectionSettings.maxConcurrentPerHost).apply {
                            connectionSettingsModel.maxThreadsProperty.bind(valueProperty())
                            isEditable = true
                            atlantafx.base.util.IntegerStringConverter.createFor(this)
                        })
                    }
                    field("Global concurrent downloads") {
                        add(Spinner<Int>(0, 24, connectionSettings.maxGlobalConcurrent).apply {
                            connectionSettingsModel.maxTotalThreadsProperty.bind(valueProperty())
                            isEditable = true
                            atlantafx.base.util.IntegerStringConverter.createFor(this)
                        })
                    }
                }
                fieldset("Reliability", "Retry and timeout policy") {
                    field("Connection timeout (s)") {
                        add(Spinner<Int>(1, 300, connectionSettings.timeout).apply {
                            connectionSettingsModel.timeoutProperty.bind(valueProperty())
                            isEditable = true
                            atlantafx.base.util.IntegerStringConverter.createFor(this)
                        })
                    }
                    field("Maximum attempts") {
                        add(Spinner<Int>(1, 10, connectionSettings.maxAttempts).apply {
                            connectionSettingsModel.maxAttemptsProperty.bind(valueProperty())
                            isEditable = true
                            atlantafx.base.util.IntegerStringConverter.createFor(this)
                        })
                    }
                }
                fieldset("Proxy", "Optional HTTP/SOCKS routing") {
                    field("Type") {
                        combobox<ProxyType> {
                            items = FXCollections.observableArrayList(ProxyType.entries)
                            valueProperty().bindBidirectional(connectionSettingsModel.proxyTypeProperty)
                        }
                    }
                    val proxySelected = connectionSettingsModel.proxyTypeProperty.isNotEqualTo(ProxyType.NONE)
                    val proxyHostField = field("Host") {
                        textfield(connectionSettingsModel.proxyHostProperty) {
                            promptText = "127.0.0.1"
                        }
                    }
                    proxyHostField.visibleWhen(proxySelected)
                    proxyHostField.managedWhen(proxySelected)
                    val proxyPortSpinner = Spinner<Int>(1, 65535, connectionSettings.proxyPort).apply {
                        connectionSettingsModel.proxyPortProperty.bind(valueProperty())
                        isEditable = true
                        atlantafx.base.util.IntegerStringConverter.createFor(this)
                    }
                    val proxyPortField = field("Port") {
                        add(proxyPortSpinner)
                    }
                    proxyPortField.visibleWhen(proxySelected)
                    proxyPortField.managedWhen(proxySelected)
                    connectionSettingsModel.proxyTypeProperty.onChange { type ->
                        val port = proxyPortSpinner.valueFactory.value
                        when {
                            type == ProxyType.HTTP && (port == 1080 || port == 443) ->
                                proxyPortSpinner.valueFactory.value = 8080
                            type == ProxyType.SOCKS5 && (port == 8080 || port == 443) ->
                                proxyPortSpinner.valueFactory.value = 1080
                            type == ProxyType.HTTPS && (port == 1080 || port == 8080) ->
                                proxyPortSpinner.valueFactory.value = 443
                        }
                    }
                }
            }
        }
    }
}
