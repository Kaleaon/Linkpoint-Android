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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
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
class ThemedTextFieldUriEmailKeyboardOptionsRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolverDisablesAutoCorrectAndCapitalizationForUriAndEmail() {
        val uriResolved = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        assertEquals(KeyboardType.Uri, uriResolved.keyboardType)
        assertEquals(false, uriResolved.autoCorrectEnabled)
        assertEquals(KeyboardCapitalization.None, uriResolved.capitalization)
        assertEquals(ImeAction.Unspecified, uriResolved.imeAction)

        val emailResolved = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
        )
        assertEquals(KeyboardType.Email, emailResolved.keyboardType)
        assertEquals(false, emailResolved.autoCorrectEnabled)
        assertEquals(KeyboardCapitalization.None, emailResolved.capitalization)
        assertEquals(ImeAction.Next, emailResolved.imeAction)
    }

    @Test
    fun resolverPreservesExplicitOverridesAndImeActionsForUriAndEmail() {
        val uriWithGo = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
            ),
        )
        assertEquals(KeyboardType.Uri, uriWithGo.keyboardType)
        assertEquals(false, uriWithGo.autoCorrectEnabled)
        assertEquals(KeyboardCapitalization.None, uriWithGo.capitalization)
        assertEquals(ImeAction.Go, uriWithGo.imeAction)

        val explicitOverrides = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                autoCorrectEnabled = true,
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
            ),
        )
        assertEquals(KeyboardType.Email, explicitOverrides.keyboardType)
        assertEquals(true, explicitOverrides.autoCorrectEnabled)
        assertEquals(KeyboardCapitalization.Words, explicitOverrides.capitalization)
        assertEquals(ImeAction.Done, explicitOverrides.imeAction)
    }

    @Test
    fun resolverLeavesPlainTextAndUnspecifiedFieldsUnchanged() {
        val defaultOptions = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = VisualTransformation.None,
            keyboardOptions = KeyboardOptions.Default,
        )
        assertEquals(KeyboardOptions.Default, defaultOptions)

        val proseOptions = KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Send,
        )
        val resolvedProse = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = VisualTransformation.None,
            keyboardOptions = proseOptions,
        )
        assertEquals(proseOptions, resolvedProse)
    }

    @Test
    fun stringOverloadDisablesAutoCorrectAndCapitalizationForUriAndEmail() {
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    ThemedTextField(
                        value = "https://grid.example.org:8002",
                        onValueChange = {},
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go,
                        ),
                        accessibilityLabel = "URI input",
                        modifier = Modifier.testTag("string_uri_input"),
                    )
                    ThemedTextField(
                        value = "resident@example.org",
                        onValueChange = {},
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Email,
                        ),
                        accessibilityLabel = "Email input",
                        modifier = Modifier.testTag("string_email_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val uriField = composeRule.onNodeWithTag("string_uri_input")
        val _ = uriField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Go))
        val uriEditorInfo = focusAndCaptureEditorInfo(hostView, "string_uri_input")
        assertNoAutoCorrectOrCapitalization(
            editorInfo = uriEditorInfo,
            expectedVariation = InputType.TYPE_TEXT_VARIATION_URI,
            expectedImeAction = EditorInfo.IME_ACTION_GO,
        )

        val emailField = composeRule.onNodeWithTag("string_email_input")
        val _ = emailField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        val emailEditorInfo = focusAndCaptureEditorInfo(hostView, "string_email_input")
        assertNoAutoCorrectOrCapitalization(
            editorInfo = emailEditorInfo,
            expectedVariation = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            expectedImeAction = EditorInfo.IME_ACTION_DONE,
        )
    }

    @Test
    fun textFieldValueOverloadDisablesAutoCorrectAndCapitalizationAcrossStandardAndRetroLooks() {
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            Column {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedTextField(
                        value = TextFieldValue("https://relay.example.org/mcp"),
                        onValueChange = {},
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                        ),
                        accessibilityLabel = "Standard TFV URI",
                        modifier = Modifier.testTag("tfv_standard_uri"),
                    )
                }
                LinkpointTheme(
                    palette = Palettes.byKey("win95_classic"),
                    layout = LayoutPacks.WIN95,
                ) {
                    ThemedTextField(
                        value = TextFieldValue("resident@example.org"),
                        onValueChange = {},
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Email,
                            imeAction = ImeAction.Done,
                        ),
                        accessibilityLabel = "Retro TFV Email",
                        modifier = Modifier.testTag("tfv_retro_email"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val standardUriField = composeRule.onNodeWithTag("tfv_standard_uri")
        val _ = standardUriField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val standardUriEditorInfo = focusAndCaptureEditorInfo(hostView, "tfv_standard_uri")
        assertNoAutoCorrectOrCapitalization(
            editorInfo = standardUriEditorInfo,
            expectedVariation = InputType.TYPE_TEXT_VARIATION_URI,
            expectedImeAction = EditorInfo.IME_ACTION_NEXT,
        )

        val retroEmailField = composeRule.onNodeWithTag("tfv_retro_email")
        val _ = retroEmailField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        val retroEmailEditorInfo = focusAndCaptureEditorInfo(hostView, "tfv_retro_email")
        assertNoAutoCorrectOrCapitalization(
            editorInfo = retroEmailEditorInfo,
            expectedVariation = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            expectedImeAction = EditorInfo.IME_ACTION_DONE,
        )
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

    private fun assertNoAutoCorrectOrCapitalization(
        editorInfo: EditorInfo,
        expectedVariation: Int,
        expectedImeAction: Int,
    ) {
        val inputClass = editorInfo.inputType and InputType.TYPE_MASK_CLASS
        val variation = editorInfo.inputType and InputType.TYPE_MASK_VARIATION
        val flags = editorInfo.inputType and InputType.TYPE_MASK_FLAGS
        val capMask = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
            InputType.TYPE_TEXT_FLAG_CAP_WORDS or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

        assertEquals(InputType.TYPE_CLASS_TEXT, inputClass)
        assertEquals(expectedVariation, variation)
        assertTrue(
            "Expected autocorrect flag to be disabled, inputType=${editorInfo.inputType}",
            (flags and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT) == 0,
        )
        assertTrue(
            "Expected capitalization flags to be disabled, inputType=${editorInfo.inputType}",
            (flags and capMask) == 0,
        )
        assertEquals(expectedImeAction, editorInfo.imeOptions and EditorInfo.IME_MASK_ACTION)
    }
}
