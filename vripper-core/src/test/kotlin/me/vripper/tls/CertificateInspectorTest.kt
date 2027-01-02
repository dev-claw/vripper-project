package me.vripper.tls

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class CertificateInspectorTest {

    private val certificatePem: ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/tls/test-cert.pem")).use { it.readBytes() }

    @Test
    fun `parses a PEM certificate with CA flag and SANs`() {
        val result = CertificateInspector.parse(certificatePem)
        assertTrue(result is CertificateParseResult.Success, (result as? CertificateParseResult.Failure)?.message)
        val info = (result as CertificateParseResult.Success).parsed.info
        assertEquals("vripper test CA", info.commonName)
        assertTrue(info.isCertificateAuthority)
        assertTrue(info.isSelfSigned)
        assertTrue(info.dnsNames.contains("vripper.example.com"))
        assertTrue(info.dnsNames.contains("*.example.com"))
        assertTrue(info.ipAddresses.contains("127.0.0.1"))
        assertFalse(info.isExpired())
        assertTrue(info.fingerprintSha256.matches(Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){31}$")))
    }

    @Test
    fun `parses DER encoded certificate`() {
        val parsed = (CertificateInspector.parse(certificatePem) as CertificateParseResult.Success).parsed
        val result = CertificateInspector.parse(parsed.certificate.encoded)
        assertTrue(result is CertificateParseResult.Success)
        assertEquals(parsed.info.fingerprintSha256, (result as CertificateParseResult.Success).parsed.info.fingerprintSha256)
    }

    @Test
    fun `rejects private key files`() {
        val pemKey = "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n".toByteArray()
        val result = CertificateInspector.parse(pemKey)
        assertTrue(result is CertificateParseResult.Failure)
        assertTrue((result as CertificateParseResult.Failure).message.contains("private key", ignoreCase = true))
    }

    @Test
    fun `rejects malformed and empty content`() {
        assertTrue(CertificateInspector.parse(ByteArray(0)) is CertificateParseResult.Failure)
        assertTrue(CertificateInspector.parse("not a certificate".toByteArray()) is CertificateParseResult.Failure)
        val twoCerts = certificatePem + certificatePem
        val result = CertificateInspector.parse(twoCerts)
        assertTrue(result is CertificateParseResult.Failure)
        assertTrue((result as CertificateParseResult.Failure).message.contains("2 certificates"))
    }

    @Test
    fun `leaf file allows a full chain while import parse rejects multiple`() {
        val file: Path = Files.createTempFile("vripper-chain", ".pem")
        try {
            Files.write(file, certificatePem + certificatePem)
            val leaf = CertificateInspector.parseLeafFile(file)
            assertTrue(leaf is CertificateParseResult.Success)
            assertEquals(
                (CertificateInspector.parse(certificatePem) as CertificateParseResult.Success).parsed.info.fingerprintSha256,
                (leaf as CertificateParseResult.Success).parsed.info.fingerprintSha256,
            )
            assertEquals(2, CertificateInspector.parseChain(Files.readAllBytes(file)).size)
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
