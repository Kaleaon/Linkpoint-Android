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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RegionTrackerStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
}
