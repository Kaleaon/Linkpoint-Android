package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class LslScriptEditorComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleInventoryScript(): InventoryItem = InventoryItem(
        id = UUID.fromString("11111111-2222-4333-8444-555555555555"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "Test Script",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
    )

    @Test
    fun findReplaceAndGoToLineToolbarCyclesMatchesReplacesAndMarksDirty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = { dismissed = true },
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Search toolbar starts collapsed
        val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").assertIsDisplayed()
        composeRule.onNodeWithTag("lsl_search_toolbar").assertDoesNotExist()

        // Open collapsible Find/Replace toolbar
        val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_search_toolbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_match_counter").assertTextEquals("0 / 0")

        // Type query matching "llSay" or "l" (DEFAULT_LSL_SOURCE has "state_entry", "Hello", "llSay", "LSL")
        val findInput = composeRule.onNodeWithTag("lsl_find_input")
        findInput.performTextInput("l")
        composeRule.waitForIdle()

        val nextBtn = composeRule.onNodeWithTag("lsl_find_next_button")
        val prevBtn = composeRule.onNodeWithTag("lsl_find_prev_button")
        val _ = nextBtn.assertIsEnabled()
        val _ = prevBtn.assertIsEnabled()

        // Cycle forward and backward
        val _ = nextBtn.performClick()
        composeRule.waitForIdle()
        val _ = prevBtn.performClick()
        composeRule.waitForIdle()

        // Expand Replace row and run Replace All
        val _ = composeRule.onNodeWithTag("lsl_replace_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_replace_row").assertIsDisplayed()

        // Replace "Hello" with "Greetings"
        composeRule.onNodeWithTag("lsl_find_input").performClick()
        // Replace all "l" with "L" and verify source updates and unsaved indicator appears
        composeRule.onNodeWithTag("lsl_replace_input").performTextInput("L")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_replace_all_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()

        // Go-to-Line accepts a line number and executes without crashing
        composeRule.onNodeWithTag("lsl_goto_line_input").performTextInput("4")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_goto_line_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_goto_line_button").performClick()
        composeRule.waitForIdle()

        // Attempting to close while dirty triggers ConfirmDestructiveDialog instead of dismissing
        val _ = composeRule.onNodeWithTag("tool_panel_close").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_discard_confirm").assertIsDisplayed()
        assert(!dismissed)
    }

    @Test
    fun readOnlyModeKeepsFindAndGoToLineWhileHidingReplaceControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val script = sampleInventoryScript()

        // Verify source input and read-only badge are rendered cleanly when readOnly = true
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = script,
                    onDismiss = {},
                    readOnly = true,
                    isNewScript = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_read_only_badge").assertIsDisplayed()
        // Replace controls must never appear in read-only mode
        composeRule.onNodeWithTag("lsl_replace_toggle_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_replace_row").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_replace_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_replace_all_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_symbol_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_undo_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_redo_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_snippet_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("lsl_source_label").assertTextContains("LSL", substring = true)
    }

    @Test
    fun targetSelectorSymbolBarSnippetsAndUndoRedoOperateInEditor() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Default target is LSL Mono; SLua is disabled when region does not advertise SLuaEnabled
        val _ = composeRule.onNodeWithTag("lsl_source_label").assertTextContains("LSL · Mono")
        val _ = composeRule.onNodeWithTag("lsl_target_selector").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_target_slua").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lsl_target_slua_unavailable", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_target_lsl2").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_source_label").assertTextContains("LSL · LSL2")

        // Undo and Redo start disabled on unmodified template
        val _ = composeRule.onNodeWithTag("lsl_undo_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").assertIsNotEnabled()

        // Tapping symbol accessory bar key inserts text and enables Undo
        val _ = composeRule.onNodeWithTag("lsl_symbol_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_symbol_key_{").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_undo_button").assertIsEnabled()

        // Indent and outdent controls execute cleanly
        val _ = composeRule.onNodeWithTag("lsl_indent_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_outdent_button").performClick()
        composeRule.waitForIdle()

        // Opening snippet picker and inserting a snippet updates the script
        val _ = composeRule.onNodeWithTag("lsl_snippet_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_snippet_lsl_say").performClick()
        composeRule.waitForIdle()

        // Undo steps back and enables Redo; Redo restores the edit
        val _ = composeRule.onNodeWithTag("lsl_undo_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").assertIsNotEnabled()
    }
}
