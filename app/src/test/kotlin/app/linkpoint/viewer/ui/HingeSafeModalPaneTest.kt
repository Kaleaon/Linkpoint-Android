package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for [resolveHingeSafeModalPane] and safe-pane-aware
 * [resolveAdaptiveSheetSpec].
 */
class HingeSafeModalPaneTest {

    @Test
    fun flatPostureReturnsUnconstrainedFullWindowPane() {
        val pane = resolveHingeSafeModalPane(
            posture = WindowPostureState.FLAT,
            windowWidthPx = 1080f,
            windowHeightPx = 2400f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 48f,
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
    fun bookPostureTargetsTrailingPaneInLtrAndRtlWithoutHingeOverlap() {
        val physicalHinge = HingeBoundsPx(left = 860, top = 0, right = 940, bottom = 2200)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = physicalHinge,
            isSeparating = true,
        )

        val ltrPane = resolveHingeSafeModalPane(
            posture = bookPosture,
            windowWidthPx = 1800f,
            windowHeightPx = 2200f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 48f,
            minPaneSizePx = 360f,
        )
        assertTrue(ltrPane.isConstrained)
        assertEquals(DevicePostureKind.BOOK, ltrPane.postureKind)
        assertEquals(940f, ltrPane.leftPx, 0.01f)
        assertEquals(0f, ltrPane.topPx, 0.01f)
        assertEquals(860f, ltrPane.widthPx, 0.01f)
        assertEquals(2200f, ltrPane.heightPx, 0.01f)
        assertTrue("LTR trailing pane must start at or after physical hinge right", ltrPane.leftPx >= physicalHinge.right)

        val rtlPane = resolveHingeSafeModalPane(
            posture = bookPosture,
            windowWidthPx = 1800f,
            windowHeightPx = 2200f,
            layoutDirection = LayoutDirection.Rtl,
            minHingeGapPx = 48f,
            minPaneSizePx = 360f,
        )
        assertTrue(rtlPane.isConstrained)
        assertEquals(DevicePostureKind.BOOK, rtlPane.postureKind)
        assertEquals(0f, rtlPane.leftPx, 0.01f)
        assertEquals(0f, rtlPane.topPx, 0.01f)
        assertEquals(860f, rtlPane.widthPx, 0.01f)
        assertEquals(2200f, rtlPane.heightPx, 0.01f)
        assertTrue("RTL trailing pane must end at or before physical hinge left", rtlPane.rightPx <= physicalHinge.left)
    }

    @Test
    fun tabletopPostureTargetsLowerPaneInBothLtrAndRtl() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 1060, right = 1800, bottom = 1140)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
        )

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            val pane = resolveHingeSafeModalPane(
                posture = tabletopPosture,
                windowWidthPx = 1800f,
                windowHeightPx = 2200f,
                layoutDirection = direction,
                minHingeGapPx = 48f,
                minPaneSizePx = 360f,
            )
            assertTrue(pane.isConstrained)
            assertEquals(DevicePostureKind.TABLETOP, pane.postureKind)
            assertEquals(0f, pane.leftPx, 0.01f)
            assertEquals(1140f, pane.topPx, 0.01f)
            assertEquals(1800f, pane.widthPx, 0.01f)
            assertEquals(1060f, pane.heightPx, 0.01f)
            assertTrue("Tabletop lower pane must start at or below hinge bottom", pane.topPx >= horizontalHinge.bottom)
        }
    }

    @Test
    fun zeroThicknessCreaseExpandsSymmetricallyByDefaultMinCreaseGap() {
        val densityScale = 3f
        val minCreaseGapPx = DEFAULT_MIN_CREASE_GAP_DP * densityScale // 48px
        val verticalCrease = HingeBoundsPx(left = 900, top = 0, right = 900, bottom = 2100)
        val bookCrease = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = verticalCrease,
            isSeparating = true,
        )

        val ltrPane = resolveHingeSafeModalPane(
            posture = bookCrease,
            windowWidthPx = 1800f,
            windowHeightPx = 2100f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = minCreaseGapPx,
            minPaneSizePx = 360f,
        )
        assertTrue(ltrPane.isConstrained)
        assertEquals(924f, ltrPane.leftPx, 0.01f)
        assertEquals(876f, ltrPane.widthPx, 0.01f)

        val rtlPane = resolveHingeSafeModalPane(
            posture = bookCrease,
            windowWidthPx = 1800f,
            windowHeightPx = 2100f,
            layoutDirection = LayoutDirection.Rtl,
            minHingeGapPx = minCreaseGapPx,
            minPaneSizePx = 360f,
        )
        assertTrue(rtlPane.isConstrained)
        assertEquals(0f, rtlPane.leftPx, 0.01f)
        assertEquals(876f, rtlPane.widthPx, 0.01f)

        val horizontalCrease = HingeBoundsPx(left = 0, top = 1050, right = 1800, bottom = 1050)
        val tabletopCrease = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalCrease,
            isSeparating = true,
        )
        val tabletopPane = resolveHingeSafeModalPane(
            posture = tabletopCrease,
            windowWidthPx = 1800f,
            windowHeightPx = 2100f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = minCreaseGapPx,
            minPaneSizePx = 360f,
        )
        assertTrue(tabletopPane.isConstrained)
        assertEquals(1074f, tabletopPane.topPx, 0.01f)
        assertEquals(1026f, tabletopPane.heightPx, 0.01f)
    }

    @Test
    fun outOfBoundsZeroSizeOrInsufficientPaneFallsBackToUnconstrained() {
        val outOfBoundsBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 2000, top = 0, right = 2040, bottom = 2100),
            isSeparating = true,
        )
        val fallbackOutOfBounds = resolveHingeSafeModalPane(
            posture = outOfBoundsBook,
            windowWidthPx = 1800f,
            windowHeightPx = 2100f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 48f,
            minPaneSizePx = 360f,
        )
        assertFalse(fallbackOutOfBounds.isConstrained)
        assertEquals(0f, fallbackOutOfBounds.leftPx, 0.01f)
        assertEquals(1800f, fallbackOutOfBounds.widthPx, 0.01f)

        val tinyTrailingPane = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 1650, top = 0, right = 1670, bottom = 2100),
            isSeparating = true,
        )
        val fallbackTiny = resolveHingeSafeModalPane(
            posture = tinyTrailingPane,
            windowWidthPx = 1800f,
            windowHeightPx = 2100f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 48f,
            minPaneSizePx = 360f,
        )
        assertFalse(fallbackTiny.isConstrained)
        assertEquals(1800f, fallbackTiny.widthPx, 0.01f)

        val zeroWindow = resolveHingeSafeModalPane(
            posture = outOfBoundsBook,
            windowWidthPx = 0f,
            windowHeightPx = 0f,
        )
        assertFalse(zeroWindow.isConstrained)
        assertEquals(0f, zeroWindow.widthPx, 0.01f)
        assertEquals(0f, zeroWindow.heightPx, 0.01f)
    }

    @Test
    fun resolveAdaptiveSheetSpecClampsWidthsAndDisablesTwoColumnInsideNarrowSafePane() {
        // 720dp foldable in BOOK posture -> 352dp safe half-pane
        val readerInBook = resolveAdaptiveSheetSpec(
            windowWidthDp = 720.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            safePaneWidthDp = 352.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, readerInBook.presentation)
        assertEquals(352.dp, readerInBook.maxWidth)
        assertFalse(readerInBook.twoColumn)

        val studioInBook = resolveAdaptiveSheetSpec(
            windowWidthDp = 720.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            safePaneWidthDp = 352.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, studioInBook.presentation)
        assertEquals(352.dp, studioInBook.maxWidth)
        assertFalse("Narrow half-pane (< 600dp) must drop twoColumn", studioInBook.twoColumn)

        // 720dp foldable in TABLETOP posture -> full 720dp width safe lower pane
        val studioInTabletop = resolveAdaptiveSheetSpec(
            windowWidthDp = 720.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            safePaneWidthDp = 720.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, studioInTabletop.presentation)
        assertEquals(720.dp, studioInTabletop.maxWidth)
        assertTrue(studioInTabletop.twoColumn)

        // 1024dp foldable in BOOK posture -> 504dp safe half-pane clamps CENTERED_MODAL
        val centeredReader = resolveAdaptiveSheetSpec(
            windowWidthDp = 1024.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            safePaneWidthDp = 504.dp,
        )
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, centeredReader.presentation)
        assertEquals(504.dp, centeredReader.maxWidth)

        // Unconstrained (FLAT) preserves exact baseline specs
        val flatStudio = resolveAdaptiveSheetSpec(
            windowWidthDp = 720.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            safePaneWidthDp = Dp.Unspecified,
        )
        assertEquals(720.dp, flatStudio.maxWidth)
        assertTrue(flatStudio.twoColumn)
    }

    @Test
    fun tabletopTranslatesNonZeroContainerOriginYAndSmallerLocalHeightWithoutCrossingHinge() {
        // 600x800dp tabletop window at 1x density with horizontal hinge [390, 410],
        // inset by a 64px top bar and 80px bottom navigation bar -> local container [64, 720], height 656.
        val horizontalHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
        )

        val pane = resolveHingeSafeModalPane(
            posture = tabletopPosture,
            windowWidthPx = 600f,
            windowHeightPx = 656f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 16f,
            minPaneSizePx = 120f,
            containerOriginX = 0f,
            containerOriginY = 64f,
        )

        assertTrue(pane.isConstrained)
        assertEquals(DevicePostureKind.TABLETOP, pane.postureKind)
        assertFalse(pane.isRelocatedAboveHinge)
        // Local hinge is [390 - 64, 410 - 64] = [326, 346]
        assertEquals(0f, pane.leftPx, 0.01f)
        assertEquals(346f, pane.topPx, 0.01f)
        assertEquals(600f, pane.widthPx, 0.01f)
        assertEquals(310f, pane.heightPx, 0.01f)
        assertEquals(656f, pane.bottomPx, 0.01f)
        // Verify in window coordinates: [64 + 346, 64 + 656] = [410, 720]
        assertTrue(
            "Lower pane window top (${64f + pane.topPx}) must stay at or below hinge bottom (${horizontalHinge.bottom})",
            64f + pane.topPx >= horizontalHinge.bottom,
        )
    }

    @Test
    fun tabletopRelocatesToUpperHalfPaneWhenImeReducesLowerPaneBelowThreshold() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
        )

        // Small IME (100px) leaves 290px >= 200px threshold -> stays in lower pane
        val smallImePane = resolveHingeSafeModalPane(
            posture = tabletopPosture,
            windowWidthPx = 600f,
            windowHeightPx = 800f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 16f,
            minPaneSizePx = 120f,
            imeBottomPx = 100f,
            minUsableImePaneHeightPx = 200f,
        )
        assertTrue(smallImePane.isConstrained)
        assertEquals(DevicePostureKind.TABLETOP, smallImePane.postureKind)
        assertFalse(smallImePane.isRelocatedAboveHinge)
        assertEquals(410f, smallImePane.topPx, 0.01f)
        assertEquals(390f, smallImePane.heightPx, 0.01f)

        // Typical soft keyboard (280px) leaves 110px < 200px threshold -> relocates above hinge
        val largeImePane = resolveHingeSafeModalPane(
            posture = tabletopPosture,
            windowWidthPx = 600f,
            windowHeightPx = 800f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 16f,
            minPaneSizePx = 120f,
            imeBottomPx = 280f,
            minUsableImePaneHeightPx = 200f,
        )
        assertTrue(largeImePane.isConstrained)
        assertEquals(DevicePostureKind.TABLETOP, largeImePane.postureKind)
        assertTrue(largeImePane.isRelocatedAboveHinge)
        assertEquals(0f, largeImePane.leftPx, 0.01f)
        assertEquals(0f, largeImePane.topPx, 0.01f)
        assertEquals(600f, largeImePane.widthPx, 0.01f)
        assertEquals(390f, largeImePane.heightPx, 0.01f)
        assertTrue(
            "Relocated upper pane must stay above hinge top (${horizontalHinge.top})",
            largeImePane.bottomPx <= horizontalHinge.top,
        )

        // Closing keyboard (imeBottomPx = 0f) returns modal to lower half-pane
        val closedImePane = resolveHingeSafeModalPane(
            posture = tabletopPosture,
            windowWidthPx = 600f,
            windowHeightPx = 800f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 16f,
            minPaneSizePx = 120f,
            imeBottomPx = 0f,
            minUsableImePaneHeightPx = 200f,
        )
        assertFalse(closedImePane.isRelocatedAboveHinge)
        assertEquals(410f, closedImePane.topPx, 0.01f)
        assertEquals(390f, closedImePane.heightPx, 0.01f)
    }

    @Test
    fun insetTabletopContainerRelocatesToLocalUpperPaneOnImeAndBookPostureIsUnaffectedByIme() {
        // Inset tabletop container: originY = 64, height = 656, hinge = [390, 410] -> local [326, 346]
        val horizontalHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = horizontalHinge,
            isSeparating = true,
        )
        val relocatedInset = resolveHingeSafeModalPane(
            posture = tabletopPosture,
            windowWidthPx = 600f,
            windowHeightPx = 656f,
            minHingeGapPx = 16f,
            minPaneSizePx = 120f,
            containerOriginY = 64f,
            imeBottomPx = 220f,
            minUsableImePaneHeightPx = 200f,
        )
        assertTrue(relocatedInset.isConstrained)
        assertTrue(relocatedInset.isRelocatedAboveHinge)
        assertEquals(0f, relocatedInset.topPx, 0.01f)
        assertEquals(326f, relocatedInset.heightPx, 0.01f)
        assertEquals(390f, 64f + relocatedInset.bottomPx, 0.01f)

        // Book posture ignores imeBottomPx and never sets isRelocatedAboveHinge
        val verticalHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = verticalHinge,
            isSeparating = true,
        )
        val bookWithIme = resolveHingeSafeModalPane(
            posture = bookPosture,
            windowWidthPx = 720f,
            windowHeightPx = 900f,
            layoutDirection = LayoutDirection.Ltr,
            minHingeGapPx = 16f,
            minPaneSizePx = 120f,
            imeBottomPx = 320f,
            minUsableImePaneHeightPx = 200f,
        )
        assertTrue(bookWithIme.isConstrained)
        assertEquals(DevicePostureKind.BOOK, bookWithIme.postureKind)
        assertFalse(bookWithIme.isRelocatedAboveHinge)
        assertEquals(370f, bookWithIme.leftPx, 0.01f)
        assertEquals(350f, bookWithIme.widthPx, 0.01f)
    }
}
