package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RailOverflowScrollPolicyTest {
    @Test
    fun finalOverflowStepSnapsToTrueEdgeInsteadOfHidingWithinThreshold() {
        assertEquals(150f, resolveRailOverflowScrollDelta(100, 250, 144f, 12), 0f)
        assertEquals(146f, resolveRailOverflowScrollDelta(104, 250, 144f, 2), 0f)
        assertEquals(-146f, resolveRailOverflowScrollDelta(146, 250, -144f, 2), 0f)
        assertEquals(-150f, resolveRailOverflowScrollDelta(150, 250, -144f, 12), 0f)
        assertEquals(130f, resolveRailOverflowScrollDelta(120, 250, 144f, 12), 0f)
        assertEquals(-130f, resolveRailOverflowScrollDelta(130, 250, -144f, 12), 0f)
    }

    @Test
    fun normalStepsAndInvalidTargetsRemainBounded() {
        assertEquals(144f, resolveRailOverflowScrollDelta(0, 500, 144f, 12), 0f)
        assertEquals(-144f, resolveRailOverflowScrollDelta(500, 500, -144f, 12), 0f)
        assertEquals(0f, resolveRailOverflowScrollDelta(500, 500, 144f, 12), 0f)
        assertEquals(0f, resolveRailOverflowScrollDelta(0, 500, -144f, 12), 0f)
        assertEquals(0f, resolveRailOverflowScrollDelta(0, 0, 144f, 12), 0f)
        assertEquals(0f, resolveRailOverflowScrollDelta(0, Int.MAX_VALUE, 144f, 12), 0f)
        assertEquals(0f, resolveRailOverflowScrollDelta(0, 500, Float.NaN, 12), 0f)
    }
}
