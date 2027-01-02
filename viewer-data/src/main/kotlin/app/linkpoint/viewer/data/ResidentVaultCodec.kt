package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

/** Per-group summary detected inside an unlocked `.lpvault` archive. */
data class ResidentStoreGroupSummary(
    val group: ResidentStoreGroup,
    val fileCount: Int,
    val totalBytes: Long,
)

/** Validated preview of an unlocked `.lpvault` archive before selective restore. */
data class ResidentVaultPreview(
    val exportedAtUtc: String,
    val appVersion: String,
    val settingsDocument: SettingsBackupDocument?,
    val storeGroups: Map<ResidentStoreGroup, ResidentStoreGroupSummary>,
) {
    val nonEmptyStoreGroups: Set<ResidentStoreGroup>
        get() = storeGroups.filterValues { it.fileCount > 0 }.keys

    val totalStoreFiles: Int
        get() = storeGroups.values.sumOf { it.fileCount }

    val totalStoreBytes: Long
        get() = storeGroups.values.sumOf { it.totalBytes }
}

/** Fail-closed error codes returned by [ResidentVaultCodec]. */
enum class ResidentVaultError {
    MALFORMED_VAULT,
    UNSUPPORTED_VERSION,
    WRONG_PASSPHRASE_OR_TAMPERED,
    UNSAFE_ARCHIVE_ENTRY,
    ARCHIVE_TOO_LARGE,
    INVALID_SETTINGS_PAYLOAD,
    IO_ERROR,
}

/** Result of inspecting or unlocking an encrypted `.lpvault` archive. */
sealed class ResidentVaultInspectResult {
    data class Success(val preview: ResidentVaultPreview) : ResidentVaultInspectResult()

    data class Failure(
        val error: ResidentVaultError,
        val detail: String,
    ) : ResidentVaultInspectResult()
}

/** Result of atomically restoring selected resident stores from an encrypted `.lpvault` archive. */
sealed class ResidentVaultRestoreResult {
    data class Success(
        val settingsDocument: SettingsBackupDocument?,
        val restoredGroups: Set<ResidentStoreGroup>,
        val restoredFileCount: Int,
        val restoredBytes: Long,
    ) : ResidentVaultRestoreResult()

    data class Failure(
        val error: ResidentVaultError,
        val detail: String,
    ) : ResidentVaultRestoreResult()
}

/** Summary of a bounded Android Auto Backup resident store archive staging pass. */
data class AutoBackupResidentStoresStageResult(
    val packedFileCount: Int,
    val truncatedFileCount: Int,
    val archiveBytes: Long,
)

/**
 * Streaming codec for passphrase-encrypted `.lpvault` resident vault archives and bounded
 * Android Auto Backup resident store ZIP bundles.
 *
 * Wire format (`.lpvault`):
 * - 8-byte ASCII magic: `LPVAULT1`
 * - 2-byte big-endian uint16 version: `1`
 * - 4-byte big-endian uint32 header length (<= 64 KiB)
 * - UTF-8 JSON header (authenticated as AES-GCM AAD along with magic + version + header length)
 * - `AES/GCM/NoPadding` ciphertext (256-bit key derived via `PBKDF2WithHmacSHA256` + 128-bit salt,
 *   96-bit random IV, 128-bit authentication tag) encrypting a ZIP archive containing:
 *   - `settings.json` (optional canonical Settings Backup v2 JSON envelope)
 *   - `stores/<allowlistedStorePath>/...` (selected allowlisted `filesDir` stores)
 *
 * Memory & security invariants:
 * - Encryption and decryption stream in fixed 64 KiB buffers so vaults up to 64 MiB never
 *   exhaust heap memory.
 * - Decryption verifies the full AES-GCM tag via `Cipher.doFinal()` into a temporary file before
 *   any ZIP entry is inspected or written to `filesDir`.
 * - ZIP extraction rejects path traversal (`..`), absolute paths, backslashes, symlinks,
 *   unallowlisted/forbidden paths, entry counts > [MAX_ZIP_ENTRIES], and decompressed totals >
 *   [MAX_DECOMPRESSED_BYTES].
 * - Store replacement uses staging + atomic rename with rollback on error.
 */
object ResidentVaultCodec {
    const val MIME_TYPE_VAULT: String = "application/octet-stream"
    const val FILE_EXTENSION: String = ".lpvault"
    const val MIN_PASSPHRASE_LENGTH: Int = 8

    /** Maximum encrypted `.lpvault` file size accepted during manual SAF import (64 MiB). */
    const val MAX_VAULT_FILE_BYTES: Long = 64L * 1024L * 1024L

    /** Maximum total decompressed bytes accepted from a `.lpvault` or Auto Backup archive (128 MiB). */
    const val MAX_DECOMPRESSED_BYTES: Long = 128L * 1024L * 1024L

    /** Maximum number of ZIP entries accepted to guard against zip-bomb / inode exhaustion. */
    const val MAX_ZIP_ENTRIES: Int = 10_000

    /** Default PBKDF2-HMAC-SHA256 iteration count (OWASP 2023+ baseline). */
    const val DEFAULT_PBKDF2_ITERATIONS: Int = 210_000

    internal const val SETTINGS_ENTRY_NAME: String = "settings.json"
    private const val MAGIC_STRING: String = "LPVAULT1"
    private val MAGIC_BYTES: ByteArray = MAGIC_STRING.toByteArray(Charsets.US_ASCII)
    private const val FORMAT_VERSION: Int = 1
    private const val FORMAT_IDENTIFIER: String = "linkpoint.resident_vault.v1"
    private const val KDF_ALGORITHM: String = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION: String = "AES/GCM/NoPadding"
    private const val SALT_BYTES: Int = 16
    private const val IV_BYTES: Int = 12
    private const val KEY_BITS: Int = 256
    private const val GCM_TAG_BITS: Int = 128
    private const val MAX_HEADER_BYTES: Int = 64 * 1024
    private const val MIN_PBKDF2_ITERATIONS: Int = 10_000
    private const val MAX_PBKDF2_ITERATIONS: Int = 2_000_000
    private const val STREAM_BUFFER_BYTES: Int = 64 * 1024
    private const val AUTO_BACKUP_ZIP_TRAILER_MARGIN_BYTES: Long = 16L * 1024L

    internal const val STAGING_EXPORT_PREFIX: String = "vault_export_"
    internal const val STAGING_INSPECT_PREFIX: String = "vault_inspect_"
    internal const val STAGING_RESTORE_DIR_PREFIX: String = "vault_restore_"
    internal const val STAGING_AUTOBACKUP_RESTORE_DIR_PREFIX: String = "autobackup_restore_"

    private val stageLock = Any()
    private val inFlightStagingPaths = HashSet<String>()

    private val headerJson = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    private val FILE_NAME_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneOffset.UTC)

    @Serializable
    private data class VaultHeader(
        val format: String = FORMAT_IDENTIFIER,
        val kdf: String = KDF_ALGORITHM,
        val iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        val saltB64: String,
        val ivB64: String,
        val exportedAtUtc: String,
        val appVersion: String,
        val settingsCategories: List<String> = emptyList(),
        val storeGroups: List<String> = emptyList(),
    )

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten += 1L
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len.toLong()
        }
    }

    /** Builds the default SAF export filename (`linkpoint-vault-YYYYMMDD-HHMM.lpvault`, UTC). */
    fun defaultVaultFileName(now: Instant = Instant.now()): String = "linkpoint-vault-${FILE_NAME_FORMATTER.format(now)}$FILE_EXTENSION"

    /** Returns `true` when [prefixBytes] begins with the `.lpvault` binary magic header. */
    fun isVaultHeader(prefixBytes: ByteArray): Boolean {
        if (prefixBytes.size < MAGIC_BYTES.size) return false
        for (i in MAGIC_BYTES.indices) {
            if (prefixBytes[i] != MAGIC_BYTES[i]) return false
        }
        return true
    }

    /** Returns `true` when [file] begins with the `.lpvault` binary magic header. */
    fun isVaultFile(file: File): Boolean {
        if (!file.isFile || file.length() < MAGIC_BYTES.size.toLong()) return false
        return runCatching {
            val prefix = ByteArray(MAGIC_BYTES.size)
            FileInputStream(file).use { input ->
                val read = input.read(prefix)
                read == MAGIC_BYTES.size && isVaultHeader(prefix)
            }
        }.getOrDefault(false)
    }

    /**
     * Streams an encrypted `.lpvault` archive to [outputStream].
     *
     * Requires [passphrase] to be at least [MIN_PASSPHRASE_LENGTH] characters whenever
     * [storeGroups] is non-empty (and whenever creating an encrypted vault).
     */
    @Throws(IOException::class)
    fun exportVaultToStream(
        filesDir: File,
        settingsDocument: SettingsBackupDocument?,
        storeGroups: Set<ResidentStoreGroup>,
        passphrase: CharArray,
        outputStream: OutputStream,
        stagingParentDir: File,
        appVersion: String = settingsDocument?.appVersion.orEmpty(),
        exportedAtUtc: String = settingsDocument?.exportedAtUtc?.ifBlank { Instant.now().toString() } ?: Instant.now().toString(),
        pbkdf2Iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
    ) {
        require(passphrase.size >= MIN_PASSPHRASE_LENGTH) {
            "Vault passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
        }
        require(settingsDocument != null || storeGroups.isNotEmpty()) {
            "At least one settings category or resident store group must be selected"
        }
        require(pbkdf2Iterations in MIN_PBKDF2_ITERATIONS..MAX_PBKDF2_ITERATIONS) {
            "Invalid PBKDF2 iteration count: $pbkdf2Iterations"
        }

        if (!stagingParentDir.exists()) {
            val _ = stagingParentDir.mkdirs()
        }
        val tempZip = File(stagingParentDir, "${STAGING_EXPORT_PREFIX}${UUID.randomUUID()}.zip.tmp")
        registerInFlightStagingPath(tempZip)
        try {
            // 1. Stream ZIP payload to a temporary file on disk (O(1) heap).
            writeVaultZip(
                filesDir = filesDir,
                settingsDocument = settingsDocument,
                storeGroups = storeGroups,
                targetZipFile = tempZip,
            )

            // 2. Generate random salt + IV and derive AES-256 key via PBKDF2WithHmacSHA256.
            val rng = SecureRandom()
            val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
            val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
            val key = deriveAesKey(passphrase, salt, pbkdf2Iterations)

            val header = VaultHeader(
                format = FORMAT_IDENTIFIER,
                kdf = KDF_ALGORITHM,
                iterations = pbkdf2Iterations,
                saltB64 = Base64.Default.encode(salt),
                ivB64 = Base64.Default.encode(iv),
                exportedAtUtc = exportedAtUtc,
                appVersion = appVersion,
                settingsCategories = settingsDocument?.nonEmptyCategories()?.map { it.wireKey }?.sorted().orEmpty(),
                storeGroups = storeGroups.map { it.wireKey }.sorted(),
            )
            val headerBytes = headerJson.encodeToString(VaultHeader.serializer(), header).toByteArray(Charsets.UTF_8)
            require(headerBytes.size <= MAX_HEADER_BYTES) { "Vault header exceeds maximum size" }

            // 3. Build authenticated prefix (magic + version + headerLen + headerBytes) as AAD.
            val prefixOut = ByteArrayOutputStream(MAGIC_BYTES.size + 2 + 4 + headerBytes.size)
            DataOutputStream(prefixOut).use { dos ->
                dos.write(MAGIC_BYTES)
                dos.writeShort(FORMAT_VERSION)
                dos.writeInt(headerBytes.size)
                dos.write(headerBytes)
            }
            val aadBytes = prefixOut.toByteArray()

            // 4. Write authenticated prefix and stream AES-GCM ciphertext in 64 KiB chunks.
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aadBytes)

            val bufferedOut = BufferedOutputStream(outputStream, STREAM_BUFFER_BYTES)
            bufferedOut.write(aadBytes)
            val readBuffer = ByteArray(STREAM_BUFFER_BYTES)
            BufferedInputStream(FileInputStream(tempZip), STREAM_BUFFER_BYTES).use { zipIn ->
                while (true) {
                    val read = zipIn.read(readBuffer)
                    if (read < 0) break
                    if (read > 0) {
                        val encrypted = cipher.update(readBuffer, 0, read)
                        if (encrypted != null && encrypted.isNotEmpty()) {
                            bufferedOut.write(encrypted)
                        }
                    }
                }
            }
            val finalBlock = cipher.doFinal()
            if (finalBlock.isNotEmpty()) {
                bufferedOut.write(finalBlock)
            }
            bufferedOut.flush()
        } catch (e: GeneralSecurityException) {
            throw IOException("Failed to encrypt resident vault", e)
        } finally {
            val _ = runCatching { tempZip.delete() }
            unregisterInFlightStagingPath(tempZip)
        }
    }

    /**
     * Authenticates and inspects an encrypted `.lpvault` file without writing to `filesDir`.
     *
     * Fails closed on wrong passphrase, tampered header/ciphertext, zip-slip, zip-bomb,
     * unallowlisted paths, or invalid `settings.json`.
     */
    fun inspectVault(
        vaultFile: File,
        passphrase: CharArray,
        stagingParentDir: File,
        maxDecompressedBytes: Long = MAX_DECOMPRESSED_BYTES,
    ): ResidentVaultInspectResult {
        if (!vaultFile.isFile) {
            return ResidentVaultInspectResult.Failure(
                error = ResidentVaultError.IO_ERROR,
                detail = "Vault file does not exist",
            )
        }
        if (vaultFile.length() > MAX_VAULT_FILE_BYTES) {
            return ResidentVaultInspectResult.Failure(
                error = ResidentVaultError.ARCHIVE_TOO_LARGE,
                detail = "Vault file exceeds ${MAX_VAULT_FILE_BYTES / (1024L * 1024L)} MiB limit",
            )
        }

        if (!stagingParentDir.exists()) {
            val _ = stagingParentDir.mkdirs()
        }
        val tempZip = File(stagingParentDir, "${STAGING_INSPECT_PREFIX}${UUID.randomUUID()}.zip.tmp")
        registerInFlightStagingPath(tempZip)
        return try {
            val header = when (val decrypted = decryptVaultToTempZip(vaultFile, passphrase, tempZip)) {
                is DecryptOutcome.Failure -> {
                    return ResidentVaultInspectResult.Failure(decrypted.error, decrypted.detail)
                }

                is DecryptOutcome.Success -> decrypted.header
            }
            scanAndValidateZip(
                zipFile = tempZip,
                header = header,
                maxDecompressedBytes = maxDecompressedBytes,
            )
        } finally {
            val _ = runCatching { tempZip.delete() }
            unregisterInFlightStagingPath(tempZip)
        }
    }

    /**
     * Authenticates, validates, and atomically restores [selectedGroups] from [vaultFile] into
     * [filesDir], returning any validated [SettingsBackupDocument] inside the vault.
     *
     * Stages all extracted files into a temporary sibling directory, verifies canonical paths
     * against [filesDir], swaps directories atomically, and rolls back on any swap error.
     */
    fun restoreVault(
        vaultFile: File,
        passphrase: CharArray,
        filesDir: File,
        selectedGroups: Set<ResidentStoreGroup>,
        stagingParentDir: File,
        maxDecompressedBytes: Long = MAX_DECOMPRESSED_BYTES,
    ): ResidentVaultRestoreResult {
        if (!vaultFile.isFile) {
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.IO_ERROR,
                detail = "Vault file does not exist",
            )
        }
        if (vaultFile.length() > MAX_VAULT_FILE_BYTES) {
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.ARCHIVE_TOO_LARGE,
                detail = "Vault file exceeds ${MAX_VAULT_FILE_BYTES / (1024L * 1024L)} MiB limit",
            )
        }

        val workDir = File(stagingParentDir, "${STAGING_RESTORE_DIR_PREFIX}${UUID.randomUUID()}")
        registerInFlightStagingPath(workDir)
        if (!workDir.mkdirs()) {
            unregisterInFlightStagingPath(workDir)
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.IO_ERROR,
                detail = "Unable to create vault restore staging directory",
            )
        }
        val tempZip = File(workDir, "decrypted.zip")
        return try {
            val header = when (val decrypted = decryptVaultToTempZip(vaultFile, passphrase, tempZip)) {
                is DecryptOutcome.Failure -> {
                    return ResidentVaultRestoreResult.Failure(decrypted.error, decrypted.detail)
                }

                is DecryptOutcome.Success -> decrypted.header
            }
            // Fail-closed full archive validation before extracting anything.
            val preview = when (val scanned = scanAndValidateZip(tempZip, header, maxDecompressedBytes)) {
                is ResidentVaultInspectResult.Failure -> {
                    return ResidentVaultRestoreResult.Failure(scanned.error, scanned.detail)
                }

                is ResidentVaultInspectResult.Success -> scanned.preview
            }
            if (selectedGroups.isEmpty()) {
                return ResidentVaultRestoreResult.Success(
                    settingsDocument = preview.settingsDocument,
                    restoredGroups = emptySet(),
                    restoredFileCount = 0,
                    restoredBytes = 0L,
                )
            }
            extractAndSwapStoresFromValidatedZip(
                zipFile = tempZip,
                filesDir = filesDir,
                selectedGroups = selectedGroups,
                workDir = workDir,
                settingsDocument = preview.settingsDocument,
                maxDecompressedBytes = maxDecompressedBytes,
            )
        } finally {
            val _ = runCatching { workDir.deleteRecursively() }
            unregisterInFlightStagingPath(workDir)
        }
    }

    /**
     * Stages a bounded Android Auto Backup ZIP (`auto_backup_resident_stores.zip`) containing
     * allowlisted resident stores packed in priority order within [maxCompressedBytes] (20 MiB).
     *
     * Compact stores (ledgers, leases, templates, pins, wishlists, tags, lookbooks, script
     * revisions) are packed first; stores marked [ResidentStoreSpec.autoBackupCappedSegments]
     * (such as `chat_logs`) are packed newest-first and truncated cleanly before exceeding budget.
     */
    @Throws(IOException::class)
    fun encodeAutoBackupZip(
        filesDir: File,
        targetZipFile: File,
        maxCompressedBytes: Long,
    ): AutoBackupResidentStoresStageResult {
        require(maxCompressedBytes > 0L) { "maxCompressedBytes must be positive" }
        targetZipFile.parentFile?.let { parent ->
            if (!parent.exists()) {
                val _ = parent.mkdirs()
            }
        }
        val effectiveBudget = (maxCompressedBytes - AUTO_BACKUP_ZIP_TRAILER_MARGIN_BYTES).coerceAtLeast(1024L)
        var packedFiles = 0
        var truncatedFiles = 0

        val countingOut = CountingOutputStream(BufferedOutputStream(FileOutputStream(targetZipFile), STREAM_BUFFER_BYTES))
        ZipOutputStream(countingOut).use { zipOut ->
            zipOut.setLevel(Deflater.DEFAULT_COMPRESSION)
            for (spec in ResidentStoreBackupRegistry.storesInAutoBackupOrder()) {
                val candidates = collectStoreFiles(filesDir, spec, newestFirst = spec.autoBackupCappedSegments)
                for ((archivePath, file) in candidates) {
                    val remainingBudget = effectiveBudget - countingOut.bytesWritten
                    if (remainingBudget <= 256L) {
                        truncatedFiles += 1
                        continue
                    }
                    val fileSize = file.length().coerceAtLeast(0L)
                    // Estimate compressed size if raw file size exceeds remaining budget.
                    if (fileSize > remainingBudget) {
                        val compressedEstimate = measureDeflatedSize(file, limitBytes = remainingBudget)
                        if (compressedEstimate < 0L || compressedEstimate + 128L > remainingBudget) {
                            truncatedFiles += 1
                            continue
                        }
                    }
                    addFileToZip(zipOut, archivePath, file)
                    zipOut.flush()
                    packedFiles += 1
                }
            }
        }

        val finalSize = targetZipFile.length().coerceAtLeast(0L)
        if (finalSize > maxCompressedBytes) {
            val _ = runCatching { targetZipFile.delete() }
            throw IOException("Auto Backup resident stores archive ($finalSize bytes) exceeded budget $maxCompressedBytes")
        }
        return AutoBackupResidentStoresStageResult(
            packedFileCount = packedFiles,
            truncatedFileCount = truncatedFiles,
            archiveBytes = finalSize,
        )
    }

    /**
     * Fail-closed validates and atomically restores allowlisted resident stores from an Android
     * Auto Backup ZIP (`auto_backup_resident_stores.zip`).
     */
    fun restoreAutoBackupZip(
        zipFile: File,
        filesDir: File,
        stagingParentDir: File,
        maxCompressedBytes: Long,
        maxDecompressedBytes: Long = MAX_DECOMPRESSED_BYTES,
    ): ResidentVaultRestoreResult {
        if (!zipFile.isFile) {
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.IO_ERROR,
                detail = "Auto Backup resident stores ZIP does not exist",
            )
        }
        if (zipFile.length() > maxCompressedBytes) {
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.ARCHIVE_TOO_LARGE,
                detail = "Auto Backup resident stores ZIP exceeds budget",
            )
        }
        val workDir = File(stagingParentDir, "${STAGING_AUTOBACKUP_RESTORE_DIR_PREFIX}${UUID.randomUUID()}")
        registerInFlightStagingPath(workDir)
        if (!workDir.mkdirs()) {
            unregisterInFlightStagingPath(workDir)
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.IO_ERROR,
                detail = "Unable to create Auto Backup restore staging directory",
            )
        }
        return try {
            val scanned = scanAndValidateZip(
                zipFile = zipFile,
                header = null,
                maxDecompressedBytes = maxDecompressedBytes,
            )
            if (scanned is ResidentVaultInspectResult.Failure) {
                return ResidentVaultRestoreResult.Failure(scanned.error, scanned.detail)
            }
            extractAndSwapStoresFromValidatedZip(
                zipFile = zipFile,
                filesDir = filesDir,
                selectedGroups = ResidentStoreGroup.entries.toSet(),
                workDir = workDir,
                settingsDocument = null,
                maxDecompressedBytes = maxDecompressedBytes,
            )
        } finally {
            val _ = runCatching { workDir.deleteRecursively() }
            unregisterInFlightStagingPath(workDir)
        }
    }

    /**
     * Returns total bytes currently occupied by managed vault and Auto Backup staging files
     * under [stagingParentDir], skipping symlinks and non-matching entries.
     */
    fun stagedBytesUsed(stagingParentDir: File): Long = synchronized(stageLock) {
        val (_, files) = managedStagingEntries(stagingParentDir)
        files.sumOf { it.length().coerceAtLeast(0L) }
    }

    /**
     * Reclaims up to [bytesToFree] bytes oldest-first from orphaned vault and Auto Backup
     * staging files under [stagingParentDir], preserving any in-flight staging files or
     * directories and skipping symlinks.
     */
    fun reclaimStaleBytes(
        stagingParentDir: File,
        bytesToFree: Long,
    ): PurgeResult = synchronized(stageLock) {
        if (bytesToFree <= 0L) return@synchronized PurgeResult()
        val candidates = ArrayList<File>()
        val staleDirs = ArrayList<File>()
        collectStaleStagingEntries(
            stagingParentDir = stagingParentDir,
            candidates = candidates,
            staleDirs = staleDirs,
        )
        candidates.sortWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        var filesRemoved = 0
        var bytesFreed = 0L
        for (file in candidates) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += size
            }
        }
        pruneEmptyDirectories(staleDirs)
        PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    /**
     * Sweeps all orphaned vault and Auto Backup staging files and empty staging directories
     * under [stagingParentDir], preserving any in-flight staging paths and skipping symlinks.
     */
    fun cleanupStaleFiles(stagingParentDir: File): Int = synchronized(stageLock) {
        val candidates = ArrayList<File>()
        val staleDirs = ArrayList<File>()
        collectStaleStagingEntries(
            stagingParentDir = stagingParentDir,
            candidates = candidates,
            staleDirs = staleDirs,
        )
        var deleted = 0
        for (file in candidates) {
            if (runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        pruneEmptyDirectories(staleDirs)
        deleted
    }

    internal fun registerInFlightStagingPathForTesting(file: File) {
        registerInFlightStagingPath(file)
    }

    internal fun unregisterInFlightStagingPathForTesting(file: File) {
        unregisterInFlightStagingPath(file)
    }

    private fun registerInFlightStagingPath(file: File) {
        synchronized(stageLock) {
            val _ = inFlightStagingPaths.add(canonicalPathOrAbsolute(file))
        }
    }

    private fun unregisterInFlightStagingPath(file: File) {
        synchronized(stageLock) {
            val _ = inFlightStagingPaths.remove(canonicalPathOrAbsolute(file))
        }
    }

    private fun collectStaleStagingEntries(
        stagingParentDir: File,
        candidates: MutableList<File>,
        staleDirs: MutableList<File>,
    ) {
        val (dirs, files) = managedStagingEntries(stagingParentDir)
        val staleDirCanonicals = HashSet<String>()
        for (dir in dirs) {
            val canonical = canonicalPathOrAbsolute(dir)
            if (canonical in inFlightStagingPaths || directoryContainsInFlightPath(canonical)) continue
            val _ = staleDirs.add(dir)
            val _ = staleDirCanonicals.add(canonical)
        }
        val dirCanonicals = dirs.map { canonicalPathOrAbsolute(it) }
        for (file in files) {
            val canonical = canonicalPathOrAbsolute(file)
            if (canonical in inFlightStagingPaths) continue
            val containingDir = dirCanonicals.firstOrNull { canonical.startsWith(it + File.separator) }
            if (containingDir != null && containingDir !in staleDirCanonicals) continue
            val _ = candidates.add(file)
        }
    }

    private fun managedStagingEntries(stagingParentDir: File): Pair<List<File>, List<File>> {
        if (!isDirectoryNoFollow(stagingParentDir)) return emptyList<File>() to emptyList()
        val root = runCatching { stagingParentDir.canonicalFile }.getOrNull() ?: return emptyList<File>() to emptyList()
        if (!isDirectoryNoFollow(root)) return emptyList<File>() to emptyList()
        val dirs = ArrayList<File>()
        val files = ArrayList<File>()
        for (entry in root.listFiles().orEmpty()) {
            if (isManagedStagingFile(entry)) {
                val _ = files.add(entry)
            } else if (isManagedStagingDir(entry)) {
                val _ = dirs.add(entry)
                for (child in safeWalk(entry, bottomUp = false)) {
                    if (isRegularFileNoFollow(child)) {
                        val _ = files.add(child)
                    }
                }
            }
        }
        return dirs to files
    }

    private fun pruneEmptyDirectories(dirs: List<File>) {
        for (dir in dirs) {
            for (sub in safeWalk(dir, bottomUp = true)) {
                if (isDirectoryNoFollow(sub) && sub.listFiles()?.isEmpty() == true) {
                    val _ = runCatching { sub.delete() }
                }
            }
        }
    }

    private fun safeWalk(
        dir: File,
        bottomUp: Boolean,
    ): Sequence<File> {
        if (!isDirectoryNoFollow(dir)) return emptySequence()
        val root = canonicalPathOrAbsolute(dir)
        val walk = if (bottomUp) dir.walkBottomUp() else dir.walkTopDown()
        return walk.onEnter {
            isDirectoryNoFollow(it) &&
                (canonicalPathOrAbsolute(it) == root || canonicalPathOrAbsolute(it).startsWith(root + File.separator))
        }
    }

    private fun directoryContainsInFlightPath(dirCanonical: String): Boolean {
        val prefix = dirCanonical + File.separator
        return inFlightStagingPaths.any { it.startsWith(prefix) }
    }

    private fun isManagedStagingFile(file: File): Boolean {
        if (!isRegularFileNoFollow(file)) return false
        val name = file.name
        return name.startsWith(STAGING_EXPORT_PREFIX) || name.startsWith(STAGING_INSPECT_PREFIX)
    }

    private fun isManagedStagingDir(file: File): Boolean {
        if (!isDirectoryNoFollow(file)) return false
        val name = file.name
        return name.startsWith(STAGING_RESTORE_DIR_PREFIX) || name.startsWith(STAGING_AUTOBACKUP_RESTORE_DIR_PREFIX)
    }

    private fun isDirectoryNoFollow(file: File): Boolean = runCatching {
        Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)
    }.getOrDefault(false)

    private fun isRegularFileNoFollow(file: File): Boolean = runCatching {
        Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
    }.getOrDefault(false)

    private fun canonicalPathOrAbsolute(file: File): String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

    private fun writeVaultZip(
        filesDir: File,
        settingsDocument: SettingsBackupDocument?,
        storeGroups: Set<ResidentStoreGroup>,
        targetZipFile: File,
    ) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZipFile), STREAM_BUFFER_BYTES)).use { zipOut ->
            zipOut.setLevel(Deflater.DEFAULT_COMPRESSION)
            if (settingsDocument != null) {
                val settingsBytes = SettingsBackupCodec.encode(settingsDocument).toByteArray(Charsets.UTF_8)
                val entry = ZipEntry(SETTINGS_ENTRY_NAME)
                zipOut.putNextEntry(entry)
                zipOut.write(settingsBytes)
                zipOut.closeEntry()
            }
            for (spec in ResidentStoreBackupRegistry.storesForGroups(storeGroups)) {
                val files = collectStoreFiles(filesDir, spec, newestFirst = false)
                for ((archivePath, file) in files) {
                    addFileToZip(zipOut, archivePath, file)
                }
            }
        }
    }

    private fun collectStoreFiles(
        filesDir: File,
        spec: ResidentStoreSpec,
        newestFirst: Boolean,
    ): List<Pair<String, File>> {
        val root = File(filesDir, spec.relativePath)
        if (!root.exists() || ResidentStoreBackupRegistry.isSymbolicLink(root)) return emptyList()
        val canonicalFilesDir = runCatching { filesDir.canonicalFile }.getOrNull() ?: return emptyList()
        val results = ArrayList<Pair<String, File>>()
        when (spec.kind) {
            ResidentStoreKind.SINGLE_FILE -> {
                if (root.isFile && !root.name.endsWith(".tmp")) {
                    val canonical = runCatching { root.canonicalFile }.getOrNull()
                    if (canonical != null && canonical.parentFile == canonicalFilesDir) {
                        val _ = results.add("${ResidentStoreBackupRegistry.ARCHIVE_STORES_PREFIX}${spec.relativePath}" to root)
                    }
                }
            }

            ResidentStoreKind.DIRECTORY -> {
                if (root.isDirectory) {
                    val canonicalRoot = runCatching { root.canonicalFile }.getOrNull() ?: return emptyList()
                    if (canonicalRoot.parentFile != canonicalFilesDir) return emptyList()
                    walkStoreDirectory(
                        current = root,
                        canonicalRoot = canonicalRoot,
                        relPrefix = spec.relativePath,
                        out = results,
                    )
                }
            }
        }
        if (newestFirst) {
            results.sortWith(compareByDescending<Pair<String, File>> { it.second.lastModified() }.thenByDescending { it.first })
        } else {
            results.sortBy { it.first }
        }
        return results
    }

    private fun walkStoreDirectory(
        current: File,
        canonicalRoot: File,
        relPrefix: String,
        out: MutableList<Pair<String, File>>,
    ) {
        val children = current.listFiles() ?: return
        children.sortBy { it.name }
        for (child in children) {
            if (ResidentStoreBackupRegistry.isSymbolicLink(child)) continue
            val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
            if (!isInsideDirectory(canonicalRoot, canonicalChild)) continue
            val childRel = "$relPrefix/${child.name}"
            if (child.isDirectory) {
                walkStoreDirectory(child, canonicalRoot, childRel, out)
            } else if (child.isFile && !child.name.endsWith(".tmp")) {
                val _ = out.add("${ResidentStoreBackupRegistry.ARCHIVE_STORES_PREFIX}$childRel" to child)
            }
        }
    }

    private fun addFileToZip(
        zipOut: ZipOutputStream,
        archivePath: String,
        file: File,
    ) {
        val entry = ZipEntry(archivePath).apply {
            time = file.lastModified()
        }
        zipOut.putNextEntry(entry)
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) {
                    zipOut.write(buffer, 0, read)
                }
            }
        }
        zipOut.closeEntry()
    }

    private fun measureDeflatedSize(
        file: File,
        limitBytes: Long,
    ): Long {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        val readBuf = ByteArray(16 * 1024)
        val outBuf = ByteArray(16 * 1024)
        var total = 0L
        return try {
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(readBuf)
                    if (read < 0) break
                    if (read > 0) {
                        deflater.setInput(readBuf, 0, read)
                        while (!deflater.needsInput()) {
                            val compressed = deflater.deflate(outBuf)
                            total += compressed.toLong()
                            if (total > limitBytes) return -1L
                        }
                    }
                }
            }
            deflater.finish()
            while (!deflater.finished()) {
                val compressed = deflater.deflate(outBuf)
                if (compressed <= 0) break
                total += compressed.toLong()
                if (total > limitBytes) return -1L
            }
            total
        } finally {
            deflater.end()
        }
    }

    private sealed class DecryptOutcome {
        data class Success(val header: VaultHeader) : DecryptOutcome()

        data class Failure(
            val error: ResidentVaultError,
            val detail: String,
        ) : DecryptOutcome()
    }

    private fun decryptVaultToTempZip(
        vaultFile: File,
        passphrase: CharArray,
        targetZipFile: File,
    ): DecryptOutcome {
        return try {
            BufferedInputStream(FileInputStream(vaultFile), STREAM_BUFFER_BYTES).use { rawIn ->
                val dataIn = DataInputStream(rawIn)
                val magic = ByteArray(MAGIC_BYTES.size)
                dataIn.readFully(magic)
                if (!isVaultHeader(magic)) {
                    return DecryptOutcome.Failure(
                        error = ResidentVaultError.MALFORMED_VAULT,
                        detail = "Unrecognized vault magic header",
                    )
                }
                val version = dataIn.readUnsignedShort()
                if (version != FORMAT_VERSION) {
                    return DecryptOutcome.Failure(
                        error = ResidentVaultError.UNSUPPORTED_VERSION,
                        detail = "Unsupported vault version $version",
                    )
                }
                val headerLength = dataIn.readInt()
                if (headerLength <= 0 || headerLength > MAX_HEADER_BYTES) {
                    return DecryptOutcome.Failure(
                        error = ResidentVaultError.MALFORMED_VAULT,
                        detail = "Invalid vault header length $headerLength",
                    )
                }
                val headerBytes = ByteArray(headerLength)
                dataIn.readFully(headerBytes)

                val header = runCatching {
                    headerJson.decodeFromString(VaultHeader.serializer(), headerBytes.toString(Charsets.UTF_8))
                }.getOrNull() ?: return DecryptOutcome.Failure(
                    error = ResidentVaultError.MALFORMED_VAULT,
                    detail = "Malformed vault header JSON",
                )
                if (header.format != FORMAT_IDENTIFIER || header.kdf != KDF_ALGORITHM) {
                    return DecryptOutcome.Failure(
                        error = ResidentVaultError.UNSUPPORTED_VERSION,
                        detail = "Unsupported vault format or KDF",
                    )
                }
                if (header.iterations !in MIN_PBKDF2_ITERATIONS..MAX_PBKDF2_ITERATIONS) {
                    return DecryptOutcome.Failure(
                        error = ResidentVaultError.MALFORMED_VAULT,
                        detail = "Unsupported PBKDF2 iteration count",
                    )
                }
                val salt = runCatching {
                    Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(header.saltB64)
                }.getOrNull()
                val iv = runCatching {
                    Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(header.ivB64)
                }.getOrNull()
                if (salt == null || salt.size != SALT_BYTES || iv == null || iv.size != IV_BYTES) {
                    return DecryptOutcome.Failure(
                        error = ResidentVaultError.MALFORMED_VAULT,
                        detail = "Invalid salt or IV in vault header",
                    )
                }

                // Reconstruct exact authenticated prefix for GCM AAD verification.
                val prefixOut = ByteArrayOutputStream(MAGIC_BYTES.size + 2 + 4 + headerBytes.size)
                DataOutputStream(prefixOut).use { dos ->
                    dos.write(magic)
                    dos.writeShort(version)
                    dos.writeInt(headerLength)
                    dos.write(headerBytes)
                }
                val aadBytes = prefixOut.toByteArray()

                val key = deriveAesKey(passphrase, salt, header.iterations)
                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(aadBytes)

                val readBuffer = ByteArray(STREAM_BUFFER_BYTES)
                BufferedOutputStream(FileOutputStream(targetZipFile), STREAM_BUFFER_BYTES).use { zipOut ->
                    while (true) {
                        val read = rawIn.read(readBuffer)
                        if (read < 0) break
                        if (read > 0) {
                            val plain = cipher.update(readBuffer, 0, read)
                            if (plain != null && plain.isNotEmpty()) {
                                zipOut.write(plain)
                            }
                        }
                    }
                    // Explicitly verify GCM authentication tag before returning success.
                    val finalPlain = cipher.doFinal()
                    if (finalPlain.isNotEmpty()) {
                        zipOut.write(finalPlain)
                    }
                    zipOut.flush()
                }
                DecryptOutcome.Success(header)
            }
        } catch (_: AEADBadTagException) {
            val _ = runCatching { targetZipFile.delete() }
            DecryptOutcome.Failure(
                error = ResidentVaultError.WRONG_PASSPHRASE_OR_TAMPERED,
                detail = "Incorrect passphrase or modified vault archive",
            )
        } catch (e: GeneralSecurityException) {
            val _ = runCatching { targetZipFile.delete() }
            DecryptOutcome.Failure(
                error = ResidentVaultError.WRONG_PASSPHRASE_OR_TAMPERED,
                detail = e.message ?: "Vault decryption failed",
            )
        } catch (e: IOException) {
            val _ = runCatching { targetZipFile.delete() }
            DecryptOutcome.Failure(
                error = ResidentVaultError.MALFORMED_VAULT,
                detail = e.message ?: "Truncated or unreadable vault file",
            )
        }
    }

    private fun scanAndValidateZip(
        zipFile: File,
        header: VaultHeader?,
        maxDecompressedBytes: Long,
    ): ResidentVaultInspectResult {
        var entryCount = 0
        var totalDecompressed = 0L
        var settingsDocument: SettingsBackupDocument? = null
        val groupCounts = LinkedHashMap<ResidentStoreGroup, Int>()
        val groupBytes = LinkedHashMap<ResidentStoreGroup, Long>()
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        return try {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile), STREAM_BUFFER_BYTES)).use { zipIn ->
                while (true) {
                    val entry = zipIn.nextEntry ?: break
                    entryCount += 1
                    if (entryCount > MAX_ZIP_ENTRIES) {
                        return ResidentVaultInspectResult.Failure(
                            error = ResidentVaultError.ARCHIVE_TOO_LARGE,
                            detail = "Archive exceeds maximum entry count ($MAX_ZIP_ENTRIES)",
                        )
                    }
                    val name = entry.name
                    if (entry.isDirectory) {
                        // Validate directory entries cannot escape or target forbidden roots.
                        val trimmed = name.removeSuffix("/")
                        if (trimmed.isNotEmpty() && !isAllowedDirectoryEntry(trimmed)) {
                            return ResidentVaultInspectResult.Failure(
                                error = ResidentVaultError.UNSAFE_ARCHIVE_ENTRY,
                                detail = "Disallowed directory entry '$name'",
                            )
                        }
                        zipIn.closeEntry()
                        continue
                    }

                    if (name == SETTINGS_ENTRY_NAME) {
                        val out = ByteArrayOutputStream()
                        var entryBytes = 0L
                        while (true) {
                            val read = zipIn.read(buffer)
                            if (read < 0) break
                            entryBytes += read.toLong()
                            totalDecompressed += read.toLong()
                            if (entryBytes > SettingsBackupCodec.MAX_BACKUP_FILE_BYTES || totalDecompressed > maxDecompressedBytes) {
                                return ResidentVaultInspectResult.Failure(
                                    error = ResidentVaultError.ARCHIVE_TOO_LARGE,
                                    detail = "Settings payload exceeds size limit",
                                )
                            }
                            out.write(buffer, 0, read)
                        }
                        val rawJson = out.toByteArray().toString(Charsets.UTF_8)
                        when (val parsed = SettingsBackupCodec.decode(rawJson)) {
                            is SettingsBackupParseResult.Failure -> {
                                return ResidentVaultInspectResult.Failure(
                                    error = ResidentVaultError.INVALID_SETTINGS_PAYLOAD,
                                    detail = parsed.detail,
                                )
                            }

                            is SettingsBackupParseResult.Success -> {
                                settingsDocument = parsed.document
                            }
                        }
                    } else {
                        val resolved = ResidentStoreBackupRegistry.resolveArchiveStoreEntry(name)
                            ?: return ResidentVaultInspectResult.Failure(
                                error = ResidentVaultError.UNSAFE_ARCHIVE_ENTRY,
                                detail = "Disallowed or unsafe archive entry '$name'",
                            )
                        val spec = resolved.first
                        var entryBytes = 0L
                        while (true) {
                            val read = zipIn.read(buffer)
                            if (read < 0) break
                            entryBytes += read.toLong()
                            totalDecompressed += read.toLong()
                            if (totalDecompressed > maxDecompressedBytes) {
                                return ResidentVaultInspectResult.Failure(
                                    error = ResidentVaultError.ARCHIVE_TOO_LARGE,
                                    detail = "Decompressed archive exceeds limit",
                                )
                            }
                        }
                        groupCounts[spec.group] = (groupCounts[spec.group] ?: 0) + 1
                        groupBytes[spec.group] = (groupBytes[spec.group] ?: 0L) + entryBytes
                    }
                    zipIn.closeEntry()
                }
            }

            val summaries = LinkedHashMap<ResidentStoreGroup, ResidentStoreGroupSummary>()
            for (group in ResidentStoreGroup.entries) {
                val count = groupCounts[group] ?: 0
                if (count > 0) {
                    summaries[group] = ResidentStoreGroupSummary(
                        group = group,
                        fileCount = count,
                        totalBytes = groupBytes[group] ?: 0L,
                    )
                }
            }
            ResidentVaultInspectResult.Success(
                ResidentVaultPreview(
                    exportedAtUtc = header?.exportedAtUtc ?: settingsDocument?.exportedAtUtc.orEmpty(),
                    appVersion = header?.appVersion ?: settingsDocument?.appVersion.orEmpty(),
                    settingsDocument = settingsDocument,
                    storeGroups = summaries,
                ),
            )
        } catch (e: IOException) {
            ResidentVaultInspectResult.Failure(
                error = ResidentVaultError.MALFORMED_VAULT,
                detail = e.message ?: "Corrupted ZIP payload",
            )
        }
    }

    private fun extractAndSwapStoresFromValidatedZip(
        zipFile: File,
        filesDir: File,
        selectedGroups: Set<ResidentStoreGroup>,
        workDir: File,
        settingsDocument: SettingsBackupDocument?,
        maxDecompressedBytes: Long,
    ): ResidentVaultRestoreResult {
        val extractedRoot = File(workDir, "extracted")
        val backupRoot = File(workDir, "backup")
        if (!extractedRoot.mkdirs() || !backupRoot.mkdirs()) {
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.IO_ERROR,
                detail = "Unable to create staging subdirectories",
            )
        }
        val canonicalExtractedRoot = extractedRoot.canonicalFile
        val canonicalFilesDir = filesDir.canonicalFile
        val touchedSpecs = LinkedHashSet<ResidentStoreSpec>()
        var restoredFileCount = 0
        var restoredBytes = 0L
        var totalDecompressed = 0L
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        try {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile), STREAM_BUFFER_BYTES)).use { zipIn ->
                while (true) {
                    val entry = zipIn.nextEntry ?: break
                    if (entry.isDirectory || entry.name == SETTINGS_ENTRY_NAME) {
                        zipIn.closeEntry()
                        continue
                    }
                    val resolved = ResidentStoreBackupRegistry.resolveArchiveStoreEntry(entry.name)
                        ?: return ResidentVaultRestoreResult.Failure(
                            error = ResidentVaultError.UNSAFE_ARCHIVE_ENTRY,
                            detail = "Disallowed archive entry '${entry.name}'",
                        )
                    val (spec, relPath) = resolved
                    if (spec.group !in selectedGroups) {
                        zipIn.closeEntry()
                        continue
                    }

                    val stagedTarget = File(extractedRoot, relPath)
                    val canonicalStagedTarget = stagedTarget.canonicalFile
                    if (!isInsideDirectory(canonicalExtractedRoot, canonicalStagedTarget)) {
                        return ResidentVaultRestoreResult.Failure(
                            error = ResidentVaultError.UNSAFE_ARCHIVE_ENTRY,
                            detail = "Entry escapes staging root: '$relPath'",
                        )
                    }
                    val finalTarget = File(filesDir, relPath)
                    val canonicalFinalTarget = finalTarget.canonicalFile
                    if (!isInsideDirectory(canonicalFilesDir, canonicalFinalTarget)) {
                        return ResidentVaultRestoreResult.Failure(
                            error = ResidentVaultError.UNSAFE_ARCHIVE_ENTRY,
                            detail = "Entry escapes filesDir: '$relPath'",
                        )
                    }

                    stagedTarget.parentFile?.let { parent ->
                        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                            throw IOException("Unable to create staged parent directory for $relPath")
                        }
                    }
                    BufferedOutputStream(FileOutputStream(stagedTarget), STREAM_BUFFER_BYTES).use { out ->
                        while (true) {
                            val read = zipIn.read(buffer)
                            if (read < 0) break
                            totalDecompressed += read.toLong()
                            if (totalDecompressed > maxDecompressedBytes) {
                                return ResidentVaultRestoreResult.Failure(
                                    error = ResidentVaultError.ARCHIVE_TOO_LARGE,
                                    detail = "Decompressed archive exceeds limit",
                                )
                            }
                            if (read > 0) {
                                out.write(buffer, 0, read)
                                restoredBytes += read.toLong()
                            }
                        }
                        out.flush()
                    }
                    val _ = touchedSpecs.add(spec)
                    restoredFileCount += 1
                    zipIn.closeEntry()
                }
            }
        } catch (e: IOException) {
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.IO_ERROR,
                detail = e.message ?: "Failed to extract vault entries",
            )
        }

        // Atomic swap with rollback on any error.
        val swappedSpecs = ArrayList<Pair<ResidentStoreSpec, Boolean>>()
        try {
            for (spec in touchedSpecs) {
                val stagedPath = File(extractedRoot, spec.relativePath)
                val livePath = File(filesDir, spec.relativePath)
                val backupPath = File(backupRoot, spec.relativePath)
                val hadExisting = livePath.exists()
                if (hadExisting) {
                    movePathAtomicallyOrCopy(livePath, backupPath)
                }
                movePathAtomicallyOrCopy(stagedPath, livePath)
                val _ = swappedSpecs.add(spec to hadExisting)
            }
        } catch (e: IOException) {
            // Roll back all previously swapped stores in reverse order.
            for ((spec, hadExisting) in swappedSpecs.asReversed()) {
                val livePath = File(filesDir, spec.relativePath)
                val backupPath = File(backupRoot, spec.relativePath)
                val _ = runCatching { livePath.deleteRecursively() }
                if (hadExisting && backupPath.exists()) {
                    val _ = runCatching { movePathAtomicallyOrCopy(backupPath, livePath) }
                }
            }
            return ResidentVaultRestoreResult.Failure(
                error = ResidentVaultError.IO_ERROR,
                detail = e.message ?: "Atomic store swap failed; rolled back",
            )
        }

        return ResidentVaultRestoreResult.Success(
            settingsDocument = settingsDocument,
            restoredGroups = touchedSpecs.mapTo(LinkedHashSet()) { it.group },
            restoredFileCount = restoredFileCount,
            restoredBytes = restoredBytes,
        )
    }

    private fun movePathAtomicallyOrCopy(
        source: File,
        destination: File,
    ) {
        destination.parentFile?.let { parent ->
            if (!parent.exists()) {
                val _ = parent.mkdirs()
            }
        }
        if (destination.exists()) {
            val _ = destination.deleteRecursively()
        }
        if (source.renameTo(destination)) return
        // Cross-filesystem fallback: recursive copy then delete source.
        copyRecursivelyStrict(source, destination)
        val _ = source.deleteRecursively()
    }

    private fun copyRecursivelyStrict(
        source: File,
        destination: File,
    ) {
        if (source.isDirectory) {
            if (!destination.exists() && !destination.mkdirs() && !destination.isDirectory) {
                throw IOException("Unable to create directory ${destination.absolutePath}")
            }
            val children = source.listFiles() ?: return
            for (child in children) {
                if (ResidentStoreBackupRegistry.isSymbolicLink(child)) continue
                copyRecursivelyStrict(child, File(destination, child.name))
            }
        } else if (source.isFile) {
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            FileInputStream(source).use { input ->
                FileOutputStream(destination).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            output.write(buffer, 0, read)
                        }
                    }
                    output.flush()
                }
            }
        }
    }

    private fun isAllowedDirectoryEntry(trimmedName: String): Boolean {
        if (trimmedName == ResidentStoreBackupRegistry.ARCHIVE_STORES_PREFIX.removeSuffix("/")) return true
        if (!trimmedName.startsWith(ResidentStoreBackupRegistry.ARCHIVE_STORES_PREFIX)) return false
        val rel = trimmedName.removePrefix(ResidentStoreBackupRegistry.ARCHIVE_STORES_PREFIX)
        if (!ResidentStoreBackupRegistry.isSafeRelativePath(rel)) return false
        val top = rel.substringBefore('/')
        if (ResidentStoreBackupRegistry.isForbiddenTopLevel(top)) return false
        return ResidentStoreBackupRegistry.ALLOWLISTED_STORES.any {
            it.kind == ResidentStoreKind.DIRECTORY && it.relativePath == top
        }
    }

    private fun isInsideDirectory(
        canonicalRoot: File,
        canonicalCandidate: File,
    ): Boolean {
        val rootPath = canonicalRoot.path
        val candidatePath = canonicalCandidate.path
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else "$rootPath${File.separator}"
        return candidatePath.startsWith(prefix)
    }

    private fun deriveAesKey(
        passphrase: CharArray,
        salt: ByteArray,
        iterations: Int,
    ): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            val keyBytes = factory.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
