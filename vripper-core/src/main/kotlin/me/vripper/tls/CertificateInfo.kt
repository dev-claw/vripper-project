package me.vripper.tls

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Presentation-neutral metadata for an X.509 certificate. */
data class CertificateInfo(
    val subject: String,
    val issuer: String,
    val commonName: String?,
    val notBefore: Instant,
    val notAfter: Instant,
    val fingerprintSha256: String,
    val isCertificateAuthority: Boolean,
    val dnsNames: List<String>,
    val ipAddresses: List<String>,
) {
    val subjectAltNames: List<String> get() = dnsNames + ipAddresses
    val displayName: String get() = commonName?.takeIf { it.isNotBlank() } ?: subject
    val isSelfSigned: Boolean get() = subject == issuer

    fun isExpired(now: Instant = Instant.now()): Boolean = now.isAfter(notAfter)
    fun isNotYetValid(now: Instant = Instant.now()): Boolean = now.isBefore(notBefore)
    fun daysLeft(now: Instant = Instant.now()): Long = ChronoUnit.DAYS.between(now, notAfter)
    fun validUntilText(): String = formatDate(notAfter)
    fun validityRangeText(): String = "${formatDate(notBefore)} – ${formatDate(notAfter)}"

    companion object {
        private val DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH).withZone(ZoneId.systemDefault())

        fun formatDate(instant: Instant): String = DATE_FORMAT.format(instant)
    }
}

data class ParsedCertificate(
    val certificate: java.security.cert.X509Certificate,
    val info: CertificateInfo,
)

sealed interface CertificateParseResult {
    data class Success(val parsed: ParsedCertificate) : CertificateParseResult
    data class Failure(val message: String) : CertificateParseResult
}
