package app.linkpoint.viewer

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CarModeMonitorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeCarModeAccess(
        var uiModeCar: Boolean = false,
    ) : CarModeMonitor.CarModeAccess {
        var registeredReceiver: BroadcastReceiver? = null
        var registeredFilter: IntentFilter? = null
        var unregisterCount: Int = 0

        override fun isUiModeCar(): Boolean = uiModeCar

        override fun registerReceiver(receiver: BroadcastReceiver, filter: IntentFilter) {
            registeredReceiver = receiver
            registeredFilter = filter
        }

        override fun unregisterReceiver(receiver: BroadcastReceiver) {
            unregisterCount += 1
            if (registeredReceiver === receiver) {
                registeredReceiver = null
            }
        }
    }

    @Test
    fun tracksUiModeBroadcastsAndMediaBrowserSessionAsCombinedCarModeActive() {
        val access = FakeCarModeAccess(uiModeCar = false)
        val monitor = CarModeMonitor(access)

        assertFalse(monitor.state.value.active)
        monitor.start()
        assertTrue(monitor.isRegistered)
        assertFalse(monitor.state.value.active)

        // Enter car mode via UiModeManager broadcast.
        monitor.receiver.onReceive(null, Intent(UiModeManager.ACTION_ENTER_CAR_MODE))
        assertTrue(monitor.state.value.uiModeCarActive)
        assertTrue(monitor.state.value.active)

        // Android Auto media browser connects too.
        monitor.setMediaBrowserSessionActive(true)
        assertTrue(monitor.state.value.mediaBrowserSessionActive)
        assertTrue(monitor.state.value.active)

        // Exit car UI mode, but Android Auto media browser is still connected -> stays active.
        monitor.receiver.onReceive(null, Intent(UiModeManager.ACTION_EXIT_CAR_MODE))
        assertFalse(monitor.state.value.uiModeCarActive)
        assertTrue(monitor.state.value.mediaBrowserSessionActive)
        assertTrue(monitor.state.value.active)

        // Media browser disconnects -> car mode becomes inactive.
        monitor.setMediaBrowserSessionActive(false)
        assertFalse(monitor.state.value.active)

        monitor.stop()
        assertFalse(monitor.isRegistered)
        assertEquals(1, access.unregisterCount)
    }

    @Test
    fun pollsInitialUiModeCarOnStart() {
        val access = FakeCarModeAccess(uiModeCar = true)
        val monitor = CarModeMonitor(access)

        monitor.start()
        assertTrue(monitor.state.value.uiModeCarActive)
        assertTrue(monitor.state.value.active)
        monitor.stop()
    }

    @Test
    fun identifiesAndroidAutoMediaBrowserPackages() {
        assertTrue(CarModeMonitor.isAndroidAutoBrowserPackage("com.google.android.projection.gearhead"))
        assertTrue(CarModeMonitor.isAndroidAutoBrowserPackage("com.google.android.gms.car"))
        assertTrue(CarModeMonitor.isAndroidAutoBrowserPackage("com.android.car.media"))
        assertFalse(CarModeMonitor.isAndroidAutoBrowserPackage("com.spotify.music"))
        assertFalse(CarModeMonitor.isAndroidAutoBrowserPackage(null))
        assertFalse(CarModeMonitor.isAndroidAutoBrowserPackage(""))
    }
}
