package app.linkpoint.viewer.ui.components

import androidx.activity.ComponentDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnsavedDraftDismissGuardComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedDialogCleanDraftDismissesImmediatelyWithoutPrompt() {
        var open by mutableStateOf(true)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (open) {
                    val guard = rememberUnsavedDraftDismissGuard(
                        hasUnsavedChanges = false,
                        onConfirmDiscard = {
                            dismissCount++
                            open = false
                        },
                    )
                    ThemedDialog(
                        title = "Test Editor",
                        onDismissRequest = guard::requestDismiss,
                        canDismiss = guard.canDismiss,
                        onDismissBlocked = guard::onDismissBlocked,
                        playTransitionSound = false,
                        modifier = Modifier.testTag("guard_test_dialog"),
                    ) {
                        Text("Body")
                    }
                    UnsavedDraftDiscardDialog(state = guard)
                }
            }
        }
        composeRule.waitForIdle()

        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        composeRule.runOnUiThread {
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertFalse(open)
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
        composeRule.onNodeWithTag("guard_test_dialog").assertDoesNotExist()
    }

    @Test
    fun themedDialogDirtyDraftPromptsOnBackKeepEditingPreservesAndDiscardCloses() {
        var open by mutableStateOf(true)
        var draftText by mutableStateOf("Unsaved note")
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (open) {
                    val guard = rememberUnsavedDraftDismissGuard(
                        hasUnsavedChanges = draftText.isNotEmpty(),
                        onConfirmDiscard = {
                            dismissCount++
                            open = false
                        },
                    )
                    ThemedDialog(
                        title = "Test Editor",
                        onDismissRequest = guard::requestDismiss,
                        canDismiss = guard.canDismiss,
                        onDismissBlocked = guard::onDismissBlocked,
                        playTransitionSound = false,
                        modifier = Modifier.testTag("guard_test_dialog"),
                    ) {
                        Text(draftText, modifier = Modifier.testTag("guard_test_draft_text"))
                    }
                    UnsavedDraftDiscardDialog(state = guard)
                }
            }
        }
        composeRule.waitForIdle()

        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        composeRule.runOnUiThread {
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertTrue(open)
        assertEquals(0, dismissCount)
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").assertIsDisplayed()

        // Keep Editing closes only the confirmation dialog and preserves the draft.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()

        assertTrue(open)
        assertEquals(0, dismissCount)
        assertEquals("Unsaved note", draftText)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("guard_test_dialog").assertIsDisplayed()

        // Trigger Back again and confirm Discard Changes.
        composeRule.runOnUiThread {
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(open)
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("guard_test_dialog").assertDoesNotExist()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun themedBottomSheetCleanVsDirtyScrimTapBehavior() {
        var open by mutableStateOf(true)
        var dirty by mutableStateOf(false)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (open) {
                    val guard = rememberUnsavedDraftDismissGuard(
                        hasUnsavedChanges = dirty,
                        onConfirmDiscard = {
                            dismissCount++
                            open = false
                        },
                    )
                    ThemedBottomSheet(
                        title = "Test Sheet",
                        onDismissRequest = guard::requestDismiss,
                        canDismiss = guard.canDismiss,
                        onDismissBlocked = guard::onDismissBlocked,
                        archetype = AdaptiveSheetArchetype.CONTENT_READER,
                        playTransitionSound = false,
                        modifier = Modifier.testTag("guard_test_sheet"),
                    ) {
                        Text("Sheet body")
                    }
                    UnsavedDraftDiscardDialog(state = guard)
                }
            }
        }
        composeRule.waitForIdle()

        // Clean sheet dismisses immediately on scrim tap.
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertFalse(open)
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()

        // Re-open as dirty and verify scrim tap prompts before discarding.
        composeRule.runOnUiThread {
            dirty = true
            open = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()

        assertTrue(open)
        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()

        // Keep editing preserves sheet.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()
        assertTrue(open)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()

        // Scrim tap again and confirm discard.
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(open)
        assertEquals(2, dismissCount)
    }
}
