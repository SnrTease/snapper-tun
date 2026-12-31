package dev.snrtease.snapper.config

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Pure JVM domain normalizer using only [java.net.URI] and [java.net.IDN].
 */
object DomainNormalizer {

    private val SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]*://")
    private val LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$")
    private val IPV4_SHAPE_REGEX = Regex("^\\d+(?:\\.\\d+){3}$")
    private val IPV6_CHARS_REGEX = Regex("^[0-9a-f:]+$")

    private const val MAX_DOMAIN_LENGTH = 253
    private const val MAX_LABEL_LENGTH = 63
    private const val MIN_PORT = 1
    private const val MAX_PORT = 65535

    enum class RejectionReason {
        BLANK,
        CONTAINS_WHITESPACE,
        INVALID_URI,
        MISSING_HOST,
        INVALID_PORT,
        IP_ADDRESS,
        MISSING_DOT,
        INVALID_LABEL,
        INVALID_LENGTH,
    }

    sealed interface NormalizationResult {
        data class Valid(val domain: String) : NormalizationResult
        data class Invalid(val reason: RejectionReason) : NormalizationResult
    }

    fun normalize(raw: String, allowIp: Boolean = false): String? =
        (normalizeDetailed(raw, allowIp) as? NormalizationResult.Valid)?.domain

    fun normalizeDetailed(raw: String, allowIp: Boolean = false): NormalizationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return NormalizationResult.Invalid(RejectionReason.BLANK)
        }
        if (trimmed.any { it.isWhitespace() }) {
            return NormalizationResult.Invalid(RejectionReason.CONTAINS_WHITESPACE)
        }

        val lowered = trimmed.lowercase(Locale.ROOT)

        // Reject (or return if allowed) bare IPv6 literals before adding a scheme.
        if (isValidIpv6Literal(lowered)) {
            return if (allowIp) {
                NormalizationResult.Valid(lowered)
            } else {
                NormalizationResult.Invalid(RejectionReason.IP_ADDRESS)
            }
        }

        val uriCandidate = prepareUriCandidate(lowered)
        val uri = try {
            URI(uriCandidate)
        } catch (_: URISyntaxException) {
            return NormalizationResult.Invalid(RejectionReason.INVALID_URI)
        }

        val rawAuthority = uri.rawAuthority
            ?.takeIf { it.isNotEmpty() }
            ?: return NormalizationResult.Invalid(RejectionReason.MISSING_HOST)

        // Strip optional userinfo (e.g. "user:pass@host:8443").
        val hostPort = rawAuthority.substringAfterLast('@')
        if (hostPort.isEmpty()) {
            return NormalizationResult.Invalid(RejectionReason.MISSING_HOST)
        }

        val extractedHost = extractHostAndValidatePort(hostPort)
        if (extractedHost is NormalizationResult.Invalid) {
            return extractedHost
        }
        var host = (extractedHost as NormalizationResult.Valid).domain

        // Handle bracketed IPv6 literals such as [::1] or [2001:db8::1].
        if (host.startsWith('[') && host.endsWith(']')) {
            val ipv6 = host.substring(1, host.length - 1)
            return if (isValidIpv6Literal(ipv6)) {
                if (allowIp) {
                    NormalizationResult.Valid(ipv6)
                } else {
                    NormalizationResult.Invalid(RejectionReason.IP_ADDRESS)
                }
            } else {
                NormalizationResult.Invalid(RejectionReason.INVALID_URI)
            }
        }

        if (host.startsWith("www.")) {
            host = host.removePrefix("www.")
        }
        if (host.endsWith('.')) {
            host = host.dropLast(1)
        }

        if (host.isEmpty()) {
            return NormalizationResult.Invalid(RejectionReason.MISSING_HOST)
        }

        if (IPV4_SHAPE_REGEX.matches(host)) {
            return if (isValidIpv4Literal(host)) {
                if (allowIp) {
                    NormalizationResult.Valid(host)
                } else {
                    NormalizationResult.Invalid(RejectionReason.IP_ADDRESS)
                }
            } else {
                NormalizationResult.Invalid(RejectionReason.INVALID_LABEL)
            }
        }

        val asciiHost = try {
            IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        } catch (_: IllegalArgumentException) {
            return NormalizationResult.Invalid(RejectionReason.INVALID_LABEL)
        }

        if (asciiHost.length > MAX_DOMAIN_LENGTH) {
            return NormalizationResult.Invalid(RejectionReason.INVALID_LENGTH)
        }
        if (!asciiHost.contains('.')) {
            return NormalizationResult.Invalid(RejectionReason.MISSING_DOT)
        }

        val labels = asciiHost.split('.')
        for (label in labels) {
            if (label.isEmpty() || label.length > MAX_LABEL_LENGTH || !LABEL_REGEX.matches(label)) {
                return NormalizationResult.Invalid(RejectionReason.INVALID_LABEL)
            }
        }

        val tld = labels.last()
        if (tld.length < 2 || tld.none { it in 'a'..'z' }) {
            return NormalizationResult.Invalid(RejectionReason.INVALID_LABEL)
        }

        return NormalizationResult.Valid(asciiHost)
    }

    private fun prepareUriCandidate(lowered: String): String {
        val withScheme = if (SCHEME_REGEX.containsMatchIn(lowered)) {
            lowered
        } else {
            "https://$lowered"
        }
        val schemeSeparatorIndex = withScheme.indexOf("://")
        val authorityStart = schemeSeparatorIndex + 3
        // Strip a single leading "*." right after scheme so java.net.URI accepts wildcard inputs.
        return if (withScheme.startsWith("*.", startIndex = authorityStart)) {
            withScheme.removeRange(authorityStart, authorityStart + 2)
        } else {
            withScheme
        }
    }

    private fun extractHostAndValidatePort(hostPort: String): NormalizationResult {
        if (hostPort.startsWith('[')) {
            val closeBracket = hostPort.indexOf(']')
            if (closeBracket < 0) {
                return NormalizationResult.Invalid(RejectionReason.INVALID_URI)
            }
            val host = hostPort.substring(0, closeBracket + 1)
            val rest = hostPort.substring(closeBracket + 1)
            if (rest.isNotEmpty()) {
                if (!rest.startsWith(':') || !isValidPort(rest.substring(1))) {
                    return NormalizationResult.Invalid(RejectionReason.INVALID_PORT)
                }
            }
            return NormalizationResult.Valid(host)
        }

        val colonIndex = hostPort.indexOf(':')
        if (colonIndex < 0) {
            return NormalizationResult.Valid(hostPort)
        }
        if (hostPort.indexOf(':', startIndex = colonIndex + 1) >= 0) {
            return NormalizationResult.Invalid(RejectionReason.INVALID_PORT)
        }
        val host = hostPort.substring(0, colonIndex)
        val portPart = hostPort.substring(colonIndex + 1)
        if (!isValidPort(portPart)) {
            return NormalizationResult.Invalid(RejectionReason.INVALID_PORT)
        }
        return NormalizationResult.Valid(host)
    }

    private fun isValidPort(portPart: String): Boolean {
        val port = portPart.toIntOrNull() ?: return false
        return port in MIN_PORT..MAX_PORT && portPart.all { it in '0'..'9' }
    }

    private fun isValidIpv4Literal(candidate: String): Boolean {
        val parts = candidate.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val value = part.toIntOrNull() ?: return@all false
            value in 0..255 && (part.length == 1 || !part.startsWith('0'))
        }
    }

    private fun isValidIpv6Literal(candidate: String): Boolean {
        if (!candidate.contains(':') || !IPV6_CHARS_REGEX.matches(candidate)) {
            return false
        }
        val doubleColonCount = candidate.windowed(2).count { it == "::" }
        if (doubleColonCount > 1 || candidate.contains(":::")) {
            return false
        }
        if ((candidate.startsWith(':') && !candidate.startsWith("::")) ||
            (candidate.endsWith(':') && !candidate.endsWith("::"))
        ) {
            return false
        }
        val parts = candidate.split(':').filter { it.isNotEmpty() }
        if (doubleColonCount == 0 && parts.size != 8) {
            return false
        }
        if (doubleColonCount == 1 && parts.size >= 8) {
            return false
        }
        return parts.all { it.length in 1..4 }
    }
}
