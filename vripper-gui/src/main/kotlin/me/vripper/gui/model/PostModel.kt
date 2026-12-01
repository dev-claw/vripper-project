package me.vripper.gui.model

import javafx.beans.property.*
import javafx.collections.FXCollections
import javafx.collections.ObservableList
import me.vripper.entities.CustomField
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue

class PostModel(
    var id: Long,
    var vgPostId: Long,
    title: String,
    progress: Double,
    status: String,
    url: String,
    done: Int,
    total: Int,
    hosts: String,
    addedOn: String,
    order: Long,
    path: String,
    folderName: String,
    progressCount: String,
    previewList: List<String>,
    altTitles: List<String>,
    var vgThreadId: Long,
    customFields: List<CustomField> = emptyList(),
    actionState: String = "",
    actionError: String = "",
    missingFields: List<String> = emptyList(),
    author: String = "",
    postDate: String = "",
    edited: String = "",
    prefixId: String = "",
) {

    val titleProperty = SimpleStringProperty(title)
    var title: String by titleProperty

    val progressProperty = SimpleDoubleProperty(progress)
    var progress: Double by progressProperty

    val statusProperty = SimpleStringProperty(status)
    var status: String by statusProperty

    val urlProperty = SimpleStringProperty(url)
    var url: String by urlProperty

    val doneProperty = SimpleIntegerProperty(done)
    var done: Int by doneProperty

    val totalProperty = SimpleIntegerProperty(total)
    var total: Int by totalProperty

    val hostsProperty = SimpleStringProperty(hosts)
    var hosts: String by hostsProperty

    val prefixIdProperty = SimpleStringProperty(prefixId)
    var prefixId: String by prefixIdProperty

    val addedOnProperty = SimpleStringProperty(addedOn)
    var addedOn: String by addedOnProperty

    val orderProperty = SimpleLongProperty(order)
    var order: Long by orderProperty

    val pathProperty = SimpleStringProperty(path)
    var path: String by pathProperty

    val folderNameProperty = SimpleStringProperty(folderName)
    var folderName: String by folderNameProperty

    val progressCountProperty = SimpleStringProperty(progressCount)
    var progressCount: String by progressCountProperty

    val previewListProperty = SimpleListProperty(FXCollections.observableArrayList(previewList))
    var previewList: ObservableList<String> by previewListProperty

    val altTitlesProperty =
        SimpleListProperty(FXCollections.observableArrayList(altTitles))
    var altTitles: ObservableList<String> by altTitlesProperty

    val authorProperty = SimpleStringProperty(author)
    var author: String by authorProperty

    val postDateProperty = SimpleStringProperty(postDate)
    var postDate: String by postDateProperty

    val editedProperty = SimpleStringProperty(edited)
    var edited: String by editedProperty

    val customFieldsProperty = SimpleListProperty(FXCollections.observableArrayList(customFields))
    var customFields: ObservableList<CustomField> by customFieldsProperty

    val actionStateProperty = SimpleStringProperty(actionState)
    var actionState: String by actionStateProperty

    val actionErrorProperty = SimpleStringProperty(actionError)
    var actionError: String by actionErrorProperty

    val missingFieldsProperty = SimpleListProperty(FXCollections.observableArrayList(missingFields))
    var missingFields: ObservableList<String> by missingFieldsProperty
}
