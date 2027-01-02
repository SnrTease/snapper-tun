package dev.snrtease.snapper.core

/**
 * Pure-JVM helpers for selecting the best underlying non-VPN network and adapting TUN MTU
 * on cellular connections (where GTP / IPv6 / 464XLAT encapsulation often lowers path MTU
 * below the default 1408).
 */
object NetworkPolicyHelpers {
    const val MIN_TUN_MTU = 1280
    const val CELLULAR_MAX_TUN_MTU = 1360

    data class NetworkCandidate<T>(
        val token: T,
        val interfaceName: String,
        val isActiveNetwork: Boolean,
        val isValidated: Boolean,
        val isWifiOrEthernet: Boolean,
        val isCellular: Boolean,
        val linkMtu: Int,
    )

    /**
     * Scores and picks the best underlying non-VPN network candidate.
     *
     * Prefers validated networks over unvalidated ones, the system active network over
     * secondary bearers (important on dual-SIM / IMS / multi-PDP cellular setups), and
     * Wi-Fi/Ethernet over cellular when both are available.
     */
    fun <T> selectBestNetwork(candidates: List<NetworkCandidate<T>>): NetworkCandidate<T>? {
        return candidates.maxByOrNull { score(it) }
    }

    private fun <T> score(c: NetworkCandidate<T>): Int {
        var value = 0
        if (c.isValidated) value += 100
        if (c.isActiveNetwork) value += 50
        if (c.isWifiOrEthernet) value += 20
        if (c.isCellular) value += 10
        return value
    }

    /**
     * Computes a safe TUN MTU clamped to the underlying link MTU and a conservative ceiling
     * on cellular networks to prevent black-holed/fragmented UDP/TLS packets.
     */
    fun computeEffectiveTunMtu(
        configMtu: Int,
        isCellular: Boolean,
        linkMtu: Int,
    ): Int {
        var mtu = configMtu
        if (linkMtu in MIN_TUN_MTU..1500) {
            mtu = minOf(mtu, linkMtu)
        }
        if (isCellular) {
            mtu = minOf(mtu, CELLULAR_MAX_TUN_MTU)
        }
        return mtu.coerceAtLeast(MIN_TUN_MTU)
    }
}
