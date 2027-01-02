package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.VisualComfortMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldToolsMenuRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveWorldToolsGridColumnsFallsBackToTwoColumnsWhenNarrowOrLargeFont() {
        assertEquals(1, resolveWorldToolsGridColumns(239.dp, 1.0f))
        assertEquals(2, resolveWorldToolsGridColumns(240.dp, 1.0f))
        assertEquals(2, resolveWorldToolsGridColumns(328.dp, 1.0f))
        assertEquals(2, resolveWorldToolsGridColumns(359.dp, 1.0f))
        assertEquals(3, resolveWorldToolsGridColumns(360.dp, 1.0f))
        assertEquals(3, resolveWorldToolsGridColumns(411.dp, 1.0f))
        assertEquals(3, resolveWorldToolsGridColumns(411.dp, 1.14f))
        assertEquals(2, resolveWorldToolsGridColumns(411.dp, 1.15f))
        assertEquals(2, resolveWorldToolsGridColumns(411.dp, 1.3f))
        assertEquals(2, resolveWorldToolsGridColumns(411.dp, 1.5f))
        assertEquals(2, resolveWorldToolsGridColumns(411.dp, 1.74f))
        assertEquals(1, resolveWorldToolsGridColumns(411.dp, 1.75f))
        assertEquals(1, resolveWorldToolsGridColumns(411.dp, 2.0f))
    }

    @Test
    fun worldToolsCategoriesMatchCanonicalTaxonomy() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(developerMode = true)
                }
            }
        }

        // Category 1: Camera & Photo (3 canonical tools)
        expandCategoryAccordion("world_tools_accordion_camera_photo")
        for (tag in listOf(
            "world_phototools_chip",
            "world_snapshot_chip",
            "world_camera_presets_chip",
        )) {
            assertInCategory("world_tools_category_camera_photo", tag)
        }
        assertNotInCategory("world_tools_category_camera_photo", "world_pip_chip")
        assertNotInCategory("world_tools_category_camera_photo", "world_poser_chip")

        // Category 2: Avatar & Appearance (3 canonical tools)
        expandCategoryAccordion("world_tools_accordion_avatar_appearance")
        for (tag in listOf(
            "world_poser_chip",
            "world_ao_chip",
            "world_outfits_chip",
        )) {
            assertInCategory("world_tools_category_avatar_appearance", tag)
        }
        assertNotInCategory("world_tools_category_avatar_appearance", "world_body_shape_chip")

        // Category 3: Navigation & World (3 canonical tools)
        expandCategoryAccordion("world_tools_accordion_navigation_world")
        for (tag in listOf(
            "world_places_chip",
            "world_map_chip",
            "world_teleport_history_chip",
        )) {
            assertInCategory("world_tools_category_navigation_world", tag)
        }
        assertNotInCategory("world_tools_category_navigation_world", "world_minimap_chip")

        // Category 4: Diagnostics (3 canonical tools, visible when developerMode = true)
        expandCategoryAccordion("world_tools_accordion_diagnostics")
        for (tag in listOf(
            "world_quick_routines_chip",
            "world_stats_toggle_chip",
            "world_cache_assets_chip",
        )) {
            assertInCategory("world_tools_category_diagnostics", tag)
        }
        assertNotInCategory("world_tools_category_diagnostics", "world_lag_meter_toggle_chip")

        // Extended Android tools + developer diagnostics + Open in More links live in More Tools.
        expandCategoryAccordion("world_tools_accordion_more")
        for (tag in listOf(
            "world_pip_chip",
            "world_terrain_sculpt_chip",
            "world_body_shape_chip",
            "world_gestures_chip",
            "world_tools_live_face_chip",
            "world_avatar_health_chip",
            "world_wishlist_chip",
            "world_minimap_chip",
            "world_tools_drop_pin_chip",
            "world_quick_touch_chip",
            "world_tools_target_picker_chip",
            "world_tools_command_palette_chip",
            "world_lsl_bridge_chip",
            "world_visual_comfort_chip",
            "world_grief_panic_shield_chip",
            "world_lag_meter_toggle_chip",
            "world_tools_complexity_xray_chip",
            "world_tools_parcel_budget_chip",
            "world_tools_object_budget_xray_chip",
            "world_animation_explorer_chip",
            "world_script_debug_tools_chip",
            "world_inspect_3d_button",
            "world_area_search_chip",
            "world_asset_blacklist_chip",
            "world_mcp_agent_chip",
            "world_diagnostics_more_chip",
        )) {
            assertInCategory("world_tools_category_more", tag)
        }
    }

    @Test
    fun diagnosticsAccordionAndDeveloperMoreItemsHiddenWhenDeveloperModeOff() {
        RuntimeEnvironment.setQualifiers("+en")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(developerMode = false)
                }
            }
        }

        // Diagnostics accordion is hidden in standard mode; Quick Prefs stays reachable in Quick Tools.
        composeRule.onNodeWithTag("world_tools_accordion_diagnostics").assertDoesNotExist()
        composeRule.onNodeWithTag("world_tools_category_diagnostics").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_quick_prefs_chip").performScrollTo().assertIsDisplayed()

        // Safety strip stays hidden when no safety or integration state is active.
        composeRule.onNodeWithTag("world_tools_section_safety").assertDoesNotExist()

        // Dynamic More Tools badge count reflects 15 standard chips + 2 More links = 17.
        val _ = composeRule.onNodeWithTag("world_tools_accordion_more")
            .performScrollTo()
            .assertTextContains("17", substring = true)
        val _ = composeRule.onNodeWithTag("world_tools_accordion_count_more", useUnmergedTree = true)
            .assertExists()
            .assertContentDescriptionContains("17 destinations")

        // Expand More Tools to verify user-facing tools remain accessible while developer items are hidden.
        expandCategoryAccordion("world_tools_accordion_more")
        composeRule.onNodeWithTag("world_lag_meter_toggle_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_tools_complexity_xray_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_mcp_agent_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_diagnostics_more_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_avatar_health_chip").assertExists()
        val _ = composeRule.onNodeWithTag("world_tools_target_picker_chip").assertExists()
        val _ = composeRule.onNodeWithTag("world_tools_command_palette_chip").assertExists()
        val _ = composeRule.onNodeWithTag("world_visual_comfort_chip").assertExists()
        val _ = composeRule.onNodeWithTag("world_grief_panic_shield_chip").assertExists()
        val _ = composeRule.onNodeWithTag("world_area_search_chip").assertExists()
        val _ = composeRule.onNodeWithTag("world_asset_blacklist_chip").assertExists()
    }

    @Test
    fun toolsSheetExposesWorkingCommandsTargetsAndComplexityXRayEntries() {
        val selectedTools = mutableListOf<ActiveWorldTool>()
        var xrayToggles = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        developerMode = true,
                        onSelectTool = { selectedTools += it },
                        onToggleComplexityXRay = { xrayToggles++ },
                    )
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_more")
        val _ = composeRule.onNodeWithTag("world_tools_target_picker_chip")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("world_tools_command_palette_chip")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("world_tools_complexity_xray_chip")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()

        composeRule.waitForIdle()
        assertEquals(
            listOf(ActiveWorldTool.TARGET_PICKER, ActiveWorldTool.COMMAND_PALETTE),
            selectedTools,
        )
        assertEquals(1, xrayToggles)
    }

    @Test
    fun tappingFiveNewChipsClosesToolsSheetAndRoutesToTargetHandlers() {
        var activeTool = ActiveWorldTool.TOOLS_MENU
        var snapshotCount = 0
        var camControlsExpanded = false
        var worldMapCount = 0
        val openedMoreDestinations = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        developerMode = true,
                        onSelectTool = { tool -> activeTool = tool },
                        onCaptureSnapshot = {
                            activeTool = ActiveWorldTool.NONE
                            snapshotCount += 1
                        },
                        onOpenCameraPresets = {
                            activeTool = ActiveWorldTool.NONE
                            camControlsExpanded = true
                        },
                        onOpenWorldMap = {
                            activeTool = ActiveWorldTool.NONE
                            worldMapCount += 1
                        },
                        onOpenMoreDestination = { dest ->
                            activeTool = ActiveWorldTool.NONE
                            openedMoreDestinations += dest
                        },
                    )
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_camera_photo")
        expandCategoryAccordion("world_tools_accordion_navigation_world")
        expandCategoryAccordion("world_tools_accordion_diagnostics")
        val newChips = listOf(
            "world_snapshot_chip",
            "world_camera_presets_chip",
            "world_places_chip",
            "world_map_chip",
            "world_cache_assets_chip",
        )
        for (tag in newChips) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(56.dp)
        }

        // Snapshot
        activeTool = ActiveWorldTool.TOOLS_MENU
        val _ = composeRule.onNodeWithTag("world_snapshot_chip").performScrollTo().performClick()
        assertEquals(ActiveWorldTool.NONE, activeTool)
        assertEquals(1, snapshotCount)

        // Camera Presets
        activeTool = ActiveWorldTool.TOOLS_MENU
        val _ = composeRule.onNodeWithTag("world_camera_presets_chip").performScrollTo().performClick()
        assertEquals(ActiveWorldTool.NONE, activeTool)
        assertTrue(camControlsExpanded)

        // Places
        activeTool = ActiveWorldTool.TOOLS_MENU
        val _ = composeRule.onNodeWithTag("world_places_chip").performScrollTo().performClick()
        assertEquals(ActiveWorldTool.PLACES, activeTool)

        // World Map
        activeTool = ActiveWorldTool.TOOLS_MENU
        val _ = composeRule.onNodeWithTag("world_map_chip").performScrollTo().performClick()
        assertEquals(ActiveWorldTool.NONE, activeTool)
        assertEquals(1, worldMapCount)

        // Cache & Assets
        activeTool = ActiveWorldTool.TOOLS_MENU
        val _ = composeRule.onNodeWithTag("world_cache_assets_chip").performScrollTo().performClick()
        assertEquals(ActiveWorldTool.NONE, activeTool)
        assertEquals(listOf("CACHE"), openedMoreDestinations)
    }

    @Test
    fun medium411DpWidthUsesThreeColumnsAtDefaultFontScale() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(developerMode = true)
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_camera_photo")
        expandCategoryAccordion("world_tools_accordion_more")
        val photoBounds = composeRule.onNodeWithTag("world_phototools_chip").getUnclippedBoundsInRoot()
        val snapshotBounds = composeRule.onNodeWithTag("world_snapshot_chip").getUnclippedBoundsInRoot()
        val cameraPresetsBounds = composeRule.onNodeWithTag("world_camera_presets_chip").getUnclippedBoundsInRoot()
        val pipBounds = composeRule.onNodeWithTag("world_pip_chip").getUnclippedBoundsInRoot()
        val gesturesBounds = composeRule.onNodeWithTag("world_gestures_chip").getUnclippedBoundsInRoot()

        assertTrue(
            "Photo, Snapshot, and Camera Presets should share row 1 at 411dp width",
            abs((photoBounds.top - snapshotBounds.top).value) < 2f &&
                abs((photoBounds.top - cameraPresetsBounds.top).value) < 2f,
        )
        assertTrue(
            "Gestures (4th item in More Tools) should wrap onto row 2 beneath PiP at 411dp width",
            gesturesBounds.top > pipBounds.bottom,
        )

        val animationExplorerNode = composeRule.onNodeWithTag("world_animation_explorer_chip")
        val _ = animationExplorerNode.performScrollTo().assertIsDisplayed()
        val animationLayout = assertChipLabelWrappedWithoutTruncation(
            "world_animation_explorer_chip",
            animationExplorerNode,
        )
        assertEquals(
            "Animation Explorer should wrap onto 2 lines in 3-column layout without truncation",
            2,
            animationLayout.lineCount,
        )
    }

    @Test
    fun compact360DpWidthFallsBackToTwoColumnsWithoutSingleLineTruncation() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 360.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(developerMode = true)
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_camera_photo")
        expandCategoryAccordion("world_tools_accordion_diagnostics")
        expandCategoryAccordion("world_tools_accordion_more")
        assertTwoColumnCameraPhotoLayout()

        for (tag in listOf(
            "world_camera_presets_chip",
            "world_cache_assets_chip",
            "world_animation_explorer_chip",
            "world_script_debug_tools_chip",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            val _ = assertChipLabelWrappedWithoutTruncation(tag, node)
        }
    }

    @Test
    fun compact360DpAt130PercentFontScaleUsesTwoColumnsWithoutTruncation() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 360.dp, fontScale = 1.3f) {
                    RenderDefaultToolsMenu(developerMode = true)
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_camera_photo")
        expandCategoryAccordion("world_tools_accordion_diagnostics")
        expandCategoryAccordion("world_tools_accordion_more")
        assertTwoColumnCameraPhotoLayout()

        for (tag in listOf(
            "world_camera_presets_chip",
            "world_cache_assets_chip",
            "world_animation_explorer_chip",
            "world_script_debug_tools_chip",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            val _ = assertChipLabelWrappedWithoutTruncation(tag, node)
        }
    }

    @Test
    fun wide411DpAt130PercentFontScaleFallsBackToTwoColumnsWithoutTruncation() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.3f) {
                    RenderDefaultToolsMenu(developerMode = true)
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_camera_photo")
        expandCategoryAccordion("world_tools_accordion_diagnostics")
        expandCategoryAccordion("world_tools_accordion_more")
        assertTwoColumnCameraPhotoLayout()

        for (tag in listOf(
            "world_camera_presets_chip",
            "world_cache_assets_chip",
            "world_animation_explorer_chip",
            "world_script_debug_tools_chip",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            val _ = assertChipLabelWrappedWithoutTruncation(tag, node)
        }
    }

    private fun assertInCategory(categoryTag: String, chipTag: String) {
        val _ = composeRule
            .onNode(hasTestTag(chipTag) and hasAnyAncestor(hasTestTag(categoryTag)))
            .assertExists()
    }

    private fun assertNotInCategory(categoryTag: String, chipTag: String) {
        composeRule
            .onNode(hasTestTag(chipTag) and hasAnyAncestor(hasTestTag(categoryTag)))
            .assertDoesNotExist()
    }

    private fun assertTwoColumnCameraPhotoLayout() {
        val photoBounds = composeRule.onNodeWithTag("world_phototools_chip").getUnclippedBoundsInRoot()
        val snapshotBounds = composeRule.onNodeWithTag("world_snapshot_chip").getUnclippedBoundsInRoot()
        val cameraPresetsBounds = composeRule.onNodeWithTag("world_camera_presets_chip").getUnclippedBoundsInRoot()

        assertTrue(
            "Photo and Snapshot should share row 1 in 2-column layout",
            abs((photoBounds.top - snapshotBounds.top).value) < 2f,
        )
        assertTrue(
            "Camera Presets should wrap onto row 2 below Photo in 2-column layout",
            cameraPresetsBounds.top > photoBounds.bottom,
        )
        assertTrue(
            "Camera Presets should align with left column in 2-column layout",
            abs((cameraPresetsBounds.left - photoBounds.left).value) < 2f,
        )
    }

    private fun assertChipLabelWrappedWithoutTruncation(
        tag: String,
        node: SemanticsNodeInteraction,
    ): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $tag", invoked)
        assertTrue("Expected TextLayoutResult on $tag", results.isNotEmpty())
        val layout = results.first()
        assertTrue(
            "Expected $tag to render in 1..2 lines, was ${layout.lineCount}",
            layout.lineCount in 1..2,
        )
        assertFalse(
            "Expected $tag not to have visual overflow/truncation " +
                "(lines=${layout.lineCount}, didOverflowWidth=${layout.didOverflowWidth}, " +
                "didOverflowHeight=${layout.didOverflowHeight}, size=${layout.size}, " +
                "ellipsized=${layout.isLineEllipsized(layout.lineCount - 1)})",
            layout.hasVisualOverflow,
        )
        assertFalse(
            "Expected $tag last line not to be ellipsized",
            layout.isLineEllipsized(layout.lineCount - 1),
        )
        return layout
    }

    @Composable
    private fun ScrollableToolsSheetContainer(
        width: Dp,
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
        ) {
            Box(modifier = Modifier.width(width)) {
                ThemedToolPanel(
                    title = "World Tools",
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        content()
                    }
                }
            }
        }
    }

    @Test
    fun oneHandedOverflowCommandsTargetsAndArcXRayRouteFromToolsMenu() {
        var selectedTool = ActiveWorldTool.TOOLS_MENU
        var complexityXRayToggles = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        developerMode = true,
                        onSelectTool = { tool -> selectedTool = tool },
                        onToggleComplexityXRay = { complexityXRayToggles++ },
                    )
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_more")
        val _ = composeRule.onNodeWithTag("world_tools_command_palette_chip")
            .performScrollTo()
            .performClick()
        assertEquals(ActiveWorldTool.COMMAND_PALETTE, selectedTool)

        val _ = composeRule.onNodeWithTag("world_tools_target_picker_chip")
            .performScrollTo()
            .performClick()
        assertEquals(ActiveWorldTool.TARGET_PICKER, selectedTool)

        val _ = composeRule.onNodeWithTag("world_tools_complexity_xray_chip")
            .performScrollTo()
            .performClick()
        assertEquals(1, complexityXRayToggles)
    }

    @Test
    fun quickToolsCappedAtSixCanonicalItemsAndSafetyStripShownOnlyWhenActive() {
        var panicStopCount = 0
        var mcpKillCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        rlvaEnabled = true,
                        lovenseEnabled = true,
                        mcpActiveOrKilled = true,
                        onPanicStopLovense = { panicStopCount++ },
                        onTriggerMcpKillSwitch = { mcpKillCount++ },
                    )
                }
            }
        }

        val quickToolTags = listOf(
            "world_quick_phototools_chip",
            "world_quick_snapshot_chip",
            "world_quick_places_chip",
            "world_quick_map_chip",
            "world_quick_poser_chip",
            "world_quick_prefs_chip",
        )
        assertEquals(6, quickToolTags.size)
        for (tag in quickToolTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }

        // All secondary categories start collapsed on initial open, and Diagnostics is hidden in standard mode.
        composeRule.onNodeWithTag("world_tools_accordion_diagnostics").assertDoesNotExist()
        composeRule.onNodeWithTag("world_phototools_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_poser_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_places_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_stats_toggle_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_area_search_chip").assertDoesNotExist()

        // Safety & Integrations strip is visible and actionable when integrations are active.
        val _ = composeRule.onNodeWithTag("world_tools_section_safety").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_rlva_badge").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lovense_panic_stop_chip").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("world_mcp_kill_switch_chip").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, panicStopCount)
        assertEquals(1, mcpKillCount)
    }

    @Test
    fun categoryAccordionsExposeCanonicalCountsActiveBadgesTalkBackStateAnd48DpHeaders() {
        RuntimeEnvironment.setQualifiers("+en")
        var developerMode by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        developerMode = developerMode,
                        activeTool = ActiveWorldTool.PHOTOTOOLS,
                        statsVisible = true,
                    )
                }
            }
        }

        val defaultAccordionTags = listOf(
            "world_tools_accordion_camera_photo",
            "world_tools_accordion_avatar_appearance",
            "world_tools_accordion_navigation_world",
            "world_tools_accordion_more",
        )
        for (tag in defaultAccordionTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        }

        // Diagnostics is hidden when developerMode is off, and More reflects 15 standard chips + 2 links = 17.
        composeRule.onNodeWithTag("world_tools_accordion_diagnostics").assertDoesNotExist()
        composeRule.onNodeWithTag("world_tools_category_diagnostics").assertDoesNotExist()
        composeRule.onNodeWithTag("world_tools_accordion_active_diagnostics", useUnmergedTree = true)
            .assertDoesNotExist()
        for (tag in listOf(
            "world_tools_accordion_camera_photo",
            "world_tools_accordion_avatar_appearance",
            "world_tools_accordion_navigation_world",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertTextContains("3", substring = true)
        }
        val _ = composeRule.onNodeWithTag("world_tools_accordion_more")
            .performScrollTo()
            .assertTextContains("17", substring = true)
        val _ = composeRule.onNodeWithTag("world_tools_accordion_count_more", useUnmergedTree = true)
            .assertExists()
            .assertContentDescriptionContains("17 destinations")

        // Item count badges and active-tool badge while collapsed.
        val _ = composeRule.onNodeWithTag("world_tools_accordion_count_camera_photo", useUnmergedTree = true)
            .assertExists()
        val _ = composeRule.onNodeWithTag("world_tools_accordion_active_camera_photo", useUnmergedTree = true)
            .assertExists()

        // Enabling developerMode reveals Diagnostics (canonical 3 tools, with active badge) and updates More count to 26.
        composeRule.runOnIdle { developerMode = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_tools_accordion_diagnostics")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
            .assertTextContains("3", substring = true)
        val _ = composeRule.onNodeWithTag("world_tools_accordion_active_diagnostics", useUnmergedTree = true)
            .assertExists()
        val _ = composeRule.onNodeWithTag("world_tools_accordion_more")
            .performScrollTo()
            .assertTextContains("26", substring = true)
        val _ = composeRule.onNodeWithTag("world_tools_accordion_count_more", useUnmergedTree = true)
            .assertExists()
            .assertContentDescriptionContains("26 destinations")

        // Toggling developerMode back off removes Diagnostics without leaving stale active badges.
        composeRule.runOnIdle { developerMode = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_tools_accordion_diagnostics").assertDoesNotExist()
        composeRule.onNodeWithTag("world_tools_category_diagnostics").assertDoesNotExist()
        composeRule.onNodeWithTag("world_tools_accordion_active_diagnostics", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_tools_accordion_more")
            .performScrollTo()
            .assertTextContains("17", substring = true)
        val _ = composeRule.onNodeWithTag("world_tools_accordion_count_more", useUnmergedTree = true)
            .assertExists()
            .assertContentDescriptionContains("17 destinations")

        // Expanding flips TalkBack stateDescription to Expanded and reveals inner chips.
        expandCategoryAccordion("world_tools_accordion_camera_photo")
        val _ = composeRule.onNodeWithTag("world_tools_accordion_camera_photo")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        val _ = composeRule.onNodeWithTag("world_phototools_chip").assertExists()
    }

    @Test
    fun dropPinChipExposesActionableAccessibilityLabel() {
        RuntimeEnvironment.setQualifiers("+en")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu()
                }
            }
        }
        expandCategoryAccordion("world_tools_accordion_more")
        val _ = composeRule.onNodeWithTag("world_tools_drop_pin_chip")
            .performScrollTo()
            .assertContentDescriptionContains("Drop spatial pin here")
    }

    @Test
    fun inlineTeleportHistorySubPanelSupportsInstantTeleportBackCloseAndFullHistory() {
        val nowMs = System.currentTimeMillis()
        val entries = listOf(
            TeleportHistoryEntry(
                regionName = "Heliotrope",
                regionHandle = 1099511628032000L,
                x = 128f,
                y = 64f,
                z = 42f,
                timestampMs = nowMs - 10_000L,
            ),
            TeleportHistoryEntry(
                regionName = "Bay City - Harwich",
                regionHandle = 1099511628032256L,
                x = 96f,
                y = 144f,
                z = 26f,
                timestampMs = nowMs - 12 * 60_000L,
            ),
        )
        val teleported = mutableListOf<TeleportHistoryEntry>()
        var openFullCount = 0
        var closeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        recentTeleports = entries,
                        canTeleportNow = true,
                        onTeleportHistoryEntry = { teleported += it },
                        onOpenFullTeleportHistory = { openFullCount++ },
                        onClose = { closeCount++ },
                    )
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_navigation_world")
        val _ = composeRule.onNodeWithTag("world_teleport_history_chip")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_back")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_row_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Heliotrope", substring = true)
            .assertTextContains(entries[0].coordinatesLabel, substring = true)
            .performClick()
        val _ = composeRule.onNodeWithTag("world_tools_open_full_places_history")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_close")
            .performScrollTo()
            .performClick()
        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_back")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(entries[0]), teleported)
        assertEquals(1, openFullCount)
        assertEquals(1, closeCount)
        val _ = composeRule.onNodeWithTag("world_tools_bottom_sheet_content").assertExists()
    }

    @Test
    fun inlineTeleportHistorySubPanelDisablesRowsAndShowsBannerWhenRlvaBlockedOrOffline() {
        val entry = TeleportHistoryEntry(
            regionName = "Sansara Ridge",
            regionHandle = 123456L,
            x = 212f,
            y = 48f,
            z = 88f,
            timestampMs = System.currentTimeMillis() - 3_600_000L,
        )
        var rlvaBlocked by mutableStateOf(true)
        var offline by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        recentTeleports = listOf(entry),
                        canTeleportNow = false,
                        rlvaTeleportBlocked = rlvaBlocked,
                        isOffline = offline,
                    )
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_navigation_world")
        val _ = composeRule.onNodeWithTag("world_teleport_history_chip").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_rlva_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_row_0").assertIsNotEnabled()

        composeRule.runOnIdle {
            rlvaBlocked = false
            offline = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_offline_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_row_0").assertIsNotEnabled()
    }

    @Test
    fun inlineTeleportHistorySubPanelShowsEmptyStateAndResetsOnSheetReopen() {
        var sheetOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (sheetOpen) {
                    ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                        RenderDefaultToolsMenu(recentTeleports = emptyList())
                    }
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_navigation_world")
        val _ = composeRule.onNodeWithTag("world_teleport_history_chip").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_tools_teleport_history_empty").assertIsDisplayed()

        // Dismiss and reopen sheet: sub-panel must reset to the main tools view.
        composeRule.runOnIdle { sheetOpen = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { sheetOpen = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_tools_bottom_sheet_content").assertExists()
        composeRule.onNodeWithTag("world_tools_teleport_history_panel").assertDoesNotExist()
    }

    @Test
    fun safetyStripShowsWhenVisualComfortOrPanicShieldActiveAndHidesWhenInactive() {
        var visualComfort by mutableStateOf(VisualComfortMode.OFF)
        var panicShield by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        visualComfortMode = visualComfort,
                        griefPanicShieldActive = panicShield,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("world_tools_section_safety").assertDoesNotExist()

        composeRule.runOnIdle { visualComfort = VisualComfortMode.COMFORT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_tools_section_safety").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_visual_comfort_chip").performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle {
            visualComfort = VisualComfortMode.OFF
            panicShield = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_tools_section_safety").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_grief_panic_shield_chip").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_grief_guard_tray_chip").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun quickToolsAndSafetyHeadersUseThemedSectionTitleAcrossTerminalAndStandardPacks() {
        RuntimeEnvironment.setQualifiers("+en")
        var activeLayout by mutableStateOf(LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = activeLayout,
            ) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        rlvaEnabled = true,
                        lovenseEnabled = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBoundsTerminal = composeRule.onNodeWithTag("world_tools_bottom_sheet_content")
            .getUnclippedBoundsInRoot()
        for ((sectionTag, expectedTitle) in listOf(
            "world_tools_quick_tools" to "QUICK TOOLS",
            "world_tools_section_safety" to "SAFETY & INTEGRATIONS",
        )) {
            val headingNode = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasText(expectedTitle) and
                    hasAnyAncestor(hasTestTag(sectionTag)),
            )
            val _ = headingNode.performScrollTo().assertIsDisplayed()
            val semanticsNode = headingNode.fetchSemanticsNode()
            val spokenTexts = semanticsNode.config.getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }
            assertEquals(listOf(expectedTitle), spokenTexts)
            assertFalse(
                "Decorative Terminal prompt must not be spoken in $sectionTag heading",
                spokenTexts.any { it.contains(">") },
            )
            val layouts = mutableListOf<TextLayoutResult>()
            val action = semanticsNode.config[SemanticsActions.GetTextLayoutResult].action
            assertTrue("Expected GetTextLayoutResult action on $sectionTag", action?.invoke(layouts) == true)
            assertTrue("Expected TextLayoutResult on $sectionTag", layouts.isNotEmpty())
            val layout = layouts.first()
            assertEquals("Terminal $sectionTag header should stay on 1 line", 1, layout.lineCount)
            assertFalse("Terminal $sectionTag header must not be ellipsized", layout.isLineEllipsized(0))
            assertFalse("Terminal $sectionTag header must not overflow height", layout.didOverflowHeight)
            assertEquals(
                "Terminal $sectionTag header must apply 1.2.sp tracking",
                LayoutPacks.TERMINAL.headerLetterSpacing.sp,
                layout.layoutInput.style.letterSpacing,
            )
            val headingBounds = headingNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Terminal $sectionTag header must not overflow sheet horizontally",
                headingBounds.right <= sheetBoundsTerminal.right + 1.dp,
            )
        }

        composeRule.runOnIdle { activeLayout = LayoutPacks.POLISHED }
        composeRule.waitForIdle()

        val sheetBoundsPolished = composeRule.onNodeWithTag("world_tools_bottom_sheet_content")
            .getUnclippedBoundsInRoot()
        for ((sectionTag, expectedTitle) in listOf(
            "world_tools_quick_tools" to "Quick Tools",
            "world_tools_section_safety" to "Safety & Integrations",
        )) {
            val headingNode = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasText(expectedTitle) and
                    hasAnyAncestor(hasTestTag(sectionTag)),
            )
            val _ = headingNode.performScrollTo().assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            val action = headingNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
            assertTrue("Expected GetTextLayoutResult action on $sectionTag", action?.invoke(layouts) == true)
            assertTrue("Expected TextLayoutResult on $sectionTag", layouts.isNotEmpty())
            val layout = layouts.first()
            assertEquals("Polished $sectionTag header should stay on 1 line", 1, layout.lineCount)
            assertFalse("Polished $sectionTag header must not be ellipsized", layout.isLineEllipsized(0))
            assertFalse("Polished $sectionTag header must not overflow height", layout.didOverflowHeight)
            assertEquals(
                "Polished $sectionTag header must apply pack headerLetterSpacing",
                LayoutPacks.POLISHED.headerLetterSpacing.sp,
                layout.layoutInput.style.letterSpacing,
            )
            val headingBounds = headingNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Polished $sectionTag header must not overflow sheet horizontally",
                headingBounds.right <= sheetBoundsPolished.right + 1.dp,
            )
        }
    }

    @Test
    fun toggleTilesExposeSwitchRoleToggleableStateAndNonColorIndicatorOnClick() {
        var pictureInPictureEnabled by mutableStateOf(false)
        var liveFaceStreaming by mutableStateOf(false)
        var miniMapVisible by mutableStateOf(false)
        var quickTouch by mutableStateOf(false)
        var lagMeterVisible by mutableStateOf(false)
        var statsVisible by mutableStateOf(false)
        var complexityXRayEnabled by mutableStateOf(false)
        var objectBudgetXRayEnabled by mutableStateOf(false)
        var diagnosticPickMode by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        developerMode = true,
                        aoEnabled = false,
                        pictureInPictureEnabled = pictureInPictureEnabled,
                        liveFaceStreaming = liveFaceStreaming,
                        miniMapVisible = miniMapVisible,
                        quickTouch = quickTouch,
                        lagMeterVisible = lagMeterVisible,
                        statsVisible = statsVisible,
                        complexityXRayEnabled = complexityXRayEnabled,
                        objectBudgetXRayEnabled = objectBudgetXRayEnabled,
                        diagnosticPickMode = diagnosticPickMode,
                        onTogglePictureInPicture = { pictureInPictureEnabled = !pictureInPictureEnabled },
                        onToggleLiveFace = { liveFaceStreaming = !liveFaceStreaming },
                        onToggleMiniMap = { miniMapVisible = !miniMapVisible },
                        onToggleQuickTouch = { quickTouch = !quickTouch },
                        onToggleLagMeter = { lagMeterVisible = !lagMeterVisible },
                        onToggleStats = { statsVisible = !statsVisible },
                        onToggleComplexityXRay = { complexityXRayEnabled = !complexityXRayEnabled },
                        onToggleObjectBudgetXRay = { objectBudgetXRayEnabled = !objectBudgetXRayEnabled },
                        onToggleDiagnosticPick = { diagnosticPickMode = !diagnosticPickMode },
                    )
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_camera_photo")
        expandCategoryAccordion("world_tools_accordion_avatar_appearance")
        expandCategoryAccordion("world_tools_accordion_navigation_world")
        expandCategoryAccordion("world_tools_accordion_diagnostics")
        expandCategoryAccordion("world_tools_accordion_more")

        val toggleTags = listOf(
            "world_pip_chip",
            "world_tools_live_face_chip",
            "world_minimap_chip",
            "world_quick_touch_chip",
            "world_lag_meter_toggle_chip",
            "world_stats_toggle_chip",
            "world_tools_complexity_xray_chip",
            "world_tools_object_budget_xray_chip",
            "world_inspect_3d_button",
        )
        assertEquals(9, toggleTags.size)

        for (tag in toggleTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            assertToggleTileSemantics(tag = tag, expectedChecked = false)
            assertActiveIndicatorVisible(chipTag = tag, expectedVisible = false)

            val _ = node.performClick()
            composeRule.waitForIdle()

            assertToggleTileSemantics(tag = tag, expectedChecked = true)
            assertActiveIndicatorVisible(chipTag = tag, expectedVisible = true)

            val _ = node.performClick()
            composeRule.waitForIdle()

            assertToggleTileSemantics(tag = tag, expectedChecked = false)
            assertActiveIndicatorVisible(chipTag = tag, expectedVisible = false)
        }

        // Grief Panic Shield in More Tools (when inactive) also exposes Switch + Off semantics.
        val _ = composeRule.onNodeWithTag("world_grief_panic_shield_chip").performScrollTo().assertIsDisplayed()
        assertToggleTileSemantics(tag = "world_grief_panic_shield_chip", expectedChecked = false)
        assertActiveIndicatorVisible(chipTag = "world_grief_panic_shield_chip", expectedVisible = false)
    }

    @Test
    fun selectableAndActionTilesExposeExpectedSemanticsAndIndicators() {
        var activeTool by mutableStateOf(ActiveWorldTool.TOOLS_MENU)
        var avatarPoseEnabled by mutableStateOf(false)
        var aoEnabled by mutableStateOf(false)
        var lslBridgeActive by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = 1.0f) {
                    RenderDefaultToolsMenu(
                        developerMode = true,
                        activeTool = activeTool,
                        avatarPoseEnabled = avatarPoseEnabled,
                        aoEnabled = aoEnabled,
                        lslBridgeActive = lslBridgeActive,
                    )
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_camera_photo")
        expandCategoryAccordion("world_tools_accordion_avatar_appearance")
        expandCategoryAccordion("world_tools_accordion_navigation_world")
        expandCategoryAccordion("world_tools_accordion_diagnostics")
        expandCategoryAccordion("world_tools_accordion_more")

        // All 9 one-shot action tiles must expose Role.Button with neither ToggleableState nor Selected.
        val actionTags = listOf(
            "world_snapshot_chip",
            "world_camera_presets_chip",
            "world_map_chip",
            "world_teleport_history_chip",
            "world_wishlist_chip",
            "world_tools_drop_pin_chip",
            "world_cache_assets_chip",
            "world_quick_snapshot_chip",
            "world_quick_map_chip",
        )
        assertEquals(9, actionTags.size)
        for (tag in actionTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            assertActionTileSemantics(tag)
            assertActiveIndicatorVisible(chipTag = tag, expectedVisible = false)
        }

        // All 21 selectable tiles start unselected.
        val activeToolSelectableChips = listOf(
            "world_quick_phototools_chip" to ActiveWorldTool.PHOTOTOOLS,
            "world_quick_places_chip" to ActiveWorldTool.PLACES,
            "world_quick_poser_chip" to ActiveWorldTool.POSER,
            "world_quick_prefs_chip" to ActiveWorldTool.QUICK_PREFS,
            "world_phototools_chip" to ActiveWorldTool.PHOTOTOOLS,
            "world_poser_chip" to ActiveWorldTool.POSER,
            "world_outfits_chip" to ActiveWorldTool.OUTFITS,
            "world_places_chip" to ActiveWorldTool.PLACES,
            "world_quick_routines_chip" to ActiveWorldTool.QUICK_PREFS,
            "world_terrain_sculpt_chip" to ActiveWorldTool.TERRAIN_SCULPT,
            "world_body_shape_chip" to ActiveWorldTool.BODY_SHAPE,
            "world_gestures_chip" to ActiveWorldTool.GESTURES,
            "world_avatar_health_chip" to ActiveWorldTool.AVATAR_HEALTH,
            "world_tools_target_picker_chip" to ActiveWorldTool.TARGET_PICKER,
            "world_tools_command_palette_chip" to ActiveWorldTool.COMMAND_PALETTE,
            "world_lsl_bridge_chip" to ActiveWorldTool.LSL_BRIDGE,
            "world_visual_comfort_chip" to ActiveWorldTool.VISUAL_COMFORT,
            "world_tools_parcel_budget_chip" to ActiveWorldTool.PARCEL_BUDGET,
            "world_animation_explorer_chip" to ActiveWorldTool.ANIMATION_EXPLORER,
            "world_script_debug_tools_chip" to ActiveWorldTool.SCRIPT_DEBUG,
        )
        val allSelectableTags = activeToolSelectableChips.map { it.first } + listOf("world_ao_chip")
        assertEquals(21, allSelectableTags.size)

        for (tag in allSelectableTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            assertSelectableTileSemantics(tag = tag, expectedSelected = false)
            assertActiveIndicatorVisible(chipTag = tag, expectedVisible = false)
        }

        // Verify each active-tool selectable tile transitions to Selected = true with checkmark indicator.
        for ((tag, tool) in activeToolSelectableChips) {
            composeRule.runOnIdle { activeTool = tool }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            assertSelectableTileSemantics(tag = tag, expectedSelected = true)
            assertActiveIndicatorVisible(chipTag = tag, expectedVisible = true)
        }

        // Verify Poser, AO, and LSL bridge state-driven selectable tiles.
        composeRule.runOnIdle {
            activeTool = ActiveWorldTool.TOOLS_MENU
            avatarPoseEnabled = true
            aoEnabled = true
            lslBridgeActive = true
        }
        composeRule.waitForIdle()
        for (tag in listOf("world_quick_poser_chip", "world_poser_chip", "world_ao_chip", "world_lsl_bridge_chip")) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            assertSelectableTileSemantics(tag = tag, expectedSelected = true)
            assertActiveIndicatorVisible(chipTag = tag, expectedVisible = true)
        }
    }

    @Test
    fun activeIndicatorDoesNotOverlapIconOrLabelAcrossFontScales() {
        var fontScale by mutableStateOf(1.0f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScrollableToolsSheetContainer(width = 411.dp, fontScale = fontScale) {
                    RenderDefaultToolsMenu(
                        developerMode = true,
                        activeTool = ActiveWorldTool.ANIMATION_EXPLORER,
                        aoEnabled = true,
                        statsVisible = true,
                        complexityXRayEnabled = true,
                    )
                }
            }
        }

        expandCategoryAccordion("world_tools_accordion_avatar_appearance")
        expandCategoryAccordion("world_tools_accordion_diagnostics")
        expandCategoryAccordion("world_tools_accordion_more")

        val activeTags = listOf(
            "world_ao_chip",
            "world_stats_toggle_chip",
            "world_tools_complexity_xray_chip",
            "world_animation_explorer_chip",
        )

        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()

            for (tag in activeTags) {
                val tileNode = composeRule.onNodeWithTag(tag)
                val _ = tileNode.performScrollTo().assertIsDisplayed()
                val _ = tileNode.assertWidthIsAtLeast(48.dp)
                val _ = tileNode.assertHeightIsAtLeast(56.dp)
                val _ = assertChipLabelWrappedWithoutTruncation("$tag@${scale}x", tileNode)

                val iconNode = composeRule.onNode(
                    hasTestTag(WORLD_TOOL_CHIP_ICON_TAG) and hasAnyAncestor(hasTestTag(tag)),
                    useUnmergedTree = true,
                )
                val indicatorNode = composeRule.onNode(
                    hasTestTag(WORLD_TOOL_CHIP_ACTIVE_INDICATOR_TAG) and hasAnyAncestor(hasTestTag(tag)),
                    useUnmergedTree = true,
                )
                val _ = iconNode.assertIsDisplayed()
                val _ = indicatorNode.assertIsDisplayed()

                val tileBounds = tileNode.getUnclippedBoundsInRoot()
                val iconBounds = iconNode.getUnclippedBoundsInRoot()
                val indicatorBounds = indicatorNode.getUnclippedBoundsInRoot()

                assertTrue(
                    "Active checkmark indicator must not overlap tile icon on $tag at ${scale}x " +
                        "(iconRight=${iconBounds.right}, indicatorLeft=${indicatorBounds.left})",
                    indicatorBounds.left >= iconBounds.right,
                )
                assertTrue(
                    "Active checkmark indicator must stay inside tile bounds on $tag at ${scale}x " +
                        "(indicator=$indicatorBounds, tile=$tileBounds)",
                    indicatorBounds.top >= tileBounds.top &&
                        indicatorBounds.bottom <= tileBounds.bottom &&
                        indicatorBounds.right <= tileBounds.right,
                )
            }
        }
    }

    private fun assertToggleTileSemantics(tag: String, expectedChecked: Boolean) {
        val config = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config
        assertEquals(
            "Toggle tile $tag must expose Role.Switch",
            Role.Switch,
            config.getOrNull(SemanticsProperties.Role),
        )
        assertEquals(
            "Toggle tile $tag must expose ToggleableState($expectedChecked)",
            ToggleableState(expectedChecked),
            config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertNull(
            "Toggle tile $tag must not expose Selected semantics",
            config.getOrNull(SemanticsProperties.Selected),
        )
        assertNull(
            "Toggle tile $tag must not attach manual StateDescription",
            config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    private fun assertSelectableTileSemantics(tag: String, expectedSelected: Boolean) {
        val config = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config
        assertEquals(
            "Selectable tile $tag must expose Role.Button",
            Role.Button,
            config.getOrNull(SemanticsProperties.Role),
        )
        assertEquals(
            "Selectable tile $tag must expose Selected=$expectedSelected",
            expectedSelected,
            config.getOrNull(SemanticsProperties.Selected),
        )
        assertNull(
            "Selectable tile $tag must not expose ToggleableState semantics",
            config.getOrNull(SemanticsProperties.ToggleableState),
        )
    }

    private fun assertActionTileSemantics(tag: String) {
        val config = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config
        assertEquals(
            "Action tile $tag must expose Role.Button",
            Role.Button,
            config.getOrNull(SemanticsProperties.Role),
        )
        assertNull(
            "Action tile $tag must not expose ToggleableState semantics",
            config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertNull(
            "Action tile $tag must not expose Selected semantics",
            config.getOrNull(SemanticsProperties.Selected),
        )
    }

    private fun assertActiveIndicatorVisible(chipTag: String, expectedVisible: Boolean) {
        val indicatorNode = composeRule.onNode(
            hasTestTag(WORLD_TOOL_CHIP_ACTIVE_INDICATOR_TAG) and hasAnyAncestor(hasTestTag(chipTag)),
            useUnmergedTree = true,
        )
        if (expectedVisible) {
            val _ = indicatorNode.assertIsDisplayed()
            val config = indicatorNode.fetchSemanticsNode().config
            assertNull(
                "Active checkmark indicator on $chipTag must be decorative (no contentDescription)",
                config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertNull(
                "Active checkmark indicator on $chipTag must not expose spoken text",
                config.getOrNull(SemanticsProperties.Text),
            )
        } else {
            indicatorNode.assertDoesNotExist()
        }
    }

    private fun expandCategoryAccordion(accordionTag: String) {
        val _ = composeRule.onNodeWithTag(accordionTag)
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
    }

    @Composable
    private fun RenderDefaultToolsMenu(
        developerMode: Boolean = false,
        activeTool: ActiveWorldTool = ActiveWorldTool.TOOLS_MENU,
        avatarPoseEnabled: Boolean = false,
        aoEnabled: Boolean = true,
        miniMapVisible: Boolean = false,
        quickTouch: Boolean = false,
        statsVisible: Boolean = false,
        lagMeterVisible: Boolean = false,
        pictureInPictureEnabled: Boolean = false,
        diagnosticPickMode: Boolean = false,
        liveFaceStreaming: Boolean = false,
        lslBridgeActive: Boolean = false,
        rlvaEnabled: Boolean = false,
        lovenseEnabled: Boolean = false,
        mcpActiveOrKilled: Boolean = false,
        visualComfortMode: VisualComfortMode = VisualComfortMode.OFF,
        griefPanicShieldActive: Boolean = false,
        recentTeleports: List<TeleportHistoryEntry> = emptyList(),
        canTeleportNow: Boolean = true,
        rlvaTeleportBlocked: Boolean = false,
        isOffline: Boolean = false,
        onSelectTool: (ActiveWorldTool) -> Unit = {},
        onCaptureSnapshot: () -> Unit = {},
        onOpenCameraPresets: () -> Unit = {},
        onOpenWorldMap: () -> Unit = {},
        onToggleMiniMap: () -> Unit = {},
        onToggleQuickTouch: () -> Unit = {},
        onTogglePictureInPicture: () -> Unit = {},
        onToggleStats: () -> Unit = {},
        onToggleLagMeter: () -> Unit = {},
        onToggleDiagnosticPick: () -> Unit = {},
        onToggleLiveFace: () -> Unit = {},
        onOpenMoreDestination: (String) -> Unit = {},
        onPanicStopLovense: () -> Unit = {},
        onTriggerMcpKillSwitch: () -> Unit = {},
        onTeleportHistoryEntry: (TeleportHistoryEntry) -> Unit = {},
        onOpenFullTeleportHistory: () -> Unit = {},
        onClose: () -> Unit = {},
        complexityXRayEnabled: Boolean = false,
        onToggleComplexityXRay: () -> Unit = {},
        objectBudgetXRayEnabled: Boolean = false,
        onToggleObjectBudgetXRay: () -> Unit = {},
    ) {
        WorldToolsMenuSheetContent(
            avatarPoseEnabled = avatarPoseEnabled,
            aoEnabled = aoEnabled,
            aoSlotShortLabel = "Stand",
            activeTool = activeTool,
            miniMapVisible = miniMapVisible,
            quickTouch = quickTouch,
            statsVisible = statsVisible,
            lagMeterVisible = lagMeterVisible,
            pictureInPictureEnabled = pictureInPictureEnabled,
            developerMode = developerMode,
            diagnosticPickMode = diagnosticPickMode,
            rlvaEnabled = rlvaEnabled,
            rlvaRestrictionsCount = if (rlvaEnabled) 2 else 0,
            lovenseEnabled = lovenseEnabled,
            lovensePanicStopped = false,
            mcpActiveOrKilled = mcpActiveOrKilled,
            recentTeleports = recentTeleports,
            canTeleportNow = canTeleportNow,
            rlvaTeleportBlocked = rlvaTeleportBlocked,
            isOffline = isOffline,
            onSelectTool = onSelectTool,
            onCaptureSnapshot = onCaptureSnapshot,
            onOpenCameraPresets = onOpenCameraPresets,
            onOpenWorldMap = onOpenWorldMap,
            onToggleMiniMap = onToggleMiniMap,
            onToggleQuickTouch = onToggleQuickTouch,
            onTogglePictureInPicture = onTogglePictureInPicture,
            onToggleStats = onToggleStats,
            onToggleLagMeter = onToggleLagMeter,
            onToggleDiagnosticPick = onToggleDiagnosticPick,
            onPanicStopLovense = onPanicStopLovense,
            onTriggerMcpKillSwitch = onTriggerMcpKillSwitch,
            onOpenMoreDestination = onOpenMoreDestination,
            onOpenAreaSearch = {},
            onOpenDiagnosticsMore = {},
            onTeleportHistoryEntry = onTeleportHistoryEntry,
            onOpenFullTeleportHistory = onOpenFullTeleportHistory,
            onClose = onClose,
            onHapticChipTap = {},
            griefPanicShieldActive = griefPanicShieldActive,
            visualComfortMode = visualComfortMode,
            liveFaceStreaming = liveFaceStreaming,
            onToggleLiveFace = onToggleLiveFace,
            lslBridgeActive = lslBridgeActive,
            complexityXRayEnabled = complexityXRayEnabled,
            onToggleComplexityXRay = onToggleComplexityXRay,
            objectBudgetXRayEnabled = objectBudgetXRayEnabled,
            onToggleObjectBudgetXRay = onToggleObjectBudgetXRay,
        )
    }
}
