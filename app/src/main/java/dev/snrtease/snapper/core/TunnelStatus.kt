package dev.snrtease.snapper.core

/**
 * Current lifecycle state of the Snapper tunnel core.
 */
sealed interface TunnelStatus {
    data object Disconnected : TunnelStatus
    data object Connecting : TunnelStatus
    data object Connected : TunnelStatus
    data class Error(val message: String) : TunnelStatus
}
