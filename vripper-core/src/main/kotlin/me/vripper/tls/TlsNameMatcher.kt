package me.vripper.tls

import java.net.InetAddress
import java.util.Locale

/**
 * Matches a connection host against certificate SANs. DNS names only match DNS
 * SANs and IP literals only match IP SANs; Subject CN is intentionally ignored.
 */
object TlsNameMatcher {

    fun matches(host: String, info: CertificateInfo): Boolean {
        val normalizedHost = host.trim().removeSurrounding("[", "]").trimEnd('.').lowercase(Locale.ROOT)
        if (normalizedHost.isEmpty()) return false
        val ip = normalizeIp(normalizedHost)
        if (ip != null) {
            return info.ipAddresses.any { address -> normalizeIp(address) == ip }
        }
        return info.dnsNames.any { name -> matchesDns(normalizedHost, name) }
    }

    private fun matchesDns(host: String, rule: String): Boolean {
        val pattern = rule.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (pattern.isEmpty()) return false
        if (!pattern.startsWith("*.")) return host == pattern
        val suffix = pattern.substring(1)
        if (!host.endsWith(suffix)) return false
        val prefix = host.removeSuffix(suffix)
        return prefix.isNotEmpty() && !prefix.contains('.')
    }

    private fun normalizeIp(value: String): String? {
        val trimmed = value.trim().removeSurrounding("[", "]")
        val looksIpv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(trimmed)
        if (!looksIpv4 && !trimmed.contains(':')) return null
        return runCatching { InetAddress.getByName(trimmed).hostAddress }.getOrNull()
    }
}
