package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class M3ExpressiveSliderComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun countBorderModifiers(layoutInfo: LayoutInfo): Int = layoutInfo.getModifierInfo().count { info ->
        info.modifier.javaClass.name.contains("BorderModifier")
    }

    @Test
    fun m3ExpressiveThumbHasNoSurfaceBorderAndNarrowsOnPressAndDrag() {
        val interactionSource = MutableInteractionSource()
        var enabled by mutableStateOf(true)
        var reduceMotion by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides reduceMotion) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Box(modifier = Modifier.width(220.dp)) {
                        SkinSlider(
                            value = 0.5f,
                            onValueChange = {},
                            enabled = enabled,
                            interactionSource = interactionSource,
                            modifier = Modifier.testTag("m3_expressive_slider_probe"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val thumbNode = composeRule.onNodeWithTag("skin_slider_thumb_m3_expressive", useUnmergedTree = true)
        val _ = thumbNode.assertExists()

        // Must not draw a hardcoded cs.surface border around the bar handle.
        assertEquals(
            "M3 Expressive slider thumb must not apply a BorderModifier halo",
            0,
            countBorderModifiers(thumbNode.fetchSemanticsNode().layoutInfo),
        )

        // Resting dimensions: 8.dp x 26.dp.
        val restingBounds = thumbNode.getBoundsInRoot()
        assertEquals(M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH.value, restingBounds.width.value, 0.5f)
        assertEquals(M3_EXPRESSIVE_SLIDER_HANDLE_HEIGHT.value, restingBounds.height.value, 0.5f)

        // Pressing narrows handle to 4.dp.
        val press = PressInteraction.Press(Offset.Zero)
        assertTrue(interactionSource.tryEmit(press))
        composeRule.waitForIdle()
        val pressedBounds = thumbNode.getBoundsInRoot()
        assertEquals(M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH.value, pressedBounds.width.value, 0.5f)

        // Releasing restores resting width.
        assertTrue(interactionSource.tryEmit(PressInteraction.Release(press)))
        composeRule.waitForIdle()
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH.value,
            thumbNode.getBoundsInRoot().width.value,
            0.5f,
        )

        // Dragging narrows handle to 4.dp.
        val drag = DragInteraction.Start()
        assertTrue(interactionSource.tryEmit(drag))
        composeRule.waitForIdle()
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH.value,
            thumbNode.getBoundsInRoot().width.value,
            0.5f,
        )

        // Disabling while dragged restores resting width immediately.
        composeRule.runOnUiThread { enabled = false }
        composeRule.waitForIdle()
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH.value,
            thumbNode.getBoundsInRoot().width.value,
            0.5f,
        )

        // Re-enabling with collapsed motion snaps immediately without waiting for animation frames.
        assertTrue(interactionSource.tryEmit(DragInteraction.Stop(drag)))
        composeRule.runOnUiThread {
            reduceMotion = true
            enabled = true
        }
        composeRule.waitForIdle()
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH.value,
            thumbNode.getBoundsInRoot().width.value,
            0.5f,
        )

        composeRule.mainClock.autoAdvance = false
        val reducedPress = PressInteraction.Press(Offset.Zero)
        assertTrue(interactionSource.tryEmit(reducedPress))
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH.value,
            thumbNode.getBoundsInRoot().width.value,
            0.5f,
        )
        assertTrue(interactionSource.tryEmit(PressInteraction.Release(reducedPress)))
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH.value,
            thumbNode.getBoundsInRoot().width.value,
            0.5f,
        )
    }

    @Test
    fun m3ExpressiveSplitTrackRendersAtEndpointsInLtrAndRtl() {
        var value by mutableFloatStateOf(0f)
        var direction by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Box(modifier = Modifier.width(220.dp)) {
                        SkinSlider(
                            value = value,
                            onValueChange = { value = it },
                            modifier = Modifier.testTag("m3_expressive_endpoint_slider"),
                        )
                    }
                }
            }
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            for (v in listOf(0f, 0.5f, 1f)) {
                composeRule.runOnUiThread {
                    direction = dir
                    value = v
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("skin_slider_track", useUnmergedTree = true).assertExists()
                val _ = composeRule.onNodeWithTag("skin_slider_thumb_m3_expressive", useUnmergedTree = true).assertExists()
            }
        }
    }

    @Test
    fun m3ExpressiveDiscreteSliderRendersTicksAcrossStepsInLtrAndRtl() {
        var value by mutableFloatStateOf(0f)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides direction,
                LocalHighContrastEnabled provides highContrast,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Box(modifier = Modifier.width(220.dp)) {
                        SkinSlider(
                            value = value,
                            onValueChange = { value = it },
                            valueRange = 0f..5f,
                            steps = 4,
                            modifier = Modifier.testTag("m3_expressive_discrete_slider"),
                        )
                    }
                }
            }
        }

        for (hc in listOf(false, true)) {
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                for (v in listOf(0f, 1f, 3f, 5f)) {
                    composeRule.runOnUiThread {
                        highContrast = hc
                        direction = dir
                        value = v
                    }
                    composeRule.waitForIdle()
                    val trackNode = composeRule.onNodeWithTag("skin_slider_track", useUnmergedTree = true)
                    val thumbNode = composeRule.onNodeWithTag("skin_slider_thumb_m3_expressive", useUnmergedTree = true)
                    val _ = trackNode.assertExists()
                    val _ = thumbNode.assertExists()
                    assertTrue(trackNode.getBoundsInRoot().width > 0.dp)
                    assertTrue(thumbNode.getBoundsInRoot().width > 0.dp)
                }
            }
        }
    }
}
