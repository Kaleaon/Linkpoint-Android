package app.linkpoint.viewer.data

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Read-only folder metadata persisted in [OfflineInventorySnapshot]. */
@Serializable
data class OfflineInventoryFolder(
    val id: String,
    val parentId: String? = null,
    val name: String,
    val typeDefault: Int = -1,
)

/** Read-only inventory item metadata persisted in [OfflineInventorySnapshot]. */
@Serializable
data class OfflineInventoryItem(
    val id: String,
    val parentId: String,
    val name: String,
    val assetType: Int,
    val invType: Int = 0,
    val description: String = "",
    val assetId: String? = null,
    val creationDate: Int = 0,
)

/** Per-account read-only snapshot of loaded [InventoryState] folders and items. */
@Serializable
data class OfflineInventorySnapshot(
    val version: Int = OfflineInventorySnapshotStore.SCHEMA_VERSION,
    val savedAtMs: Long,
    val rootId: String? = null,
    val folders: List<OfflineInventoryFolder> = emptyList(),
    val items: List<OfflineInventoryItem> = emptyList(),
    val truncated: Boolean = false,
)

/** Metadata record for a notecard whose raw asset bytes were cached in `assetDiskCache`. */
@Serializable
data class CachedNotecardIndexEntry(
    val itemId: String? = null,
    val assetId: String,
    val title: String,
    val folderPath: String = "",
    val lastReadAtMs: Long,
)

@Serializable
internal data class CachedNotecardIndex(
    val version: Int = OfflineInventorySnapshotStore.SCHEMA_VERSION,
    val updatedAtMs: Long,
    val entries: List<CachedNotecardIndexEntry> = emptyList(),
)

/**
 * Grid- and account-scoped atomic disk store for read-only offline inventory snapshots and the
 * per-account cached notecard metadata index.
 *
 * Canonical account scopes (`<gridCacheKey>_<64-hex-sha256>`) live under
 * `<rootDir>/<gridCacheKey>/<accountHash>/`, matching [NotecardDraftStore] and [ChatLogStore].
 * Non-canonical keys fall back to `<rootDir>/<sha256-prefix>/` so no raw account name ever
 * reaches the filesystem. All writes go to a sibling `.tmp` file before atomic rename, and
 * loads fail closed on missing, unreadable, corrupt, or version-mismatched files.
 */
class OfflineInventorySnapshotStore(
    private val rootDir: File,
    maxBytesPerAccount: Long = DeviceTierDefaults.DEFAULT_INVENTORY_SNAPSHOT_MAX_BYTES_PER_ACCOUNT,
    maxTotalBytes: Long = DeviceTierDefaults.DEFAULT_INVENTORY_SNAPSHOT_MAX_TOTAL_BYTES,
    maxItemsPerAccount: Int = DeviceTierDefaults.DEFAULT_INVENTORY_SNAPSHOT_MAX_ITEMS_PER_ACCOUNT,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()

    @Volatile
    private var effectiveMaxBytesPerAccount: Long = maxBytesPerAccount.coerceAtLeast(MIN_ACCOUNT_BYTES)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    @Volatile
    private var effectiveMaxItemsPerAccount: Int = maxItemsPerAccount.coerceAtLeast(1)

    private val _revision = MutableStateFlow(0L)

    /** Monotonic revision incremented on every snapshot/index write or deletion. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    internal val maxBytesPerAccount: Long get() = effectiveMaxBytesPerAccount
    internal val maxTotalBytes: Long get() = effectiveMaxTotalBytes
    internal val maxItemsPerAccount: Int get() = effectiveMaxItemsPerAccount

    fun updateLimits(
        maxBytesPerAccount: Long,
        maxTotalBytes: Long,
        maxItemsPerAccount: Int,
    ) {
        val clampedPerAccount = maxBytesPerAccount.coerceAtLeast(MIN_ACCOUNT_BYTES)
        val clampedTotal = maxTotalBytes.coerceAtLeast(0L)
        val clampedItems = maxItemsPerAccount.coerceAtLeast(1)
        synchronized(lock) {
            effectiveMaxBytesPerAccount = clampedPerAccount
            effectiveMaxTotalBytes = clampedTotal
            effectiveMaxItemsPerAccount = clampedItems
            val _ = enforceGlobalQuotaLocked(protectedDir = null)
        }
    }

    /** True when either an inventory snapshot or a cached notecard index exists for [accountScope]. */
    fun hasOfflineData(accountScope: String): Boolean {
        val dir = resolveAccountDir(accountScope) ?: return false
        return synchronized(lock) {
            File(dir, SNAPSHOT_FILE_NAME).isFile || File(dir, NOTECARDS_FILE_NAME).isFile
        }
    }

    /**
     * Atomically persist a read-only snapshot of [state] for [accountScope].
     * Ignores empty [InventoryState] instances so disconnecting with an unloaded inventory never
     * overwrites a previously saved snapshot.
     */
    fun saveSnapshot(
        accountScope: String,
        state: InventoryState,
        savedAtMs: Long = clockMs(),
    ): Boolean {
        if (state.folders.isEmpty() && state.items.isEmpty()) return false
        val dir = resolveAccountDir(accountScope) ?: return false
        val itemCap = effectiveMaxItemsPerAccount

        val folders = ArrayList<OfflineInventoryFolder>(state.folders.size)
        for (folder in state.folders.values) {
            folders += OfflineInventoryFolder(
                id = folder.id.toString(),
                parentId = folder.parentId?.toString(),
                name = folder.name,
                typeDefault = folder.typeDefault,
            )
        }

        val items = ArrayList<OfflineInventoryItem>()
        var truncated = false
        outer@ for (folderItems in state.items.values) {
            for (item in folderItems) {
                if (items.size >= itemCap) {
                    truncated = true
                    break@outer
                }
                items += OfflineInventoryItem(
                    id = item.id.toString(),
                    parentId = item.parentId.toString(),
                    name = item.name,
                    assetType = item.assetType,
                    invType = item.invType,
                    description = item.description.take(MAX_DESCRIPTION_CHARS),
                    assetId = item.assetId?.toString(),
                    creationDate = item.creationDate,
                )
            }
        }

        val snapshot = OfflineInventorySnapshot(
            version = SCHEMA_VERSION,
            savedAtMs = savedAtMs,
            rootId = state.rootId?.toString(),
            folders = folders,
            items = items,
            truncated = truncated,
        )
        return saveSnapshotModel(dir, snapshot)
    }

    /** Load the persisted inventory snapshot for [accountScope], or `null` if absent or corrupt. */
    fun loadSnapshot(accountScope: String): OfflineInventorySnapshot? {
        val dir = resolveAccountDir(accountScope) ?: return null
        return synchronized(lock) {
            val file = File(dir, SNAPSHOT_FILE_NAME)
            if (!file.isFile) return null
            val parsed = runCatching {
                json.decodeFromString(OfflineInventorySnapshot.serializer(), file.readText(Charsets.UTF_8))
            }.getOrNull() ?: return null
            if (parsed.version != SCHEMA_VERSION) return null
            parsed
        }
    }

    /**
     * Upsert a cached notecard metadata entry for [accountScope]. Deduplicates by `assetId`
     * (preserving the most recent `lastReadAtMs` and non-blank metadata), replaces any stale
     * entry sharing the same non-null `itemId` under a different `assetId`, and enforces bounded
     * per-account and total disk quotas.
     */
    fun recordCachedNotecard(
        accountScope: String,
        entry: CachedNotecardIndexEntry,
    ): Boolean {
        val cleanAssetId = entry.assetId.trim()
        if (cleanAssetId.isEmpty()) return false
        val dir = resolveAccountDir(accountScope) ?: return false
        val saved = synchronized(lock) {
            val existing = loadNotecardsLocked(dir)
            val normalizedEntry = entry.copy(
                itemId = entry.itemId?.trim()?.takeIf { it.isNotEmpty() },
                assetId = cleanAssetId,
                title = entry.title.trim().ifEmpty { DEFAULT_NOTECARD_TITLE }.take(MAX_TITLE_CHARS),
                folderPath = entry.folderPath.trim().take(MAX_PATH_CHARS),
            )
            val normalizedItemId = normalizedEntry.itemId
            val merged = LinkedHashMap<String, CachedNotecardIndexEntry>(existing.size + 1)
            for (item in existing) {
                val existingItemId = item.itemId?.trim()?.takeIf { it.isNotEmpty() }
                if (normalizedItemId != null && existingItemId == normalizedItemId && item.assetId != cleanAssetId) {
                    continue
                }
                merged[item.assetId] = item
            }
            val prior = merged[cleanAssetId]
            merged[cleanAssetId] = if (prior != null) {
                normalizedEntry.copy(
                    itemId = normalizedEntry.itemId ?: prior.itemId,
                    folderPath = normalizedEntry.folderPath.ifBlank { prior.folderPath },
                    lastReadAtMs = maxOf(normalizedEntry.lastReadAtMs, prior.lastReadAtMs),
                )
            } else {
                normalizedEntry
            }
            val ordered = merged.values
                .sortedByDescending { it.lastReadAtMs }
                .take(MAX_CACHED_NOTECARDS_PER_ACCOUNT)
            val payload = CachedNotecardIndex(
                version = SCHEMA_VERSION,
                updatedAtMs = maxOf(clockMs(), normalizedEntry.lastReadAtMs),
                entries = ordered,
            )
            val encoded = runCatching {
                json.encodeToString(CachedNotecardIndex.serializer(), payload)
            }.getOrNull() ?: return false
            val bytes = encoded.toByteArray(Charsets.UTF_8)
            if (bytes.size.toLong() > effectiveMaxBytesPerAccount) return false
            val wrote = writeAtomicallyLocked(File(dir, NOTECARDS_FILE_NAME), bytes)
            if (wrote) {
                val _ = enforceGlobalQuotaLocked(protectedDir = dir)
            }
            wrote
        }
        if (saved) {
            _revision.update { it + 1L }
        }
        return saved
    }

    /** Load all indexed cached notecards for [accountScope], newest first; empty if absent/corrupt. */
    fun loadCachedNotecards(accountScope: String): List<CachedNotecardIndexEntry> {
        val dir = resolveAccountDir(accountScope) ?: return emptyList()
        return synchronized(lock) {
            loadNotecardsLocked(dir)
        }
    }

    /** Delete the inventory snapshot and cached notecard index for [accountScope]. */
    fun clearAccount(accountScope: String) {
        val dir = resolveAccountDir(accountScope) ?: return
        val changed = synchronized(lock) {
            if (!dir.exists()) {
                false
            } else {
                val deleted = runCatching { dir.deleteRecursively() }.getOrDefault(false)
                pruneEmptyParents(dir.parentFile)
                deleted
            }
        }
        if (changed) {
            _revision.update { it + 1L }
        }
    }

    /** Delete all snapshots and notecard indexes stored under `<rootDir>/<safeGrid>/`. */
    fun clearGrid(gridCacheKey: String) {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val changed = synchronized(lock) {
            val gridDir = File(rootDir, safeGrid)
            if (gridDir.exists()) {
                val deleted = runCatching { gridDir.deleteRecursively() }.getOrDefault(false)
                deleted
            } else {
                false
            }
        }
        if (changed) {
            _revision.update { it + 1L }
        }
    }

    /** Delete all snapshots and notecard indexes across every grid and account. */
    fun clearAllGrids() {
        val changed = synchronized(lock) {
            val children = rootDir.listFiles().orEmpty()
            var anyDeleted = false
            for (child in children) {
                if (runCatching { child.deleteRecursively() }.getOrDefault(false)) {
                    anyDeleted = true
                }
            }
            anyDeleted
        }
        if (changed) {
            _revision.update { it + 1L }
        }
    }

    /** Total bytes used by canonical grid-partitioned snapshots, keyed by [GridCacheKey]. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        if (!rootDir.isDirectory) return emptyMap()
        val totals = LinkedHashMap<String, Long>()
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            if (isCanonicalGridDir(child)) {
                val bytes = directoryBytesLocked(child)
                if (bytes > 0L) {
                    totals[child.name] = bytes
                }
            }
        }
        totals
    }

    /** Total bytes used by non-canonical (legacy/fallback) account directories. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (child.isDirectory && !isCanonicalGridDir(child)) {
                total += directoryBytesLocked(child)
            } else if (child.isFile) {
                total += child.length().coerceAtLeast(0L)
            }
        }
        total
    }

    /** Evicts oldest-modified account snapshot directories until at least [bytesToFree] bytes are reclaimed. */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val result = synchronized(lock) {
            reclaimBytesLocked(bytesToFree = bytesToFree, protectedDir = null)
        }
        if (result.filesRemoved > 0) {
            _revision.update { it + 1L }
        }
        return result
    }

    private fun saveSnapshotModel(
        dir: File,
        initial: OfflineInventorySnapshot,
    ): Boolean {
        val saved = synchronized(lock) {
            var candidate = initial
            var bytes = encodeSnapshotBytes(candidate) ?: return false
            val maxBytes = effectiveMaxBytesPerAccount
            while (bytes.size.toLong() > maxBytes && candidate.items.isNotEmpty()) {
                val nextCount = (candidate.items.size * 3) / 4
                candidate = candidate.copy(
                    items = candidate.items.take(nextCount),
                    truncated = true,
                )
                bytes = encodeSnapshotBytes(candidate) ?: return false
            }
            if (bytes.size.toLong() > maxBytes) return false
            val wrote = writeAtomicallyLocked(File(dir, SNAPSHOT_FILE_NAME), bytes)
            if (wrote) {
                val _ = enforceGlobalQuotaLocked(protectedDir = dir)
            }
            wrote
        }
        if (saved) {
            _revision.update { it + 1L }
        }
        return saved
    }

    private fun encodeSnapshotBytes(snapshot: OfflineInventorySnapshot): ByteArray? = runCatching {
        json.encodeToString(OfflineInventorySnapshot.serializer(), snapshot).toByteArray(Charsets.UTF_8)
    }.getOrNull()

    private fun loadNotecardsLocked(dir: File): List<CachedNotecardIndexEntry> {
        val file = File(dir, NOTECARDS_FILE_NAME)
        if (!file.isFile) return emptyList()
        val parsed = runCatching {
            json.decodeFromString(CachedNotecardIndex.serializer(), file.readText(Charsets.UTF_8))
        }.getOrNull() ?: return emptyList()
        if (parsed.version != SCHEMA_VERSION) return emptyList()
        return parsed.entries
    }

    private fun writeAtomicallyLocked(
        target: File,
        bytes: ByteArray,
    ): Boolean = runCatching {
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val tmp = File(parent, target.name + TMP_SUFFIX)
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            val _ = target.delete()
            if (!tmp.renameTo(target)) {
                val _ = tmp.delete()
                return false
            }
        }
        true
    }.getOrDefault(false)

    private fun enforceGlobalQuotaLocked(protectedDir: File?): PurgeResult {
        val totalLimit = effectiveMaxTotalBytes
        val allDirs = collectAccountDirsLocked()
        val totalBytes = allDirs.sumOf { it.bytes }
        if (totalBytes <= totalLimit) return PurgeResult()
        return reclaimBytesLocked(
            bytesToFree = totalBytes - totalLimit,
            protectedDir = protectedDir,
        )
    }

    private data class AccountDirStats(
        val dir: File,
        val bytes: Long,
        val lastModifiedMs: Long,
        val fileCount: Int,
    )

    private fun collectAccountDirsLocked(): List<AccountDirStats> {
        if (!rootDir.isDirectory) return emptyList()
        val out = ArrayList<AccountDirStats>()
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            if (isCanonicalGridDir(child)) {
                for (accountDir in child.listFiles().orEmpty()) {
                    if (!accountDir.isDirectory) continue
                    statsForAccountDirLocked(accountDir)?.let { out += it }
                }
            } else {
                statsForAccountDirLocked(child)?.let { out += it }
            }
        }
        return out
    }

    private fun statsForAccountDirLocked(dir: File): AccountDirStats? {
        val files = dir.listFiles().orEmpty().filter { it.isFile }
        if (files.isEmpty()) return null
        var bytes = 0L
        var latestMod = 0L
        for (file in files) {
            bytes += file.length().coerceAtLeast(0L)
            latestMod = maxOf(latestMod, file.lastModified())
        }
        return AccountDirStats(
            dir = dir,
            bytes = bytes,
            lastModifiedMs = latestMod,
            fileCount = files.size,
        )
    }

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedDir: File?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val protectedPath = protectedDir?.canonicalPath
        val victims = collectAccountDirsLocked()
            .filter { protectedPath == null || it.dir.canonicalPath != protectedPath }
            .sortedBy { it.lastModifiedMs }

        var freedBytes = 0L
        var deletedFiles = 0
        for (victim in victims) {
            if (freedBytes >= bytesToFree) break
            if (runCatching { victim.dir.deleteRecursively() }.getOrDefault(false)) {
                freedBytes += victim.bytes
                deletedFiles += victim.fileCount
                pruneEmptyParents(victim.dir.parentFile)
            }
        }
        return PurgeResult(filesRemoved = deletedFiles, bytesFreed = freedBytes)
    }

    private fun directoryBytesLocked(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length().coerceAtLeast(0L)
        var total = 0L
        for (child in dir.listFiles().orEmpty()) {
            total += directoryBytesLocked(child)
        }
        return total
    }

    private fun isCanonicalGridDir(dir: File): Boolean {
        val children = dir.listFiles().orEmpty()
        return children.any { it.isDirectory }
    }

    private fun resolveAccountDir(accountScope: String): File? {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return null
        val canonical = ChatLogStore.parseCanonicalAccountScope(normalized)
        return if (canonical != null) {
            File(File(rootDir, canonical.first), canonical.second)
        } else {
            File(rootDir, fallbackAccountDirName(normalized))
        }
    }

    private fun pruneEmptyParents(dir: File?) {
        var current = dir
        val rootCanonical = runCatching { rootDir.canonicalFile }.getOrNull() ?: return
        while (current != null) {
            val currentCanonical = runCatching { current.canonicalFile }.getOrNull() ?: break
            if (currentCanonical == rootCanonical) break
            if (!currentCanonical.isDirectory || !currentCanonical.list().isNullOrEmpty()) break
            if (!currentCanonical.delete()) break
            current = currentCanonical.parentFile
        }
    }

    companion object {
        const val DIRECTORY_NAME: String = "inventory_snapshots"
        const val SCHEMA_VERSION: Int = 1
        const val MAX_CACHED_NOTECARDS_PER_ACCOUNT: Int = 500
        private const val SNAPSHOT_FILE_NAME = "snapshot.json"
        private const val NOTECARDS_FILE_NAME = "notecards.json"
        private const val TMP_SUFFIX = ".tmp"
        private const val MIN_ACCOUNT_BYTES: Long = 64L * 1024L
        private const val MAX_DESCRIPTION_CHARS: Int = 256
        private const val MAX_TITLE_CHARS: Int = 256
        private const val MAX_PATH_CHARS: Int = 512
        private const val DEFAULT_NOTECARD_TITLE: String = "Notecard"

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        internal fun fallbackAccountDirName(accountScope: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(accountScope.toByteArray(Charsets.UTF_8))
            val hex = StringBuilder(32)
            for (i in 0 until 16) {
                val value = digest[i].toInt() and 0xFF
                if (value < 16) hex.append('0')
                hex.append(value.toString(16))
            }
            return hex.toString()
        }

        /** Builds a readable `Folder / Subfolder` path for [folderId] from [InventoryState]. */
        fun resolveFolderPath(state: InventoryState, folderId: UUID?): String {
            if (folderId == null) return ""
            val segments = ArrayList<String>()
            val visited = HashSet<UUID>(8)
            var currentId: UUID? = folderId
            while (currentId != null && visited.add(currentId)) {
                val folder = state.folders[currentId] ?: break
                val isRoot = currentId == state.rootId || folder.parentId == null
                val cleanName = folder.name.trim()
                if (!isRoot && cleanName.isNotEmpty()) {
                    segments += cleanName
                }
                currentId = folder.parentId
            }
            segments.reverse()
            return segments.joinToString(" / ")
        }
    }
}
