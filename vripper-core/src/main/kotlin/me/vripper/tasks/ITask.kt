package me.vripper.tasks

interface ITask {
    suspend fun run(): TaskResult
    val title: String
    val category: TaskCategory
    val description: String
    val postEntityId: Long? get() = null
    val relatedPosts: List<TaskPostRef>
        get() = postEntityId?.let { listOf(TaskPostRef(postEntityId = it)) } ?: emptyList()
}
