package me.vripper.gui.model

import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleListProperty
import javafx.beans.property.SimpleStringProperty
import javafx.collections.FXCollections
import javafx.collections.ObservableList
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue

/**
 * JavaFX view model for one post row in the in-workspace post picker. Carries
 * every field of the core [me.vripper.model.PostSelection] payload so the
 * header, rows, search, hover preview and optional columns all read the same
 * model.
 */
class ThreadSelectionModel(
    index: Int,
    title: String,
    url: String,
    hosts: String,
    val postId: Long,
    val threadId: Long,
    previewList: List<String>,
    prefixId: String = "",
    threadTitle: String = "",
    imageCount: Int = 0,
    forum: String = "",
    author: String = "",
    postDate: String = "",
    edited: String = "",
) {
    val indexProperty = SimpleIntegerProperty(index)
    var index: Int by indexProperty

    val titleProperty = SimpleStringProperty(title)
    var title: String by titleProperty

    val urlProperty = SimpleStringProperty(url)
    var url: String by urlProperty

    val hostsProperty = SimpleStringProperty(hosts)
    var hosts: String by hostsProperty

    val prefixIdProperty = SimpleStringProperty(prefixId)
    var prefixId: String by prefixIdProperty

    val previewListProperty = SimpleListProperty(FXCollections.observableArrayList(previewList))
    var previewList: ObservableList<String> by previewListProperty

    val threadTitleProperty = SimpleStringProperty(threadTitle)
    var threadTitle: String by threadTitleProperty

    val imageCountProperty = SimpleIntegerProperty(imageCount)
    var imageCount: Int by imageCountProperty

    val forumProperty = SimpleStringProperty(forum)
    var forum: String by forumProperty

    val authorProperty = SimpleStringProperty(author)
    var author: String by authorProperty

    val postDateProperty = SimpleStringProperty(postDate)
    var postDate: String by postDateProperty

    val editedProperty = SimpleStringProperty(edited)
    var edited: String by editedProperty
}
