package app.linkpoint.viewer

import app.linkpoint.core.mcp.AutomationCondition
import app.linkpoint.core.mcp.AutomationConditionType
import app.linkpoint.core.mcp.AutomationContextSnapshot
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationRuleEngine
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.world.DevicePowerState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ViewerHostAutomationSnapshotTest {

    @Test
    fun `buildAutomationContextSnapshot maps maturity, crowd, friends, contact sets, and local clock`() {
        val vipId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val onlineFriendId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val strangerId = UUID.fromString("33333333-3333-3333-3333-333333333333")

        val friends = listOf(
            Friend(id = vipId, name = "Aria Vance", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(id = onlineFriendId, name = "Kai Sol", online = true, rightsGiven = 0, rightsHas = 0),
        )
        val nearby = listOf(
            NearbyAvatar(id = vipId, name = "Aria Vance", x = 128, y = 128, z = 25, distance = 8.0),
            NearbyAvatar(id = strangerId, name = "Visitor", x = 140, y = 128, z = 25, distance = 15.0),
        )
        val contactSets = ContactSetState(
            sets = listOf(
                ContactSet(
                    id = "close_friends",
                    name = "Close Friends",
                    memberIds = listOf(vipId.toString()),
                ),
                ContactSet(
                    id = "builders",
                    name = "Builders",
                    memberIds = listOf(onlineFriendId.toString()),
                ),
            ),
        )

        val snapshot = buildAutomationContextSnapshot(
            regionName = "Neon Club",
            regionHandle = 42L,
            regionAccess = 42, // Adult
            parcelLocalId = 7,
            parcelName = "Main Floor",
            appInForeground = true,
            gridScope = "agni",
            nearbyAvatars = nearby,
            friends = friends,
            contactSetState = contactSets,
            localMinuteOfDay = 21 * 60 + 30,
            localDayOfWeek = 5,
        )

        assertEquals(RegionRatingKind.ADULT, snapshot.regionMaturity)
        assertEquals(2, snapshot.nearbyAvatarCount)
        assertEquals(setOf(vipId.toString()), snapshot.nearbyFriendIds)
        assertEquals(setOf("Aria Vance"), snapshot.nearbyFriendNames)
        assertEquals(setOf(vipId.toString(), onlineFriendId.toString()), snapshot.onlineFriendIds)
        assertEquals(setOf("Aria Vance", "Kai Sol"), snapshot.onlineFriendNames)
        assertEquals(setOf("close_friends"), snapshot.nearbyContactSetIds)
        assertEquals(setOf("close_friends", "builders"), snapshot.onlineContactSetIds)
        assertEquals(
            mapOf("close_friends" to setOf(vipId.toString())),
            snapshot.nearbyContactSetMemberIds,
        )
        assertEquals(
            mapOf(
                "close_friends" to setOf(vipId.toString()),
                "builders" to setOf(onlineFriendId.toString()),
            ),
            snapshot.onlineContactSetMemberIds,
        )
        assertEquals(21 * 60 + 30, snapshot.localMinuteOfDay)
        assertEquals(5, snapshot.localDayOfWeek)
    }

    @Test
    fun `buildAutomationContextSnapshot defaults to UNKNOWN maturity and empty social sets`() {
        val snapshot = buildAutomationContextSnapshot(regionName = "Home", regionHandle = 1L)
        assertEquals(RegionRatingKind.UNKNOWN, snapshot.regionMaturity)
        assertEquals(0, snapshot.nearbyAvatarCount)
        assertEquals(100, snapshot.batteryPercent)
        assertFalse(snapshot.isCharging)
        assertTrue(snapshot.nearbyFriendIds.isEmpty())
        assertTrue(snapshot.onlineFriendIds.isEmpty())
        assertTrue(snapshot.nearbyContactSetIds.isEmpty())
        assertTrue(snapshot.onlineContactSetIds.isEmpty())
        assertTrue(snapshot.nearbyContactSetMemberIds.isEmpty())
        assertTrue(snapshot.onlineContactSetMemberIds.isEmpty())
    }

    @Test
    fun `buildAutomationContextSnapshot forwards batteryPercent and isCharging from DevicePowerState`() {
        val snapshot = buildAutomationContextSnapshot(
            regionName = "Home",
            regionHandle = 1L,
            powerState = DevicePowerState(
                batteryPercent = 18,
                isCharging = false,
                osPowerSaveMode = true,
            ),
        )
        assertEquals(18, snapshot.batteryPercent)
        assertFalse(snapshot.isCharging)
        assertTrue(snapshot.batterySaverActive)

        val chargingSnapshot = buildAutomationContextSnapshot(
            regionName = "Home",
            regionHandle = 1L,
            powerState = DevicePowerState(
                batteryPercent = 82,
                isCharging = true,
                osPowerSaveMode = false,
            ),
        )
        assertEquals(82, chargingSnapshot.batteryPercent)
        assertTrue(chargingSnapshot.isCharging)
        assertFalse(chargingSnapshot.batterySaverActive)
    }

    @Test
    fun `deriveAutomationDemand gates on enabled rules, kill switch, social, and schedule`() {
        // Default starter rules are all disabled -> inactive.
        assertEquals(
            AutomationDemand.INACTIVE,
            deriveAutomationDemand(DefaultAutomationRules.STARTER_RULES, killSwitchEngaged = false),
        )

        val thermalRule = DefaultAutomationRules.THERMAL_BATTERY_GUARD.copy(enabled = true)
        assertEquals(
            AutomationDemand(active = true, needsClock = false, needsSocial = false),
            deriveAutomationDemand(listOf(thermalRule), killSwitchEngaged = false),
        )

        // Kill switch forces INACTIVE even when rules are enabled.
        assertEquals(
            AutomationDemand.INACTIVE,
            deriveAutomationDemand(listOf(thermalRule), killSwitchEngaged = true),
        )

        // Condition-only social and schedule demands are detected.
        val guardedDeviceRule = thermalRule.copy(
            conditions = listOf(
                AutomationCondition(type = AutomationConditionType.FRIEND_NEARBY, matchValue = ""),
                AutomationCondition(type = AutomationConditionType.LOCAL_SCHEDULE, matchValue = "20:00-23:00"),
            ),
        )
        assertEquals(
            AutomationDemand(active = true, needsClock = true, needsSocial = true),
            deriveAutomationDemand(listOf(guardedDeviceRule), killSwitchEngaged = false),
        )

        val friendRule = AutomationRule(
            id = "friend_rule",
            name = "Friend Nearby",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.FRIEND_NEARBY,
            enabled = true,
        )
        assertEquals(
            AutomationDemand(active = true, needsClock = false, needsSocial = true),
            deriveAutomationDemand(listOf(friendRule), killSwitchEngaged = false),
        )

        val scheduleRule = AutomationRule(
            id = "schedule_rule",
            name = "Night Schedule",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.SCHEDULE_WINDOW_START,
            matchValue = "22:00-06:00",
            enabled = true,
        )
        assertEquals(
            AutomationDemand(active = true, needsClock = true, needsSocial = false),
            deriveAutomationDemand(listOf(scheduleRule), killSwitchEngaged = false),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `buildAutomationContextFlow performs zero snapshots and zero clock wakeups when inactive or kill switch engaged`() = runTest {
        val rulesFlow = MutableStateFlow(DefaultAutomationRules.STARTER_RULES)
        val killSwitchFlow = MutableStateFlow(false)
        val sessionInputsFlow = MutableStateFlow(AutomationSessionInputs(gridScope = "agni"))
        val deviceInputsFlow = MutableStateFlow(AutomationDeviceInputs())
        val carModeFlow = MutableStateFlow(false)
        val nearbyFlow = MutableStateFlow<List<NearbyAvatar>>(emptyList())
        val friendsFlow = MutableStateFlow<List<Friend>>(emptyList())
        val contactSetsFlow = MutableStateFlow(ContactSetState.EMPTY)

        val clockWakeups = AtomicInteger(0)
        val localClockFlow = flow<Pair<Int?, Int?>> {
            while (true) {
                val _ = clockWakeups.incrementAndGet()
                emit(12 * 60 to 1)
                delay(60_000L)
            }
        }
        val snapshotCalls = AtomicInteger(0)
        val baselineResets = AtomicInteger(0)

        val collected = mutableListOf<AutomationContextSnapshot>()
        val job = backgroundScope.launch {
            buildAutomationContextFlow(
                rulesFlow = rulesFlow,
                killSwitchFlow = killSwitchFlow,
                sessionInputsFlow = sessionInputsFlow,
                deviceInputsFlow = deviceInputsFlow,
                carModeActiveFlow = carModeFlow,
                nearbyFlow = nearbyFlow,
                friendsFlow = friendsFlow,
                contactSetStateFlow = contactSetsFlow,
                localClockFlow = localClockFlow,
                onBaselineReset = { val _ = baselineResets.incrementAndGet() },
                snapshotBuilder = { sessionInputs, deviceInputs, carModeActive, socialInputs, clockPair ->
                    val _ = snapshotCalls.incrementAndGet()
                    buildAutomationContextSnapshot(
                        regionName = sessionInputs.region?.name,
                        regionHandle = sessionInputs.region?.handle,
                        regionAccess = sessionInputs.region?.access,
                        parcelLocalId = sessionInputs.parcel?.localId,
                        parcelName = sessionInputs.parcel?.name,
                        powerState = sessionInputs.powerState,
                        appInForeground = sessionInputs.appInForeground,
                        gridScope = sessionInputs.gridScope,
                        bluetoothAudioConnected = deviceInputs.bluetoothAudioConnected,
                        bluetoothAudioDeviceLabel = deviceInputs.bluetoothAudioDeviceLabel,
                        networkTransport = deviceInputs.networkTransport,
                        carModeActive = carModeActive,
                        nearbyAvatars = socialInputs.nearbyAvatars,
                        friends = socialInputs.friends,
                        contactSetState = socialInputs.contactSetState,
                        localMinuteOfDay = clockPair.first,
                        localDayOfWeek = clockPair.second,
                    )
                },
            ).collect { collected += it }
        }

        runCurrent()
        // Churn nearby avatars and advance virtual time by 5 minutes while all rules are disabled.
        val avatarId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        nearbyFlow.value = listOf(NearbyAvatar(avatarId, "Visitor", 128, 128, 25, 5.0))
        advanceTimeBy(300_000L)
        runCurrent()

        assertEquals(0, snapshotCalls.get())
        assertEquals(0, clockWakeups.get())
        assertTrue(collected.isEmpty())

        // Enable a schedule rule with kill switch engaged -> still zero work.
        killSwitchFlow.value = true
        rulesFlow.value = listOf(
            AutomationRule(
                id = "sched",
                name = "Night",
                routineId = BuiltInRoutines.BATTERY_SAVER.id,
                triggerType = AutomationTriggerType.SCHEDULE_WINDOW_START,
                matchValue = "12:00-13:00",
                enabled = true,
            ),
        )
        advanceTimeBy(180_000L)
        runCurrent()
        assertEquals(0, snapshotCalls.get())
        assertEquals(0, clockWakeups.get())
        assertTrue(collected.isEmpty())

        job.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `buildAutomationContextFlow skips nearby and clock for THERMAL_BATTERY_GUARD and resets baseline on social or schedule activation`() = runTest {
        val thermalRule = DefaultAutomationRules.THERMAL_BATTERY_GUARD.copy(enabled = true, debounceMs = 0L)
        val friendId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val friend2Id = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val friendRule = AutomationRule(
            id = "friend_nearby",
            name = "Friend Nearby",
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            triggerType = AutomationTriggerType.FRIEND_NEARBY,
            matchValue = "",
            enabled = true,
            debounceMs = 0L,
            cooldownMs = 5_000L,
        )

        val rulesFlow = MutableStateFlow(listOf(thermalRule))
        val killSwitchFlow = MutableStateFlow(false)
        val sessionInputsFlow = MutableStateFlow(AutomationSessionInputs(gridScope = "agni"))
        val deviceInputsFlow = MutableStateFlow(AutomationDeviceInputs())
        val carModeFlow = MutableStateFlow(false)
        val nearbyFlow = MutableStateFlow(
            listOf(NearbyAvatar(friendId, "Aria", 128, 128, 25, 4.0)),
        )
        val friendsFlow = MutableStateFlow(
            listOf(
                Friend(id = friendId, name = "Aria", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = friend2Id, name = "Kai", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )
        val contactSetsFlow = MutableStateFlow(ContactSetState.EMPTY)
        val clockWakeups = AtomicInteger(0)
        val localClockFlow = flow<Pair<Int?, Int?>> {
            while (true) {
                val _ = clockWakeups.incrementAndGet()
                emit(21 * 60 to 5)
                delay(60_000L)
            }
        }

        val policy = McpPolicyController()
        val bridge = object : McpSessionBridge {
            override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult = McpExecutionResult(text = "{\"ok\":true}")
            override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{}")
            override fun onKillSwitchTriggered() = Unit
        }
        val runner = QuickRoutineRunner(policy = policy, bridge = bridge)
        val firedRules = mutableListOf<String>()
        val engine = AutomationRuleEngine(
            runner = runner,
            policy = policy,
            scope = backgroundScope,
            rulesProvider = { rulesFlow.value },
            routinesProvider = { BuiltInRoutines.ALL },
            onBeforeExecute = { rule, _, _ -> firedRules += rule.id },
        )

        val snapshotCalls = AtomicInteger(0)
        val job = backgroundScope.launch {
            buildAutomationContextFlow(
                rulesFlow = rulesFlow,
                killSwitchFlow = killSwitchFlow,
                sessionInputsFlow = sessionInputsFlow,
                deviceInputsFlow = deviceInputsFlow,
                carModeActiveFlow = carModeFlow,
                nearbyFlow = nearbyFlow,
                friendsFlow = friendsFlow,
                contactSetStateFlow = contactSetsFlow,
                localClockFlow = localClockFlow,
                onBaselineReset = { engine.resetBaseline() },
                snapshotBuilder = { sessionInputs, deviceInputs, carModeActive, socialInputs, clockPair ->
                    val _ = snapshotCalls.incrementAndGet()
                    buildAutomationContextSnapshot(
                        regionName = sessionInputs.region?.name,
                        regionHandle = sessionInputs.region?.handle,
                        regionAccess = sessionInputs.region?.access,
                        parcelLocalId = sessionInputs.parcel?.localId,
                        parcelName = sessionInputs.parcel?.name,
                        powerState = sessionInputs.powerState,
                        appInForeground = sessionInputs.appInForeground,
                        gridScope = sessionInputs.gridScope,
                        bluetoothAudioConnected = deviceInputs.bluetoothAudioConnected,
                        bluetoothAudioDeviceLabel = deviceInputs.bluetoothAudioDeviceLabel,
                        networkTransport = deviceInputs.networkTransport,
                        carModeActive = carModeActive,
                        nearbyAvatars = socialInputs.nearbyAvatars,
                        friends = socialInputs.friends,
                        contactSetState = socialInputs.contactSetState,
                        localMinuteOfDay = clockPair.first,
                        localDayOfWeek = clockPair.second,
                    )
                },
            ).collect { snapshot ->
                engine.onContextChanged(snapshot)
            }
        }

        runCurrent()
        val callsAfterBaseline = snapshotCalls.get()
        assertEquals(1, callsAfterBaseline)
        assertEquals(0, clockWakeups.get())
        assertTrue(firedRules.isEmpty())

        // Nearby updates do NOT trigger buildAutomationContextSnapshot while only THERMAL_BATTERY_GUARD is enabled.
        nearbyFlow.value = listOf(NearbyAvatar(friendId, "Aria", 130, 128, 25, 6.0))
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(callsAfterBaseline, snapshotCalls.get())
        assertEquals(0, clockWakeups.get())

        // Battery saver transition still fires THERMAL_BATTERY_GUARD normally.
        sessionInputsFlow.value = AutomationSessionInputs(
            gridScope = "agni",
            powerState = DevicePowerState(osPowerSaveMode = true),
        )
        runCurrent()
        assertEquals(listOf(thermalRule.id), firedRules)

        // Enabling FRIEND_NEARBY mid-session while Aria is already nearby resets baseline without spurious firing.
        rulesFlow.value = listOf(thermalRule, friendRule)
        runCurrent()
        assertEquals(listOf(thermalRule.id), firedRules)
        assertFalse(clockWakeups.get() > 0)

        // Next real social transition (Kai arrives nearby) fires FRIEND_NEARBY.
        nearbyFlow.value = listOf(
            NearbyAvatar(friendId, "Aria", 130, 128, 25, 6.0),
            NearbyAvatar(friend2Id, "Kai", 131, 128, 25, 7.0),
        )
        runCurrent()
        assertEquals(listOf(thermalRule.id, friendRule.id), firedRules)

        job.cancel()
    }
}
