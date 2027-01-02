package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Robolectric Compose tests verifying `Ctrl+F` and `Escape` search keyboard shortcuts and focus
 * management in [OfflineLslScriptEditorModal].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineLslScriptEditorSearchShortcutsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else BuildStudioR.string.offline_build_collada_dialog_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private val sampleSource = """
        default
        {
            state_entry()
            {
                llSay(0, "Hello, Avatar!");
            }
        }
    """.trimIndent()

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun ctrlFOpensSearchAndEscapeClosesOnlySearchReturningFocusInCleanOfflineEditor() {
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineLslScriptEditorModal(
                    scriptName = "Offline Script",
                    initialSource = sampleSource,
                    readOnly = false,
                    onDismiss = { dismissed = true },
                    onSave = { _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val editorInput = composeRule.onNodeWithTag("offline_script_editor_input")
        val _ = editorInput.requestFocus()
        composeRule.waitForIdle()
        val _ = editorInput.assertIsFocused()

        // Ctrl+F opens the search bar and focuses offline_script_editor_find_input.
        val _ = editorInput.performKeyPress(
            ComposeKeyEvent(
                AndroidKeyEvent(
                    0L,
                    0L,
                    AndroidKeyEvent.ACTION_DOWN,
                    AndroidKeyEvent.KEYCODE_F,
                    0,
                    AndroidKeyEvent.META_CTRL_ON,
                ),
            ),
        )
        composeRule.waitForIdle()
        val findInput = composeRule.onNodeWithTag("offline_script_editor_find_input")
        val _ = findInput.assertIsDisplayed()
        val _ = findInput.assertIsFocused()

        // Type a query, then press Escape to close only search and return focus to the editor.
        findInput.performTextInput("llSay")
        composeRule.waitForIdle()

        val _ = findInput.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse("Escape while search is open must not dismiss the dialog", dismissed)
        composeRule.onNodeWithTag("offline_script_editor_find_input").assertDoesNotExist()
        val _ = editorInput.assertIsFocused()

        // Re-opening search via Ctrl+F starts with cleared query state.
        val _ = editorInput.performKeyPress(
            ComposeKeyEvent(
                AndroidKeyEvent(
                    0L,
                    0L,
                    AndroidKeyEvent.ACTION_DOWN,
                    AndroidKeyEvent.KEYCODE_F,
                    0,
                    AndroidKeyEvent.META_CTRL_ON,
                ),
            ),
        )
        composeRule.waitForIdle()
        val reopenedFind = composeRule.onNodeWithTag("offline_script_editor_find_input")
        val _ = reopenedFind.assertIsDisplayed()
        val _ = reopenedFind.assertIsFocused()
        val reopenedText = reopenedFind.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        assertEquals("Closing search must clear the search query", "", reopenedText)

        // Close search with Escape, then verify a second Escape dismisses the clean dialog.
        val _ = reopenedFind.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse(dismissed)
        val _ = editorInput.assertIsFocused()

        val _ = editorInput.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertTrue("Second Escape with search closed must dismiss the clean dialog", dismissed)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun escapeClosesSearchWithoutDiscardPromptingDirtyOfflineEditorThenSecondEscapePromptsDiscard() {
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineLslScriptEditorModal(
                    scriptName = "Offline Script",
                    initialSource = sampleSource,
                    readOnly = false,
                    onDismiss = { dismissed = true },
                    onSave = { _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val editorInput = composeRule.onNodeWithTag("offline_script_editor_input")
        editorInput.performTextReplacement("$sampleSource\n// dirty")
        composeRule.waitForIdle()
        val _ = editorInput.requestFocus()
        composeRule.waitForIdle()

        // Open search via Ctrl+F.
        val _ = editorInput.performKeyPress(
            ComposeKeyEvent(
                AndroidKeyEvent(
                    0L,
                    0L,
                    AndroidKeyEvent.ACTION_DOWN,
                    AndroidKeyEvent.KEYCODE_F,
                    0,
                    AndroidKeyEvent.META_CTRL_ON,
                ),
            ),
        )
        composeRule.waitForIdle()
        val findInput = composeRule.onNodeWithTag("offline_script_editor_find_input")
        val _ = findInput.assertIsDisplayed()

        // First Escape closes only search without opening the discard prompt or dismissing.
        val _ = findInput.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse(dismissed)
        composeRule.onNodeWithTag("offline_script_editor_find_input").assertDoesNotExist()
        composeRule.onNodeWithTag("offline_script_editor_discard_confirm").assertDoesNotExist()
        val _ = editorInput.assertIsFocused()

        // Second Escape while dirty triggers the discard confirmation dialog.
        val _ = editorInput.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse(dismissed)
        val _ = composeRule.onNodeWithTag("offline_script_editor_discard_confirm").assertIsDisplayed()
    }
}
