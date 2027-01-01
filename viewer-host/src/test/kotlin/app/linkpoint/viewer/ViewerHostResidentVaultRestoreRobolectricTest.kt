package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ResidentStoreGroup
import app.linkpoint.viewer.data.ResidentVaultCodec
import app.linkpoint.viewer.data.ResidentVaultInspectResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.drawDistanceMeters
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostResidentVaultRestoreRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    @Test
    fun exportAndRestoreResidentVaultRepopulatesStoresAndResyncsHostWithoutRestart() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sourceSp = app.getSharedPreferences("vault_src_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sourceSp.edit().clear().commit()
        val sourcePrefs = Prefs(sourceSp, DeviceTierDefaults.STANDARD)
        sourcePrefs.paletteKey = "synthwave"
        sourcePrefs.drawDistanceMeters = 224f
        sourcePrefs.autoBackupResidentStoresEnabled = true
        val sourceHost = ViewerHost(app, sourcePrefs).also { createdHosts += it }

        // Seed representative files across all 4 resident store groups.
        val chatFile = File(app.filesDir, "chat_logs/agni/local.jsonl").apply {
            val _ = parentFile?.mkdirs()
            writeText("""{"msg":"hello vault"}""")
        }
        val ledgerFile = File(app.filesDir, "linden_ledger/agni/tx.json").apply {
            val _ = parentFile?.mkdirs()
            writeText("""{"tx":"linden-1","amount":420}""")
        }
        val lookbookFile = File(app.filesDir, "outfit_lookbook/agni/entries.json").apply {
            val _ = parentFile?.mkdirs()
            writeText("""[{"id":"look-1","name":"Cyberpunk"}]""")
        }
        val streamFile = File(app.filesDir, "stream_library.json").apply {
            writeText("""[{"name":"Ambient","url":"https://example.invalid/ambient"}]""")
        }

        val measured = sourceHost.measureResidentStoreGroupBytes()
        assertTrue((measured[ResidentStoreGroup.CHAT_SOCIAL] ?: 0L) > 0L)
        assertTrue((measured[ResidentStoreGroup.ECONOMY_MERCHANT] ?: 0L) > 0L)
        assertTrue((measured[ResidentStoreGroup.WARDROBE_INVENTORY] ?: 0L) > 0L)
        assertTrue((measured[ResidentStoreGroup.WORLD_SCRIPTING] ?: 0L) > 0L)

        val vaultFile = File(tempFolder.root, "host_export.lpvault")
        val passphrase = "vault-host-passphrase".toCharArray()
        FileOutputStream(vaultFile).use { out ->
            sourceHost.exportResidentVaultToStream(
                categories = SettingsCategory.entries.toSet(),
                storeGroups = ResidentStoreGroup.entries.toSet(),
                passphrase = passphrase,
                outputStream = out,
            )
        }
        assertTrue(ResidentVaultCodec.isVaultFile(vaultFile))

        // Wipe disk stores and spin up a clean ViewerHost with default prefs.
        val _ = File(app.filesDir, "chat_logs").deleteRecursively()
        val _ = File(app.filesDir, "linden_ledger").deleteRecursively()
        val _ = File(app.filesDir, "outfit_lookbook").deleteRecursively()
        val _ = streamFile.delete()

        val targetSp = app.getSharedPreferences("vault_dst_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = targetSp.edit().clear().commit()
        val targetPrefs = Prefs(targetSp, DeviceTierDefaults.STANDARD)
        val targetHost = ViewerHost(app, targetPrefs).also { createdHosts += it }
        assertFalse(targetHost.autoBackupResidentStoresEnabled.value)

        // Inspect first.
        val inspect = targetHost.inspectResidentVault(vaultFile, passphrase)
        assertTrue("Expected inspect success, got $inspect", inspect is ResidentVaultInspectResult.Success)

        // Restore all categories + all store groups onto the live targetHost.
        val apply = targetHost.restoreResidentVault(
            vaultFile = vaultFile,
            passphrase = passphrase,
            selectedCategories = SettingsCategory.entries.toSet(),
            selectedGroups = ResidentStoreGroup.entries.toSet(),
        )
        assertTrue("Expected restore success, got $apply", apply is ResidentVaultApplyOutcome.Success)
        val outcome = apply as ResidentVaultApplyOutcome.Success
        assertEquals(ResidentStoreGroup.entries.toSet(), outcome.restoredGroups)
        assertTrue(outcome.restoredFileCount >= 4)

        // Verify live host StateFlows & Prefs resynced without restart.
        assertEquals("synthwave", targetHost.palette.value)
        assertEquals(224f, targetPrefs.drawDistanceMeters, 0.01f)
        assertTrue(targetHost.autoBackupResidentStoresEnabled.value)
        assertTrue(targetPrefs.autoBackupResidentStoresEnabled)

        // Verify all 4 resident store payloads are back on disk.
        assertEquals("""{"msg":"hello vault"}""", chatFile.readText())
        assertEquals("""{"tx":"linden-1","amount":420}""", ledgerFile.readText())
        assertEquals("""[{"id":"look-1","name":"Cyberpunk"}]""", lookbookFile.readText())
        assertEquals("""[{"name":"Ambient","url":"https://example.invalid/ambient"}]""", streamFile.readText())
    }
}
