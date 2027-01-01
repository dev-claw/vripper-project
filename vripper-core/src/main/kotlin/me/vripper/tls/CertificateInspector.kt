package me.vripper.tls

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale
import javax.naming.ldap.LdapName

/** Parses PEM/DER public certificates and extracts display-safe metadata. */
object CertificateInspector {

    fun parseFile(path: Path): CertificateParseResult {
        val bytes = try {
            Files.readAllBytes(path)
        } catch (e: Exception) {
            return CertificateParseResult.Failure("Unable to read the selected file: ${e.message ?: path.fileName}")
        }
        return parse(bytes)
    }

    /** Parses all X.509 certificates in a PEM chain (used for server certificate files). */
    fun parseChain(bytes: ByteArray): List<X509Certificate> {
        val text = bytes.toString(Charsets.UTF_8)
        if (text.contains("PRIVATE KEY")) return emptyList()
        return runCatching {
            CertificateFactory.getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(bytes))
                .filterIsInstance<X509Certificate>()
        }.getOrDefault(emptyList())
    }

    /** Reads the leaf (first) certificate from a PEM/DER file, allowing a full chain. */
    fun parseLeafFile(path: Path): CertificateParseResult {
        val bytes = try {
            Files.readAllBytes(path)
        } catch (e: Exception) {
            return CertificateParseResult.Failure("Unable to read the selected file: ${e.message ?: path.fileName}")
        }
        val certificates = parseChain(bytes)
        if (certificates.isEmpty()) {
            return CertificateParseResult.Failure("The file does not contain a valid X.509 certificate.")
        }
        return CertificateParseResult.Success(
            ParsedCertificate(certificates.first(), info(certificates.first()))
        )
    }

    fun parse(bytes: ByteArray): CertificateParseResult {
        val text = bytes.toString(Charsets.UTF_8)
        if (text.contains("PRIVATE KEY")) {
            return CertificateParseResult.Failure(
                "This file contains a private key. Import only the public certificate (PEM or CRT)."
            )
        }
        val certificates = try {
            CertificateFactory.getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(bytes))
                .filterIsInstance<X509Certificate>()
        } catch (e: CertificateException) {
            return CertificateParseResult.Failure(
                "The selected file is not a valid PEM or DER X.509 certificate."
            )
        } catch (e: Exception) {
            return CertificateParseResult.Failure(
                "The selected file could not be parsed: ${e.message ?: "unknown format"}"
            )
        }
        return when (certificates.size) {
            0 -> CertificateParseResult.Failure("No X.509 certificate was found in the selected file.")
            1 -> CertificateParseResult.Success(
                ParsedCertificate(certificates.first(), info(certificates.first()))
            )
            else -> CertificateParseResult.Failure(
                "The file contains ${certificates.size} certificates. Import one certificate at a time."
            )
        }
    }

    fun info(certificate: X509Certificate): CertificateInfo {
        val subject = certificate.subjectX500Principal.name
        val issuer = certificate.issuerX500Principal.name
        val altNames = runCatching { certificate.subjectAlternativeNames }.getOrNull().orEmpty()
        val dns = altNames.mapNotNull { entry ->
            if ((entry.getOrNull(0) as? Int) == 2) entry.getOrNull(1)?.toString()?.takeIf { it.isNotBlank() } else null
        }.distinct()
        val ips = altNames.mapNotNull { entry ->
            if ((entry.getOrNull(0) as? Int) != 7) return@mapNotNull null
            when (val value = entry.getOrNull(1)) {
                is ByteArray -> runCatching { java.net.InetAddress.getByAddress(value).hostAddress }.getOrNull()
                is String -> value.takeIf { it.isNotBlank() }
                else -> null
            }
        }.distinct()
        return CertificateInfo(
            subject = subject,
            issuer = issuer,
            commonName = commonName(subject),
            notBefore = certificate.notBefore.toInstant(),
            notAfter = certificate.notAfter.toInstant(),
            fingerprintSha256 = fingerprintSha256(certificate.encoded),
            isCertificateAuthority = runCatching { certificate.basicConstraints >= 0 }.getOrDefault(false),
            dnsNames = dns,
            ipAddresses = ips,
        )
    }

    fun fingerprintSha256(encoded: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
        return digest.joinToString(":") { String.format(Locale.ROOT, "%02X", it) }
    }

    fun commonName(distinguishedName: String): String? = runCatching {
        LdapName(distinguishedName).rdns
            .firstOrNull { it.type.equals("CN", ignoreCase = true) }
            ?.value
            ?.toString()
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
