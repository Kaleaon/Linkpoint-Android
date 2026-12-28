package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AccountGridStorageHelperTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolveAccountKeyHandlesCanonicalFallbackAndBlankScopes() {
        val root = tempFolder.newFolder("root")

        assertNull(AccountGridStorageHelper.resolveAccountKey(root, ""))
        assertNull(AccountGridStorageHelper.resolveAccountKey(root, "   "))

        val hashA = "a".repeat(64)
        val canonicalScope = "secondlife_$hashA"
        val canonicalKey = AccountGridStorageHelper.resolveAccountKey(root, "  $canonicalScope  ")
        assertNotNull(canonicalKey)
        assertEquals("secondlife", canonicalKey!!.gridKey)
        assertEquals("secondlife/$hashA", canonicalKey.accountKey)
        assertEquals(File(File(root, "secondlife"), hashA), canonicalKey.dir)

        val fallbackScope = "legacy-user@grid"
        val fallbackKey = AccountGridStorageHelper.resolveAccountKey(root, fallbackScope)
        assertNotNull(fallbackKey)
        assertNull(fallbackKey!!.gridKey)
        val expectedHash = AccountGridStorageHelper.fallbackAccountDirName(fallbackScope)
        assertEquals(32, expectedHash.length)
        assertEquals(expectedHash, fallbackKey.accountKey)
        assertEquals(File(root, expectedHash), fallbackKey.dir)
    }

    @Test
    fun matchesGridDirNameMatchesCanonicalExactPrefixAndSanitizedNames() {
        val hashA = "a".repeat(64)
        assertTrue(AccountGridStorageHelper.matchesGridDirName("secondlife_$hashA", "secondlife"))
        assertFalse(AccountGridStorageHelper.matchesGridDirName("secondlife_$hashA", "osgrid"))
        assertTrue(AccountGridStorageHelper.matchesGridDirName("osgrid", "osgrid"))
        assertTrue(AccountGridStorageHelper.matchesGridDirName("osgrid_alice", "osgrid"))
        assertFalse(AccountGridStorageHelper.matchesGridDirName("osgrid2_alice", "osgrid"))
        assertFalse(AccountGridStorageHelper.matchesGridDirName("secondlife_$hashA", "   "))
    }

    @Test
    fun clearFlatGridDirsRespectsRejectBlankAndInvokesCallbacks() {
        val root = tempFolder.newFolder("flat_root")
        val slDir = File(root, "secondlife_${"a".repeat(64)}").apply { mkdirs() }
        File(slDir, "data.tsv").writeText("sl")
        val osDir = File(root, "osgrid_alice").apply { mkdirs() }
        File(osDir, "data.tsv").writeText("os")
        val defaultDir = File(root, GridCacheKey.DEFAULT).apply { mkdirs() }
        File(defaultDir, "data.tsv").writeText("default")

        assertEquals(0, AccountGridStorageHelper.clearFlatGridDirs(root, "   ", rejectBlank = true))
        assertTrue(defaultDir.exists())

        val beforeDeleted = ArrayList<String>()
        val afterDeleted = ArrayList<String>()
        val removed = AccountGridStorageHelper.clearFlatGridDirs(
            rootDir = root,
            gridKey = "secondlife",
            rejectBlank = true,
            onBeforeDelete = { beforeDeleted += it.name },
            onDeleted = { afterDeleted += it.name },
        )

        assertEquals(1, removed)
        assertEquals(listOf(slDir.name), beforeDeleted)
        assertEquals(listOf(slDir.name), afterDeleted)
        assertFalse(slDir.exists())
        assertTrue(osDir.exists())
        assertTrue(defaultDir.exists())
    }

    @Test
    fun clearCanonicalGridDirRespectsRejectBlankFlag() {
        val root = tempFolder.newFolder("canonical_root")
        val defaultGrid = File(File(root, GridCacheKey.DEFAULT), "a".repeat(64)).apply { mkdirs() }
        File(defaultGrid, "digest.json").writeText("keep")

        assertFalse(AccountGridStorageHelper.clearCanonicalGridDir(root, "   ", rejectBlank = true))
        assertTrue(defaultGrid.exists())

        val before = ArrayList<String>()
        assertTrue(
            AccountGridStorageHelper.clearCanonicalGridDir(
                rootDir = root,
                gridCacheKey = "   ",
                rejectBlank = false,
                onBeforeDelete = { before += it.name },
            ),
        )
        assertEquals(listOf(GridCacheKey.DEFAULT), before)
        assertFalse(defaultGrid.exists())
    }

    @Test
    fun perFlatGridBytesOnDiskSupportsTargetFileAndCustomMeasurer() {
        val root = tempFolder.newFolder("flat_bytes")
        val slA = File(root, "secondlife_${"a".repeat(64)}").apply { mkdirs() }
        File(slA, "index.tsv").writeBytes(ByteArray(100))
        File(slA, "index.tsv.tmp").writeBytes(ByteArray(50))
        val slB = File(root, "secondlife_${"b".repeat(64)}").apply { mkdirs() }
        File(slB, "index.tsv").writeBytes(ByteArray(40))
        val os = File(root, "osgrid_${"c".repeat(64)}").apply { mkdirs() }
        File(os, "index.tsv").writeBytes(ByteArray(25))

        val byTarget = AccountGridStorageHelper.perFlatGridBytesOnDisk(root, targetFileName = "index.tsv")
        assertEquals(mapOf("secondlife" to 140L, "osgrid" to 25L), byTarget)

        val byCustom = AccountGridStorageHelper.perFlatGridBytesOnDisk(root) { dir ->
            dir.listFiles().orEmpty().sumOf { it.length() }
        }
        assertEquals(mapOf("secondlife" to 190L, "osgrid" to 25L), byCustom)
    }

    @Test
    fun perCanonicalGridBytesOnDiskAndSharedLegacyBytesOnDiskAccountCorrectly() {
        val root = tempFolder.newFolder("canonical_bytes")
        val slAcc = File(File(root, "secondlife"), "0123456789abcdef01234567").apply { mkdirs() }
        File(slAcc, "ledger.tsv").writeBytes(ByteArray(120))
        File(slAcc, "extra.bin").writeBytes(ByteArray(30))
        val legacyDir = File(root, "legacy_flat_account").apply { mkdirs() }
        File(legacyDir, "ledger.tsv").writeBytes(ByteArray(70))
        File(root, "stray.dat").writeBytes(ByteArray(10))

        assertEquals(
            mapOf("secondlife" to 150L),
            AccountGridStorageHelper.perCanonicalGridBytesOnDisk(root),
        )
        assertEquals(
            mapOf("secondlife" to 120L),
            AccountGridStorageHelper.perCanonicalGridBytesOnDisk(root, targetFileName = "ledger.tsv"),
        )
        assertEquals(80L, AccountGridStorageHelper.sharedLegacyBytesOnDisk(root))
    }

    @Test
    fun reclaimAccountDirsEvictsOldestFirstRespectsProtectedDirAndInvokesCallback() {
        val root = tempFolder.newFolder("reclaim_root")
        val oldestDir = File(File(root, "secondlife"), "aaaaaaaaaaaaaaaaaaaaaaaa").apply { mkdirs() }
        val oldestFile = File(oldestDir, "digest.json").apply {
            writeBytes(ByteArray(100))
            val _ = setLastModified(1_000L)
        }
        val protectedDir = File(File(root, "secondlife"), "bbbbbbbbbbbbbbbbbbbbbbbb").apply { mkdirs() }
        File(protectedDir, "digest.json").apply {
            writeBytes(ByteArray(100))
            val _ = setLastModified(500L)
        }
        val newestDir = File(File(root, "osgrid"), "cccccccccccccccccccccccc").apply { mkdirs() }
        File(newestDir, "digest.json").apply {
            writeBytes(ByteArray(100))
            val _ = setLastModified(2_000L)
        }

        val callbackPaths = ArrayList<String>()
        val result = AccountGridStorageHelper.reclaimAccountDirs(
            rootDir = root,
            bytesToFree = 100L,
            protectedDir = protectedDir,
            onBeforeDeleteAccountDir = { victim ->
                callbackPaths += victim.dir.relativeTo(root).invariantSeparatorsPath
            },
        )

        assertEquals(1, result.filesRemoved)
        assertEquals(100L, result.bytesFreed)
        assertEquals(listOf("secondlife/aaaaaaaaaaaaaaaaaaaaaaaa"), callbackPaths)
        assertFalse(oldestFile.exists())
        assertFalse(oldestDir.exists())
        assertTrue(protectedDir.exists())
        assertTrue(newestDir.exists())
    }

    @Test
    fun pruneEmptyParentsStopsAtRootAndNonEmptyDirectories() {
        val root = tempFolder.newFolder("prune_root")
        val emptyLeaf = File(File(root, "grid_empty"), "acc1").apply { mkdirs() }
        val siblingGrid = File(root, "grid_non_empty").apply { mkdirs() }
        val siblingLeaf = File(siblingGrid, "acc1").apply { mkdirs() }
        File(siblingGrid, "keep.txt").writeText("keep")

        assertTrue(AccountGridStorageHelper.clearAccountDir(root, emptyLeaf, pruneEmptyParents = true))
        assertFalse(File(root, "grid_empty").exists())
        assertTrue(root.exists())

        assertTrue(AccountGridStorageHelper.clearAccountDir(root, siblingLeaf, pruneEmptyParents = true))
        assertFalse(siblingLeaf.exists())
        assertTrue(siblingGrid.exists())
    }

    @Test
    fun writeAtomicallyCreatesParentsReplacesExistingAndCleansTempFile() {
        val root = tempFolder.newFolder("atomic_root")
        val targetA = File(File(root, "nested/a"), "data.json")
        val payload1 = "first-payload".toByteArray(Charsets.UTF_8)
        val payload2 = "second-payload".toByteArray(Charsets.UTF_8)

        assertTrue(AccountGridStorageHelper.writeAtomically(targetA, payload1, fallbackToDirectWrite = false))
        assertArrayEquals(payload1, targetA.readBytes())
        assertFalse(File(targetA.parentFile, "data.json.tmp").exists())

        assertTrue(AccountGridStorageHelper.writeAtomically(targetA, payload2, fallbackToDirectWrite = true))
        assertArrayEquals(payload2, targetA.readBytes())
        assertFalse(File(targetA.parentFile, "data.json.tmp").exists())
    }

    @Test
    fun enforceGlobalByteCapIteratesUntilWithinBudgetAndStopsOnZeroProgress() {
        var currentBytes = 1000L
        var calls = 0
        val result = AccountGridStorageHelper.enforceGlobalByteCap(
            maxTotalBytes = 400L,
            currentBytesProvider = { currentBytes },
            reclaim = { overflow ->
                calls++
                val freed = minOf(250L, overflow)
                currentBytes -= freed
                PurgeResult(filesRemoved = 1, bytesFreed = freed)
            },
        )
        assertEquals(3, calls)
        assertEquals(3, result.filesRemoved)
        assertEquals(600L, result.bytesFreed)
        assertEquals(400L, currentBytes)

        var stallCalls = 0
        val stalled = AccountGridStorageHelper.enforceGlobalByteCap(
            maxTotalBytes = 100L,
            currentBytesProvider = { 500L },
            reclaim = {
                stallCalls++
                PurgeResult()
            },
        )
        assertEquals(1, stallCalls)
        assertEquals(0L, stalled.bytesFreed)
    }
}
