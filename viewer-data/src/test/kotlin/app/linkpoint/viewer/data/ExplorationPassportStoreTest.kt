package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExplorationPassportStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun codecRoundTripsVisitedRegionsAndPreservesOrder() {
        val records = listOf(
            VisitedRegionRecord(
                gridX = 1030,
                gridY = 975,
                regionName = "SSPE1205",
                firstVisitedEpochMs = 1_700_000_000_000L,
                lastVisitedEpochMs = 1_700_005_000_000L,
                visitCount = 4,
            ),
            VisitedRegionRecord(
                gridX = 998,
                gridY = 1002,
                regionName = "Ahern\tNorth",
                firstVisitedEpochMs = 1_700_001_000_000L,
                lastVisitedEpochMs = 1_700_001_000_000L,
                visitCount = 1,
            ),
        )

        val encoded = ExplorationPassportCodec.encode(records)
        val decoded = ExplorationPassportCodec.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals(1030, decoded[0].gridX)
        assertEquals(975, decoded[0].gridY)
        assertEquals("SSPE1205", decoded[0].regionName)
        assertEquals(4, decoded[0].visitCount)
        assertEquals("Ahern\tNorth", decoded[1].regionName)
    }

    @Test
    fun recordsVisitsIncrementsCountPersistsAcrossReloadsAndIsolatesAccounts() {
        val rootDir = tempFolder.newFolder("passport")
        val store = ExplorationPassportStore(rootDir)

        val scopeA = "secondlife_accountA"
        val scopeB = "secondlife_accountB"

        val first = store.recordVisit(scopeA, 1030, 975, "SSPE1205", visitedAtEpochMs = 1_000L)
        assertEquals(1, first.visitCount)
        assertEquals(1_000L, first.firstVisitedEpochMs)

        val second = store.recordVisit(scopeA, 1030, 975, "SSPE1205", visitedAtEpochMs = 5_000L)
        assertEquals(2, second.visitCount)
        assertEquals(1_000L, second.firstVisitedEpochMs)
        assertEquals(5_000L, second.lastVisitedEpochMs)

        val _ = store.recordVisit(scopeA, 1031, 975, "SSPE1206", visitedAtEpochMs = 8_000L)
        val _ = store.recordVisit(scopeB, 990, 1000, "Da Boom", visitedAtEpochMs = 9_000L)

        // Fresh store instance reads persisted TSV cleanly.
        val reloaded = ExplorationPassportStore(rootDir)
        val listA = reloaded.loadVisitedRegions(scopeA)
        assertEquals(2, listA.size)
        // Sorted most-recently-visited first.
        assertEquals("SSPE1206", listA[0].regionName)
        assertEquals("SSPE1205", listA[1].regionName)
        assertEquals(2, listA[1].visitCount)

        val listB = reloaded.loadVisitedRegions(scopeB)
        assertEquals(1, listB.size)
        assertEquals("Da Boom", listB[0].regionName)

        assertTrue(reloaded.clearAccount(scopeA))
        assertTrue(reloaded.loadVisitedRegions(scopeA).isEmpty())
        assertFalse(reloaded.loadVisitedRegions(scopeB).isEmpty())
    }

    @Test
    fun enforcesEntryCapGlobalByteCapDiskMetricsUpdateLimitsAndReclaimBytes() {
        val rootDir = tempFolder.newFolder("passport_caps")
        val store = ExplorationPassportStore(
            rootDir = rootDir,
            maxEntriesPerAccount = 3,
            maxTotalBytes = 4_096L,
        )

        val scopeOld = "agni_${"a".repeat(64)}"
        val scopeActive = "aditi_${"b".repeat(64)}"

        // Per-account entry cap retains the 3 most recently visited regions.
        for (i in 1..5) {
            val _ = store.recordVisit(scopeOld, 1000 + i, 1000, "OldRegion_$i", visitedAtEpochMs = i * 1_000L)
        }
        val oldLoaded = store.loadVisitedRegions(scopeOld)
        assertEquals(3, oldLoaded.size)
        assertEquals("OldRegion_5", oldLoaded.first().regionName)
        assertEquals("OldRegion_3", oldLoaded.last().regionName)
        assertTrue(store.indexFile(scopeOld).setLastModified(10_000L))

        val _ = store.recordVisit(scopeActive, 2000, 2000, "ActiveRegion", visitedAtEpochMs = 20_000L)

        val perGrid = store.perGridBytesOnDisk()
        assertTrue((perGrid["agni"] ?: 0L) > 0L)
        assertTrue((perGrid["aditi"] ?: 0L) > 0L)
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(perGrid.values.sum(), store.totalBytesOnDisk())

        // ReclaimBytes prioritizes inactive scopes before activeAccountScope.
        val reclaimed = store.reclaimBytes(bytesToFree = 1L, activeAccountScope = scopeActive)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertTrue(store.loadVisitedRegions(scopeOld).isEmpty())
        assertEquals(1, store.loadVisitedRegions(scopeActive).size)

        // Re-seed old account and tighten cap via updateLimits() to evict oldest account.
        val _ = store.recordVisit(scopeOld, 1010, 1010, "OldRegionAgain", visitedAtEpochMs = 5_000L)
        assertTrue(store.indexFile(scopeOld).setLastModified(1_000L))
        assertTrue(store.indexFile(scopeActive).setLastModified(50_000L))
        val activeBytes = store.indexFile(scopeActive).length()
        store.updateLimits(maxEntriesPerAccount = 2, maxTotalBytes = activeBytes)
        assertEquals(2, store.maxEntriesPerAccount)
        assertEquals(activeBytes, store.maxTotalBytes)
        assertTrue(store.totalBytesOnDisk() <= activeBytes)
        assertTrue(store.loadVisitedRegions(scopeOld).isEmpty())
        assertEquals(1, store.loadVisitedRegions(scopeActive).size)

        // Global byte cap on write protects the active account being written.
        store.updateLimits(maxEntriesPerAccount = 2, maxTotalBytes = ExplorationPassportStore.DEFAULT_MAX_TOTAL_BYTES)
        val _ = store.recordVisit(scopeOld, 1011, 1011, "InactiveToEvict", visitedAtEpochMs = 5_000L)
        assertTrue(store.indexFile(scopeOld).setLastModified(1_000L))
        assertTrue(store.indexFile(scopeActive).setLastModified(50_000L))
        store.updateLimits(maxEntriesPerAccount = 2, maxTotalBytes = activeBytes + store.indexFile(scopeOld).length())
        val _ = store.recordVisit(scopeActive, 2001, 2001, "ActiveSecondRegion", visitedAtEpochMs = 60_000L)
        assertTrue(store.loadVisitedRegions(scopeOld).isEmpty())
        assertEquals(2, store.loadVisitedRegions(scopeActive).size)
    }
}
