package me.vripper.tasks

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.vripper.entities.PostEntity
import me.vripper.model.PostIdentifier
import me.vripper.services.DataAccessService
import me.vripper.services.SettingsService
import me.vripper.services.ThreadCacheService
import me.vripper.services.download.DownloadService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.ViperLinks
import me.vripper.vgapi.PostItem
import me.vripper.vgapi.VgApiParserFactory

internal class QueueItemsTask(
    private val items: List<PostIdentifier>,
    private val dataAccessService: DataAccessService,
    private val settingsService: SettingsService,
    private val downloadService: DownloadService,
    private val threadCacheService: ThreadCacheService,
    private val parserFactory: VgApiParserFactory,
    private val taskFactory: TaskFactory,
) : ITask {
    private val log by LoggerDelegate()

    companion object {
        val lock = Mutex()
    }

    override val title = "Queuing posts"

    override val category = TaskCategory.QUEUE

    override val relatedPosts = items.map {
        TaskPostRef(
            postId = it.postId,
            threadId = it.threadId,
            url = ViperLinks.postUrl(it.siteProxy, it.threadId, it.postId),
        )
    }

    override val description = "Adding galleries to the download queue"

    override suspend fun run(): TaskResult {
        return lock.withLock {
            val total = items.size
            val toProcess = mutableListOf<PostItem>()
            val alreadyLoaded = mutableListOf<Long>()
            val failed = mutableListOf<Pair<Long, String>>()
            try {
                for ((siteProxy, threadId, postId) in items) {
                    LogContext.with(threadId = threadId, postId = postId) {
                        val link = ViperLinks.postUrl(siteProxy, threadId, postId)

                        if (dataAccessService.existsPostId(postId)) {
                            log.info("Post $postId already loaded")
                            alreadyLoaded.add(postId)
                            return@with
                        }

                        val threadItem = try {
                            threadCacheService.getIfPresent(siteProxy, threadId)
                                ?: parserFactory.postLookup(siteProxy, threadId, postId).parse()
                        } catch (e: Exception) {
                            log.error("Failed to load $link", e)
                            failed.add(postId to "Failed to load $link: ${e.message ?: e.toString()}")
                            return@with
                        }

                        when {
                            threadItem == null -> {
                                log.error("Failed to load $link")
                                failed.add(postId to "Failed to load $link")
                            }

                            threadItem.error.isNotBlank() -> {
                                log.error("Error loading $link: ${threadItem.error}")
                                failed.add(postId to "Error loading $link: ${threadItem.error}")
                            }

                            threadItem.postItemList.isEmpty() -> {
                                log.error("Nothing found for $link")
                                failed.add(postId to "Nothing found for $link")
                            }

                            else -> {
                                val postItem = threadItem.postItemList.firstOrNull { it.postId == postId }
                                if (postItem == null) {
                                    log.error("Unable to load $link")
                                    failed.add(postId to "Unable to load $link")
                                } else {
                                    toProcess.add(postItem)
                                }
                            }
                        }
                    }
                }

                if (toProcess.isEmpty()) {
                    return@withLock TaskResult.warning(
                        summarize(total, emptyList(), alreadyLoaded, failed)
                    )
                }

                val posts = try {
                    dataAccessService.newPosts(toProcess.toList())
                } catch (e: Exception) {
                    log.error("Error when saving galleries", e)
                    val result = buildString {
                        append("Failed to save ${toProcess.size} of $total post(s): ")
                        append(e.message ?: e.toString())
                        appendDetails(emptyList(), alreadyLoaded, failed)
                    }
                    return@withLock TaskResult.failure(result)
                }

                posts.forEach {
                    taskFactory.scheduleMetadataFetch(it)
                }
                if (settingsService.settings.downloadSettings.autoStart) {
                    downloadService.restartAll(posts)
                }

                val nonNormal = alreadyLoaded.isNotEmpty() || failed.isNotEmpty() || posts.size != toProcess.size
                val status = if (nonNormal) TaskStatus.WARNING else TaskStatus.SUCCESS
                TaskResult(status, summarize(total, posts, alreadyLoaded, failed))
            } catch (e: Exception) {
                log.error("Error when adding galleries", e)
                TaskResult.failure(e.message ?: "Error when adding galleries")
            }
        }
    }

    private fun summarize(
        total: Int,
        added: List<PostEntity>,
        alreadyLoaded: List<Long>,
        failed: List<Pair<Long, String>>,
    ): String = buildString {
        append("Processed ")
        append(added.size)
        append(" of ")
        append(total)
        append(" URL(s) - Added: ")
        append(added.size)
        append(", Already loaded: ")
        append(alreadyLoaded.size)
        append(", Failed: ")
        append(failed.size)
        appendDetails(added, alreadyLoaded, failed)
        if (added.isEmpty() && alreadyLoaded.isEmpty() && failed.isEmpty()) {
            append('\n')
            append("No posts matched the requested URLs")
        }
    }

    private fun StringBuilder.appendDetails(
        added: List<PostEntity>,
        alreadyLoaded: List<Long>,
        failed: List<Pair<Long, String>>,
    ) {
        if (added.isNotEmpty()) {
            append('\n')
            append("Added:")
            added.forEach {
                append('\n')
                append("  - #")
                append(it.vgPostId)
                append(" \"")
                append(it.postTitle)
                append("\" (")
                append(it.total)
                append(" image(s))")
            }
        }
        if (alreadyLoaded.isNotEmpty()) {
            append('\n')
            append("Already loaded: ")
            append(alreadyLoaded.joinToString(", ") { "#$it" })
        }
        if (failed.isNotEmpty()) {
            append('\n')
            append("Failed:")
            failed.forEach { (postId, reason) ->
                append('\n')
                append("  - #")
                append(postId)
                append(": ")
                append(reason)
            }
        }
    }
}
