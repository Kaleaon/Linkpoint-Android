package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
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
) {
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
            writePinsLocked(accDir, kept)
        }
        _revision.value += 1L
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
        synchronized(lock) {
            val accDir = File(rootDir, scope)
            val existing = readPinsLocked(accDir)
            val merged = (imported + existing)
                .sortedByDescending { it.updatedAtEpochMs }
            val cap = effectiveMaxPinsPerAccount
            val kept = if (merged.size > cap) merged.take(cap) else merged
            writePinsLocked(accDir, kept)
        }
        _revision.value += 1L
        return imported
    }

    /** Loads all persisted spatial pins for [accountScope], sorted newest-updated first. */
    fun loadPins(accountScope: String): List<SpatialPin> {
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            readPinsLocked(File(rootDir, scope)).sortedByDescending { it.updatedAtEpochMs }
        }
    }

    /** Loads all persisted spatial pins matching [regionName] (case-insensitive) for [accountScope]. */
    fun loadPinsForRegion(
        accountScope: String,
        regionName: String,
    ): List<SpatialPin> {
        val target = regionName.trim()
        if (target.isEmpty()) return emptyList()
        return loadPins(accountScope).filter { it.regionName.equals(target, ignoreCase = true) }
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
            if (didRemove) {
                if (filtered.isEmpty()) {
                    val _ = File(accDir, INDEX_FILE_NAME).delete()
                    pruneEmptyAccountDirLocked(accDir)
                } else {
                    writePinsLocked(accDir, filtered)
                }
            }
            didRemove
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
            val dir = File(rootDir, scope)
            if (dir.exists()) dir.deleteRecursively() else false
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
            if (!rootDir.isDirectory) return@synchronized 0
            val safeGrid = sanitizeScope(gridScope)
            val canonicalGrid = GridCacheKey.sanitize(gridScope)
            val prefix = "${safeGrid}_"
            var count = 0
            rootDir.listFiles()?.forEach { child ->
                if (!child.isDirectory) return@forEach
                val parsedCanonical = ChatLogStore.parseCanonicalAccountScope(child.name)
                val matches = if (parsedCanonical != null) {
                    parsedCanonical.first == canonicalGrid
                } else {
                    child.name == safeGrid ||
                        child.name.startsWith(prefix) ||
                        GridCacheKey.sanitize(child.name) == canonicalGrid
                }
                if (matches && child.deleteRecursively()) {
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

    /** Per-grid bytes currently occupied by persisted spatial pin files grouped by canonical grid key. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized emptyMap()
        val byGrid = LinkedHashMap<String, Long>()
        rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val file = File(dir, INDEX_FILE_NAME)
            val bytes = if (file.isFile) file.length().coerceAtLeast(0L) else 0L
            if (bytes > 0L) {
                val gridKey = ChatLogStore.parseCanonicalAccountScope(dir.name)?.first
                    ?: GridCacheKey.sanitize(dir.name)
                byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + bytes
            }
        }
        byGrid
    }

    private fun readPinsLocked(accountDir: File): List<SpatialPin> {
        val file = File(accountDir, INDEX_FILE_NAME)
        if (!file.isFile) return emptyList()
        val raw = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        return SpatialPinCodec.decode(raw)
    }

    private fun writePinsLocked(accountDir: File, pins: List<SpatialPin>) {
        val _ = accountDir.mkdirs()
        val target = File(accountDir, INDEX_FILE_NAME)
        val encoded = SpatialPinCodec.encode(pins).toByteArray(Charsets.UTF_8)
        val _ = writeAtomically(target, encoded)
    }

    private fun writeAtomically(target: File, bytes: ByteArray): Boolean {
        val parent = target.parentFile ?: return false
        val _ = parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        return runCatching {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                val _ = tmp.delete()
            }
            true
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

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope.ifBlank { "default" })
    }
}
