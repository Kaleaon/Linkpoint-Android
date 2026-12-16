package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationStepBuilders
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.viewer.AutomationBannerState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
class RoutinesAndRulesComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun autoRulesTabRendersDefaultRulesAndTogglesRuleState() {
        val defaultRules = DefaultAutomationRules.STARTER_RULES
        val toggledEvents = mutableListOf<Pair<String, Boolean>>()
        var rulesState by mutableStateOf(defaultRules)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = rulesState,
                    availableAoSetNames = listOf("Default AO", "Club AO"),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = {},
                    onToggleRule = { id, enabled ->
                        toggledEvents += id to enabled
                        rulesState = rulesState.map { if (it.id == id) it.copy(enabled = enabled) else it }
                    },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        val firstRule = defaultRules.first()
        val _ = composeRule.onNodeWithTag("routines_rules_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("automation_rule_card_${firstRule.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("automation_rule_toggle_${firstRule.id}").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(firstRule.id to !firstRule.enabled), toggledEvents)
    }

    @Test
    fun switchingToRoutinesTabAndCreatingCustomRoutineInvokesSaveCallback() {
        var savedRoutine: QuickRoutine? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = DefaultAutomationRules.STARTER_RULES,
                    availableAoSetNames = listOf("Default AO", "Dance AO"),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = { savedRoutine = it },
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        // Switch to Routines tab
        val _ = composeRule.onNodeWithText("Routines").performClick()
        composeRule.waitForIdle()

        // Tap "+ New" to open Routine Builder sheet
        val _ = composeRule.onNodeWithTag("routines_rules_new_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("routine_builder_sheet").assertIsDisplayed()

        // Fill in name and add a step
        val nameField = composeRule.onNodeWithTag("routine_builder_name_input")
        val _ = nameField.performScrollTo()
        nameField.performTextInput("Evening Chill")
        composeRule.waitForIdle()
        val _ = nameField.assertTextContains("Evening Chill")

        val addStepButton = composeRule.onNodeWithTag("routine_builder_add_step_button")
        val _ = addStepButton.performScrollTo()
        val _ = addStepButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val saveButton = composeRule.onNodeWithTag("routine_builder_save_button")
        val _ = saveButton.performScrollTo()
        val _ = saveButton.assertIsEnabled()
        val _ = saveButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val routine = savedRoutine
        assertNotNull("Expected custom routine to be saved", routine)
        assertEquals("Evening Chill", routine!!.name)
        assertFalse("Saved custom routine must have isBuiltIn=false", routine.isBuiltIn)
        assertTrue("Saved custom routine must have at least one step", routine.steps.isNotEmpty())
    }

    @Test
    fun pinnedAutomationBannerDisplaysUndoButtonAndTriggersCallback() {
        var undoClicked = false
        val banner = AutomationBannerState(
            executionId = 1L,
            ruleName = "Low Battery Saver",
            routineName = "Battery Saver",
            message = "Low Battery Saver ran Battery Saver",
            canUndo = true,
            isRunning = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = DefaultAutomationRules.STARTER_RULES,
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = banner,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = { undoClicked = true },
                    onDismissBanner = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("routines_studio_undo_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routines_studio_undo_button").performClick()
        composeRule.waitForIdle()

        assertTrue("Expected Undo button click to invoke onUndoBanner", undoClicked)
    }

    @Test
    fun ruleEditorWarnsWhenRegionTriggerTargetsTeleportRoutine() {
        val teleportRoutine = QuickRoutine(
            id = "custom_tp_home",
            name = "Jump Home",
            summary = "Teleport home",
            icon = QuickRoutineIcon.PLACE,
            steps = listOf(AutomationStepBuilders.landmarkStep("secondlife://Home/128/128/25")),
            isBuiltIn = false,
        )
        val regionRule = AutomationRule(
            id = "rule_loop_check",
            name = "Loop Check",
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Sand*",
            routineId = teleportRoutine.id,
            enabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL + teleportRoutine,
                    customRoutines = listOf(teleportRoutine),
                    rules = listOf(regionRule),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        // Open edit sheet for the rule that targets a teleport routine
        val _ = composeRule.onNodeWithTag("automation_rule_edit_${regionRule.id}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rule_editor_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rule_teleport_loop_warning").performScrollTo()
        val _ = composeRule.onNodeWithTag("rule_teleport_loop_warning").assertIsDisplayed()
    }
}
