package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.LayoutDirection
import androidx.window.layout.FoldingFeature
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.ui.components.resolveTabletopSnackbarPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun resolveTabletopSnackbarPlacementHandlesLowerPaneFitAndUpperPaneImeLift() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val lowerPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 720f,
            containerHeightPx = 900f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            density = 1f,
            minPaneSizePx = 120f,
        )
        val upperPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 720f,
            containerHeightPx = 900f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            density = 1f,
            minPaneSizePx = 120f,
        )

        // IME closed: snackbar fits cleanly in lower pane
        val imeClosed = resolveTabletopSnackbarPlacement(
            lowerPane = lowerPane,
            upperPane = upperPane,
            hostBottomInWindowPx = 900f,
            windowHeightPx = 900f,
            rawBottomInsetPx = 0,
            snackbarHeightPx = 80,
        )
        assertFalse(imeClosed.useUpperPane)
        assertEquals(0, imeClosed.bottomPaddingPx)
        assertEquals(0, imeClosed.consumedBottomInsetPx)

        // IME 400px would push 80px snackbar top to 420px (crossing hinge [440, 460]): lifts to upper pane
        val imeOpen = resolveTabletopSnackbarPlacement(
            lowerPane = lowerPane,
            upperPane = upperPane,
            hostBottomInWindowPx = 900f,
            windowHeightPx = 900f,
            rawBottomInsetPx = 400,
            snackbarHeightPx = 80,
        )
        assertTrue(imeOpen.useUpperPane)
        assertEquals(460, imeOpen.consumedBottomInsetPx)
        assertEquals(460, imeOpen.bottomPaddingPx)

        // Tall IME 500px extends above hinge: lifts above both hinge and IME
        val tallIme = resolveTabletopSnackbarPlacement(
            lowerPane = lowerPane,
            upperPane = upperPane,
            hostBottomInWindowPx = 900f,
            windowHeightPx = 900f,
            rawBottomInsetPx = 500,
            snackbarHeightPx = 80,
        )
        assertTrue(tallIme.useUpperPane)
        assertEquals(460, tallIme.consumedBottomInsetPx)
        assertEquals(500, tallIme.bottomPaddingPx)

        // FLAT posture preserves raw bottom inset verbatim
        val flatPane = resolveHingeSafeOverlayPane(
            posture = WindowPostureState.FLAT,
            containerWidthPx = 720f,
            containerHeightPx = 900f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            density = 1f,
        )
        val flatPlacement = resolveTabletopSnackbarPlacement(
            lowerPane = flatPane,
            upperPane = flatPane,
            hostBottomInWindowPx = 900f,
            windowHeightPx = 900f,
            rawBottomInsetPx = 300,
            snackbarHeightPx = 80,
        )
        assertFalse(flatPlacement.useUpperPane)
        assertEquals(300, flatPlacement.bottomPaddingPx)
        assertEquals(0, flatPlacement.consumedBottomInsetPx)
    }

    @Test
    fun tabletopBottomOverlayRelocatesAboveHingeWhenImeStarvesLowerPaneAndConsumesLowerInset() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        // Small IME (100px) leaves 290px >= 200px threshold -> stays in lower pane, consumes 0 bottom inset.
        val smallImePane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 600f,
            containerHeightPx = 800f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            density = 1f,
            minPaneSizePx = 120f,
            imeBottomPx = 100f,
            minUsableImePaneHeightPx = 200f,
        )
        assertTrue(smallImePane.isConstrained)
        assertEquals(DevicePostureKind.TABLETOP, smallImePane.postureKind)
        assertFalse(smallImePane.isRelocatedAboveHinge)
        assertEquals(410f, smallImePane.topPx, 0.01f)
        assertEquals(390f, smallImePane.heightPx, 0.01f)
        assertEquals(
            0,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = smallImePane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                containerHeightPx = 800f,
                containerOriginY = 0f,
                windowHeightPx = 800f,
            ),
        )

        // Large IME (280px) leaves 110px < 200px threshold -> relocates above hinge and consumes covered lower pane + hinge gap (410px).
        val relocatedPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 600f,
            containerHeightPx = 800f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            density = 1f,
            minPaneSizePx = 120f,
            imeBottomPx = 280f,
            minUsableImePaneHeightPx = 200f,
        )
        assertTrue(relocatedPane.isConstrained)
        assertEquals(DevicePostureKind.TABLETOP, relocatedPane.postureKind)
        assertTrue(relocatedPane.isRelocatedAboveHinge)
        assertEquals(0f, relocatedPane.topPx, 0.01f)
        assertEquals(390f, relocatedPane.heightPx, 0.01f)
        assertTrue("Relocated overlay must stay above hinge", relocatedPane.bottomPx <= horizontalHinge.top)
        assertEquals(
            410,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = relocatedPane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                containerHeightPx = 800f,
                containerOriginY = 0f,
                windowHeightPx = 800f,
            ),
        )

        // Closing keyboard (imeBottomPx = 0f) returns overlay below hinge and clears consumed inset.
        val restoredPane = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 600f,
            containerHeightPx = 800f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            density = 1f,
            minPaneSizePx = 120f,
            imeBottomPx = 0f,
            minUsableImePaneHeightPx = 200f,
        )
        assertFalse(restoredPane.isRelocatedAboveHinge)
        assertEquals(410f, restoredPane.topPx, 0.01f)
        assertEquals(390f, restoredPane.heightPx, 0.01f)
        assertEquals(
            0,
            resolveHingeSafeOverlayConsumedBottomInsetPx(
                safePanePx = restoredPane,
                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                containerHeightPx = 800f,
                containerOriginY = 0f,
                windowHeightPx = 800f,
            ),
        )

        // TOP anchor never sets isRelocatedAboveHinge even with large IME.
        val topWithIme = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 600f,
            containerHeightPx = 800f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            density = 1f,
            minPaneSizePx = 120f,
            imeBottomPx = 320f,
            minUsableImePaneHeightPx = 200f,
        )
        assertFalse(topWithIme.isRelocatedAboveHinge)
        assertEquals(0f, topWithIme.topPx, 0.01f)
        assertEquals(390f, topWithIme.heightPx, 0.01f)
    }

    @Test
    fun bookPostureLeadingAndTrailingAnchorsMirrorCleanlyAcrossLtrAndRtl() {
        val physicalHinge = HingeBoundsPx(left = 860, top = 0, right = 940, bottom = 2200)
        val book = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = physicalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        val leadingLtr = resolveHingeSafeOverlayPane(
            posture = book,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
            layoutDirection = LayoutDirection.Ltr,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertTrue(leadingLtr.isConstrained)
        assertEquals(DevicePostureKind.BOOK, leadingLtr.postureKind)
        assertEquals(0f, leadingLtr.leftPx, 0.01f)
        assertEquals(860f, leadingLtr.widthPx, 0.01f)
        assertTrue(leadingLtr.rightPx <= physicalHinge.left)

        val leadingRtl = resolveHingeSafeOverlayPane(
            posture = book,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
            layoutDirection = LayoutDirection.Rtl,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertTrue(leadingRtl.isConstrained)
        assertEquals(DevicePostureKind.BOOK, leadingRtl.postureKind)
        assertEquals(940f, leadingRtl.leftPx, 0.01f)
        assertEquals(860f, leadingRtl.widthPx, 0.01f)
        assertTrue(leadingRtl.leftPx >= physicalHinge.right)

        val trailingLtr = resolveHingeSafeOverlayPane(
            posture = book,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
            layoutDirection = LayoutDirection.Ltr,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertEquals(940f, trailingLtr.leftPx, 0.01f)
        assertEquals(860f, trailingLtr.widthPx, 0.01f)

        val trailingRtl = resolveHingeSafeOverlayPane(
            posture = book,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
            layoutDirection = LayoutDirection.Rtl,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertEquals(0f, trailingRtl.leftPx, 0.01f)
        assertEquals(860f, trailingRtl.widthPx, 0.01f)
    }

    @Test
    fun horizontalAnchorPreservesTabletopAndFlatPaneBehavior() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 1060, right = 1800, bottom = 1140)
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        val tabletopLeadingTop = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
            density = 3f,
            minPaneSizePx = 360f,
        )
        val tabletopTrailingTop = resolveHingeSafeOverlayPane(
            posture = tabletop,
            containerWidthPx = 1800f,
            containerHeightPx = 2200f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
            density = 3f,
            minPaneSizePx = 360f,
        )
        assertEquals(tabletopTrailingTop, tabletopLeadingTop)
        assertEquals(0f, tabletopLeadingTop.topPx, 0.01f)
        assertEquals(1060f, tabletopLeadingTop.heightPx, 0.01f)

        val flatLeading = resolveHingeSafeOverlayPane(
            posture = WindowPostureState.FLAT,
            containerWidthPx = 1080f,
            containerHeightPx = 2400f,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
            density = 3f,
        )
        assertFalse(flatLeading.isConstrained)
        assertEquals(1080f, flatLeading.widthPx, 0.01f)
        assertEquals(2400f, flatLeading.heightPx, 0.01f)
    }

    @Test
    fun resolveWorldHudClusterHingePolicyCoversAllClustersAndThumbstickMirroring() {
        val topLeading = listOf(
            Hud2dClusterId.TOP_ESSENTIALS to Alignment.TopStart,
            Hud2dClusterId.PERF_LAG to Alignment.TopStart,
        )
        for ((clusterId, alignment) in topLeading) {
            val policy = resolveWorldHudClusterHingePolicy(clusterId, alignment)
            assertEquals(clusterId.name, HingeSafeOverlayVerticalAnchor.TOP, policy.verticalAnchor)
            assertEquals(clusterId.name, HingeSafeOverlayHorizontalAnchor.LEADING, policy.horizontalAnchor)
        }

        val topTrailing = listOf(
            Hud2dClusterId.MINIMAP to Alignment.TopEnd,
            Hud2dClusterId.HOP_ITINERARY to Alignment.TopCenter,
        )
        for ((clusterId, alignment) in topTrailing) {
            val policy = resolveWorldHudClusterHingePolicy(clusterId, alignment)
            assertEquals(clusterId.name, HingeSafeOverlayVerticalAnchor.TOP, policy.verticalAnchor)
            assertEquals(clusterId.name, HingeSafeOverlayHorizontalAnchor.TRAILING, policy.horizontalAnchor)
        }

        val bottomTrailing = listOf(
            Hud2dClusterId.DESKTOP_CAMERA_HUD to Alignment.BottomEnd,
            Hud2dClusterId.MACRO_STRIP to Alignment.BottomCenter,
            Hud2dClusterId.VOICE_CAPTIONS to Alignment.BottomCenter,
            Hud2dClusterId.CHAT_BAR to Alignment.BottomCenter,
        )
        for ((clusterId, alignment) in bottomTrailing) {
            val policy = resolveWorldHudClusterHingePolicy(clusterId, alignment)
            assertEquals(clusterId.name, HingeSafeOverlayVerticalAnchor.BOTTOM, policy.verticalAnchor)
            assertEquals(clusterId.name, HingeSafeOverlayHorizontalAnchor.TRAILING, policy.horizontalAnchor)
        }

        val movementStart = resolveWorldHudClusterHingePolicy(Hud2dClusterId.MOVEMENT_PAD, Alignment.BottomStart)
        val movementEnd = resolveWorldHudClusterHingePolicy(Hud2dClusterId.MOVEMENT_PAD, Alignment.BottomEnd)
        val actionStart = resolveWorldHudClusterHingePolicy(Hud2dClusterId.ACTION_CLUSTER, Alignment.BottomStart)
        val actionEnd = resolveWorldHudClusterHingePolicy(Hud2dClusterId.ACTION_CLUSTER, Alignment.BottomEnd)

        assertEquals(HingeSafeOverlayVerticalAnchor.BOTTOM, movementStart.verticalAnchor)
        assertEquals(HingeSafeOverlayHorizontalAnchor.LEADING, movementStart.horizontalAnchor)
        assertEquals(HingeSafeOverlayHorizontalAnchor.TRAILING, movementEnd.horizontalAnchor)
        assertEquals(HingeSafeOverlayVerticalAnchor.BOTTOM, actionStart.verticalAnchor)
        assertEquals(HingeSafeOverlayHorizontalAnchor.LEADING, actionStart.horizontalAnchor)
        assertEquals(HingeSafeOverlayHorizontalAnchor.TRAILING, actionEnd.horizontalAnchor)
    }

    @Test
    fun resolveWorldOverlayHorizontalAnchorSwitchesToLeadingWhenDockedDrawerActive() {
        assertEquals(
            HingeSafeOverlayHorizontalAnchor.LEADING,
            resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive = true),
        )
        assertEquals(
            HingeSafeOverlayHorizontalAnchor.TRAILING,
            resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive = false),
        )
    }
}
