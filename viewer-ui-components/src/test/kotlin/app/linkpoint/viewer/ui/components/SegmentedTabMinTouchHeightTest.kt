package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentedTabMinTouchHeightTest {
    @Test
    fun explicitHeightBelow48IsFloored() {
        assertEquals(48.dp, segmentedTabMinTouchHeight(40.dp, 45.dp))
        assertEquals(48.dp, segmentedTabMinTouchHeight(48.dp, 32.dp))
    }

    @Test
    fun noExplicitHeightStillFloorsAt48() {
        assertEquals(48.dp, segmentedTabMinTouchHeight(40.dp, null))
        assertEquals(56.dp, segmentedTabMinTouchHeight(56.dp, null))
    }

    @Test
    fun largerExplicitOrDensityHeightWins() {
        assertEquals(56.dp, segmentedTabMinTouchHeight(48.dp, 56.dp))
        assertEquals(64.dp, segmentedTabMinTouchHeight(64.dp, 48.dp))
        assertEquals(48.dp, segmentedTabMinTouchHeight(48.dp, 48.dp))
    }
}
