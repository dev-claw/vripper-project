package me.vripper.tasks

interface ITask {
    suspend fun run()
    val title: String
    val category: TaskCategory
    val description: String
    val result: String
    val status: TaskStatus
    val postEntityId: Long? get() = null
    val relatedPosts: List<TaskPostRef>
        get() = postEntityId?.let { listOf(TaskPostRef(postEntityId = it)) } ?: emptyList()
}
