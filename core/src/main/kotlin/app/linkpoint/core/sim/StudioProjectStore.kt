package app.linkpoint.core.sim

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.scene.SculptInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * One persisted edit-command entry written as a single JSON Line in `journal.jsonl`.
 *
 * [beforeJson] and [afterJson] carry serialized snapshot payloads (for example from
 * `BuildStudioSheet`'s `EditHistoryStack`) so crash recovery can restore both the latest
 * committed scene and prior undo steps.
 */
@Serializable
data class StudioJournalEntry(
    val sequence: Long,
    val timestampUtc: String = Instant.now().toString(),
    val localId: Long,
    val editKind: String,
    val beforeJson: String,
    val afterJson: String,
    val sessionId: String? = null,
    val recordKind: String? = null,
    val assetId: String? = null,
    val assetKind: String? = null,
    val assetExtension: String? = null,
    val sidecarFileName: String? = null,
    val sculptType: Int? = null,
)

/** Result of reading `journal.jsonl`, tolerating a truncated trailing line after a crash. */
data class StudioJournalReadResult(
    val entries: List<StudioJournalEntry>,
    val discardedCorruptLines: Int,
)

/** Lightweight status summary used by UI layers to surface crash-recovery prompts. */
data class StudioProjectRecoveryStatus(
    val hasProjectFile: Boolean,
    val hasBackupFile: Boolean,
    val hasUncommittedTempFile: Boolean,
    val journalEntryCount: Int,
) {
    val hasRecoveryData: Boolean
        get() = hasUncommittedTempFile || journalEntryCount > 0 || (!hasProjectFile && hasBackupFile)
}

/** Result returned by [StudioProjectStore.replayJournalEntries]. */
data class StudioJournalReplayResult(
    val project: PrimforgeProject?,
    val appliedEntries: List<StudioJournalEntry>,
)

/** Result returned by [StudioProjectStore.openWithRecovery]. */
data class StudioProjectRecoveryResult(
    val project: PrimforgeProject?,
    val missingAssetIds: Set<UUID>,
    val appliedMigrations: List<Int>,
    val replayedJournalEntries: List<StudioJournalEntry>,
    val discardedTempFile: Boolean,
    val recoveredFromBackup: Boolean,
    val discardedCorruptJournalLines: Int,
)

/**
 * Pure-JVM on-disk project store for PrimForge Studio (`.pfs`) packages with:
 * - Atomic-rename saves (write sibling `.pfs.tmp`, flush + `fd.sync()`, atomic replace).
 * - Rename-based rolling backup rotation (`.pfs.bak.1` .. `.pfs.bak.<maxBackups>`).
 * - Companion JSON Lines undo journal (`journal.jsonl`) with crash-tolerant replay and
 *   atomic compaction to enforce entry-count and byte caps.
 * - Storage usage reporting and disk-pressure reclamation that preserves the primary `.pfs`.
 */
class StudioProjectStore(
    val projectDir: File,
    val projectFileName: String = DEFAULT_PROJECT_FILE_NAME,
    val maxBackups: Int = DEFAULT_MAX_BACKUPS,
    val maxJournalEntries: Int = DEFAULT_MAX_JOURNAL_ENTRIES,
    val maxJournalBytes: Long = DEFAULT_MAX_JOURNAL_BYTES,
    val defaultReadLimits: PfsReadLimits = PfsReadLimits(),
) {
    init {
        require(projectFileName.isNotBlank() && '/' !in projectFileName && '\\' !in projectFileName) {
            "projectFileName must be a plain file name, got '$projectFileName'"
        }
        require(maxBackups >= 0) { "maxBackups must be >= 0, got $maxBackups" }
        require(maxJournalEntries >= 1) { "maxJournalEntries must be >= 1, got $maxJournalEntries" }
        require(maxJournalBytes >= 1L) { "maxJournalBytes must be >= 1, got $maxJournalBytes" }
    }

    val projectFile: File = File(projectDir, projectFileName)
    val tempFile: File = File(projectDir, "$projectFileName.tmp")
    val journalFile: File = File(projectDir, JOURNAL_FILE_NAME)
    val journalTempFile: File = File(projectDir, "$JOURNAL_FILE_NAME.tmp")
    val journalAssetsDir: File = File(projectDir, JOURNAL_ASSETS_DIR_NAME)

    private val dirLock: DirectoryLock = lockForDirectory(projectDir)

    fun backupFile(index: Int): File {
        require(index >= 1) { "Backup index must be >= 1, got $index" }
        return File(projectDir, "$projectFileName.bak.$index")
    }

    /**
     * Atomically writes [project] to [projectFile] via a sibling `.pfs.tmp` file, rotating
     * existing backups by rename up to [maxBackups]. Optionally clears `journal.jsonl` once the
     * snapshot is safely committed on disk. A sequence watermark removes only entries already
     * covered by that snapshot, preserving edits captured while it was being encoded. When
     * [clearJournalSessionId] is provided alongside [clearJournalThroughSequence], all entries
     * from other sessions (including legacy `null`-session entries) are pruned as superseded while
     * retaining only [clearJournalSessionId] entries with sequence greater than
     * [clearJournalThroughSequence].
     */
    fun saveAtomic(
        project: PrimforgeProject,
        clearJournal: Boolean = true,
        clearJournalThroughSequence: Long? = null,
        clearJournalSessionId: String? = null,
    ): PfsExportResult = synchronized(dirLock) {
        ensureDirectoryExists()
        val exportResult = FileOutputStream(tempFile).use { fos ->
            val res = PrimforgeProjectCodec.write(project, fos)
            fos.flush()
            fos.fd.sync()
            res
        }

        if (projectFile.isFile && maxBackups > 0) {
            rotateBackups()
        } else {
            pruneExcessBackups()
        }

        moveReplacing(tempFile, projectFile)

        if (clearJournal) {
            if (journalFile.exists()) {
                if (clearJournalThroughSequence == null) {
                    val _ = journalFile.delete()
                    dirLock.knownJournalEntryCount = 0
                    pruneUnreferencedJournalAssetsLocked(emptyList())
                } else {
                    val bounded = readBoundedJournalLocked()
                    if (bounded.maxValidSequence > dirLock.lastJournalSequence) {
                        dirLock.lastJournalSequence = bounded.maxValidSequence
                    }
                    val retained = bounded.retainedEntries.zip(bounded.retainedLines)
                        .filter { (entry, _) ->
                            if (clearJournalSessionId != null) {
                                entry.sessionId == clearJournalSessionId && entry.sequence > clearJournalThroughSequence
                            } else {
                                entry.sequence > clearJournalThroughSequence
                            }
                        }
                    // Atomic replacement (even for an empty tail) avoids losing later entries
                    // if the process is interrupted during journal pruning.
                    writeCompactedJournalLocked(retained.map { it.second })
                    dirLock.knownJournalEntryCount = retained.size
                    pruneUnreferencedJournalAssetsLocked(retained.map { it.first })
                }
            } else {
                pruneUnreferencedJournalAssetsLocked(emptyList())
            }
        }
        exportResult
    }

    /**
     * Stages a binary journal asset payload (such as a baked `.llmesh`) as a content-addressed
     * sidecar file under [journalAssetsDir], flushing and syncing the file before atomic move.
     * Returns the plain sidecar file name to store in [StudioJournalEntry.sidecarFileName].
     */
    fun stageJournalAsset(
        bytes: ByteArray,
        extension: String = PfsAssetKind.MESH.defaultExtension,
    ): String = synchronized(dirLock) {
        ensureDirectoryExists()
        if (!journalAssetsDir.exists() && !journalAssetsDir.mkdirs() && !journalAssetsDir.isDirectory) {
            throw IllegalStateException("Unable to create journal-assets directory '${journalAssetsDir.absolutePath}'")
        }
        val cleanExt = extension.trim().trimStart('.').lowercase(Locale.ROOT).replace(SAFE_EXT_REGEX, "").ifEmpty { "bin" }
        val fileName = "${sha256Hex(bytes)}.$cleanExt"
        val target = File(journalAssetsDir, fileName)
        if (target.isFile && target.length() == bytes.size.toLong()) {
            return@synchronized fileName
        }
        val tempAsset = File(journalAssetsDir, "$fileName.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tempAsset, false).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            moveReplacing(tempAsset, target)
        } finally {
            if (tempAsset.exists()) {
                val _ = tempAsset.delete()
            }
        }
        fileName
    }

    /**
     * Replays [entries] onto [project] using this store's [journalAssetsDir] to resolve staged
     * sidecar mesh payloads.
     */
    fun replayJournalEntries(
        project: PrimforgeProject?,
        entries: List<StudioJournalEntry>,
        defaultProjectName: String = LocalGridServer.REGION_NAME,
    ): StudioJournalReplayResult = Companion.replayJournalEntries(
        project = project,
        entries = entries,
        defaultProjectName = defaultProjectName,
        journalAssetsDir = journalAssetsDir,
    )

    /**
     * Allocates and returns the next monotonically increasing journal sequence number for
     * [projectDir]. On first use for a directory, initializes the counter from the highest valid
     * sequence already present in `journal.jsonl`.
     */
    fun nextJournalSequence(): Long = synchronized(dirLock) {
        ensureJournalSequenceInitializedLocked()
        dirLock.lastJournalSequence += 1L
        dirLock.lastJournalSequence
    }

    /**
     * Assigns the next monotonically increasing sequence number for [projectDir] under [dirLock],
     * appends the resulting [StudioJournalEntry] to `journal.jsonl`, and returns the persisted
     * entry with its assigned [StudioJournalEntry.sequence].
     */
    fun appendJournalEntryAssigningSequence(entry: StudioJournalEntry): StudioJournalEntry = synchronized(dirLock) {
        ensureDirectoryExists()
        ensureJournalSequenceInitializedLocked()
        val assignedSequence = dirLock.lastJournalSequence + 1L
        val assignedEntry = entry.copy(sequence = assignedSequence)
        appendJournalEntryLocked(assignedEntry)
        dirLock.lastJournalSequence = assignedSequence
        assignedEntry
    }

    /**
     * Appends a single JSON Line entry to `journal.jsonl`, flushes it to disk, and atomically
     * compacts oldest entries whenever [maxJournalEntries] or [maxJournalBytes] is exceeded.
     */
    fun appendJournalEntry(entry: StudioJournalEntry) {
        synchronized(dirLock) {
            ensureDirectoryExists()
            ensureJournalSequenceInitializedLocked()
            if (entry.sequence > dirLock.lastJournalSequence) {
                dirLock.lastJournalSequence = entry.sequence
            }
            appendJournalEntryLocked(entry)
        }
    }

    private fun appendJournalEntryLocked(entry: StudioJournalEntry) {
        val lineBytes = (PrimforgeProjectCodec.json.encodeToString(entry) + "\n").toByteArray(Charsets.UTF_8)
        if (lineBytes.size.toLong() > maxJournalBytes) {
            // A single oversized entry cannot fit within maxJournalBytes; compact any existing
            // over-cap journal without exceeding the configured byte budget.
            if (journalFile.isFile && journalFile.length() > maxJournalBytes) {
                compactJournalLocked()
            }
            return
        }
        if (dirLock.knownJournalEntryCount == UNKNOWN_JOURNAL_COUNT) {
            dirLock.knownJournalEntryCount = if (journalFile.isFile) countNonEmptyLinesLocked() else 0
        }
        FileOutputStream(journalFile, true).use { fos ->
            fos.write(lineBytes)
            fos.flush()
            fos.fd.sync()
        }
        dirLock.knownJournalEntryCount += 1
        if (dirLock.knownJournalEntryCount > maxJournalEntries || journalFile.length() > maxJournalBytes) {
            compactJournalLocked()
        }
    }

    /**
     * Reads valid entries from `journal.jsonl` bounded by [maxJournalEntries] and [maxJournalBytes],
     * ignoring truncated/corrupt lines and atomically compacting on disk if caps were exceeded.
     */
    fun readJournal(): StudioJournalReadResult = synchronized(dirLock) {
        if (!journalFile.isFile) {
            dirLock.knownJournalEntryCount = 0
            return@synchronized StudioJournalReadResult(entries = emptyList(), discardedCorruptLines = 0)
        }
        val bounded = readBoundedJournalLocked()
        if (bounded.maxValidSequence > dirLock.lastJournalSequence) {
            dirLock.lastJournalSequence = bounded.maxValidSequence
        }
        dirLock.journalSequenceInitialized = true
        if (bounded.exceededCaps) {
            val _ = runCatching {
                writeCompactedJournalLocked(bounded.retainedLines)
                pruneUnreferencedJournalAssetsLocked(bounded.retainedEntries)
            }
        }
        dirLock.knownJournalEntryCount = bounded.retainedEntries.size
        StudioJournalReadResult(
            entries = bounded.retainedEntries,
            discardedCorruptLines = bounded.corruptCount,
        )
    }

    /** Clears `journal.jsonl` and staged `journal-assets/` files. */
    fun clearJournal() {
        synchronized(dirLock) {
            if (journalFile.exists()) {
                val _ = journalFile.delete()
            }
            if (journalTempFile.exists()) {
                val _ = journalTempFile.delete()
            }
            pruneUnreferencedJournalAssetsLocked(emptyList())
            dirLock.knownJournalEntryCount = 0
        }
    }

    /**
     * Atomically removes entries from `journal.jsonl` whose [StudioJournalEntry.sessionId] equals
     * [sessionId], preserving pre-session and legacy (`null` sessionId) entries while never
     * touching [projectFile]. Also prunes `journal-assets/` sidecars referenced only by removed
     * entries. Returns the number of pruned entries.
     */
    fun pruneJournalEntriesForSession(sessionId: String): Int = synchronized(dirLock) {
        if (!journalFile.isFile) {
            pruneUnreferencedJournalAssetsLocked(emptyList())
            dirLock.knownJournalEntryCount = 0
            return@synchronized 0
        }
        val bounded = readBoundedJournalLocked()
        val retainedEntries = ArrayList<StudioJournalEntry>(bounded.retainedEntries.size)
        val retainedLines = ArrayList<ByteArray>(bounded.retainedEntries.size)
        var pruned = 0
        for (idx in bounded.retainedEntries.indices) {
            val entry = bounded.retainedEntries[idx]
            if (entry.sessionId == sessionId) {
                pruned += 1
            } else {
                val _ = retainedEntries.add(entry)
                val _ = retainedLines.add(bounded.retainedLines[idx])
            }
        }
        if (pruned > 0 || bounded.exceededCaps) {
            if (retainedLines.isEmpty()) {
                val _ = journalFile.delete()
                if (journalTempFile.exists()) {
                    val _ = journalTempFile.delete()
                }
                dirLock.knownJournalEntryCount = 0
            } else {
                writeCompactedJournalLocked(retainedLines)
                dirLock.knownJournalEntryCount = retainedLines.size
            }
            pruneUnreferencedJournalAssetsLocked(retainedEntries)
        } else {
            dirLock.knownJournalEntryCount = bounded.retainedEntries.size
        }
        pruned
    }

    /** Total bytes currently stored under [projectDir] (primary `.pfs`, backups, temps, journal, and `journal-assets/`). */
    fun totalBytesOnDisk(): Long = synchronized(dirLock) {
        if (!projectDir.isDirectory) return@synchronized 0L
        val files = projectDir.listFiles() ?: return@synchronized 0L
        var total = 0L
        for (file in files) {
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        if (journalAssetsDir.isDirectory) {
            for (assetFile in journalAssetsDir.listFiles().orEmpty()) {
                if (assetFile.isFile) {
                    total += assetFile.length().coerceAtLeast(0L)
                }
            }
        }
        total
    }

    /**
     * Reclaims up to [bytesToFree] bytes under [projectDir] while **never** deleting [projectFile]:
     * 1. Removes uncommitted temp files (`.pfs.tmp`, `journal.jsonl.tmp`, and temp files under `journal-assets/`).
     * 2. Removes rolling backups (`.pfs.bak.<N>`) from oldest to newest.
     * 3. Trims oldest `journal.jsonl` entries atomically (or removes an emptied journal) and frees
     *    unreferenced `journal-assets/` sidecar files.
     */
    fun reclaimBytes(bytesToFree: Long): PurgeResult = synchronized(dirLock) {
        if (bytesToFree <= 0L || !projectDir.isDirectory) return@synchronized PurgeResult()
        var filesRemoved = 0
        var bytesFreed = 0L

        fun deleteFileAccounting(file: File) {
            if (!file.isFile) return
            val size = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                filesRemoved += 1
                bytesFreed += size
            }
        }

        // 1. Reclaim uncommitted temp files first.
        deleteFileAccounting(tempFile)
        if (bytesFreed < bytesToFree) {
            deleteFileAccounting(journalTempFile)
        }
        if (bytesFreed < bytesToFree && journalAssetsDir.isDirectory) {
            for (file in journalAssetsDir.listFiles().orEmpty()) {
                if (bytesFreed >= bytesToFree) break
                if (file.isFile && file.name.endsWith(".tmp")) {
                    deleteFileAccounting(file)
                }
            }
        }

        // 2. Reclaim rolling backups from oldest (highest index) to newest.
        if (bytesFreed < bytesToFree) {
            for (backup in listBackupFilesDescending()) {
                if (bytesFreed >= bytesToFree) break
                deleteFileAccounting(backup)
            }
        }

        // 3. Trim oldest journal entries and reclaim staged journal assets if more space is needed.
        if (bytesFreed < bytesToFree && journalFile.isFile) {
            val beforeBytes = journalFile.length().coerceAtLeast(0L)
            val remainingToFree = (bytesToFree - bytesFreed).coerceAtLeast(0L)
            val targetMaxBytes = (beforeBytes - remainingToFree).coerceAtLeast(0L)
            val survivingEntries: List<StudioJournalEntry>
            if (targetMaxBytes == 0L) {
                deleteFileAccounting(journalFile)
                dirLock.knownJournalEntryCount = 0
                survivingEntries = emptyList()
            } else {
                val bounded = readBoundedJournalLocked(
                    entryLimit = maxJournalEntries,
                    byteLimit = targetMaxBytes,
                )
                if (bounded.retainedLines.isEmpty()) {
                    deleteFileAccounting(journalFile)
                    dirLock.knownJournalEntryCount = 0
                    survivingEntries = emptyList()
                } else {
                    writeCompactedJournalLocked(bounded.retainedLines)
                    val afterBytes = journalFile.length().coerceAtLeast(0L)
                    bytesFreed += (beforeBytes - afterBytes).coerceAtLeast(0L)
                    dirLock.knownJournalEntryCount = bounded.retainedEntries.size
                    survivingEntries = bounded.retainedEntries
                }
            }
            val referenced = collectReferencedSidecarNames(survivingEntries)
            if (journalAssetsDir.isDirectory) {
                for (assetFile in journalAssetsDir.listFiles().orEmpty()) {
                    if (assetFile.isFile && assetFile.name !in referenced) {
                        deleteFileAccounting(assetFile)
                    }
                }
                cleanupEmptyJournalAssetsDirLocked()
            }
        } else if (bytesFreed < bytesToFree && journalAssetsDir.isDirectory) {
            for (assetFile in journalAssetsDir.listFiles().orEmpty()) {
                if (bytesFreed >= bytesToFree) break
                if (assetFile.isFile) {
                    deleteFileAccounting(assetFile)
                }
            }
            cleanupEmptyJournalAssetsDirLocked()
        }

        PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    /** Inspects the project directory for uncommitted autosave or undo journal artifacts. */
    fun inspectRecovery(): StudioProjectRecoveryStatus = synchronized(dirLock) {
        val journalRead = readJournal()
        val hasBackup = (1..maxBackups).any { backupFile(it).isFile }
        StudioProjectRecoveryStatus(
            hasProjectFile = projectFile.isFile,
            hasBackupFile = hasBackup,
            hasUncommittedTempFile = tempFile.isFile,
            journalEntryCount = journalRead.entries.size,
        )
    }

    /**
     * Opens the latest intact `.pfs` project package with crash recovery:
     * 1. Cleans up any leftover/truncated `.pfs.tmp` file from an interrupted write.
     * 2. Reads [projectFile], falling back to rolling backups `.bak.1`..`.bak.N` if missing or corrupt.
     * 3. Reads and returns all valid replayed entries from `journal.jsonl`.
     */
    fun openWithRecovery(
        limits: PfsReadLimits = defaultReadLimits,
        migrations: List<PfsSchemaMigration> = PrimforgeProjectCodec.DEFAULT_MIGRATIONS,
        targetSchemaVersion: Int = PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION,
    ): StudioProjectRecoveryResult = synchronized(dirLock) {
        var discardedTemp = false
        if (tempFile.exists()) {
            discardedTemp = tempFile.delete()
        }

        var loaded: PfsImportResult? = null
        var recoveredFromBackup = false

        if (projectFile.isFile) {
            loaded = tryReadProject(projectFile, limits, migrations, targetSchemaVersion)
        }
        if (loaded == null) {
            for (idx in 1..maxBackups) {
                val candidate = backupFile(idx)
                if (!candidate.isFile) continue
                val parsed = tryReadProject(candidate, limits, migrations, targetSchemaVersion)
                if (parsed != null) {
                    loaded = parsed
                    recoveredFromBackup = true
                    break
                }
            }
        }

        val journalResult = readJournal()
        StudioProjectRecoveryResult(
            project = loaded?.project,
            missingAssetIds = loaded?.missingAssetIds.orEmpty(),
            appliedMigrations = loaded?.appliedMigrations.orEmpty(),
            replayedJournalEntries = journalResult.entries,
            discardedTempFile = discardedTemp,
            recoveredFromBackup = recoveredFromBackup,
            discardedCorruptJournalLines = journalResult.discardedCorruptLines,
        )
    }

    private data class BoundedJournalScan(
        val retainedEntries: List<StudioJournalEntry>,
        val retainedLines: List<ByteArray>,
        val corruptCount: Int,
        val exceededCaps: Boolean,
        val maxValidSequence: Long,
    )

    private fun ensureJournalSequenceInitializedLocked() {
        if (dirLock.journalSequenceInitialized) return
        var maxSeq = dirLock.lastJournalSequence
        if (journalFile.isFile) {
            journalFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (rawLine in lines) {
                    val trimmed = rawLine.trim()
                    if (trimmed.isEmpty()) continue
                    val parsed = runCatching {
                        PrimforgeProjectCodec.json.decodeFromString<StudioJournalEntry>(trimmed)
                    }.getOrNull() ?: continue
                    if (parsed.sequence > maxSeq) {
                        maxSeq = parsed.sequence
                    }
                }
            }
        }
        dirLock.lastJournalSequence = maxSeq
        dirLock.journalSequenceInitialized = true
    }

    private fun compactJournalLocked() {
        if (!journalFile.isFile) {
            pruneUnreferencedJournalAssetsLocked(emptyList())
            dirLock.knownJournalEntryCount = 0
            return
        }
        val bounded = readBoundedJournalLocked()
        writeCompactedJournalLocked(bounded.retainedLines)
        pruneUnreferencedJournalAssetsLocked(bounded.retainedEntries)
        dirLock.knownJournalEntryCount = bounded.retainedEntries.size
    }

    private fun pruneUnreferencedJournalAssetsLocked(retainedEntries: List<StudioJournalEntry>) {
        if (!journalAssetsDir.isDirectory) return
        val referenced = collectReferencedSidecarNames(retainedEntries)
        for (file in journalAssetsDir.listFiles().orEmpty()) {
            if (file.isFile && file.name !in referenced) {
                val _ = file.delete()
            }
        }
        cleanupEmptyJournalAssetsDirLocked()
    }

    private fun cleanupEmptyJournalAssetsDirLocked() {
        if (journalAssetsDir.isDirectory && journalAssetsDir.listFiles().isNullOrEmpty()) {
            val _ = journalAssetsDir.delete()
        }
    }

    private fun readBoundedJournalLocked(
        entryLimit: Int = maxJournalEntries,
        byteLimit: Long = maxJournalBytes,
    ): BoundedJournalScan {
        val retained = ArrayDeque<Pair<StudioJournalEntry, ByteArray>>()
        var retainedBytes = 0L
        var corruptCount = 0
        var exceededCaps = journalFile.length() > byteLimit
        var maxValidSequence = 0L

        journalFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (rawLine in lines) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) continue
                val parsed = runCatching {
                    PrimforgeProjectCodec.json.decodeFromString<StudioJournalEntry>(trimmed)
                }.getOrNull()
                if (parsed == null) {
                    corruptCount += 1
                    continue
                }
                if (parsed.sequence > maxValidSequence) {
                    maxValidSequence = parsed.sequence
                }
                val lineBytes = (trimmed + "\n").toByteArray(Charsets.UTF_8)
                retained.addLast(parsed to lineBytes)
                retainedBytes += lineBytes.size.toLong()
                while (retained.size > entryLimit || retainedBytes > byteLimit) {
                    val dropped = retained.removeFirst()
                    retainedBytes -= dropped.second.size.toLong()
                    exceededCaps = true
                }
            }
        }
        return BoundedJournalScan(
            retainedEntries = retained.map { it.first },
            retainedLines = retained.map { it.second },
            corruptCount = corruptCount,
            exceededCaps = exceededCaps,
            maxValidSequence = maxValidSequence,
        )
    }

    private fun writeCompactedJournalLocked(lines: List<ByteArray>) {
        ensureDirectoryExists()
        FileOutputStream(journalTempFile, false).use { fos ->
            for (lineBytes in lines) {
                fos.write(lineBytes)
            }
            fos.flush()
            fos.fd.sync()
        }
        moveReplacing(journalTempFile, journalFile)
    }

    private fun countNonEmptyLinesLocked(): Int {
        var count = 0
        journalFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (rawLine in lines) {
                if (rawLine.isNotBlank()) count += 1
            }
        }
        return count
    }

    private fun tryReadProject(
        file: File,
        limits: PfsReadLimits,
        migrations: List<PfsSchemaMigration>,
        targetSchemaVersion: Int,
    ): PfsImportResult? = runCatching {
        file.inputStream().use { input ->
            PrimforgeProjectCodec.read(
                input = input,
                limits = limits,
                migrations = migrations,
                targetSchemaVersion = targetSchemaVersion,
            )
        }
    }.getOrNull()

    private fun rotateBackups() {
        pruneExcessBackups()
        val oldest = backupFile(maxBackups)
        if (oldest.exists()) {
            val _ = oldest.delete()
        }
        for (idx in (maxBackups - 1) downTo 1) {
            val src = backupFile(idx)
            if (src.isFile) {
                moveReplacing(src, backupFile(idx + 1))
            }
        }
        val firstBackup = backupFile(1)
        moveReplacing(projectFile, firstBackup)
    }

    private fun pruneExcessBackups() {
        for (backup in listBackupFilesDescending()) {
            val idx = parseBackupIndex(backup.name) ?: continue
            if (idx > maxBackups) {
                val _ = backup.delete()
            }
        }
    }

    private fun listBackupFilesDescending(): List<File> {
        val files = projectDir.listFiles() ?: return emptyList()
        return files
            .mapNotNull { file ->
                if (!file.isFile) return@mapNotNull null
                val idx = parseBackupIndex(file.name) ?: return@mapNotNull null
                idx to file
            }
            .sortedByDescending { it.first }
            .map { it.second }
    }

    private fun parseBackupIndex(fileName: String): Int? {
        val prefix = "$projectFileName.bak."
        if (!fileName.startsWith(prefix)) return null
        val suffix = fileName.removePrefix(prefix)
        val parsed = suffix.toIntOrNull() ?: return null
        return parsed.takeIf { it >= 1 }
    }

    private fun moveReplacing(source: File, target: File) {
        try {
            val _ = Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            val _ = Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private fun ensureDirectoryExists() {
        if (!projectDir.exists() && !projectDir.mkdirs() && !projectDir.isDirectory) {
            throw IllegalStateException("Unable to create StudioProjectStore directory '${projectDir.absolutePath}'")
        }
    }

    private class DirectoryLock {
        var knownJournalEntryCount: Int = UNKNOWN_JOURNAL_COUNT
        var journalSequenceInitialized: Boolean = false
        var lastJournalSequence: Long = 0L
    }

    companion object {
        const val DEFAULT_PROJECT_FILE_NAME = "project.pfs"
        const val JOURNAL_FILE_NAME = "journal.jsonl"
        const val JOURNAL_ASSETS_DIR_NAME = "journal-assets"
        const val DEFAULT_MAX_BACKUPS = 3
        const val DEFAULT_MAX_JOURNAL_ENTRIES = DeviceTierDefaults.STANDARD_BUILD_STUDIO_JOURNAL_MAX_ENTRIES
        const val DEFAULT_MAX_JOURNAL_BYTES = DeviceTierDefaults.STANDARD_BUILD_STUDIO_JOURNAL_MAX_BYTES
        const val DEFAULT_MESH_SCULPT_TYPE = 5
        private const val UNKNOWN_JOURNAL_COUNT = -1
        private val SAFE_EXT_REGEX = Regex("[^a-z0-9_-]")

        private val directoryLocksGuard = Any()
        private val directoryLocks = HashMap<File, WeakReference<DirectoryLock>>()

        private fun lockForDirectory(dir: File): DirectoryLock {
            val canonicalDir = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
            synchronized(directoryLocksGuard) {
                directoryLocks[canonicalDir]?.get()?.let { return it }
                if (directoryLocks.size >= 64) {
                    val iter = directoryLocks.entries.iterator()
                    while (iter.hasNext()) {
                        if (iter.next().value.get() == null) {
                            iter.remove()
                        }
                    }
                }
                val created = DirectoryLock()
                directoryLocks[canonicalDir] = WeakReference(created)
                return created
            }
        }

        fun forDeviceTier(
            projectDir: File,
            tierDefaults: DeviceTierDefaults,
            projectFileName: String = DEFAULT_PROJECT_FILE_NAME,
        ): StudioProjectStore = StudioProjectStore(
            projectDir = projectDir,
            projectFileName = projectFileName,
            maxBackups = tierDefaults.buildStudioMaxBackups,
            maxJournalEntries = tierDefaults.buildStudioJournalMaxEntries,
            maxJournalBytes = tierDefaults.buildStudioJournalMaxBytes,
            defaultReadLimits = tierDefaults.pfsReadLimits,
        )

        /**
         * Replays [entries] onto [project], applying prim creations/updates/deletions, staged
         * `.llmesh` sidecar bakes, mesh clears, task text asset updates (`SCRIPT` and `NOTECARD`),
         * and [PfsWorkspaceSettings] updates.
         *
         * Legacy prim-only entries (`recordKind == null`) whose decoded `sculpt` is `null` preserve
         * an existing saved `prim.sculpt` reference unless an explicit [JOURNAL_RECORD_KIND_MESH_CLEAR]
         * entry was replayed for that `localId`.
         *
         * File append order is preserved across distinct contiguous [StudioJournalEntry.sessionId]
         * runs so newer sessions always win over older sessions even on legacy journals with
         * colliding sequences. Within a single contiguous session run, entries are sorted by
         * ascending [StudioJournalEntry.sequence].
         */
        fun replayJournalEntries(
            project: PrimforgeProject?,
            entries: List<StudioJournalEntry>,
            defaultProjectName: String = LocalGridServer.REGION_NAME,
            journalAssetsDir: File? = null,
        ): StudioJournalReplayResult {
            if (entries.isEmpty()) {
                return StudioJournalReplayResult(project = project, appliedEntries = emptyList())
            }
            val primsById = LinkedHashMap<Long, LocalScenePrim>()
            project?.prims.orEmpty().forEach { prim ->
                primsById[prim.localId] = prim
            }
            val assetsById = LinkedHashMap<UUID, PfsBundledAsset>()
            project?.assets.orEmpty().forEach { (id, asset) ->
                assetsById[id] = asset
            }
            var workspaceSettings: PfsWorkspaceSettings? = project?.workspaceSettings
            val explicitlyClearedMeshIds = HashSet<Long>()
            val applied = ArrayList<StudioJournalEntry>(entries.size)

            for (entry in orderJournalEntriesForReplay(entries)) {
                when (entry.recordKind) {
                    null, JOURNAL_RECORD_KIND_PRIM -> {
                        val isLegacy = entry.recordKind == null
                        val afterTrimmed = entry.afterJson.trim()
                        if (afterTrimmed.isNotEmpty()) {
                            val decoded = PrimforgeProjectCodec.decodePrimJson(afterTrimmed) ?: continue
                            val existing = primsById[decoded.localId]
                            val resolved = if (
                                isLegacy &&
                                decoded.sculpt == null &&
                                existing?.sculpt != null &&
                                decoded.localId !in explicitlyClearedMeshIds
                            ) {
                                decoded.copy(sculpt = existing.sculpt)
                            } else {
                                decoded
                            }
                            primsById[resolved.localId] = resolved
                            if (resolved.sculpt != null) {
                                val _ = explicitlyClearedMeshIds.remove(resolved.localId)
                            }
                            val _ = applied.add(entry)
                        } else if (entry.editKind.equals(JOURNAL_EDIT_KIND_DELETE, ignoreCase = true) || entry.beforeJson.isNotBlank()) {
                            val removed = primsById.remove(entry.localId)
                            val _ = explicitlyClearedMeshIds.remove(entry.localId)
                            if (removed != null || entry.editKind.equals(JOURNAL_EDIT_KIND_DELETE, ignoreCase = true)) {
                                val _ = applied.add(entry)
                            }
                        }
                    }

                    JOURNAL_RECORD_KIND_MESH_BAKE -> {
                        val assetUuid = entry.assetId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                        val sidecarBytes = resolveSidecarFile(journalAssetsDir, entry.sidecarFileName)
                            ?.takeIf { it.isFile }
                            ?.let { file -> runCatching { file.readBytes() }.getOrNull() }
                        val resolvedAsset = if (sidecarBytes != null) {
                            PfsBundledAsset(
                                id = assetUuid,
                                extension = entry.assetExtension?.takeIf { it.isNotBlank() } ?: PfsAssetKind.MESH.defaultExtension,
                                bytes = sidecarBytes,
                                kind = PfsAssetKind.MESH,
                            )
                        } else {
                            assetsById[assetUuid]
                        } ?: continue
                        assetsById[assetUuid] = resolvedAsset
                        val sculptType = entry.sculptType ?: DEFAULT_MESH_SCULPT_TYPE
                        primsById[entry.localId]?.let { existing ->
                            primsById[entry.localId] = existing.copy(
                                sculpt = SculptInfo(assetId = assetUuid, type = sculptType),
                            )
                        }
                        val _ = explicitlyClearedMeshIds.remove(entry.localId)
                        val _ = applied.add(entry)
                    }

                    JOURNAL_RECORD_KIND_MESH_CLEAR -> {
                        val _ = explicitlyClearedMeshIds.add(entry.localId)
                        primsById[entry.localId]?.let { existing ->
                            primsById[entry.localId] = existing.copy(sculpt = null)
                        }
                        val _ = applied.add(entry)
                    }

                    JOURNAL_RECORD_KIND_TASK_TEXT_ASSET -> {
                        val assetUuid = entry.assetId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                        val afterTrimmed = entry.afterJson.trim()
                        if (entry.editKind.equals(JOURNAL_EDIT_KIND_DELETE, ignoreCase = true) || afterTrimmed.isEmpty()) {
                            val removed = assetsById.remove(assetUuid)
                            if (removed != null || entry.editKind.equals(JOURNAL_EDIT_KIND_DELETE, ignoreCase = true)) {
                                val _ = applied.add(entry)
                            }
                        } else {
                            val text = PrimforgeProjectCodec.decodeTaskTextJson(afterTrimmed) ?: continue
                            val kind = when (entry.assetKind) {
                                PfsAssetKind.SCRIPT.name -> PfsAssetKind.SCRIPT
                                PfsAssetKind.NOTECARD.name -> PfsAssetKind.NOTECARD
                                else -> PfsAssetKind.NOTECARD
                            }
                            val ext = entry.assetExtension?.takeIf { it.isNotBlank() } ?: kind.defaultExtension
                            assetsById[assetUuid] = PfsBundledAsset(
                                id = assetUuid,
                                extension = ext,
                                bytes = text.toByteArray(Charsets.UTF_8),
                                kind = kind,
                            )
                            val _ = applied.add(entry)
                        }
                    }

                    JOURNAL_RECORD_KIND_WORKSPACE_SETTINGS -> {
                        val decoded = PrimforgeProjectCodec.decodeWorkspaceSettingsJson(entry.afterJson) ?: continue
                        workspaceSettings = decoded
                        val _ = applied.add(entry)
                    }
                }
            }
            if (applied.isEmpty()) {
                return StudioJournalReplayResult(project = project, appliedEntries = emptyList())
            }
            val base = project ?: PrimforgeProject(
                manifest = PfsManifest(projectName = defaultProjectName),
                regionName = defaultProjectName,
                prims = emptyList(),
            )
            return StudioJournalReplayResult(
                project = base.copy(
                    prims = primsById.values.toList(),
                    assets = assetsById,
                    workspaceSettings = workspaceSettings,
                ),
                appliedEntries = applied,
            )
        }

        private fun collectReferencedSidecarNames(entries: List<StudioJournalEntry>): Set<String> {
            val out = HashSet<String>()
            for (entry in entries) {
                val name = entry.sidecarFileName?.takeIf { isSafeSidecarFileName(it) } ?: continue
                val _ = out.add(name)
            }
            return out
        }

        private fun isSafeSidecarFileName(fileName: String): Boolean = fileName.isNotBlank() &&
            '/' !in fileName &&
            '\\' !in fileName &&
            ".." !in fileName &&
            !fileName.startsWith(".")

        private fun resolveSidecarFile(journalAssetsDir: File?, sidecarFileName: String?): File? {
            if (journalAssetsDir == null || sidecarFileName == null) return null
            if (!isSafeSidecarFileName(sidecarFileName)) return null
            return File(journalAssetsDir, sidecarFileName)
        }

        private fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xFF
                val _ = sb.append(HEX_CHARS[v ushr 4])
                val _ = sb.append(HEX_CHARS[v and 0x0F])
            }
            return sb.toString()
        }

        private val HEX_CHARS = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'a', 'b', 'c', 'd', 'e', 'f',
        )

        private fun orderJournalEntriesForReplay(
            entries: List<StudioJournalEntry>,
        ): List<StudioJournalEntry> {
            if (entries.size <= 1) return entries
            val ordered = ArrayList<StudioJournalEntry>(entries.size)
            var runStart = 0
            while (runStart < entries.size) {
                val runSessionId = entries[runStart].sessionId
                var runEnd = runStart + 1
                while (runEnd < entries.size && entries[runEnd].sessionId == runSessionId) {
                    runEnd += 1
                }
                val run = entries.subList(runStart, runEnd)
                if (run.size == 1) {
                    val _ = ordered.add(run[0])
                } else {
                    val _ = ordered.addAll(run.sortedBy { it.sequence })
                }
                runStart = runEnd
            }
            return ordered
        }

        const val JOURNAL_EDIT_KIND_CREATE = "CREATE"
        const val JOURNAL_EDIT_KIND_UPDATE = "UPDATE"
        const val JOURNAL_EDIT_KIND_DELETE = "DELETE"

        const val JOURNAL_RECORD_KIND_PRIM = "PRIM"
        const val JOURNAL_RECORD_KIND_MESH_BAKE = "MESH_BAKE"
        const val JOURNAL_RECORD_KIND_MESH_CLEAR = "MESH_CLEAR"
        const val JOURNAL_RECORD_KIND_TASK_TEXT_ASSET = "TASK_TEXT_ASSET"
        const val JOURNAL_RECORD_KIND_WORKSPACE_SETTINGS = "WORKSPACE_SETTINGS"
    }
}
