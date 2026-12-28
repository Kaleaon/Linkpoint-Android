package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasMaxHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedMediaCanvasLayoutTest {
    @Test
    fun twoColumnStudioSpecCapsCanvasWidth() {
        assertEquals(0.75f, sharedMediaCanvasWidthFraction(twoColumn = true), 0.0f)
    }

    @Test
    fun singleColumnSpecKeepsFullCanvasWidth() {
        assertEquals(1.0f, sharedMediaCanvasWidthFraction(twoColumn = false), 0.0f)
    }

    @Test
    fun compactLandscape640x360CapsCanvasHeightBelow220DpAndPreservesAspectRatios() {
        val maxHeight = resolveViewportBoundedCanvasMaxHeight(windowHeight = 360.dp)
        assertTrue("Expected compact-height cap to be specified", maxHeight.isSpecified)
        assertTrue("Expected compact-height cap < 220.dp on 640x360dp, got $maxHeight", maxHeight < 220.dp)
        assertTrue("Expected compact-height cap >= 140.dp floor, got $maxHeight", maxHeight >= 140.dp)

        // Matching proportional widths for 1:1 parcel grid and 16:9 shared media stay inside 640dp
        val squareWidth = maxHeight * 1f
        val mediaWidth = maxHeight * (16f / 9f)
        assertEquals(maxHeight.value, squareWidth.value, 0.01f)
        assertTrue("Expected 16:9 width ($mediaWidth) <= 640.dp", mediaWidth <= 640.dp)
    }

    @Test
    fun compactHeightCapHonorsFloorAndNeverExceedsViewportHeight() {
        val shortLandscape = resolveViewportBoundedCanvasMaxHeight(
            windowHeight = 220.dp,
            compactHeightFraction = 0.55f,
            minCompactHeight = 140.dp,
        )
        assertEquals(140f, shortLandscape.value, 0.01f)

        val ultraShort = resolveViewportBoundedCanvasMaxHeight(
            windowHeight = 100.dp,
            compactHeightFraction = 0.55f,
            minCompactHeight = 140.dp,
        )
        assertEquals(100f, ultraShort.value, 0.01f)
    }

    @Test
    fun portraitPhoneAndTabletViewportsRemainUncapped() {
        for (height in listOf(480.dp, 768.dp, 800.dp, 891.dp, 1024.dp)) {
            val cap = resolveViewportBoundedCanvasMaxHeight(windowHeight = height)
            assertFalse("Expected $height to remain uncapped, got $cap", cap.isSpecified)
        }
        assertFalse(resolveViewportBoundedCanvasMaxHeight(windowHeight = Dp.Unspecified).isSpecified)
        assertFalse(resolveViewportBoundedCanvasMaxHeight(windowHeight = Dp.Infinity).isSpecified)
        assertFalse(resolveViewportBoundedCanvasMaxHeight(windowHeight = 0.dp).isSpecified)
    }
}
