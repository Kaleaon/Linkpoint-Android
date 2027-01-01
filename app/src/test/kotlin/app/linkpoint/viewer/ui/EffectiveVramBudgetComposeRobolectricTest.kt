package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.LagCause
import app.linkpoint.core.diagnostics.LagMeterEvaluator
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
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
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class EffectiveVramBudgetComposeRobolectricTest {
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

    private fun configureDeviceRamMb(
        app: Application,
        totalRamMb: Long,
        isLowRamDevice: Boolean = false,
    ) {
        val am = app.getSystemService(ActivityManager::class.java)
        val shadowAm = Shadows.shadowOf(am)
        shadowAm.setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = totalRamMb * 1024L * 1024L
                availMem = (totalRamMb / 2L) * 1024L * 1024L
            },
        )
        shadowAm.setIsLowRamDevice(isLowRamDevice)
    }

    private fun createHostForDevice(
        prefsName: String,
        tier: DeviceTier,
        totalRamMb: Long,
        isLowRamDevice: Boolean = false,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        configureDeviceRamMb(app, totalRamMb = totalRamMb, isLowRamDevice = isLowRamDevice)
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier)))
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host
    }

    @Test
    fun viewerHostEmitsEffectiveVramBudgetOnSetAndDeviceTierChangeWhilePreservingRawPreference() {
        val host = createHostForDevice(
            prefsName = "effective_vram_host_reactivity",
            tier = DeviceTier.HIGH_END,
            totalRamMb = 8192L,
        )

        host.setVramBudgetMb(1024)
        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(1024, host.prefs.vramBudgetMb)
        assertEquals(1024, host.effectiveVramBudgetMb.value)
        assertEquals(1024, host.maxAllowedVramBudgetMb.value)

        host.applyRuntimeDeviceTierReclassification(
            DeviceTier.CONSTRAINED,
            DeviceHardwareProfile(gpuRenderer = "PowerVR Rogue GE8320"),
        )
        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(1024, host.prefs.vramBudgetMb)
        assertEquals(1024, host.currentGraphicsSnapshot().vramBudgetMb)
        assertEquals(256, host.effectiveVramBudgetMb.value)
        assertEquals(256, host.maxAllowedVramBudgetMb.value)

        host.setVramBudgetMb(192)
        assertEquals(192, host.vramBudgetMb.value)
        assertEquals(192, host.effectiveVramBudgetMb.value)
        assertEquals(256, host.maxAllowedVramBudgetMb.value)
    }

    @Test
    fun graphicsHardwareTabShowsConstrainedBadgeAndActiveReadoutWhenRawExceedsCap() {
        val host = createHostForDevice(
            prefsName = "effective_vram_ui_constrained",
            tier = DeviceTier.CONSTRAINED,
            totalRamMb = 8192L,
        )
        host.setVramBudgetMb(1024)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
        val _ = composeRule.onNodeWithTag("settings_graphics_tab_hardware").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_vram_budget_badge")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithText("1024 MB (active 256 MB)", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Capped at 256 MB on constrained devices", substring = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Raw saved preference remains 1024 MB.
        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(1024, host.prefs.vramBudgetMb)

        // Lowering below the effective cap hides the cap badge.
        composeRule.runOnUiThread {
            host.setVramBudgetMb(192)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_vram_budget_badge").assertDoesNotExist()
    }

    @Test
    fun graphicsHardwareTabShowsHardwareLimitOn4GbPhoneAndNoCapOnUnrestrictedHighEnd() {
        val fourGbHost = createHostForDevice(
            prefsName = "effective_vram_ui_4gb",
            tier = DeviceTier.STANDARD,
            totalRamMb = 4096L,
        )
        fourGbHost.setVramBudgetMb(1024)
        assertEquals(256, fourGbHost.effectiveVramBudgetMb.value)
        assertEquals(256, fourGbHost.maxAllowedVramBudgetMb.value)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = fourGbHost, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
        val _ = composeRule.onNodeWithTag("settings_graphics_tab_hardware").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_vram_budget_badge")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Hardware limit", substring = true)
        val _ = composeRule.onNodeWithText("1024 MB (active 256 MB)", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Capped at 256 MB by device memory limits", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun graphicsHardwareTabOmitsVramCapBadgeOnUnrestrictedHighEndDevice() {
        val highEndHost = createHostForDevice(
            prefsName = "effective_vram_ui_highend",
            tier = DeviceTier.HIGH_END,
            totalRamMb = 8192L,
        )
        highEndHost.setVramBudgetMb(1024)
        assertEquals(1024, highEndHost.effectiveVramBudgetMb.value)
        assertEquals(1024, highEndHost.maxAllowedVramBudgetMb.value)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = highEndHost, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
        val _ = composeRule.onNodeWithTag("settings_graphics_tab_hardware").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_vram_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_vram_budget_badge").assertDoesNotExist()
    }

    @Test
    fun textureConsoleHostSheetReports100PercentCriticalUnder256MbEffectiveCap() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHostForDevice(
            prefsName = "effective_vram_texture_console",
            tier = DeviceTier.CONSTRAINED,
            totalRamMb = 8192L,
        )
        host.setVramBudgetMb(1024)
        host.latestWorldStats.value = WorldStats(
            fps = 30,
            trackedGpuMemoryMb = 256,
            vramUsedMb = 256,
        )

        val criticalLabel = app.getString(FeatureWorldToolsR.string.texture_console_vram_tier_critical)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                TextureConsoleHostSheet(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_console_vram_text")
            .assertIsDisplayed()
            .assertTextContains("256", substring = true)
            .assertTextContains("100%", substring = true)
        val _ = composeRule.onNodeWithTag("texture_console_vram_tier_badge")
            .assertIsDisplayed()
            .assertTextContains(criticalLabel, substring = true)
    }

    @Test
    fun performanceStatsAndLagMeterOverlaysUseEffectiveVramBudgetAndRaiseClientHighVram() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHostForDevice(
            prefsName = "effective_vram_overlays",
            tier = DeviceTier.CONSTRAINED,
            totalRamMb = 4096L,
        )
        host.setVramBudgetMb(1024)
        val effectiveBudget = host.effectiveVramBudgetMb.value
        assertEquals(256, effectiveBudget)

        val nowMs = 1_700_000_000_000L
        val statsFlow = MutableStateFlow(
            WorldStats(
                fps = 14,
                targetFps = 60,
                frameTimeMs = 71.4f,
                trackedGpuMemoryMb = 240,
                vramUsedMb = 240,
                textureMemoryMb = 210,
                geometryMemoryMb = 20,
                shadowBufferMemoryMb = 10,
            ),
        )
        val simTelemetryFlow = MutableStateFlow(
            SimTelemetry(
                simFps = 45f,
                timeDilation = 1.0f,
                physicsFps = 45f,
                pingRttMs = 40L,
                packetLossRatio = 0f,
                updatedAtMs = nowMs - 500L,
            ),
        )
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())

        val assessment = LagMeterEvaluator.evaluate(
            clientFps = 14,
            simTelemetry = simTelemetryFlow.value,
            nowMs = nowMs,
            vramUsedMb = 240,
            vramBudgetMb = effectiveBudget,
        )
        assertEquals(LagCause.CLIENT_HIGH_VRAM, assessment.client.cause)

        val highVramText = app.getString(FeatureWorldToolsR.string.world_lag_meter_cause_client_high_vram)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                WorldStatsAndPerformanceOverlay(
                    perfMonitorEnabled = true,
                    showRenderStats = false,
                    latestWorldStatsFlow = statsFlow,
                    preloadTelemetryFlow = preloadFlow,
                    vramBudgetMb = effectiveBudget,
                    developerMode = true,
                    onDisablePerfMonitor = {},
                    showLagMeter = true,
                    simTelemetryFlow = simTelemetryFlow,
                    regionName = "Sandcastle",
                    onDisableLagMeter = {},
                    telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_memory_row")
            .assertIsDisplayed()
            .assertTextContains("240/256MB", substring = true)

        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_cause_text")
            .assertIsDisplayed()
            .assertTextContains(highVramText, substring = true)
    }
}
