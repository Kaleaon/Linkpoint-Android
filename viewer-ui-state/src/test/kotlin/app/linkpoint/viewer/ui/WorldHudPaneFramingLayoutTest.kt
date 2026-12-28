package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
