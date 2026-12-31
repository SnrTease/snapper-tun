package dev.snrtease.snapper.core

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

/**
 * Stub implementation of [UsqueController] for Step 4 while the real `usque` binary/library is
 * not present in the repository or environment.
 *
 * Does NOT spawn any process or guess unverified `usque` CLI arguments.
 *
 * TODO(usque): Once the real `usque` binary or native/Go library is added:
 * 1. Inspect actual flags/API (`--help` or README) before building any command line or binding call.
 * 2. Decide packaging for Android (`jniLibs/<abi>/libusque.so` vs Go-bound AAR) and keep any
 *    user/profile credentials outside source control.
 * 3. Routing loop prevention: in default mode `SplitTunnelVpnService` calls
 *    `addDisallowedApplication(packageName)`, so `usque` outbound sockets bypass the TUN
 *    automatically. Under Always-on Lockdown VPN, wire socket protection through
 *    `SplitTunnelVpnService.protectSocket(fd)`.
 * 4. Implement real supervision:
 *    - wait up to [UsqueConfig.startupTimeoutMs] for `config.host:config.port` SOCKS5 readiness;
 *    - stop gracefully within [UsqueConfig.stopTimeoutMs], then force-terminate if still alive;
 *    - detect unexpected crashes/exits and restart with backoff ([UsqueConfig.restartBackoffMs])
 *      up to [UsqueConfig.maxRestartAttempts] attempts without leaking coroutines or processes.
 */
class StubUsqueController(
    override val config: UsqueConfig = UsqueConfig(),
) : UsqueController {

    private val mutex = Mutex()
    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    override suspend fun start() = mutex.withLock {
        if (_isRunning.value) {
            return@withLock
        }
        coroutineContext.ensureActive()
        // TODO(usque): Start real `usque` client bound to config.host:config.port and await readiness.
        _isRunning.value = true
    }

    override suspend fun stop() = mutex.withLock {
        if (!_isRunning.value) {
            return@withLock
        }
        // TODO(usque): Gracefully stop `usque` within config.stopTimeoutMs and clean up crash watcher.
        _isRunning.value = false
    }

    override suspend fun restart() = mutex.withLock {
        // TODO(usque): Terminate existing instance cleanly, wait config.restartBackoffMs if needed,
        // and restart using verified CLI flags / library API.
        _isRunning.value = false
        coroutineContext.ensureActive()
        _isRunning.value = true
    }
}
