package dev.snrtease.snapper.config

import dev.snrtease.snapper.data.VlessProfile
import dev.snrtease.snapper.data.VlessSecurity
import dev.snrtease.snapper.data.VlessTransport
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Pure-JVM parser for `vless://` URIs (TCP / WS, plain / TLS / Reality).
 * Error messages intentionally never echo UUIDs, Reality keys, short IDs, or the raw link.
 */
object VlessUriParser {

    const val DEFAULT_REALITY_FINGERPRINT = "chrome"
    const val DEFAULT_WS_PATH = "/"

    private val UUID_REGEX = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
    )

    sealed interface ParseResult {
        data class Valid(val profile: VlessProfile) : ParseResult
        data class Invalid(val message: String) : ParseResult
    }

    fun parse(rawUri: String): ParseResult {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) {
            return ParseResult.Invalid("Вставьте ссылку vless://")
        }
        if (trimmed.any(Char::isWhitespace)) {
            return ParseResult.Invalid("Ссылка не должна содержать пробелы или переносы строк")
        }
        if (!trimmed.startsWith("vless://", ignoreCase = true)) {
            return ParseResult.Invalid("Ссылка должна начинаться с vless://")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            return ParseResult.Invalid("Некорректный формат ссылки vless://")
        }

        val rawUuid = uri.rawUserInfo
        if (rawUuid.isNullOrBlank()) {
            return ParseResult.Invalid("В ссылке отсутствует UUID")
        }
        val uuid = percentDecode(rawUuid)
            ?: return ParseResult.Invalid("Некорректная кодировка UUID")
        if (!UUID_REGEX.matches(uuid)) {
            return ParseResult.Invalid("Некорректный формат UUID")
        }

        val rawHost = uri.host
        if (rawHost.isNullOrBlank()) {
            return ParseResult.Invalid("В ссылке отсутствует адрес сервера")
        }
        val host = rawHost.removePrefix("[").removeSuffix("]").trim()
        if (host.isEmpty()) {
            return ParseResult.Invalid("В ссылке отсутствует адрес сервера")
        }

        val port = uri.port
        if (port !in 1..65535) {
            return ParseResult.Invalid("Укажите корректный порт сервера (1..65535)")
        }

        val params = parseQueryParams(uri.rawQuery)
            ?: return ParseResult.Invalid("Некорректная кодировка параметров ссылки")

        val security = when (val rawSec = params["security"]?.lowercase(Locale.ROOT)?.ifBlank { "none" } ?: "none") {
            "none" -> VlessSecurity.NONE
            "tls" -> VlessSecurity.TLS
            "reality" -> VlessSecurity.REALITY
            else -> return ParseResult.Invalid("Неподдерживаемый режим security: $rawSec (поддерживаются none, tls, reality)")
        }

        val transport = when (val rawType = params["type"]?.lowercase(Locale.ROOT)?.ifBlank { "tcp" } ?: "tcp") {
            "tcp", "raw" -> VlessTransport.TCP
            "ws" -> VlessTransport.WS
            else -> return ParseResult.Invalid("Неподдерживаемый транспорт type: $rawType (поддерживаются tcp, ws)")
        }

        val sni = (params["sni"] ?: params["peer"])?.trim()?.takeIf(String::isNotEmpty)
        val rawFingerprint = params["fp"]?.trim()?.takeIf(String::isNotEmpty)
        val fingerprint = when {
            rawFingerprint != null -> rawFingerprint
            security == VlessSecurity.REALITY -> DEFAULT_REALITY_FINGERPRINT
            else -> null
        }

        val realityPublicKey = params["pbk"]?.trim()?.takeIf(String::isNotEmpty)
        val realityShortId = params["sid"]?.trim()?.takeIf(String::isNotEmpty)
        if (security == VlessSecurity.REALITY && realityPublicKey == null) {
            return ParseResult.Invalid("Для security=reality требуется параметр pbk (public key)")
        }

        val flow = params["flow"]?.trim()?.takeIf(String::isNotEmpty)
        if (flow != null && flow.any(Char::isWhitespace)) {
            return ParseResult.Invalid("Некорректный параметр flow")
        }

        val wsPath = if (transport == VlessTransport.WS) {
            params["path"]?.trim()?.takeIf(String::isNotEmpty) ?: DEFAULT_WS_PATH
        } else {
            null
        }
        val wsHost = if (transport == VlessTransport.WS) {
            params["host"]?.trim()?.takeIf(String::isNotEmpty)
        } else {
            null
        }

        val packetEncoding = params["packetencoding"]?.trim()?.takeIf(String::isNotEmpty)
        val remark = uri.rawFragment?.let { percentDecode(it, plusAsSpace = true) }?.trim().orEmpty()

        return ParseResult.Valid(
            VlessProfile(
                server = host,
                serverPort = port,
                uuid = uuid,
                remark = remark,
                security = security,
                flow = flow,
                sni = sni,
                fingerprint = fingerprint,
                realityPublicKey = if (security == VlessSecurity.REALITY) realityPublicKey else null,
                realityShortId = if (security == VlessSecurity.REALITY) realityShortId else null,
                transport = transport,
                wsPath = wsPath,
                wsHost = wsHost,
                packetEncoding = packetEncoding,
            ),
        )
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String>? {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIndex = pair.indexOf('=')
            val rawKey = if (eqIndex >= 0) pair.substring(0, eqIndex) else pair
            val rawValue = if (eqIndex >= 0) pair.substring(eqIndex + 1) else ""
            val key = percentDecode(rawKey)?.lowercase(Locale.ROOT) ?: return null
            val value = percentDecode(rawValue) ?: return null
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    /**
     * Decodes RFC 3986 `%XX` sequences without mutating literal `+` characters in query values.
     */
    private fun percentDecode(input: String, plusAsSpace: Boolean = false): String? {
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch == '%' -> {
                    if (i + 2 >= input.length) return null
                    val hi = input[i + 1].digitToIntOrNull(16) ?: return null
                    val lo = input[i + 2].digitToIntOrNull(16) ?: return null
                    out.write((hi shl 4) or lo)
                    i += 3
                }

                plusAsSpace && ch == '+' -> {
                    out.write(' '.code)
                    i += 1
                }

                else -> {
                    out.write(ch.toString().toByteArray(Charsets.UTF_8))
                    i += 1
                }
            }
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }
}
