package app.linkpoint.viewer.wear

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearSyncBounds
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.locale.AppLocaleController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.viewer.host.R as ViewerHostR

@RunWith(RobolectricTestRunner::class)
class WearCompanionSnapshotMapperLocalizationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val app: TestLinkpointApp
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun mapRoutinesLocalizesBuiltInRoutinesAndAllStatusStatesWhilePreservingCustomText() {
        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        val customRoutine = QuickRoutine(
            id = "custom_stage_prep",
            name = "My Custom Stage Prep",
            summary = "Dim lights and wave",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = listOf(
                QuickRoutineStep(
                    label = "Wave to Crowd",
                    toolName = "apply_avatar_pose",
                ),
            ),
            isBuiltIn = false,
        )
        val catalog = BuiltInRoutines.ALL + customRoutine

        // Idle: built-in localized, custom verbatim
        val idle = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Idle,
            context = jaContext,
        )
        assertEquals(WearRoutineRunState.IDLE, idle.runState)
        val photoItem = idle.routines.first { it.id == BuiltInRoutines.PHOTO_STUDIO.id }
        assertEquals(jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_name), photoItem.name)
        assertEquals(jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_summary), photoItem.summary)
        val customItem = idle.routines.first { it.id == customRoutine.id }
        assertEquals("My Custom Stage Prep", customItem.name)
        assertEquals("Dim lights and wave", customItem.summary)

        // Running (built-in)
        val runningBuiltIn = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Running(
                routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                routineName = BuiltInRoutines.PHOTO_STUDIO.name,
                stepIndex = 2,
                totalSteps = 4,
                stepLabel = "Portrait Look",
                stepToolName = "set_cinematic_look",
            ),
            context = jaContext,
        )
        assertEquals(WearRoutineRunState.RUNNING, runningBuiltIn.runState)
        assertEquals(
            jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_name),
            runningBuiltIn.activeRoutineName,
        )
        assertEquals(
            jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_step_1),
            runningBuiltIn.statusMessage,
        )

        // Running (custom step preserved verbatim)
        val runningCustom = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Running(
                routineId = customRoutine.id,
                routineName = customRoutine.name,
                stepIndex = 1,
                totalSteps = 1,
                stepLabel = "Wave to Crowd",
                stepToolName = "apply_avatar_pose",
            ),
            context = jaContext,
        )
        assertEquals("My Custom Stage Prep", runningCustom.activeRoutineName)
        assertEquals("Wave to Crowd", runningCustom.statusMessage)

        // Completed (default English summary -> localized)
        val completedDefault = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Completed(
                routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                routineName = BuiltInRoutines.PHOTO_STUDIO.name,
                stepsExecuted = 4,
                summary = "Photo Studio complete (4 steps)",
            ),
            context = jaContext,
        )
        val jaPhotoName = jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_name)
        assertEquals(WearRoutineRunState.COMPLETED, completedDefault.runState)
        assertEquals(jaPhotoName, completedDefault.activeRoutineName)
        assertEquals(
            jaContext.resources.getQuantityString(
                ViewerHostR.plurals.quick_routine_status_completed,
                4,
                jaPhotoName,
                4,
            ),
            completedDefault.statusMessage,
        )

        // Completed (custom summary preserved verbatim)
        val completedCustomSummary = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Completed(
                routineId = customRoutine.id,
                routineName = customRoutine.name,
                stepsExecuted = 1,
                summary = "Custom trigger note",
            ),
            context = jaContext,
        )
        assertEquals("Custom trigger note", completedCustomSummary.statusMessage)

        // Cancelled: DEFAULT_STOP_REASON, KILL_SWITCH_REASON, and custom reason
        val cancelledStop = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Cancelled(
                routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                routineName = BuiltInRoutines.PHOTO_STUDIO.name,
                completedSteps = 1,
                totalSteps = 4,
                reason = QuickRoutineRunner.DEFAULT_STOP_REASON,
            ),
            context = jaContext,
        )
        assertEquals(WearRoutineRunState.CANCELLED, cancelledStop.runState)
        assertEquals(
            jaContext.getString(ViewerHostR.string.quick_routine_status_stopped_by_user),
            cancelledStop.statusMessage,
        )

        val cancelledKillSwitch = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Cancelled(
                routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                routineName = BuiltInRoutines.PHOTO_STUDIO.name,
                completedSteps = 0,
                totalSteps = 4,
                reason = QuickRoutineRunner.KILL_SWITCH_REASON,
            ),
            context = jaContext,
        )
        assertEquals(
            jaContext.getString(ViewerHostR.string.quick_routine_status_halted_by_kill_switch),
            cancelledKillSwitch.statusMessage,
        )

        val cancelledCustom = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Cancelled(
                routineId = customRoutine.id,
                routineName = customRoutine.name,
                completedSteps = 0,
                totalSteps = 1,
                reason = "Paused by rule",
            ),
            context = jaContext,
        )
        assertEquals("Paused by rule", cancelledCustom.statusMessage)

        // Failed: blocked tool -> localized, tool-returned error -> verbatim
        val failedBlocked = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Failed(
                routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                routineName = BuiltInRoutines.PHOTO_STUDIO.name,
                failedStepIndex = 1,
                totalSteps = 4,
                failedStepLabel = "Rez Prim",
                failedToolName = "rez_prim",
                errorMessage = "Blocked: Quick Routines cannot execute world-building or restricted tool 'rez_prim'.",
            ),
            context = jaContext,
        )
        assertEquals(WearRoutineRunState.FAILED, failedBlocked.runState)
        assertEquals(
            jaContext.getString(ViewerHostR.string.quick_routine_status_blocked_tool, "rez_prim"),
            failedBlocked.statusMessage,
        )
        assertTrue((failedBlocked.statusMessage?.length ?: 0) <= WearSyncBounds.MAX_STATUS_MESSAGE_CHARS)

        val failedToolError = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = catalog,
            status = QuickRoutineStatus.Failed(
                routineId = customRoutine.id,
                routineName = customRoutine.name,
                failedStepIndex = 1,
                totalSteps = 1,
                failedStepLabel = "Wave to Crowd",
                failedToolName = "apply_avatar_pose",
                errorMessage = "Avatar pose not loaded",
            ),
            context = jaContext,
        )
        assertEquals("Avatar pose not loaded", failedToolError.statusMessage)
    }

    @Test
    fun mapRoutinesRespectsNormalizedBoundsForLongNonEnglishTranslations() {
        val deContext = AppLocaleController.createTargetLocaleContext(app, "de")
        val snap = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = BuiltInRoutines.ALL,
            status = QuickRoutineStatus.Failed(
                routineId = BuiltInRoutines.PRIVACY_SHIELD.id,
                routineName = BuiltInRoutines.PRIVACY_SHIELD.name,
                failedStepIndex = 1,
                totalSteps = 1,
                failedStepLabel = "Enable Privacy Shield",
                failedToolName = "a".repeat(200),
                errorMessage = "Blocked: Quick Routines cannot execute world-building or restricted tool '${"a".repeat(200)}'.",
            ),
            context = deContext,
        )
        assertTrue((snap.statusMessage?.length ?: 0) <= WearSyncBounds.MAX_STATUS_MESSAGE_CHARS)
        snap.routines.forEach { item ->
            assertTrue(item.summary.length <= WearSyncBounds.MAX_ROUTINE_SUMMARY_CHARS)
        }
    }
}
