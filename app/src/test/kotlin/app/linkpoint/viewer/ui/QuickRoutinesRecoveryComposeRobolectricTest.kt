package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QuickRoutinesRecoveryComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        host = app.host
        host.resetMcpKillSwitch()
        host.stopQuickRoutine()
        host.dismissQuickRoutineStatus()
        host.setPrivacyShieldManualEnabled(false)
        host.setMiniMapVisible(true)
        host.clearMcpAuditLog()
    }

    @After
    fun tearDown() {
        host.resetMcpKillSwitch()
        host.stopQuickRoutine()
        host.dismissQuickRoutineStatus()
        host.setPrivacyShieldManualEnabled(false)
    }

    @Test
    fun tappingRoutineCardOpensPreviewDialogAndOnlyRunsAfterConfirm() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickRoutinesSection(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("quick_routine_card_photo_studio").performClick()
        composeRule.waitForIdle()

        // Preview dialog is shown with localized summary and ordered steps; routine has not started yet.
        assertEquals(QuickRoutineStatus.Idle, host.quickRoutineStatus.value)
        val _ = composeRule.onNodeWithTag("quick_routine_preview_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_routine_preview_summary")
            .assertIsDisplayed()
            .assertTextContains("Front camera", substring = true)
        val _ = composeRule.onNodeWithTag("quick_routine_preview_step_0")
            .assertIsDisplayed()
            .assertTextContains("1. Front Camera")
        val _ = composeRule.onNodeWithTag("quick_routine_preview_step_1")
            .assertIsDisplayed()
            .assertTextContains("2. Portrait Look")
        val _ = composeRule.onNodeWithTag("quick_routine_preview_step_2")
            .assertIsDisplayed()
            .assertTextContains("3. Editorial Pose")
        val _ = composeRule.onNodeWithTag("quick_routine_preview_step_3")
            .assertIsDisplayed()
            .assertTextContains("4. Clear Weather")

        val _ = composeRule.onNodeWithTag("quick_routine_preview_cancel_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("quick_routine_preview_dialog").assertDoesNotExist()
        assertEquals(QuickRoutineStatus.Idle, host.quickRoutineStatus.value)
    }

    @Test
    fun runningPrivacyShieldRoutineCapturesSnapshotAndUndoRestoresManualShield() {
        assertFalse(host.privacyShieldState.value.manualEnabled)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickRoutinesSection(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("quick_routine_card_privacy_shield")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_routine_preview_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_routine_preview_run_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.quickRoutineStatus.value is QuickRoutineStatus.Completed
        }
        composeRule.waitForIdle()

        assertTrue(host.privacyShieldState.value.manualEnabled)
        assertTrue(host.canUndoQuickRoutine.value)

        val _ = composeRule.onNodeWithTag("quick_routine_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_routine_undo_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertFalse(host.privacyShieldState.value.manualEnabled)
        assertFalse(host.canUndoQuickRoutine.value)
        assertEquals(QuickRoutineStatus.Idle, host.quickRoutineStatus.value)
        assertTrue(
            host.mcpPolicy.auditLog.value.any { entry ->
                entry.action == "ROUTINE_UNDO" && entry.note.contains("Transient actions")
            },
        )
    }

    @Test
    fun cancelledBannerExposesRetryAndUndoAndRespectsZeroCompletedSteps() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickRoutinesSection(host = host)
            }
        }

        // Capture a manual snapshot by running Privacy Shield first, then simulate a mid-run cancellation.
        host.startQuickRoutine(BuiltInRoutines.PRIVACY_SHIELD)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.quickRoutineStatus.value is QuickRoutineStatus.Completed
        }
        assertTrue(host.privacyShieldState.value.manualEnabled)

        setRunnerStatus(
            QuickRoutineStatus.Cancelled(
                routineId = BuiltInRoutines.PRIVACY_SHIELD.id,
                routineName = BuiltInRoutines.PRIVACY_SHIELD.name,
                completedSteps = 1,
                totalSteps = 1,
                reason = "Stopped by user",
            ),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_routine_retry_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("quick_routine_undo_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertFalse(host.privacyShieldState.value.manualEnabled)
        assertFalse(host.canUndoQuickRoutine.value)

        // When 0 steps executed, Undo must not be shown, while Retry re-runs the routine.
        setRunnerStatus(
            QuickRoutineStatus.Cancelled(
                routineId = BuiltInRoutines.PRIVACY_SHIELD.id,
                routineName = BuiltInRoutines.PRIVACY_SHIELD.name,
                completedSteps = 0,
                totalSteps = 1,
                reason = "Stopped by user",
            ),
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("quick_routine_undo_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("quick_routine_retry_button")
            .assertIsDisplayed()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.quickRoutineStatus.value is QuickRoutineStatus.Completed
        }
        assertTrue(host.privacyShieldState.value.manualEnabled)
    }

    @Test
    fun failedBannerShowsRetryAndUndoWhenPriorStepsExecutedAndHidesUndoOnStep1Failure() {
        val customRoutine = QuickRoutine(
            id = "custom_failing_recovery_test",
            name = "Custom Failing",
            summary = "Hide minimap then fail",
            icon = QuickRoutineIcon.BATTERY_SAVER,
            steps = listOf(
                QuickRoutineStep(
                    label = "Hide Minimap",
                    toolName = "configure_viewer_settings",
                    arguments = buildJsonObject { put("miniMapVisible", false) },
                ),
                QuickRoutineStep(
                    label = "Bad Step",
                    toolName = "rez_prim",
                ),
            ),
            isBuiltIn = false,
        )
        host.saveCustomRoutine(customRoutine)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    QuickRoutinesSection(host = host)
                }
            }

            // Capture snapshot via Battery Saver, then simulate step 2 failure.
            host.startQuickRoutine(BuiltInRoutines.BATTERY_SAVER)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.quickRoutineStatus.value is QuickRoutineStatus.Completed
            }
            assertFalse(host.miniMapState.value.visible)

            setRunnerStatus(
                QuickRoutineStatus.Failed(
                    routineId = BuiltInRoutines.BATTERY_SAVER.id,
                    routineName = BuiltInRoutines.BATTERY_SAVER.name,
                    failedStepIndex = 2,
                    totalSteps = 3,
                    failedStepLabel = "64 m Draw Distance",
                    failedToolName = "configure_viewer_settings",
                    errorMessage = "Simulated failure",
                ),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_routine_retry_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("quick_routine_undo_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            assertTrue(host.miniMapState.value.visible)

            // Step 1 failure (0 prior completed steps) must hide Undo; Retry re-runs when kill switch is off.
            setRunnerStatus(
                QuickRoutineStatus.Failed(
                    routineId = BuiltInRoutines.BATTERY_SAVER.id,
                    routineName = BuiltInRoutines.BATTERY_SAVER.name,
                    failedStepIndex = 1,
                    totalSteps = 3,
                    failedStepLabel = "Low Graphics",
                    failedToolName = "configure_viewer_settings",
                    errorMessage = "Simulated step 1 failure",
                ),
            )
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("quick_routine_undo_button").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("quick_routine_retry_button").assertIsDisplayed()

            // When kill switch is engaged, Retry must be hidden.
            host.triggerMcpKillSwitch(app.linkpoint.core.mcp.McpKillSwitchSource.USER)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("quick_routine_retry_button").assertDoesNotExist()
        } finally {
            host.deleteCustomRoutine(customRoutine.id)
        }
    }

    @Test
    fun killSwitchNoticeShowsInlineResetButtonThatReEnablesRoutineCards() {
        host.triggerMcpKillSwitch(app.linkpoint.core.mcp.McpKillSwitchSource.USER)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickRoutinesSection(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("quick_routines_kill_switch_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_routine_card_photo_studio").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("quick_routines_kill_switch_reset_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertFalse(host.mcpKillSwitchEngaged.value)
        composeRule.onNodeWithTag("quick_routines_kill_switch_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("quick_routine_card_photo_studio").assertIsEnabled()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setRunnerStatus(status: QuickRoutineStatus) {
        val field = host.quickRoutineRunner.javaClass.getDeclaredField("_status")
        field.isAccessible = true
        val flow = field.get(host.quickRoutineRunner) as MutableStateFlow<QuickRoutineStatus>
        flow.value = status
    }
}
