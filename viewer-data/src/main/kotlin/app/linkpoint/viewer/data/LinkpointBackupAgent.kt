package app.linkpoint.viewer.data

import android.app.NotificationManager
import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import app.linkpoint.core.cache.PurgeResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.atomic.AtomicInteger

/**
 * Custom [BackupAgent] for Android Auto Backup and Device-to-Device Transfer.
 *
 * Security invariant: `linkpoint.xml` is never backed up directly because [SecretStore] stores
 * Android Keystore-encrypted blobs in that file. Instead, [onFullBackup] exports only keys
 * allowlisted by [PrefsKeyRegistry] via [SettingsBackupCodec.encode] (canonical Settings Backup v2
 * JSON) into a temporary staged JSON file ([STAGED_BACKUP_FILE_NAME]) under private storage and
 * deletes it immediately after backup.
 *
 * [onRestoreFinished] fail-closed validates the restored JSON (both v2 and legacy v1) via
 * [SettingsBackupCodec.decode], hydrates [Prefs] across allowlisted categories while preserving
 * `locale_prefs.xml`, and deletes the staged file even when decoding fails.
 */
open class LinkpointBackupAgent : BackupAgent() {

    override fun onBackup(
        oldState: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        newState: ParcelFileDescriptor?,
    ) {
        // Full backup (onFullBackup) is used exclusively; key-value backup is not used.
    }

    override fun onRestore(
        data: BackupDataInput?,
        appVersionCode: Int,
        newState: ParcelFileDescriptor?,
    ) {
        // Full restore (onRestoreFinished) is used exclusively; key-value restore is not used.
    }

    @Throws(IOException::class)
    override fun onFullBackup(data: FullBackupDataOutput) {
        val _ = activeRunCount.incrementAndGet()
        val stagedFile = stagedBackupFile(this)
        val stagedStoresFile = stagedResidentStoresFile(this)
        try {
            deleteStagedFileQuietly(stagedFile)
            deleteStagedFileQuietly(stagedStoresFile)
            val prefs = Prefs(this)
            if (prefs.autoBackupSettingsEnabled) {
                val document = prefs.exportSettingsBackup(
                    appVersion = ViewerDataHostBridge.resolveAppVersionName(this),
                    categories = SettingsCategory.entries.toSet(),
                )
                val encodedBytes = SettingsBackupCodec.encode(document).toByteArray(Charsets.UTF_8)
                if (encodedBytes.size.toLong() <= MAX_BACKUP_BYTES) {
                    stagedFile.parentFile?.let { parent ->
                        if (!parent.exists()) {
                            val _ = parent.mkdirs()
                        }
                    }
                    stagedFile.writeBytes(encodedBytes)
                } else {
                    Log.w(
                        TAG,
                        "Skipping staged Auto Backup settings payload: ${encodedBytes.size} bytes exceeds limit $MAX_BACKUP_BYTES",
                    )
                }
            }
            if (prefs.autoBackupResidentStoresEnabled) {
                try {
                    val stageResult = ResidentVaultCodec.encodeAutoBackupZip(
                        filesDir = filesDir,
                        targetZipFile = stagedStoresFile,
                        maxCompressedBytes = MAX_RESIDENT_STORES_BACKUP_BYTES,
                    )
                    if (stageResult.packedFileCount == 0) {
                        deleteStagedFileQuietly(stagedStoresFile)
                    } else if (stageResult.truncatedFileCount > 0) {
                        Log.i(
                            TAG,
                            "Staged Auto Backup resident stores (${stageResult.packedFileCount} files, ${stageResult.archiveBytes} bytes; truncated ${stageResult.truncatedFileCount} older files for 20 MiB budget)",
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Skipping staged Auto Backup resident stores payload", e)
                    deleteStagedFileQuietly(stagedStoresFile)
                }
            }
            performSuperFullBackup(data)
        } finally {
            deleteStagedFileQuietly(stagedFile)
            deleteStagedFileQuietly(stagedStoresFile)
            val _ = activeRunCount.decrementAndGet()
        }
    }

    override fun onRestoreFinished() {
        val _ = activeRunCount.incrementAndGet()
        try {
            super.onRestoreFinished()
            restoreStagedSettings()
            restoreStagedResidentStores()
        } finally {
            val _ = activeRunCount.decrementAndGet()
        }
    }

    private fun restoreStagedSettings() {
        val stagedFile = stagedBackupFile(this)
        if (!stagedFile.isFile) return
        try {
            val rawBytes = readBoundedFileBytes(stagedFile, MAX_BACKUP_BYTES)
            if (rawBytes == null) {
                Log.w(TAG, "Ignoring restored Auto Backup settings: file exceeds $MAX_BACKUP_BYTES bytes")
                return
            }
            val rawJson = rawBytes.toString(Charsets.UTF_8)
            when (val parsed = SettingsBackupCodec.decode(rawJson)) {
                is SettingsBackupParseResult.Failure -> {
                    Log.w(
                        TAG,
                        "Ignoring invalid restored Auto Backup settings (${parsed.error}): ${parsed.detail}",
                    )
                }

                is SettingsBackupParseResult.Success -> {
                    val prefs = Prefs(this)
                    val documentToApply = stripLocaleKeysIfLocalePrefsRestored(prefs, parsed.document)
                    val _ = prefs.importSettingsBackup(
                        document = documentToApply,
                        selectedCategories = SettingsCategory.entries.toSet(),
                        commit = true,
                    )
                    prefs.setPendingNotificationChannelRestoreReconcileSync(true)
                    reconcileNotificationChannelSoundsSafe(prefs)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to hydrate restored Auto Backup settings; failing closed", e)
        } finally {
            deleteStagedFileQuietly(stagedFile)
        }
    }

    private fun restoreStagedResidentStores() {
        val stagedStoresFile = stagedResidentStoresFile(this)
        if (!stagedStoresFile.isFile) return
        try {
            when (
                val restored = ResidentVaultCodec.restoreAutoBackupZip(
                    zipFile = stagedStoresFile,
                    filesDir = filesDir,
                    stagingParentDir = cacheDir,
                    maxCompressedBytes = MAX_RESIDENT_STORES_BACKUP_BYTES,
                )
            ) {
                is ResidentVaultRestoreResult.Failure -> {
                    Log.w(
                        TAG,
                        "Ignoring invalid restored Auto Backup resident stores (${restored.error}): ${restored.detail}",
                    )
                }

                is ResidentVaultRestoreResult.Success -> {
                    Log.i(
                        TAG,
                        "Restored ${restored.restoredFileCount} resident store files across ${restored.restoredGroups.size} groups from Auto Backup",
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to restore Auto Backup resident stores; failing closed", e)
        } finally {
            deleteStagedFileQuietly(stagedStoresFile)
        }
    }

    private fun reconcileNotificationChannelSoundsSafe(prefs: Prefs) {
        try {
            reconcileRestoredNotificationChannels(prefs)
            if (runCatching { getSystemService(NotificationManager::class.java) }.getOrNull() != null) {
                prefs.setPendingNotificationChannelRestoreReconcileSync(false)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to reconcile notification channel sounds during Auto Backup restore", e)
        }
    }

    /** Seam allowing unit/Robolectric tests to observe or fault-inject restore-time reconciliation. */
    open fun reconcileRestoredNotificationChannels(prefs: Prefs) {
        ViewerDataHostBridge.reconcileNotificationChannelSounds(
            context = this,
            prefs = prefs,
        )
    }

    /** Seam allowing unit/Robolectric tests to observe the staged file during [onFullBackup]. */
    @Throws(IOException::class)
    open fun performSuperFullBackup(data: FullBackupDataOutput) {
        super.onFullBackup(data)
    }

    private fun stripLocaleKeysIfLocalePrefsRestored(
        prefs: Prefs,
        document: SettingsBackupDocument,
    ): SettingsBackupDocument {
        if (prefs.localeSp === prefs.sp || !prefs.localeSp.contains(Prefs.KEY_APP_LANGUAGE_TAG)) {
            return document
        }
        val appearance = document.categories[SettingsCategory.APPEARANCE_UI] ?: return document
        if (Prefs.KEY_APP_LANGUAGE_TAG !in appearance && Prefs.KEY_APP_LOCALE_TAGS !in appearance) {
            return document
        }
        val filteredAppearance = appearance.filterKeys { key ->
            key != Prefs.KEY_APP_LANGUAGE_TAG && key != Prefs.KEY_APP_LOCALE_TAGS
        }
        val updatedCategories = LinkedHashMap(document.categories)
        updatedCategories[SettingsCategory.APPEARANCE_UI] = filteredAppearance
        return document.copy(categories = updatedCategories)
    }

    private fun readBoundedFileBytes(file: File, maxBytes: Long): ByteArray? {
        if (file.length() > maxBytes) return null
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }

    private fun deleteStagedFileQuietly(file: File) {
        if (file.exists()) {
            val _ = runCatching { file.delete() }
        }
    }

    companion object {
        private const val TAG = "LinkpointBackupAgent"

        /** Dedicated staged JSON filename under [Context.getFilesDir] (`domain="file"`). */
        const val STAGED_BACKUP_FILE_NAME: String = "auto_backup_settings.json"

        /** Dedicated staged resident stores ZIP filename under [Context.getFilesDir] (`domain="file"`). */
        const val STAGED_RESIDENT_STORES_FILE_NAME: String = "auto_backup_resident_stores.zip"

        /** Maximum accepted staged settings backup size (2 MiB, matching SAF restore). */
        const val MAX_BACKUP_BYTES: Long = SettingsBackupCodec.MAX_BACKUP_FILE_BYTES

        /** Strict compressed byte budget for staged Auto Backup resident stores (20 MiB). */
        const val MAX_RESIDENT_STORES_BACKUP_BYTES: Long = 20L * 1024L * 1024L

        /**
         * Grace window protecting recently modified Auto Backup staging files during background
         * sweeps in case Android runs [LinkpointBackupAgent] in another process.
         */
        const val STAGED_FILE_GRACE_WINDOW_MS: Long = 10L * 60L * 1000L

        private val activeRunCount = AtomicInteger(0)

        fun stagedBackupFile(context: Context): File = File(context.filesDir, STAGED_BACKUP_FILE_NAME)

        fun stagedResidentStoresFile(context: Context): File = File(context.filesDir, STAGED_RESIDENT_STORES_FILE_NAME)

        /**
         * Returns total bytes currently occupied by staged Auto Backup artifacts in [filesDir],
         * skipping symlinks and unrelated files.
         */
        fun stagedBytesUsed(filesDir: File): Long {
            if (!isDirectoryNoFollow(filesDir)) return 0L
            return managedStagedFiles(filesDir).sumOf { it.length().coerceAtLeast(0L) }
        }

        /**
         * Reclaims up to [bytesToFree] bytes oldest-first from orphaned Auto Backup staging files
         * in [filesDir]. Skips deletion while an in-process backup or restore is active, skips
         * symlinks, and protects files newer than [graceWindowMs] unless [bypassGraceWindow] is
         * `true`.
         */
        fun reclaimStaleFiles(
            filesDir: File,
            bytesToFree: Long,
            bypassGraceWindow: Boolean = false,
            graceWindowMs: Long = STAGED_FILE_GRACE_WINDOW_MS,
            nowMs: Long = System.currentTimeMillis(),
        ): PurgeResult {
            if (bytesToFree <= 0L || activeRunCount.get() > 0 || !isDirectoryNoFollow(filesDir)) {
                return PurgeResult()
            }
            val effectiveGraceMs = graceWindowMs.coerceAtLeast(0L)
            val candidates = managedStagedFiles(filesDir)
                .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
            var filesRemoved = 0
            var bytesFreed = 0L
            for (file in candidates) {
                if (bytesFreed >= bytesToFree) break
                val ageMs = nowMs - file.lastModified()
                if (!bypassGraceWindow && ageMs < effectiveGraceMs) continue
                val size = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    filesRemoved++
                    bytesFreed += size
                }
            }
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        /**
         * Sweeps orphaned Auto Backup staging files in [filesDir] older than [maxAgeMs], skipping
         * deletion while an in-process backup or restore is active and skipping symlinks.
         */
        fun cleanupStaleFiles(
            filesDir: File,
            maxAgeMs: Long = STAGED_FILE_GRACE_WINDOW_MS,
            nowMs: Long = System.currentTimeMillis(),
        ): Int = reclaimStaleFiles(
            filesDir = filesDir,
            bytesToFree = Long.MAX_VALUE,
            bypassGraceWindow = false,
            graceWindowMs = maxAgeMs,
            nowMs = nowMs,
        ).filesRemoved

        private fun managedStagedFiles(filesDir: File): List<File> = listOf(
            File(filesDir, STAGED_RESIDENT_STORES_FILE_NAME),
            File(filesDir, STAGED_BACKUP_FILE_NAME),
        ).filter(::isRegularFileNoFollow)

        private fun isDirectoryNoFollow(file: File): Boolean = runCatching {
            Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)
        }.getOrDefault(false)

        private fun isRegularFileNoFollow(file: File): Boolean = runCatching {
            Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
        }.getOrDefault(false)
    }
}
