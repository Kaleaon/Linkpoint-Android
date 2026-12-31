package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.MeteredTrafficSubsystem
import app.linkpoint.viewer.net.ThermalHealthLevel
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class WorldPerformanceMobileHealthComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_perf_overlay_mobile_health_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun performanceOverlayRendersMobileHealthSummaryCardAndPreservesAdvancedRows() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            var selectedPreset: CellularDataSaverPreset? = null
            var toggledThermalAuto: Boolean? = null

            val mobileHealth = MobileHealthOverlayState(
                thermalHealthLevel = ThermalHealthLevel.HOT,
                thermalStepDownActive = true,
                effectivePreset = CellularDataSaverPreset.STRICT,
                savedPreset = CellularDataSaverPreset.BALANCED,
                thermalCoordinationEnabled = false,
                topSubsystem = MeteredTrafficSubsystem.TEXTURES,
                topSubsystemBytes = 12L * 1024L * 1024L,
                hourlyForecastMbPerHour = 142.5,
                meteredSessionBytes = 20L * 1024L * 1024L,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldPerformanceMonitorOverlay(
                        stats = WorldStats(),
                        vramBudgetMb = 256,
                        preloadTelemetry = PredictivePreloadTelemetry(),
                        diagnosticHudEnabled = false,
                        onDisableOverlay = {},
                        maxWidth = 340.dp,
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                        mobileHealthState = mobileHealth,
                        onSelectDataSaverPreset = { selectedPreset = it },
                        onToggleThermalCoordination = { toggledThermalAuto = it },
                    )
                }
            }
            composeRule.waitForIdle()

            // Mobile Health summary card displays plain-language thermal state, step-down, and top data consumer.
            val _ = composeRule.onNodeWithTag("world_perf_overlay_mobile_health_card")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_perf_overlay_mobile_health_thermal")
                .performScrollTo()
                .assertTextContains("Hot", substring = true)
            val _ = composeRule.onNodeWithTag("world_perf_overlay_mobile_health_stepdown")
                .performScrollTo()
                .assertTextContains("Strict", substring = true)
            val _ = composeRule.onNodeWithTag("world_perf_overlay_mobile_health_data")
                .performScrollTo()
                .assertTextContains("Textures", substring = true)
                .assertTextContains("142.5 MB/hr", substring = true)

            // One-tap preset and thermal-auto controls invoke callbacks.
            val _ = composeRule.onNodeWithTag("world_perf_overlay_preset_ultra")
                .performScrollTo()
                .performClick()
            assertEquals(CellularDataSaverPreset.ULTRA, selectedPreset)

            val _ = composeRule.onNodeWithTag("world_perf_overlay_thermal_toggle")
                .performScrollTo()
                .performClick()
            assertEquals(true, toggledThermalAuto)

            // Existing developer rows remain accessible in Advanced mode.
            val _ = composeRule.onNodeWithTag("world_perf_overlay_pacing_row")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_perf_overlay_thermal_row")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle")
                .performScrollTo()
                .assertIsDisplayed()
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun performanceOverlayOmitsMobileHealthCardWhenStateIsNull() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 340.dp,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_perf_overlay_mobile_health_card").assertDoesNotExist()
    }
}
