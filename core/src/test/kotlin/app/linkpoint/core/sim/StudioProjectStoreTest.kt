package app.linkpoint.core.sim

import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream

class StudioProjectStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun atomicSaveRotatesRollingBackupsAndClearsJournal() {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("studio-backups"), maxBackups = 2)

        val v1 = sampleProject("Build v1", x = 100f)
        val v2 = sampleProject("Build v2", x = 110f)
        val v3 = sampleProject("Build v3", x = 120f)

        val _ = store.saveAtomic(v1)
        assertTrue(store.projectFile.isFile)
        assertFalse(store.tempFile.exists())
        assertFalse(store.backupFile(1).exists())

        store.appendJournalEntry(
            StudioJournalEntry(
                sequence = 1L,
                localId = 1L,
                editKind = "TRANSFORM",
                beforeJson = """{"x":100.0}""",
                afterJson = """{"x":110.0}""",
            ),
        )
        assertEquals(1, store.readJournal().entries.size)

        val _ = store.saveAtomic(v2, clearJournal = true)
        assertTrue(store.backupFile(1).isFile)
        assertFalse(store.backupFile(2).exists())
        assertEquals(0, store.readJournal().entries.size)

        val _ = store.saveAtomic(v3, clearJournal = true)
        assertTrue(store.backupFile(1).isFile)
        assertTrue(store.backupFile(2).isFile)

        // Primary has v3, bak.1 has v2, bak.2 has v1.
        val latest = store.openWithRecovery()
        assertEquals("Build v3", latest.project!!.manifest.projectName)
        assertFalse(latest.recoveredFromBackup)

        val bak1 = store.backupFile(1).inputStream().use { PrimforgeProjectCodec.read(it) }
        assertEquals("Build v2", bak1.project.manifest.projectName)

        val bak2 = store.backupFile(2).inputStream().use { PrimforgeProjectCodec.read(it) }
        assertEquals("Build v1", bak2.project.manifest.projectName)
    }

    @Test
    fun atomicSavePrunesOnlyJournalEntriesCoveredBySnapshot() {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("studio-watermark"))
        val captured = sampleProject("Captured", x = 100f)
        val included = StudioJournalEntry(
            sequence = 1L,
            localId = 1L,
            editKind = "TRANSFORM",
            beforeJson = """{"x":90.0}""",
            afterJson = """{"x":100.0}""",
        )
        val later = included.copy(sequence = 2L, beforeJson = """{"x":100.0}""", afterJson = """{"x":110.0}""")
        store.appendJournalEntry(included)
        store.appendJournalEntry(later)
        val _ = store.saveAtomic(captured, clearJournalThroughSequence = included.sequence)
        assertEquals(listOf(later), store.openWithRecovery().replayedJournalEntries)
        assertFalse(store.journalTempFile.exists())

        val _ = store.saveAtomic(sampleProject("Next snapshot", x = 110f), clearJournalThroughSequence = later.sequence)
        assertTrue(store.readJournal().entries.isEmpty())
    }

    @Test
    fun crashRecoveryDiscardsTruncatedTempFileAndReplaysValidJournalEntries() {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("studio-crash"))
        val intact = sampleProject("Intact Tower", x = 128f)
        val _ = store.saveAtomic(intact)

        // Simulate an interrupted write leaving a truncated sibling .pfs.tmp file.
        store.tempFile.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x01))

        // Append two valid JSONL undo journal entries followed by a truncated mid-write line.
        val entry1 = StudioJournalEntry(
            sequence = 1L,
            localId = 1L,
            editKind = "TRANSFORM",
            beforeJson = """{"x":128.0}""",
            afterJson = """{"x":130.0}""",
        )
        val entry2 = StudioJournalEntry(
            sequence = 2L,
            localId = 1L,
            editKind = "SHAPE",
            beforeJson = """{"hollow":0.0}""",
            afterJson = """{"hollow":0.5}""",
        )
        store.appendJournalEntry(entry1)
        store.appendJournalEntry(entry2)
        FileOutputStream(store.journalFile, true).use { fos ->
            fos.write("""{"sequence":3,"localId":1,"editKind":"TRUNCATED""".toByteArray(Charsets.UTF_8))
        }

        val status = store.inspectRecovery()
        assertTrue(status.hasProjectFile)
        assertTrue(status.hasUncommittedTempFile)
        assertTrue(status.hasRecoveryData)
        assertEquals(2, status.journalEntryCount)

        val recovered = store.openWithRecovery()
        assertNotNull(recovered.project)
        assertEquals("Intact Tower", recovered.project!!.manifest.projectName)
        assertTrue(recovered.discardedTempFile)
        assertFalse(store.tempFile.exists())
        assertFalse(recovered.recoveredFromBackup)
        assertEquals(listOf(entry1, entry2), recovered.replayedJournalEntries)
        assertEquals(1, recovered.discardedCorruptJournalLines)
    }

    @Test
    fun crashRecoveryFallsBackToRollingBackupWhenPrimaryProjectIsCorrupted() {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("studio-corrupt"))
        val _ = store.saveAtomic(sampleProject("Backup Good", x = 64f))
        val _ = store.saveAtomic(sampleProject("Primary Will Corrupt", x = 72f))

        // Corrupt the primary .pfs file.
        store.projectFile.writeBytes(byteArrayOf(0x00, 0x11, 0x22, 0x33))

        val recovered = store.openWithRecovery()
        assertNotNull(recovered.project)
        assertTrue(recovered.recoveredFromBackup)
        assertEquals("Backup Good", recovered.project!!.manifest.projectName)
    }

    @Test
    fun journalEnforcesEntryCountAndByteCapsByCompactingOldestEntries() {
        val dir = tempFolder.newFolder("studio-journal-caps")
        val entryCapStore = StudioProjectStore(
            projectDir = dir,
            maxJournalEntries = 3,
            maxJournalBytes = 64L * 1024L,
        )
        for (seq in 1L..6L) {
            entryCapStore.appendJournalEntry(
                StudioJournalEntry(
                    sequence = seq,
                    localId = seq,
                    editKind = "TRANSFORM",
                    beforeJson = """{"x":$seq}""",
                    afterJson = """{"x":${seq + 1}}""",
                ),
            )
        }
        val afterEntryCap = entryCapStore.readJournal()
        assertEquals(listOf(4L, 5L, 6L), afterEntryCap.entries.map { it.sequence })
        assertFalse(entryCapStore.journalTempFile.exists())

        // Now enforce a tighter byte cap on readJournal() to verify on-read compaction.
        val byteBudget = (entryCapStore.journalFile.length() / 2L).coerceAtLeast(160L)
        val tightStore = StudioProjectStore(
            projectDir = dir,
            maxJournalEntries = 10,
            maxJournalBytes = byteBudget,
        )
        val compactedRead = tightStore.readJournal()
        assertTrue("Expected compacted journal file to stay within byte cap", tightStore.journalFile.length() <= byteBudget)
        assertTrue("Expected newest sequence 6 to survive compaction", compactedRead.entries.last().sequence == 6L)
        assertTrue("Expected at least one oldest entry evicted", compactedRead.entries.size < 3)
    }

    @Test
    fun forDeviceTierScalesBackupsAndPrunesExcessBackupsOnSave() {
        val dir = tempFolder.newFolder("studio-tier-backups")
        val highEndStore = StudioProjectStore.forDeviceTier(dir, app.linkpoint.core.DeviceTierDefaults.HIGH_END)
        for (i in 1..4) {
            val _ = highEndStore.saveAtomic(sampleProject("Version $i", x = i.toFloat()))
        }
        assertTrue(highEndStore.backupFile(1).isFile)
        assertTrue(highEndStore.backupFile(2).isFile)
        assertTrue(highEndStore.backupFile(3).isFile)

        // Saving with CONSTRAINED tier (maxBackups = 1) rotates by rename and prunes stale bak.2/bak.3.
        val constrainedStore = StudioProjectStore.forDeviceTier(dir, app.linkpoint.core.DeviceTierDefaults.CONSTRAINED)
        val _ = constrainedStore.saveAtomic(sampleProject("Version 5", x = 5f))
        assertTrue(constrainedStore.projectFile.isFile)
        assertTrue(constrainedStore.backupFile(1).isFile)
        assertFalse(constrainedStore.backupFile(2).exists())
        assertFalse(constrainedStore.backupFile(3).exists())

        val bak1 = constrainedStore.backupFile(1).inputStream().use { PrimforgeProjectCodec.read(it) }
        assertEquals("Version 4", bak1.project.manifest.projectName)
    }

    @Test
    fun reclaimBytesRemovesTempsBackupsAndJournalWhilePreservingPrimaryProject() {
        val dir = tempFolder.newFolder("studio-reclaim")
        val store = StudioProjectStore(projectDir = dir, maxBackups = 2)
        val _ = store.saveAtomic(sampleProject("Project v1", x = 10f))
        val _ = store.saveAtomic(sampleProject("Project v2", x = 20f))
        val _ = store.saveAtomic(sampleProject("Project v3", x = 30f))
        store.tempFile.writeBytes(ByteArray(512) { 0x42 })
        for (seq in 1L..5L) {
            store.appendJournalEntry(
                StudioJournalEntry(
                    sequence = seq,
                    localId = 1L,
                    editKind = "SHAPE",
                    beforeJson = """{"v":$seq}""",
                    afterJson = """{"v":${seq + 1}}""",
                ),
            )
        }

        val primaryBytes = store.projectFile.length()
        val beforeTotal = store.totalBytesOnDisk()
        assertTrue(beforeTotal > primaryBytes)

        val result = store.reclaimBytes(bytesToFree = Long.MAX_VALUE / 4L)
        assertTrue("Expected reclaimBytes to free non-primary files", result.bytesFreed > 0L)
        assertTrue("Primary project.pfs must never be deleted by reclamation", store.projectFile.isFile)
        assertEquals(primaryBytes, store.projectFile.length())
        assertFalse("Temp file should be reclaimed", store.tempFile.exists())
        assertFalse("Backup 1 should be reclaimed", store.backupFile(1).exists())
        assertFalse("Backup 2 should be reclaimed", store.backupFile(2).exists())
        assertFalse("Journal should be reclaimed under extreme pressure", store.journalFile.exists())
        assertEquals(primaryBytes, store.totalBytesOnDisk())
    }

    @Test
    fun concurrentSaveAtomicAndReclaimBytesAcrossDistinctInstancesNeverCorruptsActiveSave() {
        val dir = tempFolder.newFolder("studio-concurrent-lock")
        val writerStore = StudioProjectStore(projectDir = dir, maxBackups = 2)
        val reclaimerStore = StudioProjectStore(projectDir = java.io.File(dir, "."), maxBackups = 2)
        val _ = writerStore.saveAtomic(sampleProject("Initial", x = 1f))

        val startLatch = java.util.concurrent.CountDownLatch(1)
        val doneLatch = java.util.concurrent.CountDownLatch(2)
        val errors = java.util.Collections.synchronizedList(ArrayList<Throwable>())

        val writerThread = Thread {
            try {
                assertTrue("Timed out waiting for startLatch", startLatch.await(10, java.util.concurrent.TimeUnit.SECONDS))
                for (i in 1..25) {
                    val _ = writerStore.saveAtomic(sampleProject("Version $i", x = i.toFloat()))
                }
            } catch (t: Throwable) {
                val _ = errors.add(t)
            } finally {
                doneLatch.countDown()
            }
        }
        val reclaimerThread = Thread {
            try {
                assertTrue("Timed out waiting for startLatch", startLatch.await(10, java.util.concurrent.TimeUnit.SECONDS))
                for (i in 1..25) {
                    val _ = reclaimerStore.reclaimBytes(Long.MAX_VALUE)
                }
            } catch (t: Throwable) {
                val _ = errors.add(t)
            } finally {
                doneLatch.countDown()
            }
        }

        writerThread.start()
        reclaimerThread.start()
        startLatch.countDown()
        assertTrue("Concurrent save/reclaim threads timed out", doneLatch.await(30, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue("Unexpected errors during concurrent save/reclaim: $errors", errors.isEmpty())
        assertTrue("Primary project.pfs must remain intact", writerStore.projectFile.isFile)
        val recovered = writerStore.openWithRecovery()
        assertNotNull("Primary project.pfs must remain readable", recovered.project)
        assertEquals("Version 25", recovered.project!!.manifest.projectName)
    }

    @Test
    fun replayJournalEntriesAppliesCreateUpdateDeleteInSequenceOrderAndSkipsInvalidPayloads() {
        val basePrim = LocalScenePrim(
            localId = 10L,
            name = "Base Cube",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
        )
        val movedPrim = basePrim.copy(x = 135f, name = "Moved Cube")
        val addedPrim = LocalScenePrim(
            localId = 11L,
            name = "Added Spire",
            x = 140f,
            y = 128f,
            z = 30f,
            sx = 2f,
            sy = 2f,
            sz = 8f,
        )
        val baseProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "Replay Test"),
            regionName = "Replay Test",
            prims = listOf(basePrim),
        )

        val entries = listOf(
            // Deliberately out of sequence order to verify sorting.
            StudioJournalEntry(
                sequence = 3L,
                localId = 10L,
                editKind = StudioProjectStore.JOURNAL_EDIT_KIND_DELETE,
                beforeJson = PrimforgeProjectCodec.encodePrimJson(movedPrim),
                afterJson = "",
            ),
            StudioJournalEntry(
                sequence = 1L,
                localId = 10L,
                editKind = StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
                beforeJson = PrimforgeProjectCodec.encodePrimJson(basePrim),
                afterJson = PrimforgeProjectCodec.encodePrimJson(movedPrim),
            ),
            StudioJournalEntry(
                sequence = 2L,
                localId = 11L,
                editKind = StudioProjectStore.JOURNAL_EDIT_KIND_CREATE,
                beforeJson = "",
                afterJson = PrimforgeProjectCodec.encodePrimJson(addedPrim),
            ),
            StudioJournalEntry(
                sequence = 4L,
                localId = 99L,
                editKind = "LEGACY",
                beforeJson = """{"x":1}""",
                afterJson = """{"x":2}""",
            ),
        )

        val replayed = StudioProjectStore.replayJournalEntries(
            project = baseProject,
            entries = entries,
        )
        assertEquals(3, replayed.appliedEntries.size)
        assertEquals(listOf(1L, 2L, 3L), replayed.appliedEntries.map { it.sequence })
        assertNotNull(replayed.project)
        assertEquals(listOf(addedPrim), replayed.project!!.prims)

        // Also verify replay synthesizes a project when no base .pfs exists yet.
        val journalOnly = StudioProjectStore.replayJournalEntries(
            project = null,
            entries = listOf(
                StudioJournalEntry(
                    sequence = 1L,
                    localId = 11L,
                    editKind = StudioProjectStore.JOURNAL_EDIT_KIND_CREATE,
                    beforeJson = "",
                    afterJson = PrimforgeProjectCodec.encodePrimJson(addedPrim),
                ),
            ),
            defaultProjectName = "Recovered Without Pfs",
        )
        assertNotNull(journalOnly.project)
        assertEquals("Recovered Without Pfs", journalOnly.project!!.manifest.projectName)
        assertEquals(listOf(addedPrim), journalOnly.project.prims)
        assertEquals(1, journalOnly.appliedEntries.size)
    }

    @Test
    fun journalDeserializesLegacyEntriesWithoutSessionIdAndRoundTripsSessionId() {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("studio-session-compat"))
        val legacyLine = """{"sequence":1,"timestampUtc":"2026-01-01T00:00:00Z","localId":10,"editKind":"CREATE","beforeJson":"","afterJson":"{}"}"""
        store.journalFile.writeText("$legacyLine\n")

        val tagged = StudioJournalEntry(
            sequence = 2L,
            localId = 11L,
            editKind = StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
            beforeJson = """{"x":1}""",
            afterJson = """{"x":2}""",
            sessionId = "session-alpha",
        )
        store.appendJournalEntry(tagged)

        val read = store.readJournal()
        assertEquals(0, read.discardedCorruptLines)
        assertEquals(2, read.entries.size)
        assertEquals(null, read.entries[0].sessionId)
        assertEquals("session-alpha", read.entries[1].sessionId)
    }

    @Test
    fun pruneJournalEntriesForSessionRemovesOnlyMatchingSessionAndPreservesProjectFile() {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("studio-prune-session"))
        val _ = store.saveAtomic(sampleProject("Saved Project", x = 42f), clearJournal = true)
        val projectBytesBefore = store.projectFile.readBytes()

        val legacyEntry = StudioJournalEntry(
            sequence = 1L,
            localId = 1L,
            editKind = StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
            beforeJson = "",
            afterJson = """{"v":1}""",
            sessionId = null,
        )
        val otherSessionEntry = StudioJournalEntry(
            sequence = 2L,
            localId = 2L,
            editKind = StudioProjectStore.JOURNAL_EDIT_KIND_CREATE,
            beforeJson = "",
            afterJson = """{"v":2}""",
            sessionId = "session-prev",
        )
        val currentSessionEntry1 = StudioJournalEntry(
            sequence = 3L,
            localId = 3L,
            editKind = StudioProjectStore.JOURNAL_EDIT_KIND_CREATE,
            beforeJson = "",
            afterJson = """{"v":3}""",
            sessionId = "session-current",
        )
        val currentSessionEntry2 = StudioJournalEntry(
            sequence = 4L,
            localId = 3L,
            editKind = StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
            beforeJson = """{"v":3}""",
            afterJson = """{"v":4}""",
            sessionId = "session-current",
        )
        store.appendJournalEntry(legacyEntry)
        store.appendJournalEntry(otherSessionEntry)
        store.appendJournalEntry(currentSessionEntry1)
        store.appendJournalEntry(currentSessionEntry2)

        val prunedCount = store.pruneJournalEntriesForSession("session-current")
        assertEquals(2, prunedCount)
        assertEquals(listOf(legacyEntry, otherSessionEntry), store.readJournal().entries)
        assertTrue(store.projectFile.isFile)
        assertEquals(projectBytesBefore.toList(), store.projectFile.readBytes().toList())

        // Pruning the remaining tagged session still leaves the legacy null-session entry intact.
        assertEquals(1, store.pruneJournalEntriesForSession("session-prev"))
        assertEquals(listOf(legacyEntry), store.readJournal().entries)

        // Pruning an empty-tail journal deletes journal.jsonl without touching project.pfs.
        store.clearJournal()
        store.appendJournalEntry(currentSessionEntry1)
        assertEquals(1, store.pruneJournalEntriesForSession("session-current"))
        assertFalse(store.journalFile.exists())
        assertTrue(store.readJournal().entries.isEmpty())
        assertTrue(store.projectFile.isFile)
    }

    private fun sampleProject(name: String, x: Float): PrimforgeProject = PrimforgeProject(
        manifest = PfsManifest(projectName = name),
        regionName = "Studio Region",
        prims = listOf(
            LocalScenePrim(
                localId = 1L,
                name = "Core Pillar",
                x = x,
                y = 128f,
                z = 24f,
                sx = 2f,
                sy = 2f,
                sz = 4f,
                rotation = Quat.aroundZ(0.5f),
                params = PrimParams(profileHollow = 0.3f),
            ),
        ),
    )
}
