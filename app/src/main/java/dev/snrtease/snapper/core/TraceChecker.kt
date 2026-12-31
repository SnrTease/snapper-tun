package dev.snrtease.snapper.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

data class TraceResult(
    val warp: String,
    val loc: String,
    val colo: String,
    val ip: String,
)

sealed interface TraceCheckResult {
    data class Success(val trace: TraceResult) : TraceCheckResult
    data class Failure(val message: String, val cause: Throwable? = null) : TraceCheckResult
}

/**
 * Checks Cloudflare trace output through the local `usque` SOCKS5 proxy.
 *
 * Outbound sockets created inside this app process bypass the TUN by default because
 * `SplitTunnelVpnService` calls `addDisallowedApplication(packageName)`.
 */
class TraceChecker(
    private val proxyHost: String = UsqueConfig.DEFAULT_HOST,
    private val proxyPort: Int = UsqueConfig.DEFAULT_PORT,
    private val traceUrl: String = DEFAULT_TRACE_URL,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
) {
    suspend fun check(): TraceCheckResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(proxyHost, proxyPort))
            connection = (URL(traceUrl).openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                instanceFollowRedirects = true
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext TraceCheckResult.Failure("Unexpected HTTP status: $code")
            }

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseTrace(body)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            TraceCheckResult.Failure(
                message = error.message ?: "Network error while checking trace",
                cause = error,
            )
        } catch (error: SecurityException) {
            TraceCheckResult.Failure(
                message = error.message ?: "Socket permission denied",
                cause = error,
            )
        } catch (error: IllegalArgumentException) {
            TraceCheckResult.Failure(
                message = error.message ?: "Invalid proxy or trace URL configuration",
                cause = error,
            )
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        const val DEFAULT_TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace/"
        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000
        const val DEFAULT_READ_TIMEOUT_MS = 5_000

        private val REQUIRED_KEYS = listOf("warp", "loc", "colo", "ip")

        /**
         * Pure parser for Cloudflare `cdn-cgi/trace` `key=value` lines.
         *
         * Lines without `=` are safely skipped; missing or blank required fields return
         * [TraceCheckResult.Failure].
         */
        fun parseTrace(body: String): TraceCheckResult {
            if (body.isBlank()) {
                return TraceCheckResult.Failure("Empty trace response")
            }

            val entries = mutableMapOf<String, String>()
            for (rawLine in body.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val separatorIndex = line.indexOf('=')
                if (separatorIndex <= 0) continue

                val key = line.substring(0, separatorIndex).trim()
                val value = line.substring(separatorIndex + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    entries[key] = value
                }
            }

            val missingKeys = REQUIRED_KEYS.filter { it !in entries }
            if (missingKeys.isNotEmpty()) {
                return TraceCheckResult.Failure(
                    "Incomplete trace response; missing: ${missingKeys.joinToString(", ")}",
                )
            }

            return TraceCheckResult.Success(
                TraceResult(
                    warp = entries.getValue("warp"),
                    loc = entries.getValue("loc"),
                    colo = entries.getValue("colo"),
                    ip = entries.getValue("ip"),
                ),
            )
        }
    }
}
