package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogMacroHaltReason
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.viewer.data.ScriptDialogMacro
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ScriptDialogMacrosPinsHistoryRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleSofaDialog(reopened: Boolean = false) = ScriptDialog(
        objectId = UUID.randomUUID(),
        objectName = "Cozy Lounge Sofa v4",
        ownerName = "Maya Linden",
        message = "Select a category or pose menu:",
        channel = -4242,
        imageId = UUID(0, 0),
        buttons = listOf("Singles", "Cuddles", "Adjust", "Props", "Texture", "Security", "Sync", "Swap", "Stand"),
        isReopenedFromHistory = reopened,
    )

    @Test
    fun longPressingGridButtonPinsAndSecondLongPressUnpinsWithMinTouchTargets() {
        val dialog = sampleSofaDialog()
        val worldInput = WorldInputController()
        var pinnedLabels by mutableStateOf(emptyList<String>())
        val selectedIndices = mutableListOf<Int>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDialogInteractionContent(
                    dialog = dialog,
                    worldInput = worldInput,
                    isConnected = true,
                    onSelectButton = { selectedIndices += it },
                    onSubmitText = { false },
                    pinnedLabels = pinnedLabels,
                    onTogglePin = { label ->
                        pinnedLabels = if (label in pinnedLabels) {
                            pinnedLabels - label
                        } else {
                            pinnedLabels + label
                        }
                    },
                )
            }
        }

        // Long-press "Stand" (wire index 8) to pin it.
        val _ = composeRule.onNodeWithTag("script_dialog_button_8")
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertEquals(listOf("Stand"), pinnedLabels)
        val _ = composeRule.onNodeWithTag("script_dialog_shortcut_deck").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("script_dialog_pinned_chip_8")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf(8), selectedIndices)

        // Second long-press on grid button unpins "Stand".
        val _ = composeRule.onNodeWithTag("script_dialog_button_8")
            .performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), pinnedLabels)
        composeRule.onNodeWithTag("script_dialog_shortcut_deck").assertDoesNotExist()
    }

    @Test
    fun macroChipTriggersReplayShowsProgressAndHaltsCleanly() {
        val dialog = sampleSofaDialog()
        val worldInput = WorldInputController()
        val macro = ScriptDialogMacro(
            id = UUID.randomUUID(),
            name = "Book Read",
            objectId = dialog.objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
            steps = listOf(
                ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Singles"),
                ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Lounge"),
                ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Book Read"),
            ),
            updatedAtEpochMs = 1_000L,
        )
        var replayState by mutableStateOf<ScriptDialogMacroReplayState>(ScriptDialogMacroReplayState.Idle)
        val launchedMacros = mutableListOf<String>()
        var cancelledCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDialogInteractionContent(
                    dialog = dialog,
                    worldInput = worldInput,
                    isConnected = true,
                    onSelectButton = {},
                    onSubmitText = { false },
                    macros = listOf(macro),
                    onRunMacro = { m ->
                        launchedMacros += m.name
                        replayState = ScriptDialogMacroReplayState.Running(
                            macroName = m.name,
                            objectId = dialog.objectId,
                            steps = m.steps,
                            currentStepIndex = 1,
                            waitingForNextDialog = true,
                            stepStartedAtMs = 1_000L,
                        )
                    },
                    macroReplayState = replayState,
                    onCancelMacroReplay = {
                        cancelledCount++
                        replayState = ScriptDialogMacroReplayState.Halted(
                            macroName = macro.name,
                            reason = ScriptDialogMacroHaltReason.CANCELLED,
                            stepIndex = 1,
                        )
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("script_dialog_macro_chip_0")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Book Read · 3 steps")
            .performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Book Read"), launchedMacros)
        val _ = composeRule.onNodeWithTag("script_dialog_macro_replay_status")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Running Book Read: step 2/3", substring = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("script_dialog_macro_stop")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, cancelledCount)
    }

    @Test
    fun reopenedHistoryDialogShowsStalenessNotice() {
        val dialog = sampleSofaDialog(reopened = true)
        val worldInput = WorldInputController()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDialogInteractionContent(
                    dialog = dialog,
                    worldInput = worldInput,
                    isConnected = true,
                    onSelectButton = {},
                    onSubmitText = { false },
                    stalenessNotice = "Reopened from session history — LSL script listeners may expire after 60 seconds.",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("script_dialog_staleness_notice")
            .assertIsDisplayed()
            .assertTextContains("60 seconds", substring = true)
    }
}
