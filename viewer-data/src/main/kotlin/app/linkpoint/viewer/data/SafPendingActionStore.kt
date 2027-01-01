package app.linkpoint.viewer.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.CancellationException
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Result of streaming a SAF `OpenDocument` URI into a disk-backed [SafPendingActionStore] file. */
sealed class SafStagedImportResult {
    data class Success(
        val token: String,
        val file: File,
        val byteCount: Long,
        val displayName: String? = null,
    ) : SafStagedImportResult()

    data class TooLarge(
        val maxBytes: Long,
        val reportedBytes: Long? = null,
        val displayName: String? = null,
    ) : SafStagedImportResult()

    data class Unreadable(
        val message: String,
        val displayName: String? = null,
    ) : SafStagedImportResult()
}

/**
 * Shared disk-backed staging store for Storage Access Framework (SAF) `CreateDocument` and
 * `OpenDocument` pending actions.
 *
 * Large export payloads (settings JSON, custom themes, voice transcripts, `.glb` meshes, compiled
 * `.anim` animations) are staged into `cacheDir/saf_pending_actions/` and referenced by a compact,
 * opaque string token stored in `rememberSaveable` or `SavedStateHandle`. This prevents Android
 * `TransactionTooLargeException` while surviving Activity recreation and process death.
 *
 * Active tokens are protected from cache sweeps until the write completes, the picker is cancelled,
 * or launch fails. When a `CreateDocument` callback receives a non-null [Uri] whose staged payload
 * cannot be resolved (for example after OS cache eviction), [writeStagedPayloadToUri] deletes the
 * empty document via [DocumentsContract.deleteDocument] so no 0-byte orphan file remains.
 */
object SafPendingActionStore {
    const val STAGE_DIR_NAME: String = "saf_pending_actions"
    const val DEFAULT_TTL_MS: Long = 6L * 60L * 60L * 1000L
    const val DEFAULT_MAX_TOTAL_BYTES: Long = 64L * 1024L * 1024L
    private const val TOKEN_PREFIX: String = "saf_"
    private const val PAYLOAD_EXTENSION: String = ".bin"
    private const val TEMP_EXTENSION: String = ".tmp"
    private val TOKEN_REGEX: Regex = Regex("^[A-Za-z0-9_-]{8,128}$")

    private val stageLock = Any()
    private val activeTokens = HashSet<String>()
    private val inFlightTokens = HashSet<String>()
    private val startupSweepDone = AtomicBoolean(false)

    @Volatile
    private var effectiveMaxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    /**
     * Updates the global staging byte cap in place. When [cacheDir] is provided, immediately
     * evicts oldest inactive files in `cacheDir/saf_pending_actions/` to fit within the new cap
     * while preserving all [activeTokens] and [inFlightTokens].
     */
    fun updateMaxTotalBytes(
        maxTotalBytes: Long,
        cacheDir: File? = null,
    ) {
        val clamped = maxTotalBytes.coerceAtLeast(0L)
        synchronized(stageLock) {
            effectiveMaxTotalBytes = clamped
            if (cacheDir != null) {
                val _ = enforceMaxTotalBytesLocked(cacheDir)
            }
        }
    }

    /** Dedicated managed staging directory under `cacheDir/saf_pending_actions/`. */
    fun stageDir(cacheDir: File): File = File(cacheDir, STAGE_DIR_NAME)

    /** Returns `true` when [token] is a syntactically valid opaque staging token. */
    fun isValidToken(token: String?): Boolean = !token.isNullOrBlank() && TOKEN_REGEX.matches(token)

    /** Marks [token] as active so background cache sweeps and TTL sweeps never delete its file. */
    fun registerActiveToken(token: String?) {
        if (!isValidToken(token)) return
        synchronized(stageLock) {
            val _ = activeTokens.add(requireNotNull(token))
        }
    }

    /** Clears active protection for [token] once the SAF action completes or is cancelled. */
    fun unregisterActiveToken(token: String?) {
        if (token.isNullOrBlank()) return
        synchronized(stageLock) {
            val _ = activeTokens.remove(token)
        }
    }

    /**
     * Stages [bytes] into `cacheDir/saf_pending_actions/` and returns an opaque string token.
     *
     * The returned token is immediately registered as active. Callers must run this on
     * `Dispatchers.IO`.
     */
    fun stageBytes(
        cacheDir: File,
        bytes: ByteArray,
    ): String = stageStream(cacheDir) { out ->
        out.write(bytes)
    }

    /**
     * Streams arbitrary binary payloads directly into `cacheDir/saf_pending_actions/` via [writer]
     * without buffering the entire payload in heap memory, and returns an opaque active token.
     *
     * Callers must run this on `Dispatchers.IO`.
     */
    fun stageStream(
        cacheDir: File,
        writer: (OutputStream) -> Unit,
    ): String {
        val dir = stageDir(cacheDir)
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("Unable to create SAF staging directory: ${dir.absolutePath}")
        }
        val token = "$TOKEN_PREFIX${UUID.randomUUID().toString().replace("-", "")}"
        val targetFile = File(dir, "$token$PAYLOAD_EXTENSION")
        val tempFile = File(dir, "$token$TEMP_EXTENSION")
        synchronized(stageLock) {
            val _ = inFlightTokens.add(token)
        }
        try {
            BufferedOutputStream(tempFile.outputStream(), 64 * 1024).use { out ->
                writer(out)
                out.flush()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.inputStream().use { input ->
                    targetFile.outputStream().use { output ->
                        val _ = input.copyTo(output)
                        output.flush()
                    }
                }
                val _ = runCatching { tempFile.delete() }
            }
            synchronized(stageLock) {
                val _ = activeTokens.add(token)
                val _ = enforceMaxTotalBytesLocked(cacheDir)
            }
            return token
        } catch (t: Throwable) {
            val _ = runCatching { tempFile.delete() }
            val _ = runCatching { targetFile.delete() }
            throw t
        } finally {
            synchronized(stageLock) {
                val _ = inFlightTokens.remove(token)
            }
        }
    }

    /**
     * Streams a SAF `OpenDocument` [uri] into a disk-backed staged file up to [maxBytes] without
     * buffering the entire document in heap memory.
     *
     * Callers must run this on `Dispatchers.IO` and call [discardStagedFile] when finished.
     */
    fun stageFromUri(
        context: Context,
        uri: Uri,
        maxBytes: Long,
    ): SafStagedImportResult {
        var displayName: String? = null
        var reportedSize: Long? = null
        val _ = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        reportedSize = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        val knownSize = reportedSize
        if (knownSize != null && knownSize > maxBytes) {
            return SafStagedImportResult.TooLarge(
                maxBytes = maxBytes,
                reportedBytes = knownSize,
                displayName = displayName,
            )
        }

        var token: String? = null
        return try {
            var copiedBytes = 0L
            var exceeded = false
            val stream = context.contentResolver.openInputStream(uri)
                ?: return SafStagedImportResult.Unreadable(
                    message = ViewerDataHostBridge.getString(context, ViewerDataStringKey.PICKER_FILE_ERROR_UNABLE_TO_OPEN),
                    displayName = displayName,
                )
            stream.use { input ->
                token = stageStream(context.cacheDir) { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        copiedBytes += read.toLong()
                        if (copiedBytes > maxBytes) {
                            exceeded = true
                            throw IOException("Document exceeds $maxBytes byte limit")
                        }
                        if (read > 0) {
                            out.write(buffer, 0, read)
                        }
                    }
                }
            }
            if (exceeded) {
                val _ = discardStagedFile(context.cacheDir, token)
                return SafStagedImportResult.TooLarge(
                    maxBytes = maxBytes,
                    reportedBytes = knownSize,
                    displayName = displayName,
                )
            }
            val resolved = resolveStagedFile(context.cacheDir, token)
                ?: return SafStagedImportResult.Unreadable(
                    message = ViewerDataHostBridge.getString(context, ViewerDataStringKey.PICKER_FILE_ERROR_READ_FAILED),
                    displayName = displayName,
                )
            SafStagedImportResult.Success(
                token = requireNotNull(token),
                file = resolved,
                byteCount = copiedBytes,
                displayName = displayName,
            )
        } catch (ce: CancellationException) {
            val _ = discardStagedFile(context.cacheDir, token)
            throw ce
        } catch (e: FileNotFoundException) {
            val _ = discardStagedFile(context.cacheDir, token)
            SafStagedImportResult.Unreadable(
                message = ViewerDataHostBridge.getString(context, ViewerDataStringKey.PICKER_FILE_ERROR_NOT_FOUND_OFFLINE),
                displayName = displayName,
            )
        } catch (e: SecurityException) {
            val _ = discardStagedFile(context.cacheDir, token)
            SafStagedImportResult.Unreadable(
                message = ViewerDataHostBridge.getString(context, ViewerDataStringKey.PICKER_FILE_ERROR_PERMISSION_DENIED),
                displayName = displayName,
            )
        } catch (e: IOException) {
            val _ = discardStagedFile(context.cacheDir, token)
            if (e.message?.contains("exceeds $maxBytes byte limit") == true) {
                SafStagedImportResult.TooLarge(
                    maxBytes = maxBytes,
                    reportedBytes = knownSize,
                    displayName = displayName,
                )
            } else {
                SafStagedImportResult.Unreadable(
                    message = e.message ?: ViewerDataHostBridge.getString(context, ViewerDataStringKey.PICKER_FILE_ERROR_READ_FAILED),
                    displayName = displayName,
                )
            }
        } catch (t: Throwable) {
            val _ = discardStagedFile(context.cacheDir, token)
            SafStagedImportResult.Unreadable(
                message = t.message ?: ViewerDataHostBridge.getString(context, ViewerDataStringKey.PICKER_FILE_ERROR_COULD_NOT_BE_READ),
                displayName = displayName,
            )
        }
    }

    /**
     * Stages [content] encoded with [charset] (UTF-8 by default) into `cacheDir/saf_pending_actions/`
     * and returns an opaque string token.
     *
     * Callers must run this on `Dispatchers.IO`.
     */
    fun stageText(
        cacheDir: File,
        content: String,
        charset: Charset = Charsets.UTF_8,
    ): String = stageBytes(cacheDir, content.toByteArray(charset))

    /**
     * Resolves the staged file for [token] if and only if [token] is valid and the resolved file
     * resides canonically inside [stageDir].
     */
    fun resolveStagedFile(
        cacheDir: File,
        token: String?,
    ): File? {
        if (!isValidToken(token)) return null
        val dir = stageDir(cacheDir)
        val candidate = File(dir, "${requireNotNull(token)}$PAYLOAD_EXTENSION")
        val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        if (canonicalCandidate.parentFile != canonicalDir) return null
        return canonicalCandidate
    }

    /**
     * Deletes the staged file for [token] (if present) and clears active protection.
     *
     * Callers must run this on `Dispatchers.IO`.
     */
    fun discardStagedFile(
        cacheDir: File,
        token: String?,
    ): Boolean {
        if (token.isNullOrBlank()) return false
        val deleted = resolveStagedFile(cacheDir, token)?.let { file ->
            runCatching { file.delete() }.getOrDefault(false)
        } ?: false
        unregisterActiveToken(token)
        return deleted
    }

    /**
     * Best-effort deletion of an empty SAF document created by `ACTION_CREATE_DOCUMENT` when the
     * staged payload or request metadata could not be recovered.
     *
     * Rethrows [CancellationException] and must be called on `Dispatchers.IO`.
     */
    fun deleteOrphanDocument(
        context: Context,
        uri: Uri,
    ): Boolean = try {
        DocumentsContract.deleteDocument(context.contentResolver, uri)
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        false
    }

    /**
     * Streams the staged payload identified by [token] to [uri] via [SafDocumentWriter.writeStream]
     * (`"wt"` mode), then deletes the staged file and unregisters active protection.
     *
     * If [token] is null/invalid or its staged file is missing/unreadable, attempts
     * [deleteOrphanDocument] on [uri] so no 0-byte orphan file remains and returns [Result.failure]
     * with a [FileNotFoundException].
     *
     * Callers must run this on `Dispatchers.IO`.
     */
    fun writeStagedPayloadToUri(
        context: Context,
        uri: Uri,
        token: String?,
        openErrorMessage: String? = null,
        missingPayloadMessage: String? = null,
    ): Result<Long> {
        val stagedFile = resolveStagedFile(context.cacheDir, token)
        if (stagedFile == null || !stagedFile.isFile || !stagedFile.canRead()) {
            val _ = deleteOrphanDocument(context, uri)
            unregisterActiveToken(token)
            return Result.failure(
                FileNotFoundException(
                    missingPayloadMessage
                        ?: openErrorMessage
                        ?: ViewerDataHostBridge.getString(
                            context,
                            ViewerDataStringKey.SHELL_SAF_OPEN_DESTINATION_FAILED,
                        ),
                ),
            )
        }
        return try {
            SafDocumentWriter.writeStream(
                context = context,
                uri = uri,
                openErrorMessage = openErrorMessage,
            ) { output ->
                stagedFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            }
        } finally {
            val _ = discardStagedFile(context.cacheDir, token)
        }
    }

    /**
     * Returns total bytes currently occupied by all staged files under
     * `cacheDir/saf_pending_actions/`.
     */
    fun stagedBytesUsed(cacheDir: File): Long = synchronized(stageLock) {
        val dir = stageDir(cacheDir)
        if (!dir.isDirectory) return@synchronized 0L
        dir.listFiles()?.asSequence()?.filter { it.isFile }?.sumOf { it.length().coerceAtLeast(0L) } ?: 0L
    }

    /**
     * Reclaims up to [bytesToFree] bytes oldest-first from inactive files under
     * `cacheDir/saf_pending_actions/`, preserving any file whose token is in [activeTokens] or
     * [inFlightTokens].
     *
     * Callers must run this on `Dispatchers.IO`.
     */
    fun reclaimStaleBytes(
        cacheDir: File,
        bytesToFree: Long,
    ): PurgeResult = synchronized(stageLock) {
        reclaimInactiveBytesLocked(cacheDir, bytesToFree)
    }

    /**
     * Sweeps expired staged files older than [maxAgeMs] from `cacheDir/saf_pending_actions/`,
     * skipping any token registered as active or currently being written.
     *
     * Callers must run this on `Dispatchers.IO`.
     */
    fun cleanupStaleFiles(
        cacheDir: File,
        maxAgeMs: Long = DEFAULT_TTL_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): Int = synchronized(stageLock) {
        val dir = stageDir(cacheDir)
        if (!dir.isDirectory) return@synchronized 0
        val effectiveMaxAge = maxAgeMs.coerceAtLeast(0L)
        val files = dir.listFiles() ?: return@synchronized 0
        var deleted = 0
        for (file in files) {
            if (!file.isFile) continue
            val token = extractTokenFromFileName(file.name)
            if (token != null && (token in activeTokens || token in inFlightTokens)) {
                continue
            }
            val ageMs = nowMs - file.lastModified()
            if (ageMs >= effectiveMaxAge) {
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
        }
        deleted
    }

    /**
     * Runs a one-time process-level TTL sweep of expired staged files, skipping active tokens.
     *
     * Callers must run this on `Dispatchers.IO`.
     */
    fun sweepExpiredOnce(cacheDir: File): Int {
        if (!startupSweepDone.compareAndSet(false, true)) return 0
        return cleanupStaleFiles(cacheDir)
    }

    internal fun resetForTesting() {
        synchronized(stageLock) {
            activeTokens.clear()
            inFlightTokens.clear()
            effectiveMaxTotalBytes = DEFAULT_MAX_TOTAL_BYTES
        }
        startupSweepDone.set(false)
    }

    private fun enforceMaxTotalBytesLocked(cacheDir: File): PurgeResult {
        val cap = effectiveMaxTotalBytes
        if (cap <= 0L) return PurgeResult()
        val dir = stageDir(cacheDir)
        if (!dir.isDirectory) return PurgeResult()
        val files = dir.listFiles() ?: return PurgeResult()
        val totalBytes = files.asSequence().filter { it.isFile }.sumOf { it.length().coerceAtLeast(0L) }
        val overflow = (totalBytes - cap).coerceAtLeast(0L)
        if (overflow <= 0L) return PurgeResult()
        return reclaimInactiveBytesLocked(cacheDir, overflow)
    }

    private fun reclaimInactiveBytesLocked(
        cacheDir: File,
        bytesToFree: Long,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val dir = stageDir(cacheDir)
        if (!dir.isDirectory) return PurgeResult()
        val files = dir.listFiles() ?: return PurgeResult()
        val candidates = ArrayList<File>()
        for (file in files) {
            if (!file.isFile) continue
            val token = extractTokenFromFileName(file.name)
            if (token != null && (token in activeTokens || token in inFlightTokens)) {
                continue
            }
            val _ = candidates.add(file)
        }
        candidates.sortWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        var filesRemoved = 0
        var bytesFreed = 0L
        for (file in candidates) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved += 1
                bytesFreed += size
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun extractTokenFromFileName(fileName: String): String? = when {
        fileName.endsWith(PAYLOAD_EXTENSION) -> fileName.removeSuffix(PAYLOAD_EXTENSION)
        fileName.endsWith(TEMP_EXTENSION) -> fileName.removeSuffix(TEMP_EXTENSION)
        else -> null
    }?.takeIf { isValidToken(it) }
}
