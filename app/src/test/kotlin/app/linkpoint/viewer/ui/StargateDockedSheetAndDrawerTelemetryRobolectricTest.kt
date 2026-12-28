package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral unit and Robolectric Compose UI tests verifying:
 * 1. [resolveWorldDockedToolAccentColor] maps `PHOTOTOOLS` and `POSER` to `cs.secondary` and
 *    primary-accent docked drawers (plus camera controls) to `cs.primary`.
 * 2. [ThemedToolPanel] renders `StargateChevronTelemetryAccent` directly below the header in
 *    `NavChrome.STARGATE_COMMAND` mode when `stargateChevronIndex != null`, while preserving zero
 *    height/layout delta for non-Stargate packs or callers omitting `stargateChevronIndex`.
 * 3. All six docked world drawers (`PlacesDrawer`, `PhototoolsDrawer`, `QuickPrefsDrawer`,
 *    `PoserDrawer`, `WorldAoDrawer`, and `BuildStudioSheet`) render `StargateChevronTelemetryAccent`
 *    in Stargate Command mode and omit it in non-Stargate packs.
 */
@RunWith(RobolectricTestRunner::class)
class StargateDockedSheetAndDrawerTelemetryRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldDockedToolAccentColorUsesSecondaryForPhototoolsAndPoserAndPrimaryOtherwise() {
        for (paletteKey in listOf("stargate_atlantis", "nouveau", "solarpunk", "vaulttec", "emerald")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)

            assertEquals(
                "$paletteKey PHOTOTOOLS must use cs.secondary",
                cs.secondary,
                resolveWorldDockedToolAccentColor(
                    camControlsExpanded = false,
                    activeTool = ActiveWorldTool.PHOTOTOOLS,
                    colorScheme = cs,
                ),
            )
            assertEquals(
                "$paletteKey POSER must use cs.secondary",
                cs.secondary,
                resolveWorldDockedToolAccentColor(
                    camControlsExpanded = false,
                    activeTool = ActiveWorldTool.POSER,
                    colorScheme = cs,
                ),
            )
            assertEquals(
                "$paletteKey camControlsExpanded must override to cs.primary",
                cs.primary,
                resolveWorldDockedToolAccentColor(
                    camControlsExpanded = true,
                    activeTool = ActiveWorldTool.PHOTOTOOLS,
                    colorScheme = cs,
                ),
            )
            for (primaryTool in listOf(
                ActiveWorldTool.PLACES,
                ActiveWorldTool.QUICK_PREFS,
                ActiveWorldTool.AO,
                ActiveWorldTool.BUILD_STUDIO,
            )) {
                assertEquals(
                    "$paletteKey $primaryTool must use cs.primary",
                    cs.primary,
                    resolveWorldDockedToolAccentColor(
                        camControlsExpanded = false,
                        activeTool = primaryTool,
                        colorScheme = cs,
                    ),
                )
            }
        }
    }

    @Test
    fun themedToolPanelRendersStargateChevronOnlyInStargateModeWithIndexAndPreservesNonStargateHeight() {
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var chevronIndex by mutableStateOf<Int?>(2)
        var showBody by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("stargate_atlantis"), layout = layout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ThemedToolPanel(
                        title = "Telemetry Panel",
                        showBody = showBody,
                        stargateChevronIndex = chevronIndex,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("telemetry_test_panel"),
                    ) {
                        Text("Panel body")
                    }
                }
            }
        }

        // Stargate + non-null index + expanded: chevron accent is displayed
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_stargate_chevron_accent").assertIsDisplayed()
        val stargateWithChevronHeight = composeRule.onNodeWithTag("telemetry_test_panel").getUnclippedBoundsInRoot().height

        // Stargate + collapsed: chevron accent is hidden
        composeRule.runOnIdle { showBody = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_stargate_chevron_accent").assertDoesNotExist()

        // Stargate + null index + expanded: chevron accent is omitted and height shrinks
        composeRule.runOnIdle {
            showBody = true
            chevronIndex = null
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_stargate_chevron_accent").assertDoesNotExist()
        val stargateWithoutChevronHeight = composeRule.onNodeWithTag("telemetry_test_panel").getUnclippedBoundsInRoot().height
        assertTrue(
            "Stargate chevron strip must add height when enabled ($stargateWithChevronHeight vs $stargateWithoutChevronHeight)",
            stargateWithChevronHeight > stargateWithoutChevronHeight,
        )

        // Non-Stargate packs: zero height delta between stargateChevronIndex = null and non-null
        for (nonStargatePack in listOf(LayoutPacks.DEFAULT, LayoutPacks.LCARS, LayoutPacks.CYBERPUNK)) {
            composeRule.runOnIdle {
                layout = nonStargatePack
                chevronIndex = null
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("tool_panel_stargate_chevron_accent").assertDoesNotExist()
            val heightWithoutIndex = composeRule.onNodeWithTag("telemetry_test_panel").getUnclippedBoundsInRoot().height

            composeRule.runOnIdle { chevronIndex = 3 }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("tool_panel_stargate_chevron_accent").assertDoesNotExist()
            val heightWithIndex = composeRule.onNodeWithTag("telemetry_test_panel").getUnclippedBoundsInRoot().height

            assertEquals(
                "Non-Stargate pack ${nonStargatePack.key} must have zero height change when stargateChevronIndex is set",
                heightWithoutIndex,
                heightWithIndex,
            )
        }
    }

    @Test
    fun allSixDockedWorldDrawersRenderStargateChevronTelemetryInStargateModeOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var activeDrawer by mutableStateOf("places")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("nouveau"), layout = layout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    when (activeDrawer) {
                        "places" -> PlacesDrawer(
                            host = host,
                            onDismiss = {},
                            embeddedInSheet = true,
                        )

                        "phototools" -> PhototoolsDrawer(
                            host = host,
                            cameraRig = null,
                            onClose = {},
                            embeddedInSheet = true,
                        )

                        "quick_prefs" -> QuickPrefsDrawer(
                            host = host,
                            onClose = {},
                            embeddedInSheet = true,
                        )

                        "poser" -> PoserDrawer(
                            host = host,
                            onClose = {},
                            embeddedInSheet = true,
                        )

                        "ao" -> WorldAoDrawer(
                            host = host,
                            onClose = {},
                            embeddedInSheet = true,
                        )

                        "build_studio" -> BuildStudioSheet(
                            host = host,
                            selectedObject = null,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }

        val drawers = listOf(
            "places" to "places_drawer_stargate_chevron_accent",
            "phototools" to "tool_panel_stargate_chevron_accent",
            "quick_prefs" to "tool_panel_stargate_chevron_accent",
            "poser" to "tool_panel_stargate_chevron_accent",
            "ao" to "tool_panel_stargate_chevron_accent",
            "build_studio" to "tool_panel_stargate_chevron_accent",
        )

        for ((drawerKey, expectedTag) in drawers) {
            composeRule.runOnIdle {
                activeDrawer = drawerKey
                layout = LayoutPacks.STARGATE
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(expectedTag).assertIsDisplayed()

            composeRule.runOnIdle { layout = LayoutPacks.DEFAULT }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(expectedTag).assertDoesNotExist()
        }
    }
}
