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
    fun zeroClearanceIsInactiveAndReturnsZeroRemainingHeight() {
        assertFalse(ShellTopLeadingClearance.Zero.isActive)
        assertFalse(ShellTopLeadingClearance(heightDp = 60.dp, widthDp = 0.dp).isActive)
        assertFalse(ShellTopLeadingClearance(heightDp = 0.dp, widthDp = 446.dp).isActive)
        assertEquals(
            0.dp,
            resolveRemainingTopLeadingClearanceDp(
                clearance = ShellTopLeadingClearance.Zero,
                alreadyAppliedTopInsetDp = 24.dp,
            ),
        )
    }

    @Test
    fun resolveRemainingTopLeadingClearanceSubtractsStatusBarWithoutDoubleCounting() {
        val canopyOnly = ShellTopLeadingClearance(heightDp = 84.dp, widthDp = 446.dp)
        assertEquals(
            60.dp,
            resolveRemainingTopLeadingClearanceDp(
                clearance = canopyOnly,
                alreadyAppliedTopInsetDp = 24.dp,
            ),
        )

        val canopyWithParcelAudio = ShellTopLeadingClearance(heightDp = 132.dp, widthDp = 446.dp)
        assertEquals(
            108.dp,
            resolveRemainingTopLeadingClearanceDp(
                clearance = canopyWithParcelAudio,
                alreadyAppliedTopInsetDp = 24.dp,
            ),
        )

        assertEquals(
            0.dp,
            resolveRemainingTopLeadingClearanceDp(
                clearance = ShellTopLeadingClearance(heightDp = 20.dp, widthDp = 446.dp),
                alreadyAppliedTopInsetDp = 24.dp,
            ),
        )
    }

    @Test
    fun centeredOverlayIntersectsTopLeadingClearanceOnlyWhenHorizontalBoundsOverlap() {
        val clearance = ShellTopLeadingClearance(heightDp = 84.dp, widthDp = 446.dp)

        // 720dp viewport: centered 460dp overlay starts at 130dp < 446dp -> intersects.
        assertTrue(
            doesCenteredOverlayIntersectTopLeadingClearance(
                clearance = clearance,
                containerWidthDp = 720.dp,
                overlayWidthDp = 460.dp,
            ),
        )

        // 1024dp viewport: centered 460dp overlay starts at 282dp < 446dp -> intersects.
        assertTrue(
            doesCenteredOverlayIntersectTopLeadingClearance(
                clearance = clearance,
                containerWidthDp = 1024.dp,
                overlayWidthDp = 460.dp,
            ),
        )

        // 1280dp viewport: centered 460dp overlay starts at 410dp < 446dp -> intersects.
        assertTrue(
            doesCenteredOverlayIntersectTopLeadingClearance(
                clearance = clearance,
                containerWidthDp = 1280.dp,
                overlayWidthDp = 460.dp,
            ),
        )

        // 1440dp viewport: centered 460dp overlay starts at 490dp >= 446dp -> clear.
        assertFalse(
            doesCenteredOverlayIntersectTopLeadingClearance(
                clearance = clearance,
                containerWidthDp = 1440.dp,
                overlayWidthDp = 460.dp,
            ),
        )

        // Post-rail HUD container (startOffset = 84dp, width = 1196dp on 1280dp tablet):
        // canopy ends at 446 - 84 = 362dp in container coords.
        // Narrow 220dp banner starts at 12 + (1172 - 220) / 2 = 488dp >= 362dp -> clear.
        assertFalse(
            doesCenteredOverlayIntersectTopLeadingClearance(
                clearance = clearance,
                containerWidthDp = 1196.dp,
                overlayWidthDp = 220.dp,
                containerStartOffsetDp = 84.dp,
                containerStartPaddingDp = 12.dp,
                containerEndPaddingDp = 12.dp,
            ),
        )

        // Post-rail HUD container on 1024dp tablet (startOffset = 84dp, width = 940dp):
        // canopy ends at 362dp in container coords; narrow 220dp banner starts at
        // 12 + (916 - 220) / 2 = 360dp < 362dp -> intersects.
        assertTrue(
            doesCenteredOverlayIntersectTopLeadingClearance(
                clearance = clearance,
                containerWidthDp = 940.dp,
                overlayWidthDp = 220.dp,
                containerStartOffsetDp = 84.dp,
                containerStartPaddingDp = 12.dp,
                containerEndPaddingDp = 12.dp,
            ),
        )
    }
}
