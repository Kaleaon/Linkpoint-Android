package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class FileStudioBuildSyncManifestStoreTest {

    private fun manifest(
        accountScope: String,
        projectId: String,
        regionId: String = "region-1",
        projectName: String = "Project $projectId",
    ): StudioBuildSyncManifest = StudioBuildSyncManifest(
        accountScope = accountScope,
        projectId = projectId,
        projectName = projectName,
        regionId = regionId,
        regionName = "Sandbox",
        prims = mapOf(
            1L to StudioBuildSyncPrimRecord(
                localPrimId = 1L,
                gridFullId = "00000000-0000-0000-0000-000000000001",
                lastSyncedPropertyHash = "abc123",
                isLinksetRoot = true,
            ),
        ),
    )

    @Test
    fun `totalBytesOnDisk and perGridBytesOnDisk report manifest storage by canonical grid`() {
        val rootDir = Files.createTempDirectory("manifest-accounting").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(
                rootDir = rootDir,
                freeSpaceProvider = { Long.MAX_VALUE / 4L },
            )
            val agniA = "agni_${"a".repeat(64)}"
            val agniB = "agni_${"b".repeat(64)}"
            val osgridA = "osgrid_${"c".repeat(64)}"

            store.save(manifest(agniA, "proj-1"))
            store.save(manifest(agniB, "proj-2"))
            store.save(manifest(osgridA, "proj-3"))

            val perGrid = store.perGridBytesOnDisk()
            assertTrue((perGrid["agni"] ?: 0L) > 0L)
            assertTrue((perGrid["osgrid"] ?: 0L) > 0L)
            assertEquals((perGrid["agni"] ?: 0L) + (perGrid["osgrid"] ?: 0L), store.totalBytesOnDisk())
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun `reclaimBytes sweeps tmp orphans first then oldest manifests and prunes empty dirs`() {
        val rootDir = Files.createTempDirectory("manifest-reclaim").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(
                rootDir = rootDir,
                freeSpaceProvider = { Long.MAX_VALUE / 4L },
            )
            val scopeA = "agni_${"1".repeat(64)}"
            val scopeB = "agni_${"2".repeat(64)}"
            store.save(manifest(scopeA, "proj-old"))
            store.save(manifest(scopeB, "proj-new"))

            val oldFile = File(
                File(rootDir, FileStudioBuildSyncManifestStore.hashKey(scopeA)),
                "${FileStudioBuildSyncManifestStore.hashKey("proj-old")}__${FileStudioBuildSyncManifestStore.hashKey("region-1")}.json",
            )
            val newFile = File(
                File(rootDir, FileStudioBuildSyncManifestStore.hashKey(scopeB)),
                "${FileStudioBuildSyncManifestStore.hashKey("proj-new")}__${FileStudioBuildSyncManifestStore.hashKey("region-1")}.json",
            )
            assertTrue(oldFile.setLastModified(1_000_000L))
            assertTrue(newFile.setLastModified(2_000_000L))

            val tmpOrphan = File(oldFile.parentFile, "abandoned.json.tmp")
            tmpOrphan.writeBytes(ByteArray(512) { 0x55 })

            // First reclamation only needs <= 512 bytes: sweeps .tmp orphan and preserves both manifests.
            val tmpOnly = store.reclaimBytes(256L)
            assertEquals(1, tmpOnly.filesRemoved)
            assertEquals(512L, tmpOnly.bytesFreed)
            assertFalse(tmpOrphan.exists())
            assertNotNull(store.load(scopeA, "proj-old", "region-1"))
            assertNotNull(store.load(scopeB, "proj-new", "region-1"))

            // Next reclamation evicts the oldest manifest first and prunes its empty directory.
            val oldSize = oldFile.length()
            val evicted = store.reclaimBytes(oldSize)
            assertEquals(1, evicted.filesRemoved)
            assertEquals(oldSize, evicted.bytesFreed)
            assertNull(store.load(scopeA, "proj-old", "region-1"))
            assertFalse(oldFile.parentFile.exists())
            assertNotNull(store.load(scopeB, "proj-new", "region-1"))
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun `clearAccount and clearGrid delete only matching manifests and prune empty dirs`() {
        val rootDir = Files.createTempDirectory("manifest-clear").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(
                rootDir = rootDir,
                freeSpaceProvider = { Long.MAX_VALUE / 4L },
            )
            val agniA = "agni_${"a".repeat(64)}"
            val agniB = "agni_${"b".repeat(64)}"
            val osgridA = "osgrid_${"c".repeat(64)}"

            store.save(manifest(agniA, "proj-1"))
            store.save(manifest(agniB, "proj-2"))
            store.save(manifest(osgridA, "proj-3"))

            assertTrue(store.clearAccount(agniA))
            assertNull(store.load(agniA, "proj-1", "region-1"))
            assertNotNull(store.load(agniB, "proj-2", "region-1"))
            assertNotNull(store.load(osgridA, "proj-3", "region-1"))

            assertEquals(1, store.clearGrid("agni"))
            assertNull(store.load(agniB, "proj-2", "region-1"))
            assertNotNull(store.load(osgridA, "proj-3", "region-1"))
            assertFalse(store.perGridBytesOnDisk().containsKey("agni"))
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun `save rejects when free space is insufficient or single manifest exceeds tier quota`() {
        val rootDir = Files.createTempDirectory("manifest-quota").toFile()
        try {
            val lowSpaceStore = FileStudioBuildSyncManifestStore(
                rootDir = rootDir,
                maxTotalBytes = 1024L * 1024L,
                minFreeSpaceBytes = 2L * 1024L * 1024L,
                freeSpaceProvider = { 512L * 1024L },
            )
            val scope = "agni_${"d".repeat(64)}"
            val _ = assertThrows(IOException::class.java) {
                lowSpaceStore.save(manifest(scope, "proj-low-space"))
            }
            assertEquals(0L, lowSpaceStore.totalBytesOnDisk())

            val tinyCapStore = FileStudioBuildSyncManifestStore(
                rootDir = rootDir,
                maxTotalBytes = 32L,
                minFreeSpaceBytes = 0L,
                freeSpaceProvider = { Long.MAX_VALUE / 4L },
            )
            val _ = assertThrows(IOException::class.java) {
                tinyCapStore.save(manifest(scope, "proj-too-big"))
            }
            assertEquals(0L, tinyCapStore.totalBytesOnDisk())
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun `save reclaims oldest manifests to stay within cap and updateLimits trims excess`() {
        val rootDir = Files.createTempDirectory("manifest-evict-on-save").toFile()
        try {
            val probeStore = FileStudioBuildSyncManifestStore(
                rootDir = rootDir,
                maxTotalBytes = 1024L * 1024L,
                freeSpaceProvider = { Long.MAX_VALUE / 4L },
            )
            val scope = "agni_${"e".repeat(64)}"
            probeStore.save(manifest(scope, "proj-1"))
            val singleSize = probeStore.totalBytesOnDisk()
            assertTrue(singleSize > 0L)

            val boundedStore = FileStudioBuildSyncManifestStore(
                rootDir = rootDir,
                maxTotalBytes = singleSize + (singleSize / 2L),
                freeSpaceProvider = { Long.MAX_VALUE / 4L },
            )
            // Backdate proj-1 so proj-2 evicts it.
            val dir = File(rootDir, FileStudioBuildSyncManifestStore.hashKey(scope))
            dir.listFiles()?.forEach { assertTrue(it.setLastModified(1_000_000L)) }

            boundedStore.save(manifest(scope, "proj-2"))
            assertNull(boundedStore.load(scope, "proj-1", "region-1"))
            assertNotNull(boundedStore.load(scope, "proj-2", "region-1"))
            assertTrue(boundedStore.totalBytesOnDisk() <= boundedStore.maxTotalBytes)

            boundedStore.updateLimits(1L)
            assertEquals(0L, boundedStore.totalBytesOnDisk())
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }
}
