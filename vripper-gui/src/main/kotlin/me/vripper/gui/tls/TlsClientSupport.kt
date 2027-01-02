package me.vripper.gui.tls

import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext
import me.vripper.tls.CertificateInfo
import me.vripper.tls.CertificateInspector
import me.vripper.tls.ParsedCertificate
import me.vripper.tls.TlsNameMatcher
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.*
import javax.net.ssl.*

enum class TrustSource { SYSTEM, IMPORTED }

class TlsDiagnostics {
    @Volatile var chain: List<X509Certificate> = emptyList()
    @Volatile var tlsProtocol: String? = null
    @Volatile var peerHost: String? = null
    @Volatile var trustSource: TrustSource? = null
    @Volatile var matchedAuthorityFingerprint: String? = null
    @Volatile var lastFailure: Throwable? = null

    fun reset() {
        chain = emptyList()
        tlsProtocol = null
        peerHost = null
        trustSource = null
        matchedAuthorityFingerprint = null
        lastFailure = null
    }
}

class CompositeTrustManager(
    private val system: X509TrustManager,
    private val imported: X509TrustManager?,
    private val importedCertificates: List<ParsedCertificate>,
    private val diagnostics: TlsDiagnostics,
) : X509ExtendedTrustManager() {

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        system.checkClientTrusted(chain, authType)
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) {
        callClient(system, chain, authType, socket)
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
        callClient(system, chain, authType, engine)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        checkServer(chain, authType, engine = null, socket = null)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) {
        checkServer(chain, authType, engine = null, socket = socket)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
        checkServer(chain, authType, engine = engine, socket = null)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> {
        val combined = LinkedHashMap<String, X509Certificate>()
        (system.acceptedIssuers.asList() + imported?.acceptedIssuers.orEmpty()).forEach { cert ->
            combined.putIfAbsent(cert.subjectX500Principal.name, cert)
        }
        return combined.values.toTypedArray()
    }

    private fun checkServer(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?, socket: Socket?) {
        record(chain, engine)
        var systemFailure: CertificateException? = null
        try {
            callServer(system, chain, authType, engine, socket)
            diagnostics.trustSource = TrustSource.SYSTEM
            diagnostics.matchedAuthorityFingerprint = null
            return
        } catch (e: CertificateException) {
            systemFailure = e
            diagnostics.lastFailure = e
        }
        val importedManager = imported
        if (importedManager != null) {
            try {
                callServer(importedManager, chain, authType, engine, socket)
                diagnostics.trustSource = TrustSource.IMPORTED
                diagnostics.matchedAuthorityFingerprint = matchImportedAuthority(chain)?.info?.fingerprintSha256
                return
            } catch (e: CertificateException) {
                // Keep the system failure as the primary diagnostic.
                if (systemFailure == null) diagnostics.lastFailure = e
            }
        }
        throw systemFailure ?: CertificateException("No trusted certificate path found")
    }

    private fun record(chain: Array<X509Certificate>, engine: SSLEngine?) {
        diagnostics.chain = chain.toList()
        if (engine != null) {
            runCatching { engine.peerHost }.getOrNull()?.takeIf { it.isNotBlank() }?.let {
                diagnostics.peerHost = it
            }
            val protocol = runCatching { engine.handshakeSession?.protocol }.getOrNull()
                ?: runCatching { engine.session?.protocol }.getOrNull()
            if (!protocol.isNullOrBlank() && !protocol.equals("NONE", ignoreCase = true)) {
                diagnostics.tlsProtocol = protocol
            }
        }
    }

    private fun matchImportedAuthority(chain: Array<X509Certificate>): ParsedCertificate? {
        val leaf = chain.firstOrNull()
        val last = chain.lastOrNull()
        return importedCertificates.firstOrNull { parsed ->
            chain.any { it.encoded.contentEquals(parsed.certificate.encoded) } ||
                parsed.info.subject == leaf?.issuerX500Principal?.name ||
                parsed.info.subject == last?.issuerX500Principal?.name
        }
    }

    private fun callServer(
        manager: X509TrustManager,
        chain: Array<X509Certificate>,
        authType: String,
        engine: SSLEngine?,
        socket: Socket?,
    ) {
        when {
            manager is X509ExtendedTrustManager && engine != null -> manager.checkServerTrusted(chain, authType, engine)
            manager is X509ExtendedTrustManager && socket != null -> manager.checkServerTrusted(chain, authType, socket)
            else -> manager.checkServerTrusted(chain, authType)
        }
    }

    private fun callClient(manager: X509TrustManager, chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
        if (manager is X509ExtendedTrustManager && engine != null) {
            manager.checkClientTrusted(chain, authType, engine)
        } else {
            manager.checkClientTrusted(chain, authType)
        }
    }

    private fun callClient(manager: X509TrustManager, chain: Array<X509Certificate>, authType: String, socket: Socket?) {
        if (manager is X509ExtendedTrustManager && socket != null) {
            manager.checkClientTrusted(chain, authType, socket)
        } else {
            manager.checkClientTrusted(chain, authType)
        }
    }
}

class TlsClientContext(
    val diagnostics: TlsDiagnostics,
    val sslContext: SslContext,
    private val systemTrustManager: X509TrustManager,
    private val importedTrustManager: X509TrustManager?,
    val importedCertificates: List<ParsedCertificate>,
) {
    /** Checks chain thumbprint validity without hostname matching. */
    fun isChainTrusted(chain: List<X509Certificate>): Boolean {
        if (chain.isEmpty()) return false
        val array = chain.toTypedArray()
        val authType = chain.first().publicKey.algorithm
        if (runCatching { systemTrustManager.checkServerTrusted(array, authType) }.isSuccess) return true
        val imported = importedTrustManager ?: return false
        return runCatching { imported.checkServerTrusted(array, authType) }.isSuccess
    }
}

object TlsClientSupport {

    fun prepare(store: TrustedAuthoritiesStore): TlsClientContext {
        val diagnostics = TlsDiagnostics()
        val system = systemTrustManager()
        val importedCerts = store.parsedCertificates()
        val imported = if (importedCerts.isEmpty()) null else importedTrustManager(importedCerts)
        val trustManager = CompositeTrustManager(system, imported, importedCerts, diagnostics)
        val sslContext = GrpcSslContexts.forClient()
            .trustManager(trustManager)
            .endpointIdentificationAlgorithm("HTTPS")
            .build()
        return TlsClientContext(diagnostics, sslContext, system, imported, importedCerts)
    }

    fun recordConnection(host: String, port: Int, context: TlsClientContext): TlsConnectionRecord? {
        val chain = context.diagnostics.chain
        if (chain.isEmpty()) return null
        val infos = chain.map { CertificateInspector.info(it) }
        val leaf = infos.first()
        val source = context.diagnostics.trustSource ?: TrustSource.SYSTEM
        val matched = context.diagnostics.matchedAuthorityFingerprint
            ?.let { fp -> context.importedCertificates.firstOrNull { it.info.fingerprintSha256 == fp } }
        val trustDisplay = when (source) {
            TrustSource.IMPORTED -> {
                val authorityName = matched?.info?.displayName
                    ?: chainInfosName(infos)
                    ?: "imported authority"
                "Imported CA · $authorityName"
            }

            TrustSource.SYSTEM -> {
                val rootName = infos.lastOrNull()?.let { rootLabel(it) }
                if (rootName.isNullOrBlank()) "System trust store" else "System trust store · $rootName"
            }
        }
        val trustShort = when (source) {
            TrustSource.IMPORTED -> matched?.info?.displayName ?: chainInfosName(infos) ?: "imported authority"
            TrustSource.SYSTEM -> "system trust store"
        }
        val version = formatProtocol(context.diagnostics.tlsProtocol)
        return TlsConnectionRecord(
            host = host,
            port = port,
            tlsVersion = version,
            leaf = leaf,
            chain = infos,
            trustSource = source,
            trustDisplay = trustDisplay,
            trustShort = trustShort,
            matchedAuthorityFingerprint = matched?.info?.fingerprintSha256,
            connectedAt = Instant.now(),
        )
    }

    private fun chainInfosName(infos: List<CertificateInfo>): String? =
        infos.asReversed().firstOrNull { it.isCertificateAuthority }?.displayName
            ?: infos.lastOrNull()?.displayName

    private fun rootLabel(info: CertificateInfo): String? {
        val issuerName = CertificateInspector.commonName(info.issuer) ?: info.issuer
        return issuerName.takeIf { it.isNotBlank() }
    }

    private fun formatProtocol(protocol: String?): String {
        val raw = protocol?.takeIf { it.isNotBlank() } ?: return "TLS"
        return raw.replace("TLSv", "TLS ").replace("SSLv", "SSL ")
    }

    private fun systemTrustManager(): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
            ?: error("JVM default trust store has no X.509 trust manager")
    }

    private fun importedTrustManager(parsed: List<ParsedCertificate>): X509TrustManager {
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType())
        keyStore.load(null, null)
        parsed.forEachIndexed { index, certificate ->
            keyStore.setCertificateEntry("vripper-ca-$index", certificate.certificate)
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(keyStore)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
            ?: error("Imported trust store has no X.509 trust manager")
    }
}

data class TlsConnectionRecord(
    val host: String,
    val port: Int,
    val tlsVersion: String,
    val leaf: CertificateInfo,
    val chain: List<CertificateInfo>,
    val trustSource: TrustSource,
    val trustDisplay: String,
    val trustShort: String,
    val matchedAuthorityFingerprint: String?,
    val connectedAt: Instant,
)

data class TlsFailedAttempt(
    val host: String,
    val port: Int,
    val reason: me.vripper.endpoint.TlsFailureReason,
    val message: String,
    val chain: List<CertificateInfo>,
    val attemptedAt: Instant,
) {
    val leaf: CertificateInfo? get() = chain.firstOrNull()
}

object TlsSessionRegistry {
    @Volatile
    var current: TlsConnectionRecord? = null
        private set

    @Volatile
    var lastFailure: TlsFailedAttempt? = null
        private set

    fun set(record: TlsConnectionRecord) {
        current = record
        lastFailure = null
    }

    fun recordFailure(attempt: TlsFailedAttempt) {
        current = null
        lastFailure = attempt
    }

    fun clear() {
        current = null
        lastFailure = null
    }
}

object TlsFailureClassifier {

    private val NOT_TLS_MARKERS = listOf(
        "unrecognized ssl message",
        "plaintext connection",
        "not an ssl/tls record",
        "does not look like a tls handshake",
        "invalid preface",
        "http/1.1",
    )

    fun classify(host: String, context: TlsClientContext, throwable: Throwable?): me.vripper.endpoint.EndpointFailure {
        val chain = context.diagnostics.chain
        val effectiveFailure = throwable ?: context.diagnostics.lastFailure
        if (chain.isNotEmpty()) {
            val infos = chain.map { CertificateInspector.info(it) }
            val leaf = infos.first()
            val now = Instant.now()
            infos.firstOrNull { it.isExpired(now) }?.let { expired ->
                return me.vripper.endpoint.EndpointFailure.Tls(
                    message = "Server certificate not valid after ${expired.validUntilText()} " +
                        "(issuer ${expired.issuer}). TLS handshake aborted before connecting.",
                    reason = me.vripper.endpoint.TlsFailureReason.EXPIRED,
                )
            }
            infos.firstOrNull { it.isNotYetValid(now) }?.let { pending ->
                return me.vripper.endpoint.EndpointFailure.Tls(
                    message = "Server certificate not valid before ${pending.validityRangeText().substringBefore(" – ")} " +
                        "(issuer ${pending.issuer}). TLS handshake aborted before connecting.",
                    reason = me.vripper.endpoint.TlsFailureReason.NOT_YET_VALID,
                )
            }
            if (!context.isChainTrusted(chain)) {
                return me.vripper.endpoint.EndpointFailure.Tls(
                    message = "Server certificate is issued by an untrusted authority (${leaf.issuer}). " +
                        "Import the issuing CA in Certificates & trust, then retry.",
                    reason = me.vripper.endpoint.TlsFailureReason.UNTRUSTED,
                )
            }
            if (!TlsNameMatcher.matches(host, leaf)) {
                val sans = leaf.subjectAltNames.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "no SANs"
                return me.vripper.endpoint.EndpointFailure.Tls(
                    message = "Certificate does not match $host (SANs: $sans). " +
                        "TLS handshake aborted before connecting.",
                    reason = me.vripper.endpoint.TlsFailureReason.HOSTNAME_MISMATCH,
                )
            }
        }
        val causes = (causeChain(throwable) + causeChain(context.diagnostics.lastFailure)).distinct()
        val messages = causes.mapNotNull { it.message }.joinToString(" ")
        val lower = messages.lowercase(Locale.ROOT)
        if (NOT_TLS_MARKERS.any { it in lower }) {
            return me.vripper.endpoint.EndpointFailure.Tls(
                message = "The server at $host did not respond as a TLS endpoint. " +
                    "Check that the port serves TLS, or switch this connection to Plain.",
                reason = me.vripper.endpoint.TlsFailureReason.NOT_TLS_SERVER,
            )
        }
        val securityFailure = causes.any {
            it is SSLException || it is GeneralSecurityException
        } || effectiveFailure is GeneralSecurityException
        if (securityFailure) {
            val detail = causes
                .firstOrNull { it is SSLException || it is GeneralSecurityException }
                ?.message
                ?.takeIf { it.isNotBlank() }
                ?: messages.takeIf { it.isNotBlank() }
            return me.vripper.endpoint.EndpointFailure.Tls(
                message = "TLS handshake failed" + if (detail != null) ": $detail" else ".",
                reason = me.vripper.endpoint.TlsFailureReason.HANDSHAKE_FAILED,
            )
        }
        val detail = messages.takeIf { it.isNotBlank() }
        return me.vripper.endpoint.EndpointFailure.Unavailable(
            if (detail != null) "Connection failed: $detail" else "Connection failed"
        )
    }

    private fun causeChain(throwable: Throwable?): List<Throwable> {
        val result = mutableListOf<Throwable>()
        var current = throwable
        var guard = 0
        while (current != null && guard < 32) {
            result.add(current)
            current = current.cause
            guard++
        }
        return result
    }
}
