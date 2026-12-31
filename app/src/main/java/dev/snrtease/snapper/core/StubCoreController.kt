package dev.snrtease.snapper.core

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

/**
 * Stub implementation of [CoreController] for Step 1 while `app/libs/libbox.aar` is absent.
 *
 * Tracks lifecycle state transitions in `direct` mode without forwarding packets or referencing
 * any unverified `libbox` APIs.
 *
 * TODO(libbox): Once `app/libs/libbox.aar` is added:
 * 1. Extract `classes.jar` from `app/libs/libbox.aar` and inspect real packages/classes/signatures
 *    with `javap` before writing `LibboxCoreController` (do NOT guess method names or signatures).
 * 2. Wire the real `libbox` platform callback interface (e.g. `PlatformInterface` if present in
 *    that exact `.aar` build) to `SplitTunnelVpnService`:
 *    - TUN creation/open callback -> `SplitTunnelVpnService` builder (`addDisallowedApplication`,
 *      no mixing with `addAllowedApplication`) returning the TUN fd according to `.aar` ownership rules.
 *    - Socket protection callback (e.g. `autoDetectInterfaceControl(fd)`) ->
 *      `SplitTunnelVpnService.protectSocket(fd)` (`VpnService.protect(fd)`) for Lockdown mode.
 *    - Connection owner lookup callback -> `ConnectivityManager.getConnectionOwnerUid()` (API 29+).
 *    - Default network/interface monitor callbacks and local DNS/log hooks required by that build.
 * 3. Clarify FD ownership (whether `libbox` detaches/closes the TUN fd or the service owns it).
 * 4. Supply validated `sing-box 1.14.13` JSON config in `direct` mode first (without deprecated
 *    fields such as `inbound.sniff` or `dns` outbound), then extend with `ConfigBuilder`.
 * 5. Implement real `reloadConfig()` semantics (in-place reload vs clean restart) and map core
 *    startup/runtime failures to [TunnelStatus.Error].
 */
class StubCoreController : CoreController {

    private val mutex = Mutex()
    private val _status = MutableStateFlow<TunnelStatus>(TunnelStatus.Disconnected)
    override val status: StateFlow<TunnelStatus> = _status.asStateFlow()

    override suspend fun start() = mutex.withLock {
        if (_status.value == TunnelStatus.Connected || _status.value == TunnelStatus.Connecting) {
            return@withLock
        }
        _status.value = TunnelStatus.Connecting
        coroutineContext.ensureActive()
        // TODO(libbox): Replace with actual core startup in `direct` mode.
        _status.value = TunnelStatus.Connected
    }

    override suspend fun stop() = mutex.withLock {
        if (_status.value == TunnelStatus.Disconnected) {
            return@withLock
        }
        // TODO(libbox): Stop and release the real core instance and its platform callbacks.
        _status.value = TunnelStatus.Disconnected
    }

    override suspend fun reloadConfig() = mutex.withLock {
        if (_status.value != TunnelStatus.Connected) {
            return@withLock
        }
        _status.value = TunnelStatus.Connecting
        coroutineContext.ensureActive()
        // TODO(libbox): Reload the real `sing-box 1.14.13` `direct`-mode config here.
        _status.value = TunnelStatus.Connected
    }
}
