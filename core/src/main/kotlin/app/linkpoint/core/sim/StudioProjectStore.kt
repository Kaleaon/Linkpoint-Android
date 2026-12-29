package app.linkpoint.core.sim

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.PurgeResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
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

        if (clearJournal && journalFile.exists()) {
            if (clearJournalThroughSequence == null) {
                val _ = journalFile.delete()
                dirLock.knownJournalEntryCount = 0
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
            }
        }
        exportResult
    }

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
            }
        }
        dirLock.knownJournalEntryCount = bounded.retainedEntries.size
        StudioJournalReadResult(
            entries = bounded.retainedEntries,
            discardedCorruptLines = bounded.corruptCount,
        )
    }

    /** Clears `journal.jsonl` (for example after an explicit save or user-dismissed recovery). */
    fun clearJournal() {
        synchronized(dirLock) {
            if (journalFile.exists()) {
                val _ = journalFile.delete()
            }
            if (journalTempFile.exists()) {
                val _ = journalTempFile.delete()
            }
            dirLock.knownJournalEntryCount = 0
        }
    }

    /**
     * Atomically removes entries from `journal.jsonl` whose [StudioJournalEntry.sessionId] equals
     * [sessionId], preserving pre-session and legacy (`null` sessionId) entries while never
     * touching [projectFile]. Returns the number of pruned entries.
     */
    fun pruneJournalEntriesForSession(sessionId: String): Int = synchronized(dirLock) {
        if (!journalFile.isFile) {
            dirLock.knownJournalEntryCount = 0
            return@synchronized 0
        }
        val bounded = readBoundedJournalLocked()
        val retained = ArrayList<ByteArray>(bounded.retainedEntries.size)
        var pruned = 0
        for (idx in bounded.retainedEntries.indices) {
            if (bounded.retainedEntries[idx].sessionId == sessionId) {
                pruned += 1
            } else {
                val _ = retained.add(bounded.retainedLines[idx])
            }
        }
        if (pruned > 0 || bounded.exceededCaps) {
            if (retained.isEmpty()) {
                val _ = journalFile.delete()
                if (journalTempFile.exists()) {
                    val _ = journalTempFile.delete()
                }
                dirLock.knownJournalEntryCount = 0
            } else {
                writeCompactedJournalLocked(retained)
                dirLock.knownJournalEntryCount = retained.size
            }
        } else {
            dirLock.knownJournalEntryCount = bounded.retainedEntries.size
        }
        pruned
    }

    /** Total bytes currently stored under [projectDir] (primary `.pfs`, backups, temps, journal). */
    fun totalBytesOnDisk(): Long = synchronized(dirLock) {
        if (!projectDir.isDirectory) return@synchronized 0L
        val files = projectDir.listFiles() ?: return@synchronized 0L
        var total = 0L
        for (file in files) {
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    /**
     * Reclaims up to [bytesToFree] bytes under [projectDir] while **never** deleting [projectFile]:
     * 1. Removes uncommitted temp files (`.pfs.tmp`, `journal.jsonl.tmp`).
     * 2. Removes rolling backups (`.pfs.bak.<N>`) from oldest to newest.
     * 3. Trims oldest `journal.jsonl` entries atomically (or removes an emptied journal).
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

        // 2. Reclaim rolling backups from oldest (highest index) to newest.
        if (bytesFreed < bytesToFree) {
            for (backup in listBackupFilesDescending()) {
                if (bytesFreed >= bytesToFree) break
                deleteFileAccounting(backup)
            }
        }

        // 3. Trim oldest journal entries if more space is still needed.
        if (bytesFreed < bytesToFree && journalFile.isFile) {
            val beforeBytes = journalFile.length().coerceAtLeast(0L)
            val remainingToFree = (bytesToFree - bytesFreed).coerceAtLeast(0L)
            val targetMaxBytes = (beforeBytes - remainingToFree).coerceAtLeast(0L)
            if (targetMaxBytes == 0L) {
                deleteFileAccounting(journalFile)
                dirLock.knownJournalEntryCount = 0
            } else {
                val bounded = readBoundedJournalLocked(
                    entryLimit = maxJournalEntries,
                    byteLimit = targetMaxBytes,
                )
                if (bounded.retainedLines.isEmpty()) {
                    deleteFileAccounting(journalFile)
                    dirLock.knownJournalEntryCount = 0
                } else {
                    writeCompactedJournalLocked(bounded.retainedLines)
                    val afterBytes = journalFile.length().coerceAtLeast(0L)
                    bytesFreed += (beforeBytes - afterBytes).coerceAtLeast(0L)
                    dirLock.knownJournalEntryCount = bounded.retainedEntries.size
                }
            }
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
            dirLock.knownJournalEntryCount = 0
            return
        }
        val bounded = readBoundedJournalLocked()
        writeCompactedJournalLocked(bounded.retainedLines)
        dirLock.knownJournalEntryCount = bounded.retainedEntries.size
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
        const val DEFAULT_MAX_BACKUPS = 3
        const val DEFAULT_MAX_JOURNAL_ENTRIES = DeviceTierDefaults.STANDARD_BUILD_STUDIO_JOURNAL_MAX_ENTRIES
        const val DEFAULT_MAX_JOURNAL_BYTES = DeviceTierDefaults.STANDARD_BUILD_STUDIO_JOURNAL_MAX_BYTES
        private const val UNKNOWN_JOURNAL_COUNT = -1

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
         * Replays [entries] onto [project], applying prim creations/updates and deletions encoded
         * via [PrimforgeProjectCodec.encodePrimJson].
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
        ): StudioJournalReplayResult {
            if (entries.isEmpty()) {
                return StudioJournalReplayResult(project = project, appliedEntries = emptyList())
            }
            val primsById = LinkedHashMap<Long, LocalScenePrim>()
            project?.prims.orEmpty().forEach { prim ->
                primsById[prim.localId] = prim
            }
            val applied = ArrayList<StudioJournalEntry>(entries.size)
            for (entry in orderJournalEntriesForReplay(entries)) {
                val afterTrimmed = entry.afterJson.trim()
                if (afterTrimmed.isNotEmpty()) {
                    val decoded = PrimforgeProjectCodec.decodePrimJson(afterTrimmed) ?: continue
                    primsById[decoded.localId] = decoded
                    val _ = applied.add(entry)
                } else if (entry.editKind.equals(JOURNAL_EDIT_KIND_DELETE, ignoreCase = true) || entry.beforeJson.isNotBlank()) {
                    val removed = primsById.remove(entry.localId)
                    if (removed != null || entry.editKind.equals(JOURNAL_EDIT_KIND_DELETE, ignoreCase = true)) {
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
                project = base.copy(prims = primsById.values.toList()),
                appliedEntries = applied,
            )
        }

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
    }
}
