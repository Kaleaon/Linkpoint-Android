package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.ShoppingWishlistReducer
import app.linkpoint.viewer.data.ShoppingWishlistSnapshot
import app.linkpoint.viewer.data.ShoppingWishlistStore
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.ui.InventoryActionLogic
import app.linkpoint.viewer.ui.InventoryTarget
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/** Candidate demo folder or item in inventory suggested for linking to a [ShoppingWishlistItem]. */
data class WishlistDemoLinkCandidate(
    val id: UUID,
    val name: String,
    val isFolder: Boolean,
    val score: Int,
)

/** Immutable UI state exposed by [ShoppingWishlistController]. */
data class ShoppingWishlistUiState(
    val items: List<ShoppingWishlistItem> = emptyList(),
    val drawerOpen: Boolean = false,
    val pendingPurchaseConfirmation: ShoppingWishlistItem? = null,
) {
    val buyItems: List<ShoppingWishlistItem>
        get() = items.filter { it.decision == WishlistDecision.BUY }

    val skippedOrPurchasedWithDemoCount: Int
        get() = items.count {
            (it.decision == WishlistDecision.SKIPPED || it.decision == WishlistDecision.PURCHASED) &&
                !it.linkedDemoId.isNullOrBlank()
        }
}

/**
 * Coordinates per-account/per-grid shopping wishlist state, vendor pinning, demo folder suggestions,
 * multi-stop Buy Tour export to [HopItineraryController], and safe bulk demo trash planning through
 * [InventoryActionLogic.planBulkDemoTrash].
 */
class ShoppingWishlistController(
    private val store: ShoppingWishlistStore,
    private val hopItineraryController: HopItineraryController,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class PendingSave(
        val accountScope: String,
        val snapshot: ShoppingWishlistSnapshot,
    )

    private val lock = Any()
    private val serializedIoDispatcher: CoroutineDispatcher? = scope?.let { ioDispatcher.limitedParallelism(1) }
    private var boundAccountScope: String? = null
    private var hydratedAccountScope: String? = null
    private var hydratingAccountScope: String? = null
    private var bindGeneration: Long = 0L
    private var locallyMutatedInGeneration: Boolean = false
    private var hydrationJob: Job? = null
    private val pendingSavesByScope = HashMap<String, PendingSave>()

    private val _state = MutableStateFlow(ShoppingWishlistUiState())
    val state: StateFlow<ShoppingWishlistUiState> = _state.asStateFlow()

    val isAccountBound: Boolean
        get() = synchronized(lock) { boundAccountScope != null }

    /**
     * Binds [accountScope] without reading persisted wishlist items from disk, cancelling any
     * in-flight hydration and clearing stale prior-account state on account change.
     */
    fun bindAccount(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) {
            reset()
            return
        }
        val coroutineScope = scope
        val dispatcher = serializedIoDispatcher
        if (coroutineScope == null || dispatcher == null) {
            synchronized(lock) {
                boundAccountScope = normalized
                bindGeneration++
                locallyMutatedInGeneration = false
                hydratedAccountScope = null
                hydrateSyncLocked(normalized)
                _state.update { it.copy(pendingPurchaseConfirmation = null) }
            }
            return
        }

        synchronized(lock) {
            val accountChanged = boundAccountScope == null || !boundAccountScope.equals(normalized, ignoreCase = true)
            boundAccountScope = normalized
            bindGeneration++
            locallyMutatedInGeneration = false
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountScope = null
            if (accountChanged) {
                hydratedAccountScope = null
                _state.update {
                    it.copy(
                        items = emptyList(),
                        pendingPurchaseConfirmation = null,
                    )
                }
            }
        }
    }

    /**
     * Idempotently hydrates persisted wishlist items for the bound account (asynchronously on
     * [serializedIoDispatcher] when a [scope] is provided). Discards stale results if the bound
     * account changes, resets, or is trimmed while in-flight, and preserves newer local mutations.
     */
    fun ensureHydrated() {
        synchronized(lock) {
            ensureHydratedLocked()
        }
    }

    /**
     * Trims idle shopping wishlist memory according to [tier] without deleting persisted files.
     * On [MemoryTrimTier.AGGRESSIVE], dehydrates closed drawer items back to an unhydrated state
     * so they reload from disk on next open.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        if (!tier.isAggressive) return
        synchronized(lock) {
            val current = _state.value
            if (current.drawerOpen || current.pendingPurchaseConfirmation != null) {
                return
            }
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountScope = null
            hydratedAccountScope = null
            bindGeneration++
            locallyMutatedInGeneration = false
            _state.update { it.copy(items = emptyList()) }
        }
    }

    private fun ensureHydratedLocked() {
        val targetScope = boundAccountScope ?: return
        if (hydratedAccountScope == targetScope) return
        val coroutineScope = scope
        val dispatcher = serializedIoDispatcher
        if (coroutineScope == null || dispatcher == null) {
            hydrateSyncLocked(targetScope)
            return
        }
        if (hydrationJob?.isActive == true && hydratingAccountScope == targetScope) return
        hydrationJob?.cancel()
        val generation = bindGeneration
        hydratingAccountScope = targetScope
        hydrationJob = coroutineScope.launch(dispatcher) {
            val loaded = store.load(targetScope)
            synchronized(lock) {
                if (
                    bindGeneration != generation ||
                    boundAccountScope != targetScope ||
                    hydratingAccountScope != targetScope
                ) {
                    return@launch
                }
                hydratedAccountScope = targetScope
                hydratingAccountScope = null
                hydrationJob = null
                if (locallyMutatedInGeneration) return@launch
                _state.update { it.copy(items = loaded.items) }
            }
        }
    }

    private fun hydrateSyncLocked(targetScope: String) {
        if (hydratedAccountScope == targetScope) return
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountScope = null
        val loaded = store.load(targetScope)
        hydratedAccountScope = targetScope
        _state.update { it.copy(items = loaded.items) }
    }

    /** Clears bound account scope and in-memory state on logout or disconnect. */
    fun reset() {
        synchronized(lock) {
            resetLocked()
        }
    }

    /** Evicts in-memory state and queued saves for [accountScope] without performing disk I/O. */
    internal fun evictAccountInMemory(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
        }
    }

    /** Evicts in-memory state if [accountScope] is bound and deletes persisted wishlist files for it. */
    fun clearAccount(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
            val coroutineScope = scope
            val dispatcher = serializedIoDispatcher
            if (coroutineScope == null || dispatcher == null) {
                store.clearAccount(normalized)
            } else {
                val _ = coroutineScope.launch(dispatcher) {
                    store.clearAccount(normalized)
                }
            }
        }
    }

    /**
     * Evicts in-memory state synchronously and awaits deletion of persisted wishlist files for
     * [accountScope] on [serializedIoDispatcher] when configured.
     */
    suspend fun clearAccountAndAwait(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
        }
        val dispatcher = serializedIoDispatcher
        if (dispatcher == null) {
            store.clearAccount(normalized)
        } else {
            withContext(dispatcher) {
                store.clearAccount(normalized)
            }
        }
    }

    /** Evicts in-memory state if the bound account belongs to [gridCacheKey] and purges grid storage. */
    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            evictGridInMemoryLocked(safeGrid)
            val coroutineScope = scope
            val dispatcher = serializedIoDispatcher
            if (coroutineScope == null || dispatcher == null) {
                store.clearGrid(gridCacheKey)
            } else {
                val _ = coroutineScope.launch(dispatcher) {
                    store.clearGrid(gridCacheKey)
                }
            }
        }
    }

    /**
     * Evicts in-memory state synchronously and awaits purging of persisted wishlist files for
     * [gridCacheKey] on [serializedIoDispatcher] when configured.
     */
    suspend fun clearGridAndAwait(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            evictGridInMemoryLocked(safeGrid)
        }
        val dispatcher = serializedIoDispatcher
        if (dispatcher == null) {
            store.clearGrid(gridCacheKey)
        } else {
            withContext(dispatcher) {
                store.clearGrid(gridCacheKey)
            }
        }
    }

    private fun evictAccountInMemoryLocked(normalized: String) {
        val current = boundAccountScope
        if (current != null && current.equals(normalized, ignoreCase = true)) {
            resetLocked()
        }
        val _ = pendingSavesByScope.remove(scopeKey(normalized))
    }

    private fun evictGridInMemoryLocked(safeGrid: String) {
        val current = boundAccountScope
        if (current != null && ShoppingWishlistStore.matchesGrid(current, safeGrid)) {
            resetLocked()
        }
        val _ = pendingSavesByScope.entries.removeIf { (_, pending) ->
            ShoppingWishlistStore.matchesGrid(pending.accountScope, safeGrid)
        }
    }

    private fun resetLocked() {
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountScope = null
        hydratedAccountScope = null
        bindGeneration++
        locallyMutatedInGeneration = false
        boundAccountScope = null
        _state.value = ShoppingWishlistUiState()
    }

    fun openDrawer() {
        _state.update { it.copy(drawerOpen = true) }
        ensureHydrated()
    }

    fun dismissDrawer() {
        _state.update { it.copy(drawerOpen = false) }
    }

    /** Pins a vendor item (or updates an existing matching pin) and persists immediately when bound. */
    fun pinVendor(
        title: String,
        creatorName: String,
        priceLinden: Int,
        storeSlurl: String,
        regionName: String,
        x: Int = SlurlParser.DEFAULT_X,
        y: Int = SlurlParser.DEFAULT_Y,
        z: Int = SlurlParser.DEFAULT_Z,
        gridScope: String = "",
        category: String? = null,
        vendorObjectId: String? = null,
    ): ShoppingWishlistItem {
        var result: ShoppingWishlistItem? = null
        val _ = mutateSnapshot { snap ->
            val (next, item) = ShoppingWishlistReducer.pinOrUpdateItem(
                snapshot = snap,
                title = title,
                creatorName = creatorName,
                priceLinden = priceLinden,
                storeSlurl = storeSlurl,
                regionName = regionName,
                x = x,
                y = y,
                z = z,
                gridScope = gridScope,
                category = category,
                vendorObjectId = vendorObjectId,
                nowMs = clock(),
            )
            result = item
            next
        }
        return result ?: ShoppingWishlistReducer.pinOrUpdateItem(
            snapshot = ShoppingWishlistSnapshot(),
            title = title,
            creatorName = creatorName,
            priceLinden = priceLinden,
            storeSlurl = storeSlurl,
            regionName = regionName,
            x = x,
            y = y,
            z = z,
            gridScope = gridScope,
            category = category,
            vendorObjectId = vendorObjectId,
            nowMs = clock(),
        ).second
    }

    fun setDecision(itemId: String, decision: WishlistDecision) {
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.setDecision(snap, itemId, decision, nowMs = clock())
        }
    }

    fun setCategory(itemId: String, category: String) {
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.setCategory(snap, itemId, category, nowMs = clock())
        }
    }

    fun linkDemo(itemId: String, demoId: String?, isFolder: Boolean, demoName: String?) {
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.linkDemo(
                snapshot = snap,
                itemId = itemId,
                demoId = demoId,
                isFolder = isFolder,
                demoName = demoName,
                nowMs = clock(),
            )
        }
    }

    fun removeItem(itemId: String) {
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.removeItem(snap, itemId)
        }
        _state.update { current ->
            if (current.pendingPurchaseConfirmation?.id == itemId) {
                current.copy(pendingPurchaseConfirmation = null)
            } else {
                current
            }
        }
    }

    /**
     * Checks whether a completed purchase from `ObjectBuySheet` or `LindenPaymentModal` matches a
     * non-purchased wishlist entry and stages a confirmation prompt to mark it [WishlistDecision.PURCHASED].
     */
    fun onVendorPurchased(
        vendorObjectId: String?,
        objectName: String,
        salePrice: Int?,
    ): ShoppingWishlistItem? {
        synchronized(lock) {
            val activeScope = boundAccountScope
            if (activeScope != null && hydratedAccountScope != activeScope) {
                if (scope == null || serializedIoDispatcher == null) {
                    hydrateSyncLocked(activeScope)
                } else {
                    ensureHydratedLocked()
                }
            }
        }
        val matched = ShoppingWishlistReducer.findMatchingForPurchase(
            items = _state.value.items,
            vendorObjectId = vendorObjectId,
            objectName = objectName,
            salePrice = salePrice,
        ) ?: return null
        _state.update { it.copy(pendingPurchaseConfirmation = matched) }
        return matched
    }

    fun confirmMarkPurchased(itemId: String) {
        setDecision(itemId, WishlistDecision.PURCHASED)
        _state.update { current ->
            if (current.pendingPurchaseConfirmation?.id == itemId) {
                current.copy(pendingPurchaseConfirmation = null)
            } else {
                current
            }
        }
    }

    fun dismissPurchaseConfirmation() {
        _state.update { it.copy(pendingPurchaseConfirmation = null) }
    }

    /**
     * Creates or refreshes a multi-stop [HopItinerary] in [HopItineraryController] containing all
     * [WishlistDecision.BUY] entries in order and activates it for teleport touring.
     *
     * Returns the created/updated [HopItinerary], or `null` when there are no `BUY` items with
     * valid destination coordinates/SLURLs.
     */
    fun launchBuyTour(tourName: String = DEFAULT_BUY_TOUR_NAME): HopItinerary? {
        val buyStops = _state.value.buyItems.mapNotNull(::toHopStop)
        if (buyStops.isEmpty()) return null

        val cleanTourName = tourName.trim().ifEmpty { DEFAULT_BUY_TOUR_NAME }
        return hopItineraryController.replaceAndStartItinerary(cleanTourName, buyStops)
    }

    /**
     * Builds a safe bulk Move to Trash plan for all linked demo folders and items belonging to
     * [WishlistDecision.SKIPPED] and [WishlistDecision.PURCHASED] wishlist entries.
     *
     * Always delegates to [InventoryActionLogic.planBulkDemoTrash] so actively worn items,
     * folders containing worn descendants, Current Outfit links, Library items, and protected
     * folders are never trashed.
     */
    fun planSkippedDemoTrash(
        inventoryState: InventoryState,
        activeWornItemIds: Set<UUID> = inventoryState.activeWornItemIds(),
    ): InventoryActionLogic.DemoTrashPlan {
        val seenIds = HashSet<UUID>()
        val targets = ArrayList<InventoryTarget>()
        val itemsById = inventoryState.items.values.flatten().associateBy { it.id }
        for (entry in _state.value.items) {
            if (entry.decision != WishlistDecision.SKIPPED && entry.decision != WishlistDecision.PURCHASED) {
                continue
            }
            val rawId = entry.linkedDemoId?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val uuid = runCatching { UUID.fromString(rawId) }.getOrNull() ?: continue
            if (!seenIds.add(uuid)) continue
            if (entry.linkedDemoIsFolder) {
                val folder = inventoryState.folders[uuid]
                if (folder != null) {
                    targets.add(InventoryTarget.Folder(folder))
                } else {
                    itemsById[uuid]?.let { targets.add(InventoryTarget.Item(it)) }
                }
            } else {
                val item = itemsById[uuid]
                if (item != null) {
                    targets.add(InventoryTarget.Item(item))
                } else {
                    inventoryState.folders[uuid]?.let { targets.add(InventoryTarget.Folder(it)) }
                }
            }
        }
        return InventoryActionLogic.planBulkDemoTrash(
            state = inventoryState,
            targets = targets,
            activeWornItemIds = activeWornItemIds,
        )
    }

    /**
     * Suggests candidate demo folders (and demo items not inside a demo folder) from
     * [inventoryState] matching [item]'s creator name or title tokens, ranked by match strength.
     */
    fun suggestDemoCandidates(
        item: ShoppingWishlistItem,
        inventoryState: InventoryState,
        limit: Int = MAX_DEMO_SUGGESTIONS,
    ): List<WishlistDemoLinkCandidate> {
        val titleTokens = tokenize(item.title)
        val creatorTokens = tokenize(item.creatorName)
        val trashId = inventoryState.trashFolderId()
        val results = ArrayList<WishlistDemoLinkCandidate>()

        for (folder in inventoryState.folders.values) {
            if (
                folder.isProtectedDefault ||
                inventoryState.isProtectedFolder(folder.id) ||
                inventoryState.isLibraryFolder(folder.id) ||
                inventoryState.isCurrentOutfitFolder(folder.id) ||
                folder.id == inventoryState.rootId ||
                folder.id == inventoryState.libraryRootId ||
                folder.id == trashId ||
                inventoryState.isFolderInTrash(folder.id)
            ) {
                continue
            }
            if (!InventoryActionLogic.isDemoFolder(folder)) continue
            val score = scoreDemoName(folder.name, titleTokens, creatorTokens)
            if (score > 0) {
                results.add(
                    WishlistDemoLinkCandidate(
                        id = folder.id,
                        name = folder.name,
                        isFolder = true,
                        score = score + 10,
                    ),
                )
            }
        }

        for (folderItems in inventoryState.items.values) {
            for (invItem in folderItems) {
                if (
                    inventoryState.isLibraryItem(invItem) ||
                    inventoryState.isItemInCurrentOutfit(invItem) ||
                    inventoryState.isItemInTrash(invItem)
                ) {
                    continue
                }
                if (!InventoryActionLogic.isDemoText(invItem.name) && !InventoryActionLogic.isDemoText(invItem.description)) {
                    continue
                }
                val score = scoreDemoName("${invItem.name} ${invItem.description}", titleTokens, creatorTokens)
                if (score > 0) {
                    results.add(
                        WishlistDemoLinkCandidate(
                            id = invItem.id,
                            name = invItem.name,
                            isFolder = false,
                            score = score,
                        ),
                    )
                }
            }
        }

        return results
            .sortedWith(compareByDescending<WishlistDemoLinkCandidate> { it.score }.thenBy { it.name.lowercase(Locale.US) })
            .take(limit.coerceAtLeast(1))
    }

    /** Lists all non-trashed, non-protected demo folders in [inventoryState] for manual picker fallback. */
    fun listAllDemoFolders(inventoryState: InventoryState): List<WishlistDemoLinkCandidate> {
        val trashId = inventoryState.trashFolderId()
        return inventoryState.folders.values
            .asSequence()
            .filter { folder ->
                !folder.isProtectedDefault &&
                    !inventoryState.isProtectedFolder(folder.id) &&
                    !inventoryState.isLibraryFolder(folder.id) &&
                    !inventoryState.isCurrentOutfitFolder(folder.id) &&
                    folder.id != inventoryState.rootId &&
                    folder.id != inventoryState.libraryRootId &&
                    folder.id != trashId &&
                    !inventoryState.isFolderInTrash(folder.id) &&
                    InventoryActionLogic.isDemoFolder(folder)
            }
            .map { folder ->
                WishlistDemoLinkCandidate(
                    id = folder.id,
                    name = folder.name,
                    isFolder = true,
                    score = 0,
                )
            }
            .sortedBy { it.name.lowercase(Locale.US) }
            .toList()
    }

    private fun toHopStop(item: ShoppingWishlistItem): HopItineraryStop? {
        val rawSlurl = item.resolvedSlurl()
        val parsed = rawSlurl.takeIf { it.isNotEmpty() }?.let(SlurlParser::parse)
        val region = parsed?.region?.takeIf { it.isNotBlank() } ?: item.regionName.trim()
        if (region.isEmpty()) return null
        val x = parsed?.x ?: item.x
        val y = parsed?.y ?: item.y
        val z = parsed?.z ?: item.z
        val gridScope = item.gridScope.trim().ifEmpty { parsed?.gridHost?.trim().orEmpty() }
        val canonicalSlurl = rawSlurl.ifEmpty {
            HopTourShareCodec.canonicalSlurl(
                regionName = region,
                x = x,
                y = y,
                z = z,
                gridHost = gridScope.takeIf { it.contains('.') || it.contains(':') },
            )
        }
        return HopItineraryStop(
            title = item.title.ifBlank { region },
            regionName = region,
            x = x,
            y = y,
            z = z,
            slurl = canonicalSlurl,
            gridScope = gridScope,
        )
    }

    private fun mutateSnapshot(transform: (ShoppingWishlistSnapshot) -> ShoppingWishlistSnapshot): Boolean = synchronized(lock) {
        val accountScope = boundAccountScope ?: return false
        if (scope == null || serializedIoDispatcher == null) {
            hydrateSyncLocked(accountScope)
        }
        val currentSnap = ShoppingWishlistSnapshot(items = _state.value.items)
        val nextSnap = transform(currentSnap)
        if (nextSnap == currentSnap) return true
        locallyMutatedInGeneration = true
        _state.update { it.copy(items = nextSnap.items) }
        persistSnapshotLocked(accountScope, nextSnap)
        true
    }

    private fun persistSnapshotLocked(accountScope: String, snapshot: ShoppingWishlistSnapshot) {
        val coroutineScope = scope
        val dispatcher = serializedIoDispatcher
        if (coroutineScope == null || dispatcher == null) {
            store.save(accountScope, snapshot)
            return
        }
        val key = scopeKey(accountScope)
        val alreadyQueued = pendingSavesByScope.containsKey(key)
        pendingSavesByScope[key] = PendingSave(accountScope = accountScope, snapshot = snapshot)
        if (alreadyQueued) return
        val _ = coroutineScope.launch(dispatcher) {
            val pending = synchronized(lock) {
                pendingSavesByScope.remove(key)
            } ?: return@launch
            store.save(pending.accountScope, pending.snapshot)
        }
    }

    private fun scopeKey(accountScope: String): String = accountScope.trim().lowercase(Locale.US)

    companion object {
        const val DEFAULT_BUY_TOUR_NAME: String = "Shopping Buy Tour"
        const val MAX_DEMO_SUGGESTIONS: Int = 8

        private val TOKEN_SPLIT_REGEX = Regex("""[^a-z0-9]+""")
        private val STOP_WORDS = setOf("demo", "the", "and", "for", "with", "fatpack", "pack", "try", "me")

        private fun tokenize(raw: String): Set<String> = raw.lowercase(Locale.US)
            .split(TOKEN_SPLIT_REGEX)
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()

        private fun scoreDemoName(
            candidateText: String,
            titleTokens: Set<String>,
            creatorTokens: Set<String>,
        ): Int {
            val lower = candidateText.lowercase(Locale.US)
            var score = 0
            for (token in titleTokens) {
                if (lower.contains(token)) score += 20
            }
            for (token in creatorTokens) {
                if (lower.contains(token)) score += 15
            }
            return score
        }
    }
}
