package app.linkpoint.viewer.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure JVM unit tests for [computeSecondaryHudOverlayScaleTokens] and
 * [SecondaryHudOverlayScaleTokens] verifying clamped scale bounds, `48.dp` touch-target floor,
 * icon scaling, and proportional typography scaling.
 */
class SecondaryHudOverlayScaleTokensTest {

    @Test
    fun tokensClampScaleAndPreserve48DpTouchTargetFloor() {
        val compact = computeSecondaryHudOverlayScaleTokens(scale = 0.50f, baseIconSize = 20.dp)
        assertEquals(0.75f, compact.clampedScale, 0.001f)
        assertEquals(HUD_MIN_TOUCH_TARGET, compact.touchTargetMinSize)
        assertEquals(15.dp, compact.iconSize)
        assertEquals(18.dp, compact.scaledIconSize(24.dp))

        val normal = computeSecondaryHudOverlayScaleTokens(scale = 1.0f, baseIconSize = 20.dp)
        assertEquals(1.0f, normal.clampedScale, 0.001f)
        assertEquals(48.dp, normal.touchTargetMinSize)
        assertEquals(20.dp, normal.iconSize)
        assertEquals(24.dp, normal.scaledIconSize(24.dp))

        val large = computeSecondaryHudOverlayScaleTokens(scale = 1.80f, baseIconSize = 20.dp)
        assertEquals(1.40f, large.clampedScale, 0.001f)
        assertEquals((48f * 1.40f).dp, large.touchTargetMinSize)
        assertEquals((20f * 1.40f).dp, large.iconSize)
        assertEquals((24f * 1.40f).dp, large.scaledIconSize(24.dp))
    }

    @Test
    fun scaleTextStyleScalesProportionallyAndRespectsMinMetadataFloor() {
        val base = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)

        val compact = computeSecondaryHudOverlayScaleTokens(scale = 0.75f).scaleTextStyle(base)
        assertEquals(9.sp, compact.fontSize)
        assertEquals(12.sp, compact.lineHeight)

        val compactWithFloor = computeSecondaryHudOverlayScaleTokens(
            scale = 0.75f,
            minMetadataDp = 11,
        ).scaleTextStyle(base)
        assertEquals(11.sp, compactWithFloor.fontSize)

        val enlarged = computeSecondaryHudOverlayScaleTokens(scale = 1.40f).scaleTextStyle(base)
        assertEquals((12f * 1.40f).sp, enlarged.fontSize)
        assertEquals((16f * 1.40f).sp, enlarged.lineHeight)
    }
}
