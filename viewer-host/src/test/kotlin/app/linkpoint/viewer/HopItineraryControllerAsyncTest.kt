package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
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
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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
class HopItineraryControllerAsyncTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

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
            HopItineraryStop(
                id = "cross-1",
                title = "OSGrid Plaza",
                regionName = "Wright Plaza",
                gridScope = "hg.osgrid.org:80",
            ),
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

            val drainHydration = CountDownLatch(1)
            executor.execute { drainHydration.countDown() }
            assertTrue(drainHydration.await(5, TimeUnit.SECONDS))
            val drainSave = CountDownLatch(1)
            executor.execute { drainSave.countDown() }
            assertTrue(drainSave.await(5, TimeUnit.SECONDS))

            assertEquals(listOf(localTour.id, "b1"), controller.state.value.itineraries.map { it.id })
            assertEquals(listOf(localTour.id, "b1"), seedStore.load(accountB).itineraries.map { it.id })
            assertTrue(gatedStore.ioThreads.isNotEmpty())
            assertTrue(gatedStore.ioThreads.all { it != callerThread })
        } finally {
            ioScope.cancel()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun clearAccountAndAwaitAndClearGridAndAwaitWaitForInFlightSavesAndLeaveZeroFilesOnDisk() {
        val gridKey = "custom-grid-1234567890abcdef"
        val accountScope = "${gridKey}_${"a".repeat(64)}"
        val dir = tempFolder.newFolder("hop_clear_await")

        val saveStarted = CountDownLatch(1)
        val allowSaveFinish = CountDownLatch(1)
        val gatedStore = CountingHopItineraryStore(
            storageDir = dir,
            onSave = {
                saveStarted.countDown()
                val _ = allowSaveFinish.await(5, TimeUnit.SECONDS)
            },
        )

        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "hop-clear-await-io") }
        val dispatcher = executor.asCoroutineDispatcher()
        val ioScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val controller = HopItineraryController(
                store = gatedStore,
                activeGridScopeProvider = { gridKey },
                launchTeleport = {},
                cancelActiveTeleport = {},
                scope = ioScope,
                ioDispatcher = dispatcher,
            )

            // 1) In-flight persistSnapshotLocked finishes before clearAccountAndAwait deletes the file.
            controller.bindAccount(accountScope)
            val _ = controller.createItinerary("In-Flight Account Tour")
            assertTrue(saveStarted.await(5, TimeUnit.SECONDS))

            runBlocking {
                val clearDeferred = async {
                    controller.clearAccountAndAwait(accountScope)
                }
                // Release the slow in-flight save; clearAccountAndAwait must run after it on serializedIoDispatcher.
                allowSaveFinish.countDown()
                clearDeferred.await()
            }

            assertFalse(controller.isAccountBound)
            assertTrue(controller.state.value.itineraries.isEmpty())
            assertEquals(1, gatedStore.saveCount.get())
            assertEquals(1, gatedStore.clearAccountCount.get())
            assertTrue(gatedStore.load(accountScope).itineraries.isEmpty())
            assertTrue(gatedStore.perGridBytesOnDisk().isEmpty())

            // 2) Slow in-flight save finishes before clearGridAndAwait deletes the grid directory.
            val gridSaveStarted = CountDownLatch(1)
            val allowGridSaveFinish = CountDownLatch(1)
            val gridStore = CountingHopItineraryStore(
                storageDir = tempFolder.newFolder("hop_clear_grid_await"),
                onSave = {
                    gridSaveStarted.countDown()
                    val _ = allowGridSaveFinish.await(5, TimeUnit.SECONDS)
                },
            )
            val gridController = HopItineraryController(
                store = gridStore,
                activeGridScopeProvider = { gridKey },
                launchTeleport = {},
                cancelActiveTeleport = {},
                scope = ioScope,
                ioDispatcher = dispatcher,
            )

            gridController.bindAccount(accountScope)
            val _ = gridController.createItinerary("In-Flight Grid Tour")
            assertTrue(gridSaveStarted.await(5, TimeUnit.SECONDS))

            runBlocking {
                val clearDeferred = async {
                    gridController.clearGridAndAwait(gridKey)
                }
                allowGridSaveFinish.countDown()
                clearDeferred.await()
            }

            assertFalse(gridController.isAccountBound)
            assertTrue(gridController.state.value.itineraries.isEmpty())
            assertEquals(1, gridStore.saveCount.get())
            assertEquals(1, gridStore.clearGridCount.get())
            assertTrue(gridStore.load(accountScope).itineraries.isEmpty())
            assertTrue(gridStore.perGridBytesOnDisk().isEmpty())
        } finally {
            ioScope.cancel()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun unhydratedMutationsAndDirectMutatorsPreserveSeededDiskToursInOneWrite() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CountingHopItineraryStore(tempFolder.newFolder("hop_unhydrated_direct"))
        val accountScope = "agni_${"7".repeat(64)}"
        val seededTour = HopItinerary(
            id = "disk-tour-1",
            name = "Seeded Disk Tour",
            stops = listOf(HopItineraryStop(id = "disk-stop-1", title = "Disk Stop", regionName = "DiskSim")),
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
        )
        store.save(accountScope, HopItinerarySnapshot(itineraries = listOf(seededTour)))
        store.resetCounts()

        var now = 20_000L
        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
            scope = this,
            ioDispatcher = dispatcher,
        )
        controller.bindAccount(accountScope)

        // Mutate before hydration via createItinerary, addStop, importTourWithResult, and undo/restore helpers.
        val created = controller.createItinerary("Local Created")
        val addedStop = HopItineraryStop(id = "local-stop-1", title = "Local Stop", regionName = "LocalSim")
        val _ = controller.addStop(created.id, addedStop)
        val imported = controller.importTourWithResult(
            DecodedHopTour(
                name = "Imported While Unhydrated",
                stops = listOf(HopItineraryStop(id = "imp-1", title = "Import Stop", regionName = "ImportSim")),
            ),
        )
        assertFalse(imported.stagedForNextLogin)

        val deletedStop = controller.removeStopWithUndo(created.id, addedStop.id)
        assertNotNull(deletedStop)
        assertTrue(controller.restoreStop(deletedStop!!))

        val deletedTour = controller.deleteItineraryWithUndo(created.id)
        assertNotNull(deletedTour)
        assertTrue(controller.restoreItinerary(deletedTour!!))

        assertEquals(0, store.loadCount.get())
        assertEquals(0, store.saveCount.get())

        advanceUntilIdle()
        assertEquals(1, store.loadCount.get())
        assertEquals(1, store.saveCount.get())
        val expectedIds = setOf(seededTour.id, created.id, imported.itinerary.id)
        assertEquals(expectedIds, controller.state.value.itineraries.map { it.id }.toSet())
        assertEquals(expectedIds, store.load(accountScope).itineraries.map { it.id }.toSet())
        assertEquals(
            listOf(addedStop.id),
            controller.state.value.itineraries.first { it.id == created.id }.stops.map { it.id },
        )

        // Aggressive trim dehydrates; mutating again without opening panel still preserves all disk tours.
        store.resetCounts()
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(controller.state.value.itineraries.isEmpty())
        val postTrim = controller.createItinerary("Post Trim Tour")
        advanceUntilIdle()
        assertEquals(1, store.loadCount.get())
        assertEquals(1, store.saveCount.get())
        val expectedAfterTrim = expectedIds + postTrim.id
        assertEquals(expectedAfterTrim, controller.state.value.itineraries.map { it.id }.toSet())
        assertEquals(expectedAfterTrim, store.load(accountScope).itineraries.map { it.id }.toSet())
    }

    @Test
    fun onTeleportSessionStateChangedBeforeHydrationMarksStopVisitedAndDropsOnAccountSwitch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CountingHopItineraryStore(tempFolder.newFolder("hop_unhydrated_arrival"))
        val accountA = "agni_${"8".repeat(64)}"
        val accountB = "agni_${"9".repeat(64)}"
        val activeTour = HopItinerary(
            id = "active-tour-1",
            name = "Active Disk Tour",
            stops = listOf(
                HopItineraryStop(
                    id = "stop-shop",
                    title = "Shop Stop",
                    regionName = "ShopSim",
                    status = HopStopStatus.PENDING,
                ),
            ),
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
        )
        store.save(
            accountA,
            HopItinerarySnapshot(
                itineraries = listOf(activeTour),
                activeItineraryId = activeTour.id,
                activePaused = false,
            ),
        )
        store.resetCounts()

        var now = 30_000L
        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            clock = { now++ },
            scope = this,
            ioDispatcher = dispatcher,
        )
        controller.bindAccount(accountA)

        // Arrival event fires before hydration completes.
        controller.onTeleportSessionStateChanged(
            TeleportSessionState(
                phase = TeleportPhase.COMPLETED,
                destination = "ShopSim",
                regionName = "ShopSim",
                attemptId = 42L,
            ),
        )
        assertEquals(0, store.loadCount.get())
        assertEquals(0, store.saveCount.get())

        advanceUntilIdle()
        assertEquals(1, store.loadCount.get())
        assertEquals(1, store.saveCount.get())
        assertEquals(
            HopStopStatus.VISITED,
            controller.state.value.itineraries.single().stops.single().status,
        )
        assertEquals(
            HopStopStatus.VISITED,
            store.load(accountA).itineraries.single().stops.single().status,
        )

        // Reset disk to PENDING and verify switching accounts before hydration drops the queued arrival.
        store.save(
            accountA,
            HopItinerarySnapshot(
                itineraries = listOf(activeTour),
                activeItineraryId = activeTour.id,
                activePaused = false,
            ),
        )
        store.resetCounts()
        controller.reset()
        controller.bindAccount(accountA)
        controller.onTeleportSessionStateChanged(
            TeleportSessionState(
                phase = TeleportPhase.COMPLETED,
                destination = "ShopSim",
                regionName = "ShopSim",
                attemptId = 43L,
            ),
        )
        controller.bindAccount(accountB)
        advanceUntilIdle()
        assertEquals(
            HopStopStatus.PENDING,
            store.load(accountA).itineraries.single().stops.single().status,
        )
    }

    private class CountingHopItineraryStore(
        storageDir: File,
        private val onLoad: (String) -> Unit = {},
        private val onLoadFinished: (String) -> Unit = {},
        private val onSave: () -> Unit = {},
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
            onSave()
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
}
