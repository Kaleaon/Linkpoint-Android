package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.RegionFlagKind
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FrutigerAeroSecondarySurfacesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun presetGroupHeaderStripRendersFrutigerAeroGlossPillOnlyForFrutigerAero() {
        var layout by mutableStateOf(LayoutPacks.FRUTIGER_AERO)
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = layout,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    PresetGroupHeaderStrip(
                        family = PaletteFamily.DAYLIGHT,
                        count = 4,
                        expanded = false,
                        activePresetName = "Aero",
                    )
                }
            }
        }

        val aeroIndicator = composeRule.onNodeWithTag(
            "preset_group_indicator_frutiger_aero",
            useUnmergedTree = true,
        )
        val _ = aeroIndicator.assertExists()
        val indicatorMods = aeroIndicator.fetchSemanticsNode().layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName }
        assertTrue(
            "FRUTIGER_AERO settings section indicator must attach ThemedFrutigerAeroGlossElement",
            "ThemedFrutigerAeroGlossElement" in indicatorMods,
        )

        // Non-glass fallback still renders the indicator cleanly
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("preset_group_indicator_frutiger_aero", useUnmergedTree = true)
            .assertExists()

        // Switching to a non-Aero layout removes the Frutiger Aero indicator
        composeRule.runOnUiThread {
            glassEnabled = true
            layout = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("preset_group_indicator_frutiger_aero", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun settingsAccentBadgeRendersUnderFrutigerAeroAndTopPivot() {
        var layout by mutableStateOf(LayoutPacks.FRUTIGER_AERO)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = layout,
            ) {
                SettingsAccentBadge(
                    text = "Daylight",
                    accent = Color(0xFF0078D7),
                    modifier = Modifier.testTag("settings_accent_badge_probe"),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_accent_badge_probe").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Daylight").assertIsDisplayed()

        composeRule.runOnUiThread {
            layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_accent_badge_probe").assertIsDisplayed()
    }

    @Test
    fun worldMapSimInfoCardRendersUnderFrutigerAeroWithTagsTouchTargetsAndNonGlassFallback() {
        var glassEnabled by mutableStateOf(true)
        val snapshot = WorldMapSimInfoSnapshot(
            regionName = "Caledon Oxbridge",
            gridX = 1005,
            gridY = 1002,
            localX = 128f,
            localY = 128f,
            localZ = 25f,
            regionHandle = 1L,
            isCurrentRegion = false,
            isOnline = true,
            access = 21,
            maturityKind = RegionRatingKind.MODERATE,
            residentCount = 9,
            waterHeightLabel = "20 m",
            regionFlags = listOf(RegionFlagKind.ALLOW_LANDMARK, RegionFlagKind.VOICE),
            agentDots = emptyList(),
            mapItems = emptyList(),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    WorldMapSimInfoCard(
                        snapshot = snapshot,
                        isBeaconActive = false,
                        onTeleport = {},
                        onToggleBeacon = {},
                        onCopySlurl = {},
                        onRefreshInfo = {},
                        onSelectMapItem = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_map_sim_info_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sim_info_region_name").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sim_info_refresh_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sim_info_teleport_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sim_info_beacon_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sim_info_copy_slurl_button").assertHeightIsAtLeast(48.dp)

        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_map_sim_info_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sim_info_region_name").assertIsDisplayed()
    }
}
