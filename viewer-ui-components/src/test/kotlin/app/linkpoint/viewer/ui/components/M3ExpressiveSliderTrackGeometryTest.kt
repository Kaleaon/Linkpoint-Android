package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class M3ExpressiveSliderTrackGeometryTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun handleWidthNarrowsOnlyWhenEnabledAndPressedOrDragged() {
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = true, isPressed = false, isDragged = false),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = true, isPressed = true, isDragged = false),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = true, isPressed = false, isDragged = true),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = true, isPressed = true, isDragged = true),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = false, isPressed = true, isDragged = false),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = false, isPressed = false, isDragged = true),
        )
    }

    @Test
    fun splitTrackGeometrySplitsActiveAndInactiveSegmentsAroundThumbInLtr() {
        val geometry = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )

        assertEquals(100f, geometry.thumbCenterX, 0.001f)
        assertEquals(92f, geometry.gapStartX, 0.001f)
        assertEquals(108f, geometry.gapEndX, 0.001f)

        assertTrue(geometry.activeSegment.isVisible)
        assertEquals(0f, geometry.activeSegment.startX, 0.001f)
        assertEquals(92f, geometry.activeSegment.width, 0.001f)
        assertEquals(92f, geometry.activeSegment.endX, 0.001f)

        assertTrue(geometry.inactiveSegment.isVisible)
        assertEquals(108f, geometry.inactiveSegment.startX, 0.001f)
        assertEquals(92f, geometry.inactiveSegment.width, 0.001f)
        assertEquals(200f, geometry.inactiveSegment.endX, 0.001f)
    }

    @Test
    fun splitTrackGeometryMirrorsActiveAndInactiveSegmentsInRtl() {
        val geometry = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.25f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = true,
        )

        assertEquals(150f, geometry.thumbCenterX, 0.001f)
        assertEquals(142f, geometry.gapStartX, 0.001f)
        assertEquals(158f, geometry.gapEndX, 0.001f)

        assertTrue(geometry.activeSegment.isVisible)
        assertEquals(158f, geometry.activeSegment.startX, 0.001f)
        assertEquals(42f, geometry.activeSegment.width, 0.001f)
        assertEquals(200f, geometry.activeSegment.endX, 0.001f)

        assertTrue(geometry.inactiveSegment.isVisible)
        assertEquals(0f, geometry.inactiveSegment.startX, 0.001f)
        assertEquals(142f, geometry.inactiveSegment.width, 0.001f)
        assertEquals(142f, geometry.inactiveSegment.endX, 0.001f)
    }

    @Test
    fun splitTrackGeometryClampsEndpointsAtZeroAndOneInLtrAndRtl() {
        val ltrZero = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertFalse(ltrZero.activeSegment.isVisible)
        assertEquals(0f, ltrZero.activeSegment.width, 0.001f)
        assertTrue(ltrZero.inactiveSegment.isVisible)
        assertEquals(8f, ltrZero.inactiveSegment.startX, 0.001f)
        assertEquals(192f, ltrZero.inactiveSegment.width, 0.001f)

        val ltrOne = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 1f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertTrue(ltrOne.activeSegment.isVisible)
        assertEquals(0f, ltrOne.activeSegment.startX, 0.001f)
        assertEquals(192f, ltrOne.activeSegment.width, 0.001f)
        assertFalse(ltrOne.inactiveSegment.isVisible)
        assertEquals(0f, ltrOne.inactiveSegment.width, 0.001f)

        val rtlZero = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = true,
        )
        assertFalse(rtlZero.activeSegment.isVisible)
        assertEquals(0f, rtlZero.activeSegment.width, 0.001f)
        assertTrue(rtlZero.inactiveSegment.isVisible)
        assertEquals(0f, rtlZero.inactiveSegment.startX, 0.001f)
        assertEquals(192f, rtlZero.inactiveSegment.width, 0.001f)

        val rtlOne = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 1f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = true,
        )
        assertTrue(rtlOne.activeSegment.isVisible)
        assertEquals(8f, rtlOne.activeSegment.startX, 0.001f)
        assertEquals(192f, rtlOne.activeSegment.width, 0.001f)
        assertFalse(rtlOne.inactiveSegment.isVisible)
        assertEquals(0f, rtlOne.inactiveSegment.width, 0.001f)
    }

    @Test
    fun splitTrackGeometryHandlesDegenerateAndNarrowTracksSafely() {
        val zeroTrack = resolveSplitSliderTrackGeometry(
            trackWidthPx = 0f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertFalse(zeroTrack.activeSegment.isVisible)
        assertFalse(zeroTrack.inactiveSegment.isVisible)

        val nanTrack = resolveSplitSliderTrackGeometry(
            trackWidthPx = Float.NaN,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertFalse(nanTrack.activeSegment.isVisible)
        assertFalse(nanTrack.inactiveSegment.isVisible)

        val narrowTrack = resolveSplitSliderTrackGeometry(
            trackWidthPx = 10f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertFalse(narrowTrack.activeSegment.isVisible)
        assertFalse(narrowTrack.inactiveSegment.isVisible)
        assertEquals(0f, narrowTrack.gapStartX, 0.001f)
        assertEquals(10f, narrowTrack.gapEndX, 0.001f)
    }
}
