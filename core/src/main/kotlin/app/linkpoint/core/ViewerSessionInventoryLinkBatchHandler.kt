package app.linkpoint.core

import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.PartialBatchCreateLinksException
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.util.LocaleCollation
import kotlinx.coroutines.*
import java.util.UUID

internal suspend fun ViewerSession.createInventoryLinkAsyncImpl(
    itemId: UUID,
    targetFolderId: UUID,
    name: String = "",
): UUID {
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

/**
 * Creates an `AT_LINK` (assetType = 24) inventory link to [targetId] inside [targetFolderId]
 * using caller-supplied metadata when the target item is not yet loaded in memory.
 *
 * When [targetId] is already present in [inventory], all local safety checks (not a Library
 * item, not in Current Outfit, not in Trash, not already a link) are enforced and the loaded
 * item's `invType` remains authoritative, while non-blank caller-supplied [name] and
 * [description] values take precedence (falling back to the loaded item's metadata when blank).
 * When [targetId] is not loaded in memory, connection state, target UUID, asset type, and
 * destination folder are validated before sending the link creation request.
 */
internal suspend fun ViewerSession.createInventoryLinkWithMetadataAsyncImpl(
    targetId: UUID,
    targetFolderId: UUID,
    invType: Int,
    name: String,
    description: String = "",
    assetType: Int = InventoryLinkScanner.ASSET_LINK,
): UUID {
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

private suspend fun ViewerSession.createInventoryLinkInternal(
    targetId: UUID,
    targetFolderId: UUID,
    source: InventoryItem?,
    invType: Int,
    name: String,
    description: String,
): UUID {
    val state = _inventory.value
    if (source != null) {
        requireLinkTargetEligible(state, source)
    }
    requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
    requireRlvaCreateLinkAllowed(
        targetId = targetId,
        source = source,
        targetFolderId = targetFolderId,
    )
    val cleanName = name.trim().ifBlank { source?.name.orEmpty() }.take(63)
    val linkAssetType = InventoryLinkScanner.ASSET_LINK
    val linkInvType = source?.invType ?: invType
    val linkDescription = description.ifBlank { source?.description.orEmpty() }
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
                .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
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

/**
 * Creates multiple `AT_LINK` inventory links inside [targetFolderId] using
 * [InventoryRepository.createLinksWithVersions] in chunks of [AisClient.MAX_LINKS_PER_BATCH],
 * applying returned category versions and committing all directly confirmed links in a single
 * coalesced [updateInventoryState] call, with at most one deferred [fetchInventoryFolder] when
 * UDP fallback or ID-less 2xx responses leave unconfirmed links.
 */
internal suspend fun ViewerSession.createInventoryLinksBatchAsyncImpl(
    requests: List<InventoryLinkBatchRequest>,
    targetFolderId: UUID,
): InventoryLinkBatchResult {
    requireConnected()
    requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
    requireRlvaDestinationAllowed(targetFolderId)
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
                requireLinkTargetEligible(initialState, source)
            }
            val resolvedTargetId = source?.id ?: req.targetId
            requireRlvaCreateLinkAllowed(
                targetId = resolvedTargetId,
                source = source,
                targetFolderId = targetFolderId,
            )
            val cleanName = req.name.trim().ifBlank { source?.name.orEmpty() }.take(63)
            val linkInvType = source?.invType ?: req.invType
            val linkDescription = req.description.ifBlank { source?.description.orEmpty() }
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
                merged.sortWith(compareBy(LocaleCollation.stringComparator()) { it.name })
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
