package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class WorldPerformanceOverlayAssetTelemetryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun formatDecodeAndHttpFetchSummariesIncludePercentilesAndGuardNonFiniteValues() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)

            assertEquals("—", formatDecodeSummary(null))
            assertEquals("—", formatHttpFetchSummary(null))
            assertEquals("—", formatDecodeSummary(AssetFetcherTelemetry(decodeCount = 0L, decodeAvgMs = 4.2f)))
            assertEquals("—", formatHttpFetchSummary(AssetFetcherTelemetry(httpFetchCount = 0L, httpFetchAvgMs = 15.0f)))

            val populated = AssetFetcherTelemetry(
                decodeCount = 12L,
                decodeAvgMs = 4.5f,
                decodeP50Ms = 3.8f,
                decodeP95Ms = 9.2f,
                httpFetchCount = 8L,
                httpFetchAvgMs = 38.4f,
                httpFetchP50Ms = 31.0f,
                httpFetchP95Ms = 74.6f,
            )
            assertEquals("4.5 ms (p50 3.8/p95 9.2)", formatDecodeSummary(populated))
            assertEquals("38.4 ms (p50 31.0/p95 74.6)", formatHttpFetchSummary(populated))

            val nonFiniteAvg = AssetFetcherTelemetry(
                decodeCount = 4L,
                decodeAvgMs = Float.NaN,
                decodeP50Ms = 2.0f,
                decodeP95Ms = 4.0f,
                httpFetchCount = 4L,
                httpFetchAvgMs = Float.POSITIVE_INFINITY,
                httpFetchP50Ms = 10.0f,
                httpFetchP95Ms = 20.0f,
            )
            assertEquals("—", formatDecodeSummary(nonFiniteAvg))
            assertEquals("—", formatHttpFetchSummary(nonFiniteAvg))

            val nonFinitePercentiles = AssetFetcherTelemetry(
                decodeCount = 4L,
                decodeAvgMs = 5.1f,
                decodeP50Ms = Float.NaN,
                decodeP95Ms = Float.POSITIVE_INFINITY,
                httpFetchCount = 4L,
                httpFetchAvgMs = 22.3f,
                httpFetchP50Ms = 19.5f,
                httpFetchP95Ms = Float.NaN,
            )
            val decodeSummary = formatDecodeSummary(nonFinitePercentiles)
            val httpSummary = formatHttpFetchSummary(nonFinitePercentiles)
            assertEquals("5.1 ms", decodeSummary)
            assertEquals("22.3 ms (p50 19.5)", httpSummary)
            assertFalse(decodeSummary.contains("NaN"))
            assertFalse(decodeSummary.contains("Infinity"))
            assertFalse(httpSummary.contains("NaN"))
            assertFalse(httpSummary.contains("Infinity"))
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun assetSectionRendersLatencyPercentilesAndCategorizedHttpErrors() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val assetTelemetry = AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(
                    ramHits = 40L,
                    misses = 10L,
                    httpErrors = 7L,
                    httpErrors429 = 2L,
                    httpErrors5xx = 3L,
                    httpErrors4xx = 2L,
                    httpTimeouts = 4L,
                    httpRetries = 9L,
                    windowHttpRequests = 50L,
                    windowHttpErrors = 5L,
                    decodeCount = 15L,
                    decodeAvgMs = 4.5f,
                    decodeP50Ms = 3.6f,
                    decodeP95Ms = 9.8f,
                    httpFetchCount = 10L,
                    httpFetchAvgMs = 42.1f,
                    httpFetchP50Ms = 36.2f,
                    httpFetchP95Ms = 88.4f,
                ),
                meshes = AssetFetcherTelemetry(
                    httpErrors = 1L,
                    httpErrors5xx = 1L,
                    httpTimeouts = 1L,
                    httpRetries = 3L,
                    decodeCount = 4L,
                    decodeAvgMs = 2.2f,
                    decodeP50Ms = 1.9f,
                    decodeP95Ms = 4.7f,
                    httpFetchCount = 3L,
                    httpFetchAvgMs = 19.5f,
                    httpFetchP50Ms = 16.0f,
                    httpFetchP95Ms = 31.2f,
                ),
            )
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldPerformanceMonitorOverlay(
                        stats = WorldStats(),
                        vramBudgetMb = 256,
                        preloadTelemetry = PredictivePreloadTelemetry(),
                        diagnosticHudEnabled = false,
                        onDisableOverlay = {},
                        assetTelemetry = assetTelemetry,
                        maxWidth = 320.dp,
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_decode_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("4.5 ms (p50 3.6/p95 9.8)", substring = true)
                .assertTextContains("2.2 ms (p50 1.9/p95 4.7)", substring = true)

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_http_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("42.1 ms (p50 36.2/p95 88.4)", substring = true)
                .assertTextContains("19.5 ms (p50 16.0/p95 31.2)", substring = true)

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_http_errors_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("429 2", substring = true)
                .assertTextContains("5xx 4", substring = true)
                .assertTextContains("4xx 2", substring = true)
                .assertTextContains("timeout 5", substring = true)
                .assertTextContains("retry 12", substring = true)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun assetSectionRendersPlaceholdersWhenInactiveAndHandlesNonFiniteWindowRate() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldPerformanceMonitorOverlay(
                        stats = WorldStats(),
                        vramBudgetMb = 256,
                        preloadTelemetry = PredictivePreloadTelemetry(),
                        diagnosticHudEnabled = false,
                        onDisableOverlay = {},
                        assetTelemetry = AssetPipelineTelemetry(),
                        maxWidth = 320.dp,
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_http_errors_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("429 —", substring = true)
                .assertTextContains("5xx —", substring = true)
                .assertTextContains("4xx —", substring = true)
                .assertTextContains("timeout —", substring = true)
                .assertTextContains("retry —", substring = true)
            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_rates_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("HTTP err: —", substring = true)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun assetSectionFormatsLongCountersAboveIntMaxWithoutTruncation() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val overIntMax = Int.MAX_VALUE.toLong() + 1_000_000L // 2,148,483,647
            val assetTelemetry = AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(
                    misses = overIntMax,
                    coalescedJoins = overIntMax + 1L,
                    httpErrors = overIntMax + 2L,
                    httpErrors429 = overIntMax + 3L,
                    httpErrors5xx = overIntMax + 4L,
                    httpErrors4xx = overIntMax + 5L,
                    httpTimeouts = overIntMax + 6L,
                    httpRetries = overIntMax + 7L,
                    windowHttpErrorRate = Float.NaN,
                ),
            )
            val streamerStats = TextureStreamerTelemetry(
                failedStreams = overIntMax + 8L,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldPerformanceMonitorOverlay(
                        stats = WorldStats(
                            gpuTextureEvictions = overIntMax + 9L,
                            gpuTextureEvictedBytes = 10L * 1024L * 1024L,
                        ),
                        vramBudgetMb = 256,
                        preloadTelemetry = PredictivePreloadTelemetry(),
                        diagnosticHudEnabled = false,
                        onDisableOverlay = {},
                        assetTelemetry = assetTelemetry,
                        streamerStats = streamerStats,
                        maxWidth = 360.dp,
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_evictions_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("2,148,483,656", substring = true)

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_cache_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("2,148,483,647", substring = true)
                .assertTextContains("2,148,483,648", substring = true)
                .assertTextContains("2,148,483,649", substring = true)

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_streamer_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("2,148,483,655", substring = true)

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_rates_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("HTTP err: —", substring = true)

            val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_http_errors_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("2,148,483,650", substring = true)
                .assertTextContains("2,148,483,651", substring = true)
                .assertTextContains("2,148,483,652", substring = true)
                .assertTextContains("2,148,483,653", substring = true)
                .assertTextContains("2,148,483,654", substring = true)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
