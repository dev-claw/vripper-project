package me.vripper.gui.tls

import me.vripper.endpoint.EndpointFailure
import me.vripper.endpoint.TlsFailureReason
import me.vripper.tls.CertificateInspector
import me.vripper.tls.CertificateParseResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.security.cert.X509Certificate
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class TlsFailureClassifierTest {

    private val caBytes: ByteArray = checkNotNull(javaClass.getResourceAsStream("/tls/ca.pem")).use { it.readBytes() }
    private val serverBytes: ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/tls/server-good.pem")).use { it.readBytes() }

    private fun certificate(bytes: ByteArray): X509Certificate =
        (CertificateInspector.parse(bytes) as CertificateParseResult.Success).parsed.certificate

    private fun prepared(importCa: Boolean): TlsClientContext {
        val directory = Files.createTempDirectory("vripper-tls-classifier")
        val store = TrustedAuthoritiesStore(directory)
        if (importCa) store.add(certificate(caBytes))
        return TlsClientSupport.prepare(store)
    }

    @Test
    fun `classifies an untrusted chain`() {
        val context = prepared(importCa = false)
        context.diagnostics.chain = listOf(certificate(serverBytes), certificate(caBytes))
        val failure = TlsFailureClassifier.classify("127.0.0.1", context, null)
        assertTrue(failure is EndpointFailure.Tls)
        assertEquals(TlsFailureReason.UNTRUSTED, (failure as EndpointFailure.Tls).reason)
    }

    @Test
    fun `classifies a hostname mismatch against SANs`() {
        val context = prepared(importCa = true)
        context.diagnostics.chain = listOf(certificate(serverBytes), certificate(caBytes))
        val failure = TlsFailureClassifier.classify("vripper-other.example", context, null)
        assertTrue(failure is EndpointFailure.Tls)
        assertEquals(TlsFailureReason.HOSTNAME_MISMATCH, (failure as EndpointFailure.Tls).reason)
    }

    @Test
    fun `ignores CN-only names when SANs do not cover the host`() {
        val context = prepared(importCa = true)
        context.diagnostics.chain = listOf(certificate(serverBytes), certificate(caBytes))
        val cnOnly = TlsFailureClassifier.classify("vripper-test.local", context, null)
        assertTrue(cnOnly is EndpointFailure.Tls)
        assertEquals(TlsFailureReason.HOSTNAME_MISMATCH, (cnOnly as EndpointFailure.Tls).reason)
    }

    @Test
    fun `post-TLS failure with a verified chain is not reported as a handshake failure`() {
        val context = prepared(importCa = true)
        context.diagnostics.chain = listOf(certificate(serverBytes), certificate(caBytes))
        val failure = TlsFailureClassifier.classify("127.0.0.1", context, IllegalStateException("connection reset"))
        assertTrue(failure is EndpointFailure.Unavailable)
    }

    @Test
    fun `classifies plaintext response markers as NOT_TLS_SERVER`() {
        val context = prepared(importCa = false)
        val failure = TlsFailureClassifier.classify(
            "127.0.0.1",
            context,
            SSLException("Unrecognized SSL message, plaintext connection?"),
        )
        assertTrue(failure is EndpointFailure.Tls)
        assertEquals(TlsFailureReason.NOT_TLS_SERVER, (failure as EndpointFailure.Tls).reason)
    }

    @Test
    fun `classifies generic SSL exceptions as HANDSHAKE_FAILED`() {
        val context = prepared(importCa = false)
        val failure = TlsFailureClassifier.classify(
            "127.0.0.1",
            context,
            SSLHandshakeException("Remote host terminated the handshake"),
        )
        assertTrue(failure is EndpointFailure.Tls)
        assertEquals(TlsFailureReason.HANDSHAKE_FAILED, (failure as EndpointFailure.Tls).reason)
    }
}
