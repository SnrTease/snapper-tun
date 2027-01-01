package dev.snrtease.snapper.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeUnit

data class ThroughputResult(
    val bytesDownloaded: Int,
    val targetBytes: Int,
    val elapsedMs: Long,
    val ok: Boolean,
    val errorMessage: String? = null,
) {
    val speedKBps: Int
        get() {
            if (bytesDownloaded <= 0 || elapsedMs <= 0L) return 0
            return ((bytesDownloaded / 1024.0) / (elapsedMs / 1000.0)).toInt()
        }
}

data class TraceResult(
    val warp: String,
    val loc: String,
    val colo: String,
    val ip: String,
    val throughput: ThroughputResult? = null,
)

sealed interface TraceCheckResult {
    data class Success(val trace: TraceResult) : TraceCheckResult
    data class Failure(val message: String, val cause: Throwable? = null) : TraceCheckResult
}

/**
 * Checks Cloudflare trace output AND downloads >= 100 KiB through the local `usque` SOCKS5
 * proxy (`127.0.0.1:1080`) so ISP cutoffs (e.g. ~24 KiB Cloudflare throttling) are caught immediately.
 *
 * Outbound sockets created inside this app process bypass the TUN by default because
 * `SplitTunnelVpnService` calls `addDisallowedApplication(packageName)`.
 */
class TraceChecker(
    private val proxyHost: String = UsqueConfig.DEFAULT_HOST,
    private val proxyPort: Int = UsqueConfig.DEFAULT_PORT,
    private val traceUrl: String = DEFAULT_TRACE_URL,
    private val downloadUrl: String = DEFAULT_DOWNLOAD_URL,
    private val downloadTargetBytes: Int = DEFAULT_DOWNLOAD_BYTES,
    private val minRequiredBytes: Int = MIN_REQUIRED_BYTES,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val downloadReadTimeoutMs: Int = DEFAULT_DOWNLOAD_READ_TIMEOUT_MS,
) {
    suspend fun check(
        host: String = proxyHost,
        port: Int = proxyPort,
    ): TraceCheckResult = withContext(Dispatchers.IO) {
        val proxy = try {
            Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, port))
        } catch (error: IllegalArgumentException) {
            return@withContext TraceCheckResult.Failure(
                message = error.message ?: "Invalid proxy address",
                cause = error,
            )
        }

        var traceResult = fetchTrace(proxy)
        // First request after starting `usque` often wakes it from `Tunnel idle`, so retry once on timeout.
        if (traceResult is TraceCheckResult.Failure && traceResult.cause is SocketTimeoutException) {
            traceResult = fetchTrace(proxy)
        }
        val trace = when (traceResult) {
            is TraceCheckResult.Success -> traceResult.trace
            is TraceCheckResult.Failure -> return@withContext traceResult
        }

        val throughput = checkThroughput(proxy)
        TraceCheckResult.Success(trace.copy(throughput = throughput))
    }

    private fun fetchTrace(proxy: Proxy): TraceCheckResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(traceUrl).openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                instanceFollowRedirects = true
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                return TraceCheckResult.Failure("Unexpected HTTP status: $code")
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
                message = error.message ?: "Invalid trace URL configuration",
                cause = error,
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun checkThroughput(proxy: Proxy): ThroughputResult {
        var connection: HttpURLConnection? = null
        var totalRead = 0
        val startNanos = System.nanoTime()
        return try {
            connection = (URL(downloadUrl).openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = downloadReadTimeoutMs
                useCaches = false
                instanceFollowRedirects = true
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
                return evaluateThroughput(
                    bytesDownloaded = 0,
                    targetBytes = downloadTargetBytes,
                    minRequiredBytes = minRequiredBytes,
                    elapsedMs = elapsedMs,
                    errorMessage = "HTTP $code",
                )
            }

            val buffer = ByteArray(8 * 1024)
            connection.inputStream.use { stream ->
                while (totalRead < downloadTargetBytes) {
                    val toRead = minOf(buffer.size, downloadTargetBytes - totalRead)
                    val read = stream.read(buffer, 0, toRead)
                    if (read <= 0) break
                    totalRead += read
                }
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            evaluateThroughput(
                bytesDownloaded = totalRead,
                targetBytes = downloadTargetBytes,
                minRequiredBytes = minRequiredBytes,
                elapsedMs = elapsedMs,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            evaluateThroughput(
                bytesDownloaded = totalRead,
                targetBytes = downloadTargetBytes,
                minRequiredBytes = minRequiredBytes,
                elapsedMs = elapsedMs,
                errorMessage = error.message ?: "Ошибка загрузки",
            )
        } catch (error: SecurityException) {
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            evaluateThroughput(
                bytesDownloaded = totalRead,
                targetBytes = downloadTargetBytes,
                minRequiredBytes = minRequiredBytes,
                elapsedMs = elapsedMs,
                errorMessage = error.message ?: "Нет доступа к сокету",
            )
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        const val DEFAULT_TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace"
        const val DEFAULT_DOWNLOAD_BYTES = 131_072 // 128 KiB
        const val MIN_REQUIRED_BYTES = 100 * 1024 // 100 KiB
        const val DEFAULT_DOWNLOAD_URL = "https://speed.cloudflare.com/__down?bytes=$DEFAULT_DOWNLOAD_BYTES"
        const val DEFAULT_CONNECT_TIMEOUT_MS = 8_000
        const val DEFAULT_READ_TIMEOUT_MS = 8_000
        const val DEFAULT_DOWNLOAD_READ_TIMEOUT_MS = 8_000

        private val REQUIRED_KEYS = listOf("warp", "loc", "colo", "ip")

        /**
         * Evaluates whether a downloaded payload met the >= 100 KiB threshold without truncation.
         */
        fun evaluateThroughput(
            bytesDownloaded: Int,
            targetBytes: Int = DEFAULT_DOWNLOAD_BYTES,
            minRequiredBytes: Int = MIN_REQUIRED_BYTES,
            elapsedMs: Long,
            errorMessage: String? = null,
        ): ThroughputResult {
            val safeBytes = bytesDownloaded.coerceAtLeast(0)
            val safeElapsed = elapsedMs.coerceAtLeast(0L)
            val ok = errorMessage == null && safeBytes >= minRequiredBytes
            val effectiveError = when {
                errorMessage != null -> errorMessage
                safeBytes < minRequiredBytes ->
                    "Обрыв на ${safeBytes / 1024} КБ из ${targetBytes / 1024} КБ (меньше ${minRequiredBytes / 1024} КБ)"

                else -> null
            }
            return ThroughputResult(
                bytesDownloaded = safeBytes,
                targetBytes = targetBytes,
                elapsedMs = safeElapsed,
                ok = ok,
                errorMessage = effectiveError,
            )
        }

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
