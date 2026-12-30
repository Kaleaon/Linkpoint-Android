package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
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
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedSearchTextFieldComposeRobolectricTest {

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
    fun defaultSearchTextFieldExposesImeActionSearchAndHidesKeyboardWithoutLosingQuery() {
        val keyboardController = RecordingKeyboardController()
        var recordingFocusManager: RecordingFocusManager? = null
        var query by mutableStateOf("sandbox")

        composeRule.setContent {
            val focusManager = RecordingFocusManager(LocalFocusManager.current).also {
                recordingFocusManager = it
            }
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
                LocalFocusManager provides focusManager,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        ThemedSearchTextField(
                            value = query,
                            onValueChange = { query = it },
                            accessibilityLabel = "Search items",
                            modifier = Modifier.testTag("default_search_field"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("default_search_field")
        val _ = field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Search))
        val _ = field.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        field.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, keyboardController.hideCount)
        assertEquals(1, recordingFocusManager?.clearFocusCount)
        assertEquals("sandbox", query)
    }

    @Test
    fun customOnSearchCallbackInvokedAndKeyboardOptionsOverridePreservesImeSearch() {
        var searchInvocations = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    ThemedSearchTextField(
                        value = "avatar",
                        onValueChange = {},
                        accessibilityLabel = "Search directory",
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        onSearch = { searchInvocations++ },
                        modifier = Modifier.testTag("custom_search_field"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("custom_search_field")
        val _ = field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Search))
        field.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, searchInvocations)
    }

    @Test
    fun imInboxFilterBarExposesImeActionSearchAndHidesKeyboardOnSearch() {
        val keyboardController = RecordingKeyboardController()
        var recordingFocusManager: RecordingFocusManager? = null
        val worldInput = WorldInputController()
        var query by mutableStateOf("alice")

        composeRule.setContent {
            val focusManager = RecordingFocusManager(LocalFocusManager.current).also {
                recordingFocusManager = it
            }
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
                LocalFocusManager provides focusManager,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ImInboxFilterBar(
                        query = query,
                        onQueryChange = { query = it },
                        worldInput = worldInput,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("im_inbox_search_input")
        val _ = field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Search))
        val _ = field.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        field.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, keyboardController.hideCount)
        assertEquals(1, recordingFocusManager?.clearFocusCount)
        assertEquals("alice", query)
    }
}
