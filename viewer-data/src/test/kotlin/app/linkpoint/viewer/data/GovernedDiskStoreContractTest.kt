package app.linkpoint.viewer.data

import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class GovernedDiskStoreContractTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val activeScope = "secondlife_${"a".repeat(64)}"
    private val olderInactiveScope = "osgrid_${"b".repeat(64)}"
    private val newerInactiveScope = "kitely_${"c".repeat(64)}"

    private fun setDirMtime(dir: File, mtimeMs: Long) {
        dir.listFiles().orEmpty().forEach { child ->
            val _ = child.setLastModified(mtimeMs)
        }
        val _ = dir.setLastModified(mtimeMs)
    }

    @Test
    fun rentLeaseStoreEnforcesPerAccountCapGlobalByteCapAndReclaimsInactiveFirst() {
        val root = tempFolder.newFolder("rent_leases")
        val perAccountStore = RentLeaseStore(
            rootDir = root,
            maxLeasesPerAccount = 3,
            maxTotalBytes = 1024L * 1024L,
        )
        val governed: GovernedDiskStore = perAccountStore
        assertTrue(governed.maxTotalBytes > 0L)

        for (i in 1..5) {
            val _ = perAccountStore.upsert(
                activeScope,
                RentLeaseRecord(
                    id = "lease-$i",
                    rentBoxName = "Box $i",
                    regionName = "Region $i",
                    expiryTimeUtcMs = i * 1_000_000L,
                    updatedAtUtcMs = i * 1000L,
                ),
            )
        }
        val kept = perAccountStore.loadAll(activeScope)
        assertEquals(3, kept.size)
        assertEquals(listOf("lease-3", "lease-4", "lease-5"), kept.map { it.id })

        // Global cross-account byte cap & active-account protection on Tier 4 reclaim.
        val capRoot = tempFolder.newFolder("rent_leases_cap")
        val capStore = RentLeaseStore(
            rootDir = capRoot,
            maxLeasesPerAccount = 50,
            maxTotalBytes = 1200L,
        )
        val _ = capStore.upsert(
            olderInactiveScope,
            RentLeaseRecord(
                id = "old-1",
                rentBoxName = "Old Rent Box",
                notes = "x".repeat(300),
                expiryTimeUtcMs = 1_000_000L,
            ),
        )
        setDirMtime(capStore.dirForAccount(olderInactiveScope), 1_000L)

        val _ = capStore.upsert(
            newerInactiveScope,
            RentLeaseRecord(
                id = "mid-1",
                rentBoxName = "Mid Rent Box",
                notes = "y".repeat(300),
                expiryTimeUtcMs = 2_000_000L,
            ),
        )
        setDirMtime(capStore.dirForAccount(newerInactiveScope), 2_000L)

        val _ = capStore.upsert(
            activeScope,
            RentLeaseRecord(
                id = "active-1",
                rentBoxName = "Active Rent Box",
                notes = "z".repeat(300),
                expiryTimeUtcMs = 3_000_000L,
            ),
        )
        assertTrue(
            "Total bytes (${capStore.totalBytesOnDisk()}) must stay within global cap (${capStore.maxTotalBytes})",
            capStore.totalBytesOnDisk() <= capStore.maxTotalBytes,
        )
        assertTrue("Active account lease must survive write-time cap eviction", capStore.loadAll(activeScope).isNotEmpty())
        assertTrue("Oldest inactive account should be evicted first", capStore.loadAll(olderInactiveScope).isEmpty())

        // Tier 4 reclaim targeting all remaining bytes frees active account too when needed.
        val totalBefore = capStore.totalBytesOnDisk()
        assertTrue(totalBefore > 0L)
        val reclaimed = capStore.reclaimBytes(totalBefore, protectedAccountScope = activeScope)
        assertTrue(reclaimed.bytesFreed >= totalBefore)
        assertEquals(0L, capStore.totalBytesOnDisk())
    }

    @Test
    fun hopItineraryStoreEnforcesGlobalByteCapAndReclaimsInactiveBeforeActive() {
        val root = tempFolder.newFolder("hop_itineraries")
        val store = HopItineraryStore(storageDir = root, maxTotalBytes = 1024L * 1024L)
        val governed: GovernedDiskStore = store
        assertTrue(governed.maxTotalBytes > 0L)

        fun makeSnapshot(prefix: String, count: Int): HopItinerarySnapshot = HopItinerarySnapshot(
            itineraries = (1..count).map { idx ->
                HopItinerary(
                    id = "$prefix-$idx",
                    name = "$prefix Tour $idx ${"a".repeat(80)}",
                    stops = listOf(
                        HopItineraryStop(
                            id = "$prefix-stop-$idx",
                            title = "Stop $idx",
                            regionName = "Region $idx",
                        ),
                    ),
                    createdAtMs = idx * 100L,
                    updatedAtMs = idx * 100L,
                )
            },
        )

        store.save(olderInactiveScope, makeSnapshot("old", 2))
        setDirMtime(store.dirForAccount(olderInactiveScope)!!, 1_000L)
        store.save(activeScope, makeSnapshot("active", 3))
        setDirMtime(store.dirForAccount(activeScope)!!, 5_000L)

        val inactiveBytes = File(store.dirForAccount(olderInactiveScope)!!, HopItineraryStore.ITINERARIES_FILENAME).length()
        val firstPass = store.reclaimBytes(inactiveBytes, protectedAccountScope = activeScope)
        assertTrue(firstPass.bytesFreed >= inactiveBytes)
        assertTrue(store.load(olderInactiveScope).itineraries.isEmpty())
        assertEquals(3, store.load(activeScope).itineraries.size)

        val remainingBytes = store.totalBytesOnDisk()
        val secondPass = store.reclaimBytes(remainingBytes, protectedAccountScope = activeScope)
        assertTrue(secondPass.bytesFreed >= remainingBytes)
        assertEquals(0L, store.totalBytesOnDisk())

        // Write-time global cap test.
        val capStore = HopItineraryStore(storageDir = tempFolder.newFolder("hop_cap"), maxTotalBytes = 1500L)
        capStore.save(olderInactiveScope, makeSnapshot("old", 2))
        setDirMtime(capStore.dirForAccount(olderInactiveScope)!!, 1_000L)
        capStore.save(activeScope, makeSnapshot("active", 2))
        assertTrue(capStore.totalBytesOnDisk() <= capStore.maxTotalBytes)
    }

    @Test
    fun shoppingWishlistStoreAccountsBytesEnforcesCapAndRunsPostLockCallback() {
        val root = tempFolder.newFolder("shopping_wishlists")
        val store = ShoppingWishlistStore(storageDir = root, maxTotalBytes = 1024L * 1024L)
        val governed: GovernedDiskStore = store
        assertTrue(governed.maxTotalBytes > 0L)

        fun makeSnapshot(prefix: String, count: Int): ShoppingWishlistSnapshot = ShoppingWishlistSnapshot(
            items = (1..count).map { idx ->
                ShoppingWishlistItem(
                    id = "$prefix-$idx",
                    title = "$prefix Item $idx ${"w".repeat(60)}",
                    creatorName = "Creator $idx",
                    priceLinden = idx * 100,
                    regionName = "ShopRegion",
                    createdAtMs = idx * 100L,
                    updatedAtMs = idx * 100L,
                )
            },
        )

        store.save(olderInactiveScope, makeSnapshot("old", 2))
        setDirMtime(store.dirForAccount(olderInactiveScope)!!, 1_000L)
        store.save(activeScope, makeSnapshot("active", 3))
        setDirMtime(store.dirForAccount(activeScope)!!, 5_000L)

        assertTrue(store.totalBytesOnDisk() > 0L)
        assertEquals(store.totalBytesOnDisk(), store.perGridBytesOnDisk().values.sum() + store.sharedLegacyBytesOnDisk())

        val callbackRanOffLock = AtomicBoolean(false)
        val totalBefore = store.totalBytesOnDisk()
        val result = store.reclaimBytes(
            bytesToFree = totalBefore,
            protectedAccountScope = activeScope,
            onReclaimed = {
                // Verify store lock is NOT held when callback runs by invoking a lock-acquiring read on another thread.
                val latch = CountDownLatch(1)
                val worker = Thread {
                    val _ = store.totalBytesOnDisk()
                    latch.countDown()
                }
                worker.start()
                assertTrue("Store lock must be released before onReclaimed runs", latch.await(2, TimeUnit.SECONDS))
                callbackRanOffLock.set(true)
            },
        )
        assertTrue(result.bytesFreed >= totalBefore)
        assertTrue(callbackRanOffLock.get())
        assertEquals(0L, store.totalBytesOnDisk())

        val capStore = ShoppingWishlistStore(storageDir = tempFolder.newFolder("wishlist_cap"), maxTotalBytes = 1200L)
        capStore.save(olderInactiveScope, makeSnapshot("old", 2))
        setDirMtime(capStore.dirForAccount(olderInactiveScope)!!, 1_000L)
        capStore.save(activeScope, makeSnapshot("active", 2))
        assertTrue(capStore.totalBytesOnDisk() <= capStore.maxTotalBytes)
    }

    @Test
    fun streamLibraryStoreEnforcesGlobalByteCapBumpsEpochAndRunsPostLockCallback() {
        val file = File(tempFolder.newFolder("stream_lib"), "stream_library.json")
        val store = StreamLibraryStore(storageFile = file, maxTotalBytes = 900L)
        val governed: GovernedDiskStore = store
        assertTrue(governed.maxTotalBytes > 0L)

        val bookmarks = (1..8).map { idx ->
            StreamBookmark(
                id = "bm-$idx",
                label = "Station $idx ${"s".repeat(40)}",
                url = "https://stream$idx.example.com/live",
                createdAtMs = idx * 1000L,
                lastPlayedAtMs = idx * 1000L,
            )
        }
        assertTrue(store.save(StreamLibrarySnapshot(bookmarks = bookmarks)))
        assertTrue(
            "StreamLibraryStore bytes (${store.totalBytesOnDisk()}) must respect maxTotalBytes (${store.maxTotalBytes})",
            store.totalBytesOnDisk() <= store.maxTotalBytes,
        )
        val afterCap = store.load().bookmarks
        assertTrue(afterCap.isNotEmpty())
        assertTrue("Newest bookmark should be retained after cap trim", afterCap.any { it.id == "bm-8" })

        val staleEpoch = store.reclamationEpoch()
        val callbackRanOffLock = AtomicBoolean(false)
        val beforeBytes = store.totalBytesOnDisk()
        val purged = store.reclaimBytes(beforeBytes) { remaining ->
            val latch = CountDownLatch(1)
            val worker = Thread {
                val _ = store.totalBytesOnDisk()
                latch.countDown()
            }
            worker.start()
            assertTrue("Store lock must be released before onReclaimed runs", latch.await(2, TimeUnit.SECONDS))
            assertTrue(remaining.bookmarks.isEmpty())
            callbackRanOffLock.set(true)
        }
        assertTrue(purged.bytesFreed >= beforeBytes)
        assertTrue(callbackRanOffLock.get())
        assertEquals(0L, store.totalBytesOnDisk())
        assertTrue(store.reclamationEpoch() > staleEpoch)

        // Stale in-flight save with pre-reclamation epoch must be rejected so it cannot resurrect reclaimed file.
        assertFalse(store.save(StreamLibrarySnapshot(bookmarks = bookmarks), expectedReclamationEpoch = staleEpoch))
        assertEquals(0L, store.totalBytesOnDisk())
    }

    @Test
    fun spatialPinStoreEnforcesGlobalByteCapUpdatesRevisionAndProtectsActiveAccount() {
        val root = tempFolder.newFolder("spatial_pins")
        val store = SpatialPinStore(rootDir = root, maxTotalBytes = 1024L * 1024L)
        val governed: GovernedDiskStore = store
        assertTrue(governed.maxTotalBytes > 0L)

        val _ = store.upsertPin(
            olderInactiveScope,
            SpatialPin(
                id = UUID.randomUUID(),
                gridScope = "osgrid",
                regionName = "OldRegion",
                x = 10f,
                y = 20f,
                z = 30f,
                title = "Old Pin",
                note = "n".repeat(120),
                createdAtEpochMs = 100L,
                updatedAtEpochMs = 100L,
            ),
        )
        setDirMtime(store.accountDirectory(olderInactiveScope), 1_000L)

        val activePin1 = SpatialPin(
            id = UUID.randomUUID(),
            gridScope = "secondlife",
            regionName = "ActiveRegion",
            x = 10f,
            y = 20f,
            z = 30f,
            title = "Active Pin 1",
            note = "a".repeat(120),
            createdAtEpochMs = 100L,
            updatedAtEpochMs = 100L,
        )
        val activePin2 = activePin1.copy(id = UUID.randomUUID(), title = "Active Pin 2", updatedAtEpochMs = 200L)
        val _ = store.upsertPin(activeScope, activePin1)
        val _ = store.upsertPin(activeScope, activePin2)
        setDirMtime(store.accountDirectory(activeScope), 5_000L)

        val revBefore = store.revision.value
        val inactiveSize = store.indexFile(olderInactiveScope).length()
        val firstReclaim = store.reclaimBytes(inactiveSize, protectedAccountScope = activeScope)
        assertTrue(firstReclaim.bytesFreed >= inactiveSize)
        assertTrue(store.revision.value > revBefore)
        assertTrue(store.loadPins(olderInactiveScope).isEmpty())
        assertEquals(2, store.loadPins(activeScope).size)

        val revMid = store.revision.value
        val rest = store.totalBytesOnDisk()
        val secondReclaim = store.reclaimBytes(rest, protectedAccountScope = activeScope)
        assertTrue(secondReclaim.bytesFreed >= rest)
        assertTrue(store.revision.value > revMid)
        assertEquals(0L, store.totalBytesOnDisk())

        // Write-time global cap test.
        val capStore = SpatialPinStore(rootDir = tempFolder.newFolder("pins_cap"), maxTotalBytes = 350L)
        val _ = capStore.upsertPin(olderInactiveScope, activePin1)
        setDirMtime(capStore.accountDirectory(olderInactiveScope), 1_000L)
        val _ = capStore.upsertPin(activeScope, activePin2)
        assertTrue(capStore.totalBytesOnDisk() <= capStore.maxTotalBytes)
    }

    @Test
    fun performanceDeckStoreInvalidatesWriteEpochsUpdatesRevisionAndEnforcesCap() {
        val root = tempFolder.newFolder("perf_deck")
        val store = PerformanceDeckStore(rootDir = root, maxTotalBytes = 1024L * 1024L)
        val governed: GovernedDiskStore = store
        assertTrue(governed.maxTotalBytes > 0L)

        val customConfig = PerformanceDeckConfig(
            announceChannel = 7,
            autoAnnounceEnabled = true,
            trackTemplate = "Live: {track} ${"t".repeat(100)}",
        )
        assertTrue(store.save(olderInactiveScope, customConfig))
        setDirMtime(store.accountDirectory(olderInactiveScope), 1_000L)
        assertTrue(store.save(activeScope, customConfig))
        setDirMtime(store.accountDirectory(activeScope), 5_000L)

        val staleInactiveEpoch = store.reserveWriteEpoch(olderInactiveScope)
        val revBefore = store.revision.value
        val inactiveBytes = store.configFile(olderInactiveScope).length()
        val reclaimedScopes = ArrayList<String>()
        val result = store.reclaimBytes(
            bytesToFree = inactiveBytes,
            protectedAccountScope = activeScope,
            onAccountReclaimed = { scope ->
                val latch = CountDownLatch(1)
                val worker = Thread {
                    val _ = store.totalBytesOnDisk()
                    latch.countDown()
                }
                worker.start()
                assertTrue(latch.await(2, TimeUnit.SECONDS))
                val _ = reclaimedScopes.add(scope)
            },
        )
        assertTrue(result.bytesFreed >= inactiveBytes)
        assertTrue(store.revision.value > revBefore)
        assertEquals(listOf(PerformanceDeckStore.sanitizeScope(olderInactiveScope)), reclaimedScopes)
        assertTrue(store.configFile(activeScope).isFile)

        // Stale in-flight save with pre-reclamation WriteEpoch must fail so reclaimed file is not resurrected.
        assertFalse(store.save(olderInactiveScope, customConfig, expectedEpoch = staleInactiveEpoch))
        assertFalse(store.configFile(olderInactiveScope).exists())

        // Write-time global cap test.
        val capStore = PerformanceDeckStore(rootDir = tempFolder.newFolder("perf_cap"), maxTotalBytes = 700L)
        assertTrue(capStore.save(olderInactiveScope, customConfig))
        setDirMtime(capStore.accountDirectory(olderInactiveScope), 1_000L)
        assertTrue(capStore.save(activeScope, customConfig))
        assertTrue(capStore.totalBytesOnDisk() <= capStore.maxTotalBytes)
    }

    @Test
    fun gestureSoundboardStoreEnforcesGlobalByteCapUpdatesRevisionAndProtectsActive() {
        val root = tempFolder.newFolder("gesture_soundboard")
        val store = GestureSoundboardStore(rootDir = root, maxTotalBytes = 1024L * 1024L)
        val governed: GovernedDiskStore = store
        assertTrue(governed.maxTotalBytes > 0L)

        val g1 = UUID.randomUUID()
        val g2 = UUID.randomUUID()
        val _ = store.setFavorite(olderInactiveScope, g1, true)
        val _ = store.recordUsage(olderInactiveScope, g1, 1_000L)
        setDirMtime(File(root, GestureSoundboardStore.sanitizeScope(olderInactiveScope)), 1_000L)

        val _ = store.setFavorite(activeScope, g1, true)
        val _ = store.setFavorite(activeScope, g2, true)
        val _ = store.recordUsage(activeScope, g1, 5_000L)
        setDirMtime(File(root, GestureSoundboardStore.sanitizeScope(activeScope)), 5_000L)

        val revBefore = store.revision.value
        val inactiveBytes = File(File(root, GestureSoundboardStore.sanitizeScope(olderInactiveScope)), GestureSoundboardStore.FILE_NAME).length()
        val pass1 = store.reclaimBytes(inactiveBytes, protectedAccountScope = activeScope)
        assertTrue(pass1.bytesFreed >= inactiveBytes)
        assertTrue(store.revision.value > revBefore)
        assertTrue(store.load(olderInactiveScope).favoriteIds.isEmpty())
        assertEquals(2, store.load(activeScope).favoriteIds.size)

        val remaining = store.totalBytesOnDisk()
        val pass2 = store.reclaimBytes(remaining, protectedAccountScope = activeScope)
        assertTrue(pass2.bytesFreed >= remaining)
        assertEquals(0L, store.totalBytesOnDisk())

        // Write-time global cap test.
        val capRoot = tempFolder.newFolder("soundboard_cap")
        val capStore = GestureSoundboardStore(rootDir = capRoot, maxTotalBytes = 250L)
        val _ = capStore.setFavorite(olderInactiveScope, g1, true)
        setDirMtime(capRoot, 1_000L)
        val _ = capStore.setFavorite(activeScope, g2, true)
        assertTrue(capStore.totalBytesOnDisk() <= capStore.maxTotalBytes)
    }

    @Test
    fun scriptDialogShortcutsStoreEnforcesGlobalByteCapUpdatesRevisionAndProtectsActive() {
        val root = tempFolder.newFolder("script_shortcuts")
        val store = ScriptDialogShortcutsStore(rootDir = root, maxTotalBytes = 1024L * 1024L)
        val governed: GovernedDiskStore = store
        assertTrue(governed.maxTotalBytes > 0L)

        val objId = UUID.randomUUID()
        val _ = store.togglePinnedButton(olderInactiveScope, objId, "OldHUD", null, "Reset", nowMs = 1_000L)
        setDirMtime(store.accountDirectory(olderInactiveScope), 1_000L)

        val _ = store.togglePinnedButton(activeScope, objId, "ActiveHUD", null, "Btn1", nowMs = 2_000L)
        val _ = store.saveMacro(
            activeScope,
            ScriptDialogMacro(
                id = UUID.randomUUID(),
                name = "Dance",
                objectId = objId,
                objectName = "ActiveHUD",
                ownerId = null,
                steps = listOf(ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Go")),
                updatedAtEpochMs = 3_000L,
            ),
        )
        setDirMtime(store.accountDirectory(activeScope), 5_000L)

        val revBefore = store.revision.value
        val inactiveBytes = store.indexFile(olderInactiveScope).length()
        val pass1 = store.reclaimBytes(inactiveBytes, protectedAccountScope = activeScope)
        assertTrue(pass1.bytesFreed >= inactiveBytes)
        assertTrue(store.revision.value > revBefore)
        assertTrue(store.loadForDialog(olderInactiveScope, objId, "OldHUD", null).pinnedButtons.isEmpty())
        assertEquals(1, store.loadForDialog(activeScope, objId, "ActiveHUD", null).pinnedButtons.size)

        val remaining = store.totalBytesOnDisk()
        val pass2 = store.reclaimBytes(remaining, protectedAccountScope = activeScope)
        assertTrue(pass2.bytesFreed >= remaining)
        assertEquals(0L, store.totalBytesOnDisk())

        // Write-time global cap test.
        val capStore = ScriptDialogShortcutsStore(rootDir = tempFolder.newFolder("shortcuts_cap"), maxTotalBytes = 250L)
        val _ = capStore.togglePinnedButton(olderInactiveScope, objId, "OldHUD", null, "Reset", nowMs = 1_000L)
        setDirMtime(capStore.accountDirectory(olderInactiveScope), 1_000L)
        val _ = capStore.togglePinnedButton(activeScope, objId, "ActiveHUD", null, "Btn1", nowMs = 2_000L)
        assertTrue(capStore.totalBytesOnDisk() <= capStore.maxTotalBytes)
    }
}
