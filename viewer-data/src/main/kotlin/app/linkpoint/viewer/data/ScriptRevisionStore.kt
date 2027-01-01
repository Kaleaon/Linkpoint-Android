package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.encoding.Base64

/** Identifies the script item a persisted revision belongs to. */
sealed interface ScriptRevisionKey {
    /** Stable, filesystem-safe directory name identifying this script target. */
    val storageKey: String

    data class Inventory(val itemId: UUID) : ScriptRevisionKey {
        override val storageKey: String = "inv-$itemId"
    }

    data class Task(val taskId: UUID, val itemId: UUID) : ScriptRevisionKey {
        override val storageKey: String = "task-$taskId-$itemId"
    }
}

/** Lifecycle point at which a local script revision snapshot was recorded. */
enum class ScriptRevisionKind {
    AUTOSAVE,
    PRE_SAVE,
    POST_COMPILE,
}

/** Simulator compile outcome recorded for a [ScriptRevisionKind.POST_COMPILE] checkpoint. */
enum class ScriptCompileOutcome {
    NONE,
    SUCCESS,
    FAILURE,
}

/**
 * Immutable timestamped local revision of an LSL or SLua script.
 */
data class ScriptRevision(
    val id: String,
    val scriptKey: String,
    val timestampMs: Long,
    val kind: ScriptRevisionKind,
    val compileOutcome: ScriptCompileOutcome,
    val target: String,
    val source: String,
    val errorCount: Int = 0,
)

/**
 * Grid- and hashed-account-scoped atomic disk store for local script revisions.
 *
 * Canonical account scopes (`<gridCacheKey>_<64-hex-sha256>`) live under
 * `<rootDir>/<gridCacheKey>/<accountHash>/<scriptKey>/<revisionId>.rev`.
 * Non-canonical keys fall back to `<rootDir>/<accountHash>/<scriptKey>/<revisionId>.rev`,
 * where `<accountHash>` is a truncated SHA-256 of the caller's account key so no raw
 * account name ever reaches the filesystem.
 *
 * Writes use atomic sibling `.tmp` file rename via [AccountGridStorageHelper.writeAtomically],
 * and reads fail closed by skipping/returning null on absent, corrupt, truncated, or
 * key-mismatched files.
 */
class ScriptRevisionStore(
    private val rootDir: File,
    maxRevisionsPerScript: Int = DEFAULT_MAX_REVISIONS_PER_SCRIPT,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val lock = Any()
    private val sequence = AtomicLong(0L)

    @Volatile
    private var effectiveMaxRevisionsPerScript: Int = maxRevisionsPerScript.coerceAtLeast(1)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxRevisionsPerScript: Int get() = effectiveMaxRevisionsPerScript
    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    /**
     * Updates per-script revision count and global byte limits in place and immediately evicts
     * oldest revisions across all canonical and fallback account directories.
     */
    fun updateLimits(
        maxRevisionsPerScript: Int,
        maxTotalBytes: Long,
    ) {
        val clampedCount = maxRevisionsPerScript.coerceAtLeast(1)
        val clampedBytes = maxTotalBytes.coerceAtLeast(0L)
        synchronized(lock) {
            effectiveMaxRevisionsPerScript = clampedCount
            effectiveMaxTotalBytes = clampedBytes
            enforceLimitsLocked(protectedFile = null)
        }
    }

    /**
     * Atomically records a new timestamped [ScriptRevision] for ([accountKey], [key]).
     *
     * For [ScriptRevisionKind.AUTOSAVE], if the most recent persisted revision for this script
     * already has identical source text and target, returns that existing revision without
     * writing a duplicate file.
     *
     * Returns null when [accountKey] is blank, [source] exceeds [MAX_SOURCE_CHARS], or the
     * atomic write fails.
     */
    fun record(
        accountKey: String,
        key: ScriptRevisionKey,
        source: String,
        kind: ScriptRevisionKind,
        target: String,
        compileOutcome: ScriptCompileOutcome = ScriptCompileOutcome.NONE,
        errorCount: Int = 0,
        timestampMs: Long = System.currentTimeMillis(),
    ): ScriptRevision? {
        if (source.length > MAX_SOURCE_CHARS) return null
        val scriptDir = resolveScriptDir(accountKey, key) ?: return null
        val sanitizedTarget = sanitizeTarget(target)
        val clampedErrors = errorCount.coerceAtLeast(0)
        return synchronized(lock) {
            if (kind == ScriptRevisionKind.AUTOSAVE) {
                val latest = listRevisionsLocked(scriptDir, key).firstOrNull()
                if (latest != null && latest.source == source && latest.target == sanitizedTarget) {
                    return@synchronized latest
                }
            }
            val safeTs = timestampMs.coerceAtLeast(0L)
            val seq = sequence.incrementAndGet() % 1_000_000L
            val randomSuffix = UUID.randomUUID().toString().replace("-", "").take(8)
            val id = String.format(Locale.ROOT, "%019d-%06d-%s", safeTs, seq, randomSuffix)
            val file = File(scriptDir, id + FILE_SUFFIX)
            val revision = ScriptRevision(
                id = id,
                scriptKey = key.storageKey,
                timestampMs = safeTs,
                kind = kind,
                compileOutcome = compileOutcome,
                target = sanitizedTarget,
                source = source,
                errorCount = clampedErrors,
            )
            val payload = encodeRevision(revision).toByteArray(Charsets.UTF_8)
            if (!AccountGridStorageHelper.writeAtomically(file, payload)) {
                return@synchronized null
            }
            val _ = runCatching { file.setLastModified(safeTs) }
            enforceLimitsLocked(protectedFile = file, specificScriptDir = scriptDir)
            revision
        }
    }

    /**
     * Lists all valid persisted revisions for ([accountKey], [key]) in reverse chronological
     * order (newest first). Corrupt or mismatched files are skipped fail-closed.
     */
    fun listRevisions(
        accountKey: String,
        key: ScriptRevisionKey,
    ): List<ScriptRevision> {
        val scriptDir = resolveScriptDir(accountKey, key) ?: return emptyList()
        return synchronized(lock) {
            listRevisionsLocked(scriptDir, key)
        }
    }

    /** Returns the newest valid revision for ([accountKey], [key]), or null if none exist. */
    fun latestRevision(
        accountKey: String,
        key: ScriptRevisionKey,
    ): ScriptRevision? = listRevisions(accountKey, key).firstOrNull()

    /** Deletes all persisted revisions for ([accountKey], [key]) and prunes empty parents. */
    fun clearScript(
        accountKey: String,
        key: ScriptRevisionKey,
    ): Boolean {
        val scriptDir = resolveScriptDir(accountKey, key) ?: return false
        return synchronized(lock) {
            if (!scriptDir.exists()) return@synchronized true
            val deleted = runCatching { scriptDir.deleteRecursively() }.getOrDefault(false)
            if (deleted) {
                AccountGridStorageHelper.pruneEmptyParents(rootDir, scriptDir.parentFile)
            }
            deleted
        }
    }

    /** Deletes all persisted revisions for [accountKey] and prunes empty parent directories. */
    fun clearAccount(accountKey: String) {
        val resolved = AccountGridStorageHelper.resolveAccountKey(rootDir, accountKey) ?: return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearAccountDir(rootDir, resolved.dir, pruneEmptyParents = true)
        }
    }

    /**
     * Deletes all revisions stored under `<rootDir>/<safeGrid>/`.
     * Rejects blank grid keys so default grid directories are never accidentally purged.
     */
    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(rootDir, gridCacheKey, rejectBlank = true)
        }
    }

    /** Deletes all persisted script revisions across every grid and account directory. */
    fun clearAll() {
        synchronized(lock) {
            if (!rootDir.isDirectory) return
            val children = rootDir.listFiles() ?: return
            for (child in children) {
                val _ = child.deleteRecursively()
            }
        }
    }

    /** Per-grid bytes across canonical `<rootDir>/<gridCacheKey>/<accountHash>/` dirs. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(rootDir) { accountDir ->
            accountDir.listFiles().orEmpty()
                .asSequence()
                .filter { it.isDirectory }
                .sumOf { scriptDir ->
                    directRevisionFiles(scriptDir).sumOf { it.length().coerceAtLeast(0L) }
                }
        }
    }

    /** Bytes stored under non-canonical fallback `<rootDir>/<accountHash>/` directories. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            // Canonical grid dirs have <accountHash>/<scriptKey>/*.rev (depth 3);
            // fallback account dirs have <scriptKey>/*.rev (depth 2).
            val hasDirectScriptDirs = child.listFiles().orEmpty().any { sub ->
                sub.isDirectory && directRevisionFiles(sub).isNotEmpty()
            }
            if (hasDirectScriptDirs) {
                total += revisionFilesUnder(child).sumOf { it.length().coerceAtLeast(0L) }
            }
        }
        total
    }

    /** Total bytes occupied by all `.rev` files across all accounts and grids. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        collectAllRevisionEntriesLocked().sumOf { it.sizeBytes }
    }

    /** Reclaims up to [bytesToFree] bytes by deleting the oldest `.rev` files globally. */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            val candidates = collectAllRevisionEntriesLocked().sortedWith(EVICTION_COMPARATOR)
            var filesRemoved = 0
            var bytesFreed = 0L
            for (entry in candidates) {
                if (bytesFreed >= bytesToFree) break
                if (runCatching { entry.file.delete() }.getOrDefault(false)) {
                    filesRemoved += 1
                    bytesFreed += entry.sizeBytes
                    AccountGridStorageHelper.pruneEmptyParents(rootDir, entry.file.parentFile)
                }
            }
            PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }
    }

    /** Returns the resolved account storage directory for [accountKey], or null if blank. */
    fun dirForAccount(accountKey: String): File? = AccountGridStorageHelper.resolveAccountKey(rootDir, accountKey)?.dir

    private data class RevisionFileEntry(
        val file: File,
        val sizeBytes: Long,
        val timestampMs: Long,
        val lastModifiedMs: Long,
    )

    private fun resolveScriptDir(
        accountKey: String,
        key: ScriptRevisionKey,
    ): File? {
        val account = AccountGridStorageHelper.resolveAccountKey(rootDir, accountKey) ?: return null
        return File(account.dir, key.storageKey)
    }

    private fun listRevisionsLocked(
        scriptDir: File,
        key: ScriptRevisionKey,
    ): List<ScriptRevision> {
        val files = directRevisionFiles(scriptDir)
        if (files.isEmpty()) return emptyList()
        val parsed = ArrayList<ScriptRevision>(files.size)
        for (file in files) {
            decodeRevision(file, expectedScriptKey = key.storageKey)?.let { parsed += it }
        }
        parsed.sortWith(
            compareByDescending<ScriptRevision> { it.timestampMs }
                .thenByDescending { it.id },
        )
        return parsed
    }

    private fun encodeRevision(revision: ScriptRevision): String = listOf(
        MAGIC,
        revision.id,
        revision.scriptKey,
        revision.timestampMs.toString(),
        revision.kind.name,
        revision.compileOutcome.name,
        revision.target,
        revision.errorCount.toString(),
        encodeField(revision.source),
    ).joinToString(separator = "\n", postfix = "\n")

    private fun decodeRevision(
        file: File,
        expectedScriptKey: String,
    ): ScriptRevision? {
        val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrNull() ?: return null
        if (lines.size != FIELD_COUNT || lines[0] != MAGIC) return null
        val id = lines[1].takeIf { it.isNotBlank() } ?: return null
        val scriptKey = lines[2]
        if (scriptKey != expectedScriptKey) return null
        val timestampMs = lines[3].toLongOrNull() ?: return null
        val kind = runCatching { ScriptRevisionKind.valueOf(lines[4]) }.getOrNull() ?: return null
        val outcome = runCatching { ScriptCompileOutcome.valueOf(lines[5]) }.getOrNull() ?: return null
        val target = sanitizeTarget(lines[6])
        val errorCount = lines[7].toIntOrNull()?.coerceAtLeast(0) ?: return null
        val source = decodeField(lines[8]) ?: return null
        if (source.length > MAX_SOURCE_CHARS) return null
        return ScriptRevision(
            id = id,
            scriptKey = scriptKey,
            timestampMs = timestampMs,
            kind = kind,
            compileOutcome = outcome,
            target = target,
            source = source,
            errorCount = errorCount,
        )
    }

    private fun readTimestampMs(file: File): Long = runCatching {
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            val magic = reader.readLine()
            val _ = reader.readLine() // id
            val _ = reader.readLine() // scriptKey
            val ts = reader.readLine()
            if (magic == MAGIC) {
                ts?.toLongOrNull() ?: file.lastModified()
            } else {
                file.lastModified()
            }
        }
    }.getOrDefault(file.lastModified())

    private fun toRevisionFileEntry(file: File): RevisionFileEntry = RevisionFileEntry(
        file = file,
        sizeBytes = file.length().coerceAtLeast(0L),
        timestampMs = readTimestampMs(file),
        lastModifiedMs = file.lastModified(),
    )

    private fun enforceLimitsLocked(
        protectedFile: File?,
        specificScriptDir: File? = null,
    ) {
        val protectedPath = protectedFile?.let { f ->
            runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
        }
        val maxPerScript = effectiveMaxRevisionsPerScript
        val scriptDirs = if (specificScriptDir != null) {
            listOf(specificScriptDir)
        } else {
            collectAllScriptDirsLocked()
        }
        for (dir in scriptDirs) {
            val entries = directRevisionFiles(dir).map(::toRevisionFileEntry)
            if (entries.size <= maxPerScript) continue
            var remaining = entries.size
            for (entry in entries.sortedWith(EVICTION_COMPARATOR)) {
                if (remaining <= maxPerScript) break
                val entryPath = runCatching { entry.file.canonicalPath }.getOrElse { entry.file.absolutePath }
                if (protectedPath != null && entryPath == protectedPath) continue
                if (runCatching { entry.file.delete() }.getOrDefault(false)) {
                    remaining -= 1
                    AccountGridStorageHelper.pruneEmptyParents(rootDir, entry.file.parentFile)
                }
            }
        }

        val budget = effectiveMaxTotalBytes
        if (budget <= 0L) return
        val allEntries = collectAllRevisionEntriesLocked()
        var totalBytes = allEntries.sumOf { it.sizeBytes }
        if (totalBytes <= budget) return
        for (entry in allEntries.sortedWith(EVICTION_COMPARATOR)) {
            if (totalBytes <= budget) break
            val entryPath = runCatching { entry.file.canonicalPath }.getOrElse { entry.file.absolutePath }
            if (protectedPath != null && entryPath == protectedPath) continue
            if (runCatching { entry.file.delete() }.getOrDefault(false)) {
                totalBytes = (totalBytes - entry.sizeBytes).coerceAtLeast(0L)
                AccountGridStorageHelper.pruneEmptyParents(rootDir, entry.file.parentFile)
            }
        }
    }

    private fun collectAllScriptDirsLocked(): List<File> {
        if (!rootDir.isDirectory) return emptyList()
        val out = ArrayList<File>()
        fun scan(dir: File, depth: Int) {
            if (depth > 3) return
            if (directRevisionFiles(dir).isNotEmpty()) {
                out += dir
                return
            }
            for (child in dir.listFiles().orEmpty()) {
                if (child.isDirectory) {
                    scan(child, depth + 1)
                }
            }
        }
        scan(rootDir, depth = 0)
        return out
    }

    private fun collectAllRevisionEntriesLocked(): List<RevisionFileEntry> {
        val out = ArrayList<RevisionFileEntry>()
        for (scriptDir in collectAllScriptDirsLocked()) {
            for (file in directRevisionFiles(scriptDir)) {
                out += toRevisionFileEntry(file)
            }
        }
        return out
    }

    private fun directRevisionFiles(dir: File): List<File> {
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()?.filter { it.isFile && it.name.endsWith(FILE_SUFFIX) }.orEmpty()
    }

    private fun revisionFilesUnder(dir: File): List<File> {
        if (!dir.isDirectory) return emptyList()
        val out = ArrayList<File>()
        for (child in dir.listFiles().orEmpty()) {
            if (child.isFile && child.name.endsWith(FILE_SUFFIX)) {
                out += child
            } else if (child.isDirectory) {
                out += directRevisionFiles(child)
            }
        }
        return out
    }

    private fun sanitizeTarget(raw: String): String {
        val upper = raw.trim().uppercase(Locale.ROOT)
        return when (upper) {
            "MONO", "LSL2", "SLUA" -> upper
            else -> "MONO"
        }
    }

    private fun encodeField(value: String): String = Base64.Default.encode(value.toByteArray(Charsets.UTF_8))

    private fun decodeField(value: String): String? = runCatching {
        String(Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(value), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        const val DIRECTORY_NAME: String = "script_revisions"
        const val FILE_SUFFIX: String = ".rev"
        const val MAX_SOURCE_CHARS: Int = 262_144
        const val DEFAULT_MAX_REVISIONS_PER_SCRIPT: Int = 20
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 16L * 1024L * 1024L

        private const val MAGIC: String = "linkpoint-script-revision-v1"
        private const val FIELD_COUNT: Int = 9

        private val EVICTION_COMPARATOR = compareBy<RevisionFileEntry> { it.timestampMs }
            .thenBy { it.lastModifiedMs }
            .thenBy { it.file.name }
    }
}
