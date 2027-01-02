package me.vripper.services

import me.vripper.entities.PostEntity
import me.vripper.event.EventBus
import me.vripper.event.VGUserLoginEvent
import me.vripper.exception.VripperException
import me.vripper.model.Settings
import me.vripper.tasks.LeaveThanksTask
import me.vripper.tasks.SharedSecurityToken
import me.vripper.utilities.LoggerDelegate
import me.vripper.utilities.RateLimitPolicy
import me.vripper.utilities.RequestLimit
import org.apache.hc.client5.http.classic.methods.HttpPost
import org.apache.hc.client5.http.cookie.BasicCookieStore
import org.apache.hc.client5.http.cookie.Cookie
import org.apache.hc.client5.http.entity.UrlEncodedFormEntity
import org.apache.hc.client5.http.impl.cookie.BasicClientCookie
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.apache.hc.core5.http.io.entity.EntityUtils
import org.apache.hc.core5.http.message.BasicNameValuePair
import java.util.concurrent.ConcurrentHashMap

internal class VGAuthService(
    private val cm: HTTPService,
    private val eventBus: EventBus,
    private val taskService: TaskService,
    private val settingsService: SettingsService,
    private val retryPolicyService: RetryPolicyService = RetryPolicyService(),
    private val sharedSecurityToken: SharedSecurityToken = SharedSecurityToken(),
) {
    private val log by LoggerDelegate()
    private val vgCookies: MutableList<Cookie> = mutableListOf()
    private val thanksRequested: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    var loggedUser = ""
    private var authenticated = false

    fun authenticate(settings: Settings) {
        if (!settings.viperSettings.login) {
            log.debug("Authentication option is disabled")
            synchronized(this) {
                authenticated = false
                loggedUser = ""
            }
            synchronized(vgCookies) {
                vgCookies.clear()
            }
            log.debug("[{}] Publishing event: VGUserLoginEvent", System.currentTimeMillis())
            eventBus.publishEvent(VGUserLoginEvent(loggedUser))
            return
        }
        val username = settings.viperSettings.username
        val password = settings.viperSettings.password
        if (username.isEmpty() || password.isEmpty()) {
            log.error("Cannot authenticate with ViperGirls credentials, username or password is empty")
            synchronized(this) {
                authenticated = false
                loggedUser = ""
            }
            synchronized(vgCookies) {
                vgCookies.clear()
            }
            log.debug("[{}] Publishing event: VGUserLoginEvent (empty credentials)", System.currentTimeMillis())
            eventBus.publishEvent(VGUserLoginEvent(loggedUser))
            return
        }
        val postAuth = HttpPost(settings.viperSettings.host + "/login.php?do=login").also {
            it.entity = UrlEncodedFormEntity(
                listOf(
                    BasicNameValuePair("vb_login_username", username),
                    BasicNameValuePair("cookieuser", "1"),
                    BasicNameValuePair("do", "login"),
                    BasicNameValuePair("vb_login_md5password", password)
                )
            )
            it.setAbsoluteRequestUri(true)
        }
        log.info("Authenticating: {}", postAuth)
        try {
            val context = HttpClientContext.create().apply {
                cookieStore =
                    BasicCookieStore()
            }
            cm.execute(postAuth, context, beforeSend = { RequestLimit.getPermit(1) }) { response ->
                if (response.code / 100 != 2) {
                    throw VripperException("Unexpected response code returned ${response.code}")
                }
                val responseBody = EntityUtils.toString(response.entity)
                log.debug("Authentication with ViperGirls response body:{}", responseBody)
            }

            val userIdCookie = context.cookieStore.cookies.find { it.name == "vg_userid" }
            val passwordCookie = context.cookieStore.cookies.find { it.name == "vg_password" }

            if (userIdCookie == null || passwordCookie == null) {
                log.error(
                    "Failed to authenticate user with {}, missing vg_userid/vg_password cookie",
                    settings.viperSettings.host
                )
                log.debug("[${System.currentTimeMillis()}] Publishing event: VGUserLoginEvent (missing cookies)")
                eventBus.publishEvent(VGUserLoginEvent(loggedUser))
                return
            }
            synchronized(vgCookies) {
                vgCookies.clear()
                vgCookies.add(BasicClientCookie(userIdCookie.name, userIdCookie.value).apply {
                    domain = userIdCookie.domain
                })
                vgCookies.add(BasicClientCookie(passwordCookie.name, passwordCookie.value).apply {
                    domain = passwordCookie.domain
                })
            }
        } catch (e: Exception) {
            if (RateLimitPolicy.findRateLimit(e) != null) {
                log.warn("Deferring authentication for {}: {}", settings.viperSettings.host, e.message)
                return
            }
            log.error(
                "Failed to authenticate user with " + settings.viperSettings.host, e
            )
            synchronized(this) {
                authenticated = false
                loggedUser = ""
            }
            log.debug("[{}] Publishing event: VGUserLoginEvent (exception)", System.currentTimeMillis())
            eventBus.publishEvent(VGUserLoginEvent(loggedUser))
            return
        }
        synchronized(this) {
            authenticated = true
            loggedUser = username
        }
        log.debug("[{}] Publishing event: VGUserLoginEvent for user {}", System.currentTimeMillis(), username)
        eventBus.publishEvent(VGUserLoginEvent(loggedUser))
        log.info("Successfully logged in as: {}", loggedUser)
    }

    /**
     * Sends thanks at most once per post, and only once the configured percentage of its
     * images has been downloaded. Safe to call repeatedly as a post progresses.
     */
    fun leaveThanks(postEntity: PostEntity) {
        if (!settingsService.settings.viperSettings.login || !authenticated || !settingsService.settings.viperSettings.thanks) {
            return
        }
        val threshold = settingsService.settings.viperSettings.thanksThreshold
        if (postEntity.done * 100L < postEntity.total.toLong() * threshold) {
            return
        }
        if (!thanksRequested.add(postEntity.id)) {
            return
        }
        val context = createVgContext()
        taskService.submit(
            LeaveThanksTask(
                postEntity,
                authenticated,
                context,
                cm,
                retryPolicyService,
                settingsService,
                sharedSecurityToken,
            )
        )
    }

    fun createVgContext(): HttpClientContext {
        val context = HttpClientContext().apply { cookieStore = BasicCookieStore() }
        synchronized(vgCookies) {
            if (authenticated && vgCookies.isNotEmpty()) {
                vgCookies.forEach { c -> context.cookieStore.addCookie(c) }
            }
        }
        return context
    }

    fun isAuthenticated(): Boolean = synchronized(this) { authenticated }

    fun cacheIdentity(): String = synchronized(this) {
        if (authenticated) "user:$loggedUser" else "anonymous"
    }

    fun createClickContext(): HttpClientContext {
        val context = HttpClientContext().apply { cookieStore = BasicCookieStore() }
        synchronized(vgCookies) {
            if (authenticated && vgCookies.isNotEmpty()) {
                vgCookies.forEach { c ->
                    context.cookieStore.addCookie(
                        BasicClientCookie(
                            c.name,
                            c.value
                        ).apply { domain = "viper.click" })
                }
            }
        }
        return context
    }
}