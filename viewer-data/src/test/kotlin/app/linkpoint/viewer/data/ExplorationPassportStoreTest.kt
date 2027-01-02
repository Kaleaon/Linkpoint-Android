package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.AccountKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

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

    @Test
    fun perGridAndSharedLegacyBytesPartitionCanonicalAndLegacyScopesWithoutDoubleCounting() {
        val missingRoot = File(tempFolder.root, "missing_passport")
        val missingStore = ExplorationPassportStore(missingRoot)
        assertEquals(emptyMap<String, Long>(), missingStore.perGridBytesOnDisk())
        assertEquals(0L, missingStore.sharedLegacyBytesOnDisk())
        assertEquals(0L, missingStore.totalBytesOnDisk())

        val nonDirRoot = tempFolder.newFile("passport_not_a_dir")
        val nonDirStore = ExplorationPassportStore(nonDirRoot)
        assertEquals(emptyMap<String, Long>(), nonDirStore.perGridBytesOnDisk())
        assertEquals(0L, nonDirStore.sharedLegacyBytesOnDisk())

        val rootDir = tempFolder.newFolder("passport_bytes")
        val store = ExplorationPassportStore(rootDir)

        val agniAlice = "agni_${AccountKey.of("agni", "alice.resident")}"
        val agniBob = "agni_${AccountKey.of("agni", "bob.resident")}"
        val osGridCarol = "osgrid_${AccountKey.of("osgrid", "carol.resident")}"
        val legacyScope = "legacy_resident_scope"

        val _ = store.recordVisit(agniAlice, 1000, 1000, "Ahern", visitedAtEpochMs = 1_000L)
        val _ = store.recordVisit(agniBob, 1001, 1000, "Morris", visitedAtEpochMs = 2_000L)
        val _ = store.recordVisit(osGridCarol, 10_000, 10_000, "Wright Plaza", visitedAtEpochMs = 3_000L)
        val _ = store.recordVisit(legacyScope, 999, 999, "Legacy Sandbox", visitedAtEpochMs = 4_000L)

        // Seed edge-case artifacts that must be ignored: empty dir, zero-byte file, .tmp file, stray root file.
        val emptyDir = File(rootDir, "aditi_empty").apply { val _ = mkdirs() }
        assertTrue(emptyDir.isDirectory)
        val zeroDir = File(rootDir, "aditi_zero").apply { val _ = mkdirs() }
        File(zeroDir, ExplorationPassportStore.INDEX_FILE_NAME).writeBytes(ByteArray(0))
        File(store.accountDirectory(agniAlice), "${ExplorationPassportStore.INDEX_FILE_NAME}.tmp")
            .writeText("orphan tmp payload", Charsets.UTF_8)
        File(rootDir, "stray.txt").writeText("ignore me", Charsets.UTF_8)

        val expectedAgni = store.indexFile(agniAlice).length() + store.indexFile(agniBob).length()
        val expectedOsGrid = store.indexFile(osGridCarol).length()
        val expectedLegacy = store.indexFile(legacyScope).length()
        assertTrue(expectedAgni > 0L)
        assertTrue(expectedOsGrid > 0L)
        assertTrue(expectedLegacy > 0L)

        assertEquals(mapOf("agni" to expectedAgni, "osgrid" to expectedOsGrid), store.perGridBytesOnDisk())
        assertEquals(expectedLegacy, store.sharedLegacyBytesOnDisk())
        assertEquals(expectedAgni + expectedOsGrid + expectedLegacy, store.totalBytesOnDisk())

        assertEquals(2, store.clearGrid("agni"))
        assertEquals(mapOf("osgrid" to expectedOsGrid), store.perGridBytesOnDisk())
        assertEquals(expectedLegacy, store.sharedLegacyBytesOnDisk())

        assertTrue(store.clearAccount(legacyScope))
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(expectedOsGrid, store.totalBytesOnDisk())

        assertTrue(store.clearAccount(osGridCarol))
        assertEquals(emptyMap<String, Long>(), store.perGridBytesOnDisk())
        assertEquals(0L, store.totalBytesOnDisk())
    }

    @Test
    fun matchesGridSupportsCanonicalAndLegacyScopesAndRejectsBlankInputs() {
        val canonicalAgni = "agni_${AccountKey.of("agni", "alice.resident")}"
        assertTrue(ExplorationPassportStore.matchesGrid(canonicalAgni, "agni"))
        assertFalse(ExplorationPassportStore.matchesGrid(canonicalAgni, "osgrid"))
        assertTrue(ExplorationPassportStore.matchesGrid("customgrid_alice", "customgrid"))
        assertFalse(ExplorationPassportStore.matchesGrid("othergrid_alice", "customgrid"))
        assertFalse(ExplorationPassportStore.matchesGrid("", "agni"))
        assertFalse(ExplorationPassportStore.matchesGrid(canonicalAgni, "   "))
    }

    @Test
    fun reclaimBytesEvictsOldestInactiveFirstProtectsActiveUntilExhaustedAndAdvancesRevision() {
        val rootDir = tempFolder.newFolder("passport_reclaim")
        val store = ExplorationPassportStore(rootDir)

        val oldestInactive = "agni_${AccountKey.of("agni", "oldest.resident")}"
        val newerInactive = "osgrid_${AccountKey.of("osgrid", "newer.resident")}"
        val activeScope = "agni_${AccountKey.of("agni", "active.resident")}"

        val _ = store.recordVisit(oldestInactive, 1000, 1000, "Oldest Region ${"a".repeat(64)}", visitedAtEpochMs = 1_000L)
        val _ = store.recordVisit(newerInactive, 1001, 1000, "Newer Region ${"b".repeat(64)}", visitedAtEpochMs = 2_000L)
        val _ = store.recordVisit(activeScope, 1002, 1000, "Active Region ${"c".repeat(64)}", visitedAtEpochMs = 3_000L)

        assertTrue(store.indexFile(oldestInactive).setLastModified(10_000L))
        assertTrue(store.indexFile(newerInactive).setLastModified(20_000L))
        assertTrue(store.indexFile(activeScope).setLastModified(5_000L))

        val revBeforeZero = store.revision.value
        val zeroResult = store.reclaimBytes(0L, activeAccountScope = activeScope)
        assertEquals(0, zeroResult.filesRemoved)
        assertEquals(0L, zeroResult.bytesFreed)
        assertEquals(revBeforeZero, store.revision.value)

        // Freeing 1 byte should evict only the oldest inactive scope and preserve both newerInactive and activeScope
        // even though activeScope has the oldest mtime.
        val oldestBytes = store.indexFile(oldestInactive).length()
        val firstReclaim = store.reclaimBytes(bytesToFree = 1L, activeAccountScope = activeScope)
        assertEquals(1, firstReclaim.filesRemoved)
        assertEquals(oldestBytes, firstReclaim.bytesFreed)
        assertEquals(revBeforeZero + 1L, store.revision.value)
        assertTrue(store.loadVisitedRegions(oldestInactive).isEmpty())
        assertEquals(1, store.loadVisitedRegions(newerInactive).size)
        assertEquals(1, store.loadVisitedRegions(activeScope).size)

        // Freeing more than remaining inactive bytes must evict newerInactive first and then fall back to activeScope.
        val remainingBytes = store.totalBytesOnDisk()
        val revBeforeAll = store.revision.value
        val fullReclaim = store.reclaimBytes(bytesToFree = remainingBytes, activeAccountScope = activeScope)
        assertEquals(2, fullReclaim.filesRemoved)
        assertEquals(remainingBytes, fullReclaim.bytesFreed)
        assertEquals(revBeforeAll + 1L, store.revision.value)
        assertEquals(0L, store.totalBytesOnDisk())
        assertTrue(store.loadVisitedRegions(newerInactive).isEmpty())
        assertTrue(store.loadVisitedRegions(activeScope).isEmpty())
    }
}
