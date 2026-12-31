package dev.snrtease.snapper.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class StubCoreControllerTest {

    @Test
    fun initialStatusIsDisconnected() {
        val controller = StubCoreController()
        assertEquals(TunnelStatus.Disconnected, controller.status.value)
    }

    @Test
    fun startAndStopTransitionStateCleanly() = runTest {
        val controller = StubCoreController()

        controller.start()
        assertEquals(TunnelStatus.Connected, controller.status.value)

        // Idempotent start
        controller.start()
        assertEquals(TunnelStatus.Connected, controller.status.value)

        controller.stop()
        assertEquals(TunnelStatus.Disconnected, controller.status.value)

        // Idempotent stop
        controller.stop()
        assertEquals(TunnelStatus.Disconnected, controller.status.value)
    }

    @Test
    fun reloadConfigStaysDisconnectedWhenStoppedAndConnectedWhenRunning() = runTest {
        val controller = StubCoreController()

        controller.reloadConfig()
        assertEquals(TunnelStatus.Disconnected, controller.status.value)

        controller.start()
        controller.reloadConfig()
        assertEquals(TunnelStatus.Connected, controller.status.value)
    }
}
