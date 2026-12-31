package app.linkpoint.viewer

import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.viewer.calendar.EventReadyKit
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class EventReadyKitCoordinatorTest {

    private fun sampleReminder(
        readyKit: EventReadyKit?,
        regionName: String = "Blue Note Isle",
        slurl: String = "secondlife://Blue%20Note%20Isle/128/128/25",
        gridScope: String = "agni",
    ): ScheduledEventReminder = ScheduledEventReminder(
        id = "evt_jazz_1",
        title = "Midnight Jazz at Blue Note",
        regionName = regionName,
        localX = 128,
        localY = 128,
        localZ = 25,
        slurl = slurl,
        startTimeUtcMs = 1_900_000_000_000L,
        endTimeUtcMs = 1_900_003_600_000L,
        leadTimeMinutes = 15,
        triggerAtUtcMs = 1_899_999_100_000L,
        gridScope = gridScope,
        readyKit = readyKit,
    )

    private fun defaultNormalizeScope(raw: String): String = raw.trim().lowercase(Locale.US)

    private fun region(name: String): RegionInfo = RegionInfo(
        name = name,
        access = 13,
        handle = name.hashCode().toLong(),
    )

    @Test
    fun launchesEquipLookCrowdCheckAndArrivalGatedInvitesInOrder() = runTest {
        val outfitId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val onlineFriend = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val offlineFriend = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val preset = SavedLookPreset(
            id = "warm-stage",
            name = "Warm Stage Glow",
            settings = CinematicLookSettings.DEFAULT,
        )
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Home Region"))
        val events = mutableListOf<String>()
        var capturedOfflineTargets: List<Pair<UUID, String>> = emptyList()
        var capturedSendOffline = false
        var capturedOrigin: PreTeleportOrigin? = null
        var capturedAwaitSync: Boolean? = null

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { true },
            currentGridScope = { "agni" },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { folderId, awaitSync ->
                capturedAwaitSync = awaitSync
                events += "equip:$folderId"
                launch {}
            },
            findLookPreset = { id -> if (id == preset.id) preset else null },
            applyLookPreset = { applied -> events += "look:${applied.id}" },
            requestTeleport = { req ->
                capturedOrigin = req.origin
                events += "crowd:${req.regionName}"
                launch { req.executeTeleport() }
            },
            executeTeleport = { regionName, _, _, _ ->
                events += "teleport:$regionName"
            },
            resolveInviteTargets = {
                listOf(onlineFriend to "Alice") to listOf(offlineFriend to "Bob")
            },
            startTeleportRally = { _, online, offline, _, sendOffline ->
                capturedOfflineTargets = offline
                capturedSendOffline = sendOffline
                events += "rally:${online.size}:${offline.size}"
            },
            postNotice = { events += "notice:$it" },
            formatMissingOutfitNotice = { "missing outfit $it" },
            formatMissingLookPresetNotice = { "missing look $it" },
            formatInviteMessage = { "Join me at $it" },
            navigateToWorld = { events += "nav:world" },
            arrivalTimeoutMs = 5_000L,
        )

        val reminder = sampleReminder(
            readyKit = EventReadyKit(
                outfitFolderId = outfitId.toString(),
                outfitLabel = "Velvet Evening",
                lookPresetId = preset.id,
                lookPresetName = preset.name,
                inviteFriendIds = listOf(onlineFriend.toString(), offlineFriend.toString()),
                sendOfflineSlurl = true,
            ),
        )

        val job = coordinator.launch(reminder)
        advanceTimeBy(500L)

        // Before arrival at "Blue Note Isle", rally must NOT have fired!
        assertEquals(false, capturedAwaitSync)
        assertEquals(PreTeleportOrigin.EVENT_READY_KIT, capturedOrigin)
        assertFalse("Lures must never be sent before region arrival", events.any { it.startsWith("rally:") })

        // Simulate arrival in the target region.
        regionFlow.value = region("Blue Note Isle")
        advanceUntilIdle()

        assertTrue(job?.isCompleted == true)
        assertEquals(
            listOf(
                "equip:$outfitId",
                "look:warm-stage",
                "nav:world",
                "crowd:Blue Note Isle",
                "teleport:Blue Note Isle",
                "rally:1:1",
            ),
            events,
        )
        assertEquals(listOf(offlineFriend to "Bob"), capturedOfflineTargets)
        assertTrue(capturedSendOffline)
    }

    @Test
    fun coldStartQueuesKitAndWaitsForWearablesSyncOnConnect() = runTest {
        val outfitId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        var connected = false
        var capturedAwaitSync: Boolean? = null
        val equipGate = CompletableDeferred<Unit>()
        var lookApplied = false

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { connected },
            currentGridScope = { "agni" },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { _, awaitSync ->
                capturedAwaitSync = awaitSync
                launch { equipGate.await() }
            },
            findLookPreset = { SavedLookPreset(it, "Stage", CinematicLookSettings.DEFAULT) },
            applyLookPreset = { lookApplied = true },
            requestTeleport = { req -> launch { req.executeTeleport() } },
            executeTeleport = { _, _, _, _ -> },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )

        val reminder = sampleReminder(
            readyKit = EventReadyKit(
                outfitFolderId = outfitId.toString(),
                outfitLabel = "Velvet Evening",
                lookPresetId = "stage",
                lookPresetName = "Stage",
            ),
        )

        // Launch while disconnected -> queued, not executed yet.
        val coldJob = coordinator.launch(reminder)
        assertEquals(null, coldJob)
        assertTrue(coordinator.hasQueuedLaunch)
        assertFalse(lookApplied)

        // Login finishes -> onConnected flushes with awaitWearablesSync = true.
        connected = true
        val connectedJob = coordinator.onConnected()
        advanceTimeBy(100L)
        assertEquals(true, capturedAwaitSync)
        assertFalse("Look preset should wait for outfit equip job", lookApplied)

        equipGate.complete(Unit)
        advanceUntilIdle()
        assertTrue(connectedJob?.isCompleted == true)
        assertTrue(lookApplied)
        assertFalse(coordinator.hasQueuedLaunch)
    }

    @Test
    fun neverSendsLuresWhenArrivalTimesOutOrTeleportIsCanceled() = runTest {
        val friendId = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Departure Region"))
        var rallyCalls = 0

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { true },
            currentGridScope = { "agni" },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { _, _ -> launch {} },
            findLookPreset = { null },
            applyLookPreset = {},
            // Simulate user dismissing crowd readiness prompt (executeTeleport never runs).
            requestTeleport = { _ -> },
            executeTeleport = { _, _, _, _ -> },
            resolveInviteTargets = { listOf(friendId to "Alice") to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> rallyCalls++ },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
            arrivalTimeoutMs = 1_000L,
        )

        val reminder = sampleReminder(
            readyKit = EventReadyKit(
                inviteFriendIds = listOf(friendId.toString()),
                sendOfflineSlurl = false,
            ),
        )

        val job: Job? = coordinator.launch(reminder)
        advanceTimeBy(2_000L)
        advanceUntilIdle()

        assertTrue(job?.isCompleted == true)
        assertEquals(0, rallyCalls)
    }

    @Test
    fun offlineSlurlOptOutSuppressesOfflineTargets() = runTest {
        val onlineFriend = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val offlineFriend = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        var capturedOnline: List<Pair<UUID, String>> = emptyList()
        var capturedOffline: List<Pair<UUID, String>> = emptyList()
        var capturedSendOffline = true

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { true },
            currentGridScope = { "agni" },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { _, _ -> launch {} },
            findLookPreset = { null },
            applyLookPreset = {},
            requestTeleport = { req -> launch { req.executeTeleport() } },
            executeTeleport = { _, _, _, _ -> },
            resolveInviteTargets = {
                listOf(onlineFriend to "Alice") to listOf(offlineFriend to "Bob")
            },
            startTeleportRally = { _, online, offline, _, sendOffline ->
                capturedOnline = online
                capturedOffline = offline
                capturedSendOffline = sendOffline
            },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )

        val reminder = sampleReminder(
            readyKit = EventReadyKit(
                inviteFriendIds = listOf(onlineFriend.toString(), offlineFriend.toString()),
                sendOfflineSlurl = false,
            ),
        )

        val _ = coordinator.launch(reminder)
        advanceUntilIdle()

        assertEquals(listOf(onlineFriend to "Alice"), capturedOnline)
        assertTrue(capturedOffline.isEmpty())
        assertFalse(capturedSendOffline)
    }

    @Test
    fun missingOutfitAndDeletedLookPresetPostNoticesAndContinueTeleport() = runTest {
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        val notices = mutableListOf<String>()
        var teleportedTo: String? = null

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { true },
            currentGridScope = { "agni" },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { _, _ -> launch {} },
            findLookPreset = { null },
            applyLookPreset = {},
            requestTeleport = { req -> launch { req.executeTeleport() } },
            executeTeleport = { regionName, _, _, _ -> teleportedTo = regionName },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> },
            postNotice = { notices += it },
            formatMissingOutfitNotice = { "Outfit missing: $it" },
            formatMissingLookPresetNotice = { "Look missing: $it" },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )

        val reminder = sampleReminder(
            readyKit = EventReadyKit(
                outfitFolderId = "not-a-valid-uuid",
                outfitLabel = "Deleted Suit",
                lookPresetId = "deleted-preset",
                lookPresetName = "Old Noir",
            ),
        )

        val _ = coordinator.launch(reminder)
        advanceUntilIdle()

        assertEquals(
            listOf("Outfit missing: Deleted Suit", "Look missing: Old Noir"),
            notices,
        )
        assertEquals("Blue Note Isle", teleportedTo)
    }

    @Test
    fun onConnectedRejectsQueuedKitWhenGridScopeMismatches() = runTest {
        val outfitId = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val friendId = UUID.fromString("99999999-9999-9999-9999-999999999999")
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        var connected = false
        var activeScope = "agni"
        var outfitEquipped = false
        var lookApplied = false
        var teleportRequested = false
        var rallyStarted = false

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { connected },
            currentGridScope = { activeScope },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { _, _ ->
                outfitEquipped = true
                launch {}
            },
            findLookPreset = { SavedLookPreset(it, "Stage", CinematicLookSettings.DEFAULT) },
            applyLookPreset = { lookApplied = true },
            requestTeleport = { teleportRequested = true },
            executeTeleport = { _, _, _, _ -> },
            resolveInviteTargets = { listOf(friendId to "Alice") to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> rallyStarted = true },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )

        val reminder = sampleReminder(
            gridScope = "agni",
            readyKit = EventReadyKit(
                outfitFolderId = outfitId.toString(),
                lookPresetId = "stage",
                inviteFriendIds = listOf(friendId.toString()),
                sendOfflineSlurl = true,
            ),
        )

        assertNull(coordinator.launch(reminder))
        assertTrue(coordinator.hasQueuedLaunch)

        // User connects to a different grid before onConnected fires.
        activeScope = "osgrid"
        connected = true
        val job = coordinator.onConnected()
        advanceUntilIdle()

        assertNull(job)
        assertFalse(coordinator.hasQueuedLaunch)
        assertFalse(outfitEquipped)
        assertFalse(lookApplied)
        assertFalse(teleportRequested)
        assertFalse(rallyStarted)
    }

    @Test
    fun onConnectedRunsQueuedKitWhenNormalizedGridScopeMatches() = runTest {
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        var connected = false
        var activeScope = "  CUSTOM_ALIAS  "
        var teleportedTo: String? = null
        val aliasMap = mapOf("custom_alias" to "custom_grid_1234", "custom_grid_1234" to "custom_grid_1234")

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { connected },
            currentGridScope = { activeScope },
            normalizeGridScope = { raw ->
                val clean = raw.trim().lowercase(Locale.US)
                aliasMap[clean] ?: clean
            },
            currentRegionFlow = regionFlow,
            equipOutfit = { _, _ -> launch {} },
            findLookPreset = { null },
            applyLookPreset = {},
            requestTeleport = { req -> launch { req.executeTeleport() } },
            executeTeleport = { regionName, _, _, _ -> teleportedTo = regionName },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )

        val reminder = sampleReminder(
            gridScope = "custom_grid_1234",
            readyKit = EventReadyKit(lookPresetId = "stage"),
        )

        assertNull(coordinator.launch(reminder))
        assertTrue(coordinator.hasQueuedLaunch)

        connected = true
        val job = coordinator.onConnected()
        advanceUntilIdle()

        assertTrue(job?.isCompleted == true)
        assertEquals("Blue Note Isle", teleportedTo)
        assertFalse(coordinator.hasQueuedLaunch)
    }

    @Test
    fun onConnectedRunsLegacyReminderWithBlankGridScope() = runTest {
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        var connected = false
        var teleportedTo: String? = null

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { connected },
            currentGridScope = { "osgrid" },
            // Simulate Prefs.resolveGridScope("") returning "agni" when invoked on blank input.
            normalizeGridScope = { raw -> raw.trim().lowercase(Locale.US).ifEmpty { "agni" } },
            currentRegionFlow = regionFlow,
            equipOutfit = { _, _ -> launch {} },
            findLookPreset = { null },
            applyLookPreset = {},
            requestTeleport = { req -> launch { req.executeTeleport() } },
            executeTeleport = { regionName, _, _, _ -> teleportedTo = regionName },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )

        val legacyReminder = sampleReminder(
            gridScope = "",
            readyKit = EventReadyKit(lookPresetId = "stage"),
        )

        assertNull(coordinator.launch(legacyReminder))
        assertTrue(coordinator.hasQueuedLaunch)

        connected = true
        val job = coordinator.onConnected()
        advanceUntilIdle()

        assertTrue(job?.isCompleted == true)
        assertEquals("Blue Note Isle", teleportedTo)
    }

    @Test
    fun explicitCrossGridOverrideRunsOnConfirmedGridAndRejectsThirdGrid() = runTest {
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        var connected = false
        var activeScope = "osgrid"
        var teleportedTo: String? = null

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { connected },
            currentGridScope = { activeScope },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { _, _ -> launch {} },
            findLookPreset = { null },
            applyLookPreset = {},
            requestTeleport = { req -> launch { req.executeTeleport() } },
            executeTeleport = { regionName, _, _, _ -> teleportedTo = regionName },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )

        val reminder = sampleReminder(
            gridScope = "agni",
            readyKit = EventReadyKit(lookPresetId = "stage"),
        )

        // Confirmed cross-grid launch targeting osgrid succeeds when connecting to osgrid.
        assertNull(coordinator.launch(reminder, expectedGridScope = "osgrid"))
        connected = true
        val confirmedJob = coordinator.onConnected()
        advanceUntilIdle()
        assertTrue(confirmedJob?.isCompleted == true)
        assertEquals("Blue Note Isle", teleportedTo)

        // Re-queue confirmed for osgrid while disconnected, then connect to a third grid (aditi).
        connected = false
        teleportedTo = null
        assertNull(coordinator.launch(reminder, expectedGridScope = "osgrid"))
        activeScope = "aditi"
        connected = true
        val thirdGridJob = coordinator.onConnected()
        advanceUntilIdle()
        assertNull(thirdGridJob)
        assertNull(teleportedTo)
        assertFalse(coordinator.hasQueuedLaunch)
    }

    @Test
    fun cancelQueuedForGridScopesClearsOnlyMatchingQueuedLaunch() = runTest {
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        val aliasMap = mapOf("my-custom" to "custom_hash_1", "custom_hash_1" to "custom_hash_1")
        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { false },
            currentGridScope = { "custom_hash_1" },
            normalizeGridScope = { raw ->
                val clean = raw.trim().lowercase(Locale.US)
                aliasMap[clean] ?: clean
            },
            currentRegionFlow = regionFlow,
            equipOutfit = { _, _ -> launch {} },
            findLookPreset = { null },
            applyLookPreset = {},
            requestTeleport = {},
            executeTeleport = { _, _, _, _ -> },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )

        val customReminder = sampleReminder(
            gridScope = "custom_hash_1",
            readyKit = EventReadyKit(lookPresetId = "stage"),
        )
        assertNull(coordinator.launch(customReminder))
        assertTrue(coordinator.hasQueuedLaunch)

        // Unrelated scope leaves the queued launch intact.
        coordinator.cancelQueuedForGridScopes(setOf("agni", "aditi"))
        assertTrue(coordinator.hasQueuedLaunch)

        // Matching normalized alias clears the queued launch.
        coordinator.cancelQueuedForGridScopes(setOf("my-custom"))
        assertFalse(coordinator.hasQueuedLaunch)

        // Blank legacy reminder scope is not cleared by unrelated grid deletions.
        val legacyReminder = sampleReminder(
            gridScope = "",
            readyKit = EventReadyKit(lookPresetId = "stage"),
        )
        assertNull(coordinator.launch(legacyReminder))
        coordinator.cancelQueuedForGridScopes(setOf("custom_hash_1", ""))
        assertTrue(coordinator.hasQueuedLaunch)
    }

    @Test
    fun connectedLaunchRejectsStaleCrossGridConfirmationBeforeAnyEffect() = runTest {
        val effects = mutableListOf<String>()
        val friendId = UUID.randomUUID()
        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { true },
            currentGridScope = { "aditi" },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = MutableStateFlow(region("Blue Note Isle")),
            equipOutfit = { _, _ ->
                effects += "equip"
                launch {}
            },
            findLookPreset = { SavedLookPreset(it, "Stage", CinematicLookSettings.DEFAULT) },
            applyLookPreset = { effects += "look" },
            requestTeleport = { effects += "teleport-request" },
            executeTeleport = { _, _, _, _ -> effects += "teleport" },
            resolveInviteTargets = { listOf(friendId to "Alice") to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> effects += "invite" },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = { effects += "navigate" },
        )
        val reminder = sampleReminder(
            gridScope = "agni",
            readyKit = EventReadyKit(
                outfitFolderId = UUID.randomUUID().toString(),
                lookPresetId = "stage",
                inviteFriendIds = listOf(friendId.toString()),
                sendOfflineSlurl = true,
            ),
        )

        assertNull(coordinator.launch(reminder))
        assertNull(coordinator.launch(reminder, expectedGridScope = "osgrid"))
        advanceUntilIdle()
        assertTrue(effects.isEmpty())
        assertFalse(coordinator.hasQueuedLaunch)
    }

    @Test
    fun retainedSafeArrivalCallbackCannotTeleportAfterGridChanges() = runTest {
        var currentGrid = "osgrid"
        var pendingRequest: PreTeleportRequest? = null
        val teleports = mutableListOf<String>()
        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { true },
            currentGridScope = { currentGrid },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = MutableStateFlow(region("Blue Note Isle")),
            equipOutfit = { _, _ -> launch {} },
            findLookPreset = { null },
            applyLookPreset = {},
            requestTeleport = { pendingRequest = it },
            executeTeleport = { regionName, _, _, _ -> teleports += regionName },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = {},
        )
        val reminder = sampleReminder(gridScope = "", readyKit = EventReadyKit(lookPresetId = "stage"))

        val job = coordinator.launch(reminder)
        advanceUntilIdle()
        assertTrue(job?.isCompleted == true)
        val retained = checkNotNull(pendingRequest)
        currentGrid = "aditi"
        retained.executeTeleport()
        assertTrue(teleports.isEmpty())

        // Explicitly launching on the current grid still preserves normal Safe Arrival execution.
        val current = coordinator.launch(reminder, expectedGridScope = "aditi")
        advanceUntilIdle()
        assertTrue(current?.isCompleted == true)
        checkNotNull(pendingRequest).executeTeleport()
        assertEquals(listOf("Blue Note Isle"), teleports)
    }

    @Test
    fun gridChangeDuringOutfitSyncStopsRemainingKitEffects() = runTest {
        var currentGrid = "agni"
        val effects = mutableListOf<String>()
        val wearables = CompletableDeferred<Unit>()
        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { true },
            currentGridScope = { currentGrid },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = MutableStateFlow(region("Blue Note Isle")),
            equipOutfit = { _, _ ->
                effects += "equip"
                launch { wearables.await() }
            },
            findLookPreset = { SavedLookPreset(it, "Stage", CinematicLookSettings.DEFAULT) },
            applyLookPreset = { effects += "look" },
            requestTeleport = { effects += "teleport-request" },
            executeTeleport = { _, _, _, _ -> effects += "teleport" },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> effects += "invite" },
            postNotice = {},
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = { effects += "navigate" },
        )
        val reminder = sampleReminder(
            readyKit = EventReadyKit(outfitFolderId = UUID.randomUUID().toString(), lookPresetId = "stage"),
        )
        val job = coordinator.launch(reminder)
        advanceUntilIdle()
        assertEquals(listOf("equip"), effects)
        currentGrid = "osgrid"
        val _ = wearables.complete(Unit)
        advanceUntilIdle()
        assertTrue(job?.isCompleted == true)
        assertEquals(listOf("equip"), effects)
    }

    @Test
    fun rlvaShowInvBlocksOutfitStepWithoutStallingLookTeleportOrRally() = runTest {
        val outfitId = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val onlineFriend = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val preset = SavedLookPreset(
            id = "warm-stage",
            name = "Warm Stage Glow",
            settings = CinematicLookSettings.DEFAULT,
        )
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Home Region"))
        val events = mutableListOf<String>()
        var wearCalls = 0

        val outfitCoordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { true },
            awaitWearablesSynced = { true },
            wearOutfitFolder = { _, _ ->
                wearCalls++
                OutfitActionResult.Success()
            },
            formatOutcome = { FormattedOutfitActionOutcome(message = "failed", isError = true) },
            postErrorNotice = { events += "error:$it" },
            canOpenInventory = { false },
            formatInventoryLockedNotice = { "Inventory access is currently restricted by an active RLVa session." },
        )

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { true },
            currentGridScope = { "agni" },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { folderId, awaitSync ->
                outfitCoordinator.launchEquip(folderId = folderId, awaitWearablesSync = awaitSync)
            },
            findLookPreset = { id -> if (id == preset.id) preset else null },
            applyLookPreset = { applied -> events += "look:${applied.id}" },
            requestTeleport = { req ->
                events += "crowd:${req.regionName}"
                launch { req.executeTeleport() }
            },
            executeTeleport = { regionName, _, _, _ ->
                events += "teleport:$regionName"
            },
            resolveInviteTargets = {
                listOf(onlineFriend to "Alice") to emptyList()
            },
            startTeleportRally = { _, online, _, _, _ ->
                events += "rally:${online.size}"
            },
            postNotice = { events += "notice:$it" },
            formatMissingOutfitNotice = { "missing outfit $it" },
            formatMissingLookPresetNotice = { "missing look $it" },
            formatInviteMessage = { "Join me at $it" },
            navigateToWorld = { events += "nav:world" },
            arrivalTimeoutMs = 5_000L,
        )

        val reminder = sampleReminder(
            readyKit = EventReadyKit(
                outfitFolderId = outfitId.toString(),
                outfitLabel = "Velvet Evening",
                lookPresetId = preset.id,
                lookPresetName = preset.name,
                inviteFriendIds = listOf(onlineFriend.toString()),
            ),
        )

        val job = coordinator.launch(reminder)
        advanceTimeBy(200L)
        regionFlow.value = region("Blue Note Isle")
        advanceUntilIdle()

        assertTrue(job?.isCompleted == true)
        assertEquals("wearOutfitFolder must never run under @showinv=n", 0, wearCalls)
        assertEquals(
            listOf(
                "error:Inventory access is currently restricted by an active RLVa session.",
                "look:warm-stage",
                "nav:world",
                "crowd:Blue Note Isle",
                "teleport:Blue Note Isle",
                "rally:1",
            ),
            events,
        )
    }

    @Test
    fun coldStartRlvaShowInvActivatingDuringWearablesSyncBlocksOutfitWithoutStallingRemainingSteps() = runTest {
        val outfitId = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val regionFlow = MutableStateFlow<RegionInfo?>(region("Blue Note Isle"))
        var connected = false
        var inventoryAllowed = true
        val syncGate = CompletableDeferred<Boolean>()
        val events = mutableListOf<String>()
        var wearCalls = 0

        val outfitCoordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { connected },
            awaitWearablesSynced = { syncGate.await() },
            wearOutfitFolder = { _, _ ->
                wearCalls++
                OutfitActionResult.Success()
            },
            formatOutcome = { FormattedOutfitActionOutcome(message = "failed", isError = true) },
            postErrorNotice = { events += "error:$it" },
            canOpenInventory = { inventoryAllowed },
            formatInventoryLockedNotice = { "RLVa inventory locked" },
        )

        val coordinator = EventReadyKitCoordinator(
            scope = this,
            isConnected = { connected },
            currentGridScope = { "agni" },
            normalizeGridScope = ::defaultNormalizeScope,
            currentRegionFlow = regionFlow,
            equipOutfit = { folderId, awaitSync ->
                outfitCoordinator.launchEquip(folderId = folderId, awaitWearablesSync = awaitSync)
            },
            findLookPreset = { SavedLookPreset(it, "Stage", CinematicLookSettings.DEFAULT) },
            applyLookPreset = { events += "look:${it.id}" },
            requestTeleport = { req ->
                events += "crowd:${req.regionName}"
                launch { req.executeTeleport() }
            },
            executeTeleport = { regionName, _, _, _ -> events += "teleport:$regionName" },
            resolveInviteTargets = { emptyList<Pair<UUID, String>>() to emptyList() },
            startTeleportRally = { _, _, _, _, _ -> },
            postNotice = { events += "notice:$it" },
            formatMissingOutfitNotice = { it },
            formatMissingLookPresetNotice = { it },
            formatInviteMessage = { it },
            navigateToWorld = { events += "nav:world" },
        )

        val reminder = sampleReminder(
            readyKit = EventReadyKit(
                outfitFolderId = outfitId.toString(),
                outfitLabel = "Stage Wear",
                lookPresetId = "stage",
                lookPresetName = "Stage",
            ),
        )

        assertNull(coordinator.launch(reminder))
        connected = true
        val job = coordinator.onConnected()
        advanceTimeBy(100L)
        assertTrue(events.isEmpty())

        // Simulate RLVa attachment applying @showinv=n before wearables sync completes.
        inventoryAllowed = false
        val _ = syncGate.complete(true)
        advanceUntilIdle()

        assertTrue(job?.isCompleted == true)
        assertEquals(0, wearCalls)
        assertEquals(
            listOf(
                "error:RLVa inventory locked",
                "look:stage",
                "nav:world",
                "crowd:Blue Note Isle",
                "teleport:Blue Note Isle",
            ),
            events,
        )
    }
}
