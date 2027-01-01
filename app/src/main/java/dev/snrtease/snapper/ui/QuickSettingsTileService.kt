package dev.snrtease.snapper.ui

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import dev.snrtease.snapper.R
import dev.snrtease.snapper.core.TunnelStatus
import dev.snrtease.snapper.vpn.SplitTunnelVpnService
import dev.snrtease.snapper.vpn.VpnStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Quick Settings tile for starting/stopping Snapper VPN and reflecting its current state.
 *
 * If VPN consent has not been granted yet, opens [MainActivity] instead of starting the service.
 */
class QuickSettingsTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var statusJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        updateTile(VpnStateHolder.status.value)
        statusJob?.cancel()
        statusJob = scope.launch {
            VpnStateHolder.status.collectLatest { status ->
                updateTile(status)
            }
        }
    }

    override fun onStopListening() {
        statusJob?.cancel()
        statusJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        statusJob?.cancel()
        statusJob = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val status = VpnStateHolder.status.value
        val isActive = status == TunnelStatus.Connected || status == TunnelStatus.Connecting
        if (isActive) {
            startService(SplitTunnelVpnService.stopIntent(this))
            return
        }

        if (VpnService.prepare(this) != null) {
            openApp()
            return
        }

        ContextCompat.startForegroundService(this, SplitTunnelVpnService.startIntent(this))
    }

    private fun updateTile(status: TunnelStatus) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.app_name)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_snapper)
        when (status) {
            TunnelStatus.Connected -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = getString(R.string.vpn_status_connected)
            }

            TunnelStatus.Connecting -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = getString(R.string.vpn_status_connecting)
            }

            TunnelStatus.Disconnected -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = getString(R.string.vpn_status_disconnected)
            }

            is TunnelStatus.Error -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = getString(R.string.vpn_status_error, status.message)
            }
        }
        tile.updateTile()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                REQUEST_CODE_OPEN_APP,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        const val REQUEST_CODE_OPEN_APP = 2001
    }
}
