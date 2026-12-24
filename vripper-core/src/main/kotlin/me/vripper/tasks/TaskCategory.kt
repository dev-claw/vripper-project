package me.vripper.tasks

enum class TaskCategory(val displayName: String) {
    METADATA("Metadata"),
    THANKS("Thanks"),
    QUEUE("Queue"),
    RENAME("Rename"),
    SCAN("Scan"),
    THREAD("Thread"),
    AUTOMATION("Automation"),
    PROCESSING("Processing");

    override fun toString(): String = displayName
}