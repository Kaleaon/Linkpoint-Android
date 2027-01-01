package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WinampFaderBevelComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun winampFaderThumbInvertsBevelOnPressAndDragWhenEnabledAndStaysRaisedWhenDisabled() {
        var sliderValue by mutableFloatStateOf(0.5f)
        var enabled by mutableStateOf(true)
        val interactionSource = MutableInteractionSource()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.WINAMP,
            ) {
                Box(modifier = Modifier.width(240.dp).padding(12.dp)) {
                    SkinSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        enabled = enabled,
                        interactionSource = interactionSource,
                        modifier = Modifier.fillMaxWidth().testTag("winamp_fader_slider"),
                    )
                }
            }
        }

        fun thumbBevel(): Bevel3DFrameElement {
            val bevels = composeRule.onNodeWithTag("skin_slider_thumb_winamp", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("WINAMP_FADER thumb must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        composeRule.waitForIdle()
        assertFalse("Idle WINAMP_FADER thumb must be raised", thumbBevel().sunken)

        // Enabled press -> sunken, release -> raised
        val press = PressInteraction.Press(Offset.Zero)
        assertTrue(interactionSource.tryEmit(press))
        composeRule.waitForIdle()
        assertTrue("Pressed enabled WINAMP_FADER thumb must invert to sunken", thumbBevel().sunken)
        assertTrue(interactionSource.tryEmit(PressInteraction.Release(press)))
        composeRule.waitForIdle()
        assertFalse("Released enabled WINAMP_FADER thumb must restore to raised", thumbBevel().sunken)

        // Enabled drag -> sunken, stop -> raised
        val dragStart = DragInteraction.Start()
        assertTrue(interactionSource.tryEmit(dragStart))
        composeRule.waitForIdle()
        assertTrue("Dragged enabled WINAMP_FADER thumb must invert to sunken", thumbBevel().sunken)
        assertTrue(interactionSource.tryEmit(DragInteraction.Stop(dragStart)))
        composeRule.waitForIdle()
        assertFalse("Stopped drag on WINAMP_FADER thumb must restore to raised", thumbBevel().sunken)

        // Enabled drag -> cancel -> raised
        val cancelledDrag = DragInteraction.Start()
        assertTrue(interactionSource.tryEmit(cancelledDrag))
        composeRule.waitForIdle()
        assertTrue("Second drag on WINAMP_FADER thumb must invert to sunken", thumbBevel().sunken)
        assertTrue(interactionSource.tryEmit(DragInteraction.Cancel(cancelledDrag)))
        composeRule.waitForIdle()
        assertFalse("Cancelled drag on WINAMP_FADER thumb must restore to raised", thumbBevel().sunken)

        // Disabled -> stays raised even under press or drag interactions
        enabled = false
        composeRule.waitForIdle()
        assertFalse("Idle disabled WINAMP_FADER thumb must be raised", thumbBevel().sunken)

        val disabledPress = PressInteraction.Press(Offset.Zero)
        assertTrue(interactionSource.tryEmit(disabledPress))
        composeRule.waitForIdle()
        assertFalse("Disabled WINAMP_FADER thumb must stay raised on press", thumbBevel().sunken)
        assertTrue(interactionSource.tryEmit(PressInteraction.Release(disabledPress)))
        composeRule.waitForIdle()

        val disabledDrag = DragInteraction.Start()
        assertTrue(interactionSource.tryEmit(disabledDrag))
        composeRule.waitForIdle()
        assertFalse("Disabled WINAMP_FADER thumb must stay raised on drag", thumbBevel().sunken)
        assertTrue(interactionSource.tryEmit(DragInteraction.Stop(disabledDrag)))
        composeRule.waitForIdle()
    }
}
