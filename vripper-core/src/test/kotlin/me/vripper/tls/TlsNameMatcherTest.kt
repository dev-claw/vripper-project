package me.vripper.tls

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class TlsNameMatcherTest {

    private fun certificate(
        dnsNames: List<String> = listOf("vripper.example.com", "*.example.com"),
        ipAddresses: List<String> = listOf("127.0.0.1", "::1"),
    ) = CertificateInfo(
        subject = "CN=ignored.example.com",
        issuer = "CN=Test CA",
        commonName = "ignored.example.com",
        notBefore = Instant.now().minusSeconds(3600),
        notAfter = Instant.now().plusSeconds(3600),
        fingerprintSha256 = "AA",
        isCertificateAuthority = false,
        dnsNames = dnsNames,
        ipAddresses = ipAddresses,
    )

    @Test
    fun `DNS names match exact and single-level wildcard SANs`() {
        val info = certificate()
        assertTrue(TlsNameMatcher.matches("vripper.example.com", info))
        assertTrue(TlsNameMatcher.matches("Vripper.Example.com", info))
        assertTrue(TlsNameMatcher.matches("media.example.com", info))
        assertFalse(TlsNameMatcher.matches("example.com", info))
        assertFalse(TlsNameMatcher.matches("a.b.example.com", info))
    }

    @Test
    fun `CN is ignored when no matching SAN exists`() {
        val info = certificate(dnsNames = listOf("other.example.com"))
        assertFalse(TlsNameMatcher.matches("ignored.example.com", info))
    }

    @Test
    fun `IP literals match only IP SANs`() {
        val info = certificate()
        assertTrue(TlsNameMatcher.matches("127.0.0.1", info))
        assertTrue(TlsNameMatcher.matches("[::1]", info))
        assertFalse(TlsNameMatcher.matches("127.0.0.2", info))
        assertFalse(TlsNameMatcher.matches("127.0.0.1.example.com", info))
    }
}
