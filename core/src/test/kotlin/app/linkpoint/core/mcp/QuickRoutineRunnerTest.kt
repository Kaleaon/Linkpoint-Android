package app.linkpoint.core.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class QuickRoutineRunnerTest {

    private class RecordingBridge(
        private val onExecute: (suspend (String, JsonObject) -> McpExecutionResult)? = null,
    ) : McpSessionBridge {
        val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        val killSwitchCalls = AtomicInteger(0)

        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
            calls += toolName to arguments
            return onExecute?.invoke(toolName, arguments)
                ?: McpExecutionResult(text = "{\"ok\":true,\"tool\":\"$toolName\"}")
        }

        override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{\"uri\":\"$uri\"}")

        override fun onKillSwitchTriggered() {
            killSwitchCalls.incrementAndGet()
        }
    }

    @Test
    fun `built-in catalog contains all ten curated routines and never uses WORLD_BUILD tools`() {
        assertEquals(10, BuiltInRoutines.ALL.size)
        val names = BuiltInRoutines.ALL.map { it.name }.toSet()
        assertEquals(
            setOf(
                "Photo Studio",
                "Club Arrival",
                "Battery Saver",
                "Stealth Away",
                "Safety Check",
                "Privacy Shield",
                "Commute Mode",
                "Low Battery Endurance",
                "Critical 3D Pause",
                "Charger Restore",
            ),
            names,
        )

        for (routine in BuiltInRoutines.ALL) {
            assertTrue("Routine '${routine.name}' must have at least one step", routine.steps.isNotEmpty())
            for (step in routine.steps) {
                val def = McpCatalog.TOOLS_BY_NAME[step.toolName]
                assertNotNull("Tool '${step.toolName}' in '${routine.name}' must exist in McpCatalog", def)
                assertFalse(
                    "Routine '${routine.name}' must never call WORLD_BUILD tool '${step.toolName}'",
                    def!!.category == McpToolCategory.WORLD_BUILD,
                )
                assertFalse(
                    "Routine '${routine.name}' must never call confirmation-floor tool '${step.toolName}'",
                    def.requireConfirmationFloor,
                )
            }
        }
    }

    @Test
    fun `executes all steps in order and logs every step in mcpAuditLog with Quick Routine client name`() = runTest {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val result = runner.run(BuiltInRoutines.PHOTO_STUDIO)

        assertTrue("Expected Completed, got $result", result is QuickRoutineStatus.Completed)
        val completed = result as QuickRoutineStatus.Completed
        assertEquals("photo_studio", completed.routineId)
        assertEquals(4, completed.stepsExecuted)

        val expectedTools = listOf(
            "set_camera_preset",
            "set_cinematic_look",
            "apply_avatar_pose",
            "set_weather",
        )
        assertEquals(expectedTools, bridge.calls.map { it.first })

        // Audit log is newest-first; verify all 4 steps were recorded with clientName = "Quick Routine".
        val audit = policy.auditLog.value
        assertEquals(4, audit.size)
        assertTrue(audit.all { it.clientName == "Quick Routine" })
        assertEquals(expectedTools.reversed(), audit.map { it.action })
        assertTrue(audit.all { it.decision == McpAuditDecision.APPROVED_ONCE || it.decision == McpAuditDecision.ALLOWED })
    }

    @Test
    fun `stops safely on step error and names failed step without running remaining steps`() = runTest {
        val policy = McpPolicyController()
        val bridge = RecordingBridge { toolName, _ ->
            if (toolName == "send_social_message") {
                McpExecutionResult(isError = true, text = "Blocked by active RLVa restriction.")
            } else {
                McpExecutionResult(text = "ok")
            }
        }
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val result = runner.run(BuiltInRoutines.STEALTH_AWAY)

        assertTrue("Expected Failed, got $result", result is QuickRoutineStatus.Failed)
        val failed = result as QuickRoutineStatus.Failed
        assertEquals("stealth_away", failed.routineId)
        assertEquals(2, failed.failedStepIndex)
        assertEquals("Away Presence", failed.failedStepLabel)
        assertEquals("send_social_message", failed.failedToolName)
        assertTrue(failed.errorMessage.contains("RLVa"))

        // Step 3 (apply_avatar_pose) must NOT have executed.
        assertEquals(listOf("stop_movement", "send_social_message"), bridge.calls.map { it.first })
        // Both attempted steps appear in audit log (with ERROR on the failed step).
        val audit = policy.auditLog.value
        assertEquals(2, audit.size)
        assertEquals(McpAuditDecision.ERROR, audit.first().decision)
        assertEquals("send_social_message", audit.first().action)
    }

    @Test
    fun `blocks execution immediately when Emergency Kill Switch is already engaged`() = runTest {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        policy.triggerKillSwitch(McpKillSwitchSource.USER) { bridge.onKillSwitchTriggered() }
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val result = runner.run(BuiltInRoutines.BATTERY_SAVER)

        assertTrue("Expected Cancelled, got $result", result is QuickRoutineStatus.Cancelled)
        val cancelled = result as QuickRoutineStatus.Cancelled
        assertEquals(0, cancelled.completedSteps)
        assertTrue(cancelled.reason.contains("Kill Switch"))
        assertTrue("No tool calls should reach bridge while Kill Switch is engaged", bridge.calls.isEmpty())
        assertTrue(
            policy.auditLog.value.any {
                it.clientName == "Quick Routine" && it.decision == McpAuditDecision.KILLED
            },
        )
    }

    @Test
    fun `halts active routine within one step boundary when Emergency Kill Switch triggers mid-run`() = runTest {
        val policy = McpPolicyController()
        lateinit var bridge: RecordingBridge
        bridge = RecordingBridge { toolName, _ ->
            if (toolName == "set_camera_preset") {
                policy.triggerKillSwitch(McpKillSwitchSource.WORLD_HUD) { bridge.onKillSwitchTriggered() }
            }
            McpExecutionResult(text = "ok")
        }
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val result = runner.run(BuiltInRoutines.PHOTO_STUDIO)

        assertTrue("Expected Cancelled, got $result", result is QuickRoutineStatus.Cancelled)
        val cancelled = result as QuickRoutineStatus.Cancelled
        assertTrue(cancelled.reason.contains("Kill Switch"))
        assertEquals(listOf("set_camera_preset"), bridge.calls.map { it.first })
        assertEquals(1, bridge.killSwitchCalls.get())
    }

    @Test
    fun `user stop cancels remaining steps, stops avatar movement, and logs cancellation`() = runTest {
        val policy = McpPolicyController()
        val step1Entered = CompletableDeferred<Unit>()
        val allowStep1Finish = CompletableDeferred<Unit>()
        val bridge = RecordingBridge { toolName, _ ->
            if (toolName == "configure_viewer_settings") {
                step1Entered.complete(Unit)
                allowStep1Finish.await()
            }
            McpExecutionResult(text = "ok")
        }
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val job = async { runner.run(BuiltInRoutines.BATTERY_SAVER) }
        step1Entered.await()
        runner.stop("Stopped by user")
        allowStep1Finish.complete(Unit)

        val result = job.await()
        assertTrue("Expected Cancelled, got $result", result is QuickRoutineStatus.Cancelled)
        assertEquals(1, bridge.calls.size)
        assertEquals(1, bridge.killSwitchCalls.get())
        assertTrue(
            policy.auditLog.value.any {
                it.clientName == "Quick Routine" && it.action == "ROUTINE_CANCELLED"
            },
        )
    }

    @Test
    fun `rejects WORLD_BUILD tool even if supplied in a custom routine`() = runTest {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val unsafe = QuickRoutine(
            id = "unsafe",
            name = "Unsafe",
            summary = "Should be blocked",
            icon = QuickRoutineIcon.SHIELD,
            steps = listOf(
                QuickRoutineStep(
                    label = "Rez Box",
                    toolName = "rez_prim",
                    arguments = buildJsonObject { put("shape", "box") },
                ),
            ),
        )

        val result = runner.run(unsafe)
        assertTrue("Expected Failed for WORLD_BUILD tool, got $result", result is QuickRoutineStatus.Failed)
        assertTrue(bridge.calls.isEmpty())
    }

    @Test
    fun `enforces single active routine at a time`() = runTest {
        val policy = McpPolicyController()
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val bridge = RecordingBridge { _, _ ->
            entered.complete(Unit)
            gate.await()
            McpExecutionResult(text = "ok")
        }
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val startedFirst = runner.start(BuiltInRoutines.SAFETY_CHECK, this)
        assertTrue(startedFirst)
        entered.await()

        val startedSecond = runner.start(BuiltInRoutines.BATTERY_SAVER, this)
        assertFalse("Second routine must not start while first is active", startedSecond)

        assertTrue(gate.complete(Unit))
    }

    @Test
    fun `invokes onBeforeStart before first step and skips it when rejected by single-flight`() = runTest {
        val policy = McpPolicyController()
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val events = CopyOnWriteArrayList<String>()
        val bridge = RecordingBridge { toolName, _ ->
            events += "tool:$toolName"
            entered.complete(Unit)
            gate.await()
            McpExecutionResult(text = "ok")
        }
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val startedFirst = runner.start(
            routine = BuiltInRoutines.PRIVACY_SHIELD,
            scope = this,
            onBeforeStart = { events += "before:first" },
        )
        assertTrue(startedFirst)
        entered.await()

        val startedSecond = runner.start(
            routine = BuiltInRoutines.BATTERY_SAVER,
            scope = this,
            onBeforeStart = { events += "before:second" },
        )
        assertFalse("Second routine must be rejected by single-flight", startedSecond)

        assertTrue(gate.complete(Unit))
        assertEquals(listOf("before:first", "tool:configure_viewer_settings"), events)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `start with userInitiated false queues approval for ASK tools instead of auto-approving`() = runTest {
        val policy = McpPolicyController(clock = { testScheduler.currentTime })
        policy.setPermission("set_camera_preset", McpToolPermission.ASK)
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val routine = QuickRoutine(
            id = "ask_test_routine",
            name = "Ask Test",
            summary = "Single ASK step",
            icon = QuickRoutineIcon.PHOTO_CAMERA,
            steps = listOf(
                QuickRoutineStep(
                    label = "Front Camera",
                    toolName = "set_camera_preset",
                ),
            ),
        )

        val started = runner.start(
            routine = routine,
            scope = this,
            triggerSource = "External",
            userInitiated = false,
        )
        assertTrue(started)
        testScheduler.runCurrent()

        assertTrue(
            "Unconfirmed external trigger must not auto-execute ASK tools",
            bridge.calls.isEmpty(),
        )
        assertEquals(1, policy.pendingApprovals.value.size)
        val pendingApproval = policy.pendingApprovals.value.first()
        assertEquals("set_camera_preset", pendingApproval.toolName)

        assertTrue(policy.resolveApproval(pendingApproval.id, McpApprovalChoice.DENY))
        testScheduler.advanceUntilIdle()
        assertTrue(bridge.calls.isEmpty())
        assertTrue(runner.status.value is QuickRoutineStatus.Failed)
    }

    @Test
    fun `custom routine with HUD_TAP step invokes trigger_hud_macro with macroId and macroName`() = runTest {
        val toolDef = McpCatalog.TOOLS_BY_NAME["trigger_hud_macro"]
        assertNotNull("trigger_hud_macro must be registered in McpCatalog", toolDef)
        assertEquals(McpToolCategory.SOCIAL, toolDef!!.category)
        assertEquals(McpToolPermission.ASK, toolDef.defaultPermission)
        assertTrue(QuickRoutineRunner.isToolAllowedInRoutine("trigger_hud_macro"))

        val step = AutomationStepBuilders.hudTapStep(
            macroName = "AO Sit",
            macroId = "macro-ao-sit",
        )
        assertEquals("trigger_hud_macro", step.toolName)
        assertEquals(AutomationStepKind.HUD_TAP, AutomationStepKind.fromToolName(step.toolName))

        val routine = QuickRoutine(
            id = "custom_hud_macro_routine",
            name = "HUD Sit Routine",
            summary = "Triggers a pinned HUD macro",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = listOf(step),
            isBuiltIn = false,
        )
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val result = runner.run(routine)
        assertTrue("Expected Completed, got $result", result is QuickRoutineStatus.Completed)
        assertEquals(1, bridge.calls.size)
        assertEquals("trigger_hud_macro", bridge.calls.first().first)
        assertEquals("macro-ao-sit", bridge.calls.first().second["macroId"]?.toString()?.trim('"'))
        assertEquals("AO Sit", bridge.calls.first().second["macroName"]?.toString()?.trim('"'))
    }

    @Test
    fun `rejects routine containing manage_session without invoking bridge`() = runTest {
        assertFalse(QuickRoutineRunner.isToolAllowedInRoutine("manage_session"))
        assertTrue(McpCatalog.TOOLS_BY_NAME.getValue("manage_session").requireConfirmationFloor)

        val routine = QuickRoutine(
            id = "forbidden_manage_session",
            name = "Saved Login Routine",
            summary = "Attempts to invoke manage_session login_saved",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = listOf(
                QuickRoutineStep(
                    label = "Login with saved account",
                    toolName = "manage_session",
                    arguments = buildJsonObject {
                        put("action", "login_saved")
                    },
                ),
            ),
            isBuiltIn = false,
        )
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val result = runner.run(routine)
        assertTrue("Expected Failed status for manage_session routine, got $result", result is QuickRoutineStatus.Failed)
        assertTrue("Bridge must never execute manage_session from a Quick Routine", bridge.calls.isEmpty())
    }

    @Test
    fun `simulate evaluates schema and policy without invoking bridge or mutating audit log`() {
        val policy = McpPolicyController()
        policy.applyPermissionProfile(McpPermissionProfile.INTERACTIVE_ASK)
        policy.setPermission("sit_or_stand", McpToolPermission.ASK)
        policy.setPermission("set_graphics_preset", McpToolPermission.OFF)
        val baselineAuditSize = policy.auditLog.value.size

        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val routine = QuickRoutine(
            id = "sim_mixed",
            name = "Mixed Dry-Run",
            summary = "Covers ready, ask, deny, invalid schema, and disallowed tool",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = listOf(
                QuickRoutineStep("Nearby", "get_nearby_avatars", buildJsonObject { put("radius", 32) }),
                QuickRoutineStep("Stand", "sit_or_stand", buildJsonObject { put("action", "stand") }),
                QuickRoutineStep("Graphics", "set_graphics_preset", buildJsonObject { put("preset", "medium") }),
                QuickRoutineStep("Bad Voice", "voice_media_control", buildJsonObject { }),
                QuickRoutineStep("Forbidden Rez", "rez_prim", buildJsonObject { put("shape", "box") }),
            ),
            isBuiltIn = false,
        )

        val report = runner.simulate(routine, userInitiated = false)
        assertEquals(5, report.steps.size)
        assertEquals(RoutineSimulationStepOutcome.READY, report.steps[0].outcome)
        assertEquals(RoutineSimulationStepOutcome.NEEDS_APPROVAL, report.steps[1].outcome)
        assertEquals(RoutineSimulationStepOutcome.BLOCKED, report.steps[2].outcome)
        assertEquals(RoutineSimulationStepOutcome.BLOCKED, report.steps[3].outcome)
        assertTrue(report.steps[3].validationIssues.isNotEmpty())
        assertEquals(RoutineSimulationStepOutcome.BLOCKED, report.steps[4].outcome)

        assertEquals(1, report.readyCount)
        assertEquals(1, report.approvalCount)
        assertEquals(3, report.blockedCount)
        assertFalse(report.killSwitchEngaged)

        // Strict zero side-effect guarantee.
        assertTrue("Dry-run must never invoke bridge.executeTool", bridge.calls.isEmpty())
        assertEquals("Dry-run must never mutate mcpAuditLog", baselineAuditSize, policy.auditLog.value.size)
        assertEquals(QuickRoutineStatus.Idle, runner.status.value)
    }

    @Test
    fun `simulate marks all steps BLOCKED when emergency kill switch is engaged`() {
        val policy = McpPolicyController()
        policy.triggerKillSwitch(McpKillSwitchSource.WORLD_HUD)
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)

        val report = runner.simulate(BuiltInRoutines.PHOTO_STUDIO, userInitiated = true)
        assertTrue(report.killSwitchEngaged)
        assertEquals(BuiltInRoutines.PHOTO_STUDIO.steps.size, report.blockedCount)
        assertEquals(0, report.readyCount)
        assertTrue(bridge.calls.isEmpty())
    }
}
