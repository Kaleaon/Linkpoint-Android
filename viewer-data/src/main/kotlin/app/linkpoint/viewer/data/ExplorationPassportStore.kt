package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Persisted local Exploration Passport record for a visited Second Life / OpenSimulator region. */
data class VisitedRegionRecord(
    val gridX: Int,
    val gridY: Int,
    val regionName: String,
    val firstVisitedEpochMs: Long,
    val lastVisitedEpochMs: Long,
    val visitCount: Int,
) {
    val gridKey: Pair<Int, Int> get() = gridX to gridY

    val regionHandle: Long get() = MapTiles.regionHandle(gridX, gridY)
}

/**
 * Dependency-free pipe-delimited codec for persisting [VisitedRegionRecord] lists in
 * `<rootDir>/<accountScope>/visited_regions.tsv`.
 */
object ExplorationPassportCodec {
    private const val HEADER_V1 = "v1"

    private fun esc(s: String): String = s.replace("\\", "\\\\")
        .replace("|", "\\p")
        .replace("\r", "")
        .replace("\n", "")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    fun encode(records: List<VisitedRegionRecord>): String {
        val sb = StringBuilder(records.size * 64 + 8)
        sb.append(HEADER_V1).append('\n')
        for (r in records) {
            sb.append(r.gridX).append('|')
                .append(r.gridY).append('|')
                .append(esc(r.regionName)).append('|')
                .append(r.firstVisitedEpochMs).append('|')
                .append(r.lastVisitedEpochMs).append('|')
                .append(r.visitCount.coerceAtLeast(1))
                .append('\n')
        }
        return sb.toString()
    }

    fun decode(raw: String?): List<VisitedRegionRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = LinkedHashMap<Pair<Int, Int>, VisitedRegionRecord>()
        for (line in raw.lineSequence()) {
            if (line.isBlank() || line == HEADER_V1) continue
            val parts = line.split('|')
            if (parts.size < 6) continue
            val gridX = parts[0].trim().toIntOrNull() ?: continue
            val gridY = parts[1].trim().toIntOrNull() ?: continue
            if (gridX < 0 || gridY < 0) continue
            val regionName = unesc(parts[2]).trim()
            if (regionName.isEmpty()) continue
            val firstVisited = parts[3].trim().toLongOrNull() ?: 0L
            val lastVisited = parts[4].trim().toLongOrNull() ?: firstVisited
            val visitCount = (parts[5].trim().toIntOrNull() ?: 1).coerceAtLeast(1)
            val key = gridX to gridY
            val existing = out[key]
            out[key] = if (existing == null) {
                VisitedRegionRecord(
                    gridX = gridX,
                    gridY = gridY,
                    regionName = regionName,
                    firstVisitedEpochMs = firstVisited,
                    lastVisitedEpochMs = maxOf(firstVisited, lastVisited),
                    visitCount = visitCount,
                )
            } else {
                existing.copy(
                    regionName = if (lastVisited >= existing.lastVisitedEpochMs) regionName else existing.regionName,
                    firstVisitedEpochMs = minOf(existing.firstVisitedEpochMs, firstVisited),
                    lastVisitedEpochMs = maxOf(existing.lastVisitedEpochMs, lastVisited),
                    visitCount = existing.visitCount + visitCount,
                )
            }
        }
        return out.values.toList()
    }
}

/**
 * Per-account local Exploration Passport store recording visited regions on disk.
 *
 * Disk layout: `<rootDir>/<sanitizedAccountScope>/visited_regions.tsv`.
 * Mirrors [SnapshotJournalStore] account-scope isolation and atomic writes.
 */
class ExplorationPassportStore(
    private val rootDir: File,
    maxEntriesPerAccount: Int = DEFAULT_MAX_ENTRIES_PER_ACCOUNT,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val lock = Any()
    private val _revision = MutableStateFlow(0L)

    /** Monotonically incremented whenever any account exploration passport changes on disk. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    private var effectiveMaxEntriesPerAccount: Int = maxEntriesPerAccount.coerceAtLeast(1)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxEntriesPerAccount: Int get() = effectiveMaxEntriesPerAccount
    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    /**
     * Updates the per-account entry cap and global byte cap in place, immediately enforcing the
     * global byte cap across persisted account directories.
     */
    fun updateLimits(
        maxEntriesPerAccount: Int = effectiveMaxEntriesPerAccount,
        maxTotalBytes: Long = effectiveMaxTotalBytes,
    ) {
        val reclaimed = synchronized(lock) {
            effectiveMaxEntriesPerAccount = maxEntriesPerAccount.coerceAtLeast(1)
            effectiveMaxTotalBytes = maxTotalBytes.coerceAtLeast(0L)
            AccountGridStorageHelper.enforceGlobalByteCap(
                rootDir = rootDir,
                maxTotalBytes = effectiveMaxTotalBytes,
                allowProtectedEviction = true,
                includeRootLevelFiles = true,
            )
        }
        if (reclaimed.filesRemoved > 0) {
            _revision.value += 1L
        }
    }

    fun accountDirectory(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    fun indexFile(accountScope: String): File = File(accountDirectory(accountScope), INDEX_FILE_NAME)

    /**
     * Records a visit to `(gridX, gridY)` named [regionName] under [accountScope].
     * Increments [VisitedRegionRecord.visitCount] and updates [VisitedRegionRecord.lastVisitedEpochMs]
     * while preserving [VisitedRegionRecord.firstVisitedEpochMs].
     */
    fun recordVisit(
        accountScope: String,
        gridX: Int,
        gridY: Int,
        regionName: String,
        visitedAtEpochMs: Long = System.currentTimeMillis(),
    ): VisitedRegionRecord {
        require(gridX >= 0 && gridY >= 0) { "Grid coordinates must be non-negative" }
        val cleanName = regionName.trim().ifEmpty { "$gridX, $gridY" }
        val scope = sanitizeScope(accountScope)
        val record = synchronized(lock) {
            val accDir = File(rootDir, scope)
            val _ = accDir.mkdirs()
            val existing = readRecordsLocked(accDir).associateByTo(LinkedHashMap()) { it.gridKey }
            val key = gridX to gridY
            val prev = existing[key]
            val updated = if (prev == null) {
                VisitedRegionRecord(
                    gridX = gridX,
                    gridY = gridY,
                    regionName = cleanName,
                    firstVisitedEpochMs = visitedAtEpochMs,
                    lastVisitedEpochMs = visitedAtEpochMs,
                    visitCount = 1,
                )
            } else {
                prev.copy(
                    regionName = cleanName,
                    firstVisitedEpochMs = minOf(prev.firstVisitedEpochMs, visitedAtEpochMs),
                    lastVisitedEpochMs = maxOf(prev.lastVisitedEpochMs, visitedAtEpochMs),
                    visitCount = prev.visitCount + 1,
                )
            }
            existing[key] = updated
            val sorted = existing.values
                .sortedByDescending { it.lastVisitedEpochMs }
                .take(effectiveMaxEntriesPerAccount)
            writeRecordsLocked(accDir, sorted)
            val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                rootDir = rootDir,
                maxTotalBytes = effectiveMaxTotalBytes,
                protectedDir = accDir,
                allowProtectedEviction = false,
                includeRootLevelFiles = true,
            )
            updated
        }
        _revision.value += 1L
        return record
    }

    /** Loads all visited regions for [accountScope], sorted most-recently visited first. */
    fun loadVisitedRegions(accountScope: String): List<VisitedRegionRecord> {
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            readRecordsLocked(File(rootDir, scope))
                .sortedByDescending { it.lastVisitedEpochMs }
        }
    }

    /** Loads visited regions keyed by `(gridX, gridY)` for O(1) map heatmap lookups. */
    fun loadVisitedMap(accountScope: String): Map<Pair<Int, Int>, VisitedRegionRecord> = loadVisitedRegions(accountScope).associateBy { it.gridKey }

    /** Deletes all exploration history for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        val scope = sanitizeScope(accountScope)
        val deleted = synchronized(lock) {
            AccountGridStorageHelper.clearAccountDir(rootDir, File(rootDir, scope))
        }
        if (deleted) {
            _revision.value += 1L
        }
        return deleted
    }

    /** Deletes all exploration history directories belonging to accounts on [gridScope]. */
    fun clearGrid(gridScope: String): Int {
        if (gridScope.isBlank()) return 0
        val deleted = synchronized(lock) {
            AccountGridStorageHelper.clearFlatGridDirs(
                rootDir = rootDir,
                gridKey = gridScope,
                rejectBlank = true,
                sanitizeScope = ::sanitizeScope,
            )
        }
        if (deleted > 0) {
            _revision.value += 1L
        }
        return deleted
    }

    /** Deletes all exploration history directories across all grids under [rootDir]. */
    fun clearAllGrids(): Int {
        val deleted = synchronized(lock) {
            if (!rootDir.isDirectory) return@synchronized 0
            var count = 0
            rootDir.listFiles()?.forEach { child ->
                if (child.isDirectory && child.deleteRecursively()) {
                    count++
                }
            }
            count
        }
        if (deleted > 0) {
            _revision.value += 1L
        }
        return deleted
    }

    /** Per-grid bytes currently occupied by canonical visited-region files grouped by canonical grid key. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir) { dir ->
            if (ChatLogStore.parseCanonicalAccountScope(dir.name) == null) {
                0L
            } else {
                val file = File(dir, INDEX_FILE_NAME)
                if (file.isFile) file.length().coerceAtLeast(0L) else 0L
            }
        }
    }

    /** Total bytes currently occupied by non-canonical legacy visited-region directories under [rootDir]. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized 0L
        var total = 0L
        rootDir.listFiles()?.forEach { child ->
            if (!child.isDirectory) return@forEach
            if (ChatLogStore.parseCanonicalAccountScope(child.name) != null) return@forEach
            val file = File(child, INDEX_FILE_NAME)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    /** Total bytes currently occupied by all persisted visited-region files across canonical and legacy scopes. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDisk().values.sum() + sharedLegacyBytesOnDisk()
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes by evicting oldest
     * inactive account exploration histories first and protecting [activeAccountScope] until
     * inactive scopes are exhausted.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val result = synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = rootDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let(::accountDirectory),
                allowProtectedFallback = true,
            )
        }
        if (result.filesRemoved > 0) {
            _revision.value += 1L
        }
        return result
    }

    private fun readRecordsLocked(accountDir: File): List<VisitedRegionRecord> {
        val file = File(accountDir, INDEX_FILE_NAME)
        if (!file.isFile) return emptyList()
        val raw = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        return ExplorationPassportCodec.decode(raw)
    }

    private fun writeRecordsLocked(accountDir: File, records: List<VisitedRegionRecord>) {
        val _ = accountDir.mkdirs()
        val target = File(accountDir, INDEX_FILE_NAME)
        val encoded = ExplorationPassportCodec.encode(records).toByteArray(Charsets.UTF_8)
        val _ = AccountGridStorageHelper.writeAtomically(target, encoded, fallbackToDirectWrite = true)
    }

    private fun sanitizeScope(raw: String): String = ChatLogStore.sanitizeKey(raw)

    companion object {
        const val DIRECTORY_NAME = "exploration_passport"
        const val INDEX_FILE_NAME = "visited_regions.tsv"
        const val DEFAULT_MAX_ENTRIES_PER_ACCOUNT = 2_000
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L

        fun matchesGrid(accountScope: String, gridKey: String): Boolean {
            if (accountScope.isBlank() || gridKey.isBlank()) return false
            return AccountGridStorageHelper.matchesGridDirName(
                dirName = ChatLogStore.sanitizeKey(accountScope),
                gridKey = gridKey,
                sanitizeScope = ChatLogStore::sanitizeKey,
            )
        }
    }
}
