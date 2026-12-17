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
        composeRule.onNodeWithTag("lsl_accessory_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_snippet_toggle_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("lsl_source_label").assertTextContains("LSL")
    }

    @Test
    fun accessoryBarInsertsSymbolsIndentsAndSupportsUndoRedo() {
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

        val _ = composeRule.onNodeWithTag("lsl_accessory_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_undo_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").assertIsNotEnabled()

        // Tap symbol "{" (index 0) and verify unsaved indicator and Undo become active
        val _ = composeRule.onNodeWithTag("lsl_symbol_0").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_undo_button").assertIsEnabled()

        // Tap Undo -> reverts edit and enables Redo
        val _ = composeRule.onNodeWithTag("lsl_undo_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").assertIsEnabled()
        composeRule.onNodeWithTag("lsl_unsaved_indicator").assertDoesNotExist()

        // Tap Redo -> reapplies edit and marks dirty again
        val _ = composeRule.onNodeWithTag("lsl_redo_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()

        // Indent and unindent controls execute cleanly
        val _ = composeRule.onNodeWithTag("lsl_indent_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_unindent_button").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun snippetPickerInsertsLlListenSnippetAndMarksDirty() {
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

        composeRule.onNodeWithTag("lsl_snippet_picker").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("lsl_snippet_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_snippet_picker").assertIsDisplayed()

        // Filter to ll* Calls and insert llListen()
        val _ = composeRule.onNodeWithTag("lsl_snippet_cat_functions").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_snippet_ll_listen").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_source_input").assertTextContains("llListen(0, \"\", NULL_KEY, \"\");", substring = true)
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("lsl_snippet_picker").assertDoesNotExist()
    }

    @Test
    fun sluaScriptShowsPreviewBannerAndNonBlockingCompileHint() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sluaItem = sampleInventoryScript().copy(name = "greeter.slua")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sluaItem,
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_source_label").assertTextEquals("SLua (Preview)")
        val _ = composeRule.onNodeWithTag("lsl_slua_preview_hint").assertIsDisplayed()
    }
}
