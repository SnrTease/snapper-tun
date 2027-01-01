package dev.snrtease.snapper.core

import dev.snrtease.snapper.data.UsqueTransport
import kotlinx.coroutines.flow.StateFlow

/**
 * Runtime configuration for the local `usque` SOCKS5 upstream client.
 */
data class UsqueConfig(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val startupTimeoutMs: Long = DEFAULT_STARTUP_TIMEOUT_MS,
    val stopTimeoutMs: Long = DEFAULT_STOP_TIMEOUT_MS,
    val restartBackoffMs: Long = DEFAULT_RESTART_BACKOFF_MS,
    val maxRestartAttempts: Int = DEFAULT_MAX_RESTART_ATTEMPTS,
    val sniAddress: String? = null,
    val useHttp2: Boolean = false,
    val noTunnelIpv6: Boolean = false,
    val dnsServers: List<String> = emptyList(),
) {
    init {
        require(host.isNotBlank()) { "host must not be blank" }
        require(port in 1..65535) { "port must be in 1..65535" }
        require(startupTimeoutMs > 0) { "startupTimeoutMs must be positive" }
        require(stopTimeoutMs > 0) { "stopTimeoutMs must be positive" }
        require(restartBackoffMs >= 0) { "restartBackoffMs must be non-negative" }
        require(maxRestartAttempts >= 0) { "maxRestartAttempts must be non-negative" }
    }

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 1080
        const val DEFAULT_STARTUP_TIMEOUT_MS = 5_000L
        const val DEFAULT_STOP_TIMEOUT_MS = 3_000L
        const val DEFAULT_RESTART_BACKOFF_MS = 1_000L
        const val DEFAULT_MAX_RESTART_ATTEMPTS = 3
    }
}

/**
 * Lifecycle contract for managing the local `usque` SOCKS5 upstream process/library.
 */
interface UsqueController {
    val config: UsqueConfig
    val isRunning: StateFlow<Boolean>

    fun configureTransport(transport: UsqueTransport) = Unit

    fun configureSni(sniAddress: String) = Unit

    suspend fun start()

    suspend fun stop()

    suspend fun restart()
}
