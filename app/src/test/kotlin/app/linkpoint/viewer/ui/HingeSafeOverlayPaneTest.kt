package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.LayoutDirection
import androidx.window.layout.FoldingFeature
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.ui.components.resolveSnackbarTabletopPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for [resolveHingeSafeOverlayPane] across `FLAT`, `BOOK` (LTR/RTL),
 * `TABLETOP` (`TOP`/`BOTTOM`), non-zero container origins, and unusable hinge bounds.
 */
class HingeSafeOverlayPaneTest {

    @Test
    fun flatPostureReturnsUnconstrainedContainerPane() {
        val pane = resolveHingeSafeOverlayPane(
            posture = WindowPostureState.FLAT,
            containerWidthPx = 1080f,
            containerHeightPx = 2400f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            layoutDirection = LayoutDirection.Ltr,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertFalse(pane.isConstrained)
        assertEquals(DevicePostureKind.FLAT, pane.postureKind)
        assertEquals(0f, pane.leftPx, 0.01f)
        assertEquals(0f, pane.topPx, 0.01f)
        assertEquals(1080f, pane.widthPx, 0.01f)
        assertEquals(2400f, pane.heightPx, 0.01f)
    }

    @Test
    fun bookPostureTargetsTrailingPaneInLtrAndRtlWithResolvedMinHingeGap() {
        val physicalHinge = HingeBoundsPx(left = 860, top = 0, right = 940, bottom = 2200)
        val occludingBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = physicalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        val ltrPane = resolveHingeSafeOverlayPane(
            posture = occludingBook,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            layoutDirection = LayoutDirection.Ltr,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertTrue(ltrPane.isConstrained)
        assertEquals(DevicePostureKind.BOOK, ltrPane.postureKind)
        assertEquals(940f, ltrPane.leftPx, 0.01f)
        assertEquals(860f, ltrPane.widthPx, 0.01f)
        assertEquals(2200f, ltrPane.heightPx, 0.01f)

        val rtlPane = resolveHingeSafeOverlayPane(
            posture = occludingBook,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            layoutDirection = LayoutDirection.Rtl,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertTrue(rtlPane.isConstrained)
        assertEquals(DevicePostureKind.BOOK, rtlPane.postureKind)
        assertEquals(0f, rtlPane.leftPx, 0.01f)
        assertEquals(860f, rtlPane.widthPx, 0.01f)
        assertTrue(rtlPane.rightPx <= physicalHinge.left)

        // Zero-thickness flexible crease uses resolveMinHingeGapDp (COMPACT_MIN_CREASE_GAP_DP = 8dp)
        val density = 3f
        val expectedHalfGap = COMPACT_MIN_CREASE_GAP_DP * density * 0.5f // 12px
        val flexibleCrease = HingeBoundsPx(left = 900, top = 0, right = 900, bottom = 2200)
        val flexibleBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = flexibleCrease,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.NONE,
        )
        val ltrCreasePane = resolveHingeSafeOverlayPane(
            posture = flexibleBook,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
            minPaneSizePx = 360f,
        )
        assertTrue(ltrCreasePane.isConstrained)
        assertEquals(900f + expectedHalfGap, ltrCreasePane.leftPx, 0.01f)
        assertEquals(900f - expectedHalfGap, ltrCreasePane.widthPx, 0.01f)

        val rtlCreasePane = resolveHingeSafeOverlayPane(
            posture = flexibleBook,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            layoutDirection = LayoutDirection.Rtl,
            density = density,
            minPaneSizePx = 360f,
        )
        assertTrue(rtlCreasePane.isConstrained)
        assertEquals(0f, rtlCreasePane.leftPx, 0.01f)
        assertEquals(900f - expectedHalfGap, rtlCreasePane.widthPx, 0.01f)
    }

    @Test
    fun tabletopPostureSelectsUpperPaneForTopAnchorAndLowerPaneForBottomAnchor() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 1060, right = 1800, bottom = 1140)
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        val topPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertTrue(topPane.isConstrained)
        assertEquals(DevicePostureKind.TABLETOP, topPane.postureKind)
        assertEquals(0f, topPane.leftPx, 0.01f)
        assertEquals(0f, topPane.topPx, 0.01f)
        assertEquals(1800f, topPane.widthPx, 0.01f)
        assertEquals(1060f, topPane.heightPx, 0.01f)
        assertTrue("TOP anchor must stay above horizontal hinge", topPane.bottomPx <= horizontalHinge.top)

        val bottomPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertTrue(bottomPane.isConstrained)
        assertEquals(DevicePostureKind.TABLETOP, bottomPane.postureKind)
        assertEquals(0f, bottomPane.leftPx, 0.01f)
        assertEquals(1140f, bottomPane.topPx, 0.01f)
        assertEquals(1800f, bottomPane.widthPx, 0.01f)
        assertEquals(1060f, bottomPane.heightPx, 0.01f)
        assertTrue("BOTTOM anchor must stay below horizontal hinge", bottomPane.topPx >= horizontalHinge.bottom)
    }

    @Test
    fun nonZeroContainerOriginsOffsetHingeAndSkipAlreadyClearContainers() {
        val verticalHinge = HingeBoundsPx(left = 860, top = 0, right = 940, bottom = 2200)
        val book = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = verticalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        // Start navigation rail occupies [0, 240); scaffold container occupies [240, 1800)
        val railOffsetLtr = resolveHingeSafeOverlayPane(
            posture = book,
            containerWidthPx = 1560f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            layoutDirection = LayoutDirection.Ltr,
            density = 3f,
            minPaneSizePx = 360f,
            containerOriginX = 240f,
        )
        assertTrue(railOffsetLtr.isConstrained)
        assertEquals(700f, railOffsetLtr.leftPx, 0.01f)
        assertEquals(860f, railOffsetLtr.widthPx, 0.01f)
        assertEquals(940f, 240f + railOffsetLtr.leftPx, 0.01f)

        // Container already entirely inside trailing pane [940, 1800) -> unconstrained
        val alreadyTrailing = resolveHingeSafeOverlayPane(
            posture = book,
            containerWidthPx = 860f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            layoutDirection = LayoutDirection.Ltr,
            density = 3f,
            minPaneSizePx = 360f,
            containerOriginX = 940f,
        )
        assertFalse(alreadyTrailing.isConstrained)
        assertEquals(0f, alreadyTrailing.leftPx, 0.01f)
        assertEquals(860f, alreadyTrailing.widthPx, 0.01f)

        // Tabletop container offset by top chrome (containerOriginY = 100f)
        val horizontalHinge = HingeBoundsPx(left = 0, top = 1060, right = 1800, bottom = 1140)
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
        )
        val offsetTopPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 1800f,
            containerHeightPx = 2100f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            density = 3f,
            minPaneSizePx = 360f,
            containerOriginY = 100f,
        )
        assertTrue(offsetTopPane.isConstrained)
        assertEquals(0f, offsetTopPane.topPx, 0.01f)
        assertEquals(960f, offsetTopPane.heightPx, 0.01f)
        assertEquals(1060f, 100f + offsetTopPane.bottomPx, 0.01f)
    }

    @Test
    fun outOfBoundsZeroSizeOrInsufficientPaneFallsBackToUnconstrained() {
        val outOfBoundsBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 2000, top = 0, right = 2040, bottom = 2100),
            isSeparating = true,
        )
        val outOfBounds = resolveHingeSafeOverlayPane(
            posture = outOfBoundsBook,
            containerWidthPx = 1800f,
            containerHeightPx = 2100f,
            minPaneSizePx = 360f,
        )
        assertFalse(outOfBounds.isConstrained)
        assertEquals(1800f, outOfBounds.widthPx, 0.01f)

        val tinyPaneBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 1650, top = 0, right = 1670, bottom = 2100),
            isSeparating = true,
        )
        val tinyFallback = resolveHingeSafeOverlayPane(
            posture = tinyPaneBook,
            containerWidthPx = 1800f,
            containerHeightPx = 2100f,
            minPaneSizePx = 360f,
        )
        assertFalse(tinyFallback.isConstrained)
        assertEquals(1800f, tinyFallback.widthPx, 0.01f)

        val zeroContainer = resolveHingeSafeOverlayPane(
            posture = outOfBoundsBook,
            containerWidthPx = 0f,
            containerHeightPx = 0f,
        )
        assertFalse(zeroContainer.isConstrained)
        assertEquals(0f, zeroContainer.widthPx, 0.01f)
        assertEquals(0f, zeroContainer.heightPx, 0.01f)
    }

    @Test
    fun consumedBottomInsetPxCoversLowerPaneAndHingeGapOnlyForTabletopTopAnchor() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 1060, right = 1800, bottom = 1140)
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        // Full-window TABLETOP TOP pane: lower pane (1060) + hinge gap (80) = 1140px
        val topPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertEquals(
            1140,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = topPane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                containerHeightPx = 2200f,
                containerOriginY = 0f,
                windowHeightPx = 2200f,
            ),
        )

        // Inset container with containerOriginY = 100f, containerHeightPx = 2100f, windowHeightPx = 2400f
        // containerBottomToWindowBottomPx = 200f; lowerCoveredPx = 2100 - 960 = 1140f; total = 1340px
        val offsetTopPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 1800f,
            containerHeightPx = 2100f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            density = 3f,
            minPaneSizePx = 360f,
            containerOriginY = 100f,
        )
        assertEquals(
            1340,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = offsetTopPane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                containerHeightPx = 2100f,
                containerOriginY = 100f,
                windowHeightPx = 2400f,
            ),
        )

        // TABLETOP BOTTOM pane must not consume bottom insets
        val bottomPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertEquals(
            0,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = bottomPane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                containerHeightPx = 2200f,
                containerOriginY = 0f,
                windowHeightPx = 2200f,
            ),
        )

        // FLAT posture must not consume bottom insets
        val flatPane = resolveHingeSafeOverlayPane(
            posture = WindowPostureState.FLAT,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertEquals(
            0,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = flatPane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                containerHeightPx = 2200f,
                containerOriginY = 0f,
                windowHeightPx = 2200f,
            ),
        )

        // BOOK posture (LTR and RTL) must not consume bottom insets
        val book = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 860, top = 0, right = 940, bottom = 2200),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val bookLtrPane = resolveHingeSafeOverlayPane(
            posture = book,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            layoutDirection = LayoutDirection.Ltr,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertEquals(
            0,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = bookLtrPane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                containerHeightPx = 2200f,
                containerOriginY = 0f,
                windowHeightPx = 2200f,
            ),
        )
        val bookRtlPane = resolveHingeSafeOverlayPane(
            posture = book,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            layoutDirection = LayoutDirection.Rtl,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertEquals(
            0,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = bookRtlPane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                containerHeightPx = 2200f,
                containerOriginY = 0f,
                windowHeightPx = 2200f,
            ),
        )
    }

    @Test
    fun resolveHud2dClusterHingeSafeAnchorMapsCenterClustersAndLeavesCornersUnframed() {
        assertEquals(
            HingeSafeOverlayVerticalAnchor.TOP,
            resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.HOP_ITINERARY, Alignment.TopCenter),
        )
        assertEquals(
            HingeSafeOverlayVerticalAnchor.BOTTOM,
            resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.VOICE_CAPTIONS, Alignment.BottomCenter),
        )
        assertEquals(
            HingeSafeOverlayVerticalAnchor.BOTTOM,
            resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.MACRO_STRIP, Alignment.BottomCenter),
        )
        assertEquals(
            HingeSafeOverlayVerticalAnchor.BOTTOM,
            resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.CHAT_BAR, Alignment.BottomCenter),
        )
        assertNull(resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.TOP_ESSENTIALS, Alignment.TopStart))
        assertNull(resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.PERF_LAG, Alignment.TopStart))
        assertNull(resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.MINIMAP, Alignment.TopEnd))
        assertNull(resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.MOVEMENT_PAD, Alignment.BottomStart))
        assertNull(resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.ACTION_CLUSTER, Alignment.BottomEnd))
        assertNull(resolveHud2dClusterHingeSafeAnchor(Hud2dClusterId.DESKTOP_CAMERA_HUD, Alignment.BottomEnd))
    }

    @Test
    fun resolveSnackbarTabletopPlacementRelocatesToUpperPaneWhenImeCollidesWithHinge() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val bottomPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 720f,
            containerHeightPx = 900f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            density = 1f,
            minPaneSizePx = 120f,
        )
        val topPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 720f,
            containerHeightPx = 900f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            density = 1f,
            minPaneSizePx = 120f,
        )

        // IME closed: snackbar fits cleanly in lower pane [460, 900]
        val closedIme = resolveSnackbarTabletopPlacement(
            bottomSafePane = bottomPane,
            topSafePane = topPane,
            windowHeightPx = 900f,
            hostBottomInWindowPx = 900f,
            bottomInsetPx = 0,
            snackbarHeightPx = 88f,
        )
        assertFalse(closedIme.relocateToUpperPane)
        assertEquals(0, closedIme.bottomPaddingPx)
        assertEquals(0, closedIme.consumedBottomInsetPx)

        // IME open (380px) pushes snackbar top to 900 - 380 - 88 = 432 < 460 -> relocate to upper pane
        val collidingIme = resolveSnackbarTabletopPlacement(
            bottomSafePane = bottomPane,
            topSafePane = topPane,
            windowHeightPx = 900f,
            hostBottomInWindowPx = 900f,
            bottomInsetPx = 380,
            snackbarHeightPx = 88f,
        )
        assertTrue(collidingIme.relocateToUpperPane)
        assertEquals(460, collidingIme.bottomPaddingPx)
        assertEquals(460, collidingIme.consumedBottomInsetPx)

        // Tall IME (500px) exceeding lower pane + hinge preserves extra 40px clearance above hinge
        val tallIme = resolveSnackbarTabletopPlacement(
            bottomSafePane = bottomPane,
            topSafePane = topPane,
            windowHeightPx = 900f,
            hostBottomInWindowPx = 900f,
            bottomInsetPx = 500,
            snackbarHeightPx = 88f,
        )
        assertTrue(tallIme.relocateToUpperPane)
        assertEquals(500, tallIme.bottomPaddingPx)
        assertEquals(460, tallIme.consumedBottomInsetPx)
    }
}
