package app.linkpoint.viewer.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.VisibleForTesting
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

/**
 * Shared disk-backed staging store for Storage Access Framework (SAF) pending export actions.
 *
 * Payloads are written into a dedicated `cacheDir/saf_pending_actions/` subdirectory and referenced
 * by opaque string tokens that fit safely in Android `Bundle` / `rememberSaveable` state without
 * risking `TransactionTooLargeException`.
 *
 * Active and in-flight tokens are protected from background TTL sweeps, staged files are deleted
 * immediately on write completion or cancellation, and missing staged files on a `CreateDocument`
 * callback trigger best-effort cleanup of the empty SAF document via
 * [DocumentsContract.deleteDocument].
 */
object SafPendingActionStore {
    const val STAGE_DIR_NAME: String = "saf_pending_actions"
    const val STAGED_FILE_PREFIX: String = "saf_pending_"
    const val STAGED_FILE_SUFFIX: String = ".bin"
    const val TEMP_FILE_SUFFIX: String = ".tmp"
    const val DEFAULT_TTL_MS: Long = 24L * 60L * 60L * 1000L

    private const val MAX_TOKEN_LENGTH: Int = 64

    private val stageLock = Any()
    private val activeTokens = HashSet<String>()
    private val inFlightTokens = HashSet<String>()

    /** Dedicated managed staging directory under `cacheDir/saf_pending_actions/`. */
    fun stageDir(cacheDir: File): File = File(cacheDir, STAGE_DIR_NAME)

    /** Returns `true` if [token] is a well-formed opaque staging token with no path characters. */
    fun isValidToken(token: String?): Boolean {
        if (token.isNullOrBlank() || token.length > MAX_TOKEN_LENGTH) return false
        return token.all { ch ->
            ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-'
        }
    }

    /** Marks [token] as active so background TTL sweeps never delete its staged file. */
    fun registerActiveToken(token: String?) {
        if (!isValidToken(token)) return
        val safeToken = requireNotNull(token)
        synchronized(stageLock) {
            val _ = activeTokens.add(safeToken)
        }
    }

    /** Clears active protection for [token] once SAF write finishes or the picker is dismissed. */
    fun unregisterActiveToken(token: String?) {
        if (!isValidToken(token)) return
        val safeToken = requireNotNull(token)
        synchronized(stageLock) {
            val _ = activeTokens.remove(safeToken)
        }
    }

    /**
     * Stages [bytes] into `cacheDir/saf_pending_actions/`, registers the returned opaque token as
     * active, and returns the token. Must be called off the main thread (`Dispatchers.IO`).
     */
    @Throws(IOException::class)
    fun stageBytes(
        cacheDir: File,
        bytes: ByteArray,
    ): String {
        val root = ensureStageRoot(cacheDir)
        val token = UUID.randomUUID().toString()
        synchronized(stageLock) {
            val _ = inFlightTokens.add(token)
        }
        val tempFile = File(root, "$STAGED_FILE_PREFIX$token$TEMP_FILE_SUFFIX")
        val targetFile = File(root, "$STAGED_FILE_PREFIX$token$STAGED_FILE_SUFFIX")
        try {
            tempFile.writeBytes(bytes)
            if (!tempFile.renameTo(targetFile)) {
                targetFile.writeBytes(bytes)
                val _ = runCatching { tempFile.delete() }
            }
            synchronized(stageLock) {
                val _ = activeTokens.add(token)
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
     * Encodes [content] with [charset] (UTF-8 by default), stages it to disk, registers the
     * returned opaque token as active, and returns the token. Must be called on `Dispatchers.IO`.
     */
    @Throws(IOException::class)
    fun stageText(
        cacheDir: File,
        content: String,
        charset: Charset = Charsets.UTF_8,
    ): String = stageBytes(cacheDir, content.toByteArray(charset))

    /**
     * Resolves [token] to its staged [File] under `cacheDir/saf_pending_actions/`, verifying
     * token format, symlink safety, canonical parent directory, and readability.
     */
    fun resolveStagedFile(
        cacheDir: File,
        token: String?,
    ): File? {
        if (!isValidToken(token)) return null
        val root = safeStageRoot(cacheDir) ?: return null
        val candidate = File(root, "$STAGED_FILE_PREFIX$token$STAGED_FILE_SUFFIX")
        if (!isRegularFileNoFollow(candidate)) return null
        val canonicalParent = runCatching { candidate.canonicalFile.parentFile }.getOrNull() ?: return null
        if (canonicalParent != root) return null
        return candidate.takeIf { it.canRead() }
    }

    /**
     * Writes the staged payload for [token] to [uri] via [SafDocumentWriter.writeStream] (`"wt"`),
     * then deletes the staged file and unregisters [token].
     *
     * If [token] is null/invalid or the staged cache file was evicted before the picker returned,
     * deletes the empty document at [uri] via [deleteEmptyDocumentBestEffort] and returns a
     * [Result.failure] with [FileNotFoundException].
     *
     * Must be called on `Dispatchers.IO`. Rethrows [kotlinx.coroutines.CancellationException].
     */
    fun writeStagedToUri(
        context: Context,
        uri: Uri,
        token: String?,
        openErrorMessage: String? = null,
        missingPayloadMessage: String? = null,
    ): Result<Long> {
        val stagedFile = resolveStagedFile(context.cacheDir, token)
        if (stagedFile == null) {
            val _ = deleteEmptyDocumentBestEffort(context, uri)
            unregisterActiveToken(token)
            return Result.failure(
                FileNotFoundException(
                    missingPayloadMessage
                        ?: ViewerDataHostBridge.getString(context, ViewerDataStringKey.SHELL_SAF_OPEN_DESTINATION_FAILED),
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
            discardStaged(context.cacheDir, token)
        }
    }

    /**
     * Best-effort deletion of an empty SAF document created by `CreateDocument` when the staged
     * payload or request metadata cannot be recovered or is no longer valid.
     *
     * Must be called on `Dispatchers.IO`.
     */
    fun deleteEmptyDocumentBestEffort(
        context: Context,
        uri: Uri,
    ): Boolean = runCatching {
        DocumentsContract.deleteDocument(context.contentResolver, uri)
    }.getOrDefault(false)

    /**
     * Unregisters active protection for [token] and deletes any staged or temporary file for it.
     * Must be called on `Dispatchers.IO`.
     */
    fun discardStaged(
        cacheDir: File,
        token: String?,
    ) {
        if (!isValidToken(token)) return
        unregisterActiveToken(token)
        val root = safeStageRoot(cacheDir) ?: return
        val staged = File(root, "$STAGED_FILE_PREFIX$token$STAGED_FILE_SUFFIX")
        val temp = File(root, "$STAGED_FILE_PREFIX$token$TEMP_FILE_SUFFIX")
        deleteIfSafeRegularFile(root, staged)
        deleteIfSafeRegularFile(root, temp)
    }

    /**
     * Sweeps expired staged files older than [maxAgeMs] in `cacheDir/saf_pending_actions/` while
     * skipping any token currently registered as active or in-flight.
     *
     * Must be called on `Dispatchers.IO`.
     * @return Number of expired staged files deleted.
     */
    fun sweepExpired(
        cacheDir: File,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = DEFAULT_TTL_MS,
    ): Int {
        val root = safeStageRoot(cacheDir) ?: return 0
        val children = root.listFiles().orEmpty()
        var deleted = 0
        for (file in children) {
            if (!isRegularFileNoFollow(file)) continue
            val token = extractManagedToken(file.name) ?: continue
            val isProtected = synchronized(stageLock) {
                token in activeTokens || token in inFlightTokens
            }
            if (isProtected) continue
            val ageMs = nowMs - file.lastModified()
            if (maxAgeMs <= 0L || ageMs >= maxAgeMs) {
                if (deleteIfSafeRegularFile(root, file)) {
                    deleted++
                }
            }
        }
        return deleted
    }

    @VisibleForTesting
    fun clearActiveTokensForTest() {
        synchronized(stageLock) {
            activeTokens.clear()
            inFlightTokens.clear()
        }
    }

    private fun extractManagedToken(fileName: String): String? {
        if (!fileName.startsWith(STAGED_FILE_PREFIX)) return null
        val rest = fileName.removePrefix(STAGED_FILE_PREFIX)
        val token = when {
            rest.endsWith(STAGED_FILE_SUFFIX) -> rest.removeSuffix(STAGED_FILE_SUFFIX)
            rest.endsWith(TEMP_FILE_SUFFIX) -> rest.removeSuffix(TEMP_FILE_SUFFIX)
            else -> return null
        }
        return token.takeIf(::isValidToken)
    }

    private fun deleteIfSafeRegularFile(
        root: File,
        file: File,
    ): Boolean {
        if (!isRegularFileNoFollow(file)) return false
        val canonicalParent = runCatching { file.canonicalFile.parentFile }.getOrNull() ?: return false
        if (canonicalParent != root) return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    private fun safeStageRoot(cacheDir: File): File? {
        val cacheRoot = runCatching { cacheDir.canonicalFile }.getOrNull() ?: return null
        val stage = File(cacheRoot, STAGE_DIR_NAME)
        return stage.takeIf { isDirectoryNoFollow(it) && runCatching { it.canonicalFile == it }.getOrDefault(false) }
    }

    @Throws(IOException::class)
    private fun ensureStageRoot(cacheDir: File): File {
        val stage = stageDir(cacheDir.canonicalFile)
        val _ = stage.mkdirs()
        return safeStageRoot(cacheDir) ?: throw IOException("Unsafe SAF pending action staging directory")
    }

    private fun isDirectoryNoFollow(file: File): Boolean = Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun isRegularFileNoFollow(file: File): Boolean = Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
}
