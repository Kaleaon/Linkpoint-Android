package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.PurgeReason
import app.linkpoint.core.model.HypergridPassportEntry
import app.linkpoint.core.model.HypergridPassportSnapshot
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

/**
 * Verifies global byte cap enforcement on write and Tier 4 (`LOW_DISK_SPACE`) emergency
 * reclamation across all bounded persistent stores in `:viewer-data`, including active-account
 * protection, in-memory cache/revision invalidation, and `GroupNoticeComposerStore` status priority.
 */
class BoundedStoreGovernanceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val oldAccount = "agni_1111111111111111"
    private val midAccount = "osgrid_2222222222222222"
    private val activeAccount = "agni_3333333333333333"

    @Test
    fun hopItineraryStoreEnforcesGlobalByteCapAndReclaimsInactiveFirst() {
        val dir = tempFolder.newFolder("hop_itineraries")
        val seedStore = HopItineraryStore(dir)
        val snap = HopItinerarySnapshot(
            itineraries = listOf(
                HopItinerary(
                    id = "it-1",
                    name = "Tour ${"a".repeat(200)}",
                    stops = listOf(HopItineraryStop(id = "s-1", title = "Stop 1", regionName = "Sand")),
                ),
            ),
        )
        seedStore.save(oldAccount, snap)
        val singleSize = seedStore.totalBytesOnDisk()
        assertTrue(singleSize > 0L)

        // Cap sized to hold ~2 accounts so writing a 3rd evicts the oldest inactive account.
        val boundedDir = tempFolder.newFolder("hop_itineraries_bounded")
        val store = HopItineraryStore(boundedDir, maxTotalBytes = singleSize * 2L + 64L)
        store.save(oldAccount, snap)
        touchDirFiles(boundedDir, 1_000L)
        store.save(midAccount, snap)
        touchDirFiles(File(boundedDir, "osgrid"), 2_000L)
        store.save(activeAccount, snap)

        assertTrue(
            "Global byte cap must bound total bytes across accounts",
            store.totalBytesOnDisk() <= store.maxTotalBytes,
        )
        assertTrue("Oldest inactive account should be evicted by cap", store.load(oldAccount).itineraries.isEmpty())
        assertEquals(1, store.load(activeAccount).itineraries.size)

        // Tier 4 reclamation protects activeAccount until inactive accounts are exhausted.
        val partial = store.reclaimBytes(bytesToFree = singleSize / 2L, activeAccountScope = activeAccount)
        assertTrue(partial.bytesFreed >= singleSize / 2L)
        assertEquals(1, store.load(activeAccount).itineraries.size)
        assertTrue(store.load(midAccount).itineraries.isEmpty())

        // Once inactive scopes are exhausted, Tier 4 falls back to activeAccount.
        val fallback = store.reclaimBytes(bytesToFree = singleSize, activeAccountScope = activeAccount)
        assertTrue(fallback.bytesFreed >= singleSize)
        assertTrue(store.load(activeAccount).itineraries.isEmpty())
    }

    @Test
    fun rentLeaseStoreEnforcesGlobalByteCapAndReclaimsInactiveFirst() {
        val dir = tempFolder.newFolder("rent_leases")
        val lease = RentLeaseRecord(
            id = "lease-1",
            rentBoxName = "Parcel Box ${"r".repeat(250)}",
            regionName = "Bay City",
            expiryTimeUtcMs = 1_700_000_000_000L,
        )
        val probe = RentLeaseStore(tempFolder.newFolder("rent_probe"))
        val _ = probe.upsert(oldAccount, lease)
        val singleSize = probe.totalBytesOnDisk()
        assertTrue(singleSize > 0L)

        val store = RentLeaseStore(dir, maxTotalBytes = singleSize * 2L + 64L)
        val _ = store.upsert(oldAccount, lease)
        touchDirFiles(dir, 1_000L)
        val _ = store.upsert(midAccount, lease)
        touchDirFiles(File(dir, "osgrid"), 2_000L)
        val _ = store.upsert(activeAccount, lease)

        assertTrue(store.totalBytesOnDisk() <= store.maxTotalBytes)
        assertTrue(store.loadAll(oldAccount).isEmpty())
        assertEquals(1, store.loadAll(activeAccount).size)

        val partial = store.reclaimBytes(singleSize / 2L, activeAccountScope = activeAccount)
        assertTrue(partial.bytesFreed > 0L)
        assertEquals(1, store.loadAll(activeAccount).size)

        val fallback = store.reclaimBytes(singleSize * 2L, activeAccountScope = activeAccount)
        assertTrue(fallback.bytesFreed > 0L)
        assertTrue(store.loadAll(activeAccount).isEmpty())
    }

    @Test
    fun spatialPinStoreEnforcesCapReclaimsInactiveFirstAndBumpsRevision() {
        val pin = SpatialPin(
            gridScope = "agni",
            regionName = "Sand",
            x = 128f,
            y = 128f,
            z = 25f,
            title = "Stage ${"p".repeat(200)}",
        )
        val probe = SpatialPinStore(tempFolder.newFolder("pin_probe"))
        val _ = probe.upsertPin(oldAccount, pin)
        val singleSize = probe.totalBytesOnDisk()
        assertTrue(singleSize > 0L)

        val dir = tempFolder.newFolder("spatial_pins")
        val store = SpatialPinStore(dir, maxTotalBytes = singleSize * 2L + 64L)
        val _ = store.upsertPin(oldAccount, pin)
        touchDirFiles(dir, 1_000L)
        val _ = store.upsertPin(midAccount, pin)
        touchDirFiles(File(dir, SpatialPinStore.sanitizeScope(midAccount)), 2_000L)
        val _ = store.upsertPin(activeAccount, pin)

        assertTrue(store.totalBytesOnDisk() <= store.maxTotalBytes)
        assertTrue(store.loadPins(oldAccount).isEmpty())
        assertEquals(1, store.loadPins(activeAccount).size)

        val revBefore = store.revision.value
        val reclaimed = store.reclaimBytes(singleSize / 2L, activeAccountScope = activeAccount)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertTrue("Reclamation must bump revision", store.revision.value > revBefore)
        assertEquals(1, store.loadPins(activeAccount).size)
    }

    @Test
    fun performanceDeckStoreEnforcesCapReclaimsInactiveFirstAndBumpsClearEpoch() {
        val config = PerformanceDeckConfig(trackTemplate = "Now playing ${"t".repeat(250)}")
        val probe = PerformanceDeckStore(tempFolder.newFolder("deck_probe"))
        val _ = probe.save(oldAccount, config)
        val singleSize = probe.totalBytesOnDisk()
        assertTrue(singleSize > 0L)

        val dir = tempFolder.newFolder("perf_deck")
        val store = PerformanceDeckStore(dir, maxTotalBytes = singleSize * 2L + 64L)
        val _ = store.save(oldAccount, config)
        touchDirFiles(dir, 1_000L)
        val _ = store.save(midAccount, config)
        touchDirFiles(File(dir, PerformanceDeckStore.sanitizeScope(midAccount)), 2_000L)
        val _ = store.save(activeAccount, config)

        assertTrue(store.totalBytesOnDisk() <= store.maxTotalBytes)
        val epochBefore = store.currentWriteEpoch(midAccount).accountEpoch
        val reclaimed = store.reclaimBytes(singleSize / 2L, activeAccountScope = activeAccount)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertTrue(store.currentWriteEpoch(midAccount).accountEpoch > epochBefore)
        assertEquals(config.trackTemplate, store.load(activeAccount).trackTemplate)
    }

    @Test
    fun gestureSoundboardStoreEnforcesCapReclaimsInactiveFirstAndBumpsRevision() {
        val probe = GestureSoundboardStore(tempFolder.newFolder("gsb_probe"))
        val _ = probe.upsertPack(oldAccount, "Pack ${"g".repeat(120)}", gestureIds = listOf(UUID.randomUUID()))
        val singleSize = probe.totalBytesOnDisk()
        assertTrue(singleSize > 0L)

        val dir = tempFolder.newFolder("gesture_soundboard")
        val store = GestureSoundboardStore(dir, maxTotalBytes = singleSize * 2L + 64L)
        val _ = store.upsertPack(oldAccount, "Pack ${"g".repeat(120)}", gestureIds = listOf(UUID.randomUUID()))
        touchDirFiles(dir, 1_000L)
        val _ = store.upsertPack(midAccount, "Pack ${"g".repeat(120)}", gestureIds = listOf(UUID.randomUUID()))
        touchDirFiles(File(dir, GestureSoundboardStore.sanitizeScope(midAccount)), 2_000L)
        val _ = store.upsertPack(activeAccount, "Pack ${"g".repeat(120)}", gestureIds = listOf(UUID.randomUUID()))

        assertTrue(store.totalBytesOnDisk() <= store.maxTotalBytes)
        val revBefore = store.revision.value
        val reclaimed = store.reclaimBytes(singleSize / 2L, activeAccountScope = activeAccount)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertTrue(store.revision.value > revBefore)
        assertTrue(store.load(activeAccount).packs.isNotEmpty())
    }

    @Test
    fun scriptDialogShortcutsStoreEnforcesCapReclaimsInactiveFirstAndBumpsRevision() {
        val objectId = UUID.randomUUID()
        val macro = ScriptDialogMacro(
            id = UUID.randomUUID(),
            name = "Macro ${"m".repeat(120)}",
            objectId = objectId,
            objectName = "Stage HUD",
            ownerId = null,
            steps = listOf(ScriptDialogMacroStep(kind = ScriptDialogMacroStepKind.BUTTON, value = "OK")),
            updatedAtEpochMs = 1_000L,
        )
        val probe = ScriptDialogShortcutsStore(tempFolder.newFolder("sds_probe"))
        val _ = probe.saveMacro(oldAccount, macro)
        val singleSize = probe.totalBytesOnDisk()
        assertTrue(singleSize > 0L)

        val dir = tempFolder.newFolder("script_dialog_shortcuts")
        val store = ScriptDialogShortcutsStore(dir, maxTotalBytes = singleSize * 2L + 64L)
        val _ = store.saveMacro(oldAccount, macro)
        touchDirFiles(dir, 1_000L)
        val _ = store.saveMacro(midAccount, macro)
        touchDirFiles(File(dir, ScriptDialogShortcutsStore.sanitizeScope(midAccount)), 2_000L)
        val _ = store.saveMacro(activeAccount, macro)

        assertTrue(store.totalBytesOnDisk() <= store.maxTotalBytes)
        val revBefore = store.revision.value
        val reclaimed = store.reclaimBytes(singleSize / 2L, activeAccountScope = activeAccount)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertTrue(store.revision.value > revBefore)
        assertTrue(store.totalBytesOnDisk() > 0L)
    }

    @Test
    fun shoppingWishlistStoreEnforcesGlobalByteCapAndReclaimsInactiveFirst() {
        val snap = ShoppingWishlistSnapshot(
            items = listOf(ShoppingWishlistItem(id = "w-1", title = "Jacket ${"w".repeat(200)}", priceLinden = 250)),
        )
        val probe = ShoppingWishlistStore(tempFolder.newFolder("wl_probe"))
        probe.save(oldAccount, snap)
        val singleSize = probe.totalBytesOnDisk()
        assertTrue(singleSize > 0L)

        val dir = tempFolder.newFolder("shopping_wishlists")
        val store = ShoppingWishlistStore(dir, maxTotalBytes = singleSize * 2L + 64L)
        store.save(oldAccount, snap)
        touchDirFiles(dir, 1_000L)
        store.save(midAccount, snap)
        touchDirFiles(File(dir, "osgrid"), 2_000L)
        store.save(activeAccount, snap)

        assertTrue(store.totalBytesOnDisk() <= store.maxTotalBytes)
        assertTrue(store.load(oldAccount).items.isEmpty())
        assertEquals(1, store.load(activeAccount).items.size)

        val reclaimed = store.reclaimBytes(singleSize / 2L, activeAccountScope = activeAccount)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertEquals(1, store.load(activeAccount).items.size)
    }

    @Test
    fun prefsBlobStoreEnforcesUserBlobCapReclaimsInactiveFirstInvalidatesCacheAndPreservesMutes() {
        val dir = tempFolder.newFolder("prefs_blobs")
        val payload = """{"data":"${"b".repeat(200)}"}"""
        val payloadBytes = payload.toByteArray(Charsets.UTF_8).size.toLong()
        val store = FileBackedPrefsBlobStore(dir, maxUserBlobBytes = payloadBytes * 2L + 64L)

        // Write a mute list entry — must never be touched by user blob cap or reclaimUserBlobBytes.
        assertTrue(store.write(PrefsBlobNamespace.MUTE_LIST, "agni_agent1", """{"raw":"m","crc":1}"""))
        assertTrue(store.write(PrefsBlobNamespace.ASSET_BLACKLIST, oldAccount, payload))
        touchDirFiles(File(dir, "accounts"), 1_000L)
        assertTrue(store.write(PrefsBlobNamespace.ASSET_BLACKLIST, midAccount, payload))
        touchDirFiles(File(dir, "accounts/osgrid"), 2_000L)
        assertTrue(store.write(PrefsBlobNamespace.ASSET_BLACKLIST, activeAccount, payload))

        // Cap should evict oldAccount and invalidate it from cache, while keeping activeAccount and mutes.
        assertNull(store.read(PrefsBlobNamespace.ASSET_BLACKLIST, oldAccount))
        assertNotNull(store.read(PrefsBlobNamespace.ASSET_BLACKLIST, activeAccount))
        assertNotNull(store.read(PrefsBlobNamespace.MUTE_LIST, "agni_agent1"))

        // Tier 4 reclaimUserBlobBytes evicts midAccount before activeAccount, invalidates cache, preserves mutes.
        val partial = store.reclaimUserBlobBytes(
            bytesToFree = payloadBytes / 2L,
            activeAccountScope = activeAccount,
            activeGridKey = "agni",
        )
        assertTrue(partial.bytesFreed > 0L)
        assertNull(store.read(PrefsBlobNamespace.ASSET_BLACKLIST, midAccount))
        assertNotNull(store.read(PrefsBlobNamespace.ASSET_BLACKLIST, activeAccount))
        assertNotNull(store.read(PrefsBlobNamespace.MUTE_LIST, "agni_agent1"))

        // Exhausting inactive scopes falls back to activeAccount.
        val fallback = store.reclaimUserBlobBytes(
            bytesToFree = payloadBytes * 2L,
            activeAccountScope = activeAccount,
            activeGridKey = "agni",
        )
        assertTrue(fallback.bytesFreed >= payloadBytes)
        assertNull(store.read(PrefsBlobNamespace.ASSET_BLACKLIST, activeAccount))
        assertNotNull("reclaimUserBlobBytes must never delete mutes/", store.read(PrefsBlobNamespace.MUTE_LIST, "agni_agent1"))
    }

    @Test
    fun inventorySmartCollectionAndTagAndHypergridStoresEnforceCapAndReclaimInactiveFirst() {
        // InventorySmartCollectionStore
        val colSnap = InventorySmartCollectionSnapshot(
            userPresets = listOf(InventorySmartCollection(id = "c-1", name = "Col ${"c".repeat(200)}")),
        )
        val colProbe = InventorySmartCollectionStore(tempFolder.newFolder("col_probe"))
        colProbe.save(oldAccount, colSnap)
        val colSize = colProbe.totalBytesOnDisk()
        val colDir = tempFolder.newFolder("smart_cols")
        val colStore = InventorySmartCollectionStore(colDir, maxTotalBytes = colSize * 2L + 64L)
        colStore.save(oldAccount, colSnap)
        touchDirFiles(colDir, 1_000L)
        colStore.save(midAccount, colSnap)
        touchDirFiles(File(colDir, "osgrid"), 2_000L)
        colStore.save(activeAccount, colSnap)
        assertTrue(colStore.totalBytesOnDisk() <= colStore.maxTotalBytes)
        assertTrue(colStore.reclaimBytes(colSize / 2L, activeAccountScope = activeAccount).bytesFreed > 0L)
        assertEquals(1, colStore.load(activeAccount).userPresets.size)

        // InventoryItemTagStore
        val tagSnap = InventoryItemTagSnapshot(
            entries = mapOf(
                UUID.randomUUID() to InventoryItemTagEntry(
                    tags = listOf("favorite_${"t".repeat(120)}", "outfit_${"n".repeat(120)}"),
                ),
            ),
        )
        val tagProbe = InventoryItemTagStore(tempFolder.newFolder("tag_probe"))
        tagProbe.save(oldAccount, tagSnap)
        val tagSize = tagProbe.totalBytesOnDisk()
        val tagDir = tempFolder.newFolder("item_tags")
        val tagStore = InventoryItemTagStore(tagDir, maxTotalBytes = tagSize * 2L + 64L)
        tagStore.save(oldAccount, tagSnap)
        touchDirFiles(tagDir, 1_000L)
        tagStore.save(midAccount, tagSnap)
        touchDirFiles(File(tagDir, "osgrid"), 2_000L)
        tagStore.save(activeAccount, tagSnap)
        assertTrue(tagStore.totalBytesOnDisk() <= tagStore.maxTotalBytes)
        assertTrue(tagStore.reclaimBytes(tagSize / 2L, activeAccountScope = activeAccount).bytesFreed > 0L)
        assertEquals(1, tagStore.load(activeAccount).entries.size)

        // HypergridPassportStore
        val hgSnap = HypergridPassportSnapshot(
            entries = listOf(
                HypergridPassportEntry(
                    id = "hg-1",
                    gridHost = "hg.osgrid.org:80",
                    regionName = "Sandbox ${"h".repeat(180)}",
                ),
            ),
        )
        val hgProbe = HypergridPassportStore(tempFolder.newFolder("hg_probe"))
        hgProbe.save(oldAccount, hgSnap)
        val hgSize = hgProbe.totalBytesOnDisk()
        val hgDir = tempFolder.newFolder("hg_passport")
        val hgStore = HypergridPassportStore(hgDir, maxTotalBytes = hgSize * 2L + 64L)
        hgStore.save(oldAccount, hgSnap)
        touchDirFiles(hgDir, 1_000L)
        hgStore.save(midAccount, hgSnap)
        touchDirFiles(File(hgDir, "osgrid"), 2_000L)
        hgStore.save(activeAccount, hgSnap)
        assertTrue(hgStore.totalBytesOnDisk() <= hgStore.maxTotalBytes)
        assertTrue(hgStore.reclaimBytes(hgSize / 2L, activeAccountScope = activeAccount).bytesFreed > 0L)
        assertEquals(1, hgStore.load(activeAccount).entries.size)
    }

    @Test
    fun groupNoticeComposerStorePrioritizesTerminalNoticesBeforePendingOrActiveDrafts() {
        val dir = tempFolder.newFolder("group_notice_composer")
        val store = GroupNoticeComposerStore(dir)
        val groupId = UUID.randomUUID()

        val _ = store.saveDraft(
            accountScope = activeAccount,
            groupId = groupId,
            subject = "Active Draft",
            body = "Keep this draft",
            attachmentItemId = null,
            attachmentName = null,
        )
        val _ = store.scheduleNotice(
            ScheduledGroupNotice(
                id = "pending-1",
                accountScope = activeAccount,
                groupId = groupId.toString(),
                groupName = "Builders",
                subject = "Upcoming Event",
                body = "Starts soon",
                scheduledAtMs = 9_999_999L,
                status = ScheduledNoticeStatus.PENDING,
            ),
        )
        val _ = store.scheduleNotice(
            ScheduledGroupNotice(
                id = "sent-1",
                accountScope = activeAccount,
                groupId = groupId.toString(),
                groupName = "Builders",
                subject = "Old Sent Notice",
                body = "Body ${"s".repeat(400)}",
                scheduledAtMs = 1_000L,
                status = ScheduledNoticeStatus.SENT,
                sentAtMs = 1_001L,
            ),
        )
        assertTrue(store.totalBytesOnDisk() > 0L)

        val revBefore = store.revision.value
        val reclaimed = store.reclaimBytes(bytesToFree = 200L, activeAccountScope = activeAccount)
        assertTrue(reclaimed.bytesFreed >= 200L)
        assertTrue(store.revision.value > revBefore)

        val remainingNotices = store.loadScheduledNotices(activeAccount)
        assertEquals(listOf("pending-1"), remainingNotices.map { it.id })
        assertNotNull("Active draft must survive terminal-notice reclamation", store.loadDraft(activeAccount, groupId))
    }

    @Test
    fun streamLibraryStoreEnforcesBoundedCapAndReclaimsOldestBookmarksWithCallback() {
        val file = File(tempFolder.newFolder("stream_lib"), StreamLibraryStore.FILE_NAME)
        val bOld = StreamBookmark(
            id = "b-old",
            label = "Old Station ${"o".repeat(120)}",
            url = "https://stream1.example.com/live",
            createdAtMs = 100L,
            lastPlayedAtMs = 200L,
        )
        val bMid = StreamBookmark(
            id = "b-mid",
            label = "Mid Station ${"m".repeat(120)}",
            url = "https://stream2.example.com/live",
            createdAtMs = 300L,
            lastPlayedAtMs = 400L,
        )
        val bNew = StreamBookmark(
            id = "b-new",
            label = "New Station ${"n".repeat(120)}",
            url = "https://stream3.example.com/live",
            createdAtMs = 500L,
            lastPlayedAtMs = 600L,
        )

        val probeFile = File(tempFolder.newFolder("stream_probe"), StreamLibraryStore.FILE_NAME)
        val probe = StreamLibraryStore(probeFile)
        assertTrue(probe.save(StreamLibrarySnapshot(bookmarks = listOf(bOld, bNew))))
        val twoBookmarkSize = probe.totalBytesOnDisk()
        assertTrue(twoBookmarkSize > 0L)

        // Cap sized for ~2 bookmarks drops oldest bookmark on save of 3 bookmarks.
        val store = StreamLibraryStore(file, maxTotalBytes = twoBookmarkSize + 16L)
        assertTrue(store.save(StreamLibrarySnapshot(bookmarks = listOf(bOld, bMid, bNew))))
        assertTrue(store.totalBytesOnDisk() <= store.maxTotalBytes)
        val afterCap = store.load().bookmarks.map { it.id }
        assertFalse("Oldest bookmark should be trimmed by byte cap", "b-old" in afterCap)
        assertTrue("Newest bookmark must be preserved", "b-new" in afterCap)

        // Tier 4 reclamation drops next-oldest bookmark and invokes onReclaimed callback.
        var callbackRemaining: List<StreamBookmark>? = null
        val reclaimed = store.reclaimBytes(bytesToFree = 100L) { snapshot ->
            callbackRemaining = snapshot.bookmarks
        }
        assertTrue(reclaimed.bytesFreed >= 100L)
        assertNotNull(callbackRemaining)
        assertEquals(listOf("b-new"), callbackRemaining!!.map { it.id })
        assertEquals(listOf("b-new"), store.load().bookmarks.map { it.id })

        // Verify AssetCacheManager integration: preserved under Tier 2a, reclaimed under Tier 4.
        val cacheManager = AssetCacheManager(
            initialRootDir = tempFolder.newFolder("stream_cache"),
            initialTotalLimitBytes = 64L * 1024L * 1024L,
            initialPolicy = DiskSpacePolicy(minFreeDiskBytes = 1L, autoPurgeEnabled = true),
            freeSpaceProvider = { 0L },
            eagerScan = false,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_STREAM_LIBRARY,
                    purgePriority = 30,
                    bytesUsedProvider = { store.totalBytesOnDisk() },
                    reclaimer = { bytesToFree -> store.reclaimBytes(bytesToFree) },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )
        val bytesBefore = store.totalBytesOnDisk()
        assertEquals(bytesBefore, cacheManager.overview().sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_STREAM_LIBRARY])
        val tier2a = cacheManager.reclaimBytes(bytesBefore)
        assertEquals(0L, tier2a.bytesFreed)
        assertEquals(bytesBefore, store.totalBytesOnDisk())

        cacheManager.setDiskSpacePolicy(DiskSpacePolicy(minFreeDiskBytes = bytesBefore + 1024L, autoPurgeEnabled = true))
        val tier4 = cacheManager.autoPurgeIfNeeded(nowMs = 1_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, tier4.reason)
        assertEquals(bytesBefore, tier4.bytesFreed)
        assertEquals(0L, store.totalBytesOnDisk())
    }

    private fun touchDirFiles(dir: File, timestampMs: Long) {
        if (!dir.exists()) return
        dir.walkTopDown().forEach { f ->
            if (f.isFile) {
                val _ = f.setLastModified(timestampMs)
            }
        }
    }
}
