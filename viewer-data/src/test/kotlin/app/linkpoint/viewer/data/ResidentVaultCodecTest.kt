package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.SecureRandom
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

class ResidentVaultCodecTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleSettingsDocument(): SettingsBackupDocument = SettingsBackupDocument(
        schemaVersion = 2,
        exportedAtUtc = "2026-12-20T12:00:00Z",
        appVersion = "2.6.0-test",
        categories = mapOf(
            SettingsCategory.APPEARANCE_UI to mapOf(
                "palette" to TypedPrefValue.StringVal("synthwave"),
            ),
            SettingsCategory.GRAPHICS_PHOTOTOOLS to mapOf(
                "draw_distance_meters" to TypedPrefValue.FloatVal(192f),
            ),
            SettingsCategory.CONTROLS_AUDIO to mapOf(
                "master_volume" to TypedPrefValue.FloatVal(0.65f),
            ),
            SettingsCategory.GRIDS_NAVIGATION to mapOf(
                "grid" to TypedPrefValue.StringVal("osgrid"),
            ),
            SettingsCategory.SOCIAL_AO to mapOf(
                "chat_logs_enabled" to TypedPrefValue.BooleanVal(true),
            ),
            SettingsCategory.ADVANCED_STORAGE to mapOf(
                Prefs.KEY_AUTO_BACKUP_RESIDENT_STORES_ENABLED to TypedPrefValue.BooleanVal(true),
            ),
        ),
    )

    @Test
    fun roundTripsAllSixSettingsCategoriesAndAllAllowlistedResidentStores() {
        val sourceFilesDir = tempFolder.newFolder("source_files")
        val targetFilesDir = tempFolder.newFolder("target_files")
        val stagingDir = tempFolder.newFolder("staging")

        // Seed every single allowlisted store path (22 roots across 21 stores).
        val expectedPayloads = LinkedHashMap<String, ByteArray>()
        for (spec in ResidentStoreBackupRegistry.ALLOWLISTED_STORES) {
            when (spec.kind) {
                ResidentStoreKind.SINGLE_FILE -> {
                    val file = File(sourceFilesDir, spec.relativePath)
                    val content = """{"store":"${spec.id}","version":1}""".toByteArray(Charsets.UTF_8)
                    file.writeBytes(content)
                    expectedPayloads[spec.relativePath] = content
                }

                ResidentStoreKind.DIRECTORY -> {
                    val dir = File(sourceFilesDir, spec.relativePath)
                    val _ = dir.mkdirs()
                    val nested = File(dir, "agni/entry_${spec.id}.json")
                    val _ = nested.parentFile?.mkdirs()
                    val content = """{"store":"${spec.id}","group":"${spec.group.wireKey}"}""".toByteArray(Charsets.UTF_8)
                    nested.writeBytes(content)
                    expectedPayloads["${spec.relativePath}/agni/entry_${spec.id}.json"] = content
                    // Verify .tmp files are skipped
                    File(dir, "scratch.tmp").writeText("transient-temp-should-not-export")
                }
            }
        }

        // Seed forbidden directories and files that must NEVER be exported.
        val outboxDir = File(sourceFilesDir, "offline_outbox").apply { val _ = mkdirs() }
        File(outboxDir, "crypto_key.bin").writeText("FORBIDDEN_OUTBOX_KEY")
        val bugReportsDir = File(sourceFilesDir, "bug_reports").apply { val _ = mkdirs() }
        File(bugReportsDir, "crash.log").writeText("FORBIDDEN_CRASH_LOG")
        File(sourceFilesDir, "linkpoint.xml").writeText("FORBIDDEN_LINKPOINT_XML")

        val vaultFile = File(tempFolder.root, "resident.lpvault")
        val passphrase = "correct-horse-battery".toCharArray()
        FileOutputStream(vaultFile).use { out ->
            ResidentVaultCodec.exportVaultToStream(
                filesDir = sourceFilesDir,
                settingsDocument = sampleSettingsDocument(),
                storeGroups = ResidentStoreGroup.entries.toSet(),
                passphrase = passphrase,
                outputStream = out,
                stagingParentDir = stagingDir,
                pbkdf2Iterations = 10_000,
            )
        }

        assertTrue("Vault file must have LPVAULT1 magic header", ResidentVaultCodec.isVaultFile(vaultFile))
        val rawVaultText = vaultFile.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("Encrypted vault must not expose plaintext store content", rawVaultText.contains("entry_linden_ledger"))
        assertFalse("Encrypted vault must not contain forbidden outbox content", rawVaultText.contains("FORBIDDEN_OUTBOX_KEY"))

        // Inspect without writing to targetFilesDir.
        val inspectResult = ResidentVaultCodec.inspectVault(
            vaultFile = vaultFile,
            passphrase = passphrase,
            stagingParentDir = stagingDir,
        )
        assertTrue("Expected inspectVault success, got $inspectResult", inspectResult is ResidentVaultInspectResult.Success)
        val preview = (inspectResult as ResidentVaultInspectResult.Success).preview
        assertNotNull(preview.settingsDocument)
        assertEquals(SettingsCategory.entries.toSet(), preview.settingsDocument!!.nonEmptyCategories())
        assertEquals(ResidentStoreGroup.entries.toSet(), preview.nonEmptyStoreGroups)
        assertEquals(expectedPayloads.size, preview.totalStoreFiles)
        assertTrue("Inspect must not touch target filesDir", targetFilesDir.listFiles().orEmpty().isEmpty())

        // Restore into clean targetFilesDir.
        val restoreResult = ResidentVaultCodec.restoreVault(
            vaultFile = vaultFile,
            passphrase = passphrase,
            filesDir = targetFilesDir,
            selectedGroups = ResidentStoreGroup.entries.toSet(),
            stagingParentDir = stagingDir,
        )
        assertTrue("Expected restoreVault success, got $restoreResult", restoreResult is ResidentVaultRestoreResult.Success)
        val success = restoreResult as ResidentVaultRestoreResult.Success
        assertEquals(ResidentStoreGroup.entries.toSet(), success.restoredGroups)
        assertEquals(expectedPayloads.size, success.restoredFileCount)

        for ((relPath, expectedBytes) in expectedPayloads) {
            val restoredFile = File(targetFilesDir, relPath)
            assertTrue("Expected restored file $relPath", restoredFile.isFile)
            assertArrayEquals("Content mismatch for $relPath", expectedBytes, restoredFile.readBytes())
        }
        assertFalse("Forbidden offline_outbox must not be restored", File(targetFilesDir, "offline_outbox").exists())
        assertFalse("Forbidden bug_reports must not be restored", File(targetFilesDir, "bug_reports").exists())
        assertFalse("Forbidden linkpoint.xml must not be restored", File(targetFilesDir, "linkpoint.xml").exists())
        assertFalse("Temporary .tmp files must not be restored", File(targetFilesDir, "linden_ledger/scratch.tmp").exists())
    }

    @Test
    fun rejectsShortPassphraseWrongPassphraseCiphertextTamperAndHeaderAadTamper() {
        val sourceFilesDir = tempFolder.newFolder("src_crypto")
        val stagingDir = tempFolder.newFolder("staging_crypto")
        val ledgerDir = File(sourceFilesDir, "linden_ledger").apply { val _ = mkdirs() }
        File(ledgerDir, "tx.json").writeText("""{"amount":500}""")

        // Short passphrase (< 8 chars) rejected synchronously on export.
        var threwShort = false
        try {
            ResidentVaultCodec.exportVaultToStream(
                filesDir = sourceFilesDir,
                settingsDocument = sampleSettingsDocument(),
                storeGroups = setOf(ResidentStoreGroup.ECONOMY_MERCHANT),
                passphrase = "short7!".toCharArray(),
                outputStream = ByteArrayOutputStream(),
                stagingParentDir = stagingDir,
                pbkdf2Iterations = 10_000,
            )
        } catch (_: IllegalArgumentException) {
            threwShort = true
        }
        assertTrue("Passphrase shorter than 8 characters must be rejected", threwShort)

        val vaultFile = File(tempFolder.root, "valid.lpvault")
        val passphrase = "strong-passphrase-123".toCharArray()
        FileOutputStream(vaultFile).use { out ->
            ResidentVaultCodec.exportVaultToStream(
                filesDir = sourceFilesDir,
                settingsDocument = sampleSettingsDocument(),
                storeGroups = setOf(ResidentStoreGroup.ECONOMY_MERCHANT),
                passphrase = passphrase,
                outputStream = out,
                stagingParentDir = stagingDir,
                pbkdf2Iterations = 10_000,
            )
        }

        // Wrong passphrase -> WRONG_PASSPHRASE_OR_TAMPERED
        val wrongResult = ResidentVaultCodec.inspectVault(
            vaultFile = vaultFile,
            passphrase = "wrong-passphrase-999".toCharArray(),
            stagingParentDir = stagingDir,
        )
        assertTrue(wrongResult is ResidentVaultInspectResult.Failure)
        assertEquals(
            ResidentVaultError.WRONG_PASSPHRASE_OR_TAMPERED,
            (wrongResult as ResidentVaultInspectResult.Failure).error,
        )

        // Flip a ciphertext byte -> WRONG_PASSPHRASE_OR_TAMPERED
        val tamperedCipher = File(tempFolder.root, "tampered_cipher.lpvault")
        val bytes = vaultFile.readBytes()
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
        tamperedCipher.writeBytes(bytes)
        val cipherTamperResult = ResidentVaultCodec.inspectVault(
            vaultFile = tamperedCipher,
            passphrase = passphrase,
            stagingParentDir = stagingDir,
        )
        assertTrue(cipherTamperResult is ResidentVaultInspectResult.Failure)
        assertEquals(
            ResidentVaultError.WRONG_PASSPHRASE_OR_TAMPERED,
            (cipherTamperResult as ResidentVaultInspectResult.Failure).error,
        )

        // Flip a byte inside the JSON header (keeping valid JSON) -> AAD verification fails
        val original = vaultFile.readBytes()
        val headerLen = ByteBuffer.wrap(original, 10, 4).int
        val headerText = String(original, 14, headerLen, Charsets.UTF_8)
        val mutatedHeaderText = headerText.replace("2.6.0-test", "9.9.9-evil")
        assertEquals("Header length must stay equal for AAD tamper test", headerText.length, mutatedHeaderText.length)
        val mutatedBytes = original.copyOf()
        System.arraycopy(mutatedHeaderText.toByteArray(Charsets.UTF_8), 0, mutatedBytes, 14, headerLen)
        val tamperedHeaderFile = File(tempFolder.root, "tampered_header.lpvault")
        tamperedHeaderFile.writeBytes(mutatedBytes)

        val aadResult = ResidentVaultCodec.inspectVault(
            vaultFile = tamperedHeaderFile,
            passphrase = passphrase,
            stagingParentDir = stagingDir,
        )
        assertTrue(aadResult is ResidentVaultInspectResult.Failure)
        assertEquals(
            ResidentVaultError.WRONG_PASSPHRASE_OR_TAMPERED,
            (aadResult as ResidentVaultInspectResult.Failure).error,
        )
    }

    @Test
    fun failsClosedOnZipSlipForbiddenEntryZipBombAndInvalidSettingsPayload() {
        val stagingDir = tempFolder.newFolder("staging_malicious")
        val targetDir = tempFolder.newFolder("target_malicious")
        val passphrase = "audit-passphrase-2026".toCharArray()

        // 1. Zip-slip entry (`stores/../escape.txt`)
        val zipSlipVault = writeCraftedVault(
            name = "zip_slip.lpvault",
            passphrase = passphrase,
            entries = mapOf("stores/../escape.txt" to "pwned".toByteArray()),
        )
        val zipSlipRes = ResidentVaultCodec.restoreVault(
            vaultFile = zipSlipVault,
            passphrase = passphrase,
            filesDir = targetDir,
            selectedGroups = ResidentStoreGroup.entries.toSet(),
            stagingParentDir = stagingDir,
        )
        assertTrue(zipSlipRes is ResidentVaultRestoreResult.Failure)
        assertEquals(ResidentVaultError.UNSAFE_ARCHIVE_ENTRY, (zipSlipRes as ResidentVaultRestoreResult.Failure).error)
        assertFalse(File(targetDir.parentFile, "escape.txt").exists())

        // 2. Forbidden store entry (`stores/offline_outbox/keys.json`)
        val forbiddenVault = writeCraftedVault(
            name = "forbidden.lpvault",
            passphrase = passphrase,
            entries = mapOf("stores/offline_outbox/keys.json" to "{}".toByteArray()),
        )
        val forbiddenRes = ResidentVaultCodec.inspectVault(
            vaultFile = forbiddenVault,
            passphrase = passphrase,
            stagingParentDir = stagingDir,
        )
        assertTrue(forbiddenRes is ResidentVaultInspectResult.Failure)
        assertEquals(ResidentVaultError.UNSAFE_ARCHIVE_ENTRY, (forbiddenRes as ResidentVaultInspectResult.Failure).error)

        // 3. Zip-bomb exceeding maxDecompressedBytes
        val bombVault = writeCraftedVault(
            name = "bomb.lpvault",
            passphrase = passphrase,
            entries = mapOf("stores/linden_ledger/big.json" to ByteArray(32 * 1024) { 'A'.code.toByte() }),
        )
        val bombRes = ResidentVaultCodec.inspectVault(
            vaultFile = bombVault,
            passphrase = passphrase,
            stagingParentDir = stagingDir,
            maxDecompressedBytes = 4 * 1024L,
        )
        assertTrue(bombRes is ResidentVaultInspectResult.Failure)
        assertEquals(ResidentVaultError.ARCHIVE_TOO_LARGE, (bombRes as ResidentVaultInspectResult.Failure).error)

        // 4. Forbidden secret key injected inside settings.json
        val badSettingsJson = """{"schemaVersion":2,"exportedAtUtc":"2026-12-20T00:00:00Z","appVersion":"2.6.0","categories":{"advanced_storage":{"mcp_bearer_token":{"type":"string","value":"stolen"}}}}"""
        val badSettingsVault = writeCraftedVault(
            name = "bad_settings.lpvault",
            passphrase = passphrase,
            entries = mapOf("settings.json" to badSettingsJson.toByteArray(Charsets.UTF_8)),
        )
        val badSettingsRes = ResidentVaultCodec.inspectVault(
            vaultFile = badSettingsVault,
            passphrase = passphrase,
            stagingParentDir = stagingDir,
        )
        assertTrue(badSettingsRes is ResidentVaultInspectResult.Failure)
        assertEquals(
            ResidentVaultError.INVALID_SETTINGS_PAYLOAD,
            (badSettingsRes as ResidentVaultInspectResult.Failure).error,
        )
    }

    @Test
    fun autoBackupZipEnforcesBudgetPrioritizesCompactStoresAndCapsOlderChatLogSegments() {
        val sourceDir = tempFolder.newFolder("ab_source")
        val targetDir = tempFolder.newFolder("ab_target")
        val stagingDir = tempFolder.newFolder("ab_staging")

        // Compact priority stores.
        val ledgerFile = File(sourceDir, "linden_ledger/entries.json").apply {
            val _ = parentFile?.mkdirs()
            writeText("""[{"id":"tx-1","amount":250}]""")
        }
        val streamFile = File(sourceDir, "stream_library.json").apply {
            writeText("""[{"name":"Jazz Club","url":"https://example.invalid/jazz"}]""")
        }

        // Chat logs: 6 uncompressible 12 KiB segments with ascending timestamps.
        val chatDir = File(sourceDir, "chat_logs").apply { val _ = mkdirs() }
        val rng = Random(42L)
        val segmentFiles = (1..6).map { idx ->
            val f = File(chatDir, "segment_0$idx.bin")
            val payload = ByteArray(12 * 1024).also { rng.nextBytes(it) }
            f.writeBytes(payload)
            val _ = f.setLastModified(1_700_000_000_000L + idx * 10_000L)
            f
        }

        val budgetBytes = 48L * 1024L
        val zipFile = File(tempFolder.root, "auto_backup_resident_stores.zip")
        val stageResult = ResidentVaultCodec.encodeAutoBackupZip(
            filesDir = sourceDir,
            targetZipFile = zipFile,
            maxCompressedBytes = budgetBytes,
        )

        assertTrue("Archive must stay strictly within budget", stageResult.archiveBytes <= budgetBytes)
        assertTrue("Archive file on disk must stay within budget", zipFile.length() <= budgetBytes)
        assertTrue("Older chat log segments must be truncated when over budget", stageResult.truncatedFileCount > 0)

        val restoreResult = ResidentVaultCodec.restoreAutoBackupZip(
            zipFile = zipFile,
            filesDir = targetDir,
            stagingParentDir = stagingDir,
            maxCompressedBytes = budgetBytes,
        )
        assertTrue("Expected restoreAutoBackupZip success, got $restoreResult", restoreResult is ResidentVaultRestoreResult.Success)

        // Compact stores must always survive truncation.
        assertEquals(ledgerFile.readText(), File(targetDir, "linden_ledger/entries.json").readText())
        assertEquals(streamFile.readText(), File(targetDir, "stream_library.json").readText())
        // Newest chat log segment must be preserved while oldest was dropped.
        assertTrue("Newest chat log segment should be preserved", File(targetDir, "chat_logs/segment_06.bin").isFile)
        assertFalse("Oldest chat log segment should be truncated under budget", File(targetDir, "chat_logs/segment_01.bin").isFile)
        assertArrayEquals(segmentFiles.last().readBytes(), File(targetDir, "chat_logs/segment_06.bin").readBytes())
    }

    private fun writeCraftedVault(
        name: String,
        passphrase: CharArray,
        entries: Map<String, ByteArray>,
        encodeSalt: (ByteArray) -> String = { Base64.Default.encode(it) },
        encodeIv: (ByteArray) -> String = { Base64.Default.encode(it) },
    ): File {
        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                for ((entryName, payload) in entries) {
                    zos.putNextEntry(ZipEntry(entryName))
                    zos.write(payload)
                    zos.closeEntry()
                }
            }
            baos.toByteArray()
        }
        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val iterations = 10_000
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        val rawKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        val key = SecretKeySpec(rawKey, "AES")

        val headerJson = """{"format":"linkpoint.resident_vault.v1","kdf":"PBKDF2WithHmacSHA256","iterations":$iterations,"saltB64":"${encodeSalt(salt)}","ivB64":"${encodeIv(iv)}","exportedAtUtc":"2026-12-20T00:00:00Z","appVersion":"2.6.0","settingsCategories":[],"storeGroups":[]}"""
        val headerBytes = headerJson.toByteArray(Charsets.UTF_8)
        val prefix = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { dos ->
                dos.write("LPVAULT1".toByteArray(Charsets.US_ASCII))
                dos.writeShort(1)
                dos.writeInt(headerBytes.size)
                dos.write(headerBytes)
            }
            baos.toByteArray()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(prefix)
        val ciphertext = cipher.doFinal(zipBytes)

        val outFile = File(tempFolder.root, name)
        outFile.writeBytes(prefix + ciphertext)
        return outFile
    }

    @Test
    fun stagingAccountingReclaimsOldestFirstAndSkipsNonMatchingAndSymlinks() {
        val stagingDir = tempFolder.newFolder("vault_staging_reclaim")
        val externalTarget = tempFolder.newFile("external_target.bin").apply {
            writeBytes(ByteArray(500) { 9 })
        }

        val oldestExport = File(stagingDir, "vault_export_old.zip.tmp").apply {
            writeBytes(ByteArray(100) { 1 })
            assertTrue(setLastModified(1_000L))
        }
        val middleRestoreDir = File(stagingDir, "vault_restore_mid").apply {
            assertTrue(mkdirs())
        }
        val middleRestoreFile = File(middleRestoreDir, "extracted/store.json").apply {
            assertTrue(parentFile?.mkdirs() == true)
            writeBytes(ByteArray(200) { 2 })
            assertTrue(setLastModified(2_000L))
        }
        val newerInspect = File(stagingDir, "vault_inspect_new.zip.tmp").apply {
            writeBytes(ByteArray(300) { 3 })
            assertTrue(setLastModified(3_000L))
        }
        val newestAutoBackupDir = File(stagingDir, "autobackup_restore_newest").apply {
            assertTrue(mkdirs())
        }
        val newestAutoBackupFile = File(newestAutoBackupDir, "decrypted.zip").apply {
            writeBytes(ByteArray(400) { 4 })
            assertTrue(setLastModified(4_000L))
        }
        val unrelated = File(stagingDir, "unrelated_cache.tmp").apply {
            writeBytes(ByteArray(700) { 5 })
        }
        val symlinkFile = File(stagingDir, "vault_export_symlink.zip.tmp")
        val _ = Files.createSymbolicLink(symlinkFile.toPath(), externalTarget.toPath())

        // Accounting includes only managed non-symlink staging files (100 + 200 + 300 + 400 = 1000).
        assertEquals(1_000L, ResidentVaultCodec.stagedBytesUsed(stagingDir))

        // Partial reclamation frees oldest files first and prunes now-empty restore dir.
        val partial = ResidentVaultCodec.reclaimStaleBytes(stagingDir, bytesToFree = 250L)
        assertEquals(2, partial.filesRemoved)
        assertEquals(300L, partial.bytesFreed)
        assertFalse(oldestExport.exists())
        assertFalse(middleRestoreFile.exists())
        assertFalse("Empty vault_restore dir should be pruned", middleRestoreDir.exists())
        assertTrue(newerInspect.exists())
        assertTrue(newestAutoBackupFile.exists())
        assertTrue("Unrelated file must be preserved", unrelated.exists())
        assertTrue("Symlink target must be preserved", externalTarget.exists())
        assertTrue("Symlink itself must be skipped", Files.isSymbolicLink(symlinkFile.toPath()))
        assertEquals(700L, ResidentVaultCodec.stagedBytesUsed(stagingDir))

        // Cleanup sweeps remaining orphans and empty staging dirs.
        val swept = ResidentVaultCodec.cleanupStaleFiles(stagingDir)
        assertEquals(2, swept)
        assertFalse(newerInspect.exists())
        assertFalse(newestAutoBackupDir.exists())
        assertEquals(0L, ResidentVaultCodec.stagedBytesUsed(stagingDir))
        assertTrue(unrelated.exists())
        assertTrue(externalTarget.exists())
    }

    @Test
    fun stagingCleanupPreservesInFlightFilesAndDirectoriesAndSweepsOrphans() {
        val stagingDir = tempFolder.newFolder("vault_staging_inflight")
        val activeExport = File(stagingDir, "vault_export_active.zip.tmp").apply {
            writeBytes(ByteArray(150) { 1 })
            assertTrue(setLastModified(1_000L))
        }
        val activeRestoreDir = File(stagingDir, "vault_restore_active").apply {
            assertTrue(mkdirs())
        }
        val activeRestoreFile = File(activeRestoreDir, "decrypted.zip").apply {
            writeBytes(ByteArray(250) { 2 })
            assertTrue(setLastModified(1_500L))
        }
        val orphanInspect = File(stagingDir, "vault_inspect_orphan.zip.tmp").apply {
            writeBytes(ByteArray(120) { 3 })
            assertTrue(setLastModified(2_000L))
        }

        ResidentVaultCodec.registerInFlightStagingPathForTesting(activeExport)
        ResidentVaultCodec.registerInFlightStagingPathForTesting(activeRestoreDir)
        try {
            assertEquals(520L, ResidentVaultCodec.stagedBytesUsed(stagingDir))

            val reclaimed = ResidentVaultCodec.reclaimStaleBytes(stagingDir, bytesToFree = 10_000L)
            assertEquals(1, reclaimed.filesRemoved)
            assertEquals(120L, reclaimed.bytesFreed)
            assertFalse(orphanInspect.exists())
            assertTrue("In-flight export temp zip must be preserved", activeExport.exists())
            assertTrue("In-flight restore directory must be preserved", activeRestoreDir.exists())
            assertTrue("File inside in-flight restore directory must be preserved", activeRestoreFile.exists())

            assertEquals(0, ResidentVaultCodec.cleanupStaleFiles(stagingDir))
            assertTrue(activeExport.exists())
            assertTrue(activeRestoreFile.exists())
        } finally {
            ResidentVaultCodec.unregisterInFlightStagingPathForTesting(activeExport)
            ResidentVaultCodec.unregisterInFlightStagingPathForTesting(activeRestoreDir)
        }

        val sweptAfterRelease = ResidentVaultCodec.cleanupStaleFiles(stagingDir)
        assertEquals(2, sweptAfterRelease)
        assertFalse(activeExport.exists())
        assertFalse(activeRestoreDir.exists())
        assertEquals(0L, ResidentVaultCodec.stagedBytesUsed(stagingDir))
    }

    @Test
    fun acceptsUnpaddedBase64SaltAndIvInVaultHeader() {
        val stagingDir = tempFolder.newFolder("staging_unpadded")
        val targetDir = tempFolder.newFolder("target_unpadded")
        val passphrase = "unpadded-passphrase-2026".toCharArray()
        val expectedBytes = """{"amount":42}""".toByteArray(Charsets.UTF_8)

        val unpaddedVault = writeCraftedVault(
            name = "unpadded_header.lpvault",
            passphrase = passphrase,
            entries = mapOf("stores/linden_ledger/tx.json" to expectedBytes),
            encodeSalt = { salt ->
                val encoded = Base64.Default.encode(salt)
                assertTrue("16-byte Base64 salt should be padded before trimming", encoded.endsWith("=="))
                encoded.trimEnd('=')
            },
            encodeIv = { iv -> Base64.Default.encode(iv).trimEnd('=') },
        )

        val inspectResult = ResidentVaultCodec.inspectVault(
            vaultFile = unpaddedVault,
            passphrase = passphrase,
            stagingParentDir = stagingDir,
        )
        assertTrue("Expected inspectVault success for unpadded Base64 header, got $inspectResult", inspectResult is ResidentVaultInspectResult.Success)
        val preview = (inspectResult as ResidentVaultInspectResult.Success).preview
        assertEquals(1, preview.totalStoreFiles)

        val restoreResult = ResidentVaultCodec.restoreVault(
            vaultFile = unpaddedVault,
            passphrase = passphrase,
            filesDir = targetDir,
            selectedGroups = setOf(ResidentStoreGroup.ECONOMY_MERCHANT),
            stagingParentDir = stagingDir,
        )
        assertTrue("Expected restoreVault success for unpadded Base64 header, got $restoreResult", restoreResult is ResidentVaultRestoreResult.Success)
        assertArrayEquals(expectedBytes, File(targetDir, "linden_ledger/tx.json").readBytes())
    }

    @Test
    fun rejectsMalformedBase64SaltOrIvInVaultHeader() {
        val stagingDir = tempFolder.newFolder("staging_malformed_b64")
        val passphrase = "malformed-b64-passphrase".toCharArray()
        val entries = mapOf("stores/linden_ledger/tx.json" to "{}".toByteArray(Charsets.UTF_8))

        val cases = listOf(
            writeCraftedVault(
                name = "bad_salt_chars.lpvault",
                passphrase = passphrase,
                entries = entries,
                encodeSalt = { "!!!not-valid-base64!!!" },
            ),
            writeCraftedVault(
                name = "bad_salt_whitespace.lpvault",
                passphrase = passphrase,
                entries = entries,
                encodeSalt = { salt ->
                    val encoded = Base64.Default.encode(salt)
                    encoded.substring(0, 4) + " " + encoded.substring(4)
                },
            ),
            writeCraftedVault(
                name = "bad_iv_chars.lpvault",
                passphrase = passphrase,
                entries = entries,
                encodeIv = { "***invalid-iv***" },
            ),
            writeCraftedVault(
                name = "bad_iv_whitespace.lpvault",
                passphrase = passphrase,
                entries = entries,
                encodeIv = { iv ->
                    val encoded = Base64.Default.encode(iv)
                    encoded.substring(0, 4) + "\\n" + encoded.substring(4)
                },
            ),
        )

        for (vaultFile in cases) {
            val result = ResidentVaultCodec.inspectVault(
                vaultFile = vaultFile,
                passphrase = passphrase,
                stagingParentDir = stagingDir,
            )
            assertTrue("Expected Failure for ${vaultFile.name}, got $result", result is ResidentVaultInspectResult.Failure)
            assertEquals(
                "Expected MALFORMED_VAULT for ${vaultFile.name}",
                ResidentVaultError.MALFORMED_VAULT,
                (result as ResidentVaultInspectResult.Failure).error,
            )
        }
    }
}
