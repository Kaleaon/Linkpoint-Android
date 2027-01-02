package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.data.DemoHygieneEntry
import app.linkpoint.viewer.data.InventoryHygieneScanner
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    private val _state = MutableStateFlow(ShoppingWishlistUiState())
    val state: StateFlow<ShoppingWishlistUiState> = _state.asStateFlow()

    private val snapshotStore = AsyncAccountSnapshotStore(
        loadFromDisk = store::load,
        saveToDisk = store::save,
        clearAccountOnDisk = store::clearAccount,
        clearGridOnDisk = store::clearGrid,
        matchesGrid = ShoppingWishlistStore::matchesGrid,
        currentSnapshot = { ShoppingWishlistSnapshot(items = _state.value.items) },
        publishSnapshot = { snapshot, _ ->
            _state.update { it.copy(items = snapshot.items) }
        },
        onAccountCleared = {
            _state.update {
                it.copy(
                    items = emptyList(),
                    pendingPurchaseConfirmation = null,
                )
            }
        },
        onDehydrated = {
            _state.update { it.copy(items = emptyList()) }
        },
        onReset = {
            _state.value = ShoppingWishlistUiState()
        },
        scope = scope,
        ioDispatcher = ioDispatcher,
    )

    val isAccountBound: Boolean
        get() = snapshotStore.isAccountBound

    /**
     * Binds [accountScope] without reading persisted wishlist items from disk in async mode,
     * cancelling any in-flight hydration and clearing stale prior-account state on account change.
     */
    fun bindAccount(accountScope: String) {
        snapshotStore.bindAccount(
            accountScope = accountScope,
            onBeforeHydrateSync = {
                _state.update { it.copy(pendingPurchaseConfirmation = null) }
            },
        )
    }

    /**
     * Idempotently hydrates persisted wishlist items for the bound account asynchronously when a
     * [scope] is provided. Discards stale results if the bound account changes, resets, or is
     * trimmed while in-flight, and replays queued local mutations onto the loaded disk snapshot.
     */
    fun ensureHydrated() {
        snapshotStore.ensureHydrated()
    }

    /**
     * Trims idle shopping wishlist memory according to [tier] without deleting persisted files.
     * On [MemoryTrimTier.AGGRESSIVE], dehydrates closed drawer items back to an unhydrated state
     * so they reload from disk on next open.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        if (!tier.isAggressive) return
        synchronized(snapshotStore.lock) {
            val current = _state.value
            if (current.drawerOpen || current.pendingPurchaseConfirmation != null) {
                return
            }
            snapshotStore.dehydrate()
        }
    }

    /** Clears bound account scope and in-memory state on logout or disconnect. */
    fun reset() {
        snapshotStore.reset()
    }

    /** Evicts in-memory state and queued saves for [accountScope] without performing disk I/O. */
    internal fun evictAccountInMemory(accountScope: String) {
        snapshotStore.evictAccountInMemory(accountScope)
    }

    /** Evicts in-memory state if [accountScope] is bound and deletes persisted wishlist files for it. */
    fun clearAccount(accountScope: String) {
        snapshotStore.clearAccount(accountScope)
    }

    /**
     * Evicts in-memory state synchronously and awaits deletion of persisted wishlist files for
     * [accountScope] on the serialized I/O dispatcher when configured.
     */
    suspend fun clearAccountAndAwait(accountScope: String) {
        snapshotStore.clearAccountAndAwait(accountScope)
    }

    /** Evicts in-memory state if the bound account belongs to [gridCacheKey] and purges grid storage. */
    fun clearGrid(gridCacheKey: String) {
        snapshotStore.clearGrid(gridCacheKey)
    }

    /**
     * Evicts in-memory state synchronously and awaits purging of persisted wishlist files for
     * [gridCacheKey] on the serialized I/O dispatcher when configured.
     */
    suspend fun clearGridAndAwait(gridCacheKey: String) {
        snapshotStore.clearGridAndAwait(gridCacheKey)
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
        saleEndsAtMs: Long? = null,
        reminderLeadTimeMinutes: Int? = null,
        linkedHuntStopId: String? = null,
    ): ShoppingWishlistItem {
        val itemId = UUID.randomUUID().toString()
        val now = clock()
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
                nowMs = now,
                id = itemId,
                saleEndsAtMs = saleEndsAtMs,
                reminderLeadTimeMinutes = reminderLeadTimeMinutes,
                linkedHuntStopId = linkedHuntStopId,
            )
            if (result == null) {
                result = item
            }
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
            nowMs = now,
            id = itemId,
            saleEndsAtMs = saleEndsAtMs,
            reminderLeadTimeMinutes = reminderLeadTimeMinutes,
            linkedHuntStopId = linkedHuntStopId,
        ).second
    }

    /** Sets or clears a weekend sale deadline and reminder lead time for [itemId]. */
    fun setSaleCountdown(
        itemId: String,
        saleEndsAtMs: Long?,
        reminderLeadTimeMinutes: Int? = ShoppingWishlistItem.DEFAULT_REMINDER_LEAD_TIME_MINUTES,
    ) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.setSaleCountdown(
                snapshot = snap,
                itemId = itemId,
                saleEndsAtMs = saleEndsAtMs,
                reminderLeadTimeMinutes = reminderLeadTimeMinutes,
                nowMs = now,
            )
        }
    }

    fun setDecision(itemId: String, decision: WishlistDecision) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.setDecision(snap, itemId, decision, nowMs = now)
        }
    }

    fun setCategory(itemId: String, category: String) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.setCategory(snap, itemId, category, nowMs = now)
        }
    }

    fun linkDemo(itemId: String, demoId: String?, isFolder: Boolean, demoName: String?) {
        val now = clock()
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.linkDemo(
                snapshot = snap,
                itemId = itemId,
                demoId = demoId,
                isFolder = isFolder,
                demoName = demoName,
                nowMs = now,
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

    fun restoreItem(item: ShoppingWishlistItem, index: Int) {
        val _ = mutateSnapshot { snap ->
            ShoppingWishlistReducer.restoreItem(snap, item, index)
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
        if (!snapshotStore.isAsyncMode || snapshotStore.isBoundAccountHydrated()) {
            var matched: ShoppingWishlistItem? = null
            snapshotStore.runAfterHydration { hydratedSnap ->
                val found = ShoppingWishlistReducer.findMatchingForPurchase(
                    items = hydratedSnap.items,
                    vendorObjectId = vendorObjectId,
                    objectName = objectName,
                    salePrice = salePrice,
                )
                if (found != null) {
                    _state.update { it.copy(pendingPurchaseConfirmation = found) }
                    matched = found
                }
            }
            return matched
        }

        val optimisticMatch = ShoppingWishlistReducer.findMatchingForPurchase(
            items = _state.value.items,
            vendorObjectId = vendorObjectId,
            objectName = objectName,
            salePrice = salePrice,
        )
        if (optimisticMatch != null) {
            _state.update { it.copy(pendingPurchaseConfirmation = optimisticMatch) }
            return optimisticMatch
        }

        snapshotStore.runAfterHydration { hydratedSnap ->
            val found = ShoppingWishlistReducer.findMatchingForPurchase(
                items = hydratedSnap.items,
                vendorObjectId = vendorObjectId,
                objectName = objectName,
                salePrice = salePrice,
            ) ?: return@runAfterHydration
            _state.update { it.copy(pendingPurchaseConfirmation = found) }
        }
        return null
    }

    fun confirmMarkPurchased(itemId: String) {
        val linkedStopId = _state.value.items.firstOrNull { it.id == itemId }?.linkedHuntStopId
        setDecision(itemId, WishlistDecision.PURCHASED)
        if (!linkedStopId.isNullOrBlank()) {
            val _ = hopItineraryController.markHuntStopPrizeClaimedByStopId(linkedStopId, claimed = true)
        }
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
                    val _ = targets.add(InventoryTarget.Folder(folder))
                } else {
                    inventoryState.findItem(uuid)?.let { val _ = targets.add(InventoryTarget.Item(it)) }
                }
            } else {
                val item = inventoryState.findItem(uuid)
                if (item != null) {
                    val _ = targets.add(InventoryTarget.Item(item))
                } else {
                    inventoryState.folders[uuid]?.let { val _ = targets.add(InventoryTarget.Folder(it)) }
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
     * Scans [inventoryState] via [InventoryHygieneScanner] to find [DemoHygieneEntry] folders and
     * items linked to skipped/purchased wishlist items or matching purchased items and claimed
     * hunt stops. Preserves [DemoHygieneEntry.isLockedFromTrash] so callers never auto-trash worn
     * or protected demos.
     */
    fun findPostShoppingDemoCleanupEntries(
        inventoryState: InventoryState,
        activeWornItemIds: Set<UUID> = inventoryState.activeWornItemIds(),
    ): List<DemoHygieneEntry> {
        val report = InventoryHygieneScanner.scan(
            state = inventoryState,
            isCrawlComplete = false,
            activeWornItemIds = activeWornItemIds,
        )
        if (report.demoEntries.isEmpty()) return emptyList()

        val explicitDemoIds = HashSet<UUID>()
        val purchaseTokenSets = ArrayList<Pair<Set<String>, Set<String>>>()
        for (item in _state.value.items) {
            if (item.decision == WishlistDecision.SKIPPED || item.decision == WishlistDecision.PURCHASED) {
                item.linkedDemoId?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                    runCatching { UUID.fromString(raw) }.getOrNull()?.let { val _ = explicitDemoIds.add(it) }
                }
            }
            if (item.decision == WishlistDecision.PURCHASED) {
                val titleTokens = tokenize(item.title)
                val creatorTokens = tokenize(item.creatorName)
                if (titleTokens.isNotEmpty() || creatorTokens.isNotEmpty()) {
                    val _ = purchaseTokenSets.add(titleTokens to creatorTokens)
                }
            }
        }

        val huntTokenSets = ArrayList<Set<String>>()
        for (itinerary in hopItineraryController.state.value.itineraries) {
            for (stop in itinerary.stops) {
                if (!stop.prizeClaimed) continue
                val tokens = tokenize("${stop.title} ${stop.primSearchKeyword.orEmpty()}")
                if (tokens.isNotEmpty()) {
                    val _ = huntTokenSets.add(tokens)
                }
            }
        }

        if (explicitDemoIds.isEmpty() && purchaseTokenSets.isEmpty() && huntTokenSets.isEmpty()) {
            return emptyList()
        }

        return report.demoEntries.filter { entry ->
            if (entry.id in explicitDemoIds) return@filter true
            val entryText = "${entry.name} ${entry.folderBreadcrumb}"
            val matchesPurchase = purchaseTokenSets.any { (titleTokens, creatorTokens) ->
                scoreDemoName(entryText, titleTokens, creatorTokens) > 0
            }
            if (matchesPurchase) return@filter true
            huntTokenSets.any { tokens ->
                scoreDemoName(entryText, tokens, emptySet()) > 0
            }
        }
    }

    /**
     * Builds a safe bulk Move to Trash plan combining explicitly linked skipped/purchased demos
     * with [InventoryHygieneScanner] [DemoHygieneEntry] matches from completed purchases and
     * claimed hunt prizes. Always honors [DemoHygieneEntry.isLockedFromTrash] and delegates to
     * [InventoryActionLogic.planBulkDemoTrash] so worn or protected items are never trashed.
     */
    fun planPostShoppingDemoTrash(
        inventoryState: InventoryState,
        activeWornItemIds: Set<UUID> = inventoryState.activeWornItemIds(),
    ): InventoryActionLogic.DemoTrashPlan {
        val seenIds = HashSet<UUID>()
        val targets = ArrayList<InventoryTarget>()

        // 1. Include explicitly linked demos for SKIPPED / PURCHASED items (including any worn ones
        //    so planBulkDemoTrash accurately reports skippedWornCount).
        for (entry in _state.value.items) {
            if (entry.decision != WishlistDecision.SKIPPED && entry.decision != WishlistDecision.PURCHASED) {
                continue
            }
            val rawId = entry.linkedDemoId?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val uuid = runCatching { UUID.fromString(rawId) }.getOrNull() ?: continue
            if (!seenIds.add(uuid)) continue
            if (entry.linkedDemoIsFolder) {
                inventoryState.folders[uuid]?.let { val _ = targets.add(InventoryTarget.Folder(it)) }
                    ?: inventoryState.findItem(uuid)?.let { val _ = targets.add(InventoryTarget.Item(it)) }
            } else {
                inventoryState.findItem(uuid)?.let { val _ = targets.add(InventoryTarget.Item(it)) }
                    ?: inventoryState.folders[uuid]?.let { val _ = targets.add(InventoryTarget.Folder(it)) }
            }
        }

        // 2. Include unlocked DemoHygieneEntry matches from completed purchases and claimed hunt stops.
        val hygieneMatches = findPostShoppingDemoCleanupEntries(
            inventoryState = inventoryState,
            activeWornItemIds = activeWornItemIds,
        )
        for (demo in hygieneMatches) {
            if (demo.isLockedFromTrash) continue
            if (!seenIds.add(demo.id)) continue
            if (demo.isFolder) {
                val folder = demo.folder ?: inventoryState.folders[demo.id] ?: continue
                val _ = targets.add(InventoryTarget.Folder(folder))
            } else {
                val item = demo.item ?: inventoryState.findItem(demo.id) ?: continue
                val _ = targets.add(InventoryTarget.Item(item))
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
            if (!InventoryActionLogic.isDemoFolder(folder)) continue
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
            val score = scoreDemoName(folder.name, titleTokens, creatorTokens)
            if (score > 0) {
                val _ = results.add(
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
                if (!InventoryActionLogic.isDemoText(invItem.name) && !InventoryActionLogic.isDemoText(invItem.description)) {
                    continue
                }
                if (
                    inventoryState.isLibraryItem(invItem) ||
                    inventoryState.isItemInCurrentOutfit(invItem) ||
                    inventoryState.isItemInTrash(invItem)
                ) {
                    continue
                }
                val score = scoreDemoName("${invItem.name} ${invItem.description}", titleTokens, creatorTokens)
                if (score > 0) {
                    val _ = results.add(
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

        val nameComparator = LocaleCollation.stringComparator()
        return results
            .sortedWith(compareByDescending<WishlistDemoLinkCandidate> { it.score }.thenBy(nameComparator) { it.name })
            .take(limit.coerceAtLeast(1))
    }

    /** Lists all non-trashed, non-protected demo folders in [inventoryState] for manual picker fallback. */
    fun listAllDemoFolders(inventoryState: InventoryState): List<WishlistDemoLinkCandidate> {
        val trashId = inventoryState.trashFolderId()
        val nameComparator = LocaleCollation.stringComparator()
        return inventoryState.folders.values
            .asSequence()
            .filter { folder ->
                InventoryActionLogic.isDemoFolder(folder) &&
                    !folder.isProtectedDefault &&
                    !inventoryState.isProtectedFolder(folder.id) &&
                    !inventoryState.isLibraryFolder(folder.id) &&
                    !inventoryState.isCurrentOutfitFolder(folder.id) &&
                    folder.id != inventoryState.rootId &&
                    folder.id != inventoryState.libraryRootId &&
                    folder.id != trashId &&
                    !inventoryState.isFolderInTrash(folder.id)
            }
            .map { folder ->
                WishlistDemoLinkCandidate(
                    id = folder.id,
                    name = folder.name,
                    isFolder = true,
                    score = 0,
                )
            }
            .sortedWith(compareBy(nameComparator) { it.name })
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

    private fun mutateSnapshot(transform: (ShoppingWishlistSnapshot) -> ShoppingWishlistSnapshot): Boolean = snapshotStore.mutate(transform)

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
