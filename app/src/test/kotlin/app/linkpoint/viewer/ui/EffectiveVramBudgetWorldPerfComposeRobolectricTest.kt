package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EffectiveVramBudgetWorldPerfComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun configureDeviceMemory(
        app: Application,
        totalRamGb: Long,
        isLowRam: Boolean = false,
    ) {
        val am = app.getSystemService(ActivityManager::class.java)
        val shadowAm = Shadows.shadowOf(am)
        shadowAm.setIsLowRamDevice(isLowRam)
        shadowAm.setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = totalRamGb * 1024L * 1024L * 1024L
            },
        )
    }

    private fun createHost(
        tier: DeviceTier,
        totalRamGb: Long,
        isLowRam: Boolean = false,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        configureDeviceMemory(app = app, totalRamGb = totalRamGb, isLowRam = isLowRam)
        val sp = app.getSharedPreferences("effective_vram_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier)))
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host
    }

    @Test
    fun statsPerformanceAndLagMeterOverlaysUseEffectiveVramBudgetAndRaiseClientHighVram() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(app.getString(R.string.world_world_performance_memory_gpu_pss, 256, 256, 220, 28, 8, "0", "0", "0").contains("256/256MB"))
        val host = createHost(tier = DeviceTier.STANDARD, totalRamGb = 4L)
        host.setVramBudgetMb(1024)
        assertEquals(256, host.effectiveVramBudgetMb.value)

        val statsFlow = MutableStateFlow(
            WorldStats(
                fps = 12,
                targetFps = 60,
                frameTimeMs = 83.3f,
                trackedGpuMemoryMb = 256,
                vramUsedMb = 256,
                textureMemoryMb = 220,
                geometryMemoryMb = 28,
                shadowBufferMemoryMb = 8,
            ),
        )
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simFlow = MutableStateFlow(
            SimTelemetry(
                simFps = 45.0f,
                timeDilation = 1.0f,
                physicsFps = 45.0f,
                pingRttMs = 45L,
                packetLossRatio = 0f,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                val effectiveVramMb by host.effectiveVramBudgetMb.collectAsStateWithLifecycle()
                WorldStatsAndPerformanceOverlay(
                    perfMonitorEnabled = true,
                    showRenderStats = false,
                    latestWorldStatsFlow = statsFlow,
                    preloadTelemetryFlow = preloadFlow,
                    vramBudgetMb = effectiveVramMb,
                    developerMode = true,
                    onDisablePerfMonitor = {},
                    showLagMeter = true,
                    simTelemetryFlow = simFlow,
                    regionName = "Sandbox",
                    onDisableLagMeter = {},
                    telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_memory_row")
            .assertTextContains("256/256MB", substring = true)
        val _ = composeRule.onNodeWithText("VRAM: 256/256MB", substring = true)
            .assertExists()

        // Expand Lag Meter to verify CLIENT_HIGH_VRAM cause is raised against the 256 MB cap.
        val lagPill = composeRule.onNodeWithTag("world_lag_meter_pill")
        val _ = lagPill.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("high graphics memory usage", substring = true, ignoreCase = true)
            .assertExists()
    }
}
