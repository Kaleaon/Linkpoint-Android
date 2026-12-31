package app.linkpoint.viewer.ui.components

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedTextFieldPasswordKeyboardOptionsRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolverAppliesPasswordDefaultsForUnspecifiedAndTextKeyboardTypes() {
        val fromDefault = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions.Default,
        )
        assertEquals(KeyboardType.Password, fromDefault.keyboardType)
        assertEquals(false, fromDefault.autoCorrectEnabled)

        val fromText = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
        )
        assertEquals(KeyboardType.Password, fromText.keyboardType)
        assertEquals(false, fromText.autoCorrectEnabled)
    }

    @Test
    fun resolverPreservesNumberPasswordCustomImeActionAndExplicitAutoCorrectOverride() {
        val numberPin = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done,
            ),
        )
        assertEquals(KeyboardType.NumberPassword, numberPin.keyboardType)
        assertEquals(ImeAction.Done, numberPin.imeAction)
        assertEquals(false, numberPin.autoCorrectEnabled)

        val customImeAction = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        assertEquals(KeyboardType.Password, customImeAction.keyboardType)
        assertEquals(ImeAction.Next, customImeAction.imeAction)
        assertEquals(false, customImeAction.autoCorrectEnabled)

        val explicitAutoCorrect = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = true),
        )
        assertEquals(KeyboardType.Password, explicitAutoCorrect.keyboardType)
        assertEquals(true, explicitAutoCorrect.autoCorrectEnabled)
    }

    @Test
    fun resolverLeavesNonPasswordFieldsUnchanged() {
        val plain = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Send)
        val resolved = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = VisualTransformation.None,
            keyboardOptions = plain,
        )
        assertEquals(plain, resolved)
    }

    @Test
    fun stringOverloadAppliesPasswordInputTypeAndPreservesNumberPasswordAndImeAction() {
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    ThemedTextField(
                        value = "secret",
                        onValueChange = {},
                        visualTransformation = PasswordVisualTransformation(),
                        accessibilityLabel = "Default password",
                        modifier = Modifier.testTag("string_default_password"),
                    )
                    ThemedTextField(
                        value = "123456",
                        onValueChange = {},
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                        accessibilityLabel = "PIN password",
                        modifier = Modifier.testTag("string_pin_password"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val defaultEditorInfo = focusAndCaptureEditorInfo(hostView, "string_default_password")
        assertPasswordTextInputType(defaultEditorInfo)

        val pinField = composeRule.onNodeWithTag("string_pin_password")
        val _ = pinField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        val pinEditorInfo = focusAndCaptureEditorInfo(hostView, "string_pin_password")
        assertNumberPasswordInputType(pinEditorInfo, EditorInfo.IME_ACTION_DONE)
    }

    @Test
    fun textFieldValueOverloadAppliesPasswordInputTypeAcrossStandardAndRetroLooks() {
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            Column {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedTextField(
                        value = TextFieldValue("secret"),
                        onValueChange = {},
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        accessibilityLabel = "Standard TFV password",
                        modifier = Modifier.testTag("tfv_standard_password"),
                    )
                }
                LinkpointTheme(
                    palette = Palettes.byKey("win95_classic"),
                    layout = LayoutPacks.WIN95,
                ) {
                    ThemedTextField(
                        value = TextFieldValue("987654"),
                        onValueChange = {},
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                        accessibilityLabel = "Retro TFV PIN password",
                        modifier = Modifier.testTag("tfv_retro_pin_password"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val standardField = composeRule.onNodeWithTag("tfv_standard_password")
        val _ = standardField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val standardEditorInfo = focusAndCaptureEditorInfo(hostView, "tfv_standard_password")
        assertPasswordTextInputType(standardEditorInfo)
        assertEquals(
            EditorInfo.IME_ACTION_NEXT,
            standardEditorInfo.imeOptions and EditorInfo.IME_MASK_ACTION,
        )

        val retroField = composeRule.onNodeWithTag("tfv_retro_pin_password")
        val _ = retroField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        val retroEditorInfo = focusAndCaptureEditorInfo(hostView, "tfv_retro_pin_password")
        assertNumberPasswordInputType(retroEditorInfo, EditorInfo.IME_ACTION_DONE)
    }

    private fun focusAndCaptureEditorInfo(hostView: View?, tag: String): EditorInfo {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = node.assertIsFocused()

        val view = checkNotNull(hostView) { "Expected host Compose View to be attached" }
        val editorInfo = EditorInfo()
        val connection = view.onCreateInputConnection(editorInfo)
        assertNotNull("Expected non-null InputConnection for focused field '$tag'", connection)
        return editorInfo
    }

    private fun assertPasswordTextInputType(editorInfo: EditorInfo) {
        val inputClass = editorInfo.inputType and InputType.TYPE_MASK_CLASS
        val variation = editorInfo.inputType and InputType.TYPE_MASK_VARIATION
        val flags = editorInfo.inputType and InputType.TYPE_MASK_FLAGS
        assertEquals(InputType.TYPE_CLASS_TEXT, inputClass)
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, variation)
        assertTrue(
            "Expected autocorrect flag to be disabled on password field, inputType=${editorInfo.inputType}",
            (flags and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT) == 0,
        )
    }

    private fun assertNumberPasswordInputType(editorInfo: EditorInfo, expectedImeAction: Int) {
        val inputClass = editorInfo.inputType and InputType.TYPE_MASK_CLASS
        val variation = editorInfo.inputType and InputType.TYPE_MASK_VARIATION
        assertEquals(InputType.TYPE_CLASS_NUMBER, inputClass)
        assertEquals(InputType.TYPE_NUMBER_VARIATION_PASSWORD, variation)
        assertEquals(expectedImeAction, editorInfo.imeOptions and EditorInfo.IME_MASK_ACTION)
    }
}
