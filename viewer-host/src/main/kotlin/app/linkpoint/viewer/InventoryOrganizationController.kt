package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.viewer.data.AddSmartCollectionResult
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventoryItemTagSnapshot
import app.linkpoint.viewer.data.InventoryItemTagStore
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.data.InventorySmartCollectionFilterSpec
import app.linkpoint.viewer.data.InventorySmartCollectionSnapshot
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Host-owned controller coordinating per-account/per-grid inventory Smart Collections and item/folder
 * tags on a serialized I/O dispatcher via [AsyncAccountSnapshotStore].
 *
 * Provides reactive [smartCollections] and [itemTags] [StateFlow]s shared across primary and
 * secondary inventory panes, fences mutations against account/grid switches and storage purges,
 * and supports synchronous execution when [scope] is `null` for deterministic unit tests.
 */
class InventoryOrganizationController(
    private val smartCollectionStore: InventorySmartCollectionStore,
    private val itemTagStore: InventoryItemTagStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _smartCollections = MutableStateFlow(InventorySmartCollectionStore.STARTER_PRESETS)

    /** Built-in starter presets followed by user-created presets for the bound account+grid scope. */
    val smartCollections: StateFlow<List<InventorySmartCollection>> = _smartCollections.asStateFlow()

    private val _itemTags = MutableStateFlow<Map<UUID, InventoryItemTagEntry>>(emptyMap())

    /** Local item and folder tag/color-label assignments for the bound account+grid scope. */
    val itemTags: StateFlow<Map<UUID, InventoryItemTagEntry>> = _itemTags.asStateFlow()

    private val smartCollectionSnapshotStore = AsyncAccountSnapshotStore(
        loadFromDisk = smartCollectionStore::load,
        saveToDisk = smartCollectionStore::save,
        clearAccountOnDisk = smartCollectionStore::clearAccount,
        clearGridOnDisk = smartCollectionStore::clearGrid,
        matchesGrid = InventorySmartCollectionStore::matchesGrid,
        currentSnapshot = {
            InventorySmartCollectionSnapshot(
                userPresets = _smartCollections.value.filterNot { it.isStarter },
            )
        },
        publishSnapshot = { snapshot, _ ->
            _smartCollections.value = snapshot.allCollections()
        },
        onAccountCleared = {
            _smartCollections.value = InventorySmartCollectionStore.STARTER_PRESETS
        },
        onDehydrated = {
            _smartCollections.value = InventorySmartCollectionStore.STARTER_PRESETS
        },
        onReset = {
            _smartCollections.value = InventorySmartCollectionStore.STARTER_PRESETS
        },
        scope = scope,
        ioDispatcher = ioDispatcher,
    )

    private val itemTagSnapshotStore = AsyncAccountSnapshotStore(
        loadFromDisk = itemTagStore::load,
        saveToDisk = itemTagStore::save,
        clearAccountOnDisk = itemTagStore::clearAccount,
        clearGridOnDisk = itemTagStore::clearGrid,
        matchesGrid = InventoryItemTagStore::matchesGrid,
        currentSnapshot = { InventoryItemTagSnapshot(entries = _itemTags.value) },
        publishSnapshot = { snapshot, _ ->
            _itemTags.value = snapshot.entries
        },
        onAccountCleared = {
            _itemTags.value = emptyMap()
        },
        onDehydrated = {
            _itemTags.value = emptyMap()
        },
        onReset = {
            _itemTags.value = emptyMap()
        },
        scope = scope,
        ioDispatcher = ioDispatcher,
    )

    val isAccountBound: Boolean
        get() = smartCollectionSnapshotStore.isAccountBound && itemTagSnapshotStore.isAccountBound

    fun boundAccountScopeOrNull(): String? = smartCollectionSnapshotStore.boundAccountScopeOrNull()

    /**
     * Binds [accountScope] on both stores, cancelling any in-flight hydration and clearing stale
     * prior-account state when switching accounts or grids.
     */
    fun bindAccount(accountScope: String) {
        smartCollectionSnapshotStore.bindAccount(accountScope)
        itemTagSnapshotStore.bindAccount(accountScope)
    }

    /**
     * Binds [accountScope] only when it differs from the currently bound scope, preserving any
     * in-flight hydration or queued mutations for the same account+grid scope.
     */
    fun ensureAccountBound(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) {
            reset()
            return
        }
        val smartBound = smartCollectionSnapshotStore.boundAccountScopeOrNull()
        val tagsBound = itemTagSnapshotStore.boundAccountScopeOrNull()
        if (smartBound.equals(normalized, ignoreCase = true) && tagsBound.equals(normalized, ignoreCase = true)) {
            return
        }
        bindAccount(normalized)
    }

    /** Idempotently hydrates persisted smart collections and item tags for the bound account. */
    fun ensureHydrated() {
        smartCollectionSnapshotStore.ensureHydrated()
        itemTagSnapshotStore.ensureHydrated()
    }

    /** Dehydrates in-memory snapshots on aggressive memory trims without deleting persisted files. */
    fun trimMemory(tier: MemoryTrimTier) {
        if (!tier.isAggressive) return
        smartCollectionSnapshotStore.dehydrate()
        itemTagSnapshotStore.dehydrate()
    }

    /** Clears bound account scope and in-memory state on logout or disconnect. */
    fun reset() {
        smartCollectionSnapshotStore.reset()
        itemTagSnapshotStore.reset()
    }

    /** Evicts in-memory state and queued saves for [accountScope] without performing disk I/O. */
    fun evictAccountInMemory(accountScope: String) {
        smartCollectionSnapshotStore.evictAccountInMemory(accountScope)
        itemTagSnapshotStore.evictAccountInMemory(accountScope)
    }

    /** Evicts in-memory state if [accountScope] is bound and deletes persisted files for it. */
    fun clearAccount(accountScope: String) {
        smartCollectionSnapshotStore.clearAccount(accountScope)
        itemTagSnapshotStore.clearAccount(accountScope)
    }

    /**
     * Evicts in-memory state synchronously and awaits deletion of persisted files for [accountScope]
     * on the serialized I/O dispatcher when configured.
     */
    suspend fun clearAccountAndAwait(accountScope: String) {
        smartCollectionSnapshotStore.clearAccountAndAwait(accountScope)
        itemTagSnapshotStore.clearAccountAndAwait(accountScope)
    }

    /** Evicts in-memory state if the bound account belongs to [gridCacheKey] and purges grid storage. */
    fun clearGrid(gridCacheKey: String) {
        smartCollectionSnapshotStore.clearGrid(gridCacheKey)
        itemTagSnapshotStore.clearGrid(gridCacheKey)
    }

    /**
     * Evicts in-memory state synchronously and awaits purging of persisted files for [gridCacheKey]
     * on the serialized I/O dispatcher when configured.
     */
    suspend fun clearGridAndAwait(gridCacheKey: String) {
        smartCollectionSnapshotStore.clearGridAndAwait(gridCacheKey)
        itemTagSnapshotStore.clearGridAndAwait(gridCacheKey)
    }

    /** Adds a new user-created smart collection preset for the bound account, enforcing [InventorySmartCollectionStore.MAX_USER_PRESETS]. */
    fun addSmartCollection(
        name: String,
        filterSpec: InventorySmartCollectionFilterSpec,
        nowMs: Long = clock(),
        id: String = UUID.randomUUID().toString(),
    ): AddSmartCollectionResult {
        val cleanName = InventorySmartCollectionStore.normalizePresetName(name)
            ?: return AddSmartCollectionResult.BlankName
        val cleanId = id.trim().ifEmpty { UUID.randomUUID().toString() }
        val sanitizedSpec = filterSpec.sanitized()
        var outcome: AddSmartCollectionResult? = null
        val bound = smartCollectionSnapshotStore.mutate { current ->
            if (current.userPresets.size >= InventorySmartCollectionStore.MAX_USER_PRESETS) {
                if (outcome == null) {
                    outcome = AddSmartCollectionResult.CapReached
                }
                return@mutate current
            }
            val preset = InventorySmartCollection(
                id = cleanId,
                name = cleanName,
                filterSpec = sanitizedSpec,
                isStarter = false,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
            val next = InventorySmartCollectionStore.sanitizeSnapshot(
                current.copy(userPresets = current.userPresets + preset),
            )
            if (outcome == null) {
                outcome = AddSmartCollectionResult.Added(preset = preset, snapshot = next)
            }
            next
        }
        if (!bound) return AddSmartCollectionResult.BlankName
        return outcome ?: AddSmartCollectionResult.BlankName
    }

    /** Renames an existing user-created preset (starter presets cannot be renamed). */
    fun renameSmartCollection(
        presetId: String,
        newName: String,
        nowMs: Long = clock(),
    ): Boolean {
        if (presetId in InventorySmartCollectionStore.STARTER_IDS) return false
        val cleanName = InventorySmartCollectionStore.normalizePresetName(newName) ?: return false
        var renamed: Boolean? = null
        val bound = smartCollectionSnapshotStore.mutate { current ->
            var changed = false
            val updated = current.userPresets.map { preset ->
                if (preset.id == presetId && !preset.isStarter) {
                    changed = true
                    preset.copy(name = cleanName, updatedAtMs = nowMs)
                } else {
                    preset
                }
            }
            if (renamed == null) {
                renamed = changed
            }
            if (!changed) current else current.copy(userPresets = updated)
        }
        return bound && (renamed == true)
    }

    /** Deletes a user-created preset (starter presets cannot be deleted). */
    fun deleteSmartCollection(presetId: String): Boolean {
        if (presetId in InventorySmartCollectionStore.STARTER_IDS) return false
        var deleted: Boolean? = null
        val bound = smartCollectionSnapshotStore.mutate { current ->
            val filtered = current.userPresets.filterNot { it.id == presetId }
            val changed = filtered.size != current.userPresets.size
            if (deleted == null) {
                deleted = changed
            }
            if (!changed) current else current.copy(userPresets = filtered)
        }
        return bound && (deleted == true)
    }

    /** Updates tags and optional [colorLabel] for [targetId] in the bound account scope. */
    fun setItemTags(
        targetId: UUID,
        tags: List<String>,
        colorLabel: InventoryColorLabel?,
    ) {
        val normalized = InventoryItemTagEntry(tags = tags, colorLabel = colorLabel).normalized()
        val _ = itemTagSnapshotStore.mutate { current ->
            val mutable = LinkedHashMap(current.entries)
            if (normalized.isEmpty) {
                if (mutable.remove(targetId) == null) return@mutate current
            } else {
                mutable[targetId] = normalized
            }
            InventoryItemTagSnapshot(entries = mutable)
        }
    }

    /** Lazily prunes orphaned local item/folder tags for permanently deleted [deletedIds]. */
    fun pruneOrphanedTags(deletedIds: Collection<UUID>) {
        if (deletedIds.isEmpty()) return
        val toRemove = deletedIds.toSet()
        val _ = itemTagSnapshotStore.mutate { current ->
            if (current.entries.isEmpty()) return@mutate current
            val mutable = LinkedHashMap(current.entries)
            var removed = false
            for (id in toRemove) {
                if (mutable.remove(id) != null) {
                    removed = true
                }
            }
            if (!removed) current else InventoryItemTagSnapshot(entries = mutable)
        }
    }
}
