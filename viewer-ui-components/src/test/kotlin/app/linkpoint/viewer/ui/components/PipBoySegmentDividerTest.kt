package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PipBoySegmentDividerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun ltrPlacesDividerOnPhysicalRightEdge() {
        assertEquals(
            98.5f,
            resolvePipBoySegmentDividerLeftPx(
                segmentWidthPx = 100f,
                strokeWidthPx = 1.5f,
                layoutDirection = LayoutDirection.Ltr,
            ),
            0.001f,
        )
    }

    @Test
    fun rtlPlacesDividerOnPhysicalLeftEdge() {
        assertEquals(
            0f,
            resolvePipBoySegmentDividerLeftPx(
                segmentWidthPx = 100f,
                strokeWidthPx = 1.5f,
                layoutDirection = LayoutDirection.Rtl,
            ),
            0.001f,
        )
    }

    @Test
    fun narrowAndZeroWidthSegmentsClampToZeroWithoutNegativeOffsets() {
        assertEquals(
            0f,
            resolvePipBoySegmentDividerLeftPx(
                segmentWidthPx = 1f,
                strokeWidthPx = 3f,
                layoutDirection = LayoutDirection.Ltr,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            resolvePipBoySegmentDividerLeftPx(
                segmentWidthPx = 0f,
                strokeWidthPx = 3f,
                layoutDirection = LayoutDirection.Ltr,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            resolvePipBoySegmentDividerLeftPx(
                segmentWidthPx = 0f,
                strokeWidthPx = 3f,
                layoutDirection = LayoutDirection.Rtl,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            resolvePipBoySegmentDividerLeftPx(
                segmentWidthPx = 1f,
                strokeWidthPx = 3f,
                layoutDirection = LayoutDirection.Rtl,
            ),
            0.001f,
        )
    }
}
