package app.linkpoint.viewer

import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.viewer.calendar.EventReadyKit
import app.linkpoint.viewer.calendar.ScheduledEventReminder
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class EventReadyKitCoordinatorTest {

    private fun sampleReminder(
        readyKit: EventReadyKit?,
        regionName: String = "Blue Note Isle",
        slurl: String = "secondlife://Blue%20Note%20Isle/128/128/25",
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
        gridScope = "agni",
        readyKit = readyKit,
    )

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
}
