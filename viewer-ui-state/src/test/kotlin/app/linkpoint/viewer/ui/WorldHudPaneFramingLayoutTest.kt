package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests verifying pane-aware World HUD framing bounds for
 * [computeWorldSideToolbarDockRailBounds], [computeDesktopCameraTaskbarToggleEndPaddingDp], and
 * [computeChatBarMaxWidthDp] across `FLAT`, `BOOK`, and `TABLETOP` postures.
 */
class WorldHudPaneFramingLayoutTest {

    @Test
    fun sideToolbarDockRailBoundsPreserveFlatLayoutVerbatim() {
        val bounds = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            paneWidthDp = 1024.dp,
            paneHeightDp = 768.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = 96.dp,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 360.dp,
        )

        assertEquals(608.dp, bounds.maxRailHeightDp)
        assertEquals((1024f * 0.34f).dp, bounds.maxRailWidthDp)
        assertEquals(96.dp, bounds.bottomPaddingDp)
        assertEquals(360.dp, bounds.rightEndPaddingDp)
    }

    @Test
    fun sideToolbarDockRailBoundsOmitLowerPaneBottomClearanceInTabletopPosture() {
        val paneHeight = 440.dp
        val topClearance = 68.dp
        val lowerPaneBottomClearance = 124.dp

        val bounds = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
            paneWidthDp = 720.dp,
            paneHeightDp = paneHeight,
            isConstrained = true,
            postureKind = DevicePostureKind.TABLETOP,
            topClearanceDp = topClearance,
            bottomClearanceDp = lowerPaneBottomClearance,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
        )

        assertEquals(HUD_SLOT_VERTICAL_GUTTER, bounds.bottomPaddingDp)
        assertEquals(paneHeight - topClearance - HUD_SLOT_VERTICAL_GUTTER, bounds.maxRailHeightDp)
        assertTrue(
            "Tabletop upper-pane rail height (${bounds.maxRailHeightDp}) must exceed height crushed by lower-pane bottomClearance",
            bounds.maxRailHeightDp > paneHeight - topClearance - lowerPaneBottomClearance,
        )
        assertEquals((720f * 0.34f).dp, bounds.maxRailWidthDp)
        assertEquals(12.dp, bounds.rightEndPaddingDp)
    }

    @Test
    fun sideToolbarDockRailBoundsScaleMaxWidthFromActivePaneInBookPosture() {
        val bookCases = listOf(
            Triple(600.dp, 288.dp, 900.dp),
            Triple(760.dp, 368.dp, 900.dp),
            Triple(840.dp, 408.dp, 768.dp),
        )
        for ((viewportWidth, paneWidth, paneHeight) in bookCases) {
            val bounds = computeWorldSideToolbarDockRailBounds(
                viewportWidthDp = viewportWidth,
                viewportHeightDp = paneHeight,
                paneWidthDp = paneWidth,
                paneHeightDp = paneHeight,
                isConstrained = true,
                postureKind = DevicePostureKind.BOOK,
                topClearanceDp = 64.dp,
                bottomClearanceDp = 88.dp,
                edgePaddingDp = 12.dp,
                trailingDrawerClearanceDp = 360.dp,
            )

            assertEquals((paneWidth.value * 0.34f).dp, bounds.maxRailWidthDp)
            assertTrue(
                "Book rail width (${bounds.maxRailWidthDp}) must stay within 34% of active pane width ($paneWidth)",
                bounds.maxRailWidthDp <= (paneWidth.value * 0.34f + 0.01f).dp,
            )
            assertEquals(paneHeight - 64.dp - 88.dp, bounds.maxRailHeightDp)
            assertEquals(88.dp, bounds.bottomPaddingDp)
            assertEquals(12.dp, bounds.rightEndPaddingDp)
        }
    }

    @Test
    fun sideToolbarDockRailBoundsEnforceMinTouchTargetFloor() {
        val bounds = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 320.dp,
            viewportHeightDp = 320.dp,
            paneWidthDp = 100.dp,
            paneHeightDp = 90.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.BOOK,
            topClearanceDp = 64.dp,
            bottomClearanceDp = 64.dp,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
        )

        assertEquals(HUD_MIN_TOUCH_TARGET, bounds.maxRailHeightDp)
        assertEquals(HUD_MIN_TOUCH_TARGET, bounds.maxRailWidthDp)
    }

    @Test
    fun desktopCameraTaskbarToggleEndPaddingIgnoresTrailingDrawerInBookPostureOnly() {
        val bookEnd = computeDesktopCameraTaskbarToggleEndPaddingDp(
            placementEndPaddingDp = 360.dp,
            extraHorizontalInsetDp = 6.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.BOOK,
        )
        assertEquals(HUD_BOTTOM_CLUSTER_EDGE_PADDING + 6.dp, bookEnd)

        val flatEnd = computeDesktopCameraTaskbarToggleEndPaddingDp(
            placementEndPaddingDp = 360.dp,
            extraHorizontalInsetDp = 6.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
        )
        assertEquals(360.dp, flatEnd)

        val tabletopEnd = computeDesktopCameraTaskbarToggleEndPaddingDp(
            placementEndPaddingDp = 360.dp,
            extraHorizontalInsetDp = 6.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.TABLETOP,
        )
        assertEquals(360.dp, tabletopEnd)
    }

    @Test
    fun computeChatBarMaxWidthReservesTaskbarToggleClearanceInConstrainedBookPane() {
        val viewportWidth = 840.dp
        val viewportHeight = 768.dp
        val trailingBookPaneWidth = 408.dp

        val chatWidthWithToggle = computeChatBarMaxWidthDp(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hasDesktopTaskbar = false,
            safePaneWidthDp = trailingBookPaneWidth,
        )
        val chatWidthWithoutToggle = computeChatBarMaxWidthDp(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hasDesktopTaskbar = true,
            safePaneWidthDp = trailingBookPaneWidth,
        )

        val toggleLeftInPane = trailingBookPaneWidth - HUD_BOTTOM_CLUSTER_EDGE_PADDING - DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH
        val centeredChatRightInPane = trailingBookPaneWidth / 2f + chatWidthWithToggle / 2f

        assertTrue(
            "Centered CHAT_BAR right edge ($centeredChatRightInPane) must clear DesktopCameraHudTaskbarToggle left edge ($toggleLeftInPane) by at least $HUD_SLOT_HORIZONTAL_GUTTER",
            centeredChatRightInPane + HUD_SLOT_HORIZONTAL_GUTTER <= toggleLeftInPane + 0.01.dp,
        )
        assertTrue(
            "Constrained book pane with mounted toggle ($chatWidthWithToggle) must be narrower than when desktop taskbar hides toggle ($chatWidthWithoutToggle)",
            chatWidthWithToggle < chatWidthWithoutToggle,
        )

        // Sub-desktop book foldables (< 840dp) do not mount DesktopCameraHudTaskbarToggle, so no toggle reserve is deducted.
        val subDesktopBookWidth = computeChatBarMaxWidthDp(
            viewportWidthDp = 760.dp,
            viewportHeightDp = 900.dp,
            hasDesktopTaskbar = false,
            safePaneWidthDp = 368.dp,
        )
        assertEquals(368.dp - 16.dp, subDesktopBookWidth)

        // Flat desktop viewport behavior remains unchanged.
        val flatDesktopWidth = computeChatBarMaxWidthDp(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            hasDesktopTaskbar = false,
        )
        assertEquals(560.dp, flatDesktopWidth)
    }

    @Test
    fun shouldShowWorldSideToolbarDockRailsSuppressesOnOverlaysArAndModes() {
        assertTrue(
            "Side toolbar rails must remain visible when no suppression state is active",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            "zenMode must suppress side toolbar rails",
            shouldShowWorldSideToolbarDockRails(
                zenMode = true,
                hasSelectedPick = false,
                isOneHandedActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            "hasSelectedPick must suppress side toolbar rails",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = true,
                isOneHandedActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            "isOneHandedActive must suppress side toolbar rails",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = true,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            "hud2dEditLayoutMode must suppress side toolbar rails",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                hud2dEditLayoutMode = true,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            "showArPassthroughHud must suppress side toolbar rails",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = true,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            "anyOverlayOpen must suppress side toolbar rails",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                anyOverlayOpen = true,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            "dockedViewportHostActive must suppress side toolbar rails",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = true,
            ),
        )
    }

    @Test
    fun sideToolbarDockRailBoundsReserveImeClearanceAndClampFloorOn640x360Landscape() {
        val baseBottomClearance = computeWorldSideToolbarDockRailBottomClearanceDp(
            hudBottomClearanceDp = 88.dp,
            extraHudPadBottomDp = 12.dp,
            unconsumedHudImeBottomInsetDp = 0.dp,
        )
        assertEquals(88.dp, baseBottomClearance)

        val imeBottomClearance = computeWorldSideToolbarDockRailBottomClearanceDp(
            hudBottomClearanceDp = 88.dp,
            extraHudPadBottomDp = 12.dp,
            unconsumedHudImeBottomInsetDp = 140.dp,
        )
        assertEquals(228.dp, imeBottomClearance)

        val baselineBounds = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            paneWidthDp = 640.dp,
            paneHeightDp = 360.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = baseBottomClearance,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
        )
        assertEquals(208.dp, baselineBounds.maxRailHeightDp)
        assertEquals(88.dp, baselineBounds.bottomPaddingDp)

        val imeBounds = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            paneWidthDp = 640.dp,
            paneHeightDp = 360.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = imeBottomClearance,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
        )
        assertEquals(68.dp, imeBounds.maxRailHeightDp)
        assertEquals(228.dp, imeBounds.bottomPaddingDp)
        assertTrue(
            "IME clearance must shrink maxRailHeightDp (${imeBounds.maxRailHeightDp}) below baseline (${baselineBounds.maxRailHeightDp})",
            imeBounds.maxRailHeightDp < baselineBounds.maxRailHeightDp,
        )

        // When top + bottom + IME clearance reaches or exceeds 312.dp on 360.dp landscape, height clamps to 48.dp.
        val crampedImeClearance = computeWorldSideToolbarDockRailBottomClearanceDp(
            hudBottomClearanceDp = 88.dp,
            extraHudPadBottomDp = 0.dp,
            unconsumedHudImeBottomInsetDp = 180.dp,
        )
        val clampedBounds = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            paneWidthDp = 640.dp,
            paneHeightDp = 360.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = crampedImeClearance,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
        )
        assertEquals(HUD_MIN_TOUCH_TARGET, clampedBounds.maxRailHeightDp)
        assertEquals(268.dp, clampedBounds.bottomPaddingDp)

        // TABLETOP upper-pane rails still ignore lower-pane IME bottomClearanceDp.
        val tabletopBounds = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
            paneWidthDp = 720.dp,
            paneHeightDp = 440.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.TABLETOP,
            topClearanceDp = 64.dp,
            bottomClearanceDp = crampedImeClearance,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
        )
        assertEquals(HUD_SLOT_VERTICAL_GUTTER, tabletopBounds.bottomPaddingDp)
        assertEquals(440.dp - 64.dp - HUD_SLOT_VERTICAL_GUTTER, tabletopBounds.maxRailHeightDp)
    }

    @Test
    fun sideToolbarDockRailBoundsApplyExtraEndClearanceInFlatAndBookPostures() {
        val flatWithExtra = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            paneWidthDp = 1280.dp,
            paneHeightDp = 800.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = 88.dp,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
            extraEndClearanceDp = 112.dp,
        )
        assertEquals(112.dp, flatWithExtra.rightEndPaddingDp)

        // When a docked trailing drawer reserves more space than the collapsed split chip, keep the larger clearance.
        val flatWithLargerDrawer = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            paneWidthDp = 1280.dp,
            paneHeightDp = 800.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = 88.dp,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 360.dp,
            extraEndClearanceDp = 112.dp,
        )
        assertEquals(360.dp, flatWithLargerDrawer.rightEndPaddingDp)

        // Negative extraEndClearanceDp is clamped to 0.dp and falls back to edgePaddingDp.
        val flatWithNegativeExtra = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            paneWidthDp = 1280.dp,
            paneHeightDp = 800.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = 88.dp,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
            extraEndClearanceDp = (-20).dp,
        )
        assertEquals(12.dp, flatWithNegativeExtra.rightEndPaddingDp)

        // In BOOK posture, trailingDrawerClearanceDp is still ignored while extraEndClearanceDp shifts the rail inside the trailing pane.
        val bookWithExtra = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 768.dp,
            paneWidthDp = 408.dp,
            paneHeightDp = 768.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.BOOK,
            topClearanceDp = 64.dp,
            bottomClearanceDp = 88.dp,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 360.dp,
            extraEndClearanceDp = 112.dp,
        )
        assertEquals(112.dp, bookWithExtra.rightEndPaddingDp)
        assertEquals((408f * 0.34f).dp, bookWithExtra.maxRailWidthDp)
        assertTrue(bookWithExtra.rightEndPaddingDp + bookWithExtra.maxRailWidthDp <= 408.dp)

        // In a narrow BOOK pane, clamp rightEndPaddingDp so the rail never crosses the hinge and keeps >= HUD_MIN_TOUCH_TARGET width.
        val narrowBookBounds = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 320.dp,
            viewportHeightDp = 768.dp,
            paneWidthDp = 140.dp,
            paneHeightDp = 768.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.BOOK,
            topClearanceDp = 64.dp,
            bottomClearanceDp = 88.dp,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 360.dp,
            extraEndClearanceDp = 120.dp,
        )
        assertEquals(140.dp - HUD_MIN_TOUCH_TARGET, narrowBookBounds.rightEndPaddingDp)
        assertEquals(HUD_MIN_TOUCH_TARGET, narrowBookBounds.maxRailWidthDp)
        assertTrue(narrowBookBounds.rightEndPaddingDp + narrowBookBounds.maxRailWidthDp <= 140.dp)
    }

    @Test
    fun sideToolbarScaledMetricsPreserve48dpTouchFloorAndCompactLabelsWhenNarrow() {
        val compact = computeWorldSideToolbarScaledMetrics(
            displayMode = HudToolbarDisplayMode.ICONS_ONLY,
            sideToolbarScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            maxRailWidthDp = 120.dp,
        )
        assertTrue(
            "Scaled chip height (${compact.chipMinHeightDp}) must never fall below $HUD_MIN_TOUCH_TARGET",
            compact.chipMinHeightDp >= HUD_MIN_TOUCH_TARGET,
        )
        assertEquals(HudToolbarDisplayMode.ICONS_ONLY, compact.effectiveDisplayMode)

        val large = computeWorldSideToolbarScaledMetrics(
            displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
            sideToolbarScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            maxRailWidthDp = 240.dp,
        )
        assertTrue("Larger scale increases chip height", large.chipMinHeightDp > compact.chipMinHeightDp)
        assertTrue("Larger scale increases spacing", large.itemSpacingDp > compact.itemSpacingDp)
        assertTrue("Larger scale increases effective width cap", large.effectiveMaxWidthDp > compact.effectiveMaxWidthDp)
        assertEquals(HudToolbarDisplayMode.ICONS_AND_LABELS, large.effectiveDisplayMode)

        val narrow = computeWorldSideToolbarScaledMetrics(
            displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
            sideToolbarScale = 1.0f,
            maxRailWidthDp = HUD_SIDE_TOOLBAR_LABELS_MIN_WIDTH - 4.dp,
        )
        assertEquals(
            "Narrow rail cap must compact ICONS_AND_LABELS to ICONS_ONLY",
            HudToolbarDisplayMode.ICONS_ONLY,
            narrow.effectiveDisplayMode,
        )
        assertTrue(narrow.effectiveMaxWidthDp >= HUD_MIN_TOUCH_TARGET)
    }

    @Test
    fun sideToolbarEdgeBandReservesProvideDeterministicFallbackAndHonorMeasuredBounds() {
        val hidden = resolveWorldSideToolbarEdgeBandReserves(
            visible = false,
            viewportWidthDp = 390.dp,
            viewportHeightDp = 844.dp,
            leftButtonCount = 3,
            rightButtonCount = 3,
        )
        assertNull(hidden.leftRailBounds)
        assertNull(hidden.rightRailBounds)
        assertEquals(0.dp, hidden.leftReservedWidthDp)
        assertEquals(0.dp, hidden.rightReservedWidthDp)
        assertTrue(hidden.activeRailObstacleRects.isEmpty())

        val frame1Fallback = resolveWorldSideToolbarEdgeBandReserves(
            visible = true,
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            leftButtonCount = 3,
            rightButtonCount = 2,
            leftDisplayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
            rightDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            measuredLeftWidthDp = 0.dp,
            measuredLeftHeightDp = 0.dp,
            measuredRightWidthDp = 0.dp,
            measuredRightHeightDp = 0.dp,
        )
        val fallbackLeft = frame1Fallback.leftRailBounds
        val fallbackRight = frame1Fallback.rightRailBounds
        assertNotNull("Frame-1 fallback must reserve active left rail", fallbackLeft)
        assertNotNull("Frame-1 fallback must reserve active right rail", fallbackRight)
        assertEquals(2, frame1Fallback.activeRailObstacleRects.size)
        assertTrue(frame1Fallback.leftReservedWidthDp > HUD_MIN_TOUCH_TARGET)
        assertTrue(frame1Fallback.rightReservedWidthDp > HUD_MIN_TOUCH_TARGET)

        val measured = resolveWorldSideToolbarEdgeBandReserves(
            visible = true,
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            leftButtonCount = 3,
            rightButtonCount = 2,
            leftDisplayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
            rightDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            measuredLeftWidthDp = 132.dp,
            measuredLeftHeightDp = 160.dp,
            measuredRightWidthDp = 52.dp,
            measuredRightHeightDp = 104.dp,
        )
        val measuredLeft = requireNotNull(measured.leftRailBounds)
        val measuredRight = requireNotNull(measured.rightRailBounds)
        assertEquals(132f, measuredLeft.width, 0.01f)
        assertEquals(160f, measuredLeft.height, 0.01f)
        assertEquals(52f, measuredRight.width, 0.01f)
        assertEquals(104f, measuredRight.height, 0.01f)
    }

    @Test
    fun activeSideToolbarRailsHaveZeroOverlapWithCoreHudAndSoundRadarAcrossViewports() {
        val viewports = listOf(
            360.dp to 780.dp,
            390.dp to 844.dp,
            844.dp to 390.dp,
            1024.dp to 768.dp,
        )
        val modes = listOf(
            HudToolbarDisplayMode.ICONS_ONLY,
            HudToolbarDisplayMode.ICONS_AND_LABELS,
        )
        val scales = listOf(
            HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
            HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
        )

        for ((vpW, vpH) in viewports) {
            val isLandscape = vpW > vpH
            for (mode in modes) {
                for (scale in scales) {
                    val reserves = resolveWorldSideToolbarEdgeBandReserves(
                        visible = true,
                        viewportWidthDp = vpW,
                        viewportHeightDp = vpH,
                        leftButtonCount = 3,
                        rightButtonCount = 3,
                        leftDisplayMode = mode,
                        rightDisplayMode = mode,
                        sideToolbarScale = scale,
                        topClearanceDp = 64.dp,
                        bottomClearanceDp = 88.dp,
                        edgePaddingDp = 8.dp,
                    )
                    val leftRail = requireNotNull(reserves.leftRailBounds)
                    val rightRail = requireNotNull(reserves.rightRailBounds)
                    assertFalse(
                        "Left and right rails must not overlap each other at ${vpW}x$vpH mode=$mode scale=$scale",
                        leftRail.overlaps(rightRail),
                    )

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
                    val solved = WorldHudSlotLayout.solve2dClusterLayout(
                        viewportWidthDp = vpW.value,
                        viewportHeightDp = vpH.value,
                        clusters = clusters,
                        layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(sideToolbarScale = scale),
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        fixedObstacles = reserves.activeRailObstacleRects,
                        sideToolbarStartClearanceDp = reserves.leftReservedWidthDp.value,
                        sideToolbarEndClearanceDp = reserves.rightReservedWidthDp.value,
                    )
                    for ((clusterId, placement) in solved) {
                        val rect = placement.bounds
                        assertFalse(
                            "$clusterId ($rect) must not overlap left rail ($leftRail) at ${vpW}x$vpH mode=$mode scale=$scale",
                            rect.overlaps(leftRail),
                        )
                        assertFalse(
                            "$clusterId ($rect) must not overlap right rail ($rightRail) at ${vpW}x$vpH mode=$mode scale=$scale",
                            rect.overlaps(rightRail),
                        )
                    }

                    // Minimap default bounds and banner clearance must clear active rails.
                    val minimapClearance = computeMinimapAndBannerClearance(
                        viewportWidthDp = vpW,
                        viewportMaxHeightDp = vpH,
                        hudTopClearance = 64.dp,
                        hudBottomClearance = 88.dp,
                        measuredBannerHeight = 0.dp,
                        isCompactPhone = vpW < 600.dp,
                        bannerActive = false,
                        camFlyOnTrailingEdge = true,
                        measuredActionClusterHeight = 0.dp,
                        measuredMovementPadHeight = 0.dp,
                        isNarrowActionStack = vpW < 600.dp,
                        useDpad = false,
                        autoHideWhenIdle = false,
                        movementPadRevealed = true,
                        joystickDiameterDp = 96.dp,
                        zenMode = false,
                        imeVisible = false,
                        minimapScale = 1.0f,
                        extraHorizontalInsetDp = 0.dp,
                        minimapVisible = true,
                        minimapPanned = false,
                        anyBottomSheetExpanded = false,
                        trailingDrawerClearance = 0.dp,
                        sideToolbarStartClearanceDp = reserves.leftReservedWidthDp,
                        sideToolbarEndClearanceDp = reserves.rightReservedWidthDp,
                    )
                    val minimapBounds = computeDefaultMinimapBounds(
                        viewportWidthDp = vpW,
                        viewportHeightDp = vpH,
                        minimapTopClearance = minimapClearance.minimapTopClearance,
                        minimapBudget = minimapClearance.minimapBudget,
                        extraHorizontalInsetDp = 0.dp,
                        sideToolbarEndClearanceDp = reserves.rightReservedWidthDp,
                    )
                    assertFalse(
                        "Default minimap ($minimapBounds) must not overlap right rail ($rightRail) at ${vpW}x$vpH",
                        minimapBounds.overlaps(rightRail),
                    )

                    // Desktop Camera HUD placement must clear active rails when desktop viewport is active.
                    if (vpW >= 840.dp && vpH >= 480.dp) {
                        val desktopCam = computeDesktopCameraHudPlacement(
                            viewportWidthDp = vpW,
                            viewportHeightDp = vpH,
                            hudTopClearance = 64.dp,
                            hudBottomClearance = 88.dp,
                            extraHorizontalInsetDp = 0.dp,
                            trailingDrawerClearance = 0.dp,
                            sideToolbarStartClearanceDp = reserves.leftReservedWidthDp,
                            sideToolbarEndClearanceDp = reserves.rightReservedWidthDp,
                        )
                        val camRight = vpW.value - desktopCam.panelEndPaddingDp.value
                        val camLeft = camRight - DESKTOP_CAMERA_HUD_WIDTH.value.coerceAtMost(desktopCam.maxPanelWidthDp.value)
                        val camBottom = vpH.value - desktopCam.panelBottomPaddingDp.value
                        val camTop = camBottom - DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT.value
                        val camRect = HudRect(camLeft, camTop, camRight, camBottom)
                        assertFalse(
                            "Desktop Camera HUD ($camRect) must not overlap right rail ($rightRail) at ${vpW}x$vpH",
                            camRect.overlaps(rightRail),
                        )
                        assertFalse(
                            "Desktop Camera HUD ($camRect) must not overlap left rail ($leftRail) at ${vpW}x$vpH",
                            camRect.overlaps(leftRail),
                        )
                    }

                    // Centered chat bar width must fit between active left and right rails.
                    val availableCenterSpan = (vpW - reserves.leftReservedWidthDp - reserves.rightReservedWidthDp)
                        .coerceAtLeast(0.dp)
                    if (!isLandscape || availableCenterSpan >= 160.dp) {
                        assertTrue(
                            "Chat bar max width ($chatMaxW) must fit within center span ($availableCenterSpan) at ${vpW}x$vpH",
                            chatMaxW <= availableCenterSpan + 0.01.dp,
                        )
                    }

                    // Sound Radar obstacles must include both active side rail rects.
                    val radarObstacles = collectSoundRadarHudObstacles(
                        viewportWidthDp = vpW.value,
                        viewportHeightDp = vpH.value,
                        minimapTopClearanceDp = 64f,
                        hudBottomClearanceDp = 88f,
                        sideToolbarRailObstacles = reserves.activeRailObstacleRects,
                        sideToolbarStartClearanceDp = reserves.leftReservedWidthDp.value,
                        sideToolbarEndClearanceDp = reserves.rightReservedWidthDp.value,
                    )
                    assertTrue(
                        "Sound Radar obstacles must include active left rail rect",
                        radarObstacles.any { it == leftRail },
                    )
                    assertTrue(
                        "Sound Radar obstacles must include active right rail rect",
                        radarObstacles.any { it == rightRail },
                    )
                }
            }
        }
    }

    @Test
    fun shouldReserveWorldSideToolbarEdgeBandsPersistsInEditModeWhilePreservingAllOtherSuppressions() {
        assertTrue(
            "Edge-band reserves must stay active when no suppression is active",
            shouldReserveWorldSideToolbarEdgeBands(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        // Interactive rail rendering stays hidden in hud2dEditLayoutMode while reserves persist.
        assertFalse(
            "Interactive rails must remain hidden during hud2dEditLayoutMode",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                hud2dEditLayoutMode = true,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            shouldReserveWorldSideToolbarEdgeBands(
                zenMode = true,
                hasSelectedPick = false,
                isOneHandedActive = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            shouldReserveWorldSideToolbarEdgeBands(
                zenMode = false,
                hasSelectedPick = true,
                isOneHandedActive = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            shouldReserveWorldSideToolbarEdgeBands(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = true,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            shouldReserveWorldSideToolbarEdgeBands(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                showArPassthroughHud = true,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            shouldReserveWorldSideToolbarEdgeBands(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                showArPassthroughHud = false,
                anyOverlayOpen = true,
                dockedViewportHostActive = false,
            ),
        )
        assertFalse(
            shouldReserveWorldSideToolbarEdgeBands(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                showArPassthroughHud = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = true,
            ),
        )
    }

    @Test
    fun editModeToLiveExitHasZeroHorizontalClusterDriftAcrossViewportsScalesAndFoldables() {
        val viewports = listOf(
            360.dp to 800.dp,
            412.dp to 915.dp,
            844.dp to 390.dp,
            1280.dp to 800.dp,
        )
        val railConfigs = listOf(
            Triple("left-only", 3, 0),
            Triple("right-only", 0, 3),
            Triple("dual-rail", 3, 3),
        )
        val scales = listOf(1.0f, 1.40f)

        for ((vpW, vpH) in viewports) {
            val postureCases = buildList {
                add("FLAT" to WorldHudFoldableSafePaneMetrics.unconstrained(vpW, vpH))
                if (vpW >= 840.dp) {
                    val halfW = ((vpW - 24.dp) * 0.5f)
                    add(
                        "BOOK" to WorldHudFoldableSafePaneMetrics(
                            topSafePanePx = ModalSafePanePx(
                                leftPx = 0f,
                                topPx = 0f,
                                widthPx = halfW.value,
                                heightPx = vpH.value,
                                isConstrained = true,
                                postureKind = DevicePostureKind.BOOK,
                            ),
                            bottomSafePanePx = ModalSafePanePx(
                                leftPx = (halfW + 24.dp).value,
                                topPx = 0f,
                                widthPx = halfW.value,
                                heightPx = vpH.value,
                                isConstrained = true,
                                postureKind = DevicePostureKind.BOOK,
                            ),
                            topPaneWidthDp = halfW,
                            topPaneHeightDp = vpH,
                            bottomPaneWidthDp = halfW,
                            bottomPaneHeightDp = vpH,
                            bottomPaneTopDp = 0.dp,
                        ),
                    )
                }
                if (vpH >= 780.dp) {
                    val halfH = ((vpH - 20.dp) * 0.5f)
                    add(
                        "TABLETOP" to WorldHudFoldableSafePaneMetrics(
                            topSafePanePx = ModalSafePanePx(
                                leftPx = 0f,
                                topPx = 0f,
                                widthPx = vpW.value,
                                heightPx = halfH.value,
                                isConstrained = true,
                                postureKind = DevicePostureKind.TABLETOP,
                            ),
                            bottomSafePanePx = ModalSafePanePx(
                                leftPx = 0f,
                                topPx = (halfH + 20.dp).value,
                                widthPx = vpW.value,
                                heightPx = halfH.value,
                                isConstrained = true,
                                postureKind = DevicePostureKind.TABLETOP,
                            ),
                            topPaneWidthDp = vpW,
                            topPaneHeightDp = halfH,
                            bottomPaneWidthDp = vpW,
                            bottomPaneHeightDp = halfH,
                            bottomPaneTopDp = halfH + 20.dp,
                        ),
                    )
                }
            }

            for ((postureLabel, safePanes) in postureCases) {
                for ((railLabel, leftCount, rightCount) in railConfigs) {
                    for (scale in scales) {
                        val settings = HudOverlayLayoutSettings.DEFAULT.copy(sideToolbarScale = scale)
                        val editReserveVisible = shouldReserveWorldSideToolbarEdgeBands(
                            zenMode = false,
                            hasSelectedPick = false,
                            isOneHandedActive = false,
                            showArPassthroughHud = false,
                            anyOverlayOpen = false,
                            dockedViewportHostActive = false,
                        )
                        val liveReserveVisible = shouldShowWorldSideToolbarDockRails(
                            zenMode = false,
                            hasSelectedPick = false,
                            isOneHandedActive = false,
                            hud2dEditLayoutMode = false,
                            showArPassthroughHud = false,
                            anyOverlayOpen = false,
                            dockedViewportHostActive = false,
                        )
                        val editReserves = resolveWorldSideToolbarEdgeBandReserves(
                            visible = editReserveVisible,
                            viewportWidthDp = vpW,
                            viewportHeightDp = vpH,
                            leftButtonCount = leftCount,
                            rightButtonCount = rightCount,
                            leftDisplayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                            rightDisplayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                            sideToolbarScale = scale,
                            foldableSafePanes = safePanes,
                        )
                        val liveReserves = resolveWorldSideToolbarEdgeBandReserves(
                            visible = liveReserveVisible,
                            viewportWidthDp = vpW,
                            viewportHeightDp = vpH,
                            leftButtonCount = leftCount,
                            rightButtonCount = rightCount,
                            leftDisplayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                            rightDisplayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                            sideToolbarScale = scale,
                            foldableSafePanes = safePanes,
                        )
                        assertEquals(
                            "Left reserve must match between edit and live at ${vpW}x$vpH $postureLabel $railLabel scale=$scale",
                            liveReserves.leftReservedWidthDp,
                            editReserves.leftReservedWidthDp,
                        )
                        assertEquals(
                            "Right reserve must match between edit and live at ${vpW}x$vpH $postureLabel $railLabel scale=$scale",
                            liveReserves.rightReservedWidthDp,
                            editReserves.rightReservedWidthDp,
                        )

                        val clusters = listOf(
                            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                                widthDp = 140f,
                                heightDp = 48f,
                                customPosition = Hud2dClusterPosition(0f, 0f),
                            ),
                            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                clusterId = Hud2dClusterId.MINIMAP,
                                widthDp = 96f,
                                heightDp = 96f,
                                customPosition = Hud2dClusterPosition(1f, 0f),
                            ),
                            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                                widthDp = 96f,
                                heightDp = 96f,
                                customPosition = Hud2dClusterPosition(0f, 1f),
                            ),
                            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                                widthDp = 84f,
                                heightDp = 96f,
                                customPosition = Hud2dClusterPosition(1f, 1f),
                            ),
                        )

                        val editSolved = WorldHudSlotLayout.solve2dClusterLayout(
                            viewportWidthDp = vpW.value,
                            viewportHeightDp = vpH.value,
                            clusters = clusters,
                            layoutSettings = settings,
                            fixedObstacles = editReserves.activeRailObstacleRects,
                            sideToolbarStartClearanceDp = editReserves.leftReservedWidthDp.value,
                            sideToolbarEndClearanceDp = editReserves.rightReservedWidthDp.value,
                        )
                        val liveSolved = WorldHudSlotLayout.solve2dClusterLayout(
                            viewportWidthDp = vpW.value,
                            viewportHeightDp = vpH.value,
                            clusters = clusters,
                            layoutSettings = settings,
                            fixedObstacles = liveReserves.activeRailObstacleRects,
                            sideToolbarStartClearanceDp = liveReserves.leftReservedWidthDp.value,
                            sideToolbarEndClearanceDp = liveReserves.rightReservedWidthDp.value,
                        )

                        for (spec in clusters) {
                            val editBounds = editSolved.getValue(spec.clusterId).bounds
                            val liveBounds = liveSolved.getValue(spec.clusterId).bounds
                            assertEquals(
                                "${spec.clusterId} left must shift 0.0dp on edit exit at ${vpW}x$vpH $postureLabel $railLabel scale=$scale",
                                liveBounds.left,
                                editBounds.left,
                                0.001f,
                            )
                            assertEquals(
                                "${spec.clusterId} right must shift 0.0dp on edit exit at ${vpW}x$vpH $postureLabel $railLabel scale=$scale",
                                liveBounds.right,
                                editBounds.right,
                                0.001f,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun dragPreviewAndDirectionalNudgeMatchLiveClusterSolverWithActiveSideToolbarClearances() {
        val vpW = 412f
        val vpH = 915f
        val reserves = resolveWorldSideToolbarEdgeBandReserves(
            visible = true,
            viewportWidthDp = vpW.dp,
            viewportHeightDp = vpH.dp,
            leftButtonCount = 3,
            rightButtonCount = 3,
            leftDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            rightDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            sideToolbarScale = 1.40f,
        )
        val startClearance = reserves.leftReservedWidthDp.value
        val endClearance = reserves.rightReservedWidthDp.value
        assertTrue(startClearance > 0f)
        assertTrue(endClearance > 0f)

        val clusters = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                widthDp = 120f,
                heightDp = 48f,
                customPosition = Hud2dClusterPosition(0f, 0f),
            ),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.MINIMAP,
                widthDp = 96f,
                heightDp = 96f,
                customPosition = Hud2dClusterPosition(1f, 0.5f),
            ),
        )

        // 1. Pure-JVM resolveDragPreview overload with side toolbar clearances
        val draggedCluster = Hud2dClusterId.MINIMAP
        val purePreview = WorldHudSlotLayout.resolveDragPreview(
            clusterId = draggedCluster,
            candidatePosition = Hud2dClusterPosition(0f, 0.5f),
            clusterWidthDp = 96f,
            clusterHeightDp = 96f,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            clusters = clusters,
            fixedObstacles = reserves.activeRailObstacleRects,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
        )
        val committedClusters = clusters.map { spec ->
            if (spec.clusterId == draggedCluster) {
                spec.copy(customPosition = purePreview.placement.snappedPosition)
            } else {
                spec
            }
        }
        val liveAfterCommit = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            clusters = committedClusters,
            fixedObstacles = reserves.activeRailObstacleRects,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
        ).getValue(draggedCluster)
        assertEquals(liveAfterCommit.bounds.left, purePreview.placement.bounds.left, 0.01f)
        assertEquals(liveAfterCommit.bounds.right, purePreview.placement.bounds.right, 0.01f)
        assertTrue(
            "Dragged cluster must stay clear of left side toolbar reserve ($startClearance)",
            purePreview.placement.bounds.left >= startClearance - 0.01f,
        )

        // 2. Context-based resolveDragPreview and resolveDirectionalNudge with side toolbar clearances
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
        )
        val initialSolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            clusters = clusters,
            fixedObstacles = reserves.activeRailObstacleRects,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
        )
        val previewContext = WorldHudSlotLayout.Hud2dDragPreviewContext(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            safeArea = safeArea,
            clusters = clusters,
            resolvedSiblingBounds = initialSolved.mapValues { (_, placement) -> placement.bounds },
            fixedObstacles = reserves.activeRailObstacleRects,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
        )
        val contextPreview = WorldHudSlotLayout.resolveDragPreview(
            clusterId = draggedCluster,
            candidatePosition = Hud2dClusterPosition(0f, 0.5f),
            clusterWidthDp = 96f,
            clusterHeightDp = 96f,
            context = previewContext,
        )
        assertEquals(purePreview.placement.bounds, contextPreview.placement.bounds)

        val nudge = WorldHudSlotLayout.resolveDirectionalNudge(
            clusterId = draggedCluster,
            currentSnappedPosition = Hud2dClusterPosition(1f, 0.5f),
            dxCells = -1,
            dyCells = 0,
            clusterWidthDp = 96f,
            clusterHeightDp = 96f,
            context = previewContext,
        )
        assertTrue("Leftward directional nudge should move within rail-inset safe area", nudge.moved)
        val liveAfterNudge = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            clusters = clusters.map { spec ->
                if (spec.clusterId == draggedCluster) spec.copy(customPosition = nudge.position) else spec
            },
            fixedObstacles = reserves.activeRailObstacleRects,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
        ).getValue(draggedCluster)
        assertEquals(liveAfterNudge.bounds.left, nudge.bounds.left, 0.01f)
        assertEquals(liveAfterNudge.bounds.right, nudge.bounds.right, 0.01f)
        assertTrue(nudge.bounds.left >= startClearance - 0.01f)
        assertTrue(nudge.bounds.right <= vpW - endClearance + 0.01f)
    }
}
