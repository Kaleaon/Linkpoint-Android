package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class M3ExpressiveSwitchGeometryTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun uncheckedCheckedAndPressedThumbsStayConcentricWithPillEndcaps() {
        val unchecked = resolveM3ExpressiveSwitchGeometry(
            checked = false,
            enabled = true,
            pressed = false,
            borderWidth = 1.dp,
        )
        assertEquals(52.dp, unchecked.trackWidth)
        assertEquals(32.dp, unchecked.trackHeight)
        assertEquals(16.dp, unchecked.thumbSize)
        assertEquals(8.dp, unchecked.horizontalInset)
        assertEquals(16.dp, unchecked.horizontalInset + unchecked.thumbSize / 2f)

        val checked = resolveM3ExpressiveSwitchGeometry(
            checked = true,
            enabled = true,
            pressed = false,
            borderWidth = 1.dp,
        )
        assertEquals(24.dp, checked.thumbSize)
        assertEquals(4.dp, checked.horizontalInset)
        assertEquals(36.dp, checked.trackWidth - checked.horizontalInset - checked.thumbSize / 2f)

        val pressedUnchecked = resolveM3ExpressiveSwitchGeometry(
            checked = false,
            enabled = true,
            pressed = true,
            borderWidth = 1.dp,
        )
        assertEquals(28.dp, pressedUnchecked.thumbSize)
        assertEquals(2.dp, pressedUnchecked.horizontalInset)
        assertEquals(16.dp, pressedUnchecked.horizontalInset + pressedUnchecked.thumbSize / 2f)

        val pressedChecked = resolveM3ExpressiveSwitchGeometry(
            checked = true,
            enabled = true,
            pressed = true,
            borderWidth = 2.dp,
        )
        assertEquals(28.dp, pressedChecked.thumbSize)
        assertEquals(2.dp, pressedChecked.horizontalInset)
        assertEquals(36.dp, pressedChecked.trackWidth - pressedChecked.horizontalInset - pressedChecked.thumbSize / 2f)
    }

    @Test
    fun disabledSwitchDoesNotExpandWhenPressed() {
        val disabledUncheckedPressed = resolveM3ExpressiveSwitchGeometry(
            checked = false,
            enabled = false,
            pressed = true,
            borderWidth = 1.dp,
        )
        assertEquals(16.dp, disabledUncheckedPressed.thumbSize)
        assertEquals(8.dp, disabledUncheckedPressed.horizontalInset)

        val disabledCheckedPressed = resolveM3ExpressiveSwitchGeometry(
            checked = true,
            enabled = false,
            pressed = true,
            borderWidth = 1.dp,
        )
        assertEquals(24.dp, disabledCheckedPressed.thumbSize)
        assertEquals(4.dp, disabledCheckedPressed.horizontalInset)
    }

    @Test
    fun thickBorderClampsPressedThumbAndInsetWithoutOverlappingBorder() {
        val custom3dpPressed = resolveM3ExpressiveSwitchGeometry(
            checked = false,
            enabled = true,
            pressed = true,
            borderWidth = 3.dp,
        )
        assertEquals(26.dp, custom3dpPressed.maxThumbSize)
        assertEquals(26.dp, custom3dpPressed.thumbSize)
        assertEquals(3.dp, custom3dpPressed.horizontalInset)
        assertTrue(custom3dpPressed.horizontalInset >= 3.dp)
        assertEquals(16.dp, custom3dpPressed.horizontalInset + custom3dpPressed.thumbSize / 2f)

        val custom3dpChecked = resolveM3ExpressiveSwitchGeometry(
            checked = true,
            enabled = true,
            pressed = false,
            borderWidth = 3.dp,
        )
        assertEquals(24.dp, custom3dpChecked.thumbSize)
        assertEquals(4.dp, custom3dpChecked.horizontalInset)
        assertTrue(custom3dpChecked.horizontalInset >= 3.dp)

        val negativeBorderInset = resolveM3ExpressiveSwitchHorizontalInset(
            thumbSize = 16.dp,
            borderWidth = (-2).dp,
        )
        assertEquals(8.dp, negativeBorderInset)
    }
}
