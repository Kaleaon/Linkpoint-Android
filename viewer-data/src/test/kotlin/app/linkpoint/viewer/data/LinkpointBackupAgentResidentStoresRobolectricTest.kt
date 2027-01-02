package app.linkpoint.viewer.data

import android.app.Application
import android.app.backup.FullBackupDataOutput
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class LinkpointBackupAgentResidentStoresRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    private class TestableAgent(
        base: Context,
        private val onSuperFullBackup: (FullBackupDataOutput) -> Unit = {},
    ) : LinkpointBackupAgent() {
        init {
            attachBaseContext(base)
        }

        @Throws(IOException::class)
        override fun performSuperFullBackup(data: FullBackupDataOutput) {
            onSuperFullBackup(data)
        }

        override fun reconcileRestoredNotificationChannels(prefs: Prefs) {
            // Skip notification channel reconciliation in store-focused unit tests.
        }
    }

    private fun newFullBackupDataOutput(): FullBackupDataOutput = ReflectionHelpers.callConstructor(
        FullBackupDataOutput::class.java,
        ReflectionHelpers.ClassParameter.from(Long::class.javaPrimitiveType, 1024L * 1024L),
    )

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val _ = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val _ = app.getSharedPreferences(Prefs.LOCALE_PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        for (spec in ResidentStoreBackupRegistry.ALLOWLISTED_STORES) {
            val f = File(app.filesDir, spec.relativePath)
            if (f.exists()) {
                val _ = f.deleteRecursively()
            }
        }
        val _ = LinkpointBackupAgent.stagedBackupFile(app).delete()
        val _ = LinkpointBackupAgent.stagedResidentStoresFile(app).delete()
    }

    @Test
    fun onFullBackupSkipsResidentStoresWhenOptInIsFalse() {
        val prefs = Prefs(app)
        prefs.autoBackupSettingsEnabled = true
        prefs.autoBackupResidentStoresEnabled = false
        val ledgerDir = File(app.filesDir, "linden_ledger").apply { val _ = mkdirs() }
        File(ledgerDir, "ledger.json").writeText("""{"entries":[1]}""")

        var storesStagedDuringBackup = false
        val agent = TestableAgent(app) {
            storesStagedDuringBackup = LinkpointBackupAgent.stagedResidentStoresFile(app).exists()
        }
        agent.onFullBackup(newFullBackupDataOutput())

        assertFalse("Resident stores zip must NOT be staged when opt-in is false", storesStagedDuringBackup)
        assertFalse(LinkpointBackupAgent.stagedResidentStoresFile(app).exists())
    }

    @Test
    fun onFullBackupStagesAndRestoresResidentStoresWhenOptInIsTrueAndDeletesInFinally() {
        val prefs = Prefs(app)
        prefs.autoBackupSettingsEnabled = true
        prefs.autoBackupResidentStoresEnabled = true

        val ledgerFile = File(app.filesDir, "linden_ledger/entries.json").apply {
            val _ = parentFile?.mkdirs()
            writeText("""{"tx":"abc","amount":100}""")
        }
        val streamFile = File(app.filesDir, "stream_library.json").apply {
            writeText("""[{"name":"LoFi","url":"https://example.invalid/lofi"}]""")
        }
        val outboxSecret = File(app.filesDir, "offline_outbox/secret.bin").apply {
            val _ = parentFile?.mkdirs()
            writeText("MUST_NOT_BACKUP")
        }

        var capturedZipBytes: ByteArray? = null
        val backupAgent = TestableAgent(app) {
            val stagedStores = LinkpointBackupAgent.stagedResidentStoresFile(app)
            assertTrue("Staged resident stores zip must exist during super.onFullBackup", stagedStores.isFile)
            assertTrue(stagedStores.length() <= LinkpointBackupAgent.MAX_RESIDENT_STORES_BACKUP_BYTES)
            capturedZipBytes = stagedStores.readBytes()
        }
        backupAgent.onFullBackup(newFullBackupDataOutput())

        assertFalse(
            "Staged resident stores zip must be deleted after onFullBackup",
            LinkpointBackupAgent.stagedResidentStoresFile(app).exists(),
        )
        assertFalse(
            "Staged settings json must be deleted after onFullBackup",
            LinkpointBackupAgent.stagedBackupFile(app).exists(),
        )
        assertNotNull(capturedZipBytes)

        // Wipe local stores and simulate Android Auto Backup restoring the staged zip.
        val _ = ledgerFile.parentFile?.deleteRecursively()
        val _ = streamFile.delete()
        val _ = outboxSecret.parentFile?.deleteRecursively()

        LinkpointBackupAgent.stagedResidentStoresFile(app).writeBytes(capturedZipBytes!!)
        val restoreAgent = TestableAgent(app)
        restoreAgent.onRestoreFinished()

        assertFalse(
            "Staged resident stores zip must be deleted after onRestoreFinished",
            LinkpointBackupAgent.stagedResidentStoresFile(app).exists(),
        )
        assertEquals("""{"tx":"abc","amount":100}""", File(app.filesDir, "linden_ledger/entries.json").readText())
        assertEquals(
            """[{"name":"LoFi","url":"https://example.invalid/lofi"}]""",
            File(app.filesDir, "stream_library.json").readText(),
        )
        assertFalse("Forbidden offline_outbox must never be restored", File(app.filesDir, "offline_outbox").exists())
    }

    @Test
    fun onFullBackupDeletesStagedStoresZipEvenWhenSuperThrows() {
        val prefs = Prefs(app)
        prefs.autoBackupResidentStoresEnabled = true
        File(app.filesDir, "stream_library.json").writeText("""[]""")

        val agent = TestableAgent(app) {
            assertTrue(LinkpointBackupAgent.stagedResidentStoresFile(app).isFile)
            throw IOException("Simulated backup failure")
        }

        try {
            agent.onFullBackup(newFullBackupDataOutput())
            fail("Expected IOException")
        } catch (_: IOException) {
            // Expected
        }

        assertFalse(
            "Staged resident stores zip must be deleted in finally even on exception",
            LinkpointBackupAgent.stagedResidentStoresFile(app).exists(),
        )
    }

    @Test
    fun onRestoreFinishedFailsClosedOnTamperedZipSlipResidentStoresArchive() {
        val stagedStores = LinkpointBackupAgent.stagedResidentStoresFile(app)
        ZipOutputStream(stagedStores.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("stores/../escaped.txt"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }

        val restoreAgent = TestableAgent(app)
        restoreAgent.onRestoreFinished()

        assertFalse("Malicious staged zip must be deleted", stagedStores.exists())
        assertFalse("Escaped file must not exist", File(app.filesDir.parentFile, "escaped.txt").exists())
    }

    @Test
    fun stagedBytesUsedAndReclaimStaleFilesRespectGraceWindowAndOldestFirstOrder() {
        val nowMs = 1_000_000_000L
        val graceMs = LinkpointBackupAgent.STAGED_FILE_GRACE_WINDOW_MS

        val stagedStores = LinkpointBackupAgent.stagedResidentStoresFile(app).apply {
            writeBytes(ByteArray(320) { 1 })
            assertTrue(setLastModified(nowMs - graceMs - 60_000L))
        }
        val stagedSettings = LinkpointBackupAgent.stagedBackupFile(app).apply {
            writeBytes(ByteArray(180) { 2 })
            assertTrue(setLastModified(nowMs - 5_000L))
        }
        val unrelated = File(app.filesDir, "stream_library.json").apply {
            writeText("""[{"name":"Keep"}]""")
        }

        assertEquals(500L, LinkpointBackupAgent.stagedBytesUsed(app.filesDir))

        // Respecting grace window removes only the expired resident stores archive.
        val reclaimed = LinkpointBackupAgent.reclaimStaleFiles(
            filesDir = app.filesDir,
            bytesToFree = Long.MAX_VALUE,
            bypassGraceWindow = false,
            graceWindowMs = graceMs,
            nowMs = nowMs,
        )
        assertEquals(1, reclaimed.filesRemoved)
        assertEquals(320L, reclaimed.bytesFreed)
        assertFalse("Expired staged resident stores zip should be reclaimed", stagedStores.exists())
        assertTrue("Fresh staged settings json within grace window must be preserved", stagedSettings.exists())
        assertTrue("Unrelated resident store file must be preserved", unrelated.exists())

        // cleanupStaleFiles also respects grace window.
        assertEquals(0, LinkpointBackupAgent.cleanupStaleFiles(app.filesDir, maxAgeMs = graceMs, nowMs = nowMs))
        assertTrue(stagedSettings.exists())

        // bypassGraceWindow = true reclaims even recently modified staged files.
        val bypassed = LinkpointBackupAgent.reclaimStaleFiles(
            filesDir = app.filesDir,
            bytesToFree = Long.MAX_VALUE,
            bypassGraceWindow = true,
            graceWindowMs = graceMs,
            nowMs = nowMs,
        )
        assertEquals(1, bypassed.filesRemoved)
        assertEquals(180L, bypassed.bytesFreed)
        assertFalse(stagedSettings.exists())
        assertEquals(0L, LinkpointBackupAgent.stagedBytesUsed(app.filesDir))
        assertTrue(unrelated.exists())
    }

    @Test
    fun activeBackupRunPreventsStagedFileReclamationAndCleanup() {
        val prefs = Prefs(app)
        prefs.autoBackupSettingsEnabled = true
        prefs.autoBackupResidentStoresEnabled = true
        File(app.filesDir, "stream_library.json").writeText("""[{"name":"Active"}]""")

        val externalTarget = File(app.cacheDir, "external_backup_symlink_target.bin").apply {
            writeBytes(ByteArray(64) { 7 })
        }

        var observedBytesDuringBackup = 0L
        var reclaimedDuringBackup = 0
        var sweptDuringBackup = 0
        val agent = TestableAgent(app) {
            val stagedStores = LinkpointBackupAgent.stagedResidentStoresFile(app)
            val stagedSettings = LinkpointBackupAgent.stagedBackupFile(app)
            assertTrue(stagedStores.isFile)
            assertTrue(stagedSettings.isFile)
            observedBytesDuringBackup = LinkpointBackupAgent.stagedBytesUsed(app.filesDir)

            // Even with bypassGraceWindow = true and maxAgeMs = 0L, in-process active run protects staged files.
            reclaimedDuringBackup = LinkpointBackupAgent.reclaimStaleFiles(
                filesDir = app.filesDir,
                bytesToFree = Long.MAX_VALUE,
                bypassGraceWindow = true,
            ).filesRemoved
            sweptDuringBackup = LinkpointBackupAgent.cleanupStaleFiles(
                filesDir = app.filesDir,
                maxAgeMs = 0L,
            )
            assertTrue("Staged stores zip must remain during active onFullBackup", stagedStores.exists())
            assertTrue("Staged settings json must remain during active onFullBackup", stagedSettings.exists())
        }

        agent.onFullBackup(newFullBackupDataOutput())

        assertTrue("Expected non-zero staged bytes during active backup", observedBytesDuringBackup > 0L)
        assertEquals(0, reclaimedDuringBackup)
        assertEquals(0, sweptDuringBackup)
        assertEquals(0L, LinkpointBackupAgent.stagedBytesUsed(app.filesDir))

        // Symlink with staged filename is skipped by accounting and cleanup.
        val symlinkPath = LinkpointBackupAgent.stagedBackupFile(app)
        val _ = Files.createSymbolicLink(symlinkPath.toPath(), externalTarget.toPath())
        try {
            assertEquals(0L, LinkpointBackupAgent.stagedBytesUsed(app.filesDir))
            assertEquals(0, LinkpointBackupAgent.cleanupStaleFiles(app.filesDir, maxAgeMs = 0L))
            assertTrue(externalTarget.exists())
            assertTrue(Files.isSymbolicLink(symlinkPath.toPath()))
        } finally {
            val _ = Files.deleteIfExists(symlinkPath.toPath())
            val _ = externalTarget.delete()
        }
    }
}
