package app.linkpoint.core

import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.PartialBatchCreateLinksException
import app.linkpoint.core.inventory.PartialBatchDeleteException
import app.linkpoint.core.inventory.PartialBatchUpdateItemPropertiesException
import app.linkpoint.core.model.CofSyncFailureKind
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.WearableLayerOrderCodec
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID
import java.util.logging.Logger

/**
 * Structured result of a Current Outfit Folder (COF) mutation.
 *
 * Separates full completion ([succeeded]) from whether any server-side COF state
 * changed ([serverStateChanged]) so callers can still patch stackable layer order
 * and trigger SSA baking after partial failures while reporting sync errors.
 */
internal data class CofMutationOutcome(
    val succeeded: Boolean,
    val serverStateChanged: Boolean,
) {
    fun combine(other: CofMutationOutcome): CofMutationOutcome = CofMutationOutcome(
        succeeded = succeeded && other.succeeded,
        serverStateChanged = serverStateChanged || other.serverStateChanged,
    )

    companion object {
        val NO_OP_SUCCESS: CofMutationOutcome = CofMutationOutcome(succeeded = true, serverStateChanged = false)
        val NO_OP_FAILURE: CofMutationOutcome = CofMutationOutcome(succeeded = false, serverStateChanged = false)

        fun combine(
            first: CofMutationOutcome,
            second: CofMutationOutcome,
        ): CofMutationOutcome = first.combine(second)
    }
}

/**
 * Serialized Current Outfit Folder (COF) sync coordinator owned by [ViewerSession].
 *
 * All COF reads and link mutations acquire [mutex], fetch an unloaded COF before
 * reading or mutating entries, propagate server errors from [InventoryRepository.createLink]
 * and [InventoryRepository.deleteItem], never fabricate random link UUIDs on failure,
 * and mark COF stale for re-fetch when any server write fails.
 */
internal class CofSyncCoordinator(
    private val mutex: Mutex? = null,
    private val currentCofId: () -> UUID?,
    private val inventoryFlow: MutableStateFlow<InventoryState>,
    private val fetchFolder: suspend (UUID) -> Unit,
    private val refreshFolder: suspend (UUID) -> Unit = fetchFolder,
    private val repositoryProvider: () -> InventoryRepository,
    private val onSyncFailure: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
    private val onSyncFailureReason: ((reason: SessionNoticeReason, message: String, cause: Throwable?) -> Unit)? = null,
    private val onUpdatedCategoryVersions: (Map<String, Int>) -> Unit = {},
    private val canFetchCof: () -> Boolean = { false },
    private val onLocalInventoryIdsCreated: (Collection<UUID>) -> Unit = {},
    private val updateInventory: (((InventoryState) -> InventoryState) -> Unit) = { transform ->
        inventoryFlow.update(transform)
    },
    private val onItemsAddedToFolder: (folderId: UUID, itemIds: Collection<UUID>) -> Unit = { _, _ -> },
    private val onItemsRemovedFromFolder: (folderId: UUID, itemIds: Collection<UUID>) -> Unit = { _, _ -> },
    private val onCofVersionStale: () -> Unit = {},
    private val maxCofLoadAttempts: Int = DEFAULT_MAX_COF_LOAD_ATTEMPTS,
    private val cofLoadRetryDelayMs: Long = DEFAULT_COF_LOAD_RETRY_DELAY_MS,
) {
    private suspend inline fun <T> withOptionalLock(block: suspend () -> T): T = if (mutex != null) mutex.withLock { block() } else block()

    private fun reportSyncFailure(
        kind: CofSyncFailureKind,
        message: String,
        cause: Throwable?,
    ) {
        onSyncFailureReason?.invoke(SessionNoticeReason.CofSyncFailed(kind), message, cause)
        onSyncFailure(message, cause)
    }

    /** Ensure [cofId] is loaded in [inventoryFlow]. */
    suspend fun ensureCofLoaded(cofId: UUID): Boolean = withOptionalLock {
        ensureCofLoadedLocked(cofId)
    }

    /**
     * Remove specific COF link item IDs in a serialized transaction.
     * Fetches COF first if unloaded. Leaves local entries untouched if server deletion
     * returns `false` or throws, marking COF stale and notifying [onSyncFailure].
     */
    suspend fun removeLinksByIds(
        cofId: UUID,
        linkItemIds: List<UUID>,
    ): CofMutationOutcome = withOptionalLock {
        if (linkItemIds.isEmpty()) return@withOptionalLock CofMutationOutcome.NO_OP_SUCCESS
        if (!ensureCofLoadedLocked(cofId, notifyOnFailure = true)) return@withOptionalLock CofMutationOutcome.NO_OP_FAILURE
        removeLinksByIdsLocked(cofId, linkItemIds)
    }

    /**
     * Remove COF entries matching any ID in [targetOrLinkIds] (by entry `id` or `AT_LINK.assetId`).
     * Fetches COF first if unloaded before scanning COF entries.
     */
    suspend fun removeLinksMatching(
        cofId: UUID,
        targetOrLinkIds: Set<UUID>,
    ): CofMutationOutcome = withOptionalLock {
        if (targetOrLinkIds.isEmpty()) return@withOptionalLock CofMutationOutcome.NO_OP_SUCCESS
        removeLinksMatchingLocked(cofId, targetOrLinkIds)
    }

    /**
     * Resolve `FT_CURRENT_OUTFIT` on demand and remove COF entries matching any ID in
     * [targetOrLinkIds] (by entry `id` or `AT_LINK.assetId`).
     * Fetches COF first if unloaded before scanning COF entries.
     */
    suspend fun removeLinksMatching(
        targetOrLinkIds: Set<UUID>,
    ): CofMutationOutcome = withOptionalLock {
        if (targetOrLinkIds.isEmpty()) return@withOptionalLock CofMutationOutcome.NO_OP_SUCCESS
        val cofId = resolveCofIdLocked() ?: return@withOptionalLock CofMutationOutcome.NO_OP_FAILURE
        removeLinksMatchingLocked(cofId, targetOrLinkIds)
    }

    private suspend fun removeLinksMatchingLocked(
        cofId: UUID,
        targetOrLinkIds: Set<UUID>,
    ): CofMutationOutcome {
        if (!ensureCofLoadedLocked(cofId, notifyOnFailure = true)) return CofMutationOutcome.NO_OP_FAILURE
        val matchingIds =
            inventoryFlow.value.items[cofId]
                .orEmpty()
                .filter { entry ->
                    entry.id in targetOrLinkIds ||
                        (entry.assetType == ViewerSession.AT_LINK && entry.assetId in targetOrLinkIds)
                }.map { it.id }
        return removeLinksByIdsLocked(cofId, matchingIds)
    }

    /**
     * Remove COF `AT_LINK_FOLDER` base-outfit entries targeting any folder ID in [deletedFolderIds].
     * Fetches COF first if unloaded before scanning COF entries.
     */
    suspend fun removeFolderLinksMatching(
        deletedFolderIds: Set<UUID>,
    ): CofMutationOutcome = withOptionalLock {
        if (deletedFolderIds.isEmpty()) return@withOptionalLock CofMutationOutcome.NO_OP_SUCCESS
        val cofId = resolveCofIdLocked() ?: return@withOptionalLock CofMutationOutcome.NO_OP_SUCCESS
        if (!ensureCofLoadedLocked(cofId, notifyOnFailure = true)) return@withOptionalLock CofMutationOutcome.NO_OP_FAILURE
        val matchingIds =
            inventoryFlow.value.items[cofId]
                .orEmpty()
                .filter { entry ->
                    entry.assetType == ViewerSession.AT_LINK_FOLDER &&
                        entry.assetId != null &&
                        entry.assetId in deletedFolderIds
                }.map { it.id }
        if (matchingIds.isEmpty()) return@withOptionalLock CofMutationOutcome.NO_OP_SUCCESS
        removeLinksByIdsLocked(cofId, matchingIds)
    }

    /**
     * Policy for updating the Current Outfit Folder's `AT_LINK_FOLDER` base-outfit marker during
     * [syncAddItems].
     */
    sealed interface BaseOutfitUpdate {
        /** Leave existing `AT_LINK_FOLDER` entries unchanged. */
        data object Preserve : BaseOutfitUpdate

        /** Remove all existing `AT_LINK_FOLDER` entries without creating a replacement link. */
        data object Clear : BaseOutfitUpdate

        /**
         * Replace existing `AT_LINK_FOLDER` entries with a link to [folder].
         * If [folder] is invalid (COF itself, a library folder, or Trash/in Trash), this is
         * treated as [Clear] so no stale folder link remains.
         */
        data class Replace(val folder: InventoryFolder) : BaseOutfitUpdate
    }

    /**
     * Atomically load an unloaded COF, delete links for [replacedItemIds],
     * create new `AT_LINK` entries for [itemsToLink], and update the
     * `AT_LINK_FOLDER` base-outfit marker according to [baseOutfitUpdate].
     *
     * Never fabricates a random UUID on `createLink` failure and never removes local entries
     * when `deleteItem` fails. Marks COF stale and reports errors via [onSyncFailure].
     */
    suspend fun syncAddItems(
        itemsToLink: List<InventoryItem>,
        replacedItemIds: Set<UUID> = emptySet(),
        baseOutfitUpdate: BaseOutfitUpdate = BaseOutfitUpdate.Preserve,
        wearableOrderDescriptions: Map<UUID, String> = emptyMap(),
        onCofMutated: (() -> Unit)? = null,
    ): CofMutationOutcome = withOptionalLock {
        val cofId = resolveCofIdLocked() ?: return@withOptionalLock CofMutationOutcome.NO_OP_FAILURE
        if (!ensureCofLoadedLocked(cofId, notifyOnFailure = true)) return@withOptionalLock CofMutationOutcome.NO_OP_FAILURE

        var allSucceeded = true
        val inv = inventoryFlow.value
        val effectiveBaseOutfitFolder: InventoryFolder?
        val shouldClearBaseOutfitLinks: Boolean
        when (baseOutfitUpdate) {
            BaseOutfitUpdate.Preserve -> {
                effectiveBaseOutfitFolder = null
                shouldClearBaseOutfitLinks = false
            }

            BaseOutfitUpdate.Clear -> {
                effectiveBaseOutfitFolder = null
                shouldClearBaseOutfitLinks = true
            }

            is BaseOutfitUpdate.Replace -> {
                val candidate = baseOutfitUpdate.folder
                val isValidBaseOutfitFolder =
                    candidate.id != cofId &&
                        !inv.isCurrentOutfitFolder(candidate.id) &&
                        !inv.isLibraryFolder(candidate.id) &&
                        candidate.typeDefault != 14 &&
                        candidate.id != inv.trashFolderId() &&
                        !inv.isFolderInTrash(candidate.id)
                effectiveBaseOutfitFolder = if (isValidBaseOutfitFolder) candidate else null
                shouldClearBaseOutfitLinks = true
            }
        }
        val existingCof = inv.items[cofId].orEmpty()
        val preservedBaseOutfitLinkId =
            if (shouldClearBaseOutfitLinks && effectiveBaseOutfitFolder != null) {
                existingCof.firstOrNull { cofEntry ->
                    cofEntry.assetType == ViewerSession.AT_LINK_FOLDER &&
                        cofEntry.assetId == effectiveBaseOutfitFolder.id
                }?.id
            } else {
                null
            }
        val needsNewBaseOutfitLink = effectiveBaseOutfitFolder != null && preservedBaseOutfitLinkId == null
        val staleBaseOutfitLinkIds = if (shouldClearBaseOutfitLinks) {
            existingCof.asSequence()
                .filter { cofEntry ->
                    cofEntry.assetType == ViewerSession.AT_LINK_FOLDER &&
                        cofEntry.id != preservedBaseOutfitLinkId
                }
                .map { it.id }
                .distinct()
                .toList()
        } else {
            emptyList()
        }
        val deferredBaseOutfitLinkIds = if (needsNewBaseOutfitLink) staleBaseOutfitLinkIds else emptyList()
        val deferredBaseOutfitLinkIdSet = deferredBaseOutfitLinkIds.toSet()
        val staleLinks = buildList {
            if (replacedItemIds.isNotEmpty()) {
                for (cofEntry in existingCof) {
                    if (cofEntry.id !in deferredBaseOutfitLinkIdSet &&
                        (
                            cofEntry.id in replacedItemIds ||
                                (cofEntry.assetType == ViewerSession.AT_LINK && cofEntry.assetId in replacedItemIds)
                            )
                    ) {
                        add(cofEntry.id)
                    }
                }
            }
            if (!needsNewBaseOutfitLink) {
                addAll(staleBaseOutfitLinkIds)
            }
        }.distinct()
        var serverStateChanged = false
        if (staleLinks.isNotEmpty()) {
            val removeOutcome = removeLinksByIdsLocked(cofId, staleLinks)
            if (removeOutcome.serverStateChanged) {
                serverStateChanged = true
            }
            if (!removeOutcome.succeeded) {
                allSucceeded = false
            }
        }

        val currentCof = inventoryFlow.value.items[cofId].orEmpty()
        val existingTargetIds = HashSet<UUID>()
        for (entry in currentCof) {
            existingTargetIds += entry.id
            if (entry.assetType == ViewerSession.AT_LINK && entry.assetId != null) {
                existingTargetIds += entry.assetId
            }
        }
        val nextLayerIndexBySlot = HashMap<WearableType, Int>()
        fun nextLayerIndexFor(slot: WearableType): Int {
            val current = nextLayerIndexBySlot.getOrPut(slot) {
                var count = 0
                var maxParsed = -1
                for (entry in currentCof) {
                    if (entry.assetType == ViewerSession.AT_LINK_FOLDER) continue
                    val entrySlot = inv.resolveWearableType(entry) ?: continue
                    if (entrySlot != slot) continue
                    count++
                    WearableLayerOrderCodec.parseForSlot(entry.description, slot)?.let { idx ->
                        if (idx > maxParsed) maxParsed = idx
                    }
                }
                maxOf(count, maxParsed + 1)
            }
            nextLayerIndexBySlot[slot] = current + 1
            return current
        }

        val pendingLinks = mutableListOf<PendingCofLink>()
        for (rawItem in itemsToLink) {
            val resolved = inv.resolveItem(rawItem)
            if (inv.isLibraryItem(resolved)) continue
            val targetId = inv.linkTargetId(rawItem)
            if (targetId in replacedItemIds) continue
            if (!existingTargetIds.add(targetId)) continue
            val effType = inv.effectiveAssetType(rawItem)
            val linkInvType = when (effType) {
                5, 13 -> 18
                ViewerSession.AT_GESTURE -> 20
                else -> resolved.invType
            }
            val wearableSlot = inv.resolveWearableType(rawItem)
            val linkDescription = if (wearableSlot != null && wearableSlot.allowsMultipleLayers) {
                wearableOrderDescriptions[targetId]
                    ?: WearableLayerOrderCodec.format(wearableSlot, nextLayerIndexFor(wearableSlot))
                    ?: resolved.description
            } else {
                resolved.description
            }
            pendingLinks += PendingCofLink(
                request = AisLinkRequest(
                    targetId = targetId.toString(),
                    assetType = ViewerSession.AT_LINK,
                    invType = linkInvType,
                    name = resolved.name,
                    description = linkDescription,
                ),
                targetId = targetId,
                flags = resolved.flags,
            )
        }
        val pendingBaseOutfitLink = if (needsNewBaseOutfitLink) {
            PendingCofLink(
                request = AisLinkRequest(
                    targetId = effectiveBaseOutfitFolder.id.toString(),
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    name = effectiveBaseOutfitFolder.name,
                    description = "",
                ),
                targetId = effectiveBaseOutfitFolder.id,
                flags = 0,
            ).also { pendingLinks += it }
        } else {
            null
        }
        var baseOutfitLinkConfirmed = false

        val repo = repositoryProvider()
        val beforeCofItemIds = inventoryFlow.value.items[cofId].orEmpty().mapTo(HashSet()) { it.id }
        val confirmedLinkIds = HashSet<UUID>()
        val unconfirmedLinks = mutableListOf<PendingCofLink>()
        val addedEntries = mutableListOf<InventoryItem>()
        var firstCreateError: Throwable? = null
        var anyCreateFailed = false
        var needsCofRefresh = false

        if (pendingLinks.isNotEmpty()) {
            var isPartialBatch = false
            var partialWas2xx = false
            val batchResult =
                try {
                    repo.createLinksWithVersions(cofId.toString(), pendingLinks.map { it.request })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PartialBatchCreateLinksException) {
                    isPartialBatch = true
                    val cause = e.firstError
                    if (cause is AisHttpException && cause.statusCode in 200..299) {
                        partialWas2xx = true
                        needsCofRefresh = true
                    } else {
                        if (firstCreateError == null) firstCreateError = cause
                        anyCreateFailed = true
                    }
                    e.partialResult
                } catch (e: AisHttpException) {
                    if (e.statusCode in 200..299) {
                        needsCofRefresh = true
                        unconfirmedLinks += pendingLinks
                    } else {
                        if (firstCreateError == null) firstCreateError = e
                        anyCreateFailed = true
                    }
                    null
                } catch (e: Exception) {
                    if (firstCreateError == null) firstCreateError = e
                    anyCreateFailed = true
                    null
                }
            if (batchResult != null) {
                if (batchResult.updatedCategoryVersions.isNotEmpty()) {
                    onUpdatedCategoryVersions(batchResult.updatedCategoryVersions)
                }
                if (batchResult.usedAis && !batchResult.updatedCategoryVersions.containsFolderVersion(cofId)) {
                    onCofVersionStale()
                }
                val limit = if (isPartialBatch) minOf(pendingLinks.size, batchResult.value.size) else pendingLinks.size
                for (index in 0 until limit) {
                    val pending = pendingLinks[index]
                    val trimmed = batchResult.value.getOrNull(index)?.trim().orEmpty()
                    if (trimmed.isEmpty()) {
                        needsCofRefresh = true
                        unconfirmedLinks += pending
                        continue
                    }
                    val parsed =
                        try {
                            UUID.fromString(trimmed)
                        } catch (e: IllegalArgumentException) {
                            val err = IllegalStateException("Inventory service returned invalid COF link UUID: '$trimmed'", e)
                            if (firstCreateError == null) firstCreateError = err
                            anyCreateFailed = true
                            continue
                        }
                    if (parsed == Messages.NULL_UUID || parsed == pending.targetId || parsed == cofId) {
                        needsCofRefresh = true
                        unconfirmedLinks += pending
                        continue
                    }
                    confirmedLinkIds += parsed
                    if (pending === pendingBaseOutfitLink) {
                        baseOutfitLinkConfirmed = true
                    }
                    addedEntries +=
                        InventoryItem(
                            id = parsed,
                            parentId = cofId,
                            name = pending.request.name,
                            assetType = pending.request.assetType,
                            invType = pending.request.invType,
                            description = pending.request.description,
                            assetId = pending.targetId,
                            flags = pending.flags,
                        )
                }
                if (partialWas2xx && limit < pendingLinks.size) {
                    unconfirmedLinks += pendingLinks.subList(limit, pendingLinks.size)
                }
            }
        }

        if (addedEntries.isNotEmpty()) {
            onLocalInventoryIdsCreated(addedEntries.map { it.id })
            updateInventory { st ->
                val cur = st.items[cofId].orEmpty()
                val existingIds = cur.map { it.id }.toSet()
                val missing = addedEntries.filterNot { it.id in existingIds }
                if (missing.isEmpty()) {
                    st
                } else {
                    onItemsAddedToFolder(cofId, missing.map { it.id })
                    st.copy(items = st.items + (cofId to (cur + missing)))
                }
            }
        }

        var refreshFailed = false
        var refreshError: Throwable? = null
        if (needsCofRefresh) {
            if (canFetchCof()) {
                try {
                    refreshFolder(cofId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    refreshFailed = true
                    refreshError = e
                }
            } else {
                refreshFailed = true
            }
        }

        var confirmedViaRefresh = false
        if (!refreshFailed && unconfirmedLinks.isNotEmpty()) {
            val refreshedItems = inventoryFlow.value.items[cofId].orEmpty()
            val matchedIds = HashSet<UUID>()
            var missingCount = 0
            for (pending in unconfirmedLinks) {
                val candidates = refreshedItems.filter { candidate ->
                    candidate.id != Messages.NULL_UUID &&
                        candidate.id != pending.targetId &&
                        candidate.id != cofId &&
                        candidate.id !in beforeCofItemIds &&
                        candidate.id !in confirmedLinkIds &&
                        candidate.id !in matchedIds &&
                        candidate.assetType == pending.request.assetType &&
                        candidate.assetId == pending.targetId
                }
                val matched = candidates.firstOrNull { it.name.equals(pending.request.name, ignoreCase = true) }
                    ?: candidates.firstOrNull()
                if (matched != null) {
                    matchedIds += matched.id
                    confirmedViaRefresh = true
                    if (pending === pendingBaseOutfitLink) {
                        baseOutfitLinkConfirmed = true
                    }
                } else {
                    missingCount++
                }
            }
            if (missingCount > 0) {
                anyCreateFailed = true
                if (firstCreateError == null) {
                    firstCreateError = IOException(
                        "Server did not confirm $missingCount Current Outfit Folder link(s) after refresh.",
                    )
                }
            }
        }

        if (deferredBaseOutfitLinkIds.isNotEmpty() && baseOutfitLinkConfirmed) {
            val deferredRemoveOutcome = removeLinksByIdsLocked(cofId, deferredBaseOutfitLinkIds)
            if (deferredRemoveOutcome.serverStateChanged) {
                serverStateChanged = true
            }
            if (!deferredRemoveOutcome.succeeded) {
                allSucceeded = false
            }
        }

        if (anyCreateFailed || refreshFailed) {
            markCofStale(cofId)
            allSucceeded = false
            if (anyCreateFailed) {
                val msg = "Failed to save Current Outfit Folder link on server"
                logger.warning("$msg: ${firstCreateError?.message ?: "unknown error"}")
                if (refreshFailed) {
                    logger.warning(
                        "Failed to refresh Current Outfit Folder ($cofId) after link creation: " +
                            (refreshError?.message ?: "folder fetch transport unavailable"),
                    )
                }
                reportSyncFailure(CofSyncFailureKind.SAVE_LINK, msg, firstCreateError)
            } else {
                val msg = "Failed to refresh Current Outfit Folder after link creation"
                logger.warning("$msg ($cofId): ${refreshError?.message ?: "folder fetch transport unavailable"}")
                reportSyncFailure(CofSyncFailureKind.REFRESH_AFTER_CREATE, msg, refreshError)
            }
        }

        if (addedEntries.isNotEmpty() || confirmedViaRefresh || (needsCofRefresh && refreshFailed)) {
            serverStateChanged = true
        }
        if (serverStateChanged) {
            onCofMutated?.invoke()
        }

        CofMutationOutcome(
            succeeded = allSucceeded,
            serverStateChanged = serverStateChanged,
        )
    }

    /**
     * Update Current Outfit Folder `AT_LINK` descriptions in place for a stackable [slot]
     * using Second Life `@<type_code><layer_index>` metadata.
     *
     * Delegates to [syncWearableLayerOrders] so single-slot callers share batched property-update
     * and error-handling behavior.
     */
    suspend fun syncWearableLayerOrder(
        slot: WearableType,
        orderedTargetItemIds: List<UUID>,
    ): CofMutationOutcome = syncWearableLayerOrders(mapOf(slot to orderedTargetItemIds))

    /**
     * Update Current Outfit Folder `AT_LINK` descriptions in place across all stackable slots in
     * [orderedTargetIdsBySlot] using Second Life `@<type_code><layer_index>` metadata.
     *
     * Resolves and fetches COF once if unloaded, matches every stackable slot's ordered targets
     * against existing COF `AT_LINK` items, patches all changed links in one bounded-parallel
     * [InventoryRepository.updateItemsPropertiesWithVersions] batch, never deletes or recreates
     * link UUIDs, propagates merged folder versions, and marks COF stale while notifying
     * [onSyncFailure] on any server error.
     */
    suspend fun syncWearableLayerOrders(
        orderedTargetIdsBySlot: Map<WearableType, List<UUID>>,
    ): CofMutationOutcome = withOptionalLock {
        val stackableEntries = orderedTargetIdsBySlot.entries.filter { (slot, targetIds) ->
            slot.allowsMultipleLayers && targetIds.isNotEmpty()
        }
        if (stackableEntries.isEmpty()) return@withOptionalLock CofMutationOutcome.NO_OP_SUCCESS
        val cofId = resolveCofIdLocked() ?: return@withOptionalLock CofMutationOutcome.NO_OP_FAILURE
        if (!ensureCofLoadedLocked(cofId, notifyOnFailure = true)) return@withOptionalLock CofMutationOutcome.NO_OP_FAILURE

        val currentCof = inventoryFlow.value.items[cofId].orEmpty()
        val linksByTargetId = HashMap<UUID, MutableList<InventoryItem>>()
        for (entry in currentCof) {
            if (entry.assetType == ViewerSession.AT_LINK && entry.assetId != null && entry.id != entry.assetId) {
                val _ = linksByTargetId.getOrPut(entry.assetId) { mutableListOf() }.add(entry)
            }
        }

        val updatesToApply = ArrayList<Pair<InventoryItem, String>>()
        val seenLinkIds = HashSet<UUID>()
        for ((slot, orderedTargetItemIds) in stackableEntries) {
            for ((layerIndex, targetId) in orderedTargetItemIds.withIndex()) {
                val expectedDescription = WearableLayerOrderCodec.format(slot, layerIndex) ?: continue
                val matchingLinks = linksByTargetId[targetId].orEmpty()
                for (entry in matchingLinks) {
                    if (entry.description != expectedDescription && seenLinkIds.add(entry.id)) {
                        val _ = updatesToApply.add(entry to expectedDescription)
                    }
                }
            }
        }
        if (updatesToApply.isEmpty()) return@withOptionalLock CofMutationOutcome.NO_OP_SUCCESS

        val repo = repositoryProvider()
        val batchUpdates = updatesToApply.map { (entry, newDescription) ->
            entry.copy(description = newDescription) to InventoryItemPropertiesUpdate(description = newDescription)
        }
        val succeededDescriptions = HashMap<UUID, String>(updatesToApply.size)
        var usedAisWithoutCofVersion = false
        var firstError: Throwable? = null
        var anyFailed = false

        try {
            val result = repo.updateItemsPropertiesWithVersions(batchUpdates)
            if (result.updatedCategoryVersions.isNotEmpty()) {
                onUpdatedCategoryVersions(result.updatedCategoryVersions)
            }
            for ((entry, newDescription) in updatesToApply) {
                succeededDescriptions[entry.id] = newDescription
            }
            if (result.usedAis && !result.updatedCategoryVersions.containsFolderVersion(cofId)) {
                usedAisWithoutCofVersion = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PartialBatchUpdateItemPropertiesException) {
            if (e.partialResult.updatedCategoryVersions.isNotEmpty()) {
                onUpdatedCategoryVersions(e.partialResult.updatedCategoryVersions)
            }
            for ((index, pair) in updatesToApply.withIndex()) {
                if (index !in e.failedIndices && e.partialResult.value.getOrNull(index) != null) {
                    succeededDescriptions[pair.first.id] = pair.second
                }
            }
            if (
                e.partialResult.usedAis &&
                succeededDescriptions.isNotEmpty() &&
                !e.partialResult.updatedCategoryVersions.containsFolderVersion(cofId)
            ) {
                usedAisWithoutCofVersion = true
            }
            firstError = e.firstError
            anyFailed = true
        } catch (e: Exception) {
            firstError = e
            anyFailed = true
        }

        if (succeededDescriptions.isNotEmpty()) {
            updateInventory { st ->
                val cur = st.items[cofId].orEmpty()
                val patched = cur.map { item ->
                    val updatedDesc = succeededDescriptions[item.id]
                    if (updatedDesc != null && item.description != updatedDesc) {
                        item.copy(description = updatedDesc)
                    } else {
                        item
                    }
                }
                st.copy(items = st.items + (cofId to patched))
            }
            if (usedAisWithoutCofVersion) {
                onCofVersionStale()
            }
        }

        if (anyFailed) {
            markCofStale(cofId)
            val msg = "Failed to save wearable layer order on server"
            logger.warning("$msg: ${firstError?.message ?: "unknown error"}")
            reportSyncFailure(CofSyncFailureKind.SAVE_LAYER_ORDER, msg, firstError)
        }

        CofMutationOutcome(
            succeeded = !anyFailed,
            serverStateChanged = succeededDescriptions.isNotEmpty(),
        )
    }

    private suspend fun resolveCofIdLocked(): UUID? {
        currentCofId()?.let { return it }
        val rootId = inventoryFlow.value.rootId ?: return null
        if (rootId !in inventoryFlow.value.loaded) {
            try {
                fetchFolder(rootId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warning("Failed to fetch inventory root ($rootId) while resolving Current Outfit Folder: ${e.message}")
            }
        }
        return currentCofId()
    }

    private suspend fun ensureCofLoadedLocked(
        cofId: UUID,
        notifyOnFailure: Boolean = false,
    ): Boolean {
        val attempts = maxCofLoadAttempts.coerceAtLeast(1)
        var loadError: Exception? = null
        for (attempt in 1..attempts) {
            if (cofId in inventoryFlow.value.loaded) return true
            loadError = null
            val loaded = try {
                fetchFolder(cofId)
                cofId in inventoryFlow.value.loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadError = e
                logger.warning(
                    "Failed to fetch unloaded Current Outfit Folder ($cofId) " +
                        "(attempt $attempt/$attempts): ${e.message}",
                )
                false
            }
            if (loaded) return true
            val nonRetryable = loadError is InventoryFetchException && !loadError.retryable
            if (!nonRetryable && attempt < attempts && canFetchCof()) {
                if (cofLoadRetryDelayMs > 0L) {
                    delay(cofLoadRetryDelayMs * attempt)
                }
                continue
            }
            break
        }
        if (cofId in inventoryFlow.value.loaded) return true
        if (notifyOnFailure) {
            val msg = "Failed to load Current Outfit Folder before updating outfit"
            if (loadError == null) {
                logger.warning("$msg ($cofId): folder remained unloaded after fetch")
            }
            reportSyncFailure(CofSyncFailureKind.LOAD_BEFORE_UPDATE, msg, loadError)
        }
        return false
    }

    private data class PendingCofLink(
        val request: AisLinkRequest,
        val targetId: UUID,
        val flags: Int,
    )

    private suspend fun removeLinksByIdsLocked(
        cofId: UUID,
        linkItemIds: List<UUID>,
    ): CofMutationOutcome {
        if (linkItemIds.isEmpty()) return CofMutationOutcome.NO_OP_SUCCESS
        val uniqueIds = LinkedHashSet(linkItemIds)
        val cofById = inventoryFlow.value.items[cofId].orEmpty().associateBy { it.id }
        val deletableIds =
            uniqueIds.filter { linkId ->
                val entry = cofById[linkId] ?: return@filter false
                entry.isLink && entry.id != entry.assetId
            }
        val nonLinkLocalRemoveIds = uniqueIds - deletableIds.toSet()
        val deletedIds = HashSet<UUID>(deletableIds.size)
        var usedAisWithoutCofVersion = false
        var firstError: Throwable? = null
        var anyFailed = false

        if (deletableIds.isNotEmpty()) {
            val repo = repositoryProvider()
            try {
                val result = repo.deleteItemsWithVersions(
                    deletableIds.map { it.toString() },
                    parentFolderId = cofId.toString(),
                )
                if (result.updatedCategoryVersions.isNotEmpty()) {
                    onUpdatedCategoryVersions(result.updatedCategoryVersions)
                }
                for ((index, linkId) in deletableIds.withIndex()) {
                    if (result.value.getOrNull(index) == true) {
                        deletedIds += linkId
                    } else {
                        anyFailed = true
                    }
                }
                if (result.usedAis && deletedIds.isNotEmpty() && !result.updatedCategoryVersions.containsFolderVersion(cofId)) {
                    usedAisWithoutCofVersion = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PartialBatchDeleteException) {
                if (e.partialResult.updatedCategoryVersions.isNotEmpty()) {
                    onUpdatedCategoryVersions(e.partialResult.updatedCategoryVersions)
                }
                for ((index, linkId) in deletableIds.withIndex()) {
                    if (e.partialResult.value.getOrNull(index) == true) {
                        deletedIds += linkId
                    }
                }
                if (e.partialResult.usedAis && deletedIds.isNotEmpty() && !e.partialResult.updatedCategoryVersions.containsFolderVersion(cofId)) {
                    usedAisWithoutCofVersion = true
                }
                if (firstError == null) firstError = e.firstError
                anyFailed = true
            } catch (e: Exception) {
                if (firstError == null) firstError = e
                anyFailed = true
            }
        }

        val removeFromLocal = deletedIds + nonLinkLocalRemoveIds
        if (removeFromLocal.isNotEmpty()) {
            updateInventory { st ->
                val current = st.items[cofId].orEmpty()
                onItemsRemovedFromFolder(cofId, removeFromLocal)
                st.copy(items = st.items + (cofId to current.filterNot { it.id in removeFromLocal }))
            }
        }
        if (usedAisWithoutCofVersion) {
            onCofVersionStale()
        }

        if (anyFailed) {
            markCofStale(cofId)
            val msg = "Failed to delete Current Outfit Folder link on server"
            logger.warning("$msg: ${firstError?.message ?: "server returned false"}")
            reportSyncFailure(CofSyncFailureKind.DELETE_LINK, msg, firstError)
        }

        return CofMutationOutcome(
            succeeded = !anyFailed,
            serverStateChanged = deletedIds.isNotEmpty(),
        )
    }

    private fun Map<String, Int>.containsFolderVersion(folderId: UUID): Boolean = keys.any { it.equals(folderId.toString(), ignoreCase = true) }

    private fun markCofStale(cofId: UUID) {
        updateInventory { st ->
            if (cofId in st.loaded) st.copy(loaded = st.loaded - cofId) else st
        }
    }

    companion object {
        private val logger: Logger = Logger.getLogger("CofSyncCoordinator")
        internal const val DEFAULT_MAX_COF_LOAD_ATTEMPTS: Int = 2
        internal const val DEFAULT_COF_LOAD_RETRY_DELAY_MS: Long = 250L
    }
}
