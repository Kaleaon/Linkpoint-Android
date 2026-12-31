package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.ui.RegionTrackerSortMode
import app.linkpoint.viewer.ui.RegionTrackerStatus
import app.linkpoint.viewer.ui.TrackRegionResult
import app.linkpoint.viewer.ui.TrackedRegionEntry
import app.linkpoint.viewer.ui.TrackedRegionItem
import app.linkpoint.viewer.ui.TrackedRegionLiveState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RegionTrackerStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun atomicJsonPersistenceIsolatesPerAccountAndPerGrid() {
        val dir = tempFolder.newFolder("tracker_store")
        val store = RegionTrackerStore(dir)
        val scopeA = "agni_${"0123456789abcdef".repeat(4)}"
        val scopeB = "osgrid_${"fedcba9876543210".repeat(4)}"

        var snapA = RegionTrackerSnapshot()
        val (s1, r1) = RegionTrackerReducer.addOrUpdate(
            snapshot = snapA,
            regionName = "Caledon Oxbridge",
            customLabel = "Friday Jazz Club",
            gridX = 1005,
            gridY = 1006,
            nowMs = 1_000L,
        )
        assertEquals(TrackRegionResult.ADDED, r1)
        snapA = RegionTrackerReducer.setSortMode(s1, RegionTrackerSortMode.LABEL)
        store.save(scopeA, snapA)

        val (snapB, rB) = RegionTrackerReducer.addOrUpdate(
            snapshot = RegionTrackerSnapshot(),
            regionName = "Wright Plaza",
            customLabel = "OSGrid Hub",
            gridX = 10000,
            gridY = 10000,
            nowMs = 2_000L,
        )
        assertEquals(TrackRegionResult.ADDED, rB)
        store.save(scopeB, snapB)

        // Reload via fresh store instance to verify persistence across restarts.
        val reloaded = RegionTrackerStore(dir)
        val loadedA = reloaded.load(scopeA)
        val loadedB = reloaded.load(scopeB)

        assertEquals(RegionTrackerSortMode.LABEL, loadedA.sortMode)
        assertEquals(1, loadedA.entries.size)
        assertEquals("Caledon Oxbridge", loadedA.entries[0].regionName)
        assertEquals("Friday Jazz Club", loadedA.entries[0].customLabel)
        assertEquals(1005, loadedA.entries[0].lastGridX)
        assertEquals(1006, loadedA.entries[0].lastGridY)

        assertEquals(1, loadedB.entries.size)
        assertEquals("Wright Plaza", loadedB.entries[0].regionName)

        // Clearing one grid must not touch the other.
        reloaded.clearGrid("osgrid")
        assertTrue(reloaded.load(scopeB).entries.isEmpty())
        assertEquals(1, reloaded.load(scopeA).entries.size)
    }

    @Test
    fun reducerEnforcesWatchlistCapAndCaseInsensitiveUpdates() {
        var snap = RegionTrackerSnapshot()
        for (i in 1..RegionTrackerReducer.MAX_TRACKED_REGIONS) {
            val (next, res) = RegionTrackerReducer.addOrUpdate(snap, "Region $i", nowMs = i.toLong())
            assertEquals(TrackRegionResult.ADDED, res)
            snap = next
        }
        val (cappedSnap, capResult) = RegionTrackerReducer.addOrUpdate(snap, "Region 51", nowMs = 51L)
        assertEquals(TrackRegionResult.LIMIT_REACHED, capResult)
        assertEquals(RegionTrackerReducer.MAX_TRACKED_REGIONS, cappedSnap.entries.size)

        // Updating an existing region (case-insensitive) still succeeds at cap.
        val (updatedSnap, updateRes) = RegionTrackerReducer.addOrUpdate(
            snapshot = snap,
            regionName = "region 1",
            customLabel = "Favorite",
            gridX = 500,
            gridY = 600,
        )
        assertEquals(TrackRegionResult.UPDATED, updateRes)
        assertEquals("Favorite", updatedSnap.entries.first().customLabel)
        assertEquals(500, updatedSnap.entries.first().lastGridX)
    }

    @Test
    fun mapBlockToLiveStateDecodesMaturityAndOfflineStatus() {
        val onlineBlock = MapBlockInfo(
            x = 1005,
            y = 1006,
            name = "Caledon Oxbridge",
            access = 13,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 38,
            mapImageId = Messages.NULL_UUID,
        )
        val online = RegionTrackerReducer.mapBlockToLiveState(onlineBlock, nowMs = 5_000L)
        assertEquals(RegionTrackerStatus.ONLINE, online.status)
        assertEquals(RegionRatingKind.GENERAL, online.rating)
        assertEquals(38, online.agents)

        val adultBlock = onlineBlock.copy(access = 42, agents = 12)
        val adult = RegionTrackerReducer.mapBlockToLiveState(adultBlock, nowMs = 5_100L)
        assertEquals(RegionTrackerStatus.ONLINE, adult.status)
        assertEquals(RegionRatingKind.ADULT, adult.rating)
        assertEquals(12, adult.agents)

        val offlineBlock = onlineBlock.copy(access = 254, agents = 99)
        val offline = RegionTrackerReducer.mapBlockToLiveState(offlineBlock, nowMs = 5_200L)
        assertEquals(RegionTrackerStatus.OFFLINE, offline.status)
        assertEquals(RegionRatingKind.OFFLINE, offline.rating)
        assertEquals(0, offline.agents)

        val missing = RegionTrackerReducer.mapBlockToLiveState(null, nowMs = 5_300L)
        assertEquals(RegionTrackerStatus.OFFLINE, missing.status)
        assertEquals(RegionRatingKind.OFFLINE, missing.rating)
        assertEquals(0, missing.agents)
    }

    @Test
    fun sortItemsSupportsAgentsLabelAndRegionName() {
        val items = listOf(
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "Ahern", customLabel = "Building Sandbox"),
                live = TrackedRegionLiveState(status = RegionTrackerStatus.OFFLINE, agents = 0),
            ),
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "London City", customLabel = "Art Gallery"),
                live = TrackedRegionLiveState(status = RegionTrackerStatus.ONLINE, agents = 11),
            ),
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "Caledon Oxbridge", customLabel = "Friday Jazz Club"),
                live = TrackedRegionLiveState(status = RegionTrackerStatus.ONLINE, agents = 38),
            ),
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "Bellisseria Fairgrounds", customLabel = "Weekend Shopping"),
                live = TrackedRegionLiveState(status = RegionTrackerStatus.ONLINE, agents = 24),
            ),
        )

        val byAgents = RegionTrackerReducer.sortItems(items, RegionTrackerSortMode.AGENTS)
        assertEquals(
            listOf("Caledon Oxbridge", "Bellisseria Fairgrounds", "London City", "Ahern"),
            byAgents.map { it.entry.regionName },
        )

        val byLabel = RegionTrackerReducer.sortItems(items, RegionTrackerSortMode.LABEL)
        assertEquals(
            listOf("Art Gallery", "Building Sandbox", "Friday Jazz Club", "Weekend Shopping"),
            byLabel.map { it.entry.displayTitle },
        )

        val byRegion = RegionTrackerReducer.sortItems(items, RegionTrackerSortMode.REGION_NAME)
        assertEquals(
            listOf("Ahern", "Bellisseria Fairgrounds", "Caledon Oxbridge", "London City"),
            byRegion.map { it.entry.regionName },
        )
    }

    @Test
    fun perGridAndSharedLegacyBytesOnDiskTrackCanonicalAndFallbackFilesAcrossClears() {
        val store = RegionTrackerStore(tempFolder.newFolder("tracker_bytes"))
        val agniScopeA = "agni_${"a".repeat(64)}"
        val agniScopeB = "agni_${"b".repeat(64)}"
        val osgridScope = "osgrid_${"c".repeat(64)}"
        val fallbackScope = "legacy-tracker-scope"

        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(0L, store.totalBytesOnDisk())

        val snapA = RegionTrackerSnapshot(
            entries = listOf(
                TrackedRegionEntry(
                    regionName = "Caledon Oxbridge",
                    customLabel = "Jazz Club",
                    lastGridX = 1005,
                    lastGridY = 1006,
                    addedAtMs = 1_000L,
                ),
            ),
        )
        val snapB = RegionTrackerSnapshot(
            entries = listOf(
                TrackedRegionEntry(
                    regionName = "Wright Plaza",
                    customLabel = "OSGrid Hub",
                    lastGridX = 10000,
                    lastGridY = 10000,
                    addedAtMs = 2_000L,
                ),
            ),
        )

        store.save(agniScopeA, snapA)
        store.save(agniScopeB, snapB)
        store.save(osgridScope, snapB)
        store.save(fallbackScope, snapA)

        val agniFileA = requireNotNull(store.fileForAccount(agniScopeA))
        val agniFileB = requireNotNull(store.fileForAccount(agniScopeB))
        val osgridFile = requireNotNull(store.fileForAccount(osgridScope))
        val fallbackFile = requireNotNull(store.fileForAccount(fallbackScope))

        val initialPerGrid = store.perGridBytesOnDisk()
        assertEquals(agniFileA.length() + agniFileB.length(), initialPerGrid["agni"])
        assertEquals(osgridFile.length(), initialPerGrid["osgrid"])
        assertEquals(fallbackFile.length(), store.sharedLegacyBytesOnDisk())
        assertEquals(
            agniFileA.length() + agniFileB.length() + osgridFile.length() + fallbackFile.length(),
            store.totalBytesOnDisk(),
        )

        store.clearAccount(agniScopeA)
        val afterClearAccountA = store.perGridBytesOnDisk()
        assertEquals(agniFileB.length(), afterClearAccountA["agni"])
        assertEquals(osgridFile.length(), afterClearAccountA["osgrid"])
        assertEquals(fallbackFile.length(), store.sharedLegacyBytesOnDisk())

        store.clearGrid("agni")
        val afterClearAgni = store.perGridBytesOnDisk()
        assertNull(afterClearAgni["agni"])
        assertEquals(osgridFile.length(), afterClearAgni["osgrid"])
        assertEquals(fallbackFile.length(), store.sharedLegacyBytesOnDisk())

        store.clearAccount(fallbackScope)
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(osgridFile.length(), store.totalBytesOnDisk())

        store.clearGrid("osgrid")
        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.totalBytesOnDisk())
    }

    @Test
    fun enforcesGlobalByteCapOnSaveAndReclaimsInactiveAccountsBeforeActiveScope() {
        val oldAccount = "agni_${"1".repeat(64)}"
        val midAccount = "osgrid_${"2".repeat(64)}"
        val activeAccount = "agni_${"3".repeat(64)}"

        val snapshot = RegionTrackerSnapshot(
            entries = listOf(
                TrackedRegionEntry(
                    regionName = "Caledon Oxbridge ${"a".repeat(60)}",
                    customLabel = "Watchlist ${"b".repeat(50)}",
                    lastGridX = 1005,
                    lastGridY = 1006,
                    addedAtMs = 1_000L,
                ),
            ),
            sortMode = RegionTrackerSortMode.LABEL,
        )

        val probeStore = RegionTrackerStore(tempFolder.newFolder("tracker_probe"))
        probeStore.save(oldAccount, snapshot)
        val singleSize = probeStore.totalBytesOnDisk()
        assertTrue(singleSize > 0L)

        // Cap sized to hold ~2 accounts so writing a 3rd evicts the oldest inactive account while
        // protecting the currently written account.
        val boundedDir = tempFolder.newFolder("tracker_bounded")
        val store = RegionTrackerStore(boundedDir, maxTotalBytes = singleSize * 2L + 64L)
        store.save(oldAccount, snapshot)
        touchDirFiles(boundedDir, 1_000L)
        store.save(midAccount, snapshot)
        touchDirFiles(File(boundedDir, "osgrid"), 2_000L)
        store.save(activeAccount, snapshot)

        assertTrue(
            "Global byte cap must bound total bytes across accounts",
            store.totalBytesOnDisk() <= store.maxTotalBytes,
        )
        assertTrue("Oldest inactive account should be evicted by cap", store.load(oldAccount).entries.isEmpty())
        assertEquals(1, store.load(midAccount).entries.size)
        assertEquals(1, store.load(activeAccount).entries.size)

        // Zero or negative reclaim requests are no-ops.
        val noop = store.reclaimBytes(bytesToFree = 0L, activeAccountScope = activeAccount)
        assertEquals(0L, noop.bytesFreed)
        assertEquals(0, noop.filesRemoved)

        // Tier 4 reclamation protects activeAccount until inactive accounts are exhausted.
        val partial = store.reclaimBytes(bytesToFree = singleSize / 2L, activeAccountScope = activeAccount)
        assertTrue(partial.bytesFreed >= singleSize / 2L)
        assertEquals(1, store.load(activeAccount).entries.size)
        assertTrue(store.load(midAccount).entries.isEmpty())

        // Once inactive scopes are exhausted, Tier 4 falls back to activeAccount.
        val fallback = store.reclaimBytes(bytesToFree = singleSize, activeAccountScope = activeAccount)
        assertTrue(fallback.bytesFreed >= singleSize)
        assertTrue(store.load(activeAccount).entries.isEmpty())
        assertEquals(0L, store.totalBytesOnDisk())
    }

    private fun touchDirFiles(dir: File, timestampMs: Long) {
        if (!dir.exists()) return
        if (dir.isFile) {
            val _ = dir.setLastModified(timestampMs)
        } else {
            dir.listFiles().orEmpty().forEach { touchDirFiles(it, timestampMs) }
        }
    }
}
