package dev.snrtease.snapper.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pure-JVM WARP device registration client matching `usque v5.0.0`'s `register` contract.
 *
 * Strategy:
 * 1. Try direct HTTPS to `api.cloudflareclient.com` with a short timeout (official SNI).
 * 2. On network/TLS failure (e.g., ISP SNI filtering), automatically retry via the same-zone
 *    host `cloudflareclient.com` with `Host: api.cloudflareclient.com` and full WebPKI TLS
 *    certificate verification (`endpointIdentificationAlgorithm = "HTTPS"`).
 *
 * Never logs private keys, access tokens, device IDs, or raw API responses.
 */
object WarpDirectRegistrar {

    const val API_HOST = "api.cloudflareclient.com"
    const val FALLBACK_CONNECT_HOST = "cloudflareclient.com"
    const val API_VERSION = "v0a4471"
    const val DEFAULT_ENDPOINT_H2_V4 = "162.159.198.2"

    private const val DIRECT_TIMEOUT_MS = 4_000
    private const val FALLBACK_TIMEOUT_MS = 8_000
    private const val MAX_HEADER_BYTES = 32 * 1024
    private const val MAX_BODY_BYTES = 256 * 1024
    private const val KEY_TYPE_WG = "curve25519"
    private const val TUN_TYPE_WG = "wireguard"
    private const val KEY_TYPE_MASQUE = "secp256r1"
    private const val TUN_TYPE_MASQUE = "masque"
    private const val DEFAULT_MODEL = "Android"
    private const val DEFAULT_LOCALE = "en_US"
    private const val USER_AGENT = "WARP for Android"
    private const val CF_CLIENT_VERSION = "a-6.35-4471"
    private const val CONTENT_TYPE_JSON = "application/json; charset=UTF-8"

    // RFC 5480 / SEC 1 OID for prime256v1 (secp256r1): 1.2.840.10045.3.1.7
    private val PRIME256V1_OID_DER = byteArrayOf(
        0x06, 0x08,
        0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07,
    )

    private val CF_TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'+00:00'")

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val random = SecureRandom()

    data class HttpRoute(
        val connectHost: String,
        val hostHeader: String = API_HOST,
        val timeoutMs: Int,
        val port: Int = 443,
    )

    data class RawHttpResponse(
        val statusCode: Int,
        val body: ByteArray,
    )

    fun interface HttpTransport {
        fun execute(
            route: HttpRoute,
            method: String,
            path: String,
            headers: Map<String, String>,
            body: ByteArray,
        ): RawHttpResponse
    }

    sealed interface RegistrationResult {
        data class Success(
            val configJsonBytes: ByteArray,
            val usedFallbackHost: Boolean,
        ) : RegistrationResult

        data class Failure(val message: String) : RegistrationResult
    }

    val DEFAULT_ROUTES: List<HttpRoute> = listOf(
        HttpRoute(connectHost = API_HOST, hostHeader = API_HOST, timeoutMs = DIRECT_TIMEOUT_MS),
        HttpRoute(connectHost = FALLBACK_CONNECT_HOST, hostHeader = API_HOST, timeoutMs = FALLBACK_TIMEOUT_MS),
    )

    fun register(
        routes: List<HttpRoute> = DEFAULT_ROUTES,
        transport: HttpTransport = DefaultHttpsTransport,
        keyPairProvider: () -> KeyPair = ::generateP256KeyPair,
        nowIsoProvider: () -> String = ::currentCfTimestamp,
    ): RegistrationResult {
        var lastError: Exception? = null
        for ((index, route) in routes.withIndex()) {
            try {
                val bytes = registerOnRoute(route, transport, keyPairProvider, nowIsoProvider)
                return RegistrationResult.Success(
                    configJsonBytes = bytes,
                    usedFallbackHost = index > 0 || route.connectHost != API_HOST,
                )
            } catch (error: IOException) {
                lastError = error
            } catch (error: IllegalStateException) {
                // Non-network API errors (HTTP 4xx/5xx or malformed response) should not silently loop
                // unless there is a fallback route and it looks like a fronting mismatch? Keep clean:
                return RegistrationResult.Failure(error.message ?: "Ошибка регистрации WARP")
            }
        }
        val reason = lastError?.message?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return RegistrationResult.Failure(
            "Не удалось связаться с API WARP$reason. Проверьте интернет или другой VPN " +
                "(убедитесь, что Snapper не в обходе), либо импортируйте config.json.",
        )
    }

    private fun registerOnRoute(
        route: HttpRoute,
        transport: HttpTransport,
        keyPairProvider: () -> KeyPair,
        nowIsoProvider: () -> String,
    ): ByteArray {
        val wgKeyBytes = ByteArray(32).also(random::nextBytes)
        val serialBytes = ByteArray(8).also(random::nextBytes)
        val regPayload = RegistrationRequest(
            key = Base64.getEncoder().encodeToString(wgKeyBytes),
            tos = nowIsoProvider(),
            model = DEFAULT_MODEL,
            serialNumber = serialBytes.joinToString("") { "%02x".format(it) },
            keyType = KEY_TYPE_WG,
            tunnelType = TUN_TYPE_WG,
            locale = DEFAULT_LOCALE,
        )
        val baseHeaders = mapOf(
            "User-Agent" to USER_AGENT,
            "CF-Client-Version" to CF_CLIENT_VERSION,
            "Content-Type" to CONTENT_TYPE_JSON,
        )

        val regResp = transport.execute(
            route = route,
            method = "POST",
            path = "/$API_VERSION/reg",
            headers = baseHeaders,
            body = json.encodeToString(regPayload).toByteArray(Charsets.UTF_8),
        )
        if (regResp.statusCode != 200) {
            throw IllegalStateException("Ошибка регистрации WARP (HTTP ${regResp.statusCode})")
        }
        val account = decodeAccountData(regResp.body, "ответа регистрации")
        val deviceId = account.id.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("В ответе регистрации отсутствует id")
        val accessToken = account.token.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("В ответе регистрации отсутствует token")

        val keyPair = keyPairProvider()
        val privSec1 = encodeSec1EcPrivateKey(keyPair)
        val pubSpki = keyPair.public.encoded

        val enrollPayload = DeviceUpdateRequest(
            key = Base64.getEncoder().encodeToString(pubSpki),
            keyType = KEY_TYPE_MASQUE,
            tunnelType = TUN_TYPE_MASQUE,
        )
        val enrollResp = transport.execute(
            route = route,
            method = "PATCH",
            path = "/$API_VERSION/reg/$deviceId",
            headers = baseHeaders + ("Authorization" to "Bearer $accessToken"),
            body = json.encodeToString(enrollPayload).toByteArray(Charsets.UTF_8),
        )
        if (enrollResp.statusCode != 200) {
            throw IllegalStateException("Ошибка привязки ключа WARP (HTTP ${enrollResp.statusCode})")
        }
        val enrolled = decodeAccountData(enrollResp.body, "ответа привязки ключа")
        val peer = enrolled.config.peers.firstOrNull()
            ?: throw IllegalStateException("В ответе WARP отсутствует peer")

        val endpointV4 = stripEndpointV4(peer.endpoint.v4)
        val endpointV6 = stripEndpointV6(peer.endpoint.v6)
        val endpointPubKey = peer.publicKey.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("В ответе WARP отсутствует endpoint_pub_key")

        val usqueConfig = UsqueFileConfig(
            privateKey = Base64.getEncoder().encodeToString(privSec1),
            endpointV4 = endpointV4,
            endpointV6 = endpointV6,
            endpointH2V4 = DEFAULT_ENDPOINT_H2_V4,
            endpointH2V6 = "",
            endpointPubKey = endpointPubKey,
            id = enrolled.id.ifBlank { deviceId },
            accessToken = accessToken,
            ipv4 = enrolled.config.interfaceConfig.addresses.v4,
            ipv6 = enrolled.config.interfaceConfig.addresses.v6,
        )
        val outBytes = (json.encodeToString(usqueConfig) + "\n").toByteArray(Charsets.UTF_8)
        return when (val validation = UsqueConfigValidator.validate(outBytes)) {
            is UsqueConfigValidator.ValidationResult.Valid -> validation.normalizedUtf8Bytes
            is UsqueConfigValidator.ValidationResult.Invalid -> {
                throw IllegalStateException("Сгенерирован некорректный config.json: ${validation.message}")
            }
        }
    }

    private fun decodeAccountData(body: ByteArray, contextLabel: String): AccountDataResponse = try {
        json.decodeFromString<AccountDataResponse>(body.toString(Charsets.UTF_8))
    } catch (_: SerializationException) {
        throw IllegalStateException("Некорректный JSON $contextLabel WARP")
    } catch (_: IllegalArgumentException) {
        throw IllegalStateException("Некорректный JSON $contextLabel WARP")
    }

    internal fun stripEndpointV4(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.endsWith(":0")) {
            trimmed.removeSuffix(":0")
        } else {
            val idx = trimmed.lastIndexOf(':')
            if (idx > 0) trimmed.substring(0, idx) else trimmed
        }
    }

    internal fun stripEndpointV6(raw: String): String {
        var value = raw.trim()
        if (value.isEmpty()) return ""
        if (value.startsWith("[")) {
            val close = value.indexOf(']')
            if (close > 1) {
                value = value.substring(1, close)
            } else {
                value = value.removePrefix("[")
            }
        }
        return value
    }

    internal fun generateP256KeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), random)
        return generator.generateKeyPair()
    }

    /**
     * Encodes a secp256r1 [KeyPair] private key in RFC 5915 SEC 1 `ECPrivateKey` DER format,
     * which Go's `x509.ParseECPrivateKey` (used by `usque v5.0.0`) requires.
     */
    internal fun encodeSec1EcPrivateKey(keyPair: KeyPair): ByteArray {
        val priv = keyPair.private as ECPrivateKey
        val pub = keyPair.public as ECPublicKey
        val scalar = toFixedUnsignedBytes(priv.s, 32)
        val x = toFixedUnsignedBytes(pub.w.affineX, 32)
        val y = toFixedUnsignedBytes(pub.w.affineY, 32)

        val version = derTlv(0x02, byteArrayOf(0x01))
        val privOctet = derTlv(0x04, scalar)
        val params = derTlv(0xA0, PRIME256V1_OID_DER)
        val uncompressedPoint = ByteArray(1 + 1 + 32 + 32)
        uncompressedPoint[0] = 0x00 // unused bits
        uncompressedPoint[1] = 0x04 // uncompressed EC point
        System.arraycopy(x, 0, uncompressedPoint, 2, 32)
        System.arraycopy(y, 0, uncompressedPoint, 34, 32)
        val pubBitString = derTlv(0xA1, derTlv(0x03, uncompressedPoint))

        return derTlv(0x30, version + privOctet + params + pubBitString)
    }

    private fun toFixedUnsignedBytes(value: BigInteger, size: Int): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(size)
        if (raw.size == size) {
            System.arraycopy(raw, 0, out, 0, size)
        } else if (raw.size == size + 1 && raw[0] == 0.toByte()) {
            System.arraycopy(raw, 1, out, 0, size)
        } else if (raw.size < size) {
            System.arraycopy(raw, 0, out, size - raw.size, raw.size)
        } else {
            throw IllegalStateException("Unexpected EC coordinate byte length: ${raw.size}")
        }
        return out
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lenBytes = if (len < 128) {
            byteArrayOf(len.toByte())
        } else if (len < 256) {
            byteArrayOf(0x81.toByte(), len.toByte())
        } else {
            byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        }
        return byteArrayOf(tag.toByte()) + lenBytes + content
    }

    internal fun currentCfTimestamp(): String =
        OffsetDateTime.now(ZoneOffset.UTC).format(CF_TIMESTAMP_FORMAT)

    internal fun parseHttpResponse(inputStream: InputStream): RawHttpResponse {
        val input = BufferedInputStream(inputStream)
        val headerBytes = readUntilHeaderEnd(input)
        val headerText = headerBytes.toString(Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        val statusLine = lines.firstOrNull()
            ?: throw IOException("Пустой HTTP-ответ")
        val statusParts = statusLine.split(' ', limit = 3)
        val statusCode = statusParts.getOrNull(1)?.toIntOrNull()
            ?: throw IOException("Некорректная строка статуса HTTP")

        var contentLength: Int? = null
        var isChunked = false
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (name == "content-length") {
                contentLength = value.toIntOrNull()
            } else if (name == "transfer-encoding" && value.lowercase().contains("chunked")) {
                isChunked = true
            }
        }

        val body = when {
            isChunked -> readChunkedBody(input)
            contentLength != null -> readExactBounded(input, contentLength)
            else -> readBoundedUntilEof(input)
        }
        return RawHttpResponse(statusCode = statusCode, body = body)
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) {
                throw IOException("Соединение закрыто до окончания заголовков HTTP")
            }
            out.write(b)
            state = when {
                b == '\r'.code && (state == 0 || state == 2) -> state + 1
                b == '\n'.code && (state == 1 || state == 3) -> state + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) {
                val arr = out.toByteArray()
                return arr.copyOfRange(0, arr.size - 4)
            }
        }
        throw IOException("Заголовки HTTP превысили допустимый размер")
    }

    private fun readChunkedBody(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readCrLfLine(input).substringBefore(';').trim()
            val chunkSize = sizeLine.toIntOrNull(16)
                ?: throw IOException("Некорректный размер HTTP-чанка")
            if (chunkSize == 0) {
                // Consume trailing headers/CRLF if present.
                while (readCrLfLine(input).isNotEmpty()) {
                    // ignore trailers
                }
                break
            }
            if (out.size() + chunkSize > MAX_BODY_BYTES) {
                throw IOException("Ответ HTTP превысил лимит размера")
            }
            val chunk = readExactBounded(input, chunkSize)
            out.write(chunk)
            // Consume CRLF after chunk payload.
            readCrLfLine(input)
        }
        return out.toByteArray()
    }

    private fun readCrLfLine(input: BufferedInputStream): String {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (out.size() < 4096) {
            val b = input.read()
            if (b < 0) {
                throw IOException("Неожиданный конец chunked-ответа HTTP")
            }
            if (prev == '\r'.code && b == '\n'.code) {
                val arr = out.toByteArray()
                return String(arr, 0, arr.size - 1, Charsets.ISO_8859_1)
            }
            out.write(b)
            prev = b
        }
        throw IOException("Слишком длинная строка chunked-ответа HTTP")
    }

    private fun readExactBounded(input: BufferedInputStream, length: Int): ByteArray {
        if (length < 0 || length > MAX_BODY_BYTES) {
            throw IOException("Недопустимый размер тела HTTP: $length")
        }
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(out, offset, length - offset)
            if (read < 0) {
                throw IOException("Неполный HTTP-ответ")
            }
            offset += read
        }
        return out
    }

    private fun readBoundedUntilEof(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > MAX_BODY_BYTES) {
                throw IOException("Ответ HTTP превысил лимит размера")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private object DefaultHttpsTransport : HttpTransport {
        override fun execute(
            route: HttpRoute,
            method: String,
            path: String,
            headers: Map<String, String>,
            body: ByteArray,
        ): RawHttpResponse {
            val rawSocket = Socket()
            try {
                rawSocket.connect(InetSocketAddress(route.connectHost, route.port), route.timeoutMs)
                rawSocket.soTimeout = route.timeoutMs
            } catch (error: IOException) {
                runCatching { rawSocket.close() }
                throw error
            }

            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSocket = factory.createSocket(rawSocket, route.connectHost, route.port, true) as SSLSocket
            return sslSocket.use { tls ->
                tls.soTimeout = route.timeoutMs
                // Enforce strict WebPKI certificate + hostname verification for route.connectHost.
                val params = tls.sslParameters
                params.endpointIdentificationAlgorithm = "HTTPS"
                params.serverNames = listOf(SNIHostName(route.connectHost))
                tls.sslParameters = params
                tls.startHandshake()

                val requestHeaders = buildString {
                    append("$method $path HTTP/1.1\r\n")
                    append("Host: ${route.hostHeader}\r\n")
                    append("Connection: close\r\n")
                    append("Content-Length: ${body.size}\r\n")
                    for ((k, v) in headers) {
                        append("$k: $v\r\n")
                    }
                    append("\r\n")
                }.toByteArray(Charsets.ISO_8859_1)

                val out = tls.outputStream
                out.write(requestHeaders)
                out.write(body)
                out.flush()

                parseHttpResponse(tls.inputStream)
            }
        }
    }

    @Serializable
    private data class RegistrationRequest(
        val key: String,
        @SerialName("install_id") val installId: String = "",
        @SerialName("fcm_token") val fcmToken: String = "",
        val tos: String,
        val model: String,
        @SerialName("serial_number") val serialNumber: String,
        @SerialName("os_version") val osVersion: String = "",
        @SerialName("key_type") val keyType: String,
        @SerialName("tunnel_type") val tunnelType: String,
        val locale: String,
    )

    @Serializable
    private data class DeviceUpdateRequest(
        val key: String,
        @SerialName("key_type") val keyType: String,
        @SerialName("tunnel_type") val tunnelType: String,
    )

    @Serializable
    private data class AccountDataResponse(
        val id: String = "",
        val token: String = "",
        val config: WarpApiConfig = WarpApiConfig(),
    )

    @Serializable
    private data class WarpApiConfig(
        val peers: List<WarpApiPeer> = emptyList(),
        @SerialName("interface") val interfaceConfig: WarpApiInterface = WarpApiInterface(),
    )

    @Serializable
    private data class WarpApiPeer(
        @SerialName("public_key") val publicKey: String = "",
        val endpoint: WarpApiEndpoint = WarpApiEndpoint(),
    )

    @Serializable
    private data class WarpApiEndpoint(
        val v4: String = "",
        val v6: String = "",
    )

    @Serializable
    private data class WarpApiInterface(
        val addresses: WarpApiAddresses = WarpApiAddresses(),
    )

    @Serializable
    private data class WarpApiAddresses(
        val v4: String = "",
        val v6: String = "",
    )

    @Serializable
    private data class UsqueFileConfig(
        @SerialName("private_key") val privateKey: String,
        @SerialName("endpoint_v4") val endpointV4: String,
        @SerialName("endpoint_v6") val endpointV6: String,
        @SerialName("endpoint_h2_v4") val endpointH2V4: String,
        @SerialName("endpoint_h2_v6") val endpointH2V6: String,
        @SerialName("endpoint_pub_key") val endpointPubKey: String,
        val id: String,
        @SerialName("access_token") val accessToken: String,
        val ipv4: String,
        val ipv6: String,
    )
}
