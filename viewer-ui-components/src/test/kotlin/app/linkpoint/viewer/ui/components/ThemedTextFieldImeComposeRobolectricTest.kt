package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedTextFieldImeComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingKeyboardController : SoftwareKeyboardController {
        var hideCount = 0
            private set

        override fun show() = Unit

        override fun hide() {
            hideCount++
        }
    }

    private class RecordingFocusManager(
        private val delegate: FocusManager,
    ) : FocusManager {
        var clearFocusCount = 0
            private set

        override fun clearFocus(force: Boolean) {
            clearFocusCount++
            delegate.clearFocus(force)
        }

        override fun moveFocus(focusDirection: FocusDirection): Boolean = delegate.moveFocus(focusDirection)
    }

    @Test
    fun resolveSingleLineKeyboardOptionsPreservesCallerOptionsAndRespectsGuards() {
        val numericResolved = resolveSingleLineKeyboardOptions(
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
            ),
            singleLine = true,
            enabled = true,
            readOnly = false,
        )
        assertEquals(ImeAction.Done, numericResolved.imeAction)
        assertEquals(KeyboardType.Number, numericResolved.keyboardType)
        assertEquals(KeyboardCapitalization.Characters, numericResolved.capitalization)
        assertEquals(false, numericResolved.autoCorrectEnabled)

        val defaultActionResolved = resolveSingleLineKeyboardOptions(
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            singleLine = true,
            enabled = true,
            readOnly = false,
        )
        assertEquals(ImeAction.Done, defaultActionResolved.imeAction)

        val optOut = resolveSingleLineKeyboardOptions(
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.None),
            singleLine = true,
            enabled = true,
            readOnly = false,
        )
        assertEquals(ImeAction.None, optOut.imeAction)

        val multiline = resolveSingleLineKeyboardOptions(
            keyboardOptions = KeyboardOptions.Default,
            singleLine = false,
            enabled = true,
            readOnly = false,
        )
        assertEquals(ImeAction.Unspecified, multiline.imeAction)

        val readOnly = resolveSingleLineKeyboardOptions(
            keyboardOptions = KeyboardOptions.Default,
            singleLine = true,
            enabled = true,
            readOnly = true,
        )
        assertEquals(ImeAction.Unspecified, readOnly.imeAction)

        val disabled = resolveSingleLineKeyboardOptions(
            keyboardOptions = KeyboardOptions.Default,
            singleLine = true,
            enabled = false,
            readOnly = false,
        )
        assertEquals(ImeAction.Unspecified, disabled.imeAction)
    }

    @Test
    fun stringOverloadDefaultsToImeDoneAndDismissesKeyboardInStandardLook() {
        assertStringOverloadDefaultImeDone(LayoutPacks.DEFAULT)
    }

    @Test
    fun stringOverloadDefaultsToImeDoneAndDismissesKeyboardInRetroLook() {
        assertStringOverloadDefaultImeDone(LayoutPacks.WIN95)
    }

    private fun assertStringOverloadDefaultImeDone(layout: app.linkpoint.viewer.theme.LayoutPack) {
        val keyboardController = RecordingKeyboardController()
        var recordingFocusManager: RecordingFocusManager? = null
        var text by mutableStateOf("hello")
        val tag = "single_line_string_${layout.key}"

        composeRule.setContent {
            val focusManager = RecordingFocusManager(LocalFocusManager.current).also {
                recordingFocusManager = it
            }
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
                LocalFocusManager provides focusManager,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Column {
                        ThemedTextField(
                            value = text,
                            onValueChange = { text = it },
                            singleLine = true,
                            accessibilityLabel = "Single line input",
                            modifier = Modifier.testTag(tag),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag(tag)
        val _ = field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        val _ = field.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        field.performImeAction()
        composeRule.waitForIdle()

        assertEquals("Expected hide on ${layout.key}", 1, keyboardController.hideCount)
        assertEquals("Expected clearFocus on ${layout.key}", 1, recordingFocusManager?.clearFocusCount)
        assertEquals("hello", text)
    }

    @Test
    fun textFieldValueOverloadDefaultsToImeDoneAndDismissesKeyboardInStandardLook() {
        assertTextFieldValueOverloadDefaultImeDone(LayoutPacks.DEFAULT)
    }

    @Test
    fun textFieldValueOverloadDefaultsToImeDoneAndDismissesKeyboardInRetroLook() {
        assertTextFieldValueOverloadDefaultImeDone(LayoutPacks.WIN95)
    }

    private fun assertTextFieldValueOverloadDefaultImeDone(layout: app.linkpoint.viewer.theme.LayoutPack) {
        val keyboardController = RecordingKeyboardController()
        var recordingFocusManager: RecordingFocusManager? = null
        var fieldValue by mutableStateOf(TextFieldValue("world"))
        val tag = "single_line_tfv_${layout.key}"

        composeRule.setContent {
            val focusManager = RecordingFocusManager(LocalFocusManager.current).also {
                recordingFocusManager = it
            }
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
                LocalFocusManager provides focusManager,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Column {
                        ThemedTextField(
                            value = fieldValue,
                            onValueChange = { fieldValue = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            accessibilityLabel = "Single line TFV input",
                            modifier = Modifier.testTag(tag),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag(tag)
        val _ = field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        val _ = field.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        field.performImeAction()
        composeRule.waitForIdle()

        assertEquals("Expected hide on ${layout.key}", 1, keyboardController.hideCount)
        assertEquals("Expected clearFocus on ${layout.key}", 1, recordingFocusManager?.clearFocusCount)
        assertEquals("world", fieldValue.text)
    }

    @Test
    fun customKeyboardActionsAndOptOutOrGuardedFieldsArePreserved() {
        val keyboardController = RecordingKeyboardController()
        var customDoneCalls = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        ThemedTextField(
                            value = "custom",
                            onValueChange = {},
                            singleLine = true,
                            keyboardActions = KeyboardActions(onDone = { customDoneCalls++ }),
                            accessibilityLabel = "Custom done field",
                            modifier = Modifier.testTag("custom_done_field"),
                        )
                        ThemedTextField(
                            value = "optout",
                            onValueChange = {},
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.None),
                            accessibilityLabel = "Opt out field",
                            modifier = Modifier.testTag("opt_out_field"),
                        )
                        ThemedTextField(
                            value = "multiline",
                            onValueChange = {},
                            singleLine = false,
                            accessibilityLabel = "Multiline field",
                            modifier = Modifier.testTag("multiline_field"),
                        )
                        ThemedTextField(
                            value = "readonly",
                            onValueChange = {},
                            singleLine = true,
                            readOnly = true,
                            accessibilityLabel = "Read only field",
                            modifier = Modifier.testTag("readonly_field"),
                        )
                        ThemedTextField(
                            value = TextFieldValue("tfv_optout"),
                            onValueChange = {},
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.None),
                            accessibilityLabel = "TFV opt out field",
                            modifier = Modifier.testTag("tfv_opt_out_field"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val customField = composeRule.onNodeWithTag("custom_done_field")
        val _ = customField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        customField.performImeAction()
        composeRule.waitForIdle()
        assertEquals(1, customDoneCalls)
        assertEquals(0, keyboardController.hideCount)

        val _ = composeRule.onNodeWithTag("opt_out_field")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.None))
        val _ = composeRule.onNodeWithTag("multiline_field")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Default))
        val _ = composeRule.onNodeWithTag("readonly_field")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Default))
        val _ = composeRule.onNodeWithTag("tfv_opt_out_field")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.None))
    }
}
