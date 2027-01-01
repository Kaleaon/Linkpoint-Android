package app.linkpoint.viewer.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.window.layout.FoldingFeature
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral and contrast tests for the measured 3D HUD slot coordinator,
 * mutually exclusive transient overlay state, Back dismissal order, and unified [ThemedHudSurface]
 * contrast across all 17 layout packs. Rendered Compose overlay tags and 48dp touch targets are
 * verified in [WorldHudOverlaysComposeRobolectricTest].
 */
class WorldHudCoordinatorTest {

    @Test
    fun computeHudTopClearancePreventsOverlapAcrossAllTopStackHeights() {
        // Before first layout pass (0dp measured), clearance still clears the 58dp top-end controls + 8dp gutter.
        assertEquals(66.dp, computeHudTopClearance(0.dp))

        // Compact essentials row only (48dp chips + 8dp top padding = 56dp): clears 58dp top-end bar + 8dp gutter.
        val essentialsOnlyBottom = 56.dp
        val essentialsClearance = computeHudTopClearance(essentialsOnlyBottom)
        assertTrue(
            "Drawer top ($essentialsClearance) must clear essentials bar ($essentialsOnlyBottom) by >= 8dp",
            essentialsClearance >= essentialsOnlyBottom + HUD_SLOT_VERTICAL_GUTTER,
        )

        // Performance monitor (116dp) + 6dp gap + essentials row (48dp) + 8dp top padding = 178dp on a 360x780 phone.
        val perfStackBottom = 178.dp
        val perfClearance = computeHudTopClearance(perfStackBottom)
        assertEquals(186.dp, perfClearance)
        assertTrue("Zero overlap with performance monitor stack", perfClearance >= perfStackBottom + 8.dp)

        // Performance monitor + render fallback banner (82dp) + gaps + essentials row = 266dp.
        val perfAndFallbackBottom = 266.dp
        val perfAndFallbackClearance = computeHudTopClearance(perfAndFallbackBottom)
        assertEquals(274.dp, perfAndFallbackClearance)
        assertTrue("Zero overlap with performance + fallback banner stack", perfAndFallbackClearance >= perfAndFallbackBottom + 8.dp)
    }

    @Test
    fun expandingCameraControlsClosesOpenToolDrawerAndPickSheet() {
        val withDrawer = WorldHudOverlayState().openTool(ActiveWorldTool.QUICK_PREFS)
        assertEquals(ActiveWorldTool.QUICK_PREFS, withDrawer.activeTool)
        assertFalse(withDrawer.camControlsExpanded)

        val camExpanded = withDrawer.setCameraControlsExpanded(true)
        assertTrue("Camera controls must expand", camExpanded.camControlsExpanded)
        assertEquals("Expanding camera controls must close open tool drawer", ActiveWorldTool.NONE, camExpanded.activeTool)
        assertFalse("Expanding camera controls must clear pick sheet", camExpanded.hasSelectedPick)
        assertTrue("Expanded camera controls must count toward anyTransientOverlayOpen", camExpanded.anyTransientOverlayOpen)

        val withPick = WorldHudOverlayState().openPick()
        assertTrue(withPick.hasSelectedPick)
        val camFromPick = withPick.setCameraControlsExpanded(true)
        assertTrue(camFromPick.camControlsExpanded)
        assertFalse("Expanding camera controls must close pick sheet", camFromPick.hasSelectedPick)
    }

    @Test
    fun openingToolDrawerOrPickCollapsesCameraControlsAndHoverPopover() {
        val camAndHover = WorldHudOverlayState()
            .setCameraControlsExpanded(true)
            .copy(showHoverPopover = true)
        assertTrue(camAndHover.camControlsExpanded)
        assertTrue(camAndHover.showHoverPopover)

        for (tool in ActiveWorldTool.entries.filter { it != ActiveWorldTool.NONE }) {
            val afterTool = camAndHover.openTool(tool)
            assertEquals(tool, afterTool.activeTool)
            assertFalse("Opening $tool must collapse camera controls", afterTool.camControlsExpanded)
            assertFalse("Opening $tool must collapse hover popover", afterTool.showHoverPopover)
            assertFalse("Opening $tool must clear selectedPick", afterTool.hasSelectedPick)
        }

        val afterPick = camAndHover.openPick()
        assertTrue(afterPick.hasSelectedPick)
        assertEquals(ActiveWorldTool.NONE, afterPick.activeTool)
        assertFalse("Opening pick sheet must collapse camera controls", afterPick.camControlsExpanded)
        assertFalse("Opening pick sheet must collapse hover popover", afterPick.showHoverPopover)
    }

    @Test
    fun themedHudSurfaceMaintainsWcagAaContrastAcrossAllPalettesAnd17LayoutPacks() {
        val typo = Typography()
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)

                // Default pack surface
                val (fg, bg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                )
                val defaultRatio = ColorContrast.contrastRatio(fg, bg)
                assertTrue(
                    "${palette.key}x${pack.key} default ThemedHudSurface contrast $defaultRatio < 4.5",
                    defaultRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                // Semantic warning/autopilot override (tertiaryContainer)
                val (warnFg, warnBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.tertiary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    containerColorOverride = cs.tertiaryContainer,
                    contentColorOverride = cs.onTertiaryContainer,
                )
                val warnRatio = ColorContrast.contrastRatio(warnFg, warnBg)
                assertTrue(
                    "${palette.key}x${pack.key} tertiaryContainer ThemedHudSurface contrast $warnRatio < 4.5",
                    warnRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                // Semantic error override (errorContainer)
                val (errFg, errBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.error,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    containerColorOverride = cs.errorContainer,
                    contentColorOverride = cs.onErrorContainer,
                )
                val errRatio = ColorContrast.contrastRatio(errFg, errBg)
                assertTrue(
                    "${palette.key}x${pack.key} errorContainer ThemedHudSurface contrast $errRatio < 4.5",
                    errRatio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun topCenterBannerQueuePrioritizesModeAndSafetyBannersAndComputesMinimapClearance() {
        assertEquals(
            TopCenterBannerKind.HUD_ADJUST,
            WorldHudBannerQueue.selectHighestPriority(
                hudAdjustActive = true,
                mcpApprovalPending = true,
                autopilotActive = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.MCP_APPROVAL,
            WorldHudBannerQueue.selectHighestPriority(
                mcpApprovalPending = true,
                lovenseConsentPending = true,
                autopilotActive = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.AUTOPILOT,
            WorldHudBannerQueue.selectHighestPriority(
                autopilotActive = true,
                captureStatusVisible = true,
                cameraDecoupled = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.CAPTURE_STATUS,
            WorldHudBannerQueue.selectHighestPriority(
                captureStatusVisible = true,
                cameraDecoupled = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.CAMERA_RESET,
            WorldHudBannerQueue.selectHighestPriority(
                cameraDecoupled = true,
            ),
        )

        val baseClearance = computeHudTopClearance(56.dp)
        val minimapNoBanner = computeMinimapTopClearance(
            hudTopClearance = baseClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
        )
        val minimapWithBanner = computeMinimapTopClearance(
            hudTopClearance = baseClearance,
            measuredBannerHeight = 64.dp,
            isCompactPhone = true,
            bannerActive = true,
        )
        assertEquals(baseClearance, minimapNoBanner)
        assertTrue(
            "Minimap top clearance with active banner ($minimapWithBanner) must clear banner height + gutter",
            minimapWithBanner >= baseClearance + 64.dp + HUD_SLOT_VERTICAL_GUTTER,
        )
    }

    @Test
    fun topBannerAndMinimapSlotsHaveZeroOverlapAcrossCompactPhoneViewports() {
        val viewports = listOf(360f to 780f, 390f to 844f, 412f to 915f)
        val mcpCases = listOf(
            Triple(false, 0f, "MCP off"),
            Triple(true, 112f, "MCP running (Kill MCP)"),
            Triple(true, 124f, "MCP halted (MCP Halted)"),
        )
        val bannerCases = listOf(
            Triple(false, 0f, "No banner"),
            Triple(true, 56f, "Autopilot strip"),
            Triple(true, 180f, "MCP approval card"),
        )

        for ((width, _) in viewports) {
            for ((mcpVisible, mcpWidth, mcpLabel) in mcpCases) {
                for ((bannerActive, bannerHeight, bannerLabel) in bannerCases) {
                    val geom = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = width,
                        zenMode = false,
                        mcpKillSwitchVisible = mcpVisible,
                        mcpKillSwitchWidthDp = mcpWidth,
                        bannerActive = bannerActive,
                        bannerHeightDp = bannerHeight,
                        minimapVisible = true,
                    )
                    val topStart = requireNotNull(geom.topStartBounds)
                    val minimap = requireNotNull(geom.minimapBounds)

                    assertFalse(
                        "Top-start must not overlap top-end at ${width}dp ($mcpLabel)",
                        topStart.overlaps(geom.topEndBounds),
                    )
                    assertTrue(
                        "Top-start must leave >= 8dp gap before top-end at ${width}dp ($mcpLabel), got ${topStart.horizontalGapTo(geom.topEndBounds)}",
                        topStart.horizontalGapTo(geom.topEndBounds) >= 8f,
                    )
                    assertEquals(
                        "Compact phone minimap (< 420dp) must be 168dp wide at ${width}dp",
                        168f,
                        minimap.width,
                        1e-3f,
                    )
                    assertFalse(
                        "Minimap must not overlap top-end at ${width}dp",
                        minimap.overlaps(geom.topEndBounds),
                    )
                    assertFalse(
                        "Minimap must not overlap top-start at ${width}dp",
                        minimap.overlaps(topStart),
                    )

                    val banner = geom.bannerBounds
                    if (banner != null) {
                        assertFalse(
                            "Banner ($bannerLabel) must not overlap top-start at ${width}dp",
                            banner.overlaps(topStart),
                        )
                        assertFalse(
                            "Banner ($bannerLabel) must not overlap top-end at ${width}dp",
                            banner.overlaps(geom.topEndBounds),
                        )
                        assertFalse(
                            "Minimap must not overlap $bannerLabel at ${width}dp",
                            minimap.overlaps(banner),
                        )
                        assertTrue(
                            "Minimap must sit >= 8dp below $bannerLabel at ${width}dp, got ${banner.verticalGapTo(minimap)}",
                            banner.verticalGapTo(minimap) >= 8f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun bottomThumbZoneSlotsHaveZeroOverlapAcrossPlacementsControlStylesAndSeatedHudStates() {
        val viewports = listOf(360f to 780f, 390f to 844f, 412f to 915f)
        for ((width, height) in viewports) {
            for (placement in ThumbstickPlacement.entries) {
                for (useDpad in listOf(false, true)) {
                    for (isSeated in listOf(false, true)) {
                        val groundSitStates = if (isSeated) listOf(false, true) else listOf(false)
                        for (isGroundSitting in groundSitStates) {
                            for (hasWornHud in listOf(false, true)) {
                                val geom = WorldHudSlotLayout.solveBottomSlots(
                                    viewportWidthDp = width,
                                    viewportHeightDp = height,
                                    placement = placement,
                                    useDpad = useDpad,
                                    movementPadRevealed = true,
                                    isSeated = isSeated,
                                    isGroundSitting = isGroundSitting,
                                    hasWornHud = hasWornHud,
                                    hudAdjustActive = false,
                                    chatBarVisible = true,
                                )
                                val label = "${width.toInt()}x${height.toInt()} $placement dpad=$useDpad seated=$isSeated groundSit=$isGroundSitting hud=$hasWornHud"
                                assertTrue("Compact action rows expected at $label", geom.compactActionRows)
                                assertFalse(
                                    "Movement pad must not overlap opposing action cluster ($label)",
                                    geom.movementPadBounds.overlaps(geom.actionClusterBounds),
                                )
                                val chatBar = requireNotNull(geom.chatBarBounds)
                                assertFalse(
                                    "Movement pad must not overlap chat bar ($label)",
                                    geom.movementPadBounds.overlaps(chatBar),
                                )
                                assertFalse(
                                    "Action cluster must not overlap chat bar ($label)",
                                    geom.actionClusterBounds.overlaps(chatBar),
                                )
                                if (isSeated) {
                                    val stand = requireNotNull(geom.standButtonBounds)
                                    assertFalse(
                                        "Seated Stand button must not overlap movement pad ($label)",
                                        stand.overlaps(geom.movementPadBounds),
                                    )
                                    assertFalse(
                                        "Seated Stand button must not overlap opposing action cluster ($label)",
                                        stand.overlaps(geom.actionClusterBounds),
                                    )
                                    assertFalse(
                                        "Seated Stand button must not overlap chat bar ($label)",
                                        stand.overlaps(chatBar),
                                    )
                                    assertTrue(
                                        "Seated Stand button must sit >= 8dp above movement pad ($label)",
                                        stand.verticalGapTo(geom.movementPadBounds) >= 8f,
                                    )
                                    assertTrue(
                                        "Seated Stand button must sit >= 8dp above action cluster ($label)",
                                        stand.verticalGapTo(geom.actionClusterBounds) >= 8f,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun solveBottomSlotsIncludesSitChipBoundsWhileSeatedOnObjectAndHidesWhenGroundSitting() {
        // Narrow phone (390x844dp): seated on an object shows [Sit] row above [Cam] row; ground-sitting hides [Sit].
        val narrowObjectSeat = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
        )
        val narrowGroundSit = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
            isSeated = true,
            isGroundSitting = true,
            isFlying = false,
            hasWornHud = false,
        )
        assertTrue(
            "Narrow action cluster height must include the Sit chip row while seated on an object",
            narrowObjectSeat.actionClusterBounds.height > narrowGroundSit.actionClusterBounds.height,
        )
        val narrowStand = requireNotNull(narrowObjectSeat.standButtonBounds)
        assertFalse(
            "Stand button must not overlap narrow action cluster when Sit chip is shown",
            narrowStand.overlaps(narrowObjectSeat.actionClusterBounds),
        )

        // Wide viewport (600x800dp): seated on an object includes Sit chip width alongside Cam/HUD; ground-sitting hides Sit.
        val wideObjectSeat = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = true,
        )
        val wideGroundSit = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            isSeated = true,
            isGroundSitting = true,
            isFlying = false,
            hasWornHud = true,
        )
        assertTrue(
            "Wide action cluster width must include Sit chip while seated on an object",
            wideObjectSeat.actionClusterBounds.width > wideGroundSit.actionClusterBounds.width,
        )
    }

    @Test
    fun compactSlotClearanceHelpersRespondDynamicallyToMeasuredDimensions() {
        val narrowEndPad = computeHudTopStartEndPadding(measuredTopEndWidth = 56.dp)
        val wideEndPad = computeHudTopStartEndPadding(measuredTopEndWidth = 180.dp)
        assertTrue(
            "Top-start end padding must grow when top-end controls widen ($wideEndPad > $narrowEndPad)",
            wideEndPad > narrowEndPad,
        )

        val standLow = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 72.dp,
            measuredMovementPadHeight = 104.dp,
            measuredActionClusterHeight = 104.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
        )
        val standTall = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 72.dp,
            measuredMovementPadHeight = 160.dp,
            measuredActionClusterHeight = 120.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
        )
        assertTrue(
            "Seated Stand band padding must rise above taller movement pad ($standTall > $standLow)",
            standTall > standLow,
        )
    }

    @Test
    fun twoDimensionalViewportBudgetsPreventOverlapsAcross360x640_390x844_And720x360() {
        val viewports = listOf(
            360f to 640f,
            390f to 844f,
            720f to 360f,
        )
        for ((width, height) in viewports) {
            for (placement in ThumbstickPlacement.entries) {
                for (bannerActive in listOf(false, true)) {
                    val bottom = WorldHudSlotLayout.solveBottomSlots(
                        viewportWidthDp = width,
                        viewportHeightDp = height,
                        placement = placement,
                        useDpad = false,
                        movementPadRevealed = true,
                        isSeated = false,
                        hasWornHud = false,
                        chatBarVisible = true,
                    )
                    val rightBottomTop = if (WorldHudSlotLayout.resolve(placement).camFlyHorizontalAlignment == androidx.compose.ui.Alignment.End) {
                        bottom.actionClusterBounds.top
                    } else {
                        bottom.movementPadBounds.top
                    }
                    val top = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = width,
                        viewportHeightDp = height,
                        zenMode = false,
                        mcpKillSwitchVisible = true,
                        mcpKillSwitchWidthDp = 112f,
                        bannerActive = bannerActive,
                        bannerHeightDp = 56f,
                        minimapVisible = true,
                        bottomReservedHeightDp = (height - rightBottomTop).coerceAtLeast(0f),
                    )
                    val label = "${width.toInt()}x${height.toInt()} $placement banner=$bannerActive"
                    val topStart = requireNotNull(top.topStartBounds)
                    val minimap = requireNotNull(top.minimapBounds)
                    val chatBar = requireNotNull(bottom.chatBarBounds)

                    assertFalse("Top-start must not overlap top-end ($label)", topStart.overlaps(top.topEndBounds))
                    assertFalse("Minimap must not overlap top-start ($label)", minimap.overlaps(topStart))
                    assertFalse("Minimap must not overlap top-end ($label)", minimap.overlaps(top.topEndBounds))
                    assertFalse("Minimap must not overlap movement pad ($label)", minimap.overlaps(bottom.movementPadBounds))
                    assertFalse("Minimap must not overlap action cluster ($label)", minimap.overlaps(bottom.actionClusterBounds))
                    assertFalse("Minimap must not overlap chat bar ($label)", minimap.overlaps(chatBar))
                    assertFalse("Movement pad must not overlap action cluster ($label)", bottom.movementPadBounds.overlaps(bottom.actionClusterBounds))
                    assertFalse("Movement pad must not overlap chat bar ($label)", bottom.movementPadBounds.overlaps(chatBar))
                    assertFalse("Action cluster must not overlap chat bar ($label)", bottom.actionClusterBounds.overlaps(chatBar))

                    val banner = top.bannerBounds
                    if (banner != null) {
                        assertFalse("Banner must not overlap top-start ($label)", banner.overlaps(topStart))
                        assertFalse("Banner must not overlap top-end ($label)", banner.overlaps(top.topEndBounds))
                        assertFalse("Banner must not overlap minimap ($label)", banner.overlaps(minimap))
                        assertFalse("Banner must not overlap movement pad ($label)", banner.overlaps(bottom.movementPadBounds))
                        assertFalse("Banner must not overlap action cluster ($label)", banner.overlaps(bottom.actionClusterBounds))
                    }

                    if (height < HUD_SHORT_VIEWPORT_MAX_HEIGHT.value) {
                        assertEquals(
                            "Short-height viewport ($label) must scale joystick down to 88dp",
                            HUD_SHORT_JOYSTICK_DIAMETER.value,
                            bottom.joystickDiameterDp,
                            1e-3f,
                        )
                        assertTrue(
                            "720x360dp landscape viewport ($label) must collapse minimap to compact 48dp pill",
                            top.minimapCollapsedToPill && minimap.height == HUD_MINIMAP_COLLAPSED_PILL_HEIGHT.value,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun shortViewportMinimapCapsCanvasHeightBeforeCollapsingToPill() {
        // Normal (124dp chrome): 240dp open vertical gap -> caps canvas to 240 - 124 = 116dp without collapsing.
        val capped = computeMinimapBudget(viewportWidthDp = 720.dp, availableHeightDp = 240.dp)
        assertFalse("240dp gap should cap minimap canvas rather than collapsing", capped.collapsedToPill)
        assertEquals(116.dp, capped.canvasSizeDp)
        assertEquals(240.dp, capped.totalHeightDp)

        // Normal (124dp chrome): tight gap below min canvas + chrome (88 + 124 = 212dp) -> collapses to 48dp pill.
        val collapsed = computeMinimapBudget(viewportWidthDp = 720.dp, availableHeightDp = 200.dp)
        assertTrue("200dp gap must collapse normal minimap to compact pill", collapsed.collapsedToPill)
        assertEquals(HUD_MINIMAP_COLLAPSED_PILL_HEIGHT, collapsed.totalHeightDp)

        // Panned (124 + 54 = 178dp chrome): 290dp gap -> caps canvas to 290 - 178 = 112dp without collapsing.
        val pannedCapped = computeMinimapBudget(viewportWidthDp = 720.dp, availableHeightDp = 290.dp, isPanned = true)
        assertFalse("290dp gap should cap panned minimap canvas rather than collapsing", pannedCapped.collapsedToPill)
        assertEquals(112.dp, pannedCapped.canvasSizeDp)
        assertEquals(290.dp, pannedCapped.totalHeightDp)

        // Panned (178dp chrome): 240dp gap is below min canvas + panned chrome (88 + 178 = 266dp) -> collapses to pill.
        val pannedCollapsed = computeMinimapBudget(viewportWidthDp = 720.dp, availableHeightDp = 240.dp, isPanned = true)
        assertTrue("240dp gap must collapse panned minimap to compact pill", pannedCollapsed.collapsedToPill)
        assertEquals(HUD_MINIMAP_COLLAPSED_PILL_HEIGHT, pannedCollapsed.totalHeightDp)

        // solveTopSlots propagates isPanned into minimap chrome budgeting (640 - 320 - 8 - 66 = 246dp gap).
        val topNormal = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = 390f,
            viewportHeightDp = 640f,
            minimapVisible = true,
            bottomReservedHeightDp = 320f,
            isPanned = false,
        )
        assertFalse("Unpanned minimap with 246dp gap (>= 212dp) must stay expanded", topNormal.minimapCollapsedToPill)
        val topPanned = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = 390f,
            viewportHeightDp = 640f,
            minimapVisible = true,
            bottomReservedHeightDp = 320f,
            isPanned = true,
        )
        assertTrue("Panned minimap with 246dp gap (< 266dp) must collapse to pill", topPanned.minimapCollapsedToPill)
    }

    @Test
    fun midWidth600dpSeatedStandElevatesWhenHorizontalClearanceIsTightWhile720x360StaysOnBottomRow() {
        // 600dp tablet/foldable seated with worn HUD: action cluster (228dp) + 12dp edge leaves only 52dp half-span
        // after 8dp gutter (< 64dp half of 128dp Stand button), so Stand must elevate above bottom clusters.
        val crowded600 = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            placement = ThumbstickPlacement.LEFT,
            isSeated = true,
            isGroundSitting = false,
            hasWornHud = true,
            chatBarVisible = true,
        )
        val stand600 = requireNotNull(crowded600.standButtonBounds)
        assertFalse("600dp seated Stand must not overlap movement pad", stand600.overlaps(crowded600.movementPadBounds))
        assertFalse("600dp seated Stand must not overlap opposing action cluster", stand600.overlaps(crowded600.actionClusterBounds))
        assertTrue(
            "600dp seated Stand must sit >= 8dp above movement pad when horizontally crowded",
            stand600.verticalGapTo(crowded600.movementPadBounds) >= 8f,
        )
        assertTrue(
            "600dp seated Stand must sit >= 8dp above action cluster when horizontally crowded",
            stand600.verticalGapTo(crowded600.actionClusterBounds) >= 8f,
        )

        // Direct helper check for 600dp width with crowded opposing clusters (156dp + 312dp -> 108dp gap).
        val elevatedPadding = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 192.dp,
            measuredActionClusterHeight = 102.dp,
            isCompactPhone = false,
            bottomClustersVisible = true,
            viewportWidthDp = 600.dp,
            measuredMovementPadWidth = 156.dp,
            measuredActionClusterWidth = 312.dp,
        )
        assertEquals(70.dp + 192.dp + HUD_SLOT_VERTICAL_GUTTER, elevatedPadding)

        // 720x360dp landscape phone: horizontal clearance fits 128dp Stand + 8dp gutters, so Stand stays on bottom row.
        for (hasWornHud in listOf(false, true)) {
            val landscape720 = WorldHudSlotLayout.solveBottomSlots(
                viewportWidthDp = 720f,
                viewportHeightDp = 360f,
                placement = ThumbstickPlacement.LEFT,
                isSeated = true,
                isGroundSitting = false,
                hasWornHud = hasWornHud,
                chatBarVisible = true,
            )
            val stand720 = requireNotNull(landscape720.standButtonBounds)
            assertEquals(
                "720x360dp landscape Stand button must stay on bottom row (wornHud=$hasWornHud)",
                70f,
                landscape720.standButtonBottomPaddingDp,
                1e-3f,
            )
            assertFalse("720x360dp Stand must not overlap movement pad", stand720.overlaps(landscape720.movementPadBounds))
            assertFalse("720x360dp Stand must not overlap action cluster", stand720.overlaps(landscape720.actionClusterBounds))
            assertTrue(
                "720x360dp Stand must leave >= 8dp horizontal gap from movement pad",
                landscape720.movementPadBounds.horizontalGapTo(stand720) >= 8f,
            )
            assertTrue(
                "720x360dp Stand must leave >= 8dp horizontal gap from action cluster",
                stand720.horizontalGapTo(landscape720.actionClusterBounds) >= 8f,
            )
        }
    }

    @Test
    fun dockedTrailingDrawerElevatesSeatedStandAcross600To835dpViewports() {
        for (widthDp in listOf(600f, 720f, 835f)) {
            val dockedLayout = computeDockedToolHostLayout(
                viewportWidthDp = widthDp.dp,
                viewportHeightDp = 800.dp,
                hudTopClearance = 66.dp,
            )
            assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, dockedLayout.placement)
            val trailingClearance = dockedLayout.trailingReservedWidthDp

            val elevatedPadding = computeBottomCenterBandBottomPadding(
                hudBottomClearance = 70.dp,
                measuredMovementPadHeight = 192.dp,
                measuredActionClusterHeight = 48.dp,
                isCompactPhone = false,
                bottomClustersVisible = true,
                viewportWidthDp = widthDp.dp,
                measuredMovementPadWidth = 156.dp,
                measuredActionClusterWidth = 160.dp,
                trailingOcclusionWidthDp = trailingClearance,
            )
            assertEquals(
                "Seated Stand on ${widthDp.toInt()}dp with docked trailing drawer must elevate above bottom clusters",
                70.dp + 192.dp + HUD_SLOT_VERTICAL_GUTTER,
                elevatedPadding,
            )

            val bottom = WorldHudSlotLayout.solveBottomSlots(
                viewportWidthDp = widthDp,
                viewportHeightDp = 800f,
                placement = ThumbstickPlacement.LEFT,
                isSeated = true,
                isGroundSitting = false,
                hasWornHud = false,
                chatBarVisible = true,
                trailingDrawerClearanceDp = trailingClearance.value,
            )
            val stand = requireNotNull(bottom.standButtonBounds)
            assertFalse(
                "${widthDp.toInt()}dp seated Stand with trailing drawer must not overlap movement pad",
                stand.overlaps(bottom.movementPadBounds),
            )
            assertFalse(
                "${widthDp.toInt()}dp seated Stand with trailing drawer must not overlap action cluster",
                stand.overlaps(bottom.actionClusterBounds),
            )
            assertTrue(
                "${widthDp.toInt()}dp seated Stand with trailing drawer must sit >= 8dp above movement pad",
                stand.verticalGapTo(bottom.movementPadBounds) >= 8f,
            )
            assertTrue(
                "${widthDp.toInt()}dp seated Stand with trailing drawer must sit >= 8dp above action cluster",
                stand.verticalGapTo(bottom.actionClusterBounds) >= 8f,
            )
        }

        // Wide tablet (960dp) with docked trailing drawer (360dp) still leaves 600dp unobstructed,
        // enough for 128dp Stand + 8dp gutters between 156dp movement pad and 160dp action cluster.
        val wideDockedLayout = computeDockedToolHostLayout(
            viewportWidthDp = 960.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
        )
        val wideBottom = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 960f,
            viewportHeightDp = 800f,
            placement = ThumbstickPlacement.LEFT,
            isSeated = true,
            isGroundSitting = false,
            hasWornHud = false,
            chatBarVisible = true,
            trailingDrawerClearanceDp = wideDockedLayout.trailingReservedWidthDp.value,
        )
        val wideStand = requireNotNull(wideBottom.standButtonBounds)
        assertEquals(70f, wideBottom.standButtonBottomPaddingDp, 1e-3f)
        assertFalse("960dp seated Stand with trailing drawer must not overlap movement pad", wideStand.overlaps(wideBottom.movementPadBounds))
        assertFalse("960dp seated Stand with trailing drawer must not overlap action cluster", wideStand.overlaps(wideBottom.actionClusterBounds))
        assertTrue(
            "960dp seated Stand with trailing drawer must keep >= 8dp gap from movement pad",
            wideBottom.movementPadBounds.horizontalGapTo(wideStand) >= 8f,
        )
        assertTrue(
            "960dp seated Stand with trailing drawer must keep >= 8dp gap from action cluster",
            wideStand.horizontalGapTo(wideBottom.actionClusterBounds) >= 8f,
        )
    }

    @Test
    fun narrowRightHandMovementPadFallbackAccountsForTwoByTwoToolbarDpadAndAutoHide() {
        // Phone (< 800dp) joystick mode uses 1-button toolbar (48dp tall) + 8dp spacing + 96dp compact joystick = 152dp.
        val (phoneJoyW, phoneJoyH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = false,
        )
        assertEquals(HUD_COMPACT_JOYSTICK_DIAMETER, phoneJoyW)
        assertEquals(152.dp, phoneJoyH)

        // Tablet narrow joystick mode keeps the 3-button 2x2 toolbar (102dp tall) + 8dp spacing + 96dp joystick = 206dp.
        val (tabletNarrowJoyW, tabletNarrowJoyH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = true,
        )
        assertEquals(102.dp, tabletNarrowJoyW)
        assertEquals(206.dp, tabletNarrowJoyH)

        // D-pad mode uses single-row toolbar (48dp) + 8dp spacing + 152dp D-pad = 208dp.
        val (dpadW, dpadH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
        )
        assertEquals(152.dp, dpadW)
        assertEquals(208.dp, dpadH)

        // Auto-hidden unrevealed mode collapses to a single 48x48dp reveal button.
        val (hiddenW, hiddenH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
        )
        assertEquals(48.dp, hiddenW)
        assertEquals(48.dp, hiddenH)
    }

    @Test
    fun narrow360dpViewportWithAllJoystickTogglesMaintainsEightDpHorizontalGap() {
        for (placement in ThumbstickPlacement.entries) {
            for (hasWornHud in listOf(false, true)) {
                val geom = WorldHudSlotLayout.solveBottomSlots(
                    viewportWidthDp = 360f,
                    viewportHeightDp = 640f,
                    placement = placement,
                    useDpad = false,
                    movementPadRevealed = true,
                    isSeated = false,
                    hasWornHud = hasWornHud,
                    hudAdjustActive = hasWornHud,
                    chatBarVisible = true,
                )
                val (leftRect, rightRect) = if (geom.movementPadBounds.left < geom.actionClusterBounds.left) {
                    geom.movementPadBounds to geom.actionClusterBounds
                } else {
                    geom.actionClusterBounds to geom.movementPadBounds
                }
                val gap = leftRect.horizontalGapTo(rightRect)
                assertTrue(
                    "Expected >= 8dp horizontal gap on 360dp viewport ($placement, wornHud=$hasWornHud), got ${gap}dp",
                    gap >= 8f,
                )
            }
        }
    }

    @Test
    fun performanceMonitorOverlayFitsInsideSlot1On360dpViewportWithMcpKillSwitch() {
        for (mcpWidth in listOf(112f, 124f)) {
            val top = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 640f,
                zenMode = false,
                mcpKillSwitchVisible = true,
                mcpKillSwitchWidthDp = mcpWidth,
            )
            val topStart = requireNotNull(top.topStartBounds)
            val topStartEndPadding = computeHudTopStartEndPadding(
                measuredTopEndWidth = (mcpWidth + 8f + 48f + 8f).dp,
            )
            val perfMaxWidth = computeTopStartAvailableWidth(
                viewportWidthDp = 360.dp,
                topStartEndPadding = topStartEndPadding,
            )
            assertTrue(
                "Slot 1 perf overlay maxWidth ($perfMaxWidth) must be >= 148.dp on 360dp viewport with MCP chip (${mcpWidth}dp)",
                perfMaxWidth >= HUD_PERF_OVERLAY_MIN_WIDTH,
            )
            val perfRect = HudRect(
                left = topStart.left,
                top = topStart.bottom + 6f,
                right = topStart.left + perfMaxWidth.value,
                bottom = topStart.bottom + 122f,
            )
            assertFalse(
                "Performance overlay ($perfRect) must not overlap Slot 2 (${top.topEndBounds}) on 360dp viewport",
                perfRect.right > top.topEndBounds.left - HUD_SLOT_HORIZONTAL_GUTTER.value,
            )
        }
    }

    @Test
    fun rootSuppressesLovenseAndAutopilotBannersOnWorldWhileKeepingNonWorldDestinationsActive() {
        assertFalse(
            "Root must suppress LovenseConsentBanner when NavDestination.WORLD is active",
            shouldShowRootLovenseConsentBanner(isZen = false, destination = NavDestination.WORLD),
        )
        assertFalse(
            "Root must suppress AutoPilotFloatingChip when NavDestination.WORLD is active",
            shouldShowRootAutoPilotChip(isZen = false, destination = NavDestination.WORLD),
        )
        for (dest in listOf(NavDestination.CHAT, NavDestination.INVENTORY, NavDestination.MORE)) {
            assertTrue(
                "Root must keep LovenseConsentBanner active on $dest",
                shouldShowRootLovenseConsentBanner(isZen = false, destination = dest),
            )
            assertTrue(
                "Root must keep AutoPilotFloatingChip active on $dest",
                shouldShowRootAutoPilotChip(isZen = false, destination = dest),
            )
            assertFalse(
                "Root must suppress LovenseConsentBanner in Zen mode on $dest",
                shouldShowRootLovenseConsentBanner(isZen = true, destination = dest),
            )
            assertFalse(
                "Root must suppress AutoPilotFloatingChip in Zen mode on $dest",
                shouldShowRootAutoPilotChip(isZen = true, destination = dest),
            )
        }
    }

    @Test
    fun chatMiniFeedExpansionCoordinatesOverlayStateMinimapHidingAndBackDismissal() {
        val initial = WorldHudOverlayState()
        assertFalse(initial.chatMiniFeedExpanded)
        assertFalse(initial.anyTransientOverlayOpen)

        val expanded = initial.setChatMiniFeedExpanded(true)
        assertTrue("Expanding chat mini-feed must update WorldHudOverlayState", expanded.chatMiniFeedExpanded)
        assertTrue("Expanded chat mini-feed must count toward anyTransientOverlayOpen", expanded.anyTransientOverlayOpen)
    }

    @Test
    fun computeDockedToolHostLayoutSelectsBottomSheetOnCompactPhonesAndTrailingDrawerOnTablets() {
        // Compact phone (< 600.dp): bottom-center sheet capped at 56% expanded height with zero trailing reserve.
        val phone = computeDockedToolHostLayout(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 915.dp,
            hudTopClearance = 66.dp,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, phone.placement)
        assertEquals(388.dp, phone.widthDp) // 412 - 24
        assertEquals(
            DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, 915.dp),
            phone.maxHeightDp,
        )
        assertEquals(0.dp, phone.trailingReservedWidthDp)
        assertFalse(phone.isShortViewport)

        // Expanded Destinations WebView on compact phone gets taller viewport height cap.
        val phoneExpanded = computeDockedToolHostLayout(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 915.dp,
            hudTopClearance = 66.dp,
            expandedFullWidth = true,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, phoneExpanded.placement)
        assertTrue(
            "Expanded phone Places WebView (${phoneExpanded.maxHeightDp}) should exceed standard 56% cap (${phone.maxHeightDp})",
            phoneExpanded.maxHeightDp > phone.maxHeightDp,
        )

        // Tablet (>= 600.dp): 340.dp trailing side drawer docked below top-end controls with trailing clearance.
        val tablet = computeDockedToolHostLayout(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            hudTopClearance = 66.dp,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, tablet.placement)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_WIDTH, tablet.widthDp)
        assertEquals(66.dp, tablet.topClearanceDp)
        assertEquals(690.dp, tablet.maxHeightDp) // 768 - 66 - 12
        assertEquals(360.dp, tablet.trailingReservedWidthDp) // 340 + 12 + 8
        assertFalse(tablet.isShortViewport)

        // Exact 600.dp breakpoint selects trailing side drawer.
        val breakpoint = computeDockedToolHostLayout(
            viewportWidthDp = 600.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, breakpoint.placement)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_WIDTH, breakpoint.widthDp)

        // Expanded Destinations WebView on tablet expands beyond 340.dp while respecting horizontal margins.
        val tabletExpanded = computeDockedToolHostLayout(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            hudTopClearance = 66.dp,
            expandedFullWidth = true,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, tabletExpanded.placement)
        assertEquals(1000.dp, tabletExpanded.widthDp) // 1024 - 24
    }

    @Test
    fun activeWorldToolClassifiesCreativeStudioWidthTierSeparatelyFromStandardHudDrawers() {
        val creativeTools = setOf(
            ActiveWorldTool.BUILD_STUDIO,
            ActiveWorldTool.BODY_SHAPE,
            ActiveWorldTool.EEP_EDITOR,
            ActiveWorldTool.OUTFITS,
        )
        for (tool in creativeTools) {
            assertEquals(WorldToolPresentationMode.DOCKED_VIEWPORT, tool.presentationMode)
            assertEquals(
                "$tool must use CREATIVE_STUDIO width tier",
                DockedToolHostWidthTier.CREATIVE_STUDIO,
                tool.dockedWidthTier,
            )
        }
        val standardHudDrawers = listOf(
            ActiveWorldTool.QUICK_PREFS,
            ActiveWorldTool.AO,
            ActiveWorldTool.PHOTOTOOLS,
            ActiveWorldTool.POSER,
            ActiveWorldTool.PLACES,
            ActiveWorldTool.ANIMATION_EXPLORER,
            ActiveWorldTool.TERRAIN_SCULPT,
            ActiveWorldTool.SCRIPT_DEBUG,
        )
        for (tool in standardHudDrawers) {
            assertEquals(
                "$tool must remain on STANDARD_DRAWER width tier",
                DockedToolHostWidthTier.STANDARD_DRAWER,
                tool.dockedWidthTier,
            )
        }
    }

    @Test
    fun computeDockedToolHostLayoutScalesCreativeStudioAcrossTabletAndDesktopTiersWithLiveViewportFloor() {
        // Phone (< 600.dp): creative editors remain on BOTTOM_SHEET with zero trailing reserve.
        val phoneCreative = computeDockedToolHostLayout(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 915.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, phoneCreative.placement)
        assertEquals(388.dp, phoneCreative.widthDp)
        assertEquals(0.dp, phoneCreative.trailingReservedWidthDp)
        assertEquals(DockedToolHostWidthTier.CREATIVE_STUDIO, phoneCreative.widthTier)

        // Medium tablets (600.dp..839.dp): scale between 384.dp and 460.dp so OutfitLookbookSheet
        // clears its 320.dp two-column inner width floor while preserving a live 3D viewport floor.
        val medium600 = computeDockedToolHostLayout(
            viewportWidthDp = 600.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, medium600.placement)
        assertEquals(384.dp, medium600.widthDp)
        assertEquals(404.dp, medium600.trailingReservedWidthDp)
        assertTrue(
            "600.dp medium tablet must preserve >= ${HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_LIVE_VIEWPORT_FLOOR} live viewport",
            600.dp - medium600.trailingReservedWidthDp >= HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_LIVE_VIEWPORT_FLOOR,
        )

        val medium700 = computeDockedToolHostLayout(
            viewportWidthDp = 700.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertTrue(
            "700.dp medium tablet width (${medium700.widthDp}) must be in 384.dp..460.dp",
            medium700.widthDp in HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MIN_WIDTH..HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MAX_WIDTH,
        )
        assertTrue(
            "700.dp medium tablet inner content width (${medium700.widthDp - 32.dp}) must clear 320.dp two-column floor",
            medium700.widthDp - 32.dp >= 320.dp,
        )

        // Wide tablets & desktop (>= 840.dp): scale smoothly up to 720.dp ceiling without discontinuities.
        val widthsToCheck = listOf(600.dp, 700.dp, 839.dp, 840.dp, 1024.dp, 1280.dp, 1440.dp, 1600.dp)
        var prevWidth = 0.dp
        var prevLiveSpan = 0.dp
        for (vw in widthsToCheck) {
            val layout = computeDockedToolHostLayout(
                viewportWidthDp = vw,
                viewportHeightDp = 800.dp,
                hudTopClearance = 66.dp,
                widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
            )
            assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, layout.placement)
            assertTrue("Creative studio width (${layout.widthDp}) must grow monotonically at $vw", layout.widthDp >= prevWidth)
            assertTrue("Creative studio width (${layout.widthDp}) must not exceed 720.dp at $vw", layout.widthDp <= HUD_DOCKED_CREATIVE_STUDIO_MAX_WIDTH)
            val liveSpan = vw - layout.trailingReservedWidthDp
            assertTrue("Live 3D viewport span ($liveSpan) must grow monotonically at $vw", liveSpan >= prevLiveSpan)
            val expectedFloor = if (vw >= HUD_DESKTOP_MIN_WIDTH) {
                HUD_DOCKED_CREATIVE_STUDIO_WIDE_LIVE_VIEWPORT_FLOOR
            } else {
                HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_LIVE_VIEWPORT_FLOOR
            }
            assertTrue("Live 3D viewport span ($liveSpan) must respect floor ($expectedFloor) at $vw", liveSpan >= expectedFloor)
            prevWidth = layout.widthDp
            prevLiveSpan = liveSpan
        }

        // Acceptance criterion: 1280.dp tablet renders at 640.dp..720.dp with >= 500.dp unobstructed live viewport.
        val tablet1280 = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertTrue(
            "1280.dp creative studio width (${tablet1280.widthDp}) must be in 640.dp..720.dp",
            tablet1280.widthDp in 640.dp..720.dp,
        )
        assertTrue(
            "1280.dp creative studio must leave >= 500.dp unobstructed live 3D viewport (got ${1280.dp - tablet1280.trailingReservedWidthDp})",
            1280.dp - tablet1280.trailingReservedWidthDp >= 500.dp,
        )

        // Desktop ceiling: 1440.dp caps cleanly at 720.dp.
        val desktop1440 = computeDockedToolHostLayout(
            viewportWidthDp = 1440.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertEquals(HUD_DOCKED_CREATIVE_STUDIO_MAX_WIDTH, desktop1440.widthDp)

        // Compact/peek override shrinks creative studio back to 340.dp so user can inspect full 3D scene.
        val peekCompact1280 = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
            preferCompactWidth = true,
        )
        assertEquals(HUD_DOCKED_SIDE_DRAWER_WIDTH, peekCompact1280.widthDp)
        assertEquals(360.dp, peekCompact1280.trailingReservedWidthDp)

        // Surrounding HUD slots clear the wider creative-studio trailing panel without overlap or collapse.
        val topStartWidth = computeTopStartAvailableWidth(
            viewportWidthDp = 1280.dp,
            topStartEndPadding = tablet1280.trailingReservedWidthDp,
        )
        assertTrue("Top-start available width ($topStartWidth) must stay usable", topStartWidth >= HUD_PERF_OVERLAY_MIN_WIDTH)
        assertTrue(
            "Top-start overlay must clear creative studio trailing panel",
            8.dp + topStartWidth <= 1280.dp - tablet1280.trailingReservedWidthDp,
        )
        val bannerLayout = computeTopBannerSlotLayout(
            viewportWidthDp = 1280.dp,
            minimapVisible = false,
            minimapWidthDp = 0.dp,
            trailingOcclusionWidthDp = tablet1280.trailingReservedWidthDp,
        )
        assertEquals(tablet1280.trailingReservedWidthDp, bannerLayout.endPaddingDp)
        assertTrue("Top banner must retain usable clear span", bannerLayout.maxWidthDp >= HUD_TOP_BANNER_MIN_CLEAR_SPAN)
        val cameraHudPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            hudBottomClearance = 62.dp,
            trailingDrawerClearance = tablet1280.trailingReservedWidthDp,
        )
        assertEquals(tablet1280.trailingReservedWidthDp, cameraHudPlacement.panelEndPaddingDp)
        val macroBounds = computeHudMacroStripBounds(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            bottomPaddingDp = 62.dp,
            trailingDrawerClearance = tablet1280.trailingReservedWidthDp,
        )
        assertTrue(
            "Macro strip right (${macroBounds.right}) must clear creative studio trailing panel (${1280f - tablet1280.trailingReservedWidthDp.value})",
            macroBounds.right <= 1280f - tablet1280.trailingReservedWidthDp.value + 0.5f,
        )

        // Large extra horizontal padding clamps studio width while preserving the live viewport floor.
        val padded600 = computeDockedToolHostLayout(
            viewportWidthDp = 600.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
            extraHorizontalPadding = 40.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertTrue(
            "Extra horizontal padding must still preserve live viewport floor on 600.dp",
            600.dp - padded600.trailingReservedWidthDp >= HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_LIVE_VIEWPORT_FLOOR,
        )
    }

    @Test
    fun computeDockedToolHostLayoutPreservesScrollableHeightOnShortLandscapeViewportsAndBannerClearance() {
        // Landscape phone: wide (>= 600.dp) but short (< 480.dp), with tall Top-Start perf overlay (186.dp).
        val landscape = computeDockedToolHostLayout(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 360.dp,
            hudTopClearance = 186.dp,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, landscape.placement)
        assertTrue(landscape.isShortViewport)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_WIDTH, landscape.widthDp)
        // Must clear Top-End bar (66.dp) without being crushed by Top-Start perf monitor (186.dp).
        assertEquals(66.dp, landscape.topClearanceDp)
        assertEquals(282.dp, landscape.maxHeightDp) // 360 - 66 - 12
        assertTrue("Short landscape trailing drawer must keep >= 240.dp vertical room", landscape.maxHeightDp >= 240.dp)

        // Top-center banner clears trailing drawer occlusion on wide tablet viewports by centering
        // inside the unoccluded clear span to the left of the trailing drawer.
        val bannerLayout = computeTopBannerSlotLayout(
            viewportWidthDp = 1024.dp,
            minimapVisible = false,
            minimapWidthDp = 196.dp,
            trailingOcclusionWidthDp = 360.dp,
        )
        // Clear span = 1024 - 12 - 360 = 652 -> capped at 460.dp with 360.dp end padding.
        assertEquals(460.dp, bannerLayout.maxWidthDp)
        assertEquals(360.dp, bannerLayout.endPaddingDp)
    }

    @Test
    fun computeTopBannerSlotLayoutCentersWithinClearSpanAcrossWideViewports() {
        val cases = listOf(
            600.dp to 228.dp,
            720.dp to 348.dp,
            800.dp to 428.dp,
            844.dp to 460.dp,
            1024.dp to 460.dp,
            1280.dp to 460.dp,
        )
        for ((viewportWidth, expectedMaxWidth) in cases) {
            val layout = computeTopBannerSlotLayout(
                viewportWidthDp = viewportWidth,
                minimapVisible = false,
                minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
                trailingOcclusionWidthDp = 360.dp,
            )
            assertEquals(
                "Expected clear-span max width $expectedMaxWidth at $viewportWidth with 360.dp drawer",
                expectedMaxWidth,
                layout.maxWidthDp,
            )
            assertEquals(
                "Expected 360.dp end padding at $viewportWidth with 360.dp drawer",
                360.dp,
                layout.endPaddingDp,
            )

            val solved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = viewportWidth.value,
                viewportHeightDp = if (viewportWidth == 720.dp || viewportWidth == 844.dp) 360f else 800f,
                bannerActive = true,
                bannerHeightDp = 56f,
                minimapVisible = true,
                trailingOcclusionWidthDp = 360f,
            )
            val banner = requireNotNull(solved.bannerBounds)
            val minimap = requireNotNull(solved.minimapBounds)
            val trailingDrawerLeft = viewportWidth.value - 360f

            assertEquals(expectedMaxWidth.value, banner.width, 1e-3f)
            assertTrue("Banner left (${banner.left}) must respect 12.dp start margin at $viewportWidth", banner.left >= 12f)
            assertTrue(
                "Banner right (${banner.right}) must clear trailing drawer left ($trailingDrawerLeft) at $viewportWidth",
                banner.right <= trailingDrawerLeft + 1e-3f,
            )
            assertFalse(
                "Banner ($banner) must not overlap minimap ($minimap) at $viewportWidth",
                banner.overlaps(minimap),
            )
            val expectedCenter = (12f + trailingDrawerLeft) * 0.5f
            val actualCenter = (banner.left + banner.right) * 0.5f
            assertEquals(
                "Banner must be centered inside [12dp, ${trailingDrawerLeft}dp] at $viewportWidth",
                expectedCenter,
                actualCenter,
                1e-3f,
            )
        }
    }

    @Test
    fun computeTopBannerSlotLayoutPreservesCompactUnoccludedAndFullWidthFallback() {
        // Compact phones (< 600.dp) keep symmetric 12.dp margins and ignore trailing occlusion.
        val compact = computeTopBannerSlotLayout(
            viewportWidthDp = 412.dp,
            minimapVisible = true,
            minimapWidthDp = HUD_MINIMAP_COMPACT_WIDTH,
            trailingOcclusionWidthDp = 360.dp,
        )
        assertEquals(388.dp, compact.maxWidthDp)
        assertEquals(12.dp, compact.endPaddingDp)

        // Unoccluded wide viewports keep symmetric 12.dp margins and default 460.dp cap.
        val unoccluded = computeTopBannerSlotLayout(
            viewportWidthDp = 1024.dp,
            minimapVisible = false,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            trailingOcclusionWidthDp = 0.dp,
        )
        assertEquals(460.dp, unoccluded.maxWidthDp)
        assertEquals(12.dp, unoccluded.endPaddingDp)

        // Minimap-only occlusion on wide viewport (720.dp, 196.dp minimap -> 214.dp occlusion).
        val minimapOnly = computeTopBannerSlotLayout(
            viewportWidthDp = 720.dp,
            minimapVisible = true,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            trailingOcclusionWidthDp = 0.dp,
        )
        assertEquals(460.dp, minimapOnly.maxWidthDp)
        assertEquals(214.dp, minimapOnly.endPaddingDp)

        // Expanded full-width drawer (clear span < 200.dp) falls back to symmetric 12.dp margins
        // and default 460.dp cap so safety-critical banners remain readable.
        val expandedHost = computeDockedToolHostLayout(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            hudTopClearance = 66.dp,
            expandedFullWidth = true,
        )
        val expandedFallback = computeTopBannerSlotLayout(
            viewportWidthDp = 1024.dp,
            minimapVisible = false,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            trailingOcclusionWidthDp = expandedHost.trailingReservedWidthDp,
        )
        assertEquals(460.dp, expandedFallback.maxWidthDp)
        assertEquals(12.dp, expandedFallback.endPaddingDp)
    }

    @Test
    fun rootSuppressesGlobalPlacesModalOnWorldAndKeepsFallbackOnNonWorldDestinations() {
        assertFalse(
            "Root must suppress global modal PlacesDrawer on NavDestination.WORLD",
            shouldShowRootPlacesDrawerOverlay(placesDrawerOpen = true, destination = NavDestination.WORLD),
        )
        assertFalse(
            "Root must not show PlacesDrawer when placesDrawerOpen is false",
            shouldShowRootPlacesDrawerOverlay(placesDrawerOpen = false, destination = NavDestination.MAP),
        )
        for (dest in NavDestination.entries.filter { it != NavDestination.WORLD }) {
            assertTrue(
                "Root must keep standalone modal PlacesDrawer fallback active on $dest",
                shouldShowRootPlacesDrawerOverlay(placesDrawerOpen = true, destination = dest),
            )
        }
    }

    @Test
    fun hud2dEditLayoutModeParticipatesInBackDismissalZenResetAndBannerQueue() {
        val initial = WorldHudOverlayState(
            activeTool = ActiveWorldTool.QUICK_PREFS,
            hasSelectedPick = true,
            camControlsExpanded = true,
            hudEditLayoutMode = true,
            chatMiniFeedExpanded = true,
        )
        val editing2d = initial.enterHud2dEditLayoutMode()
        assertTrue(editing2d.hud2dEditLayoutMode)
        assertFalse("Entering 2D HUD edit mode must clear 3D HUD edit mode", editing2d.hudEditLayoutMode)
        assertEquals(ActiveWorldTool.NONE, editing2d.activeTool)
        assertFalse(editing2d.hasSelectedPick)
        assertFalse(editing2d.camControlsExpanded)
        assertFalse(editing2d.chatMiniFeedExpanded)
        assertTrue(editing2d.anyTransientOverlayOpen)

        // Priority banner queue surfaces HUD_2D_LAYOUT_EDIT without colliding with 3D HUD_ADJUST
        assertEquals(
            TopCenterBannerKind.HUD_2D_LAYOUT_EDIT,
            WorldHudBannerQueue.selectHighestPriority(
                hudAdjustActive = false,
                hud2dLayoutEditActive = true,
                autopilotActive = true,
                cameraDecoupled = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.HUD_ADJUST,
            WorldHudBannerQueue.selectHighestPriority(
                hudAdjustActive = true,
                hud2dLayoutEditActive = false,
                diagnosticPickActive = true,
            ),
        )
    }

    @Test
    fun solve2dClusterLayoutClampsAllSixClustersInsideSafeAreaAcrossPhoneAndTabletViewports() {
        val viewports = listOf(
            360f to 780f, // Portrait phone
            780f to 360f, // Landscape phone
            1024f to 768f, // Tablet
        )
        val layoutSettings = HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.COMFORTABLE)
        val customClusters = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.TOP_ESSENTIALS, 210f, 48f, Hud2dClusterPosition(0f, 0f)),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 168f, 120f, Hud2dClusterPosition(1f, 0f)),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 160f, 72f, Hud2dClusterPosition(0.5f, 0.25f)),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MOVEMENT_PAD, 128f, 144f, Hud2dClusterPosition(0f, 1f)),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.ACTION_CLUSTER, 148f, 110f, Hud2dClusterPosition(1f, 1f)),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.CHAT_BAR, 320f, 52f, Hud2dClusterPosition(0.5f, 1f)),
        )

        for ((w, h) in viewports) {
            val safeArea = WorldHudSlotLayout.compute2dSafeArea(w, h, layoutSettings)
            val topEndBounds = HudRect(
                left = w - 8f - layoutSettings.overlayExtraHorizontalInsetDp - 56f,
                top = 8f + layoutSettings.overlayExtraTopInsetDp,
                right = w - 8f - layoutSettings.overlayExtraHorizontalInsetDp,
                bottom = 8f + layoutSettings.overlayExtraTopInsetDp + 48f,
            )
            val resolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusters = customClusters,
                layoutSettings = layoutSettings,
                protectedTopEndBounds = topEndBounds,
            )
            assertEquals("All 6 clusters must resolve on ${w}x$h", 6, resolved.size)
            for ((clusterId, placement) in resolved) {
                val rect = placement.bounds
                assertTrue(
                    "$clusterId left (${rect.left}) must be >= safeArea.left (${safeArea.left}) on ${w}x$h",
                    rect.left >= safeArea.left - 0.5f,
                )
                assertTrue(
                    "$clusterId top (${rect.top}) must be >= safeArea.top (${safeArea.top}) on ${w}x$h",
                    rect.top >= safeArea.top - 0.5f,
                )
                assertTrue(
                    "$clusterId right (${rect.right}) must be <= safeArea.right (${safeArea.right}) on ${w}x$h",
                    rect.right <= safeArea.right + 0.5f,
                )
                assertTrue(
                    "$clusterId bottom (${rect.bottom}) must be <= safeArea.bottom (${safeArea.bottom}) on ${w}x$h",
                    rect.bottom <= safeArea.bottom + 0.5f,
                )
                assertFalse(
                    "$clusterId must not overlap Top-End Zen/MCP controls on ${w}x$h",
                    rect.overlaps(topEndBounds),
                )
            }
        }
    }

    @Test
    fun compute2dSafeAreaAndSolverShrinkForTrailingDrawerAndImeInsets() {
        val viewportW = 1024f
        val viewportH = 768f
        val drawerClearance = 360f
        val imeBottom = 260f

        val baseSafeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
        )
        val insetSafeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            trailingDrawerClearanceDp = drawerClearance,
            imeBottomInsetDp = imeBottom,
        )

        assertEquals(baseSafeArea.left, insetSafeArea.left, 1e-3f)
        assertEquals(baseSafeArea.top, insetSafeArea.top, 1e-3f)
        assertEquals(baseSafeArea.right - drawerClearance, insetSafeArea.right, 1e-3f)
        assertEquals(baseSafeArea.bottom - imeBottom, insetSafeArea.bottom, 1e-3f)

        val clusters = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 168f, 120f, Hud2dClusterPosition(1f, 0.5f)),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.ACTION_CLUSTER, 148f, 110f, Hud2dClusterPosition(1f, 1f)),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.CHAT_BAR, 280f, 52f, Hud2dClusterPosition(0.5f, 1f)),
        )
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusters = clusters,
            trailingDrawerClearanceDp = drawerClearance,
            imeBottomInsetDp = imeBottom,
        )

        for ((clusterId, placement) in resolved) {
            val rect = placement.bounds
            assertTrue(
                "$clusterId right (${rect.right}) must clear trailing drawer edge (${insetSafeArea.right})",
                rect.right <= insetSafeArea.right + 0.5f,
            )
            assertTrue(
                "$clusterId bottom (${rect.bottom}) must clear IME top edge (${insetSafeArea.bottom})",
                rect.bottom <= insetSafeArea.bottom + 0.5f,
            )
        }
    }

    @Test
    fun solve2dClusterLayoutResolvesPairwiseOverlapWhenClustersShareGridCell() {
        val sharedCell = Hud2dClusterPosition(0.5f, 0.5f)
        val clusters = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 168f, 120f, sharedCell),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 160f, 72f, sharedCell),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.ACTION_CLUSTER, 140f, 96f, sharedCell),
        )
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = 800f,
            viewportHeightDp = 600f,
            clusters = clusters,
        )
        val rects = resolved.values.map { it.bounds }
        assertEquals(3, rects.size)
        for (i in rects.indices) {
            for (j in i + 1 until rects.size) {
                assertFalse(
                    "Resolved clusters $i (${rects[i]}) and $j (${rects[j]}) must not overlap",
                    rects[i].overlaps(rects[j]),
                )
            }
        }
    }

    @Test
    fun solve2dClusterLayoutClearsFixedObstacleDefaultClusterWhenCustomClusterTargetsSameCorner() {
        val viewportW = 390f
        val viewportH = 844f
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportW, viewportH)
        val topEndBounds = HudRect(
            left = viewportW - 8f - 56f,
            top = 8f,
            right = viewportW - 8f,
            bottom = 8f + 48f,
        )
        val defaultObstacles = listOf(
            WorldHudSlotLayout.resolveClusterBounds(
                position = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.TOP_ESSENTIALS),
                clusterWidthDp = 210f,
                clusterHeightDp = 56f,
                safeArea = safeArea,
                protectedTopEndBounds = topEndBounds,
            ),
            WorldHudSlotLayout.resolveClusterBounds(
                position = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.MOVEMENT_PAD),
                clusterWidthDp = 128f,
                clusterHeightDp = 144f,
                safeArea = safeArea,
                protectedTopEndBounds = topEndBounds,
            ),
            WorldHudSlotLayout.resolveClusterBounds(
                position = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.ACTION_CLUSTER),
                clusterWidthDp = 148f,
                clusterHeightDp = 110f,
                safeArea = safeArea,
                protectedTopEndBounds = topEndBounds,
            ),
            WorldHudSlotLayout.resolveClusterBounds(
                position = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.CHAT_BAR),
                clusterWidthDp = 320f,
                clusterHeightDp = 52f,
                safeArea = safeArea,
                protectedTopEndBounds = topEndBounds,
            ),
        )

        // Custom MINIMAP targets the exact same Top-Start corner (0f, 0f) as uncustomized TOP_ESSENTIALS.
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 168f,
                    heightDp = 120f,
                    customPosition = Hud2dClusterPosition(0f, 0f),
                ),
            ),
            protectedTopEndBounds = topEndBounds,
            fixedObstacles = defaultObstacles,
        )

        val minimapRect = resolved.getValue(Hud2dClusterId.MINIMAP).bounds
        assertTrue("MINIMAP left (${minimapRect.left}) must stay inside safeArea", minimapRect.left >= safeArea.left - 0.5f)
        assertTrue("MINIMAP top (${minimapRect.top}) must stay inside safeArea", minimapRect.top >= safeArea.top - 0.5f)
        assertTrue("MINIMAP right (${minimapRect.right}) must stay inside safeArea", minimapRect.right <= safeArea.right + 0.5f)
        assertTrue("MINIMAP bottom (${minimapRect.bottom}) must stay inside safeArea", minimapRect.bottom <= safeArea.bottom + 0.5f)
        assertFalse("MINIMAP must clear protected Top-End controls", minimapRect.overlaps(topEndBounds))
        for ((index, obstacle) in defaultObstacles.withIndex()) {
            assertFalse(
                "Custom MINIMAP ($minimapRect) must not overlap default obstacle #$index ($obstacle)",
                minimapRect.overlaps(obstacle),
            )
        }
    }

    @Test
    fun solve2dClusterLayoutDerivesSnappedPositionFromCollisionShiftedBoundsWithoutMutatingSettings() {
        val viewportW = 390f
        val viewportH = 844f
        val layoutSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.MINIMAP,
            Hud2dClusterPosition(1f, 0f), // cell (6,0)
        )
        val topEndBounds = HudRect(
            left = viewportW - 8f - 56f,
            top = 8f,
            right = viewportW - 8f,
            bottom = 8f + 48f,
        )

        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 168f,
                    heightDp = 120f,
                    customPosition = layoutSettings.clusterPositions[Hud2dClusterId.MINIMAP],
                ),
            ),
            layoutSettings = layoutSettings,
            protectedTopEndBounds = topEndBounds,
        )

        val placement = resolved.getValue(Hud2dClusterId.MINIMAP)
        assertFalse("Shifted MINIMAP must clear protected Top-End bounds", placement.bounds.overlaps(topEndBounds))
        assertEquals("MINIMAP shifted left from protectedTopEndBounds should snap to cell (4,0)", 4 to 0, placement.snappedPosition.cellIndices())
        // Persisted preference remains unchanged at (6,0).
        assertEquals(6 to 0, layoutSettings.clusterPositions.getValue(Hud2dClusterId.MINIMAP).cellIndices())

        // Nudging Left once from resolved snappedPosition commits (3,0) and visibly moves MINIMAP further left.
        val nudgedPos = placement.snappedPosition.nudged(dxCells = -1, dyCells = 0)
        assertEquals(3 to 0, nudgedPos.cellIndices())
        val afterNudge = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 168f,
                    heightDp = 120f,
                    customPosition = nudgedPos,
                ),
            ),
            layoutSettings = layoutSettings.withClusterPosition(Hud2dClusterId.MINIMAP, nudgedPos),
            protectedTopEndBounds = topEndBounds,
        ).getValue(Hud2dClusterId.MINIMAP)

        assertTrue(
            "First Left nudge from shifted MINIMAP must visibly move left (before=${placement.bounds.left}, after=${afterNudge.bounds.left})",
            afterNudge.bounds.left < placement.bounds.left - 1f,
        )
        assertEquals(3 to 0, afterNudge.snappedPosition.cellIndices())
    }

    @Test
    fun resolveHud2dSnapGuideGeometryAlignsCrosshairAndHighlightToResolvedBoundsAcrossAllClustersAndViewports() {
        val viewports = listOf(
            390f to 844f, // Portrait phone
            844f to 390f, // Landscape phone
        )
        val clusterSizes = listOf(
            Hud2dClusterId.TOP_ESSENTIALS to (210f to 48f),
            Hud2dClusterId.MINIMAP to (168f to 120f),
            Hud2dClusterId.PERF_LAG to (160f to 72f),
            Hud2dClusterId.MOVEMENT_PAD to (128f to 144f),
            Hud2dClusterId.ACTION_CLUSTER to (148f to 110f),
            Hud2dClusterId.CHAT_BAR to (320f to 52f),
        )
        val testPositions = listOf(
            Hud2dClusterPosition(0f, 0f),
            Hud2dClusterPosition(0.5f, 0.5f),
            Hud2dClusterPosition(1f, 0f),
            Hud2dClusterPosition(0.5f, 1f),
            Hud2dClusterPosition(1f, 1f),
        )

        for ((w, h) in viewports) {
            val safeArea = WorldHudSlotLayout.compute2dSafeArea(w, h)
            val topEndBounds = HudRect(
                left = w - 8f - 56f,
                top = 8f,
                right = w - 8f,
                bottom = 8f + 48f,
            )
            for ((clusterId, size) in clusterSizes) {
                val (clusterW, clusterH) = size
                for (pos in testPositions) {
                    val snapped = pos.snapped()
                    val expectedBounds = WorldHudSlotLayout.resolveClusterBounds(
                        position = snapped,
                        clusterWidthDp = clusterW,
                        clusterHeightDp = clusterH,
                        safeArea = safeArea,
                        protectedTopEndBounds = topEndBounds,
                    )
                    val guide = Hud2dActiveDragGuide(
                        clusterId = clusterId,
                        snappedPosition = snapped,
                        clusterWidthDp = clusterW,
                        clusterHeightDp = clusterH,
                        previewBounds = expectedBounds,
                    )
                    val geometry = resolveHud2dSnapGuideGeometry(guide, safeArea)
                    assertEquals(
                        "Crosshair X must match resolved bounds left within 1dp for $clusterId on ${w}x$h at $snapped",
                        expectedBounds.left,
                        geometry.crosshairXDp,
                        1f,
                    )
                    assertEquals(
                        "Crosshair Y must match resolved bounds top within 1dp for $clusterId on ${w}x$h at $snapped",
                        expectedBounds.top,
                        geometry.crosshairYDp,
                        1f,
                    )
                    assertEquals(expectedBounds.left, geometry.highlightBoundsDp.left, 1f)
                    assertEquals(expectedBounds.top, geometry.highlightBoundsDp.top, 1f)
                    assertEquals(expectedBounds.right, geometry.highlightBoundsDp.right, 1f)
                    assertEquals(expectedBounds.bottom, geometry.highlightBoundsDp.bottom, 1f)
                }
            }
        }
    }

    @Test
    fun solve2dClusterLayoutPreventsOverlapAfterPortraitToLandscapeRotationWithPartialCustomization() {
        val viewports = listOf(
            390f to 844f, // Portrait phone
            844f to 390f, // Landscape phone after rotation
        )
        val uncustomizedSizes = mapOf(
            Hud2dClusterId.TOP_ESSENTIALS to (210f to 48f),
            Hud2dClusterId.MOVEMENT_PAD to (128f to 144f),
            Hud2dClusterId.ACTION_CLUSTER to (148f to 110f),
            Hud2dClusterId.CHAT_BAR to (320f to 52f),
        )
        val customClusters = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.MINIMAP,
                widthDp = 168f,
                heightDp = 120f,
                customPosition = Hud2dClusterPosition(0f, 1f),
            ),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.PERF_LAG,
                widthDp = 160f,
                heightDp = 72f,
                customPosition = Hud2dClusterPosition(0.5f, 1f),
            ),
        )

        for ((w, h) in viewports) {
            val safeArea = WorldHudSlotLayout.compute2dSafeArea(w, h)
            val topEndBounds = HudRect(
                left = w - 8f - 56f,
                top = 8f,
                right = w - 8f,
                bottom = 8f + 48f,
            )
            val fixedObstacles = uncustomizedSizes.map { (clusterId, size) ->
                WorldHudSlotLayout.resolveClusterBounds(
                    position = WorldHudSlotLayout.defaultClusterPosition(clusterId),
                    clusterWidthDp = size.first,
                    clusterHeightDp = size.second,
                    safeArea = safeArea,
                    protectedTopEndBounds = topEndBounds,
                )
            }

            val resolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusters = customClusters,
                protectedTopEndBounds = topEndBounds,
                fixedObstacles = fixedObstacles,
            )
            assertEquals("Both custom clusters must resolve on ${w}x$h", 2, resolved.size)
            val customRects = resolved.values.map { it.bounds }
            for ((clusterId, placement) in resolved) {
                val rect = placement.bounds
                assertTrue("$clusterId left must stay in safeArea on ${w}x$h", rect.left >= safeArea.left - 0.5f)
                assertTrue("$clusterId top must stay in safeArea on ${w}x$h", rect.top >= safeArea.top - 0.5f)
                assertTrue("$clusterId right must stay in safeArea on ${w}x$h", rect.right <= safeArea.right + 0.5f)
                assertTrue("$clusterId bottom must stay in safeArea on ${w}x$h", rect.bottom <= safeArea.bottom + 0.5f)
                assertFalse("$clusterId must clear Top-End bounds on ${w}x$h", rect.overlaps(topEndBounds))
                for ((idx, obstacle) in fixedObstacles.withIndex()) {
                    assertFalse(
                        "$clusterId ($rect) must not overlap fixed obstacle #$idx ($obstacle) on ${w}x$h",
                        rect.overlaps(obstacle),
                    )
                }
            }
            assertFalse(
                "Custom clusters (${customRects[0]} and ${customRects[1]}) must not overlap each other on ${w}x$h",
                customRects[0].overlaps(customRects[1]),
            )
        }
    }

    @Test
    fun editModeExitPreservesExactVerticalPositionWhenContentHeightIsInvariant() {
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
        )
        val contentWidthDp = 156f
        val contentHeightDp = 120f
        val targetPos = Hud2dClusterPosition(0f, 1f)

        // Commit normalized coordinates using true content height (floating handle does not inflate height).
        val editBounds = WorldHudSlotLayout.resolveClusterBounds(
            position = targetPos,
            clusterWidthDp = contentWidthDp,
            clusterHeightDp = contentHeightDp,
            safeArea = safeArea,
        )
        val committed = WorldHudSlotLayout.normalizedPositionFromOffset(
            topLeftXDp = editBounds.left,
            topLeftYDp = editBounds.top,
            clusterWidthDp = contentWidthDp,
            clusterHeightDp = contentHeightDp,
            safeArea = safeArea,
            snapToGrid = true,
        )
        val postExitBounds = WorldHudSlotLayout.resolveClusterBounds(
            position = committed,
            clusterWidthDp = contentWidthDp,
            clusterHeightDp = contentHeightDp,
            safeArea = safeArea,
        )

        assertEquals(editBounds.left, postExitBounds.left, 1e-3f)
        assertEquals(editBounds.top, postExitBounds.top, 1e-3f)
        assertEquals(editBounds.bottom, postExitBounds.bottom, 1e-3f)
    }

    @Test
    fun perClusterScalesEnforce48DpTouchTargetFloorsEvenAt75Percent() {
        val minScale = app.linkpoint.viewer.data.HudOverlayLayoutSettings.MIN_CLUSTER_SCALE
        assertEquals(HUD_MIN_TOUCH_TARGET, computeScaledTouchTargetDp(scale = minScale))
        assertEquals(HUD_MIN_TOUCH_TARGET, computeScaledTouchTargetDp(scale = 0.10f))
        assertTrue(
            "140% scale must grow touch target above 48dp",
            computeScaledTouchTargetDp(scale = app.linkpoint.viewer.data.HudOverlayLayoutSettings.MAX_CLUSTER_SCALE) > HUD_MIN_TOUCH_TARGET,
        )

        val viewports = listOf(360.dp to 800.dp, 720.dp to 360.dp, 1024.dp to 768.dp)
        for ((w, h) in viewports) {
            val joy = computeJoystickDiameter(
                viewportWidthDp = w,
                viewportHeightDp = h,
                scale = minScale,
                extraHorizontalInsetDp = 24.dp,
                extraBottomInsetDp = 24.dp,
            )
            assertTrue("Joystick diameter ($joy) must remain >= 48dp on ${w}x$h", joy >= HUD_MIN_TOUCH_TARGET)

            val dpadBtn = computeDpadButtonSizeDp(
                viewportWidthDp = w,
                viewportHeightDp = h,
                scale = minScale,
                extraHorizontalInsetDp = 24.dp,
                extraBottomInsetDp = 24.dp,
            )
            assertTrue("D-pad button ($dpadBtn) must remain >= 48dp on ${w}x$h", dpadBtn >= HUD_MIN_TOUCH_TARGET)
        }

        val (narrowW, narrowH) = computeMovementToolbarSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = true,
            isTabletViewport = true,
            scale = minScale,
        )
        assertTrue("2-col movement toolbar width ($narrowW) must fit two >=48dp buttons", narrowW >= 96f)
        assertTrue("2-row movement toolbar height ($narrowH) must fit two >=48dp buttons", narrowH >= 96f)
    }

    @Test
    fun perClusterScalesMaintainZeroOverlapAndInBoundsAcross75_100_And140PercentOnAllViewports() {
        val viewports = listOf(
            360f to 800f,
            720f to 360f,
            1024f to 768f,
        )
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val paddings = listOf(0f, 0.30f) // 0dp and 24dp extra edge insets

        for ((width, height) in viewports) {
            for (scale in scales) {
                for (padding in paddings) {
                    val layout = app.linkpoint.viewer.data.HudOverlayLayoutSettings(
                        horizontalPadding = padding,
                        topPadding = padding,
                        bottomPadding = padding,
                        topEssentialsScale = scale,
                        movementPadScale = scale,
                        actionClusterScale = scale,
                        chatBarScale = scale,
                        minimapScale = scale,
                        perfOverlayScale = scale,
                    ).normalized()

                    val bottom = WorldHudSlotLayout.solveBottomSlots(
                        viewportWidthDp = width,
                        viewportHeightDp = height,
                        placement = ThumbstickPlacement.LEFT,
                        useDpad = false,
                        movementPadRevealed = true,
                        isSeated = false,
                        hasWornHud = false,
                        chatBarVisible = true,
                        layoutSettings = layout,
                    )
                    val top = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = width,
                        viewportHeightDp = height,
                        zenMode = false,
                        mcpKillSwitchVisible = true,
                        mcpKillSwitchWidthDp = 112f,
                        bannerActive = false,
                        minimapVisible = true,
                        bottomReservedHeightDp = (height - bottom.actionClusterBounds.top).coerceAtLeast(0f),
                        layoutSettings = layout,
                    )

                    val label = "${width.toInt()}x${height.toInt()} scale=$scale pad=$padding"
                    val topStart = requireNotNull(top.topStartBounds)
                    val minimap = requireNotNull(top.minimapBounds)
                    val chatBar = requireNotNull(bottom.chatBarBounds)

                    // Zero collisions between neighboring slots
                    assertFalse("Top-start overlaps top-end ($label)", topStart.overlaps(top.topEndBounds))
                    assertFalse("Movement pad overlaps action cluster ($label)", bottom.movementPadBounds.overlaps(bottom.actionClusterBounds))
                    assertFalse("Movement pad overlaps chat bar ($label)", bottom.movementPadBounds.overlaps(chatBar))
                    assertFalse("Action cluster overlaps chat bar ($label)", bottom.actionClusterBounds.overlaps(chatBar))
                    assertFalse("Minimap overlaps top-start ($label)", minimap.overlaps(topStart))
                    assertFalse("Minimap overlaps top-end ($label)", minimap.overlaps(top.topEndBounds))

                    // Every slot stays within viewport bounds
                    for ((name, rect) in listOf(
                        "topStart" to topStart,
                        "topEnd" to top.topEndBounds,
                        "minimap" to minimap,
                        "movementPad" to bottom.movementPadBounds,
                        "actionCluster" to bottom.actionClusterBounds,
                        "chatBar" to chatBar,
                    )) {
                        assertTrue("$name left < 0 ($label): $rect", rect.left >= -0.01f)
                        assertTrue("$name top < 0 ($label): $rect", rect.top >= -0.01f)
                        assertTrue("$name right > $width ($label): $rect", rect.right <= width + 0.01f)
                        assertTrue("$name bottom > $height ($label): $rect", rect.bottom <= height + 0.01f)
                    }

                    // Short 720x360dp landscape falls back to 48dp minimap pill whenever bottom clusters stack
                    // or extra padding constrains vertical space; at 75% scale with 0dp padding, inline bottom
                    // placement frees 222dp (>= 212dp min expanded minimap) while keeping zero overlap.
                    if (height < HUD_SHORT_VIEWPORT_MAX_HEIGHT.value && (scale >= 1.0f || padding > 0f)) {
                        assertTrue(
                            "720x360dp must collapse minimap to 48dp pill ($label)",
                            top.minimapCollapsedToPill && minimap.height == HUD_MINIMAP_COLLAPSED_PILL_HEIGHT.value,
                        )
                    } else if (height < HUD_SHORT_VIEWPORT_MAX_HEIGHT.value) {
                        assertFalse("Minimap overlaps action cluster ($label)", minimap.overlaps(bottom.actionClusterBounds))
                        assertFalse("Minimap overlaps movement pad ($label)", minimap.overlaps(bottom.movementPadBounds))
                    }
                }
            }
        }
    }

    @Test
    fun defaultClusterPositionsPreserveThumbstickPlacementMirroringAndAutoHide() {
        val leftPad = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.MOVEMENT_PAD, ThumbstickPlacement.LEFT)
        val leftActions = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.ACTION_CLUSTER, ThumbstickPlacement.LEFT)
        assertEquals(0f, leftPad.x, 1e-4f)
        assertEquals(1f, leftActions.x, 1e-4f)

        val rightPad = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.MOVEMENT_PAD, ThumbstickPlacement.RIGHT)
        val rightActions = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.ACTION_CLUSTER, ThumbstickPlacement.RIGHT)
        assertEquals(1f, rightPad.x, 1e-4f)
        assertEquals(0f, rightActions.x, 1e-4f)

        val autoHideSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.AUTO_HIDE)
        assertTrue(autoHideSlots.autoHideWhenIdle)
        val autoHidePad = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.MOVEMENT_PAD, ThumbstickPlacement.AUTO_HIDE)
        assertEquals(0f, autoHidePad.x, 1e-4f)
    }

    @Test
    fun perClusterScalesProportionallyResizeEachClusterAndPreserveDefaultViewportGuardrail() {
        val small = app.linkpoint.viewer.data.HudOverlayLayoutSettings(
            movementPadScale = 0.75f,
            actionClusterScale = 0.75f,
            chatBarScale = 0.75f,
            minimapScale = 0.75f,
            perfOverlayScale = 0.75f,
        )
        val normal = app.linkpoint.viewer.data.HudOverlayLayoutSettings.DEFAULT
        val large = app.linkpoint.viewer.data.HudOverlayLayoutSettings(
            movementPadScale = 1.40f,
            actionClusterScale = 1.40f,
            chatBarScale = 1.40f,
            minimapScale = 1.40f,
            perfOverlayScale = 1.40f,
        )

        // Minimap scales smoothly on tablet 1024x768dp
        val mmSmall = computeMinimapBudget(1024.dp, 500.dp, scale = small.minimapScale)
        val mmNormal = computeMinimapBudget(1024.dp, 500.dp, scale = normal.minimapScale)
        val mmLarge = computeMinimapBudget(1024.dp, 500.dp, scale = large.minimapScale)
        assertTrue("Minimap width should grow with scale: $mmSmall < $mmNormal < $mmLarge", mmSmall.widthDp < mmNormal.widthDp && mmNormal.widthDp < mmLarge.widthDp)
        assertTrue("Minimap canvas should grow with scale: $mmSmall < $mmNormal < $mmLarge", mmSmall.canvasSizeDp < mmNormal.canvasSizeDp && mmNormal.canvasSizeDp < mmLarge.canvasSizeDp)

        // Joystick diameter scales smoothly on tablet 1024x768dp
        val joySmall = computeJoystickDiameter(1024.dp, 768.dp, scale = small.movementPadScale)
        val joyNormal = computeJoystickDiameter(1024.dp, 768.dp, scale = normal.movementPadScale)
        val joyLarge = computeJoystickDiameter(1024.dp, 768.dp, scale = large.movementPadScale)
        assertTrue("Joystick diameter should grow with scale: $joySmall < $joyNormal < $joyLarge", joySmall < joyNormal && joyNormal < joyLarge)

        // Chat bar max width scales smoothly on tablet 1024x768dp
        val chatSmall = computeChatBarMaxWidthDp(1024.dp, scale = small.chatBarScale)
        val chatNormal = computeChatBarMaxWidthDp(1024.dp, scale = normal.chatBarScale)
        val chatLarge = computeChatBarMaxWidthDp(1024.dp, scale = large.chatBarScale)
        assertTrue("Chat bar width should grow with scale: $chatSmall < $chatNormal < $chatLarge", chatSmall < chatNormal && chatNormal < chatLarge)

        // Perf overlay width scales smoothly on tablet 1024x768dp
        val perfSmall = computeTopStartAvailableWidth(1024.dp, topStartEndPadding = 120.dp, perfOverlayScale = small.perfOverlayScale)
        val perfNormal = computeTopStartAvailableWidth(1024.dp, topStartEndPadding = 120.dp, perfOverlayScale = normal.perfOverlayScale)
        val perfLarge = computeTopStartAvailableWidth(1024.dp, topStartEndPadding = 120.dp, perfOverlayScale = large.perfOverlayScale)
        assertTrue("Perf overlay width should grow with scale: $perfSmall < $perfNormal < $perfLarge", perfSmall < perfNormal && perfNormal < perfLarge)

        // Default 100% layout on 1024x768dp keeps >= 85% unobstructed 3D viewport when minimap is hidden (standard default chrome).
        // Note: topStartBounds represents the full reserved slot width; actual essentials chips (Region + Tools) occupy <= 240dp.
        val defaultTop = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            zenMode = false,
            minimapVisible = false,
            layoutSettings = normal,
        )
        val defaultBottom = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            chatBarVisible = true,
            layoutSettings = normal,
        )
        val topEssentialsWidth = defaultTop.topStartBounds?.width?.coerceAtMost(240f) ?: 0f
        val topArea = (topEssentialsWidth * (defaultTop.topStartBounds?.height ?: 0f)) +
            (defaultTop.topEndBounds.width * defaultTop.topEndBounds.height)
        val bottomArea = (defaultBottom.movementPadBounds.width * defaultBottom.movementPadBounds.height) +
            (defaultBottom.actionClusterBounds.width * defaultBottom.actionClusterBounds.height) +
            (defaultBottom.chatBarBounds?.let { it.width * it.height } ?: 0f)
        val totalViewportArea = 1024f * 768f
        val unobstructedRatio = 1f - ((topArea + bottomArea) / totalViewportArea)
        assertTrue(
            "Default 1.0f layout must preserve >= 85% unobstructed 3D viewport (got ${(unobstructedRatio * 100f)}%)",
            unobstructedRatio >= 0.85f,
        )
    }

    @Test
    fun bottomCenterBandCollapsesWhenBothBottomClustersAreHiddenOrMovedAway() {
        // Both bottom clusters hidden: collapses to hudBottomClearance even when minClusterHeight is non-zero.
        val bothHidden = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 0.dp,
            measuredActionClusterHeight = 0.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
            minClusterHeight = 208.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 152.dp,
            measuredActionClusterWidth = 166.dp,
            movementPadVisible = false,
            actionClusterVisible = false,
        )
        assertEquals(70.dp, bothHidden)

        // Moved clusters: absent or bottom-row positions remain at bottom; upper rows leave bottom row.
        assertTrue(isBottomClusterInBottomRow(null))
        assertTrue(isBottomClusterInBottomRow(Hud2dClusterPosition(0f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)))
        assertTrue(isBottomClusterInBottomRow(Hud2dClusterPosition(1f, 1f)))
        assertFalse(isBottomClusterInBottomRow(Hud2dClusterPosition(0f, 4f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)))
        assertFalse(isBottomClusterInBottomRow(Hud2dClusterPosition(0.5f, 0.5f)))
        assertFalse(isBottomClusterInBottomRow(Hud2dClusterPosition(1f, 0f)))

        val movedMovementPad = Hud2dClusterPosition(0f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
        val movedActionCluster = Hud2dClusterPosition(1f, 2f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
        val movementAtBottom = isBottomClusterInBottomRow(movedMovementPad)
        val actionAtBottom = isBottomClusterInBottomRow(movedActionCluster)
        val bothMoved = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 160.dp,
            measuredActionClusterHeight = 102.dp,
            isCompactPhone = true,
            bottomClustersVisible = movementAtBottom || actionAtBottom,
            minClusterHeight = 152.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 152.dp,
            measuredActionClusterWidth = 166.dp,
            movementPadVisible = movementAtBottom,
            actionClusterVisible = actionAtBottom,
        )
        assertEquals(70.dp, bothMoved)
    }

    @Test
    fun bottomCenterBandUsesOnlyVisibleBottomClusterHeightAndWidth() {
        // Compact phone with only Action Cluster visible: ignores hidden Movement Pad height (192dp)
        // and uses Action Cluster measured height (48dp) + 8dp gutter.
        val onlyActionCompact = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 192.dp,
            measuredActionClusterHeight = 48.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
            minClusterHeight = 48.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 152.dp,
            measuredActionClusterWidth = 156.dp,
            movementPadVisible = false,
            actionClusterVisible = true,
        )
        assertEquals(70.dp + 48.dp + HUD_SLOT_VERTICAL_GUTTER, onlyActionCompact)

        // Compact phone with only Action Cluster visible before measurement (0dp): uses minimum fallback (48dp).
        val onlyActionPreMeasure = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 0.dp,
            measuredActionClusterHeight = 0.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
            minClusterHeight = 48.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 152.dp,
            measuredActionClusterWidth = 156.dp,
            movementPadVisible = false,
            actionClusterVisible = true,
        )
        assertEquals(70.dp + 48.dp + HUD_SLOT_VERTICAL_GUTTER, onlyActionPreMeasure)

        // Compact phone with only Movement Pad visible: ignores hidden Action Cluster height (160dp).
        val onlyMovementCompact = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 104.dp,
            measuredActionClusterHeight = 160.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
            minClusterHeight = 48.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 104.dp,
            measuredActionClusterWidth = 166.dp,
            movementPadVisible = true,
            actionClusterVisible = false,
        )
        assertEquals(70.dp + 104.dp + HUD_SLOT_VERTICAL_GUTTER, onlyMovementCompact)

        // 600dp viewport where wide Action Cluster (312dp) would crowd Stand button, but Action Cluster
        // is hidden or moved away: narrow Movement Pad (156dp) leaves ample horizontal clearance so Stand stays on bottom row.
        val wideOnlyMovement = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 192.dp,
            measuredActionClusterHeight = 102.dp,
            isCompactPhone = false,
            bottomClustersVisible = true,
            viewportWidthDp = 600.dp,
            measuredMovementPadWidth = 156.dp,
            measuredActionClusterWidth = 312.dp,
            movementPadVisible = true,
            actionClusterVisible = false,
        )
        assertEquals(70.dp, wideOnlyMovement)
    }

    @Test
    fun movementPadFallbackScalesDpadAndPreservesTouchTargetFloorBelowOne() {
        // Below 1.0f scale (0.75f): preserves 48dp button floor -> 152dp D-pad + 48dp toolbar + 8dp spacing = 208dp.
        val (smallW, smallH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 0.75f,
        )
        assertEquals(152.dp, smallW)
        assertEquals(208.dp, smallH)

        // Default 1.0f scale: 152dp D-pad + 48dp toolbar + 8dp spacing = 208dp.
        val (defaultW, defaultH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 1.0f,
        )
        assertEquals(152.dp, defaultW)
        assertEquals(208.dp, defaultH)

        // Scaled up 1.25f: button = 60dp -> D-pad = 60 * 3 + 8 = 188dp, toolbar = 60dp, total = 60 + 8 + 188 = 256dp.
        val (scaledW, scaledH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 1.25f,
        )
        assertEquals(188.dp, scaledW)
        assertEquals(256.dp, scaledH)

        // Auto-hidden unrevealed reveal button also scales above 1.0f and keeps 48dp floor below 1.0f.
        val (hiddenSmallW, hiddenSmallH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 0.75f,
        )
        assertEquals(48.dp, hiddenSmallW)
        assertEquals(48.dp, hiddenSmallH)

        val (hiddenLargeW, hiddenLargeH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 1.25f,
        )
        assertEquals(60.dp, hiddenLargeW)
        assertEquals(60.dp, hiddenLargeH)
    }

    @Test
    fun resolveDockedBottomCenterBandBottomPaddingGatesVisibilityPlacementAndScaledDpad() {
        val hudBottomClearance = 78.dp
        // Both hidden -> collapses directly to hudBottomClearance.
        assertEquals(
            hudBottomClearance,
            resolveDockedBottomCenterBandBottomPadding(
                showMovementPad = false,
                showActionCluster = false,
                hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
                isNarrowActionStack = true,
                useDpad = true,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                viewportWidthDp = 360.dp,
                isCompactPhone = true,
                imeVisible = false,
                isSeated = true,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                hudAdjustActive = false,
                actionChipMinHeight = 48.dp,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadWidth = Dp.Unspecified,
                measuredMovementPadHeight = 0.dp,
                measuredActionClusterWidth = Dp.Unspecified,
                measuredActionClusterHeight = 0.dp,
                extraHudPadH = 0.dp,
                trailingDrawerClearance = 0.dp,
            ),
        )

        // Only action cluster at bottom (movement pad hidden) -> uses actionChipMinHeight (48dp), not D-pad height.
        assertEquals(
            hudBottomClearance + 48.dp + HUD_SLOT_VERTICAL_GUTTER,
            resolveDockedBottomCenterBandBottomPadding(
                showMovementPad = false,
                showActionCluster = true,
                hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
                isNarrowActionStack = true,
                useDpad = true,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                viewportWidthDp = 360.dp,
                isCompactPhone = true,
                imeVisible = false,
                isSeated = true,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                hudAdjustActive = false,
                actionChipMinHeight = 48.dp,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadWidth = Dp.Unspecified,
                measuredMovementPadHeight = 0.dp,
                measuredActionClusterWidth = Dp.Unspecified,
                measuredActionClusterHeight = 0.dp,
                extraHudPadH = 0.dp,
                trailingDrawerClearance = 0.dp,
            ),
        )

        // Scaled D-pad (1.25f -> 256dp fallback) at bottom -> clears scaled fallback height.
        assertEquals(
            hudBottomClearance + 256.dp + HUD_SLOT_VERTICAL_GUTTER,
            resolveDockedBottomCenterBandBottomPadding(
                showMovementPad = true,
                showActionCluster = false,
                hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT.copy(movementPadScale = 1.25f),
                isNarrowActionStack = true,
                useDpad = true,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                viewportWidthDp = 360.dp,
                isCompactPhone = true,
                imeVisible = false,
                isSeated = true,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                hudAdjustActive = false,
                actionChipMinHeight = 48.dp,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadWidth = Dp.Unspecified,
                measuredMovementPadHeight = 0.dp,
                measuredActionClusterWidth = Dp.Unspecified,
                measuredActionClusterHeight = 0.dp,
                extraHudPadH = 0.dp,
                trailingDrawerClearance = 0.dp,
            ),
        )
    }

    @Test
    fun perfOverlayWidthCeilingAndTopStartAvailableWidthScaleUpTo140Percent() {
        assertEquals(270.dp, computePerfOverlayMaxWidthCeiling(0.75f))
        assertEquals(360.dp, computePerfOverlayMaxWidthCeiling(1.0f))
        assertEquals(504.dp, computePerfOverlayMaxWidthCeiling(1.40f))
        // Clamps out-of-range scales safely to 0.75x..1.40x.
        assertEquals(270.dp, computePerfOverlayMaxWidthCeiling(0.20f))
        assertEquals(504.dp, computePerfOverlayMaxWidthCeiling(2.50f))

        val wideSmall = computeTopStartAvailableWidth(
            viewportWidthDp = 1024.dp,
            topStartEndPadding = 120.dp,
            perfOverlayScale = 0.75f,
        )
        val wideNormal = computeTopStartAvailableWidth(
            viewportWidthDp = 1024.dp,
            topStartEndPadding = 120.dp,
            perfOverlayScale = 1.0f,
        )
        val wideLarge = computeTopStartAvailableWidth(
            viewportWidthDp = 1024.dp,
            topStartEndPadding = 120.dp,
            perfOverlayScale = 1.40f,
        )
        assertEquals(270.dp, wideSmall)
        assertEquals(360.dp, wideNormal)
        assertEquals(504.dp, wideLarge)
        assertTrue("1.40x perf overlay width ($wideLarge) must exceed 360.dp base cap", wideLarge > HUD_PERF_OVERLAY_MAX_WIDTH)

        // Viewport-capped 360dp phone still respects the remaining horizontal budget.
        val phoneLarge = computeTopStartAvailableWidth(
            viewportWidthDp = 360.dp,
            topStartEndPadding = 64.dp,
            perfOverlayScale = 1.40f,
        )
        assertEquals(288.dp, phoneLarge)
    }

    @Test
    fun computePerfOverlayMaxHeightDpBoundsHeightOnShortLandscapePhones() {
        // 720x360dp landscape phone: capped at 45% of 360dp = 162dp.
        val landscapeMaxHeight = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 64.dp,
            bottomClearanceDp = 70.dp,
        )
        assertEquals(162.dp, landscapeMaxHeight)

        // When bottom/top clearance leaves less than 45%, remaining clearance wins.
        val tightRemaining = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 110.dp,
            bottomClearanceDp = 140.dp,
        )
        assertEquals(102.dp, tightRemaining)

        // Extreme tightness preserves the 48dp minimum touch target floor.
        val extremeTight = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 160.dp,
            bottomClearanceDp = 190.dp,
        )
        assertEquals(HUD_MIN_TOUCH_TARGET, extremeTight)
    }

    @Test
    fun computePerfLagTopOffsetDpShiftsBelowTopEndControlsOnNarrow360dpPhoneWhenTopBarHidden() {
        // 360dp phone with Top Essentials hidden: WorldHudRestoreControls + Zen toggle take ~220dp -> end padding 228dp.
        val narrowEndPadding = computeHudTopStartEndPadding(measuredTopEndWidth = 220.dp)
        assertTrue(
            "360dp phone with hidden top bar and 220dp restore controls must offset PERF_LAG below row one",
            shouldOffsetPerfLagBelowTopEnd(
                showTopEssentialsBar = false,
                viewportWidthDp = 360.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )
        // Before first measurement (0dp), falls back to HUD_MIN_TOP_BAR_HEIGHT + extraHudPadTop + 6dp.
        assertEquals(
            HUD_MIN_TOP_BAR_HEIGHT + 6.dp,
            computePerfLagTopOffsetDp(
                showTopEssentialsBar = false,
                measuredTopEssentialsHeightDp = 0.dp,
                measuredTopEndHeightDp = 0.dp,
                viewportWidthDp = 360.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )
        // After measuring Top-End row at 64dp with 8dp extra top padding, clears it by 6dp.
        assertEquals(
            78.dp,
            computePerfLagTopOffsetDp(
                showTopEssentialsBar = false,
                measuredTopEssentialsHeightDp = 0.dp,
                measuredTopEndHeightDp = 72.dp,
                viewportWidthDp = 360.dp,
                topStartEndPadding = narrowEndPadding,
                extraHudPadTop = 8.dp,
            ),
        )

        // Wide 720dp landscape phone has ample row-one width (>= 148dp) beside Top-End controls.
        assertFalse(
            shouldOffsetPerfLagBelowTopEnd(
                showTopEssentialsBar = false,
                viewportWidthDp = 720.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )
        assertEquals(
            8.dp,
            computePerfLagTopOffsetDp(
                showTopEssentialsBar = false,
                measuredTopEssentialsHeightDp = 0.dp,
                measuredTopEndHeightDp = 64.dp,
                viewportWidthDp = 720.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )

        // When Top Essentials bar is visible, PERF_LAG sits below measuredTopEssentialsHeightDp + 6dp.
        assertEquals(
            62.dp,
            computePerfLagTopOffsetDp(
                showTopEssentialsBar = true,
                measuredTopEssentialsHeightDp = 56.dp,
                measuredTopEndHeightDp = 64.dp,
                viewportWidthDp = 360.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )
    }

    @Test
    fun dockedViewportDetentMathResolveDragOutcomeDismissesFromPeekAndSnapsFromExpandedOrCompact() {
        val viewportHeight = 891.dp

        // Downward fling from PEEK dismisses the active docked tool.
        assertEquals(
            DockedViewportDragOutcome.Dismiss,
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.PEEK,
                dragDeltaDp = 12.dp,
                velocityPxPerSec = DockedViewportDetentMath.FLING_VELOCITY_THRESHOLD_PX_PER_SEC,
                viewportHeight = viewportHeight,
            ),
        )

        // Deep downward drag past threshold from PEEK dismisses even at zero release velocity.
        assertEquals(
            DockedViewportDragOutcome.Dismiss,
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.PEEK,
                dragDeltaDp = DockedViewportDetentMath.DISMISS_DRAG_THRESHOLD_DP.dp,
                velocityPxPerSec = 0f,
                viewportHeight = viewportHeight,
            ),
        )

        // Small downward nudge below threshold from PEEK stays at PEEK.
        assertEquals(
            DockedViewportDragOutcome.Snap(DockedViewportDetent.PEEK),
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.PEEK,
                dragDeltaDp = 24.dp,
                velocityPxPerSec = 100f,
                viewportHeight = viewportHeight,
            ),
        )

        // Upward fling from PEEK expands to COMPACT instead of dismissing.
        assertEquals(
            DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.PEEK,
                dragDeltaDp = (-20).dp,
                velocityPxPerSec = -DockedViewportDetentMath.FLING_VELOCITY_THRESHOLD_PX_PER_SEC,
                viewportHeight = viewportHeight,
            ),
        )

        // Downward fling from EXPANDED snaps to COMPACT rather than dismissing.
        assertEquals(
            DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.EXPANDED,
                dragDeltaDp = 32.dp,
                velocityPxPerSec = 900f,
                viewportHeight = viewportHeight,
            ),
        )

        // Downward fling or deep drag from COMPACT snaps to PEEK rather than dismissing.
        assertEquals(
            DockedViewportDragOutcome.Snap(DockedViewportDetent.PEEK),
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.COMPACT,
                dragDeltaDp = 180.dp,
                velocityPxPerSec = 900f,
                viewportHeight = viewportHeight,
            ),
        )
    }

    @Test
    fun dockedViewportDetentMathScalesCompactLandscapeFloorsAndPreservesPortraitDetents() {
        // Portrait heights (>= 480dp) remain unchanged.
        assertEquals(112.dp, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, 891.dp))
        assertEquals(891.dp * 0.36f, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, 891.dp))
        assertEquals(891.dp * 0.56f, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, 891.dp))
        assertEquals(915.dp * 0.36f, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, 915.dp))
        assertEquals(915.dp * 0.56f, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, 915.dp))

        // Compact landscape viewports (320dp, 360dp, 412dp) stay near 36% compact and 56% expanded.
        for (viewportHeight in listOf(320.dp, 360.dp, 412.dp)) {
            val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewportHeight)
            val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight)
            assertTrue(
                "COMPACT ($compactH) on $viewportHeight must stay near 36% (<= 40%)",
                compactH.value / viewportHeight.value <= 0.40f,
            )
            assertTrue(
                "COMPACT ($compactH) on $viewportHeight must preserve readable floor (>= 112dp)",
                compactH >= 112.dp,
            )
            assertEquals(
                "EXPANDED on $viewportHeight should match nominal 56% proportion",
                viewportHeight.value * 0.56f,
                expandedH.value,
                0.5f,
            )
        }

        // Strict ordering PEEK <= COMPACT <= EXPANDED <= viewportHeight on all positive viewports.
        for (viewportHeight in listOf(50.dp, 100.dp, 200.dp, 280.dp, 320.dp, 360.dp, 412.dp, 480.dp, 891.dp, 915.dp)) {
            val peekH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, viewportHeight)
            val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewportHeight)
            val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight)
            assertTrue("Expected PEEK ($peekH) <= COMPACT ($compactH) at $viewportHeight", peekH <= compactH)
            assertTrue("Expected COMPACT ($compactH) <= EXPANDED ($expandedH) at $viewportHeight", compactH <= expandedH)
            assertTrue("Expected EXPANDED ($expandedH) <= viewport ($viewportHeight)", expandedH <= viewportHeight)
        }

        // Compact landscape heights (280dp, 296dp, 360dp) keep PEEK < COMPACT < EXPANDED <= viewportHeight
        // with at least 32dp separation between adjacent detents and usable body height below the 48dp handle.
        for (viewportHeight in listOf(280.dp, 296.dp, 360.dp)) {
            val peekH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, viewportHeight)
            val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewportHeight)
            val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight)
            assertTrue("Expected PEEK ($peekH) < COMPACT ($compactH) at $viewportHeight", peekH < compactH)
            assertTrue("Expected COMPACT ($compactH) < EXPANDED ($expandedH) at $viewportHeight", compactH < expandedH)
            assertTrue("Expected EXPANDED ($expandedH) <= viewport ($viewportHeight)", expandedH <= viewportHeight)
            assertTrue(
                "Expected COMPACT - PEEK >= 32dp at $viewportHeight, got ${compactH - peekH}",
                compactH - peekH >= 32.dp,
            )
            assertTrue(
                "Expected EXPANDED - COMPACT >= 32dp at $viewportHeight, got ${expandedH - compactH}",
                expandedH - compactH >= 32.dp,
            )
            assertTrue(
                "Expected COMPACT ($compactH) to leave >= 60dp body height below 48dp handle at $viewportHeight",
                compactH - 48.dp >= 60.dp,
            )

            // Upward fling from PEEK snaps to COMPACT; upward fling from COMPACT snaps to EXPANDED.
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.PEEK,
                    dragDeltaDp = (-12).dp,
                    velocityPxPerSec = -900f,
                    viewportHeight = viewportHeight,
                ),
            )
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.EXPANDED),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.COMPACT,
                    dragDeltaDp = (-12).dp,
                    velocityPxPerSec = -900f,
                    viewportHeight = viewportHeight,
                ),
            )
            // Downward fling from EXPANDED snaps to COMPACT; downward fling from COMPACT snaps to PEEK.
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.EXPANDED,
                    dragDeltaDp = 12.dp,
                    velocityPxPerSec = 900f,
                    viewportHeight = viewportHeight,
                ),
            )
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.PEEK),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.COMPACT,
                    dragDeltaDp = 12.dp,
                    velocityPxPerSec = 900f,
                    viewportHeight = viewportHeight,
                ),
            )
        }
    }

    @Test
    fun dockedViewportDetentMathResolveDragOutcomeSupportsSingleSwipeDismissAndStepDownSnap() {
        for (viewportHeight in listOf(320.dp, 360.dp, 891.dp)) {
            val peekH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, viewportHeight)
            val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewportHeight)
            val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight)

            // Dragging past PEEK by DISMISS_DRAG_THRESHOLD_DP dismisses in one gesture even at zero velocity.
            assertEquals(
                DockedViewportDragOutcome.Dismiss,
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.COMPACT,
                    dragDeltaDp = (compactH - peekH) + DockedViewportDetentMath.DISMISS_DRAG_THRESHOLD_DP.dp,
                    velocityPxPerSec = 0f,
                    viewportHeight = viewportHeight,
                ),
            )
            assertEquals(
                DockedViewportDragOutcome.Dismiss,
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.EXPANDED,
                    dragDeltaDp = (expandedH - peekH) + DockedViewportDetentMath.DISMISS_DRAG_THRESHOLD_DP.dp,
                    velocityPxPerSec = 0f,
                    viewportHeight = viewportHeight,
                ),
            )

            // Fast downward dismiss fling dismisses in one gesture from COMPACT or EXPANDED.
            assertEquals(
                DockedViewportDragOutcome.Dismiss,
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.COMPACT,
                    dragDeltaDp = 24.dp,
                    velocityPxPerSec = DockedViewportDetentMath.DISMISS_FLING_VELOCITY_THRESHOLD_PX_PER_SEC,
                    viewportHeight = viewportHeight,
                ),
            )
            assertEquals(
                DockedViewportDragOutcome.Dismiss,
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.EXPANDED,
                    dragDeltaDp = 24.dp,
                    velocityPxPerSec = DockedViewportDetentMath.DISMISS_FLING_VELOCITY_THRESHOLD_PX_PER_SEC,
                    viewportHeight = viewportHeight,
                ),
            )

            // Moderate downward fling from EXPANDED preserves step-down snap to COMPACT.
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.EXPANDED,
                    dragDeltaDp = 16.dp,
                    velocityPxPerSec = 900f,
                    viewportHeight = viewportHeight,
                ),
            )
        }
    }

    @Test
    fun oneHandedHudSettingsPersistModeSwapHandAndPreserveCustomClusterPositions() {
        val customPos = mapOf(
            Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0.15f, 0.80f),
            Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(0.10f, 0.05f),
        )
        val base = HudOverlayLayoutSettings.DEFAULT.copy(clusterPositions = customPos)
        assertEquals(OneHandedHudMode.OFF, base.oneHandedMode)

        val right = base.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
        assertEquals(OneHandedHudMode.RIGHT_THUMB, right.oneHandedMode)
        assertFalse("Non-OFF one-handed mode must not be considered default", right.isDefault)
        assertEquals("Enabling one-handed mode must preserve custom 2D clusterPositions", customPos, right.clusterPositions)

        val swappedLeft = right.withSwappedOneHandedHand()
        assertEquals(OneHandedHudMode.LEFT_THUMB, swappedLeft.oneHandedMode)
        assertEquals(customPos, swappedLeft.clusterPositions)

        val swappedBackRight = swappedLeft.withSwappedOneHandedHand()
        assertEquals(OneHandedHudMode.RIGHT_THUMB, swappedBackRight.oneHandedMode)

        val disabled = swappedBackRight.withOneHandedMode(OneHandedHudMode.OFF)
        assertEquals(OneHandedHudMode.OFF, disabled.oneHandedMode)
        assertEquals("Returning to OFF must preserve custom 2D clusterPositions", customPos, disabled.clusterPositions)

        assertEquals(OneHandedHudMode.OFF, OneHandedHudMode.OFF.swapped())
        assertEquals(OneHandedHudMode.OFF, OneHandedHudMode.fromKey("unknown_key"))
        assertEquals(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.fromKey("left_thumb"))
        assertEquals(OneHandedHudMode.RIGHT_THUMB, OneHandedHudMode.fromKey("right_thumb"))
    }

    @Test
    fun resolveEffectiveOneHandedHudModeActivatesOnlyOnCompactPortraitPhones() {
        val compactPortrait = classifyLinkpointWindowClass(widthDp = 390f, heightDp = 844f)
        val landscapePhone = classifyLinkpointWindowClass(widthDp = 844f, heightDp = 390f)
        val tabletPortrait = classifyLinkpointWindowClass(widthDp = 800f, heightDp = 1280f)
        val foldableBook = classifyLinkpointWindowClass(
            widthDp = 390f,
            heightDp = 844f,
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 520, bottom = 1200),
                isSeparating = true,
            ),
        )
        val foldableTabletop = classifyLinkpointWindowClass(
            widthDp = 390f,
            heightDp = 844f,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 500, right = 1200, bottom = 520),
                isSeparating = true,
            ),
        )
        val desktopFloaters = classifyLinkpointWindowClass(
            widthDp = 1280f,
            heightDp = 800f,
            desktopFloatersEnabled = true,
        )

        assertEquals(
            OneHandedHudMode.RIGHT_THUMB,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, compactPortrait),
        )
        assertEquals(
            OneHandedHudMode.LEFT_THUMB,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.LEFT_THUMB, compactPortrait),
        )
        assertEquals(
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.OFF, compactPortrait),
        )
        assertEquals(
            "One-handed mode must suspend during 2D layout edit mode",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, compactPortrait, hud2dEditLayoutMode = true),
        )
        assertEquals(
            "One-handed mode must suspend on landscape phones",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, landscapePhone),
        )
        assertEquals(
            "One-handed mode must suspend on tablets",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, tabletPortrait),
        )
        assertEquals(
            "One-handed mode must suspend on foldable BOOK posture",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, foldableBook),
        )
        assertEquals(
            "One-handed mode must suspend on foldable TABLETOP posture",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, foldableTabletop),
        )
        assertEquals(
            "One-handed mode must suspend on desktop floaters",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, desktopFloaters),
        )
    }

    @Test
    fun oneHandedSlotResolutionDocksMovementAndActionClusterOnActiveThumbSide() {
        for (placement in ThumbstickPlacement.entries) {
            val rightSlots = WorldHudSlotLayout.resolve(placement, OneHandedHudMode.RIGHT_THUMB)
            assertTrue(rightSlots.isOneHandedActive)
            assertEquals(androidx.compose.ui.Alignment.BottomEnd, rightSlots.movementPadAlignment)
            assertEquals(androidx.compose.ui.Alignment.End, rightSlots.movementPadHorizontalAlignment)
            assertEquals(androidx.compose.ui.Alignment.BottomEnd, rightSlots.camFlyAlignment)
            assertEquals(androidx.compose.ui.Alignment.End, rightSlots.camFlyHorizontalAlignment)

            val leftSlots = WorldHudSlotLayout.resolve(placement, OneHandedHudMode.LEFT_THUMB)
            assertTrue(leftSlots.isOneHandedActive)
            assertEquals(androidx.compose.ui.Alignment.BottomStart, leftSlots.movementPadAlignment)
            assertEquals(androidx.compose.ui.Alignment.Start, leftSlots.movementPadHorizontalAlignment)
            assertEquals(androidx.compose.ui.Alignment.BottomStart, leftSlots.camFlyAlignment)
            assertEquals(androidx.compose.ui.Alignment.Start, leftSlots.camFlyHorizontalAlignment)
        }
    }

    @Test
    fun solveOneHandedSlotsKeepsControlsOverlapFreeInLowerThumbZoneAndMirrorsCleanly() {
        val viewports = listOf(390f to 844f, 360f to 780f)
        for ((width, height) in viewports) {
            val rightSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
            val leftSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.LEFT_THUMB)

            val rightGeom = requireNotNull(
                WorldHudSlotLayout.solveOneHandedSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    layoutSettings = rightSettings,
                    hasWornHud = true,
                    chatBarVisible = true,
                    bannerActive = true,
                    bannerHeightDp = 56f,
                    mcpKillSwitchVisible = true,
                ),
            )
            val leftGeom = requireNotNull(
                WorldHudSlotLayout.solveOneHandedSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    layoutSettings = leftSettings,
                    hasWornHud = true,
                    chatBarVisible = true,
                    bannerActive = true,
                    bannerHeightDp = 56f,
                    mcpKillSwitchVisible = true,
                ),
            )

            for (geom in listOf(rightGeom, leftGeom)) {
                val label = "${width.toInt()}x${height.toInt()} ${geom.effectiveMode}"
                val pad = requireNotNull(geom.movementPadBounds)
                val action = requireNotNull(geom.actionClusterBounds)
                val rail = geom.utilityRailBounds
                val banner = requireNotNull(geom.bannerBounds)
                val chat = requireNotNull(geom.chatBarBounds)

                assertFalse("Action cluster must not overlap movement pad ($label)", action.overlaps(pad))
                assertTrue("Action cluster must stack >= 8dp above movement pad ($label)", action.verticalGapTo(pad) >= 8f)
                assertFalse("Utility rail must not overlap movement pad ($label)", rail.overlaps(pad))
                assertFalse("Utility rail must not overlap action cluster ($label)", rail.overlaps(action))
                assertFalse("Banner must not overlap movement pad ($label)", banner.overlaps(pad))
                assertFalse("Banner must not overlap action cluster ($label)", banner.overlaps(action))
                assertFalse("Banner must not overlap utility rail ($label)", banner.overlaps(rail))
                assertFalse("Movement pad must not overlap chat bar ($label)", pad.overlaps(chat))
                assertFalse("Utility rail must not overlap chat bar ($label)", rail.overlaps(chat))
                assertTrue("Banner must sit >= 8dp above thumb dock ($label)", banner.verticalGapTo(action) >= 8f)
                assertTrue("Banner must sit >= 8dp above utility rail ($label)", banner.verticalGapTo(rail) >= 8f)
                assertTrue("Utility rail must remain inside viewport horizontal bounds ($label)", rail.left >= 0f && rail.right <= width)
            }

            // Verify exact horizontal mirroring between RIGHT_THUMB and LEFT_THUMB.
            val rPad = requireNotNull(rightGeom.movementPadBounds)
            val lPad = requireNotNull(leftGeom.movementPadBounds)
            assertEquals("Mirrored movement pad left/right on ${width.toInt()}dp", width - rPad.right, lPad.left, 1e-2f)
            assertEquals("Mirrored utility rail left/right on ${width.toInt()}dp", width - rightGeom.utilityRailBounds.right, leftGeom.utilityRailBounds.left, 1e-2f)
        }

        // Suspended on landscape phone and 2D edit mode.
        assertEquals(
            null,
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 844f,
                viewportHeightDp = 390f,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB),
            ),
        )
        assertEquals(
            null,
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 390f,
                viewportHeightDp = 844f,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB),
                hud2dEditLayoutMode = true,
            ),
        )
    }

    @Test
    fun scaledForHudOverlayClampsToMinMetadataDpFloorAndPreservesUnclampedPacks() {
        val base12 = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)

        // Terminal pack floor (minMetadataDp = 12): 0.75x scale must not shrink below 12.sp / 16.sp.
        val terminalScaledDown = base12.scaledForHudOverlay(scale = 0.75f, minMetadataDp = 12)
        assertEquals(12f, terminalScaledDown.fontSize.value, 1e-3f)
        assertEquals(16f, terminalScaledDown.lineHeight.value, 1e-3f)

        // Default pack (minMetadataDp = 0): 0.75x scale preserves 9.sp / 12.sp.
        val defaultScaledDown = base12.scaledForHudOverlay(scale = 0.75f, minMetadataDp = 0)
        assertEquals(9f, defaultScaledDown.fontSize.value, 1e-3f)
        assertEquals(12f, defaultScaledDown.lineHeight.value, 1e-3f)

        // Default argument (minMetadataDp omitted) matches minMetadataDp = 0.
        val omittedFloor = base12.scaledForHudOverlay(scale = 0.75f)
        assertEquals(9f, omittedFloor.fontSize.value, 1e-3f)
        assertEquals(12f, omittedFloor.lineHeight.value, 1e-3f)

        // At 1.0x scale with minMetadataDp > 0, styles smaller than the floor must still clamp up.
        val subFloor = TextStyle(fontSize = 10.sp, lineHeight = 14.sp)
        val clampedAtOneX = subFloor.scaledForHudOverlay(scale = 1.0f, minMetadataDp = 12)
        assertEquals(12f, clampedAtOneX.fontSize.value, 1e-3f)
        assertEquals(16.8f, clampedAtOneX.lineHeight.value, 1e-3f)

        // Scaling above 1.0x still enlarges past the floor.
        val terminalScaledUp = base12.scaledForHudOverlay(scale = 1.25f, minMetadataDp = 12)
        assertEquals(15f, terminalScaledUp.fontSize.value, 1e-3f)
        assertEquals(20f, terminalScaledUp.lineHeight.value, 1e-3f)
    }

    @Test
    fun computeDefaultClusterBoundsMatchesLiveComposeClearancesAcrossPortraitAndLandscape() {
        val cases = listOf(
            // Portrait phone 360x740dp, left-handed thumbstick, no trailing drawer
            Triple(360f to 740f, ThumbstickPlacement.LEFT, 0f),
            // Landscape phone 740x320dp, right-handed thumbstick, with trailing drawer clearance
            Triple(740f to 320f, ThumbstickPlacement.RIGHT, 220f),
        )
        for ((viewport, thumbstick, trailingDrawer) in cases) {
            val (w, h) = viewport
            val extraH = 6f
            val extraTop = 4f
            val extraBottom = 8f
            val topStartEndPad = 96f
            val perfLagTopOffset = 74f
            val perfLagEndPad = maxOf(8f + extraH, trailingDrawer)
            val minimapTop = 112f
            val hudBottom = 76f

            val topEssentials = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 190f,
                clusterHeightDp = 48f,
                thumbstickPlacement = thumbstick,
                topStartEndPaddingDp = topStartEndPad,
                extraHudPadHDp = extraH,
                extraHudPadTopDp = extraTop,
            )
            assertEquals(8f + extraH, topEssentials.left, 1e-3f)
            assertEquals(8f + extraTop, topEssentials.top, 1e-3f)
            assertEquals(8f + extraH + 190f, topEssentials.right, 1e-3f)
            assertEquals(8f + extraTop + 48f, topEssentials.bottom, 1e-3f)

            val perfLag = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.PERF_LAG,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 180f,
                clusterHeightDp = 64f,
                thumbstickPlacement = thumbstick,
                perfLagTopOffsetDp = perfLagTopOffset,
                perfLagEndPaddingDp = perfLagEndPad,
                extraHudPadHDp = extraH,
            )
            assertEquals(8f + extraH, perfLag.left, 1e-3f)
            assertEquals(perfLagTopOffset, perfLag.top, 1e-3f)
            assertEquals(perfLagTopOffset + 64f, perfLag.bottom, 1e-3f)

            val minimap = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MINIMAP,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 128f,
                clusterHeightDp = 128f,
                thumbstickPlacement = thumbstick,
                minimapTopClearanceDp = minimapTop,
                extraHudPadHDp = extraH,
            )
            assertEquals(w - (10f + extraH), minimap.right, 1e-3f)
            assertEquals(minimap.right - 128f, minimap.left, 1e-3f)
            assertEquals(minimapTop, minimap.top, 1e-3f)
            assertEquals(minimapTop + 128f, minimap.bottom, 1e-3f)

            val movement = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 120f,
                clusterHeightDp = 120f,
                thumbstickPlacement = thumbstick,
                hudBottomClearanceDp = hudBottom,
                extraHudPadHDp = extraH,
                trailingDrawerClearanceDp = trailingDrawer,
            )
            assertEquals(h - hudBottom, movement.bottom, 1e-3f)
            assertEquals(movement.bottom - 120f, movement.top, 1e-3f)
            if (thumbstick == ThumbstickPlacement.LEFT) {
                assertEquals(12f + extraH, movement.left, 1e-3f)
                assertEquals(12f + extraH + 120f, movement.right, 1e-3f)
            } else {
                val expectedEndPad = maxOf(12f + extraH, trailingDrawer)
                assertEquals(w - expectedEndPad, movement.right, 1e-3f)
                assertEquals(movement.right - 120f, movement.left, 1e-3f)
            }

            val action = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 112f,
                clusterHeightDp = 96f,
                thumbstickPlacement = thumbstick,
                hudBottomClearanceDp = hudBottom,
                extraHudPadHDp = extraH,
                trailingDrawerClearanceDp = trailingDrawer,
            )
            assertEquals(h - hudBottom, action.bottom, 1e-3f)
            assertEquals(action.bottom - 96f, action.top, 1e-3f)
            if (thumbstick == ThumbstickPlacement.LEFT) {
                val expectedEndPad = maxOf(12f + extraH, trailingDrawer)
                assertEquals(w - expectedEndPad, action.right, 1e-3f)
                assertEquals(action.right - 112f, action.left, 1e-3f)
            } else {
                assertEquals(12f + extraH, action.left, 1e-3f)
                assertEquals(12f + extraH + 112f, action.right, 1e-3f)
            }

            val chatBar = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.CHAT_BAR,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 300f,
                clusterHeightDp = 52f,
                thumbstickPlacement = thumbstick,
                extraHudPadHDp = extraH,
                extraHudPadBottomDp = extraBottom,
            )
            assertEquals((w - 300f) * 0.5f, chatBar.left, 1e-3f)
            assertEquals((w + 300f) * 0.5f, chatBar.right, 1e-3f)
            assertEquals(h - (6f + extraBottom), chatBar.bottom, 1e-3f)
            assertEquals(chatBar.bottom - 52f, chatBar.top, 1e-3f)
        }
    }

    @Test
    fun shouldShowHudMacroStripAlignsGuardsWithBottomControlsAndSheets() {
        fun show(
            zenMode: Boolean = false,
            anyOverlayOpen: Boolean = false,
            hudLoupeActive: Boolean = false,
            hudMacroStripVisible: Boolean = true,
            hasMacros: Boolean = true,
            recordModeEnabled: Boolean = false,
            imeVisible: Boolean = false,
            hud2dEditLayoutMode: Boolean = false,
            effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
            showArPassthroughHud: Boolean = false,
            hasSelectedPick: Boolean = false,
            dockedBottomSheetActive: Boolean = false,
            hasQuickTouchBanner: Boolean = false,
            buildFaceDropperActive: Boolean = false,
            hasVerticalClearance: Boolean = true,
        ): Boolean = shouldShowHudMacroStrip(
            zenMode = zenMode,
            anyOverlayOpen = anyOverlayOpen,
            hudLoupeActive = hudLoupeActive,
            hudMacroStripVisible = hudMacroStripVisible,
            hasMacros = hasMacros,
            recordModeEnabled = recordModeEnabled,
            imeVisible = imeVisible,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
            effectiveOneHandedMode = effectiveOneHandedMode,
            showArPassthroughHud = showArPassthroughHud,
            hasSelectedPick = hasSelectedPick,
            dockedBottomSheetActive = dockedBottomSheetActive,
            hasQuickTouchBanner = hasQuickTouchBanner,
            buildFaceDropperActive = buildFaceDropperActive,
            hasVerticalClearance = hasVerticalClearance,
        )

        assertTrue(show())
        assertTrue(show(hasMacros = false, recordModeEnabled = true))
        assertFalse(show(hasMacros = false, recordModeEnabled = false))
        assertFalse(show(hudMacroStripVisible = false))
        assertFalse(show(zenMode = true))
        assertFalse(show(anyOverlayOpen = true))
        assertFalse(show(hudLoupeActive = true))
        assertFalse(show(imeVisible = true))
        assertTrue(show(hud2dEditLayoutMode = true))
        assertFalse(show(effectiveOneHandedMode = OneHandedHudMode.LEFT_THUMB))
        assertFalse(show(effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB))
        assertFalse(show(showArPassthroughHud = true))
        assertFalse(show(hasSelectedPick = true))
        assertFalse(show(dockedBottomSheetActive = true))
        assertFalse(show(hasQuickTouchBanner = true))
        assertFalse(show(buildFaceDropperActive = true))
        assertFalse(show(hasVerticalClearance = false))
    }

    @Test
    fun resolveHudMacroStripBottomPaddingAddsSeatedClearanceOnlyWhenSeated() {
        val basePadding = 86.dp
        assertEquals(
            basePadding,
            resolveHudMacroStripBottomPadding(
                bottomCenterBandBottomPadding = basePadding,
                isSeated = false,
            ),
        )
        assertEquals(
            basePadding + HUD_SEATED_STAND_BUTTON_CLEARANCE,
            resolveHudMacroStripBottomPadding(
                bottomCenterBandBottomPadding = basePadding,
                isSeated = true,
            ),
        )
        assertEquals(
            HUD_SEATED_STAND_BUTTON_CLEARANCE,
            resolveHudMacroStripBottomPadding(
                bottomCenterBandBottomPadding = (-12).dp,
                isSeated = true,
            ),
        )
    }

    @Test
    fun hasHudMacroStripVerticalClearanceSuppressesWhenSeatedElevationCollidesWithTopChrome() {
        val topClearance = 66.dp
        val stripHeight = resolveHudMacroStripFallbackDimensions(macroStripScale = 1.40f).heightDp
        val seatedBottomPadding = resolveHudMacroStripBottomPadding(
            bottomCenterBandBottomPadding = 200.dp,
            isSeated = true,
        )

        // Short 320dp viewport: 320 - 66 - 256 = 0dp < 78.4dp -> must suppress.
        assertFalse(
            hasHudMacroStripVerticalClearance(
                viewportHeightDp = 320.dp,
                topClearanceDp = topClearance,
                macroStripBottomPaddingDp = seatedBottomPadding,
                macroStripHeightDp = stripHeight,
            ),
        )

        // Tall 800dp viewport: 800 - 66 - 256 = 478dp >= 78.4dp -> fits cleanly.
        assertTrue(
            hasHudMacroStripVerticalClearance(
                viewportHeightDp = 800.dp,
                topClearanceDp = topClearance,
                macroStripBottomPaddingDp = seatedBottomPadding,
                macroStripHeightDp = stripHeight,
            ),
        )
    }

    @Test
    fun shouldShowHudMacroStripDecouplesLiveContentFromEditModePlaceholder() {
        // Live macro strip stays hidden when toggled off or when no macros/record mode exist,
        // even during 2D layout editing.
        assertFalse(
            shouldShowHudMacroStrip(
                zenMode = false,
                anyOverlayOpen = false,
                hudLoupeActive = false,
                hudMacroStripVisible = false,
                hasMacros = true,
                recordModeEnabled = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )
        assertFalse(
            shouldShowHudMacroStrip(
                zenMode = false,
                anyOverlayOpen = false,
                hudLoupeActive = false,
                hudMacroStripVisible = true,
                hasMacros = false,
                recordModeEnabled = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )

        // Placeholder mounts in edit mode when suppression guards allow it.
        assertTrue(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = false,
                hud2dEditLayoutMode = false,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = true,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = true,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.LEFT_THUMB,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
                activeToolPresentationMode = WorldToolPresentationMode.DOCKED_VIEWPORT,
            ),
        )
    }

    @Test
    fun isSecondary2dClusterActiveForLayoutRespectsEditModeEligibilityAndSuppression() {
        // Inactive secondary clusters stay active during edit mode when eligible.
        assertTrue(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                desktopCameraHudEditEligible = true,
            ),
        )
        assertFalse(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                desktopCameraHudEditEligible = false,
            ),
        )
        assertTrue(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.MACRO_STRIP,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                imeVisible = false,
            ),
        )
        assertFalse(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.MACRO_STRIP,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                imeVisible = true,
            ),
        )
        assertTrue(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                voiceCaptionsSupported = true,
            ),
        )
        assertFalse(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                voiceCaptionsSupported = false,
            ),
        )
        assertFalse(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                camControlsExpanded = true,
                voiceCaptionsSupported = true,
            ),
        )
        assertTrue(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.HOP_ITINERARY,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
            ),
        )

        // DOCKED_VIEWPORT suppresses all secondary placeholders in edit mode.
        for (clusterId in listOf(
            Hud2dClusterId.DESKTOP_CAMERA_HUD,
            Hud2dClusterId.MACRO_STRIP,
            Hud2dClusterId.VOICE_CAPTIONS,
            Hud2dClusterId.HOP_ITINERARY,
        )) {
            assertFalse(
                "Expected $clusterId placeholder suppressed under DOCKED_VIEWPORT",
                isSecondary2dClusterActiveForLayout(
                    clusterId = clusterId,
                    liveActive = false,
                    hud2dEditLayoutMode = true,
                    activeToolPresentationMode = WorldToolPresentationMode.DOCKED_VIEWPORT,
                    desktopCameraHudEditEligible = true,
                    voiceCaptionsSupported = true,
                ),
            )
            assertFalse(
                "Expected $clusterId inactive outside edit mode",
                isSecondary2dClusterActiveForLayout(
                    clusterId = clusterId,
                    liveActive = false,
                    hud2dEditLayoutMode = false,
                    activeToolPresentationMode = WorldToolPresentationMode.NONE,
                    desktopCameraHudEditEligible = true,
                    voiceCaptionsSupported = true,
                ),
            )
        }
    }

    @Test
    fun resolveDockedBottomCenterBandBottomPaddingElevatesMacroStripAcrossCompactLandscapeAndTrailingDrawer() {
        val hudBottomClearance = 78.dp

        // Compact portrait phones (360dp and 412dp): elevates above movement pad + action cluster with >= 8dp gutter.
        for (width in listOf(360.dp, 412.dp)) {
            val padding = resolveDockedBottomCenterBandBottomPadding(
                showMovementPad = true,
                showActionCluster = true,
                hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
                isNarrowActionStack = true,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                viewportWidthDp = width,
                viewportHeightDp = 800.dp,
                isCompactPhone = true,
                imeVisible = false,
                isSeated = false,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                hudAdjustActive = false,
                actionChipMinHeight = 48.dp,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadWidth = 112.dp,
                measuredMovementPadHeight = 156.dp,
                measuredActionClusterWidth = 132.dp,
                measuredActionClusterHeight = 120.dp,
                extraHudPadH = 0.dp,
                trailingDrawerClearance = 0.dp,
                centerBandWidth = HUD_MACRO_STRIP_MAX_WIDTH,
            )
            assertEquals(hudBottomClearance + 156.dp + HUD_SLOT_VERTICAL_GUTTER, padding)
        }

        // Landscape phone (720dp wide): 380dp macro strip lacks horizontal span between clusters so it elevates.
        val landscapeMacroPadding = resolveDockedBottomCenterBandBottomPadding(
            showMovementPad = true,
            showActionCluster = true,
            hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameter = HUD_SHORT_JOYSTICK_DIAMETER,
            viewportWidthDp = 720.dp,
            viewportHeightDp = 412.dp,
            isCompactPhone = false,
            imeVisible = false,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            actionChipMinHeight = 48.dp,
            hudBottomClearance = hudBottomClearance,
            measuredMovementPadWidth = 120.dp,
            measuredMovementPadHeight = 148.dp,
            measuredActionClusterWidth = 156.dp,
            measuredActionClusterHeight = 104.dp,
            extraHudPadH = 0.dp,
            trailingDrawerClearance = 0.dp,
            centerBandWidth = HUD_MACRO_STRIP_MAX_WIDTH,
        )
        assertEquals(hudBottomClearance + 148.dp + HUD_SLOT_VERTICAL_GUTTER, landscapeMacroPadding)

        // Wide tablet (1024dp): sits inline at hudBottomClearance when no trailing drawer is open,
        // and elevates once a docked trailing drawer consumes trailingDrawerClearance.
        val tabletInlinePadding = resolveDockedBottomCenterBandBottomPadding(
            showMovementPad = true,
            showActionCluster = true,
            hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameter = HUD_STANDARD_JOYSTICK_DIAMETER,
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            isCompactPhone = false,
            imeVisible = false,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            actionChipMinHeight = 48.dp,
            hudBottomClearance = hudBottomClearance,
            measuredMovementPadWidth = 148.dp,
            measuredMovementPadHeight = 156.dp,
            measuredActionClusterWidth = 156.dp,
            measuredActionClusterHeight = 120.dp,
            extraHudPadH = 16.dp,
            trailingDrawerClearance = 0.dp,
            centerBandWidth = HUD_MACRO_STRIP_MAX_WIDTH,
        )
        assertEquals(hudBottomClearance, tabletInlinePadding)

        val tabletWithDrawerPadding = resolveDockedBottomCenterBandBottomPadding(
            showMovementPad = true,
            showActionCluster = true,
            hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameter = HUD_STANDARD_JOYSTICK_DIAMETER,
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            isCompactPhone = false,
            imeVisible = false,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            actionChipMinHeight = 48.dp,
            hudBottomClearance = hudBottomClearance,
            measuredMovementPadWidth = 148.dp,
            measuredMovementPadHeight = 196.dp,
            measuredActionClusterWidth = 156.dp,
            measuredActionClusterHeight = 120.dp,
            extraHudPadH = 16.dp,
            trailingDrawerClearance = 364.dp,
            centerBandWidth = HUD_MACRO_STRIP_MAX_WIDTH,
        )
        assertEquals(hudBottomClearance + 196.dp + HUD_SLOT_VERTICAL_GUTTER, tabletWithDrawerPadding)
    }

    @Test
    fun computeHudMacroStripBoundsRespectsInsetsAndClearsCustom2dClusterLayouts() {
        // Respects extraHudPadH on start edge and trailingDrawerClearance on end edge.
        val drawerBounds = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 242.dp,
            extraHudPadH = 16.dp,
            trailingDrawerClearance = 364.dp,
            measuredWidthDp = 320.dp,
            measuredHeightDp = 56.dp,
        )
        assertTrue("Macro strip left must respect 12dp + extraHudPadH", drawerBounds.left >= 28f - 0.5f)
        assertTrue("Macro strip right must clear trailingDrawerClearance", drawerBounds.right <= 1024f - 364f + 0.5f)
        assertEquals(320f, drawerBounds.width, 0.5f)
        assertEquals(56f, drawerBounds.height, 0.5f)
        assertEquals(768f - 242f, drawerBounds.bottom, 0.5f)

        // When registered in fixedObstacles, a custom-positioned 2D cluster targeting the macro strip's
        // bottom-center region must resolve to non-overlapping bounds.
        val portraitMacroBounds = computeHudMacroStripBounds(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 892.dp,
            bottomPaddingDp = 234.dp,
            extraHudPadH = 0.dp,
            trailingDrawerClearance = 0.dp,
        )
        val customMinimapPosition = Hud2dClusterPosition(x = 0.5f, y = 0.72f)
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = 412f,
            viewportHeightDp = 892f,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 168f,
                    heightDp = 168f,
                    customPosition = customMinimapPosition,
                ),
            ),
            fixedObstacles = listOf(portraitMacroBounds),
        )
        val minimapBounds = resolved.getValue(Hud2dClusterId.MINIMAP).bounds
        assertFalse(
            "Custom 2D cluster $minimapBounds must not overlap visible macro strip obstacle $portraitMacroBounds",
            minimapBounds.overlaps(portraitMacroBounds),
        )
    }

    @Test
    fun computeHudMacroStripBoundsScalesFallbackDimensionsAndEnforcesMinimumTouchTarget() {
        // At 1.40x on a wide viewport: 380 * 1.40 = 532dp wide, 48 * 1.40 + 8 * 1.40 = 78.4dp tall.
        val wideScaledBounds = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 1.40f,
        )
        assertEquals(532f, wideScaledBounds.width, 0.01f)
        assertEquals(78.4f, wideScaledBounds.height, 0.01f)
        assertEquals(768f - 142f, wideScaledBounds.bottom, 0.01f)

        // At 1.40x on a narrow phone viewport: width clamps to available width (412 - 24 = 388dp).
        val narrowScaledBounds = computeHudMacroStripBounds(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 892.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 1.40f,
        )
        assertEquals(388f, narrowScaledBounds.width, 0.01f)
        assertEquals(78.4f, narrowScaledBounds.height, 0.01f)

        // At 0.75x: width scales to 285dp, height enforces 48dp button minimum + 6dp row padding = 54dp.
        val compactScaledBounds = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 0.75f,
        )
        assertEquals(285f, compactScaledBounds.width, 0.01f)
        assertEquals(54f, compactScaledBounds.height, 0.01f)

        // Out-of-range scales clamp to [0.75f, 1.40f].
        val clampedHigh = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 2.0f,
        )
        assertEquals(532f, clampedHigh.width, 0.01f)
        assertEquals(78.4f, clampedHigh.height, 0.01f)

        val clampedLow = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 0.25f,
        )
        assertEquals(285f, clampedLow.width, 0.01f)
        assertEquals(54f, clampedLow.height, 0.01f)
    }

    @Test
    fun oneHandedMinimapClearanceReservesStackedThumbDockAndOmitsTopBannerOffset() {
        val viewports = listOf(360.dp to 800.dp, 390.dp to 844.dp, 412.dp to 915.dp)
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp

        for ((widthDp, heightDp) in viewports) {
            for (scale in scales) {
                val joystickDiameter = computeJoystickDiameter(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    scale = scale,
                )
                val measuredMovementPadHeight = (152f * scale).dp
                val measuredActionClusterHeight = (102f * scale).dp
                val stackedRightDockHeight = measuredMovementPadHeight + measuredActionClusterHeight + HUD_SLOT_VERTICAL_GUTTER
                val rightThumbClearance = computeMinimapAndBannerClearance(
                    viewportWidthDp = widthDp,
                    viewportMaxHeightDp = heightDp,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBannerHeight = 64.dp,
                    isCompactPhone = true,
                    bannerActive = false,
                    camFlyOnTrailingEdge = true,
                    measuredActionClusterHeight = measuredActionClusterHeight,
                    measuredMovementPadHeight = measuredMovementPadHeight,
                    isNarrowActionStack = true,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameterDp = joystickDiameter,
                    zenMode = false,
                    imeVisible = false,
                    minimapScale = scale,
                    extraHorizontalInsetDp = 0.dp,
                    minimapVisible = true,
                    minimapPanned = false,
                    anyBottomSheetExpanded = false,
                    trailingDrawerClearance = 0.dp,
                    effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
                )

                val label = "${widthDp.value.toInt()}x${heightDp.value.toInt()} scale=$scale"
                assertEquals(
                    "One-handed mode must not add top-banner offset to minimapTopClearance ($label)",
                    hudTopClearance,
                    rightThumbClearance.minimapTopClearance,
                )
                assertTrue(
                    "RIGHT_THUMB bottomReservedForMinimap (${rightThumbClearance.bottomReservedForMinimap}) must clear stacked dock ($stackedRightDockHeight) + gutter ($label)",
                    rightThumbClearance.bottomReservedForMinimap >= hudBottomClearance + stackedRightDockHeight + HUD_SLOT_VERTICAL_GUTTER,
                )
                val minimapBottomDp = rightThumbClearance.minimapTopClearance + rightThumbClearance.minimapBudget.totalHeightDp
                val thumbStackTopDp = heightDp - hudBottomClearance - stackedRightDockHeight
                assertTrue(
                    "Minimap bottom ($minimapBottomDp) must not overlap RIGHT_THUMB stack top ($thumbStackTopDp) ($label)",
                    minimapBottomDp <= thumbStackTopDp - HUD_SLOT_VERTICAL_GUTTER,
                )
            }
        }

        // Pre-measurement fallback (0dp measured) in RIGHT_THUMB mode still reserves fallback movement pad + 48dp action + gutter.
        val (_, fallbackPadHeight) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = false,
        )
        val preMeasureRightThumb = computeMinimapAndBannerClearance(
            viewportWidthDp = 360.dp,
            viewportMaxHeightDp = 800.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
        )
        assertEquals(
            hudBottomClearance + fallbackPadHeight + 48.dp + HUD_SLOT_VERTICAL_GUTTER + HUD_SLOT_VERTICAL_GUTTER,
            preMeasureRightThumb.bottomReservedForMinimap,
        )
    }

    @Test
    fun computeMinimapAndBannerClearanceUsesScaleAwareAndMultiRowFallbacksPreMeasurement() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val scale140 = 1.4f

        // 1. 1.4x scaled movement pad on trailing edge (D-pad, joystick, and auto-hidden reveal button).
        val (_, expectedDpadFallback140) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = false,
            movementPadScale = scale140,
        )
        val dpadScaledClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = false,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            movementPadScale = scale140,
        )
        assertEquals(
            hudBottomClearance + expectedDpadFallback140 + HUD_SLOT_VERTICAL_GUTTER,
            dpadScaledClearance.bottomReservedForMinimap,
        )

        val (_, expectedRevealFallback140) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = false,
            movementPadScale = scale140,
        )
        val autoHiddenScaledClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = false,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            movementPadScale = scale140,
        )
        assertEquals(
            hudBottomClearance + expectedRevealFallback140 + HUD_SLOT_VERTICAL_GUTTER,
            autoHiddenScaledClearance.bottomReservedForMinimap,
        )

        // 2. 1.4x scaled action cluster on trailing edge with multi-row flying + worn HUD state.
        val expectedFlyingWornActionHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = true,
            hasWornHud = true,
            hudAdjustActive = false,
            postureExpanded = false,
            actionClusterScale = scale140,
        )
        assertTrue(
            "Multi-row scaled action fallback ($expectedFlyingWornActionHeight) must exceed legacy 48.dp",
            expectedFlyingWornActionHeight > 48.dp,
        )
        val flyingWornClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            isFlying = true,
            hasWornHud = true,
        )
        assertEquals(
            hudBottomClearance + expectedFlyingWornActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            flyingWornClearance.bottomReservedForMinimap,
        )

        // 3. hudAdjustActive + worn HUD on narrow stack adds extra pan/adjust rows.
        val expectedHudAdjustActionHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = true,
            hudAdjustActive = true,
            postureExpanded = false,
            actionClusterScale = scale140,
        )
        val hudAdjustClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            hasWornHud = true,
            hudAdjustActive = true,
        )
        assertEquals(
            hudBottomClearance + expectedHudAdjustActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            hudAdjustClearance.bottomReservedForMinimap,
        )

        // 4. postureExpanded adds vertical/sit rows when provided.
        val expectedPostureHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            postureExpanded = true,
            actionClusterScale = scale140,
        )
        val postureExpandedClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            postureExpanded = true,
        )
        assertEquals(
            hudBottomClearance + expectedPostureHeight + HUD_SLOT_VERTICAL_GUTTER,
            postureExpandedClearance.bottomReservedForMinimap,
        )

        // 5. Landscape phone collapses minimap to a pill when scaled multi-row action cluster leaves tight vertical room.
        val landscapeClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 844.dp,
            viewportMaxHeightDp = 390.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            isFlying = true,
            hasWornHud = true,
        )
        val expectedLandscapeActionHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = false,
            isSeated = false,
            isGroundSitting = false,
            isFlying = true,
            hasWornHud = true,
            actionClusterScale = scale140,
        )
        assertEquals(
            hudBottomClearance + expectedLandscapeActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            landscapeClearance.bottomReservedForMinimap,
        )
        assertTrue(
            "Tight landscape viewport with 1.4x flying+worn-HUD action cluster must collapse minimap to a pill",
            landscapeClearance.minimapBudget.collapsedToPill,
        )

        // 6. OneHandedHudMode.RIGHT_THUMB at 0dp measured heights reserves both scaled pad + scaled multi-row action cluster.
        val scaledJoystickDiameter = computeJoystickDiameter(
            viewportWidthDp = 390.dp,
            viewportHeightDp = 844.dp,
            scale = scale140,
        )
        val (_, expectedRightThumbPad140) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = scaledJoystickDiameter,
            isTabletViewport = false,
            movementPadScale = scale140,
        )
        val expectedRightThumbAction140 = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = true,
            hasWornHud = true,
            hudAdjustActive = true,
            actionClusterScale = scale140,
        )
        val rightThumbScaledPreMeasure = computeMinimapAndBannerClearance(
            viewportWidthDp = 390.dp,
            viewportMaxHeightDp = 844.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = scaledJoystickDiameter,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
            movementPadScale = scale140,
            actionClusterScale = scale140,
            isFlying = true,
            hasWornHud = true,
            hudAdjustActive = true,
        )
        val expectedRightThumbBottom = hudBottomClearance +
            (expectedRightThumbPad140 + expectedRightThumbAction140 + HUD_SLOT_VERTICAL_GUTTER) +
            HUD_SLOT_VERTICAL_GUTTER
        assertEquals(
            expectedRightThumbBottom.value,
            rightThumbScaledPreMeasure.bottomReservedForMinimap.value,
            0.01f,
        )
        val rightThumbMinimapBottom =
            rightThumbScaledPreMeasure.minimapTopClearance + rightThumbScaledPreMeasure.minimapBudget.totalHeightDp
        val rightThumbStackTop =
            844.dp - hudBottomClearance - expectedRightThumbPad140 - expectedRightThumbAction140 - HUD_SLOT_VERTICAL_GUTTER
        assertTrue(
            "Pre-measurement RIGHT_THUMB minimap ($rightThumbMinimapBottom) must clear scaled thumb stack top ($rightThumbStackTop)",
            rightThumbMinimapBottom <= rightThumbStackTop - HUD_SLOT_VERTICAL_GUTTER ||
                rightThumbScaledPreMeasure.minimapBudget.collapsedToPill,
        )

        // 7. Measured post-layout height still wins via maxOf when larger than scaled fallback.
        val largerMeasuredActionHeight = expectedFlyingWornActionHeight + 40.dp
        val measuredWinsClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = largerMeasuredActionHeight,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            isFlying = true,
            hasWornHud = true,
        )
        assertEquals(
            hudBottomClearance + largerMeasuredActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            measuredWinsClearance.bottomReservedForMinimap,
        )
    }

    @Test
    fun oneHandedDockedBottomCenterBandClearsStackedThumbDockAndUtilityRailAcrossPhones() {
        val viewports = listOf(360.dp to 800.dp, 390.dp to 844.dp, 412.dp to 915.dp)
        val hudBottomClearance = 78.dp
        val customTopPositions = HudOverlayLayoutSettings.DEFAULT.copy(
            clusterPositions = mapOf(
                Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0.1f, 0.1f),
                Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(0.9f, 0.1f),
            ),
        )

        for ((widthDp, heightDp) in viewports) {
            for (mode in listOf(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.RIGHT_THUMB)) {
                val label = "${widthDp.value.toInt()}x${heightDp.value.toInt()} $mode"
                val layout = customTopPositions.withOneHandedMode(mode)

                // Utility rail taller than stacked thumb dock (272dp vs 152 + 102 + 8 = 262dp) -> clears utility rail.
                val utilityRailTall = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = true,
                    showActionCluster = true,
                    hudOverlayLayout = layout,
                    isNarrowActionStack = true,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    isCompactPhone = true,
                    imeVisible = false,
                    isSeated = true,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    hudAdjustActive = false,
                    actionChipMinHeight = 48.dp,
                    hudBottomClearance = hudBottomClearance,
                    measuredMovementPadWidth = 96.dp,
                    measuredMovementPadHeight = 152.dp,
                    measuredActionClusterWidth = 104.dp,
                    measuredActionClusterHeight = 102.dp,
                    extraHudPadH = 0.dp,
                    trailingDrawerClearance = 0.dp,
                    isOneHandedActive = true,
                    measuredUtilityRailHeight = 272.dp,
                )
                assertEquals(
                    "Bottom-center band must clear utility rail ($label)",
                    hudBottomClearance + 272.dp + HUD_SLOT_VERTICAL_GUTTER,
                    utilityRailTall,
                )

                // Stacked thumb dock taller than utility rail (210 + 140 + 8 = 358dp vs 272dp) -> clears stacked thumb dock.
                val stackTall = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = true,
                    showActionCluster = true,
                    hudOverlayLayout = layout,
                    isNarrowActionStack = true,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    isCompactPhone = true,
                    imeVisible = false,
                    isSeated = true,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    hudAdjustActive = false,
                    actionChipMinHeight = 48.dp,
                    hudBottomClearance = hudBottomClearance,
                    measuredMovementPadWidth = 120.dp,
                    measuredMovementPadHeight = 210.dp,
                    measuredActionClusterWidth = 128.dp,
                    measuredActionClusterHeight = 140.dp,
                    extraHudPadH = 0.dp,
                    trailingDrawerClearance = 0.dp,
                    isOneHandedActive = true,
                    measuredUtilityRailHeight = 272.dp,
                )
                assertEquals(
                    "Bottom-center band must clear stacked movement pad + action cluster ($label)",
                    hudBottomClearance + 210.dp + 140.dp + HUD_SLOT_VERTICAL_GUTTER + HUD_SLOT_VERTICAL_GUTTER,
                    stackTall,
                )

                // IME open collapses bottom-center band to hudBottomClearance (thumb stack & utility rail hidden).
                val imeOpen = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = true,
                    showActionCluster = true,
                    hudOverlayLayout = layout,
                    isNarrowActionStack = true,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    isCompactPhone = true,
                    imeVisible = true,
                    isSeated = true,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    hudAdjustActive = false,
                    actionChipMinHeight = 48.dp,
                    hudBottomClearance = hudBottomClearance,
                    measuredMovementPadWidth = 96.dp,
                    measuredMovementPadHeight = 152.dp,
                    measuredActionClusterWidth = 104.dp,
                    measuredActionClusterHeight = 102.dp,
                    extraHudPadH = 0.dp,
                    trailingDrawerClearance = 0.dp,
                    isOneHandedActive = true,
                    measuredUtilityRailHeight = 272.dp,
                )
                assertEquals(
                    "IME visible must collapse bottom-center band to hudBottomClearance ($label)",
                    hudBottomClearance,
                    imeOpen,
                )
            }
        }
    }

    @Test
    fun computeTopBannerBoundsUsesMinHeightFloorAndSolverClearsEditBannerObstacle() {
        val viewportW = 360f
        val viewportH = 740f
        val hudTopClearance = 64f
        val bannerLayout = computeTopBannerSlotLayout(
            viewportWidthDp = viewportW.dp,
            minimapVisible = true,
            minimapWidthDp = 120.dp,
        )

        // Before first measurement (0dp), height must floor at HUD_MIN_TOP_BANNER_HEIGHT.
        val unmeasuredBounds = WorldHudSlotLayout.computeTopBannerBounds(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            hudTopClearanceDp = hudTopClearance,
            topBannerLayout = bannerLayout,
            measuredBannerHeightDp = 0f,
        )
        assertEquals(hudTopClearance, unmeasuredBounds.top, 1e-3f)
        assertEquals(hudTopClearance + HUD_MIN_TOP_BANNER_HEIGHT.value, unmeasuredBounds.bottom, 1e-3f)

        // Measured banner height larger than floor is preserved.
        val measuredBounds = WorldHudSlotLayout.computeTopBannerBounds(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            hudTopClearanceDp = hudTopClearance,
            topBannerLayout = bannerLayout,
            measuredBannerHeightDp = 72f,
        )
        assertEquals(hudTopClearance + 72f, measuredBounds.bottom, 1e-3f)

        // During Edit Mode, a cluster targeting top-center must not overlap the banner obstacle.
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 120f,
                    heightDp = 100f,
                    customPosition = Hud2dClusterPosition(0.5f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS),
                ),
            ),
            fixedObstacles = listOf(measuredBounds),
        )
        val minimapRect = resolved.getValue(Hud2dClusterId.MINIMAP).bounds
        assertFalse(
            "Solved cluster ($minimapRect) must clear active top-center banner obstacle ($measuredBounds)",
            minimapRect.overlaps(measuredBounds),
        )
    }

    @Test
    fun oneHandedBannerPaddingClampsInsideViewportAndUtilityRailHidesOnIme() {
        assertTrue(shouldShowOneHandedUtilityRail(isOneHandedActive = true, imeVisible = false))
        assertFalse(shouldShowOneHandedUtilityRail(isOneHandedActive = true, imeVisible = true))
        assertFalse(shouldShowOneHandedUtilityRail(isOneHandedActive = false, imeVisible = false))
        assertFalse(shouldShowOneHandedUtilityRail(isOneHandedActive = false, imeVisible = true))

        val viewports = listOf(360.dp to 800.dp, 390.dp to 844.dp, 412.dp to 915.dp)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 82.dp

        for ((widthDp, heightDp) in viewports) {
            val label = "${widthDp.value.toInt()}x${heightDp.value.toInt()}"
            val maxAllowed = (heightDp - hudTopClearance - HUD_MIN_TOP_BANNER_HEIGHT - HUD_SLOT_VERTICAL_GUTTER)
                .coerceAtLeast(hudBottomClearance)

            // Normal 1.0x one-handed stack sits cleanly above utility rail/thumb dock without clamping.
            val normalPadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = heightDp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = 152.dp,
                measuredActionClusterHeight = 102.dp,
                measuredUtilityRailHeight = 272.dp,
                zenMode = false,
                imeVisible = false,
            )
            assertEquals(
                "Normal 1.0x banner padding must clear utility rail ($label)",
                hudBottomClearance + 272.dp + HUD_SLOT_VERTICAL_GUTTER,
                normalPadding,
            )
            assertTrue("Normal banner padding must remain inside viewport ($label)", normalPadding <= maxAllowed)

            // Extreme 1.40x scale (tall D-pad + multi-row action cluster) clamps inside viewport so banner never clips.
            val scaledPadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = heightDp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = 420.dp,
                measuredActionClusterHeight = 420.dp,
                measuredUtilityRailHeight = 380.dp,
                zenMode = false,
                imeVisible = false,
            )
            assertEquals(
                "1.40x scaled banner padding must clamp to maxAllowed ($label)",
                maxAllowed,
                scaledPadding,
            )
            val bannerTopDp = heightDp - scaledPadding - HUD_MIN_TOP_BANNER_HEIGHT
            assertTrue(
                "Clamped banner top ($bannerTopDp) must stay below hudTopClearance ($hudTopClearance) ($label)",
                bannerTopDp >= hudTopClearance + HUD_SLOT_VERTICAL_GUTTER,
            )

            // IME visible collapses banner padding directly to hudBottomClearance.
            val imePadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = 420.dp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = 210.dp,
                measuredActionClusterHeight = 140.dp,
                measuredUtilityRailHeight = 272.dp,
                zenMode = false,
                imeVisible = true,
            )
            assertEquals(
                "IME visible must collapse one-handed banner padding to hudBottomClearance ($label)",
                hudBottomClearance,
                imePadding,
            )
        }
    }

    @Test
    fun desktopCameraHudMinimapClearancePreventsOverlapAcrossDesktopViewportsAndScales() {
        val viewports = listOf(840.dp to 480.dp, 1024.dp to 600.dp, 1280.dp to 720.dp)
        val minimapConfigs = listOf(
            Triple("standard", 1.0f, false),
            Triple("panned", 1.0f, true),
            Triple("scaled_1_4x", 1.40f, false),
            Triple("panned_scaled_1_4x", 1.40f, true),
        )
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)

        for ((width, height) in viewports) {
            for ((configName, scale, panned) in minimapConfigs) {
                val clearance = computeMinimapAndBannerClearance(
                    viewportWidthDp = width,
                    viewportMaxHeightDp = height,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBannerHeight = 0.dp,
                    isCompactPhone = false,
                    bannerActive = false,
                    camFlyOnTrailingEdge = true,
                    measuredActionClusterHeight = 48.dp,
                    measuredMovementPadHeight = 192.dp,
                    isNarrowActionStack = false,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameterDp = 136.dp,
                    zenMode = false,
                    imeVisible = false,
                    minimapScale = scale,
                    extraHorizontalInsetDp = 0.dp,
                    minimapVisible = true,
                    minimapPanned = panned,
                    anyBottomSheetExpanded = false,
                    trailingDrawerClearance = 0.dp,
                    desktopCameraHudVisible = true,
                    measuredDesktopCameraHudHeight = DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT,
                )
                val minimapRect = computeDefaultMinimapBounds(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    minimapTopClearance = clearance.minimapTopClearance,
                    minimapBudget = clearance.minimapBudget,
                )
                val placement = computeDesktopCameraHudPlacement(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBottomEndClusterHeight = 48.dp,
                    fallbackBottomEndClusterHeight = 48.dp,
                    measuredBottomEndClusterWidth = 174.dp,
                    fallbackBottomEndClusterWidth = 174.dp,
                    minimapBounds = minimapRect,
                )
                val panelRect = placement.panelBounds(viewportWidthDp = width, viewportHeightDp = height)
                val label = "${width.value.toInt()}x${height.value.toInt()} $configName"

                assertFalse(
                    "DesktopCameraHud must not overlap WorldMinimapHud ($label): panel=$panelRect minimap=$minimapRect",
                    panelRect.overlaps(minimapRect),
                )
                val verticalGap = minimapRect.verticalGapTo(panelRect)
                assertTrue(
                    "WorldMinimapHud bottom must stay >= 8dp above DesktopCameraHud top ($label): gap=$verticalGap collapsed=${clearance.minimapBudget.collapsedToPill}",
                    verticalGap >= HUD_SLOT_VERTICAL_GUTTER.value - 0.01f,
                )
                if (clearance.minimapBudget.collapsedToPill) {
                    assertEquals(HUD_MINIMAP_COLLAPSED_PILL_HEIGHT, clearance.minimapBudget.totalHeightDp)
                }
            }
        }
    }

    @Test
    fun desktopCameraHudRightHandedStartwardShiftClearsMinimapBannerAndMovementPadOn840x480() {
        val width = 840.dp
        val height = 480.dp
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
        val bottom = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = width.value,
            viewportHeightDp = height.value,
            placement = ThumbstickPlacement.RIGHT,
        )
        val movementPadBounds = bottom.movementPadBounds
        val chatBarBounds = requireNotNull(bottom.chatBarBounds)
        val bannerHeight = 56.dp

        val clearance = computeMinimapAndBannerClearance(
            viewportWidthDp = width,
            viewportMaxHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = bannerHeight,
            isCompactPhone = false,
            bannerActive = true,
            camFlyOnTrailingEdge = false,
            measuredActionClusterHeight = bottom.actionClusterBounds.height.dp,
            measuredMovementPadHeight = movementPadBounds.height.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = bottom.joystickDiameterDp.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT,
        )
        val minimapRect = computeDefaultMinimapBounds(
            viewportWidthDp = width,
            viewportHeightDp = height,
            minimapTopClearance = clearance.minimapTopClearance,
            minimapBudget = clearance.minimapBudget,
        )
        val bannerRect = computeTopBannerBounds(
            viewportWidthDp = width,
            hudTopClearance = hudTopClearance,
            topBannerLayout = clearance.topBannerLayout,
            measuredBannerHeight = bannerHeight,
        )
        val placement = computeDesktopCameraHudPlacement(
            viewportWidthDp = width,
            viewportHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBottomEndClusterHeight = movementPadBounds.height.dp,
            fallbackBottomEndClusterHeight = movementPadBounds.height.dp,
            measuredBottomEndClusterWidth = movementPadBounds.width.dp,
            fallbackBottomEndClusterWidth = movementPadBounds.width.dp,
            minimapBounds = minimapRect,
            topBannerBounds = bannerRect,
        )
        val panelRect = placement.panelBounds(viewportWidthDp = width, viewportHeightDp = height)

        assertFalse("Panel must not overlap minimap: panel=$panelRect minimap=$minimapRect", panelRect.overlaps(minimapRect))
        assertFalse("Panel must not overlap top banner: panel=$panelRect banner=$bannerRect", panelRect.overlaps(bannerRect))
        assertFalse("Panel must not overlap movement pad: panel=$panelRect pad=$movementPadBounds", panelRect.overlaps(movementPadBounds))
        assertFalse("Panel must not overlap chat bar: panel=$panelRect chat=$chatBarBounds", panelRect.overlaps(chatBarBounds))
        assertTrue("Panel must remain below hudTopClearance: top=${panelRect.top}", panelRect.top >= hudTopClearance.value - 0.01f)
    }

    @Test
    fun desktopCameraHudAdaptsToMovedBottomEndClusterAndMeasuredFontScaleDimensions() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)

        // Moving ACTION_CLUSTER or MOVEMENT_PAD away from the bottom-end cell drops DesktopCameraHud
        // cleanly above DesktopCameraHudTaskbarToggle with no floating gap.
        assertTrue(isBottomClusterInBottomEndCorner(null))
        assertTrue(isBottomClusterInBottomEndCorner(Hud2dClusterPosition(1f, 1f)))
        assertFalse(isBottomClusterInBottomEndCorner(Hud2dClusterPosition(0f, 1f)))
        assertFalse(isBottomClusterInBottomEndCorner(Hud2dClusterPosition(1f, 0.5f)))

        val movedAway = isBottomClusterInBottomEndCorner(Hud2dClusterPosition(0.5f, 0.25f))
        val droppedPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 600.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            bottomEndClusterVisible = movedAway,
            measuredBottomEndClusterHeight = 192.dp,
            fallbackBottomEndClusterHeight = 192.dp,
        )
        val expectedAboveTaskbar = 6.dp + DESKTOP_TASKBAR_HEIGHT + HUD_SLOT_VERTICAL_GUTTER
        assertEquals(expectedAboveTaskbar, droppedPlacement.panelBottomPaddingDp)

        // Larger fontScale measured height (216dp) reserves extra minimap clearance vs default 172dp.
        val defaultClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 48.dp,
            measuredMovementPadHeight = 192.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 136.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = 0.dp,
        )
        val largeFontClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 48.dp,
            measuredMovementPadHeight = 192.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 136.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = 216.dp,
        )
        assertEquals(
            44.dp,
            largeFontClearance.bottomReservedForMinimap - defaultClearance.bottomReservedForMinimap,
        )
        assertTrue(
            "Larger measured DesktopCameraHud height must collapse minimap to pill on 1024x600dp",
            largeFontClearance.minimapBudget.collapsedToPill,
        )
    }

    @Test
    fun solve2dClusterLayoutDoesNotShiftUpperLeftCustomClusterWhenPerfLagIsOmitted() {
        val viewportW = 360f
        val viewportH = 740f
        val topEssentialsObstacle = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.TOP_ESSENTIALS,
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusterWidthDp = 210f,
            clusterHeightDp = 48f,
            topStartEndPaddingDp = 72f,
        )
        val targetPos = Hud2dClusterPosition(0f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportW, viewportH)
        val idealRect = WorldHudSlotLayout.resolveClusterBounds(
            position = targetPos,
            clusterWidthDp = 132f,
            clusterHeightDp = 96f,
            safeArea = safeArea,
        )

        // Without a phantom PERF_LAG obstacle, MINIMAP stays right at its requested upper-left slot below TOP_ESSENTIALS.
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 132f,
                    heightDp = 96f,
                    customPosition = targetPos,
                ),
            ),
            fixedObstacles = listOf(topEssentialsObstacle),
        )
        val minimapRect = resolved.getValue(Hud2dClusterId.MINIMAP).bounds
        assertEquals("MINIMAP left should remain at target when PERF_LAG is disabled", idealRect.left, minimapRect.left, 0.5f)
        assertEquals("MINIMAP top should remain at target when PERF_LAG is disabled", idealRect.top, minimapRect.top, 0.5f)
        assertFalse("MINIMAP must remain clear of TOP_ESSENTIALS", minimapRect.overlaps(topEssentialsObstacle))
    }

    @Test
    fun solve2dClusterLayoutPreventsDraggedClustersFromOverlappingDesktopCameraHudObstacles() {
        val width = 1024.dp
        val height = 600.dp
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
        val placement = computeDesktopCameraHudPlacement(
            viewportWidthDp = width,
            viewportHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBottomEndClusterHeight = 48.dp,
            fallbackBottomEndClusterHeight = 48.dp,
            measuredBottomEndClusterWidth = 174.dp,
            fallbackBottomEndClusterWidth = 174.dp,
        )
        val obstacles = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = width,
            viewportHeightDp = height,
            placement = placement,
            desktopCameraHudVisible = true,
        )
        assertEquals(2, obstacles.size)

        // Drag MINIMAP, PERF_LAG, ACTION_CLUSTER, and MOVEMENT_PAD directly onto the DesktopCameraHud
        // and taskbar region at bottom-end; solver must keep all clusters clear of both obstacles.
        val specs = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.MINIMAP,
                widthDp = 196f,
                heightDp = 160f,
                customPosition = Hud2dClusterPosition(1f, 0.75f),
            ),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.PERF_LAG,
                widthDp = 160f,
                heightDp = 72f,
                customPosition = Hud2dClusterPosition(1f, 0.85f),
            ),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                widthDp = 174f,
                heightDp = 48f,
                customPosition = Hud2dClusterPosition(1f, 1f),
            ),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                widthDp = 156f,
                heightDp = 160f,
                customPosition = Hud2dClusterPosition(0.95f, 0.8f),
            ),
        )
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = width.value,
            viewportHeightDp = height.value,
            clusters = specs,
            fixedObstacles = obstacles,
        )
        for ((clusterId, clusterPlacement) in resolved) {
            for ((idx, obstacle) in obstacles.withIndex()) {
                assertFalse(
                    "Cluster $clusterId (${clusterPlacement.bounds}) must not overlap desktop camera obstacle[$idx] ($obstacle)",
                    clusterPlacement.bounds.overlaps(obstacle),
                )
            }
        }
    }

    @Test
    fun oneHandedSlotResolutionProvidesPhysicalEdgeAlignmentsForRtlSafety() {
        for (placement in ThumbstickPlacement.entries) {
            val rightSlots = WorldHudSlotLayout.resolve(placement, OneHandedHudMode.RIGHT_THUMB)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.BottomRight, rightSlots.physicalMovementPadAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.Right, rightSlots.physicalMovementPadHorizontalAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.BottomRight, rightSlots.physicalCamFlyAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.Right, rightSlots.physicalCamFlyHorizontalAlignment)

            val leftSlots = WorldHudSlotLayout.resolve(placement, OneHandedHudMode.LEFT_THUMB)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.BottomLeft, leftSlots.physicalMovementPadAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.Left, leftSlots.physicalMovementPadHorizontalAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.BottomLeft, leftSlots.physicalCamFlyAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.Left, leftSlots.physicalCamFlyHorizontalAlignment)
        }
    }

    @Test
    fun solveOneHandedSlotsAt140PercentWithBannersAndWornHudEditModePreservesRailWidthAndBannerClearance() {
        val viewports = listOf(360f to 640f, 440f to 800f)
        val modes = listOf(OneHandedHudMode.RIGHT_THUMB, OneHandedHudMode.LEFT_THUMB)
        val hudTopClearance = computeHudTopClearance(0.dp)

        for ((width, height) in viewports) {
            for (mode in modes) {
                val label = "${width.toInt()}x${height.toInt()} $mode"
                val settings = HudOverlayLayoutSettings.DEFAULT
                    .withOneHandedMode(mode)
                    .copy(
                        actionClusterScale = 1.40f,
                        topEssentialsScale = 1.40f,
                    )

                val geom = requireNotNull(
                    WorldHudSlotLayout.solveOneHandedSlots(
                        viewportWidthDp = width,
                        viewportHeightDp = height,
                        layoutSettings = settings,
                        isFlying = true,
                        hasWornHud = true,
                        hudAdjustActive = true,
                        chatBarVisible = true,
                        bannerActive = true,
                        bannerHeightDp = 56f,
                        mcpKillSwitchVisible = true,
                        systemTopInsetDp = hudTopClearance.value,
                    ),
                )

                val pad = geom.movementPadBounds
                val action = geom.actionClusterBounds
                val rail = geom.utilityRailBounds
                val banner = requireNotNull(geom.bannerBounds)
                val chat = requireNotNull(geom.chatBarBounds)

                assertTrue("Utility rail width (${rail.width}) must be >= 48dp ($label)", rail.width >= HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH.value)
                assertTrue("Utility rail must stay inside horizontal viewport ($label)", rail.left >= 0f && rail.right <= width)
                assertTrue("Movement pad height (${pad.height}) must remain >= 48dp ($label)", pad.height >= HUD_MIN_TOUCH_TARGET.value)
                assertTrue("Action cluster height (${action.height}) must remain >= 48dp ($label)", action.height >= HUD_MIN_TOUCH_TARGET.value)
                assertFalse("Action cluster must not overlap movement pad ($label)", action.overlaps(pad))
                assertFalse("Utility rail must not overlap movement pad ($label)", rail.overlaps(pad))
                assertFalse("Utility rail must not overlap action cluster ($label)", rail.overlaps(action))
                assertFalse("Banner must not overlap utility rail ($label)", banner.overlaps(rail))
                assertFalse("Banner must not overlap action cluster ($label)", banner.overlaps(action))
                assertFalse("Banner must not overlap movement pad ($label)", banner.overlaps(pad))
                assertFalse("Movement pad must not overlap chat bar ($label)", pad.overlaps(chat))
                assertTrue("Banner must sit >= 8dp above utility rail ($label)", banner.verticalGapTo(rail) >= HUD_SLOT_VERTICAL_GUTTER.value - 0.01f)
                assertTrue("Banner must sit >= 8dp above action cluster ($label)", banner.verticalGapTo(action) >= HUD_SLOT_VERTICAL_GUTTER.value - 0.01f)
                assertTrue("Banner top (${banner.top}) must stay below hudTopClearance ($label)", banner.top >= hudTopClearance.value)

                val bannerBottomPadding = computeOneHandedThumbDockBannerBottomPadding(
                    maxHeightDp = height.dp,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = (height - pad.bottom).dp,
                    measuredMovementPadHeight = pad.height.dp,
                    measuredActionClusterHeight = action.height.dp,
                    measuredUtilityRailHeight = rail.height.dp,
                    zenMode = false,
                    imeVisible = false,
                    oneHandedLayout = geom,
                    measuredBannerHeight = 56.dp,
                )
                val liveBannerBottomY = height - bannerBottomPadding.value
                assertTrue(
                    "Live banner bottom ($liveBannerBottomY) must clear thumbDockTopY (${geom.thumbDockTopY}) ($label)",
                    liveBannerBottomY <= geom.thumbDockTopY - HUD_SLOT_VERTICAL_GUTTER.value + 0.01f,
                )
            }
        }
    }

    @Test
    fun oneHandedUtilityRailSpecAndSolveOneHandedSlotsMatchExactItemCounts() {
        val defaultSpec = resolveOneHandedUtilityRailSpec(zenMode = false)
        assertEquals(5, defaultSpec.itemCount)
        assertEquals(5, computeOneHandedUtilityRailItemCount(zenMode = false))
        assertTrue(defaultSpec.showCoreEssentials)
        assertFalse(defaultSpec.showReleaseKeys)
        assertFalse(defaultSpec.showMcpKillSwitch)
        assertFalse(defaultSpec.showZenControls)
        assertFalse(defaultSpec.showRestoreControls)

        val mcpSpec = resolveOneHandedUtilityRailSpec(zenMode = false, mcpKillSwitchVisible = true)
        assertEquals(6, mcpSpec.itemCount)
        assertEquals(6, computeOneHandedUtilityRailItemCount(zenMode = false, mcpKillSwitchVisible = true))

        val releaseKeysSpec = resolveOneHandedUtilityRailSpec(zenMode = false, releaseKeysVisible = true)
        assertEquals(6, releaseKeysSpec.itemCount)
        assertTrue(releaseKeysSpec.showReleaseKeys)

        val zenSpec = resolveOneHandedUtilityRailSpec(zenMode = true)
        assertEquals(4, zenSpec.itemCount)
        assertEquals(4, computeOneHandedUtilityRailItemCount(zenMode = true))

        val zenMcpSpec = resolveOneHandedUtilityRailSpec(zenMode = true, mcpKillSwitchVisible = true)
        assertEquals(5, zenMcpSpec.itemCount)

        val restoreSpec = resolveOneHandedUtilityRailSpec(zenMode = false, showTopEssentialsBar = false)
        assertEquals(4, restoreSpec.itemCount)
        assertTrue(restoreSpec.showRestoreControls)
        assertFalse(restoreSpec.showCoreEssentials)

        val settings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
        val defaultGeom = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutSettings = settings,
                zenMode = false,
                mcpKillSwitchVisible = false,
            ),
        )
        assertEquals(5f * 48f + 4f * 6f, defaultGeom.utilityRailBounds.height, 1e-2f)

        val zenGeom = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutSettings = settings,
                zenMode = true,
                mcpKillSwitchVisible = false,
            ),
        )
        assertEquals(4f * 48f + 3f * 6f, zenGeom.utilityRailBounds.height, 1e-2f)

        val mcpGeom = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutSettings = settings,
                zenMode = false,
                mcpKillSwitchVisible = true,
            ),
        )
        assertEquals(6f * 48f + 5f * 6f, mcpGeom.utilityRailBounds.height, 1e-2f)
    }

    @Test
    fun oneHandedMinimapClearancePreventsOverlapWithUtilityRailAcrossScalesAndModes() {
        val viewports = listOf(360.dp to 800.dp, 390.dp to 844.dp)
        val scales = listOf(1.0f, 1.20f, 1.40f)
        val modes = listOf(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.RIGHT_THUMB)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 70.dp

        for ((widthDp, heightDp) in viewports) {
            for (mode in modes) {
                for (scale in scales) {
                    for (mcpActive in listOf(false, true)) {
                        val itemCount = computeOneHandedUtilityRailItemCount(
                            zenMode = false,
                            mcpKillSwitchVisible = mcpActive,
                        )
                        val itemHeight = computeScaledTouchTargetDp(scale = scale)
                        val spacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = scale)
                        val measuredRailHeight = itemHeight * itemCount + spacing * (itemCount - 1)
                        val joystickDiameter = computeJoystickDiameter(
                            viewportWidthDp = widthDp,
                            viewportHeightDp = heightDp,
                            scale = scale,
                        )
                        val clearance = computeMinimapAndBannerClearance(
                            viewportWidthDp = widthDp,
                            viewportMaxHeightDp = heightDp,
                            hudTopClearance = hudTopClearance,
                            hudBottomClearance = hudBottomClearance,
                            measuredBannerHeight = 56.dp,
                            isCompactPhone = true,
                            bannerActive = false,
                            camFlyOnTrailingEdge = mode == OneHandedHudMode.RIGHT_THUMB,
                            measuredActionClusterHeight = (48f * scale).dp,
                            measuredMovementPadHeight = (152f * scale).dp,
                            isNarrowActionStack = true,
                            useDpad = false,
                            autoHideWhenIdle = false,
                            movementPadRevealed = true,
                            joystickDiameterDp = joystickDiameter,
                            zenMode = false,
                            imeVisible = false,
                            minimapScale = scale,
                            extraHorizontalInsetDp = 0.dp,
                            minimapVisible = true,
                            minimapPanned = false,
                            anyBottomSheetExpanded = false,
                            trailingDrawerClearance = 0.dp,
                            effectiveOneHandedMode = mode,
                            measuredUtilityRailHeight = measuredRailHeight,
                            oneHandedUtilityRailVisible = true,
                        )

                        val label = "${widthDp.value.toInt()}x${heightDp.value.toInt()} $mode scale=$scale mcp=$mcpActive"
                        val minimapBottomDp = clearance.minimapTopClearance + clearance.minimapBudget.totalHeightDp
                        val railTopDp = heightDp - hudBottomClearance - measuredRailHeight
                        assertTrue(
                            "bottomReservedForMinimap (${clearance.bottomReservedForMinimap}) must clear measured rail ($measuredRailHeight) + gutter ($label)",
                            clearance.bottomReservedForMinimap >= hudBottomClearance + measuredRailHeight + HUD_SLOT_VERTICAL_GUTTER,
                        )
                        assertTrue(
                            "Minimap bottom ($minimapBottomDp) must stay >= $HUD_SLOT_VERTICAL_GUTTER above utility rail top ($railTopDp) ($label)",
                            minimapBottomDp.value <= (railTopDp - HUD_SLOT_VERTICAL_GUTTER).value + 1e-3f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun oneHanded360x800Default1xKeepsMinimapExpandedAndThumbDockBannerBelow380dp() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 70.dp
        val defaultRailHeight = 5 * 48 + 4 * 8 // 272dp in standard density (264dp in compact)
        val measuredRailDp = defaultRailHeight.dp

        for (mode in listOf(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.RIGHT_THUMB)) {
            val clearance = computeMinimapAndBannerClearance(
                viewportWidthDp = 360.dp,
                viewportMaxHeightDp = 800.dp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredBannerHeight = 0.dp,
                isCompactPhone = true,
                bannerActive = false,
                camFlyOnTrailingEdge = mode == OneHandedHudMode.RIGHT_THUMB,
                measuredActionClusterHeight = 48.dp,
                measuredMovementPadHeight = 152.dp,
                isNarrowActionStack = true,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
                zenMode = false,
                imeVisible = false,
                minimapScale = 1.0f,
                extraHorizontalInsetDp = 0.dp,
                minimapVisible = true,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = 0.dp,
                effectiveOneHandedMode = mode,
                measuredUtilityRailHeight = measuredRailDp,
                oneHandedUtilityRailVisible = true,
            )
            assertFalse(
                "Compact minimap must stay expanded on 360x800dp at 1.0x scale in $mode",
                clearance.minimapBudget.collapsedToPill,
            )
            val bannerBottomPadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = 800.dp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = 152.dp,
                measuredActionClusterHeight = 48.dp,
                measuredUtilityRailHeight = measuredRailDp,
                zenMode = false,
                imeVisible = false,
            )
            assertTrue(
                "Thumb-dock banner bottom padding ($bannerBottomPadding) must stay below 380dp on 360x800dp ($mode)",
                bannerBottomPadding < 380.dp,
            )
        }
    }

    @Test
    fun hasActiveOneHandedDemotedToolReflectsDemotedAndConditionalTools() {
        assertFalse(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.NONE,
                complexityXRayEnabled = false,
                scriptDebugHasEntries = false,
                scriptDebugUnreadCount = 0,
            ),
        )
        assertTrue(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.COMMAND_PALETTE,
                complexityXRayEnabled = false,
                scriptDebugHasEntries = false,
                scriptDebugUnreadCount = 0,
            ),
        )
        assertTrue(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.TARGET_PICKER,
                complexityXRayEnabled = false,
                scriptDebugHasEntries = false,
                scriptDebugUnreadCount = 0,
            ),
        )
        assertTrue(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.NONE,
                complexityXRayEnabled = true,
                scriptDebugHasEntries = false,
                scriptDebugUnreadCount = 0,
            ),
        )
        assertTrue(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.NONE,
                complexityXRayEnabled = false,
                scriptDebugHasEntries = true,
                scriptDebugUnreadCount = 0,
            ),
        )
    }

    @Test
    fun resolveWorldHudFoldableSafePaneMetricsHandlesFlatBookLtrRtlAndTabletop() {
        val flat = resolveWorldHudFoldableSafePaneMetrics(
            posture = WindowPostureState.FLAT,
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
        )
        assertFalse("FLAT posture must remain unconstrained", flat.isConstrained)
        assertEquals(DevicePostureKind.FLAT, flat.postureKind)
        assertEquals(720.dp, flat.topPaneWidthDp)
        assertEquals(900.dp, flat.topPaneHeightDp)
        assertEquals(720.dp, flat.bottomPaneWidthDp)
        assertEquals(900.dp, flat.bottomPaneHeightDp)

        val widthsAndHinges = listOf(
            Triple(600.dp, HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900), FoldingFeature.OcclusionType.FULL),
            Triple(720.dp, HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900), FoldingFeature.OcclusionType.FULL),
            Triple(840.dp, HingeBoundsPx(left = 420, top = 0, right = 420, bottom = 900), FoldingFeature.OcclusionType.NONE),
        )
        for ((widthDp, hinge, occlusion) in widthsAndHinges) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = occlusion,
            )
            val minGap = resolveMinHingeGapDp(posture)
            val rawGap = (hinge.right - hinge.left).toFloat()
            val effectiveGap = maxOf(rawGap, minGap)
            val expectedHalfWidth = (widthDp.value - effectiveGap) * 0.5f

            val ltr = resolveWorldHudFoldableSafePaneMetrics(
                posture = posture,
                viewportWidthDp = widthDp,
                viewportHeightDp = 900.dp,
                layoutDirection = LayoutDirection.Ltr,
                density = 1f,
            )
            assertTrue("BOOK LTR ($widthDp) must be constrained", ltr.isBookConstrained)
            assertEquals(expectedHalfWidth, ltr.topPaneWidthDp.value, 0.5f)
            assertEquals(expectedHalfWidth, ltr.bottomPaneWidthDp.value, 0.5f)
            assertTrue("BOOK LTR pane must sit right of hinge", ltr.bottomSafePanePx.leftPx >= hinge.right.toFloat() - 0.5f)

            val rtl = resolveWorldHudFoldableSafePaneMetrics(
                posture = posture,
                viewportWidthDp = widthDp,
                viewportHeightDp = 900.dp,
                layoutDirection = LayoutDirection.Rtl,
                density = 1f,
            )
            assertTrue("BOOK RTL ($widthDp) must be constrained", rtl.isBookConstrained)
            assertEquals(expectedHalfWidth, rtl.topPaneWidthDp.value, 0.5f)
            assertEquals(0f, rtl.bottomSafePanePx.leftPx, 0.01f)
            assertTrue("BOOK RTL pane must stay left of hinge", rtl.bottomSafePanePx.rightPx <= hinge.left.toFloat() + 0.5f)
        }

        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletop = resolveWorldHudFoldableSafePaneMetrics(
            posture = tabletopPosture,
            viewportWidthDp = 600.dp,
            viewportHeightDp = 800.dp,
            density = 1f,
        )
        assertTrue("TABLETOP posture must be constrained", tabletop.isTabletopConstrained)
        assertEquals(600.dp, tabletop.topPaneWidthDp)
        assertEquals(390.dp, tabletop.topPaneHeightDp)
        assertEquals(600.dp, tabletop.bottomPaneWidthDp)
        assertEquals(390.dp, tabletop.bottomPaneHeightDp)
        assertEquals(410.dp, tabletop.bottomPaneTopDp)
    }

    @Test
    fun computeDockedToolHostLayoutRespectsBookWidthAndTabletopHeightAndPreservesFlat() {
        // FLAT posture remains verbatim
        val flatLayout = computeDockedToolHostLayout(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
        )
        val flatWithMetrics = computeDockedToolHostLayout(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
            foldableSafePanes = resolveWorldHudFoldableSafePaneMetrics(
                posture = WindowPostureState.FLAT,
                viewportWidthDp = 720.dp,
                viewportHeightDp = 900.dp,
            ),
        )
        assertEquals(flatLayout, flatWithMetrics)

        // BOOK posture across 600dp, 720dp, and 840dp in both LTR and RTL (including expandedFullWidth for Places)
        val bookCases = listOf(
            600.dp to HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900),
            720.dp to HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            840.dp to HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 900),
        )
        for ((widthDp, hinge) in bookCases) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            )
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                val panes = resolveWorldHudFoldableSafePaneMetrics(
                    posture = posture,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    layoutDirection = direction,
                    density = 1f,
                )
                val standard = computeDockedToolHostLayout(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    hudTopClearance = 66.dp,
                    expandedFullWidth = false,
                    foldableSafePanes = panes,
                )
                val expandedPlaces = computeDockedToolHostLayout(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    hudTopClearance = 66.dp,
                    expandedFullWidth = true,
                    foldableSafePanes = panes,
                )
                val creativeStudio = computeDockedToolHostLayout(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    hudTopClearance = 66.dp,
                    widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
                    foldableSafePanes = panes,
                )
                val maxAllowedInPane = panes.bottomPaneWidthDp - HUD_DOCKED_SIDE_DRAWER_MARGIN * 2
                assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, standard.placement)
                assertTrue(
                    "Standard drawer ($widthDp $direction) width=${standard.widthDp} must fit inside trailing pane ($maxAllowedInPane)",
                    standard.widthDp <= maxAllowedInPane,
                )
                assertTrue(
                    "Expanded Places drawer ($widthDp $direction) width=${expandedPlaces.widthDp} must fit inside trailing pane ($maxAllowedInPane)",
                    expandedPlaces.widthDp <= maxAllowedInPane,
                )
                assertEquals(
                    "Creative studio ($widthDp $direction) must clamp cleanly to bottomPaneWidthDp - horizontalEdge * 2 in BOOK posture",
                    maxAllowedInPane,
                    creativeStudio.widthDp,
                )
                assertTrue(
                    "trailingReservedWidthDp (${standard.trailingReservedWidthDp}) must stay <= pane width (${panes.bottomPaneWidthDp}) so endEdgePadding never lands on the hinge",
                    standard.trailingReservedWidthDp <= panes.bottomPaneWidthDp,
                )
                assertTrue(
                    "Expanded Places trailingReservedWidthDp (${expandedPlaces.trailingReservedWidthDp}) must stay <= pane width (${panes.bottomPaneWidthDp})",
                    expandedPlaces.trailingReservedWidthDp <= panes.bottomPaneWidthDp,
                )
                assertTrue(
                    "Creative studio trailingReservedWidthDp (${creativeStudio.trailingReservedWidthDp}) must stay <= pane width (${panes.bottomPaneWidthDp})",
                    creativeStudio.trailingReservedWidthDp <= panes.bottomPaneWidthDp,
                )
            }
        }

        // TABLETOP posture constrains drawer height to the lower pane below the horizontal hinge
        val tabletopPanes = resolveWorldHudFoldableSafePaneMetrics(
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            ),
            viewportWidthDp = 600.dp,
            viewportHeightDp = 800.dp,
            density = 1f,
        )
        val tabletopDrawer = computeDockedToolHostLayout(
            viewportWidthDp = 600.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            foldableSafePanes = tabletopPanes,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, tabletopDrawer.placement)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_MARGIN, tabletopDrawer.topClearanceDp)
        assertTrue(
            "TABLETOP drawer height (${tabletopDrawer.maxHeightDp}) + vertical margins must stay within lower pane (${tabletopPanes.bottomPaneHeightDp})",
            tabletopDrawer.topClearanceDp + tabletopDrawer.maxHeightDp + HUD_DOCKED_SIDE_DRAWER_MARGIN <= tabletopPanes.bottomPaneHeightDp,
        )
    }

    @Test
    fun computeTopBannerSlotLayoutAndChatBarMaxWidthCapToBookSafePaneAndPreserveFlat() {
        val flatBanner = computeTopBannerSlotLayout(
            viewportWidthDp = 720.dp,
            minimapVisible = false,
            minimapWidthDp = 0.dp,
        )
        assertEquals(460.dp, flatBanner.maxWidthDp)

        val flatChat = computeChatBarMaxWidthDp(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
        )
        assertEquals(680.dp, flatChat)

        val bookCases = listOf(
            600.dp to HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900),
            720.dp to HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            840.dp to HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 900),
        )
        for ((widthDp, hinge) in bookCases) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            )
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                val panes = resolveWorldHudFoldableSafePaneMetrics(
                    posture = posture,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    layoutDirection = direction,
                    density = 1f,
                )
                val bannerLayout = computeTopBannerSlotLayout(
                    viewportWidthDp = widthDp,
                    minimapVisible = false,
                    minimapWidthDp = 0.dp,
                    safePaneWidthDp = panes.topPaneWidthDp,
                )
                assertEquals(
                    "Top banner maxWidth in BOOK ($widthDp $direction) must cap to safe pane minus 24dp margins",
                    panes.topPaneWidthDp - 24.dp,
                    bannerLayout.maxWidthDp,
                )
                val chatWidth = computeChatBarMaxWidthDp(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    safePaneWidthDp = panes.bottomPaneWidthDp,
                )
                assertTrue(
                    "Chat bar width ($chatWidth) in BOOK ($widthDp $direction) must fit inside safe pane (${panes.bottomPaneWidthDp - 16.dp})",
                    chatWidth <= panes.bottomPaneWidthDp - 16.dp,
                )
            }
        }
    }

    @Test
    fun solve2dClusterLayoutPlacesAllTenClustersWithoutOverlapAcrossPortraitAndLandscape() {
        val scenarios = listOf(
            "portrait" to (412f to 915f),
            "landscape" to (915f to 412f),
            "tablet" to (1280f to 800f),
        )
        val layout = HudOverlayLayoutSettings.DEFAULT
        val sizes = mapOf(
            Hud2dClusterId.TOP_ESSENTIALS to (360f to 48f),
            Hud2dClusterId.MOVEMENT_PAD to (140f to 140f),
            Hud2dClusterId.ACTION_CLUSTER to (132f to 148f),
            Hud2dClusterId.CHAT_BAR to (340f to 56f),
            Hud2dClusterId.MINIMAP to (160f to 160f),
            Hud2dClusterId.PERF_LAG to (140f to 52f),
            Hud2dClusterId.DESKTOP_CAMERA_HUD to (190f to 140f),
            Hud2dClusterId.MACRO_STRIP to (280f to 48f),
            Hud2dClusterId.VOICE_CAPTIONS to (300f to 76f),
            Hud2dClusterId.HOP_ITINERARY to (260f to 52f),
        )
        for ((label, dims) in scenarios) {
            val (w, h) = dims
            val safeArea = WorldHudSlotLayout.compute2dSafeArea(
                viewportWidthDp = w,
                viewportHeightDp = h,
                layoutSettings = layout,
            )
            // No customPosition: solver applies each cluster's default position.
            val inputs = Hud2dClusterId.entries.map { id ->
                val (cw, ch) = sizes.getValue(id)
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = id,
                    widthDp = cw,
                    heightDp = ch,
                )
            }
            val liveResolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusters = inputs,
                layoutSettings = layout,
            )
            val editResolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusters = inputs,
                layoutSettings = layout,
            )
            assertEquals("All 10 clusters must be resolved in $label", 10, liveResolved.size)
            assertEquals("Edit mode and live mode must produce identical placements in $label", liveResolved, editResolved)
            for ((id, placement) in liveResolved) {
                assertTrue(
                    "$id in $label must stay within safeArea horizontally",
                    placement.bounds.left >= safeArea.left - 0.5f && placement.bounds.right <= safeArea.right + 0.5f,
                )
                assertTrue(
                    "$id in $label must stay within safeArea vertically",
                    placement.bounds.top >= safeArea.top - 0.5f && placement.bounds.bottom <= safeArea.bottom + 0.5f,
                )
            }
        }
    }

    @Test
    fun desktopCameraHudPlacementCapsMaxPanelWidthAndAvoidsDrawerClusterAndMinimapOn840x480() {
        val width = 840.dp
        val height = 480.dp
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
        val dockedTrailingClearance = HUD_DOCKED_SIDE_DRAWER_WIDTH + HUD_DOCKED_SIDE_DRAWER_MARGIN + HUD_SLOT_HORIZONTAL_GUTTER
        assertEquals(360.dp, dockedTrailingClearance)

        val clusterWidth = 174.dp
        val clusterHeight = 160.dp
        val oversizedMeasuredWidth = 420.dp

        val drawerPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = width,
            viewportHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            trailingDrawerClearance = dockedTrailingClearance,
            bottomEndClusterVisible = true,
            measuredBottomEndClusterHeight = clusterHeight,
            fallbackBottomEndClusterHeight = clusterHeight,
            measuredBottomEndClusterWidth = clusterWidth,
            fallbackBottomEndClusterWidth = clusterWidth,
            panelWidthDp = oversizedMeasuredWidth,
        )

        val expectedDrawerMaxWidth = width - HUD_BOTTOM_CLUSTER_EDGE_PADDING - dockedTrailingClearance - clusterWidth - HUD_SLOT_HORIZONTAL_GUTTER
        assertEquals(expectedDrawerMaxWidth, drawerPlacement.maxPanelWidthDp)
        assertTrue(
            "maxPanelWidthDp (${drawerPlacement.maxPanelWidthDp}) must stay within [DESKTOP_CAMERA_HUD_WIDTH, DESKTOP_CAMERA_HUD_MAX_WIDTH]",
            drawerPlacement.maxPanelWidthDp in DESKTOP_CAMERA_HUD_WIDTH..DESKTOP_CAMERA_HUD_MAX_WIDTH,
        )

        val drawerPanelBounds = drawerPlacement.panelBounds(
            viewportWidthDp = width,
            viewportHeightDp = height,
            panelWidthDp = oversizedMeasuredWidth,
        )
        assertEquals(drawerPlacement.maxPanelWidthDp.value, drawerPanelBounds.width, 0.01f)
        assertTrue("Panel must stay within start edge padding: left=${drawerPanelBounds.left}", drawerPanelBounds.left >= HUD_BOTTOM_CLUSTER_EDGE_PADDING.value - 0.01f)

        val clusterRight = (width - dockedTrailingClearance).value
        val clusterRect = HudRect(
            left = clusterRight - clusterWidth.value,
            top = (height - hudBottomClearance - clusterHeight).value,
            right = clusterRight,
            bottom = (height - hudBottomClearance).value,
        )
        assertFalse(
            "Clamped DesktopCameraHud must not overlap bottom-end cluster with 360dp docked drawer: panel=$drawerPanelBounds cluster=$clusterRect",
            drawerPanelBounds.overlaps(clusterRect),
        )

        val obstacles = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = width,
            viewportHeightDp = height,
            placement = drawerPlacement,
            desktopCameraHudVisible = true,
            panelWidthDp = oversizedMeasuredWidth,
        )
        assertEquals(2, obstacles.size)
        assertEquals(drawerPlacement.maxPanelWidthDp.value, obstacles.first().width, 0.01f)

        // Minimap avoidance on 840x480dp with oversized measured panel width must also remain overlap-free.
        val minimapBounds = HudRect(
            left = 634f,
            top = hudTopClearance.value,
            right = 830f,
            bottom = hudTopClearance.value + 160f,
        )
        val minimapPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = width,
            viewportHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            bottomEndClusterVisible = true,
            measuredBottomEndClusterHeight = 160.dp,
            fallbackBottomEndClusterHeight = 160.dp,
            measuredBottomEndClusterWidth = 156.dp,
            fallbackBottomEndClusterWidth = 156.dp,
            panelWidthDp = oversizedMeasuredWidth,
            minimapBounds = minimapBounds,
        )
        val minimapPanelBounds = minimapPlacement.panelBounds(
            viewportWidthDp = width,
            viewportHeightDp = height,
            panelWidthDp = oversizedMeasuredWidth,
        )
        assertTrue(
            "Panel width (${minimapPanelBounds.width}) must be clamped to maxPanelWidthDp (${minimapPlacement.maxPanelWidthDp})",
            minimapPanelBounds.width <= minimapPlacement.maxPanelWidthDp.value + 0.01f,
        )
        assertFalse(
            "Clamped DesktopCameraHud must not overlap minimap on 840x480dp: panel=$minimapPanelBounds minimap=$minimapBounds",
            minimapPanelBounds.overlaps(minimapBounds),
        )
    }

    @Test
    fun desktopCameraHudMinWidthAndObstaclesScaleConsistentlyWithActionClusterScale() {
        val baseSpacing = 10.dp
        val minWidth075 = resolveDesktopCameraHudMinWidth(
            gridSpacing = computeScaledHudSpacingDp(baseSpacing, 0.75f, maxSpacing = 14.dp),
            hudScale = 0.75f,
        )
        val minWidth100 = resolveDesktopCameraHudMinWidth(
            gridSpacing = computeScaledHudSpacingDp(baseSpacing, 1.0f, maxSpacing = 14.dp),
            hudScale = 1.0f,
        )
        val minWidth140 = resolveDesktopCameraHudMinWidth(
            gridSpacing = computeScaledHudSpacingDp(baseSpacing, 1.40f, maxSpacing = 14.dp),
            hudScale = 1.40f,
        )
        assertEquals(DESKTOP_CAMERA_HUD_WIDTH, minWidth100)
        assertTrue("0.75x minWidth ($minWidth075) must shrink below 1.0x ($minWidth100) while preserving 48dp buttons", minWidth075 < minWidth100 && minWidth075 >= 16.dp + HUD_MIN_TOUCH_TARGET * 3)
        assertTrue("1.40x minWidth ($minWidth140) must grow above 1.0x ($minWidth100)", minWidth140 > minWidth100)

        val placement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 720.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            panelWidthDp = minWidth140,
        )
        val obstacles100 = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 720.dp,
            placement = placement,
            desktopCameraHudVisible = true,
            panelWidthDp = minWidth100,
        )
        val obstacles140 = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 720.dp,
            placement = placement,
            desktopCameraHudVisible = true,
            panelWidthDp = minWidth140,
        )
        assertTrue(
            "Obstacle width at 1.40x (${obstacles140.first().width}) must exceed 1.0x (${obstacles100.first().width})",
            obstacles140.first().width > obstacles100.first().width,
        )
    }

    @Test
    fun computeActionClusterFallbackWidthDpScalesByIconAndSpacingDeltasAcrossAllStates() {
        // Wide rows (compactActionRows = false)
        // Standing [!isSeated && !isFlying]: [Posture (icon), Cam, Fly] -> 174dp + 1*iconDelta + 2*spacingDelta
        assertEquals(171.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(174.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(198.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Flying [!isSeated && isFlying]: [Cam, Fly] -> 160dp + 0*iconDelta + 1*spacingDelta
        assertEquals(158.5f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(160.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(162.4f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Seated [isSeated && !isGroundSitting]: [Cam, Sit] -> 160dp + 1*spacingDelta
        assertEquals(158.5f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(160.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(162.4f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Ground-sitting [isSeated && isGroundSitting]: [Cam] -> 96dp (fixed chip width)
        assertEquals(96.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = true, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(96.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = true, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(96.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = true, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Posture-expanded standing: [Posture (icon), Cam, Sit, Fly] -> 228dp + 1*iconDelta + 3*spacingDelta
        assertEquals(223.5f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, postureExpanded = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(228.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, postureExpanded = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(254.4f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, postureExpanded = true, actionClusterScale = 1.40f).value, 0.01f)

        // Worn HUD standing: [Posture (icon), Cam, Fly, HUD] -> 244dp + 1*iconDelta + 3*spacingDelta
        assertEquals(239.5f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(244.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(270.4f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.40f).value, 0.01f)

        // Worn HUD + posture-expanded standing: [Posture (icon), Cam, Sit, Fly, HUD] -> 312dp + 1*iconDelta + 4*spacingDelta
        assertEquals(306.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, postureExpanded = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(312.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, postureExpanded = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(340.8f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, postureExpanded = true, actionClusterScale = 1.40f).value, 0.01f)

        // Worn HUD seated: [Cam, Sit, HUD] -> 228dp + 0*iconDelta + 2*spacingDelta
        assertEquals(225.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(228.0f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(232.8f, computeActionClusterFallbackWidthDp(compactActionRows = false, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.40f).value, 0.01f)

        // Compact rows (compactActionRows = true)
        // Standing: [Posture (icon), Cam, Fly] -> 166dp + 1*iconDelta + 2*spacingDelta
        assertEquals(163.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(166.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(190.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Flying: [Cam, Fly] -> 158dp + 1*spacingDelta
        assertEquals(156.5f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(158.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(160.4f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = true, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Seated without worn HUD: [Cam] / [Sit] -> 156dp
        assertEquals(156.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(156.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(156.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = false, actionClusterScale = 1.40f).value, 0.01f)

        // Seated with worn HUD: [Sit, HUD] -> 162dp + 1*spacingDelta
        assertEquals(160.5f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(162.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(164.4f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = true, isGroundSitting = false, isFlying = false, hasWornHud = true, actionClusterScale = 1.40f).value, 0.01f)

        // Compact worn HUD adjust mode: 166dp at 1.0x, 3-button pan row (218.4dp) at 1.40x
        assertEquals(163.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, hudAdjustActive = true, actionClusterScale = 0.75f).value, 0.01f)
        assertEquals(166.0f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, hudAdjustActive = true, actionClusterScale = 1.0f).value, 0.01f)
        assertEquals(218.4f, computeActionClusterFallbackWidthDp(compactActionRows = true, isSeated = false, isGroundSitting = false, isFlying = false, hasWornHud = true, hudAdjustActive = true, actionClusterScale = 1.40f).value, 0.01f)
    }

    @Test
    fun preMeasurementInlineChatBarPlacementMatchesComponentScaledActionClusterWidthAcrossLandscapeScales() {
        fun checkInline(widthDp: Dp, heightDp: Dp, actionScale: Float): Boolean {
            val joystick = computeJoystickDiameter(viewportWidthDp = widthDp, viewportHeightDp = heightDp)
            val (padWidth, _) = computeMovementPadFallbackSizeDp(
                isNarrowToolbar = false,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = joystick,
                isTabletViewport = false,
            )
            val actionWidth = computeActionClusterFallbackWidthDp(
                compactActionRows = false,
                isSeated = false,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                actionClusterScale = actionScale,
            )
            val chatBarWidth = computeChatBarMaxWidthDp(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
            )
            return canPlaceBottomClustersInlineWithChatBar(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
                chatBarVisible = true,
                chatBarWidthDp = chatBarWidth,
                leftClusterWidthDp = padWidth,
                rightClusterWidthDp = actionWidth,
                startEdgePaddingDp = 12.dp,
                endEdgePaddingDp = 12.dp,
            )
        }

        // At 1.40x on 800x360dp and 844x390dp, true 198dp action width keeps CHAT_BAR inline.
        assertTrue(
            "800x360dp at 1.40x must keep CHAT_BAR inline before first measurement",
            checkInline(widthDp = 800.dp, heightDp = 360.dp, actionScale = 1.40f),
        )
        assertTrue(
            "844x390dp at 1.40x must keep CHAT_BAR inline before first measurement",
            checkInline(widthDp = 844.dp, heightDp = 390.dp, actionScale = 1.40f),
        )

        // At 0.75x on 720x360dp, true 171dp action width does not fit inline and must stack cleanly.
        assertFalse(
            "720x360dp at 0.75x must stack CHAT_BAR before first measurement",
            checkInline(widthDp = 720.dp, heightDp = 360.dp, actionScale = 0.75f),
        )
    }

    @Test
    fun solveOneHandedSlotsAt140PercentOn360x800PreservesFull112dpUtilityRailWidth() {
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
            .copy(actionClusterScale = 1.40f)
        val geom = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutSettings = settings,
                isSeated = false,
                isFlying = false,
                hasWornHud = false,
                chatBarVisible = true,
            ),
        )
        assertEquals(
            "One-handed 360x800dp standing action cluster at 1.40x must use 190.0dp width",
            190.0f,
            geom.actionClusterBounds.width,
            0.01f,
        )
        assertEquals(
            "One-handed 360x800dp utility rail at 1.40x must preserve full 112.0dp width",
            112.0f,
            geom.utilityRailBounds.width,
            0.01f,
        )
    }

    @Test
    fun solveBottomSlotsActionClusterWidthMatchesComponentScaledFallbackAcrossViewportsAndScales() {
        val viewports = listOf(
            360f to 800f,
            800f to 360f,
            1280f to 800f,
        )
        val scales = listOf(0.75f, 1.0f, 1.40f)

        for ((width, height) in viewports) {
            val compactRows = width < HUD_NARROW_ACTION_STACK_MAX_WIDTH.value
            for (scale in scales) {
                val layout = HudOverlayLayoutSettings.DEFAULT.copy(actionClusterScale = scale)
                val solved = WorldHudSlotLayout.solveBottomSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    placement = ThumbstickPlacement.LEFT,
                    useDpad = false,
                    movementPadRevealed = true,
                    isSeated = false,
                    isFlying = false,
                    hasWornHud = false,
                    chatBarVisible = true,
                    layoutSettings = layout,
                )
                val expectedWidth = computeActionClusterFallbackWidthDp(
                    compactActionRows = compactRows,
                    isSeated = false,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    actionClusterScale = scale,
                ).value
                assertEquals(
                    "solveBottomSlots actionClusterBounds.width must match component-scaled fallback (${width.toInt()}x${height.toInt()} scale=$scale)",
                    expectedWidth,
                    solved.actionClusterBounds.width,
                    0.01f,
                )
            }
        }
    }

    @Test
    fun topCenterBannerQueueDoesNotPreemptHopItineraryCluster() {
        // HopItineraryHudPill now lives in its own Hud2dClusterId.HOP_ITINERARY slot,
        // so WorldHudBannerQueue.selectHighestPriority returns null when no top banners are active.
        assertEquals(null, WorldHudBannerQueue.selectHighestPriority())
        assertEquals(
            TopCenterBannerKind.CAPTURE_STATUS,
            WorldHudBannerQueue.selectHighestPriority(captureStatusVisible = true),
        )
    }

    @Test
    fun solveTopSlotsModelsSingleRowScaledHeightAcrossPhoneViewportsAndScales() {
        val phoneViewports = listOf(
            360f to 800f,
            390f to 844f,
            430f to 932f,
        )
        val scales = listOf(1.0f, 1.25f, 1.40f)

        for ((width, height) in phoneViewports) {
            for (scale in scales) {
                assertTrue(
                    "Phone ${width.toInt()}x${height.toInt()}dp @ ${scale}x must use single-row top essentials",
                    shouldUseSingleRowTopEssentials(
                        viewportWidthDp = width.dp,
                        viewportHeightDp = height.dp,
                        isTabletViewport = false,
                        topEssentialsScale = scale,
                    ),
                )
                val expectedChipHeight = computeScaledTouchTargetDp(scale = scale).value
                val solved = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    mcpKillSwitchVisible = true,
                    bannerActive = true,
                    layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(topEssentialsScale = scale),
                    densityProfile = DensityProfile.STANDARD,
                )
                val topStart = requireNotNull(solved.topStartBounds)
                val solvedHudTopClearanceDp = requireNotNull(solved.bannerBounds).top
                assertEquals(
                    "Phone ${width.toInt()}x${height.toInt()}dp @ ${scale}x topStartBounds.height must equal single-row scaled height",
                    expectedChipHeight,
                    topStart.height,
                    0.01f,
                )
                assertTrue(
                    "Phone ${width.toInt()}x${height.toInt()}dp @ ${scale}x hudTopClearance (${solvedHudTopClearanceDp}dp) must stay <= 83.2dp",
                    solvedHudTopClearanceDp <= 83.2f + 0.01f,
                )
                assertFalse(
                    "Phone ${width.toInt()}x${height.toInt()}dp @ ${scale}x topStart must not overlap topEnd",
                    topStart.overlaps(solved.topEndBounds),
                )
            }
        }

        // Wide tablet at 1.0x scale remains eligible for multi-row flow layout; at 1.40x scale it uses single-row.
        assertFalse(
            shouldUseSingleRowTopEssentials(
                viewportWidthDp = 1280.dp,
                viewportHeightDp = 800.dp,
                isTabletViewport = true,
                topEssentialsScale = 1.0f,
            ),
        )
        assertTrue(
            shouldUseSingleRowTopEssentials(
                viewportWidthDp = 1280.dp,
                viewportHeightDp = 800.dp,
                isTabletViewport = true,
                topEssentialsScale = 1.40f,
            ),
        )

        // Direct computeTopStartBarSizeDp verification for crowded single-row vs wrapping tablet.
        val crowdedChips = listOf(84f, 84f, 92f, 96f, 108f, 112f)
        val (singleRowW, singleRowH) = computeTopStartBarSizeDp(
            availableWidthDp = 220f,
            chipWidthsDp = crowdedChips,
            chipHeightDp = 67.2f,
            spacingDp = 8.4f,
            isTabletViewport = false,
            singleRow = true,
        )
        assertEquals(220f, singleRowW, 0.01f)
        assertEquals(67.2f, singleRowH, 0.01f)

        val (_, wrappedH) = computeTopStartBarSizeDp(
            availableWidthDp = 220f,
            chipWidthsDp = crowdedChips,
            chipHeightDp = 48f,
            spacingDp = 6f,
            isTabletViewport = true,
            singleRow = false,
        )
        assertTrue("Multi-row tablet flow calculation should wrap beyond 48dp (actual=$wrappedH)", wrappedH > 48f)
    }

    @Test
    fun compactPhoneMinimapShiftsBelowDefaultHopItineraryAndActiveTopBanner() {
        val hudTopClearance = 70.dp
        val measuredBannerHeight = 64.dp
        val measuredHopHeight = 82.dp

        val hopOnlyClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 360.dp,
            viewportMaxHeightDp = 740.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = 72.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 120.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 96.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            hopItineraryInDefaultSlot = true,
            measuredHopItineraryHeight = measuredHopHeight,
        )
        assertEquals(
            (hudTopClearance + measuredHopHeight + HUD_SLOT_VERTICAL_GUTTER).value,
            hopOnlyClearance.minimapTopClearance.value,
            0.01f,
        )

        val bannerAndHopClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 360.dp,
            viewportMaxHeightDp = 740.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = 72.dp,
            measuredBannerHeight = measuredBannerHeight,
            isCompactPhone = true,
            bannerActive = true,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 120.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 96.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            hopItineraryInDefaultSlot = true,
            measuredHopItineraryHeight = measuredHopHeight,
        )
        val expectedStackedMinimapTop = hudTopClearance +
            measuredBannerHeight +
            HUD_SLOT_VERTICAL_GUTTER +
            measuredHopHeight +
            HUD_SLOT_VERTICAL_GUTTER
        assertEquals(
            expectedStackedMinimapTop.value,
            bannerAndHopClearance.minimapTopClearance.value,
            0.01f,
        )

        // Custom-positioned HOP_ITINERARY (hopItineraryInDefaultSlot = false) must not shift minimap.
        val customPositionClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 360.dp,
            viewportMaxHeightDp = 740.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = 72.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 120.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 96.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            hopItineraryInDefaultSlot = false,
            measuredHopItineraryHeight = measuredHopHeight,
        )
        assertEquals(hudTopClearance.value, customPositionClearance.minimapTopClearance.value, 0.01f)
    }

    @Test
    fun wideViewportHopItineraryClampsWidthAtMaxScaleAndAvoidsMinimapAndDrawerOverlap() {
        val viewports = listOf(
            Triple(640.dp, 360.dp, 0.dp),
            Triple(840.dp, 600.dp, 0.dp),
            Triple(1024.dp, 720.dp, 352.dp),
        )
        for ((widthDp, heightDp, trailingDrawerDp) in viewports) {
            val hudTopClearance = 66.dp
            val clearance = computeMinimapAndBannerClearance(
                viewportWidthDp = widthDp,
                viewportMaxHeightDp = heightDp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = 72.dp,
                measuredBannerHeight = 0.dp,
                isCompactPhone = false,
                bannerActive = false,
                camFlyOnTrailingEdge = true,
                measuredActionClusterHeight = 96.dp,
                measuredMovementPadHeight = 120.dp,
                isNarrowActionStack = false,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = 136.dp,
                zenMode = false,
                imeVisible = false,
                minimapScale = 1f,
                extraHorizontalInsetDp = 0.dp,
                minimapVisible = trailingDrawerDp == 0.dp,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = trailingDrawerDp,
                hopItineraryInDefaultSlot = true,
                measuredHopItineraryHeight = 76.dp,
            )
            // Wide viewport must not shift minimap vertically for default HOP_ITINERARY.
            assertEquals(hudTopClearance.value, clearance.minimapTopClearance.value, 0.01f)

            val clampedMaxScaleWidth = computeHopItineraryPillMaxWidth(
                maxWidth = clearance.topBannerLayout.maxWidthDp,
                scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            )
            assertEquals(
                "1.40x scale must clamp pill width to topBannerLayout.maxWidthDp on ${widthDp}x$heightDp",
                clearance.topBannerLayout.maxWidthDp.value,
                clampedMaxScaleWidth.value,
                0.01f,
            )
            val scaledDownWidth = computeHopItineraryPillMaxWidth(
                maxWidth = clearance.topBannerLayout.maxWidthDp,
                scale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            )
            assertEquals(
                clearance.topBannerLayout.maxWidthDp.value * HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
                scaledDownWidth.value,
                0.01f,
            )

            val hopBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.HOP_ITINERARY,
                viewportWidthDp = widthDp.value,
                viewportHeightDp = heightDp.value,
                clusterWidthDp = clampedMaxScaleWidth.value,
                clusterHeightDp = 76f,
                hudTopClearanceDp = hudTopClearance.value,
                activeTopBanner = false,
                topBannerLayout = clearance.topBannerLayout,
                trailingDrawerClearanceDp = trailingDrawerDp.value,
            )
            if (trailingDrawerDp == 0.dp) {
                val minimapBounds = computeDefaultMinimapBounds(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    minimapTopClearance = clearance.minimapTopClearance,
                    minimapBudget = clearance.minimapBudget,
                    extraHorizontalInsetDp = 0.dp,
                )
                assertFalse(
                    "Scaled HOP_ITINERARY ($hopBounds) must not overlap minimap ($minimapBounds) on ${widthDp}x$heightDp",
                    hopBounds.overlaps(minimapBounds),
                )
            } else {
                assertTrue(
                    "Scaled HOP_ITINERARY right (${hopBounds.right}) must stay left of docked drawer (${widthDp.value - trailingDrawerDp.value})",
                    hopBounds.right <= widthDp.value - trailingDrawerDp.value + 0.01f,
                )
            }
        }
    }

    @Test
    fun hopItineraryActiveBannerStackingAndSingleExtraTopPadding() {
        val extraHudPadTop = 14.dp
        val hudTopClearance = computeHudTopClearance(measuredTopHudHeight = 56.dp + extraHudPadTop)

        // Without an active top banner, top offset equals hudTopClearance directly (no double extraHudPadTop).
        assertEquals(
            hudTopClearance.value,
            computeHopItineraryTopClearance(
                hudTopClearance = hudTopClearance,
                bannerActive = false,
                measuredBannerHeight = 0.dp,
            ).value,
            0.01f,
        )

        // With an active top banner before first measurement, floors banner height to HUD_MIN_TOP_BANNER_HEIGHT.
        assertEquals(
            (hudTopClearance + HUD_MIN_TOP_BANNER_HEIGHT + HUD_SLOT_VERTICAL_GUTTER).value,
            computeHopItineraryTopClearance(
                hudTopClearance = hudTopClearance,
                bannerActive = true,
                measuredBannerHeight = 0.dp,
            ).value,
            0.01f,
        )

        // With a measured active top banner, stacks cleanly below with an 8dp gutter and zero overlap.
        val measuredBannerHeight = 72.dp
        val topBannerLayout = TopBannerSlotLayout(maxWidthDp = 336.dp, endPaddingDp = 12.dp)
        val bannerBounds = WorldHudSlotLayout.computeTopBannerBounds(
            viewportWidthDp = 360f,
            viewportHeightDp = 740f,
            hudTopClearanceDp = hudTopClearance.value,
            topBannerLayout = topBannerLayout,
            measuredBannerHeightDp = measuredBannerHeight.value,
        )
        val hopBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.HOP_ITINERARY,
            viewportWidthDp = 360f,
            viewportHeightDp = 740f,
            clusterWidthDp = 320f,
            clusterHeightDp = 80f,
            hudTopClearanceDp = hudTopClearance.value,
            activeTopBanner = true,
            measuredBannerHeightDp = measuredBannerHeight.value,
            topBannerLayout = topBannerLayout,
        )
        assertFalse(bannerBounds.overlaps(hopBounds))
        assertEquals(HUD_SLOT_VERTICAL_GUTTER.value, bannerBounds.verticalGapTo(hopBounds), 0.01f)
    }

    @Test
    fun computeDefaultClusterBoundsMatchesLiveHopItineraryPlacementAcrossViewports() {
        val cases = listOf(
            // Compact phone with active top banner and extra horizontal padding
            Triple(360f to 740f, true, 6f),
            // Wide tablet with minimap clear-span occlusion and no top banner
            Triple(900f to 640f, false, 4f),
        )
        for ((viewport, bannerActive, extraH) in cases) {
            val (w, h) = viewport
            val isCompact = w < HUD_COMPACT_PHONE_MAX_WIDTH.value
            val hudTop = 68f
            val measuredBannerH = if (bannerActive) 60f else 0f
            val pillW = 300f
            val pillH = 74f
            val clearance = computeMinimapAndBannerClearance(
                viewportWidthDp = w.dp,
                viewportMaxHeightDp = h.dp,
                hudTopClearance = hudTop.dp,
                hudBottomClearance = 72.dp,
                measuredBannerHeight = measuredBannerH.dp,
                isCompactPhone = isCompact,
                bannerActive = bannerActive,
                camFlyOnTrailingEdge = true,
                measuredActionClusterHeight = 96.dp,
                measuredMovementPadHeight = 120.dp,
                isNarrowActionStack = isCompact,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = if (isCompact) 96.dp else 136.dp,
                zenMode = false,
                imeVisible = false,
                minimapScale = 1f,
                extraHorizontalInsetDp = extraH.dp,
                minimapVisible = true,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = 0.dp,
                hopItineraryInDefaultSlot = true,
                measuredHopItineraryHeight = pillH.dp,
            )

            val bounds = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.HOP_ITINERARY,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = pillW,
                clusterHeightDp = pillH,
                minimapTopClearanceDp = clearance.minimapTopClearance.value,
                hudBottomClearanceDp = 72f,
                extraHudPadHDp = extraH,
                hudTopClearanceDp = hudTop,
                activeTopBanner = bannerActive,
                measuredBannerHeightDp = measuredBannerH,
                topBannerLayout = clearance.topBannerLayout,
            )

            val expectedTop = computeHopItineraryTopClearance(
                hudTopClearance = hudTop.dp,
                bannerActive = bannerActive,
                measuredBannerHeight = measuredBannerH.dp,
            ).value
            val expectedStartPad = HUD_BOTTOM_CLUSTER_EDGE_PADDING.value + extraH
            val expectedEndPad = maxOf(expectedStartPad, clearance.topBannerLayout.endPaddingDp.value)
            val expectedAvailW = (w - expectedStartPad - expectedEndPad).coerceAtLeast(0f)
            val expectedW = pillW.coerceIn(0f, minOf(expectedAvailW, clearance.topBannerLayout.maxWidthDp.value))
            val expectedLeft = expectedStartPad + ((expectedAvailW - expectedW) * 0.5f)

            assertEquals(expectedTop, bounds.top, 0.01f)
            assertEquals(expectedTop + pillH, bounds.bottom, 0.01f)
            assertEquals(expectedLeft, bounds.left, 0.01f)
            assertEquals(expectedLeft + expectedW, bounds.right, 0.01f)
        }
    }

    @Test
    fun resolveTopBannerFixedObstacleExcludesHud2dLayoutEditWhileReservingRuntimeBanners() {
        val viewportWidth = 412f
        val viewportHeight = 915f
        val topBannerLayout = TopBannerSlotLayout(maxWidthDp = 280.dp, endPaddingDp = 88.dp)
        val hudTopClearance = 66f

        assertFalse(
            "HUD_2D_LAYOUT_EDIT must not be treated as a fixed obstacle",
            WorldHudSlotLayout.isTopBannerFixedObstacle(TopCenterBannerKind.HUD_2D_LAYOUT_EDIT),
        )
        assertEquals(
            null,
            WorldHudSlotLayout.resolveTopBannerFixedObstacle(
                activeTopBanner = TopCenterBannerKind.HUD_2D_LAYOUT_EDIT,
                isOneHandedActive = false,
                topBannerLayout = topBannerLayout,
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                hudTopClearanceDp = hudTopClearance,
                measuredBannerHeightDp = 72f,
            ),
        )

        for (runtimeBanner in listOf(
            TopCenterBannerKind.MCP_APPROVAL,
            TopCenterBannerKind.SAFE_ARRIVAL,
            TopCenterBannerKind.GRIEF_GUARD,
            TopCenterBannerKind.CAPTURE_STATUS,
        )) {
            assertTrue(
                "$runtimeBanner must remain a fixed obstacle",
                WorldHudSlotLayout.isTopBannerFixedObstacle(runtimeBanner),
            )
            val obstacle = WorldHudSlotLayout.resolveTopBannerFixedObstacle(
                activeTopBanner = runtimeBanner,
                isOneHandedActive = false,
                topBannerLayout = topBannerLayout,
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                hudTopClearanceDp = hudTopClearance,
                measuredBannerHeightDp = 72f,
            )
            assertTrue("$runtimeBanner must produce a non-empty obstacle rect", obstacle != null && obstacle.width > 0f && obstacle.height > 0f)
        }

        // Upper-center cluster must stay at identical bounds between edit mode (HUD_2D_LAYOUT_EDIT)
        // and live mode (no active banner), while MCP_APPROVAL displaces it out of the banner rect.
        val upperCenterSpec = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.CHAT_BAR,
                widthDp = 180f,
                heightDp = 52f,
                customPosition = Hud2dClusterPosition(0.5f, 0f),
            ),
        )
        val editObstacles = listOfNotNull(
            WorldHudSlotLayout.resolveTopBannerFixedObstacle(
                activeTopBanner = TopCenterBannerKind.HUD_2D_LAYOUT_EDIT,
                isOneHandedActive = false,
                topBannerLayout = topBannerLayout,
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                hudTopClearanceDp = hudTopClearance,
                measuredBannerHeightDp = 72f,
            ),
        )
        val liveResolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            clusters = upperCenterSpec,
            fixedObstacles = emptyList(),
        )
        val editResolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            clusters = upperCenterSpec,
            fixedObstacles = editObstacles,
        )
        assertEquals(
            "Upper-center cluster bounds must be identical during edit mode and after exiting edit mode",
            liveResolved,
            editResolved,
        )

        val mcpObstacle = WorldHudSlotLayout.resolveTopBannerFixedObstacle(
            activeTopBanner = TopCenterBannerKind.MCP_APPROVAL,
            isOneHandedActive = false,
            topBannerLayout = topBannerLayout,
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearanceDp = hudTopClearance,
            measuredBannerHeightDp = 72f,
        )!!
        val mcpResolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            clusters = upperCenterSpec,
            fixedObstacles = listOf(mcpObstacle),
        )
        assertFalse(
            "Runtime MCP_APPROVAL banner must still displace overlapping upper-center cluster",
            mcpResolved.getValue(Hud2dClusterId.CHAT_BAR).bounds.overlaps(mcpObstacle),
        )
    }

    @Test
    fun resolveDragPreviewMatchesSolve2dClusterLayoutWithoutOverlapAcrossViewports() {
        val viewports = listOf(
            "portrait" to (412f to 915f),
            "landscape" to (915f to 412f),
            "tablet" to (1280f to 800f),
        )
        val layout = HudOverlayLayoutSettings.DEFAULT

        for ((label, dims) in viewports) {
            val (w, h) = dims
            val protectedTopEnd = HudRect(left = w - 120f, top = 8f, right = w - 8f, bottom = 68f)
            val runtimeBannerObstacle = HudRect(
                left = (w - 200f) * 0.5f,
                top = 64f,
                right = (w + 200f) * 0.5f,
                bottom = 128f,
            )
            val clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                    widthDp = 150f,
                    heightDp = 48f,
                    customPosition = Hud2dClusterPosition(0f, 0f),
                ),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 120f,
                    heightDp = 120f,
                    customPosition = Hud2dClusterPosition(0.5f, 0.75f),
                ),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.ACTION_CLUSTER,
                    widthDp = 110f,
                    heightDp = 110f,
                    customPosition = Hud2dClusterPosition(1f, 1f),
                ),
            )
            val fixedObstacles = listOf(runtimeBannerObstacle)
            val initialSolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusters = clusters,
                layoutSettings = layout,
                protectedTopEndBounds = protectedTopEnd,
                fixedObstacles = fixedObstacles,
            )

            // Drag MINIMAP onto TOP_ESSENTIALS (0, 0), onto the runtime banner (0.5, 0), and onto protectedTopEnd (1, 0).
            val collisionTargets = listOf(
                "sibling_top_essentials" to Hud2dClusterPosition(0f, 0f),
                "runtime_banner_obstacle" to Hud2dClusterPosition(0.5f, 0f),
                "protected_top_end" to Hud2dClusterPosition(1f, 0f),
            )
            for ((targetLabel, targetPos) in collisionTargets) {
                val preview = WorldHudSlotLayout.resolveDragPreview(
                    clusterId = Hud2dClusterId.MINIMAP,
                    candidatePosition = targetPos,
                    clusterWidthDp = 120f,
                    clusterHeightDp = 120f,
                    viewportWidthDp = w,
                    viewportHeightDp = h,
                    clusters = clusters,
                    layoutSettings = layout,
                    protectedTopEndBounds = protectedTopEnd,
                    fixedObstacles = fixedObstacles,
                )
                assertTrue(
                    "Dragging MINIMAP onto $targetLabel in $label must report wasDeflected=true",
                    preview.wasDeflected,
                )
                assertFalse(
                    "Preview bounds in $label ($targetLabel) must not overlap protectedTopEnd",
                    preview.placement.bounds.overlaps(protectedTopEnd),
                )
                assertFalse(
                    "Preview bounds in $label ($targetLabel) must not overlap runtime banner obstacle",
                    preview.placement.bounds.overlaps(runtimeBannerObstacle),
                )
                assertFalse(
                    "Preview bounds in $label ($targetLabel) must not overlap TOP_ESSENTIALS",
                    preview.placement.bounds.overlaps(initialSolved.getValue(Hud2dClusterId.TOP_ESSENTIALS).bounds),
                )
                assertFalse(
                    "Preview bounds in $label ($targetLabel) must not overlap ACTION_CLUSTER",
                    preview.placement.bounds.overlaps(initialSolved.getValue(Hud2dClusterId.ACTION_CLUSTER).bounds),
                )

                // Commit the preview's snappedPosition and re-run solve2dClusterLayout: bounds must match within 0.5dp.
                val committedClusters = clusters.map { spec ->
                    if (spec.clusterId == Hud2dClusterId.MINIMAP) {
                        spec.copy(customPosition = preview.placement.snappedPosition)
                    } else {
                        spec
                    }
                }
                val afterDrop = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = w,
                    viewportHeightDp = h,
                    clusters = committedClusters,
                    layoutSettings = layout,
                    protectedTopEndBounds = protectedTopEnd,
                    fixedObstacles = fixedObstacles,
                )
                val postDropMinimap = afterDrop.getValue(Hud2dClusterId.MINIMAP).bounds
                assertEquals(
                    "Post-drop left must match preview left in $label ($targetLabel)",
                    preview.placement.bounds.left,
                    postDropMinimap.left,
                    0.5f,
                )
                assertEquals(
                    "Post-drop top must match preview top in $label ($targetLabel)",
                    preview.placement.bounds.top,
                    postDropMinimap.top,
                    0.5f,
                )
                assertEquals(
                    "Post-drop right must match preview right in $label ($targetLabel)",
                    preview.placement.bounds.right,
                    postDropMinimap.right,
                    0.5f,
                )
                assertEquals(
                    "Post-drop bottom must match preview bottom in $label ($targetLabel)",
                    preview.placement.bounds.bottom,
                    postDropMinimap.bottom,
                    0.5f,
                )
            }
        }
    }

    @Test
    fun resolveHud2dSnapGridContrastColorsMaintainsDeflectionContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette)
            val extra = buildLinkpointExtraColors(palette)
            val colors = resolveHud2dSnapGridContrastColors(scheme, extra)
            val ratio = ColorContrast.contrastRatio(colors.deflectedSnap, colors.deflectedSnapHalo)
            assertTrue(
                "Deflected snap cue on palette ${palette.key} must maintain >= 3.0:1 contrast (got $ratio)",
                ratio >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun resolveDesktopCameraHudScaledFallbackDimensionsClampsAndPreservesFloorsAcrossScaleMatrix() {
        val belowMin = resolveDesktopCameraHudScaledFallbackDimensions(0.25f)
        val scale075 = resolveDesktopCameraHudScaledFallbackDimensions(0.75f)
        val scale100 = resolveDesktopCameraHudScaledFallbackDimensions(1.0f)
        val scale140 = resolveDesktopCameraHudScaledFallbackDimensions(1.40f)
        val aboveMax = resolveDesktopCameraHudScaledFallbackDimensions(2.50f)

        assertEquals(scale075, belowMin)
        assertEquals(scale140, aboveMax)

        // Exact 1.0x constant preservation
        assertEquals(DESKTOP_CAMERA_HUD_WIDTH, scale100.panelWidthDp)
        assertEquals(DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT, scale100.panelHeightDp)
        assertEquals(DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH, scale100.taskbarToggleWidthDp)
        assertEquals(DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH, scale100.taskbarToggleReservedWidthDp)
        assertEquals(DESKTOP_TASKBAR_HEIGHT, scale100.taskbarToggleHeightDp)

        // 0.75x shrinks panel width while keeping touch-target and minimum reserve floors intact
        assertTrue(scale075.panelWidthDp < scale100.panelWidthDp)
        assertEquals(DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT, scale075.panelHeightDp)
        assertEquals(DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH, scale075.taskbarToggleWidthDp)
        assertEquals(DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH, scale075.taskbarToggleReservedWidthDp)
        assertEquals(DESKTOP_TASKBAR_HEIGHT, scale075.taskbarToggleHeightDp)

        // 1.40x scales panel and toggle dimensions monotonically
        assertEquals(280f, scale140.panelWidthDp.value, 0.01f)
        assertEquals(240.8f, scale140.panelHeightDp.value, 0.01f)
        assertEquals(151.2f, scale140.taskbarToggleWidthDp.value, 0.01f)
        assertEquals(168.0f, scale140.taskbarToggleReservedWidthDp.value, 0.01f)
        assertEquals(67.2f, scale140.taskbarToggleHeightDp.value, 0.01f)
    }

    @Test
    fun desktopCameraHudReservesClearanceAndObstaclesFollowDesktopCameraHudScaleIndependentlyOfActionClusterScale() {
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val chatWidthByScale = mutableMapOf<Float, Float>()
        val minimapBudgetHeightByScale = mutableMapOf<Float, Float>()

        for (desktopScale in scales) {
            // Deliberately mismatch actionClusterScale to ensure desktopCameraHudScale drives reserves.
            val mismatchedActionScale = if (desktopScale > 1.0f) 0.75f else 1.40f
            val fallback = resolveDesktopCameraHudScaledFallbackDimensions(desktopScale)
            val chatWidth = computeChatBarMaxWidthDp(
                viewportWidthDp = 840.dp,
                viewportHeightDp = 480.dp,
                scale = 1.0f,
                hasDesktopTaskbar = false,
                desktopCameraHudScale = desktopScale,
            )
            chatWidthByScale[desktopScale] = chatWidth.value

            val chatRight = 420f + chatWidth.value * 0.5f
            val toggleLeft = 840f - HUD_BOTTOM_CLUSTER_EDGE_PADDING.value - fallback.taskbarToggleWidthDp.value
            assertTrue(
                "840x480dp chat bar must leave >= 8dp gap to ${desktopScale}x taskbar toggle " +
                    "(chatRight=$chatRight, toggleLeft=$toggleLeft, actionScale=$mismatchedActionScale)",
                toggleLeft - chatRight >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
            )

            // When hasDesktopTaskbar = true, taskbar toggle width reserve stays zero at all scales.
            val chatWidthWithTaskbar = computeChatBarMaxWidthDp(
                viewportWidthDp = 840.dp,
                viewportHeightDp = 480.dp,
                scale = 1.0f,
                hasDesktopTaskbar = true,
                desktopCameraHudScale = desktopScale,
            )
            assertEquals(
                "hasDesktopTaskbar=true must not reserve toggle width at scale=$desktopScale",
                HUD_CHAT_BAR_MAX_WIDTH.value,
                chatWidthWithTaskbar.value,
                0.01f,
            )

            val clearance = computeMinimapAndBannerClearance(
                viewportWidthDp = 1024.dp,
                viewportMaxHeightDp = 600.dp,
                hudTopClearance = computeHudTopClearance(0.dp),
                hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
                measuredBannerHeight = 0.dp,
                isCompactPhone = false,
                bannerActive = false,
                camFlyOnTrailingEdge = true,
                measuredActionClusterHeight = 0.dp,
                measuredMovementPadHeight = 0.dp,
                isNarrowActionStack = false,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameterDp = HUD_STANDARD_JOYSTICK_DIAMETER,
                zenMode = false,
                imeVisible = false,
                minimapScale = 1.0f,
                extraHorizontalInsetDp = 0.dp,
                minimapVisible = true,
                minimapPanned = false,
                anyBottomSheetExpanded = false,
                trailingDrawerClearance = 0.dp,
                desktopCameraHudVisible = true,
                measuredDesktopCameraHudHeight = 0.dp,
                bottomEndClusterAtBottomEnd = false,
                hasDesktopTaskbar = false,
                desktopCameraHudScale = desktopScale,
            )
            minimapBudgetHeightByScale[desktopScale] = clearance.minimapBudget.totalHeightDp.value

            val placement = computeDesktopCameraHudPlacement(
                viewportWidthDp = 1024.dp,
                viewportHeightDp = 600.dp,
                hudTopClearance = computeHudTopClearance(0.dp),
                hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
                bottomEndClusterVisible = false,
                panelWidthDp = fallback.panelWidthDp,
                panelHeightDp = fallback.panelHeightDp,
                taskbarHeightDp = fallback.taskbarToggleHeightDp,
                hasDesktopTaskbar = false,
            )
            val obstacles = computeDesktopCameraHudObstacleRects(
                viewportWidthDp = 1024.dp,
                viewportHeightDp = 600.dp,
                placement = placement,
                desktopCameraHudVisible = true,
                panelWidthDp = fallback.panelWidthDp,
                panelHeightDp = fallback.panelHeightDp,
                taskbarWidthDp = fallback.taskbarToggleWidthDp,
                taskbarHeightDp = fallback.taskbarToggleHeightDp,
                hasDesktopTaskbar = false,
            )
            assertEquals(2, obstacles.size)
            assertEquals(fallback.panelWidthDp.value, obstacles[0].width, 0.01f)
            assertEquals(fallback.panelHeightDp.value, obstacles[0].height, 0.01f)
            assertEquals(fallback.taskbarToggleWidthDp.value, obstacles[1].width, 0.01f)
            assertEquals(fallback.taskbarToggleHeightDp.value, obstacles[1].height, 0.01f)
        }

        // 0.75x and 1.0x share the same minimum taskbar reserve; 1.40x reserves more width.
        assertEquals(chatWidthByScale.getValue(1.0f), chatWidthByScale.getValue(0.75f), 0.01f)
        assertTrue(
            "1.40x desktopCameraHudScale must narrow 840dp chat bar width below 1.0x",
            chatWidthByScale.getValue(1.40f) < chatWidthByScale.getValue(1.0f),
        )

        // 1.40x desktopCameraHudScale reduces remaining minimap height vs 1.0x when unmeasured.
        assertEquals(
            minimapBudgetHeightByScale.getValue(1.0f),
            minimapBudgetHeightByScale.getValue(0.75f),
            0.01f,
        )
        assertTrue(
            "1.40x desktopCameraHudScale must reserve more vertical space for minimap clearance than 1.0x",
            minimapBudgetHeightByScale.getValue(1.40f) < minimapBudgetHeightByScale.getValue(1.0f),
        )

        // When hasDesktopTaskbar = true, toggle height is not double-counted in minimap clearance.
        val clearanceWithoutTaskbar140 = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_STANDARD_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = 0.dp,
            bottomEndClusterAtBottomEnd = false,
            hasDesktopTaskbar = false,
            desktopCameraHudScale = 1.40f,
        )
        val clearanceWithTaskbar140 = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_STANDARD_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = 0.dp,
            bottomEndClusterAtBottomEnd = false,
            hasDesktopTaskbar = true,
            desktopCameraHudScale = 1.40f,
        )
        assertTrue(
            "hasDesktopTaskbar=true must not double-count scaled taskbar toggle height in minimap clearance",
            clearanceWithTaskbar140.minimapBudget.totalHeightDp > clearanceWithoutTaskbar140.minimapBudget.totalHeightDp,
        )
    }

    @Test
    fun minimapChromeModelAccountsForStackedHeadersDensityTokensPannedAndCollapsedPills() {
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val compact = LookResolver.densityTokensFor(DensityProfile.COMPACT)
        val comfortable = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        // Unstacked standard tablet width (196dp) at 1.0x: 124dp without hint, 146dp with hint, 48dp pill.
        val unstacked10 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
        )
        assertFalse(unstacked10.stackExpandedHeader)
        assertFalse(unstacked10.stackCollapsedHeader)
        assertEquals(48.dp, unstacked10.expandedHeaderHeightDp)
        assertEquals(124.dp, unstacked10.expandedChromeWithoutHintDp)
        assertEquals(22.dp, unstacked10.hintLineHeightWithGapDp)
        assertEquals(146.dp, unstacked10.expandedChromeWithHintDp)
        assertEquals(48.dp, unstacked10.collapsedPillHeightDp)

        // Tablet 196dp stacks expanded header at 1.1x (remaining 84dp < 88dp) and 1.5x (remaining 84dp < 120dp).
        val stacked11 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.1f,
            densityTokens = standard,
        )
        assertTrue(stacked11.stackExpandedHeader)
        assertFalse(stacked11.stackCollapsedHeader)
        assertEquals(70.dp, stacked11.expandedHeaderHeightDp)
        assertEquals(146.dp, stacked11.expandedChromeWithoutHintDp)
        assertEquals(170.dp, stacked11.expandedChromeWithHintDp)

        val stacked15 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.5f,
            densityTokens = standard,
        )
        assertTrue(stacked15.stackExpandedHeader)
        assertFalse(stacked15.stackCollapsedHeader)
        assertEquals(76.dp, stacked15.expandedHeaderHeightDp)
        assertEquals(152.dp, stacked15.expandedChromeWithoutHintDp)
        assertEquals(182.dp, stacked15.expandedChromeWithHintDp)

        // Compact phone 0.75x width (126dp) stacks collapsed pill at 1.0x (76dp), 1.1x (78dp), and 1.5x (84dp).
        val pill10 = computeMinimapChromeMetrics(overlayWidthDp = 126.dp, fontScale = 1.0f, densityTokens = standard)
        val pill11 = computeMinimapChromeMetrics(overlayWidthDp = 126.dp, fontScale = 1.1f, densityTokens = standard)
        val pill15 = computeMinimapChromeMetrics(overlayWidthDp = 126.dp, fontScale = 1.5f, densityTokens = standard)
        assertTrue(pill10.stackCollapsedHeader && pill11.stackCollapsedHeader && pill15.stackCollapsedHeader)
        assertEquals(76.dp, pill10.collapsedPillHeightDp)
        assertEquals(78.dp, pill11.collapsedPillHeightDp)
        assertEquals(84.dp, pill15.collapsedPillHeightDp)

        // Density tiers scale expanded chrome monotonically (COMPACT < STANDARD < COMFORTABLE).
        val compactChrome = computeMinimapChromeMetrics(overlayWidthDp = 196.dp, fontScale = 1.0f, densityTokens = compact)
        val comfortableChrome = computeMinimapChromeMetrics(overlayWidthDp = 196.dp, fontScale = 1.0f, densityTokens = comfortable)
        assertTrue(compactChrome.expandedChromeWithHintDp < unstacked10.expandedChromeWithHintDp)
        assertTrue(unstacked10.expandedChromeWithHintDp < comfortableChrome.expandedChromeWithHintDp)

        // Panned state adds recenter chip + compactSpacing gap (48 + 6 = 54dp at STANDARD).
        val panned10 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            isPanned = true,
        )
        assertEquals(unstacked10.expandedChromeWithoutHintDp + 54.dp, panned10.expandedChromeWithoutHintDp)

        // largeTypeEnabled triggers header stacking and uses 22dp labelSmall line height even at 1.0x system fontScale.
        val largeType = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            largeTypeEnabled = true,
            densityTokens = standard,
        )
        assertTrue(largeType.stackExpandedHeader)
        assertEquals(74.dp, largeType.expandedHeaderHeightDp)

        // Hint line is omitted BEFORE shrinking the 160dp canvas: at 290dp (< 160 + 146 = 306dp, >= 160 + 124 = 284dp),
        // computeMinimapBudget keeps full 160dp canvas and sets showHintLine = false.
        val hintOmittedFullCanvas = computeMinimapBudget(
            viewportWidthDp = 840.dp,
            availableHeightDp = 290.dp,
            fontScale = 1.0f,
            densityTokens = standard,
        )
        assertFalse(hintOmittedFullCanvas.collapsedToPill)
        assertFalse("Hint line must be hidden before shrinking canvas", hintOmittedFullCanvas.showHintLine)
        assertEquals(160.dp, hintOmittedFullCanvas.canvasSizeDp)
        assertEquals(284.dp, hintOmittedFullCanvas.totalHeightDp)

        // With plenty of room (>= 306dp), hint line stays visible.
        val hintShown = computeMinimapBudget(
            viewportWidthDp = 840.dp,
            availableHeightDp = 320.dp,
            fontScale = 1.0f,
            densityTokens = standard,
        )
        assertFalse(hintShown.collapsedToPill)
        assertTrue(hintShown.showHintLine)
        assertEquals(160.dp, hintShown.canvasSizeDp)
        assertEquals(306.dp, hintShown.totalHeightDp)
    }

    @Test
    fun minimapBudgetNeverOverflowsAvailableHeightAcrossViewportScaleAndFontScaleMatrix() {
        val viewports = listOf(
            360.dp to 800.dp,
            412.dp to 915.dp,
            720.dp to 360.dp,
            840.dp to 480.dp,
            1280.dp to 800.dp,
        )
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val fontScales = listOf(1.0f, 1.1f, 1.5f)
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)

        for ((width, height) in viewports) {
            for (scale in scales) {
                for (fontScale in fontScales) {
                    val clearance = computeMinimapAndBannerClearance(
                        viewportWidthDp = width,
                        viewportMaxHeightDp = height,
                        hudTopClearance = computeHudTopClearance(0.dp),
                        hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
                        measuredBannerHeight = 0.dp,
                        isCompactPhone = width < HUD_COMPACT_PHONE_MAX_WIDTH,
                        bannerActive = false,
                        camFlyOnTrailingEdge = true,
                        measuredActionClusterHeight = 48.dp,
                        measuredMovementPadHeight = 160.dp,
                        isNarrowActionStack = width < HUD_NARROW_ACTION_STACK_MAX_WIDTH,
                        useDpad = false,
                        autoHideWhenIdle = false,
                        movementPadRevealed = true,
                        joystickDiameterDp = computeJoystickDiameter(width, height),
                        zenMode = false,
                        imeVisible = false,
                        minimapScale = scale,
                        extraHorizontalInsetDp = 0.dp,
                        minimapVisible = true,
                        minimapPanned = false,
                        anyBottomSheetExpanded = false,
                        trailingDrawerClearance = 0.dp,
                        fontScale = fontScale,
                        densityTokens = standard,
                    )
                    val availableHeightDp = (height - clearance.minimapTopClearance - clearance.bottomReservedForMinimap)
                        .coerceAtLeast(0.dp)
                    val budget = clearance.minimapBudget
                    val chrome = computeMinimapChromeMetrics(
                        overlayWidthDp = budget.widthDp,
                        fontScale = fontScale,
                        densityTokens = standard,
                    )
                    val label = "${width.value.toInt()}x${height.value.toInt()} scale=$scale font=$fontScale"
                    if (!budget.collapsedToPill) {
                        val expectedChrome = if (budget.showHintLine) {
                            chrome.expandedChromeWithHintDp
                        } else {
                            chrome.expandedChromeWithoutHintDp
                        }
                        assertEquals("Expanded totalHeightDp must match canvas + chrome ($label)", budget.canvasSizeDp + expectedChrome, budget.totalHeightDp)
                        assertTrue(
                            "Expanded minimap ($label) must not overflow availableHeightDp=$availableHeightDp: total=${budget.totalHeightDp}",
                            budget.totalHeightDp <= availableHeightDp,
                        )
                    } else {
                        assertFalse("Collapsed pill must omit hint line ($label)", budget.showHintLine)
                        assertEquals("Collapsed pill height must match chrome model ($label)", chrome.collapsedPillHeightDp, budget.totalHeightDp)
                    }

                    // Verify solveTopSlots threads fontScale cleanly on 840x480dp tablet.
                    if (width == 840.dp && height == 480.dp) {
                        val top = WorldHudSlotLayout.solveTopSlots(
                            viewportWidthDp = width.value,
                            viewportHeightDp = height.value,
                            minimapVisible = true,
                            layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(minimapScale = scale),
                            fontScale = fontScale,
                        )
                        val minimapBounds = requireNotNull(top.minimapBounds)
                        val bottom = WorldHudSlotLayout.solveBottomSlots(
                            viewportWidthDp = width.value,
                            viewportHeightDp = height.value,
                            layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(minimapScale = scale),
                        )
                        assertFalse(
                            "840x480dp minimap must not overlap action cluster ($label): minimap=$minimapBounds action=${bottom.actionClusterBounds}",
                            minimapBounds.overlaps(bottom.actionClusterBounds),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun soundRadarAndDesktopCameraHudObstaclesReflectUpdatedMinimapBudgetInExpandedAndStackedPillModes() {
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)

        // Expanded mode at 1.5x font scale on 840x480dp: stacked header (76dp) increases totalHeightDp.
        val expandedClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 840.dp,
            viewportMaxHeightDp = 480.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 48.dp,
            measuredMovementPadHeight = 192.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 136.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            fontScale = 1.5f,
            densityTokens = standard,
        )
        val expandedBounds = computeDefaultMinimapBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            minimapTopClearance = expandedClearance.minimapTopClearance,
            minimapBudget = expandedClearance.minimapBudget,
        )
        assertEquals(expandedClearance.minimapBudget.totalHeightDp.value, expandedBounds.height, 0.01f)
        val expandedRadarObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 840f,
            viewportHeightDp = 480f,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            effectiveOneHandedMode = OneHandedHudMode.OFF,
            resolved2dClusterPlacements = emptyMap(),
            topBannerBounds = null,
            minimapBounds = expandedBounds,
            movementPadVisible = true,
            movementPadSizeDp = 160f to 160f,
            actionClusterVisible = true,
            actionClusterSizeDp = 174f to 48f,
            perfLagVisible = false,
            perfLagSizeDp = 0f to 0f,
            oneHandedGeometry = null,
        )
        assertTrue(
            "SoundRadar obstacles must include full expanded minimap rect",
            expandedRadarObstacles.any {
                it.top == expandedBounds.top && it.bottom == expandedBounds.bottom && it.left == expandedBounds.left
            },
        )

        // Stacked collapsed pill mode (360dp compact phone, 0.75x scale -> 126dp width, 1.5x fontScale -> 84dp pill).
        val stackedPillBudget = computeMinimapBudget(
            viewportWidthDp = 360.dp,
            availableHeightDp = 160.dp,
            scale = 0.75f,
            fontScale = 1.5f,
            densityTokens = standard,
        )
        assertTrue(stackedPillBudget.collapsedToPill)
        assertEquals(84.dp, stackedPillBudget.totalHeightDp)
        val stackedPillBounds = computeDefaultMinimapBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            minimapTopClearance = 66.dp,
            minimapBudget = stackedPillBudget,
        )
        assertEquals(84f, stackedPillBounds.height, 0.01f)

        val desktopPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            hudTopClearance = computeHudTopClearance(0.dp),
            hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true),
            measuredBottomEndClusterHeight = 48.dp,
            fallbackBottomEndClusterHeight = 48.dp,
            measuredBottomEndClusterWidth = 174.dp,
            fallbackBottomEndClusterWidth = 174.dp,
            minimapBounds = stackedPillBounds,
        )
        val desktopPanelRect = desktopPlacement.panelBounds(viewportWidthDp = 840.dp, viewportHeightDp = 480.dp)
        assertFalse(
            "DesktopCameraHud must clear full 84dp stacked collapsed pill bounds: panel=$desktopPanelRect pill=$stackedPillBounds",
            desktopPanelRect.overlaps(stackedPillBounds),
        )
    }

    @Test
    fun computeTopBannerSlotLayoutHandlesLeadingOcclusionSideBySideAndVerticalFallback() {
        // Wide tablet (1024dp) without minimap and 1.00x PERF_LAG (376dp leading occlusion):
        // clear span = 1024 - 376 - 12 = 636dp >= 200dp -> side-by-side with 376dp start padding.
        val tabletNoMinimap = computeTopBannerSlotLayout(
            viewportWidthDp = 1024.dp,
            minimapVisible = false,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            leadingOcclusionWidthDp = 376.dp,
        )
        assertEquals(376.dp, tabletNoMinimap.startPaddingDp)
        assertEquals(12.dp, tabletNoMinimap.endPaddingDp)
        assertEquals(460.dp, tabletNoMinimap.maxWidthDp)
        assertTrue(tabletNoMinimap.leadingClearedHorizontally)

        // Wide tablet (1280dp) with minimap (214dp) and 1.00x PERF_LAG (376dp):
        // clear span = 1280 - 376 - 214 = 690dp >= 200dp -> side-by-side clearing both edges.
        val tabletWithMinimap = computeTopBannerSlotLayout(
            viewportWidthDp = 1280.dp,
            minimapVisible = true,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            leadingOcclusionWidthDp = 376.dp,
        )
        assertEquals(376.dp, tabletWithMinimap.startPaddingDp)
        assertEquals(214.dp, tabletWithMinimap.endPaddingDp)
        assertEquals(460.dp, tabletWithMinimap.maxWidthDp)
        assertTrue(tabletWithMinimap.leadingClearedHorizontally)

        // Landscape phone (720dp) with minimap (214dp) and 1.00x PERF_LAG (376dp):
        // combined clear span = 720 - 376 - 214 = 130dp < 200dp -> drops leading occlusion
        // (PERF_LAG shifts vertically) while preserving trailing minimap clearance (720 - 12 - 214 = 494dp).
        val landscapeCrowded = computeTopBannerSlotLayout(
            viewportWidthDp = 720.dp,
            minimapVisible = true,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            leadingOcclusionWidthDp = 376.dp,
        )
        assertEquals(12.dp, landscapeCrowded.startPaddingDp)
        assertEquals(214.dp, landscapeCrowded.endPaddingDp)
        assertEquals(460.dp, landscapeCrowded.maxWidthDp)
        assertFalse(landscapeCrowded.leadingClearedHorizontally)

        // Landscape phone (720dp) without minimap at 1.40x PERF_LAG (520dp leading occlusion):
        // clear span = 720 - 520 - 12 = 188dp < 200dp -> symmetric fallback, PERF_LAG shifts vertically.
        val landscapeScaledFallback = computeTopBannerSlotLayout(
            viewportWidthDp = 720.dp,
            minimapVisible = false,
            minimapWidthDp = HUD_MINIMAP_STANDARD_WIDTH,
            leadingOcclusionWidthDp = 520.dp,
        )
        assertEquals(12.dp, landscapeScaledFallback.startPaddingDp)
        assertEquals(12.dp, landscapeScaledFallback.endPaddingDp)
        assertEquals(460.dp, landscapeScaledFallback.maxWidthDp)
        assertFalse(landscapeScaledFallback.leadingClearedHorizontally)

        // Compact phone (412dp < 600dp) always uses symmetric banner margins and vertical PERF_LAG fallback.
        val compactPhone = computeTopBannerSlotLayout(
            viewportWidthDp = 412.dp,
            minimapVisible = true,
            minimapWidthDp = HUD_MINIMAP_COMPACT_WIDTH,
            leadingOcclusionWidthDp = 304.dp,
        )
        assertEquals(12.dp, compactPhone.startPaddingDp)
        assertEquals(12.dp, compactPhone.endPaddingDp)
        assertEquals(388.dp, compactPhone.maxWidthDp)
        assertFalse(compactPhone.leadingClearedHorizontally)
    }

    @Test
    fun computePerfLagTopOffsetDpStacksBelowTopCenterBannerAndHopItineraryWith8dpGutter() {
        val hudTopClearance = 66.dp
        val baseOffset = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 412.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = true,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = false,
            hopItineraryActive = false,
        )
        assertEquals(64.dp, baseOffset)

        // Banner only (56dp tall starting at 66dp -> bottom 122dp + 8dp gutter = 130dp).
        val belowBanner = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 412.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = true,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = true,
            measuredBannerHeightDp = 56.dp,
            hopItineraryActive = false,
        )
        assertEquals(130.dp, belowBanner)

        // Hop itinerary only (64dp tall starting at 66dp -> bottom 130dp + 8dp gutter = 138dp).
        val belowHop = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 412.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = true,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = false,
            hopItineraryActive = true,
            measuredHopItineraryHeightDp = 64.dp,
        )
        assertEquals(138.dp, belowHop)

        // Banner (56dp) + Hop itinerary (64dp): banner [66..122], hop [130..194], PERF_LAG starts at 202dp.
        val belowBoth = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 412.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = true,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = true,
            measuredBannerHeightDp = 56.dp,
            hopItineraryActive = true,
            measuredHopItineraryHeightDp = 64.dp,
        )
        assertEquals(202.dp, belowBoth)

        // When clearTopCenterStack is false (side-by-side on wide tablet), stays directly below Top Essentials.
        val sideBySide = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = 1280.dp,
            topStartEndPadding = 64.dp,
            clearTopCenterStack = false,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = true,
            measuredBannerHeightDp = 56.dp,
            hopItineraryActive = true,
            measuredHopItineraryHeightDp = 64.dp,
        )
        assertEquals(64.dp, sideBySide)
    }

    @Test
    fun solveTopSlotsEliminatesPerfLagCollisionsWithBannersAndHopItineraryAcrossViewportsAndScales() {
        val viewports = listOf(
            360f to 800f,
            412f to 915f,
            720f to 360f,
            840f to 480f,
            1024f to 768f,
            1280f to 800f,
        )
        val scales = listOf(1.00f, 1.40f)
        val minimapStates = listOf(false, true)

        for ((widthDp, heightDp) in viewports) {
            for (scale in scales) {
                for (minimapVisible in minimapStates) {
                    val settings = HudOverlayLayoutSettings(
                        perfOverlayScale = scale,
                        hopItineraryScale = scale,
                    )
                    val bottomClearance = 70f
                    val solved = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = widthDp,
                        viewportHeightDp = heightDp,
                        bannerActive = true,
                        bannerHeightDp = 56f,
                        minimapVisible = minimapVisible,
                        bottomReservedHeightDp = bottomClearance,
                        layoutSettings = settings,
                        perfLagVisible = true,
                        hopItineraryActive = true,
                        hopItineraryHeightDp = 52f,
                    )
                    val perf = requireNotNull(solved.perfLagBounds)
                    val banner = requireNotNull(solved.bannerBounds)
                    val hop = requireNotNull(solved.hopItineraryBounds)
                    val label = "${widthDp}x${heightDp}dp scale=$scale minimap=$minimapVisible"

                    assertFalse("PERF_LAG ($perf) must not overlap banner ($banner) on $label", perf.overlaps(banner))
                    assertFalse("PERF_LAG ($perf) must not overlap hop itinerary ($hop) on $label", perf.overlaps(hop))
                    assertFalse("Banner ($banner) must not overlap hop itinerary ($hop) on $label", banner.overlaps(hop))

                    // Verify PERF_LAG respects bottom clearance whenever vertical space allows >= 48dp.
                    val remainingAboveBottom = heightDp - perf.top - bottomClearance - HUD_SLOT_VERTICAL_GUTTER.value
                    if (remainingAboveBottom >= HUD_MIN_TOUCH_TARGET.value) {
                        assertTrue(
                            "PERF_LAG bottom (${perf.bottom}) must stay above bottom clearance (${heightDp - bottomClearance}) on $label",
                            perf.bottom <= heightDp - bottomClearance + 0.01f,
                        )
                    }

                    // On compact phones (< 600dp), PERF_LAG must shift below hop itinerary with >= 8dp gutter.
                    if (widthDp < HUD_COMPACT_PHONE_MAX_WIDTH.value) {
                        assertTrue(
                            "Compact phone PERF_LAG top (${perf.top}) must be >= hop bottom (${hop.bottom}) + 8dp on $label",
                            perf.top >= hop.bottom + HUD_SLOT_VERTICAL_GUTTER.value - 0.01f,
                        )
                    }
                }
            }
        }

        // Wide tablets (1024x768 without minimap and 1280x800 with minimap at 1.00x) keep PERF_LAG
        // and banners side-by-side without vertical displacement.
        val tablet1024 = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            bannerActive = true,
            bannerHeightDp = 56f,
            minimapVisible = false,
            perfLagVisible = true,
            hopItineraryActive = true,
            hopItineraryHeightDp = 52f,
        )
        val perf1024 = requireNotNull(tablet1024.perfLagBounds)
        val banner1024 = requireNotNull(tablet1024.bannerBounds)
        val hop1024 = requireNotNull(tablet1024.hopItineraryBounds)
        assertTrue(
            "1024dp tablet without minimap must keep PERF_LAG side-by-side (top=${perf1024.top}, banner.top=${banner1024.top})",
            perf1024.top <= banner1024.top,
        )
        assertTrue(
            "1024dp banner left (${banner1024.left}) must clear PERF_LAG right (${perf1024.right}) + 8dp",
            banner1024.left >= perf1024.right + HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
        )
        assertTrue(
            "1024dp hop left (${hop1024.left}) must clear PERF_LAG right (${perf1024.right}) + 8dp",
            hop1024.left >= perf1024.right + HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
        )

        val tablet1280 = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = 1280f,
            viewportHeightDp = 800f,
            bannerActive = true,
            bannerHeightDp = 56f,
            minimapVisible = true,
            perfLagVisible = true,
            hopItineraryActive = true,
            hopItineraryHeightDp = 52f,
        )
        val perf1280 = requireNotNull(tablet1280.perfLagBounds)
        val banner1280 = requireNotNull(tablet1280.bannerBounds)
        val hop1280 = requireNotNull(tablet1280.hopItineraryBounds)
        val minimap1280 = requireNotNull(tablet1280.minimapBounds)
        assertTrue(
            "1280dp tablet with minimap must keep PERF_LAG side-by-side (top=${perf1280.top}, banner.top=${banner1280.top})",
            perf1280.top <= banner1280.top,
        )
        assertTrue(
            "1280dp banner left (${banner1280.left}) must clear PERF_LAG right (${perf1280.right}) + 8dp",
            banner1280.left >= perf1280.right + HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
        )
        assertFalse("1280dp banner must not overlap minimap", banner1280.overlaps(minimap1280))
        assertFalse("1280dp hop itinerary must not overlap minimap", hop1280.overlaps(minimap1280))
    }

    @Test
    fun resolveDirectionalNudgeClearsAllSevenObstacleScenariosWithCommitParity() {
        data class ObstacleNudgeCase(
            val name: String,
            val viewportW: Float,
            val viewportH: Float,
            val targetCluster: Hud2dClusterId,
            val dxCells: Int,
            val dyCells: Int,
            val clusters: List<WorldHudSlotLayout.Hud2dClusterLayoutSpec>,
            val protectedTopEnd: HudRect?,
            val fixedObstacles: List<HudRect> = emptyList(),
            val expectSameAxis: Boolean = true,
        )

        fun cell(col: Int, row: Int) = Hud2dClusterPosition(col / 6f, row / 6f)

        val portraitTopEnd = HudRect(left = 390f - 8f - 96f, top = 8f, right = 390f - 8f, bottom = 8f + 56f)
        val portraitTopBanner = HudRect(left = 95f, top = 8f, right = 295f, bottom = 68f)
        val landscapeTopEnd = HudRect(left = 844f - 8f - 96f, top = 8f, right = 844f - 8f, bottom = 8f + 56f)
        val landscapeTopBanner = HudRect(left = 322f, top = 8f, right = 522f, bottom = 68f)
        val tabletTopEnd = HudRect(left = 1280f - 8f - 112f, top = 8f, right = 1280f - 8f, bottom = 8f + 56f)

        val cases = listOf(
            // 1. Portrait phone: PERF_LAG nudged up across MINIMAP at (0,1).
            ObstacleNudgeCase(
                name = "portrait_perf_lag_up_across_minimap",
                viewportW = 390f,
                viewportH = 844f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 0,
                dyCells = -1,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 140f, 120f, cell(0, 1)),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 120f, 56f, cell(0, 2)),
                ),
                protectedTopEnd = portraitTopEnd,
            ),
            // 2. Portrait phone: PERF_LAG nudged up across CHAT_BAR at (2,1).
            ObstacleNudgeCase(
                name = "portrait_perf_lag_up_across_chat_bar",
                viewportW = 390f,
                viewportH = 844f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 0,
                dyCells = -1,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.CHAT_BAR, 240f, 56f, cell(2, 1)),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 120f, 56f, cell(2, 2)),
                ),
                protectedTopEnd = portraitTopEnd,
            ),
            // 3. Portrait phone: PERF_LAG nudged right across a top-center fixed banner.
            ObstacleNudgeCase(
                name = "portrait_perf_lag_right_across_top_banner",
                viewportW = 390f,
                viewportH = 844f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 1,
                dyCells = 0,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 80f, 48f, cell(0, 0)),
                ),
                protectedTopEnd = null,
                fixedObstacles = listOf(portraitTopBanner),
            ),
            // 4. Portrait phone: MINIMAP nudged right from (3,0) against protectedTopEndBounds (half-plane fallback).
            ObstacleNudgeCase(
                name = "portrait_minimap_right_against_protected_top_end",
                viewportW = 390f,
                viewportH = 844f,
                targetCluster = Hud2dClusterId.MINIMAP,
                dxCells = 1,
                dyCells = 0,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 140f, 110f, cell(3, 0)),
                ),
                protectedTopEnd = portraitTopEnd,
                expectSameAxis = false,
            ),
            // 5. Landscape phone: PERF_LAG nudged right across MINIMAP sibling.
            ObstacleNudgeCase(
                name = "landscape_perf_lag_right_across_sibling",
                viewportW = 844f,
                viewportH = 390f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 1,
                dyCells = 0,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 140f, 110f, cell(2, 1)),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 120f, 56f, cell(0, 1)),
                ),
                protectedTopEnd = landscapeTopEnd,
            ),
            // 6. Landscape phone: TOP_ESSENTIALS nudged right across top-center fixed banner.
            ObstacleNudgeCase(
                name = "landscape_top_essentials_right_across_banner",
                viewportW = 844f,
                viewportH = 390f,
                targetCluster = Hud2dClusterId.TOP_ESSENTIALS,
                dxCells = 1,
                dyCells = 0,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.TOP_ESSENTIALS, 150f, 48f, cell(1, 0)),
                ),
                protectedTopEnd = landscapeTopEnd,
                fixedObstacles = listOf(landscapeTopBanner),
            ),
            // 7. Tablet: PERF_LAG nudged down across MINIMAP sibling with protected top-end controls present.
            ObstacleNudgeCase(
                name = "tablet_perf_lag_down_across_minimap",
                viewportW = 1280f,
                viewportH = 800f,
                targetCluster = Hud2dClusterId.PERF_LAG,
                dxCells = 0,
                dyCells = 1,
                clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 168f, 120f, cell(4, 2)),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 140f, 64f, cell(4, 1)),
                ),
                protectedTopEnd = tabletTopEnd,
            ),
        )

        for (case in cases) {
            val safeArea = WorldHudSlotLayout.compute2dSafeArea(case.viewportW, case.viewportH)
            val initialSolved = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = case.viewportW,
                viewportHeightDp = case.viewportH,
                clusters = case.clusters,
                protectedTopEndBounds = case.protectedTopEnd,
                fixedObstacles = case.fixedObstacles,
            )
            val targetSpec = case.clusters.first { it.clusterId == case.targetCluster }
            val startPlacement = initialSolved.getValue(case.targetCluster)
            val (startCol, startRow) = startPlacement.snappedPosition.cellIndices()

            val context = WorldHudSlotLayout.Hud2dDragPreviewContext(
                viewportWidthDp = case.viewportW,
                viewportHeightDp = case.viewportH,
                safeArea = safeArea,
                clusters = case.clusters,
                resolvedSiblingBounds = initialSolved.mapValues { (_, v) -> v.bounds },
                protectedTopEndBounds = case.protectedTopEnd,
                fixedObstacles = case.fixedObstacles,
            )

            val result = WorldHudSlotLayout.resolveDirectionalNudge(
                clusterId = case.targetCluster,
                currentSnappedPosition = startPlacement.snappedPosition,
                dxCells = case.dxCells,
                dyCells = case.dyCells,
                clusterWidthDp = targetSpec.widthDp,
                clusterHeightDp = targetSpec.heightDp,
                context = context,
            )

            assertTrue("${case.name}: expected nudge to move", result.moved)
            assertFalse("${case.name}: expected hitBlockedBoundary=false", result.hitBlockedBoundary)
            val (endCol, endRow) = result.position.cellIndices()
            val forwardDot = (endCol - startCol) * case.dxCells + (endRow - startRow) * case.dyCells
            assertTrue(
                "${case.name}: expected forward progress from ($startCol,$startRow) to ($endCol,$endRow)",
                forwardDot > 0,
            )
            if (case.expectSameAxis) {
                val perpDrift = kotlin.math.abs((endCol - startCol) * case.dyCells - (endRow - startRow) * case.dxCells)
                assertEquals(
                    "${case.name}: expected zero sideways drift when an on-axis open cell exists ($startCol,$startRow -> $endCol,$endRow)",
                    0,
                    perpDrift,
                )
            }

            // Commit-to-recomposition parity: committing result.position settles at exact result.bounds with zero overlap.
            val committedSpecs = case.clusters.map { spec ->
                if (spec.clusterId == case.targetCluster) spec.copy(customPosition = result.position) else spec
            }
            val recomposed = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = case.viewportW,
                viewportHeightDp = case.viewportH,
                clusters = committedSpecs,
                protectedTopEndBounds = case.protectedTopEnd,
                fixedObstacles = case.fixedObstacles,
            )
            val settled = recomposed.getValue(case.targetCluster)
            assertEquals("${case.name}: recomposed left mismatch", result.bounds.left, settled.bounds.left, 0.5f)
            assertEquals("${case.name}: recomposed top mismatch", result.bounds.top, settled.bounds.top, 0.5f)
            assertEquals("${case.name}: recomposed right mismatch", result.bounds.right, settled.bounds.right, 0.5f)
            assertEquals("${case.name}: recomposed bottom mismatch", result.bounds.bottom, settled.bounds.bottom, 0.5f)
            case.protectedTopEnd?.let { topEnd ->
                assertFalse("${case.name}: must not overlap protectedTopEnd", settled.bounds.overlaps(topEnd))
            }
            for (obstacle in case.fixedObstacles) {
                assertFalse("${case.name}: must not overlap fixed obstacle", settled.bounds.overlaps(obstacle))
            }
            for ((siblingId, siblingPlacement) in recomposed) {
                if (siblingId != case.targetCluster) {
                    assertFalse(
                        "${case.name}: must not overlap sibling $siblingId",
                        settled.bounds.overlaps(siblingPlacement.bounds),
                    )
                }
            }
        }
    }

    @Test
    fun resolveDirectionalNudgeReportsBlockedBoundaryAtViewportEdgeAndWhenForwardHalfPlaneIsFull() {
        val viewportW = 390f
        val viewportH = 844f
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportW, viewportH)
        val contextAtEdge = WorldHudSlotLayout.Hud2dDragPreviewContext(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            safeArea = safeArea,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.PERF_LAG,
                    widthDp = 120f,
                    heightDp = 56f,
                    customPosition = Hud2dClusterPosition(0f, 0.5f),
                ),
            ),
            resolvedSiblingBounds = emptyMap(),
        )

        val edgeBlocked = WorldHudSlotLayout.resolveDirectionalNudge(
            clusterId = Hud2dClusterId.PERF_LAG,
            currentSnappedPosition = Hud2dClusterPosition(0f, 0.5f),
            dxCells = -1,
            dyCells = 0,
            clusterWidthDp = 120f,
            clusterHeightDp = 56f,
            context = contextAtEdge,
        )
        assertFalse("Nudging left at column 0 must not move", edgeBlocked.moved)
        assertTrue("Nudging left at column 0 must report hitBlockedBoundary=true", edgeBlocked.hitBlockedBoundary)
        assertEquals(0 to 3, edgeBlocked.position.cellIndices())

        // Obstacle wall covering the entire right half-plane blocks rightward nudge completely.
        val rightWall = HudRect(
            left = safeArea.left + safeArea.width * 0.4f,
            top = safeArea.top,
            right = safeArea.right,
            bottom = safeArea.bottom,
        )
        val contextBlockedRight = contextAtEdge.copy(fixedObstacles = listOf(rightWall))
        val wallBlocked = WorldHudSlotLayout.resolveDirectionalNudge(
            clusterId = Hud2dClusterId.PERF_LAG,
            currentSnappedPosition = Hud2dClusterPosition(0f, 0.5f),
            dxCells = 1,
            dyCells = 0,
            clusterWidthDp = 120f,
            clusterHeightDp = 56f,
            context = contextBlockedRight,
        )
        assertFalse("Nudging right into full wall must not move", wallBlocked.moved)
        assertTrue("Nudging right into full wall must report hitBlockedBoundary=true", wallBlocked.hitBlockedBoundary)
        assertEquals(0 to 3, wallBlocked.position.cellIndices())
    }

    @Test
    fun computeVoiceCaptionsBottomLayoutClearsTwoRowCompactChatBarAcrossScalesAndDensities() {
        val scales = listOf(1.0f, 1.2f, 1.4f)
        val extraBottom = 10.dp
        for (profile in DensityProfile.entries) {
            val tokens = LookResolver.densityTokensFor(profile)
            for (scale in scales) {
                val chatBarMinHeight = computeScaledTouchTargetDp(scale = scale)
                val expectedTwoRowFloor = (chatBarMinHeight * 2) + 8.dp + tokens.compactSpacing

                // Frame 0 (pre-measurement): two-row estimate prevents 1-frame overlap.
                val frameZero = computeVoiceCaptionsBottomLayout(
                    viewportWidthDp = 360.dp,
                    showChatBarContent = true,
                    measuredChatChromeHeightDp = 0.dp,
                    chatBarMinHeight = chatBarMinHeight,
                    voiceCaptionsScale = scale,
                    inlineBottomRow = false,
                    horizontalEdgePaddingDp = tokens.textButtonHorizontalPadding,
                    extraHudPadBottom = extraBottom,
                    estimateTwoRowCompactChatBar = true,
                    compactSpacing = tokens.compactSpacing,
                )
                assertEquals(
                    "Frame-0 bottom padding must clear two-row floor + 8dp gutter ($profile scale=$scale)",
                    WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + extraBottom + expectedTwoRowFloor + HUD_SLOT_VERTICAL_GUTTER,
                    frameZero.bottomPaddingDp,
                )

                // Post-measurement with an active persistent strip (+36dp above two-row bar).
                val measuredWithStrip = expectedTwoRowFloor + 36.dp
                val measuredLayout = computeVoiceCaptionsBottomLayout(
                    viewportWidthDp = 360.dp,
                    showChatBarContent = true,
                    measuredChatChromeHeightDp = measuredWithStrip,
                    chatBarMinHeight = chatBarMinHeight,
                    voiceCaptionsScale = scale,
                    inlineBottomRow = false,
                    horizontalEdgePaddingDp = tokens.textButtonHorizontalPadding,
                    extraHudPadBottom = extraBottom,
                    estimateTwoRowCompactChatBar = true,
                    compactSpacing = tokens.compactSpacing,
                )
                val chatTopFromBottom = WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + extraBottom + measuredWithStrip
                assertEquals(
                    "Measured bottom padding must sit exactly 8dp above persistent chat chrome ($profile scale=$scale)",
                    chatTopFromBottom + HUD_SLOT_VERTICAL_GUTTER,
                    measuredLayout.bottomPaddingDp,
                )
                assertTrue(
                    "Zero vertical overlap with persistent chat chrome ($profile scale=$scale)",
                    measuredLayout.bottomPaddingDp >= chatTopFromBottom + HUD_SLOT_VERTICAL_GUTTER,
                )
            }
        }
    }

    @Test
    fun computeVoiceCaptionsBottomLayoutAnchorsFlushWhenChatBarHidden() {
        for (extraBottom in listOf(0.dp, 12.dp)) {
            val hidden = computeVoiceCaptionsBottomLayout(
                viewportWidthDp = 360.dp,
                showChatBarContent = false,
                measuredChatChromeHeightDp = 150.dp,
                chatBarMinHeight = computeScaledTouchTargetDp(scale = 1.4f),
                voiceCaptionsScale = 1.4f,
                extraHudPadBottom = extraBottom,
                estimateTwoRowCompactChatBar = true,
            )
            assertEquals(
                "Hidden chat bar must anchor VOICE_CAPTIONS flush at 6dp + extraHudPadBottom (extra=$extraBottom)",
                WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + extraBottom,
                hidden.bottomPaddingDp,
            )
        }
    }

    @Test
    fun computeVoiceCaptionsBottomLayoutConstrainsInlineShortLandscapeAndFallsBackBelow220dp() {
        val shortLandscapeViewports = listOf(740.dp to 360.dp, 800.dp to 360.dp)
        for ((widthDp, heightDp) in shortLandscapeViewports) {
            val leftCluster = 128.dp
            val rightCluster = 174.dp
            val startPad = 12.dp
            val endPad = 12.dp
            val inlineAllowed = canPlaceBottomClustersInlineWithChatBar(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
                chatBarVisible = true,
                chatBarWidthDp = 320.dp,
                leftClusterWidthDp = leftCluster,
                rightClusterWidthDp = rightCluster,
                startEdgePaddingDp = startPad,
                endEdgePaddingDp = endPad,
                minCenterLaneWidthDp = VOICE_CAPTIONS_INLINE_MIN_WIDTH,
            )
            assertTrue("Expected inline mode on ${widthDp}x$heightDp", inlineAllowed)

            val layout = computeVoiceCaptionsBottomLayout(
                viewportWidthDp = widthDp,
                showChatBarContent = true,
                measuredChatChromeHeightDp = 52.dp,
                chatBarMinHeight = 48.dp,
                voiceCaptionsScale = 1.4f,
                inlineBottomRow = true,
                leftClusterWidthDp = leftCluster,
                rightClusterWidthDp = rightCluster,
                startEdgePaddingDp = startPad,
                endEdgePaddingDp = endPad,
            )
            val centerLane = computeInlineBottomCenterLaneWidthDp(
                viewportWidthDp = widthDp,
                leftClusterWidthDp = leftCluster,
                rightClusterWidthDp = rightCluster,
                startEdgePaddingDp = startPad,
                endEdgePaddingDp = endPad,
            )
            assertEquals("Inline caption maxWidth must clamp to center lane on ${widthDp}x$heightDp", centerLane, layout.maxWidthDp)
            val captionLeft = (widthDp - layout.maxWidthDp) * 0.5f
            val captionRight = captionLeft + layout.maxWidthDp
            assertTrue(
                "Caption left ($captionLeft) must clear left cluster (${startPad + leftCluster}) by >= 8dp",
                captionLeft >= startPad + leftCluster + HUD_SLOT_HORIZONTAL_GUTTER,
            )
            assertTrue(
                "Caption right ($captionRight) must clear right cluster (${widthDp - endPad - rightCluster}) by >= 8dp",
                captionRight <= widthDp - endPad - rightCluster - HUD_SLOT_HORIZONTAL_GUTTER,
            )
        }

        // Narrow center lane (< 220dp) forces stacked fallback even when chatBarWidthDp itself is < 220dp.
        val narrowInlineAllowed = canPlaceBottomClustersInlineWithChatBar(
            viewportWidthDp = 740.dp,
            viewportHeightDp = 360.dp,
            chatBarVisible = true,
            chatBarWidthDp = 180.dp,
            leftClusterWidthDp = 128.dp,
            rightClusterWidthDp = 250.dp,
            startEdgePaddingDp = 12.dp,
            endEdgePaddingDp = 12.dp,
            minCenterLaneWidthDp = VOICE_CAPTIONS_INLINE_MIN_WIDTH,
        )
        assertFalse("Center lane < 220dp must fall back to stacked mode when voice captions are active", narrowInlineAllowed)
    }

    @Test
    fun computeDefaultClusterBoundsVoiceCaptionsMatchesSharedBottomLayoutInStackedInlineAndHiddenModes() {
        // 1. Stacked portrait mode where hudBottomClearance already includes liveCaptionHeightDp (no double-counting).
        val stackedLayout = computeVoiceCaptionsBottomLayout(
            viewportWidthDp = 360.dp,
            showChatBarContent = true,
            measuredChatChromeHeightDp = 148.dp,
            chatBarMinHeight = computeScaledTouchTargetDp(scale = 1.4f),
            voiceCaptionsScale = 1.4f,
            inlineBottomRow = false,
            horizontalEdgePaddingDp = 8.dp,
            extraHudPadBottom = 4.dp,
        )
        val stackedBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.VOICE_CAPTIONS,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            clusterWidthDp = 344f,
            clusterHeightDp = 84f,
            hudBottomClearanceDp = 260f, // Simulates stacked clearance that includes liveCaptionHeightDp
            extraHudPadBottomDp = 4f,
            voiceCaptionsBottomLayout = stackedLayout,
        )
        assertEquals(
            "Stacked VOICE_CAPTIONS solver bottom must match rendered bottom with 0dp delta",
            800f - stackedLayout.bottomPaddingDp.value,
            stackedBounds.bottom,
            0.001f,
        )
        assertEquals(stackedLayout.maxWidthDp.value, stackedBounds.width, 0.001f)

        // 2. Inline short landscape mode where hudBottomClearance drops to 16dp (no inline collapse).
        val inlineLayout = computeVoiceCaptionsBottomLayout(
            viewportWidthDp = 800.dp,
            showChatBarContent = true,
            measuredChatChromeHeightDp = 52.dp,
            chatBarMinHeight = 48.dp,
            voiceCaptionsScale = 1.4f,
            inlineBottomRow = true,
            leftClusterWidthDp = 128.dp,
            rightClusterWidthDp = 198.dp,
            startEdgePaddingDp = 12.dp,
            endEdgePaddingDp = 12.dp,
            horizontalEdgePaddingDp = 8.dp,
            extraHudPadBottom = 0.dp,
        )
        val inlineBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.VOICE_CAPTIONS,
            viewportWidthDp = 800f,
            viewportHeightDp = 360f,
            clusterWidthDp = 500f, // Wider than inline center lane -> must clamp to inlineLayout.maxWidthDp
            clusterHeightDp = 72f,
            hudBottomClearanceDp = HUD_HIDDEN_BOTTOM_CLEARANCE.value,
            voiceCaptionsBottomLayout = inlineLayout,
        )
        assertEquals(
            "Inline VOICE_CAPTIONS solver bottom must match rendered bottom with 0dp delta",
            360f - inlineLayout.bottomPaddingDp.value,
            inlineBounds.bottom,
            0.001f,
        )
        assertEquals(
            "Inline VOICE_CAPTIONS solver width must clamp to center lane maxWidthDp",
            inlineLayout.maxWidthDp.value,
            inlineBounds.width,
            0.001f,
        )
        assertEquals(
            "Inline VOICE_CAPTIONS solver rect must stay horizontally centered",
            (800f - inlineLayout.maxWidthDp.value) * 0.5f,
            inlineBounds.left,
            0.001f,
        )

        // 3. Hidden chat bar mode: solver bottom sits flush at 6dp + extraHudPadBottom.
        val hiddenLayout = computeVoiceCaptionsBottomLayout(
            viewportWidthDp = 360.dp,
            showChatBarContent = false,
            measuredChatChromeHeightDp = 0.dp,
            chatBarMinHeight = 48.dp,
            extraHudPadBottom = 6.dp,
        )
        val hiddenBounds = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.VOICE_CAPTIONS,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            clusterWidthDp = 320f,
            clusterHeightDp = 76f,
            hudBottomClearanceDp = 100f,
            extraHudPadBottomDp = 6f,
            voiceCaptionsBottomLayout = hiddenLayout,
        )
        assertEquals(800f - 12f, hiddenBounds.bottom, 0.001f)
    }

    @Test
    fun minimapChromeMetricsAccountForTopStripHeightAndStackNarrowComfortableBottomControls() {
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val comfortable = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        // Non-zero topStripHeightDp (PIP_BOY = 2dp, TOP_PIVOT / SWISS_GRID = 4dp) is added to expanded chrome,
        // while negative or unspecified values clamp to 0dp.
        val base196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = 0.dp,
        )
        val pipBoy196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = 2.dp,
        )
        val topPivot196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = 4.dp,
        )
        val negativeStrip196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = (-4).dp,
        )
        val unspecifiedStrip196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = standard,
            topStripHeightDp = Dp.Unspecified,
        )
        assertEquals(base196.expandedChromeWithoutHintDp + 2.dp, pipBoy196.expandedChromeWithoutHintDp)
        assertEquals(base196.expandedChromeWithHintDp + 2.dp, pipBoy196.expandedChromeWithHintDp)
        assertEquals(base196.expandedChromeWithoutHintDp + 4.dp, topPivot196.expandedChromeWithoutHintDp)
        assertEquals(base196.expandedChromeWithHintDp + 4.dp, topPivot196.expandedChromeWithHintDp)
        assertEquals(base196.expandedChromeWithoutHintDp, negativeStrip196.expandedChromeWithoutHintDp)
        assertEquals(base196.expandedChromeWithoutHintDp, unspecifiedStrip196.expandedChromeWithoutHintDp)
        assertFalse(base196.stackBottomControls)

        // Under DensityProfile.COMFORTABLE, narrow widths (120dp floor and 126dp at 0.75x) stack bottom controls
        // and add bottomChipHeightDp + compactSpacing (48 + 8 = 56dp) to expandedChromeWithoutHintDp,
        // whereas standard 168dp and 196dp widths at 1.0x stay side-by-side.
        val comfortable120 = computeMinimapChromeMetrics(
            overlayWidthDp = 120.dp,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        val comfortable126 = computeMinimapChromeMetrics(
            overlayWidthDp = 126.dp,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        val comfortable168 = computeMinimapChromeMetrics(
            overlayWidthDp = 168.dp,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        val comfortable196 = computeMinimapChromeMetrics(
            overlayWidthDp = 196.dp,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        assertTrue("120dp COMFORTABLE must stack bottom controls", comfortable120.stackBottomControls)
        assertTrue("126dp COMFORTABLE must stack bottom controls", comfortable126.stackBottomControls)
        assertFalse("168dp COMFORTABLE at 1.0x must keep side-by-side bottom controls", comfortable168.stackBottomControls)
        assertFalse("196dp COMFORTABLE at 1.0x must keep side-by-side bottom controls", comfortable196.stackBottomControls)

        // At 126dp COMFORTABLE + 4dp top strip:
        // topStrip(4) + outerPad(24) + stackedHeader(16 + 6 + 48 = 70) + gaps(16) + 2*bottomChip(96) + stackGap(8) = 218dp
        assertEquals(218.dp, comfortable126.expandedChromeWithoutHintDp)
        assertEquals(comfortable126.expandedChromeWithoutHintDp, comfortable120.expandedChromeWithoutHintDp)

        // computeMinimapBudget drops the hint line first and collapses to pill when available height
        // cannot fit HUD_MINIMAP_MIN_CANVAS + expandedChromeWithoutHintDp.
        val minExpanded = HUD_MINIMAP_MIN_CANVAS + comfortable126.expandedChromeWithoutHintDp
        val expandedNoHint = computeMinimapBudget(
            viewportWidthDp = 360.dp,
            availableHeightDp = minExpanded,
            scale = 0.75f,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        assertFalse(expandedNoHint.collapsedToPill)
        assertFalse(expandedNoHint.showHintLine)
        assertEquals(HUD_MINIMAP_MIN_CANVAS, expandedNoHint.canvasSizeDp)
        assertEquals(minExpanded, expandedNoHint.totalHeightDp)

        val collapsedBudget = computeMinimapBudget(
            viewportWidthDp = 360.dp,
            availableHeightDp = minExpanded - 1.dp,
            scale = 0.75f,
            fontScale = 1.0f,
            densityTokens = comfortable,
            topStripHeightDp = 4.dp,
        )
        assertTrue(collapsedBudget.collapsedToPill)
        assertFalse(collapsedBudget.showHintLine)
    }

    @Test
    fun solve2dClusterLayoutAndDesktopCameraClearActiveSideToolbarRailsAcrossViewports() {
        val viewports = listOf(
            360.dp to 780.dp,
            390.dp to 844.dp,
            844.dp to 390.dp,
            1024.dp to 768.dp,
        )
        for ((vpW, vpH) in viewports) {
            val reserves = resolveWorldSideToolbarEdgeBandReserves(
                visible = true,
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
                leftButtonCount = 3,
                rightButtonCount = 3,
                sideToolbarScale = 1.0f,
                topClearanceDp = 64.dp,
                bottomClearanceDp = 88.dp,
                edgePaddingDp = 8.dp,
            )
            val leftRail = requireNotNull(reserves.leftRailBounds)
            val rightRail = requireNotNull(reserves.rightRailBounds)
            val chatMaxW = computeChatBarMaxWidthDp(
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
                hasDesktopTaskbar = false,
                sideToolbarStartClearanceDp = reserves.leftReservedWidthDp,
                sideToolbarEndClearanceDp = reserves.rightReservedWidthDp,
            )
            val clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.TOP_ESSENTIALS, 180f, 48f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MOVEMENT_PAD, 96f, 96f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.ACTION_CLUSTER, 84f, 96f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.CHAT_BAR, chatMaxW.value, 48f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.MINIMAP, 104f, 104f),
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(Hud2dClusterId.PERF_LAG, 120f, 56f),
            )

            for (placement in ThumbstickPlacement.entries) {
                val solved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = vpW.value,
                    viewportHeightDp = vpH.value,
                    clusters = clusters,
                    layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                    thumbstickPlacement = placement,
                    fixedObstacles = reserves.activeRailObstacleRects,
                    sideToolbarStartClearanceDp = reserves.leftReservedWidthDp.value,
                    sideToolbarEndClearanceDp = reserves.rightReservedWidthDp.value,
                )
                for ((clusterId, resolved) in solved) {
                    val rect = resolved.bounds
                    assertFalse(
                        "$clusterId ($rect) must not overlap left rail ($leftRail) at ${vpW}x$vpH placement=$placement",
                        rect.overlaps(leftRail),
                    )
                    assertFalse(
                        "$clusterId ($rect) must not overlap right rail ($rightRail) at ${vpW}x$vpH placement=$placement",
                        rect.overlaps(rightRail),
                    )
                }
            }

            if (vpW >= 840.dp && vpH >= 480.dp) {
                val desktopCam = computeDesktopCameraHudPlacement(
                    viewportWidthDp = vpW,
                    viewportHeightDp = vpH,
                    hudTopClearance = 64.dp,
                    hudBottomClearance = 88.dp,
                    sideToolbarStartClearanceDp = reserves.leftReservedWidthDp,
                    sideToolbarEndClearanceDp = reserves.rightReservedWidthDp,
                )
                val camRight = vpW.value - desktopCam.panelEndPaddingDp.value
                val camLeft = camRight - DESKTOP_CAMERA_HUD_WIDTH.value.coerceAtMost(desktopCam.maxPanelWidthDp.value)
                val camBottom = vpH.value - desktopCam.panelBottomPaddingDp.value
                val camTop = camBottom - DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT.value
                val camRect = HudRect(camLeft, camTop, camRight, camBottom)
                assertFalse("Desktop Camera HUD must not overlap left rail", camRect.overlaps(leftRail))
                assertFalse("Desktop Camera HUD must not overlap right rail", camRect.overlaps(rightRail))
            }
        }
    }

    @Test
    fun reverseTransitionsClearBoth2dAnd3dHudEditModes() {
        val editingStates = listOf(
            "2D HUD edit mode" to WorldHudOverlayState().enterHud2dEditLayoutMode(),
            "3D HUD edit mode" to WorldHudOverlayState().enterHudEditLayoutMode(),
        )

        for ((label, state) in editingStates) {
            // 1. openTool clears both edit modes for every non-NONE tool
            for (tool in ActiveWorldTool.entries.filter { it != ActiveWorldTool.NONE }) {
                val afterTool = state.openTool(tool)
                assertEquals("$label -> openTool($tool) must activate tool", tool, afterTool.activeTool)
                assertFalse("$label -> openTool($tool) must clear hud2dEditLayoutMode", afterTool.hud2dEditLayoutMode)
                assertFalse("$label -> openTool($tool) must clear hudEditLayoutMode", afterTool.hudEditLayoutMode)
            }

            // toggleTool opening a tool also clears both edit modes
            val afterToggle = state.toggleTool(ActiveWorldTool.QUICK_PREFS)
            assertEquals(ActiveWorldTool.QUICK_PREFS, afterToggle.activeTool)
            assertFalse("$label -> toggleTool must clear hud2dEditLayoutMode", afterToggle.hud2dEditLayoutMode)
            assertFalse("$label -> toggleTool must clear hudEditLayoutMode", afterToggle.hudEditLayoutMode)

            // 2. openPick clears both edit modes
            val afterPick = state.openPick()
            assertTrue("$label -> openPick must set hasSelectedPick", afterPick.hasSelectedPick)
            assertFalse("$label -> openPick must clear hud2dEditLayoutMode", afterPick.hud2dEditLayoutMode)
            assertFalse("$label -> openPick must clear hudEditLayoutMode", afterPick.hudEditLayoutMode)

            // 3. setCameraControlsExpanded(true) clears both edit modes
            val afterCam = state.setCameraControlsExpanded(true)
            assertTrue("$label -> setCameraControlsExpanded(true) must expand camera controls", afterCam.camControlsExpanded)
            assertFalse("$label -> setCameraControlsExpanded(true) must clear hud2dEditLayoutMode", afterCam.hud2dEditLayoutMode)
            assertFalse("$label -> setCameraControlsExpanded(true) must clear hudEditLayoutMode", afterCam.hudEditLayoutMode)

            // 4. setChatMiniFeedExpanded(true) clears both edit modes
            val afterChat = state.setChatMiniFeedExpanded(true)
            assertTrue("$label -> setChatMiniFeedExpanded(true) must expand chat mini-feed", afterChat.chatMiniFeedExpanded)
            assertFalse("$label -> setChatMiniFeedExpanded(true) must clear hud2dEditLayoutMode", afterChat.hud2dEditLayoutMode)
            assertFalse("$label -> setChatMiniFeedExpanded(true) must clear hudEditLayoutMode", afterChat.hudEditLayoutMode)
        }
    }

    @Test
    fun enterAndExitHudEditLayoutModeClears2dEditModeAndConflictingOverlays() {
        val initial = WorldHudOverlayState(
            activeTool = ActiveWorldTool.QUICK_PREFS,
            hasSelectedPick = true,
            camControlsExpanded = true,
            showHoverPopover = true,
            hudMenuOpen = true,
            hud2dEditLayoutMode = true,
            diagnosticPickMode = true,
            chatMiniFeedExpanded = true,
        )

        val editing3d = initial.enterHudEditLayoutMode()
        assertTrue(editing3d.hudEditLayoutMode)
        assertFalse("Entering 3D HUD adjust must clear hud2dEditLayoutMode", editing3d.hud2dEditLayoutMode)
        assertEquals(ActiveWorldTool.NONE, editing3d.activeTool)
        assertFalse(editing3d.hasSelectedPick)
        assertFalse(editing3d.camControlsExpanded)
        assertFalse(editing3d.showHoverPopover)
        assertFalse(editing3d.hudMenuOpen)
        assertFalse(editing3d.diagnosticPickMode)
        assertFalse(editing3d.chatMiniFeedExpanded)
        assertTrue(editing3d.anyTransientOverlayOpen)

        val exited = editing3d.exitHudEditLayoutMode()
        assertFalse(exited.hudEditLayoutMode)
        assertFalse(exited.anyTransientOverlayOpen)
    }

    @Test
    fun shouldShowHud2dSnapGridOverlaySuppressesGridWhenConflictingOverlaysAreActive() {
        assertTrue(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
            ),
        )
        assertFalse(shouldShowHud2dSnapGridOverlay(zenMode = true, hud2dEditLayoutMode = true))
        assertFalse(shouldShowHud2dSnapGridOverlay(zenMode = false, hud2dEditLayoutMode = false))
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                hudEditLayoutMode = true,
            ),
        )
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                activeTool = ActiveWorldTool.QUICK_PREFS,
            ),
        )
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                hasSelectedPick = true,
            ),
        )
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                camControlsExpanded = true,
            ),
        )
        assertFalse(
            shouldShowHud2dSnapGridOverlay(
                zenMode = false,
                hud2dEditLayoutMode = true,
                chatMiniFeedExpanded = true,
            ),
        )
    }

    @Test
    fun oneHandedUnifiedSolverWithReleaseKeysAndMcpKillSwitchPreventsBannerAndSoundRadarOverlap() {
        val viewportWidth = 390f
        val viewportHeight = 844f
        val systemTopInsetDp = computeHudTopClearance(0.dp).value
        val bannerHeightDp = HUD_MIN_TOP_BANNER_HEIGHT.value

        for (mode in listOf(OneHandedHudMode.RIGHT_THUMB, OneHandedHudMode.LEFT_THUMB)) {
            val layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(oneHandedMode = mode)
            for (showTopEssentialsBar in listOf(true, false)) {
                val withoutReleaseKeys = requireNotNull(
                    WorldHudSlotLayout.solveOneHandedSlots(
                        viewportWidthDp = viewportWidth,
                        viewportHeightDp = viewportHeight,
                        layoutSettings = layoutSettings,
                        chatBarVisible = true,
                        bannerActive = true,
                        bannerHeightDp = bannerHeightDp,
                        mcpKillSwitchVisible = true,
                        zenMode = false,
                        showTopEssentialsBar = showTopEssentialsBar,
                        releaseKeysVisible = false,
                        systemTopInsetDp = systemTopInsetDp,
                        systemBottomInsetDp = 0f,
                    ),
                )
                val solved = requireNotNull(
                    WorldHudSlotLayout.solveOneHandedSlots(
                        viewportWidthDp = viewportWidth,
                        viewportHeightDp = viewportHeight,
                        layoutSettings = layoutSettings,
                        chatBarVisible = true,
                        bannerActive = true,
                        bannerHeightDp = bannerHeightDp,
                        mcpKillSwitchVisible = true,
                        zenMode = false,
                        showTopEssentialsBar = showTopEssentialsBar,
                        releaseKeysVisible = true,
                        systemTopInsetDp = systemTopInsetDp,
                        systemBottomInsetDp = 0f,
                    ),
                )
                val label = "390x844 $mode topEssentials=$showTopEssentialsBar"

                if (showTopEssentialsBar) {
                    // Adding Release Keys chip grows the utility rail by 48dp chip + 6dp spacing = 54dp.
                    assertEquals(
                        "Release Keys chip must increase utility rail height by 54dp ($label)",
                        54f,
                        solved.utilityRailBounds.height - withoutReleaseKeys.utilityRailBounds.height,
                        0.01f,
                    )
                    assertTrue(
                        "Release Keys chip must raise thumbDockTopY above the without-Release-Keys rail ($label)",
                        solved.thumbDockTopY < withoutReleaseKeys.thumbDockTopY,
                    )
                } else {
                    // When Top Essentials is hidden, Release Keys is suppressed and restore controls replace core essentials.
                    assertEquals(
                        "Hidden Top Essentials rail height must match resolveOneHandedUtilityRailSpec ($label)",
                        withoutReleaseKeys.utilityRailBounds.height,
                        solved.utilityRailBounds.height,
                        0.01f,
                    )
                }

                val banner = requireNotNull(solved.bannerBounds)
                val chatBar = requireNotNull(solved.chatBarBounds)
                assertFalse(
                    "Top banner must not overlap live utility rail ($label): banner=$banner rail=${solved.utilityRailBounds}",
                    banner.overlaps(solved.utilityRailBounds),
                )
                assertFalse(
                    "Top banner must not overlap action cluster ($label)",
                    banner.overlaps(solved.actionClusterBounds),
                )
                assertFalse(
                    "Top banner must not overlap movement pad ($label)",
                    banner.overlaps(solved.movementPadBounds),
                )
                assertTrue(
                    "Top banner must clear live utility rail by >= 8dp ($label), gap=${banner.verticalGapTo(solved.utilityRailBounds)}",
                    banner.verticalGapTo(solved.utilityRailBounds) >= HUD_SLOT_VERTICAL_GUTTER.value - 0.01f,
                )

                val obstacles = collectSoundRadarHudObstacles(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                    thumbstickPlacement = ThumbstickPlacement.LEFT,
                    effectiveOneHandedMode = mode,
                    movementPadVisible = true,
                    actionClusterVisible = true,
                    oneHandedGeometry = solved,
                )
                assertTrue(
                    "Sound Radar obstacles must include solved utilityRailBounds ($label)",
                    solved.utilityRailBounds in obstacles,
                )
                assertTrue(
                    "Sound Radar obstacles must include solved bannerBounds ($label)",
                    banner in obstacles,
                )

                val overlayOriginY = systemTopInsetDp
                val overlayHeight = viewportHeight - overlayOriginY - (viewportHeight - chatBar.top)
                val radarLayout = computeSoundRadarObstacleAwareLayout(
                    overlayWidthDp = viewportWidth,
                    overlayHeightDp = overlayHeight,
                    overlayOriginXdp = 0f,
                    overlayOriginYdp = overlayOriginY,
                    showRadarRing = true,
                    obstacleRects = obstacles,
                )

                val pillHeight = 40f
                val leftWidth = radarLayout.leftEdgeMaxPillWidthDp.coerceAtMost(156f)
                val rightWidth = radarLayout.rightEdgeMaxPillWidthDp.coerceAtMost(156f)
                val probeCenterYs = listOf(
                    (solved.utilityRailBounds.top - overlayOriginY).coerceIn(20f, overlayHeight - 20f),
                    (banner.top + banner.height * 0.5f - overlayOriginY).coerceIn(20f, overlayHeight - 20f),
                    overlayHeight * 0.25f,
                )
                val leftRequests = probeCenterYs.mapIndexed { idx, y ->
                    SoundRadarPillLayoutRequest(index = idx, widthDp = leftWidth, heightDp = pillHeight, desiredCenterYDp = y)
                }
                val rightRequests = probeCenterYs.mapIndexed { idx, y ->
                    SoundRadarPillLayoutRequest(index = idx, widthDp = rightWidth, heightDp = pillHeight, desiredCenterYDp = y)
                }
                val placedLeft = placeSoundRadarEdgePills(
                    requests = leftRequests,
                    safeIntervals = radarLayout.leftEdgeSafeIntervals,
                    isLeft = true,
                    overlayWidthDp = viewportWidth,
                )
                val placedRight = placeSoundRadarEdgePills(
                    requests = rightRequests,
                    safeIntervals = radarLayout.rightEdgeSafeIntervals,
                    isLeft = false,
                    overlayWidthDp = viewportWidth,
                )
                val allPlacedViewportRects = (placedLeft + placedRight).map { placed ->
                    HudRect(
                        left = placed.boundsLocal.left,
                        top = placed.boundsLocal.top + overlayOriginY,
                        right = placed.boundsLocal.right,
                        bottom = placed.boundsLocal.bottom + overlayOriginY,
                    )
                }
                assertTrue("Expected at least one Sound Radar pill to fit in safe intervals ($label)", allPlacedViewportRects.isNotEmpty())
                for (pill in allPlacedViewportRects) {
                    assertFalse(
                        "Sound Radar pill must not overlap live utility rail ($label): pill=$pill rail=${solved.utilityRailBounds}",
                        pill.overlaps(solved.utilityRailBounds),
                    )
                    assertFalse(
                        "Sound Radar pill must not overlap top banner ($label): pill=$pill banner=$banner",
                        pill.overlaps(banner),
                    )
                    assertFalse(
                        "Sound Radar pill must not overlap action cluster ($label): pill=$pill action=${solved.actionClusterBounds}",
                        pill.overlaps(solved.actionClusterBounds),
                    )
                    assertFalse(
                        "Sound Radar pill must not overlap movement pad ($label): pill=$pill pad=${solved.movementPadBounds}",
                        pill.overlaps(solved.movementPadBounds),
                    )
                    assertFalse(
                        "Sound Radar pill must not overlap chat bar ($label): pill=$pill chat=$chatBar",
                        pill.overlaps(chatBar),
                    )
                }
            }
        }

        // Edge case 1: OneHandedHudMode.OFF and foldable postures disable one-handed geometry (return null).
        assertNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(oneHandedMode = OneHandedHudMode.OFF),
                releaseKeysVisible = true,
            ),
        )
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 520, bottom = 1200),
            isSeparating = true,
        )
        assertNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(oneHandedMode = OneHandedHudMode.RIGHT_THUMB),
                posture = bookPosture,
                releaseKeysVisible = true,
            ),
        )

        // Edge case 2: Short viewport still clamps utilityRailBounds height to maxUtilityRailHeightDp
        // when both mcpKillSwitchVisible and releaseKeysVisible are active.
        val shortSolved = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 500f,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(oneHandedMode = OneHandedHudMode.RIGHT_THUMB),
                chatBarVisible = true,
                bannerActive = true,
                bannerHeightDp = bannerHeightDp,
                mcpKillSwitchVisible = true,
                showTopEssentialsBar = true,
                releaseKeysVisible = true,
                systemTopInsetDp = systemTopInsetDp,
            ),
        )
        assertTrue(
            "Utility rail height (${shortSolved.utilityRailBounds.height}) must clamp to maxUtilityRailHeightDp (${shortSolved.maxUtilityRailHeightDp})",
            shortSolved.utilityRailBounds.height <= shortSolved.maxUtilityRailHeightDp + 0.01f,
        )
        val shortBanner = requireNotNull(shortSolved.bannerBounds)
        assertFalse(
            "Banner must not overlap clamped utility rail on short 360x500dp viewport",
            shortBanner.overlaps(shortSolved.utilityRailBounds),
        )
    }

    @Test
    fun solveTopSlotsScalesStandardTopEndBoundsAcrossTopEssentialsScales() {
        val scaleExpectations = listOf(
            0.75f to 48.0f,
            1.00f to 48.0f,
            1.25f to 60.0f,
            1.40f to 67.2f,
        )

        for ((scale, expectedSizeDp) in scaleExpectations) {
            val layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(topEssentialsScale = scale)

            // Standard mode without MCP kill switch: single Zen toggle button.
            val standardSolved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 390f,
                viewportHeightDp = 844f,
                zenMode = false,
                mcpKillSwitchVisible = false,
                layoutSettings = layoutSettings,
            )
            assertEquals(
                "Standard topEndBounds.height must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                standardSolved.topEndBounds.height,
                0.01f,
            )
            assertEquals(
                "Standard topEndBounds.width must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                standardSolved.topEndBounds.width,
                0.01f,
            )
            val standardTopStart = requireNotNull(standardSolved.topStartBounds)
            assertFalse(
                "Standard topStart must not overlap scaled topEnd at ${scale}x",
                standardTopStart.overlaps(standardSolved.topEndBounds),
            )

            // Landscape viewport with default MCP kill switch (112dp) + scaled Zen toggle.
            val landscapeSolved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 840f,
                viewportHeightDp = 480f,
                zenMode = false,
                mcpKillSwitchVisible = true,
                layoutSettings = layoutSettings,
            )
            assertEquals(
                "Landscape topEndBounds.height must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                landscapeSolved.topEndBounds.height,
                0.01f,
            )
            assertEquals(
                "Landscape topEndBounds.width must reflect scaled zen toggle at ${scale}x",
                112f + 8f + expectedSizeDp,
                landscapeSolved.topEndBounds.width,
                0.01f,
            )
            assertFalse(
                "Landscape topStart must not overlap scaled topEnd at ${scale}x",
                requireNotNull(landscapeSolved.topStartBounds).overlaps(landscapeSolved.topEndBounds),
            )

            // Standard mode with narrow MCP kill switch width: floored at expectedSizeDp.
            val narrowMcpSolved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                zenMode = false,
                mcpKillSwitchVisible = true,
                mcpKillSwitchWidthDp = 40f,
                layoutSettings = layoutSettings,
            )
            assertEquals(
                "Narrow MCP topEndBounds.width must floor MCP chip at ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp * 2f + 8f,
                narrowMcpSolved.topEndBounds.width,
                0.01f,
            )
            assertEquals(
                "Narrow MCP topEndBounds.height must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                narrowMcpSolved.topEndBounds.height,
                0.01f,
            )
            assertFalse(
                "Narrow phone topStart must not overlap scaled MCP topEnd at ${scale}x",
                requireNotNull(narrowMcpSolved.topStartBounds).overlaps(narrowMcpSolved.topEndBounds),
            )

            // Zen mode with MCP kill switch: MCP chip (112dp) + mute + bell + zen toggle.
            val zenSolved = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 390f,
                viewportHeightDp = 844f,
                zenMode = true,
                mcpKillSwitchVisible = true,
                mcpKillSwitchWidthDp = 112f,
                layoutSettings = layoutSettings,
            )
            assertEquals(
                "Zen mode topEndBounds.height must equal ${expectedSizeDp}dp at ${scale}x",
                expectedSizeDp,
                zenSolved.topEndBounds.height,
                0.01f,
            )
            assertEquals(
                "Zen mode topEndBounds.width must scale mute, bell, and zen toggle at ${scale}x",
                112f + expectedSizeDp * 3f + 8f * 3f,
                zenSolved.topEndBounds.width,
                0.01f,
            )
        }
    }

    @Test
    fun topBannerKeeps8dpGutterFromMinimapAcrossHorizontalPaddingDensitiesAndRightToolbars() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val viewports = listOf(
            640.dp to 360.dp,
            844.dp to 390.dp,
        )
        val paddingSettings = listOf(
            HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.NONE),
            HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.COMPACT),
            HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.COMFORTABLE),
            HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.SAFE_INSET),
            HudOverlayLayoutSettings.DEFAULT.copy(horizontalPadding = 0.22f),
            HudOverlayLayoutSettings.DEFAULT.copy(horizontalPadding = 0.30f),
        )
        val densities = listOf(DensityProfile.STANDARD, DensityProfile.COMFORTABLE)
        val rightToolbars = listOf(0.dp, 24.dp, 56.dp)

        for ((viewportWidth, viewportHeight) in viewports) {
            for (densityProfile in densities) {
                val densityTokens = LookResolver.densityTokensFor(densityProfile)
                for (layoutSettings in paddingSettings) {
                    val extraHorizontalInset = layoutSettings.overlayExtraHorizontalInsetDp.dp
                    for (rightToolbarClearance in rightToolbars) {
                        val clearance = computeMinimapAndBannerClearance(
                            viewportWidthDp = viewportWidth,
                            viewportMaxHeightDp = viewportHeight,
                            hudTopClearance = hudTopClearance,
                            hudBottomClearance = hudBottomClearance,
                            measuredBannerHeight = 44.dp,
                            isCompactPhone = false,
                            bannerActive = true,
                            camFlyOnTrailingEdge = true,
                            measuredActionClusterHeight = 0.dp,
                            measuredMovementPadHeight = 0.dp,
                            isNarrowActionStack = false,
                            useDpad = false,
                            autoHideWhenIdle = false,
                            movementPadRevealed = true,
                            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
                            zenMode = false,
                            imeVisible = false,
                            minimapScale = 1.0f,
                            extraHorizontalInsetDp = extraHorizontalInset,
                            minimapVisible = true,
                            minimapPanned = false,
                            anyBottomSheetExpanded = false,
                            trailingDrawerClearance = 0.dp,
                            densityTokens = densityTokens,
                            sideToolbarEndClearanceDp = rightToolbarClearance,
                        )
                        val bannerBounds = computeTopBannerBounds(
                            viewportWidthDp = viewportWidth,
                            hudTopClearance = hudTopClearance,
                            topBannerLayout = clearance.topBannerLayout,
                            measuredBannerHeight = 44.dp,
                        )
                        val minimapBounds = computeDefaultMinimapBounds(
                            viewportWidthDp = viewportWidth,
                            viewportHeightDp = viewportHeight,
                            minimapTopClearance = clearance.minimapTopClearance,
                            minimapBudget = clearance.minimapBudget,
                            extraHorizontalInsetDp = extraHorizontalInset,
                            minimapEndPadding = densityTokens.listSpacing,
                            sideToolbarEndClearanceDp = rightToolbarClearance,
                        )
                        val label = "${viewportWidth}x$viewportHeight density=$densityProfile " +
                            "pad=${layoutSettings.horizontalPaddingPercent}% rightToolbar=$rightToolbarClearance"
                        val gutterDp = minimapBounds.left - bannerBounds.right
                        assertTrue(
                            "Top banner must keep >= 8dp horizontal gutter from default minimap ($label): " +
                                "gutter=$gutterDp banner=$bannerBounds minimap=$minimapBounds",
                            gutterDp >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
                        )
                        assertFalse(
                            "Top banner must not overlap default minimap ($label): " +
                                "banner=$bannerBounds minimap=$minimapBounds",
                            bannerBounds.overlaps(minimapBounds),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun topBannerClearsRenderedMinimapAcrossHorizontalPaddingDensitiesAndRightToolbars() {
        val viewports = listOf(640.dp to 360.dp, 844.dp to 390.dp)
        val paddingPercentages = listOf(0, 10, 20, 30)
        val densities = listOf(DensityProfile.STANDARD, DensityProfile.COMFORTABLE)
        val rightToolbarClearances = listOf(0.dp, 48.dp, 64.dp)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)

        for ((width, height) in viewports) {
            for (paddingPercent in paddingPercentages) {
                val extraHudPadH = HudOverlayLayoutSettings(horizontalPadding = paddingPercent / 100f)
                    .overlayExtraHorizontalInsetDp.dp
                for (densityProfile in densities) {
                    val densityTokens = LookResolver.densityTokensFor(densityProfile)
                    for (sideToolbarEndClearance in rightToolbarClearances) {
                        val clearance = computeMinimapAndBannerClearance(
                            viewportWidthDp = width,
                            viewportMaxHeightDp = height,
                            hudTopClearance = hudTopClearance,
                            hudBottomClearance = hudBottomClearance,
                            measuredBannerHeight = 52.dp,
                            isCompactPhone = false,
                            bannerActive = true,
                            camFlyOnTrailingEdge = true,
                            measuredActionClusterHeight = 48.dp,
                            measuredMovementPadHeight = 140.dp,
                            isNarrowActionStack = false,
                            useDpad = false,
                            autoHideWhenIdle = false,
                            movementPadRevealed = true,
                            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
                            zenMode = false,
                            imeVisible = false,
                            minimapScale = 1.0f,
                            extraHorizontalInsetDp = extraHudPadH,
                            minimapVisible = true,
                            minimapPanned = false,
                            anyBottomSheetExpanded = false,
                            trailingDrawerClearance = 0.dp,
                            densityTokens = densityTokens,
                            sideToolbarEndClearanceDp = sideToolbarEndClearance,
                        )
                        val minimapBounds = computeDefaultMinimapBounds(
                            viewportWidthDp = width,
                            viewportHeightDp = height,
                            minimapTopClearance = clearance.minimapTopClearance,
                            minimapBudget = clearance.minimapBudget,
                            extraHorizontalInsetDp = extraHudPadH,
                            minimapEndPadding = densityTokens.listSpacing,
                            sideToolbarEndClearanceDp = sideToolbarEndClearance,
                        )
                        val bannerBounds = computeTopBannerBounds(
                            viewportWidthDp = width,
                            hudTopClearance = hudTopClearance,
                            topBannerLayout = clearance.topBannerLayout,
                            measuredBannerHeight = 52.dp,
                        )
                        val label =
                            "${width.value.toInt()}x${height.value.toInt()} " +
                                "pad=$paddingPercent% $densityProfile rightBar=$sideToolbarEndClearance"

                        assertFalse(
                            "Top banner must not overlap rendered minimap ($label): banner=$bannerBounds minimap=$minimapBounds",
                            bannerBounds.overlaps(minimapBounds),
                        )
                        assertTrue(
                            "Top banner must preserve >= 8dp horizontal gutter from minimap ($label): " +
                                "gap=${bannerBounds.horizontalGapTo(minimapBounds)}",
                            bannerBounds.horizontalGapTo(minimapBounds) >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
                        )
                    }
                }
            }
        }
    }
}
