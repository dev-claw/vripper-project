package me.vripper.services

import me.vripper.model.ConnectionSettings
import me.vripper.model.ProxyType
import me.vripper.services.download.DownloadService
import me.vripper.utilities.ApplicationProperties
import org.apache.hc.client5.http.config.ConnectionConfig
import org.apache.hc.client5.http.config.RequestConfig
import org.apache.hc.client5.http.cookie.CookieStore
import org.apache.hc.client5.http.cookie.StandardCookieSpec
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient
import org.apache.hc.client5.http.impl.classic.HttpClients
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager
import org.apache.hc.core5.http.HttpHost
import org.apache.hc.core5.http.io.SocketConfig
import org.apache.hc.core5.pool.PoolConcurrencyPolicy
import org.apache.hc.core5.pool.PoolReusePolicy
import org.apache.hc.core5.util.TimeValue
import org.apache.hc.core5.util.Timeout
import java.io.Closeable
import java.net.InetSocketAddress

/**
 * Immutable HTTP client configuration. A new snapshot is built by [HttpClientFactory]
 * and swapped atomically by [HTTPService], so in-flight requests and configuration
 * reads never observe a partially rebuilt client.
 */
internal data class HttpClientConfig(
    val timeoutSeconds: Long = 30,
    val proxyType: ProxyType = ProxyType.NONE,
    val proxyHost: String = "",
    val proxyPort: Int = 1080,
) {
    companion object {
        fun from(settings: ConnectionSettings): HttpClientConfig = HttpClientConfig(
            timeoutSeconds = settings.timeout.toLong(),
            proxyType = settings.proxyType,
            proxyHost = settings.proxyHost,
            proxyPort = settings.proxyPort,
        )
    }
}

internal class HttpClientBundle(
    val client: CloseableHttpClient,
    val connectionManager: PoolingHttpClientConnectionManager,
) : Closeable {
    private var leases = 0
    private var retired = false
    private var closed = false

    /**
     * Leases the bundle for one request. A retired bundle refuses new leases so callers
     * re-read the current snapshot, while requests that already acquired it keep the
     * client open until they finish.
     */
    @Synchronized
    fun acquire(): Boolean {
        if (retired || closed) return false
        leases++
        return true
    }

    @Synchronized
    fun release() {
        if (leases > 0) leases--
        if (retired && leases == 0) closeLocked()
    }

    /** Retires this bundle and closes it once all in-flight requests release their leases. */
    @Synchronized
    fun retire() {
        retired = true
        if (leases == 0) closeLocked()
    }

    override fun close() {
        retire()
    }

    private fun closeLocked() {
        if (closed) return
        closed = true
        runCatching { client.close() }
        runCatching { connectionManager.close() }
    }
}

internal class HttpClientFactory(
    private val maxConnPerRoute: Int = DownloadService.MAX_POOL_SIZE,
    private val maxConnTotal: Int = DownloadService.MAX_POOL_SIZE * 2,
    private val connectionTtlMinutes: Long = 5L,
) {
    fun create(config: HttpClientConfig, cookieStore: CookieStore): HttpClientBundle {
        val trimmedProxyHost = config.proxyHost.trim()
        val httpProxy = if ((config.proxyType == ProxyType.HTTP || config.proxyType == ProxyType.HTTPS) &&
            trimmedProxyHost.isNotBlank()
        ) {
            HttpHost(config.proxyType.name.lowercase(), trimmedProxyHost, config.proxyPort)
        } else {
            null
        }
        val socketConfig = if (config.proxyType == ProxyType.SOCKS5 && trimmedProxyHost.isNotBlank()) {
            SocketConfig.custom()
                .setSocksProxyAddress(InetSocketAddress(trimmedProxyHost, config.proxyPort))
                .build()
        } else {
            SocketConfig.DEFAULT
        }
        val connectionConfig = ConnectionConfig.custom()
            .setConnectTimeout(Timeout.ofSeconds(config.timeoutSeconds))
            .setSocketTimeout(Timeout.ofSeconds(config.timeoutSeconds))
            .setTimeToLive(TimeValue.ofMinutes(connectionTtlMinutes))
            .build()
        val requestConfig = RequestConfig.custom()
            .setConnectionRequestTimeout(Timeout.ofSeconds(config.timeoutSeconds))
            .setCookieSpec(StandardCookieSpec.RELAXED)
            .build()
        val connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
            .setPoolConcurrencyPolicy(PoolConcurrencyPolicy.LAX)
            .setConnPoolPolicy(PoolReusePolicy.FIFO)
            .setDefaultConnectionConfig(connectionConfig)
            .setDefaultSocketConfig(socketConfig)
            .setMaxConnTotal(maxConnTotal)
            .setMaxConnPerRoute(maxConnPerRoute)
            .build()
        val builder = HttpClients.custom()
            .setConnectionManager(connectionManager)
            .setRedirectStrategy(DefaultRedirectStrategy.INSTANCE)
            .setUserAgent(ApplicationProperties.USER_AGENT)
            .disableAutomaticRetries()
            .setDefaultRequestConfig(requestConfig)
            .setDefaultCookieStore(cookieStore)
        httpProxy?.let { builder.setProxy(it) }
        return HttpClientBundle(builder.build(), connectionManager)
    }
}
