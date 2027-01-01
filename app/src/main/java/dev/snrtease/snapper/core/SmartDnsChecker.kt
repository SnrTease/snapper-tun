package dev.snrtease.snapper.core

import dev.snrtease.snapper.config.SmartDnsParser
import dev.snrtease.snapper.data.SmartDnsProfile
import dev.snrtease.snapper.data.SmartDnsProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

sealed interface SmartDnsCheckResult {
    data class Alive(val latencyMs: Long, val rcode: Int, val rcodeName: String) : SmartDnsCheckResult
    data object Timeout : SmartDnsCheckResult
    data class TlsError(val message: String) : SmartDnsCheckResult
    data class Error(val message: String) : SmartDnsCheckResult
}

sealed interface DnsWireParseResult {
    data class Valid(val rcode: Int, val answerCount: Int) : DnsWireParseResult
    data class Invalid(val message: String) : DnsWireParseResult
}

/**
 * Checks whether a DoT (`tls`) or DoH (`https`) Smart DNS server answers real DNS wireformat
 * queries directly (outside `TUN` / `warp` thanks to `addDisallowedApplication(packageName)`).
 * Never logs user domains or query contents.
 */
class SmartDnsChecker(
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val probeDomain: String = DEFAULT_PROBE_DOMAIN,
) {
    suspend fun check(profile: SmartDnsProfile): SmartDnsCheckResult =
        check(profile.protocol, profile.server, profile.id)

    suspend fun check(
        protocol: SmartDnsProtocol,
        server: String,
        idHint: String = server,
    ): SmartDnsCheckResult = withContext(Dispatchers.IO) {
        val parsed = SmartDnsParser.parse(protocol, server)
        val endpoint = when (parsed) {
            is SmartDnsParser.ParseResult.Valid -> parsed.endpoint
            is SmartDnsParser.ParseResult.Invalid -> {
                return@withContext SmartDnsCheckResult.Error(parsed.message)
            }
        }

        val txId = ((System.nanoTime() xor idHint.hashCode().toLong()) and 0xFFFF).toInt()
        val query = try {
            buildDnsQuery(probeDomain, txId)
        } catch (error: IllegalArgumentException) {
            return@withContext SmartDnsCheckResult.Error(error.message ?: "Некорректный домен проверки")
        }

        val startNanos = System.nanoTime()
        try {
            val responseBytes = when (endpoint) {
                is SmartDnsParser.ParsedEndpoint.Dot -> queryDot(endpoint, query)
                is SmartDnsParser.ParsedEndpoint.Doh -> queryDoh(endpoint, query)
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            when (val parsedResponse = parseDnsResponse(responseBytes, txId)) {
                is DnsWireParseResult.Valid -> SmartDnsCheckResult.Alive(
                    latencyMs = elapsedMs,
                    rcode = parsedResponse.rcode,
                    rcodeName = rcodeLabel(parsedResponse.rcode),
                )

                is DnsWireParseResult.Invalid -> SmartDnsCheckResult.Error(parsedResponse.message)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            SmartDnsCheckResult.Timeout
        } catch (error: SSLException) {
            SmartDnsCheckResult.TlsError(error.message ?: "Ошибка TLS")
        } catch (error: IOException) {
            SmartDnsCheckResult.Error(error.message ?: "Сетевая ошибка")
        } catch (error: SecurityException) {
            SmartDnsCheckResult.Error(error.message ?: "Нет доступа к сокету")
        }
    }

    private fun queryDot(endpoint: SmartDnsParser.ParsedEndpoint.Dot, query: ByteArray): ByteArray {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val socket = factory.createSocket() as SSLSocket
        socket.use { tlsSocket ->
            val params = tlsSocket.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            if (!SmartDnsParser.isIpLiteral(endpoint.host)) {
                params.serverNames = listOf(SNIHostName(endpoint.host))
            }
            tlsSocket.sslParameters = params
            tlsSocket.soTimeout = timeoutMs
            tlsSocket.connect(InetSocketAddress(endpoint.host, endpoint.port), timeoutMs)
            tlsSocket.startHandshake()

            val out = DataOutputStream(tlsSocket.outputStream)
            out.writeShort(query.size)
            out.write(query)
            out.flush()

            val input = DataInputStream(tlsSocket.inputStream)
            val responseLength = try {
                input.readUnsignedShort()
            } catch (_: EOFException) {
                throw IOException("Сервер закрыл соединение без DNS-ответа")
            }
            if (responseLength !in DNS_HEADER_LENGTH..MAX_DNS_MESSAGE_BYTES) {
                throw IOException("Некорректная длина DNS-ответа: $responseLength")
            }
            val response = ByteArray(responseLength)
            input.readFully(response)
            return response
        }
    }

    private fun queryDoh(endpoint: SmartDnsParser.ParsedEndpoint.Doh, query: ByteArray): ByteArray {
        val formattedHost = if (endpoint.host.contains(':')) "[${endpoint.host}]" else endpoint.host
        val portPart = if (endpoint.port == SmartDnsParser.DEFAULT_DOH_PORT) "" else ":${endpoint.port}"
        val url = URL("https://$formattedHost$portPart${endpoint.path}")

        var connection: HttpURLConnection? = null
        return try {
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", DOH_CONTENT_TYPE)
                setRequestProperty("Accept", DOH_CONTENT_TYPE)
                setFixedLengthStreamingMode(query.size)
            }
            connection.outputStream.use { out ->
                out.write(query)
                out.flush()
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("DoH HTTP $code")
            }
            connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(1024)
                var total = 0
                while (total < MAX_DNS_MESSAGE_BYTES) {
                    val read = input.read(buf, 0, minOf(buf.size, MAX_DNS_MESSAGE_BYTES - total))
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                }
                out.toByteArray()
            }
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 4_500
        const val DEFAULT_PROBE_DOMAIN = "example.com"
        const val DOH_CONTENT_TYPE = "application/dns-message"
        private const val DNS_HEADER_LENGTH = 12
        private const val MAX_DNS_MESSAGE_BYTES = 4_096

        /**
         * Encodes a minimal RFC 1035 standard `A` / `IN` DNS query packet (pure JVM).
         */
        fun buildDnsQuery(domain: String = DEFAULT_PROBE_DOMAIN, transactionId: Int = 0x1234): ByteArray {
            val clean = domain.trim().trimEnd('.')
            require(clean.isNotEmpty()) { "DNS probe domain must not be blank" }
            val labels = clean.split('.')
            for (label in labels) {
                require(label.isNotEmpty() && label.length <= 63) { "Invalid DNS label: $label" }
            }

            val out = ByteArrayOutputStream(64)
            val tx = transactionId and 0xFFFF
            // Header: ID, Flags (RD=1 -> 0x0100), QDCOUNT=1, ANCOUNT=0, NSCOUNT=0, ARCOUNT=0
            out.write((tx ushr 8) and 0xFF)
            out.write(tx and 0xFF)
            out.write(0x01)
            out.write(0x00)
            out.write(0x00)
            out.write(0x01)
            repeat(6) { out.write(0x00) }

            for (label in labels) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0x00) // root terminator
            // QTYPE = A (1), QCLASS = IN (1)
            out.write(0x00)
            out.write(0x01)
            out.write(0x00)
            out.write(0x01)
            return out.toByteArray()
        }

        /**
         * Validates a DNS wireformat response header and extracts `RCODE` and `ANCOUNT` (pure JVM).
         */
        fun parseDnsResponse(packet: ByteArray, expectedTransactionId: Int): DnsWireParseResult {
            if (packet.size < DNS_HEADER_LENGTH) {
                return DnsWireParseResult.Invalid("Ответ слишком короткий (${packet.size} B)")
            }
            val actualTxId = ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF)
            val expectedTx = expectedTransactionId and 0xFFFF
            if (actualTxId != expectedTx) {
                return DnsWireParseResult.Invalid("Несовпадение ID транзакции DNS")
            }
            val flags = ((packet[2].toInt() and 0xFF) shl 8) or (packet[3].toInt() and 0xFF)
            val isResponse = (flags and 0x8000) != 0
            if (!isResponse) {
                return DnsWireParseResult.Invalid("Получен запрос вместо DNS-ответа")
            }
            val rcode = flags and 0x000F
            val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)
            return DnsWireParseResult.Valid(rcode = rcode, answerCount = anCount)
        }

        fun rcodeLabel(rcode: Int): String = when (rcode) {
            0 -> "NOERROR"
            1 -> "FORMERR"
            2 -> "SERVFAIL"
            3 -> "NXDOMAIN"
            4 -> "NOTIMP"
            5 -> "REFUSED"
            else -> "RCODE=$rcode"
        }
    }
}
