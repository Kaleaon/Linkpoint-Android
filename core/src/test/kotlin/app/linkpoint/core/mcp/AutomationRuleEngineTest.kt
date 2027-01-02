package app.linkpoint.core.mcp

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.NetworkTransport
import app.linkpoint.core.tools.RegionRatingKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class AutomationRuleEngineTest {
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
    fun `versioned JSON codec round-trips custom routines and strips WORLD_BUILD tools`() {
        val safeRoutine = clubNightRoutine()
        val taintedRoutine = QuickRoutine(
            id = "tainted",
            name = "Tainted",
            summary = "Has forbidden world-build step",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = listOf(
                AutomationStepBuilders.presenceStep("away"),
                QuickRoutineStep("Rez Box", "rez_prim", buildJsonObject { put("shape", "box") }),
                QuickRoutineStep(
                    "Rename",
                    "rename_object",
                    buildJsonObject {
                        put("localId", 1)
                        put("name", "x")
                    },
                ),
            ),
            isBuiltIn = false,
        )

        val encoded = AutomationStorageCodec.encodeCustomRoutines(listOf(safeRoutine, taintedRoutine))
        val decoded = AutomationStorageCodec.decodeCustomRoutines(encoded)

        assertEquals(2, decoded.size)
        assertEquals("club_night", decoded[0].id)
        assertEquals(5, decoded[0].steps.size)
        assertEquals("select_ao_set", decoded[0].steps[1].toolName)
        assertEquals("set_eep_environment", decoded[0].steps[2].toolName)
        assertFalse(decoded[0].isBuiltIn)

        // Forbidden WORLD_BUILD steps were stripped on encode/decode.
        assertEquals(1, decoded[1].steps.size)
        assertEquals("send_social_message", decoded[1].steps[0].toolName)

        // Corrupt JSON fails closed.
        assertTrue(AutomationStorageCodec.decodeCustomRoutines("{not-json").isEmpty())
        assertTrue(AutomationStorageCodec.decodeCustomRoutines("""{"schemaVersion":99,"routines":[]}""").isEmpty())
    }

    @Test
    fun `versioned JSON codec round-trips automation rules and handles blank as null`() {
        assertNull(AutomationStorageCodec.decodeRules(null))
        assertNull(AutomationStorageCodec.decodeRules("   "))

        val rule = AutomationRule(
            id = "rule_club",
            name = "Club Night",
            routineId = "club_night",
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Neon District",
            enabled = true,
            debounceMs = 2_000L,
            cooldownMs = 30_000L,
        )
        val encoded = AutomationStorageCodec.encodeRules(listOf(rule))
        val decoded = AutomationStorageCodec.decodeRules(encoded)

        assertNotNull(decoded)
        assertEquals(1, decoded!!.size)
        assertEquals(rule, decoded[0])
    }

    @Test
    fun `fires region arrival rule after debounce and enforces cooldown window`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val nowMs = AtomicLong(100_000L)
        val routine = clubNightRoutine()
        val rule = AutomationRule(
            id = "rule_club",
            name = "Club Night",
            routineId = routine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Neon District",
            enabled = true,
            debounceMs = 40L,
            cooldownMs = 60_000L,
        )
        val firedReasons = CopyOnWriteArrayList<String>()

        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL + routine },
            onBeforeExecute = { _, _, payload -> firedReasons += payload.toDiagnosticSummary() },
            clockMs = { nowMs.get() },
        )

        // Cold start baseline does not fire even if already in Neon District.
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Home", regionHandle = 1L))
        delay(80L)
        assertTrue(bridge.calls.isEmpty())

        // Transition into Neon District -> fires after debounce.
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Neon District", regionHandle = 2L))
        delay(120L)
        assertEquals(1, firedReasons.size)
        assertTrue(firedReasons[0].contains("Neon District"))
        assertEquals(5, bridge.calls.size)

        // Leave and re-enter within cooldown -> suppressed.
        nowMs.addAndGet(10_000L)
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Home", regionHandle = 1L))
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Neon District", regionHandle = 2L))
        delay(120L)
        assertEquals(1, firedReasons.size)

        // Advance past cooldown -> fires again.
        nowMs.addAndGet(65_000L)
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Home", regionHandle = 1L))
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Neon District", regionHandle = 2L))
        delay(120L)
        assertEquals(2, firedReasons.size)

        scope.cancel()
    }

    @Test
    fun `cancels pending debounced trigger when parcel or thermal state oscillates back`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val rule = AutomationRule(
            id = "rule_thermal",
            name = "Thermal Guard",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.BATTERY_OR_THERMAL,
            enabled = true,
            debounceMs = 150L,
            cooldownMs = 30_000L,
        )

        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL },
        )

        engine.onContextChanged(AutomationContextSnapshot(thermalThrottlingActive = false))
        // Spike thermal throttling, then clear before debounce elapses.
        engine.onContextChanged(AutomationContextSnapshot(thermalThrottlingActive = true))
        delay(40L)
        engine.onContextChanged(AutomationContextSnapshot(thermalThrottlingActive = false))
        delay(200L)

        assertTrue("Oscillating thermal spike must not fire routine", bridge.calls.isEmpty())
        scope.cancel()
    }

    @Test
    fun `blocks teleport_to_slurl inside region and parcel arrival rules to prevent infinite loops`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())

        val loopRoutine = QuickRoutine(
            id = "loop_tp",
            name = "Teleport Loop",
            summary = "Teleports away",
            icon = QuickRoutineIcon.PLACE,
            steps = listOf(AutomationStepBuilders.landmarkStep("secondlife://Ahern/128/128/25")),
            isBuiltIn = false,
        )
        val regionRule = AutomationRule(
            id = "rule_loop",
            name = "Loop Rule",
            routineId = loopRoutine.id,
            triggerType = AutomationTriggerType.PARCEL_ENTER,
            matchValue = "Sandbox",
            enabled = true,
            debounceMs = 0L,
        )

        assertFalse(AutomationStepBuilders.isRoutineSafeForTrigger(loopRoutine, AutomationTriggerType.REGION_ENTER))
        assertFalse(AutomationStepBuilders.isRoutineSafeForTrigger(loopRoutine, AutomationTriggerType.PARCEL_ENTER))
        assertTrue(AutomationStepBuilders.isRoutineSafeForTrigger(loopRoutine, AutomationTriggerType.APP_BACKGROUND))

        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(regionRule) },
            routinesProvider = { listOf(loopRoutine) },
        )

        engine.onContextChanged(AutomationContextSnapshot(parcelLocalId = 1, parcelName = "Home"))
        engine.onContextChanged(AutomationContextSnapshot(parcelLocalId = 2, parcelName = "Sandbox"))
        delay(80L)

        assertTrue("Teleport loop rule must never execute bridge tools", bridge.calls.isEmpty())
        assertTrue(
            "Loop guard denial must be recorded in audit log",
            policy.auditLog.value.any { it.action == "RULE_LOOP_GUARD" && it.decision == McpAuditDecision.DENIED_BY_POLICY },
        )
        scope.cancel()
    }

    @Test
    fun `outfitStep includes optional folderUuid and round-trips through storage codec`() {
        val folderId = "11111111-2222-3333-4444-555555555555"
        val pickedStep = AutomationStepBuilders.outfitStep("Club Neon", folderUuid = folderId)
        val manualStep = AutomationStepBuilders.outfitStep("Casual")

        assertEquals("wear_or_detach_inventory", pickedStep.toolName)
        assertEquals(folderId, with(AutomationStorageCodec) { pickedStep.stringArg("folderUuid") })
        assertEquals("Club Neon", with(AutomationStorageCodec) { pickedStep.stringArg("query") })
        assertEquals("", with(AutomationStorageCodec) { manualStep.stringArg("folderUuid") })
        assertEquals("Casual", with(AutomationStorageCodec) { manualStep.stringArg("query") })

        val routine = QuickRoutine(
            id = "outfit_roundtrip",
            name = "Outfit Roundtrip",
            summary = "Test",
            icon = QuickRoutineIcon.CHECKROOM,
            steps = listOf(pickedStep, manualStep),
            isBuiltIn = false,
        )
        val decoded = AutomationStorageCodec.decodeCustomRoutines(
            AutomationStorageCodec.encodeCustomRoutines(listOf(routine)),
        )
        assertEquals(1, decoded.size)
        assertEquals(folderId, with(AutomationStorageCodec) { decoded[0].steps[0].stringArg("folderUuid") })
        assertEquals("Club Neon", with(AutomationStorageCodec) { decoded[0].steps[0].stringArg("query") })
    }

    @Test
    fun `teleportHomeStep uses teleport_history_action home and is blocked by arrival loop guard`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())

        val homeStep = AutomationStepBuilders.teleportHomeStep()
        assertEquals("teleport_history_action", homeStep.toolName)
        assertEquals("home", with(AutomationStorageCodec) { homeStep.stringArg("action") })
        assertTrue(AutomationStepBuilders.isTeleportHomeStep(homeStep))
        assertTrue(QuickRoutineRunner.isToolAllowedInRoutine(homeStep.toolName))

        val homeRoutine = QuickRoutine(
            id = "go_home",
            name = "Go Home",
            summary = "Teleport home",
            icon = QuickRoutineIcon.PLACE,
            steps = listOf(homeStep),
            isBuiltIn = false,
        )
        assertTrue(AutomationStepBuilders.containsTeleportStep(homeRoutine))
        assertFalse(AutomationStepBuilders.isRoutineSafeForTrigger(homeRoutine, AutomationTriggerType.REGION_ENTER))
        assertFalse(AutomationStepBuilders.isRoutineSafeForTrigger(homeRoutine, AutomationTriggerType.PARCEL_ENTER))
        assertTrue(AutomationStepBuilders.isRoutineSafeForTrigger(homeRoutine, AutomationTriggerType.APP_BACKGROUND))

        // Running manually succeeds and dispatches teleport_history_action(action="home").
        val status = runner.run(homeRoutine)
        assertTrue(status is QuickRoutineStatus.Completed)
        assertEquals(1, bridge.calls.size)
        assertEquals("teleport_history_action", bridge.calls[0].first)
        assertEquals("home", bridge.calls[0].second["action"]?.toString()?.trim('"'))

        // Binding to REGION_ENTER is blocked by loop guard.
        bridge.calls.clear()
        val regionRule = AutomationRule(
            id = "rule_home_loop",
            name = "Home Loop",
            routineId = homeRoutine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Ahern",
            enabled = true,
            debounceMs = 0L,
        )
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(regionRule) },
            routinesProvider = { listOf(homeRoutine) },
        )
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Start", regionHandle = 1L))
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Ahern", regionHandle = 2L))
        delay(80L)
        assertTrue("Home teleport routine must be blocked on REGION_ENTER", bridge.calls.isEmpty())
        scope.cancel()
    }

    @Test
    fun `emergency kill switch cancels pending debounced triggers and suppresses automatic rules until reset`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())

        val bgRule = AutomationRule(
            id = "rule_bg",
            name = "Stealth Background",
            routineId = BuiltInRoutines.STEALTH_AWAY.id,
            triggerType = AutomationTriggerType.APP_BACKGROUND,
            enabled = true,
            debounceMs = 120L,
            cooldownMs = 10_000L,
        )
        val firedSignal = CompletableDeferred<Unit>()
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(bgRule) },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { _, _, _ -> val _ = firedSignal.complete(Unit) },
        )

        engine.onContextChanged(AutomationContextSnapshot(appInForeground = true))
        engine.onContextChanged(AutomationContextSnapshot(appInForeground = false))
        delay(30L)

        // Engage kill switch before debounce finishes.
        policy.triggerKillSwitch(McpKillSwitchSource.USER) { bridge.onKillSwitchTriggered() }
        engine.onKillSwitchTriggered()
        delay(180L)

        assertTrue("Pending rule must be cancelled by kill switch", bridge.calls.isEmpty())
        assertFalse(firedSignal.isCompleted)

        // Further transitions while kill switch is engaged remain suppressed.
        engine.onContextChanged(AutomationContextSnapshot(appInForeground = true))
        engine.onContextChanged(AutomationContextSnapshot(appInForeground = false))
        delay(180L)
        assertTrue(bridge.calls.isEmpty())

        // Reset kill switch -> next transition fires normally.
        policy.resetKillSwitch()
        engine.onContextChanged(AutomationContextSnapshot(appInForeground = true))
        engine.onContextChanged(AutomationContextSnapshot(appInForeground = false))
        delay(200L)
        assertTrue("Rule should execute after kill switch reset", bridge.calls.isNotEmpty())
        scope.cancel()
    }

    @Test
    fun `versioned JSON codec round-trips automation rule gridScope`() {
        val rule = AutomationRule(
            id = "rule_scoped",
            name = "Agni Welcome",
            routineId = "club_night",
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Welcome",
            enabled = true,
            debounceMs = 1_000L,
            cooldownMs = 30_000L,
            gridScope = "Agni",
        )
        val encoded = AutomationStorageCodec.encodeRules(listOf(rule))
        val decoded = AutomationStorageCodec.decodeRules(encoded)

        assertNotNull(decoded)
        assertEquals(1, decoded!!.size)
        assertEquals("agni", decoded[0].gridScope)
        assertEquals(rule.sanitized(), decoded[0])
    }

    @Test
    fun `location triggers never fire rules from another grid when region or parcel names match`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val routine = clubNightRoutine()

        val agniRegionRule = AutomationRule(
            id = "rule_agni_welcome",
            name = "Agni Welcome",
            routineId = routine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Welcome",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 10_000L,
            gridScope = "agni",
        )
        val agniParcelRule = AutomationRule(
            id = "rule_agni_parcel",
            name = "Agni Plaza Parcel",
            routineId = routine.id,
            triggerType = AutomationTriggerType.PARCEL_ENTER,
            matchValue = "Main Plaza",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 10_000L,
            gridScope = "agni",
        )

        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(agniRegionRule, agniParcelRule) },
            routinesProvider = { BuiltInRoutines.ALL + routine },
        )

        // Establish baseline on osgrid and enter a matching region + parcel name on osgrid.
        engine.onContextChanged(
            AutomationContextSnapshot(
                regionName = "Start",
                regionHandle = 1L,
                parcelLocalId = 1,
                parcelName = "Landing",
                gridScope = "osgrid",
            ),
        )
        engine.onContextChanged(
            AutomationContextSnapshot(
                regionName = "Welcome",
                regionHandle = 2L,
                parcelLocalId = 2,
                parcelName = "Main Plaza",
                gridScope = "osgrid",
            ),
        )
        delay(80L)
        assertTrue("Agni rules must never fire on osgrid", bridge.calls.isEmpty())

        // Switch to agni -> baseline only, then transition into Welcome on agni -> fires.
        engine.onContextChanged(
            AutomationContextSnapshot(
                regionName = "Home",
                regionHandle = 10L,
                parcelLocalId = 1,
                parcelName = "Home Parcel",
                gridScope = "agni",
            ),
        )
        engine.onContextChanged(
            AutomationContextSnapshot(
                regionName = "Welcome",
                regionHandle = 11L,
                parcelLocalId = 2,
                parcelName = "Main Plaza",
                gridScope = "agni",
            ),
        )
        delay(80L)
        assertTrue("Agni rule must fire when entering matching region on agni", bridge.calls.isNotEmpty())
        scope.cancel()
    }

    @Test
    fun `switching grids cancels pending debounced triggers from the previous grid`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val routine = clubNightRoutine()

        val agniRule = AutomationRule(
            id = "rule_agni_debounced",
            name = "Agni Debounced",
            routineId = routine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Welcome",
            enabled = true,
            debounceMs = 150L,
            cooldownMs = 10_000L,
            gridScope = "agni",
        )

        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(agniRule) },
            routinesProvider = { BuiltInRoutines.ALL + routine },
        )

        engine.onContextChanged(
            AutomationContextSnapshot(regionName = "Home", regionHandle = 1L, gridScope = "agni"),
        )
        engine.onContextChanged(
            AutomationContextSnapshot(regionName = "Welcome", regionHandle = 2L, gridScope = "agni"),
        )
        delay(30L)

        // Switch to osgrid before debounce finishes -> must cancel pending job.
        engine.onContextChanged(
            AutomationContextSnapshot(regionName = "Welcome", regionHandle = 2L, gridScope = "osgrid"),
        )
        delay(200L)
        assertTrue("Pending agni trigger must be cancelled on grid switch", bridge.calls.isEmpty())

        // Also verify explicit onGridSwitched() cancels pending triggers.
        engine.onContextChanged(
            AutomationContextSnapshot(regionName = "Home", regionHandle = 1L, gridScope = "agni"),
        )
        engine.onContextChanged(
            AutomationContextSnapshot(regionName = "Welcome", regionHandle = 2L, gridScope = "agni"),
        )
        delay(30L)
        engine.onGridSwitched()
        delay(200L)
        assertTrue("Pending trigger must be cancelled by onGridSwitched()", bridge.calls.isEmpty())
        scope.cancel()
    }

    @Test
    fun `bluetooth audio connect and disconnect rules fire after debounce and respect device label and cooldown`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        var nowMs = 50_000L

        val btConnectRule = AutomationRule(
            id = "rule_bt_connect",
            name = "Headphones Social",
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerType = AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED,
            matchValue = "Pixel Buds",
            enabled = true,
            debounceMs = 60L,
            cooldownMs = 10_000L,
        )
        val btDisconnectRule = AutomationRule(
            id = "rule_bt_disconnect",
            name = "Headphones Off",
            routineId = BuiltInRoutines.STEALTH_AWAY.id,
            triggerType = AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED,
            enabled = true,
            debounceMs = 60L,
            cooldownMs = 10_000L,
        )

        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(btConnectRule, btDisconnectRule) },
            routinesProvider = { BuiltInRoutines.ALL },
            clockMs = { nowMs },
        )

        // Baseline: disconnected.
        engine.onContextChanged(AutomationContextSnapshot(bluetoothAudioConnected = false))

        // Non-matching device label should not trigger btConnectRule.
        engine.onContextChanged(
            AutomationContextSnapshot(
                bluetoothAudioConnected = true,
                bluetoothAudioDeviceLabel = "Car Speaker",
            ),
        )
        delay(100L)
        assertTrue(bridge.calls.isEmpty())

        // Disconnect then connect matching device, then quickly disconnect before debounce -> cancelled.
        engine.onContextChanged(AutomationContextSnapshot(bluetoothAudioConnected = false))
        delay(20L)
        engine.onContextChanged(
            AutomationContextSnapshot(
                bluetoothAudioConnected = true,
                bluetoothAudioDeviceLabel = "Pixel Buds Pro",
            ),
        )
        delay(20L)
        engine.onContextChanged(AutomationContextSnapshot(bluetoothAudioConnected = false))
        delay(100L)
        // btDisconnectRule fires because it stayed disconnected past 60ms, while btConnectRule was cancelled.
        assertEquals(BuiltInRoutines.STEALTH_AWAY.steps.size, bridge.calls.size)
        bridge.calls.clear()

        // Connect matching device and stay connected past debounce -> fires btConnectRule.
        nowMs += 15_000L
        engine.onContextChanged(
            AutomationContextSnapshot(
                bluetoothAudioConnected = true,
                bluetoothAudioDeviceLabel = "Pixel Buds Pro",
            ),
        )
        delay(100L)
        assertTrue("Bluetooth connect rule should fire after debounce", bridge.calls.isNotEmpty())
        val callsAfterFirstConnect = bridge.calls.size

        // Reconnect within cooldown -> suppressed.
        nowMs += 1_000L
        engine.onContextChanged(AutomationContextSnapshot(bluetoothAudioConnected = false))
        delay(20L)
        engine.onContextChanged(
            AutomationContextSnapshot(
                bluetoothAudioConnected = true,
                bluetoothAudioDeviceLabel = "Pixel Buds Pro",
            ),
        )
        delay(100L)
        assertEquals(callsAfterFirstConnect, bridge.calls.size)
        scope.cancel()
    }

    @Test
    fun `wifi and cellular network transport rules fire on transitions with debounce and cooldown`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        var nowMs = 100_000L

        val cellularRule = AutomationRule(
            id = "rule_net_cell",
            name = "Cellular Saver",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.NETWORK_CELLULAR,
            enabled = true,
            debounceMs = 60L,
            cooldownMs = 15_000L,
        )
        val wifiRule = AutomationRule(
            id = "rule_net_wifi",
            name = "Wi-Fi High",
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerType = AutomationTriggerType.NETWORK_WIFI,
            enabled = true,
            debounceMs = 60L,
            cooldownMs = 15_000L,
        )

        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(cellularRule, wifiRule) },
            routinesProvider = { BuiltInRoutines.ALL },
            clockMs = { nowMs },
        )

        // Baseline on Wi-Fi does not fire.
        engine.onContextChanged(AutomationContextSnapshot(networkTransport = NetworkTransport.WIFI))
        delay(100L)
        assertTrue(bridge.calls.isEmpty())

        // Switch to cellular and stay -> fires cellularRule.
        engine.onContextChanged(AutomationContextSnapshot(networkTransport = NetworkTransport.CELLULAR))
        delay(100L)
        assertTrue("Cellular rule should fire after debounce", bridge.calls.isNotEmpty())
        val afterCellular = bridge.calls.size

        // Switch back to Wi-Fi and stay -> fires wifiRule.
        engine.onContextChanged(AutomationContextSnapshot(networkTransport = NetworkTransport.WIFI))
        delay(100L)
        assertTrue("Wi-Fi rule should fire after debounce", bridge.calls.size > afterCellular)
        scope.cancel()
    }

    @Test
    fun `storage codec round-trips new bluetooth and network trigger types with backward-compatible defaults`() {
        val rules = listOf(
            AutomationRule(
                id = "r_bt_on",
                name = "BT Connected",
                routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                triggerType = AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED,
                matchValue = "Headset",
            ),
            AutomationRule(
                id = "r_bt_off",
                name = "BT Disconnected",
                routineId = BuiltInRoutines.STEALTH_AWAY.id,
                triggerType = AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED,
            ),
            AutomationRule(
                id = "r_wifi",
                name = "On Wi-Fi",
                routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                triggerType = AutomationTriggerType.NETWORK_WIFI,
            ),
            AutomationRule(
                id = "r_cell",
                name = "On Cellular",
                routineId = BuiltInRoutines.BATTERY_SAVER.id,
                triggerType = AutomationTriggerType.NETWORK_CELLULAR,
            ),
        )

        val encoded = AutomationStorageCodec.encodeRules(rules)
        val decoded = AutomationStorageCodec.decodeRules(encoded)
        assertNotNull(decoded)
        assertEquals(rules.map { it.sanitized() }, decoded)

        // Missing debounceMs/cooldownMs and unknown future triggerType fail closed cleanly.
        val legacyJson = """
            {
              "schemaVersion": 1,
              "rules": [
                {
                  "id": "r_default_timers",
                  "name": "Default Network Timers",
                  "routineId": "battery_saver",
                  "triggerType": "NETWORK_CELLULAR"
                },
                {
                  "id": "r_unknown_future",
                  "name": "Future Trigger",
                  "routineId": "battery_saver",
                  "triggerType": "FUTURE_UNKNOWN_TRIGGER"
                }
              ]
            }
        """.trimIndent()
        val parsed = AutomationStorageCodec.decodeRules(legacyJson)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.size)
        assertEquals(AutomationTriggerType.NETWORK_CELLULAR, parsed[0].triggerType)
        assertEquals(AutomationTriggerType.DEFAULT_NETWORK_DEBOUNCE_MS, parsed[0].debounceMs)
        assertEquals(AutomationTriggerType.DEFAULT_COOLDOWN_MS, parsed[0].cooldownMs)
        assertTrue(parsed[0].conditions.isEmpty())
        assertEquals(AutomationConditionMatchMode.ALL, parsed[0].conditionMatchMode)
    }

    @Test
    fun `codec round-trips contextual triggers with guard conditions and match modes`() {
        val rules = listOf(
            AutomationRule(
                id = "r_crowd_night",
                name = "Night Club Crowd Guard",
                routineId = BuiltInRoutines.BATTERY_SAVER.id,
                triggerType = AutomationTriggerType.CROWD_COUNT_HIGH,
                matchValue = "20",
                conditions = listOf(
                    AutomationCondition(AutomationConditionType.LOCAL_SCHEDULE, "20:00-02:00@5,6"),
                    AutomationCondition(AutomationConditionType.REGION_MATURITY, "MODERATE,ADULT"),
                ),
                conditionMatchMode = AutomationConditionMatchMode.ALL,
            ),
            AutomationRule(
                id = "r_vip_any",
                name = "VIP Arrival",
                routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                triggerType = AutomationTriggerType.FRIEND_NEARBY,
                matchValue = AutomationContactSetMatch.forContactSet("close_friends"),
                conditions = listOf(
                    AutomationCondition(AutomationConditionType.NETWORK_WIFI),
                    AutomationCondition(AutomationConditionType.CROWD_AT_MOST, "10"),
                ),
                conditionMatchMode = AutomationConditionMatchMode.ANY,
            ),
        )

        val encoded = AutomationStorageCodec.encodeRules(rules)
        val decoded = AutomationStorageCodec.decodeRules(encoded)
        assertNotNull(decoded)
        assertEquals(rules.map { it.sanitized() }, decoded)
    }

    @Test
    fun `crowd high trigger enforces hysteresis against oscillating counts and respects schedule guard`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val nowMs = AtomicLong(100_000L)
        val fired = CopyOnWriteArrayList<String>()

        val rule = AutomationRule(
            id = "rule_crowd_high",
            name = "Crowd Guard",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.CROWD_COUNT_HIGH,
            matchValue = "20",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 5_000L,
            conditions = listOf(
                AutomationCondition(AutomationConditionType.LOCAL_SCHEDULE, "20:00-02:00@5,6"),
            ),
        )
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { _, _, payload -> fired += payload.toDiagnosticSummary() },
            clockMs = { nowMs.get() },
        )

        // Baseline: Friday 15:00 (outside 20:00-02:00) with 10 avatars.
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 10, localMinuteOfDay = 15 * 60, localDayOfWeek = 5))
        // Crowd reaches 22, but guard schedule is inactive -> must not fire.
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 22, localMinuteOfDay = 15 * 60, localDayOfWeek = 5))
        assertTrue(fired.isEmpty())

        // Saturday 01:00 (inside Friday evening's overnight 20:00-02:00 window), crowd drops to 15 then rises to 20 -> fires!
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 15, localMinuteOfDay = 60, localDayOfWeek = 6))
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 20, localMinuteOfDay = 60, localDayOfWeek = 6))
        assertEquals(1, fired.size)

        // Advance past cooldown, oscillate 20 -> 19 -> 20 (within hysteresis margin of 2) -> must NOT re-fire.
        nowMs.addAndGet(10_000L)
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 19, localMinuteOfDay = 60, localDayOfWeek = 6))
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 20, localMinuteOfDay = 60, localDayOfWeek = 6))
        assertEquals(1, fired.size)

        // Drop to 18 (<= 20 - 2) to reset hysteresis latch, then rise to 21 -> fires again!
        nowMs.addAndGet(10_000L)
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 18, localMinuteOfDay = 60, localDayOfWeek = 6))
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 21, localMinuteOfDay = 60, localDayOfWeek = 6))
        assertEquals(2, fired.size)

        scope.cancel()
    }

    @Test
    fun `crowd low trigger enforces hysteresis and re-arms after count rises past margin`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val nowMs = AtomicLong(100_000L)
        val fired = CopyOnWriteArrayList<String>()

        val rule = AutomationRule(
            id = "rule_crowd_low",
            name = "Quiet Boost",
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerType = AutomationTriggerType.CROWD_COUNT_LOW,
            matchValue = "5",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 5_000L,
        )
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { _, _, payload -> fired += payload.toDiagnosticSummary() },
            clockMs = { nowMs.get() },
        )

        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 12))
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 5))
        assertEquals(1, fired.size)

        // Oscillate 5 -> 6 -> 5 (within margin 2) -> suppressed by hysteresis.
        nowMs.addAndGet(10_000L)
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 6))
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 5))
        assertEquals(1, fired.size)

        // Rise to 7 (>= 5 + 2) to reset latch, then drop to 4 -> fires again.
        nowMs.addAndGet(10_000L)
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 7))
        engine.onContextChanged(AutomationContextSnapshot(nearbyAvatarCount = 4))
        assertEquals(2, fired.size)

        scope.cancel()
    }

    @Test
    fun `friend nearby and friend online triggers support Contact Sets and guard conditions`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val fired = CopyOnWriteArrayList<String>()

        val nearbyRule = AutomationRule(
            id = "rule_vip_nearby",
            name = "VIP Arrival",
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerType = AutomationTriggerType.FRIEND_NEARBY,
            matchValue = AutomationContactSetMatch.forContactSet("close_friends"),
            enabled = true,
            debounceMs = 0L,
            conditions = listOf(
                AutomationCondition(AutomationConditionType.REGION_MATURITY, "MODERATE,ADULT"),
            ),
        )
        val onlineRule = AutomationRule(
            id = "rule_friend_online",
            name = "Friend Online",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.FRIEND_ONLINE,
            matchValue = "Aria",
            enabled = true,
            debounceMs = 0L,
        )
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(nearbyRule, onlineRule) },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { _, _, payload -> fired += payload.toDiagnosticSummary() },
        )

        // Baseline: General region, no friends nearby/online.
        engine.onContextChanged(AutomationContextSnapshot(regionMaturity = RegionRatingKind.GENERAL))

        // VIP arrives in General region -> blocked by MODERATE,ADULT guard.
        engine.onContextChanged(
            AutomationContextSnapshot(
                regionMaturity = RegionRatingKind.GENERAL,
                nearbyContactSetIds = setOf("close_friends"),
            ),
        )
        assertTrue(fired.isEmpty())

        // Reset VIP nearby, move to Adult region, then VIP arrives -> fires!
        engine.onContextChanged(AutomationContextSnapshot(regionMaturity = RegionRatingKind.ADULT))
        engine.onContextChanged(
            AutomationContextSnapshot(
                regionMaturity = RegionRatingKind.ADULT,
                nearbyContactSetIds = setOf("close_friends"),
            ),
        )
        assertEquals(1, fired.size)
        assertTrue(fired[0].contains("VIP Arrival"))

        // Aria comes online -> fires onlineRule.
        engine.onContextChanged(
            AutomationContextSnapshot(
                regionMaturity = RegionRatingKind.ADULT,
                nearbyContactSetIds = setOf("close_friends"),
                onlineFriendIds = setOf("11111111-1111-1111-1111-111111111111"),
                onlineFriendNames = setOf("Aria Vance"),
            ),
        )
        assertEquals(2, fired.size)
        assertTrue(fired[1].contains("Friend Online"))

        scope.cancel()
    }

    @Test
    fun `schedule window start trigger fires on minute entry and cancels when guard reverts during debounce`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val fired = CopyOnWriteArrayList<String>()

        val rule = AutomationRule(
            id = "rule_schedule_guard",
            name = "Evening Wi-Fi Mode",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.SCHEDULE_WINDOW_START,
            matchValue = "20:00-23:00",
            enabled = true,
            debounceMs = 80L,
            cooldownMs = 5_000L,
            conditions = listOf(AutomationCondition(AutomationConditionType.NETWORK_WIFI)),
        )
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { _, _, payload -> fired += payload.toDiagnosticSummary() },
        )

        // Baseline: 19:59 on Wi-Fi.
        engine.onContextChanged(
            AutomationContextSnapshot(
                localMinuteOfDay = 19 * 60 + 59,
                localDayOfWeek = 3,
                networkTransport = NetworkTransport.WIFI,
            ),
        )
        // Enter 20:00 on Wi-Fi -> scheduled with 80ms debounce.
        engine.onContextChanged(
            AutomationContextSnapshot(
                localMinuteOfDay = 20 * 60,
                localDayOfWeek = 3,
                networkTransport = NetworkTransport.WIFI,
            ),
        )
        // Drop Wi-Fi before debounce elapses -> guard reverts -> pending trigger cancelled!
        delay(20L)
        engine.onContextChanged(
            AutomationContextSnapshot(
                localMinuteOfDay = 20 * 60,
                localDayOfWeek = 3,
                networkTransport = NetworkTransport.CELLULAR,
            ),
        )
        delay(120L)
        assertTrue("Guard reverting during debounce must cancel scheduled trigger", fired.isEmpty())

        // Back to 19:59 on Wi-Fi, then enter 20:00 and keep Wi-Fi active -> fires!
        engine.onContextChanged(
            AutomationContextSnapshot(
                localMinuteOfDay = 19 * 60 + 59,
                localDayOfWeek = 3,
                networkTransport = NetworkTransport.WIFI,
            ),
        )
        engine.onContextChanged(
            AutomationContextSnapshot(
                localMinuteOfDay = 20 * 60,
                localDayOfWeek = 3,
                networkTransport = NetworkTransport.WIFI,
            ),
        )
        delay(140L)
        assertEquals(1, fired.size)

        scope.cancel()
    }

    @Test
    fun `region maturity enter blocks teleport steps to prevent teleport loops`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val blocked = CopyOnWriteArrayList<AutomationRuleEvent.Blocked>()

        val loopRoutine = QuickRoutine(
            id = "loop_maturity_tp",
            name = "Teleport Away",
            summary = "Teleports away from Adult",
            icon = QuickRoutineIcon.PLACE,
            steps = listOf(AutomationStepBuilders.landmarkStep("secondlife://Ahern/128/128/25")),
            isBuiltIn = false,
        )
        val maturityRule = AutomationRule(
            id = "rule_maturity_loop",
            name = "Maturity Loop Check",
            routineId = loopRoutine.id,
            triggerType = AutomationTriggerType.REGION_MATURITY_ENTER,
            matchValue = "ADULT",
            enabled = true,
            debounceMs = 0L,
        )

        assertFalse(AutomationStepBuilders.isRoutineSafeForTrigger(loopRoutine, AutomationTriggerType.REGION_MATURITY_ENTER))

        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(maturityRule) },
            routinesProvider = { listOf(loopRoutine) },
        )
        val collector = launch {
            engine.events.collect { event ->
                if (event is AutomationRuleEvent.Blocked) blocked += event
            }
        }
        delay(20L)

        engine.onContextChanged(AutomationContextSnapshot(regionName = "Safe", regionHandle = 1L, regionMaturity = RegionRatingKind.GENERAL))
        engine.onContextChanged(AutomationContextSnapshot(regionName = "Night", regionHandle = 2L, regionMaturity = RegionRatingKind.ADULT))
        delay(40L)

        assertTrue("Teleport routine must not execute on REGION_MATURITY_ENTER", bridge.calls.isEmpty())
        assertEquals(1, blocked.size)
        assertTrue(blocked[0].reason.contains("REGION_MATURITY_ENTER"))

        collector.cancel()
        scope.cancel()
    }

    @Test
    fun `guard condition ANY match mode fires when at least one guard holds`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val fired = CopyOnWriteArrayList<String>()

        val rule = AutomationRule(
            id = "rule_any_guard",
            name = "Any Guard Rule",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.REGION_MATURITY_ENTER,
            matchValue = "MODERATE,ADULT",
            enabled = true,
            debounceMs = 0L,
            conditions = listOf(
                AutomationCondition(AutomationConditionType.BATTERY_SAVER_ACTIVE),
                AutomationCondition(AutomationConditionType.NETWORK_WIFI),
            ),
            conditionMatchMode = AutomationConditionMatchMode.ANY,
        )
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { _, _, payload -> fired += payload.toDiagnosticSummary() },
        )

        engine.onContextChanged(
            AutomationContextSnapshot(
                regionName = "Start",
                regionHandle = 1L,
                regionMaturity = RegionRatingKind.GENERAL,
                batterySaverActive = false,
                networkTransport = NetworkTransport.WIFI,
            ),
        )
        // Only Wi-Fi guard is true (Battery Saver is false), but ANY mode allows firing!
        engine.onContextChanged(
            AutomationContextSnapshot(
                regionName = "Lounge",
                regionHandle = 2L,
                regionMaturity = RegionRatingKind.MODERATE,
                batterySaverActive = false,
                networkTransport = NetworkTransport.WIFI,
            ),
        )
        assertEquals(1, fired.size)

        scope.cancel()
    }

    @Test
    fun `car mode connected and disconnected triggers obey debounce and cooldown and starter rule is disabled by default`() = runBlocking {
        assertTrue(DefaultAutomationRules.STARTER_RULES.any { it.id == DefaultAutomationRules.COMMUTE_MODE.id })
        assertFalse("Starter commute mode rule must be disabled by default", DefaultAutomationRules.COMMUTE_MODE.enabled)
        assertEquals(AutomationTriggerType.CAR_MODE_CONNECTED, DefaultAutomationRules.COMMUTE_MODE.triggerType)
        assertEquals(BuiltInRoutines.COMMUTE_MODE.id, DefaultAutomationRules.COMMUTE_MODE.routineId)

        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        var nowMs = 10_000L

        val connectRule = DefaultAutomationRules.COMMUTE_MODE.copy(
            enabled = true,
            debounceMs = 80L,
            cooldownMs = 30_000L,
        )
        val disconnectRule = AutomationRule(
            id = "rule_commute_disconnect",
            name = "Commute Restore",
            routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
            triggerType = AutomationTriggerType.CAR_MODE_DISCONNECTED,
            enabled = true,
            debounceMs = 80L,
            cooldownMs = 30_000L,
        )
        var activeRules = listOf(connectRule)
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { activeRules },
            routinesProvider = { BuiltInRoutines.ALL },
            clockMs = { nowMs },
        )

        try {
            // Baseline: not in car mode.
            engine.onContextChanged(AutomationContextSnapshot(carModeActive = false))
            delay(120L)
            assertTrue(bridge.calls.isEmpty())

            // Brief flap into car mode cancelled before debounce elapses.
            engine.onContextChanged(AutomationContextSnapshot(carModeActive = true))
            delay(25L)
            engine.onContextChanged(AutomationContextSnapshot(carModeActive = false))
            delay(140L)
            assertTrue("Transient car mode flap must not fire", bridge.calls.isEmpty())

            // Enable both connect and disconnect rules for sustained transition checks.
            activeRules = listOf(connectRule, disconnectRule)

            // Sustained car mode connect fires COMMUTE_MODE after debounce.
            nowMs = 20_000L
            engine.onContextChanged(AutomationContextSnapshot(carModeActive = true))
            delay(160L)
            assertEquals(BuiltInRoutines.COMMUTE_MODE.steps.size, bridge.calls.size)

            // Disconnect fires CAR_MODE_DISCONNECTED after debounce.
            nowMs = 25_000L
            engine.onContextChanged(AutomationContextSnapshot(carModeActive = false))
            delay(160L)
            assertEquals(
                BuiltInRoutines.COMMUTE_MODE.steps.size + BuiltInRoutines.CLUB_ARRIVAL.steps.size,
                bridge.calls.size,
            )

            // Reconnect within cooldown (30s) must be suppressed.
            val countBeforeCooldownCheck = bridge.calls.size
            nowMs = 35_000L
            engine.onContextChanged(AutomationContextSnapshot(carModeActive = true))
            delay(160L)
            assertEquals("Cooldown must suppress re-firing CAR_MODE_CONNECTED", countBeforeCooldownCheck, bridge.calls.size)

            // Storage codec round-trips car mode trigger types.
            val encoded = AutomationStorageCodec.encodeRules(listOf(connectRule, disconnectRule))
            val decoded = AutomationStorageCodec.decodeRules(encoded)
            assertNotNull(decoded)
            assertEquals(listOf(connectRule.sanitized(), disconnectRule.sanitized()), decoded)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `friend nearby and friend online fire when a second matching friend arrives after cooldown`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val nowMs = AtomicLong(100_000L)
        val fired = CopyOnWriteArrayList<Pair<String, String>>()

        val anyNearbyRule = AutomationRule(
            id = "rule_any_nearby",
            name = "Any Friend Nearby",
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerType = AutomationTriggerType.FRIEND_NEARBY,
            matchValue = "",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 5_000L,
        )
        val nameOnlineRule = AutomationRule(
            id = "rule_aria_online",
            name = "Aria Online",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.FRIEND_ONLINE,
            matchValue = "Aria",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 5_000L,
        )
        val contactSetNearbyRule = AutomationRule(
            id = "rule_vip_set_nearby",
            name = "VIP Set Nearby",
            routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
            triggerType = AutomationTriggerType.FRIEND_NEARBY,
            matchValue = AutomationContactSetMatch.forContactSet("close_friends"),
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 5_000L,
        )
        val contactSetOnlineRule = AutomationRule(
            id = "rule_vip_set_online",
            name = "VIP Set Online",
            routineId = BuiltInRoutines.STEALTH_AWAY.id,
            triggerType = AutomationTriggerType.FRIEND_ONLINE,
            matchValue = AutomationContactSetMatch.forContactSet("close_friends"),
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 5_000L,
        )

        var activeRules = listOf(anyNearbyRule, nameOnlineRule)
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { activeRules },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { rule, _, payload -> fired += rule.id to payload.toDiagnosticSummary() },
            clockMs = { nowMs.get() },
        )

        try {
            // Cold-start baseline with one matching friend already nearby and online.
            engine.onContextChanged(
                AutomationContextSnapshot(
                    nearbyFriendIds = setOf("friend-1"),
                    nearbyFriendNames = setOf("Aria Vance"),
                    onlineFriendIds = setOf("friend-1"),
                    onlineFriendNames = setOf("Aria Vance"),
                    nearbyContactSetIds = setOf("close_friends"),
                    onlineContactSetIds = setOf("close_friends"),
                    nearbyContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                    onlineContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                ),
            )
            assertTrue("Cold-start baseline must not fire", fired.isEmpty())

            // Unchanged snapshot must not fire.
            engine.onContextChanged(
                AutomationContextSnapshot(
                    nearbyFriendIds = setOf("friend-1"),
                    nearbyFriendNames = setOf("Aria Vance"),
                    onlineFriendIds = setOf("friend-1"),
                    onlineFriendNames = setOf("Aria Vance"),
                    nearbyContactSetIds = setOf("close_friends"),
                    onlineContactSetIds = setOf("close_friends"),
                    nearbyContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                    onlineContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                ),
            )
            assertTrue("Unchanged friend set must not fire", fired.isEmpty())

            // 1. Any-friend nearby: second friend arrives while friend-1 stays nearby -> fires.
            engine.onContextChanged(
                AutomationContextSnapshot(
                    nearbyFriendIds = setOf("friend-1", "friend-2"),
                    nearbyFriendNames = setOf("Aria Vance", "Aria Sol"),
                    onlineFriendIds = setOf("friend-1"),
                    onlineFriendNames = setOf("Aria Vance"),
                    nearbyContactSetIds = setOf("close_friends"),
                    onlineContactSetIds = setOf("close_friends"),
                    nearbyContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                    onlineContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                ),
            )
            delay(20L)
            assertEquals(listOf(anyNearbyRule.id), fired.map { it.first })

            // Third friend arrives within cooldown -> suppressed.
            nowMs.addAndGet(1_000L)
            engine.onContextChanged(
                AutomationContextSnapshot(
                    nearbyFriendIds = setOf("friend-1", "friend-2", "friend-3"),
                    nearbyFriendNames = setOf("Aria Vance", "Aria Sol", "Aria Lux"),
                    onlineFriendIds = setOf("friend-1"),
                    onlineFriendNames = setOf("Aria Vance"),
                    nearbyContactSetIds = setOf("close_friends"),
                    onlineContactSetIds = setOf("close_friends"),
                    nearbyContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                    onlineContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                ),
            )
            delay(20L)
            assertEquals("Cooldown must suppress rapid nearby arrivals", 1, fired.size)

            // 2. Specific name filter online: second "Aria" comes online while "Aria Vance" stays online -> fires.
            nowMs.addAndGet(10_000L)
            engine.onContextChanged(
                AutomationContextSnapshot(
                    nearbyFriendIds = setOf("friend-1", "friend-2", "friend-3"),
                    nearbyFriendNames = setOf("Aria Vance", "Aria Sol", "Aria Lux"),
                    onlineFriendIds = setOf("friend-1", "friend-2"),
                    onlineFriendNames = setOf("Aria Vance", "Aria Sol"),
                    nearbyContactSetIds = setOf("close_friends"),
                    onlineContactSetIds = setOf("close_friends"),
                    nearbyContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                    onlineContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                ),
            )
            delay(20L)
            assertEquals(listOf(anyNearbyRule.id, nameOnlineRule.id), fired.map { it.first })

            // 3. Contact Set nearby & online: second VIP member arrives nearby, then comes online.
            activeRules = listOf(contactSetNearbyRule, contactSetOnlineRule)
            nowMs.addAndGet(10_000L)
            engine.onContextChanged(
                AutomationContextSnapshot(
                    nearbyFriendIds = setOf("friend-1", "friend-2", "friend-3"),
                    nearbyFriendNames = setOf("Aria Vance", "Aria Sol", "Aria Lux"),
                    onlineFriendIds = setOf("friend-1", "friend-2"),
                    onlineFriendNames = setOf("Aria Vance", "Aria Sol"),
                    nearbyContactSetIds = setOf("close_friends"),
                    onlineContactSetIds = setOf("close_friends"),
                    nearbyContactSetMemberIds = mapOf("close_friends" to setOf("friend-1", "friend-2")),
                    onlineContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                ),
            )
            delay(20L)
            assertEquals(
                listOf(anyNearbyRule.id, nameOnlineRule.id, contactSetNearbyRule.id),
                fired.map { it.first },
            )

            nowMs.addAndGet(10_000L)
            engine.onContextChanged(
                AutomationContextSnapshot(
                    nearbyFriendIds = setOf("friend-1", "friend-2", "friend-3"),
                    nearbyFriendNames = setOf("Aria Vance", "Aria Sol", "Aria Lux"),
                    onlineFriendIds = setOf("friend-1", "friend-2"),
                    onlineFriendNames = setOf("Aria Vance", "Aria Sol"),
                    nearbyContactSetIds = setOf("close_friends"),
                    onlineContactSetIds = setOf("close_friends"),
                    nearbyContactSetMemberIds = mapOf("close_friends" to setOf("friend-1", "friend-2")),
                    onlineContactSetMemberIds = mapOf("close_friends" to setOf("friend-1", "friend-2")),
                ),
            )
            delay(20L)
            assertEquals(
                listOf(anyNearbyRule.id, nameOnlineRule.id, contactSetNearbyRule.id, contactSetOnlineRule.id),
                fired.map { it.first },
            )

            // Friend departing must not re-fire.
            nowMs.addAndGet(10_000L)
            val countBeforeDeparture = fired.size
            engine.onContextChanged(
                AutomationContextSnapshot(
                    nearbyFriendIds = setOf("friend-1"),
                    nearbyFriendNames = setOf("Aria Vance"),
                    onlineFriendIds = setOf("friend-1"),
                    onlineFriendNames = setOf("Aria Vance"),
                    nearbyContactSetIds = setOf("close_friends"),
                    onlineContactSetIds = setOf("close_friends"),
                    nearbyContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                    onlineContactSetMemberIds = mapOf("close_friends" to setOf("friend-1")),
                ),
            )
            delay(20L)
            assertEquals("Departing friends must not fire arrival triggers", countBeforeDeparture, fired.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `resetBaseline cancels pending triggers and prevents spurious firing on reactivation`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val nowMs = AtomicLong(500_000L)
        val friendRule = AutomationRule(
            id = "rule_friend_reactivate",
            name = "Friend Nearby",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.FRIEND_NEARBY,
            matchValue = "",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 5_000L,
        )
        val thermalRule = AutomationRule(
            id = "rule_thermal_reactivate",
            name = "Thermal Guard",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.THERMAL_THROTTLE,
            enabled = true,
            debounceMs = 150L,
            cooldownMs = 5_000L,
        )
        val fired = CopyOnWriteArrayList<String>()

        try {
            val engine = AutomationRuleEngine(
                runner = runner,
                policy = policy,
                scope = scope,
                rulesProvider = { listOf(friendRule, thermalRule) },
                routinesProvider = { BuiltInRoutines.ALL },
                onBeforeExecute = { rule, _, _ -> fired += rule.id },
                clockMs = { nowMs.get() },
            )

            // Establish initial baseline and start a pending debounced thermal trigger.
            engine.onContextChanged(AutomationContextSnapshot(thermalThrottlingActive = false))
            engine.onContextChanged(AutomationContextSnapshot(thermalThrottlingActive = true))
            delay(30L)

            // Reset baseline (simulating inactive->active or demand upgrade).
            engine.resetBaseline()
            delay(200L)
            assertTrue("Pending trigger must be cancelled by resetBaseline", fired.isEmpty())

            // Reactivation snapshot already has friend-1 nearby and thermal throttling active:
            // must establish a fresh baseline without spurious firing.
            engine.onContextChanged(
                AutomationContextSnapshot(
                    thermalThrottlingActive = true,
                    nearbyFriendIds = setOf("friend-1"),
                    nearbyFriendNames = setOf("Aria Vance"),
                ),
            )
            delay(200L)
            assertTrue("Reactivation baseline must not spuriously fire rules", fired.isEmpty())

            // Next real transition (friend-2 arrives) fires normally.
            nowMs.addAndGet(10_000L)
            engine.onContextChanged(
                AutomationContextSnapshot(
                    thermalThrottlingActive = true,
                    nearbyFriendIds = setOf("friend-1", "friend-2"),
                    nearbyFriendNames = setOf("Aria Vance", "Kai Sol"),
                ),
            )
            delay(40L)
            assertEquals(listOf(friendRule.id), fired.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun emitsTypedTriggerPayloadForAllEighteenTriggerTypes() = runBlocking {
        val bridge = RecordingBridge()
        val policy = McpPolicyController()
        val runner = QuickRoutineRunner(policy, bridge)
        val scope = CoroutineScope(SupervisorJob())

        data class TriggerCase(
            val rule: AutomationRule,
            val baseline: AutomationContextSnapshot,
            val next: AutomationContextSnapshot,
            val expected: AutomationTriggerPayload,
        )

        val scheduleWindow = AutomationScheduleWindow(
            startMinuteOfDay = 20 * 60,
            endMinuteOfDay = 2 * 60,
            daysOfWeek = setOf(5, 6),
        )

        val cases = listOf(
            TriggerCase(
                rule = AutomationRule(
                    id = "r_region",
                    name = "Region Rule",
                    routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
                    triggerType = AutomationTriggerType.REGION_ENTER,
                    matchValue = "Neon",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(regionName = "Home", regionHandle = 1L),
                next = AutomationContextSnapshot(regionName = "Neon District", regionHandle = 2L),
                expected = AutomationTriggerPayload.RegionEntered("Region Rule", "Neon District"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_parcel",
                    name = "Parcel Rule",
                    routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
                    triggerType = AutomationTriggerType.PARCEL_ENTER,
                    matchValue = "Stage",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(regionHandle = 1L, parcelLocalId = 1, parcelName = "Lobby"),
                next = AutomationContextSnapshot(regionHandle = 1L, parcelLocalId = 2, parcelName = "Stage Floor"),
                expected = AutomationTriggerPayload.ParcelEntered("Parcel Rule", "Stage Floor"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_maturity",
                    name = "Maturity Rule",
                    routineId = BuiltInRoutines.PRIVACY_SHIELD.id,
                    triggerType = AutomationTriggerType.REGION_MATURITY_ENTER,
                    matchValue = "ADULT",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(regionHandle = 1L, regionMaturity = RegionRatingKind.GENERAL),
                next = AutomationContextSnapshot(regionHandle = 2L, regionMaturity = RegionRatingKind.ADULT),
                expected = AutomationTriggerPayload.RegionMaturityEntered("Maturity Rule", RegionRatingKind.ADULT),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_crowd_high",
                    name = "Crowd High Rule",
                    routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
                    triggerType = AutomationTriggerType.CROWD_COUNT_HIGH,
                    matchValue = "20",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(nearbyAvatarCount = 5),
                next = AutomationContextSnapshot(nearbyAvatarCount = 25),
                expected = AutomationTriggerPayload.CrowdCountHigh("Crowd High Rule", 25),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_crowd_low",
                    name = "Crowd Low Rule",
                    routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                    triggerType = AutomationTriggerType.CROWD_COUNT_LOW,
                    matchValue = "5",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(nearbyAvatarCount = 12),
                next = AutomationContextSnapshot(nearbyAvatarCount = 1),
                expected = AutomationTriggerPayload.CrowdCountLow("Crowd Low Rule", 1),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_friend_nearby",
                    name = "Friend Nearby Rule",
                    routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
                    triggerType = AutomationTriggerType.FRIEND_NEARBY,
                    matchValue = "",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(),
                next = AutomationContextSnapshot(nearbyFriendIds = setOf("f-1")),
                expected = AutomationTriggerPayload.FriendNearby("Friend Nearby Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_friend_online",
                    name = "Friend Online Rule",
                    routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
                    triggerType = AutomationTriggerType.FRIEND_ONLINE,
                    matchValue = "",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(),
                next = AutomationContextSnapshot(onlineFriendIds = setOf("f-1")),
                expected = AutomationTriggerPayload.FriendOnline("Friend Online Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_schedule",
                    name = "Schedule Rule",
                    routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
                    triggerType = AutomationTriggerType.SCHEDULE_WINDOW_START,
                    matchValue = scheduleWindow.format(),
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(localMinuteOfDay = 19 * 60 + 55, localDayOfWeek = 5),
                next = AutomationContextSnapshot(localMinuteOfDay = 20 * 60 + 5, localDayOfWeek = 5),
                expected = AutomationTriggerPayload.ScheduleWindowStarted("Schedule Rule", scheduleWindow),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_battery",
                    name = "Battery Rule",
                    routineId = BuiltInRoutines.BATTERY_SAVER.id,
                    triggerType = AutomationTriggerType.BATTERY_SAVER,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(batterySaverActive = false),
                next = AutomationContextSnapshot(batterySaverActive = true),
                expected = AutomationTriggerPayload.BatterySaverActivated("Battery Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_thermal",
                    name = "Thermal Rule",
                    routineId = BuiltInRoutines.BATTERY_SAVER.id,
                    triggerType = AutomationTriggerType.THERMAL_THROTTLE,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(thermalThrottlingActive = false),
                next = AutomationContextSnapshot(thermalThrottlingActive = true),
                expected = AutomationTriggerPayload.ThermalThrottleActivated("Thermal Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_power_thermal",
                    name = "Power Thermal Rule",
                    routineId = BuiltInRoutines.BATTERY_SAVER.id,
                    triggerType = AutomationTriggerType.BATTERY_OR_THERMAL,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(),
                next = AutomationContextSnapshot(thermalThrottlingActive = true),
                expected = AutomationTriggerPayload.BatteryOrThermalActivated(
                    "Power Thermal Rule",
                    AutomationPowerCause.THERMAL_THROTTLE,
                ),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_power_battery",
                    name = "Power Battery Rule",
                    routineId = BuiltInRoutines.BATTERY_SAVER.id,
                    triggerType = AutomationTriggerType.BATTERY_OR_THERMAL,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(),
                next = AutomationContextSnapshot(batterySaverActive = true),
                expected = AutomationTriggerPayload.BatteryOrThermalActivated(
                    "Power Battery Rule",
                    AutomationPowerCause.BATTERY_SAVER,
                ),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_bg",
                    name = "Background Rule",
                    routineId = BuiltInRoutines.STEALTH_AWAY.id,
                    triggerType = AutomationTriggerType.APP_BACKGROUND,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(appInForeground = true),
                next = AutomationContextSnapshot(appInForeground = false),
                expected = AutomationTriggerPayload.AppBackgrounded("Background Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_bt_conn",
                    name = "BT Connected Rule",
                    routineId = BuiltInRoutines.COMMUTE_MODE.id,
                    triggerType = AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(bluetoothAudioConnected = false),
                next = AutomationContextSnapshot(
                    bluetoothAudioConnected = true,
                    bluetoothAudioDeviceLabel = "Studio Pods",
                ),
                expected = AutomationTriggerPayload.BluetoothAudioConnected("BT Connected Rule", "Studio Pods"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_bt_disc",
                    name = "BT Disconnected Rule",
                    routineId = BuiltInRoutines.STEALTH_AWAY.id,
                    triggerType = AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(bluetoothAudioConnected = true),
                next = AutomationContextSnapshot(bluetoothAudioConnected = false),
                expected = AutomationTriggerPayload.BluetoothAudioDisconnected("BT Disconnected Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_wifi",
                    name = "Wi-Fi Rule",
                    routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                    triggerType = AutomationTriggerType.NETWORK_WIFI,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(networkTransport = NetworkTransport.CELLULAR),
                next = AutomationContextSnapshot(networkTransport = NetworkTransport.WIFI),
                expected = AutomationTriggerPayload.NetworkWifiConnected("Wi-Fi Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_cell",
                    name = "Cellular Rule",
                    routineId = BuiltInRoutines.BATTERY_SAVER.id,
                    triggerType = AutomationTriggerType.NETWORK_CELLULAR,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(networkTransport = NetworkTransport.WIFI),
                next = AutomationContextSnapshot(networkTransport = NetworkTransport.CELLULAR),
                expected = AutomationTriggerPayload.NetworkCellularConnected("Cellular Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_car_conn",
                    name = "Car Connected Rule",
                    routineId = BuiltInRoutines.COMMUTE_MODE.id,
                    triggerType = AutomationTriggerType.CAR_MODE_CONNECTED,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(carModeActive = false),
                next = AutomationContextSnapshot(carModeActive = true),
                expected = AutomationTriggerPayload.CarModeConnected("Car Connected Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_car_disc",
                    name = "Car Disconnected Rule",
                    routineId = BuiltInRoutines.STEALTH_AWAY.id,
                    triggerType = AutomationTriggerType.CAR_MODE_DISCONNECTED,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(carModeActive = true),
                next = AutomationContextSnapshot(carModeActive = false),
                expected = AutomationTriggerPayload.CarModeDisconnected("Car Disconnected Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_bat_below",
                    name = "Battery Below Rule",
                    routineId = BuiltInRoutines.LOW_BATTERY_ENDURANCE.id,
                    triggerType = AutomationTriggerType.BATTERY_BELOW,
                    matchValue = "20",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(batteryPercent = 45, isCharging = false),
                next = AutomationContextSnapshot(batteryPercent = 18, isCharging = false),
                expected = AutomationTriggerPayload.BatteryBelow("Battery Below Rule", 18, 20),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_bat_at_least",
                    name = "Battery At Least Rule",
                    routineId = BuiltInRoutines.CHARGER_RESTORE.id,
                    triggerType = AutomationTriggerType.BATTERY_AT_LEAST,
                    matchValue = "80",
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(batteryPercent = 70, isCharging = true),
                next = AutomationContextSnapshot(batteryPercent = 82, isCharging = true),
                expected = AutomationTriggerPayload.BatteryAtLeast("Battery At Least Rule", 82, 80),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_charger_conn",
                    name = "Charger Connected Rule",
                    routineId = BuiltInRoutines.CHARGER_RESTORE.id,
                    triggerType = AutomationTriggerType.CHARGER_CONNECTED,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(isCharging = false),
                next = AutomationContextSnapshot(isCharging = true),
                expected = AutomationTriggerPayload.ChargerConnected("Charger Connected Rule"),
            ),
            TriggerCase(
                rule = AutomationRule(
                    id = "r_charger_disc",
                    name = "Charger Disconnected Rule",
                    routineId = BuiltInRoutines.LOW_BATTERY_ENDURANCE.id,
                    triggerType = AutomationTriggerType.CHARGER_DISCONNECTED,
                    enabled = true,
                    debounceMs = 0L,
                    cooldownMs = 5_000L,
                ),
                baseline = AutomationContextSnapshot(isCharging = true),
                next = AutomationContextSnapshot(isCharging = false),
                expected = AutomationTriggerPayload.ChargerDisconnected("Charger Disconnected Rule"),
            ),
        )

        val coveredTriggerTypes = HashSet<AutomationTriggerType>()
        try {
            for (case in cases) {
                val captured = CopyOnWriteArrayList<AutomationTriggerPayload>()
                val engine = AutomationRuleEngine(
                    runner = runner,
                    policy = policy,
                    scope = scope,
                    rulesProvider = { listOf(case.rule) },
                    routinesProvider = { BuiltInRoutines.ALL },
                    onBeforeExecute = { _, _, payload -> captured += payload },
                )
                engine.onContextChanged(case.baseline)
                engine.onContextChanged(case.next)
                assertEquals(
                    "Expected exactly one payload for ${case.rule.triggerType}",
                    listOf(case.expected),
                    captured.toList(),
                )
                assertEquals(case.rule.triggerType, captured[0].triggerType)
                assertTrue(captured[0].toDiagnosticSummary().contains(case.rule.name))
                val _ = coveredTriggerTypes.add(case.rule.triggerType)
                // Ensure runner finishes before next case so single-flight does not block it.
                runner.stop()
                delay(20L)
            }
            assertEquals(AutomationTriggerType.entries.toSet(), coveredTriggerTypes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `batteryBelow uses 3 percent hysteresis latch and fails closed on null battery`() = runBlocking {
        val bridge = RecordingBridge()
        val policy = McpPolicyController()
        val scope = CoroutineScope(SupervisorJob())
        val runner = QuickRoutineRunner(policy, bridge)
        val rule = AutomationRule(
            id = "r_bat_below_hyst",
            name = "Low Battery 20",
            routineId = BuiltInRoutines.LOW_BATTERY_ENDURANCE.id,
            triggerType = AutomationTriggerType.BATTERY_BELOW,
            matchValue = "20",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 0L,
        )
        var nowMs = 1_000L
        val fired = CopyOnWriteArrayList<AutomationTriggerPayload>()
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL },
            clockMs = { nowMs },
            onBeforeExecute = { _, _, payload -> fired += payload },
        )
        try {
            // Null batteryPercent fails closed and never triggers.
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = null))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = null))
            assertTrue(fired.isEmpty())

            // Baseline 25%, drop to 20% -> fires once.
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 25))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 20))
            assertEquals(listOf(AutomationTriggerPayload.BatteryBelow("Low Battery 20", 20, 20)), fired.toList())
            runner.stop()
            delay(20L)

            // Oscillating 22% -> 19% stays latched (re-arm requires >= 23%).
            nowMs += 10_000L
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 22))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 19))
            assertEquals(1, fired.size)

            // Rising to 23% re-arms latch; dropping back to 20% fires again.
            nowMs += 10_000L
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 23))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 20))
            assertEquals(2, fired.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `batteryAtLeast uses 3 percent hysteresis latch and clamps threshold to 5 through 95`() = runBlocking {
        assertEquals(5, AutomationBatteryThreshold.parseThreshold("1", 20))
        assertEquals(95, AutomationBatteryThreshold.parseThreshold("99", 80))
        assertEquals(20, AutomationBatteryThreshold.parseThreshold("invalid", 20))

        val bridge = RecordingBridge()
        val policy = McpPolicyController()
        val scope = CoroutineScope(SupervisorJob())
        val runner = QuickRoutineRunner(policy, bridge)
        val rule = AutomationRule(
            id = "r_bat_high_hyst",
            name = "Charged 80",
            routineId = BuiltInRoutines.CHARGER_RESTORE.id,
            triggerType = AutomationTriggerType.BATTERY_AT_LEAST,
            matchValue = "80",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 0L,
        )
        var nowMs = 1_000L
        val fired = CopyOnWriteArrayList<AutomationTriggerPayload>()
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL },
            clockMs = { nowMs },
            onBeforeExecute = { _, _, payload -> fired += payload },
        )
        try {
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 75, isCharging = true))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 80, isCharging = true))
            assertEquals(listOf(AutomationTriggerPayload.BatteryAtLeast("Charged 80", 80, 80)), fired.toList())
            runner.stop()
            delay(20L)

            // Dropping to 78% and returning to 81% does not re-fire (re-arm requires <= 77%).
            nowMs += 10_000L
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 78, isCharging = true))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 81, isCharging = true))
            assertEquals(1, fired.size)

            // Dropping to 77% re-arms; reaching 80% fires again.
            nowMs += 10_000L
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 77, isCharging = true))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 80, isCharging = true))
            assertEquals(2, fired.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `battery and charging guard conditions gate execution and default starter endurance rules are disabled`() = runBlocking {
        assertFalse(DefaultAutomationRules.LOW_BATTERY_ENDURANCE.enabled)
        assertFalse(DefaultAutomationRules.CRITICAL_3D_PAUSE.enabled)
        assertFalse(DefaultAutomationRules.CHARGER_RESTORE.enabled)

        val bridge = RecordingBridge()
        val policy = McpPolicyController()
        val scope = CoroutineScope(SupervisorJob())
        val runner = QuickRoutineRunner(policy, bridge)
        val rule = AutomationRule(
            id = "r_guarded_low_bat",
            name = "Low Battery On Battery Only",
            routineId = BuiltInRoutines.LOW_BATTERY_ENDURANCE.id,
            triggerType = AutomationTriggerType.BATTERY_BELOW,
            matchValue = "20",
            conditions = listOf(
                AutomationCondition(AutomationConditionType.ON_BATTERY),
            ),
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 0L,
        )
        val fired = CopyOnWriteArrayList<AutomationTriggerPayload>()
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = scope,
            rulesProvider = { listOf(rule) },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { _, _, payload -> fired += payload },
        )
        try {
            // While plugged in, dropping from 25% to 18% is blocked by ON_BATTERY guard.
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 25, isCharging = true))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 18, isCharging = true))
            assertTrue(fired.isEmpty())

            // Re-arm above 23%, then unplug and drop to 18% -> fires.
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 25, isCharging = false))
            engine.onContextChanged(AutomationContextSnapshot(batteryPercent = 18, isCharging = false))
            assertEquals(1, fired.size)
        } finally {
            scope.cancel()
        }
    }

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
