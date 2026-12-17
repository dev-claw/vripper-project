package me.vripper.tasks

import me.vripper.entities.PostEntity
import me.vripper.exception.VripperException
import me.vripper.services.HTTPService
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
            val used = sharedToken.current { fetchToken() }
            var reply = sendThanks(used)
            if (reply == ThanksReply.DEAD_TOKEN) {
                log.info("Security token rejected for post #{}, refreshing shared token", postEntity.vgPostId)
                reply = sendThanks(sharedToken.refresh(used) { fetchToken() })
            }
            when (reply) {
                ThanksReply.CONFIRMED -> Unit
                ThanksReply.ALREADY_THANKED -> {
                    status = TaskStatus.SUCCESS
                    result = "Already thanked post #${postEntity.vgPostId}"
                    return@with
                }
                ThanksReply.DEAD_TOKEN ->
                    throw VripperException("Security token still rejected after refresh for post #${postEntity.vgPostId}")

                ThanksReply.UNCONFIRMED ->
                    throw VripperException("Forum reply did not confirm the thanks for post #${postEntity.vgPostId}")
            }
            status = TaskStatus.SUCCESS
            result = "Left thanks for post #${postEntity.vgPostId}"
        } catch (e: Exception) {
            status = TaskStatus.FAILURE
            result = "Failed to leave thanks for post #${postEntity.vgPostId}: ${e.message ?: e.toString()}"
            log.error("Failed to leave a thanks for $postEntity", e)
        }
    }

    private fun fetchToken(): String {
        val page = HttpGet("${settingsService.settings.viperSettings.host}/").also { it.setAbsoluteRequestUri(true) }
        RequestLimit.getPermit(1)
        log.info("Refreshing security token: {}", page)
        return cm.client.execute(page, context) { response ->
            if (response.code / 100 != 2) {
                throw VripperException("Unexpected response code '${response.code}' for $page")
            }
            SharedSecurityToken.extractFromPage(EntityUtils.toString(response.entity))
        }
    }

    private enum class ThanksReply { CONFIRMED, ALREADY_THANKED, DEAD_TOKEN, UNCONFIRMED }

    /**
     * CONFIRMED only when the forum's reply names the logged-in user; ALREADY_THANKED for an empty 2xx
     * reply (what the forum sends when this user already thanked the post); DEAD_TOKEN when the token
     * was rejected; UNCONFIRMED for any other 2xx reply. Throws on any other failure.
     */
    private fun sendThanks(token: String): ThanksReply {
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
        RequestLimit.getPermit(1)
        log.info("Posting {}", postThanks)
        return cm.client.execute(postThanks, context) { response ->
            val body = response.entity?.let { EntityUtils.toString(it) } ?: ""
            log.info("Thanks reply for post #{}: HTTP {}, {}", postEntity.vgPostId, response.code, body.take(300).replace(Regex("\\s+"), " "))
            when {
                SharedSecurityToken.isDeadTokenResponse(response.code, body) -> ThanksReply.DEAD_TOKEN
                response.code / 100 != 2 ->
                    throw VripperException("Unexpected response code '${response.code}' for $postThanks")

                SharedSecurityToken.confirmsThanks(body, settingsService.settings.viperSettings.username) -> ThanksReply.CONFIRMED
                SharedSecurityToken.isAlreadyThankedReply(body) -> ThanksReply.ALREADY_THANKED
                else -> ThanksReply.UNCONFIRMED
            }
        }
    }
}
