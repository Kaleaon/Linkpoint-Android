package app.linkpoint.viewer

import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.tools.DecodedHopTour
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.data.HopItineraryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HopItineraryStoreAndControllerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun storePersistsAcrossReloadAndIsolatesByAccountAndGrid() {
        val dir = tempFolder.newFolder("hop_itineraries")
        val store = HopItineraryStore(dir)
        val launched = mutableListOf<String>()

        var now = 1_000L
        val controllerA = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = { stop -> launched += "${stop.regionName}/${stop.x}/${stop.y}/${stop.z}" },
            cancelActiveTeleport = {},
            clock = { now++ },
        )
        controllerA.bindAccount("secondlife:alice.resident")

        val tour1 = controllerA.createItinerary("Friday Hunt")
        val tour2 = controllerA.createItinerary("Art Walk")
        val _ = controllerA.addStop(
            tour1.id,
            HopItineraryStop(
                id = "stop-1",
                title = "Welcome Hub",
                regionName = "Welcome Island",
                x = 128,
                y = 128,
                z = 25,
                gridScope = "secondlife",
            ),
        )
        controllerA.renameItinerary(tour1.id, "Friday Grid Hunt")
        controllerA.moveItinerary(tour2.id, -1)
        val duplicate = controllerA.duplicateItinerary(tour1.id)
        assertNotNull(duplicate)

        // Reload in a fresh controller bound to the same account + grid.
        val reloaded = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
        )
        reloaded.bindAccount("secondlife:alice.resident")
        assertEquals(3, reloaded.state.value.itineraries.size)
        assertEquals("Art Walk", reloaded.state.value.itineraries[0].name)
        assertEquals("Friday Grid Hunt", reloaded.state.value.itineraries[1].name)
        assertEquals(1, reloaded.state.value.itineraries[1].stops.size)
        assertEquals("Friday Grid Hunt (Copy)", reloaded.state.value.itineraries[2].name)

        // Switching to a different grid or account isolates the itineraries completely.
        reloaded.bindAccount("osgrid:alice.resident")
        assertTrue(reloaded.state.value.itineraries.isEmpty())

        reloaded.bindAccount("secondlife:bob.resident")
        assertTrue(reloaded.state.value.itineraries.isEmpty())

        // Delete persists on original scope.
        reloaded.bindAccount("secondlife:alice.resident")
        reloaded.deleteItinerary(tour2.id)
        assertEquals(2, reloaded.state.value.itineraries.size)
    }

    @Test
    fun automaticVisitedCheckmarkAndManualToggle() {
        val dir = tempFolder.newFolder("hop_visited")
        val store = HopItineraryStore(dir)
        val launched = mutableListOf<String>()
        var now = 5_000L

        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = { stop -> launched += "${stop.regionName}/${stop.x}/${stop.y}/${stop.z}" },
            cancelActiveTeleport = {},
            clock = { now++ },
        )
        controller.bindAccount("secondlife:alice.resident")

        val tour = controller.createItinerary("Gallery Crawl")
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(
                id = "stop-a",
                title = "Gallery A",
                regionName = "Alpha Region",
                x = 100,
                y = 120,
                z = 22,
                gridScope = "secondlife",
            ),
        )
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(
                id = "stop-b",
                title = "Gallery B",
                regionName = "Beta Region",
                x = 64,
                y = 64,
                z = 30,
                gridScope = "secondlife",
            ),
        )
        controller.startItinerary(tour.id)

        assertTrue(controller.teleportToNextStop())
        assertEquals(listOf("Alpha Region/100/120/22"), launched)

        // Arrival in Alpha Region automatically marks stop-a visited.
        controller.onTeleportSessionStateChanged(
            TeleportSessionState(
                attemptId = 1L,
                destination = "Alpha Region",
                regionName = "Alpha Region",
                phase = TeleportPhase.COMPLETED,
            ),
        )
        val afterArrival = controller.state.value.activeItinerary!!
        assertEquals(HopStopStatus.VISITED, afterArrival.stops[0].status)
        assertEquals(HopStopStatus.PENDING, afterArrival.stops[1].status)
        assertEquals("stop-b", afterArrival.nextActionableStop()?.id)

        // Manual visited toggle flips VISITED <-> PENDING.
        controller.toggleStopVisited(tour.id, "stop-a")
        assertEquals(HopStopStatus.PENDING, controller.state.value.activeItinerary!!.stops[0].status)
        controller.toggleStopVisited(tour.id, "stop-a")
        assertEquals(HopStopStatus.VISITED, controller.state.value.activeItinerary!!.stops[0].status)
    }

    @Test
    fun skipAndRetryLaterDefersFullStopAndSurfacesDeferredAfterOpenStopsFinish() {
        val dir = tempFolder.newFolder("hop_defer")
        val store = HopItineraryStore(dir)
        val launched = mutableListOf<String>()
        var cancelledCount = 0
        var now = 10_000L

        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = { stop -> launched += "${stop.regionName}/${stop.x}/${stop.y}/${stop.z}" },
            cancelActiveTeleport = { cancelledCount++ },
            clock = { now++ },
        )
        controller.bindAccount("secondlife:alice.resident")

        val tour = controller.createItinerary("Event Hop")
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(id = "stop-full", title = "Packed Venue", regionName = "FullSim", gridScope = "secondlife"),
        )
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(id = "stop-open", title = "Open Venue", regionName = "OpenSim", gridScope = "secondlife"),
        )
        controller.startItinerary(tour.id)

        // Launch first stop (FullSim), which then fails because region is full.
        assertTrue(controller.teleportToNextStop())
        val failedFullState = TeleportSessionState(
            attemptId = 2L,
            destination = "FullSim",
            phase = TeleportPhase.FAILED,
            reasonCode = TeleportMessages.CODE_REGION_FULL,
        )
        assertTrue(controller.canSkipAndRetryLater(failedFullState))

        // Skip & Retry Later cancels active retry, defers stop-full, and teleports immediately to stop-open.
        assertTrue(controller.skipAndRetryLaterCurrentStop())
        assertEquals(1, cancelledCount)
        assertEquals(listOf("FullSim/128/128/30", "OpenSim/128/128/30"), launched)
        val midTour = controller.state.value.activeItinerary!!
        assertEquals(HopStopStatus.DEFERRED, midTour.stops[0].status)
        assertEquals(HopStopStatus.PENDING, midTour.stops[1].status)

        // Complete arrival at OpenSim -> deferred FullSim is now surfaced as nextActionableStop.
        controller.onTeleportSessionStateChanged(
            TeleportSessionState(
                attemptId = 3L,
                destination = "OpenSim",
                regionName = "OpenSim",
                phase = TeleportPhase.COMPLETED,
            ),
        )
        val afterOpen = controller.state.value.activeItinerary!!
        assertEquals(HopStopStatus.VISITED, afterOpen.stops[1].status)
        assertEquals("stop-full", afterOpen.nextActionableStop()?.id)
        assertEquals(HopStopStatus.DEFERRED, afterOpen.nextActionableStop()?.status)
    }

    @Test
    fun crossGridStopTriggersConfirmationPromptBeforeTeleporting() {
        val dir = tempFolder.newFolder("hop_cross_grid")
        val store = HopItineraryStore(dir)
        val launched = mutableListOf<String>()

        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = { stop -> launched += stop.regionName },
            cancelActiveTeleport = {},
        )
        controller.bindAccount("secondlife:alice.resident")

        val imported = controller.importTour(
            DecodedHopTour(
                name = "OSGrid Tour",
                stops = listOf(
                    HopItineraryStop(
                        id = "os-1",
                        title = "Wright Plaza",
                        regionName = "Wright Plaza",
                        gridScope = "hg.osgrid.org:80",
                    ),
                ),
            ),
        )
        controller.startItinerary(imported.id)

        // Attempting to teleport to a different grid should prompt instead of launching immediately.
        assertTrue(controller.teleportToNextStop())
        assertTrue(launched.isEmpty())
        val prompt = controller.state.value.pendingCrossGridStop
        assertNotNull(prompt)
        assertEquals("hg.osgrid.org:80", prompt?.stopGridScope)
        assertEquals("secondlife", prompt?.activeGridScope)

        // Confirming launches the teleport and clears the prompt.
        controller.confirmCrossGridStopTeleport()
        assertEquals(listOf("Wright Plaza"), launched)
        assertNull(controller.state.value.pendingCrossGridStop)
    }
}
