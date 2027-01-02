package app.linkpoint.viewer

import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.tools.DecodedHopTour
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.data.HopItineraryReducer
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.HopItineraryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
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
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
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

    @Test
    fun storePartitionsCanonicalScopesMigratesLegacyFlatFilesAndAccountsBytes() {
        val dir = tempFolder.newFolder("hop_canonical")
        val store = HopItineraryStore(dir)
        val aliceHash = "a".repeat(64)
        val bobHash = "b".repeat(64)
        val agniAlice = "agni_$aliceHash"
        val agniBob = "agni_$bobHash"
        val osgridAlice = "osgrid_$aliceHash"

        val tourA = HopItinerary(
            id = "tour-a",
            name = "Agni Alice Tour",
            stops = listOf(HopItineraryStop(id = "s1", title = "Hub", regionName = "Welcome Hub")),
            createdAtMs = 100L,
            updatedAtMs = 100L,
        )
        val tourB = HopItinerary(
            id = "tour-b",
            name = "Agni Bob Tour",
            stops = listOf(HopItineraryStop(id = "s2", title = "Plaza", regionName = "Main Plaza")),
            createdAtMs = 200L,
            updatedAtMs = 200L,
        )
        val legacyTour = HopItinerary(
            id = "tour-legacy",
            name = "Legacy OSGrid Tour",
            stops = listOf(HopItineraryStop(id = "s3", title = "Wright", regionName = "Wright Plaza")),
            createdAtMs = 300L,
            updatedAtMs = 300L,
        )

        // Canonical saves land under <storageDir>/<gridCacheKey>/<accountHash>/itineraries.json.
        store.save(agniAlice, HopItinerarySnapshot(itineraries = listOf(tourA)))
        store.save(agniBob, HopItinerarySnapshot(itineraries = listOf(tourB)))
        val agniAliceFile = File(File(File(dir, "agni"), aliceHash), HopItineraryStore.ITINERARIES_FILENAME)
        val agniBobFile = File(File(File(dir, "agni"), bobHash), HopItineraryStore.ITINERARIES_FILENAME)
        assertTrue(agniAliceFile.isFile)
        assertTrue(agniBobFile.isFile)

        // Seed an unmigrated legacy flat file for osgridAlice.
        val legacyFile = store.legacyFileForScope(osgridAlice)
        legacyFile.writeText(HopItineraryStore.encode(HopItinerarySnapshot(itineraries = listOf(legacyTour))), Charsets.UTF_8)
        val legacyBytes = legacyFile.length()
        assertTrue(legacyBytes > 0L)
        assertEquals(legacyBytes, store.sharedLegacyBytesOnDisk())
        assertEquals(
            agniAliceFile.length() + agniBobFile.length(),
            store.perGridBytesOnDisk()["agni"],
        )
        assertFalse(store.perGridBytesOnDisk().containsKey("osgrid"))
        assertEquals(
            agniAliceFile.length() + agniBobFile.length() + legacyBytes,
            store.totalBytesOnDisk(),
        )

        // Loading lazily migrates legacy flat file into canonical path and deletes legacy file.
        val migrated = store.load(osgridAlice)
        assertEquals(listOf("Legacy OSGrid Tour"), migrated.itineraries.map { it.name })
        val osgridAliceFile = File(File(File(dir, "osgrid"), aliceHash), HopItineraryStore.ITINERARIES_FILENAME)
        assertTrue(osgridAliceFile.isFile)
        assertFalse(legacyFile.exists())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(osgridAliceFile.length(), store.perGridBytesOnDisk()["osgrid"])

        // Blank grid key must be rejected by clearGrid so default/existing grids are never purged.
        store.clearGrid("")
        store.clearGrid("   ")
        assertTrue(agniAliceFile.isFile)
        assertTrue(osgridAliceFile.isFile)

        // clearAccount removes only the target account and prunes empty parent directories.
        store.clearAccount(osgridAlice)
        assertFalse(osgridAliceFile.exists())
        assertFalse(File(dir, "osgrid").exists())
        assertTrue(agniAliceFile.isFile)
        assertTrue(agniBobFile.isFile)

        // clearGrid removes all accounts under that grid.
        store.clearGrid("agni")
        assertFalse(File(dir, "agni").exists())
        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.totalBytesOnDisk())

        // clearAllGrids wipes both canonical and legacy files.
        store.save(agniAlice, HopItinerarySnapshot(itineraries = listOf(tourA)))
        legacyFile.writeText(HopItineraryStore.encode(HopItinerarySnapshot(itineraries = listOf(legacyTour))), Charsets.UTF_8)
        assertTrue(store.totalBytesOnDisk() > 0L)
        store.clearAllGrids()
        assertEquals(0L, store.totalBytesOnDisk())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun controllerResetGuardsUnboundMutationsAndStagesPreLoginToursForNextBind() {
        val dir = tempFolder.newFolder("hop_prelogin_staging")
        val store = HopItineraryStore(dir)
        val accountA = "agni_${"1".repeat(64)}"
        val accountB = "osgrid_${"2".repeat(64)}"
        var now = 10_000L

        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
        )

        // Starts unbound: mutations must not write anything to disk.
        assertFalse(controller.isAccountBound)
        val _ = controller.createItinerary("Ignored Unbound Tour")
        val _ = controller.addStop(
            null,
            HopItineraryStop(id = "s-unbound", title = "Nowhere", regionName = "Void"),
        )
        assertEquals(0L, store.totalBytesOnDisk())
        assertTrue(controller.state.value.itineraries.isEmpty())

        // Bind account A and create a tour.
        controller.bindAccount(accountA)
        assertTrue(controller.isAccountBound)
        val _ = controller.createItinerary("Alice Agni Tour")
        assertEquals(1, store.load(accountA).itineraries.size)

        // Logout / disconnect resets state and clears boundAccountScope.
        controller.reset()
        assertFalse(controller.isAccountBound)
        assertTrue(controller.state.value.itineraries.isEmpty())
        assertNull(controller.state.value.activeItineraryId)

        // Unbound mutations after logout must NOT touch account A on disk.
        val _ = controller.createItinerary("Should Not Persist")
        assertEquals(listOf("Alice Agni Tour"), store.load(accountA).itineraries.map { it.name })

        // Pre-login QR tour imports while logged out are staged in memory without touching disk.
        val staged1 = controller.importTourWithResult(
            DecodedHopTour(
                name = "Pre-Login Tour 1",
                stops = listOf(HopItineraryStop(id = "p1", title = "Stop 1", regionName = "Region One")),
            ),
        )
        val staged2 = controller.importTourWithResult(
            DecodedHopTour(
                name = "Pre-Login Tour 2",
                stops = listOf(HopItineraryStop(id = "p2", title = "Stop 2", regionName = "Region Two")),
            ),
        )
        assertTrue(staged1.stagedForNextLogin)
        assertTrue(staged2.stagedForNextLogin)
        assertTrue(controller.state.value.itineraries.isEmpty())
        assertEquals(listOf("Alice Agni Tour"), store.load(accountA).itineraries.map { it.name })
        assertTrue(store.load(accountB).itineraries.isEmpty())

        // Next bindAccount flushes staged tours into account B without touching account A.
        controller.bindAccount(accountB)
        assertTrue(controller.isAccountBound)
        assertEquals(
            listOf("Pre-Login Tour 2", "Pre-Login Tour 1"),
            controller.state.value.itineraries.map { it.name },
        )
        assertEquals(
            listOf("Pre-Login Tour 2", "Pre-Login Tour 1"),
            store.load(accountB).itineraries.map { it.name },
        )
        assertEquals(listOf("Alice Agni Tour"), store.load(accountA).itineraries.map { it.name })

        // clearAccount on active account resets controller and deletes disk data.
        controller.clearAccount(accountB)
        assertFalse(controller.isAccountBound)
        assertTrue(controller.state.value.itineraries.isEmpty())
        assertTrue(store.load(accountB).itineraries.isEmpty())

        // clearGrid on active grid resets controller and purges grid files.
        controller.bindAccount(accountA)
        assertEquals(1, controller.state.value.itineraries.size)
        controller.clearGrid("agni")
        assertFalse(controller.isAccountBound)
        assertTrue(controller.state.value.itineraries.isEmpty())
        assertTrue(store.load(accountA).itineraries.isEmpty())

        // Pre-login queue is bounded to MAX_ITINERARIES.
        for (i in 1..(HopItineraryReducer.MAX_ITINERARIES + 5)) {
            val res = controller.importTourWithResult(
                DecodedHopTour(
                    name = "Queued #$i",
                    stops = listOf(HopItineraryStop(id = "q-$i", title = "S$i", regionName = "R$i")),
                ),
            )
            assertTrue(res.stagedForNextLogin)
        }
        controller.bindAccount(accountB)
        assertEquals(HopItineraryReducer.MAX_ITINERARIES, controller.state.value.itineraries.size)
        assertEquals("Queued #${HopItineraryReducer.MAX_ITINERARIES + 5}", controller.state.value.itineraries.first().name)
    }

    @Test
    fun reducerRestoreItineraryAndStopClampIndicesGuardDuplicatesAndPreserveActiveTour() {
        val stop1 = HopItineraryStop(
            id = "s1",
            title = "Gallery A",
            regionName = "Alpha",
            status = HopStopStatus.VISITED,
            visitedAtMs = 1234L,
        )
        val stop2 = HopItineraryStop(id = "s2", title = "Gallery B", regionName = "Beta")
        val tour1 = HopItinerary(id = "t1", name = "Tour One", stops = listOf(stop1, stop2))
        val tour2 = HopItinerary(id = "t2", name = "Tour Two", stops = listOf(stop2))

        val base = HopItinerarySnapshot(
            itineraries = listOf(tour1, tour2),
            activeItineraryId = "t1",
            activePaused = true,
        )

        // Delete active tour, then restore with an out-of-bounds index -> clamped to end, active+paused restored.
        val deletedSnap = HopItineraryReducer.deleteItinerary(base, "t1")
        assertNull(deletedSnap.activeItineraryId)
        assertFalse(deletedSnap.activePaused)
        assertEquals(listOf("t2"), deletedSnap.itineraries.map { it.id })

        val restoredClamped = HopItineraryReducer.restoreItinerary(
            snapshot = deletedSnap,
            itinerary = tour1,
            index = 99,
            wasActive = true,
            wasPaused = true,
        )
        assertEquals(listOf("t2", "t1"), restoredClamped.itineraries.map { it.id })
        assertEquals("t1", restoredClamped.activeItineraryId)
        assertTrue(restoredClamped.activePaused)

        // Duplicate ID guard returns snapshot unchanged.
        val duplicateAttempt = HopItineraryReducer.restoreItinerary(
            snapshot = restoredClamped,
            itinerary = tour1,
            index = 0,
            wasActive = true,
            wasPaused = false,
        )
        assertEquals(restoredClamped, duplicateAttempt)

        // Do not overwrite activeItineraryId if resident started another tour during the undo window.
        val switchedActive = deletedSnap.copy(activeItineraryId = "t2", activePaused = false)
        val restoredWithoutStealingActive = HopItineraryReducer.restoreItinerary(
            snapshot = switchedActive,
            itinerary = tour1,
            index = -5,
            wasActive = true,
            wasPaused = true,
        )
        assertEquals(listOf("t1", "t2"), restoredWithoutStealingActive.itineraries.map { it.id })
        assertEquals("t2", restoredWithoutStealingActive.activeItineraryId)
        assertFalse(restoredWithoutStealingActive.activePaused)

        // Stop restore clamps index, preserves visited status, guards duplicates, and ignores missing tour.
        val stopRemoved = HopItineraryReducer.removeStop(base, "t1", "s1", nowMs = 2000L)
        assertEquals(listOf("s2"), stopRemoved.itineraries.first { it.id == "t1" }.stops.map { it.id })

        val stopRestored = HopItineraryReducer.restoreStop(
            snapshot = stopRemoved,
            itineraryId = "t1",
            stop = stop1,
            index = 50,
            nowMs = 3000L,
        )
        val restoredTour1 = stopRestored.itineraries.first { it.id == "t1" }
        assertEquals(listOf("s2", "s1"), restoredTour1.stops.map { it.id })
        assertEquals(HopStopStatus.VISITED, restoredTour1.stops[1].status)
        assertEquals(1234L, restoredTour1.stops[1].visitedAtMs)

        // Duplicate stop ID is ignored.
        assertEquals(
            stopRestored,
            HopItineraryReducer.restoreStop(stopRestored, "t1", stop1, index = 0, nowMs = 4000L),
        )
        // Missing tour ID is ignored.
        assertEquals(
            stopRestored,
            HopItineraryReducer.restoreStop(stopRestored, "missing-tour", stop1, index = 0, nowMs = 4000L),
        )
    }

    @Test
    fun controllerDeleteItineraryWithUndoRestoresProgressActiveStateAndPersistsToDisk() {
        val dir = tempFolder.newFolder("hop_undo_tour")
        val store = HopItineraryStore(dir)
        var now = 20_000L
        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
        )
        val scope = "secondlife:alice.resident"
        controller.bindAccount(scope)

        val tour1 = controller.createItinerary("First Tour")
        val tour2 = controller.createItinerary("Middle Tour")
        val tour3 = controller.createItinerary("Top Tour")
        val _ = controller.addStop(
            tour2.id,
            HopItineraryStop(id = "s-visited", title = "Visited Stop", regionName = "Alpha"),
        )
        controller.toggleStopVisited(tour2.id, "s-visited")
        controller.startItinerary(tour2.id)
        controller.pauseActiveItinerary()

        // Order is [tour3, tour2, tour1] because createItinerary prepends.
        assertEquals(listOf(tour3.id, tour2.id, tour1.id), controller.state.value.itineraries.map { it.id })

        val deleted = controller.deleteItineraryWithUndo(tour2.id)
        assertNotNull(deleted)
        assertEquals(1, deleted!!.originalIndex)
        assertTrue(deleted.wasActive)
        assertTrue(deleted.wasPaused)
        assertEquals(listOf(tour3.id, tour1.id), controller.state.value.itineraries.map { it.id })
        assertNull(controller.state.value.activeItineraryId)
        assertEquals(listOf(tour3.id, tour1.id), store.load(scope).itineraries.map { it.id })

        // Restore brings tour2 back at index 1 with active + paused flags and visited stop intact.
        assertTrue(controller.restoreItinerary(deleted))
        assertEquals(listOf(tour3.id, tour2.id, tour1.id), controller.state.value.itineraries.map { it.id })
        assertEquals(tour2.id, controller.state.value.activeItineraryId)
        assertTrue(controller.state.value.activePaused)
        assertEquals(HopStopStatus.VISITED, controller.state.value.itineraries[1].stops.single().status)

        // Duplicate restore is ignored.
        assertFalse(controller.restoreItinerary(deleted))

        // Reload from disk confirms restored tour and active/paused state persisted.
        val reloaded = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
        )
        reloaded.bindAccount(scope)
        assertEquals(listOf(tour3.id, tour2.id, tour1.id), reloaded.state.value.itineraries.map { it.id })
        assertEquals(tour2.id, reloaded.state.value.activeItineraryId)
        assertTrue(reloaded.state.value.activePaused)
        assertEquals(HopStopStatus.VISITED, reloaded.state.value.itineraries[1].stops.single().status)

        // If another tour is started during the undo window, restoring does not overwrite activeItineraryId.
        val deletedAgain = reloaded.deleteItineraryWithUndo(tour2.id)!!
        reloaded.startItinerary(tour1.id)
        assertTrue(reloaded.restoreItinerary(deletedAgain))
        assertEquals(tour1.id, reloaded.state.value.activeItineraryId)
        assertFalse(reloaded.state.value.activePaused)
    }

    @Test
    fun controllerRemoveStopWithUndoRestoresStopAtOriginalIndexAndPersistsToDisk() {
        val dir = tempFolder.newFolder("hop_undo_stop")
        val store = HopItineraryStore(dir)
        var now = 30_000L
        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
        )
        val scope = "secondlife:alice.resident"
        controller.bindAccount(scope)

        val tour = controller.createItinerary("Gallery Hop")
        val _ = controller.addStop(tour.id, HopItineraryStop(id = "s1", title = "Stop 1", regionName = "R1"))
        val _ = controller.addStop(tour.id, HopItineraryStop(id = "s2", title = "Stop 2", regionName = "R2"))
        val _ = controller.addStop(tour.id, HopItineraryStop(id = "s3", title = "Stop 3", regionName = "R3"))
        controller.toggleStopVisited(tour.id, "s2")

        val deletedStop = controller.removeStopWithUndo(tour.id, "s2")
        assertNotNull(deletedStop)
        assertEquals(1, deletedStop!!.originalIndex)
        assertEquals(listOf("s1", "s3"), controller.state.value.itineraries.single().stops.map { it.id })

        assertTrue(controller.restoreStop(deletedStop))
        val restoredStops = controller.state.value.itineraries.single().stops
        assertEquals(listOf("s1", "s2", "s3"), restoredStops.map { it.id })
        assertEquals(HopStopStatus.VISITED, restoredStops[1].status)
        assertFalse(controller.restoreStop(deletedStop))

        // Reload from disk confirms restored stop persisted.
        val reloaded = store.load(scope)
        assertEquals(listOf("s1", "s2", "s3"), reloaded.itineraries.single().stops.map { it.id })
        assertEquals(HopStopStatus.VISITED, reloaded.itineraries.single().stops[1].status)

        // Clamping when list shrinks before undo.
        val deletedLast = controller.removeStopWithUndo(tour.id, "s3")!!
        controller.removeStop(tour.id, "s2")
        assertEquals(listOf("s1"), controller.state.value.itineraries.single().stops.map { it.id })
        assertTrue(controller.restoreStop(deletedLast))
        assertEquals(listOf("s1", "s3"), controller.state.value.itineraries.single().stops.map { it.id })
    }

    @Test
    fun controllerRestoreIgnoresUndoAfterLogoutOrAccountSwitch() {
        val dir = tempFolder.newFolder("hop_undo_scope_guard")
        val store = HopItineraryStore(dir)
        var now = 40_000L
        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
        )
        val accountA = "secondlife:alice.resident"
        val accountB = "secondlife:bob.resident"
        controller.bindAccount(accountA)

        val tourA = controller.createItinerary("Alice Tour")
        val _ = controller.addStop(tourA.id, HopItineraryStop(id = "s1", title = "Stop 1", regionName = "R1"))
        val deletedStop = controller.removeStopWithUndo(tourA.id, "s1")!!
        val deletedTour = controller.deleteItineraryWithUndo(tourA.id)!!

        // Logged-out controller rejects undo tokens.
        controller.reset()
        assertFalse(controller.restoreItinerary(deletedTour))
        assertFalse(controller.restoreStop(deletedStop))
        assertTrue(controller.state.value.itineraries.isEmpty())

        // Different bound account rejects undo tokens from account A.
        controller.bindAccount(accountB)
        assertFalse(controller.restoreItinerary(deletedTour))
        assertFalse(controller.restoreStop(deletedStop))
        assertTrue(controller.state.value.itineraries.isEmpty())
        assertTrue(store.load(accountB).itineraries.isEmpty())
    }

    @Test
    fun reducerReplaceAndStartItineraryReplacesCaseInsensitiveMatchCapsStopsAndActivates() {
        val existingMatch = HopItinerary(
            id = "old-buy",
            name = "shopping buy tour",
            stops = listOf(HopItineraryStop(id = "old-s1", title = "Old", regionName = "OldSim")),
            createdAtMs = 100L,
            updatedAtMs = 100L,
        )
        val unrelated = HopItinerary(
            id = "other",
            name = "Gallery Walk",
            stops = emptyList(),
            createdAtMs = 150L,
            updatedAtMs = 150L,
        )
        val base = HopItinerarySnapshot(
            itineraries = listOf(existingMatch, unrelated),
            activeItineraryId = "old-buy",
            activePaused = true,
        )
        val manyStops = (1..(HopItineraryReducer.MAX_STOPS_PER_ITINERARY + 5)).map { idx ->
            HopItineraryStop(id = "s-$idx", title = "Stop $idx", regionName = "Region$idx")
        }

        val (next, created) = HopItineraryReducer.replaceAndStartItinerary(
            snapshot = base,
            name = "  Shopping Buy Tour  ",
            stops = manyStops,
            nowMs = 500L,
            id = "new-buy",
        )

        assertEquals("new-buy", created.id)
        assertEquals("Shopping Buy Tour", created.name)
        assertEquals(HopItineraryReducer.MAX_STOPS_PER_ITINERARY, created.stops.size)
        assertEquals(listOf("new-buy", "other"), next.itineraries.map { it.id })
        assertEquals("new-buy", next.activeItineraryId)
        assertFalse(next.activePaused)
    }

    @Test
    fun controllerReplaceAndStartItineraryResetsHudAndActiveStopAndPersistsOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CountingHopItineraryStore(tempFolder.newFolder("hop_replace_start"))
        var now = 50_000L
        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
            scope = this,
            ioDispatcher = dispatcher,
        )
        val scope = "agni_${"c".repeat(64)}"
        controller.bindAccount(scope)
        advanceUntilIdle()

        val old = controller.createItinerary("shopping buy tour")
        val _ = controller.addStop(
            old.id,
            HopItineraryStop(id = "cross-1", title = "OSGrid Plaza", regionName = "Wright Plaza", gridScope = "hg.osgrid.org:80"),
        )
        controller.startItinerary(old.id)
        controller.toggleHudCollapsed()
        assertTrue(controller.teleportToNextStop())
        assertTrue(controller.state.value.hudCollapsed)
        assertNotNull(controller.state.value.pendingCrossGridStop)
        advanceUntilIdle()

        store.resetCounts()
        val replacement = controller.replaceAndStartItinerary(
            name = "Shopping Buy Tour",
            stops = listOf(
                HopItineraryStop(id = "new-1", title = "Shop 1", regionName = "Fameshed", gridScope = "secondlife"),
                HopItineraryStop(id = "new-2", title = "Shop 2", regionName = "Uber", gridScope = "secondlife"),
            ),
        )

        assertEquals(0, store.saveCount.get())
        assertEquals(replacement.id, controller.state.value.activeItineraryId)
        assertFalse(controller.state.value.activePaused)
        assertFalse(controller.state.value.hudCollapsed)
        assertNull(controller.state.value.activeTargetStopId)
        assertNull(controller.state.value.pendingCrossGridStop)
        assertEquals(listOf(replacement.id), controller.state.value.itineraries.map { it.id })

        advanceUntilIdle()
        assertEquals(1, store.saveCount.get())
        val persisted = store.load(scope)
        assertEquals(replacement.id, persisted.activeItineraryId)
        assertEquals(2, persisted.itineraries.single().stops.size)
    }

    @Test
    fun asyncPersistenceRunsOffCallerThreadCoalescesSavesFlushesPreLoginToursAndDropsQueuedSavesOnClear() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CountingHopItineraryStore(tempFolder.newFolder("hop_async_lifecycle"))
        val accountScope = "agni_${"d".repeat(64)}"
        var now = 60_000L

        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
            scope = this,
            ioDispatcher = dispatcher,
        )

        // Stage a pre-login tour while unbound.
        val staged = controller.importTourWithResult(
            DecodedHopTour(
                name = "Staged Pre-Login Tour",
                stops = listOf(HopItineraryStop(id = "p1", title = "Pre Stop", regionName = "PreRegion")),
            ),
        )
        assertTrue(staged.stagedForNextLogin)
        assertEquals(0, store.saveCount.get())

        // bindAccount dispatches load off caller thread; staged pre-login tour flushes on completion.
        controller.bindAccount(accountScope)
        assertEquals(0, store.loadCount.get())
        assertEquals(0, store.saveCount.get())

        advanceUntilIdle()
        assertEquals(1, store.loadCount.get())
        assertEquals(1, store.saveCount.get())
        assertEquals(listOf("Staged Pre-Login Tour"), controller.state.value.itineraries.map { it.name })
        assertEquals(listOf("Staged Pre-Login Tour"), store.load(accountScope).itineraries.map { it.name })

        // Rapid mutations update state immediately and coalesce into a single background save.
        store.resetCounts()
        val tour = controller.createItinerary("Coalesced Tour")
        val _ = controller.addStop(tour.id, HopItineraryStop(id = "s1", title = "Stop 1", regionName = "R1"))
        val _ = controller.addStop(tour.id, HopItineraryStop(id = "s2", title = "Stop 2", regionName = "R2"))
        controller.startItinerary(tour.id)
        assertEquals(0, store.saveCount.get())
        assertEquals(2, controller.state.value.activeItinerary!!.stops.size)

        advanceUntilIdle()
        assertEquals(1, store.saveCount.get())
        assertEquals(2, store.load(accountScope).itineraries.first { it.id == tour.id }.stops.size)

        // clearAccount drops queued saves before deleting on disk.
        store.resetCounts()
        controller.renameItinerary(tour.id, "Dropped Rename")
        controller.clearAccount(accountScope)
        assertEquals(0, store.saveCount.get())
        assertEquals(0, store.clearAccountCount.get())
        assertFalse(controller.isAccountBound)

        advanceUntilIdle()
        assertEquals(0, store.saveCount.get())
        assertEquals(1, store.clearAccountCount.get())
        assertTrue(store.load(accountScope).itineraries.isEmpty())

        // clearGrid drops queued saves for that grid before purging on disk.
        controller.bindAccount(accountScope)
        advanceUntilIdle()
        store.resetCounts()
        val _ = controller.createItinerary("Dropped Grid Tour")
        controller.clearGrid("agni")
        assertEquals(0, store.saveCount.get())
        assertEquals(0, store.clearGridCount.get())

        advanceUntilIdle()
        assertEquals(0, store.saveCount.get())
        assertEquals(1, store.clearGridCount.get())
        assertTrue(store.load(accountScope).itineraries.isEmpty())
    }

    @Test
    fun asyncBindAccountIgnoresStaleHydrationAndDoesNotOverwriteLocalMutations() {
        val accountA = "agni_${"e".repeat(64)}"
        val accountB = "agni_${"f".repeat(64)}"
        val dir = tempFolder.newFolder("hop_async_stale")
        val seedStore = HopItineraryStore(dir)
        seedStore.save(
            accountA,
            HopItinerarySnapshot(
                itineraries = listOf(HopItinerary(id = "a1", name = "Account A Tour", stops = emptyList())),
            ),
        )
        seedStore.save(
            accountB,
            HopItinerarySnapshot(
                itineraries = listOf(HopItinerary(id = "b1", name = "Account B Disk Tour", stops = emptyList())),
            ),
        )

        val loadAStarted = CountDownLatch(1)
        val allowLoadAFinish = CountDownLatch(1)
        val loadBStarted = CountDownLatch(1)
        val allowLoadBFinish = CountDownLatch(1)
        val loadBDone = CountDownLatch(1)
        val callerThread = Thread.currentThread().name

        val gatedStore = CountingHopItineraryStore(
            storageDir = dir,
            onLoad = { scope ->
                if (scope == accountA) {
                    loadAStarted.countDown()
                    val _ = allowLoadAFinish.await(5, TimeUnit.SECONDS)
                } else if (scope == accountB) {
                    loadBStarted.countDown()
                    val _ = allowLoadBFinish.await(5, TimeUnit.SECONDS)
                }
            },
            onLoadFinished = { scope ->
                if (scope == accountB) {
                    loadBDone.countDown()
                }
            },
        )

        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "hop-io-test") }
        val dispatcher = executor.asCoroutineDispatcher()
        val ioScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val controller = HopItineraryController(
                store = gatedStore,
                activeGridScopeProvider = { "agni" },
                launchTeleport = {},
                cancelActiveTeleport = {},
                scope = ioScope,
                ioDispatcher = dispatcher,
            )

            controller.bindAccount(accountA)
            controller.ensureHydrated()
            assertTrue(loadAStarted.await(5, TimeUnit.SECONDS))

            // Switch to account B while account A's hydration is still running.
            controller.bindAccount(accountB)
            controller.ensureHydrated()
            allowLoadAFinish.countDown()

            // Wait for load(B) to start, apply a local edit before it finishes, then release load(B).
            assertTrue(loadBStarted.await(5, TimeUnit.SECONDS))
            val localTour = controller.createItinerary("Fresh Local Tour")
            allowLoadBFinish.countDown()
            assertTrue(loadBDone.await(5, TimeUnit.SECONDS))

            val drainLatch = CountDownLatch(1)
            executor.execute { drainLatch.countDown() }
            assertTrue(drainLatch.await(5, TimeUnit.SECONDS))

            assertEquals(listOf(localTour.id, "b1"), controller.state.value.itineraries.map { it.id })
            assertTrue(gatedStore.ioThreads.isNotEmpty())
            assertTrue(gatedStore.ioThreads.all { it != callerThread })
        } finally {
            ioScope.cancel()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    private class CountingHopItineraryStore(
        storageDir: File,
        private val onLoad: (String) -> Unit = {},
        private val onLoadFinished: (String) -> Unit = {},
    ) : HopItineraryStore(storageDir) {
        val loadCount = AtomicInteger(0)
        val saveCount = AtomicInteger(0)
        val clearAccountCount = AtomicInteger(0)
        val clearGridCount = AtomicInteger(0)
        val ioThreads = CopyOnWriteArrayList<String>()

        fun resetCounts() {
            loadCount.set(0)
            saveCount.set(0)
            clearAccountCount.set(0)
            clearGridCount.set(0)
            ioThreads.clear()
        }

        override fun load(accountScope: String): HopItinerarySnapshot {
            val _ = loadCount.incrementAndGet()
            val _ = ioThreads.add(Thread.currentThread().name)
            onLoad(accountScope)
            return try {
                super.load(accountScope)
            } finally {
                onLoadFinished(accountScope)
            }
        }

        override fun save(accountScope: String, snapshot: HopItinerarySnapshot) {
            val _ = saveCount.incrementAndGet()
            val _ = ioThreads.add(Thread.currentThread().name)
            super.save(accountScope, snapshot)
        }

        override fun clearAccount(accountScope: String) {
            val _ = clearAccountCount.incrementAndGet()
            val _ = ioThreads.add(Thread.currentThread().name)
            super.clearAccount(accountScope)
        }

        override fun clearGrid(gridCacheKey: String) {
            val _ = clearGridCount.incrementAndGet()
            val _ = ioThreads.add(Thread.currentThread().name)
            super.clearGrid(gridCacheKey)
        }
    }

    @Test
    fun huntStopArrivalAutoArmsAreaSearchAndPrizeClaimUpdatesProgress() {
        val dir = tempFolder.newFolder("hop_hunt_auto_arm")
        val store = HopItineraryStore(dir)
        var now = 20_000L

        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
        )
        controller.bindAccount("secondlife:alice.resident")

        val tour = controller.createItinerary(
            name = "Autumn Grid Hunt",
            eventEndsAtMs = 1_800_000_000_000L,
        )
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(
                id = "hunt-1",
                title = "Velvet Fox Booth",
                regionName = "Moonlit Market",
                x = 128,
                y = 64,
                z = 25,
                gridScope = "secondlife",
                clueText = "Check behind the lantern",
                primSearchKeyword = "Pumpkin #12",
                maxPriceLinden = 1,
            ),
        )
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(
                id = "hunt-2",
                title = "Starlight Plaza",
                regionName = "Starlight",
                x = 100,
                y = 100,
                z = 25,
                gridScope = "secondlife",
                primSearchKeyword = "Pumpkin #13",
                maxPriceLinden = 0,
            ),
        )
        controller.startItinerary(tour.id)
        assertTrue(controller.teleportToNextStop())

        // Arriving at Moonlit Market auto-arms Area Search for hunt-1 without explicitTrigger.
        controller.onTeleportSessionStateChanged(
            TeleportSessionState(
                attemptId = 10L,
                destination = "Moonlit Market",
                regionName = "Moonlit Market",
                phase = TeleportPhase.COMPLETED,
            ),
        )

        val stateAfterArrival = controller.state.value
        assertEquals("hunt-1", stateAfterArrival.arrivedStopId)
        assertEquals("hunt-1", stateAfterArrival.activeDisplayStop?.id)
        val armed = stateAfterArrival.armedHuntSearch
        assertNotNull(armed)
        assertEquals("hunt-1", armed!!.stopId)
        assertEquals("Pumpkin #12", armed.keyword)
        assertEquals(1, armed.maxPriceLinden)
        assertEquals("Check behind the lantern", armed.clueText)
        assertFalse(armed.explicitTrigger)

        // Claiming prize updates claimedPrizeCount while keeping arrived stop visible until Next.
        controller.toggleStopPrizeClaimed(tour.id, "hunt-1")
        val afterClaim = controller.state.value
        assertEquals(1, afterClaim.activeItinerary!!.claimedPrizeCount)
        assertTrue(afterClaim.activeItinerary!!.stops[0].prizeClaimed)
        assertEquals("hunt-1", afterClaim.activeDisplayStop?.id)
        assertEquals("hunt-2", afterClaim.activeItinerary!!.nextActionableStop()?.id)

        // Explicit Hunt Prim tap arms search with explicitTrigger = true.
        val explicitArmed = controller.armHuntPrimSearch(stopId = "hunt-2", explicitTrigger = true)
        assertNotNull(explicitArmed)
        assertTrue(explicitArmed!!.explicitTrigger)
        assertEquals("Pumpkin #13", explicitArmed.keyword)
        assertEquals(0, explicitArmed.maxPriceLinden)

        controller.clearArmedHuntSearch()
        assertNull(controller.state.value.armedHuntSearch)
    }

    @Test
    fun storeDecodesLegacyItineraryJsonWithoutHuntFields() {
        val dir = tempFolder.newFolder("hop_legacy_decode")
        val store = HopItineraryStore(dir)
        val legacyJson = """
            {
              "schemaVersion": 1,
              "activeItineraryId": "tour-legacy",
              "activePaused": false,
              "itineraries": [
                {
                  "id": "tour-legacy",
                  "name": "Classic Crawl",
                  "stops": [
                    {
                      "id": "s1",
                      "title": "Gallery One",
                      "regionName": "Ahern",
                      "x": 128,
                      "y": 128,
                      "z": 25,
                      "slurl": "secondlife://Ahern/128/128/25",
                      "gridScope": "secondlife",
                      "status": "PENDING"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val scope = "secondlife_legacy"
        val accountFile = File(dir, "secondlife/hop_itineraries_${scope.hashCode()}.json")
        // Verify codec directly via store save/load round-trip and HopItineraryStoreCodec.decode.
        val decoded = requireNotNull(HopItineraryStore.decode(legacyJson))
        assertEquals(1, decoded.itineraries.size)
        val itinerary = decoded.itineraries.single()
        assertNull(itinerary.eventEndsAtMs)
        assertFalse(itinerary.isHunt)
        val stop = itinerary.stops.single()
        assertNull(stop.clueText)
        assertNull(stop.primSearchKeyword)
        assertNull(stop.maxPriceLinden)
        assertFalse(stop.prizeClaimed)
        assertNull(stop.eventEndsAtMs)
        assertFalse(accountFile.exists())
        // Round-trip save/load preserves hunt fields cleanly.
        store.save(scope, decoded)
        assertEquals(1, store.load(scope).itineraries.size)
    }
}
