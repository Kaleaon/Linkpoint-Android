package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class WorldDrawTelemetryOverlayComposeRobolectricTest {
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
    fun drawTelemetryFormatHelpersHandleLegacyGlesAndFilamentScopes() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertNull(formatDrawTelemetryScopeLabel(null))
            assertNull(formatDrawTelemetryScopeLabel(""))
            assertEquals("exact", formatDrawTelemetryScopeLabel(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT))
            assertEquals("cpu est", formatDrawTelemetryScopeLabel(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE))

            // Legacy stats without offscreen load or scope produce an empty suffix.
            assertEquals(
                "",
                formatDrawLoadBreakdownSuffix(
                    mainPassDrawCalls = 980,
                    mainPassTriangleCount = 120_000,
                    offscreenDrawCalls = 0,
                    offscreenTriangleCount = 0,
                    drawTelemetryScope = null,
                ),
            )

            // GLES stats with split main + offscreen load include both passes and [exact].
            val glesSuffix = formatDrawLoadBreakdownSuffix(
                mainPassDrawCalls = 300,
                mainPassTriangleCount = 110_000,
                offscreenDrawCalls = 120,
                offscreenTriangleCount = 40_000,
                drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT,
            )
            assertEquals(" (M:300/110.0K · O:120/40.0K) [exact]", glesSuffix)

            // Filament stats with zero offscreen passes still surface pass split and [cpu est].
            val filamentSuffix = formatDrawLoadBreakdownSuffix(
                mainPassDrawCalls = 180,
                mainPassTriangleCount = 65_000,
                offscreenDrawCalls = 0,
                offscreenTriangleCount = 0,
                drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE,
            )
            assertEquals(" (M:180/65.0K · O:0/0.0K) [cpu est]", filamentSuffix)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun performanceMonitorOverlayRendersSplitDrawLoadForGlesAndFilament() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val glesStats = WorldStats(
                fps = 58,
                frameTimeMs = 17.2f,
                drawCalls = 420,
                triangleCount = 150_000,
                mainPassDrawCalls = 300,
                mainPassTriangleCount = 110_000,
                offscreenDrawCalls = 120,
                offscreenTriangleCount = 40_000,
                drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldPerformanceMonitorOverlay(
                        stats = glesStats,
                        vramBudgetMb = 256,
                        preloadTelemetry = PredictivePreloadTelemetry(),
                        diagnosticHudEnabled = false,
                        onDisableOverlay = {},
                        maxWidth = 340.dp,
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_perf_overlay_draw_load_row")
                .performScrollTo()
                .assertTextContains("420", substring = true)
                .assertTextContains("150.0", substring = true)
                .assertTextContains("M:300/110.0K", substring = true)
                .assertTextContains("O:120/40.0K", substring = true)
                .assertTextContains("[exact]", substring = true)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun lagMeterOverlayRendersSplitDrawLoadAndFilamentScopeInClientDetails() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val filamentStats = WorldStats(
                fps = 45,
                frameTimeMs = 22.2f,
                drawCalls = 510,
                triangleCount = 180_000,
                mainPassDrawCalls = 310,
                mainPassTriangleCount = 100_000,
                offscreenDrawCalls = 200,
                offscreenTriangleCount = 80_000,
                drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldLagMeterOverlay(
                        worldStats = filamentStats,
                        simTelemetry = SimTelemetry(),
                        regionName = "Sandbox",
                        vramBudgetMb = 256,
                        onDisableOverlay = {},
                        maxWidth = 340.dp,
                        initialExpanded = true,
                        nowMsOverride = 10_000L,
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
            composeRule.waitForIdle()

            // Expand the Client section so the details row is composed.
            val _ = composeRule.onNodeWithTag("world_lag_meter_client_section")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_lag_meter_client_details_row")
                .performScrollTo()
                .assertTextContains("510", substring = true)
                .assertTextContains("M:310/100.0K", substring = true)
                .assertTextContains("O:200/80.0K", substring = true)
                .assertTextContains("[cpu est]", substring = true)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
