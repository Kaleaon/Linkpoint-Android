package app.linkpoint.viewer.ui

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
}
