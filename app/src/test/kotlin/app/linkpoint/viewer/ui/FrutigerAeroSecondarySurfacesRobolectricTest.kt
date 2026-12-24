package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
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
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import org.junit.Assert.assertFalse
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

    @Test
    fun sharedControlsAttachAeroGlossOnlyForFrutigerAeroAndSurviveGlassDisabledFallback() {
        var layout by mutableStateOf(LayoutPacks.FRUTIGER_AERO)
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = layout,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Column {
                        ThemedTabRow(
                            selectedTabIndex = 0,
                            modifier = Modifier.testTag("aero_tab_row"),
                        ) {
                            ThemedTab(
                                selected = true,
                                onClick = {},
                                modifier = Modifier.testTag("aero_tab_selected"),
                                text = { Text("Objects") },
                            )
                            ThemedTab(
                                selected = false,
                                onClick = {},
                                modifier = Modifier.testTag("aero_tab_unselected"),
                                text = { Text("Scripts") },
                            )
                        }
                        ThemedTabRow(
                            selectedTabIndex = 0,
                            containerColor = Color.Transparent,
                            modifier = Modifier.testTag("aero_tab_row_transparent"),
                        ) {
                            ThemedTab(
                                selected = true,
                                onClick = {},
                                text = { Text("Transparent") },
                            )
                        }
                        ThemedChip(
                            onClick = {},
                            selected = true,
                            label = { Text("All") },
                            modifier = Modifier.testTag("aero_chip_selected"),
                        )
                        ThemedChip(
                            onClick = {},
                            selected = false,
                            label = { Text("Scripted") },
                            modifier = Modifier.testTag("aero_chip_unselected"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("Assist") },
                            modifier = Modifier.testTag("aero_chip_assist"),
                        )
                        ThemedChip(
                            onClick = {},
                            selected = false,
                            enabled = false,
                            label = { Text("Disabled") },
                            modifier = Modifier.testTag("aero_chip_disabled"),
                        )
                        ThemedFilledTonalIconButton(
                            onClick = {},
                            modifier = Modifier.testTag("aero_tonal_icon_enabled"),
                        ) {
                            Text("O")
                        }
                        ThemedFilledTonalIconButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.testTag("aero_tonal_icon_disabled"),
                        ) {
                            Text("X")
                        }
                    }
                }
            }
        }

        fun modifierNames(tag: String): List<String> = composeRule
            .onNodeWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName }

        // Under FRUTIGER_AERO: enabled glossy controls attach ThemedFrutigerAeroGlossElement
        for (tag in listOf(
            "aero_tab_row",
            "aero_tab_selected",
            "aero_chip_selected",
            "aero_chip_unselected",
            "aero_chip_assist",
            "aero_tonal_icon_enabled",
        )) {
            assertTrue(
                "$tag must attach ThemedFrutigerAeroGlossElement under FRUTIGER_AERO (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }

        // Transparent tab row, unselected tab, and disabled controls must NOT attach gloss
        for (tag in listOf(
            "aero_tab_row_transparent",
            "aero_tab_unselected",
            "aero_chip_disabled",
            "aero_tonal_icon_disabled",
        )) {
            assertFalse(
                "$tag must not attach ThemedFrutigerAeroGlossElement (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }

        // Touch targets remain >= 48.dp
        val _ = composeRule.onNodeWithTag("aero_tab_selected").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("aero_chip_selected").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("aero_tonal_icon_enabled")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // LocalGlassEffectsEnabled = false fallback renders cleanly with opaque fallback via ThemedFrutigerAeroGlossElement
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        for (tag in listOf(
            "aero_tab_row",
            "aero_tab_selected",
            "aero_chip_selected",
            "aero_chip_unselected",
            "aero_chip_assist",
            "aero_tonal_icon_enabled",
        )) {
            val _ = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
            assertTrue(
                "$tag must keep ThemedFrutigerAeroGlossElement for opaque resolveFrutigerAeroGlossBase fallback when glass is disabled",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }

        // Switching to LayoutPacks.DEFAULT removes ThemedFrutigerAeroGlossElement from all four controls
        composeRule.runOnUiThread {
            glassEnabled = true
            layout = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        for (tag in listOf(
            "aero_tab_row",
            "aero_tab_selected",
            "aero_chip_selected",
            "aero_chip_unselected",
            "aero_chip_assist",
            "aero_tonal_icon_enabled",
        )) {
            assertFalse(
                "$tag must not attach ThemedFrutigerAeroGlossElement under LayoutPacks.DEFAULT",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }
    }
}
