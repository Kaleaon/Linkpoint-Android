package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapHeaderLayoutTest {
    @Test
    fun largeTypeAndOsFontScaleCauseStackingWhenCoordinatesNeedMoreWidth() {
        assertFalse(shouldStackMinimapHeader(containerWidthDp = 200.dp, fontScale = 1f))
        assertTrue(shouldStackMinimapHeader(containerWidthDp = 200.dp, fontScale = 1f, largeTypeEnabled = true))
        assertTrue(shouldStackMinimapHeader(containerWidthDp = 200.dp, fontScale = 1.5f))
        assertTrue(shouldStackMinimapHeader(containerWidthDp = 200.dp, fontScale = 1.5f, largeTypeEnabled = true))
    }

    @Test
    fun headerStacksOnlyBelowMinimumCoordinateWidth() {
        // Two 48dp actions, 16dp padding, 80dp coordinate label.
        assertTrue(shouldStackMinimapHeader(containerWidthDp = 191.dp, fontScale = 1f))
        assertFalse(shouldStackMinimapHeader(containerWidthDp = 192.dp, fontScale = 1f))
        assertFalse(shouldStackMinimapHeader(containerWidthDp = 192.dp, fontScale = 0.75f))
    }

    @Test
    fun customActionCountPaddingAndLargeTypeKeepTheirExactThreshold() {
        // Three 48dp actions, 24dp padding, 80dp coordinate label.
        assertTrue(shouldStackMinimapHeader(247.dp, fontScale = 1f, buttonCount = 3, horizontalPaddingDp = 24.dp))
        assertFalse(shouldStackMinimapHeader(248.dp, fontScale = 1f, buttonCount = 3, horizontalPaddingDp = 24.dp))
        assertTrue(shouldStackMinimapHeader(275.dp, fontScale = 1f, buttonCount = 3, horizontalPaddingDp = 24.dp, largeTypeEnabled = true))
        assertFalse(shouldStackMinimapHeader(277.dp, fontScale = 1f, buttonCount = 3, horizontalPaddingDp = 24.dp, largeTypeEnabled = true))
    }
}
