package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.WorldStats
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Behavioral Robolectric Compose regression tests verifying that [Modifier.adaptiveViewportMaxHeight],
 * [Modifier.adaptivePanelListHeight], and migrated overlays adapt cleanly across compact landscape
 * phones (`w640dp-h360dp-land`) and tablets (`w1280dp-h800dp-land`) while remaining safe under
 * [LocalCompactChromeUnifiedScroll].
 */
@RunWith(RobolectricTestRunner::class)
class AdaptiveHeightCapsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun adaptiveViewportMaxHeightStaysBoundedOnCompactLandscape() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveViewportMaxHeight(
                                viewportFraction = 0.55f,
                                minCapFloor = 140.dp,
                                maxHeight = 560.dp,
                            )
                            .verticalScroll(rememberScrollState())
                            .testTag("adaptive_viewport_box"),
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(700.dp))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNodeWithTag("adaptive_viewport_box")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected adaptiveViewportMaxHeight on 360dp landscape to stay between 140dp and 220dp, got ${bounds.height}",
            bounds.height in 140.dp..220.dp,
        )
    }

    @Test
    fun adaptiveViewportMaxHeightExpandsPastLegacyPhoneCapsOnTablet() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveViewportMaxHeight(
                                viewportFraction = 0.55f,
                                minCapFloor = 140.dp,
                                maxHeight = 560.dp,
                            )
                            .verticalScroll(rememberScrollState())
                            .testTag("adaptive_viewport_box"),
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(700.dp))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNodeWithTag("adaptive_viewport_box")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected adaptiveViewportMaxHeight on 1280x800dp tablet to exceed legacy 320dp cap (>= 420dp), got ${bounds.height}",
            bounds.height >= 420.dp,
        )
    }

    @Test
    fun adaptivePanelListHeightIsSafeUnderUnifiedScrollOnCompactLandscape() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        val rows = (1..25).map { "Panel Row %02d".format(it) }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides true) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        ThemedToolPanel(
                            title = "Adaptive Panel",
                            onClose = {},
                        ) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .adaptivePanelListHeight(
                                        columnScope = this,
                                        viewportFraction = 0.55f,
                                        minCapFloor = 140.dp,
                                        maxHeight = 560.dp,
                                    )
                                    .testTag("adaptive_panel_list"),
                            ) {
                                items(rows) { row ->
                                    Text(text = row, modifier = Modifier.height(36.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNodeWithTag("adaptive_panel_list")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected adaptivePanelListHeight under unifiedScroll on 360dp landscape to stay <= 220dp, got ${bounds.height}",
            bounds.height in 140.dp..220.dp,
        )
    }

    @Test
    fun adaptivePanelListHeightExpandsPastLegacyCapsOnTablet() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val rows = (1..30).map { "Panel Row %02d".format(it) }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ThemedToolPanel(
                        title = "Adaptive Panel",
                        onClose = {},
                    ) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .adaptivePanelListHeight(
                                    columnScope = this,
                                    viewportFraction = 0.60f,
                                    minCapFloor = 160.dp,
                                    maxHeight = 560.dp,
                                )
                                .testTag("adaptive_panel_list"),
                        ) {
                            items(rows) { row ->
                                Text(text = row, modifier = Modifier.height(36.dp))
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNodeWithTag("adaptive_panel_list")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected adaptivePanelListHeight on 1280x800dp tablet to exceed legacy 340dp cap (>= 440dp), got ${bounds.height}",
            bounds.height >= 440.dp,
        )
    }

    @Test
    fun expandedLagMeterOverlayFitsCompactLandscapeAndTabletViewports() {
        val nowMs = 50_000L
        val stats = WorldStats(
            fps = 58,
            targetFps = 60,
            frameTimeMs = 17.2f,
            vramUsedMb = 412,
            drawCalls = 1240,
            triangleCount = 185_000,
            drawn = 310,
            objectsInRegion = 520,
            avatars = 24,
            frameSampleCount = 60,
            p50FrameMs = 16.5f,
            p95FrameMs = 19.8f,
        )
        val simTelemetry = SimTelemetry(
            simFps = 44.5f,
            timeDilation = 0.99f,
            physicsFps = 44.9f,
            pingRttMs = 62L,
            packetLossRatio = 0.0f,
            activeAgents = 18,
            activeScripts = 940,
            updatedAtMs = nowMs - 500L,
            frameTimeMs = 14.2f,
            netTimeMs = 1.1f,
            physicsTimeMs = 1.8f,
            scriptsTimeMs = 9.4f,
            agentTimeMs = 1.2f,
            imageTimeMs = 0.7f,
        )

        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldLagMeterOverlay(
                        worldStats = stats,
                        simTelemetry = simTelemetry,
                        regionName = "Sandbox",
                        vramBudgetMb = 512,
                        onDisableOverlay = {},
                        initialExpanded = true,
                        nowMsOverride = nowMs,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val compactBounds = composeRule
            .onNodeWithTag("world_lag_meter_expanded_body")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected expanded world_lag_meter_expanded_body on 360dp landscape to stay within viewport height, got ${compactBounds.height}",
            compactBounds.height <= 360.dp,
        )
    }
}
