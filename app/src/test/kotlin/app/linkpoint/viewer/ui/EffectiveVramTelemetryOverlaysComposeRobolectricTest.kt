package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.LagCause
import app.linkpoint.core.diagnostics.LagMeterEvaluator
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class EffectiveVramTelemetryOverlaysComposeRobolectricTest {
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

    private fun configureDeviceRamGb(app: Application, ramGb: Long) {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val shadowAm = Shadows.shadowOf(am)
        val info = ActivityManager.MemoryInfo().apply {
            totalMem = ramGb * 1024L * 1024L * 1024L
            availMem = totalMem / 2L
        }
        shadowAm.setMemoryInfo(info)
        shadowAm.setIsLowRamDevice(false)
    }

    @Test
    fun textureConsoleHostSheetUsesEffectiveVramBudgetAndReportsCriticalAtFullCap() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val app = ApplicationProvider.getApplicationContext<Application>()
            configureDeviceRamGb(app, ramGb = 4L)
            val sp = app.getSharedPreferences("texture_console_vram_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
            val _ = sp.edit().clear().commit()
            val prefs = Prefs(sp, DeviceTierDefaults.forTier(DeviceTier.STANDARD))
            prefs.vramBudgetMb = 1024
            val host = ViewerHost(app, prefs)
            val _ = createdHosts.add(host)
            runBlocking<Unit> {
                host.renderBackendProbeJob?.join()
            }

            assertEquals(1024, host.vramBudgetMb.value)
            assertEquals(256, host.effectiveVramBudgetMb.value)

            host.latestWorldStats.value = WorldStats(
                fps = 45,
                trackedGpuMemoryMb = 256,
                vramUsedMb = 256,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    TextureConsoleHostSheet(
                        host = host,
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // With 256 MiB used under a 256 MiB effective cap (despite raw 1024 MB slider),
            // Texture Console must report 100% CRITICAL instead of 25% NORMAL.
            val _ = composeRule.onNodeWithTag("texture_console_vram_text")
                .assertTextContains("256", substring = true)
                .assertTextContains("100%", substring = true)
            val _ = composeRule.onNodeWithTag("texture_console_vram_tier_badge")
                .assertTextContains("Critical", substring = true, ignoreCase = true)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun performanceAndLagMeterOverlaysEvaluateAgainstEffectiveVramBudget() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val stats = WorldStats(
                fps = 14,
                frameTimeMs = 71.4f,
                trackedGpuMemoryMb = 256,
                vramUsedMb = 256,
                textureMemoryMb = 220,
                geometryMemoryMb = 30,
                shadowBufferMemoryMb = 6,
            )
            val statsFlow = MutableStateFlow(stats)
            val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
            val simFlow = MutableStateFlow(SimTelemetry())

            // Verify LagMeterEvaluator directly raises CLIENT_HIGH_VRAM under 256 MiB effective budget
            // (and would misclassify as generic CLIENT_LOW_FPS if raw 1024 MiB were passed).
            val cappedAssessment = LagMeterEvaluator.evaluate(
                clientFps = stats.fps,
                simTelemetry = simFlow.value,
                nowMs = 1_000L,
                vramUsedMb = stats.trackedGpuMemoryMb,
                vramBudgetMb = 256,
            )
            assertEquals(
                "Expected CLIENT_HIGH_VRAM when 256 MiB is used under 256 MiB effective cap",
                LagCause.CLIENT_HIGH_VRAM,
                cappedAssessment.client.cause,
            )
            val uncappedAssessment = LagMeterEvaluator.evaluate(
                clientFps = stats.fps,
                simTelemetry = simFlow.value,
                nowMs = 1_000L,
                vramUsedMb = stats.trackedGpuMemoryMb,
                vramBudgetMb = 1024,
            )
            assertEquals(LagCause.CLIENT_LOW_FPS, uncappedAssessment.client.cause)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = true,
                        showRenderStats = false,
                        latestWorldStatsFlow = statsFlow,
                        preloadTelemetryFlow = preloadFlow,
                        vramBudgetMb = 256,
                        developerMode = false,
                        onDisablePerfMonitor = {},
                        maxOverlayWidth = 340.dp,
                        showLagMeter = true,
                        simTelemetryFlow = simFlow,
                        regionName = "TestRegion",
                        onDisableLagMeter = {},
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
            composeRule.waitForIdle()

            val app = ApplicationProvider.getApplicationContext<Application>()
            val expectedMemoryRow = app.getString(
                R.string.world_world_performance_memory_gpu_pss,
                256,
                256,
                220,
                30,
                6,
                "—",
                "—",
                "—",
            )
            val _ = composeRule.onNodeWithTag("world_perf_overlay_memory_row")
                .performScrollTo()
                .assertTextContains(expectedMemoryRow, substring = true)
            val _ = composeRule.onNodeWithText("VRAM: 256/256MB", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
