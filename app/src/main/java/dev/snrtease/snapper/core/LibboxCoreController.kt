package dev.snrtease.snapper.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Process
import android.system.OsConstants
import android.util.Log
import dev.snrtease.snapper.config.ConfigBuilder
import dev.snrtease.snapper.data.RuleRepository
import dev.snrtease.snapper.data.SmartDnsRepository
import dev.snrtease.snapper.data.UsqueTransport
import dev.snrtease.snapper.data.WarpSettingsRepository
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.InetSocketAddress
import java.net.NetworkInterface as JavaNetworkInterface
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface

/**
 * Host callbacks implemented by `SplitTunnelVpnService` for [LibboxCoreController].
 *
 * Ensures `tun0` is created strictly through a single contour (`PlatformInterface.openTun`).
 */
interface LibboxPlatformHost {
    fun openTun(options: TunOptions, isCellular: Boolean, linkMtu: Int): Int
    fun protectSocket(fd: Int): Boolean
    fun closeTunDescriptor()
    fun requestStopFromCore()
    fun requestReloadFromCore()
}

/**
 * [CoreController] backed by `sing-box 1.14.13` (`app/libs/libbox.aar`) and local `usque` SOCKS5
 * bridge (`127.0.0.1:1080`) with selectable `HTTP/3` / `HTTP/2` transport.
 */
class LibboxCoreController(
    context: Context,
    private val host: LibboxPlatformHost,
    private val usqueController: UsqueController,
    private val ruleRepository: RuleRepository,
    private val warpSettingsRepository: WarpSettingsRepository,
    private val smartDnsRepository: SmartDnsRepository,
) : CoreController {

    private val appContext = context.applicationContext
    private val connectivityManager = appContext.getSystemService(ConnectivityManager::class.java)
    private val packageManager = appContext.packageManager

    private val mutex = Mutex()
    private val _status = MutableStateFlow<TunnelStatus>(TunnelStatus.Disconnected)
    override val status: StateFlow<TunnelStatus> = _status.asStateFlow()

    private var commandServer: CommandServer? = null

    @Volatile
    private var underlyingNetwork: Network? = null

    @Volatile
    private var myTunName: String? = null

    @Volatile
    private var activeUsqueTransport: UsqueTransport? = null

    @Volatile
    private var activeUsqueSni: String? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val localDnsTransport = AndroidLocalDNSTransport { underlyingNetwork }

    private val serverHandler = object : CommandServerHandler {
        override fun connectSSHAgent(): Int =
            throw UnsupportedOperationException("SSH agent is not supported")

        override fun getSystemProxyStatus(): SystemProxyStatus =
            SystemProxyStatus().apply {
                available = false
                enabled = false
            }

        override fun serviceReload() {
            host.requestReloadFromCore()
        }

        override fun serviceStop() {
            host.requestStopFromCore()
        }

        override fun setSystemProxyEnabled(enabled: Boolean) = Unit

        override fun triggerNativeCrash(): Unit =
            throw UnsupportedOperationException("triggerNativeCrash is not supported")

        override fun writeDebugMessage(message: String) {
            Log.d(TAG, message)
        }
    }

    private val platformInterface = object : PlatformInterface {
        override fun autoDetectInterfaceControl(fd: Int) {
            if (!host.protectSocket(fd)) {
                throw IllegalStateException("VpnService.protect($fd) returned false")
            }
        }

        override fun cancelNotification(identifier: String, typeID: Int) = Unit

        override fun checkPlatformShell() {
            throw UnsupportedOperationException("Platform shell is not supported")
        }

        override fun clearDNSCache() = Unit

        override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
            unregisterNetworkCallback()
        }

        override fun closeNeighborMonitor(listener: NeighborUpdateListener) = Unit

        override fun createBridge(options: BridgeOptions): BridgeSession =
            throw UnsupportedOperationException("Platform bridge is not supported")

        override fun findConnectionOwner(
            ipProtocol: Int,
            sourceAddress: String,
            sourcePort: Int,
            destinationAddress: String,
            destinationPort: Int,
        ): ConnectionOwner {
            val owner = ConnectionOwner()
            if (connectivityManager == null ||
                (ipProtocol != OsConstants.IPPROTO_TCP && ipProtocol != OsConstants.IPPROTO_UDP)
            ) {
                owner.userId = Process.INVALID_UID
                return owner
            }
            val uid = try {
                connectivityManager.getConnectionOwnerUid(
                    ipProtocol,
                    InetSocketAddress(sourceAddress, sourcePort),
                    InetSocketAddress(destinationAddress, destinationPort),
                )
            } catch (error: Exception) {
                Log.w(TAG, "getConnectionOwnerUid failed: ${error.message}")
                Process.INVALID_UID
            }
            owner.userId = uid
            if (uid != Process.INVALID_UID) {
                val packages = packageManager.getPackagesForUid(uid)?.toList().orEmpty()
                if (packages.isNotEmpty()) {
                    owner.setAndroidPackageNames(stringIterator(packages))
                }
            }
            return owner
        }

        override fun getInterfaces(): NetworkInterfaceIterator {
            val list = buildNetworkInterfaces()
            return networkInterfaceIterator(list)
        }

        override fun includeAllNetworks(): Boolean = false

        override fun localDNSTransport(): LocalDNSTransport = localDnsTransport

        override fun lookupSFTPServer(): String =
            throw UnsupportedOperationException("SFTP server is not supported")

        override fun lookupUser(username: String): PlatformUser =
            throw UnsupportedOperationException("lookupUser is not supported")

        override fun openShellSession(
            user: PlatformUser,
            command: String,
            environ: StringIterator,
            term: String,
            rows: Int,
            cols: Int,
        ): ShellSession = throw UnsupportedOperationException("openShellSession is not supported")

        override fun openTun(options: TunOptions): Int {
            val cm = connectivityManager
            val active = cm?.let { findUnderlyingNetwork(it) } ?: underlyingNetwork
            if (active != null) {
                underlyingNetwork = active
            }
            val caps = if (cm != null && active != null) cm.getNetworkCapabilities(active) else null
            val linkMtu = if (cm != null && active != null) cm.getLinkProperties(active)?.mtu ?: 0 else 0
            val isCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI).not() &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET).not()
            return host.openTun(options, isCellular = isCellular, linkMtu = linkMtu)
        }

        override fun readSystemSSHHostKey(): String =
            throw UnsupportedOperationException("readSystemSSHHostKey is not supported")

        override fun readWIFIState(): WIFIState? = null

        override fun registerMyInterface(name: String) {
            myTunName = name
        }

        override fun sendNotification(notification: Notification) = Unit

        override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
            registerNetworkCallback(listener)
        }

        override fun startNeighborMonitor(listener: NeighborUpdateListener) = Unit

        override fun tailscaleHostname(): String = ""

        override fun underAppStore(): Boolean = false

        override fun underNetworkExtension(): Boolean = false

        override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

        override fun usePlatformBridge(): Boolean = false

        override fun usePlatformShell(): Boolean = false
    }

    override suspend fun start() = mutex.withLock {
        if (_status.value == TunnelStatus.Connected || _status.value == TunnelStatus.Connecting) {
            return@withLock
        }
        _status.value = TunnelStatus.Connecting
        try {
            val rules = ruleRepository.rules.first()
            val smartDnsProfiles = smartDnsRepository.profiles.first()
            val warpSettings = warpSettingsRepository.settings.first()
            val configJson = ConfigBuilder.build(rules, smartDnsProfiles)

            usqueController.configureTransport(warpSettings.usqueTransport)
            usqueController.configureSni(warpSettings.sniAddress)
            usqueController.start()
            activeUsqueTransport = warpSettings.usqueTransport
            activeUsqueSni = warpSettings.sniAddress

            LibboxRuntime.ensureSetup(appContext)
            val server = commandServer ?: Libbox.newCommandServer(serverHandler, platformInterface).also {
                it.start()
                commandServer = it
            }
            server.startOrReloadService(configJson, OverrideOptions())
            _status.value = TunnelStatus.Connected
        } catch (cancelled: CancellationException) {
            closeResourcesSafely()
            _status.value = TunnelStatus.Disconnected
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "Failed to start libbox core: ${error.javaClass.simpleName}")
            closeResourcesSafely()
            _status.value = TunnelStatus.Error(error.message ?: error.javaClass.simpleName)
        }
    }

    override suspend fun stop() = mutex.withLock {
        closeResourcesSafely()
        _status.value = TunnelStatus.Disconnected
    }

    override suspend fun reloadConfig() = mutex.withLock {
        val server = commandServer ?: return@withLock
        if (_status.value != TunnelStatus.Connected) {
            return@withLock
        }
        _status.value = TunnelStatus.Connecting
        try {
            val rules = ruleRepository.rules.first()
            val smartDnsProfiles = smartDnsRepository.profiles.first()
            val warpSettings = warpSettingsRepository.settings.first()
            val configJson = ConfigBuilder.build(rules, smartDnsProfiles)

            val previousTransport = activeUsqueTransport
            val previousSni = activeUsqueSni
            usqueController.configureTransport(warpSettings.usqueTransport)
            usqueController.configureSni(warpSettings.sniAddress)
            when {
                !usqueController.isRunning.value -> usqueController.start()
                previousTransport != warpSettings.usqueTransport ||
                    previousSni != warpSettings.sniAddress -> usqueController.restart()
            }
            activeUsqueTransport = warpSettings.usqueTransport
            activeUsqueSni = warpSettings.sniAddress

            server.startOrReloadService(configJson, OverrideOptions())
            _status.value = TunnelStatus.Connected
        } catch (cancelled: CancellationException) {
            closeResourcesSafely()
            _status.value = TunnelStatus.Disconnected
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "Failed to reload libbox config: ${error.javaClass.simpleName}")
            closeResourcesSafely()
            _status.value = TunnelStatus.Error(error.message ?: error.javaClass.simpleName)
        }
    }

    private suspend fun closeResourcesSafely() {
        unregisterNetworkCallback()
        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
                .onFailure { Log.w(TAG, "closeService failed: ${it.message}") }
            runCatching { server.close() }
                .onFailure { Log.w(TAG, "commandServer.close failed: ${it.message}") }
        }
        host.closeTunDescriptor()
        if (usqueController.isRunning.value || activeUsqueTransport != null) {
            runCatching { usqueController.stop() }
                .onFailure { Log.w(TAG, "usqueController.stop failed: ${it.message}") }
        }
        activeUsqueTransport = null
        activeUsqueSni = null
        underlyingNetwork = null
        myTunName = null
    }

    private fun registerNetworkCallback(listener: InterfaceUpdateListener) {
        val cm = connectivityManager ?: return
        unregisterNetworkCallback()

        val initialNetwork = findUnderlyingNetwork(cm)
        if (initialNetwork != null) {
            underlyingNetwork = initialNetwork
            notifyListener(cm, initialNetwork, listener)
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshBestUnderlyingNetwork(cm, listener)
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                refreshBestUnderlyingNetwork(cm, listener)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
                if (network == underlyingNetwork) {
                    notifyListener(cm, network, listener)
                }
            }

            override fun onLost(network: Network) {
                if (network == underlyingNetwork) {
                    val replacement = findUnderlyingNetwork(cm, excludedNetwork = network)
                    underlyingNetwork = replacement
                    if (replacement != null) {
                        notifyListener(cm, replacement, listener)
                    } else {
                        listener.updateDefaultInterface("", -1, false, false)
                    }
                }
            }
        }

        networkCallback = callback
        cm.registerNetworkCallback(request, callback)
    }

    private fun refreshBestUnderlyingNetwork(
        cm: ConnectivityManager,
        listener: InterfaceUpdateListener,
    ) {
        val best = findUnderlyingNetwork(cm) ?: return
        val changed = best != underlyingNetwork
        underlyingNetwork = best
        if (changed) {
            notifyListener(cm, best, listener)
        }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = connectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun findUnderlyingNetwork(
        cm: ConnectivityManager,
        excludedNetwork: Network? = null,
    ): Network? {
        val activeNetwork = cm.activeNetwork
        @Suppress("DEPRECATION")
        val candidates = cm.allNetworks.mapNotNull { network ->
            if (network == excludedNetwork) return@mapNotNull null
            val caps = cm.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            ) {
                return@mapNotNull null
            }
            val linkProps = cm.getLinkProperties(network) ?: return@mapNotNull null
            val name = linkProps.interfaceName ?: return@mapNotNull null
            if (name == myTunName) return@mapNotNull null
            NetworkPolicyHelpers.NetworkCandidate(
                token = network,
                interfaceName = name,
                isActiveNetwork = network == activeNetwork,
                isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                isWifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                linkMtu = linkProps.mtu,
            )
        }
        return NetworkPolicyHelpers.selectBestNetwork(candidates)?.token
    }

    private fun notifyListener(
        cm: ConnectivityManager,
        network: Network,
        listener: InterfaceUpdateListener,
        providedCaps: NetworkCapabilities? = null,
    ) {
        val linkProperties = cm.getLinkProperties(network) ?: return
        val name = linkProperties.interfaceName ?: return
        if (name == myTunName) return
        val index = runCatching { JavaNetworkInterface.getByName(name)?.index ?: -1 }.getOrDefault(-1)
        val caps = providedCaps ?: cm.getNetworkCapabilities(network)
        val isExpensive = caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        listener.updateDefaultInterface(name, index, isExpensive, false)
    }

    private fun buildNetworkInterfaces(): List<LibboxNetworkInterface> {
        val cm = connectivityManager ?: return emptyList()
        val result = mutableListOf<LibboxNetworkInterface>()
        val seenNames = mutableSetOf<String>()

        @Suppress("DEPRECATION")
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            val linkProperties = cm.getLinkProperties(network) ?: continue
            val name = linkProperties.interfaceName ?: continue
            if (name == myTunName || !seenNames.add(name)) continue

            val addresses = linkProperties.linkAddresses.mapNotNull { linkAddress ->
                val host = linkAddress.address?.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                "$host/${linkAddress.prefixLength}"
            }
            if (addresses.isEmpty()) continue

            val index = runCatching { JavaNetworkInterface.getByName(name)?.index ?: 0 }.getOrDefault(0)
            val dnsServers = linkProperties.dnsServers.mapNotNull { addr ->
                addr.hostAddress?.substringBefore('%')
            }
            val gateways = linkProperties.routes
                .filter { it.isDefaultRoute && it.gateway != null }
                .mapNotNull { it.gateway?.hostAddress?.substringBefore('%') }

            val type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                else -> Libbox.InterfaceTypeOther
            }

            result.add(
                LibboxNetworkInterface().apply {
                    this.index = index
                    this.mtu = if (linkProperties.mtu > 0) linkProperties.mtu else DEFAULT_MTU
                    this.name = name
                    this.addresses = stringIterator(addresses)
                    this.flags = OsConstants.IFF_UP or OsConstants.IFF_RUNNING or OsConstants.IFF_MULTICAST
                    this.type = type
                    this.dnsServer = stringIterator(dnsServers)
                    this.gateway = stringIterator(gateways)
                    this.metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                },
            )
        }
        return result
    }

    private fun stringIterator(items: List<String>): StringIterator = object : StringIterator {
        private var position = 0
        override fun hasNext(): Boolean = position < items.size
        override fun len(): Int = items.size
        override fun next(): String = items[position++]
    }

    private fun networkInterfaceIterator(items: List<LibboxNetworkInterface>): NetworkInterfaceIterator =
        object : NetworkInterfaceIterator {
            private var position = 0
            override fun hasNext(): Boolean = position < items.size
            override fun next(): LibboxNetworkInterface = items[position++]
        }

    private companion object {
        const val TAG = "LibboxCoreController"
        const val DEFAULT_MTU = 1500
    }
}
