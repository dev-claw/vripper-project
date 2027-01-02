package me.vripper.gui.model

import javafx.beans.InvalidationListener
import javafx.beans.Observable
import javafx.beans.property.SimpleBooleanProperty
import javafx.beans.property.SimpleIntegerProperty
import javafx.beans.property.SimpleLongProperty
import javafx.beans.property.SimpleStringProperty
import me.vripper.gui.fx.getValue
import me.vripper.gui.fx.setValue

/**
 * JavaFX view model for a thread-library or subscription record. Mirrors all
 * 19 fields of the core [me.vripper.entities.ThreadEntity] so the library can
 * show and filter the full metadata without dropping fields before the UI.
 */
class ThreadModel(
    id: Long = -1,
    title: String = "",
    link: String = "",
    threadId: Long = 0,
    total: Int = 0,
    forumId: Long = -1,
    forum: String = "",
    prefixId: String = "",
    starter: String = "",
    starterId: Long = -1,
    created: String = "",
    lastPost: String = "",
    lastPostId: Long = -1,
    lastPoster: String = "",
    replyCount: Int = 0,
    views: Int = 0,
    open: Boolean = true,
    sticky: Boolean = false,
    newestPostId: Long = 0,
) {
    val idProperty = SimpleLongProperty(id)
    var id: Long by idProperty

    val titleProperty = SimpleStringProperty(title)
    var title: String by titleProperty

    val linkProperty = SimpleStringProperty(link)
    var link: String by linkProperty

    val threadIdProperty = SimpleLongProperty(threadId)
    var threadId: Long by threadIdProperty

    val totalProperty = SimpleIntegerProperty(total)
    var total: Int by totalProperty

    val forumIdProperty = SimpleLongProperty(forumId)
    var forumId: Long by forumIdProperty

    val forumProperty = SimpleStringProperty(forum)
    var forum: String by forumProperty

    val prefixIdProperty = SimpleStringProperty(prefixId)
    var prefixId: String by prefixIdProperty

    val starterProperty = SimpleStringProperty(starter)
    var starter: String by starterProperty

    val starterIdProperty = SimpleLongProperty(starterId)
    var starterId: Long by starterIdProperty

    val createdProperty = SimpleStringProperty(created)
    var created: String by createdProperty

    val lastPostProperty = SimpleStringProperty(lastPost)
    var lastPost: String by lastPostProperty

    val lastPostIdProperty = SimpleLongProperty(lastPostId)
    var lastPostId: Long by lastPostIdProperty

    val lastPosterProperty = SimpleStringProperty(lastPoster)
    var lastPoster: String by lastPosterProperty

    val replyCountProperty = SimpleIntegerProperty(replyCount)
    var replyCount: Int by replyCountProperty

    val viewsProperty = SimpleIntegerProperty(views)
    var views: Int by viewsProperty

    val openProperty = SimpleBooleanProperty(open)
    var open: Boolean by openProperty

    val stickyProperty = SimpleBooleanProperty(sticky)
    var sticky: Boolean by stickyProperty

    val newestPostIdProperty = SimpleLongProperty(newestPostId)
    var newestPostId: Long by newestPostIdProperty

    private val observableProperties: List<Observable> = listOf(
        idProperty,
        titleProperty,
        linkProperty,
        threadIdProperty,
        totalProperty,
        forumIdProperty,
        forumProperty,
        prefixIdProperty,
        starterProperty,
        starterIdProperty,
        createdProperty,
        lastPostProperty,
        lastPostIdProperty,
        lastPosterProperty,
        replyCountProperty,
        viewsProperty,
        openProperty,
        stickyProperty,
        newestPostIdProperty,
    )

    /** Copies every mapped entity field from [other] into this instance. */
    fun updateFrom(other: ThreadModel) {
        id = other.id
        title = other.title
        link = other.link
        threadId = other.threadId
        total = other.total
        forumId = other.forumId
        forum = other.forum
        prefixId = other.prefixId
        starter = other.starter
        starterId = other.starterId
        created = other.created
        lastPost = other.lastPost
        lastPostId = other.lastPostId
        lastPoster = other.lastPoster
        replyCount = other.replyCount
        views = other.views
        open = other.open
        sticky = other.sticky
        newestPostId = other.newestPostId
    }

    fun addChangeListener(listener: InvalidationListener) {
        observableProperties.forEach { it.addListener(listener) }
    }

    fun removeChangeListener(listener: InvalidationListener) {
        observableProperties.forEach { it.removeListener(listener) }
    }
}
