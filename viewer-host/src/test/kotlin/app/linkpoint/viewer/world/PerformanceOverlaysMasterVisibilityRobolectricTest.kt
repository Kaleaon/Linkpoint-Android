package app.linkpoint.viewer.world

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PerformanceOverlaysMasterVisibilityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(prefsName: String, clearFirst: Boolean): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        if (clearFirst) {
            val _ = sp.edit().clear().commit()
        }
        val dispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val host = ViewerHost(
            app = app,
            prefs = Prefs(sp),
            scopeDispatcher = dispatcher,
            persistenceIoDispatcher = dispatcher,
        )
        createdHosts += host
        return host
    }

    @Test
    fun togglingPerformanceOverlaysOffAndOnPreservesSubOverlaySelectionAcrossColdRestart() {
        val prefsName = "perf_overlays_master_${UUID.randomUUID()}"
        val firstHost = createHost(prefsName, clearFirst = true)

        firstHost.setPerformanceMonitorEnabled(true)
        firstHost.setShowLagMeter(true)
        assertFalse(firstHost.showRenderStats.value)
        assertTrue(firstHost.hudClusterVisibility.value.showPerformanceOverlays)

        // Toggle cluster off: hides PERF_LAG without erasing Performance Monitor or Lag Meter prefs.
        firstHost.setPerformanceOverlaysVisible(false)
        assertFalse(firstHost.prefs.hudShowPerformanceOverlays)
        assertFalse(firstHost.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        assertFalse(firstHost.hudClusterVisibility.value.showPerformanceOverlays)
        assertTrue(firstHost.performanceMonitorEnabled.value)
        assertTrue(firstHost.showLagMeter.value)
        assertFalse(firstHost.showRenderStats.value)

        // Cold restart: recreated host loads hidden master flag and preserved sub-overlay preferences.
        val restartedHost = createHost(prefsName, clearFirst = false)
        assertFalse(restartedHost.prefs.hudShowPerformanceOverlays)
        assertFalse(restartedHost.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        assertFalse(restartedHost.hudClusterVisibility.value.showPerformanceOverlays)
        assertTrue(restartedHost.performanceMonitorEnabled.value)
        assertTrue(restartedHost.showLagMeter.value)
        assertFalse(restartedHost.showRenderStats.value)

        // Toggle cluster back on: restores prior selection without forcing showRenderStats = true.
        restartedHost.setPerformanceOverlaysVisible(true)
        assertTrue(restartedHost.prefs.hudShowPerformanceOverlays)
        assertTrue(restartedHost.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        assertTrue(restartedHost.hudClusterVisibility.value.showPerformanceOverlays)
        assertTrue(restartedHost.performanceMonitorEnabled.value)
        assertTrue(restartedHost.showLagMeter.value)
        assertFalse(restartedHost.showRenderStats.value)
    }

    @Test
    fun enablingPerformanceOverlaysWithNoSubOverlaySelectedFallsBackToRenderStats() {
        val prefsName = "perf_overlays_fallback_${UUID.randomUUID()}"
        val host = createHost(prefsName, clearFirst = true)

        assertFalse(host.performanceMonitorEnabled.value)
        assertFalse(host.showRenderStats.value)
        assertFalse(host.showLagMeter.value)
        assertFalse(host.hudClusterVisibility.value.showPerformanceOverlays)

        host.setPerformanceOverlaysVisible(true)
        assertTrue(host.prefs.hudShowPerformanceOverlays)
        assertTrue(host.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        assertTrue(host.showRenderStats.value)
        assertFalse(host.performanceMonitorEnabled.value)
        assertFalse(host.showLagMeter.value)
        assertTrue(host.hudClusterVisibility.value.showPerformanceOverlays)
    }

    @Test
    fun enablingAnySubOverlayWhileMasterIsHiddenReEnablesMasterFlagAndDisablingLastKeepsMasterDefault() {
        val prefsName = "perf_overlays_sub_reenable_${UUID.randomUUID()}"
        val host = createHost(prefsName, clearFirst = true)

        // 1. Re-enabling Performance Monitor while master is false restores master visibility.
        host.setPerformanceOverlaysVisible(false)
        assertFalse(host.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        host.setPerformanceMonitorEnabled(true)
        assertTrue(host.prefs.hudShowPerformanceOverlays)
        assertTrue(host.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        assertTrue(host.hudClusterVisibility.value.showPerformanceOverlays)

        // 2. Re-enabling Lag Meter while master is false restores master visibility.
        host.setPerformanceOverlaysVisible(false)
        assertFalse(host.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        host.setShowLagMeter(true)
        assertTrue(host.prefs.hudShowPerformanceOverlays)
        assertTrue(host.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        assertTrue(host.hudClusterVisibility.value.showPerformanceOverlays)

        // 3. Re-enabling Render Stats while master is false restores master visibility.
        host.setPerformanceOverlaysVisible(false)
        assertFalse(host.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        host.setShowRenderStats(true)
        assertTrue(host.prefs.hudShowPerformanceOverlays)
        assertTrue(host.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        assertTrue(host.hudClusterVisibility.value.showPerformanceOverlays)

        // 4. Turning off the last active sub-overlay hides showPerformanceOverlays without clearing the master flag.
        host.setPerformanceMonitorEnabled(false)
        host.setShowLagMeter(false)
        host.setShowRenderStats(false)
        assertTrue(host.prefs.hudShowPerformanceOverlays)
        assertTrue(host.hudClusterVisibility.value.performanceOverlaysMasterVisible)
        assertFalse(host.hudClusterVisibility.value.showPerformanceOverlays)
    }
}
