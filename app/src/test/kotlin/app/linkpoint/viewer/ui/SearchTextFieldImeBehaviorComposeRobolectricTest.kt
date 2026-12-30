package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.SearchableTeleportHistoryDropdown
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SearchTextFieldImeBehaviorComposeRobolectricTest {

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
    fun areaSearchQueryFieldExposesImeActionSearchAndHidesKeyboardWithoutLosingQuery() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app.getSharedPreferences("area_search_ime_test", Context.MODE_PRIVATE))
        val host = ViewerHost(app, prefs)
        val keyboardController = RecordingKeyboardController()
        var recordingFocusManager: RecordingFocusManager? = null
        var query by mutableStateOf("chair")

        try {
            composeRule.setContent {
                val focusManager = RecordingFocusManager(LocalFocusManager.current).also {
                    recordingFocusManager = it
                }
                CompositionLocalProvider(
                    LocalSoftwareKeyboardController provides keyboardController,
                    LocalFocusManager provides focusManager,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        AreaSearchQueryField(
                            queryText = query,
                            onQueryChange = { query = it },
                            host = host,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val field = composeRule.onNodeWithTag("area_search_input")
            val _ = field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Search))
            val _ = field.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = field.assertIsFocused()

            field.performImeAction()
            composeRule.waitForIdle()

            assertEquals(1, keyboardController.hideCount)
            assertEquals(1, recordingFocusManager?.clearFocusCount)
            assertEquals("chair", query)
        } finally {
            host.close()
        }
    }

    @Test
    fun chatEmojiPickerSheetSearchExposesImeActionSearchAndHidesKeyboardOnSearch() {
        val keyboardController = RecordingKeyboardController()
        var recordingFocusManager: RecordingFocusManager? = null

        composeRule.setContent {
            val focusManager = RecordingFocusManager(LocalFocusManager.current).also {
                recordingFocusManager = it
            }
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
                LocalFocusManager provides focusManager,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ChatEmojiPickerSheet(
                        recentShortcodes = emptyList(),
                        onSelectEmoji = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("chat_emoji_picker_search")
        val _ = field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Search))
        val _ = field.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        field.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, keyboardController.hideCount)
        assertEquals(1, recordingFocusManager?.clearFocusCount)
    }

    @Test
    fun teleportHistoryDropdownSearchExposesImeActionSearchAndHidesKeyboardOnSearch() {
        val keyboardController = RecordingKeyboardController()
        var recordingFocusManager: RecordingFocusManager? = null
        val entries = listOf(
            TeleportHistoryEntry(
                regionName = "Sandbox Cordova",
                regionHandle = 1L,
                x = 128f,
                y = 128f,
                z = 25f,
                timestampMs = 1_700_000_000_000L,
            ),
        )

        composeRule.setContent {
            val focusManager = RecordingFocusManager(LocalFocusManager.current).also {
                recordingFocusManager = it
            }
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
                LocalFocusManager provides focusManager,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SearchableTeleportHistoryDropdown(
                        entries = entries,
                        onSelectEntry = {},
                        expanded = true,
                        onExpandedChange = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("teleport_history_search_input")
        val _ = field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Search))
        val _ = field.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        field.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, keyboardController.hideCount)
        assertEquals(1, recordingFocusManager?.clearFocusCount)
    }

    @Test
    fun offlineScriptEditorFindInputExposesImeActionSearchAndStepsMatchesOnImeSearch() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineLslScriptEditorModal(
                    scriptName = "TestScript.lsl",
                    initialSource = "default {\n    state_entry() {\n        llSay(0, \"alpha\");\n        llSay(0, \"alpha\");\n    }\n}",
                    readOnly = false,
                    onDismiss = {},
                    onSave = { _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_script_editor_find_toggle").performClick()
        composeRule.waitForIdle()

        val findInput = composeRule.onNodeWithTag("offline_script_editor_find_input")
        val _ = findInput.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Search))
        findInput.performTextInput("alpha")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("1/2").assertIsDisplayed()

        findInput.performImeAction()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("2/2").assertIsDisplayed()
        val _ = findInput.assertIsDisplayed()
    }
}
