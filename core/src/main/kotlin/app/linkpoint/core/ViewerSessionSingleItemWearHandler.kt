package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.PartialBatchCreateLinksException
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal class ViewerSessionSingleItemWearHandler(
    private val session: ViewerSession,
) {
    /**
     * Enqueues `AgentIsNowWearing` (and `AgentWearablesRequest` if any worn item lacks an asset ID).
     * Invoked exclusively from [WornWearablesStore.mutate] / [WornWearablesStore.updateAndTransmit]
     * while `wearablesSyncLock` is held so outgoing wire packets match commit order.
     */
    fun sendWornWearablesLocked(wearablesMap: Map<WearableType, List<WornWearable>>): Boolean {
        with(session) {
            val c = circuit ?: return false
            val list = flattenWornWearables(wearablesMap).take(WearableType.MAX_WORN_WEARABLES)
            c.send(Messages.agentIsNowWearing(agentId, sessionId, list.map { it.itemId to it.wearableType.code }, includeAllSlots = true))
            if (list.any { it.assetId == Messages.NULL_UUID }) {
                c.send(Messages.agentWearablesRequest(agentId, sessionId))
            }
            return true
        }
    }

    fun resolveAttachmentPointId(itemId: UUID): Int? {
        with(session) {
            val inv = _inventory.value
            val targetId = inv.findItem(itemId)?.let { inv.linkTargetId(it) } ?: itemId
            return attachmentStateReconciler.resolvePointId(targetId, scene, selfId)
                ?: if (targetId != itemId) attachmentStateReconciler.resolvePointId(itemId, scene, selfId) else null
        }
    }

    fun classifyAttachmentSlot(
        itemId: UUID,
        targetId: UUID = itemId,
    ): AttachmentSlotKind {
        val resolvedPointId = resolveAttachmentPointId(targetId)
            ?: if (itemId != targetId) resolveAttachmentPointId(itemId) else null
        return WornAttachmentTracker.classifyPointId(resolvedPointId)
    }

    fun parseCategoryVersionUuids(raw: Map<String, Int>): Map<UUID, Int> {
        with(session) {
            if (raw.isEmpty()) return emptyMap()
            val parsed = LinkedHashMap<UUID, Int>(raw.size)
            for ((idStr, ver) in raw) {
                runCatching { UUID.fromString(idStr) }.getOrNull()?.let { uuid ->
                    parsed[uuid] = ver
                }
            }
            return parsed
        }
    }

    fun applyCategoryVersions(versions: Map<UUID, Int>) {
        with(session) {
            if (versions.isEmpty()) return
            updateInventoryState { st, _ ->
                var changed = false
                val nextFolders = LinkedHashMap(st.folders)
                for ((fid, ver) in versions) {
                    val existing = nextFolders[fid] ?: continue
                    if (ver > existing.version) {
                        nextFolders[fid] = existing.copy(version = ver)
                        changed = true
                    }
                }
                if (changed) st.copy(folders = nextFolders) else st
            }
        }
    }

    suspend fun createInventoryLinksBatched(
        folderId: UUID,
        links: List<AisLinkRequest>,
    ): BatchedLinkCreationOutcome {
        with(session) {
            if (links.isEmpty()) {
                return BatchedLinkCreationOutcome(
                    confirmedCount = 0,
                    unconfirmedCount = 0,
                    failedCount = 0,
                    needsFolderRefresh = false,
                    firstError = null,
                )
            }
            val repo = inventoryRepository()
            val beforeIds = _inventory.value.items[folderId].orEmpty().mapTo(HashSet()) { it.id }
            val confirmedIds = HashSet<UUID>()
            val unconfirmedLinks = ArrayList<AisLinkRequest>()
            var confirmedCount = 0
            var failedCount = 0
            var needsFolderRefresh = false
            var firstError: Throwable? = null

            for (chunk in links.chunked(AisClient.MAX_LINKS_PER_BATCH)) {
                var partialException: PartialBatchCreateLinksException? = null
                val batchResult = try {
                    repo.createLinksWithVersions(folderId.toString(), chunk)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: PartialBatchCreateLinksException) {
                    partialException = e
                    e.partialResult
                } catch (e: AisHttpException) {
                    if (e.statusCode in 200..299) {
                        unconfirmedLinks += chunk
                        needsFolderRefresh = true
                        continue
                    }
                    failedCount += chunk.size
                    if (firstError == null) firstError = e
                    continue
                } catch (e: Exception) {
                    failedCount += chunk.size
                    if (firstError == null) firstError = e
                    continue
                }

                val versions = parseCategoryVersionUuids(batchResult.updatedCategoryVersions)
                if (versions.isNotEmpty()) {
                    applyCategoryVersions(versions)
                }

                val createdCount = if (partialException != null) {
                    minOf(chunk.size, batchResult.value.size)
                } else {
                    chunk.size
                }

                var chunkConfirmed = 0
                var chunkInvalid = 0
                for (index in 0 until createdCount) {
                    val rawId = batchResult.value.getOrNull(index)?.trim().orEmpty()
                    if (rawId.isEmpty()) {
                        unconfirmedLinks += chunk[index]
                        needsFolderRefresh = true
                        continue
                    }
                    val parsed = runCatching { UUID.fromString(rawId) }.getOrNull()
                    val isValid = parsed != null &&
                        parsed != Messages.NULL_UUID &&
                        parsed != folderId &&
                        !rawId.equals(chunk[index].targetId, ignoreCase = true)
                    if (isValid) {
                        confirmedIds += parsed
                        chunkConfirmed++
                    } else if (batchResult.usedAis) {
                        chunkInvalid++
                        if (firstError == null) {
                            firstError = IllegalStateException("Inventory service returned invalid outfit link UUID: '$rawId'")
                        }
                    } else {
                        unconfirmedLinks += chunk[index]
                        needsFolderRefresh = true
                    }
                }

                if (createdCount > 0) {
                    confirmedCount += chunkConfirmed
                    failedCount += chunkInvalid
                }

                if (partialException != null) {
                    val boundedFailedCount = partialException.failedIndices.count { it in chunk.indices }
                    val remainingCount = if (boundedFailedCount > 0) {
                        minOf(boundedFailedCount, chunk.size - createdCount)
                    } else {
                        chunk.size - createdCount
                    }
                    val cause = partialException.firstError
                    if (cause is AisHttpException && cause.statusCode in 200..299) {
                        if (remainingCount > 0) {
                            unconfirmedLinks += chunk.subList(createdCount, createdCount + remainingCount)
                        }
                        needsFolderRefresh = true
                    } else {
                        failedCount += remainingCount
                        needsFolderRefresh = true
                        if (firstError == null) firstError = cause
                    }
                }
            }

            if (unconfirmedLinks.isNotEmpty()) {
                var refreshError: Throwable? = null
                val refreshed = try {
                    fetchInventoryFolder(folderId, force = true)
                    true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    refreshError = t
                    false
                }
                if (!refreshed) {
                    failedCount += unconfirmedLinks.size
                    needsFolderRefresh = true
                    if (firstError == null) {
                        firstError = java.io.IOException(
                            "Failed to verify ${unconfirmedLinks.size} unconfirmed inventory link(s) via folder refresh.",
                            refreshError,
                        )
                    }
                } else {
                    val refreshedItems = _inventory.value.items[folderId].orEmpty()
                    val matchedIds = HashSet<UUID>()
                    var missingCount = 0
                    for (req in unconfirmedLinks) {
                        val targetUuid = runCatching { UUID.fromString(req.targetId) }.getOrNull()
                        val candidates = if (targetUuid != null) {
                            refreshedItems.filter { candidate ->
                                candidate.id != Messages.NULL_UUID &&
                                    candidate.id != targetUuid &&
                                    candidate.id != folderId &&
                                    candidate.id !in beforeIds &&
                                    candidate.id !in confirmedIds &&
                                    candidate.id !in matchedIds &&
                                    candidate.assetType == req.assetType &&
                                    candidate.assetId == targetUuid
                            }
                        } else {
                            emptyList()
                        }
                        val matched = candidates.firstOrNull { it.name.equals(req.name, ignoreCase = true) }
                            ?: candidates.firstOrNull()
                        if (matched != null) {
                            matchedIds += matched.id
                            confirmedCount++
                        } else {
                            missingCount++
                        }
                    }
                    if (missingCount > 0) {
                        failedCount += missingCount
                        needsFolderRefresh = true
                        if (firstError == null) {
                            firstError = java.io.IOException(
                                "Server did not confirm $missingCount of ${unconfirmedLinks.size} unconfirmed inventory link(s).",
                            )
                        }
                    }
                }
            }

            return BatchedLinkCreationOutcome(
                confirmedCount = confirmedCount,
                unconfirmedCount = 0,
                failedCount = failedCount,
                needsFolderRefresh = needsFolderRefresh,
                firstError = firstError,
            )
        }
    }

    fun needsLinkTargetFetch(item: InventoryItem, inv: InventoryState = session._inventory.value): Boolean {
        with(session) {
            val resolution = wearingLinkResolver.resolve(item, inv) as? WearingLinkResolution.NeedsFetch
                ?: return false
            return allWornWearables().none { it.itemId == resolution.targetId && it.assetId != Messages.NULL_UUID }
        }
    }

    /**
     * Equip a clothing (`assetType == 5`) or body-part (`assetType == 13`) wearable via
     * `AgentWearablesUpdate` + `AgentIsNowWearing`, sync its Current Outfit Folder link, and push
     * `AgentSetAppearance`. Objects/meshes (`assetType == 6 || 49`) are routed to [attachInventoryItemResult].
     *
     * Single-layer slots (`isBodyPart` or `PHYSICS`) are always replaced. Stackable clothing and
     * Bakes on Mesh slots append when [replace] is `false` and replace the slot when [replace] is `true`.
     */
    fun wearItemResult(item: InventoryItem, replace: Boolean = false): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            if (!canQueueWearLinkTargetPrefetch(item)) {
                outfitMutationBusyResult()?.let { return it }
            }
            return wearItemResultInternal(item, replace)
        }
    }

    fun wearItemResultInternal(item: InventoryItem, replace: Boolean = false): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            when (val resolution = wearingLinkResolver.resolve(item, inv)) {
                is WearingLinkResolution.InTrash -> {
                    val msg = "Restore \"${resolution.item.name}\" from Trash before wearing it."
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(resolution.item.name, TrashBlockedAction.WEAR)))
                    return OutfitActionResult.Failed(msg)
                }

                is WearingLinkResolution.Broken -> {
                    val msg = "Could not load linked item \"${item.name}\""
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                    if (item.invType == 18) {
                        requestAgentWearables()
                    }
                    return OutfitActionResult.Failed(msg)
                }

                is WearingLinkResolution.NeedsFetch -> {
                    val isAttachmentLink = resolution.unresolvedLink.invType == 6 ||
                        resolution.unresolvedLink.invType == 17 ||
                        resolution.unresolvedLink.invType == 22
                    if (needsLinkTargetFetch(item, inv)) {
                        if (!isAttachmentLink && !rlva.canAddOutfit()) {
                            val msg = "Outfit changes are restricted by RLVa"
                            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                            return OutfitActionResult.BlockedByRlva(msg)
                        }
                        if (!hasItemFetchCapability()) {
                            val msg = "Could not load linked item \"${item.name}\""
                            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                            if (!isAttachmentLink) {
                                requestAgentWearables()
                            }
                            return OutfitActionResult.Failed(msg)
                        }
                        if (!inFlightLinkTargetFetches.add(resolution.targetId)) {
                            return OutfitActionResult.Success(
                                itemCount = 1,
                                detail = "Already loading linked item \"${item.name}\"...",
                            )
                        }
                        scope.launch {
                            try {
                                ensureLinkTargetsLoaded(listOf(resolution.unresolvedLink))
                                withOutfitMutationLock {
                                    if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                                    val updatedInv = _inventory.value
                                    when (val refreshed = wearingLinkResolver.resolve(item, updatedInv)) {
                                        is WearingLinkResolution.InTrash -> {
                                            val _ = _notices.tryEmit(
                                                ViewerNotice.Error("Restore \"${refreshed.item.name}\" from Trash before wearing it.", typedReason = SessionNoticeReason.ItemInTrashBeforeAction(refreshed.item.name, TrashBlockedAction.WEAR)),
                                            )
                                        }

                                        is WearingLinkResolution.Resolved -> {
                                            val _ = wearResolvedItem(refreshed.targetItem, replace, sourceItemId = item.id)
                                        }

                                        is WearingLinkResolution.Broken,
                                        is WearingLinkResolution.NeedsFetch,
                                        -> {
                                            val _ = _notices.tryEmit(
                                                ViewerNotice.Error("Could not load linked item \"${item.name}\"", typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)),
                                            )
                                            if (!isAttachmentLink) {
                                                requestAgentWearables()
                                            }
                                        }
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                val msg = e.message?.takeIf { it.isNotBlank() }
                                    ?: "Could not load linked item \"${item.name}\""
                                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name, e.message?.takeIf { it.isNotBlank() })))
                            } finally {
                                val _ = inFlightLinkTargetFetches.remove(resolution.targetId)
                            }
                        }
                        return OutfitActionResult.Success(itemCount = 1, detail = "Loading linked item \"${item.name}\"...")
                    }
                    val resolved = resolveLinkedItem(item, inv)
                    if (inv.isItemOrTargetInTrash(item, resolved)) {
                        val msg = "Restore \"${resolved.name}\" from Trash before wearing it."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(resolved.name, TrashBlockedAction.WEAR)))
                        return OutfitActionResult.Failed(msg)
                    }
                    return wearResolvedItem(resolved, replace, sourceItemId = item.id)
                }

                is WearingLinkResolution.Resolved -> {
                    return wearResolvedItem(resolution.targetItem, replace, sourceItemId = item.id)
                }
            }
        }
    }

    fun copyLibraryItemToPersonalInventoryAndThen(
        resolved: InventoryItem,
        inv: InventoryState,
        actionVerb: String,
        onCopied: (InventoryItem) -> OutfitActionResult,
    ): OutfitActionResult {
        with(session) {
            if (resolved.isLink) {
                val msg = "Cannot copy inventory link \"${resolved.name}\"."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CannotCopyInventoryLink(resolved.name)))
                return OutfitActionResult.Failed(msg)
            }
            if (!resolved.canOwnerCopy) {
                val msg = "Cannot copy \"${resolved.name}\" because you do not have copy permission."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.NoCopyPermission(resolved.name)))
                return OutfitActionResult.Failed(msg)
            }
            val targetFolderId = defaultFolderForAssetType(resolved.assetType)
            if (targetFolderId == Messages.NULL_UUID || inv.isLibraryFolder(targetFolderId)) {
                val msg = "Personal inventory is not ready yet; try again in a moment."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.PersonalInventoryNotReady))
                return OutfitActionResult.Failed(msg)
            }
            if (!inFlightLibraryItemCopies.add(resolved.id)) {
                return OutfitActionResult.Success(
                    itemCount = 1,
                    detail = "Already copying \"${resolved.name}\" to My Inventory…",
                )
            }
            scope.launch {
                try {
                    val copiedId = copyInventoryItemAsync(resolved.id, targetFolderId)
                    withOutfitMutationLock {
                        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                        val latestInv = _inventory.value
                        val copiedItem = latestInv.findItem(copiedId)
                        if (copiedItem == null || latestInv.isLibraryItem(copiedItem)) {
                            val msg = "Could not copy \"${resolved.name}\" to My Inventory."
                            val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CopyToMyInventoryFailed(resolved.name)))
                            return@withOutfitMutationLock
                        }
                        val _ = onCopied(copiedItem)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() }
                        ?: "Could not copy \"${resolved.name}\" to My Inventory."
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CopyToMyInventoryFailed(resolved.name, e.message?.takeIf { it.isNotBlank() })))
                } finally {
                    val _ = inFlightLibraryItemCopies.remove(resolved.id)
                }
            }
            val statusText = "Copying \"${resolved.name}\" to My Inventory to $actionVerb…"
            system(statusText)
            return OutfitActionResult.Success(itemCount = 1, detail = statusText)
        }
    }

    private fun wearResolvedItem(
        resolved: InventoryItem,
        replace: Boolean = false,
        sourceItemId: UUID? = null,
    ): OutfitActionResult {
        with(session) {
            val slot = resolveWearableType(resolved)
            if (slot == null) {
                return if (resolved.assetType == 6 || resolved.assetType == 49) {
                    attachInventoryItemResultInternal(
                        resolved,
                        attachmentPt = 0,
                        add = !replace,
                        sourceItemId = sourceItemId ?: resolved.id,
                    )
                } else {
                    OutfitActionResult.UnsupportedItem(
                        assetType = resolved.assetType,
                        detail = "\"${resolved.name}\" cannot be worn or attached.",
                    )
                }
            }
            val effectiveReplace = replace || !slot.allowsMultipleLayers
            val inv = _inventory.value
            if (inv.isLibraryItem(resolved)) {
                val current = wornWearables.value
                val existingList = current[slot].orEmpty()
                val replacedIds = if (effectiveReplace) {
                    existingList.map { it.itemId }.filter { it != resolved.id }.toSet()
                } else {
                    emptySet()
                }
                val wearDecision = attachmentRlvaGate.canWearWearable(slot, listOfNotNull(sourceItemId, resolved.id), replacedIds)
                if (wearDecision is AttachmentRlvaGate.Decision.Blocked) {
                    val _ = _notices.tryEmit(ViewerNotice.Error(wearDecision.reason, typedReason = wearDecision.typedReason))
                    return OutfitActionResult.BlockedByRlva(wearDecision.reason)
                }
                val resolvedAssetId = resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                val matchingExisting = existingList.firstOrNull { it.itemId == resolved.id }
                val effectiveAssetId = resolvedAssetId
                    ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
                if (effectiveAssetId == null) {
                    val msg = "Could not load linked item \"${resolved.name}\""
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(resolved.name)))
                    requestAgentWearables()
                    return OutfitActionResult.Failed(msg)
                }
                if (!wornWearablesStore.isSyncedFromServer) {
                    if (wearablesRequestSent.compareAndSet(false, true)) {
                        circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                    }
                    val msg = "Syncing current wearables from server; try again in a moment"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.WearablesSyncingFromServer))
                    return OutfitActionResult.Failed(msg)
                }
                val alreadyInSlot = existingList.any { it.itemId == resolved.id }
                val currentTotal = current.values.sumOf { it.size }
                val newTotal = currentTotal - replacedIds.size + if (alreadyInSlot) 0 else 1
                if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                    val msg = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once"
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            text = msg,
                            typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                            expectedUserError = true,
                        ),
                    )
                    return OutfitActionResult.Failed(msg)
                }
                return copyLibraryItemToPersonalInventoryAndThen(
                    resolved = resolved,
                    inv = inv,
                    actionVerb = "wear",
                ) { copiedItem ->
                    wearResolvedItem(copiedItem, replace)
                }
            }

            var committedReplacedIds: Set<UUID> = emptySet()
            var committedOrderDescriptions: Map<UUID, String> = emptyMap()
            var committedStackableOrder: Map<WearableType, List<UUID>> = emptyMap()
            var failureResult: OutfitActionResult? = null
            var noticeToEmit: ViewerNotice? = null
            var requestWearablesAfterLock = false
            var sendInitialWearablesRequestAfterLock = false
            enqueueGuardedWearableLayerOrderMutation(
                guardLayerOrder = slot.allowsMultipleLayers,
                triggerSync = true,
                mutateLocalState = {
                    commitWearableMutation(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.forWearItem(
                            slot = slot,
                            replace = effectiveReplace,
                            itemIds = setOfNotNull(sourceItemId, resolved.id),
                        ),
                    ) { current, syncedFromServer ->
                        val existingList = current[slot].orEmpty()
                        val replacedIds = if (effectiveReplace) {
                            existingList.map { it.itemId }.filter { it != resolved.id }.toSet()
                        } else {
                            emptySet()
                        }
                        val wearDecision = attachmentRlvaGate.canWearWearable(slot, listOfNotNull(sourceItemId, resolved.id), replacedIds)
                        if (wearDecision is AttachmentRlvaGate.Decision.Blocked) {
                            noticeToEmit = ViewerNotice.Error(wearDecision.reason, typedReason = wearDecision.typedReason)
                            failureResult = OutfitActionResult.BlockedByRlva(wearDecision.reason)
                            return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        }
                        val resolvedAssetId = resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                        val matchingExisting = existingList.firstOrNull { it.itemId == resolved.id }
                        val effectiveAssetId = resolvedAssetId
                            ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
                        if (effectiveAssetId == null) {
                            val msg = "Could not load linked item \"${resolved.name}\""
                            noticeToEmit = ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(resolved.name))
                            requestWearablesAfterLock = true
                            failureResult = OutfitActionResult.Failed(msg)
                            return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        }
                        if (!syncedFromServer) {
                            val msg = "Syncing current wearables from server; try again in a moment"
                            noticeToEmit = ViewerNotice.Error(msg, typedReason = SessionNoticeReason.WearablesSyncingFromServer)
                            sendInitialWearablesRequestAfterLock = true
                            failureResult = OutfitActionResult.Failed(msg)
                            return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        }
                        val alreadyInSlot = existingList.any { it.itemId == resolved.id }
                        val currentTotal = current.values.sumOf { it.size }
                        val newTotal = currentTotal - replacedIds.size + if (alreadyInSlot) 0 else 1
                        if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                            val msg = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once"
                            noticeToEmit = ViewerNotice.Error(
                                text = msg,
                                typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                                expectedUserError = true,
                            )
                            failureResult = OutfitActionResult.Failed(msg)
                            return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        }
                        val newWorn = WornWearable(
                            wearableType = slot,
                            itemId = resolved.id,
                            assetId = effectiveAssetId,
                            name = resolved.name.ifBlank { slot.label },
                        )
                        val updated = LinkedHashMap(current)
                        updated[slot] = if (effectiveReplace) {
                            listOf(newWorn)
                        } else if (alreadyInSlot) {
                            existingList.map { if (it.itemId == resolved.id) newWorn else it }
                        } else {
                            existingList + newWorn
                        }
                        val updatedSlotLayers = updated[slot].orEmpty()
                        committedReplacedIds = replacedIds
                        committedOrderDescriptions = if (slot.allowsMultipleLayers) {
                            WearableLayerOrderPlanner.plan(mapOf(slot to updatedSlotLayers)).descriptionsByTargetId
                        } else {
                            emptyMap()
                        }
                        committedStackableOrder = buildStackableOrderBySlot(updated, setOf(slot))
                        WornWearablesStore.MutationDecision(updated, Unit, commit = true, transmit = true)
                    }
                },
                shouldEnqueueCofSync = { failureResult == null },
                cofMutation = {
                    cofCoordinator.syncAddItems(
                        itemsToLink = listOf(resolved),
                        replacedItemIds = committedReplacedIds,
                        wearableOrderDescriptions = committedOrderDescriptions,
                    )
                },
                resolveStackableOrderAfterMutation = { committedStackableOrder },
            )
            noticeToEmit?.let { val _ = _notices.tryEmit(it) }
            if (requestWearablesAfterLock) {
                requestAgentWearables()
            } else if (sendInitialWearablesRequestAfterLock && wearablesRequestSent.compareAndSet(false, true)) {
                circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
            }
            failureResult?.let { return it }
            system("Wearing ${resolved.name} (${slot.label})")
            return OutfitActionResult.Success(itemCount = 1, detail = "Wearing ${resolved.name} (${slot.label})")
        }
    }

    /**
     * Remove all worn clothing wearables from [wearableType], updating `AgentWearablesUpdate`,
     * `AgentIsNowWearing`, COF links, and `AgentSetAppearance`, returning a typed [OutfitActionResult].
     * Refuses to remove mandatory base body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) or RLVa-locked layers.
     */
    fun takeOffWearableResult(wearableType: WearableType): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            if (wearableType.isBodyPart) {
                _notices.tryEmit(ViewerNotice.Error("Cannot remove required body part (${wearableType.label}) without a replacement", typedReason = SessionNoticeReason.CannotRemoveRequiredBodyPart(wearableType)))
                return OutfitActionResult.MandatoryBodyPart(wearableType)
            }
            if (!rlva.canRemoveOutfit(wearableType.rlvaName)) {
                val msg = "Removing ${wearableType.label} is restricted by RLVa"
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaRemoveWearableRestricted(wearableType)))
                return OutfitActionResult.BlockedByRlva(msg)
            }
            var blockedDecision: AttachmentRlvaGate.Decision.Blocked? = null
            val existingList = commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
            ) { current, _ ->
                val layers = current[wearableType].orEmpty()
                if (layers.isEmpty()) {
                    WornWearablesStore.MutationDecision(current, null, commit = false, transmit = false)
                } else {
                    val part = attachmentRlvaGate.partitionDetachableWearables(layers)
                    blockedDecision = part.firstBlocked
                    if (part.removable.isEmpty()) {
                        WornWearablesStore.MutationDecision(current, emptyList(), commit = false, transmit = false)
                    } else {
                        val updated = LinkedHashMap(current)
                        if (part.locked.isEmpty()) updated.remove(wearableType) else updated[wearableType] = part.locked
                        WornWearablesStore.MutationDecision(updated, part.removable, commit = true, transmit = true)
                    }
                }
            } ?: return OutfitActionResult.NotWorn("${wearableType.label} is not currently worn.")
            if (existingList.isEmpty()) {
                val blocked = blockedDecision!!
                val _ = _notices.tryEmit(ViewerNotice.Error(blocked.reason, typedReason = blocked.typedReason))
                return OutfitActionResult.BlockedByRlva(blocked.reason)
            }
            val removedIds = existingList.map { it.itemId }.toSet()
            appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                val _ = cofCoordinator.removeLinksMatching(removedIds)
            }
            val removedLabel = if (existingList.size == 1) {
                existingList.first().name.ifBlank { wearableType.label }
            } else {
                "${existingList.size} ${wearableType.label} layers"
            }
            system("Took off $removedLabel")
            return OutfitActionResult.Success(itemCount = existingList.size, detail = "Took off $removedLabel")
        }
    }

    /** Remove a single currently worn wearable identified by its inventory [itemId] (or link ID), returning a typed [OutfitActionResult]. */
    fun takeOffWearableItemResult(itemId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return takeOffWearableItemResultInternal(itemId)
        }
    }

    fun takeOffWearableItemResultInternal(itemId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            val unwrappedId = inv.findItem(itemId)?.let { inv.linkTargetId(it) }
            var matchedSlot: WearableType? = null
            var matchedTargetWearable: WornWearable? = null
            var matchedStackableOrder: Map<WearableType, List<UUID>> = emptyMap()
            var earlyFailure: OutfitActionResult? = null
            var noticeToEmit: ViewerNotice? = null
            var mutationToken: Any? = null
            val committedMatched = commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(
                    extraPartialItemIds = setOfNotNull(itemId, unwrappedId),
                ),
            ) { current, _ ->
                val matched = current.entries.firstNotNullOfOrNull { (slot, layers) ->
                    layers.firstOrNull { it.itemId == itemId }?.let { slot to it }
                } ?: unwrappedId?.let { target ->
                    current.entries.firstNotNullOfOrNull { (slot, layers) ->
                        layers.firstOrNull { it.itemId == target }?.let { slot to it }
                    }
                } ?: return@commitWearableMutation WornWearablesStore.MutationDecision(current, false, commit = false, transmit = false)

                val (slot, targetWearable) = matched
                if (slot.isBodyPart) {
                    noticeToEmit = ViewerNotice.Error("Cannot remove required body part (${slot.label}) without a replacement", typedReason = SessionNoticeReason.CannotRemoveRequiredBodyPart(slot))
                    earlyFailure = OutfitActionResult.MandatoryBodyPart(slot)
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, false, commit = false, transmit = false)
                }
                val removeDecision = attachmentRlvaGate.canRemoveWearable(slot, listOfNotNull(itemId, unwrappedId, targetWearable.itemId))
                if (removeDecision is AttachmentRlvaGate.Decision.Blocked) {
                    noticeToEmit = ViewerNotice.Error(removeDecision.reason, typedReason = removeDecision.typedReason)
                    earlyFailure = OutfitActionResult.BlockedByRlva(removeDecision.reason)
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, false, commit = false, transmit = false)
                }
                val remaining = current[slot].orEmpty().filterNot { it.itemId == targetWearable.itemId }
                val updated = LinkedHashMap(current)
                if (remaining.isEmpty()) {
                    updated.remove(slot)
                } else {
                    updated[slot] = remaining
                }
                val stackableOrderBySlot = buildStackableOrderBySlot(updated, setOf(slot))
                if (stackableOrderBySlot.isNotEmpty()) {
                    val token = Any()
                    val _ = pendingLayerOrderMutations.add(token)
                    mutationToken = token
                }
                matchedSlot = slot
                matchedTargetWearable = targetWearable
                matchedStackableOrder = stackableOrderBySlot
                WornWearablesStore.MutationDecision(updated, true, commit = true, transmit = true)
            }
            noticeToEmit?.let { val _ = _notices.tryEmit(it) }
            earlyFailure?.let { return it }
            if (committedMatched) {
                val slot = matchedSlot!!
                val targetWearable = matchedTargetWearable!!
                val targetIds = setOfNotNull(itemId, targetWearable.itemId, unwrappedId)
                val token = mutationToken
                var handedOffToCofSync = false
                try {
                    appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                        try {
                            val shouldSyncOrder = cofCoordinator.removeLinksMatching(targetIds)
                            if (shouldSyncOrder && matchedStackableOrder.isNotEmpty()) {
                                val _ = syncStackableLayerOrders(matchedStackableOrder)
                            }
                        } finally {
                            if (token != null) {
                                releaseWearableLayerOrderMutation(token)
                            }
                        }
                    }
                    handedOffToCofSync = true
                } finally {
                    if (token != null && !handedOffToCofSync) {
                        releaseWearableLayerOrderMutation(token)
                    }
                }
                val displayName = targetWearable.name.ifBlank { slot.label }
                system("Took off $displayName")
                return OutfitActionResult.Success(itemCount = 1, detail = "Took off $displayName")
            }
            val cofId = currentOutfitFolderId()
            val cofItem = cofId?.let { inv.items[it] }?.firstOrNull {
                it.assetType == AT_LINK &&
                    it.isDeletableCofLink() &&
                    (it.id == itemId || it.assetId == itemId || it.assetId == unwrappedId)
            }
            if (cofItem != null) {
                if (isBodyPartItem(cofItem, inv)) {
                    val slot = resolveWearableSlot(cofItem, inv)
                    _notices.tryEmit(ViewerNotice.Error("Cannot remove required body part (${slot?.label ?: "Body part"}) without a replacement", typedReason = SessionNoticeReason.CannotRemoveRequiredBodyPart(slot)))
                    return OutfitActionResult.MandatoryBodyPart(slot)
                }
                val slot = resolveWearableSlot(cofItem, inv)
                if (slot != null) {
                    val removeDecision = attachmentRlvaGate.canRemoveWearable(
                        slot,
                        listOfNotNull(itemId, unwrappedId, cofItem.id, cofItem.assetId),
                    )
                    if (removeDecision is AttachmentRlvaGate.Decision.Blocked) {
                        _notices.tryEmit(ViewerNotice.Error(removeDecision.reason, typedReason = removeDecision.typedReason))
                        return OutfitActionResult.BlockedByRlva(removeDecision.reason)
                    }
                    val removedItemIds = if (slot.allowsMultipleLayers) {
                        setOfNotNull(itemId, cofItem.id, cofItem.assetId, unwrappedId)
                    } else {
                        emptySet()
                    }
                    clearDirtyAppearanceSlots(setOf(slot), itemIds = removedItemIds)
                    enqueueGuardedWearableLayerOrderMutation(
                        guardLayerOrder = slot.allowsMultipleLayers,
                        triggerSync = true,
                        cofMutation = {
                            cofCoordinator.removeLinksByIds(cofId, listOf(cofItem.id))
                        },
                        resolveStackableOrderAfterMutation = {
                            if (!slot.allowsMultipleLayers) {
                                emptyMap()
                            } else {
                                val latestInv = _inventory.value
                                val remainingSlotLinks = latestInv.items[cofId].orEmpty()
                                    .filter { entry ->
                                        entry.assetType == AT_LINK &&
                                            entry.assetId != null &&
                                            resolveWearableSlot(entry, latestInv) == slot
                                    }
                                val orderedRemainingTargets = app.linkpoint.core.model.WearableLayerOrderCodec
                                    .sortBySlotOrder(
                                        entries = remainingSlotLinks,
                                        slotOf = { slot },
                                        descriptionOf = { it.description },
                                    )
                                    .mapNotNull { it.assetId }
                                    .distinct()
                                if (orderedRemainingTargets.isNotEmpty()) {
                                    mapOf(slot to orderedRemainingTargets)
                                } else {
                                    emptyMap()
                                }
                            }
                        },
                    )
                    return OutfitActionResult.Success(itemCount = 1, detail = "Took off ${slot.label}")
                }
            }
            return OutfitActionResult.NotWorn("Item is not currently worn.")
        }
    }

    /**
     * Reorder a stacked wearable layer identified by [itemId] (or its COF link ID) within its
     * [WearableType] slot by [delta] (negative moves toward skin/base, positive moves toward
     * outer/top), returning a typed [OutfitActionResult].
     */
    fun moveWearableLayerResult(itemId: UUID, delta: Int): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            if (delta == 0) {
                return OutfitActionResult.Failed("Layer order is unchanged.")
            }
            val inv = _inventory.value
            val unwrappedId = inv.findItem(itemId)?.let { inv.linkTargetId(it) }
            val cofId = currentOutfitFolderId()
            val cofItems = cofId?.let { inv.items[it] }.orEmpty()

            var movedSlot: WearableType? = null
            var committedStackableOrder: Map<WearableType, List<UUID>> = emptyMap()
            var failureResult: OutfitActionResult? = null
            var noticeToEmit: ViewerNotice? = null
            var mutationToken: Any? = null
            commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
            ) { current, syncedFromServer ->
                val liveMatch = current.entries.firstNotNullOfOrNull { (slot, layers) ->
                    layers.firstOrNull { it.itemId == itemId }?.let { slot to it.itemId }
                } ?: unwrappedId?.let { target ->
                    current.entries.firstNotNullOfOrNull { (slot, layers) ->
                        layers.firstOrNull { it.itemId == target }?.let { slot to it.itemId }
                    }
                }
                val matched = liveMatch ?: cofItems.firstNotNullOfOrNull { entry ->
                    if (entry.assetType != AT_LINK || entry.assetId == null || entry.id == entry.assetId) {
                        return@firstNotNullOfOrNull null
                    }
                    if (!isWearableItem(entry, inv)) return@firstNotNullOfOrNull null
                    val entrySlot = resolveWearableSlot(entry, inv) ?: return@firstNotNullOfOrNull null
                    val entryTargetId = inv.linkTargetId(entry)
                    if (entry.id == itemId || entry.assetId == itemId || entryTargetId == itemId ||
                        (unwrappedId != null && (entry.assetId == unwrappedId || entryTargetId == unwrappedId))
                    ) {
                        entrySlot to entryTargetId
                    } else {
                        null
                    }
                }
                if (matched == null) {
                    failureResult = OutfitActionResult.NotWorn("Wearable layer is not currently worn.")
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }

                val (slot, targetItemId) = matched
                val layers = ArrayList<WornWearable>(current[slot].orEmpty())
                val knownItemIds = HashSet<UUID>(layers.size + cofItems.size)
                for (slotLayers in current.values) {
                    for (worn in slotLayers) {
                        val _ = knownItemIds.add(worn.itemId)
                    }
                }
                if (cofItems.isNotEmpty()) {
                    val cofSlotEntries = ArrayList<InventoryItem>()
                    for (entry in cofItems) {
                        if (entry.assetType != AT_LINK || entry.assetId == null || entry.id == entry.assetId) continue
                        if (!isWearableItem(entry, inv)) continue
                        if (resolveWearableSlot(entry, inv) != slot) continue
                        val entryTargetId = inv.linkTargetId(entry)
                        if (entryTargetId in knownItemIds || entry.id in knownItemIds) continue
                        val _ = cofSlotEntries.add(entry)
                    }
                    val orderedCofEntries = WearableLayerOrderCodec.sortBySlotOrder(
                        entries = cofSlotEntries,
                        slotOf = { slot },
                        descriptionOf = { it.description },
                    )
                    for (entry in orderedCofEntries) {
                        val entryTargetId = inv.linkTargetId(entry)
                        if (entryTargetId in knownItemIds || entry.id in knownItemIds) continue
                        val resolved = inv.resolveItem(entry)
                        val resolvedName = resolved.name.ifBlank { entry.name }.ifBlank { slot.label }
                        val wearableAssetId = if (resolved.isLink) Messages.NULL_UUID else (resolved.assetId ?: Messages.NULL_UUID)
                        val _ = knownItemIds.add(entryTargetId)
                        val _ = layers.add(
                            WornWearable(
                                wearableType = slot,
                                itemId = entryTargetId,
                                assetId = wearableAssetId,
                                name = resolvedName,
                            ),
                        )
                    }
                }
                val index = layers.indexOfFirst { it.itemId == targetItemId }
                if (index < 0) {
                    failureResult = OutfitActionResult.NotWorn("Wearable layer is not currently worn.")
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }
                if (!slot.allowsMultipleLayers || layers.size < 2) {
                    failureResult = OutfitActionResult.Failed("${slot.label} cannot be reordered without multiple worn layers.")
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }
                val targetIndex = (index + delta).coerceIn(0, layers.lastIndex)
                if (targetIndex == index) {
                    val edge = if (delta > 0) "top" else "bottom"
                    failureResult = OutfitActionResult.Failed("Layer is already at the $edge of ${slot.label}.")
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }
                if (!rlva.canModifyOutfit() || !rlva.canAddOutfit(slot.rlvaName) || !rlva.canRemoveOutfit(slot.rlvaName)) {
                    val detail = "Reordering ${slot.label} layers is restricted by RLVa"
                    noticeToEmit = ViewerNotice.Error(detail, typedReason = SessionNoticeReason.RlvaReorderWearableRestricted(slot))
                    failureResult = OutfitActionResult.BlockedByRlva(detail)
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }
                val reordered = layers.toMutableList()
                val moved = reordered.removeAt(index)
                reordered.add(targetIndex, moved)
                val updated = LinkedHashMap(current)
                updated[slot] = reordered
                val stackableOrderBySlot = buildStackableOrderBySlot(updated, setOf(slot))
                if (stackableOrderBySlot.isNotEmpty()) {
                    val token = Any()
                    val _ = pendingLayerOrderMutations.add(token)
                    mutationToken = token
                }
                movedSlot = slot
                committedStackableOrder = stackableOrderBySlot
                WornWearablesStore.MutationDecision(
                    nextWearables = updated,
                    result = Unit,
                    commit = syncedFromServer,
                    transmit = syncedFromServer,
                )
            }
            noticeToEmit?.let { val _ = _notices.tryEmit(it) }
            failureResult?.let { return it }
            val slot = movedSlot!!
            val token = mutationToken
            var handedOffToCofSync = false
            try {
                appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                    try {
                        if (committedStackableOrder.isNotEmpty()) {
                            val _ = syncStackableLayerOrders(committedStackableOrder)
                        }
                    } finally {
                        if (token != null) {
                            releaseWearableLayerOrderMutation(token)
                        }
                    }
                }
                handedOffToCofSync = true
            } finally {
                if (token != null && !handedOffToCofSync) {
                    releaseWearableLayerOrderMutation(token)
                }
            }
            return OutfitActionResult.Success(itemCount = 1, detail = "Updated layer order for ${slot.label}")
        }
    }

    fun buildStackableOrderBySlot(
        wearables: Map<WearableType, List<WornWearable>>,
        slots: Set<WearableType>? = null,
    ): Map<WearableType, List<UUID>> {
        with(session) {
            val planned = WearableLayerOrderPlanner.plan(wearables).orderedTargetIdsBySlot
            if (slots == null) return planned
            if (slots.isEmpty() || planned.isEmpty()) return emptyMap()
            val filtered = LinkedHashMap<WearableType, List<UUID>>(slots.size)
            for (slot in slots) {
                if (!slot.allowsMultipleLayers) continue
                val targetIds = planned[slot]
                if (!targetIds.isNullOrEmpty()) {
                    filtered[slot] = targetIds
                }
            }
            return filtered
        }
    }

    fun enqueueGuardedWearableLayerOrderMutation(
        stackableOrderBySlot: Map<WearableType, List<UUID>> = emptyMap(),
        guardLayerOrder: Boolean = stackableOrderBySlot.isNotEmpty(),
        triggerSync: Boolean = true,
        mutateLocalState: () -> Unit = {},
        shouldEnqueueCofSync: () -> Boolean = { true },
        cofMutation: suspend () -> Boolean,
        resolveStackableOrderAfterMutation: (() -> Map<WearableType, List<UUID>>)? = null,
        onFinally: () -> Unit = {},
    ) {
        with(session) {
            val mutationToken = if (guardLayerOrder) Any() else null
            if (mutationToken != null) {
                val _ = pendingLayerOrderMutations.add(mutationToken)
            }
            var handedOffToCofSync = false
            try {
                mutateLocalState()
                if (shouldEnqueueCofSync()) {
                    appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = triggerSync) {
                        try {
                            val shouldSyncOrder = cofMutation()
                            if (shouldSyncOrder) {
                                val effectiveOrder = resolveStackableOrderAfterMutation?.invoke() ?: stackableOrderBySlot
                                if (effectiveOrder.isNotEmpty()) {
                                    val _ = syncStackableLayerOrders(effectiveOrder)
                                }
                            }
                        } finally {
                            try {
                                onFinally()
                            } finally {
                                if (mutationToken != null) {
                                    releaseWearableLayerOrderMutation(mutationToken)
                                }
                            }
                        }
                    }
                    handedOffToCofSync = true
                }
            } finally {
                if (!handedOffToCofSync) {
                    try {
                        onFinally()
                    } finally {
                        if (mutationToken != null) {
                            releaseWearableLayerOrderMutation(mutationToken)
                        }
                    }
                }
            }
        }
    }

    suspend fun runGuardedWearableLayerOrderMutation(
        stackableOrderBySlot: Map<WearableType, List<UUID>> = emptyMap(),
        guardLayerOrder: Boolean = stackableOrderBySlot.isNotEmpty(),
        triggerSync: Boolean = true,
        timeoutMs: Long? = null,
        swallowCofErrors: Boolean = false,
        mutateLocalState: suspend () -> Unit = {},
        shouldRunCofSync: () -> Boolean = { true },
        onSkippedCofSync: () -> Unit = {},
        cofMutation: suspend () -> Boolean,
        resolveStackableOrderAfterMutation: (() -> Map<WearableType, List<UUID>>)? = null,
    ): Boolean {
        with(session) {
            val mutationToken = if (guardLayerOrder) Any() else null
            if (mutationToken != null) {
                val _ = pendingLayerOrderMutations.add(mutationToken)
            }
            try {
                mutateLocalState()
                if (!shouldRunCofSync()) {
                    onSkippedCofSync()
                    return false
                }
                val runSync: suspend () -> Boolean = {
                    appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = triggerSync) {
                        val shouldSyncOrder = cofMutation()
                        val effectiveOrder = resolveStackableOrderAfterMutation?.invoke() ?: stackableOrderBySlot
                        if (!shouldSyncOrder) {
                            false
                        } else if (effectiveOrder.isNotEmpty()) {
                            syncStackableLayerOrders(effectiveOrder)
                        } else {
                            true
                        }
                    }
                }
                return if (swallowCofErrors) {
                    try {
                        if (timeoutMs != null) {
                            withTimeoutOrNull(timeoutMs) { runSync() } ?: false
                        } else {
                            runSync()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                } else if (timeoutMs != null) {
                    withTimeoutOrNull(timeoutMs) { runSync() } ?: false
                } else {
                    runSync()
                }
            } finally {
                if (mutationToken != null) {
                    releaseWearableLayerOrderMutation(mutationToken)
                }
            }
        }
    }

    fun reconcileWornWearablesWithCofMap(
        wearables: Map<WearableType, List<WornWearable>>,
        inv: InventoryState,
    ): Map<WearableType, List<WornWearable>> {
        with(session) {
            if (wearables.isEmpty() || pendingLayerOrderMutations.isNotEmpty()) return wearables
            val cofId = inv.currentOutfitFolderId() ?: return wearables
            if (cofId !in inv.loaded) return wearables
            val cofItems = inv.items[cofId].orEmpty()
            if (cofItems.isEmpty()) return wearables
            return WearableLayerOrderPlanner.reconcileWithCof(
                wornWearables = wearables,
                cofItems = cofItems,
                resolveTargetId = { inv.linkTargetId(it) },
            )
        }
    }

    fun reconcileWornWearablesWithCof() {
        with(session) {
            val _ = wornWearablesStore.reconcileWithCof(
                shouldSkip = { pendingLayerOrderMutations.isNotEmpty() },
            ) { current ->
                val inv = _inventory.value
                val cofId = inv.currentOutfitFolderId() ?: return@reconcileWithCof null
                if (cofId !in inv.loaded) return@reconcileWithCof null
                val cofItems = inv.items[cofId].orEmpty()
                if (cofItems.isEmpty()) return@reconcileWithCof null
                WearableLayerOrderPlanner.reconcileWithCof(
                    wornWearables = current,
                    cofItems = cofItems,
                    resolveTargetId = { inv.linkTargetId(it) },
                )
            }
        }
    }

    fun releaseWearableLayerOrderMutation(token: Any) {
        with(session) {
            if (pendingLayerOrderMutations.remove(token) && pendingLayerOrderMutations.isEmpty()) {
                reconcileWornWearablesWithCof()
            }
        }
    }

    /**
     * Take off a wearable (`AgentWearablesUpdate` + `AgentIsNowWearing`) or detach an object/mesh
     * attachment (`DetachAttachmentIntoInv`) for [item], unwrapping `AT_LINK` items cleanly.
     * Refuses to remove mandatory base body parts without a replacement.
     */
    fun takeOffOrDetachItemResult(item: InventoryItem): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return takeOffOrDetachItemResultInternal(item)
        }
    }

    fun takeOffOrDetachItemResultInternal(item: InventoryItem): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            if (isBodyPartItem(item, inv)) {
                val slot = resolveWearableSlot(item, inv)
                _notices.tryEmit(ViewerNotice.Error("Cannot remove required body part (${slot?.label ?: "Body part"}) without a replacement", typedReason = SessionNoticeReason.CannotRemoveRequiredBodyPart(slot)))
                return OutfitActionResult.MandatoryBodyPart(slot)
            }
            val targetId = inv.linkTargetId(item)
            if (isWearableItem(item, inv)) {
                val primary = takeOffWearableItemResultInternal(targetId)
                if (primary !is OutfitActionResult.NotWorn || item.id == targetId) return primary
                return takeOffWearableItemResultInternal(item.id)
            }
            val pointName = resolveAttachmentPointName(targetId) ?: resolveAttachmentPointName(item.id) ?: ""
            return detachInventoryItemInternal(targetId, pointName, syncCof = true)
        }
    }

    /** Suspend variant of [takeOffWearableItemResult] that fetches an unloaded COF before lookup. */
    suspend fun takeOffWearableItemAsync(itemId: UUID): Boolean {
        with(session) {
            requireConnected()
            return withOutfitMutationLock {
                requireConnected()
                currentOutfitFolderId()?.let { cofId ->
                    appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                        val _ = cofCoordinator.ensureCofLoaded(cofId)
                    }
                }
                takeOffWearableItemResultInternal(itemId).isSuccess
            }
        }
    }

    /**
     * Remove all currently worn non-mandatory clothing wearables in a single
     * [WornWearablesStore] commit/transmit and a single [CofSyncCoordinator] sync.
     *
     * Mandatory body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) and RLVa-restricted slots
     * (`@remoutfit=n`) are preserved, and skipped RLVa-locked items are reported in the returned
     * [OutfitActionResult].
     */
    fun removeAllClothesResult(): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            val inv = _inventory.value
            val cofId = currentOutfitFolderId()
            val removedTargetIds = LinkedHashSet<UUID>()
            val cofLinkIdsToRemove = LinkedHashSet<UUID>()
            val cofOnlyRemovedSlots = LinkedHashSet<WearableType>()
            var removedCount = 0
            var skippedRlvaCount = 0

            commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
            ) { current, _ ->
                val updated = LinkedHashMap<WearableType, List<WornWearable>>(current.size)
                val removedFromWornSlots = LinkedHashSet<WearableType>()
                for ((slot, layers) in current.entries.sortedBy { it.key.code }) {
                    if (layers.isEmpty()) continue
                    if (slot.isBodyPart) {
                        updated[slot] = layers
                        continue
                    }
                    if (!rlva.canRemoveOutfit(slot.rlvaName)) {
                        updated[slot] = layers
                        skippedRlvaCount += layers.size
                        continue
                    }
                    val part = attachmentRlvaGate.partitionDetachableWearables(layers)
                    if (part.locked.isNotEmpty()) {
                        updated[slot] = part.locked
                        skippedRlvaCount += part.locked.size
                    }
                    if (part.removable.isEmpty()) continue
                    val _ = removedFromWornSlots.add(slot)
                    for (worn in part.removable) {
                        val _ = removedTargetIds.add(worn.itemId)
                        removedCount++
                    }
                }

                if (cofId != null) {
                    val cofItems = inv.items[cofId].orEmpty()
                    for (item in cofItems) {
                        if (item.assetType == AT_LINK_FOLDER) continue
                        if (!item.isDeletableCofLink()) continue
                        if (!isWearableItem(item, inv) || isBodyPartItem(item, inv)) continue
                        val targetId = inv.linkTargetId(item)
                        if (targetId in removedTargetIds || item.id in removedTargetIds) continue
                        val slot = resolveWearableSlot(item, inv) ?: continue
                        if (slot.isBodyPart) continue
                        if (!rlva.canRemoveOutfit(slot.rlvaName) || !attachmentRlvaGate.canDetachSharedFolderItem(listOf(item.id, targetId)).isAllowed) {
                            skippedRlvaCount++
                            continue
                        }
                        if (slot !in removedFromWornSlots) {
                            val _ = cofOnlyRemovedSlots.add(slot)
                        }
                        val _ = cofLinkIdsToRemove.add(item.id)
                        val _ = removedTargetIds.add(targetId)
                        removedCount++
                    }
                }

                val wearablesChanged = removedCount > 0 && updated != current
                WornWearablesStore.MutationDecision(
                    nextWearables = updated,
                    result = Unit,
                    commit = wearablesChanged,
                    transmit = wearablesChanged,
                )
            }

            if (removedCount == 0) {
                if (skippedRlvaCount > 0) {
                    val msg = "All removable clothing is restricted by RLVa ($skippedRlvaCount locked)"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaAllClothingRestricted(skippedRlvaCount)))
                    return OutfitActionResult.BlockedByRlva(msg)
                }
                return OutfitActionResult.NotWorn("No removable clothing is currently worn.")
            }
            if (cofOnlyRemovedSlots.isNotEmpty()) {
                clearDirtyAppearanceSlots(cofOnlyRemovedSlots)
            }
            val allCofRemovalTargets = LinkedHashSet<UUID>(removedTargetIds.size + cofLinkIdsToRemove.size).apply {
                addAll(removedTargetIds)
                addAll(cofLinkIdsToRemove)
            }
            appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                val _ = cofCoordinator.removeLinksMatching(allCofRemovalTargets)
            }

            val itemWord = if (removedCount == 1) "clothing item" else "clothing items"
            val detail =
                if (skippedRlvaCount > 0) {
                    "Removed $removedCount $itemWord ($skippedRlvaCount locked by RLVa)"
                } else {
                    "Removed $removedCount $itemWord"
                }
            system(detail)
            return OutfitActionResult.Success(itemCount = removedCount, detail = detail)
        }
    }
}
