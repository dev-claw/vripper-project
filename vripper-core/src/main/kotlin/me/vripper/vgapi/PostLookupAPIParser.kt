package me.vripper.vgapi

import dev.failsafe.Failsafe
import dev.failsafe.function.CheckedSupplier
import me.vripper.exception.PostParseException
import me.vripper.host.HostRegistry
import me.vripper.services.RetryPolicyService
import me.vripper.services.TaskService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory

internal class PostLookupAPIParser(
    private val siteProxy: String,
    private val threadId: Long,
    private val postId: Long,
    private val retryPolicyService: RetryPolicyService,
    private val feedClient: FeedClient,
    private val taskService: TaskService,
    private val hostRegistry: HostRegistry,
) {
    private val log by LoggerDelegate()

    @Throws(PostParseException::class)
    fun parse(): ThreadItem? = LogContext.withMdc(threadId = threadId, postId = postId) {
        log.debug("Parsing post $postId")
        val parameters = mapOf("postid" to postId.toString())
        taskService.increment()
        try {
            Failsafe.with(retryPolicyService.buildRetryPolicy<Any>("Failed to parse post $postId: ")).onFailure {
                log.error(
                    "Failed to process thread $threadId, post $postId", it.exception
                )
            }.get(CheckedSupplier {
                val handler = ThreadLookupAPIResponseHandler(siteProxy, expectedThreadId = threadId, hostRegistry = hostRegistry)
                val feedResponse = feedClient.get(parameters, threadId = threadId, postId = postId)
                ByteArrayInputStream(feedResponse.body).use {
                    factory.newSAXParser().parse(it, handler)
                    handler.result
                }
            })
        } catch (e: Exception) {
            throw PostParseException(e)
        } finally {
            taskService.decrement()
        }
    }

    companion object {
        private val factory = SAXParserFactory.newInstance()
    }
}