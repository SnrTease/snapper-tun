package dev.snrtease.snapper.core

import kotlinx.coroutines.flow.StateFlow

/**
 * Lifecycle contract for the packet-routing core.
 *
 * Step 1 operates in `direct` mode only. Implementations must be safe to invoke
 * concurrently and must release all coroutines, listeners, and descriptors in [stop].
 */
interface CoreController {
    val status: StateFlow<TunnelStatus>

    suspend fun start()

    suspend fun stop()

    suspend fun reloadConfig()
}
