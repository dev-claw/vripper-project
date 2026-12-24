package me.vripper.tasks

import me.vripper.event.EventBus
import me.vripper.event.ThreadNewPostsEvent
import me.vripper.services.DataAccessService
import me.vripper.services.ThreadCacheService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.extractBaseUrl

internal class ThreadRefreshTask(
    private val dataAccessService: DataAccessService,
    private val threadCacheService: ThreadCacheService,
    private val eventBus: EventBus,
) : ITask {
    private val log by LoggerDelegate()

    override val title = "Refreshing thread library"

    override val category = TaskCategory.THREAD

    override val description = "Refreshing thread metadata without queueing posts"

    override suspend fun run(): TaskResult {
        val updated = mutableListOf<Long>()
        val failed = mutableListOf<Pair<Long, String>>()
        try {
            val threads = dataAccessService.findAllThreadsAsync()
            threads.forEach { thread ->
                LogContext.with(threadId = thread.threadId) {
                    try {
                        val siteProxy = thread.link.extractBaseUrl()
                        val refresh = threadCacheService.loadMetadata(
                            thread.threadId,
                            siteProxy,
                            thread.newestPostId,
                        )
                        if (refresh.error.isNotBlank()) {
                            failed.add(thread.threadId to refresh.error)
                        } else {
                            updated.add(thread.threadId)
                            if (thread.newestPostId > 0 && refresh.newestPostId > thread.newestPostId) {
                                eventBus.publishEvent(
                                    ThreadNewPostsEvent(
                                        threadId = thread.threadId,
                                        title = refresh.title.ifBlank { thread.title },
                                        link = thread.link,
                                        newPosts = (refresh.replyCount + 1 - thread.total).coerceAtLeast(1),
                                        subscription = false,
                                    )
                                )
                            }
                        }
                    } catch (e: Exception) {
                        log.error("Error when refreshing thread ${thread.threadId}", e)
                        failed.add(thread.threadId to (e.message ?: e.toString()))
                    }
                }
            }
            val status = if (failed.isNotEmpty()) TaskStatus.WARNING else TaskStatus.SUCCESS
            val result = buildString {
                append("Refreshed ")
                append(updated.size)
                append(" thread(s), failed ")
                append(failed.size)
                if (failed.isNotEmpty()) {
                    append('\n')
                    append("Failed:")
                    failed.forEach { (threadId, reason) ->
                        append("\n  - thread #").append(threadId).append(": ").append(reason)
                    }
                }
            }
            return TaskResult(status, result)
        } catch (e: Exception) {
            log.error("Error when refreshing threads", e)
            return TaskResult.failure(e.message ?: "Error when refreshing threads")
        }
    }
}
