package me.vripper.services

import kotlinx.coroutines.*
import me.vripper.exception.RateLimitedException
import me.vripper.model.ConnectionSettings
import me.vripper.utilities.RateLimitGate
import me.vripper.utilities.RateLimitPolicy
import org.apache.hc.client5.http.cookie.BasicCookieStore
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.apache.hc.core5.http.ClassicHttpRequest
import org.apache.hc.core5.http.ClassicHttpResponse
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference

internal class HTTPService(
    initialConfig: HttpClientConfig = HttpClientConfig(),
    private val clientFactory: HttpClientFactory = HttpClientFactory(),
) {
    companion object {
        val cookieStore = BasicCookieStore()
        private const val CONNECTION_EXPIRY_INTERVAL_MS = 300_000L
    }

    private var coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var connectionExpiryJob: Job? = null
    private var started = false
    private val resources = AtomicReference<HttpClientBundle?>(clientFactory.create(initialConfig, cookieStore))
    private val rateLimitGate = RateLimitGate()
    private var currentConfig: HttpClientConfig = initialConfig

    // Legacy staged builder state kept for callers/tests that configure step-by-step;
    // production flows use updateConfig/settings snapshot swapping instead.
    private var stagedConfig: HttpClientConfig = initialConfig

    fun <T> execute(
        request: ClassicHttpRequest,
        httpContext: HttpClientContext,
        beforeSend: () -> Unit = {},
        handler: (ClassicHttpResponse) -> T,
    ): T {
        val remainingMillis = rateLimitGate.remainingMillis(requestHost(request))
        if (remainingMillis > 0) {
            throw RateLimitedException(Duration.ofMillis(remainingMillis))
        }
        beforeSend()
        val bundle = acquireBundle()
        return try {
            bundle.client.execute(request, httpContext) { response ->
                if (response.code == 429) {
                    val retryAfter = RateLimitPolicy.parseRetryAfter(response.getFirstHeader("Retry-After")?.value)
                    rateLimitGate.record(
                        rateLimitHost(request, httpContext),
                        retryAfter ?: RateLimitPolicy.BASE_BACKOFF,
                    )
                    throw RateLimitedException(retryAfter)
                }
                handler(response)
            }
        } finally {
            bundle.release()
        }
    }

    private fun acquireBundle(): HttpClientBundle {
        while (true) {
            val bundle = checkNotNull(resources.get()) { "HTTP client is closed" }
            if (bundle.acquire()) {
                return bundle
            }
        }
    }

    /** Rebuilds the client from an immutable snapshot and swaps it in atomically. */
    fun updateConfig(config: HttpClientConfig) {
        val replacement = clientFactory.create(config, cookieStore)
        val previous = synchronized(this) {
            currentConfig = config
            stagedConfig = config
            resources.getAndSet(replacement)
        }
        if (previous != null && previous !== replacement) {
            previous.retire()
        }
    }

    fun updateSettings(settings: ConnectionSettings) =
        updateConfig(HttpClientConfig.from(settings))

    fun currentConfig(): HttpClientConfig = synchronized(this) { currentConfig }

    fun closeClient() {
        val previous = synchronized(this) { resources.getAndSet(null) }
        previous?.retire()
    }

    fun start() {
        synchronized(this) {
            started = true
            if (coroutineScope.coroutineContext[Job]?.isActive != true) {
                coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            }
            ensureExpiryJob()
        }
    }

    fun stop() {
        synchronized(this) {
            started = false
            connectionExpiryJob?.cancel()
            connectionExpiryJob = null
            coroutineScope.cancel()
        }
    }

    private fun ensureExpiryJob() {
        synchronized(this) {
            if (!started) {
                return
            }
            connectionExpiryJob?.cancel()
            connectionExpiryJob = coroutineScope.launch {
                while (isActive) {
                    runCatching { resources.get()?.connectionManager?.closeExpired() }
                    delay(CONNECTION_EXPIRY_INTERVAL_MS)
                }
            }
        }
    }

    /** Legacy staged configuration: request timeout. */
    fun buildRequestConfig(connectionTimeout: Long) {
        synchronized(this) {
            stagedConfig = stagedConfig.copy(timeoutSeconds = connectionTimeout)
        }
    }

    /** Legacy staged configuration: connection/socket timeout. */
    fun buildConnectionConfig(connectionTimeout: Long) {
        synchronized(this) {
            stagedConfig = stagedConfig.copy(timeoutSeconds = connectionTimeout)
        }
    }

    /** Legacy staged configuration: proxy/pool. */
    fun buildConnectionPool(
        proxyType: me.vripper.model.ProxyType = me.vripper.model.ProxyType.NONE,
        proxyHost: String = "",
        proxyPort: Int = 1080,
    ) {
        synchronized(this) {
            stagedConfig = stagedConfig.copy(
                proxyType = proxyType,
                proxyHost = proxyHost,
                proxyPort = proxyPort,
            )
        }
    }

    /** Legacy staged configuration: builds the accumulated config snapshot. */
    fun buildClientBuilder() {
        val config = synchronized(this) { stagedConfig }
        updateConfig(config)
    }
}

private fun requestHost(request: ClassicHttpRequest): String? =
    runCatching { request.uri?.host }.getOrNull() ?: request.authority?.hostName

internal fun rateLimitHost(request: ClassicHttpRequest, httpContext: HttpClientContext): String? {
    val redirects = httpContext.redirectLocations
    if (redirects != null && redirects.size() > 0) {
        redirects.getAll().lastOrNull()?.host?.let { return it }
    }
    return requestHost(request)
}
