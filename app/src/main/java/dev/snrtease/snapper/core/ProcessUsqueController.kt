package dev.snrtease.snapper.core

import android.content.Context
import android.net.Uri
import android.system.Os
import android.util.Log
import dev.snrtease.snapper.config.DomainNormalizer
import dev.snrtease.snapper.data.UsqueTransport
import dev.snrtease.snapper.data.WarpSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [UsqueController] launching the verified `usque v5.0.0` arm64 binary packaged at
 * `applicationInfo.nativeLibraryDir/libusque.so` (requires `useLegacyPackaging = true`).
 *
 * Uses verified v5.0.0 CLI flags:
 * - Registration: `libusque.so -c <configPath> register -a -m Android`
 * - SOCKS5 (with UDP ASSOCIATE): `libusque.so -c <configPath> socks -b <host> -p <port>`
 *
 * Config is stored strictly inside private `filesDir/usque/config.json` (mode `0600`).
 * Keys, tokens, and raw config contents are never logged.
 */
class ProcessUsqueController(
    context: Context,
    override val config: UsqueConfig = UsqueConfig(
        startupTimeoutMs = 15_000L,
        stopTimeoutMs = 3_000L,
        restartBackoffMs = 1_500L,
        maxRestartAttempts = 3,
        // `endpoint_pub_key` pinning stays enforced in usque; configurable SNI (default `yandex.ru`)
        // avoids ISP filtering on `consumer-masque.cloudflareclient.com` and `cloudflare.com`.
        sniAddress = DEFAULT_SNI_ADDRESS,
    ),
) : UsqueController {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val stopRequested = AtomicBoolean(false)

    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    @Volatile
    private var selectedTransport: UsqueTransport = if (config.useHttp2) {
        UsqueTransport.HTTP2
    } else {
        UsqueTransport.HTTP3
    }

    @Volatile
    private var selectedSni: String = config.sniAddress
        ?.let { DomainNormalizer.normalize(it) }
        ?: DEFAULT_SNI_ADDRESS

    @Volatile
    private var activeProcess: Process? = null

    override fun configureTransport(transport: UsqueTransport) {
        selectedTransport = transport
    }

    override fun configureSni(sniAddress: String) {
        selectedSni = DomainNormalizer.normalize(sniAddress) ?: DEFAULT_SNI_ADDRESS
    }
    private var outputDrainJob: Job? = null
    private var watcherJob: Job? = null

    private fun binaryFile(): File =
        File(appContext.applicationInfo.nativeLibraryDir, BINARY_NAME)

    private fun configFile(): File {
        val dir = File(appContext.filesDir, CONFIG_DIR_NAME).apply { mkdirs() }
        runCatching { Os.chmod(dir.absolutePath, OWNER_DIR_MODE) }
        return File(dir, CONFIG_FILE_NAME)
    }

    fun hasConfig(): Boolean {
        val cfg = configFile()
        return cfg.exists() && cfg.length() > 0L
    }

    /**
     * Imports a user-selected `config.json` from a SAF [Uri] into private
     * `filesDir/usque/config.json` with `0600` permissions after minimal JSON validation.
     * Never logs file contents, keys, tokens, or the source URI.
     */
    suspend fun importConfigFromUri(uri: Uri) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val rawBytes = readBoundedBytes(uri, UsqueConfigValidator.MAX_CONFIG_BYTES + 1)
            val validated = when (val result = UsqueConfigValidator.validate(rawBytes)) {
                is UsqueConfigValidator.ValidationResult.Valid -> result.normalizedUtf8Bytes
                is UsqueConfigValidator.ValidationResult.Invalid -> {
                    Log.w(TAG, "WARP config import rejected: ${result.message}")
                    throw IllegalStateException(result.message)
                }
            }

            val cfg = configFile()
            val tmp = File(cfg.parentFile, "$CONFIG_FILE_NAME.tmp")
            try {
                FileOutputStream(tmp).use { out ->
                    out.write(validated)
                    out.flush()
                    out.fd.sync()
                }
                enforceOwnerOnlyPermissions(tmp)
                if (!tmp.renameTo(cfg)) {
                    cfg.delete()
                    if (!tmp.renameTo(cfg)) {
                        tmp.copyTo(cfg, overwrite = true)
                    }
                }
                enforceOwnerOnlyPermissions(cfg)
            } finally {
                if (tmp.exists()) {
                    tmp.delete()
                }
            }

            Log.i(TAG, "WARP config imported (${validated.size} bytes, mode 0600)")
        }
    }

    /**
     * Performs initial WARP registration without invoking `VpnService.prepare()`, so an active
     * external VPN (used to reach `api.cloudflareclient.com`) is not disconnected mid-flight.
     */
    suspend fun registerOnly() = mutex.withLock {
        val bin = binaryFile()
        if (!bin.exists()) {
            throw IllegalStateException("usque binary not found at ${bin.absolutePath}")
        }
        if (!bin.canExecute()) {
            throw IllegalStateException("usque binary is not executable: ${bin.absolutePath}")
        }
        val cfg = configFile()
        if (!cfg.exists() || cfg.length() == 0L) {
            registerConfig(bin, cfg)
        }
        enforceOwnerOnlyPermissions(cfg)
    }

    override suspend fun start() = mutex.withLock {
        val current = activeProcess
        if (current != null && current.isAlive && _isRunning.value) {
            return@withLock
        }
        stopRequested.set(false)
        startInternal(restartAttempt = 0)
    }

    override suspend fun stop() = mutex.withLock {
        stopRequested.set(true)
        stopInternal()
    }

    override suspend fun restart() = mutex.withLock {
        stopRequested.set(true)
        stopInternal()
        stopRequested.set(false)
        startInternal(restartAttempt = 0)
    }

    /**
     * Non-blocking synchronous termination hook for `Service.onDestroy()` so no orphan process
     * remains bound to port 1080 if Android destroys the service directly.
     */
    fun terminateImmediately() {
        stopRequested.set(true)
        watcherJob?.cancel()
        watcherJob = null
        outputDrainJob?.cancel()
        outputDrainJob = null
        val process = activeProcess
        activeProcess = null
        _isRunning.value = false
        if (process != null && process.isAlive) {
            process.destroyForcibly()
        }
        scope.cancel()
    }

    private suspend fun startInternal(restartAttempt: Int) = withContext(Dispatchers.IO) {
        val bin = binaryFile()
        if (!bin.exists()) {
            throw IllegalStateException("usque binary not found at ${bin.absolutePath}")
        }
        if (!bin.canExecute()) {
            throw IllegalStateException("usque binary is not executable: ${bin.absolutePath}")
        }

        val cfg = configFile()
        if (!cfg.exists() || cfg.length() == 0L) {
            registerConfig(bin, cfg)
        }
        enforceOwnerOnlyPermissions(cfg)

        stopInternal()

        val transport = selectedTransport
        val effectiveSni = DomainNormalizer.normalize(selectedSni) ?: DEFAULT_SNI_ADDRESS
        val effectiveConfig = when (transport) {
            UsqueTransport.HTTP3 -> config.copy(
                useHttp2 = false,
                noTunnelIpv6 = false,
                dnsServers = emptyList(),
                sniAddress = effectiveSni,
            )

            UsqueTransport.HTTP2 -> config.copy(
                useHttp2 = true,
                noTunnelIpv6 = true,
                dnsServers = listOf(HTTP2_DEFAULT_DNS),
                sniAddress = effectiveSni,
            )
        }

        val cmd = buildList {
            add(bin.absolutePath)
            add("-c"); add(cfg.absolutePath)
            add("socks")
            add("-b"); add(effectiveConfig.host)
            add("-p"); add(effectiveConfig.port.toString())
            if (effectiveConfig.useHttp2) {
                add("--http2")
            }
            if (effectiveConfig.noTunnelIpv6) {
                add("-S")
            }
            for (dns in effectiveConfig.dnsServers) {
                if (dns.isNotBlank()) {
                    add("-d"); add(dns.trim())
                }
            }
            val sni = effectiveConfig.sniAddress?.trim()
            if (!sni.isNullOrEmpty()) {
                add("-s"); add(sni)
            }
        }
        Log.i(
            TAG,
            "Starting usque SOCKS5 on ${effectiveConfig.host}:${effectiveConfig.port} (transport=$transport, sni=$effectiveSni, attempt=${restartAttempt + 1})",
        )

        val process = try {
            ProcessBuilder(cmd)
                .directory(cfg.parentFile)
                .redirectErrorStream(true)
                .start()
        } catch (error: IOException) {
            throw IllegalStateException("Не удалось запустить usque: ${error.message}", error)
        }

        activeProcess = process
        val recentLines = ArrayDeque<String>()
        outputDrainJob = scope.launch {
            drainOutputSafely(process, recentLines)
        }

        try {
            waitForSocksReady(process, recentLines)
        } catch (cancelled: CancellationException) {
            stopInternal()
            throw cancelled
        } catch (error: Exception) {
            stopInternal()
            throw error
        }

        _isRunning.value = true
        watcherJob = scope.launch {
            val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
            if (activeProcess === process) {
                activeProcess = null
                _isRunning.value = false
            }
            if (!stopRequested.get() && isActive) {
                Log.w(TAG, "usque exited unexpectedly with code $exitCode")
                handleUnexpectedExit(restartAttempt)
            }
        }
    }

    private suspend fun registerConfig(bin: File, cfg: File) = withContext(Dispatchers.IO) {
        Log.i(TAG, "WARP config missing; registering via usque")
        val cmd = listOf(
            bin.absolutePath,
            "-c", cfg.absolutePath,
            "register",
            "-a",
            "-m", "Android",
        )
        val process = try {
            ProcessBuilder(cmd)
                .directory(cfg.parentFile)
                .redirectErrorStream(true)
                .start()
        } catch (error: IOException) {
            throw IllegalStateException("Не удалось запустить регистрацию WARP: ${error.message}", error)
        }

        val recentLines = ArrayDeque<String>()
        val drainJob = scope.launch {
            drainOutputSafely(process, recentLines)
        }

        val finished = try {
            process.waitFor(REGISTER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (cancelled: CancellationException) {
            process.destroyForcibly()
            drainJob.cancel()
            throw cancelled
        }

        if (!finished) {
            process.destroyForcibly()
            drainJob.cancel()
            throw IllegalStateException("Таймаут регистрации WARP (${REGISTER_TIMEOUT_MS / 1000} с)")
        }

        drainJob.join()
        val exitCode = process.exitValue()
        if (exitCode != 0 || !cfg.exists() || cfg.length() == 0L) {
            val tail = synchronized(recentLines) { recentLines.lastOrNull() }
            val details = if (!tail.isNullOrBlank()) ": $tail" else ""
            throw IllegalStateException("Ошибка регистрации WARP (код $exitCode)$details")
        }

        enforceOwnerOnlyPermissions(cfg)
        Log.i(TAG, "WARP registration completed")
    }

    private suspend fun waitForSocksReady(process: Process, recentLines: ArrayDeque<String>) {
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.startupTimeoutMs)
        while (System.nanoTime() < deadlineNanos) {
            if (!process.isAlive) {
                val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
                val tail = synchronized(recentLines) { recentLines.lastOrNull() }
                val details = if (!tail.isNullOrBlank()) ": $tail" else ""
                throw IllegalStateException("usque завершился при запуске (код $exitCode)$details")
            }
            if (isTcpPortOpen(config.host, config.port)) {
                Log.i(TAG, "usque SOCKS5 ready on ${config.host}:${config.port}")
                return
            }
            delay(READINESS_POLL_MS)
        }
        throw IllegalStateException(
            "usque не открыл порт ${config.host}:${config.port} за ${config.startupTimeoutMs} мс",
        )
    }

    private suspend fun handleUnexpectedExit(previousAttempt: Int) {
        if (previousAttempt >= config.maxRestartAttempts) {
            Log.e(TAG, "usque exceeded max restart attempts (${config.maxRestartAttempts})")
            return
        }
        delay(config.restartBackoffMs)
        mutex.withLock {
            if (stopRequested.get() || activeProcess?.isAlive == true) return@withLock
            runCatching { startInternal(restartAttempt = previousAttempt + 1) }
                .onFailure { Log.e(TAG, "usque restart failed: ${it.message}") }
        }
    }

    private fun stopInternal() {
        watcherJob?.cancel()
        watcherJob = null
        outputDrainJob?.cancel()
        outputDrainJob = null

        val process = activeProcess
        activeProcess = null
        _isRunning.value = false

        if (process != null) {
            try {
                process.destroy()
                if (!process.waitFor(config.stopTimeoutMs, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(FORCE_STOP_WAIT_MS, TimeUnit.MILLISECONDS)
                }
            } catch (error: InterruptedException) {
                process.destroyForcibly()
                Thread.currentThread().interrupt()
            }
            Log.i(TAG, "usque stopped")
        }
    }

    private fun drainOutputSafely(process: Process, recentLines: ArrayDeque<String>) {
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (rawLine in lines) {
                    val sanitized = sanitizeLogLine(rawLine)
                    if (sanitized.isEmpty()) continue
                    synchronized(recentLines) {
                        if (recentLines.size >= MAX_CAPTURED_LINES) {
                            recentLines.removeFirst()
                        }
                        recentLines.addLast(sanitized)
                    }
                    Log.d(TAG, sanitized)
                }
            }
        } catch (_: IOException) {
            // Stream closed during process shutdown.
        }
    }

    private fun sanitizeLogLine(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val lower = trimmed.lowercase()
        // Never log keys, tokens, JWTs, or raw config payloads.
        if (SENSITIVE_MARKERS.any { lower.contains(it) }) {
            return "[redacted]"
        }
        return trimmed.take(MAX_LOG_LINE_LENGTH)
    }

    private fun enforceOwnerOnlyPermissions(file: File) {
        if (!file.exists()) return
        runCatching { Os.chmod(file.absolutePath, OWNER_READ_WRITE_MODE) }
    }

    private fun readBoundedBytes(uri: Uri, maxBytes: Int): ByteArray {
        val input = try {
            appContext.contentResolver.openInputStream(uri)
        } catch (error: SecurityException) {
            throw IllegalStateException("Нет доступа к выбранному файлу", error)
        } catch (error: IOException) {
            throw IllegalStateException("Не удалось прочитать выбранный файл", error)
        } ?: throw IllegalStateException("Не удалось открыть выбранный файл")

        return try {
            input.use { stream ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var total = 0
                while (total < maxBytes) {
                    val toRead = minOf(buffer.size, maxBytes - total)
                    val read = stream.read(buffer, 0, toRead)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    total += read
                }
                out.toByteArray()
            }
        } catch (error: IOException) {
            throw IllegalStateException("Ошибка чтения выбранного файла", error)
        }
    }

    private fun isTcpPortOpen(host: String, port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), PROBE_TIMEOUT_MS)
            true
        }
    } catch (_: IOException) {
        false
    }

    private companion object {
        const val TAG = "ProcessUsqueController"
        const val BINARY_NAME = "libusque.so"
        const val CONFIG_DIR_NAME = "usque"
        const val CONFIG_FILE_NAME = "config.json"
        const val OWNER_DIR_MODE = 448 // 0700
        const val OWNER_READ_WRITE_MODE = 384 // 0600
        const val DEFAULT_SNI_ADDRESS = WarpSettings.DEFAULT_SNI_ADDRESS
        const val HTTP2_DEFAULT_DNS = "1.1.1.1"

        const val REGISTER_TIMEOUT_MS = 25_000L
        const val READINESS_POLL_MS = 150L
        const val PROBE_TIMEOUT_MS = 150
        const val FORCE_STOP_WAIT_MS = 1_000L
        const val MAX_CAPTURED_LINES = 8
        const val MAX_LOG_LINE_LENGTH = 180

        val SENSITIVE_MARKERS = listOf(
            "private_key",
            "access_token",
            "endpoint_pub_key",
            "begin private",
            "begin ec private",
            "jwt",
            "secret",
            "bearer ",
        )
    }
}
