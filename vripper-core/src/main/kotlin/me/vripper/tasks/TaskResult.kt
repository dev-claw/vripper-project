package me.vripper.tasks

/** Immutable outcome of one task execution. */
data class TaskResult(
    val status: TaskStatus,
    val result: String = "",
) {
    companion object {
        fun success(result: String = "") = TaskResult(TaskStatus.SUCCESS, result)
        fun warning(result: String) = TaskResult(TaskStatus.WARNING, result)
        fun failure(result: String) = TaskResult(TaskStatus.FAILURE, result)
    }
}
