package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.view.KeyEvent as AndroidKeyEvent

@RunWith(RobolectricTestRunner::class)
class LinkpointInlineTextFieldWorldInputIntegrationRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun readOnlyFocusAllowsWorldKeyDispatchWhileEditableFocusBlocksMovement() {
        val worldInput = WorldInputController().apply {
            worldActive = true
            viewportFocused = true
            overlayOpen = false
        }

        var editableText by mutableStateOf("hello")

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        LinkpointInlineTextField(
                            value = "read-only value",
                            onValueChange = {},
                            fieldLabel = "Read-only field",
                            readOnly = true,
                            inputModifier = Modifier.testTag("readonly_inline_input"),
                        )
                        LinkpointInlineTextField(
                            value = editableText,
                            onValueChange = { editableText = it },
                            fieldLabel = "Editable field",
                            readOnly = false,
                            inputModifier = Modifier.testTag("editable_inline_input"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(worldInput.textInputFocused)
        assertEquals(0, worldInput.activeTextInputFocusCount)

        val readOnlyInput = composeRule.onNodeWithTag("readonly_inline_input")
        val _ = readOnlyInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = readOnlyInput.assertIsFocused()
        assertFalse(worldInput.textInputFocused)
        assertEquals(0, worldInput.activeTextInputFocusCount)
        assertTrue(worldInput.dispatchKeyDirect(AndroidKeyEvent.KEYCODE_W, down = true))
        worldInput.clearHeld()

        val editableInput = composeRule.onNodeWithTag("editable_inline_input")
        val _ = editableInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = editableInput.assertIsFocused()
        assertTrue(worldInput.textInputFocused)
        assertEquals(1, worldInput.activeTextInputFocusCount)
        assertFalse(worldInput.dispatchKeyDirect(AndroidKeyEvent.KEYCODE_W, down = true))
    }
}
