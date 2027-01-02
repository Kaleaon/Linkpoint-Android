package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.RegionFlagKind
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FrutigerAeroSecondarySurfacesRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
                                modifier = Modifier.testTag("aero_tab_selected_in_transparent_row"),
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

        // Under FRUTIGER_AERO: enabled glossy controls attach ThemedFrutigerAeroGlossElement.
        // Glossed ThemedTabRow owns the single Aero gloss pass; selected tabs inside a transparent
        // row still attach their own pass.
        for (tag in listOf(
            "aero_tab_row",
            "aero_tab_selected_in_transparent_row",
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

        // Transparent tab row, selected tab inside a glossed tab row (single-pass ownership),
        // unselected tab, and disabled controls must NOT attach gloss
        for (tag in listOf(
            "aero_tab_row_transparent",
            "aero_tab_selected",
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

        // LocalGlassEffectsEnabled = false fallback renders cleanly: tab row keeps opaque
        // ThemedFrutigerAeroGlossElement fallback, while AeroControlSurfaceMode controls omit it
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        for (tag in listOf(
            "aero_tab_row",
            "aero_tab_selected_in_transparent_row",
        )) {
            val _ = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
            assertTrue(
                "$tag must keep ThemedFrutigerAeroGlossElement for opaque resolveFrutigerAeroGlossBase fallback when glass is disabled",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }
        for (tag in listOf(
            "aero_chip_selected",
            "aero_chip_unselected",
            "aero_chip_assist",
            "aero_tonal_icon_enabled",
        )) {
            val _ = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
            assertFalse(
                "$tag must suppress ThemedFrutigerAeroGlossElement when LocalGlassEffectsEnabled = false",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }
        assertFalse(
            "aero_tab_selected inside glossed ThemedTabRow must not stack ThemedFrutigerAeroGlossElement when glass is disabled",
            "ThemedFrutigerAeroGlossElement" in modifierNames("aero_tab_selected"),
        )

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

    @Test
    fun themedHudChipUnderFrutigerAeroSuppressesGlossRimClipsAfterShapeAndHonorsCustomButtonShape() {
        var active by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var glassEnabled by mutableStateOf(true)
        var useDesktopButtonShape by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                val look = LocalLinkpointLook.current
                val customShape = if (useDesktopButtonShape) {
                    resolveDesktopCameraHudButtonShape(LayoutPacks.FRUTIGER_AERO, look.desktopAdaptation.cameraHud)
                } else {
                    RoundedCornerShape(topStart = 12.dp, topEnd = 4.dp, bottomEnd = 8.dp, bottomStart = 2.dp)
                }
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    ThemedHudChip(
                        label = "Camera",
                        onClick = {},
                        selected = active,
                        enabled = enabled,
                        shape = customShape,
                        modifier = Modifier.testTag("aero_hud_chip_probe"),
                    )
                }
            }
        }

        fun assertAeroChipModifiers(expectedCornerSnippet: String, stateLabel: String) {
            val node = composeRule.onNodeWithTag("aero_hud_chip_probe")
            val _ = node.assertIsDisplayed()
            val modInfos = node.fetchSemanticsNode().layoutInfo.getModifierInfo()
            val modDescriptions = modInfos.map { "${it.modifier.javaClass.simpleName}:${it.modifier}" }
            val glossIndex = modInfos.indexOfFirst { it.modifier.javaClass.simpleName == "ThemedFrutigerAeroGlossElement" }
            assertTrue(
                "$stateLabel must attach ThemedFrutigerAeroGlossElement (mods=$modDescriptions)",
                glossIndex >= 0,
            )
            val glossStr = modInfos[glossIndex].modifier.toString()
            assertTrue(
                "$stateLabel must pass drawRim=false when Modifier.themedBorder owns border (got $glossStr)",
                "drawRim=false" in glossStr,
            )
            assertTrue(
                "$stateLabel must derive cornerRadii from resolvedShape ($expectedCornerSnippet, got $glossStr)",
                expectedCornerSnippet in glossStr,
            )
            val clipIndex = modInfos.indexOfFirst {
                val s = it.modifier.toString()
                "clip=true" in s && "shadowElevation=0.0" in s
            }
            assertTrue(
                "$stateLabel must apply .clip(resolvedShape) before ThemedFrutigerAeroGlossElement (clip=$clipIndex, gloss=$glossIndex, mods=$modDescriptions)",
                clipIndex in 0 until glossIndex,
            )
        }

        // Inactive enabled
        assertAeroChipModifiers("topStart=12.0.dp, topEnd=4.0.dp, bottomEnd=8.0.dp, bottomStart=2.0.dp", "inactive-enabled")

        // Active enabled
        composeRule.runOnUiThread { active = true }
        composeRule.waitForIdle()
        assertAeroChipModifiers("topStart=12.0.dp, topEnd=4.0.dp, bottomEnd=8.0.dp, bottomStart=2.0.dp", "active-enabled")

        // Disabled + glassEnabled=false
        composeRule.runOnUiThread {
            enabled = false
            glassEnabled = false
        }
        composeRule.waitForIdle()
        assertAeroChipModifiers("topStart=12.0.dp, topEnd=4.0.dp, bottomEnd=8.0.dp, bottomStart=2.0.dp", "active-disabled-no-glass")

        // Custom DesktopCameraHud buttonShape
        composeRule.runOnUiThread {
            enabled = true
            glassEnabled = true
            useDesktopButtonShape = true
        }
        composeRule.waitForIdle()
        val expectedRadius = LayoutPacks.FRUTIGER_AERO.cornerSmall
        assertAeroChipModifiers(
            "topStart=$expectedRadius, topEnd=$expectedRadius, bottomEnd=$expectedRadius, bottomStart=$expectedRadius",
            "desktop-camera-hud-buttonShape",
        )
    }

    @Test
    fun themedHudChipUnderSkeuomorphKeepsDropShadowOutsideClip() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ThemedHudChip(
                    label = "Camera",
                    onClick = {},
                    selected = false,
                    enabled = true,
                    modifier = Modifier.testTag("skeuo_hud_chip_probe"),
                )
            }
        }

        val node = composeRule.onNodeWithTag("skeuo_hud_chip_probe")
        val _ = node.assertIsDisplayed()
        val modInfos = node.fetchSemanticsNode().layoutInfo.getModifierInfo()
        val modDescriptions = modInfos.map { "${it.modifier.javaClass.simpleName}:${it.modifier}" }
        val shadowIndex = modInfos.indexOfFirst {
            it.modifier.javaClass.simpleName == "ShadowGraphicsLayerElement" &&
                "clip=false" in it.modifier.toString()
        }
        val clipIndex = modInfos.indexOfFirst {
            val s = it.modifier.toString()
            "clip=true" in s && "shadowElevation=0.0" in s
        }
        assertTrue(
            "SKEUOMORPH chip must attach non-clipped shadow before .clip(resolvedShape) (shadow=$shadowIndex, clip=$clipIndex, mods=$modDescriptions)",
            shadowIndex >= 0 && clipIndex > shadowIndex,
        )
    }

    @Test
    fun frutigerAeroSegmentedBarLoginHeaderAndPresetIndicatorDowngradeToOpaqueUnderHighContrast() {
        var highContrast by mutableStateOf(false)
        var resolvedTreatment: SurfaceTreatment? = null
        val entries = listOf(
            SubViewEntry(id = "one", label = "First"),
            SubViewEntry(id = "two", label = "Second"),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = highContrast,
            ) {
                resolvedTreatment = LocalLinkpointLook.current.surfaceTreatment
                Column {
                    LoginBrandHeader(brandHeader = "LINKPOINT")
                    PresetGroupHeaderStrip(
                        family = PaletteFamily.DAYLIGHT,
                        count = 4,
                        expanded = false,
                        activePresetName = "Aero",
                    )
                    ThemedSegmentedSubViewBar(
                        entries = entries,
                        selectedId = "one",
                        onSelect = {},
                    )
                }
            }
        }

        fun modifierNames(tag: String): List<String> = composeRule
            .onNodeWithTag(tag, useUnmergedTree = true)
            .assertExists()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName }

        // Standard mode: GLOSS active on all three Frutiger Aero chrome surfaces
        assertEquals(SurfaceTreatment.GLOSS, resolvedTreatment)
        for (tag in listOf(
            "login_header_frutiger_aero",
            "preset_group_indicator_frutiger_aero",
            "subview_tab_one",
        )) {
            val mods = modifierNames(tag)
            assertTrue(
                "$tag must attach ThemedFrutigerAeroGlossElement when highContrast=false (mods=$mods)",
                "ThemedFrutigerAeroGlossElement" in mods,
            )
        }

        // High-contrast mode: downgraded to STANDARD with opaque BackgroundElement and zero Aero gloss
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        assertEquals(SurfaceTreatment.STANDARD, resolvedTreatment)
        for (tag in listOf(
            "login_header_frutiger_aero",
            "preset_group_indicator_frutiger_aero",
            "subview_tab_one",
        )) {
            val mods = modifierNames(tag)
            assertFalse(
                "$tag must omit ThemedFrutigerAeroGlossElement when highContrast=true (mods=$mods)",
                "ThemedFrutigerAeroGlossElement" in mods,
            )
            assertTrue(
                "$tag must paint opaque BackgroundElement when highContrast=true (mods=$mods)",
                "BackgroundElement" in mods,
            )
        }
    }

    @Test
    fun nestedAeroControlsInsideGlossedHostsOmitSecondaryGlossPass() {
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        val nestedCardEntries = listOf(
            SubViewEntry(id = "nested_card_seg_one", label = "One"),
            SubViewEntry(id = "nested_card_seg_two", label = "Two"),
        )
        val nestedPanelEntries = listOf(
            SubViewEntry(id = "nested_panel_seg_one", label = "One"),
            SubViewEntry(id = "nested_panel_seg_two", label = "Two"),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Column {
                        ThemedSurface {
                            ThemedChip(
                                onClick = {},
                                selected = true,
                                label = { Text("Surface Filter") },
                                modifier = Modifier.testTag("nested_surface_chip"),
                            )
                        }
                        ThemedCard {
                            Column {
                                ThemedChip(
                                    onClick = {},
                                    selected = false,
                                    label = { Text("Card Filter") },
                                    modifier = Modifier.testTag("nested_card_chip"),
                                )
                                ThemedIconButton(
                                    onClick = {},
                                    checked = true,
                                    modifier = Modifier.testTag("nested_card_icon_btn"),
                                ) {
                                    Text("I")
                                }
                                ThemedFilledTonalIconButton(
                                    onClick = {},
                                    modifier = Modifier.testTag("nested_card_tonal_btn"),
                                ) {
                                    Text("T")
                                }
                                ThemedHudIconButton(
                                    onClick = {},
                                    active = true,
                                    modifier = Modifier.testTag("nested_card_hud_btn"),
                                ) {
                                    Text("H")
                                }
                                ThemedSegmentedSubViewBar(
                                    entries = nestedCardEntries,
                                    selectedId = "nested_card_seg_one",
                                    onSelect = {},
                                    testTagProvider = { it.id },
                                )
                            }
                        }
                        ThemedToolPanel(title = "Nested Tool") {
                            ThemedChip(
                                onClick = {},
                                label = { Text("Panel Assist") },
                                modifier = Modifier.testTag("nested_panel_chip"),
                            )
                            ThemedSegmentedSubViewBar(
                                entries = nestedPanelEntries,
                                selectedId = "nested_panel_seg_one",
                                onSelect = {},
                                testTagProvider = { it.id },
                            )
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

        val nestedTags = listOf(
            "nested_surface_chip",
            "nested_card_chip",
            "nested_card_icon_btn",
            "nested_card_tonal_btn",
            "nested_card_hud_btn",
            "nested_card_seg_one",
            "nested_panel_chip",
            "nested_panel_seg_one",
        )

        composeRule.waitForIdle()
        for (tag in nestedTags) {
            assertFalse(
                "$tag inside glossed Aero host must not stack ThemedFrutigerAeroGlossElement (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
            val _ = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertHeightIsAtLeast(48.dp)
        }

        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        for (tag in nestedTags) {
            assertFalse(
                "$tag must omit ThemedFrutigerAeroGlossElement when glassEnabled=false (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }

        composeRule.runOnUiThread {
            glassEnabled = true
            highContrast = true
        }
        composeRule.waitForIdle()
        for (tag in nestedTags) {
            assertFalse(
                "$tag must omit ThemedFrutigerAeroGlossElement when highContrast=true (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }
    }
}
