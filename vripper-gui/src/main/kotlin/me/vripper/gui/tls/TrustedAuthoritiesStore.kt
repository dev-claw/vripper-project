package me.vripper.gui.tls

import me.vripper.tls.CertificateInfo
import me.vripper.tls.CertificateInspector
import me.vripper.tls.CertificateParseResult
import me.vripper.tls.ParsedCertificate
import me.vripper.utilities.ApplicationProperties
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.*

data class TrustedAuthority(
    val file: Path,
    val info: CertificateInfo,
    val importedAt: Instant,
)

data class TrustedAuthorityImport(
    val authority: TrustedAuthority,
    val alreadyPresent: Boolean,
)

/**
 * User-local trust anchors stored as PEM files under `${VRIPPER_DIR}/trust/ca`.
 * Nothing here touches the operating system trust store.
 */
class TrustedAuthoritiesStore(
    val directory: Path = defaultDirectory(),
) {
    fun list(): List<TrustedAuthority> = listParsed().map { it.first }

    fun parsedCertificates(): List<ParsedCertificate> = listParsed().map { it.second }

    private fun listParsed(): List<Pair<TrustedAuthority, ParsedCertificate>> {
        if (!Files.isDirectory(directory)) return emptyList()
        val files = runCatching {
            Files.list(directory).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".pem", ignoreCase = true) }
                    .toList()
            }
        }.getOrDefault(emptyList())
        return files.mapNotNull { file ->
            when (val result = CertificateInspector.parseFile(file)) {
                is CertificateParseResult.Success -> TrustedAuthority(
                    file = file,
                    info = result.parsed.info,
                    importedAt = runCatching { Files.getLastModifiedTime(file).toInstant() }
                        .getOrDefault(Instant.EPOCH),
                ) to result.parsed

                is CertificateParseResult.Failure -> null
            }
        }.sortedWith(
            compareBy(
                { it.first.info.displayName.lowercase(Locale.ROOT) },
                { it.first.file.fileName.toString() },
            )
        )
    }

    fun certificates(): List<X509Certificate> = parsedCertificates().map { it.certificate }

    fun add(certificate: X509Certificate): TrustedAuthorityImport {
        val info = CertificateInspector.info(certificate)
        list().firstOrNull { it.info.fingerprintSha256 == info.fingerprintSha256 }?.let { existing ->
            return TrustedAuthorityImport(existing, alreadyPresent = true)
        }
        Files.createDirectories(directory)
        val name = "${sanitizeToken(info.commonName ?: info.subject)}-${fingerprintToken(info.fingerprintSha256)}.pem"
        val target = directory.resolve(name)
        val encoded = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded)
        val pem = "-----BEGIN CERTIFICATE-----\n$encoded\n-----END CERTIFICATE-----\n"
        val temp = Files.createTempFile(directory, ".trust-", ".tmp")
        try {
            Files.writeString(temp, pem)
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        val importedAt = runCatching { Files.getLastModifiedTime(target).toInstant() }
            .getOrDefault(Instant.now())
        return TrustedAuthorityImport(
            TrustedAuthority(file = target, info = info, importedAt = importedAt),
            alreadyPresent = false,
        )
    }

    fun remove(authority: TrustedAuthority): Boolean = runCatching {
        Files.deleteIfExists(authority.file)
    }.getOrDefault(false)

    companion object {
        fun defaultDirectory(): Path = ApplicationProperties.VRIPPER_DIR.resolve("trust").resolve("ca")

        fun default(): TrustedAuthoritiesStore = TrustedAuthoritiesStore(defaultDirectory())

        internal fun sanitizeToken(raw: String): String {
            val cleaned = raw.trim()
                .lowercase(Locale.ROOT)
                .replace(Regex("""[^a-z0-9._-]+"""), "-")
                .trim('-', '.')
                .take(40)
            return cleaned.ifBlank { "ca" }
        }

        private fun fingerprintToken(fingerprint: String): String =
            fingerprint.replace(":", "").take(8).lowercase(Locale.ROOT)
    }
}
