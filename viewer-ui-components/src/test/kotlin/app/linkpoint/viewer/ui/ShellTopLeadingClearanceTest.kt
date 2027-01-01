package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ShellTopLeadingClearanceTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun zeroClearance_isInactiveAndProducesZeroUnconsumedClearance() {
        val zero = ShellTopLeadingClearance.Zero
        assertFalse(zero.isActive)
        assertFalse(ShellTopLeadingClearance(heightDp = 60.dp, occupiedWidthDp = 0.dp).isActive)
        assertFalse(ShellTopLeadingClearance(heightDp = 0.dp, occupiedWidthDp = 446.dp).isActive)
        assertEquals(0.dp, zero.occupiedContentWidthDp)
        assertEquals(0.dp, zero.resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp = 24.dp))
    }

    @Test
    fun resolveUnconsumedTopClearanceDp_subtractsStatusBarWhenIncludedAndNeverGoesNegative() {
        val canopyOnly = ShellTopLeadingClearance(
            heightDp = 84.dp,
            occupiedWidthDp = 446.dp,
            contentStartOffsetDp = 78.dp,
            includesTopSafeArea = true,
        )
        assertTrue(canopyOnly.isActive)
        assertEquals(368.dp, canopyOnly.occupiedContentWidthDp)
        assertEquals(60.dp, canopyOnly.resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp = 24.dp))
        assertEquals(0.dp, canopyOnly.resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp = 96.dp))

        val canopyWithAudio = canopyOnly.copy(heightDp = 132.dp)
        assertEquals(108.dp, canopyWithAudio.resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp = 24.dp))

        val chromeOnly = canopyOnly.copy(heightDp = 60.dp, includesTopSafeArea = false)
        assertEquals(60.dp, chromeOnly.resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp = 24.dp))
    }

    @Test
    fun doesCenteredOverlayIntersectLeadingClearance_detectsOverlapOn720To1280AndClearsOnUltraWide() {
        val occupiedRootSpan = 446.dp
        val overlayWidth = 460.dp

        assertTrue(
            "720dp viewport centered 460dp overlay starts at 130dp < 446dp",
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 720.dp,
                centeredWidthDp = overlayWidth,
                occupiedLeadingWidthDp = occupiedRootSpan,
            ),
        )
        assertTrue(
            "960dp viewport centered 460dp overlay starts at 250dp < 446dp",
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 960.dp,
                centeredWidthDp = overlayWidth,
                occupiedLeadingWidthDp = occupiedRootSpan,
            ),
        )
        assertTrue(
            "1024dp viewport centered 460dp overlay starts at 282dp < 446dp",
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 1024.dp,
                centeredWidthDp = overlayWidth,
                occupiedLeadingWidthDp = occupiedRootSpan,
            ),
        )
        assertTrue(
            "1280dp viewport centered 460dp overlay starts at 410dp < 446dp",
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 1280.dp,
                centeredWidthDp = overlayWidth,
                occupiedLeadingWidthDp = occupiedRootSpan,
            ),
        )
        assertFalse(
            "1440dp ultra-wide viewport centered 460dp overlay starts at 490dp >= 446dp",
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 1440.dp,
                centeredWidthDp = overlayWidth,
                occupiedLeadingWidthDp = occupiedRootSpan,
            ),
        )
        assertFalse(
            "Zero occupied width must never intersect",
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 1024.dp,
                centeredWidthDp = overlayWidth,
                occupiedLeadingWidthDp = 0.dp,
            ),
        )
    }

    @Test
    fun doesCenteredOverlayIntersectLeadingClearance_accountsForAsymmetricStartAndEndPadding() {
        // 1024dp HUD container minus 78dp rail = 946dp; canopy content span = 368dp.
        // With 12dp start padding and 200dp end padding (minimap), centering box is [12, 746] (734dp wide),
        // so a 320dp banner starts at 12 + (734 - 320)/2 = 219dp < 368dp -> intersects.
        assertTrue(
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 946.dp,
                centeredWidthDp = 320.dp,
                occupiedLeadingWidthDp = 368.dp,
                startPaddingDp = 12.dp,
                endPaddingDp = 200.dp,
            ),
        )
        // With 400dp start padding (pushed past leading canopy), starts at >= 400dp >= 368dp -> does not intersect.
        assertFalse(
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 946.dp,
                centeredWidthDp = 320.dp,
                occupiedLeadingWidthDp = 368.dp,
                startPaddingDp = 400.dp,
                endPaddingDp = 12.dp,
            ),
        )

        // Post-rail HUD container on 1280dp tablet (occupiedContentWidthDp = 362dp, width = 1196dp):
        // Narrow 220dp banner starts at 12 + (1172 - 220) / 2 = 488dp >= 362dp -> clear.
        val clearance = ShellTopLeadingClearance(
            heightDp = 84.dp,
            occupiedWidthDp = 446.dp,
            contentStartOffsetDp = 84.dp,
        )
        assertFalse(
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 1196.dp,
                centeredWidthDp = 220.dp,
                occupiedLeadingWidthDp = clearance.occupiedContentWidthDp,
                startPaddingDp = 12.dp,
                endPaddingDp = 12.dp,
            ),
        )
        // Post-rail HUD container on 1024dp tablet (occupiedContentWidthDp = 362dp, width = 940dp):
        // Narrow 220dp banner starts at 12 + (916 - 220) / 2 = 360dp < 362dp -> intersects.
        assertTrue(
            doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = 940.dp,
                centeredWidthDp = 220.dp,
                occupiedLeadingWidthDp = clearance.occupiedContentWidthDp,
                startPaddingDp = 12.dp,
                endPaddingDp = 12.dp,
            ),
        )
    }

    @Test
    fun resolveCenteredOverlayTopClearanceDp_dropsIntersecting844To1024AndPreserves1280Baseline() {
        val canopyOnly = ShellTopLeadingClearance(
            heightDp = 80.dp,
            occupiedWidthDp = 446.dp,
            contentStartOffsetDp = 74.dp,
            includesTopSafeArea = true,
        )
        val canopyWithAudio = canopyOnly.copy(heightDp = 128.dp)
        val statusBarDp = 24.dp
        val baseTopClearanceDp = 66.dp
        val pillWidthDp = 300.dp

        // Zero clearance is always a no-op.
        assertEquals(
            baseTopClearanceDp,
            ShellTopLeadingClearance.Zero.resolveCenteredOverlayTopClearanceDp(
                baseTopClearanceDp = baseTopClearanceDp,
                topSafeAreaInsetDp = statusBarDp,
                containerWidthDp = 844.dp,
                centeredWidthDp = pillWidthDp,
                clearanceGapDp = 8.dp,
            ),
        )

        // Intersecting widths (844dp, 960dp, 1024dp) with ParcelAudioBar (104dp unconsumed + 8dp gap = 112dp).
        for (viewportWidth in listOf(844.dp, 960.dp, 1024.dp)) {
            assertEquals(
                "Expected $viewportWidth viewport to clear ParcelAudioBar",
                112.dp,
                canopyWithAudio.resolveCenteredOverlayTopClearanceDp(
                    baseTopClearanceDp = baseTopClearanceDp,
                    topSafeAreaInsetDp = statusBarDp,
                    containerWidthDp = viewportWidth,
                    centeredWidthDp = pillWidthDp,
                    clearanceGapDp = 8.dp,
                ),
            )
        }

        // Non-intersecting 1280dp viewport: centered 300dp pill starts at 490dp >= 446dp -> keeps 66dp baseline.
        assertEquals(
            baseTopClearanceDp,
            canopyWithAudio.resolveCenteredOverlayTopClearanceDp(
                baseTopClearanceDp = baseTopClearanceDp,
                topSafeAreaInsetDp = statusBarDp,
                containerWidthDp = 1280.dp,
                centeredWidthDp = pillWidthDp,
                clearanceGapDp = 8.dp,
            ),
        )

        // Content-relative container (already offset by 74dp rail): 1280 - 74 = 1206dp, occupiedContentWidthDp = 372dp.
        assertEquals(
            baseTopClearanceDp,
            canopyWithAudio.resolveCenteredOverlayTopClearanceDp(
                baseTopClearanceDp = baseTopClearanceDp,
                topSafeAreaInsetDp = statusBarDp,
                containerWidthDp = 1206.dp,
                centeredWidthDp = pillWidthDp,
                clearanceGapDp = 8.dp,
                useContentRelativeWidth = true,
            ),
        )
        // Content-relative 960dp viewport (960 - 74 = 886dp): 300dp pill starts at 293dp < 372dp -> clears audio bar.
        assertEquals(
            112.dp,
            canopyWithAudio.resolveCenteredOverlayTopClearanceDp(
                baseTopClearanceDp = baseTopClearanceDp,
                topSafeAreaInsetDp = statusBarDp,
                containerWidthDp = 886.dp,
                centeredWidthDp = pillWidthDp,
                clearanceGapDp = 8.dp,
                useContentRelativeWidth = true,
            ),
        )
    }

    @Test
    fun resolveRegionalTopLeadingExclusionClampPx_handlesZeroIntersectionAndLtrRtlMirroring() {
        val baseSafeTopPx = 24f
        val clearanceTopPx = 128f
        val occupiedWidthPx = 446f
        val containerWidthPx = 1024f

        // Zero clearance is a no-op.
        assertEquals(
            baseSafeTopPx,
            resolveRegionalTopLeadingExclusionClampPx(
                baseSafeTopPx = baseSafeTopPx,
                overlayLeftPx = 100f,
                overlayRightPx = 200f,
                containerWidthPx = containerWidthPx,
                leadingOccupiedWidthPx = 0f,
                leadingClearanceTopPx = clearanceTopPx,
                layoutDirection = LayoutDirection.Ltr,
            ),
            0.01f,
        )

        // LTR: upper-left intersects [0, 446] -> clamped to 128f; upper-right [600, 700] -> stays at 24f.
        assertEquals(
            clearanceTopPx,
            resolveRegionalTopLeadingExclusionClampPx(
                baseSafeTopPx = baseSafeTopPx,
                overlayLeftPx = 100f,
                overlayRightPx = 260f,
                containerWidthPx = containerWidthPx,
                leadingOccupiedWidthPx = occupiedWidthPx,
                leadingClearanceTopPx = clearanceTopPx,
                layoutDirection = LayoutDirection.Ltr,
            ),
            0.01f,
        )
        assertEquals(
            baseSafeTopPx,
            resolveRegionalTopLeadingExclusionClampPx(
                baseSafeTopPx = baseSafeTopPx,
                overlayLeftPx = 600f,
                overlayRightPx = 760f,
                containerWidthPx = containerWidthPx,
                leadingOccupiedWidthPx = occupiedWidthPx,
                leadingClearanceTopPx = clearanceTopPx,
                layoutDirection = LayoutDirection.Ltr,
            ),
            0.01f,
        )

        // RTL: exclusion mirrors to [578, 1024]. Upper-left [100, 260] -> stays at 24f; upper-right [600, 760] -> 128f.
        assertEquals(
            baseSafeTopPx,
            resolveRegionalTopLeadingExclusionClampPx(
                baseSafeTopPx = baseSafeTopPx,
                overlayLeftPx = 100f,
                overlayRightPx = 260f,
                containerWidthPx = containerWidthPx,
                leadingOccupiedWidthPx = occupiedWidthPx,
                leadingClearanceTopPx = clearanceTopPx,
                layoutDirection = LayoutDirection.Rtl,
            ),
            0.01f,
        )
        assertEquals(
            clearanceTopPx,
            resolveRegionalTopLeadingExclusionClampPx(
                baseSafeTopPx = baseSafeTopPx,
                overlayLeftPx = 600f,
                overlayRightPx = 760f,
                containerWidthPx = containerWidthPx,
                leadingOccupiedWidthPx = occupiedWidthPx,
                leadingClearanceTopPx = clearanceTopPx,
                layoutDirection = LayoutDirection.Rtl,
            ),
            0.01f,
        )
    }

    @Test
    fun computeRadialMenuAnchor_clampsLeadingPicksBelowCanopyWhileKeepingTrailingPicksAtTopEdge() {
        val marginPx = 115f
        val safeTopPx = 24f
        val clearanceTopPx = 128f
        val occupiedWidthPx = 446f
        val viewportWidthPx = 1024f
        val viewportHeightPx = 600f

        // LTR upper-left pick intersects [0, 446] -> centerY clamps to 128 + 115 = 243f.
        val (_, ltrLeadingY) = computeRadialMenuAnchor(
            tapXPx = 200f,
            tapYPx = 40f,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            marginPx = marginPx,
            safeTopPx = safeTopPx,
            layoutDirection = LayoutDirection.Ltr,
            topLeadingClearanceWidthPx = occupiedWidthPx,
            topLeadingClearanceHeightPx = clearanceTopPx,
        )
        assertEquals(clearanceTopPx + marginPx, ltrLeadingY, 0.01f)

        // LTR upper-right pick [750 - 115 = 635, 865] clears [0, 446] -> centerY stays at 24 + 115 = 139f.
        val (_, ltrTrailingY) = computeRadialMenuAnchor(
            tapXPx = 750f,
            tapYPx = 40f,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            marginPx = marginPx,
            safeTopPx = safeTopPx,
            layoutDirection = LayoutDirection.Ltr,
            topLeadingClearanceWidthPx = occupiedWidthPx,
            topLeadingClearanceHeightPx = clearanceTopPx,
        )
        assertEquals(safeTopPx + marginPx, ltrTrailingY, 0.01f)

        // RTL mirrors: upper-right pick clamps to 243f, upper-left pick stays at 139f.
        val (_, rtlLeadingY) = computeRadialMenuAnchor(
            tapXPx = 750f,
            tapYPx = 40f,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            marginPx = marginPx,
            safeTopPx = safeTopPx,
            layoutDirection = LayoutDirection.Rtl,
            topLeadingClearanceWidthPx = occupiedWidthPx,
            topLeadingClearanceHeightPx = clearanceTopPx,
        )
        assertEquals(clearanceTopPx + marginPx, rtlLeadingY, 0.01f)

        val (_, rtlTrailingY) = computeRadialMenuAnchor(
            tapXPx = 200f,
            tapYPx = 40f,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            marginPx = marginPx,
            safeTopPx = safeTopPx,
            layoutDirection = LayoutDirection.Rtl,
            topLeadingClearanceWidthPx = occupiedWidthPx,
            topLeadingClearanceHeightPx = clearanceTopPx,
        )
        assertEquals(safeTopPx + marginPx, rtlTrailingY, 0.01f)
    }
}
