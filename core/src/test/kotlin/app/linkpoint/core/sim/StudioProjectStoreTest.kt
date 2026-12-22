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
