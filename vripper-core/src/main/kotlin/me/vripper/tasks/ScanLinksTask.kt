package me.vripper.tasks

import me.vripper.model.PostIdentifier
import me.vripper.model.ThreadIdentifier
import me.vripper.services.IPostCommandEndpoint
import me.vripper.services.SettingsService
import me.vripper.services.TaskService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.regex.Pattern

internal class ScanLinksTask(
    private val postLinks: String,
    private val origin: IPostCommandEndpoint.ScanOrigin,
) : KoinComponent, ITask {

    private val log by LoggerDelegate()
    private val settingsService: SettingsService by inject()
    private val taskService: TaskService by inject()
    override var status = TaskStatus.WAITING
        private set

    override var result = ""
        private set

    override val title = "Scanning links"

    override val category = TaskCategory.SCAN

    override val description = when (origin) {
        IPostCommandEndpoint.ScanOrigin.GENERIC -> "Scanning links"
        IPostCommandEndpoint.ScanOrigin.PASTED -> "Scanning pasted links"
        IPostCommandEndpoint.ScanOrigin.CLIPBOARD -> "Scanning clipboard links"
        IPostCommandEndpoint.ScanOrigin.DROPPED -> "Scanning dropped links"
    }

    override suspend fun run() {
        status = TaskStatus.RUNNING
        try {
            if (postLinks.isBlank()) {
                status = TaskStatus.WARNING
                result = "No links to scan"
                return
            }
            val postsFound = mutableListOf<PostIdentifier>()
            val threadFound = mutableListOf<ThreadIdentifier>()
            val invalid = mutableListOf<String>()
            val urlList = postLinks.split(Pattern.compile("\\r?\\n")).dropLastWhile { it.isBlank() }.map { it.trim() }
                .filter { it.isNotEmpty() }
            val proxies = settingsService.getProxies()
            for (link in urlList) {
                val matchingProxy = proxies.find { link.startsWith(it) }
                if (matchingProxy == null) {
                    invalid.add(link)
                    continue
                }
                var threadId: Long
                var postId: Long?
                val m = Pattern.compile(
                    Pattern.quote(matchingProxy) + "/threads/(\\d+)((.*p=)(\\d+))?"
                ).matcher(link)
                if (m.find()) {
                    threadId = m.group(1).toLong()
                    postId = m.group(4)?.toLong()
                    LogContext.with(threadId = threadId, postId = postId) {
                        log.debug("Scanning: $link")
                        if (postId == null) {
                            threadFound.add(ThreadIdentifier(matchingProxy, threadId))
                        } else {
                            postsFound.add(PostIdentifier(matchingProxy, threadId, postId))
                        }
                    }
                } else {
                    log.error("Invalid link $link, link is missing the threadId")
                    invalid.add(link)
                    continue
                }
            }
            if (threadFound.isNotEmpty()) {
                taskService.submit(
                    ThreadLookupTask(
                        threadFound, settingsService.settings
                    )
                )
            }
            if (postsFound.isNotEmpty()) {
                taskService.submit(
                    QueueItemsTask(
                        postsFound
                    )
                )
            }
            status = if (invalid.isNotEmpty()) TaskStatus.WARNING else TaskStatus.SUCCESS
            result = summarize(threadFound.size, postsFound.size, invalid)
        } catch (e: Exception) {
            status = TaskStatus.FAILURE
            result = e.message ?: "Error when scanning links"
            log.error("Error when scanning links", e)
        }
    }

    private fun summarize(
        threadCount: Int,
        postCount: Int,
        invalid: List<String>,
    ): String = buildString {
        append("Found ")
        append(threadCount)
        append(" thread(s) and ")
        append(postCount)
        append(" post(s)")
        if (invalid.isNotEmpty()) {
            append('\n')
            append("Ignored ${invalid.size} invalid link(s):")
            invalid.forEach {
                append('\n')
                append("  - ")
                append(it)
            }
        }
    }
}
