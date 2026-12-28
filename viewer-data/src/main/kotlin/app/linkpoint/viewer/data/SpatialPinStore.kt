package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/**
 * Dependency-free pipe-delimited codec for persisting [SpatialPin] lists in
 * `<rootDir>/<sanitizedAccountScope>/pins.tsv`.
 */
object SpatialPinCodec {
    private const val HEADER_V1 = "v1"

    private fun esc(s: String): String = s.replace("\\", "\\\\")
        .replace("|", "\\p")
        .replace("\r", "")
        .replace("\n", "\\n")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    'n' -> sb.append('\n')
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

    fun encode(pins: List<SpatialPin>): String {
        val sb = StringBuilder(pins.size * 140 + 8)
        sb.append(HEADER_V1).append('\n')
        for (pin in pins) {
            val clean = pin.sanitized()
            if (clean.id.mostSignificantBits == 0L && clean.id.leastSignificantBits == 0L) continue
            sb.append(clean.id).append('|')
                .append(esc(clean.gridScope)).append('|')
                .append(esc(clean.regionName)).append('|')
                .append(clean.x).append('|')
                .append(clean.y).append('|')
                .append(clean.z).append('|')
                .append(esc(clean.title)).append('|')
                .append(esc(clean.note)).append('|')
                .append(clean.category.wireKey).append('|')
                .append(clean.color.wireKey).append('|')
                .append(clean.createdAtEpochMs).append('|')
                .append(clean.updatedAtEpochMs).append('|')
                .append(clean.linkedSnapshotId?.toString().orEmpty())
                .append('\n')
        }
        return sb.toString()
    }

    fun decode(raw: String?): List<SpatialPin> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<SpatialPin>()
        val seen = HashSet<UUID>()
        for (line in raw.lineSequence()) {
            if (line.isBlank() || line == HEADER_V1) continue
            val parts = line.split('|')
            if (parts.size < 13) continue
            val id = runCatching { UUID.fromString(parts[0].trim()) }.getOrNull()
                ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
                ?: continue
            if (!seen.add(id)) continue
            val gridScope = unesc(parts[1]).trim()
            val regionName = unesc(parts[2]).trim()
            if (regionName.isEmpty()) continue
            val x = parts[3].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: continue
            val y = parts[4].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: continue
            val z = parts[5].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: continue
            val title = unesc(parts[6]).trim()
            val note = unesc(parts[7])
            val category = SpatialPinCategory.fromWireKey(parts[8])
            val color = SpatialPinColor.fromWireKey(parts[9])
            val createdAt = parts[10].trim().toLongOrNull() ?: 0L
            val updatedAt = parts[11].trim().toLongOrNull() ?: createdAt
            val linkedSnapshotId = parts[12].trim().takeIf { it.isNotEmpty() }?.let { token ->
                runCatching { UUID.fromString(token) }.getOrNull()
                    ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            }
            out += SpatialPin(
                id = id,
                gridScope = gridScope,
                regionName = regionName,
                x = x,
                y = y,
                z = z,
                title = title,
                note = note,
                category = category,
                color = color,
                createdAtEpochMs = createdAt,
                updatedAtEpochMs = updatedAt,
                linkedSnapshotId = linkedSnapshotId,
            ).sanitized()
        }
        return out
    }
}

/**
 * Per-account persistent local store for 3D spatial pins and region field notes.
 *
 * Disk layout (matching [SnapshotJournalStore]):
 * - `<rootDir>/<sanitizedAccountScope>/pins.tsv`
 *
 * Every read, write, and cleanup operation is scoped by a canonical account key produced via
 * [Prefs.canonicalAccountScope], guaranteeing strict multi-account and multi-grid isolation.
 */
class SpatialPinStore(
    private val rootDir: File,
    maxPinsPerAccount: Int = DEFAULT_MAX_PINS_PER_ACCOUNT,
    override val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) : GovernedDiskStore {
    private val lock = Any()
    private val _revision = MutableStateFlow(0L)

    /** Monotonically incremented whenever any account pin list changes on disk. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    private var effectiveMaxPinsPerAccount: Int = maxPinsPerAccount.coerceAtLeast(1)

    val maxPinsPerAccount: Int get() = effectiveMaxPinsPerAccount

    fun accountDirectory(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    fun indexFile(accountScope: String): File = File(accountDirectory(accountScope), INDEX_FILE_NAME)

    /** Inserts or updates [pin] under [accountScope], clamping coordinates and enforcing per-account cap. */
    fun upsertPin(
        accountScope: String,
        pin: SpatialPin,
    ): SpatialPin {
        val scope = sanitizeScope(accountScope)
        val clean = pin.sanitized()
        synchronized(lock) {
            val accDir = File(rootDir, scope)
            val existing = readPinsLocked(accDir)
            val merged = (listOf(clean) + existing.filterNot { it.id == clean.id })
                .sortedByDescending { it.updatedAtEpochMs }
            val cap = effectiveMaxPinsPerAccount
            val kept = if (merged.size > cap) merged.take(cap) else merged
            if (writePinsLocked(accDir, kept)) {
                val _ = enforceGlobalByteCapLocked(protectedAccountScope = accountScope)
                _revision.value += 1L
            }
        }
        return clean
    }

    /**
     * Imports a validated list of [SharedSpatialPinEntry] items (from a Linkpoint pin SLURL) into
     * [accountScope] under [gridScope], returning the newly persisted pins.
     */
    fun importPins(
        accountScope: String,
        entries: List<SharedSpatialPinEntry>,
        gridScope: String,
        nowMs: Long = System.currentTimeMillis(),
    ): List<SpatialPin> {
        if (entries.isEmpty()) return emptyList()
        val scope = sanitizeScope(accountScope)
        val imported = entries.mapIndexed { index, entry ->
            entry.toSpatialPin(
                gridScope = gridScope,
                nowMs = nowMs + index,
            )
        }
        return synchronized(lock) {
            val accDir = File(rootDir, scope)
            val existing = readPinsLocked(accDir)
            val merged = (imported + existing)
                .sortedByDescending { it.updatedAtEpochMs }
            val cap = effectiveMaxPinsPerAccount
            val kept = if (merged.size > cap) merged.take(cap) else merged
            val keptIds = kept.mapTo(HashSet()) { it.id }
            val persisted = imported.filter { it.id in keptIds }
            if (persisted.isEmpty() || !writePinsLocked(accDir, kept)) {
                emptyList()
            } else {
                val _ = enforceGlobalByteCapLocked(protectedAccountScope = accountScope)
                _revision.value += 1L
                persisted
            }
        }
    }

    /** Loads all persisted spatial pins for [accountScope], sorted newest-updated first. */
    fun loadPins(accountScope: String): List<SpatialPin> {
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            readPinsLocked(File(rootDir, scope)).sortedByDescending { it.updatedAtEpochMs }
        }
    }

    /** Loads region pins for [accountScope], optionally enforcing the canonical [gridScope]. */
    fun loadPinsForRegion(
        accountScope: String,
        regionName: String,
        gridScope: String? = null,
    ): List<SpatialPin> {
        val target = regionName.trim()
        if (target.isEmpty()) return emptyList()
        return loadPins(accountScope).filter {
            it.regionName.equals(target, ignoreCase = true) &&
                (gridScope == null || it.gridScope == gridScope)
        }
    }

    /** Returns `true` if [accountScope] has at least one saved spatial pin. */
    fun hasAnyPins(accountScope: String): Boolean {
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            readPinsLocked(File(rootDir, scope)).isNotEmpty()
        }
    }

    /** Removes a single spatial pin by [pinId] for [accountScope]. */
    fun deletePin(
        accountScope: String,
        pinId: UUID,
    ): Boolean {
        val scope = sanitizeScope(accountScope)
        val removed = synchronized(lock) {
            val accDir = File(rootDir, scope)
            val existing = readPinsLocked(accDir)
            val filtered = existing.filterNot { it.id == pinId }
            val didRemove = filtered.size != existing.size
            if (!didRemove) {
                false
            } else if (filtered.isEmpty()) {
                val deleted = File(accDir, INDEX_FILE_NAME).delete()
                if (deleted) pruneEmptyAccountDirLocked(accDir)
                deleted
            } else {
                writePinsLocked(accDir, filtered)
            }
        }
        if (removed) {
            _revision.value += 1L
        }
        return removed
    }

    /** Deletes all persisted pins for [accountScope]. */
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

    /** Deletes all pin directories belonging to accounts on [gridScope]. */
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

    /** Total bytes currently occupied by persisted spatial pin files across all accounts. */
    override fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Per-grid bytes currently occupied by persisted spatial pin files grouped by canonical grid key. */
    override fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir, targetFileName = INDEX_FILE_NAME)
    }

    /**
     * Reclaims at least [bytesToFree] bytes of persisted spatial pins, evicting oldest inactive
     * account directories first before trimming oldest pins from [protectedAccountScope] when
     * additional space is still required. Updates [revision] inside the store lock.
     */
    override fun reclaimBytes(
        bytesToFree: Long,
        protectedAccountScope: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            val result = reclaimBytesLocked(bytesToFree, protectedAccountScope)
            if (result.bytesFreed > 0L) {
                _revision.value += 1L
            }
            result
        }
    }

    private fun totalBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            val file = File(child, INDEX_FILE_NAME)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    private fun enforceGlobalByteCapLocked(protectedAccountScope: String): PurgeResult = AccountGridStorageHelper.enforceGlobalByteCap(
        maxTotalBytes = maxTotalBytes,
        currentBytesProvider = ::totalBytesOnDiskLocked,
        reclaim = { overflow -> reclaimBytesLocked(overflow, protectedAccountScope) },
    )

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedAccountScope: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val protectedDir = protectedAccountScope?.trim()?.takeIf { it.isNotEmpty() }?.let(::accountDirectory)
        val inactiveResult = AccountGridStorageHelper.reclaimAccountDirs(
            rootDir = rootDir,
            bytesToFree = bytesToFree,
            protectedDir = protectedDir,
        )
        var filesRemoved = inactiveResult.filesRemoved
        var bytesFreed = inactiveResult.bytesFreed
        val remainingNeeded = bytesToFree - bytesFreed
        if (remainingNeeded > 0L && protectedDir != null) {
            val activeResult = trimAccountDirLocked(protectedDir, remainingNeeded)
            filesRemoved += activeResult.filesRemoved
            bytesFreed += activeResult.bytesFreed
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun trimAccountDirLocked(
        accountDir: File,
        bytesToFree: Long,
    ): PurgeResult {
        val target = File(accountDir, INDEX_FILE_NAME)
        if (!target.isFile || bytesToFree <= 0L) return PurgeResult()
        val beforeBytes = target.length().coerceAtLeast(0L)
        val remaining = readPinsLocked(accountDir)
            .sortedWith(
                compareBy<SpatialPin> { it.updatedAtEpochMs }
                    .thenBy { it.createdAtEpochMs }
                    .thenBy { it.id.toString() },
            )
            .toMutableList()
        if (remaining.isEmpty()) {
            val deleted = runCatching { target.delete() }.getOrDefault(false)
            if (deleted) {
                pruneEmptyAccountDirLocked(accountDir)
                return PurgeResult(filesRemoved = 1, bytesFreed = beforeBytes)
            }
            return PurgeResult()
        }
        var currentBytes = beforeBytes
        while (remaining.isNotEmpty() && (beforeBytes - currentBytes) < bytesToFree) {
            val _ = remaining.removeAt(0)
            if (remaining.isEmpty()) {
                val _ = runCatching { target.delete() }
                pruneEmptyAccountDirLocked(accountDir)
                currentBytes = if (target.isFile) target.length().coerceAtLeast(0L) else 0L
                break
            } else {
                val _ = writePinsLocked(accountDir, remaining.sortedByDescending { it.updatedAtEpochMs })
                currentBytes = if (target.isFile) target.length().coerceAtLeast(0L) else 0L
            }
        }
        val freed = (beforeBytes - currentBytes).coerceAtLeast(0L)
        return PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
    }

    private fun readPinsLocked(accountDir: File): List<SpatialPin> {
        val file = File(accountDir, INDEX_FILE_NAME)
        if (!file.isFile) return emptyList()
        val raw = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        return SpatialPinCodec.decode(raw)
    }

    private fun writePinsLocked(accountDir: File, pins: List<SpatialPin>): Boolean {
        val _ = accountDir.mkdirs()
        val target = File(accountDir, INDEX_FILE_NAME)
        val encoded = SpatialPinCodec.encode(pins).toByteArray(Charsets.UTF_8)
        return writeAtomically(target, encoded)
    }

    private fun writeAtomically(target: File, bytes: ByteArray): Boolean {
        val parent = target.parentFile ?: return false
        val _ = parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        return runCatching {
            tmp.writeBytes(bytes)
            // Do not truncate the original index if same-directory replacement fails.
            val replaced = tmp.renameTo(target)
            if (!replaced) {
                val _ = tmp.delete()
            }
            replaced
        }.getOrElse {
            val _ = runCatching { tmp.delete() }
            false
        }
    }

    private fun pruneEmptyAccountDirLocked(accountDir: File) {
        if (accountDir.isDirectory && accountDir.listFiles()?.isEmpty() == true) {
            val _ = accountDir.delete()
        }
    }

    companion object {
        const val INDEX_FILE_NAME = "pins.tsv"
        const val DEFAULT_MAX_PINS_PER_ACCOUNT = 500
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 4L * 1024L * 1024L

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope.ifBlank { "default" })
    }
}
