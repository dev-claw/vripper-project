package me.vripper.services

import kotlinx.coroutines.*
import me.vripper.exception.RateLimitedException
import me.vripper.model.ProxyType
import me.vripper.services.download.DownloadService
import me.vripper.utilities.ApplicationProperties
import me.vripper.utilities.RateLimitGate
import me.vripper.utilities.RateLimitPolicy
import org.apache.hc.client5.http.config.ConnectionConfig
import org.apache.hc.client5.http.config.RequestConfig
import org.apache.hc.client5.http.cookie.BasicCookieStore
import org.apache.hc.client5.http.cookie.StandardCookieSpec
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient
import org.apache.hc.client5.http.impl.classic.HttpClients
import org.apache.hc.client5.http.impl.io.BasicHttpClientConnectionManager
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder
import org.apache.hc.client5.http.io.HttpClientConnectionManager
import org.apache.hc.client5.http.protocol.HttpClientContext
import org.apache.hc.core5.http.ClassicHttpRequest
import org.apache.hc.core5.http.ClassicHttpResponse
import org.apache.hc.core5.http.HttpHost
import org.apache.hc.core5.http.io.SocketConfig
import org.apache.hc.core5.pool.PoolConcurrencyPolicy
import org.apache.hc.core5.pool.PoolReusePolicy
import org.apache.hc.core5.util.TimeValue
import org.apache.hc.core5.util.Timeout
import java.net.InetSocketAddress
import java.time.Duration

internal class HTTPService {
    companion object {
        val cookieStore = BasicCookieStore()

        // Enough for the download scheduler plus metadata/feed requests, while
        // still bounding the idle connection pool. Without an explicit cap the
        // pool grows with every distinct route seen over a long session.
        private const val MAX_CONN_PER_ROUTE = DownloadService.MAX_POOL_SIZE
        private const val MAX_CONN_TOTAL = DownloadService.MAX_POOL_SIZE * 2
        private const val CONNECTION_TTL_MINUTES = 5L
    }
    private var coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var pcm: HttpClientConnectionManager = BasicHttpClientConnectionManager()
    private var rc: RequestConfig = RequestConfig.DEFAULT
    private var cc: ConnectionConfig = ConnectionConfig.DEFAULT
    private var httpProxy: HttpHost? = null
    private var connectionExpiryJob: Job? = null
    private var client: CloseableHttpClient = HttpClients.custom()
        .disableAutomaticRetries()
        .build()
    private val rateLimitGate = RateLimitGate()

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
        return client.execute(request, httpContext) { response ->
            if (response.code == 429) {
                val retryAfter = RateLimitPolicy.parseRetryAfter(response.getFirstHeader("Retry-After")?.value)
                rateLimitGate.record(rateLimitHost(request, httpContext), retryAfter ?: RateLimitPolicy.BASE_BACKOFF)
                throw RateLimitedException(retryAfter)
            }
            handler(response)
        }
    }

    fun closeClient() {
        client.close()
    }

    fun start() {
        if (coroutineScope.coroutineContext[Job]?.isActive != true) {
            coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        }
    }

    fun stop() {
        connectionExpiryJob?.cancel()
        coroutineScope.cancel()
    }

    fun buildConnectionPool(
        proxyType: ProxyType = ProxyType.NONE,
        proxyHost: String = "",
        proxyPort: Int = 1080,
    ) {
        pcm.close()
        connectionExpiryJob?.cancel()
        val trimmedProxyHost = proxyHost.trim()
        httpProxy = if ((proxyType == ProxyType.HTTP || proxyType == ProxyType.HTTPS) &&
            trimmedProxyHost.isNotBlank()
        ) {
            HttpHost(proxyType.name.lowercase(), trimmedProxyHost, proxyPort)
        } else {
            null
        }
        val socketConfig = if (proxyType == ProxyType.SOCKS5 && trimmedProxyHost.isNotBlank()) {
            SocketConfig.custom()
                .setSocksProxyAddress(InetSocketAddress(trimmedProxyHost, proxyPort))
                .build()
        } else {
            SocketConfig.DEFAULT
        }
        pcm = PoolingHttpClientConnectionManagerBuilder.create()
            .setPoolConcurrencyPolicy(PoolConcurrencyPolicy.LAX)
            .setConnPoolPolicy(PoolReusePolicy.FIFO)
            .setDefaultConnectionConfig(cc)
            .setDefaultSocketConfig(socketConfig)
            .setMaxConnTotal(MAX_CONN_TOTAL)
            .setMaxConnPerRoute(MAX_CONN_PER_ROUTE)
            .build().also {
                connectionExpiryJob = coroutineScope.launch {
                    while (isActive) {
                        it.closeExpired()
                        delay(300_000)
                    }
                }
            }
    }

    fun buildRequestConfig(connectionTimeout: Long) {
        rc = RequestConfig.custom()
            .setConnectionRequestTimeout(Timeout.ofSeconds(connectionTimeout))
            .setCookieSpec(StandardCookieSpec.RELAXED)
            .build()
    }

    fun buildConnectionConfig(connectionTimeout: Long) {
        cc = ConnectionConfig.custom()
            .setConnectTimeout(Timeout.ofSeconds(connectionTimeout))
            .setSocketTimeout(Timeout.ofSeconds(connectionTimeout))
            .setTimeToLive(TimeValue.ofMinutes(CONNECTION_TTL_MINUTES))
            .build()
    }

    fun buildClientBuilder() {
        val builder = HttpClients.custom()
            .setConnectionManager(pcm)
            .setRedirectStrategy(DefaultRedirectStrategy.INSTANCE)
            .setUserAgent(ApplicationProperties.USER_AGENT)
            .disableAutomaticRetries()
            .setDefaultRequestConfig(rc)
            .setDefaultCookieStore(cookieStore)
        httpProxy?.let { builder.setProxy(it) }
        client = builder.build()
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
