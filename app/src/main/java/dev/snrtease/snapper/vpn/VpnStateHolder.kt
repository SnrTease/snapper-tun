package dev.snrtease.snapper.vpn

import dev.snrtease.snapper.core.TunnelStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-process bridge exposing the latest [TunnelStatus] from [SplitTunnelVpnService]
 * to UI screens and [dev.snrtease.snapper.ui.QuickSettingsTileService].
 */
object VpnStateHolder {
    private val _status = MutableStateFlow<TunnelStatus>(TunnelStatus.Disconnected)
    val status: StateFlow<TunnelStatus> = _status.asStateFlow()

    fun updateStatus(newStatus: TunnelStatus) {
        _status.value = newStatus
    }
}
