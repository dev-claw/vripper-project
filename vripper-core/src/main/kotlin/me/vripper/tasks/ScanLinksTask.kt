package me.vripper.tasks

import me.vripper.services.IPostCommandEndpoint
import me.vripper.services.SettingsService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.ParsedLinkLine
import me.vripper.utilities.ViperLinkParser

internal class ScanLinksTask(
    private val postLinks: String,
    private val origin: IPostCommandEndpoint.ScanOrigin,
    private val settingsService: SettingsService,
    private val taskFactory: TaskFactory,
) : ITask {

    private val log by LoggerDelegate()

    override val title = "Scanning links"

    override val category = TaskCategory.SCAN

    override val description = when (origin) {
        IPostCommandEndpoint.ScanOrigin.GENERIC -> "Scanning links"
        IPostCommandEndpoint.ScanOrigin.PASTED -> "Scanning pasted links"
        IPostCommandEndpoint.ScanOrigin.CLIPBOARD -> "Scanning clipboard links"
        IPostCommandEndpoint.ScanOrigin.DROPPED -> "Scanning dropped links"
    }

    override suspend fun run(): TaskResult {
        try {
            if (postLinks.isBlank()) {
                return TaskResult.warning("No links to scan")
            }
            val parsed = ViperLinkParser.parse(postLinks, settingsService.getProxies())
            parsed.lines.forEach { line ->
                if (line.kind == ParsedLinkLine.Kind.POST || line.kind == ParsedLinkLine.Kind.THREAD) {
                    LogContext.with(threadId = line.threadId, postId = line.postId) {
                        log.debug("Scanning: ${line.raw}")
                    }
                }
            }
            if (parsed.threads.isNotEmpty()) {
                taskFactory.submit(
                    taskFactory.threadLookup(parsed.threads, settingsService.settings)
                )
            }
            if (parsed.posts.isNotEmpty()) {
                taskFactory.submit(taskFactory.queueItems(parsed.posts))
            }
            val status = if (parsed.invalid.isNotEmpty()) TaskStatus.WARNING else TaskStatus.SUCCESS
            return TaskResult(status, summarize(parsed.threads.size, parsed.posts.size, parsed.invalid))
        } catch (e: Exception) {
            log.error("Error when scanning links", e)
            return TaskResult.failure(e.message ?: "Error when scanning links")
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
