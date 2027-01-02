package dev.snrtease.snapper.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.snrtease.snapper.R
import dev.snrtease.snapper.core.CoreController
import dev.snrtease.snapper.core.LibboxCoreController
import dev.snrtease.snapper.core.LibboxPlatformHost
import dev.snrtease.snapper.core.NetworkPolicyHelpers
import dev.snrtease.snapper.core.ProcessUsqueController
import dev.snrtease.snapper.core.TunnelStatus
import dev.snrtease.snapper.data.RuleRepository
import dev.snrtease.snapper.data.SmartDnsRepository
import dev.snrtease.snapper.data.WarpSettingsRepository
import dev.snrtease.snapper.ui.QuickSettingsTileService
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.TunOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground [VpnService] hosting `libbox` (`sing-box 1.14.13`) in `direct` mode (Step 7).
 *
 * `tun0` is created strictly through a single contour inside [openTun] (called by `libbox`).
 * Excludes this app via [Builder.addDisallowedApplication] without mixing allowed/disallowed lists,
 * and exposes [protectSocket] wired to `libbox`'s `autoDetectInterfaceControl(fd)`.
 */
class SplitTunnelVpnService : VpnService(), LibboxPlatformHost {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private val commandSequence = AtomicLong(0L)
    private val isStopping = AtomicBoolean(false)
    private val isForeground = AtomicBoolean(false)

    private lateinit var usqueController: ProcessUsqueController
    private lateinit var coreController: CoreController
    private var statusObserverJob: Job? = null
    private var activeCommandJob: Job? = null

    private val tunLock = Any()
    private var tunInterface: ParcelFileDescriptor? = null

    private fun createCoreController(): CoreController {
        usqueController = ProcessUsqueController(this)
        return LibboxCoreController(
            context = this,
            host = this,
            usqueController = usqueController,
            ruleRepository = RuleRepository.create(this),
            warpSettingsRepository = WarpSettingsRepository.create(this),
            smartDnsRepository = SmartDnsRepository.create(this),
        )
    }

    override fun onCreate() {
        super.onCreate()
        coreController = createCoreController()
        ensureNotificationChannel()
        statusObserverJob = serviceScope.launch {
            coreController.status.collectLatest { status ->
                publishStatus(status)
                if (isForeground.get() && !isStopping.get()) {
                    updateNotification(status)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            null, SERVICE_INTERFACE, ACTION_START -> {
                val token = commandSequence.incrementAndGet()
                isStopping.set(false)
                promoteToForeground(coreController.status.value)
                enqueueStart(token)
            }

            ACTION_RELOAD -> {
                if (!isForeground.get()) {
                    stopSelf(startId)
                } else {
                    val token = commandSequence.incrementAndGet()
                    enqueueReload(token)
                }
            }

            ACTION_STOP -> {
                initiateStop()
            }

            else -> {
                Log.w(TAG, "Ignoring unknown action: ${intent.action}")
                if (!isForeground.get()) {
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        Log.i(TAG, "VPN permission revoked; stopping service")
        initiateStop()
        super.onRevoke()
    }

    override fun onDestroy() {
        isStopping.set(true)
        isForeground.set(false)
        statusObserverJob?.cancel()
        statusObserverJob = null
        activeCommandJob?.cancel()
        activeCommandJob = null
        closeTunInterface()
        if (::usqueController.isInitialized) {
            usqueController.terminateImmediately()
        }
        if (VpnStateHolder.status.value !is TunnelStatus.Error) {
            publishStatus(TunnelStatus.Disconnected)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Hook for protecting sockets created by the core/upstream client from re-entering the TUN.
     *
     * Default mode excludes this app via [Builder.addDisallowedApplication]. Wire `libbox`'s
     * socket-control callback to this method when integrating `app/libs/libbox.aar` and for
     * Always-on Lockdown VPN support.
     */
    override fun protectSocket(fd: Int): Boolean = protect(fd)

    override fun openTun(options: TunOptions, isCellular: Boolean, linkMtu: Int): Int {
        if (prepare(this) != null) {
            throw IllegalStateException("VPN consent has not been granted")
        }
        val builder = configureVpnBuilder(Builder(), options, isCellular, linkMtu)
        val established = builder.establish()
            ?: throw IllegalStateException("VpnService.Builder.establish() returned null")
        synchronized(tunLock) {
            val previous = tunInterface
            tunInterface = established
            closeQuietly(previous)
        }
        return established.fd
    }

    override fun closeTunDescriptor() {
        closeTunInterface()
    }

    override fun requestStopFromCore() {
        initiateStop()
    }

    override fun requestReloadFromCore() {
        if (isForeground.get() && !isStopping.get()) {
            val token = commandSequence.incrementAndGet()
            enqueueReload(token)
        }
    }

    /**
     * Configures the [Builder] strictly from `libbox` [TunOptions].
     *
     * Uses [Builder.addDisallowedApplication] only — never mixes allowed/disallowed lists.
     */
    private fun configureVpnBuilder(
        builder: Builder,
        options: TunOptions,
        isCellular: Boolean,
        linkMtu: Int,
    ): Builder {
        val effectiveMtu = NetworkPolicyHelpers.computeEffectiveTunMtu(
            configMtu = options.mtu,
            isCellular = isCellular,
            linkMtu = linkMtu,
        )
        Log.i(TAG, "Opening TUN with effectiveMtu=$effectiveMtu (configMtu=${options.mtu}, linkMtu=$linkMtu, cellular=$isCellular)")
        builder
            .setSession(getString(R.string.app_name))
            .setMtu(effectiveMtu)
            .setMetered(false)

        addAddresses(builder, options.inet4Address)
        addAddresses(builder, options.inet6Address)

        if (options.autoRoute) {
            val dnsMode = options.dnsMode?.value
            if (dnsMode != Libbox.DNSModeDisabled) {
                val dnsIterator = options.dnsServerAddress
                while (dnsIterator.hasNext()) {
                    val server = dnsIterator.next()
                    if (!server.isNullOrBlank()) {
                        builder.addDnsServer(server)
                    }
                }
            }

            if (!addRoutes(builder, options.inet4RouteAddress)) {
                addRoutes(builder, options.inet4RouteRange)
            }
            if (!addRoutes(builder, options.inet6RouteAddress)) {
                addRoutes(builder, options.inet6RouteRange)
            }
        }

        val excludedPackages = mutableSetOf(packageName)
        val excludeIterator = options.excludePackage
        while (excludeIterator.hasNext()) {
            val pkg = excludeIterator.next()
            if (!pkg.isNullOrBlank()) {
                excludedPackages.add(pkg)
            }
        }
        for (pkg in excludedPackages) {
            try {
                builder.addDisallowedApplication(pkg)
            } catch (error: PackageManager.NameNotFoundException) {
                if (pkg == packageName) {
                    throw IllegalStateException("Unable to exclude own package from VPN: $pkg", error)
                }
                Log.w(TAG, "Excluded package not found: $pkg")
            }
        }

        return builder
    }

    private fun addAddresses(builder: Builder, iterator: RoutePrefixIterator) {
        while (iterator.hasNext()) {
            val prefix = iterator.next() ?: continue
            builder.addAddress(prefix.address(), prefix.prefix())
        }
    }

    private fun addRoutes(builder: Builder, iterator: RoutePrefixIterator): Boolean {
        var addedAny = false
        while (iterator.hasNext()) {
            val prefix = iterator.next() ?: continue
            builder.addRoute(prefix.address(), prefix.prefix())
            addedAny = true
        }
        return addedAny
    }

    private fun enqueueStart(token: Long) {
        activeCommandJob?.cancel()
        activeCommandJob = serviceScope.launch {
            lifecycleMutex.withLock {
                if (isStopping.get() || commandSequence.get() != token) {
                    return@withLock
                }
                try {
                    if (prepare(this@SplitTunnelVpnService) != null) {
                        throw IllegalStateException("VPN consent has not been granted")
                    }
                    coreController.start()
                    if (coreController.status.value is TunnelStatus.Error) {
                        closeTunInterface()
                    } else if (isForeground.get() && !isStopping.get()) {
                        updateNotification(coreController.status.value)
                    }
                } catch (cancelled: CancellationException) {
                    closeTunInterface()
                    throw cancelled
                } catch (error: Exception) {
                    Log.e(TAG, "Failed to start tunnel", error)
                    withContext(NonCancellable) {
                        coreController.stop()
                        closeTunInterface()
                    }
                    if (commandSequence.get() == token) {
                        val message = error.message ?: error.javaClass.simpleName
                        val errorStatus = TunnelStatus.Error(message)
                        publishStatus(errorStatus)
                        updateNotification(errorStatus)
                        stopForegroundCompat()
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun enqueueReload(token: Long) {
        activeCommandJob?.cancel()
        activeCommandJob = serviceScope.launch {
            lifecycleMutex.withLock {
                if (isStopping.get() || commandSequence.get() != token) {
                    return@withLock
                }
                try {
                    coreController.reloadConfig()
                    if (coreController.status.value is TunnelStatus.Error) {
                        closeTunInterface()
                    }
                    if (isForeground.get() && !isStopping.get()) {
                        updateNotification(coreController.status.value)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.e(TAG, "Failed to reload tunnel config", error)
                    if (isForeground.get() && !isStopping.get()) {
                        val message = error.message ?: error.javaClass.simpleName
                        updateNotification(TunnelStatus.Error(message))
                    }
                }
            }
        }
    }

    private fun initiateStop() {
        val token = commandSequence.incrementAndGet()
        isStopping.set(true)
        activeCommandJob?.cancel()
        activeCommandJob = serviceScope.launch {
            lifecycleMutex.withLock {
                withContext(NonCancellable) {
                    try {
                        coreController.stop()
                    } catch (error: Exception) {
                        Log.e(TAG, "Error while stopping core controller", error)
                    } finally {
                        closeTunInterface()
                    }
                }
                if (commandSequence.get() == token) {
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
    }

    private fun closeTunInterface() {
        val toClose = synchronized(tunLock) {
            val current = tunInterface
            tunInterface = null
            current
        }
        closeQuietly(toClose)
    }

    private fun closeQuietly(descriptor: ParcelFileDescriptor?) {
        if (descriptor == null) return
        try {
            descriptor.close()
        } catch (error: IOException) {
            Log.w(TAG, "Failed to close TUN descriptor", error)
        }
    }

    private fun promoteToForeground(status: TunnelStatus) {
        val notification = buildNotification(status)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        isForeground.set(true)
    }

    private fun stopForegroundCompat() {
        isForeground.set(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(NOTIFICATION_CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.vpn_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun publishStatus(status: TunnelStatus) {
        VpnStateHolder.updateStatus(status)
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, QuickSettingsTileService::class.java),
            )
        }
    }

    private fun updateNotification(status: TunnelStatus) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(status))
    }

    private fun buildNotification(status: TunnelStatus): Notification {
        val stopIntent = Intent(this, SplitTunnelVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val contentText = when (status) {
            TunnelStatus.Disconnected -> getString(R.string.vpn_status_disconnected)
            TunnelStatus.Connecting -> getString(R.string.vpn_status_connecting)
            TunnelStatus.Connected -> getString(R.string.vpn_status_connected)
            is TunnelStatus.Error -> getString(R.string.vpn_status_error, status.message)
        }

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_vpn_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.vpn_notification_action_stop), stopPendingIntent)
            .build()
    }

    companion object {
        private const val TAG = "SplitTunnelVpnService"

        const val ACTION_START = "dev.snrtease.snapper.action.START"
        const val ACTION_STOP = "dev.snrtease.snapper.action.STOP"
        const val ACTION_RELOAD = "dev.snrtease.snapper.action.RELOAD"

        const val NOTIFICATION_CHANNEL_ID = "snapper_vpn"
        const val NOTIFICATION_ID = 1001
        private const val REQUEST_CODE_STOP = 1002

        fun startIntent(context: Context): Intent =
            Intent(context, SplitTunnelVpnService::class.java).apply { action = ACTION_START }

        fun stopIntent(context: Context): Intent =
            Intent(context, SplitTunnelVpnService::class.java).apply { action = ACTION_STOP }

        fun reloadIntent(context: Context): Intent =
            Intent(context, SplitTunnelVpnService::class.java).apply { action = ACTION_RELOAD }
    }
}
