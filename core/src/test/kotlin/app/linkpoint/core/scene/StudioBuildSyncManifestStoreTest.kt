package app.linkpoint.core.scene

import app.linkpoint.core.cache.GridCacheKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StudioBuildSyncManifestStoreTest {
    private val aliceHash = "a".repeat(64)
    private val bobHash = "b".repeat(64)
    private val agniAlice = "agni_$aliceHash"
    private val agniBob = "agni_$bobHash"
    private val customGridKey = GridCacheKey.fromIdentity("my_opensim", "http://127.0.0.1:9000/")
    private val customAlice = "${customGridKey}_$aliceHash"
    private val customBob = "${customGridKey}_$bobHash"

    @Test
    fun parseCanonicalAccountScopeSplitsValidScopesAndRejectsInvalidOnes() {
        assertEquals("agni" to aliceHash, GridCacheKey.parseCanonicalAccountScope(agniAlice))
        assertEquals(customGridKey to aliceHash, GridCacheKey.parseCanonicalAccountScope(customAlice))
        assertEquals("agni" to aliceHash, GridCacheKey.parseCanonicalAccountScope("  AGNI_${"A".repeat(64)}  "))
        assertEquals("local" to aliceHash, GridCacheKey.parseCanonicalAccountScope("mock_$aliceHash"))

        assertNull(GridCacheKey.parseCanonicalAccountScope(""))
        assertNull(GridCacheKey.parseCanonicalAccountScope("   "))
        assertNull(GridCacheKey.parseCanonicalAccountScope("_$aliceHash"))
        assertNull(GridCacheKey.parseCanonicalAccountScope("agni_"))
        assertNull(GridCacheKey.parseCanonicalAccountScope("agni_notahash"))
        assertNull(GridCacheKey.parseCanonicalAccountScope("agni_${"a".repeat(63)}"))
        assertNull(GridCacheKey.parseCanonicalAccountScope("agni_${"g".repeat(64)}"))
        assertNull(GridCacheKey.parseCanonicalAccountScope("plain-account-scope"))
    }

    @Test
    fun canonicalScopesWriteUnderGridCacheKeyAndAccountHash() {
        val tempDir = Files.createTempDirectory("studio-sync-canonical-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            val manifest = sampleManifest(accountScope = customAlice, projectId = "proj-1", regionId = "region-1")
            store.save(manifest)

            val expectedFile = File(
                File(File(tempDir, customGridKey), aliceHash),
                "${FileStudioBuildSyncManifestStore.hashKey("proj-1")}__${FileStudioBuildSyncManifestStore.hashKey("region-1")}.json",
            )
            assertTrue("Expected canonical manifest at ${expectedFile.absolutePath}", expectedFile.isFile)
            assertEquals(manifest, store.load(customAlice, "proj-1", "region-1"))
            assertEquals(listOf(manifest), store.listForAccount(customAlice))
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun lazyMigrationOnLoadMovesLegacyHashedAndSanitizedFilesAndPrunesEmptyDirs() {
        val tempDir = Files.createTempDirectory("studio-sync-migrate-load-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            val hashedManifest = sampleManifest(accountScope = agniAlice, projectId = "proj-hashed", regionId = "reg-1")
            val sanitizedManifest = sampleManifest(accountScope = agniBob, projectId = "proj-sanitized", regionId = "reg-2")

            // Plant legacy flat hashed manifest for agniAlice.
            val legacyHashedDir = File(tempDir, FileStudioBuildSyncManifestStore.hashKey(agniAlice))
            val _ = legacyHashedDir.mkdirs()
            val legacyHashedFile = File(
                legacyHashedDir,
                "${FileStudioBuildSyncManifestStore.hashKey("proj-hashed")}__${FileStudioBuildSyncManifestStore.hashKey("reg-1")}.json",
            )
            legacyHashedFile.writeText(
                """{"schemaVersion":1,"accountScope":"$agniAlice","projectId":"proj-hashed","projectName":"Project","regionId":"reg-1"}""",
                Charsets.UTF_8,
            )

            // Plant legacy flat sanitized manifest for agniBob.
            val legacySanitizedDir = File(tempDir, FileStudioBuildSyncManifestStore.sanitizeKey(agniBob))
            val _ = legacySanitizedDir.mkdirs()
            val legacySanitizedFile = File(
                legacySanitizedDir,
                "${FileStudioBuildSyncManifestStore.sanitizeKey("proj-sanitized")}__${FileStudioBuildSyncManifestStore.sanitizeKey("reg-2")}.json",
            )
            legacySanitizedFile.writeText(
                """{"schemaVersion":1,"accountScope":"$agniBob","projectId":"proj-sanitized","projectName":"Project","regionId":"reg-2"}""",
                Charsets.UTF_8,
            )

            assertTrue(store.sharedLegacyBytesOnDisk() > 0L)
            assertTrue(store.perGridBytesOnDisk().isEmpty())

            val loadedHashed = requireNotNull(store.load(agniAlice, "proj-hashed", "reg-1"))
            assertEquals(hashedManifest.projectId, loadedHashed.projectId)
            assertFalse("Legacy hashed file must be removed after migration", legacyHashedFile.exists())
            assertFalse("Empty legacy hashed dir must be pruned", legacyHashedDir.exists())

            val loadedSanitized = requireNotNull(store.load(agniBob, "proj-sanitized", "reg-2"))
            assertEquals(sanitizedManifest.projectId, loadedSanitized.projectId)
            assertFalse("Legacy sanitized file must be removed after migration", legacySanitizedFile.exists())
            assertFalse("Empty legacy sanitized dir must be pruned", legacySanitizedDir.exists())

            assertEquals(0L, store.sharedLegacyBytesOnDisk())
            assertTrue((store.perGridBytesOnDisk()["agni"] ?: 0L) > 0L)
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun lazyMigrationOnListForAccountMovesLegacyAndDropsSupersededDuplicates() {
        val tempDir = Files.createTempDirectory("studio-sync-migrate-list-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            val newerCanonical = sampleManifest(
                accountScope = agniAlice,
                projectId = "proj-shared",
                projectName = "Canonical Newer",
                regionId = "reg-1",
            )
            store.save(newerCanonical)

            // Plant a superseded legacy flat file for proj-shared and a legacy-only file for proj-old.
            val legacyDir = File(tempDir, FileStudioBuildSyncManifestStore.hashKey(agniAlice))
            val _ = legacyDir.mkdirs()
            val supersededFile = File(
                legacyDir,
                "${FileStudioBuildSyncManifestStore.hashKey("proj-shared")}__${FileStudioBuildSyncManifestStore.hashKey("reg-1")}.json",
            )
            supersededFile.writeText(
                """{"schemaVersion":1,"accountScope":"$agniAlice","projectId":"proj-shared","projectName":"Legacy Older","regionId":"reg-1"}""",
                Charsets.UTF_8,
            )
            val legacyOnlyFile = File(
                legacyDir,
                "${FileStudioBuildSyncManifestStore.hashKey("proj-old")}__${FileStudioBuildSyncManifestStore.hashKey("reg-2")}.json",
            )
            legacyOnlyFile.writeText(
                """{"schemaVersion":1,"accountScope":"$agniAlice","projectId":"proj-old","projectName":"Legacy Only","regionId":"reg-2"}""",
                Charsets.UTF_8,
            )

            val listed = store.listForAccount(agniAlice)
            assertEquals(2, listed.size)
            assertEquals("Canonical Newer", listed.first { it.projectId == "proj-shared" }.projectName)
            assertEquals("Legacy Only", listed.first { it.projectId == "proj-old" }.projectName)
            assertFalse("Superseded legacy file must be deleted", supersededFile.exists())
            assertFalse("Migrated legacy file must be moved out of legacy dir", legacyOnlyFile.exists())
            assertFalse("Empty legacy dir must be pruned", legacyDir.exists())
            assertEquals(0L, store.sharedLegacyBytesOnDisk())
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun saveRemovesSupersededLegacyFilesAndPrunesEmptyDirs() {
        val tempDir = Files.createTempDirectory("studio-sync-save-cleanup-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            val legacyDir = File(tempDir, FileStudioBuildSyncManifestStore.hashKey(customAlice))
            val _ = legacyDir.mkdirs()
            val legacyFile = File(
                legacyDir,
                "${FileStudioBuildSyncManifestStore.hashKey("proj-1")}__${FileStudioBuildSyncManifestStore.hashKey("reg-1")}.json",
            )
            legacyFile.writeText(
                """{"schemaVersion":1,"accountScope":"$customAlice","projectId":"proj-1","projectName":"Old","regionId":"reg-1"}""",
                Charsets.UTF_8,
            )

            val updated = sampleManifest(
                accountScope = customAlice,
                projectId = "proj-1",
                projectName = "Updated",
                regionId = "reg-1",
            )
            store.save(updated)

            assertFalse(legacyFile.exists())
            assertFalse(legacyDir.exists())
            assertEquals("Updated", store.load(customAlice, "proj-1", "reg-1")?.projectName)
            assertEquals(0L, store.sharedLegacyBytesOnDisk())
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun clearAccountRemovesCanonicalAndLegacyDirsWithoutTouchingSiblings() {
        val tempDir = Files.createTempDirectory("studio-sync-clear-account-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            val aliceManifest = sampleManifest(accountScope = customAlice, projectId = "p1", regionId = "r1")
            val bobManifest = sampleManifest(accountScope = customBob, projectId = "p1", regionId = "r1")
            val agniManifest = sampleManifest(accountScope = agniAlice, projectId = "p1", regionId = "r1")
            store.save(aliceManifest)
            store.save(bobManifest)
            store.save(agniManifest)

            // Also plant an unmigrated legacy flat manifest for customAlice.
            val legacyDir = File(tempDir, FileStudioBuildSyncManifestStore.hashKey(customAlice))
            val _ = legacyDir.mkdirs()
            File(legacyDir, "legacy.json").writeText(
                """{"schemaVersion":1,"accountScope":"$customAlice","projectId":"p2","projectName":"Legacy","regionId":"r2"}""",
                Charsets.UTF_8,
            )

            store.clearAccount(customAlice)

            assertNull(store.load(customAlice, "p1", "r1"))
            assertTrue(store.listForAccount(customAlice).isEmpty())
            assertFalse(legacyDir.exists())
            assertEquals(bobManifest, store.load(customBob, "p1", "r1"))
            assertEquals(agniManifest, store.load(agniAlice, "p1", "r1"))
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun clearGridPurgesGridAndRejectsBlankKey() {
        val tempDir = Files.createTempDirectory("studio-sync-clear-grid-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            val defaultScope = "${GridCacheKey.DEFAULT}_$aliceHash"
            val defaultManifest = sampleManifest(accountScope = defaultScope, projectId = "p-def", regionId = "r-def")
            val customManifestA = sampleManifest(accountScope = customAlice, projectId = "p1", regionId = "r1")
            val customManifestB = sampleManifest(accountScope = customBob, projectId = "p2", regionId = "r2")
            val agniManifest = sampleManifest(accountScope = agniAlice, projectId = "p3", regionId = "r3")

            store.save(defaultManifest)
            store.save(customManifestA)
            store.save(customManifestB)
            store.save(agniManifest)

            // Blank grid key must be rejected and never touch GridCacheKey.DEFAULT.
            store.clearGrid("")
            store.clearGrid("   ")
            assertEquals(defaultManifest, store.load(defaultScope, "p-def", "r-def"))

            store.clearGrid(customGridKey)
            assertNull(store.load(customAlice, "p1", "r1"))
            assertNull(store.load(customBob, "p2", "r2"))
            assertFalse(store.perGridBytesOnDisk().containsKey(customGridKey))
            assertEquals(agniManifest, store.load(agniAlice, "p3", "r3"))
            assertEquals(defaultManifest, store.load(defaultScope, "p-def", "r-def"))
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun clearAllGridsRemovesCanonicalAndLegacyFiles() {
        val tempDir = Files.createTempDirectory("studio-sync-clear-all-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            store.save(sampleManifest(accountScope = agniAlice, projectId = "p1", regionId = "r1"))
            store.save(sampleManifest(accountScope = customAlice, projectId = "p2", regionId = "r2"))
            store.save(sampleManifest(accountScope = "non-canonical-account", projectId = "p3", regionId = "r3"))

            assertTrue(store.totalBytesOnDisk() > 0L)
            store.clearAllGrids()

            assertEquals(0L, store.totalBytesOnDisk())
            assertEquals(0L, store.sharedLegacyBytesOnDisk())
            assertTrue(store.perGridBytesOnDisk().isEmpty())
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun byteAccountingReportsPerGridAndLegacyBytesWithoutDecodingJson() {
        val tempDir = Files.createTempDirectory("studio-sync-bytes-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            store.save(sampleManifest(accountScope = agniAlice, projectId = "p1", regionId = "r1"))
            store.save(sampleManifest(accountScope = customAlice, projectId = "p2", regionId = "r2"))
            store.save(sampleManifest(accountScope = "non-canonical-user", projectId = "p3", regionId = "r3"))

            // Drop a malformed JSON file inside a canonical dir to prove byte accounting does not decode JSON.
            val malformed = File(File(File(tempDir, "agni"), bobHash), "malformed.json")
            val _ = malformed.parentFile.mkdirs()
            malformed.writeText("{not-valid-json", Charsets.UTF_8)

            // Drop a .tmp file which should not be counted.
            val tmpFile = File(File(File(tempDir, "agni"), bobHash), "inflight.json.tmp")
            tmpFile.writeText("temporary-bytes", Charsets.UTF_8)

            val perGrid = store.perGridBytesOnDisk()
            val legacyBytes = store.sharedLegacyBytesOnDisk()
            assertTrue((perGrid["agni"] ?: 0L) > malformed.length())
            assertTrue((perGrid[customGridKey] ?: 0L) > 0L)
            assertTrue(legacyBytes > 0L)
            assertEquals(perGrid.values.sum() + legacyBytes, store.totalBytesOnDisk())
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun inMemoryStoreSupportsClearAccountClearGridAndClearAll() {
        val store = InMemoryStudioBuildSyncManifestStore()
        val defaultScope = "${GridCacheKey.DEFAULT}_$aliceHash"
        store.save(sampleManifest(accountScope = defaultScope, projectId = "p0", regionId = "r0"))
        store.save(sampleManifest(accountScope = customAlice, projectId = "p1", regionId = "r1"))
        store.save(sampleManifest(accountScope = customBob, projectId = "p2", regionId = "r2"))
        store.save(sampleManifest(accountScope = agniAlice, projectId = "p3", regionId = "r3"))

        store.clearGrid("")
        assertNotNull(store.load(defaultScope, "p0", "r0"))

        store.clearAccount(customAlice)
        assertNull(store.load(customAlice, "p1", "r1"))
        assertNotNull(store.load(customBob, "p2", "r2"))

        store.clearGrid(customGridKey)
        assertNull(store.load(customBob, "p2", "r2"))
        assertNotNull(store.load(agniAlice, "p3", "r3"))

        store.clearAllGrids()
        assertNull(store.load(agniAlice, "p3", "r3"))
        assertNull(store.load(defaultScope, "p0", "r0"))
        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(0L, store.totalBytesOnDisk())
    }

    private fun sampleManifest(
        accountScope: String,
        projectId: String,
        regionId: String,
        projectName: String = "Project",
    ): StudioBuildSyncManifest = StudioBuildSyncManifest(
        accountScope = accountScope,
        projectId = projectId,
        projectName = projectName,
        regionId = regionId,
    )
}
