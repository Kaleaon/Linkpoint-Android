package app.linkpoint.core.sim

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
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
 * - Rolling backup rotation (`.pfs.bak.1` .. `.pfs.bak.<maxBackups>`).
 * - Companion JSON Lines undo journal (`journal.jsonl`) with crash-tolerant replay.
 */
class StudioProjectStore(
    val projectDir: File,
    val projectFileName: String = DEFAULT_PROJECT_FILE_NAME,
    val maxBackups: Int = DEFAULT_MAX_BACKUPS,
) {
    init {
        require(projectFileName.isNotBlank() && '/' !in projectFileName && '\\' !in projectFileName) {
            "projectFileName must be a plain file name, got '$projectFileName'"
        }
        require(maxBackups >= 0) { "maxBackups must be >= 0, got $maxBackups" }
    }

    val projectFile: File = File(projectDir, projectFileName)
    val tempFile: File = File(projectDir, "$projectFileName.tmp")
    val journalFile: File = File(projectDir, JOURNAL_FILE_NAME)

    fun backupFile(index: Int): File {
        require(index >= 1) { "Backup index must be >= 1, got $index" }
        return File(projectDir, "$projectFileName.bak.$index")
    }

    /**
     * Atomically writes [project] to [projectFile] via a sibling `.pfs.tmp` file, rotating
     * existing backups up to [maxBackups]. Optionally clears `journal.jsonl` once the snapshot
     * is safely committed on disk.
     */
    @Synchronized
    fun saveAtomic(
        project: PrimforgeProject,
        clearJournal: Boolean = true,
    ): PfsExportResult {
        ensureDirectoryExists()
        val exportResult = FileOutputStream(tempFile).use { fos ->
            val res = PrimforgeProjectCodec.write(project, fos)
            fos.flush()
            fos.fd.sync()
            res
        }

        if (projectFile.isFile && maxBackups > 0) {
            rotateBackups()
        }

        moveReplacing(tempFile, projectFile)

        if (clearJournal && journalFile.exists()) {
            val _ = journalFile.delete()
        }
        return exportResult
    }

    /** Appends a single JSON Line entry to `journal.jsonl` and flushes it to disk. */
    @Synchronized
    fun appendJournalEntry(entry: StudioJournalEntry) {
        ensureDirectoryExists()
        val line = PrimforgeProjectCodec.json.encodeToString(entry) + "\n"
        FileOutputStream(journalFile, true).use { fos ->
            fos.write(line.toByteArray(Charsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
    }

    /** Reads all valid entries from `journal.jsonl`, ignoring any truncated/corrupt lines. */
    @Synchronized
    fun readJournal(): StudioJournalReadResult {
        if (!journalFile.isFile) {
            return StudioJournalReadResult(entries = emptyList(), discardedCorruptLines = 0)
        }
        val entries = ArrayList<StudioJournalEntry>()
        var corruptCount = 0
        journalFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (rawLine in lines) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) continue
                val parsed = runCatching {
                    PrimforgeProjectCodec.json.decodeFromString<StudioJournalEntry>(trimmed)
                }.getOrNull()
                if (parsed != null) {
                    entries += parsed
                } else {
                    corruptCount++
                }
            }
        }
        return StudioJournalReadResult(entries = entries, discardedCorruptLines = corruptCount)
    }

    /** Clears `journal.jsonl` (for example after an explicit save or user-dismissed recovery). */
    @Synchronized
    fun clearJournal() {
        if (journalFile.exists()) {
            val _ = journalFile.delete()
        }
    }

    /** Inspects the project directory for uncommitted autosave or undo journal artifacts. */
    @Synchronized
    fun inspectRecovery(): StudioProjectRecoveryStatus {
        val journalRead = readJournal()
        val hasBackup = (1..maxBackups).any { backupFile(it).isFile }
        return StudioProjectRecoveryStatus(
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
    @Synchronized
    fun openWithRecovery(
        limits: PfsReadLimits = PfsReadLimits(),
        migrations: List<PfsSchemaMigration> = PrimforgeProjectCodec.DEFAULT_MIGRATIONS,
        targetSchemaVersion: Int = PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION,
    ): StudioProjectRecoveryResult {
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
        return StudioProjectRecoveryResult(
            project = loaded?.project,
            missingAssetIds = loaded?.missingAssetIds.orEmpty(),
            appliedMigrations = loaded?.appliedMigrations.orEmpty(),
            replayedJournalEntries = journalResult.entries,
            discardedTempFile = discardedTemp,
            recoveredFromBackup = recoveredFromBackup,
            discardedCorruptJournalLines = journalResult.discardedCorruptLines,
        )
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
        val _ = Files.copy(projectFile.toPath(), firstBackup.toPath(), StandardCopyOption.REPLACE_EXISTING)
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

    companion object {
        const val DEFAULT_PROJECT_FILE_NAME = "project.pfs"
        const val JOURNAL_FILE_NAME = "journal.jsonl"
        const val DEFAULT_MAX_BACKUPS = 3
    }
}
