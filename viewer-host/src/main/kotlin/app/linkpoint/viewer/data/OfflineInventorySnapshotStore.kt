package app.linkpoint.viewer.data

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/** Read-only folder metadata persisted in [OfflineInventorySnapshot]. */
data class OfflineInventoryFolder(
    val id: String,
    val parentId: String? = null,
    val name: String,
    val typeDefault: Int = -1,
)

/** Read-only inventory item metadata persisted in [OfflineInventorySnapshot]. */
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
data class OfflineInventorySnapshot(
    val version: Int = OfflineInventorySnapshotStore.SCHEMA_VERSION,
    val savedAtMs: Long,
    val rootId: String? = null,
    val folders: List<OfflineInventoryFolder> = emptyList(),
    val items: List<OfflineInventoryItem> = emptyList(),
    val truncated: Boolean = false,
)

/** Metadata record for a notecard whose raw asset bytes were cached in `assetDiskCache`. */
data class CachedNotecardIndexEntry(
    val itemId: String? = null,
    val assetId: String,
    val title: String,
    val folderPath: String = "",
    val lastReadAtMs: Long,
)

data class CachedNotecardIndex(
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
    /**
     * Snapshot of clear-epoch counters captured before an asynchronous write is dispatched.
     * Passing this token back to [saveSnapshot] or [recordCachedNotecard] ensures a queued write
     * never recreates directories deleted by [clearAccount], [clearGrid], or [clearAllGrids].
     */
    data class WriteEpoch(
        val globalEpoch: Long,
        val gridEpoch: Long,
        val accountEpoch: Long,
    )

    private val lock = Any()
    private var globalClearEpoch: Long = 0L
    private val gridClearEpochs = HashMap<String, Long>()
    private val accountClearEpochs = HashMap<String, Long>()

    @Volatile
    private var effectiveMaxBytesPerAccount: Long = maxBytesPerAccount.coerceAtLeast(MIN_ACCOUNT_BYTES)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    @Volatile
    private var effectiveMaxItemsPerAccount: Int = maxItemsPerAccount.coerceAtLeast(1)

    private val _revision = MutableStateFlow(0L)

    /** Monotonic revision incremented on every snapshot/index write or deletion. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    val maxBytesPerAccount: Long get() = effectiveMaxBytesPerAccount
    val maxTotalBytes: Long get() = effectiveMaxTotalBytes
    val maxItemsPerAccount: Int get() = effectiveMaxItemsPerAccount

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

    /** Capture the current clear-epoch token for [accountScope] before dispatching async IO. */
    fun currentWriteEpoch(accountScope: String): WriteEpoch {
        val key = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return WriteEpoch(0L, 0L, 0L)
        return synchronized(lock) {
            WriteEpoch(
                globalEpoch = globalClearEpoch,
                gridEpoch = key.gridKey?.let { gridClearEpochs[it] ?: 0L } ?: 0L,
                accountEpoch = accountClearEpochs[key.accountKey] ?: 0L,
            )
        }
    }

    /**
     * Atomically persist a read-only snapshot of [state] for [accountScope], merging with any
     * existing snapshot so previously cached items in unloaded folders are preserved while
     * folders in [InventoryState.loaded] or [InventoryState.items] are authoritatively replaced
     * and deleted folders are pruned.
     *
     * Ignores empty [InventoryState] instances and rejects stale writes whose [expectedEpoch]
     * predates a [clearAccount], [clearGrid], or [clearAllGrids] call.
     */
    fun saveSnapshot(
        accountScope: String,
        state: InventoryState,
        savedAtMs: Long = clockMs(),
        expectedEpoch: WriteEpoch? = null,
    ): Boolean {
        if (state.folders.isEmpty() && state.items.isEmpty()) return false
        val key = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return false

        val saved = synchronized(lock) {
            if (!isWriteEpochCurrentLocked(key, expectedEpoch)) return false
            val existing = loadSnapshotLocked(key.dir)
            val itemCap = effectiveMaxItemsPerAccount

            val mergedFolders = if (state.folders.isNotEmpty()) {
                ArrayList<OfflineInventoryFolder>(state.folders.size).apply {
                    for (folder in state.folders.values) {
                        add(
                            OfflineInventoryFolder(
                                id = folder.id.toString(),
                                parentId = folder.parentId?.toString(),
                                name = folder.name,
                                typeDefault = folder.typeDefault,
                            ),
                        )
                    }
                }
            } else {
                existing?.folders.orEmpty()
            }
            val mergedFolderIds = HashSet<String>(mergedFolders.size * 2)
            for (folder in mergedFolders) {
                val _ = mergedFolderIds.add(folder.id)
            }

            val loadedOrPresentFolderIds = HashSet<String>((state.loaded.size + state.items.size) * 2)
            for (folderId in state.loaded) {
                val _ = loadedOrPresentFolderIds.add(folderId.toString())
            }
            for (folderId in state.items.keys) {
                val _ = loadedOrPresentFolderIds.add(folderId.toString())
            }

            val items = ArrayList<OfflineInventoryItem>()
            val seenItemIds = HashSet<String>()
            var truncated = false
            outer@ for (folderItems in state.items.values) {
                for (item in folderItems) {
                    if (items.size >= itemCap) {
                        truncated = true
                        break@outer
                    }
                    val idStr = item.id.toString()
                    if (!seenItemIds.add(idStr)) continue
                    items += OfflineInventoryItem(
                        id = idStr,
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

            if (existing != null) {
                for (cachedItem in existing.items) {
                    if (cachedItem.parentId in loadedOrPresentFolderIds) continue
                    if (mergedFolderIds.isNotEmpty() && cachedItem.parentId !in mergedFolderIds) continue
                    if (cachedItem.id in seenItemIds) continue
                    if (items.size >= itemCap) {
                        truncated = true
                        break
                    }
                    val _ = seenItemIds.add(cachedItem.id)
                    items += cachedItem
                }
            }

            val snapshot = OfflineInventorySnapshot(
                version = SCHEMA_VERSION,
                savedAtMs = savedAtMs,
                rootId = state.rootId?.toString() ?: existing?.rootId,
                folders = mergedFolders,
                items = items,
                truncated = truncated,
            )
            saveSnapshotModelLocked(key.dir, snapshot)
        }
        if (saved) {
            _revision.update { it + 1L }
        }
        return saved
    }

    /** Load the persisted inventory snapshot for [accountScope], or `null` if absent or corrupt. */
    fun loadSnapshot(accountScope: String): OfflineInventorySnapshot? {
        val dir = resolveAccountDir(accountScope) ?: return null
        return synchronized(lock) {
            loadSnapshotLocked(dir)
        }
    }

    /**
     * Upsert a cached notecard metadata entry for [accountScope]. Deduplicates by both `assetId`
     * and non-blank `itemId` (replacing any stale entry sharing the same non-null `itemId` under a
     * different `assetId`, while preserving the most recent `lastReadAtMs` and non-blank metadata)
     * and enforces bounded per-account and total disk quotas.
     */
    fun recordCachedNotecard(
        accountScope: String,
        entry: CachedNotecardIndexEntry,
        expectedEpoch: WriteEpoch? = null,
    ): Boolean {
        val cleanAssetId = entry.assetId.trim()
        if (cleanAssetId.isEmpty()) return false
        val key = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return false
        val saved = synchronized(lock) {
            if (!isWriteEpochCurrentLocked(key, expectedEpoch)) return false
            val existing = loadNotecardsLocked(key.dir)
            val normalizedEntry = entry.copy(
                itemId = entry.itemId?.trim()?.takeIf { it.isNotEmpty() },
                assetId = cleanAssetId,
                title = entry.title.trim().ifEmpty { DEFAULT_NOTECARD_TITLE }.take(MAX_TITLE_CHARS),
                folderPath = entry.folderPath.trim().take(MAX_PATH_CHARS),
            )
            val normalizedItemId = normalizedEntry.itemId
            val merged = LinkedHashMap<String, CachedNotecardIndexEntry>(existing.size + 1)
            var priorByItem: CachedNotecardIndexEntry? = null
            for (item in existing) {
                val existingItemId = item.itemId?.trim()?.takeIf { it.isNotEmpty() }
                if (normalizedItemId != null && existingItemId == normalizedItemId && item.assetId != cleanAssetId) {
                    if (priorByItem == null || item.lastReadAtMs > priorByItem.lastReadAtMs) {
                        priorByItem = item
                    }
                    continue
                }
                merged[item.assetId] = item
            }
            val priorByAsset = merged[cleanAssetId]
            val fallbackFolderPath = priorByAsset?.folderPath?.takeIf { it.isNotBlank() }
                ?: priorByItem?.folderPath?.takeIf { it.isNotBlank() }
                ?: ""
            merged[cleanAssetId] = if (priorByAsset != null) {
                normalizedEntry.copy(
                    itemId = normalizedEntry.itemId ?: priorByAsset.itemId,
                    folderPath = normalizedEntry.folderPath.ifBlank { fallbackFolderPath },
                    lastReadAtMs = maxOf(normalizedEntry.lastReadAtMs, priorByAsset.lastReadAtMs),
                )
            } else {
                normalizedEntry.copy(
                    folderPath = normalizedEntry.folderPath.ifBlank { fallbackFolderPath },
                )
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
                json.encodeToString(JsonObject.serializer(), encodeNotecardIndex(payload))
            }.getOrNull() ?: return false
            val bytes = encoded.toByteArray(Charsets.UTF_8)
            if (bytes.size.toLong() > effectiveMaxBytesPerAccount) return false
            val wrote = AccountGridStorageHelper.writeAtomically(File(key.dir, NOTECARDS_FILE_NAME), bytes)
            if (wrote) {
                val _ = enforceGlobalQuotaLocked(protectedDir = key.dir)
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
        val key = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return
        val changed = synchronized(lock) {
            accountClearEpochs[key.accountKey] = (accountClearEpochs[key.accountKey] ?: 0L) + 1L
            AccountGridStorageHelper.clearAccountDir(rootDir, key.dir, pruneEmptyParents = true)
        }
        if (changed) {
            _revision.update { it + 1L }
        }
    }

    /** Delete all snapshots and notecard indexes stored under `<rootDir>/<safeGrid>/`. */
    fun clearGrid(gridCacheKey: String) {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val changed = synchronized(lock) {
            gridClearEpochs[safeGrid] = (gridClearEpochs[safeGrid] ?: 0L) + 1L
            AccountGridStorageHelper.clearCanonicalGridDir(rootDir, gridCacheKey, rejectBlank = false)
        }
        if (changed) {
            _revision.update { it + 1L }
        }
    }

    /** Delete all snapshots and notecard indexes across every grid and account. */
    fun clearAllGrids() {
        val changed = synchronized(lock) {
            globalClearEpoch += 1L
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
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(rootDir)
    }

    /** Total bytes used by non-canonical (legacy/fallback) account directories. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        AccountGridStorageHelper.sharedLegacyBytesOnDisk(rootDir)
    }

    /** Evicts oldest-modified account snapshot directories until at least [bytesToFree] bytes are reclaimed. */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val result = synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirs(
                rootDir = rootDir,
                bytesToFree = bytesToFree,
                protectedDir = null,
                onBeforeDeleteAccountDir = null,
            )
        }
        if (result.filesRemoved > 0) {
            _revision.update { it + 1L }
        }
        return result
    }

    private fun saveSnapshotModelLocked(
        dir: File,
        initial: OfflineInventorySnapshot,
    ): Boolean {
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
        if (bytes.size.toLong() > maxBytes && candidate.folders.isNotEmpty()) {
            val orderedFolders = orderFoldersShallowFirst(candidate.folders, candidate.rootId)
            var currentFolders = orderedFolders
            while (bytes.size.toLong() > maxBytes && currentFolders.isNotEmpty()) {
                val nextCount = (currentFolders.size * 3) / 4
                currentFolders = currentFolders.take(nextCount)
                val keptIds = currentFolders.mapTo(HashSet(currentFolders.size * 2)) { it.id }
                val prunedItems = if (candidate.items.isEmpty()) {
                    emptyList()
                } else {
                    candidate.items.filter { it.parentId in keptIds }
                }
                candidate = candidate.copy(
                    folders = currentFolders,
                    items = prunedItems,
                    truncated = true,
                )
                bytes = encodeSnapshotBytes(candidate) ?: return false
            }
        }
        if (bytes.size.toLong() > maxBytes) return false
        val wrote = AccountGridStorageHelper.writeAtomically(File(dir, SNAPSHOT_FILE_NAME), bytes)
        if (wrote) {
            val _ = enforceGlobalQuotaLocked(protectedDir = dir)
        }
        return wrote
    }

    private fun orderFoldersShallowFirst(
        folders: List<OfflineInventoryFolder>,
        rootId: String?,
    ): List<OfflineInventoryFolder> {
        val byId = HashMap<String, OfflineInventoryFolder>(folders.size * 2)
        for (folder in folders) {
            byId[folder.id] = folder
        }
        val depthCache = HashMap<String, Int>(folders.size * 2)
        fun computeDepth(folderId: String): Int {
            depthCache[folderId]?.let { return it }
            if (folderId == rootId) {
                depthCache[folderId] = 0
                return 0
            }
            val visited = HashSet<String>(8)
            var cursor: String? = folderId
            var steps = 0
            var reachedRootOrTop = false
            while (cursor != null && visited.add(cursor)) {
                if (cursor == rootId) {
                    reachedRootOrTop = true
                    break
                }
                val folder = byId[cursor] ?: break
                val parent = folder.parentId
                if (parent == null) {
                    reachedRootOrTop = true
                    steps += 1
                    break
                }
                steps += 1
                cursor = parent
            }
            val depth = if (reachedRootOrTop) steps else (DISCONNECTED_FOLDER_DEPTH + steps)
            depthCache[folderId] = depth
            return depth
        }
        return folders
            .withIndex()
            .sortedWith(compareBy<IndexedValue<OfflineInventoryFolder>> { computeDepth(it.value.id) }.thenBy { it.index })
            .map { it.value }
    }

    private fun loadSnapshotLocked(dir: File): OfflineInventorySnapshot? {
        val file = File(dir, SNAPSHOT_FILE_NAME)
        if (!file.isFile) return null
        val parsed = runCatching {
            decodeSnapshot(file.readText(Charsets.UTF_8))
        }.getOrNull() ?: return null
        if (parsed.version != SCHEMA_VERSION) return null
        return parsed
    }

    private fun isWriteEpochCurrentLocked(
        key: AccountGridStorageHelper.AccountKey,
        expectedEpoch: WriteEpoch?,
    ): Boolean {
        if (expectedEpoch == null) return true
        if (expectedEpoch.globalEpoch != globalClearEpoch) return false
        val currentGridEpoch = key.gridKey?.let { gridClearEpochs[it] ?: 0L } ?: 0L
        if (expectedEpoch.gridEpoch != currentGridEpoch) return false
        val currentAccountEpoch = accountClearEpochs[key.accountKey] ?: 0L
        return expectedEpoch.accountEpoch == currentAccountEpoch
    }

    private fun encodeSnapshotBytes(snapshot: OfflineInventorySnapshot): ByteArray? = runCatching {
        json.encodeToString(JsonObject.serializer(), encodeSnapshot(snapshot)).toByteArray(Charsets.UTF_8)
    }.getOrNull()

    private fun loadNotecardsLocked(dir: File): List<CachedNotecardIndexEntry> {
        val file = File(dir, NOTECARDS_FILE_NAME)
        if (!file.isFile) return emptyList()
        val parsed = runCatching {
            decodeNotecardIndex(file.readText(Charsets.UTF_8))
        }.getOrNull() ?: return emptyList()
        if (parsed.version != SCHEMA_VERSION) return emptyList()
        return parsed.entries
    }

    private fun enforceGlobalQuotaLocked(protectedDir: File?): PurgeResult {
        val totalLimit = effectiveMaxTotalBytes
        val allDirs = AccountGridStorageHelper.collectAccountDirs(rootDir)
        val totalBytes = allDirs.sumOf { it.bytes }
        if (totalBytes <= totalLimit) return PurgeResult()
        return AccountGridStorageHelper.reclaimAccountDirs(
            rootDir = rootDir,
            bytesToFree = totalBytes - totalLimit,
            protectedDir = protectedDir,
            onBeforeDeleteAccountDir = null,
        )
    }

    private fun resolveAccountDir(accountScope: String): File? = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope)?.dir

    companion object {
        const val DIRECTORY_NAME: String = "inventory_snapshots"
        const val SCHEMA_VERSION: Int = 1
        const val MAX_CACHED_NOTECARDS_PER_ACCOUNT: Int = 500
        private const val SNAPSHOT_FILE_NAME = "snapshot.json"
        private const val NOTECARDS_FILE_NAME = "notecards.json"
        private const val MIN_ACCOUNT_BYTES: Long = 64L * 1024L
        private const val MAX_DESCRIPTION_CHARS: Int = 256
        private const val MAX_TITLE_CHARS: Int = 256
        private const val MAX_PATH_CHARS: Int = 512
        private const val DEFAULT_NOTECARD_TITLE: String = "Notecard"
        private const val DISCONNECTED_FOLDER_DEPTH: Int = 1_000_000

        /** True when [accountScope] is a canonical scope belonging to [gridCacheKey]. */
        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            val normalized = accountScope.trim()
            if (normalized.isEmpty()) return false
            val canonical = ChatLogStore.parseCanonicalAccountScope(normalized) ?: return false
            return canonical.first == GridCacheKey.sanitize(gridCacheKey)
        }

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        private fun encodeSnapshot(snapshot: OfflineInventorySnapshot): JsonObject = buildJsonObject {
            if (snapshot.version != SCHEMA_VERSION) {
                put("version", snapshot.version)
            }
            put("savedAtMs", snapshot.savedAtMs)
            snapshot.rootId?.let { put("rootId", it) }
            if (snapshot.folders.isNotEmpty()) {
                put(
                    "folders",
                    buildJsonArray {
                        for (folder in snapshot.folders) {
                            add(encodeFolder(folder))
                        }
                    },
                )
            }
            if (snapshot.items.isNotEmpty()) {
                put(
                    "items",
                    buildJsonArray {
                        for (item in snapshot.items) {
                            add(encodeItem(item))
                        }
                    },
                )
            }
            if (snapshot.truncated) {
                put("truncated", true)
            }
        }

        private fun encodeFolder(folder: OfflineInventoryFolder): JsonObject = buildJsonObject {
            put("id", folder.id)
            folder.parentId?.let { put("parentId", it) }
            put("name", folder.name)
            if (folder.typeDefault != -1) {
                put("typeDefault", folder.typeDefault)
            }
        }

        private fun encodeItem(item: OfflineInventoryItem): JsonObject = buildJsonObject {
            put("id", item.id)
            put("parentId", item.parentId)
            put("name", item.name)
            put("assetType", item.assetType)
            if (item.invType != 0) {
                put("invType", item.invType)
            }
            if (item.description.isNotEmpty()) {
                put("description", item.description)
            }
            item.assetId?.let { put("assetId", it) }
            if (item.creationDate != 0) {
                put("creationDate", item.creationDate)
            }
        }

        private fun encodeNotecardIndex(index: CachedNotecardIndex): JsonObject = buildJsonObject {
            if (index.version != SCHEMA_VERSION) {
                put("version", index.version)
            }
            put("updatedAtMs", index.updatedAtMs)
            if (index.entries.isNotEmpty()) {
                put(
                    "entries",
                    buildJsonArray {
                        for (entry in index.entries) {
                            add(encodeNotecardEntry(entry))
                        }
                    },
                )
            }
        }

        private fun encodeNotecardEntry(entry: CachedNotecardIndexEntry): JsonObject = buildJsonObject {
            entry.itemId?.let { put("itemId", it) }
            put("assetId", entry.assetId)
            put("title", entry.title)
            if (entry.folderPath.isNotEmpty()) {
                put("folderPath", entry.folderPath)
            }
            put("lastReadAtMs", entry.lastReadAtMs)
        }

        private fun decodeSnapshot(raw: String): OfflineInventorySnapshot {
            val obj = json.parseToJsonElement(raw) as? JsonObject
                ?: throw IllegalArgumentException("Expected snapshot JSON object")
            val folders = obj["folders"]?.let { elem ->
                val arr = elem as? JsonArray ?: throw IllegalArgumentException("Expected folders array")
                ArrayList<OfflineInventoryFolder>(arr.size).apply {
                    for (entry in arr) {
                        val fObj = entry as? JsonObject ?: throw IllegalArgumentException("Expected folder object")
                        val _ = add(
                            OfflineInventoryFolder(
                                id = fObj.reqString("id"),
                                parentId = fObj.optNullableString("parentId"),
                                name = fObj.reqString("name"),
                                typeDefault = fObj.optInt("typeDefault", -1),
                            ),
                        )
                    }
                }
            } ?: emptyList()
            val items = obj["items"]?.let { elem ->
                val arr = elem as? JsonArray ?: throw IllegalArgumentException("Expected items array")
                ArrayList<OfflineInventoryItem>(arr.size).apply {
                    for (entry in arr) {
                        val iObj = entry as? JsonObject ?: throw IllegalArgumentException("Expected item object")
                        val _ = add(
                            OfflineInventoryItem(
                                id = iObj.reqString("id"),
                                parentId = iObj.reqString("parentId"),
                                name = iObj.reqString("name"),
                                assetType = iObj.reqInt("assetType"),
                                invType = iObj.optInt("invType", 0),
                                description = iObj.optString("description", ""),
                                assetId = iObj.optNullableString("assetId"),
                                creationDate = iObj.optInt("creationDate", 0),
                            ),
                        )
                    }
                }
            } ?: emptyList()
            return OfflineInventorySnapshot(
                version = obj.optInt("version", SCHEMA_VERSION),
                savedAtMs = obj.reqLong("savedAtMs"),
                rootId = obj.optNullableString("rootId"),
                folders = folders,
                items = items,
                truncated = obj.optBoolean("truncated", false),
            )
        }

        private fun decodeNotecardIndex(raw: String): CachedNotecardIndex {
            val obj = json.parseToJsonElement(raw) as? JsonObject
                ?: throw IllegalArgumentException("Expected notecard index JSON object")
            val entries = obj["entries"]?.let { elem ->
                val arr = elem as? JsonArray ?: throw IllegalArgumentException("Expected entries array")
                ArrayList<CachedNotecardIndexEntry>(arr.size).apply {
                    for (entry in arr) {
                        val eObj = entry as? JsonObject ?: throw IllegalArgumentException("Expected entry object")
                        val _ = add(
                            CachedNotecardIndexEntry(
                                itemId = eObj.optNullableString("itemId"),
                                assetId = eObj.reqString("assetId"),
                                title = eObj.reqString("title"),
                                folderPath = eObj.optString("folderPath", ""),
                                lastReadAtMs = eObj.reqLong("lastReadAtMs"),
                            ),
                        )
                    }
                }
            } ?: emptyList()
            return CachedNotecardIndex(
                version = obj.optInt("version", SCHEMA_VERSION),
                updatedAtMs = obj.reqLong("updatedAtMs"),
                entries = entries,
            )
        }

        private fun JsonObject.reqString(key: String): String {
            val prim = this[key] as? JsonPrimitive ?: throw IllegalArgumentException("Missing string $key")
            if (!prim.isString) throw IllegalArgumentException("Expected string for $key")
            return prim.content
        }

        private fun JsonObject.optString(key: String, default: String): String {
            val elem = this[key] ?: return default
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected string for $key")
            if (!prim.isString) throw IllegalArgumentException("Expected string for $key")
            return prim.content
        }

        private fun JsonObject.optNullableString(key: String): String? {
            val elem = this[key] ?: return null
            if (elem is JsonNull) return null
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected nullable string for $key")
            if (!prim.isString) throw IllegalArgumentException("Expected nullable string for $key")
            return prim.content
        }

        private fun JsonObject.reqInt(key: String): Int {
            val prim = this[key] as? JsonPrimitive ?: throw IllegalArgumentException("Missing int $key")
            if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected int for $key")
            return prim.intOrNull ?: throw IllegalArgumentException("Expected int for $key")
        }

        private fun JsonObject.optInt(key: String, default: Int): Int {
            val elem = this[key] ?: return default
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected int for $key")
            if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected int for $key")
            return prim.intOrNull ?: throw IllegalArgumentException("Expected int for $key")
        }

        private fun JsonObject.reqLong(key: String): Long {
            val prim = this[key] as? JsonPrimitive ?: throw IllegalArgumentException("Missing long $key")
            if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected long for $key")
            return prim.longOrNull ?: throw IllegalArgumentException("Expected long for $key")
        }

        private fun JsonObject.optBoolean(key: String, default: Boolean): Boolean {
            val elem = this[key] ?: return default
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected boolean for $key")
            if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected boolean for $key")
            return prim.booleanOrNull ?: throw IllegalArgumentException("Expected boolean for $key")
        }

        fun fallbackAccountDirName(accountScope: String): String = AccountGridStorageHelper.fallbackAccountDirName(accountScope)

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
