package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral unit and Robolectric Compose UI tests verifying unified Pip-Boy tactical chrome
 * ([NavChrome.PIP_BOY]) across [NonWorldSplitHost] (collapsed toggle rail, tabletop toggle bar,
 * foldable hinge telemetry rule) and [PersistentRadarMapPane] (phosphor header framing, 3-segment
 * telemetry rule, bracketed monospace title, mode chips, and collapse control) across dark
 * phosphor and daylight (`pipboy_manual`) palettes, standard and High Contrast modes, and
 * non-Pip-Boy pack isolation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoyNonWorldSplitFramingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val pipBoyPalettes by lazy {
        listOf("pipboy_green", "pipboy_amber", "pipboy_blue", "pipboy_white", "pipboy_manual")
            .map { Palettes.byKey(it) }
    }

    @Test
    fun resolveNonWorldSplitPipBoyColorsMeetsContrastFloorsAndGatesOnNavChrome() {
        for (palette in pipBoyPalettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val panelSurface = cs.surfaceContainerLow
                val resolved = resolveNonWorldSplitPipBoyColors(
                    navChrome = NavChrome.PIP_BOY,
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = panelSurface,
                    highContrast = highContrast,
                )
                assertNotNull("Expected Pip-Boy split colors for ${palette.key} (hc=$highContrast)", resolved)
                val colors = resolved!!
                val floor = ColorContrast.chromeFloor(highContrast)
                val borderRatio = ColorContrast.contrastRatio(colors.border, panelSurface.copy(alpha = 1f))
                val filledRatio = ColorContrast.contrastRatio(colors.segmentFilled, panelSurface.copy(alpha = 1f))
                val emptyRatio = ColorContrast.contrastRatio(colors.segmentEmpty, panelSurface.copy(alpha = 1f))
                assertTrue(
                    "Expected border contrast >= $floor for ${palette.key} (hc=$highContrast), got $borderRatio",
                    borderRatio >= floor - 0.05,
                )
                assertTrue(
                    "Expected segmentFilled contrast >= $floor for ${palette.key} (hc=$highContrast), got $filledRatio",
                    filledRatio >= floor - 0.05,
                )
                assertTrue(
                    "Expected segmentEmpty contrast >= $floor for ${palette.key} (hc=$highContrast), got $emptyRatio",
                    emptyRatio >= floor - 0.05,
                )
            }
        }

        val defaultCs = buildLinkpointColorScheme(Palettes.byKey("pipboy_green"), LayoutPacks.PIP_BOY)
        for (chrome in NavChrome.entries) {
            val resolved = resolveNonWorldSplitPipBoyColors(
                navChrome = chrome,
                colorScheme = defaultCs,
            )
            if (chrome == NavChrome.PIP_BOY) {
                assertNotNull(resolved)
            } else {
                assertNull("Expected null Pip-Boy split colors for non-Pip-Boy chrome $chrome", resolved)
            }
        }
    }

    @Test
    fun resolveNonWorldSplitPipBoyHingeTelemetryIndexWrapsDeterministically() {
        for (destination in NavDestination.entries) {
            val index = resolveNonWorldSplitPipBoyHingeTelemetryIndex(destination)
            assertTrue("Expected index in 0..7 for $destination, got $index", index in 0 until 8)
            assertEquals(destination.ordinal % 8, index)
        }
    }

    @Test
    fun nonWorldSplitHostRendersPipBoyChromeOnCollapsedRailTabletopBarAndHingeAcrossPalettes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(Palettes.byKey("pipboy_green"))
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        var highContrast by mutableStateOf(false)
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var sidePaneVisible by mutableStateOf(true)
        var toggleClicks = 0

        fun pumpFrames() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = layout,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.FRIENDS,
                        splitMode = splitMode,
                        posture = WindowPostureState(),
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 960f,
                        containerHeightPx = 720f,
                        paneMode = PersistentSidePaneMode.MAP,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { toggleClicks++ },
                    ) {
                        Text("Primary Pane")
                    }
                }
            }
        }

        var expectedClicks = 0
        val testCases = listOf(
            Palettes.byKey("pipboy_green") to false,
            Palettes.byKey("pipboy_green") to true,
            Palettes.byKey("pipboy_manual") to false,
            Palettes.byKey("pipboy_manual") to true,
        )
        for ((targetPalette, targetHc) in testCases) {
            composeRule.runOnUiThread {
                palette = targetPalette
                layout = LayoutPacks.PIP_BOY
                highContrast = targetHc
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL
                sidePaneVisible = true
            }
            pumpFrames()

            val _ = composeRule.onNodeWithTag("non_world_split_host").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_primary_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
            // Expanded WIDE_HORIZONTAL folds collapse into the radar header and omits the 48dp side rail
            composeRule.onNodeWithTag("non_world_split_pipboy_telemetry_rule", useUnmergedTree = true)
                .assertDoesNotExist()
            val headerToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = headerToggle.performClick()
            pumpFrames()
            expectedClicks++
            assertEquals("Header collapse click failed for ${targetPalette.key}/hc=$targetHc", expectedClicks, toggleClicks)

            // Collapsed WIDE_HORIZONTAL mounts the 48dp restore rail with Pip-Boy telemetry rule
            composeRule.runOnUiThread { sidePaneVisible = false }
            pumpFrames()
            val railRule = composeRule.onNodeWithTag("non_world_split_pipboy_telemetry_rule", useUnmergedTree = true)
            val _ = railRule.assertIsDisplayed()
            assertDecorativeClearedSemantics(railRule.fetchSemanticsNode().config)
            val railRuleBounds = railRule.fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected non_world_split_pipboy_telemetry_rule visible bounds for ${targetPalette.key}, got $railRuleBounds",
                railRuleBounds.width > 0f && railRuleBounds.height > 0f,
            )
            val restoreRail = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = restoreRail.performClick()
            pumpFrames()
            expectedClicks++
            assertEquals("Restore rail click failed for ${targetPalette.key}/hc=$targetHc", expectedClicks, toggleClicks)

            // Tabletop expanded renders hinge spacer with centered Pip-Boy telemetry rule
            composeRule.runOnUiThread {
                splitMode = SplitCockpitMode.TABLETOP
                sidePaneVisible = true
            }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
            val hingeRule = composeRule.onNodeWithTag("non_world_split_hinge_pipboy_telemetry_rule", useUnmergedTree = true)
            val _ = hingeRule.assertIsDisplayed()
            assertDecorativeClearedSemantics(hingeRule.fetchSemanticsNode().config)
            val hingeBounds = hingeRule.fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected non_world_split_hinge_pipboy_telemetry_rule visible bounds for ${targetPalette.key}, got $hingeBounds",
                hingeBounds.width > 0f && hingeBounds.height > 0f,
            )

            // Collapsed tabletop bar renders Pip-Boy telemetry rule and preserves 48dp min height
            composeRule.runOnUiThread { sidePaneVisible = false }
            pumpFrames()
            val barRule = composeRule.onNodeWithTag("non_world_split_pipboy_telemetry_rule", useUnmergedTree = true)
            val _ = barRule.assertIsDisplayed()
            assertDecorativeClearedSemantics(barRule.fetchSemanticsNode().config)
            val barBounds = barRule.fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected tabletop toggle bar telemetry rule bounds for ${targetPalette.key}, got $barBounds",
                barBounds.width > 0f && barBounds.height > 0f,
            )
            val tabletopToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = tabletopToggle.performClick()
            pumpFrames()
            expectedClicks++
            assertEquals("Tabletop bar click failed for ${targetPalette.key}/hc=$targetHc", expectedClicks, toggleClicks)
        }

        // Non-Pip-Boy pack omits Pip-Boy telemetry rules while preserving toggle rail and bar
        composeRule.runOnUiThread {
            layout = LayoutPacks.DEFAULT
            highContrast = false
            splitMode = SplitCockpitMode.TABLETOP
            sidePaneVisible = true
        }
        pumpFrames()
        composeRule.onNodeWithTag("non_world_split_hinge_pipboy_telemetry_rule", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.runOnUiThread { sidePaneVisible = false }
        pumpFrames()
        composeRule.onNodeWithTag("non_world_split_pipboy_telemetry_rule", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun persistentRadarMapPaneRendersPipBoyHeaderAndBracketedLabelAcrossWideNarrowAndHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(Palettes.byKey("pipboy_green"))
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        var highContrast by mutableStateOf(false)
        var paneWidth by mutableStateOf(680.dp)
        var paneMode by mutableStateOf(PersistentSidePaneMode.MAP)
        var collapseClicks = 0

        fun pumpFrames() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = layout,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.size(width = paneWidth, height = 560.dp)) {
                    PersistentRadarMapPane(
                        host = app.host,
                        paneMode = paneMode,
                        onCyclePaneMode = {},
                        onSelectPaneMode = { paneMode = it },
                        onCollapseSidePane = { collapseClicks++ },
                    )
                }
            }
        }
        pumpFrames()

        // Wide Pip-Boy header renders telemetry rule, bracketed label with clean TalkBack semantics, mode chips, and collapse button
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_header").assertIsDisplayed()

        val titleNode = composeRule.onNodeWithTag("persistent_pane_header_title", useUnmergedTree = true)
        val _ = titleNode.assertIsDisplayed()
        val titleSemantics = titleNode.fetchSemanticsNode().config[SemanticsProperties.Text]
            .joinToString("") { it.text }
        assertFalse(
            "Bracket glyphs must not leak into TalkBack semantics for PipBoyBracketedLabel, got '$titleSemantics'",
            titleSemantics.contains('[') || titleSemantics.contains(']'),
        )

        val ruleNode = composeRule.onNodeWithTag("persistent_radar_map_pipboy_telemetry_rule", useUnmergedTree = true)
        val _ = ruleNode.assertIsDisplayed()
        assertDecorativeClearedSemantics(ruleNode.fetchSemanticsNode().config)
        val ruleBounds = ruleNode.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected persistent_radar_map_pipboy_telemetry_rule visible bounds, got $ruleBounds",
            ruleBounds.width > 0f && ruleBounds.height > 0f,
        )

        // Switching modes via chips keeps Pip-Boy header chrome and telemetry rule active
        val _ = composeRule.onNodeWithTag("persistent_pane_mode_radar").assertIsDisplayed().performClick()
        pumpFrames()
        assertEquals(PersistentSidePaneMode.RADAR, paneMode)
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pipboy_telemetry_rule", useUnmergedTree = true)
            .assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("persistent_pane_mode_chip").assertIsDisplayed().performClick()
        pumpFrames()
        assertEquals(PersistentSidePaneMode.BOTH, paneMode)
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pipboy_telemetry_rule", useUnmergedTree = true)
            .assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("persistent_pane_mode_map").assertIsDisplayed().performClick()
        pumpFrames()
        assertEquals(PersistentSidePaneMode.MAP, paneMode)

        // Collapse button remains >= 48dp and functional
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        pumpFrames()
        assertEquals(1, collapseClicks)

        // Narrow header + High Contrast + daylight pipboy_manual preserves Pip-Boy header chrome
        composeRule.runOnUiThread {
            paneWidth = 380.dp
            palette = Palettes.byKey("pipboy_manual")
            highContrast = true
        }
        pumpFrames()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_header_title", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pipboy_telemetry_rule", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_mode_radar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_mode_map").assertIsDisplayed()

        // Default layout pack omits Pip-Boy telemetry rule
        composeRule.runOnUiThread {
            layout = LayoutPacks.DEFAULT
            highContrast = false
        }
        pumpFrames()
        composeRule.onNodeWithTag("persistent_radar_map_pipboy_telemetry_rule", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("persistent_pane_header_title").assertIsDisplayed()
    }

    private fun assertDecorativeClearedSemantics(config: SemanticsConfiguration) {
        assertFalse(
            "Decorative Pip-Boy telemetry rule should not expose Text semantics",
            SemanticsProperties.Text in config,
        )
        assertFalse(
            "Decorative Pip-Boy telemetry rule should not expose ContentDescription semantics",
            SemanticsProperties.ContentDescription in config,
        )
    }
}
