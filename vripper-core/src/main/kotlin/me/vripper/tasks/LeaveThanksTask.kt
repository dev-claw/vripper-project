package me.vripper.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.vripper.entities.PostEntity
import me.vripper.exception.VripperException
import me.vripper.services.HTTPService
import me.vripper.services.RetryPolicyService
import me.vripper.services.SettingsService
import me.vripper.utilities.LogContext
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.RequestLimit
import org.apache.hc.client5.http.classic.methods.HttpGet
import org.apache.hc.client5.http.classic.methods.HttpPost
import org.apache.hc.client5.http.entity.UrlEncodedFormEntity
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.apache.hc.core5.http.io.entity.EntityUtils
import org.apache.hc.core5.http.message.BasicNameValuePair
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

internal class LeaveThanksTask(
    private val postEntity: PostEntity,
    private val authenticated: Boolean,
    private val context: HttpClientContext
) : KoinComponent, ITask {
    private val log by LoggerDelegate()
    private val cm: HTTPService by inject()
    private val retryPolicyService: RetryPolicyService by inject()
    private val settingsService: SettingsService by inject()
    private val sharedToken: SharedSecurityToken by inject()
    private var status = TaskStatus.WAITING
    private var result = ""

    override fun getName() = "Leaving thanks"

    override fun getCategory() = TaskCategory.THANKS

    override fun getPostEntityId() = postEntity.id

    override fun getDescription() = "Leaving thanks for post #${postEntity.vgPostId}"

    override fun getResult() = result

    override fun getStatus() = status

    override suspend fun run() = LogContext.with(
        threadId = postEntity.vgThreadId,
        postId = postEntity.vgPostId,
    ) {
        status = TaskStatus.RUNNING
        if (!settingsService.settings.viperSettings.login || !authenticated) {
            status = TaskStatus.WARNING
            result = "Skipped: not authenticated with ViperGirls"
            return@with
        }
        if (!settingsService.settings.viperSettings.thanks) {
            status = TaskStatus.WARNING
            result = "Skipped: leaving thanks is disabled"
            return@with
        }
        try {
            val used = fetchSharedToken { sharedToken.current { fetchToken() } }
            var outcome = sendThanks(used)
            if (outcome.reply == ThanksReply.DEAD_TOKEN || outcome.reply == ThanksReply.ALREADY_THANKED) {
                log.info(
                    "Security token rejected or reply ambiguous for post #{}, refreshing shared token",
                    postEntity.vgPostId
                )
                outcome = sendThanks(fetchSharedToken { sharedToken.refresh(used) { fetchToken() } })
            }
            when (outcome.reply) {
                ThanksReply.CONFIRMED -> Unit
                ThanksReply.ALREADY_THANKED -> {
                    status = TaskStatus.SUCCESS
                    result = "Already thanked post #${postEntity.vgPostId}"
                    return@with
                }
                ThanksReply.DEAD_TOKEN ->
                    throw VripperException(
                        "Security token still rejected after refresh for post #${postEntity.vgPostId} (${outcome.detail})"
                    )

                ThanksReply.UNCONFIRMED ->
                    throw VripperException(
                        "Forum reply did not confirm the thanks for post #${postEntity.vgPostId} (${outcome.detail})"
                    )
            }
            status = TaskStatus.SUCCESS
            result = "Left thanks for post #${postEntity.vgPostId}"
        } catch (e: Exception) {
            if (e is CancellationException) {
                currentCoroutineContext().ensureActive()
            }
            status = TaskStatus.FAILURE
            result = "Failed to leave thanks for post #${postEntity.vgPostId}: ${e.message ?: e.toString()}"
            log.error("Failed to leave a thanks for $postEntity", e)
        }
    }

    private suspend fun fetchSharedToken(block: () -> String): String =
        retryPolicyService.retry(
            "Failed to fetch a forum security token for post #${postEntity.vgPostId}: "
        ) { block() }

    private fun fetchToken(): String {
        val page = HttpGet("${settingsService.settings.viperSettings.host}/").also { it.setAbsoluteRequestUri(true) }
        log.info("Refreshing security token: {}", page)
        return cm.execute(page, context, beforeSend = { RequestLimit.getPermit(1) }) { response ->
            if (response.code / 100 != 2) {
                throw VripperException("Unexpected response code '${response.code}' for $page")
            }
            val body = response.entity?.let { EntityUtils.toString(it) }
                ?: throw VripperException("Empty forum page while fetching security token from $page")
            SharedSecurityToken.extractFromPage(body)
        }
    }

    private enum class ThanksReply { CONFIRMED, ALREADY_THANKED, DEAD_TOKEN, UNCONFIRMED }

    private data class ThanksOutcome(val reply: ThanksReply, val detail: String)

    /**
     * CONFIRMED only when the forum's reply names the logged-in user; ALREADY_THANKED for an empty 2xx
     * reply (the caller refreshes and retries once before accepting it); DEAD_TOKEN when the token was
     * rejected; UNCONFIRMED for any other 2xx reply. Throws on any other failure.
     */
    private suspend fun sendThanks(token: String): ThanksOutcome {
        val postThanks = HttpPost("${settingsService.settings.viperSettings.host}/post_thanks.php").also {
            it.entity = UrlEncodedFormEntity(
                listOf(
                    BasicNameValuePair("do", "post_thanks_add"),
                    BasicNameValuePair("using_ajax", "1"),
                    BasicNameValuePair("p", postEntity.vgPostId.toString()),
                    BasicNameValuePair("securitytoken", token)
                )
            )
            it.setAbsoluteRequestUri(true)
        }
        log.info("Posting {}", postThanks)
        return retryPolicyService.retry(
            "Failed to leave thanks for post #${postEntity.vgPostId}: "
        ) {
            cm.execute(postThanks, context, beforeSend = { RequestLimit.getPermit(1) }) { response ->
                val body = response.entity?.let { EntityUtils.toString(it) } ?: ""
                log.info(
                    "Thanks reply for post #{}: HTTP {}, {}",
                    postEntity.vgPostId,
                    response.code,
                    body.take(300).replace(Regex("\\s+"), " ")
                )
                val detail = "HTTP ${response.code}: ${body.take(300).replace(Regex("\\s+"), " ")}"
                when {
                    SharedSecurityToken.isDeadTokenResponse(response.code, body) ->
                        ThanksOutcome(ThanksReply.DEAD_TOKEN, detail)

                    response.code / 100 != 2 ->
                        throw VripperException("Unexpected response code '${response.code}' for $postThanks")

                    SharedSecurityToken.confirmsThanks(body, settingsService.settings.viperSettings.username) ->
                        ThanksOutcome(ThanksReply.CONFIRMED, detail)

                    SharedSecurityToken.isAlreadyThankedReply(body) ->
                        ThanksOutcome(ThanksReply.ALREADY_THANKED, detail)

                    else -> ThanksOutcome(ThanksReply.UNCONFIRMED, detail)
                }
            }
        }
    }
}
