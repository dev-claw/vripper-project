package me.vripper.gui.components

import javafx.beans.property.SimpleObjectProperty
import javafx.beans.property.SimpleStringProperty
import me.vripper.tasks.TaskCategory

object Shared {
    val postsSearchInput = SimpleStringProperty("")
    val threadsSearchInput = SimpleStringProperty("")
    val subscriptionsSearchInput = SimpleStringProperty("")
    val tasksSearchInput = SimpleStringProperty("")
    val logsSearchInput = SimpleStringProperty("")
    val logsThreadIdInput = SimpleStringProperty("")
    val logsPostIdInput = SimpleStringProperty("")
    val threadQuickFilter = SimpleObjectProperty(ThreadQuickFilter.ALL)
    val subscriptionQuickFilter = SimpleObjectProperty(ThreadQuickFilter.ALL)
    val taskQuickFilter = SimpleObjectProperty(TaskQuickFilter.ALL)
    val taskCategoryFilter = SimpleObjectProperty<TaskCategory?>(null)
    val logQuickFilter = SimpleObjectProperty(LogQuickFilter.ALL)
}
