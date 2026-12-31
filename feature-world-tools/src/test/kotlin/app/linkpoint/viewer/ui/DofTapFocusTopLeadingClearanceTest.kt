package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DofTapFocusTopLeadingClearanceTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun computeDofMarkerOffsetPx_clampsLeadingMarkersBelowCanopyAndKeepsTrailingAtSafeTop() {
        val widthPx = 1024f
        val heightPx = 600f
        val reticleSizePx = 80f
        val safeTopPx = 24f
        val clearanceTopPx = 128f
        val clearanceWidthPx = 446f

        // Zero clearance is a no-op.
        val zeroClearanceOffset = computeDofMarkerOffsetPx(
            normX = 0.15f,
            normY = 0.05f,
            widthPx = widthPx,
            heightPx = heightPx,
            reticleSizePx = reticleSizePx,
            measuredWidthPx = 96,
            measuredHeightPx = 112,
            safeInsetLeftPx = 74f,
            safeInsetTopPx = safeTopPx,
            topLeadingClearanceWidthPx = 0f,
            topLeadingClearanceHeightPx = clearanceTopPx,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(24, zeroClearanceOffset.y)

        // LTR upper-left marker intersects [0, 446] -> clamps y to 128.
        val ltrLeadingOffset = computeDofMarkerOffsetPx(
            normX = 0.15f,
            normY = 0.05f,
            widthPx = widthPx,
            heightPx = heightPx,
            reticleSizePx = reticleSizePx,
            measuredWidthPx = 96,
            measuredHeightPx = 112,
            safeInsetLeftPx = 74f,
            safeInsetTopPx = safeTopPx,
            topLeadingClearanceWidthPx = clearanceWidthPx,
            topLeadingClearanceHeightPx = clearanceTopPx,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(128, ltrLeadingOffset.y)

        // LTR upper-right marker does not intersect [0, 446] -> stays at safeTopPx (24).
        val ltrTrailingOffset = computeDofMarkerOffsetPx(
            normX = 0.80f,
            normY = 0.05f,
            widthPx = widthPx,
            heightPx = heightPx,
            reticleSizePx = reticleSizePx,
            measuredWidthPx = 96,
            measuredHeightPx = 112,
            safeInsetLeftPx = 74f,
            safeInsetTopPx = safeTopPx,
            topLeadingClearanceWidthPx = clearanceWidthPx,
            topLeadingClearanceHeightPx = clearanceTopPx,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(24, ltrTrailingOffset.y)

        // RTL mirrors exclusion to [578, 1024]: upper-right clamps to 128, upper-left stays at 24.
        val rtlLeadingOffset = computeDofMarkerOffsetPx(
            normX = 0.80f,
            normY = 0.05f,
            widthPx = widthPx,
            heightPx = heightPx,
            reticleSizePx = reticleSizePx,
            measuredWidthPx = 96,
            measuredHeightPx = 112,
            safeInsetRightPx = 74f,
            safeInsetTopPx = safeTopPx,
            topLeadingClearanceWidthPx = clearanceWidthPx,
            topLeadingClearanceHeightPx = clearanceTopPx,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertEquals(128, rtlLeadingOffset.y)

        val rtlTrailingOffset = computeDofMarkerOffsetPx(
            normX = 0.15f,
            normY = 0.05f,
            widthPx = widthPx,
            heightPx = heightPx,
            reticleSizePx = reticleSizePx,
            measuredWidthPx = 96,
            measuredHeightPx = 112,
            safeInsetRightPx = 74f,
            safeInsetTopPx = safeTopPx,
            topLeadingClearanceWidthPx = clearanceWidthPx,
            topLeadingClearanceHeightPx = clearanceTopPx,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertEquals(24, rtlTrailingOffset.y)
    }
}
