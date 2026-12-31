package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.HopItineraryStore
import app.linkpoint.viewer.ui.TopCenterBannerKind
import app.linkpoint.viewer.ui.WorldHudBannerQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class PreTeleportCrowdAdvisorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun block(
        name: String = "Music Fest Arena",
        x: Int = 1000,
        y: Int = 1000,
        access: Int = 21,
        agents: Int = 48,
    ) = MapBlockInfo(
        x = x,
        y = y,
        name = name,
        access = access,
        regionFlags = 0L,
        waterHeight = 20,
        agents = agents,
        mapImageId = UUID(0L, 0L),
    )

    @Test
    fun tierBasedCrowdClassificationRespectsDeviceTierThresholds() {
        // CONSTRAINED: busy >= 8, crowded >= 16
        assertEquals(CrowdReadinessLevel.NORMAL, PreTeleportCrowdAdvisor.classify(0, DeviceTier.CONSTRAINED))
        assertEquals(CrowdReadinessLevel.NORMAL, PreTeleportCrowdAdvisor.classify(7, DeviceTier.CONSTRAINED))
        assertEquals(CrowdReadinessLevel.BUSY, PreTeleportCrowdAdvisor.classify(8, DeviceTier.CONSTRAINED))
        assertEquals(CrowdReadinessLevel.BUSY, PreTeleportCrowdAdvisor.classify(15, DeviceTier.CONSTRAINED))
        assertEquals(CrowdReadinessLevel.CROWDED, PreTeleportCrowdAdvisor.classify(16, DeviceTier.CONSTRAINED))

        // STANDARD: busy >= 24, crowded >= 36
        assertEquals(CrowdReadinessLevel.NORMAL, PreTeleportCrowdAdvisor.classify(23, DeviceTier.STANDARD))
        assertEquals(CrowdReadinessLevel.BUSY, PreTeleportCrowdAdvisor.classify(24, DeviceTier.STANDARD))
        assertEquals(CrowdReadinessLevel.BUSY, PreTeleportCrowdAdvisor.classify(35, DeviceTier.STANDARD))
        assertEquals(CrowdReadinessLevel.CROWDED, PreTeleportCrowdAdvisor.classify(36, DeviceTier.STANDARD))

        // HIGH_END: busy >= 36, crowded >= 48
        assertEquals(CrowdReadinessLevel.NORMAL, PreTeleportCrowdAdvisor.classify(35, DeviceTier.HIGH_END))
        assertEquals(CrowdReadinessLevel.BUSY, PreTeleportCrowdAdvisor.classify(36, DeviceTier.HIGH_END))
        assertEquals(CrowdReadinessLevel.BUSY, PreTeleportCrowdAdvisor.classify(47, DeviceTier.HIGH_END))
        assertEquals(CrowdReadinessLevel.CROWDED, PreTeleportCrowdAdvisor.classify(48, DeviceTier.HIGH_END))
    }

    @Test
    fun sameRegionTeleportBypassesProbeAndReadinessSheet() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var probeCalls = 0
            var teleportCalls = 0
            val currentRegion = RegionInfo(
                handle = (1000L shl 32) or 1000L,
                name = "Music Fest Arena",
                access = 21,
            )
            val coordinator = PreTeleportReadinessCoordinator(
                scope = scope,
                currentRegionProvider = { currentRegion },
                deviceTierProvider = { DeviceTier.CONSTRAINED },
                mapBlocksProvider = { mapOf((1000 to 1000) to block(agents = 60)) },
                mapBlocksFetchedAtMsProvider = { System.currentTimeMillis() },
                probeByGridCoords = { _, _, _ ->
                    probeCalls++
                    block(agents = 60)
                },
                probeByRegionName = { _, _ ->
                    probeCalls++
                    block(agents = 60)
                },
                onArmSafeArrival = {},
                onDeferHopStop = {},
            )

            coordinator.requestTeleport(
                PreTeleportRequest(
                    displayTitle = "Music Fest Arena",
                    regionName = "music fest arena",
                    x = 128,
                    y = 128,
                    z = 25,
                    origin = PreTeleportOrigin.TELEPORT_SCREEN,
                    executeTeleport = { teleportCalls++ },
                ),
            )

            assertEquals(1, teleportCalls)
            assertEquals(0, probeCalls)
            assertNull(coordinator.pendingPrompt.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun normalDestinationBypassesReadinessSheetImmediately() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var teleportCalls = 0
            val now = 1_000_000L
            val coordinator = PreTeleportReadinessCoordinator(
                scope = scope,
                currentRegionProvider = { RegionInfo(handle = 1L, name = "Home Region", access = 21) },
                deviceTierProvider = { DeviceTier.STANDARD },
                mapBlocksProvider = { mapOf((1000 to 1000) to block(name = "Quiet Cove", agents = 5)) },
                mapBlocksFetchedAtMsProvider = { now - 2_000L },
                probeByGridCoords = { _, _, _ -> null },
                probeByRegionName = { _, _ -> null },
                onArmSafeArrival = {},
                onDeferHopStop = {},
                clock = { now },
            )

            coordinator.requestTeleport(
                PreTeleportRequest(
                    displayTitle = "Quiet Cove",
                    regionName = "Quiet Cove",
                    x = 64,
                    y = 64,
                    z = 25,
                    origin = PreTeleportOrigin.EXTERNAL_CONFIRM,
                    executeTeleport = { teleportCalls++ },
                ),
            )

            assertEquals(1, teleportCalls)
            assertNull(coordinator.pendingPrompt.value)
        } finally {
            scope.cancel()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun probeTimeoutFallbackLaunchesTeleportWithoutPrompt() = runTest {
        var teleportCalls = 0
        val coordinator = PreTeleportReadinessCoordinator(
            scope = this,
            currentRegionProvider = { RegionInfo(handle = 1L, name = "Home Region", access = 21) },
            deviceTierProvider = { DeviceTier.CONSTRAINED },
            mapBlocksProvider = { emptyMap() },
            mapBlocksFetchedAtMsProvider = { 0L },
            probeByGridCoords = { _, _, _ ->
                delay(5_000L)
                block(agents = 60)
            },
            probeByRegionName = { _, _ ->
                delay(5_000L)
                block(agents = 60)
            },
            onArmSafeArrival = {},
            onDeferHopStop = {},
            probeTimeoutMs = 1_500L,
        )

        coordinator.requestTeleport(
            PreTeleportRequest(
                displayTitle = "Slow Sim",
                regionName = "Slow Sim",
                origin = PreTeleportOrigin.TELEPORT_SCREEN,
                executeTeleport = { teleportCalls++ },
            ),
        )

        advanceUntilIdle()
        assertEquals(1, teleportCalls)
        assertNull(coordinator.pendingPrompt.value)
    }

    @Test
    fun crowdedDestinationPromptsAndArmsSafeArrivalBeforeTeleportStarts() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val events = mutableListOf<String>()
            val now = 2_000_000L
            val coordinator = PreTeleportReadinessCoordinator(
                scope = scope,
                currentRegionProvider = { RegionInfo(handle = 1L, name = "Home Region", access = 21) },
                deviceTierProvider = { DeviceTier.STANDARD },
                mapBlocksProvider = {
                    mapOf((1000 to 1000) to block(name = "Music Fest Arena", access = 21, agents = 48))
                },
                mapBlocksFetchedAtMsProvider = { now - 1_000L },
                probeByGridCoords = { _, _, _ -> null },
                probeByRegionName = { _, _ -> null },
                onArmSafeArrival = { region -> events.add("arm:$region") },
                onDeferHopStop = {},
                clock = { now },
            )

            coordinator.requestTeleport(
                PreTeleportRequest(
                    displayTitle = "Music Fest Arena",
                    regionName = "Music Fest Arena",
                    x = 128,
                    y = 128,
                    z = 25,
                    origin = PreTeleportOrigin.LANDMARK_INSPECTOR,
                    executeTeleport = { events.add("teleport") },
                ),
            )

            val prompt = coordinator.pendingPrompt.value
            assertNotNull(prompt)
            assertEquals("Music Fest Arena", prompt!!.regionName)
            assertEquals(48, prompt.agentCount)
            assertEquals(RegionRatingKind.MODERATE, prompt.rating)
            assertEquals(CrowdReadinessLevel.CROWDED, prompt.crowdLevel)
            assertFalse(prompt.isHopItinerary)
            assertTrue(events.isEmpty())

            coordinator.confirmSafeArrival()

            assertNull(coordinator.pendingPrompt.value)
            assertEquals(listOf("arm:Music Fest Arena", "teleport"), events)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleCacheTriggersBoundedProbeBeforeClassifying() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var probedName: String? = null
            val now = 5_000_000L
            val staleFetchedAt = now - MapTiles.REGION_HEALTH_FRESHNESS_MS - 1_000L
            val coordinator = PreTeleportReadinessCoordinator(
                scope = scope,
                currentRegionProvider = { RegionInfo(handle = 1L, name = "Home Region", access = 21) },
                deviceTierProvider = { DeviceTier.STANDARD },
                mapBlocksProvider = {
                    mapOf((1000 to 1000) to block(name = "Music Fest Arena", agents = 2))
                },
                mapBlocksFetchedAtMsProvider = { staleFetchedAt },
                probeByGridCoords = { _, _, _ -> null },
                probeByRegionName = { name, _ ->
                    probedName = name
                    block(name = name, agents = 42)
                },
                onArmSafeArrival = {},
                onDeferHopStop = {},
                clock = { now },
            )

            coordinator.requestTeleport(
                PreTeleportRequest(
                    displayTitle = "Music Fest Arena",
                    regionName = "Music Fest Arena",
                    origin = PreTeleportOrigin.TELEPORT_SCREEN,
                    executeTeleport = {},
                ),
            )

            assertEquals("Music Fest Arena", probedName)
            val prompt = coordinator.pendingPrompt.value
            assertNotNull(prompt)
            assertEquals(42, prompt!!.agentCount)
            assertEquals(CrowdReadinessLevel.CROWDED, prompt.crowdLevel)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun safeArrivalOverrideIsNonDestructiveAndRestoresExactPriorSettings() {
        val savedDrawDistance = 128f
        val lowSavedDrawDistance = 48f
        val savedMaxParticles = 1024
        val savedMaxArc = 120_000
        var stateChanges = 0
        val controller = SafeArrivalOverrideController(onStateChanged = { stateChanges++ })

        // Inactive initially — saved settings pass through unchanged.
        assertFalse(controller.isActive)
        assertEquals(savedDrawDistance, controller.state.value.effectiveDrawDistanceMeters(savedDrawDistance))
        assertEquals(savedMaxParticles, controller.state.value.effectiveMaxParticles(savedMaxParticles))
        assertFalse(controller.state.value.effectiveForceJellyDollNonSelf)
        assertEquals(savedMaxArc, controller.state.value.effectiveMaxAvatarComplexity(savedMaxArc))
        assertFalse(controller.state.value.effectiveMuteNonHud3dSounds)

        // Activate Safe Arrival.
        controller.activate(targetRegionName = "Music Fest Arena")
        assertTrue(controller.isActive)
        assertEquals(1, stateChanges)
        assertEquals(64f, controller.state.value.effectiveDrawDistanceMeters(savedDrawDistance))
        assertEquals(48f, controller.state.value.effectiveDrawDistanceMeters(lowSavedDrawDistance))
        assertEquals(0, controller.state.value.effectiveMaxParticles(savedMaxParticles))
        assertTrue(controller.state.value.effectiveForceJellyDollNonSelf)
        assertEquals(savedMaxArc, controller.state.value.effectiveMaxAvatarComplexity(savedMaxArc))
        assertFalse(controller.state.value.effectiveMuteNonHud3dSounds)

        // Verify self avatar is never clamped while non-self avatars are forced to impostors.
        val selfAvatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val otherAvatar = SimObject(localId = 2L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val selfReport = AvatarComplexity.evaluate(
            avatar = selfAvatar,
            bodyAttachments = emptyList(),
            maxComplexity = savedMaxArc,
            isSelf = true,
            forceJellyDoll = controller.state.value.effectiveForceJellyDollNonSelf,
        )
        val otherReport = AvatarComplexity.evaluate(
            avatar = otherAvatar,
            bodyAttachments = emptyList(),
            maxComplexity = savedMaxArc,
            isSelf = false,
            override = AvatarRenderOverride.ALWAYS_RENDER,
            forceJellyDoll = controller.state.value.effectiveForceJellyDollNonSelf,
        )
        assertFalse(selfReport.isJellyDoll)
        assertTrue(otherReport.isJellyDoll)

        // Restoring normal visuals (or disconnect reset) restores exact prior settings.
        controller.deactivate()
        assertFalse(controller.isActive)
        assertEquals(2, stateChanges)
        assertEquals(savedDrawDistance, controller.state.value.effectiveDrawDistanceMeters(savedDrawDistance))
        assertEquals(savedMaxParticles, controller.state.value.effectiveMaxParticles(savedMaxParticles))
        assertFalse(controller.state.value.effectiveForceJellyDollNonSelf)
        assertEquals(savedMaxArc, controller.state.value.effectiveMaxAvatarComplexity(savedMaxArc))

        // HUD banner priority includes SAFE_ARRIVAL.
        assertEquals(
            TopCenterBannerKind.SAFE_ARRIVAL,
            WorldHudBannerQueue.selectHighestPriority(safeArrivalActive = true),
        )
        assertEquals(
            TopCenterBannerKind.GRIEF_GUARD,
            WorldHudBannerQueue.selectHighestPriority(griefGuardBannerVisible = true, safeArrivalActive = true),
        )
    }

    @Test
    fun hopItinerarySkipAndRetryLaterDefersCrowdedStopAndAdvancesToNextOpenStop() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = HopItineraryStore(tempFolder.newFolder("hop_pre_teleport"))
            val teleportedRegions = mutableListOf<String>()
            val now = 3_000_000L

            lateinit var coordinator: PreTeleportReadinessCoordinator
            val hopController = HopItineraryController(
                store = store,
                activeGridScopeProvider = { "agni" },
                normalizeGridScope = { it.lowercase() },
                launchTeleport = { stop ->
                    coordinator.requestTeleport(
                        PreTeleportRequest(
                            displayTitle = stop.title,
                            regionName = stop.regionName,
                            x = stop.x,
                            y = stop.y,
                            z = stop.z,
                            origin = PreTeleportOrigin.HOP_ITINERARY,
                            hopStopId = stop.id,
                            executeTeleport = { teleportedRegions.add(stop.regionName) },
                        ),
                    )
                },
                cancelActiveTeleport = {},
                clock = { now },
            )
            coordinator = PreTeleportReadinessCoordinator(
                scope = scope,
                currentRegionProvider = { RegionInfo(handle = 1L, name = "Home Region", access = 21) },
                deviceTierProvider = { DeviceTier.STANDARD },
                mapBlocksProvider = {
                    mapOf(
                        (1000 to 1000) to block(name = "Packed Stage", agents = 52),
                        (1001 to 1000) to block(name = "Quiet Gallery", x = 1001, y = 1000, agents = 4),
                    )
                },
                mapBlocksFetchedAtMsProvider = { now - 1_000L },
                probeByGridCoords = { _, _, _ -> null },
                probeByRegionName = { _, _ -> null },
                onArmSafeArrival = {},
                onDeferHopStop = { stopId ->
                    val _ = hopController.deferStopAndAdvance(stopId)
                },
                clock = { now },
            )

            val stop1 = HopItineraryStop(
                id = "stop-1",
                title = "Packed Stage",
                regionName = "Packed Stage",
                x = 128,
                y = 128,
                z = 25,
                gridScope = "agni",
            )
            val stop2 = HopItineraryStop(
                id = "stop-2",
                title = "Quiet Gallery",
                regionName = "Quiet Gallery",
                x = 64,
                y = 64,
                z = 25,
                gridScope = "agni",
            )
            val itinerary = HopItinerary(
                id = "tour-1",
                name = "Festival Tour",
                stops = listOf(stop1, stop2),
                createdAtMs = now,
                updatedAtMs = now,
            )
            store.save(
                "resident@agni",
                HopItinerarySnapshot(
                    itineraries = listOf(itinerary),
                    activeItineraryId = "tour-1",
                    activePaused = false,
                ),
            )
            hopController.bindAccount("resident@agni")

            assertTrue(hopController.teleportToNextStop())

            // Stop 1 is crowded -> readiness prompt shown with hop itinerary flag, no teleport yet.
            val prompt = coordinator.pendingPrompt.value
            assertNotNull(prompt)
            assertTrue(prompt!!.isHopItinerary)
            assertEquals("Packed Stage", prompt.regionName)
            assertTrue(teleportedRegions.isEmpty())

            // Tapping "Skip and retry later" defers stop-1 and advances immediately to stop-2 (NORMAL).
            coordinator.skipAndRetryLater()

            assertNull(coordinator.pendingPrompt.value)
            assertEquals(listOf("Quiet Gallery"), teleportedRegions)
            val updatedStops = hopController.state.value.activeItinerary!!.stops
            assertEquals(HopStopStatus.DEFERRED, updatedStops.first { it.id == "stop-1" }.status)
            assertEquals("stop-2", hopController.state.value.activeTargetStopId)
        } finally {
            scope.cancel()
        }
    }
}
