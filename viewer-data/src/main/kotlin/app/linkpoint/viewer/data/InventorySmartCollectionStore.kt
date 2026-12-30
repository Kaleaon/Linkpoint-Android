package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Wire-safe persisted filter specification for a saved inventory Smart Collection.
 *
 * Maps 1:1 to `InventoryFilterState`, `selectedAssetTypes`, and `InventorySortOrder` without
 * introducing a `:viewer-data` dependency on `:viewer-host` UI types.
 */
@Serializable
data class InventorySmartCollectionFilterSpec(
    val tab: String = DEFAULT_TAB,
    val assetFilter: String = DEFAULT_ASSET_FILTER,
    val selectedAssetTypes: List<Int> = emptyList(),
    val permissionFilters: List<String> = emptyList(),
    val includeTrash: Boolean = false,
    val demosOnly: Boolean = false,
    val dateSinceLogoff: Boolean = false,
    val dateDirection: String = DEFAULT_DATE_DIRECTION,
    val dateHoursAgo: Int = 0,
    val dateDaysAgo: Int = 0,
    val linkFilter: String? = null,
    val emptyFolderVisibility: String = DEFAULT_EMPTY_FOLDER_VISIBILITY,
    val tagFilter: String? = null,
    val colorLabelFilter: String? = null,
    val sortOrder: String = DEFAULT_SORT_ORDER,
) {
    /** Returns a sanitized copy with normalized tag, bounded ages, and deduplicated lists. */
    fun sanitized(): InventorySmartCollectionFilterSpec = copy(
        tab = tab.trim().ifEmpty { DEFAULT_TAB }.uppercase(Locale.ROOT),
        assetFilter = assetFilter.trim().ifEmpty { DEFAULT_ASSET_FILTER }.uppercase(Locale.ROOT),
        selectedAssetTypes = selectedAssetTypes.distinct().sorted(),
        permissionFilters = permissionFilters
            .map { it.trim().uppercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted(),
        dateDirection = dateDirection.trim().ifEmpty { DEFAULT_DATE_DIRECTION }.uppercase(Locale.ROOT),
        dateHoursAgo = dateHoursAgo.coerceIn(0, MAX_AGE_UNITS),
        dateDaysAgo = dateDaysAgo.coerceIn(0, MAX_AGE_UNITS),
        linkFilter = linkFilter?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT),
        emptyFolderVisibility = emptyFolderVisibility.trim().ifEmpty { DEFAULT_EMPTY_FOLDER_VISIBILITY }.uppercase(Locale.ROOT),
        tagFilter = tagFilter?.let { InventoryItemTagEntry.normalizeTag(it) },
        colorLabelFilter = colorLabelFilter?.let { InventoryColorLabel.fromWireKey(it)?.wireKey },
        sortOrder = sortOrder.trim().ifEmpty { DEFAULT_SORT_ORDER }.uppercase(Locale.ROOT),
    )

    companion object {
        const val DEFAULT_TAB = "ALL"
        const val DEFAULT_ASSET_FILTER = "ALL"
        const val DEFAULT_DATE_DIRECTION = "NEWER_THAN"
        const val DEFAULT_EMPTY_FOLDER_VISIBILITY = "ALWAYS_SHOW"
        const val DEFAULT_SORT_ORDER = "NAME_ASC"
        const val SORT_NEWEST_FIRST = "NEWEST_FIRST"
        const val LINK_HIDE = "HIDE_LINKS"
        const val PERM_TRANSFERABLE = "TRANSFERABLE"
        const val MAX_AGE_UNITS = 99_999
    }
}

/**
 * A named inventory Smart Collection preset (either one of the 3 built-in starter presets or a
 * user-created persisted preset).
 */
@Serializable
data class InventorySmartCollection(
    val id: String,
    val name: String,
    val filterSpec: InventorySmartCollectionFilterSpec = InventorySmartCollectionFilterSpec(),
    val isStarter: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

/** Persisted snapshot of user-created smart collections for one account+grid scope. */
@Serializable
data class InventorySmartCollectionSnapshot(
    val version: Int = CURRENT_VERSION,
    val userPresets: List<InventorySmartCollection> = emptyList(),
) {
    /** Returns the 3 starter presets followed by all user-created presets. */
    fun allCollections(): List<InventorySmartCollection> = InventorySmartCollectionStore.STARTER_PRESETS + userPresets

    companion object {
        const val CURRENT_VERSION = 1
    }
}

/** Result of attempting to add a new user-created smart collection preset. */
sealed interface AddSmartCollectionResult {
    data class Added(
        val preset: InventorySmartCollection,
        val snapshot: InventorySmartCollectionSnapshot,
    ) : AddSmartCollectionResult

    data object BlankName : AddSmartCollectionResult

    data object CapReached : AddSmartCollectionResult
}

/**
 * File-backed JSON persistence store for per-account, grid-scoped inventory Smart Collections.
 *
 * Stored strictly on-device under `<storageDir>/<gridCacheKey>/<accountHash>/smart_collections.json`
 * with zero AISv3/UDP server mutations. Caps user-created presets at [MAX_USER_PRESETS] (25) per
 * account+grid and always provides [STARTER_PRESETS] (3 built-in presets).
 */
open class InventorySmartCollectionStore(
    private val storageDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    /** Loads user-created presets for canonical [accountScope]. */
    open fun load(accountScope: String): InventorySmartCollectionSnapshot = synchronized(lock) {
        val target = fileForAccount(accountScope) ?: return InventorySmartCollectionSnapshot()
        if (!target.isFile) return InventorySmartCollectionSnapshot()
        val raw = runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
            ?: return InventorySmartCollectionSnapshot()
        decode(raw) ?: InventorySmartCollectionSnapshot()
    }

    /** Loads user-created presets partitioned by explicit [accountId] and [gridScope]. */
    fun load(accountId: String, gridScope: String): InventorySmartCollectionSnapshot = load(composeScope(accountId = accountId, gridScope = gridScope))

    /** Saves user-created presets for canonical [accountScope] (enforcing cap and sanitization). */
    open fun save(accountScope: String, snapshot: InventorySmartCollectionSnapshot) {
        synchronized(lock) {
            val target = fileForAccount(accountScope) ?: return
            val sanitized = sanitizeSnapshot(snapshot)
            if (sanitized.userPresets.isEmpty()) {
                if (target.exists()) {
                    val _ = target.delete()
                    AccountGridStorageHelper.pruneEmptyParents(storageDir, target.parentFile)
                }
                return
            }
            val encoded = encode(sanitized).toByteArray(Charsets.UTF_8)
            val wrote = AccountGridStorageHelper.writeAtomically(
                target = target,
                bytes = encoded,
                fallbackToDirectWrite = true,
            )
            if (wrote) {
                val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                    rootDir = storageDir,
                    maxTotalBytes = effectiveMaxTotalBytes,
                    protectedDir = target.parentFile,
                    allowProtectedEviction = false,
                )
            }
        }
    }

    /** Saves user-created presets partitioned by explicit [accountId] and [gridScope]. */
    fun save(accountId: String, gridScope: String, snapshot: InventorySmartCollectionSnapshot) {
        save(composeScope(accountId = accountId, gridScope = gridScope), snapshot)
    }

    /** Adds a new user preset for [accountScope], enforcing [MAX_USER_PRESETS]. */
    fun addPreset(
        accountScope: String,
        name: String,
        filterSpec: InventorySmartCollectionFilterSpec,
        nowMs: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): AddSmartCollectionResult = synchronized(lock) {
        val cleanName = normalizePresetName(name) ?: return AddSmartCollectionResult.BlankName
        val current = load(accountScope)
        if (current.userPresets.size >= MAX_USER_PRESETS) {
            return AddSmartCollectionResult.CapReached
        }
        val preset = InventorySmartCollection(
            id = id.trim().ifEmpty { UUID.randomUUID().toString() },
            name = cleanName,
            filterSpec = filterSpec.sanitized(),
            isStarter = false,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        val next = current.copy(userPresets = current.userPresets + preset)
        save(accountScope, next)
        AddSmartCollectionResult.Added(preset = preset, snapshot = next)
    }

    /** Adds a new user preset partitioned by explicit [accountId] and [gridScope]. */
    fun addPreset(
        accountId: String,
        gridScope: String,
        name: String,
        filterSpec: InventorySmartCollectionFilterSpec,
        nowMs: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): AddSmartCollectionResult = addPreset(
        accountScope = composeScope(accountId = accountId, gridScope = gridScope),
        name = name,
        filterSpec = filterSpec,
        nowMs = nowMs,
        id = id,
    )

    /** Renames an existing user-created preset (starter presets cannot be renamed). */
    fun renamePreset(
        accountScope: String,
        presetId: String,
        newName: String,
        nowMs: Long = System.currentTimeMillis(),
    ): InventorySmartCollectionSnapshot = synchronized(lock) {
        val current = load(accountScope)
        if (presetId in STARTER_IDS) return current
        val cleanName = normalizePresetName(newName) ?: return current
        var changed = false
        val updated = current.userPresets.map { preset ->
            if (preset.id == presetId && !preset.isStarter) {
                changed = true
                preset.copy(name = cleanName, updatedAtMs = nowMs)
            } else {
                preset
            }
        }
        if (!changed) return current
        val next = current.copy(userPresets = updated)
        save(accountScope, next)
        next
    }

    /** Renames an existing user-created preset partitioned by explicit [accountId] and [gridScope]. */
    fun renamePreset(
        accountId: String,
        gridScope: String,
        presetId: String,
        newName: String,
        nowMs: Long = System.currentTimeMillis(),
    ): InventorySmartCollectionSnapshot = renamePreset(
        accountScope = composeScope(accountId = accountId, gridScope = gridScope),
        presetId = presetId,
        newName = newName,
        nowMs = nowMs,
    )

    /** Deletes a user-created preset (starter presets cannot be deleted). */
    fun deletePreset(
        accountScope: String,
        presetId: String,
    ): InventorySmartCollectionSnapshot = synchronized(lock) {
        val current = load(accountScope)
        if (presetId in STARTER_IDS) return current
        val filtered = current.userPresets.filterNot { it.id == presetId }
        if (filtered.size == current.userPresets.size) return current
        val next = current.copy(userPresets = filtered)
        save(accountScope, next)
        next
    }

    /** Deletes a user-created preset partitioned by explicit [accountId] and [gridScope]. */
    fun deletePreset(
        accountId: String,
        gridScope: String,
        presetId: String,
    ): InventorySmartCollectionSnapshot = deletePreset(
        accountScope = composeScope(accountId = accountId, gridScope = gridScope),
        presetId = presetId,
    )

    /** Deletes persisted presets for [accountScope], pruning empty parent directories. */
    open fun clearAccount(accountScope: String) {
        val target = fileForAccount(accountScope) ?: return
        synchronized(lock) {
            val accountDir = target.parentFile
            if (accountDir != null && accountDir != storageDir && accountDir.exists()) {
                val _ = AccountGridStorageHelper.clearAccountDir(storageDir, accountDir, pruneEmptyParents = true)
            } else if (target.exists()) {
                val _ = target.delete()
            }
        }
    }

    /** Deletes all presets stored under `<storageDir>/<safeGrid>/`. */
    open fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(storageDir, gridCacheKey, rejectBlank = true)
        }
    }

    /** Deletes all persisted presets across every grid. */
    fun clearAllGrids() {
        synchronized(lock) {
            if (!storageDir.isDirectory) return
            val children = storageDir.listFiles() ?: return
            for (child in children) {
                val _ = child.deleteRecursively()
            }
        }
    }

    /** Per-grid bytes across canonical `<storageDir>/<gridCacheKey>/<accountHash>/smart_collections.json` files. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        perGridBytesOnDiskLocked()
    }

    /** Total bytes occupied by non-canonical fallback directories and stray files under `<storageDir>`. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        sharedLegacyBytesOnDiskLocked()
    }

    /** Total bytes occupied by all persisted smart collection files across canonical and fallback locations. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDiskLocked().values.sum() + sharedLegacyBytesOnDiskLocked()
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes by evicting oldest
     * inactive account smart-collection files first and protecting [activeAccountScope] until
     * inactive scopes are exhausted.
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
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let { fileForAccount(it)?.parentFile },
                allowProtectedFallback = true,
            )
        }
    }

    internal fun fileForAccount(accountScope: String): File? = AccountGridStorageHelper.resolveAccountKey(storageDir, accountScope)?.let {
        File(it.dir, PRESETS_FILENAME)
    }

    private fun perGridBytesOnDiskLocked(): Map<String, Long> = AccountGridStorageHelper.perCanonicalGridBytesOnDisk(
        rootDir = storageDir,
        targetFileName = PRESETS_FILENAME,
    )

    private fun sharedLegacyBytesOnDiskLocked(): Long = AccountGridStorageHelper.sharedLegacyBytesOnDisk(storageDir)

    companion object {
        const val DIRECTORY_NAME = "inventory_smart_collections"
        const val PRESETS_FILENAME = "smart_collections.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 1L * 1024L * 1024L
        const val MAX_USER_PRESETS = 25
        const val MAX_PRESET_NAME_LENGTH = 48

        const val STARTER_ID_DEMOS_TO_CLEAN = "starter_demos_to_clean"
        const val STARTER_ID_UNPACKED_RECENTLY = "starter_unpacked_recently"
        const val STARTER_ID_TRANSFERABLE_GIFTS = "starter_transferable_gifts"

        val STARTER_PRESETS: List<InventorySmartCollection> = listOf(
            InventorySmartCollection(
                id = STARTER_ID_DEMOS_TO_CLEAN,
                name = "Demos to Clean",
                filterSpec = InventorySmartCollectionFilterSpec(
                    demosOnly = true,
                    includeTrash = false,
                    sortOrder = InventorySmartCollectionFilterSpec.DEFAULT_SORT_ORDER,
                ),
                isStarter = true,
            ),
            InventorySmartCollection(
                id = STARTER_ID_UNPACKED_RECENTLY,
                name = "Unpacked Recently",
                filterSpec = InventorySmartCollectionFilterSpec(
                    dateDirection = InventorySmartCollectionFilterSpec.DEFAULT_DATE_DIRECTION,
                    dateDaysAgo = 7,
                    linkFilter = InventorySmartCollectionFilterSpec.LINK_HIDE,
                    sortOrder = InventorySmartCollectionFilterSpec.SORT_NEWEST_FIRST,
                ),
                isStarter = true,
            ),
            InventorySmartCollection(
                id = STARTER_ID_TRANSFERABLE_GIFTS,
                name = "Transferable Gifts",
                filterSpec = InventorySmartCollectionFilterSpec(
                    permissionFilters = listOf(InventorySmartCollectionFilterSpec.PERM_TRANSFERABLE),
                    linkFilter = InventorySmartCollectionFilterSpec.LINK_HIDE,
                    sortOrder = InventorySmartCollectionFilterSpec.DEFAULT_SORT_ORDER,
                ),
                isStarter = true,
            ),
        )

        val STARTER_IDS: Set<String> = STARTER_PRESETS.mapTo(LinkedHashSet()) { it.id }

        private val WHITESPACE_RUN = Regex("""\s+""")

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** Composes a canonical `<safeGrid>_<64-hex-sha256>` scope from explicit [accountId] and [gridScope]. */
        fun composeScope(accountId: String, gridScope: String): String {
            val cleanAccount = accountId.trim().lowercase(Locale.ROOT)
            if (cleanAccount.isEmpty()) return ""
            val safeGrid = GridCacheKey.sanitize(gridScope)
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(cleanAccount.toByteArray(Charsets.UTF_8))
                .toHexString()
            return "${safeGrid}_$hash"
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

        /** Normalizes a preset display name (strips newlines, collapses whitespace, caps length). */
        fun normalizePresetName(raw: String): String? {
            val cleaned = raw
                .replace('\r', ' ')
                .replace('\n', ' ')
                .trim()
                .replace(WHITESPACE_RUN, " ")
                .take(MAX_PRESET_NAME_LENGTH)
                .trim()
            return cleaned.takeIf { it.isNotEmpty() }
        }

        fun sanitizeSnapshot(snapshot: InventorySmartCollectionSnapshot): InventorySmartCollectionSnapshot {
            val seenIds = LinkedHashSet<String>(STARTER_IDS)
            val cleaned = ArrayList<InventorySmartCollection>(MAX_USER_PRESETS)
            for (preset in snapshot.userPresets) {
                if (cleaned.size >= MAX_USER_PRESETS) break
                if (preset.isStarter) continue
                val cleanName = normalizePresetName(preset.name) ?: continue
                val cleanId = preset.id.trim().ifEmpty { continue }
                if (!seenIds.add(cleanId)) continue
                cleaned += preset.copy(
                    id = cleanId,
                    name = cleanName,
                    filterSpec = preset.filterSpec.sanitized(),
                    isStarter = false,
                )
            }
            return InventorySmartCollectionSnapshot(
                version = InventorySmartCollectionSnapshot.CURRENT_VERSION,
                userPresets = cleaned,
            )
        }

        fun encode(snapshot: InventorySmartCollectionSnapshot): String = json.encodeToString(InventorySmartCollectionSnapshot.serializer(), sanitizeSnapshot(snapshot))

        fun decode(raw: String): InventorySmartCollectionSnapshot? = runCatching {
            val parsed = json.decodeFromString(InventorySmartCollectionSnapshot.serializer(), raw)
            sanitizeSnapshot(parsed)
        }.getOrNull()
    }
}
