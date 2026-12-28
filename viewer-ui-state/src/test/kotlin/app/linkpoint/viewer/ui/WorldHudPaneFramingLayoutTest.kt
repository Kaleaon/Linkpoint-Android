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
    fun shouldShowWorldSideToolbarDockRailsSuppressesOnOverlaysArPassthroughAndDockedHost() {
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
    fun sideToolbarDockRailBoundsReserveImeClearanceOn640x360Landscape() {
        val baseBottomClearance = 84.dp
        val moderateImeClearance = 96.dp
        val heavyImeClearance = 220.dp

        val withoutIme = computeWorldSideToolbarDockRailBounds(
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
        val withModerateIme = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            paneWidthDp = 640.dp,
            paneHeightDp = 360.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = baseBottomClearance + moderateImeClearance,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
        )
        val withHeavyIme = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            paneWidthDp = 640.dp,
            paneHeightDp = 360.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            topClearanceDp = 64.dp,
            bottomClearanceDp = baseBottomClearance + heavyImeClearance,
            edgePaddingDp = 12.dp,
            trailingDrawerClearanceDp = 0.dp,
        )

        assertEquals(212.dp, withoutIme.maxRailHeightDp)
        assertEquals(baseBottomClearance, withoutIme.bottomPaddingDp)

        assertEquals(116.dp, withModerateIme.maxRailHeightDp)
        assertEquals(baseBottomClearance + moderateImeClearance, withModerateIme.bottomPaddingDp)
        assertTrue(
            "Moderate IME clearance must shrink rail height below non-IME height",
            withModerateIme.maxRailHeightDp < withoutIme.maxRailHeightDp,
        )

        assertEquals(HUD_MIN_TOUCH_TARGET, withHeavyIme.maxRailHeightDp)
        assertEquals(baseBottomClearance + heavyImeClearance, withHeavyIme.bottomPaddingDp)
    }
}
