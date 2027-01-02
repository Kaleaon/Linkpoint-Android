package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HUD_CHIP_ICON_TEST_TAG
import app.linkpoint.viewer.ui.components.HUD_CHIP_VISUAL_SURFACE_TEST_TAG
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HudChipScaleTokensComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun extractFontSizeSp(node: SemanticsNode): Float {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        if (action != null && action(results) && results.isNotEmpty()) {
            return results.first().layoutInput.style.fontSize.value
        }
        for (child in node.children) {
            val childSize = extractFontSizeSp(child)
            if (childSize > 0f) return childSize
        }
        return -1f
    }

    private fun visualSurfaceHeightDp(chipTag: String): Float = composeRule.onNode(
        hasTestTag(HUD_CHIP_VISUAL_SURFACE_TEST_TAG) and hasAnyAncestor(hasTestTag(chipTag)),
        useUnmergedTree = true,
    ).getUnclippedBoundsInRoot().height.value

    private fun chipIconSizeDp(chipTag: String): Float = composeRule.onNode(
        hasTestTag(HUD_CHIP_ICON_TEST_TAG) and hasAnyAncestor(hasTestTag(chipTag)),
        useUnmergedTree = true,
    ).getUnclippedBoundsInRoot().height.value

    @Test
    fun themedHudChipScalesIconTextAndVisualPillHeightWhileKeeping48DpTouchTarget() {
        var chipScale by mutableFloatStateOf(0.75f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    ThemedHudChip(
                        label = "Quick",
                        icon = LinkpointIcons.System.Sliders,
                        onClick = {},
                        scale = chipScale,
                        modifier = Modifier.testTag("labeled_chip"),
                    )
                    ThemedHudChip(
                        label = "Cam",
                        icon = LinkpointIcons.Media.Video,
                        showLabel = false,
                        onClick = {},
                        scale = chipScale,
                        modifier = Modifier.testTag("icon_only_chip"),
                    )
                }
            }
        }

        // 0.75x: outer touch target stays >= 48.dp while visual pill shrinks to ~36.dp
        val _ = composeRule.onNodeWithTag("labeled_chip").assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("icon_only_chip").assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val pillH075 = visualSurfaceHeightDp("labeled_chip")
        val iconOnlyPillH075 = visualSurfaceHeightDp("icon_only_chip")
        val labeledIcon075 = chipIconSizeDp("labeled_chip")
        val iconOnly075 = chipIconSizeDp("icon_only_chip")
        val fontSize075 = extractFontSizeSp(composeRule.onNodeWithTag("labeled_chip", useUnmergedTree = true).fetchSemanticsNode())

        assertEquals(36.0f, pillH075, 1.5f)
        assertEquals(36.0f, iconOnlyPillH075, 1.5f)
        assertEquals(12.0f, labeledIcon075, 1.0f)
        assertEquals(15.0f, iconOnly075, 1.0f)
        assertEquals(9.0f, fontSize075, 0.5f)

        // 1.00x baseline
        composeRule.runOnUiThread { chipScale = 1.00f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("labeled_chip").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val pillH100 = visualSurfaceHeightDp("labeled_chip")
        val labeledIcon100 = chipIconSizeDp("labeled_chip")
        val iconOnly100 = chipIconSizeDp("icon_only_chip")
        val fontSize100 = extractFontSizeSp(composeRule.onNodeWithTag("labeled_chip", useUnmergedTree = true).fetchSemanticsNode())

        assertEquals(48.0f, pillH100, 1.5f)
        assertEquals(16.0f, labeledIcon100, 1.0f)
        assertEquals(20.0f, iconOnly100, 1.0f)
        assertEquals(12.0f, fontSize100, 0.5f)

        // 1.40x enlarged
        composeRule.runOnUiThread { chipScale = 1.40f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("labeled_chip").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(66.dp)
        val pillH140 = visualSurfaceHeightDp("labeled_chip")
        val labeledIcon140 = chipIconSizeDp("labeled_chip")
        val iconOnly140 = chipIconSizeDp("icon_only_chip")
        val fontSize140 = extractFontSizeSp(composeRule.onNodeWithTag("labeled_chip", useUnmergedTree = true).fetchSemanticsNode())

        assertEquals(67.2f, pillH140, 1.5f)
        assertEquals(22.4f, labeledIcon140, 1.0f)
        assertEquals(28.0f, iconOnly140, 1.0f)
        assertEquals(16.8f, fontSize140, 0.5f)

        assertTrue(pillH075 < pillH100 && pillH100 < pillH140)
        assertTrue(labeledIcon075 < labeledIcon100 && labeledIcon100 < labeledIcon140)
        assertTrue(iconOnly075 < iconOnly100 && iconOnly100 < iconOnly140)
        assertTrue(fontSize075 < fontSize100 && fontSize100 < fontSize140)
    }

    @Test
    fun themedHudChipHonorsTerminalMinMetadataLegibilityFloorAt075x() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                ThemedHudChip(
                    label = "Tools",
                    icon = LinkpointIcons.Nav.TilesGrid,
                    onClick = {},
                    scale = 0.75f,
                    modifier = Modifier.testTag("terminal_chip"),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("terminal_chip").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val fontSizeSp = extractFontSizeSp(composeRule.onNodeWithTag("terminal_chip", useUnmergedTree = true).fetchSemanticsNode())
        assertTrue(
            "Terminal pack minMetadataDp=12 floor must keep label >= 12.sp at 0.75x (actual=$fontSizeSp)",
            fontSizeSp >= 12.0f - 0.1f,
        )
    }

    @Test
    fun topEssentialsForwardsTopEssentialsScaleToChildChips() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalLayout = host.hudOverlayLayoutSettings.value
        try {
            host.hudOverlayLayoutSettings.value = originalLayout.copy(topEssentialsScale = 0.75f)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                    Box(modifier = Modifier.width(1024.dp)) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                        )
                    }
                }
            }

            val topTags = listOf(
                DefaultTopEssentialsChip.SOUND.testTag,
                "world_quick_prefs_chip",
                "world_tools_menu_chip",
            )
            val compactPillHeights = topTags.associateWith { tag ->
                val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                visualSurfaceHeightDp(tag)
            }
            val compactFontSizes = topTags.associateWith { tag ->
                extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
            }

            composeRule.runOnUiThread {
                host.hudOverlayLayoutSettings.value = originalLayout.copy(topEssentialsScale = 1.40f)
            }
            composeRule.waitForIdle()

            for (tag in topTags) {
                val largePillH = visualSurfaceHeightDp(tag)
                val largeFont = extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
                assertTrue("$tag visual pill height must grow ($largePillH > ${compactPillHeights.getValue(tag)})", largePillH > compactPillHeights.getValue(tag) + 20f)
                assertTrue("$tag font size must grow ($largeFont > ${compactFontSizes.getValue(tag)})", largeFont > compactFontSizes.getValue(tag) + 5f)
            }
        } finally {
            host.hudOverlayLayoutSettings.value = originalLayout
        }
    }

    @Test
    fun actionClusterForwardsActionClusterScaleToChildChips() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeRenderer = FakeWorldRenderEngine()
        var actionScale by mutableFloatStateOf(0.75f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val actionChipMinHeight = computeScaledTouchTargetDp(scale = actionScale)
                val actionSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = actionScale)
                val up = remember { MutableInteractionSource() }
                val down = remember { MutableInteractionSource() }
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldCamFlyActionCluster(
                        host = app.host,
                        renderer = fakeRenderer,
                        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
                        extraHudPadH = 0.dp,
                        trailingDrawerClearance = 0.dp,
                        hudBottomClearance = 0.dp,
                        chatMiniFeedExpanded = false,
                        displayedHud = 101L,
                        rlvaCanShowHud = true,
                        hudPanExpanded = false,
                        onHudPanExpandedChange = {},
                        hudEditLayoutMode = false,
                        onHudEditLayoutModeChange = {},
                        onHudScalePercentChange = {},
                        isNarrowActionStack = false,
                        actionChipMinHeight = actionChipMinHeight,
                        actionSpacing = actionSpacing,
                        actionClusterScale = actionScale,
                        isSeated = false,
                        isFlying = false,
                        isConnected = true,
                        isGroundSitting = false,
                        parcelAllowsFly = true,
                        rlvaCanFly = true,
                        rlvaCanSitGround = true,
                        rlvaCanUnsit = true,
                        hapticsEnabled = false,
                        scriptControls = ScriptControlState(),
                        upInteraction = up,
                        downInteraction = down,
                        onPulseVerticalStep = {},
                        onCancelVerticalStep = {},
                        camMode = CameraMode.ORBIT,
                        touchFirePressed = false,
                        onTouchFirePressedChange = {},
                        camControlsExpanded = false,
                        onToggleCameraControls = {},
                        isCameraDecoupled = false,
                        localHoverHeight = 0f,
                        visibleHudIds = listOf(101L),
                        wornHuds = listOf(HudOption(localId = 101L, pointId = 35, label = "HUD", pointName = "Center")),
                        detachedSessionHuds = emptyList(),
                        onOpenHudMenu = {},
                        onSizeChanged = { _, _ -> },
                        toolbarLayout = HudToolbarLayoutSettings(
                            bottomButtons = HudToolbarActionIds.DEFAULT_BOTTOM_BUTTONS + HudToolbarActionIds.SHORTCUT_INVENTORY,
                        ),
                    )
                }
            }
        }

        val actionTags = listOf(
            "world_cam_controls_toggle",
            "world_fly_chip",
            "world_hud_button",
            "world_toolbar_bottom_${HudToolbarActionIds.SHORTCUT_INVENTORY}",
        )
        val compactPillHeights = actionTags.associateWith { tag ->
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            visualSurfaceHeightDp(tag)
        }
        val compactFonts = actionTags.associateWith { tag ->
            extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
        }

        composeRule.runOnUiThread { actionScale = 1.40f }
        composeRule.waitForIdle()

        for (tag in actionTags) {
            val largePillH = visualSurfaceHeightDp(tag)
            val largeFont = extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
            assertTrue("$tag visual pill height must grow ($largePillH > ${compactPillHeights.getValue(tag)})", largePillH > compactPillHeights.getValue(tag) + 20f)
            assertTrue("$tag font size must grow ($largeFont > ${compactFonts.getValue(tag)})", largeFont > compactFonts.getValue(tag) + 5f)
        }
    }

    @Test
    fun sideToolbarDockRailForwardsSideToolbarScaleToChildChips() {
        var sideScale by mutableFloatStateOf(0.75f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldHudSideToolbarDockRail(
                    edge = HudToolbarDockEdge.LEFT,
                    buttonIds = listOf(HudToolbarActionIds.SHORTCUT_INVENTORY, HudToolbarActionIds.SHORTCUT_WORLD_MAP),
                    displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                    activeIndicators = HudToolbarActiveIndicators(),
                    enabled = true,
                    recessed = false,
                    maxRailHeightDp = 420.dp,
                    maxRailWidthDp = 220.dp,
                    onDispatchAction = {},
                    onRemoveButton = {},
                    onOpenToolbarButtons = {},
                    onSelectDisplayMode = {},
                    sideToolbarScale = sideScale,
                )
            }
        }

        val railTags = listOf(
            "world_toolbar_left_${HudToolbarActionIds.SHORTCUT_INVENTORY}",
            "world_toolbar_left_${HudToolbarActionIds.SHORTCUT_WORLD_MAP}",
        )
        val compactPillHeights = railTags.associateWith { tag ->
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            visualSurfaceHeightDp(tag)
        }
        val compactIcons = railTags.associateWith { tag -> chipIconSizeDp(tag) }
        val compactFonts = railTags.associateWith { tag ->
            extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
        }

        composeRule.runOnUiThread { sideScale = 1.40f }
        composeRule.waitForIdle()

        for (tag in railTags) {
            val largePillH = visualSurfaceHeightDp(tag)
            val largeIcon = chipIconSizeDp(tag)
            val largeFont = extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
            assertTrue("$tag visual pill height must grow ($largePillH > ${compactPillHeights.getValue(tag)})", largePillH > compactPillHeights.getValue(tag) + 20f)
            assertTrue("$tag icon size must grow ($largeIcon > ${compactIcons.getValue(tag)})", largeIcon > compactIcons.getValue(tag) + 8f)
            assertTrue("$tag font size must grow ($largeFont > ${compactFonts.getValue(tag)})", largeFont > compactFonts.getValue(tag) + 5f)
        }
        val railBounds = composeRule.onNodeWithTag("world_toolbar_rail_left").getUnclippedBoundsInRoot()
        assertTrue("Side toolbar rail width must stay bounded (actual=${railBounds.width})", railBounds.width <= 220.dp + 1.dp)
    }

    private fun assertChipsScaleAcrossRange(
        chips: List<Pair<String, Boolean>>,
        setScale: (Float) -> Unit,
        activeConfirmationTags: Set<String> = emptySet(),
    ) {
        composeRule.runOnUiThread { setScale(0.75f) }
        composeRule.waitForIdle()
        val pill075 = mutableMapOf<String, Float>()
        val icon075 = mutableMapOf<String, Float>()
        val font075 = mutableMapOf<String, Float>()
        for ((tag, hasIcon) in chips) {
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            pill075[tag] = visualSurfaceHeightDp(tag)
            font075[tag] = extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
            assertEquals("$tag pill height at 0.75x", 36.0f, pill075.getValue(tag), 2.0f)
            if (hasIcon) {
                icon075[tag] = chipIconSizeDp(tag)
                val expected075 = if (tag in activeConfirmationTags) 10.5f else 12.0f
                assertEquals("$tag icon size at 0.75x", expected075, icon075.getValue(tag), 1.0f)
            }
        }

        composeRule.runOnUiThread { setScale(1.00f) }
        composeRule.waitForIdle()
        val pill100 = mutableMapOf<String, Float>()
        val icon100 = mutableMapOf<String, Float>()
        val font100 = mutableMapOf<String, Float>()
        for ((tag, hasIcon) in chips) {
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            pill100[tag] = visualSurfaceHeightDp(tag)
            font100[tag] = extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
            assertEquals("$tag pill height at 1.00x", 48.0f, pill100.getValue(tag), 2.0f)
            if (hasIcon) {
                icon100[tag] = chipIconSizeDp(tag)
                val expected100 = if (tag in activeConfirmationTags) 14.0f else 16.0f
                assertEquals("$tag icon size at 1.00x", expected100, icon100.getValue(tag), 1.0f)
            }
        }

        composeRule.runOnUiThread { setScale(1.40f) }
        composeRule.waitForIdle()
        for ((tag, hasIcon) in chips) {
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(66.dp)
            val pill140 = visualSurfaceHeightDp(tag)
            val font140 = extractFontSizeSp(composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
            assertEquals("$tag pill height at 1.40x", 67.2f, pill140, 2.0f)
            assertTrue("$tag pill height must strictly increase", pill075.getValue(tag) < pill100.getValue(tag) && pill100.getValue(tag) < pill140)
            assertTrue("$tag font size must strictly increase", font075.getValue(tag) < font100.getValue(tag) && font100.getValue(tag) < font140)
            if (hasIcon) {
                val icon140 = chipIconSizeDp(tag)
                val expected140 = if (tag in activeConfirmationTags) 19.6f else 22.4f
                assertEquals("$tag icon size at 1.40x", expected140, icon140, 1.0f)
                assertTrue("$tag icon size must strictly increase", icon075.getValue(tag) < icon100.getValue(tag) && icon100.getValue(tag) < icon140)
            }
        }
    }

    @Test
    fun desktopCameraHudTaskbarToggleScalesChipAcrossRange() {
        var hudScale by mutableFloatStateOf(0.75f)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DesktopCameraHudTaskbarToggle(
                    visible = false,
                    onToggle = {},
                    hudScale = hudScale,
                )
            }
        }
        assertChipsScaleAcrossRange(
            chips = listOf("desktop_taskbar_cam_hud_toggle" to true),
            setScale = { hudScale = it },
        )
    }

    @Test
    fun worldHudRestoreControlsScalesChipAcrossRange() {
        var hudScale by mutableFloatStateOf(0.75f)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val focusRequester = remember { FocusRequester() }
                Row {
                    WorldHudRestoreControls(
                        quickPrefsOpen = false,
                        quickPrefsTriggerFocusRequester = focusRequester,
                        onToggleQuickPrefs = {},
                        onRestoreAllHud = {},
                        scale = hudScale,
                    )
                }
            }
        }
        assertChipsScaleAcrossRange(
            chips = listOf("world_hud_restore_chip" to true),
            setScale = { hudScale = it },
        )
    }

    @Test
    fun mcpHudKillSwitchChipScalesChipAcrossRange() {
        var hudScale by mutableFloatStateOf(0.75f)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                McpHudKillSwitchChip(
                    killSwitchEngaged = false,
                    pendingCount = 2,
                    onKillSwitch = {},
                    onOpenCenter = {},
                    scale = hudScale,
                )
            }
        }
        assertChipsScaleAcrossRange(
            chips = listOf("world_mcp_kill_switch_chip" to true),
            setScale = { hudScale = it },
        )
    }

    @Test
    fun minimapBottomControlsScalesChipsAcrossRange() {
        var minimapScale by mutableFloatStateOf(0.75f)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.width(320.dp)) {
                    MinimapBottomControls(
                        state = MiniMapState(visible = true, panOffsetX = 12f),
                        stackBottomControls = false,
                        onRecenter = {},
                        onCycleZoom = {},
                        onToggleRotate = {},
                        minimapScale = minimapScale,
                    )
                }
            }
        }
        assertChipsScaleAcrossRange(
            chips = listOf(
                "minimap_recenter_button" to true,
                "minimap_zoom_button" to false,
                "minimap_rotate_button" to true,
            ),
            setScale = { minimapScale = it },
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun worldTouchCockpitContextualBannerScalesChipsAcrossRange() {
        var hudScale by mutableFloatStateOf(0.75f)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val cameraRig = remember { CameraRig() }
                Box(modifier = Modifier.size(width = 720.dp, height = 960.dp)) {
                    WorldTouchCockpit(
                        presentationState = ExternalPresentationState(theaterModeEnabled = true),
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = {},
                        onExitTheaterMode = {},
                        chatContent = {},
                        radarContent = {},
                        inventoryContent = {},
                        phototoolsContent = {},
                        driveState = TouchCockpitDriveState(
                            isConnected = true,
                            camMode = CameraMode.MOUSELOOK,
                            scriptControls = ScriptControlState(capturedMask = 1L),
                        ),
                        hudScale = hudScale,
                    )
                }
            }
        }
        assertChipsScaleAcrossRange(
            chips = listOf(
                "world_touch_cockpit_exit_mouselook_button" to true,
                "world_touch_cockpit_release_keys_chip" to true,
            ),
            setScale = { hudScale = it },
        )
    }

    @Test
    fun decoupledCameraResetPillScalesChipAcrossRange() {
        var hudScale by mutableFloatStateOf(0.75f)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DecoupledCameraResetPill(
                    camMode = CameraMode.FREE_PAN,
                    focusTarget = null,
                    onReset = {},
                    hudScale = hudScale,
                )
            }
        }
        assertChipsScaleAcrossRange(
            chips = listOf("world_cam_reset_pill" to true),
            setScale = { hudScale = it },
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun viewportGizmoOverlayScalesModeBarChipsAcrossRange() {
        var hudScale by mutableFloatStateOf(0.75f)
        val gizmoState = MutableStateFlow(ProjectedGizmoState(active = true))
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 960.dp, height = 640.dp)) {
                    ViewportGizmoOverlay(
                        stateFlow = gizmoState,
                        visible = true,
                        onModeChange = {},
                        onCoordFrameToggle = {},
                        onSnapToggle = {},
                        hudScale = hudScale,
                    )
                }
            }
        }
        assertChipsScaleAcrossRange(
            chips = listOf(
                "gizmo_mode_translate" to true,
                "gizmo_mode_rotate" to true,
                "gizmo_frame_toggle" to true,
                "gizmo_snap_toggle" to true,
            ),
            setScale = { hudScale = it },
            activeConfirmationTags = setOf("gizmo_mode_translate"),
        )
    }
}
