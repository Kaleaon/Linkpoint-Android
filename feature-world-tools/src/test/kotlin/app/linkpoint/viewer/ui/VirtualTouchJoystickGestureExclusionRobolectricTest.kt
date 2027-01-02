package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VirtualTouchJoystickGestureExclusionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun enabledJoystickRegistersScopedSystemGestureExclusionAndDisabledClearsIt() {
        var hostView: View? = null
        var inputEnabled by mutableStateOf(true)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                VirtualTouchJoystick(
                    horizontalMode = JoystickHorizontalMode.TURN,
                    onStateChanged = {},
                    diameter = 136.dp,
                    inputEnabled = inputEnabled,
                )
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val joystickNode = composeRule.onNodeWithTag("world_touch_joystick")
        val _ = joystickNode.assertIsDisplayed()
        val joystickBounds = joystickNode.getUnclippedBoundsInRoot()

        val enabledRects = view.systemGestureExclusionRects
        assertNotNull(enabledRects)
        assertEquals("Expected one systemGestureExclusion rect for enabled joystick", 1, enabledRects.size)
        val rect = enabledRects.single()
        val expectedWidthPx = (joystickBounds.right.value - joystickBounds.left.value) * density
        val expectedHeightPx = (joystickBounds.bottom.value - joystickBounds.top.value) * density
        assertTrue(
            "Exclusion rect width (${rect.width()}) should match joystick width ($expectedWidthPx)",
            abs(rect.width() - expectedWidthPx) <= 2f,
        )
        assertTrue(
            "Exclusion rect height (${rect.height()}) should match joystick height ($expectedHeightPx)",
            abs(rect.height() - expectedHeightPx) <= 2f,
        )
        assertTrue(
            "Joystick exclusion height (${rect.height() / density}dp) must stay under 200dp cap",
            rect.height() / density <= 200f,
        )

        inputEnabled = false
        composeRule.waitForIdle()

        val disabledRects = view.systemGestureExclusionRects
        assertTrue(
            "Disabled joystick must not retain systemGestureExclusion rects, found $disabledRects",
            disabledRects.isEmpty(),
        )
    }
}
