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
}
