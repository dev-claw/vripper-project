package me.vripper.gui.components

enum class ThreadQuickFilter(val label: String) {
    ALL("All"),
    OPEN("Open"),
    LOCKED("Locked"),
    STICKY("Sticky"),
}

enum class PostQuickFilter(val label: String) {
    ALL("All"),
    WITH_IMAGES("With images"),
    NO_IMAGES("No images"),
}

enum class TaskQuickFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    SUCCESS("Success"),
    ISSUES("Issues"),
}

enum class LogQuickFilter(val label: String) {
    ALL("All"),
    ERRORS("Errors"),
    WARNINGS("Warnings"),
    INFO("Info"),
    DEBUG("Debug"),
}
