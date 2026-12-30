package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.HypergridPassportEntry
import app.linkpoint.core.model.HypergridPassportReducer
import app.linkpoint.core.model.HypergridPassportSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Per-account persistent local store for OpenSim Hypergrid Passport stamps.
 *
 * Uses canonical `<filesDir>/hypergrid_passport/<gridCacheKey>/<accountHash>/passport.json`
 * layout (or SHA-256 hashed fallback directories for non-canonical scopes) so raw resident names
 * never reach disk. Caps stored destinations at [HypergridPassportReducer.MAX_ENTRIES] (200)
 * using LRU unpinned eviction.
 */
open class HypergridPassportStore(
    private val storageDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    open fun load(accountScope: String): HypergridPassportSnapshot = synchronized(lock) {
        val file = fileForAccount(accountScope) ?: return HypergridPassportSnapshot()
        if (!file.isFile) return HypergridPassportSnapshot()
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return HypergridPassportSnapshot()
        decode(raw) ?: HypergridPassportSnapshot()
    }

    open fun save(accountScope: String, snapshot: HypergridPassportSnapshot) {
        synchronized(lock) {
            val file = fileForAccount(accountScope) ?: return
            val normalized = HypergridPassportSnapshot(
                entries = HypergridPassportReducer.normalizeEntries(snapshot.entries),
            )
            if (normalized.entries.isEmpty()) {
                if (file.exists()) {
                    val _ = file.delete()
                    AccountGridStorageHelper.pruneEmptyParents(storageDir, file.parentFile)
                }
                return
            }
            val parentDir = file.parentFile ?: return
            if (!parentDir.isDirectory && !parentDir.mkdirs()) return
            val tmp = File(parentDir, "${file.name}$TMP_SUFFIX")
            val encoded = encode(normalized)
            val wrote = runCatching {
                tmp.writeText(encoded, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(encoded, Charsets.UTF_8)
                    val _ = tmp.delete()
                }
                true
            }.getOrElse {
                val _ = tmp.delete()
                false
            }
            if (wrote) {
                val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                    rootDir = storageDir,
                    maxTotalBytes = effectiveMaxTotalBytes,
                    protectedDir = parentDir,
                    allowProtectedEviction = false,
                )
            }
        }
    }

    /** Deletes persisted Hypergrid passport data for [accountScope], pruning empty parent directories. */
    open fun clearAccount(accountScope: String) {
        val file = fileForAccount(accountScope) ?: return
        synchronized(lock) {
            val accountDir = file.parentFile
            if (accountDir != null && accountDir != storageDir && accountDir.exists()) {
                val _ = AccountGridStorageHelper.clearAccountDir(storageDir, accountDir, pruneEmptyParents = true)
            } else if (file.exists()) {
                val _ = file.delete()
            }
        }
    }

    /**
     * Deletes all persisted Hypergrid passports stored under `<storageDir>/<safeGrid>/`.
     * Rejects blank grid keys so [GridCacheKey.DEFAULT] is never accidentally purged.
     */
    open fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(storageDir, gridCacheKey, rejectBlank = true)
        }
    }

    /** Per-grid passport bytes across canonical `<storageDir>/<gridCacheKey>/<accountHash>/passport.json` files. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(
            rootDir = storageDir,
            targetFileName = PASSPORT_FILENAME,
        )
    }

    /** Total bytes occupied by non-canonical fallback directories and stray files under [storageDir]. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        AccountGridStorageHelper.sharedLegacyBytesOnDisk(storageDir)
    }

    /** Total bytes occupied by all persisted Hypergrid passport files across canonical and fallback locations. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDisk().values.sum() + sharedLegacyBytesOnDisk()
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes by evicting oldest
     * inactive account passport files first and protecting [activeAccountScope] until inactive
     * scopes are exhausted.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = storageDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let(::dirForAccount),
                allowProtectedFallback = true,
            )
        }
    }

    internal fun dirForAccount(accountScope: String): File? {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return null
        val canonical = ChatLogStore.parseCanonicalAccountScope(normalized)
        return if (canonical != null) {
            File(File(storageDir, canonical.first), canonical.second)
        } else {
            File(storageDir, accountDirName(normalized))
        }
    }

    internal fun fileForAccount(accountScope: String): File? = dirForAccount(accountScope)?.let { File(it, PASSPORT_FILENAME) }

    @Serializable
    private data class EntryDto(
        val id: String = "",
        val gridHost: String,
        val regionName: String,
        val x: Int = 128,
        val y: Int = 128,
        val z: Int = 25,
        val visitCount: Int = 1,
        val firstVisitedAtMs: Long = 0L,
        val lastVisitedAtMs: Long = 0L,
        val pinned: Boolean = false,
    )

    @Serializable
    private data class SnapshotDto(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val entries: List<EntryDto> = emptyList(),
    )

    companion object {
        private const val DIRECTORY_NAME = "hypergrid_passport"
        const val PASSPORT_FILENAME = "passport.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L
        private const val TMP_SUFFIX = ".tmp"
        const val CURRENT_SCHEMA_VERSION: Int = 1

        internal fun accountDirName(accountScope: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(accountScope.trim().lowercase(Locale.US).toByteArray(Charsets.UTF_8))
            return digest.toHexString(0, 16)
        }

        /** Returns true if [accountScope] belongs to [gridCacheKey]. */
        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            if (accountScope.isBlank() || gridCacheKey.isBlank()) return false
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            val canonical = ChatLogStore.parseCanonicalAccountScope(accountScope)
            if (canonical != null) {
                return canonical.first == safeGrid
            }
            val trimmed = accountScope.trim()
            return trimmed.startsWith("${safeGrid}_", ignoreCase = true) ||
                trimmed.startsWith("$safeGrid:", ignoreCase = true)
        }

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
            prettyPrint = true
        }

        fun encode(snapshot: HypergridPassportSnapshot): String {
            val normalized = HypergridPassportReducer.normalizeEntries(snapshot.entries)
            val dto = SnapshotDto(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                entries = normalized.map { entry ->
                    EntryDto(
                        id = entry.id,
                        gridHost = entry.gridHost,
                        regionName = entry.regionName,
                        x = entry.x,
                        y = entry.y,
                        z = entry.z,
                        visitCount = entry.visitCount,
                        firstVisitedAtMs = entry.firstVisitedAtMs,
                        lastVisitedAtMs = entry.lastVisitedAtMs,
                        pinned = entry.pinned,
                    )
                },
            )
            return json.encodeToString(SnapshotDto.serializer(), dto)
        }

        fun decode(raw: String): HypergridPassportSnapshot? {
            val dto = runCatching { json.decodeFromString(SnapshotDto.serializer(), raw) }.getOrNull()
                ?: return null
            if (dto.schemaVersion != CURRENT_SCHEMA_VERSION) return null
            val entries = dto.entries.map { item ->
                HypergridPassportEntry(
                    id = item.id.ifBlank { HypergridPassportReducer.canonicalEntryId(item.gridHost, item.regionName) },
                    gridHost = item.gridHost,
                    regionName = item.regionName,
                    x = item.x,
                    y = item.y,
                    z = item.z,
                    visitCount = item.visitCount,
                    firstVisitedAtMs = item.firstVisitedAtMs,
                    lastVisitedAtMs = item.lastVisitedAtMs,
                    pinned = item.pinned,
                )
            }
            return HypergridPassportSnapshot(
                entries = HypergridPassportReducer.normalizeEntries(entries),
            )
        }
    }
}
