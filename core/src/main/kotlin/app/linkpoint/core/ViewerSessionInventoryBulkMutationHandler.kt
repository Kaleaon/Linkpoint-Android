package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AIS_BULK_CONCURRENCY
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.UDP_BULK_THROTTLE_MS
import app.linkpoint.core.ViewerSession.PendingInventoryCreation
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.inventory.PartialBatchCreateLinksException
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal class ViewerSessionInventoryBulkMutationHandler(
    private val session: ViewerSession,
    private val evictionGuardHandler: ViewerSessionInventoryEvictionGuardHandler,
    private val singleMutationHandler: ViewerSessionInventorySingleMutationHandler,
) {
    suspend fun createInventoryLinkAsync(
        itemId: UUID,
        targetFolderId: UUID,
        name: String = "",
    ): UUID {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val source = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            return createInventoryLinkInternal(
                targetId = source.id,
                targetFolderId = targetFolderId,
                source = source,
                invType = source.invType,
                name = name,
                description = source.description,
            )
        }
    }

    /**
     * Creates an `AT_LINK` (assetType = 24) inventory link to [targetId] inside [targetFolderId]
     * using caller-supplied metadata when the target item is not yet loaded in memory.
     *
     * When [targetId] is already present in [inventory], all local safety checks (not a Library
     * item, not in Current Outfit, not in Trash, not already a link) are enforced and the loaded
     * item's metadata is preferred. When [targetId] is not loaded in memory, connection state,
     * target UUID, asset type, and destination folder are validated before sending the link
     * creation request.
     */
    suspend fun createInventoryLinkWithMetadataAsync(
        targetId: UUID,
        targetFolderId: UUID,
        invType: Int,
        name: String,
        description: String = "",
        assetType: Int = InventoryLinkScanner.ASSET_LINK,
    ): UUID {
        with(session) {
            requireConnected()
            require(targetId != Messages.NULL_UUID) { "Cannot create a link to a null UUID." }
            require(assetType != InventoryLinkScanner.ASSET_LINK_FOLDER) {
                "Folder links (AT_LINK_FOLDER) are not supported by item link creation."
            }
            require(assetType == InventoryLinkScanner.ASSET_LINK) {
                "Unsupported link asset type: $assetType"
            }
            val state = _inventory.value
            require(targetId !in state.folders) {
                "Cannot create an item link targeting a folder: $targetId"
            }
            val source = state.findItem(targetId)
            return createInventoryLinkInternal(
                targetId = source?.id ?: targetId,
                targetFolderId = targetFolderId,
                source = source,
                invType = invType,
                name = name,
                description = description,
            )
        }
    }

    private suspend fun createInventoryLinkInternal(
        targetId: UUID,
        targetFolderId: UUID,
        source: InventoryItem?,
        invType: Int,
        name: String,
        description: String,
    ): UUID {
        with(session) {
            val state = _inventory.value
            if (source != null) {
                evictionGuardHandler.requireLinkTargetEligible(state, source)
            }
            requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
            val cleanName = name.trim().ifBlank { source?.name.orEmpty() }.take(63)
            val linkAssetType = InventoryLinkScanner.ASSET_LINK
            val linkInvType = source?.invType ?: invType
            val linkDescription = source?.description ?: description
            val beforeIds = _inventory.value.items[targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            val returnedIdStr = inventoryRepository().createLink(
                folderId = targetFolderId.toString(),
                targetId = targetId.toString(),
                assetType = linkAssetType,
                invType = linkInvType,
                name = cleanName,
                description = linkDescription,
            )
            val linkId = returnedIdStr
                ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?.takeIf { it != Messages.NULL_UUID && it != targetId && it != targetFolderId }
            if (linkId != null) {
                recordLocalInventoryIds(linkId)
                val linkItem = InventoryItem(
                    id = linkId,
                    parentId = targetFolderId,
                    name = cleanName,
                    assetType = linkAssetType,
                    invType = linkInvType,
                    description = linkDescription,
                    assetId = targetId,
                    flags = source?.flags ?: 0,
                    creatorId = source?.creatorId ?: Messages.NULL_UUID,
                    ownerId = source?.ownerId ?: Messages.NULL_UUID,
                    lastOwnerId = source?.lastOwnerId ?: Messages.NULL_UUID,
                    groupId = source?.groupId ?: Messages.NULL_UUID,
                    groupOwned = source?.groupOwned ?: false,
                )
                updateInventoryState { st, index ->
                    val currentDest = st.items[targetFolderId].orEmpty()
                    val resolvedItem = currentDest.firstOrNull { it.id == linkId } ?: linkItem
                    val dest = (currentDest.filterNot { it.id == linkId } + resolvedItem)
                        .sortedBy { it.name.lowercase() }
                    index[linkId] = targetFolderId
                    st.copy(items = st.items + (targetFolderId to dest))
                }
                return linkId
            }
            var refreshError: Throwable? = null
            try {
                fetchInventoryFolder(targetFolderId, force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                refreshError = t
            }
            val candidates = _inventory.value.items[targetFolderId].orEmpty().filter { candidate ->
                candidate.id != Messages.NULL_UUID &&
                    candidate.id != targetId &&
                    candidate.id != targetFolderId &&
                    candidate.id !in beforeIds &&
                    candidate.assetType == linkAssetType &&
                    candidate.assetId == targetId
            }
            val matched = candidates.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
                ?: candidates.firstOrNull()
                ?: throw java.io.IOException(
                    "Server did not confirm inventory link for \"${source?.name ?: cleanName}\".",
                    refreshError,
                )
            recordLocalInventoryIds(matched.id)
            return matched.id
        }
    }

    /**
     * Creates multiple `AT_LINK` inventory links inside [targetFolderId] using
     * [InventoryRepository.createLinksWithVersions] in chunks of [AisClient.MAX_LINKS_PER_BATCH],
     * applying returned category versions and committing all directly confirmed links in a single
     * coalesced [updateInventoryState] call, with at most one deferred [fetchInventoryFolder] when
     * UDP fallback or ID-less 2xx responses leave unconfirmed links.
     */
    suspend fun createInventoryLinksBatchAsync(
        requests: List<InventoryLinkBatchRequest>,
        targetFolderId: UUID,
    ): InventoryLinkBatchResult {
        with(session) {
            requireConnected()
            requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
            if (requests.isEmpty()) return InventoryLinkBatchResult(emptyList())

            val initialState = _inventory.value
            val outcomes = arrayOfNulls<InventoryLinkBatchOutcome>(requests.size)
            val validEntries = ArrayList<ValidatedBatchLinkEntry>(requests.size)
            val linkAssetType = InventoryLinkScanner.ASSET_LINK

            for (index in requests.indices) {
                val req = requests[index]
                try {
                    require(req.targetId != Messages.NULL_UUID) { "Cannot create a link to a null UUID." }
                    require(req.assetType != InventoryLinkScanner.ASSET_LINK_FOLDER) {
                        "Folder links (AT_LINK_FOLDER) are not supported by item link creation."
                    }
                    require(req.assetType == linkAssetType) {
                        "Unsupported link asset type: ${req.assetType}"
                    }
                    require(req.targetId !in initialState.folders) {
                        "Cannot create an item link targeting a folder: ${req.targetId}"
                    }
                    val source = initialState.findItem(req.targetId)
                    if (source != null) {
                        evictionGuardHandler.requireLinkTargetEligible(initialState, source)
                    }
                    val resolvedTargetId = source?.id ?: req.targetId
                    val cleanName = req.name.trim().ifBlank { source?.name.orEmpty() }.take(63)
                    val linkInvType = source?.invType ?: req.invType
                    val linkDescription = source?.description ?: req.description
                    validEntries += ValidatedBatchLinkEntry(
                        originalIndex = index,
                        request = req,
                        resolvedTargetId = resolvedTargetId,
                        source = source,
                        cleanName = cleanName,
                        linkInvType = linkInvType,
                        linkDescription = linkDescription,
                        aisRequest = AisLinkRequest(
                            targetId = resolvedTargetId.toString(),
                            assetType = linkAssetType,
                            invType = linkInvType,
                            name = cleanName,
                            description = linkDescription,
                        ),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    outcomes[index] = InventoryLinkBatchOutcome(
                        request = req,
                        error = e,
                    )
                }
            }

            if (validEntries.isEmpty()) {
                return InventoryLinkBatchResult(outcomes.map { it!! })
            }

            val beforeIds = initialState.items[targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            val repo = inventoryRepository()
            val mergedCategoryVersions = LinkedHashMap<UUID, Int>()
            val directConfirmed = ArrayList<Pair<ValidatedBatchLinkEntry, UUID>>()
            val confirmedIds = HashSet<UUID>()
            val unconfirmedEntries = ArrayList<ValidatedBatchLinkEntry>()

            for (chunk in validEntries.chunked(AisClient.MAX_LINKS_PER_BATCH)) {
                var partialException: PartialBatchCreateLinksException? = null
                val batchResult = try {
                    repo.createLinksWithVersions(
                        folderId = targetFolderId.toString(),
                        links = chunk.map { it.aisRequest },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PartialBatchCreateLinksException) {
                    partialException = e
                    e.partialResult
                } catch (e: AisHttpException) {
                    if (e.statusCode in 200..299) {
                        unconfirmedEntries += chunk
                        continue
                    }
                    for (entry in chunk) {
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            error = e,
                        )
                    }
                    continue
                } catch (e: Exception) {
                    for (entry in chunk) {
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            error = e,
                        )
                    }
                    continue
                }

                val parsedVersions = parseCategoryVersionUuids(batchResult.updatedCategoryVersions)
                for ((fid, ver) in parsedVersions) {
                    val existing = mergedCategoryVersions[fid]
                    if (existing == null || ver > existing) {
                        mergedCategoryVersions[fid] = ver
                    }
                }

                val createdCount = if (partialException != null) {
                    minOf(chunk.size, batchResult.value.size)
                } else {
                    chunk.size
                }

                var chunkConfirmed = 0
                var chunkInvalid = 0
                val chunkNullAisEntries = ArrayList<ValidatedBatchLinkEntry>()

                for (idx in 0 until createdCount) {
                    val entry = chunk[idx]
                    val rawId = batchResult.value.getOrNull(idx)?.trim().orEmpty()
                    if (rawId.isEmpty()) {
                        if (batchResult.usedAis) {
                            chunkNullAisEntries += entry
                        } else {
                            unconfirmedEntries += entry
                        }
                        continue
                    }
                    val parsed = runCatching { UUID.fromString(rawId) }.getOrNull()
                    val isValid = parsed != null &&
                        parsed != Messages.NULL_UUID &&
                        parsed != targetFolderId &&
                        parsed != entry.resolvedTargetId
                    if (isValid) {
                        confirmedIds += parsed
                        directConfirmed += entry to parsed
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            linkId = parsed,
                        )
                        chunkConfirmed++
                    } else if (batchResult.usedAis) {
                        chunkInvalid++
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            error = IllegalStateException("Inventory service returned invalid inventory link UUID: '$rawId'"),
                        )
                    } else {
                        unconfirmedEntries += entry
                    }
                }

                if (chunkNullAisEntries.isNotEmpty()) {
                    if (chunkConfirmed == 0 && chunkInvalid == 0) {
                        // Empty-body or ID-less 2xx AISv3 response: transport succeeded, verify via single folder refresh.
                        unconfirmedEntries += chunkNullAisEntries
                    } else {
                        for (entry in chunkNullAisEntries) {
                            outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                                request = entry.request,
                                error = java.io.IOException("Server did not confirm inventory link for \"${entry.displayName}\"."),
                            )
                        }
                    }
                }

                if (partialException != null) {
                    val cause = partialException.firstError
                    val failureException = (cause as? Exception)
                        ?: java.io.IOException(cause.message ?: "Failed to create inventory link.", cause)
                    for (idx in createdCount until chunk.size) {
                        val entry = chunk[idx]
                        if (cause is AisHttpException && cause.statusCode in 200..299) {
                            unconfirmedEntries += entry
                        } else {
                            outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                                request = entry.request,
                                error = failureException,
                            )
                        }
                    }
                }
            }

            if (directConfirmed.isNotEmpty() || mergedCategoryVersions.isNotEmpty()) {
                if (directConfirmed.isNotEmpty()) {
                    val directIds = Array(directConfirmed.size) { directConfirmed[it].second }
                    recordLocalInventoryIds(*directIds)
                }
                val additions = ArrayList<Pair<UUID, InventoryItem>>(directConfirmed.size)
                for ((entry, linkId) in directConfirmed) {
                    val synthetic = InventoryItem(
                        id = linkId,
                        parentId = targetFolderId,
                        name = entry.cleanName,
                        assetType = linkAssetType,
                        invType = entry.linkInvType,
                        description = entry.linkDescription,
                        assetId = entry.resolvedTargetId,
                        flags = entry.source?.flags ?: 0,
                        creatorId = entry.source?.creatorId ?: Messages.NULL_UUID,
                        ownerId = entry.source?.ownerId ?: Messages.NULL_UUID,
                        lastOwnerId = entry.source?.lastOwnerId ?: Messages.NULL_UUID,
                        groupId = entry.source?.groupId ?: Messages.NULL_UUID,
                        groupOwned = entry.source?.groupOwned ?: false,
                    )
                    additions += linkId to synthetic
                }
                updateInventoryState(folderIndexMaintained = true) { st, index ->
                    var nextFolders = st.folders
                    var foldersChanged = false
                    if (mergedCategoryVersions.isNotEmpty()) {
                        val mutableFolders = LinkedHashMap(st.folders)
                        for ((fid, ver) in mergedCategoryVersions) {
                            val existing = mutableFolders[fid] ?: continue
                            if (ver > existing.version) {
                                mutableFolders[fid] = existing.copy(version = ver)
                                foldersChanged = true
                            }
                        }
                        if (foldersChanged) {
                            nextFolders = mutableFolders
                        }
                    }
                    if (additions.isEmpty()) {
                        if (foldersChanged) st.copy(folders = nextFolders) else st
                    } else {
                        val currentDest = st.items[targetFolderId].orEmpty()
                        val existingById = currentDest.associateBy { it.id }
                        val addedIds = HashSet<UUID>(additions.size)
                        val resolvedAdditions = ArrayList<InventoryItem>(additions.size)
                        for ((linkId, synthetic) in additions) {
                            addedIds += linkId
                            resolvedAdditions += existingById[linkId] ?: synthetic
                            index[linkId] = targetFolderId
                        }
                        val merged = ArrayList<InventoryItem>(currentDest.size + resolvedAdditions.size)
                        for (existing in currentDest) {
                            if (existing.id !in addedIds) {
                                merged += existing
                            }
                        }
                        merged += resolvedAdditions
                        merged.sortBy { it.name.lowercase() }
                        if (foldersChanged) {
                            st.copy(items = st.items + (targetFolderId to merged), folders = nextFolders)
                        } else {
                            st.copy(items = st.items + (targetFolderId to merged))
                        }
                    }
                }
            }

            if (unconfirmedEntries.isNotEmpty()) {
                var refreshError: Throwable? = null
                try {
                    fetchInventoryFolder(targetFolderId, force = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    refreshError = t
                }
                val claimedIds = HashSet(confirmedIds)
                val matchedFallbackIds = ArrayList<UUID>()
                val refreshedItems = _inventory.value.items[targetFolderId].orEmpty()
                for (entry in unconfirmedEntries) {
                    val candidates = refreshedItems.filter { candidate ->
                        candidate.id != Messages.NULL_UUID &&
                            candidate.id != entry.resolvedTargetId &&
                            candidate.id != targetFolderId &&
                            candidate.id !in beforeIds &&
                            candidate.id !in claimedIds &&
                            candidate.assetType == linkAssetType &&
                            candidate.assetId == entry.resolvedTargetId
                    }
                    val matched = candidates.firstOrNull { it.name.equals(entry.cleanName, ignoreCase = true) }
                        ?: candidates.firstOrNull()
                    if (matched != null) {
                        claimedIds += matched.id
                        matchedFallbackIds += matched.id
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            linkId = matched.id,
                        )
                    } else {
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            error = java.io.IOException(
                                "Server did not confirm inventory link for \"${entry.displayName}\".",
                                refreshError,
                            ),
                        )
                    }
                }
                if (matchedFallbackIds.isNotEmpty()) {
                    recordLocalInventoryIds(*matchedFallbackIds.toTypedArray())
                }
            }

            return InventoryLinkBatchResult(outcomes.map { it!! })
        }
    }

    suspend fun restoreFromTrashAsync(itemId: UUID): UUID {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val item = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            require(state.isItemInTrash(item)) { "Item \"${item.name}\" is not in Trash." }
            val rootId = state.rootId ?: throw IllegalStateException("Inventory root is unavailable.")
            val trashId = state.trashFolderId()
            val candidateDest = defaultFolderForAssetType(state.effectiveAssetType(item))
            val destFolderId = if (
                candidateDest != UUID(0, 0) &&
                (trashId == null || !state.isInSubtree(candidateDest, trashId))
            ) {
                candidateDest
            } else {
                rootId
            }
            moveInventoryItemAsync(itemId, destFolderId)
            return destFolderId
        }
    }

    suspend fun restoreFolderFromTrashAsync(folderId: UUID): UUID {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val folder = evictionGuardHandler.requireMutableFolder(folderId)
            require(state.isFolderInTrash(folderId)) { "Folder \"${folder.name}\" is not in Trash." }
            val rootId = state.rootId ?: throw IllegalStateException("Inventory root is unavailable.")
            val trashId = state.trashFolderId()
            val outfitsFolderId = if (folder.typeDefault == 47) {
                state.personalSystemFolderId(48)
                    ?.takeIf { trashId == null || !state.isInSubtree(it, trashId) }
            } else {
                null
            }
            val destFolderId = outfitsFolderId ?: rootId
            moveInventoryFolderAsync(folderId, destFolderId)
            return destFolderId
        }
    }

    suspend fun removeInventoryItemAsync(itemId: UUID) {
        with(session) {
            requireConnected()
            val source = _inventory.value.findItem(itemId)
            source?.let {
                requireNotLibraryItem(
                    it,
                    "Library items are read-only and cannot be deleted.",
                    SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.DELETE),
                )
                evictionGuardHandler.requireItemNotInCurrentOutfit(
                    it,
                    "Items in Current Outfit cannot be deleted directly. Take off or detach the worn item instead.",
                    SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.DELETE),
                )
            }
            evictionGuardHandler.requireItemNotActivelyWorn(itemId, source, WornItemBlockedAction.DELETE)
            inventoryRepository().deleteItem(
                itemId = itemId.toString(),
                parentFolderId = source?.parentId?.toString(),
            )
            updateInventoryState { st, index ->
                index.remove(itemId)
                st.copy(items = st.items.mapValues { (_, list) -> list.filterNot { it.id == itemId } })
            }
        }
    }

    fun removeInventoryItem(itemId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    removeInventoryItemAsync(itemId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: InventoryGuardException) {
                    // Guard already emitted a typed error notice.
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not delete item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.DELETE_ITEM, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    private fun shouldThrottleBulkUdp(): Boolean {
        with(session) {
            val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
            return aisUrl == null || inventoryRepository().isAisDisabled
        }
    }

    /**
     * Execute a bulk inventory mutation across [folderIds] and [itemIds] after pruning selected
     * descendants. Runs sequentially with [UDP_BULK_THROTTLE_MS] pacing when UDP throttling is
     * active; otherwise runs up to [AIS_BULK_CONCURRENCY] AISv3 HTTP mutations concurrently,
     * seamlessly serializing any remaining targets through a UDP throttle mutex if AISv3 becomes
     * disabled mid-batch.
     */
    private suspend fun runBulkInventoryTargetsAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit,
        folderErrorFallback: String,
        itemErrorFallback: String,
        folderAction: suspend (UUID) -> Unit,
        itemAction: suspend (UUID) -> Unit,
    ): BulkInventoryResult {
        with(session) {
            val (uniqueFolders, uniqueItems) = _inventory.value.pruneSelectedDescendants(folderIds, itemIds)
            val total = uniqueFolders.size + uniqueItems.size
            if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

            val targets = ArrayList<Pair<UUID, Boolean>>(total)
            for (folderId in uniqueFolders) targets.add(folderId to true)
            for (itemId in uniqueItems) targets.add(itemId to false)

            if (shouldThrottleBulkUdp()) {
                var succeeded = 0
                var failed = 0
                val failedIds = LinkedHashSet<UUID>()
                val errors = ArrayList<String>()
                var done = 0
                for ((id, isFolder) in targets) {
                    try {
                        if (isFolder) folderAction(id) else itemAction(id)
                        succeeded++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        failedIds.add(id)
                        errors.add(e.message ?: if (isFolder) folderErrorFallback else itemErrorFallback)
                    }
                    done++
                    onProgress(done, total)
                    if (done < total && shouldThrottleBulkUdp()) {
                        delay(UDP_BULK_THROTTLE_MS)
                    }
                }
                return BulkInventoryResult(
                    succeeded = succeeded,
                    failed = failed,
                    failedIds = failedIds,
                    errors = errors,
                )
            }

            val outcomeErrors = arrayOfNulls<String>(targets.size)
            val nextIndex = AtomicInteger(0)
            val progressMutex = kotlinx.coroutines.sync.Mutex()
            val udpThrottleMutex = kotlinx.coroutines.sync.Mutex()
            var udpFallbackCount = 0
            var done = 0
            val workerCount = minOf(AIS_BULK_CONCURRENCY, targets.size)

            coroutineScope {
                repeat(workerCount) {
                    launch {
                        while (true) {
                            ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= targets.size) break
                            val (id, isFolder) = targets[idx]
                            val error = try {
                                if (shouldThrottleBulkUdp()) {
                                    udpThrottleMutex.withLock {
                                        if (udpFallbackCount > 0) {
                                            delay(UDP_BULK_THROTTLE_MS)
                                        }
                                        udpFallbackCount++
                                        if (isFolder) folderAction(id) else itemAction(id)
                                    }
                                } else {
                                    if (isFolder) folderAction(id) else itemAction(id)
                                }
                                null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                e.message ?: if (isFolder) folderErrorFallback else itemErrorFallback
                            }
                            outcomeErrors[idx] = error
                            progressMutex.withLock {
                                done++
                                onProgress(done, total)
                            }
                            yield()
                        }
                    }
                }
            }

            var succeeded = 0
            var failed = 0
            val failedIds = LinkedHashSet<UUID>()
            val errors = ArrayList<String>()
            for (idx in targets.indices) {
                val error = outcomeErrors[idx]
                if (error == null) {
                    succeeded++
                } else {
                    failed++
                    failedIds.add(targets[idx].first)
                    errors.add(error)
                }
            }
            return BulkInventoryResult(
                succeeded = succeeded,
                failed = failed,
                failedIds = failedIds,
                errors = errors,
            )
        }
    }

    /**
     * Move multiple inventory folders and/or items to [destinationFolderId], running up to
     * [AIS_BULK_CONCURRENCY] AISv3 mutations concurrently while rate-limiting sequential UDP
     * fallback calls to avoid flooding the simulator circuit on large selections.
     */
    suspend fun moveInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            requireValidInventoryDestination(destinationFolderId = destinationFolderId, allowTrash = false)
            val deferredActiveRefreshes = ConcurrentHashMap.newKeySet<UUID>()
            return try {
                runBulkInventoryTargetsAsync(
                    folderIds = folderIds,
                    itemIds = itemIds,
                    onProgress = onProgress,
                    folderErrorFallback = "Could not move folder",
                    itemErrorFallback = "Could not move item",
                    folderAction = { folderId -> moveInventoryFolderAsync(folderId, destinationFolderId) },
                    itemAction = { itemId ->
                        singleMutationHandler.moveInventoryItemInternal(
                            itemId = itemId,
                            newFolderId = destinationFolderId,
                            allowTrash = false,
                            deferredActiveRefreshes = deferredActiveRefreshes,
                        )
                    },
                )
            } finally {
                for (folderId in deferredActiveRefreshes) {
                    singleMutationHandler.scheduleActiveInventoryFolderRefresh(folderId)
                }
            }
        }
    }

    /**
     * Move multiple inventory folders and/or items to Trash, strictly guarding against
     * protected system folders and Trash/Lost and Found roots while running AISv3 mutations
     * concurrently and rate-limiting UDP fallbacks.
     */
    suspend fun trashInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            val trash = trashFolderId()
                ?: throw IllegalStateException("This grid has no Trash folder.")
            val trashedFolderIds = ConcurrentHashMap.newKeySet<UUID>()
            val deferredActiveRefreshes = ConcurrentHashMap.newKeySet<UUID>()
            var primaryFailure: Throwable? = null
            val result = try {
                runBulkInventoryTargetsAsync(
                    folderIds = folderIds,
                    itemIds = itemIds,
                    onProgress = onProgress,
                    folderErrorFallback = "Could not move folder to Trash",
                    itemErrorFallback = "Could not move item to Trash",
                    folderAction = { folderId ->
                        val state = _inventory.value
                        val folder = state.folders[folderId]
                        if (folder == null || state.isSystemProtectedFolder(folderId) || folder.id == trash || folder.typeDefault == 14 || folder.typeDefault == 16) {
                            throw IllegalArgumentException("Protected system folders cannot be moved to Trash.")
                        }
                        if (state.isUserProtectedFolder(folderId)) {
                            val msg = "Protected folder \"${folder.name}\" cannot be moved to Trash. Unprotect it first."
                            val _ = _notices.tryEmit(
                                ViewerNotice.Error(
                                    text = msg,
                                    typedReason = SessionNoticeReason.UserFolderProtected(folder.name),
                                ),
                            )
                            throw IllegalArgumentException(msg)
                        }
                        val protectedDescendant = state.firstProtectedDescendant(folderId)
                        if (protectedDescendant != null) {
                            val msg = "Folder \"${folder.name}\" contains protected folder \"${protectedDescendant.name}\" and cannot be moved to Trash."
                            val _ = _notices.tryEmit(
                                ViewerNotice.Error(
                                    text = msg,
                                    typedReason = SessionNoticeReason.AncestorContainsProtectedFolder(
                                        folderName = folder.name,
                                        protectedChildName = protectedDescendant.name,
                                    ),
                                ),
                            )
                            throw IllegalArgumentException(msg)
                        }
                        val affectedIds = moveInventoryFolderInternal(
                            folderId = folderId,
                            newParentId = trash,
                            allowTrash = true,
                            reconcileCofLinks = false,
                        )
                        val _ = trashedFolderIds.addAll(affectedIds)
                    },
                    itemAction = { itemId ->
                        singleMutationHandler.moveInventoryItemInternal(
                            itemId = itemId,
                            newFolderId = trash,
                            allowTrash = true,
                            deferredActiveRefreshes = deferredActiveRefreshes,
                        )
                    },
                )
            } catch (t: Throwable) {
                primaryFailure = t
                throw t
            } finally {
                for (folderId in deferredActiveRefreshes) {
                    singleMutationHandler.scheduleActiveInventoryFolderRefresh(folderId)
                }
                if (trashedFolderIds.isNotEmpty() && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                    withContext(NonCancellable) {
                        try {
                            singleMutationHandler.reconcileCofFolderLinksForRemovedFolders(trashedFolderIds)
                        } catch (cleanupError: Exception) {
                            val activeFailure = primaryFailure
                            if (activeFailure != null) {
                                activeFailure.addSuppressed(cleanupError)
                            } else {
                                throw cleanupError
                            }
                        }
                    }
                }
            }
            return result
        }
    }

    /**
     * Wear/add multiple wearable or attachable inventory items together, rate-limiting
     * UDP attachment/wearable calls to avoid flooding the simulator circuit.
     */
    suspend fun wearOrAddItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            val uniqueItems = items.distinctBy { it.id }
            val total = uniqueItems.size
            if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

            return withOutfitMutationLock {
                requireConnected()
                val initialInv = _inventory.value
                val linksToPrefetch = uniqueItems.mapNotNull { item ->
                    when (val resolution = wearingLinkResolver.resolve(item, initialInv)) {
                        is WearingLinkResolution.NeedsFetch -> resolution.unresolvedLink
                        else -> null
                    }
                }
                if (linksToPrefetch.isNotEmpty() && hasItemFetchCapability()) {
                    try {
                        ensureLinkTargetsLoaded(linksToPrefetch)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Best-effort batch prefetch; unresolved links fail validation below.
                    }
                    requireConnected()
                }

                var succeeded = 0
                var failed = 0
                val failedIds = LinkedHashSet<UUID>()
                val errors = ArrayList<String>()
                val outfitFailures = ArrayList<OutfitActionResult>()
                var done = 0

                for (item in uniqueItems) {
                    val state = _inventory.value
                    val result = try {
                        when (val resolution = wearingLinkResolver.resolve(item, state)) {
                            is WearingLinkResolution.InTrash -> {
                                val msg = "Restore \"${resolution.item.name}\" from Trash before wearing it."
                                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(resolution.item.name, TrashBlockedAction.WEAR)))
                                OutfitActionResult.Failed(msg)
                            }

                            is WearingLinkResolution.Broken -> {
                                val msg = "Could not load linked item \"${item.name}\""
                                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                                OutfitActionResult.Failed(msg)
                            }

                            is WearingLinkResolution.NeedsFetch -> {
                                val alreadyWornWithAsset = allWornWearables().any {
                                    it.itemId == resolution.targetId && it.assetId != Messages.NULL_UUID
                                }
                                if (alreadyWornWithAsset) {
                                    wearItemResultInternal(item, replace = false)
                                } else {
                                    val msg = "Could not load linked item \"${item.name}\""
                                    val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                                    OutfitActionResult.Failed(msg)
                                }
                            }

                            is WearingLinkResolution.Resolved -> {
                                val resolved = resolution.targetItem
                                val effType = state.effectiveAssetTypeForResolved(resolved)
                                when (effType) {
                                    5, 13 -> wearItemResultInternal(resolved, replace = false)
                                    6, 49 -> attachInventoryItemResultInternal(resolved, attachmentPt = 0, add = true)
                                    else -> OutfitActionResult.UnsupportedItem(effType, "Item cannot be worn or attached.")
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        OutfitActionResult.Failed(e.message ?: "Could not wear item")
                    }
                    if (result.isSuccess) {
                        succeeded++
                    } else {
                        failed++
                        failedIds.add(item.id)
                        outfitFailures.add(result)
                        errors.add(result.toUserMessage())
                    }
                    done++
                    onProgress(done, total)
                    if (done < total) {
                        delay(UDP_BULK_THROTTLE_MS)
                    }
                }

                BulkInventoryResult(
                    succeeded = succeeded,
                    failed = failed,
                    failedIds = failedIds,
                    errors = errors,
                    outfitFailures = outfitFailures,
                )
            }
        }
    }

    /**
     * Take off or detach multiple worn/attached inventory items, rate-limiting UDP packets.
     */
    suspend fun detachItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            val uniqueItems = items.distinctBy { it.id }
            val total = uniqueItems.size
            if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

            return withOutfitMutationLock {
                requireConnected()
                var succeeded = 0
                var failed = 0
                val failedIds = LinkedHashSet<UUID>()
                val errors = ArrayList<String>()
                val outfitFailures = ArrayList<OutfitActionResult>()
                var done = 0

                for (item in uniqueItems) {
                    val result = try {
                        takeOffOrDetachItemResultInternal(item)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        OutfitActionResult.Failed(e.message ?: "Could not detach item")
                    }
                    if (result.isSuccess) {
                        succeeded++
                    } else {
                        failed++
                        failedIds.add(item.id)
                        outfitFailures.add(result)
                        errors.add(result.toUserMessage())
                    }
                    done++
                    onProgress(done, total)
                    if (done < total) {
                        delay(UDP_BULK_THROTTLE_MS)
                    }
                }

                BulkInventoryResult(
                    succeeded = succeeded,
                    failed = failed,
                    failedIds = failedIds,
                    errors = errors,
                    outfitFailures = outfitFailures,
                )
            }
        }
    }

    /**
     * Offer multiple transferable items and/or non-protected folders to [recipientId],
     * rate-limiting outbound `ImprovedInstantMessage` inventory offers.
     */
    suspend fun shareInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        recipientId: UUID,
        recipientName: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            requireRlvaCanShare(recipientId)
            val (uniqueFolders, uniqueItems) = _inventory.value.pruneSelectedDescendants(folderIds, itemIds)
            val total = uniqueFolders.size + uniqueItems.size
            if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

            var succeeded = 0
            var failed = 0
            val failedIds = LinkedHashSet<UUID>()
            val errors = ArrayList<String>()
            var done = 0

            for (folderId in uniqueFolders) {
                try {
                    val _ = shareInventoryFolderAsync(folderId, recipientId, recipientName)
                    succeeded++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    failedIds.add(folderId)
                    errors.add(e.message ?: "Could not share folder")
                }
                done++
                onProgress(done, total)
                if (done < total) {
                    delay(UDP_BULK_THROTTLE_MS)
                }
            }

            for (itemId in uniqueItems) {
                try {
                    val _ = shareInventoryItem(itemId, recipientId, recipientName)
                    succeeded++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    failedIds.add(itemId)
                    errors.add(e.message ?: "Could not share item")
                }
                done++
                onProgress(done, total)
                if (done < total) {
                    delay(UDP_BULK_THROTTLE_MS)
                }
            }

            return BulkInventoryResult(
                succeeded = succeeded,
                failed = failed,
                failedIds = failedIds,
                errors = errors,
            )
        }
    }

    /**
     * Restore multiple trashed folders and/or items back to their default inventory folders,
     * pruning selected descendants, running AISv3 mutations concurrently, and rate-limiting
     * UDP fallbacks.
     */
    suspend fun restoreInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            return runBulkInventoryTargetsAsync(
                folderIds = folderIds,
                itemIds = itemIds,
                onProgress = onProgress,
                folderErrorFallback = "Could not restore folder",
                itemErrorFallback = "Could not restore item",
                folderAction = { folderId ->
                    val _ = restoreFolderFromTrashAsync(folderId)
                },
                itemAction = { itemId ->
                    val _ = restoreFromTrashAsync(itemId)
                },
            )
        }
    }

    /**
     * Permanently remove multiple inventory folders and/or items, pruning selected descendants,
     * running AISv3 mutations concurrently, and rate-limiting UDP fallbacks.
     */
    suspend fun deleteInventoryTargetsPermanentlyBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            val deletedFolderIds = ConcurrentHashMap.newKeySet<UUID>()
            var primaryFailure: Throwable? = null
            val result = try {
                runBulkInventoryTargetsAsync(
                    folderIds = folderIds,
                    itemIds = itemIds,
                    onProgress = onProgress,
                    folderErrorFallback = "Could not delete folder",
                    itemErrorFallback = "Could not delete item",
                    folderAction = { folderId ->
                        val removedIds = removeInventoryFolderInternal(folderId, reconcileCofLinks = false)
                        val _ = deletedFolderIds.addAll(removedIds)
                    },
                    itemAction = { itemId -> removeInventoryItemAsync(itemId) },
                )
            } catch (t: Throwable) {
                primaryFailure = t
                throw t
            } finally {
                if (deletedFolderIds.isNotEmpty() && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                    withContext(NonCancellable) {
                        try {
                            singleMutationHandler.reconcileCofFolderLinksForRemovedFolders(deletedFolderIds)
                        } catch (cleanupError: Exception) {
                            val activeFailure = primaryFailure
                            if (activeFailure != null) {
                                activeFailure.addSuppressed(cleanupError)
                            } else {
                                throw cleanupError
                            }
                        }
                    }
                }
            }
            return result
        }
    }

    /**
     * Update Next Owner, Group, and/or Everyone permission masks across multiple inventory items.
     *
     * Runs up to [AIS_BULK_CONCURRENCY] AISv3 `PATCH /item/{itemId}` mutations concurrently with
     * sequential [UDP_BULK_THROTTLE_MS] UDP fallback, skips read-only targets (Library, links,
     * Trash, and Current Outfit) without sending grid requests, clamps requested masks per item
     * against [InventoryItem.effectiveAllowedMask], and preserves Second Life's Next-Owner
     * Copy-or-Transfer invariant whenever the item allows Copy or Transfer.
     */
    suspend fun updateInventoryPermissionsBulkAsync(
        itemIds: List<UUID>,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onItemUpdated: (UUID) -> Unit = {},
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            if (nextOwnerMask == null && groupMask == null && everyoneMask == null) {
                return BulkInventoryResult(succeeded = 0, failed = 0)
            }
            val initialState = _inventory.value
            val eligibleItemIds = itemIds.distinct().filter { id ->
                val item = initialState.findItem(id) ?: return@filter true
                !isReadOnlyForBulkPermissions(initialState, item)
            }
            if (eligibleItemIds.isEmpty()) {
                return BulkInventoryResult(succeeded = 0, failed = 0)
            }
            return runBulkInventoryTargetsAsync(
                folderIds = emptyList(),
                itemIds = eligibleItemIds,
                onProgress = onProgress,
                folderErrorFallback = "Could not update folder permissions",
                itemErrorFallback = "Could not update item permissions",
                folderAction = {},
                itemAction = { itemId ->
                    val state = _inventory.value
                    val current = state.findItem(itemId)
                        ?: throw IllegalArgumentException("Item not found: $itemId")
                    if (isReadOnlyForBulkPermissions(state, current)) {
                        return@runBulkInventoryTargetsAsync
                    }
                    val update = clampBulkPermissionsUpdateForItem(
                        item = current,
                        nextOwnerMask = nextOwnerMask,
                        groupMask = groupMask,
                        everyoneMask = everyoneMask,
                        groupEditableBits = groupEditableBits,
                        everyoneEditableBits = everyoneEditableBits,
                    )
                    val _ = updateInventoryItemPropertiesAsync(itemId, update)
                    onItemUpdated(itemId)
                },
            )
        }
    }

    private fun isReadOnlyForBulkPermissions(
        state: InventoryState,
        item: InventoryItem,
    ): Boolean = with(session) {
        state.isLibraryItem(item) ||
            item.isLink ||
            state.isItemInTrash(item) ||
            state.isItemInCurrentOutfit(item)
    }

    fun clampBulkPermissionsUpdateForItem(
        item: InventoryItem,
        nextOwnerMask: Long?,
        groupMask: Long?,
        everyoneMask: Long?,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
    ): InventoryItemPropertiesUpdate {
        with(session) {
            val allowed = item.effectiveAllowedMask()
            val copyOrTransfer = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER
            val clampedNextOwner = nextOwnerMask?.let { requested ->
                var clampedCmt = (requested and InventoryPermissions.PERM_CMT) and allowed
                if ((allowed and copyOrTransfer) != 0L && (clampedCmt and copyOrTransfer) == 0L) {
                    clampedCmt = when {
                        (allowed and InventoryPermissions.PERM_COPY) != 0L &&
                            (item.nextOwnerMask and InventoryPermissions.PERM_COPY) != 0L ->
                            clampedCmt or InventoryPermissions.PERM_COPY

                        (allowed and InventoryPermissions.PERM_TRANSFER) != 0L &&
                            (item.nextOwnerMask and InventoryPermissions.PERM_TRANSFER) != 0L ->
                            clampedCmt or InventoryPermissions.PERM_TRANSFER

                        (allowed and InventoryPermissions.PERM_TRANSFER) != 0L ->
                            clampedCmt or InventoryPermissions.PERM_TRANSFER

                        else ->
                            clampedCmt or InventoryPermissions.PERM_COPY
                    }
                }
                (item.nextOwnerMask and InventoryPermissions.PERM_CMT.inv()) or clampedCmt
            }
            val clampedGroup = groupMask?.let { requested ->
                val editable = groupEditableBits and InventoryPermissions.PERM_CMT
                ((requested and editable) and allowed) or
                    (item.groupMask and editable.inv())
            }
            val clampedEveryone = everyoneMask?.let { requested ->
                val editable = everyoneEditableBits and InventoryPermissions.PERM_CMT
                ((requested and editable) and allowed) or
                    (item.everyoneMask and editable.inv())
            }
            return InventoryItemPropertiesUpdate(
                nextOwnerMask = clampedNextOwner,
                groupMask = clampedGroup,
                everyoneMask = clampedEveryone,
            )
        }
    }

    suspend fun purgeInventoryFolderInternal(
        folderId: UUID,
        wornAction: WornItemBlockedAction,
    ) {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val existing = state.folders[folderId]
                ?: throw IllegalArgumentException("Folder not found: $folderId")
            if (state.isLibraryFolder(folderId)) {
                val msg = "Library folder \"${existing.name}\" is read-only and cannot be emptied."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LibraryFolderCannotEmpty(existing.name)))
                throw IllegalArgumentException(msg)
            }
            if (state.isCurrentOutfitFolder(folderId)) {
                val msg = "Folders inside Current Outfit cannot be emptied."
                val typedReason = SessionNoticeReason.CurrentOutfitFoldersProtected
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = typedReason,
                    ),
                )
                throw InventoryGuardException(typedReason, msg)
            }
            val isPurgeableSystemFolder = existing.typeDefault == 14 || existing.typeDefault == 16
            if (state.isSystemProtectedFolder(folderId) && !isPurgeableSystemFolder) {
                val msg = "System folder \"${existing.name}\" is protected and cannot be emptied."
                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.SystemFolderCannotEmpty(existing.name)))
                throw IllegalArgumentException(msg)
            }
            if (state.isUserProtectedFolder(folderId)) {
                val msg = "Protected folder \"${existing.name}\" cannot be emptied. Unprotect it first."
                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.UserFolderCannotEmpty(existing.name)))
                throw IllegalArgumentException(msg)
            }
            val protectedDescendant = state.firstProtectedDescendant(folderId)
            if (protectedDescendant != null) {
                val msg = "Folder \"${existing.name}\" contains protected folder \"${protectedDescendant.name}\" and cannot be emptied."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.AncestorContainsProtectedFolder(
                            folderName = existing.name,
                            protectedChildName = protectedDescendant.name,
                        ),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            evictionGuardHandler.requireFolderHasNoWornDescendant(existing, wornAction)
            val prePurgeDescendantIds = _inventory.value.subtreeFolderIds(folderId) - folderId
            inventoryRepository().purgeFolder(folderId.toString())
            var descendantFolderIds: Set<UUID> = emptySet()
            updateInventoryState { st, index ->
                descendantFolderIds = prePurgeDescendantIds + (st.subtreeFolderIds(folderId) - folderId)
                for (fid in descendantFolderIds) {
                    st.items[fid]?.forEach { item ->
                        if (index[item.id] == fid) index.remove(item.id)
                    }
                }
                st.items[folderId]?.forEach { item ->
                    if (index[item.id] == folderId) index.remove(item.id)
                }
                st.copy(
                    folders = st.folders - descendantFolderIds,
                    items = (st.items - descendantFolderIds) + (folderId to emptyList()),
                    loaded = st.loaded - descendantFolderIds,
                )
            }
            if (descendantFolderIds.isNotEmpty()) {
                singleMutationHandler.reconcileCofFolderLinksForRemovedFolders(descendantFolderIds)
            }
            system("Emptied folder")
        }
    }

    fun purgeInventoryFolder(folderId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    purgeInventoryFolderAsync(folderId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: InventoryGuardException) {
                    // Guard already emitted a typed error notice.
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not empty folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.EMPTY_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    suspend fun fetchNotecardBytesByAssetId(assetId: UUID): ByteArray {
        with(session) {
            if (isSentinelTextAssetId(assetId)) {
                throw java.io.IOException("This notecard has no readable asset ID.")
            }
            val cacheKey = "notecard_$assetId"
            val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
            if (cached != null) {
                onNotecardCached?.invoke(assetId)
                return cached
            }
            requireConnected()
            val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
                ?: throw java.io.IOException("This region does not offer the ViewerAsset capability.")
            val expectedDirGen = assetDiskCache?.dirGeneration()
            val url = ViewerSession.viewerAssetUrl(cap, "notecard_id", assetId)
            val r = http.get(url, mapOf("Accept" to "application/octet-stream"), 25_000)
            if (!r.ok) {
                throw java.io.IOException("Could not download notecard (HTTP ${r.status}).")
            }
            withContext(Dispatchers.IO) {
                assetDiskCache?.put(cacheKey, r.body, expectedDirGeneration = expectedDirGen)
            }
            onNotecardCached?.invoke(assetId)
            return r.body
        }
    }

    /**
     * Fetches and parses a notecard asset (`AT_NOTECARD = 7`) through the region's `ViewerAsset`
     * capability (`?notecard_id=<assetId>`), preserving any `LLEmbeddedItems` block.
     */
    suspend fun fetchNotecard(item: InventoryItem): ParsedNotecard {
        with(session) {
            requireConnected()
            val resolved = _inventory.value.resolveItem(item)
            if (resolved.isLink) {
                throw java.io.IOException("This linked notecard's original item is not loaded yet.")
            }
            val assetId = resolved.assetId
                ?: throw java.io.IOException("This notecard has no readable asset ID.")
            return fetchNotecardByAssetId(assetId)
        }
    }

    fun createUdpInventoryPacketSender(): UdpInventoryPacketSender = object : UdpInventoryPacketSender {
        private fun requireActiveCircuit(): Circuit = session.circuit ?: throw IllegalStateException("Not connected to simulator circuit")

        override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
            requireActiveCircuit().send(Messages.createInventoryFolder(session.agentId, session.sessionId, folderId, parentId, name, folderType))
        }

        override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
            requireActiveCircuit().send(Messages.updateInventoryFolder(session.agentId, session.sessionId, folderId, parentId, name, folderType))
        }

        override fun moveFolder(folderId: UUID, targetFolderId: UUID) {
            requireActiveCircuit().send(Messages.moveInventoryFolder(session.agentId, session.sessionId, folderId, targetFolderId))
        }

        override fun removeFolder(folderId: UUID) {
            requireActiveCircuit().send(Messages.removeInventoryFolder(session.agentId, session.sessionId, folderId))
        }

        override fun purgeFolder(folderId: UUID) {
            requireActiveCircuit().send(Messages.purgeInventoryDescendents(session.agentId, session.sessionId, folderId))
        }

        override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) {
            requireActiveCircuit().send(Messages.moveInventoryItem(session.agentId, session.sessionId, itemId, targetFolderId, newName))
        }

        override suspend fun copyItem(
            itemId: UUID,
            targetFolderId: UUID,
            newName: String,
            oldAgentId: UUID?,
        ): String? = with(session) {
            val activeCircuit = circuit ?: return null
            val callbackId = nextInventoryCallbackId()
            val replyDeferred = CompletableDeferred<InventoryItem>()
            val pending = PendingInventoryCreation(
                callbackId = callbackId,
                transactionId = Messages.NULL_UUID,
                syntheticItemId = Messages.NULL_UUID,
                folderId = targetFolderId,
                deferred = replyDeferred,
            )
            registerPendingCreation(pending)
            try {
                activeCircuit.send(
                    Messages.copyInventoryItem(
                        agentId = agentId,
                        sessionId = sessionId,
                        oldItemId = itemId,
                        newFolderId = targetFolderId,
                        newName = newName,
                        oldAgentId = oldAgentId ?: agentId,
                        callbackId = callbackId,
                    ),
                )
                withTimeoutOrNull(udpLinkReplyTimeoutMs) { replyDeferred.await() }
                    ?.id
                    ?.takeIf { it != Messages.NULL_UUID && it != itemId && it != targetFolderId }
                    ?.toString()
            } finally {
                pendingCreations.remove(pending)
            }
        }

        override fun updateItem(item: InventoryItem) {
            requireActiveCircuit().send(Messages.updateInventoryItem(session.agentId, session.sessionId, item))
        }

        override fun removeItem(itemId: UUID) {
            requireActiveCircuit().send(Messages.removeInventoryItem(session.agentId, session.sessionId, itemId))
        }

        override suspend fun linkItem(
            folderId: UUID,
            targetId: UUID,
            assetType: Int,
            invType: Int,
            name: String,
            description: String,
        ): String? = with(session) {
            val activeCircuit = requireActiveCircuit()
            val callbackId = nextInventoryCallbackId()
            val transactionId = UUID.randomUUID()
            val deferred = CompletableDeferred<UdpLinkReply>()
            val request = PendingLinkRequest(
                callbackId = callbackId,
                transactionId = transactionId,
                folderId = folderId,
                targetId = targetId,
                deferred = deferred,
            )
            pendingLinkRequests[callbackId] = request
            recordLocalInventoryTransaction(transactionId)
            try {
                activeCircuit.send(
                    Messages.linkInventoryItem(
                        agentId = agentId,
                        sessionId = sessionId,
                        folderId = folderId,
                        oldItemId = targetId,
                        assetType = assetType,
                        invType = invType,
                        name = name,
                        description = description,
                        callbackId = callbackId,
                        transactionId = transactionId,
                    ),
                )
                when (val reply = withTimeoutOrNull(udpLinkReplyTimeoutMs) { deferred.await() }) {
                    is UdpLinkReply.Approved ->
                        reply.itemId
                            ?.takeIf { it != Messages.NULL_UUID && it != targetId }
                            ?.toString()

                    UdpLinkReply.Rejected -> throw java.io.IOException(
                        "Simulator rejected inventory link for $targetId",
                    )

                    null -> null
                }
            } finally {
                pendingLinkRequests.remove(callbackId, request)
            }
        }
    }
}
