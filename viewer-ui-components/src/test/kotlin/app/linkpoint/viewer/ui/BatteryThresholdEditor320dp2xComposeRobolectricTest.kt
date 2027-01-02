package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose layout tests at `320dp` compact width and `2.0x` font scale
 * verifying that [BatteryThresholdEditor] stacks its label above the 48dp stepper controls
 * without clipping or overlapping.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h533dp")
class BatteryThresholdEditor320dp2xComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val viewportWidth = 320.dp

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    private fun assertReadableWithinViewport(name: String, bounds: DpRect) {
        assertTrue("Expected $name width > 0.dp, actual=${bounds.width}", bounds.width > 0.dp)
        assertTrue("Expected $name height > 0.dp, actual=${bounds.height}", bounds.height > 0.dp)
        assertTrue("Expected $name left >= 0.dp, actual=${bounds.left} ($bounds)", bounds.left >= -1.dp)
        assertTrue("Expected $name right <= $viewportWidth, actual=${bounds.right} ($bounds)", bounds.right <= viewportWidth + 1.dp)
    }

    @Test
    fun batteryThresholdEditor_stacksLabelAbove48dpStepperAt320dpAnd2xFontScale() {
        var threshold by mutableIntStateOf(25)
        val labelText = "Pause background automation below battery level"

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(viewportWidth)
                            .padding(12.dp),
                    ) {
                        BatteryThresholdEditor(
                            label = labelText,
                            value = threshold,
                            onValueChange = { threshold = it },
                            tagPrefix = "battery_pause",
                        )
                    }
                }
            }
        }

        val labelNode = composeRule.onNodeWithText(labelText)
        val _ = labelNode.assertIsDisplayed()
        val labelBounds = labelNode.getUnclippedBoundsInRoot()
        assertReadableWithinViewport("battery_label", labelBounds)

        val minusNode = composeRule.onNodeWithTag("battery_pause_minus")
        val _ = minusNode.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val minusBounds = minusNode.getUnclippedBoundsInRoot()
        assertReadableWithinViewport("battery_pause_minus", minusBounds)

        val valueNode = composeRule.onNodeWithTag("battery_pause_value")
        val _ = valueNode.assertIsDisplayed()
        val valueBounds = valueNode.getUnclippedBoundsInRoot()
        assertReadableWithinViewport("battery_pause_value", valueBounds)

        val plusNode = composeRule.onNodeWithTag("battery_pause_plus")
        val _ = plusNode.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val plusBounds = plusNode.getUnclippedBoundsInRoot()
        assertReadableWithinViewport("battery_pause_plus", plusBounds)

        assertTrue(
            "Expected label (${labelBounds.width}) to keep generous width above stacked stepper",
            labelBounds.width >= 200.dp,
        )
        assertTrue(
            "Expected minus button (${minusBounds.top}) to stack below label (${labelBounds.bottom})",
            minusBounds.top >= labelBounds.bottom - 1.dp,
        )
        assertFalse("Label and minus button must not overlap", rectsOverlap(labelBounds, minusBounds))
        assertFalse("Label and value text must not overlap", rectsOverlap(labelBounds, valueBounds))
        assertFalse("Label and plus button must not overlap", rectsOverlap(labelBounds, plusBounds))

        val _ = plusNode.performClick()
        assertEquals(30, threshold)
        val _ = minusNode.performClick()
        assertEquals(25, threshold)
    }
}
