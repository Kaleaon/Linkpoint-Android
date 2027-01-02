package app.linkpoint.core.mcp

import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class AutomationRuleEngineSimulationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingBridge : McpSessionBridge {
        val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        val killSwitchCalls = AtomicLong(0L)

        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
            calls += toolName to arguments
            return McpExecutionResult(text = "{\"ok\":true,\"tool\":\"$toolName\"}")
        }

        override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{}")

        override fun onKillSwitchTriggered() {
            val _ = killSwitchCalls.incrementAndGet()
        }
    }

    private fun clubNightRoutine(): QuickRoutine = QuickRoutine(
        id = "club_night",
        name = "Club Night",
        summary = "Party outfit, dance AO, online presence, and medium graphics",
        icon = QuickRoutineIcon.MUSIC_NOTE,
        steps = listOf(
            AutomationStepBuilders.outfitStep("Midnight Neon"),
            AutomationStepBuilders.aoSetStep("Dance"),
            AutomationStepBuilders.eepEnvironmentStep(mode = "preset", preset = "Midnight"),
            AutomationStepBuilders.presenceStep("online"),
            AutomationStepBuilders.graphicsStep(graphicsPreset = "medium", drawDistanceMeters = 96),
        ),
        isBuiltIn = false,
    )

    @Test
    fun `simulate evaluates trigger, grid scope, guard conditions, cooldown, and kill switch without mutating state`() {
        val bridge = RecordingBridge()
        val policy = McpPolicyController()
        val scope = CoroutineScope(SupervisorJob())
        var nowMs = 100_000L
        val runner = QuickRoutineRunner(policy, bridge)
        val routine = clubNightRoutine()
        val rule = AutomationRule(
            id = "r_sim_club",
            name = "Club Night Guarded",
            routineId = routine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Neon District",
            gridScope = "agni",
            conditions = listOf(
                AutomationCondition(AutomationConditionType.ON_BATTERY),
                AutomationCondition(AutomationConditionType.CROWD_AT_LEAST, "5"),
            ),
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 30_000L,
        )
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { listOf(routine) },
            clockMs = { nowMs },
        )
        try {
            val prev = AutomationContextSnapshot(regionName = "Sandbox", gridScope = "agni", isCharging = false, nearbyAvatarCount = 1)
            val matching = AutomationContextSnapshot(regionName = "Neon District", gridScope = "agni", isCharging = false, nearbyAvatarCount = 8)

            // 1. All checks pass -> WOULD_FIRE
            val okReport = engine.simulate(rule = rule, previousContext = prev, sampleContext = matching, nowMs = nowMs)
            assertEquals(AutomationRuleSimulationOutcome.WOULD_FIRE, okReport.outcome)
            assertTrue(okReport.triggerMatched)
            assertTrue(okReport.gridScopeMatched)
            assertTrue(okReport.conditionResults.all { it.passed })
            assertNotNull(okReport.routineReport)
            assertEquals(0L, okReport.cooldownRemainingMs)
            assertTrue("Simulate must never invoke bridge", bridge.calls.isEmpty())

            // 2. Running simulate again immediately must still report cooldownRemainingMs == 0 (no state mutation).
            val secondOk = engine.simulate(rule = rule, previousContext = prev, sampleContext = matching, nowMs = nowMs)
            assertEquals(AutomationRuleSimulationOutcome.WOULD_FIRE, secondOk.outcome)
            assertEquals(0L, secondOk.cooldownRemainingMs)

            // 3. Grid scope mismatch -> WOULD_NOT_TRIGGER
            val wrongGrid = matching.copy(gridScope = "osgrid")
            val gridReport = engine.simulate(rule = rule, previousContext = prev, sampleContext = wrongGrid, nowMs = nowMs)
            assertEquals(AutomationRuleSimulationOutcome.WOULD_NOT_TRIGGER, gridReport.outcome)
            assertFalse(gridReport.gridScopeMatched)

            // 4. Guard condition fails -> WOULD_NOT_TRIGGER
            val chargingCtx = matching.copy(isCharging = true)
            val guardReport = engine.simulate(rule = rule, previousContext = prev, sampleContext = chargingCtx, nowMs = nowMs)
            assertEquals(AutomationRuleSimulationOutcome.WOULD_NOT_TRIGGER, guardReport.outcome)
            assertFalse(guardReport.conditionResults[0].passed)

            // 5. Kill switch engaged -> BLOCKED
            policy.triggerKillSwitch(McpKillSwitchSource.WORLD_HUD)
            val killReport = engine.simulate(rule = rule, previousContext = prev, sampleContext = matching, nowMs = nowMs)
            assertEquals(AutomationRuleSimulationOutcome.BLOCKED, killReport.outcome)
            assertTrue(killReport.killSwitchEngaged)

            assertTrue("Simulate must never invoke bridge.executeTool", bridge.calls.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
