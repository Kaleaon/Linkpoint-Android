package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests verifying [WorldHudDefaultSlotOccupancy], [resolveWorldHudDefaultSlotOccupancy],
 * [resolveBottomRowClusterWidthsDp], and Sound Radar obstacle deduplication across all seven
 * customizable 2D HUD clusters and phone/short-landscape/tablet/desktop viewport profiles.
 */
class WorldHudDefaultSlotOccupancyTest {

    @Test
    fun defaultOccupancyReservesAllDefaultSlotsWhenNoCustomPositions() {
        val occupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = emptyMap(),
            effectiveOneHandedMode = OneHandedHudMode.OFF,
            dockedTrailingDrawerActive = false,
            hud2dEditLayoutMode = false,
        )

        assertTrue(occupancy.topEssentialsInDefaultSlot)
        assertTrue(occupancy.perfLagInDefaultSlot)
        assertTrue(occupancy.minimapInDefaultSlot)
        assertTrue(occupancy.chatBarInDefaultSlot)
        assertTrue(occupancy.macroStripInDefaultSlot)
        assertTrue(occupancy.desktopCameraHudInDefaultSlot)
        assertTrue(occupancy.hopItineraryInDefaultSlot)
        assertTrue(occupancy.movementPadInBottomRow)
        assertTrue(occupancy.actionClusterInBottomRow)
        assertTrue(occupancy.movementPadInBottomEndCorner)
        assertTrue(occupancy.actionClusterInBottomEndCorner)
    }

    @Test
    fun oneHandedModePreservesDefaultOccupancyEvenWithCustomPositions() {
        val allCustom = mapOf(
            Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, 0.2f),
            Hud2dClusterId.MINIMAP to Hud2dClusterPosition(0.2f, 0.2f),
            Hud2dClusterId.DESKTOP_CAMERA_HUD to Hud2dClusterPosition(0.2f, 0.4f),
            Hud2dClusterId.MACRO_STRIP to Hud2dClusterPosition(0.5f, 0.3f),
            Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0f, 0f),
            Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(1f, 0f),
            Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(0.5f, 0.5f),
        )
        val occupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = allCustom,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
            dockedTrailingDrawerActive = false,
            hud2dEditLayoutMode = false,
        )

        assertTrue(occupancy.isOneHandedActive)
        assertTrue(occupancy.topEssentialsInDefaultSlot)
        assertTrue(occupancy.minimapInDefaultSlot)
        assertTrue(occupancy.chatBarInDefaultSlot)
        assertTrue(occupancy.macroStripInDefaultSlot)
        assertTrue(occupancy.desktopCameraHudInDefaultSlot)
        assertTrue(occupancy.movementPadInBottomRow)
        assertTrue(occupancy.actionClusterInBottomRow)
        assertTrue(occupancy.movementPadInBottomEndCorner)
        assertTrue(occupancy.actionClusterInBottomEndCorner)
    }

    @Test
    fun dockedTrailingDrawerAndEditModeGateExpectedDefaultSlots() {
        val drawerOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = emptyMap(),
            dockedTrailingDrawerActive = true,
            hud2dEditLayoutMode = false,
        )
        assertFalse(drawerOccupancy.minimapInDefaultSlot)
        assertFalse(drawerOccupancy.isMinimapOccupyingDefaultSlot(minimapVisible = true))
        assertTrue(drawerOccupancy.chatBarInDefaultSlot)

        val editOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = emptyMap(),
            dockedTrailingDrawerActive = false,
            hud2dEditLayoutMode = true,
        )
        assertFalse(editOccupancy.perfLagInDefaultSlot)
        assertFalse(editOccupancy.desktopCameraHudInDefaultSlot)
        assertFalse(editOccupancy.hopItineraryInDefaultSlot)
        // Unmoved clusters retain their default-slot sizing in edit mode.
        assertTrue(editOccupancy.chatBarInDefaultSlot)
        assertTrue(editOccupancy.minimapInDefaultSlot)
        assertTrue(editOccupancy.topEssentialsInDefaultSlot)
        assertTrue(editOccupancy.macroStripInDefaultSlot)
    }

    @Test
    fun customChatBarReducesDefaultBottomClearanceTo16dpAndDropsVoiceCaptionsPadding() {
        val measuredChatHeight = 56.dp
        val chatBarMinHeight = 48.dp

        val defaultOccupancy = resolveWorldHudDefaultSlotOccupancy(emptyMap())
        val defaultChatVisible = defaultOccupancy.isChatBarOccupyingDefaultSlot(true)
        val defaultClearance = computeHudBottomClearance(
            measuredBottomHudHeight = computeMeasuredBottomHudHeight(
                liveCaptionHeightDp = 0.dp,
                chatInputBarHeightDp = if (defaultChatVisible) measuredChatHeight else 0.dp,
                extraBottomPadding = 0.dp,
            ),
            bottomColumnVisible = defaultChatVisible,
            extraBottomPadding = 0.dp,
            minBottomBarHeight = maxOf(HUD_MIN_BOTTOM_BAR_HEIGHT, chatBarMinHeight + 14.dp),
        )
        val defaultCaptions = computeVoiceCaptionsBottomLayout(
            viewportWidthDp = 390.dp,
            showChatBarContent = defaultChatVisible,
            measuredChatChromeHeightDp = if (defaultChatVisible) measuredChatHeight else 0.dp,
            chatBarMinHeight = chatBarMinHeight,
        )
        assertTrue("Default bottom clearance should be in 70-76dp range, was $defaultClearance", defaultClearance in 70.dp..76.dp)
        assertEquals(70.dp, defaultCaptions.bottomPaddingDp)

        val customOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = mapOf(Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, 0.2f)),
        )
        val customChatVisible = customOccupancy.isChatBarOccupyingDefaultSlot(true)
        assertFalse(customChatVisible)
        val customClearance = computeHudBottomClearance(
            measuredBottomHudHeight = computeMeasuredBottomHudHeight(
                liveCaptionHeightDp = 0.dp,
                chatInputBarHeightDp = if (customChatVisible) measuredChatHeight else 0.dp,
                extraBottomPadding = 0.dp,
            ),
            bottomColumnVisible = customChatVisible,
            extraBottomPadding = 0.dp,
            minBottomBarHeight = maxOf(HUD_MIN_BOTTOM_BAR_HEIGHT, chatBarMinHeight + 14.dp),
        )
        val customCaptions = computeVoiceCaptionsBottomLayout(
            viewportWidthDp = 390.dp,
            showChatBarContent = customChatVisible,
            measuredChatChromeHeightDp = if (customChatVisible) measuredChatHeight else 0.dp,
            chatBarMinHeight = chatBarMinHeight,
        )
        assertEquals(16.dp, customClearance)
        assertEquals(6.dp, customCaptions.bottomPaddingDp)
    }

    @Test
    fun customMinimapReclaimsTrailingBannerPaddingOn1024x768AndPreventsPerfLagShiftOn760x768() {
        val defaultOccupancy = resolveWorldHudDefaultSlotOccupancy(emptyMap())
        val customOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = mapOf(Hud2dClusterId.MINIMAP to Hud2dClusterPosition(0.2f, 0.5f)),
        )

        // 1024x768 tablet: trailing banner padding drops from 214dp to 12dp when MINIMAP is custom-placed.
        val defaultTabletClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 768.dp,
            hudTopClearance = 66.dp,
            hudBottomClearance = 70.dp,
            measuredBannerHeight = 40.dp,
            isCompactPhone = false,
            bannerActive = true,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 56.dp,
            measuredMovementPadHeight = 140.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 120.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = defaultOccupancy.isMinimapOccupyingDefaultSlot(true),
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
        )
        val customTabletClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 768.dp,
            hudTopClearance = 66.dp,
            hudBottomClearance = 70.dp,
            measuredBannerHeight = 40.dp,
            isCompactPhone = false,
            bannerActive = true,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 56.dp,
            measuredMovementPadHeight = 140.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 120.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = customOccupancy.isMinimapOccupyingDefaultSlot(true),
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
        )
        assertEquals(214.dp, defaultTabletClearance.topBannerLayout.endPaddingDp)
        assertEquals(12.dp, customTabletClearance.topBannerLayout.endPaddingDp)

        // 760x768 viewport with default-slot PERF_LAG: moving MINIMAP clears horizontal room so PERF_LAG stays unshifted.
        val perfLagLeadingOcclusion = 8.dp +
            computeTopStartAvailableWidth(viewportWidthDp = 760.dp, topStartEndPadding = 160.dp) +
            HUD_SLOT_HORIZONTAL_GUTTER
        val default760 = computeMinimapAndBannerClearance(
            viewportWidthDp = 760.dp,
            viewportMaxHeightDp = 768.dp,
            hudTopClearance = 66.dp,
            hudBottomClearance = 70.dp,
            measuredBannerHeight = 48.dp,
            isCompactPhone = false,
            bannerActive = true,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 56.dp,
            measuredMovementPadHeight = 140.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 120.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = defaultOccupancy.isMinimapOccupyingDefaultSlot(true),
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            leadingOcclusionWidthDp = perfLagLeadingOcclusion,
        )
        val custom760 = computeMinimapAndBannerClearance(
            viewportWidthDp = 760.dp,
            viewportMaxHeightDp = 768.dp,
            hudTopClearance = 66.dp,
            hudBottomClearance = 70.dp,
            measuredBannerHeight = 48.dp,
            isCompactPhone = false,
            bannerActive = true,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 56.dp,
            measuredMovementPadHeight = 140.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 120.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = customOccupancy.isMinimapOccupyingDefaultSlot(true),
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            leadingOcclusionWidthDp = perfLagLeadingOcclusion,
        )
        assertFalse(default760.topBannerLayout.leadingClearedHorizontally)
        assertTrue(custom760.topBannerLayout.leadingClearedHorizontally)

        val defaultPerfOffset = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 56.dp,
            measuredTopEndHeightDp = 56.dp,
            viewportWidthDp = 760.dp,
            topStartEndPadding = 160.dp,
            clearTopCenterStack = !default760.topBannerLayout.leadingClearedHorizontally,
            hudTopClearanceDp = 66.dp,
            bannerActive = true,
            measuredBannerHeightDp = 48.dp,
        )
        val customPerfOffset = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 56.dp,
            measuredTopEndHeightDp = 56.dp,
            viewportWidthDp = 760.dp,
            topStartEndPadding = 160.dp,
            clearTopCenterStack = !custom760.topBannerLayout.leadingClearedHorizontally,
            hudTopClearanceDp = 66.dp,
            bannerActive = true,
            measuredBannerHeightDp = 48.dp,
        )
        assertEquals(60.dp, defaultPerfOffset - customPerfOffset)
    }

    @Test
    fun customDesktopCameraHudOn1024x600RestoresFullMinimapHeightBudget() {
        val defaultOccupancy = resolveWorldHudDefaultSlotOccupancy(emptyMap())
        val customOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = mapOf(Hud2dClusterId.DESKTOP_CAMERA_HUD to Hud2dClusterPosition(0.2f, 0.4f)),
        )

        val defaultClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = 66.dp,
            hudBottomClearance = 70.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 56.dp,
            measuredMovementPadHeight = 140.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 120.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = defaultOccupancy.isDesktopCameraHudOccupyingDefaultSlot(true),
            measuredDesktopCameraHudHeight = 168.dp,
            hasDesktopTaskbar = false,
        )
        val customClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = 66.dp,
            hudBottomClearance = 70.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 56.dp,
            measuredMovementPadHeight = 140.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 120.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = customOccupancy.isDesktopCameraHudOccupyingDefaultSlot(true),
            measuredDesktopCameraHudHeight = 168.dp,
            hasDesktopTaskbar = false,
        )

        assertTrue(
            "Default desktop camera HUD should reduce minimap canvas height below custom placement",
            defaultClearance.minimapBudget.canvasSizeDp < customClearance.minimapBudget.canvasSizeDp,
        )
        assertTrue(
            "Custom desktop camera HUD should restore full >= 160dp minimap canvas height, was ${customClearance.minimapBudget.canvasSizeDp}",
            customClearance.minimapBudget.canvasSizeDp >= 160.dp,
        )
        assertTrue(
            "Custom desktop camera HUD should reduce bottomReservedForMinimap",
            customClearance.bottomReservedForMinimap < defaultClearance.bottomReservedForMinimap,
        )
    }

    @Test
    fun movingMovementPadOrActionClusterAboveRow5On844x390EnablesInlineBottomRow() {
        val viewportWidth = 844.dp
        val viewportHeight = 390.dp
        val chatBarWidth = 420.dp
        val padWidth = 196.dp
        val actionWidth = 196.dp
        val stackedClearance = 70.dp

        fun resolveClearance(positions: Map<Hud2dClusterId, Hud2dClusterPosition>): Pair<Boolean, androidx.compose.ui.unit.Dp> {
            val occupancy = resolveWorldHudDefaultSlotOccupancy(positions)
            val (leftW, rightW) = resolveBottomRowClusterWidthsDp(
                movementPadWidthDp = padWidth,
                actionClusterWidthDp = actionWidth,
                occupancy = occupancy,
            )
            val inline = canPlaceBottomClustersInlineWithChatBar(
                viewportWidthDp = viewportWidth,
                viewportHeightDp = viewportHeight,
                chatBarVisible = occupancy.isChatBarOccupyingDefaultSlot(true),
                chatBarWidthDp = chatBarWidth,
                leftClusterWidthDp = leftW,
                rightClusterWidthDp = rightW,
                startEdgePaddingDp = 12.dp,
                endEdgePaddingDp = 12.dp,
            )
            val clearance = if (inline) HUD_HIDDEN_BOTTOM_CLEARANCE else stackedClearance
            return inline to clearance
        }

        val (defaultInline, defaultClearance) = resolveClearance(emptyMap())
        assertFalse(defaultInline)
        assertEquals(70.dp, defaultClearance)

        // Keeping MOVEMENT_PAD in row 5 (bottom row) keeps it reserving horizontal width.
        val (row5Inline, row5Clearance) = resolveClearance(
            mapOf(Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)),
        )
        assertFalse(row5Inline)
        assertEquals(70.dp, row5Clearance)

        // Moving MOVEMENT_PAD above row 5 enables inlineBottomRow and saves 54dp.
        val (movedPadInline, movedPadClearance) = resolveClearance(
            mapOf(
                Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0f, 4f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS),
                Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(1f, 4f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS),
            ),
        )
        assertTrue(movedPadInline)
        assertEquals(16.dp, movedPadClearance)
        assertEquals(54.dp, defaultClearance - movedPadClearance)

        // Verify each cluster individually zeroes its own bottom-row width when moved above row 5.
        val onlyPadMoved = resolveBottomRowClusterWidthsDp(
            movementPadWidthDp = padWidth,
            actionClusterWidthDp = actionWidth,
            occupancy = resolveWorldHudDefaultSlotOccupancy(
                mapOf(Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0f, 3f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)),
            ),
        )
        assertEquals(0.dp to actionWidth, onlyPadMoved)

        val onlyActionMoved = resolveBottomRowClusterWidthsDp(
            movementPadWidthDp = padWidth,
            actionClusterWidthDp = actionWidth,
            occupancy = resolveWorldHudDefaultSlotOccupancy(
                mapOf(Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(1f, 3f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)),
            ),
        )
        assertEquals(padWidth to 0.dp, onlyActionMoved)
    }

    @Test
    fun customTopEssentialsZeroesDefaultSlotHeightAndRemovesPhantomPerfLagGap() {
        val defaultOccupancy = resolveWorldHudDefaultSlotOccupancy(emptyMap())
        val customOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = mapOf(Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(0.5f, 0.2f)),
        )

        val defaultShowTop = defaultOccupancy.isTopEssentialsOccupyingDefaultSlot(true)
        val customShowTop = customOccupancy.isTopEssentialsOccupyingDefaultSlot(true)
        assertTrue(defaultShowTop)
        assertFalse(customShowTop)

        val defaultOffset = computePerfLagTopOffsetDp(
            showTopEssentialsBar = defaultShowTop,
            measuredTopEssentialsHeightDp = if (defaultShowTop) 56.dp else 0.dp,
            measuredTopEndHeightDp = 56.dp,
            viewportWidthDp = 844.dp,
            topStartEndPadding = 160.dp,
        )
        val customOffset = computePerfLagTopOffsetDp(
            showTopEssentialsBar = customShowTop,
            measuredTopEssentialsHeightDp = if (customShowTop) 56.dp else 0.dp,
            measuredTopEndHeightDp = 56.dp,
            viewportWidthDp = 844.dp,
            topStartEndPadding = 160.dp,
        )
        assertEquals(62.dp, defaultOffset)
        assertEquals(8.dp, customOffset)
        assertEquals(54.dp, defaultOffset - customOffset)
    }

    @Test
    fun collectSoundRadarHudObstaclesDeduplicatesCustomMacroStripAndDesktopCameraHudWhileKeepingTaskbarToggle() {
        val defaultMacroRect = HudRect(left = 300f, top = 520f, right = 540f, bottom = 576f)
        val customMacroRect = HudRect(left = 100f, top = 120f, right = 340f, bottom = 176f)
        val defaultDesktopPanelRect = HudRect(left = 740f, top = 340f, right = 1012f, bottom = 508f)
        val standaloneTaskbarRect = HudRect(left = 880f, top = 540f, right = 1012f, bottom = 594f)
        val customDesktopPanelRect = HudRect(left = 80f, top = 240f, right = 352f, bottom = 408f)

        // Case 1: Both MACRO_STRIP and DESKTOP_CAMERA_HUD are custom-placed with !hasDesktopTaskbar.
        val customObstaclesNoTaskbar = collectSoundRadarHudObstacles(
            viewportWidthDp = 1024f,
            viewportHeightDp = 600f,
            resolved2dClusterPlacements = mapOf(
                Hud2dClusterId.MACRO_STRIP to WorldHudSlotLayout.Hud2dResolvedClusterPlacement(
                    clusterId = Hud2dClusterId.MACRO_STRIP,
                    bounds = customMacroRect,
                    snappedPosition = Hud2dClusterPosition(0.1f, 0.2f),
                    isCustom = true,
                ),
                Hud2dClusterId.DESKTOP_CAMERA_HUD to WorldHudSlotLayout.Hud2dResolvedClusterPlacement(
                    clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                    bounds = customDesktopPanelRect,
                    snappedPosition = Hud2dClusterPosition(0.1f, 0.4f),
                    isCustom = true,
                ),
            ),
            macroStripBounds = defaultMacroRect,
            desktopCameraHudObstacles = listOf(defaultDesktopPanelRect, standaloneTaskbarRect),
            desktopTaskbarToggleObstacles = listOf(standaloneTaskbarRect),
        )
        assertFalse("Default MACRO_STRIP rect must not be emitted when custom-placed", defaultMacroRect in customObstaclesNoTaskbar)
        assertFalse("Default DESKTOP_CAMERA_HUD panel rect must not be emitted when custom-placed", defaultDesktopPanelRect in customObstaclesNoTaskbar)
        assertTrue("Custom MACRO_STRIP rect must be emitted", customMacroRect in customObstaclesNoTaskbar)
        assertTrue("Custom DESKTOP_CAMERA_HUD rect must be emitted", customDesktopPanelRect in customObstaclesNoTaskbar)
        assertTrue("Standalone desktop taskbar toggle must remain protected when !hasDesktopTaskbar", standaloneTaskbarRect in customObstaclesNoTaskbar)
        assertEquals(1, customObstaclesNoTaskbar.count { it == standaloneTaskbarRect })
        assertEquals(3, customObstaclesNoTaskbar.size)

        // Case 2: DESKTOP_CAMERA_HUD custom-placed with hasDesktopTaskbar = true (no standalone toggle).
        val customObstaclesWithTaskbar = collectSoundRadarHudObstacles(
            viewportWidthDp = 1024f,
            viewportHeightDp = 600f,
            resolved2dClusterPlacements = mapOf(
                Hud2dClusterId.DESKTOP_CAMERA_HUD to WorldHudSlotLayout.Hud2dResolvedClusterPlacement(
                    clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                    bounds = customDesktopPanelRect,
                    snappedPosition = Hud2dClusterPosition(0.1f, 0.4f),
                    isCustom = true,
                ),
            ),
            desktopCameraHudObstacles = listOf(defaultDesktopPanelRect),
            desktopTaskbarToggleObstacles = emptyList(),
        )
        assertFalse(defaultDesktopPanelRect in customObstaclesWithTaskbar)
        assertEquals(listOf(customDesktopPanelRect), customObstaclesWithTaskbar)

        // Case 3: Default slots with !hasDesktopTaskbar emit each rect once without duplicating taskbar toggle.
        val defaultObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 1024f,
            viewportHeightDp = 600f,
            resolved2dClusterPlacements = emptyMap(),
            macroStripBounds = defaultMacroRect,
            desktopCameraHudObstacles = listOf(defaultDesktopPanelRect, standaloneTaskbarRect),
            desktopTaskbarToggleObstacles = listOf(standaloneTaskbarRect),
        )
        assertEquals(1, defaultObstacles.count { it == defaultMacroRect })
        assertEquals(1, defaultObstacles.count { it == defaultDesktopPanelRect })
        assertEquals(1, defaultObstacles.count { it == standaloneTaskbarRect })
        assertEquals(3, defaultObstacles.size)
    }

    @Test
    fun collectSoundRadarHudObstaclesProtectsSecondaryLiftedAndOneHandedOverlays() {
        val widthDp = 411f
        val heightDp = 891f
        val hudTopClearance = 66f
        val baseBottomClearance = 74f
        val padStart = 8f
        val overlayW = widthDp - 16f
        val overlayH = heightDp - hudTopClearance - baseBottomClearance
        val captionsBottomLayout = VoiceCaptionsBottomLayout(
            bottomPaddingDp = baseBottomClearance.dp,
            maxWidthDp = 395.dp,
            startPaddingDp = 8.dp,
            endPaddingDp = 8.dp,
        )

        // 1. Default-slot HOP_ITINERARY (measured and frame-0 fallback) clears center ring.
        val hopLayout = TopBannerSlotLayout(
            startPaddingDp = 12.dp,
            endPaddingDp = 12.dp,
            maxWidthDp = 387.dp,
            leadingClearedHorizontally = false,
        )
        val hopObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            hopItineraryVisible = true,
            hopItinerarySizeDp = 320f to 48f,
            hudTopClearanceDp = hudTopClearance,
            topBannerLayout = hopLayout,
        )
        assertEquals(1, hopObstacles.size)
        val hopRect = hopObstacles.single()
        val hopRadarLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = overlayH,
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = hopObstacles,
        )
        assertTrue(hopRadarLayout.ringTopInsetDp > 0f)
        val hopRing = hopRadarLayout.ringBoundsLocal!!
        assertFalse(
            HudRect(
                left = hopRing.left + padStart,
                top = hopRing.top + hudTopClearance,
                right = hopRing.right + padStart,
                bottom = hopRing.bottom + hudTopClearance,
            ).overlaps(hopRect),
        )

        // 2. Lifted inlineSubViewBounds well above overlayBottom - 8dp shrinks ringBottomInsetDp.
        val liftedInlineRect = HudRect(left = 24f, top = 601f, right = 387f, bottom = 657f)
        val inlineObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            inlineSubViewBounds = liftedInlineRect,
        )
        assertTrue(liftedInlineRect in inlineObstacles)
        val inlineRadarLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = overlayH,
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = inlineObstacles,
        )
        assertTrue(inlineRadarLayout.ringBottomInsetDp > 0f)
        val inlineRing = inlineRadarLayout.ringBoundsLocal!!
        assertFalse(
            HudRect(
                left = inlineRing.left + padStart,
                top = inlineRing.top + hudTopClearance,
                right = inlineRing.right + padStart,
                bottom = inlineRing.bottom + hudTopClearance,
            ).overlaps(liftedInlineRect),
        )

        // 3. Frame-0 and dragged VOICE_CAPTIONS shrink ringBottomInsetDp; unoffset cleared captions clip cleanly.
        val frameZeroCaptions = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            voiceCaptionsVisible = true,
            voiceCaptionsSizeDp = 0f to 0f,
            voiceCaptionsBottomLayout = captionsBottomLayout,
        )
        assertEquals(1, frameZeroCaptions.size)
        val frameZeroLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = overlayH,
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = frameZeroCaptions,
        )
        assertTrue(frameZeroLayout.ringBottomInsetDp > 0f)

        val draggedCaptions = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            voiceCaptionsVisible = true,
            voiceCaptionsSizeDp = 360f to 80f,
            voiceCaptionsOffsetYDp = -120f,
            voiceCaptionsBottomLayout = captionsBottomLayout,
        )
        assertEquals(1, draggedCaptions.size)
        val draggedLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = overlayH,
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = draggedCaptions,
        )
        assertTrue(draggedLayout.ringBottomInsetDp > 0f)
        val draggedRing = draggedLayout.ringBoundsLocal!!
        assertFalse(
            HudRect(
                left = draggedRing.left + padStart,
                top = draggedRing.top + hudTopClearance,
                right = draggedRing.right + padStart,
                bottom = draggedRing.bottom + hudTopClearance,
            ).overlaps(draggedCaptions.single()),
        )

        val unoffsetCaptions = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            voiceCaptionsVisible = true,
            voiceCaptionsSizeDp = 360f to 80f,
            voiceCaptionsOffsetYDp = 0f,
            voiceCaptionsBottomLayout = captionsBottomLayout,
        )
        val clearedLayout = computeSoundRadarObstacleAwareLayout(
            overlayWidthDp = overlayW,
            overlayHeightDp = heightDp - hudTopClearance - (baseBottomClearance + 80f + HUD_SLOT_VERTICAL_GUTTER.value),
            overlayOriginXdp = padStart,
            overlayOriginYdp = hudTopClearance,
            showRadarRing = true,
            obstacleRects = unoffsetCaptions,
        )
        assertEquals(0f, clearedLayout.ringBottomInsetDp, 0.01f)

        // 4. One-handed mode collects MINIMAP, PERF_LAG, and active VOICE_CAPTIONS.
        val oneHanded = WorldHudSlotLayout.solveOneHandedSlots(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            layoutSettings = HudOverlayLayoutSettings(oneHandedMode = OneHandedHudMode.RIGHT_THUMB),
        )!!
        val minimapRect = HudRect(left = 261f, top = 74f, right = 401f, bottom = 214f)
        val expectedPerfLag = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.PERF_LAG,
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            clusterWidthDp = 156f,
            clusterHeightDp = 64f,
            perfLagTopOffsetDp = 8f,
            perfLagEndPaddingDp = 8f,
        )
        val oneHandedObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
            minimapBounds = minimapRect,
            perfLagVisible = true,
            perfLagSizeDp = 156f to 64f,
            perfLagTopOffsetDp = 8f,
            perfLagEndPaddingDp = 8f,
            oneHandedGeometry = oneHanded,
            voiceCaptionsVisible = true,
            voiceCaptionsSizeDp = 340f to 72f,
            voiceCaptionsOffsetYDp = -96f,
            voiceCaptionsBottomLayout = captionsBottomLayout,
        )
        assertTrue(minimapRect in oneHandedObstacles)
        assertTrue(expectedPerfLag in oneHandedObstacles)
        assertTrue(oneHanded.utilityRailBounds in oneHandedObstacles)
        assertTrue(oneHandedObstacles.any { it.height == 72f && it.top < heightDp - 160f })
    }
}
