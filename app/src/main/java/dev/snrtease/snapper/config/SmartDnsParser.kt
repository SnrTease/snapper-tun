package dev.snrtease.snapper.config

import dev.snrtease.snapper.data.SmartDnsProtocol
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Pure-JVM parser and validator for user-provided DoT (`tls`) and DoH (`https`) endpoints.
 * Never uses `android.net.Uri` and never hardcodes third-party Smart DNS servers.
 */
object SmartDnsParser {

    const val DEFAULT_DOT_PORT = 853
    const val DEFAULT_DOH_PORT = 443
    const val DEFAULT_DOH_PATH = "/dns-query"

    sealed interface ParsedEndpoint {
        val host: String
        val port: Int
        val canonicalServer: String

        data class Dot(
            override val host: String,
            override val port: Int,
            override val canonicalServer: String,
        ) : ParsedEndpoint

        data class Doh(
            override val host: String,
            override val port: Int,
            val path: String,
            override val canonicalServer: String,
        ) : ParsedEndpoint
    }

    sealed interface ParseResult {
        data class Valid(val endpoint: ParsedEndpoint) : ParseResult
        data class Invalid(val message: String) : ParseResult
    }

    fun parse(protocol: SmartDnsProtocol, raw: String): ParseResult = when (protocol) {
        SmartDnsProtocol.DOT -> parseDot(raw)
        SmartDnsProtocol.DOH -> parseDoh(raw)
    }

    fun parseDot(raw: String): ParseResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return ParseResult.Invalid("Введите адрес DoT-сервера")
        }
        if (trimmed.any(Char::isWhitespace)) {
            return ParseResult.Invalid("Адрес не должен содержать пробелы")
        }

        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return ParseResult.Invalid("Для DoT укажите хост или tls://host[:port]")
        }
        if (lower.contains("://") && !lower.startsWith("tls://")) {
            return ParseResult.Invalid("Поддерживается только схема tls:// или имя хоста")
        }

        val uriCandidate = if (lower.startsWith("tls://")) trimmed else "tls://$trimmed"
        val uri = try {
            URI(uriCandidate)
        } catch (_: URISyntaxException) {
            return ParseResult.Invalid("Некорректный адрес DoT-сервера")
        }

        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return ParseResult.Invalid("Адрес DoT не должен содержать логин/пароль")
        }
        if (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/") {
            return ParseResult.Invalid("Адрес DoT не должен содержать путь")
        }
        if (!uri.rawQuery.isNullOrEmpty() || !uri.rawFragment.isNullOrEmpty()) {
            return ParseResult.Invalid("Адрес DoT не должен содержать параметры или #")
        }

        val host = normalizeServerHost(uri.host)
            ?: return ParseResult.Invalid("Укажите корректный домен или IP для DoT")

        val port = extractPort(uriCandidate, uri.port, DEFAULT_DOT_PORT)
            ?: return ParseResult.Invalid("Порт должен быть от 1 до 65535")

        val formattedHost = if (host.contains(':')) "[$host]" else host
        val canonical = if (port == DEFAULT_DOT_PORT) formattedHost else "$formattedHost:$port"
        return ParseResult.Valid(ParsedEndpoint.Dot(host = host, port = port, canonicalServer = canonical))
    }

    fun parseDoh(raw: String): ParseResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return ParseResult.Invalid("Введите URL DoH-сервера (https://...)")
        }
        if (trimmed.any(Char::isWhitespace)) {
            return ParseResult.Invalid("URL не должен содержать пробелы")
        }

        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("http://")) {
            return ParseResult.Invalid("DoH требует https:// (http:// запрещён)")
        }
        if (!lower.startsWith("https://")) {
            return ParseResult.Invalid("DoH URL должен начинаться с https://")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            return ParseResult.Invalid("Некорректный URL DoH-сервера")
        }

        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return ParseResult.Invalid("URL DoH не должен содержать логин/пароль")
        }
        if (!uri.rawFragment.isNullOrEmpty()) {
            return ParseResult.Invalid("URL DoH не должен содержать фрагмент #")
        }

        val host = normalizeServerHost(uri.host)
            ?: return ParseResult.Invalid("Укажите корректный домен или IP в URL DoH")

        val port = extractPort(trimmed, uri.port, DEFAULT_DOH_PORT)
            ?: return ParseResult.Invalid("Порт должен быть от 1 до 65535")

        val rawPath = uri.rawPath?.trim().orEmpty()
        val path = when {
            rawPath.isEmpty() || rawPath == "/" -> DEFAULT_DOH_PATH
            rawPath.startsWith("/") -> rawPath
            else -> "/$rawPath"
        }

        val formattedHost = if (host.contains(':')) "[$host]" else host
        val portSuffix = if (port == DEFAULT_DOH_PORT) "" else ":$port"
        val canonical = "https://$formattedHost$portSuffix$path"
        return ParseResult.Valid(
            ParsedEndpoint.Doh(
                host = host,
                port = port,
                path = path,
                canonicalServer = canonical,
            ),
        )
    }

    fun isIpLiteral(host: String): Boolean {
        val clean = host.removePrefix("[").removeSuffix("]")
        if (clean.isEmpty()) return false
        return parseIpv4(clean) || parseIpv6(clean)
    }

    private fun normalizeServerHost(rawHost: String?): String? {
        if (rawHost.isNullOrBlank()) return null
        val stripped = rawHost.removePrefix("[").removeSuffix("]").trim()
        if (stripped.isEmpty()) return null
        if (parseIpv4(stripped) || parseIpv6(stripped)) {
            return stripped.lowercase(Locale.ROOT)
        }
        return DomainNormalizer.normalize(stripped)
    }

    private fun extractPort(rawUri: String, parsedPort: Int, defaultPort: Int): Int? {
        if (parsedPort != -1) {
            return parsedPort.takeIf { it in 1..65535 }
        }
        // Reject explicit invalid/empty port syntax like `tls://host:99999` or `tls://host:abc`
        val afterScheme = rawUri.substringAfter("://", "")
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hasBadPort = if (authority.startsWith('[')) {
            val afterBracket = authority.substringAfter(']', "")
            afterBracket.startsWith(':')
        } else {
            authority.contains(':')
        }
        return if (hasBadPort) null else defaultPort
    }

    private fun parseIpv4(candidate: String): Boolean {
        val parts = candidate.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) && part.toInt() in 0..255
        } && runCatching { InetAddress.getByName(candidate) is Inet4Address }.getOrDefault(false)
    }

    private fun parseIpv6(candidate: String): Boolean {
        if (!candidate.contains(':')) return false
        if (!candidate.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
            return false
        }
        return runCatching { InetAddress.getByName(candidate) is Inet6Address }.getOrDefault(false)
    }
}
