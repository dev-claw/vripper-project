package me.vripper.gui.tls

import me.vripper.tls.CertificateInspector
import me.vripper.tls.CertificateParseResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class TrustedAuthoritiesStoreTest {

    private val caBytes: ByteArray = checkNotNull(
        javaClass.getResourceAsStream("/tls/ca.pem"),
    ).use { it.readBytes() }

    private fun tempDir(): Path = Files.createTempDirectory("vripper-ca-store-test")

    @Test
    fun `imports a CA as PEM and lists it with stable metadata`() {
        val dir = tempDir()
        val store = TrustedAuthoritiesStore(dir)
        val certificate = (CertificateInspector.parse(caBytes) as CertificateParseResult.Success).parsed.certificate

        val imported = store.add(certificate)
        assertFalse(imported.alreadyPresent)
        assertTrue(Files.isRegularFile(imported.authority.file))
        assertEquals(dir, imported.authority.file.parent)
        assertTrue(imported.authority.file.fileName.toString().endsWith(".pem"))

        val listed = store.list()
        assertEquals(1, listed.size)
        assertEquals(imported.authority.info.fingerprintSha256, listed.single().info.fingerprintSha256)
        assertEquals("VRipper Test CA", listed.single().info.commonName)
        assertTrue(listed.single().info.isCertificateAuthority)
        assertEquals(1, store.certificates().size)
    }

    @Test
    fun `importing the same certificate twice is a no-op`() {
        val store = TrustedAuthoritiesStore(tempDir())
        val certificate = (CertificateInspector.parse(caBytes) as CertificateParseResult.Success).parsed.certificate
        val first = store.add(certificate)
        val second = store.add(certificate)
        assertTrue(second.alreadyPresent)
        assertEquals(first.authority.file, second.authority.file)
        assertEquals(1, store.list().size)
    }

    @Test
    fun `removing an authority deletes only its file`() {
        val dir = tempDir()
        val store = TrustedAuthoritiesStore(dir)
        val certificate = (CertificateInspector.parse(caBytes) as CertificateParseResult.Success).parsed.certificate
        val imported = store.add(certificate)
        assertTrue(store.remove(imported.authority))
        assertFalse(Files.exists(imported.authority.file))
        assertTrue(store.list().isEmpty())
        assertFalse(store.remove(imported.authority))
    }

    @Test
    fun `ignores non PEM files and malformed certificates in the folder`() {
        val dir = tempDir()
        Files.writeString(dir.resolve("notes.txt"), "not a certificate")
        Files.writeString(dir.resolve("broken.pem"), "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n")
        val store = TrustedAuthoritiesStore(dir)
        assertTrue(store.list().isEmpty())
        val certificate = (CertificateInspector.parse(caBytes) as CertificateParseResult.Success).parsed.certificate
        store.add(certificate)
        assertEquals(1, store.list().size)
    }
}
