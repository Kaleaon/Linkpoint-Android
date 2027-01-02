package app.linkpoint.viewer.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldHudCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
            ActiveWorldTool.PLACES,
        )
        for (tool in creativeTools) {
            assertEquals(WorldToolPresentationMode.DOCKED_VIEWPORT, tool.presentationMode)
            assertEquals(
                "$tool must use CREATIVE_STUDIO width tier",
                DockedToolHostWidthTier.CREATIVE_STUDIO,
                tool.dockedWidthTier,
            )
        }
        assertEquals(WorldToolPresentationMode.DOCKED_VIEWPORT, ActiveWorldTool.SCRIPT_DEBUG.presentationMode)
        assertEquals(
            "SCRIPT_DEBUG must use CONTENT_READER_DRAWER width tier",
            DockedToolHostWidthTier.CONTENT_READER_DRAWER,
            ActiveWorldTool.SCRIPT_DEBUG.dockedWidthTier,
        )
        val standardHudDrawers = listOf(
            ActiveWorldTool.QUICK_PREFS,
            ActiveWorldTool.AO,
            ActiveWorldTool.PHOTOTOOLS,
            ActiveWorldTool.POSER,
            ActiveWorldTool.ANIMATION_EXPLORER,
            ActiveWorldTool.TERRAIN_SCULPT,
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
}
