package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.AutomationCondition
import app.linkpoint.core.mcp.AutomationConditionMatchMode
import app.linkpoint.core.mcp.AutomationConditionType
import app.linkpoint.core.mcp.AutomationContactSetMatch
import app.linkpoint.core.mcp.AutomationMaturityMatcher
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationStepBuilders
import app.linkpoint.core.mcp.AutomationStorageCodec
import app.linkpoint.core.mcp.AutomationStorageCodec.stringArg
import app.linkpoint.core.mcp.AutomationTriggerPayload
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.mcp.RoutineSimulationReport
import app.linkpoint.core.mcp.RoutineSimulationStepOutcome
import app.linkpoint.core.mcp.RoutineStepSimulationResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.AutomationBannerAction
import app.linkpoint.viewer.AutomationBannerEvent
import app.linkpoint.viewer.AutomationBannerState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RoutinesAndRulesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun routinesStudioFormWidthCapsWideFormsAndPreservesSingleColumnWidth() {
        composeRule.setContent {
            Column(Modifier.width(640.dp)) {
                Box(Modifier.routinesStudioFormWidth(640.dp, twoColumn = true).height(48.dp).testTag("wide_form"))
                Box(Modifier.routinesStudioFormWidth(640.dp, twoColumn = false).height(48.dp).testTag("single_form"))
                Box(Modifier.routinesStudioFormWidth(Dp.Unspecified, twoColumn = false).height(48.dp).testTag("uncapped_form"))
            }
        }

        val _ = composeRule.onNodeWithTag("wide_form").assertWidthIsEqualTo(480.dp)
        val _ = composeRule.onNodeWithTag("single_form").assertWidthIsEqualTo(640.dp)
        val _ = composeRule.onNodeWithTag("uncapped_form").assertWidthIsEqualTo(640.dp)
    }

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

        // Fill in name and outfit parameter before adding step
        val nameField = composeRule.onNodeWithTag("routine_builder_name_input")
        val _ = nameField.performScrollTo()
        nameField.performTextInput("Evening Chill")
        composeRule.waitForIdle()
        val _ = nameField.assertTextContains("Evening Chill")

        val paramField = composeRule.onNodeWithTag("routine_step_param_input")
        val _ = paramField.performScrollTo()
        paramField.performTextInput("Lounge Wear")
        composeRule.waitForIdle()

        val addStepButton = composeRule.onNodeWithTag("routine_builder_add_step_button")
        val _ = addStepButton.performScrollTo()
        val _ = addStepButton.assertIsEnabled()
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
            event = AutomationBannerEvent.AutomaticRuleExecuted(
                trigger = AutomationTriggerPayload.BatterySaverActivated("Low Battery Saver"),
                routineId = BuiltInRoutines.BATTERY_SAVER.id,
                routineName = BuiltInRoutines.BATTERY_SAVER.name,
            ),
            canUndo = true,
            isRunning = false,
            action = AutomationBannerAction.UNDO,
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

    @Test
    fun ruleEditorWarnsWhenParcelTriggerTargetsHomeTeleportRoutine() {
        val homeRoutine = QuickRoutine(
            id = "custom_go_home",
            name = "Return Home",
            summary = "Teleport home",
            icon = QuickRoutineIcon.PLACE,
            steps = listOf(AutomationStepBuilders.teleportHomeStep()),
            isBuiltIn = false,
        )
        val parcelRule = AutomationRule(
            id = "rule_home_loop_check",
            name = "Home Loop Check",
            triggerType = AutomationTriggerType.PARCEL_ENTER,
            matchValue = "Club*",
            routineId = homeRoutine.id,
            enabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL + homeRoutine,
                    customRoutines = listOf(homeRoutine),
                    rules = listOf(parcelRule),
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

        val _ = composeRule.onNodeWithTag("automation_rule_edit_${parcelRule.id}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rule_teleport_loop_warning").performScrollTo()
        val _ = composeRule.onNodeWithTag("rule_teleport_loop_warning").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rule_editor_save_button").performScrollTo()
        val _ = composeRule.onNodeWithTag("rule_editor_save_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("rule_editor_save_hint").performScrollTo()
        val _ = composeRule.onNodeWithTag("rule_editor_save_hint").assertIsDisplayed()
    }

    @Test
    fun routineBuilderLiveOutfitLandmarkAndHomePickersBuildTypedSteps() {
        var savedRoutine: QuickRoutine? = null
        val outfitId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        val outfits = listOf(
            RoutineOutfitOption(name = "Evening Gown", folderUuid = outfitId),
            RoutineOutfitOption(name = "Casual Denim", folderUuid = "11111111-2222-3333-4444-555555555555"),
        )
        val landmarks = listOf(
            RoutineLandmarkOption(label = "Sky Club", destination = "secondlife://Neon%20City/64/64/500"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = emptyList(),
                    availableAoSetNames = listOf("Club AO"),
                    availableOutfits = outfits,
                    availableLandmarks = landmarks,
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_ROUTINES,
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

        val _ = composeRule.onNodeWithTag("routines_rules_new_button").performClick()
        composeRule.waitForIdle()

        // Blank outfit disables Add step and shows inline hint; Save also shows inline hint.
        val _ = composeRule.onNodeWithTag("routine_builder_add_step_button").performScrollTo()
        val _ = composeRule.onNodeWithTag("routine_builder_add_step_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("routine_step_validation_hint").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routine_builder_save_button").performScrollTo()
        val _ = composeRule.onNodeWithTag("routine_builder_save_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("routine_builder_save_hint").performScrollTo().assertIsDisplayed()

        // Enter routine name
        val nameField = composeRule.onNodeWithTag("routine_builder_name_input")
        val _ = nameField.performScrollTo()
        nameField.performTextInput("Arrival Pack")
        composeRule.waitForIdle()

        // Pick saved outfit chip
        val outfitChip = composeRule.onNodeWithTag("routine_outfit_pick_$outfitId")
        val _ = outfitChip.performScrollTo()
        val _ = outfitChip.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val addButton = composeRule.onNodeWithTag("routine_builder_add_step_button")
        val _ = addButton.performScrollTo()
        val _ = addButton.assertIsEnabled()
        val _ = addButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Switch to Landmark, verify blank disables Add step, pick landmark chip, add step
        val landmarkKind = composeRule.onNodeWithTag("routine_step_kind_landmark")
        val _ = landmarkKind.performScrollTo()
        val _ = landmarkKind.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("routine_builder_add_step_button").performScrollTo()
        val _ = composeRule.onNodeWithTag("routine_builder_add_step_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("routine_step_validation_hint").performScrollTo().assertIsDisplayed()

        val landmarkChip = composeRule.onNodeWithTag("routine_landmark_pick_0")
        val _ = landmarkChip.performScrollTo()
        val _ = landmarkChip.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = addButton.performScrollTo()
        val _ = addButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Tap explicit Home chip and add Home teleport step
        val homeChip = composeRule.onNodeWithTag("routine_landmark_pick_home")
        val _ = homeChip.performScrollTo()
        val _ = homeChip.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = addButton.performScrollTo()
        val _ = addButton.assertIsEnabled()
        val _ = addButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Save routine
        val saveButton = composeRule.onNodeWithTag("routine_builder_save_button")
        val _ = saveButton.performScrollTo()
        val _ = saveButton.assertIsEnabled()
        val _ = saveButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val routine = savedRoutine
        assertNotNull(routine)
        assertEquals(3, routine!!.steps.size)
        assertEquals("wear_or_detach_inventory", routine.steps[0].toolName)
        assertEquals(outfitId, routine.steps[0].stringArg("folderUuid"))
        assertEquals("Evening Gown", routine.steps[0].stringArg("query"))
        assertEquals("teleport_to_slurl", routine.steps[1].toolName)
        assertEquals("secondlife://Neon%20City/64/64/500", routine.steps[1].stringArg("destination"))
        assertEquals("teleport_history_action", routine.steps[2].toolName)
        assertEquals("home", routine.steps[2].stringArg("action"))
        assertTrue(AutomationStepBuilders.containsTeleportStep(routine))
    }

    @Test
    fun routineBuilderEditsExistingStepInPlacePreservingOrder() {
        var savedRoutine: QuickRoutine? = null
        val existingRoutine = QuickRoutine(
            id = "custom_edit_steps",
            name = "Photo Setup",
            summary = "3 steps",
            icon = QuickRoutineIcon.PHOTO_CAMERA,
            steps = listOf(
                AutomationStepBuilders.outfitStep("Old Outfit"),
                AutomationStepBuilders.weatherStep("clear"),
                AutomationStepBuilders.stopMovementStep(),
            ),
            isBuiltIn = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL + existingRoutine,
                    customRoutines = listOf(existingRoutine),
                    rules = emptyList(),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_ROUTINES,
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

        // Open existing custom routine for editing
        val _ = composeRule.onNodeWithTag("automation_routine_edit_${existingRoutine.id}").performClick()
        composeRule.waitForIdle()

        // Tap Edit on step 1 (index 0: Old Outfit)
        val editFirst = composeRule.onNodeWithTag("routine_step_edit_0")
        val _ = editFirst.performScrollTo()
        val _ = editFirst.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Verify composer loaded "Old Outfit" and switched to Update step + Cancel edit
        val paramInput = composeRule.onNodeWithTag("routine_step_param_input")
        val _ = paramInput.performScrollTo()
        val _ = paramInput.assertTextContains("Old Outfit")
        val _ = composeRule.onNodeWithTag("routine_builder_cancel_edit_button").performScrollTo()
        val _ = composeRule.onNodeWithTag("routine_builder_cancel_edit_button").assertIsDisplayed()

        // Replace text with "Studio Jacket" and tap Update step
        val _ = paramInput.performScrollTo()
        paramInput.performTextClearance()
        paramInput.performTextInput("Studio Jacket")
        composeRule.waitForIdle()

        val updateBtn = composeRule.onNodeWithTag("routine_builder_update_step_button")
        val _ = updateBtn.performScrollTo()
        val _ = updateBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Save routine and verify step 0 updated in place while steps 1 and 2 kept order
        val saveBtn = composeRule.onNodeWithTag("routine_builder_save_button")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val routine = savedRoutine
        assertNotNull(routine)
        assertEquals(3, routine!!.steps.size)
        assertEquals("Studio Jacket", routine.steps[0].stringArg("query"))
        assertEquals("set_weather", routine.steps[1].toolName)
        assertEquals("stop_movement", routine.steps[2].toolName)
    }

    @Test
    fun ruleEditorDisplaysCustomDebounceAndCooldownAndInlineSaveHint() {
        var savedRule: AutomationRule? = null
        val customTimingRule = AutomationRule(
            id = "rule_custom_timing",
            name = "Custom Timing Rule",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.BATTERY_OR_THERMAL,
            enabled = true,
            debounceMs = 45_000L,
            cooldownMs = 900_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = listOf(customTimingRule),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_AUTO_RULES,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = { savedRule = it },
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        // Open edit sheet for rule with custom 45s debounce and 900s cooldown
        val _ = composeRule.onNodeWithTag("automation_rule_edit_${customTimingRule.id}").performClick()
        composeRule.waitForIdle()

        // Debounce / Cooldown accordion is collapsed by default and surfaces active override badge.
        composeRule.onNodeWithTag("rule_debounce_custom_chip").assertDoesNotExist()
        val _ = composeRule
            .onNodeWithTag("rule_debounce_cooldown_accordion_override_badge", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rule_debounce_cooldown_accordion_header")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val debounceChip = composeRule.onNodeWithTag("rule_debounce_custom_chip")
        val _ = debounceChip.performScrollTo()
        val _ = debounceChip.assertIsSelected()
        val _ = debounceChip.assertTextContains("45", substring = true)

        val cooldownChip = composeRule.onNodeWithTag("rule_cooldown_custom_chip")
        val _ = cooldownChip.performScrollTo()
        val _ = cooldownChip.assertIsSelected()
        val _ = cooldownChip.assertTextContains("900", substring = true)

        // Clearing rule name disables Save and displays inline validation hint
        val nameInput = composeRule.onNodeWithTag("rule_editor_name_input")
        val _ = nameInput.performScrollTo()
        nameInput.performTextClearance()
        composeRule.waitForIdle()

        val saveBtn = composeRule.onNodeWithTag("rule_editor_save_button")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("rule_editor_save_hint").performScrollTo()
        val _ = composeRule.onNodeWithTag("rule_editor_save_hint").assertIsDisplayed()

        // Restore name, edit custom debounce to 75s, and save
        val _ = nameInput.performScrollTo()
        nameInput.performTextInput("Updated Rule")
        composeRule.waitForIdle()

        val _ = debounceChip.performScrollTo()
        val _ = debounceChip.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val customDebounceInput = composeRule.onNodeWithTag("rule_debounce_custom_input")
        val _ = customDebounceInput.performScrollTo()
        customDebounceInput.performTextClearance()
        customDebounceInput.performTextInput("75")
        composeRule.waitForIdle()

        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.assertIsEnabled()
        val _ = saveBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val rule = savedRule
        assertNotNull(rule)
        assertEquals("Updated Rule", rule!!.name)
        assertEquals(75_000L, rule.debounceMs)
        assertEquals(900_000L, rule.cooldownMs)
    }

    @Test
    fun buildRoutineLandmarkOptionsPrioritizesFavoritesAndDeduplicatesDestinations() {
        val favId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val otherId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val unresolvedId = UUID.fromString("00000000-0000-0000-0000-000000000003")
        val folderId = UUID.fromString("00000000-0000-0000-0000-000000000010")

        val favItem = InventoryItem(
            id = favId,
            parentId = folderId,
            name = "Favorite Plaza",
            assetType = 3,
            invType = 3,
            assetId = null,
            description = "",
        )
        val otherItem = InventoryItem(
            id = otherId,
            parentId = folderId,
            name = "Duplicate Plaza",
            assetType = 3,
            invType = 3,
            assetId = null,
            description = "",
        )
        val unresolvedItem = InventoryItem(
            id = unresolvedId,
            parentId = folderId,
            name = "Pending Landmark",
            assetType = 3,
            invType = 3,
            assetId = null,
            description = "",
        )
        val resolved = mapOf(
            favId to ResolvedLandmark(
                itemId = favId,
                assetId = null,
                name = "Favorite Plaza",
                description = "",
                isFavorite = true,
                regionName = "Ahern",
                localX = 128f,
                localY = 128f,
                localZ = 25f,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
            otherId to ResolvedLandmark(
                itemId = otherId,
                assetId = null,
                name = "Duplicate Plaza",
                description = "",
                isFavorite = false,
                regionName = "Ahern",
                localX = 128f,
                localY = 128f,
                localZ = 25f,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
        )
        val recent = listOf(
            TeleportHistoryEntry(
                regionName = "Ahern",
                regionHandle = 1L,
                x = 128f,
                y = 128f,
                z = 25f,
                timestampMs = 100L,
            ),
            TeleportHistoryEntry(
                regionName = "Sand Box",
                regionHandle = 2L,
                x = 10f,
                y = 20f,
                z = 30f,
                timestampMs = 200L,
            ),
        )

        val options = buildRoutineLandmarkOptions(
            favoriteLandmarks = listOf(favItem),
            allLandmarks = listOf(otherItem, unresolvedItem),
            resolvedLandmarks = resolved,
            recentTeleportLocations = recent,
            inventory = InventoryState(),
        )

        assertEquals(2, options.size)
        assertEquals("Favorite Plaza", options[0].label)
        assertEquals("secondlife://Ahern/128/128/25", options[0].destination)
        assertEquals("Sand Box (10, 20, 30)", options[1].label)
        assertEquals("secondlife://Sand%20Box/10/20/30", options[1].destination)
    }

    @Test
    fun killSwitchBannerRendersInlineResetButtonWhenCallbackProvided() {
        var resetClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = DefaultAutomationRules.STARTER_RULES,
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = true,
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
                    onResetKillSwitch = { resetClicked = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("automation_kill_switch_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("automation_kill_switch_reset_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Expected Reset button click to invoke onResetKillSwitch", resetClicked)
    }

    @Test
    fun ruleEditorCreatesContextualCrowdRuleWithGuardConditionAndDisplaysSummary() {
        var savedRule: AutomationRule? = null
        var rulesState by mutableStateOf<List<AutomationRule>>(emptyList())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = rulesState,
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_AUTO_RULES,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = { rule ->
                        savedRule = rule
                        rulesState = rulesState + rule
                    },
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        // Open New Auto Rule bottom sheet
        val _ = composeRule.onNodeWithTag("routines_rules_new_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rule_editor_sheet").assertIsDisplayed()

        // Enter rule name
        val nameInput = composeRule.onNodeWithTag("rule_editor_name_input")
        val _ = nameInput.performScrollTo()
        nameInput.performTextInput("Night Club Crowd Guard")
        composeRule.waitForIdle()

        // Select Social & Crowd category (auto-selects CROWD_COUNT_HIGH) and pick preset 35
        val socialCat = composeRule.onNodeWithTag("rule_trigger_cat_social_crowd")
        val _ = socialCat.performScrollTo()
        val _ = socialCat.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val preset35 = composeRule.onNodeWithTag("rule_crowd_preset_35")
        val _ = preset35.performScrollTo()
        val _ = preset35.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Guard conditions accordion is collapsed by default; expand it before configuring guards.
        composeRule.onNodeWithTag("rule_guard_add_button").assertDoesNotExist()
        composeRule.onNodeWithTag("rule_guard_conditions_accordion_override_badge", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rule_guard_conditions_accordion_header")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Toggle guard match mode to Match any and add default Local schedule guard
        val matchModeToggle = composeRule.onNodeWithTag("rule_guard_match_mode_toggle")
        val _ = matchModeToggle.performScrollTo()
        val _ = matchModeToggle.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val addGuardBtn = composeRule.onNodeWithTag("rule_guard_add_button")
        val _ = addGuardBtn.performScrollTo()
        val _ = addGuardBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val confirmGuardBtn = composeRule.onNodeWithTag("rule_guard_confirm_add")
        val _ = confirmGuardBtn.performScrollTo()
        val _ = confirmGuardBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rule_guard_row_0").performScrollTo().assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("rule_guard_conditions_accordion_override_badge", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Save rule
        val saveBtn = composeRule.onNodeWithTag("rule_editor_save_button")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.assertIsEnabled()
        val _ = saveBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val rule = savedRule
        assertNotNull("Expected contextual rule to be saved", rule)
        assertEquals("Night Club Crowd Guard", rule!!.name)
        assertEquals(AutomationTriggerType.CROWD_COUNT_HIGH, rule.triggerType)
        assertEquals("35", rule.matchValue)
        assertEquals(AutomationConditionMatchMode.ANY, rule.conditionMatchMode)
        assertEquals(
            listOf(AutomationCondition(AutomationConditionType.LOCAL_SCHEDULE, "20:00-02:00")),
            rule.conditions,
        )

        // Verify saved rule card renders primary trigger + guard summary in Auto Rules list
        val _ = composeRule.onNodeWithTag("automation_rule_card_${rule.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("35+", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("20:00–02:00", substring = true).assertIsDisplayed()
    }

    @Test
    fun ruleEditorWarnsWhenRegionMaturityTriggerTargetsTeleportRoutine() {
        val teleportRoutine = QuickRoutine(
            id = "custom_tp_maturity",
            name = "Escape Adult",
            summary = "Teleport home",
            icon = QuickRoutineIcon.PLACE,
            steps = listOf(AutomationStepBuilders.teleportHomeStep()),
            isBuiltIn = false,
        )
        val maturityRule = AutomationRule(
            id = "rule_maturity_loop_ui",
            name = "Adult Teleport Check",
            triggerType = AutomationTriggerType.REGION_MATURITY_ENTER,
            matchValue = "ADULT",
            routineId = teleportRoutine.id,
            enabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL + teleportRoutine,
                    customRoutines = listOf(teleportRoutine),
                    rules = listOf(maturityRule),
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

        val _ = composeRule.onNodeWithTag("automation_rule_edit_${maturityRule.id}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rule_teleport_loop_warning").performScrollTo()
        val _ = composeRule.onNodeWithTag("rule_teleport_loop_warning").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rule_editor_save_button").performScrollTo()
        val _ = composeRule.onNodeWithTag("rule_editor_save_button").assertIsNotEnabled()
    }

    @Test
    fun scheduleWindowEditorPreservesSelectedDaysWhenTypingThroughInvalidTimeInTriggerAndGuard() {
        var savedRule: AutomationRule? = null
        val scheduleRule = AutomationRule(
            id = "rule_friday_night",
            name = "Friday Night",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.SCHEDULE_WINDOW_START,
            matchValue = "20:00-02:00@5",
            enabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = listOf(scheduleRule),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_AUTO_RULES,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = { savedRule = it },
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("automation_rule_edit_${scheduleRule.id}").performClick()
        composeRule.waitForIdle()

        // Friday (day 5) starts selected in trigger editor.
        val triggerFriChip = composeRule.onNodeWithTag("rule_schedule_day_5")
        val _ = triggerFriChip.performScrollTo()
        val _ = triggerFriChip.assertIsSelected()

        // Edit start time through an invalid intermediate string ("2000") and then to "21:00".
        val triggerStartInput = composeRule.onNodeWithTag("rule_schedule_start_input")
        val _ = triggerStartInput.performScrollTo()
        triggerStartInput.performTextReplacement("2000")
        composeRule.waitForIdle()

        val _ = triggerFriChip.performScrollTo()
        val _ = triggerFriChip.assertIsSelected()

        val _ = triggerStartInput.performScrollTo()
        triggerStartInput.performTextReplacement("21:00")
        composeRule.waitForIdle()

        val _ = triggerFriChip.performScrollTo()
        val _ = triggerFriChip.assertIsSelected()

        // Also expand the guard conditions accordion and open the guard composer (defaults to LOCAL_SCHEDULE).
        val _ = composeRule.onNodeWithTag("rule_guard_conditions_accordion_header")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val addGuardBtn = composeRule.onNodeWithTag("rule_guard_add_button")
        val _ = addGuardBtn.performScrollTo()
        val _ = addGuardBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val guardFriChip = composeRule.onNodeWithTag("guard_schedule_day_5")
        val _ = guardFriChip.performScrollTo()
        val _ = guardFriChip.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = guardFriChip.assertIsSelected()

        val guardStartInput = composeRule.onNodeWithTag("guard_schedule_start_input")
        val _ = guardStartInput.performScrollTo()
        guardStartInput.performTextReplacement("2000")
        composeRule.waitForIdle()
        val _ = guardFriChip.performScrollTo()
        val _ = guardFriChip.assertIsSelected()

        val _ = guardStartInput.performScrollTo()
        guardStartInput.performTextReplacement("21:00")
        composeRule.waitForIdle()

        val confirmGuardBtn = composeRule.onNodeWithTag("rule_guard_confirm_add")
        val _ = confirmGuardBtn.performScrollTo()
        val _ = confirmGuardBtn.assertIsEnabled()
        val _ = confirmGuardBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val saveBtn = composeRule.onNodeWithTag("rule_editor_save_button")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.assertIsEnabled()
        val _ = saveBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val rule = savedRule
        assertNotNull(rule)
        assertEquals("21:00-02:00@5", rule!!.matchValue)
        assertEquals(
            listOf(AutomationCondition(AutomationConditionType.LOCAL_SCHEDULE, "21:00-02:00@5")),
            rule.conditions,
        )
    }

    @Test
    fun friendOrContactSetEditorKeepsSpecificModeWhenSwitchingFromContactSetOrClearingInput() {
        var savedRule: AutomationRule? = null
        val contactSets = listOf(
            ContactSet(id = "close_friends", name = "Close Friends", memberIds = listOf("friend-1")),
        )
        val friendRule = AutomationRule(
            id = "rule_vip_friend",
            name = "VIP Friend",
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerType = AutomationTriggerType.FRIEND_NEARBY,
            matchValue = AutomationContactSetMatch.forContactSet("close_friends"),
            enabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = listOf(friendRule),
                    availableAoSetNames = emptyList(),
                    availableContactSets = contactSets,
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_AUTO_RULES,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = { savedRule = it },
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("automation_rule_edit_${friendRule.id}").performClick()
        composeRule.waitForIdle()

        // Switch from Contact Set to Specific friend -> chip stays selected and text input is visible.
        val specificChip = composeRule.onNodeWithTag("rule_friend_scope_specific")
        val _ = specificChip.performScrollTo()
        val _ = specificChip.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = specificChip.assertIsSelected()
        val targetInput = composeRule.onNodeWithTag("rule_friend_target_input")
        val _ = targetInput.performScrollTo().assertIsDisplayed()

        // Type a name, clear it completely, verify Specific friend stays selected and input stays visible, then type another name.
        targetInput.performTextInput("Aria Vance")
        composeRule.waitForIdle()
        targetInput.performTextClearance()
        composeRule.waitForIdle()

        val _ = specificChip.performScrollTo().assertIsSelected()
        val _ = targetInput.performScrollTo().assertIsDisplayed()

        targetInput.performTextInput("Kai Sol")
        composeRule.waitForIdle()

        val saveBtn = composeRule.onNodeWithTag("rule_editor_save_button")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val rule = savedRule
        assertNotNull(rule)
        assertEquals("Kai Sol", rule!!.matchValue)
    }

    @Test
    fun emptyRegionMaturityGuardDisplaysAnyMaturityLabelMatchingEngineSemantics() {
        val emptyMaturityRule = AutomationRule(
            id = "rule_empty_maturity_guard",
            name = "Any Maturity Guard Rule",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.CROWD_COUNT_HIGH,
            matchValue = "20",
            enabled = true,
            conditions = listOf(
                AutomationCondition(AutomationConditionType.REGION_MATURITY, ""),
            ),
        )

        // Engine semantics: empty maturity tiers match General, Moderate, and Adult.
        assertTrue(AutomationMaturityMatcher.matches("", RegionRatingKind.GENERAL))
        assertTrue(AutomationMaturityMatcher.matches("", RegionRatingKind.MODERATE))
        assertTrue(AutomationMaturityMatcher.matches("", RegionRatingKind.ADULT))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = listOf(emptyMaturityRule),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_AUTO_RULES,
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

        val _ = composeRule.onNodeWithTag("automation_rule_edit_${emptyMaturityRule.id}").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rule_guard_row_0").assertDoesNotExist()
        val _ = composeRule
            .onNodeWithTag("rule_guard_conditions_accordion_override_badge", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rule_guard_conditions_accordion_header")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val guardRow = composeRule.onNodeWithTag("rule_guard_row_0")
        val _ = guardRow.performScrollTo().assertIsDisplayed()
        val _ = composeRule
            .onNode(hasText("Any maturity", substring = true) and hasAnyAncestor(hasTestTag("rule_guard_row_0")))
            .assertIsDisplayed()
        composeRule.onAllNodesWithText("Moderate", substring = true).assertCountEquals(0)
    }

    @Test
    fun crowdTriggerDescriptionsUseSingularAndPluralAvatarCounts() {
        var singularHigh = ""
        var pluralHigh = ""
        var singularLow = ""
        var pluralLow = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                singularHigh = formatTriggerDescription(
                    AutomationRule(
                        id = "rule_crowd_high_1",
                        name = "Crowd High 1",
                        routineId = BuiltInRoutines.BATTERY_SAVER.id,
                        triggerType = AutomationTriggerType.CROWD_COUNT_HIGH,
                        matchValue = "1",
                    ),
                )
                pluralHigh = formatTriggerDescription(
                    AutomationRule(
                        id = "rule_crowd_high_15",
                        name = "Crowd High 15",
                        routineId = BuiltInRoutines.BATTERY_SAVER.id,
                        triggerType = AutomationTriggerType.CROWD_COUNT_HIGH,
                        matchValue = "15",
                    ),
                )
                singularLow = formatTriggerDescription(
                    AutomationRule(
                        id = "rule_crowd_low_1",
                        name = "Crowd Low 1",
                        routineId = BuiltInRoutines.BATTERY_SAVER.id,
                        triggerType = AutomationTriggerType.CROWD_COUNT_LOW,
                        matchValue = "1",
                    ),
                )
                pluralLow = formatTriggerDescription(
                    AutomationRule(
                        id = "rule_crowd_low_3",
                        name = "Crowd Low 3",
                        routineId = BuiltInRoutines.BATTERY_SAVER.id,
                        triggerType = AutomationTriggerType.CROWD_COUNT_LOW,
                        matchValue = "3",
                    ),
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals("Trigger: Crowd reaches 1+ avatar", singularHigh)
        assertEquals("Trigger: Crowd reaches 15+ avatars", pluralHigh)
        assertEquals("Trigger: Crowd drops to 1 or fewer avatar", singularLow)
        assertEquals("Trigger: Crowd drops to 3 or fewer avatars", pluralLow)
    }

    @Test
    fun createBatteryThresholdRuleWithPresetChipAndOnBatteryGuard() {
        var savedRule: AutomationRule? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = emptyList(),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_AUTO_RULES,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = { savedRule = it },
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("routines_rules_new_button").performClick()
        composeRule.waitForIdle()

        // Select Device category -> Battery Below trigger -> 15% preset chip.
        val _ = composeRule.onNodeWithTag("rule_trigger_cat_device").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rule_trigger_battery_below").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rule_battery_preset_15").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Expand guard conditions accordion and add "Only on battery" guard condition.
        val _ = composeRule.onNodeWithTag("rule_guard_conditions_accordion_header")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rule_guard_add_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rule_guard_type_on_battery").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rule_guard_confirm_add").performScrollTo().performClick()
        composeRule.waitForIdle()

        val saveBtn = composeRule.onNodeWithTag("rule_editor_save_button")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val rule = savedRule
        assertNotNull(rule)
        assertEquals(AutomationTriggerType.BATTERY_BELOW, rule!!.triggerType)
        assertEquals("15", rule.matchValue)
        assertEquals(1, rule.conditions.size)
        assertEquals(AutomationConditionType.ON_BATTERY, rule.conditions.first().type)
    }

    @Test
    fun routineBuilderCreatesEnduranceGraphicsStepWithFpsCapDataSaverAndPocketMode() {
        var savedRoutine: QuickRoutine? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = emptyList(),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_ROUTINES,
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

        val _ = composeRule.onNodeWithTag("routines_rules_new_button").performClick()
        composeRule.waitForIdle()

        val nameInput = composeRule.onNodeWithTag("routine_builder_name_input")
        nameInput.performTextInput("My Endurance")
        composeRule.waitForIdle()

        // Icon picker accordion is collapsed by default with no active override for the default icon.
        val _ = composeRule.onNodeWithTag("routine_icon_picker_accordion_header").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("routine_icon_picker_accordion_override_badge", useUnmergedTree = true)
            .assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("routine_step_kind_graphics").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Graphics advanced accordion (FPS cap, Data Saver, Pocket Mode) is collapsed by default.
        composeRule.onNodeWithTag("routine_graphics_fps_30").assertDoesNotExist()
        composeRule.onNodeWithTag("routine_graphics_advanced_accordion_override_badge", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("routine_graphics_advanced_accordion_header")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("routine_graphics_fps_30").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("routine_graphics_data_saver_strict").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("routine_graphics_pocket_pause").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("routine_graphics_advanced_accordion_override_badge", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routine_builder_add_step_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val saveBtn = composeRule.onNodeWithTag("routine_builder_save_button")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val routine = savedRoutine
        assertNotNull(routine)
        assertEquals("My Endurance", routine!!.name)
        assertEquals(1, routine.steps.size)
        val step = routine.steps.first()
        assertEquals("configure_viewer_settings", step.toolName)
        assertEquals("\"30\"", step.arguments["frameRateCap"]?.toString())
        assertEquals("\"strict\"", step.arguments["cellularDataSaverPreset"]?.toString())
        assertEquals("true", step.arguments["pocketModeEnabled"]?.toString())
    }

    @Test
    fun routineStudioAllToolsPickerFiltersCatalogExcludesRestrictedToolsAndBuildsSchemaStep() {
        var savedRoutine: QuickRoutine? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = emptyList(),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_ROUTINES,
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

        val _ = composeRule.onNodeWithTag("routines_rules_new_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("routine_builder_name_input").performTextInput("Voice Mute Check")
        composeRule.waitForIdle()

        // Expand the dynamic 38-tool All Tools picker.
        val _ = composeRule.onNodeWithTag("routine_studio_all_tools_accordion_header")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Restricted tools must never appear even when searched explicitly.
        val searchInput = composeRule.onNodeWithTag("routine_studio_tool_search_input")
        val _ = searchInput.performScrollTo()
        searchInput.performTextInput("rez_prim")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("routine_studio_tool_rez_prim").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("routine_studio_no_tools_match").performScrollTo().assertIsDisplayed()

        // Search for an allowed generic tool outside the 10 specialized pickers.
        searchInput.performTextReplacement("voice_media_control")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("routine_studio_tool_voice_media_control")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Schema-driven parameter editor renders enum chip for voice_media_control.action.
        val _ = composeRule.onNodeWithTag("routine_schema_editor_voice_media_control")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routine_schema_enum_action_toggle_mute")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("routine_builder_add_step_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("routine_builder_save_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val routine = savedRoutine
        assertNotNull(routine)
        assertEquals(1, routine!!.steps.size)
        assertEquals("voice_media_control", routine.steps.first().toolName)
        assertEquals("toggle_mute", routine.steps.first().stringArg("action"))
    }

    @Test
    fun routineStudioDryRunTabShowsStepTimelineAndFixButtonJumpsBackToBuild() {
        var simulateCalls = 0
        val customRoutine = QuickRoutine(
            id = "custom_dry_run_demo",
            name = "Dry-Run Demo",
            summary = "Two-step dry-run test routine",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = listOf(
                AutomationStepBuilders.outfitStep("Lounge Wear"),
                requireNotNull(
                    AutomationStepBuilders.genericToolStep(
                        toolName = "sit_or_stand",
                        arguments = buildJsonObject { put("action", JsonPrimitive("stand")) },
                    ),
                ),
            ),
            isBuiltIn = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL + customRoutine,
                    customRoutines = listOf(customRoutine),
                    rules = emptyList(),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_ROUTINES,
                    onSimulateRoutine = { routine ->
                        simulateCalls++
                        RoutineSimulationReport(
                            routineId = routine.id,
                            routineName = routine.name,
                            killSwitchEngaged = false,
                            steps = listOf(
                                RoutineStepSimulationResult(
                                    stepIndex = 0,
                                    step = routine.steps[0],
                                    toolCategory = McpToolCategory.SOCIAL,
                                    outcome = RoutineSimulationStepOutcome.READY,
                                    policyPermission = McpToolPermission.ALLOW,
                                    reason = "Ready to run without extra confirmation.",
                                ),
                                RoutineStepSimulationResult(
                                    stepIndex = 1,
                                    step = routine.steps[1],
                                    toolCategory = McpToolCategory.SOCIAL,
                                    outcome = RoutineSimulationStepOutcome.BLOCKED,
                                    policyPermission = McpToolPermission.OFF,
                                    reason = "Policy blocks this tool.",
                                ),
                            ),
                            overallOutcome = RoutineSimulationStepOutcome.BLOCKED,
                            summary = "1 ready, 1 blocked",
                        )
                    },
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

        val _ = composeRule.onNodeWithTag("automation_routine_edit_${customRoutine.id}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("routine_studio_tab_dry_run").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("routine_dry_run_summary_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routine_dry_run_step_0").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routine_dry_run_step_1").performScrollTo().assertIsDisplayed()
        assertTrue("Expected dry-run simulator callback to run", simulateCalls >= 1)

        // Tapping Fix on the blocked step jumps back to the Build tab with the step loaded for editing.
        val _ = composeRule.onNodeWithTag("routine_dry_run_fix_step_1")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("routine_builder_update_step_button")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun automationRuleCardDryRunOpensRuleDryRunSheetWithZeroSideEffects() {
        val starterRule = DefaultAutomationRules.STARTER_RULES.first()
        var ranRoutineCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = listOf(starterRule),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_AUTO_RULES,
                    onBack = {},
                    onRunRoutine = { ranRoutineCount++ },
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

        val _ = composeRule.onNodeWithTag("automation_rule_simulate_${starterRule.id}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("automation_rule_dry_run_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("automation_rule_dry_run_outcome_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("automation_rule_dry_run_checks_card").performScrollTo().assertIsDisplayed()
        assertEquals("Rule dry-run must never execute a live routine", 0, ranRoutineCount)
    }

    @Test
    fun routineManageCardShareOpensRecipeShareSheetWithQrAndDeepLink() {
        val targetRoutine = BuiltInRoutines.BATTERY_SAVER

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = emptyList(),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_ROUTINES,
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

        val _ = composeRule.onNodeWithTag("automation_routine_share_${targetRoutine.id}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("routine_recipe_share_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routine_recipe_qr_canvas").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routine_recipe_deep_link_text")
            .performScrollTo()
            .assertTextContains("linkpoint://routine-recipe", substring = true)
    }

    @Test
    fun importRecipeSheetStripsDisallowedToolsRemapsLocalRefsAndRequiresExplicitConfirmation() {
        var savedRoutine: QuickRoutine? = null
        val sharedJson = """
            {
              "schemaVersion": 1,
              "type": "${AutomationStorageCodec.RECIPE_ENVELOPE_TYPE}",
              "recipe": {
                "id": "shared_club_prep",
                "name": "Club Prep",
                "icon": "SPARKLES",
                "steps": [
                  {
                    "toolName": "rez_prim",
                    "arguments": {"primType": "box"}
                  },
                  {
                    "toolName": "wear_or_detach_inventory",
                    "arguments": {"action": "wear_outfit", "query": "Sender Outfit"}
                  }
                ]
              }
            }
        """.trimIndent()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = emptyList(),
                    availableAoSetNames = listOf("Club AO"),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    initialTab = TAB_ROUTINES,
                    initialImportRecipePayload = sharedJson,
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

        // Sheet opens automatically on initialImportRecipePayload, but does NOT save without explicit confirmation.
        val _ = composeRule.onNodeWithTag("routine_recipe_import_sheet").assertIsDisplayed()
        assertEquals(null, savedRoutine)

        // Stripped disallowed tool warning and local outfit reference remap card are visible.
        val _ = composeRule.onNodeWithTag("routine_recipe_import_stripped_warning")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routine_recipe_import_local_refs_card")
            .performScrollTo()
            .assertIsDisplayed()

        // Remap the local outfit reference before confirming.
        val remapField = composeRule.onNodeWithTag("routine_recipe_remap_0")
        val _ = remapField.performScrollTo()
        remapField.performTextReplacement("My Local Club Fit")
        composeRule.waitForIdle()

        // Explicit confirmation saves the sanitized & remapped routine.
        val _ = composeRule.onNodeWithTag("routine_recipe_import_confirm_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val imported = savedRoutine
        assertNotNull("Expected routine to be saved only after explicit confirmation", imported)
        assertEquals("Club Prep", imported!!.name)
        assertEquals(1, imported.steps.size)
        assertEquals("wear_or_detach_inventory", imported.steps.first().toolName)
        assertEquals("My Local Club Fit", imported.steps.first().stringArg("query"))
    }
}
