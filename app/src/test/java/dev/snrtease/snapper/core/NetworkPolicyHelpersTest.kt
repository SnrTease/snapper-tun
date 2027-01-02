package dev.snrtease.snapper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkPolicyHelpersTest {

    @Test
    fun selectsValidatedWifiOverUnvalidatedOrSecondaryCellular() {
        val secondaryCellular = NetworkPolicyHelpers.NetworkCandidate(
            token = "rmnet1",
            interfaceName = "rmnet_data1",
            isActiveNetwork = false,
            isValidated = false,
            isWifiOrEthernet = false,
            isCellular = true,
            linkMtu = 1400,
        )
        val primaryCellular = NetworkPolicyHelpers.NetworkCandidate(
            token = "rmnet0",
            interfaceName = "rmnet_data0",
            isActiveNetwork = true,
            isValidated = true,
            isWifiOrEthernet = false,
            isCellular = true,
            linkMtu = 1400,
        )
        val wifi = NetworkPolicyHelpers.NetworkCandidate(
            token = "wlan0",
            interfaceName = "wlan0",
            isActiveNetwork = true,
            isValidated = true,
            isWifiOrEthernet = true,
            isCellular = false,
            linkMtu = 1500,
        )
        val inactiveCellular = primaryCellular.copy(isActiveNetwork = false)

        assertEquals(
            "rmnet0",
            NetworkPolicyHelpers.selectBestNetwork(listOf(secondaryCellular, primaryCellular))?.token,
        )
        assertEquals(
            "wlan0",
            NetworkPolicyHelpers.selectBestNetwork(listOf(secondaryCellular, inactiveCellular, wifi))?.token,
        )
        assertEquals(
            "rmnet0",
            NetworkPolicyHelpers.selectBestNetwork(listOf(secondaryCellular, primaryCellular, wifi.copy(isActiveNetwork = false)))?.token,
        )
        assertNull(NetworkPolicyHelpers.selectBestNetwork(emptyList<NetworkPolicyHelpers.NetworkCandidate<String>>()))
    }

    @Test
    fun prefersActiveCellularWhenWifiIsUnvalidated() {
        val staleWifi = NetworkPolicyHelpers.NetworkCandidate(
            token = "wlan0",
            interfaceName = "wlan0",
            isActiveNetwork = false,
            isValidated = false,
            isWifiOrEthernet = true,
            isCellular = false,
            linkMtu = 1500,
        )
        val validatedCellular = NetworkPolicyHelpers.NetworkCandidate(
            token = "rmnet0",
            interfaceName = "rmnet_data0",
            isActiveNetwork = true,
            isValidated = true,
            isWifiOrEthernet = false,
            isCellular = true,
            linkMtu = 1400,
        )

        assertEquals(
            "rmnet0",
            NetworkPolicyHelpers.selectBestNetwork(listOf(staleWifi, validatedCellular))?.token,
        )
    }

    @Test
    fun clampsTunMtuSafelyOnCellularAndWifi() {
        assertEquals(1408, NetworkPolicyHelpers.computeEffectiveTunMtu(1408, isCellular = false, linkMtu = 1500))
        assertEquals(1408, NetworkPolicyHelpers.computeEffectiveTunMtu(1408, isCellular = false, linkMtu = 0))
        assertEquals(1360, NetworkPolicyHelpers.computeEffectiveTunMtu(1408, isCellular = true, linkMtu = 1500))
        assertEquals(1360, NetworkPolicyHelpers.computeEffectiveTunMtu(1408, isCellular = true, linkMtu = 0))
        assertEquals(1320, NetworkPolicyHelpers.computeEffectiveTunMtu(1408, isCellular = true, linkMtu = 1320))
        assertEquals(1280, NetworkPolicyHelpers.computeEffectiveTunMtu(1408, isCellular = true, linkMtu = 1280))
    }
}
