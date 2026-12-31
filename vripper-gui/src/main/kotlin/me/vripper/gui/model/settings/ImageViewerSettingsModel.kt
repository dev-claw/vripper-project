package me.vripper.gui.model.settings

import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleDoubleProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleStringProperty
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue

class ImageViewerSettingsModel {
    val decodedCacheMbProperty = SimpleIntegerProperty()
    var decodedCacheMb: Int by decodedCacheMbProperty

    val bytePreloadRadiusProperty = SimpleIntegerProperty()
    var bytePreloadRadius: Int by bytePreloadRadiusProperty

    val bytePreloadConcurrencyProperty = SimpleIntegerProperty()
    var bytePreloadConcurrency: Int by bytePreloadConcurrencyProperty

    val decodePreloadConcurrencyProperty = SimpleIntegerProperty()
    var decodePreloadConcurrency: Int by decodePreloadConcurrencyProperty

    val diskCacheMbProperty = SimpleIntegerProperty()
    var diskCacheMb: Int by diskCacheMbProperty

    val fadeAnimationProperty = SimpleBooleanProperty()
    var fadeAnimation: Boolean by fadeAnimationProperty

    val filmstripVisibleProperty = SimpleBooleanProperty()
    var filmstripVisible: Boolean by filmstripVisibleProperty

    val wheelBehaviorProperty = SimpleStringProperty()
    var wheelBehavior: String by wheelBehaviorProperty

    val windowWidthProperty = SimpleDoubleProperty()
    var windowWidth: Double by windowWidthProperty

    val windowHeightProperty = SimpleDoubleProperty()
    var windowHeight: Double by windowHeightProperty

    val windowXProperty = SimpleDoubleProperty()
    var windowX: Double by windowXProperty

    val windowYProperty = SimpleDoubleProperty()
    var windowY: Double by windowYProperty

    val windowMaximizedProperty = SimpleBooleanProperty()
    var windowMaximized: Boolean by windowMaximizedProperty

    companion object {
        /** Mouse wheel zooms around the pointer (default). */
        const val WHEEL_ZOOM = "ZOOM"

        /** Mouse wheel navigates to the previous / next image. */
        const val WHEEL_NAVIGATE = "NAVIGATE"
    }
}
