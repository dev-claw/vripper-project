package me.vripper.services

import me.vripper.entities.PostEntity
import me.vripper.tasks.TaskFactory

internal class MetadataService(
    private val taskFactory: TaskFactory,
) {
    fun fetchMetadata(post: PostEntity) {
        taskFactory.scheduleMetadataFetch(post)
    }
}
