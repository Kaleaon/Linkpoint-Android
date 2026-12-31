package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ViewerHostMcpControllerCommandPaletteTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        createdHosts.forEach { it.close() }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("mcp_cmd_palette_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        host.mcpBearerToken.value = "initial-bearer-token-0123456789abcdef"
        host.mcpRelayToken.value = "initial-relay-token-0123456789abcdef"
        host.externalRoutineTriggerToken.value = "initial-routine-token-0123456789abcdef"
        val _ = createdHosts.add(host)
        return host
    }

    @Test
    fun startQuickRoutineReturnsBlockedByKillSwitchWithoutLaunchingRoutine() {
        val host = createHost("kill_switch")
        host.triggerMcpKillSwitch(source = app.linkpoint.core.mcp.McpKillSwitchSource.USER)

        val result = host.startQuickRoutine(BuiltInRoutines.PRIVACY_SHIELD)

        assertEquals(QuickRoutineStartResult.BlockedByKillSwitch, result)
        assertFalse(host.quickRoutineRunner.isRunning)
        assertFalse(host.canUndoQuickRoutine.value)
    }

    @Test
    fun startQuickRoutineReturnsAlreadyRunningAndPreservesExistingUndoSnapshot() {
        val host = createHost("already_running")
        val initialMiniMapVisible = host.miniMapState.value.visible

        val customRoutine = QuickRoutine(
            id = "long_running_test_routine",
            name = "Long Running Routine",
            summary = "Hides minimap while active",
            icon = QuickRoutineIcon.BATTERY_SAVER,
            steps = listOf(
                QuickRoutineStep(
                    label = "Hide Minimap",
                    toolName = "configure_viewer_settings",
                    arguments = buildJsonObject { put("miniMapVisible", !initialMiniMapVisible) },
                ),
            ),
            isBuiltIn = false,
        )

        // Start a routine and wait for it to finish so a valid manual undo snapshot is captured.
        val firstResult = host.startQuickRoutine(customRoutine)
        assertEquals(QuickRoutineStartResult.Started, firstResult)
        val runnerClass = host.quickRoutineRunner::class.java
        val stateLockField = runnerClass.getDeclaredField("stateLock").apply { isAccessible = true }
        val activeJobField = runnerClass.getDeclaredField("activeJob").apply { isAccessible = true }
        // Completed is published before executeOwned's finally releases single-flight ownership.
        // Capture the actual job under the cleanup lock; null means cleanup already finished.
        val firstJob = synchronized(stateLockField.get(host.quickRoutineRunner)!!) {
            activeJobField.get(host.quickRoutineRunner) as Job?
        }
        runBlocking {
            val _ = withTimeout(5_000L) {
                firstJob?.join()
                host.quickRoutineStatus.first { it is QuickRoutineStatus.Completed }
            }
        }
        assertFalse("Initial routine should finish before simulating busy lock", host.quickRoutineRunner.isRunning)
        assertTrue(host.canUndoQuickRoutine.value)

        // Deterministically hold single-flight ownership with Photo Studio as the active routine.
        val runningFlagField = runnerClass.getDeclaredField("runningFlag").apply { isAccessible = true }
        val statusField = runnerClass.getDeclaredField("_status").apply { isAccessible = true }
        val runningFlag = runningFlagField.get(host.quickRoutineRunner) as java.util.concurrent.atomic.AtomicBoolean

        @Suppress("UNCHECKED_CAST")
        val statusFlow = statusField.get(host.quickRoutineRunner) as kotlinx.coroutines.flow.MutableStateFlow<QuickRoutineStatus>
        runningFlag.set(true)
        statusFlow.value = QuickRoutineStatus.Running(
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            routineName = BuiltInRoutines.PHOTO_STUDIO.name,
            stepIndex = 1,
            totalSteps = 4,
            stepLabel = "Front Camera",
            stepToolName = "set_camera_preset",
        )

        val secondResult = host.startQuickRoutine(BuiltInRoutines.PRIVACY_SHIELD)

        assertEquals(
            QuickRoutineStartResult.AlreadyRunning(
                activeRoutineId = BuiltInRoutines.PHOTO_STUDIO.id,
                activeRoutineName = BuiltInRoutines.PHOTO_STUDIO.name,
            ),
            secondResult,
        )
        assertTrue("Existing undo snapshot must remain available", host.canUndoQuickRoutine.value)
        runningFlag.set(false)
    }

    @Test
    fun executeCommandPaletteToolGuardsCaptureUndoSnapshotFailures() = runTest {
        val host = createHost("snapshot_failure")
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = ViewerHostMcpController(
            host = host,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            scope = TestScope(dispatcher),
            undoSnapshotProvider = { throw IllegalStateException("graphics snapshot unavailable") },
        )

        val result = controller.executeCommandPaletteTool(
            toolName = "set_weather",
            arguments = buildJsonObject { put("preset", "clear") },
        )

        assertFalse("Tool should still succeed when undo snapshot capture fails", result.isError)
        assertFalse(
            "canUndoQuickRoutine must remain false when pre-snapshot capture failed",
            host.canUndoQuickRoutine.value,
        )
    }

    @Test
    fun successfulCommandWithoutNewSnapshotInvalidatesPriorUndo() = runTest {
        val host = createHost("stale_snapshot")
        val dispatcher = StandardTestDispatcher(testScheduler)
        var failCapture = false
        lateinit var controller: ViewerHostMcpController
        controller = ViewerHostMcpController(
            host = host,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            scope = TestScope(dispatcher),
            undoSnapshotProvider = {
                if (failCapture) throw IllegalStateException("graphics snapshot unavailable")
                val capture = ViewerHostMcpController::class.java.getDeclaredMethod("captureUndoSnapshot")
                capture.isAccessible = true
                capture.invoke(controller) as AutomationUndoSnapshot
            },
        )
        val args = buildJsonObject { put("preset", "clear") }
        assertFalse(controller.executeCommandPaletteTool("set_weather", args).isError)
        assertTrue(host.canUndoQuickRoutine.value)

        failCapture = true
        assertFalse(controller.executeCommandPaletteTool("set_weather", args).isError)
        assertFalse("A newer successful operation without a snapshot cannot undo an earlier operation", host.canUndoQuickRoutine.value)

        failCapture = false
        assertFalse(controller.executeCommandPaletteTool("set_weather", args).isError)
        assertTrue(host.canUndoQuickRoutine.value)

        failCapture = true
        assertEquals(QuickRoutineStartResult.Started, controller.startQuickRoutine(BuiltInRoutines.PRIVACY_SHIELD))
        assertFalse("Winning routine start invalidates the previous snapshot if capture failed", host.canUndoQuickRoutine.value)
    }
}
