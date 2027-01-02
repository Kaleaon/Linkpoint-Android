package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_WEARABLES_SYNC_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaMutationOrigin
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.util.UUID

internal fun ViewerSession.dispatchRlvaEffects(effects: List<RlvaEffect>) {
    val c = circuit
    for (eff in effects) {
        when (eff) {
            is RlvaEffect.ReplyOnChannel -> c?.send(Messages.chatFromViewer(agentId, sessionId, eff.message, 1, eff.channel))

            is RlvaEffect.ForceSit -> {
                if (c == null) continue
                val blockedByUnsit = synchronized(sitStateLock) {
                    val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
                    (_isSeated.value || parented || pendingGroundSitAfterStand) &&
                        !rlva.canForceUnsitBy(eff.sourceObjectId)
                }
                if (!blockedByUnsit) {
                    requestSitInternal(eff.targetId, Vec3.ZERO, rlvaForced = true)
                }
            }

            is RlvaEffect.ForceSitGround -> {
                if (c == null) continue
                val _ = sitOnGroundInternal(rlvaForced = true, rlvaSourceObjectId = eff.sourceObjectId)
            }

            is RlvaEffect.ForceUnsit -> {
                if (c == null) continue
                if (rlva.canForceUnsitBy(eff.sourceObjectId)) {
                    val _ = standUpInternal()
                }
            }

            is RlvaEffect.ForceYaw -> {
                if (c == null) continue
                applySessionBodyYaw(eff.yawRadians)
                sendAgentUpdate()
            }

            is RlvaEffect.ForceTeleport -> {
                if (c == null) continue
                val _ = forceTeleportByRegionHandle(
                    regionHandle = eff.regionHandle,
                    localX = eff.localX,
                    localY = eff.localY,
                    localZ = eff.localZ,
                    sourceObjectId = eff.sourceObjectId,
                )
            }

            is RlvaEffect.SetDebugSetting -> {
                val _ = rlva.debugSettingBridge?.setDebugSetting(
                    sourceObjectId = eff.sourceObjectId,
                    settingName = eff.settingName,
                    rawValue = eff.rawValue,
                )
            }

            is RlvaEffect.GetDebugSetting -> {
                val value = rlva.debugSettingBridge?.getDebugSetting(eff.settingName).orEmpty()
                c?.send(Messages.chatFromViewer(agentId, sessionId, value, 1, eff.channel))
            }

            is RlvaEffect.ClearDebugSettings -> {
                rlva.debugSettingBridge?.restoreForObject(
                    sourceObjectId = eff.sourceObjectId,
                    filter = eff.filter,
                )
            }

            is RlvaEffect.AdjustHoverHeight -> {
                setLocalHoverHeightImpl(eff.hoverHeightMeters, syncToGrid = true)
            }

            is RlvaEffect.QuerySitId -> {
                val sitRootId = resolveSeatedRootObjectId()
                c?.send(Messages.chatFromViewer(agentId, sessionId, sitRootId.toString(), 1, eff.channel))
            }

            is RlvaEffect.QueryActiveGroup -> {
                val activeGroupName = resolveActiveGroupName()
                c?.send(Messages.chatFromViewer(agentId, sessionId, activeGroupName, 1, eff.channel))
            }

            is RlvaEffect.ForceTeleportByName -> {
                scope.launch {
                    val _ = forceTeleportByName(
                        regionName = eff.regionName,
                        localX = eff.localX,
                        localY = eff.localY,
                        localZ = eff.localZ,
                        sourceObjectId = eff.sourceObjectId,
                    )
                }
            }

            is RlvaEffect.QuerySharedFolder,
            is RlvaEffect.FindSharedFolder,
            is RlvaEffect.FindSharedFolders,
            is RlvaEffect.QuerySharedPath,
            is RlvaEffect.AttachSharedFolder,
            is RlvaEffect.DetachSharedFolder,
            is RlvaEffect.AttachThisSharedFolder,
            is RlvaEffect.DetachThisSharedFolder,
            is RlvaEffect.SharedFolderThisLock,
            is RlvaEffect.ForceDetachAttachments,
            is RlvaEffect.ForceRemoveOutfit,
            is RlvaEffect.ForceDetachSelf,
            is RlvaEffect.QueryAttachments,
            is RlvaEffect.QueryOutfit,
            is RlvaEffect.ForceSetGroup,
            -> {
                val _ = rlvaSharedEffectsChannel?.trySend(eff)
            }
        }
    }
}

internal suspend fun ViewerSession.processRlvaSharedEffectsLoop(channel: Channel<RlvaEffect>) {
    for (eff in channel) {
        val c = circuit ?: continue
        try {
            when (eff) {
                is RlvaEffect.QuerySharedFolder -> {
                    hydrateSharedFolderPath(eff.subPath, includeDescendants = eff.includeWornState)
                    if (eff.includeWornState) {
                        ensureCurrentOutfitFolderLoaded()
                    }
                    val reply = rlva.querySharedFolderReply(
                        inv = _inventory.value,
                        subPath = eff.subPath,
                        includeWornState = eff.includeWornState,
                        wornItemIds = wornItemIdsSnapshot(),
                    )
                    c.send(Messages.chatFromViewer(agentId, sessionId, reply, 1, eff.channel))
                }

                is RlvaEffect.FindSharedFolder -> {
                    var matchPath = rlva.findSharedFolderPath(_inventory.value, eff.criteria)
                    if (matchPath.isEmpty()) {
                        hydrateSharedFolderPath("", includeDescendants = true)
                        matchPath = rlva.findSharedFolderPath(_inventory.value, eff.criteria)
                    }
                    c.send(Messages.chatFromViewer(agentId, sessionId, matchPath, 1, eff.channel))
                }

                is RlvaEffect.FindSharedFolders -> dispatchRlvaFindSharedFolders(c, eff)

                is RlvaEffect.QuerySharedPath -> dispatchRlvaQuerySharedPath(c, eff)

                is RlvaEffect.AttachSharedFolder -> dispatchRlvaSharedAttach(eff)

                is RlvaEffect.DetachSharedFolder -> dispatchRlvaSharedDetach(eff)

                is RlvaEffect.AttachThisSharedFolder -> dispatchRlvaAttachThisSharedFolder(eff)

                is RlvaEffect.DetachThisSharedFolder -> dispatchRlvaDetachThisSharedFolder(eff)

                is RlvaEffect.SharedFolderThisLock -> dispatchRlvaSharedFolderThisLock(eff)

                is RlvaEffect.ForceDetachAttachments -> dispatchRlvaForceDetach(eff)

                is RlvaEffect.ForceRemoveOutfit -> dispatchRlvaForceRemoveOutfit(eff)

                is RlvaEffect.ForceDetachSelf -> dispatchRlvaForceDetachSelf(eff)

                is RlvaEffect.QueryAttachments -> dispatchRlvaQueryAttachments(c, eff)

                is RlvaEffect.QueryOutfit -> dispatchRlvaQueryOutfit(c, eff)

                is RlvaEffect.ForceSetGroup -> dispatchRlvaForceSetGroup(c, eff)

                else -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fail safely so an inventory/network error never crashes ViewerSession or stops later #RLV commands.
        }
    }
}

internal suspend fun ViewerSession.ensureInventoryFoldersLoaded(folderIds: Collection<UUID>): Boolean {
    val loaded = _inventory.value.loaded
    val unloadedIds = folderIds.distinct().filter { it !in loaded }
    if (unloadedIds.isEmpty()) return true
    if (_state.value != ConnectionState.CONNECTED) return false
    if (_capabilities.value.isEmpty()) {
        awaitCapabilitiesIfPending(timeoutMs = minOf(3_000L, folderFetchCapWaitTimeoutMs))
    }
    return try {
        fetchInventoryFolders(unloadedIds)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    }
}

internal suspend fun ViewerSession.ensureCurrentOutfitFolderLoaded() {
    var cofId = currentOutfitFolderId()
    if (cofId == null) {
        val rootId = _inventory.value.rootId ?: return
        ensureInventoryFolderLoaded(rootId)
        cofId = currentOutfitFolderId() ?: return
    }
    ensureInventoryFolderLoaded(cofId)
}

internal suspend fun ViewerSession.hydrateSharedFolderPath(
    subPath: String,
    includeDescendants: Boolean,
): InventoryFolder? {
    var rlvRoot = rlva.findSharedRootFolder(_inventory.value)
    if (rlvRoot == null) {
        val rootId = _inventory.value.rootId ?: return null
        if (rootId !in _inventory.value.loaded) {
            ensureInventoryFolderLoaded(rootId)
        }
        rlvRoot = rlva.findSharedRootFolder(_inventory.value) ?: return null
    }
    val segments = subPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
    var current: InventoryFolder = rlvRoot
    val visitedPathIds = HashSet<UUID>()
    val _ = visitedPathIds.add(rlvRoot.id)
    for (seg in segments) {
        if (RlvaEngine.isHiddenSharedFolderName(seg)) return null
        var next = rlva.visibleSharedSubfolders(_inventory.value, current.id).firstOrNull {
            it.name.equals(seg, ignoreCase = true)
        }
        if (next == null && current.id !in _inventory.value.loaded) {
            ensureInventoryFolderLoaded(current.id)
            next = rlva.visibleSharedSubfolders(_inventory.value, current.id).firstOrNull {
                it.name.equals(seg, ignoreCase = true)
            }
        }
        if (next == null || !visitedPathIds.add(next.id)) return null
        current = next
    }
    if (!includeDescendants) {
        ensureInventoryFolderLoaded(current.id)
        return current
    }
    val expanded = HashSet<UUID>()
    val discovered = LinkedHashSet<UUID>()
    discovered += current.id
    var frontier = listOf(current.id)
    while (frontier.isNotEmpty()) {
        // Walk currently known visible descendants from the frontier in level-order (BFS) so
        // folders already present in inventory-skeleton pack densely into bounded batches,
        // while still discovering any newly revealed subfolders in subsequent level-order waves.
        val wave = ArrayList<UUID>()
        val bfs = ArrayDeque<UUID>()
        for (id in frontier) {
            bfs.addLast(id)
        }
        val invSnapshot = _inventory.value
        while (bfs.isNotEmpty()) {
            val id = bfs.removeFirst()
            if (!expanded.add(id)) continue
            wave += id
            for (child in rlva.visibleSharedSubfolders(invSnapshot, id)) {
                if (discovered.add(child.id)) {
                    bfs.addLast(child.id)
                }
            }
        }
        val loadedSnapshot = _inventory.value.loaded
        val unloadedIds = wave.filter { it !in loadedSnapshot }
        if (unloadedIds.isNotEmpty()) {
            ensureInventoryFoldersLoaded(unloadedIds)
        }
        val updatedInv = _inventory.value
        val nextFrontier = ArrayList<UUID>()
        for (id in wave) {
            for (child in rlva.visibleSharedSubfolders(updatedInv, id)) {
                if (discovered.add(child.id)) {
                    nextFrontier += child.id
                }
            }
        }
        frontier = nextFrontier
    }
    return current
}

/**
 * Suspends until the simulator delivers initial `AgentWearablesUpdate` (marking
 * [WornWearablesStore.wearablesSynced] true), or until [timeoutMs] elapses.
 *
 * Sends `AgentWearablesRequest` once if not yet sent. Returns `true` when wearables are
 * synced, or `false` if not connected, [timeoutMs] <= 0 (when not already synced), or the
 * timeout expires before sync completes.
 */
internal suspend fun ViewerSession.awaitWearablesSyncedImpl(timeoutMs: Long = DEFAULT_WEARABLES_SYNC_TIMEOUT_MS): Boolean {
    if (wornWearablesStore.isSyncedFromServer) return true
    if (!isConnectedForOutfitAction()) return false
    if (timeoutMs <= 0L) return false
    return awaitWearablesSyncedFromServer(timeoutMs)
}

internal suspend fun ViewerSession.awaitWearablesSyncedFromServer(timeoutMs: Long = this@awaitWearablesSyncedFromServer.rlvaWearablesSyncTimeoutMs): Boolean {
    if (wornWearablesStore.isSyncedFromServer) return true
    if (wearablesRequestSent.compareAndSet(false, true)) {
        circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
    }
    if (wornWearablesStore.isSyncedFromServer) return true
    return withTimeoutOrNull(timeoutMs) {
        val _ = wearablesSynced.first { it }
        true
    } == true
}

private suspend fun ViewerSession.dispatchRlvaSharedAttach(eff: RlvaEffect.AttachSharedFolder) {
    withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
        dispatchRlvaSharedAttachLocked(eff)
    }
}

internal suspend fun ViewerSession.prepareRlvaSharedFolderLocked(
    subPath: String,
    recursive: Boolean,
    isFolderAllowed: (String) -> Boolean,
    skipNostripDescendants: Boolean = false,
): PreparedRlvaSharedFolder? {
    if (!isConnectedForOutfitAction()) return null
    hydrateSharedFolderPath(subPath, includeDescendants = recursive)
    if (!isConnectedForOutfitAction()) return null
    ensureCurrentOutfitFolderLoaded()
    if (!isConnectedForOutfitAction()) return null
    val initialEntries = rlva.collectSharedFolderItems(_inventory.value, subPath, recursive, skipNostripDescendants = skipNostripDescendants)
    if (initialEntries.isEmpty()) return null

    val linkItems = initialEntries.mapNotNull { (_, item) -> item.takeIf { it.assetType == AT_LINK } }
    if (linkItems.isNotEmpty()) {
        try {
            val _ = withTimeoutOrNull(rlvaLinkFetchTimeoutMs) {
                ensureLinkTargetsLoaded(linkItems)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Best-effort target prefetch; unresolved wearable links fail closed below.
        }
        if (!isConnectedForOutfitAction()) return null
    }

    val inv = _inventory.value
    val entries = rlva.collectSharedFolderItems(inv, subPath, recursive, skipNostripDescendants = skipNostripDescendants)
    if (entries.isEmpty()) return null

    val allowedEntries = entries.filter { (folderPath, _) -> isFolderAllowed(folderPath) }
    if (allowedEntries.isEmpty()) return null

    val hasWearableCandidate = allowedEntries.any { (_, rawItem) ->
        resolveWearableSlot(rawItem, inv) != null || inv.isUnresolvedAmbiguousWearableLink(rawItem)
    }
    val wearablesReady = if (hasWearableCandidate) {
        val synced = awaitWearablesSyncedFromServer()
        if (!isConnectedForOutfitAction()) return null
        synced
    } else {
        wornWearablesStore.isSyncedFromServer
    }

    return PreparedRlvaSharedFolder(
        inventory = inv,
        allowedEntries = allowedEntries,
        wearablesReady = wearablesReady,
    )
}

internal suspend fun ViewerSession.dispatchRlvaSharedAttachLocked(eff: RlvaEffect.AttachSharedFolder) {
    val prepared = prepareRlvaSharedFolderLocked(
        subPath = eff.subPath,
        recursive = eff.recursive,
        isFolderAllowed = { path -> rlva.canAttachSharedFolder(path, RlvaMutationOrigin.SCRIPT) },
    ) ?: return
    val c = circuit ?: return
    val inv = prepared.inventory
    val allowedEntries = prepared.allowedEntries
    val wearablesReady = prepared.wearablesReady

    val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
    for ((slot, layers) in wornWearables.value) {
        if (layers.isNotEmpty()) updatedWearables[slot] = layers.toMutableList()
    }
    var wearablesChanged = false
    val touchedWearableSlots = HashSet<WearableType>()
    var limitNotified = false
    val itemsToLink = ArrayList<InventoryItem>()
    val replacedItemIds = LinkedHashSet<UUID>()
    val clearedWearableSlots = HashSet<WearableType>()

    data class SharedWearableCandidate(
        val folderPath: String,
        val slot: WearableType,
        val rawItem: InventoryItem,
        val resolved: InventoryItem,
    )
    val wearableCandidates = ArrayList<SharedWearableCandidate>()
    val attachmentCandidates = ArrayList<Pair<String, InventoryItem>>()
    for ((folderPath, rawItem) in allowedEntries) {
        val slot = resolveWearableSlot(rawItem, inv)
        when {
            slot != null -> {
                if (wearablesReady) {
                    val resolved = inv.resolveItem(rawItem)
                    wearableCandidates += SharedWearableCandidate(
                        folderPath = folderPath,
                        slot = slot,
                        rawItem = rawItem,
                        resolved = resolved,
                    )
                }
            }

            inv.isUnresolvedAmbiguousWearableLink(rawItem) -> {
                // Fail closed on unresolved zero-flag wearable links that are not already worn.
                continue
            }

            inv.effectiveAssetType(rawItem) == 6 || inv.effectiveAssetType(rawItem) == 49 -> {
                attachmentCandidates += folderPath to rawItem
            }
        }
    }

    val orderedWearableCandidates = WearableLayerOrderCodec.sortBySlotOrder(
        entries = wearableCandidates,
        slotOf = { it.slot },
        descriptionOf = { candidate ->
            candidate.rawItem.description.takeIf { WearableLayerOrderCodec.parseForSlot(it, candidate.slot) != null }
                ?: candidate.resolved.description
        },
    )
    for ((folderPath, slot, rawItem, resolved) in orderedWearableCandidates) {
        val targetId = inv.linkTargetId(rawItem)
        if (targetId == Messages.NULL_UUID) continue
        val existingList = updatedWearables[slot].orEmpty()
        val resolvedAssetId = if (resolved.assetType == AT_LINK) {
            allWornWearables().firstOrNull { it.itemId == targetId }?.assetId?.takeUnless { it == Messages.NULL_UUID }
        } else {
            resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
        }
        val matchingExisting = existingList.firstOrNull { it.itemId == targetId }
        val effectiveAssetId = resolvedAssetId
            ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
            ?: continue

        val shouldClearSlot = if (slot.allowsMultipleLayers) {
            eff.replaceExisting && slot !in clearedWearableSlots
        } else {
            true
        }
        val replacedIds = if (shouldClearSlot) {
            existingList.map { it.itemId }.filter { it != targetId }
        } else {
            emptyList()
        }
        if (!attachmentRlvaGate.canAttachSharedWearable(
                folderPath = folderPath,
                slot = slot,
                incomingItemIds = listOf(targetId, rawItem.id, resolved.id),
                replacedItemIds = replacedIds,
                origin = RlvaMutationOrigin.SCRIPT,
            ).isAllowed
        ) {
            continue
        }
        val alreadyInSlot = existingList.any { it.itemId == targetId }
        val currentTotal = updatedWearables.values.sumOf { it.size }
        val newTotal = currentTotal - replacedIds.size + if (alreadyInSlot) 0 else 1
        if (newTotal > WearableType.MAX_WORN_WEARABLES) {
            if (!limitNotified) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                        typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                        expectedUserError = true,
                    ),
                )
                limitNotified = true
            }
            continue
        }
        replacedItemIds += replacedIds
        val _ = replacedItemIds.remove(targetId)
        if (!slot.allowsMultipleLayers && replacedIds.isNotEmpty()) {
            val replacedIdSet = replacedIds.toHashSet()
            val _ = itemsToLink.removeAll { inv.linkTargetId(it) in replacedIdSet }
        }
        val newWorn = WornWearable(
            wearableType = slot,
            itemId = targetId,
            assetId = effectiveAssetId,
            name = resolved.name.ifBlank { rawItem.name }.ifBlank { slot.label },
        )
        if (shouldClearSlot) {
            updatedWearables[slot] = mutableListOf(newWorn)
            if (slot.allowsMultipleLayers) {
                clearedWearableSlots += slot
            }
        } else {
            val bucket = updatedWearables.getOrPut(slot) { mutableListOf() }
            val existingIdx = bucket.indexOfFirst { it.itemId == targetId }
            if (existingIdx >= 0) {
                bucket[existingIdx] = newWorn
            } else {
                bucket += newWorn
            }
        }
        wearablesChanged = true
        val _ = touchedWearableSlots.add(slot)
        itemsToLink += resolved
    }

    val clearedAttachmentPoints = HashSet<Int>()
    data class ResolvedAttachmentCandidate(
        val folderPath: String,
        val item: InventoryItem,
        val targetId: UUID,
        val itemIds: Set<UUID>,
        val resolvedKnownPt: Int?,
    )
    val knownPointCandidates = ArrayList<ResolvedAttachmentCandidate>()
    val unknownPointCandidates = ArrayList<ResolvedAttachmentCandidate>()
    val batchIdsByPoint = HashMap<Int, MutableSet<UUID>>()
    for ((folderPath, rawItem) in attachmentCandidates) {
        val item = resolveLinkedItem(rawItem, inv)
        val targetId = inv.linkTargetId(item)
        val itemIds = setOf(targetId, rawItem.id, item.id)
        val folderPointId = RlvaEngine.parseAttachPointFromFolderPath(folderPath)
        val resolvedKnownPt = folderPointId ?: attachmentStateReconciler.resolveKnownPointId(itemIds, scene, selfId)
        if (resolvedKnownPt != null) {
            if (!attachmentRlvaGate.canAttachSharedItem(
                    folderPath = folderPath,
                    itemIds = itemIds,
                    replaceExisting = eff.replaceExisting,
                    explicitAttachmentPt = folderPointId,
                    origin = RlvaMutationOrigin.SCRIPT,
                ).isAllowed
            ) {
                continue
            }
            batchIdsByPoint.getOrPut(resolvedKnownPt) { LinkedHashSet() } += itemIds
            knownPointCandidates += ResolvedAttachmentCandidate(
                folderPath = folderPath,
                item = item,
                targetId = targetId,
                itemIds = itemIds,
                resolvedKnownPt = resolvedKnownPt,
            )
        } else {
            if (!attachmentRlvaGate.canAttachSharedItem(
                    folderPath = folderPath,
                    itemIds = itemIds,
                    replaceExisting = false,
                    explicitAttachmentPt = null,
                    origin = RlvaMutationOrigin.SCRIPT,
                ).isAllowed
            ) {
                continue
            }
            unknownPointCandidates += ResolvedAttachmentCandidate(
                folderPath = folderPath,
                item = item,
                targetId = targetId,
                itemIds = itemIds,
                resolvedKnownPt = null,
            )
        }
    }
    if (eff.replaceExisting && unknownPointCandidates.size == 1) {
        val single = unknownPointCandidates.first()
        val allowedSingle = attachmentRlvaGate.canAttachSharedItem(
            folderPath = single.folderPath,
            itemIds = single.itemIds,
            replaceExisting = true,
            explicitAttachmentPt = null,
            origin = RlvaMutationOrigin.SCRIPT,
        ).isAllowed
        if (!allowedSingle) {
            unknownPointCandidates.clear()
        }
    }
    val orderedAttachments = knownPointCandidates + unknownPointCandidates
    val attachmentBudget = BatchAttachmentBudgeter.budget(
        candidates = orderedAttachments,
        occupancy = attachmentOccupancySnapshot(),
        canonicalIdOf = { it.targetId },
        allIdsOf = { it.itemIds },
        replacePointOf = { candidate -> candidate.resolvedKnownPt?.takeIf { eff.replaceExisting } },
        replaceExcludeIdsForPoint = { pointId -> batchIdsByPoint[pointId].orEmpty() },
    )
    if (attachmentBudget.limitExceeded) {
        val _ = emitBatchAttachmentLimitNotice(attachmentBudget)
    }
    val budgetedKnownAttachments = attachmentBudget.admitted.filter { it.resolvedKnownPt != null }
    val budgetedUnknownAttachments = attachmentBudget.admitted.filter { it.resolvedKnownPt == null }
    val preBatchSnapshot = if (eff.replaceExisting && budgetedUnknownAttachments.size > 1) {
        attachmentStateReconciler.snapshotPreBatchWornAttachments(
            scene = scene,
            selfId = selfId,
            expandIds = ::expandAttachmentItemIds,
        )
    } else {
        null
    }
    val optimisticCofAddIds = LinkedHashSet<UUID>()
    try {
        for (candidate in budgetedKnownAttachments) {
            val resolvedKnownPt = candidate.resolvedKnownPt ?: continue
            val shouldReplacePoint = eff.replaceExisting && resolvedKnownPt !in clearedAttachmentPoints
            val displacedIds = if (shouldReplacePoint) {
                findDisplacedAttachmentItemIds(
                    resolvedKnownPt,
                    excludeIds = batchIdsByPoint[resolvedKnownPt] ?: candidate.itemIds,
                )
            } else {
                emptySet()
            }
            val wireAttachmentPt = if (shouldReplacePoint) {
                clearedAttachmentPoints += resolvedKnownPt
                resolvedKnownPt
            } else {
                resolvedKnownPt or Messages.ATTACHMENT_ADD_FLAG
            }
            c.send(
                buildSingleAttachmentRezPacket(
                    itemId = candidate.targetId,
                    resolved = candidate.item,
                    attachmentPt = wireAttachmentPt,
                ),
            )
            attachmentStateReconciler.recordAttach(
                itemIds = candidate.itemIds,
                attachmentPt = resolvedKnownPt,
                replacedIds = displacedIds,
                optimisticCofAddItemId = candidate.targetId,
                recordReplacedOptimisticCofRemoval = true,
            )
            if (candidate.targetId != Messages.NULL_UUID) {
                optimisticCofAddIds += candidate.targetId
            }
            if (displacedIds.isNotEmpty()) {
                replacedItemIds += displacedIds
            }
            val _ = replacedItemIds.removeAll(candidate.itemIds)
            itemsToLink += candidate.item
        }
        if (budgetedUnknownAttachments.size == 1) {
            val single = budgetedUnknownAttachments.first()
            val allowedSingle = !eff.replaceExisting || attachmentRlvaGate.canAttachSharedItem(
                folderPath = single.folderPath,
                itemIds = single.itemIds,
                replaceExisting = true,
                explicitAttachmentPt = null,
                origin = RlvaMutationOrigin.SCRIPT,
            ).isAllowed
            if (allowedSingle) {
                val wireAttachmentPt = if (eff.replaceExisting) 0 else Messages.ATTACHMENT_ADD_FLAG
                c.send(
                    buildSingleAttachmentRezPacket(
                        itemId = single.targetId,
                        resolved = single.item,
                        attachmentPt = wireAttachmentPt,
                    ),
                )
                attachmentStateReconciler.recordAttach(
                    itemIds = single.itemIds,
                    attachmentPt = wireAttachmentPt,
                    replacedIds = emptySet(),
                    optimisticCofAddItemId = single.targetId,
                    recordReplacedOptimisticCofRemoval = true,
                )
                if (single.targetId != Messages.NULL_UUID) {
                    optimisticCofAddIds += single.targetId
                }
                val _ = replacedItemIds.removeAll(single.itemIds)
                itemsToLink += single.item
            }
        } else if (budgetedUnknownAttachments.size > 1) {
            // Send multi-item unknown-point batches additively so items sharing a saved default
            // point do not displace each other on the simulator; when replaceExisting is true,
            // pre-existing unlocked attachments on each discovered point are detached on confirm.
            val wireAttachmentPt = Messages.ATTACHMENT_ADD_FLAG
            val batchPendingIds = LinkedHashSet<UUID>()
            val batchOptimisticCofAddIds = LinkedHashSet<UUID>()
            val rezItems = budgetedUnknownAttachments.map { pending ->
                batchPendingIds += pending.itemIds
                if (pending.targetId != Messages.NULL_UUID) {
                    batchOptimisticCofAddIds += pending.targetId
                }
                val _ = replacedItemIds.removeAll(pending.itemIds)
                itemsToLink += pending.item
                Messages.AttachmentRezItem(
                    itemId = pending.targetId,
                    ownerId = pending.item.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                    attachmentPt = wireAttachmentPt,
                    itemFlags = pending.item.flags.toLong(),
                    groupMask = pending.item.groupMask,
                    everyoneMask = pending.item.everyoneMask,
                    nextOwnerMask = pending.item.nextOwnerMask,
                    name = pending.item.name,
                    description = pending.item.description,
                )
            }
            optimisticCofAddIds += batchOptimisticCofAddIds
            if (eff.replaceExisting && preBatchSnapshot != null && !preBatchSnapshot.isEmpty) {
                val allBatchItemIds = LinkedHashSet<UUID>()
                for (known in budgetedKnownAttachments) {
                    allBatchItemIds += known.itemIds
                }
                allBatchItemIds += batchPendingIds
                attachmentStateReconciler.registerPendingUnknownPointReplaceBatch(
                    unknownPointItemIds = expandAttachmentItemIds(batchPendingIds),
                    allBatchItemIds = expandAttachmentItemIds(allBatchItemIds),
                    clearedAttachmentPoints = clearedAttachmentPoints,
                    preBatchSnapshot = preBatchSnapshot,
                )
            }
            attachmentStateReconciler.recordBatchPendingAttach(
                itemIds = batchPendingIds,
                scene = scene,
                selfId = selfId,
                resolveTargetId = { id -> inv.findItem(id)?.let { inv.linkTargetId(it) } ?: id },
                optimisticCofAddItemIds = batchOptimisticCofAddIds,
            )
            for (pkt in Messages.rezMultipleAttachmentsFromInvChunked(agentId, sessionId, rezItems, firstDetachAll = false)) {
                c.send(pkt)
            }
        }

        val initialLayerPlan = WearableLayerOrderPlanner.plan(updatedWearables)
        var stackableOrderDescriptions = initialLayerPlan.descriptionsByTargetId
        var committedStackableOrder = if (wearablesChanged) initialLayerPlan.orderedTargetIdsBySlot else emptyMap()
        val _ = runGuardedWearableLayerOrderMutation(
            stackableOrderBySlot = committedStackableOrder,
            guardLayerOrder = wearablesChanged && committedStackableOrder.isNotEmpty(),
            triggerSync = true,
            timeoutMs = rlvaCofSyncTimeoutMs,
            swallowCofErrors = true,
            mutateLocalState = {
                if (wearablesChanged) {
                    val snapshot = commitWearableUpdateAndTransmit(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(
                            forcedFullSlots = touchedWearableSlots,
                        ),
                    ) { current ->
                        val merged = LinkedHashMap(current)
                        for (slot in touchedWearableSlots) {
                            val layers = updatedWearables[slot].orEmpty()
                            if (layers.isEmpty()) merged.remove(slot) else merged[slot] = layers.toList()
                        }
                        merged
                    }
                    val committedPlan = WearableLayerOrderPlanner.plan(snapshot)
                    stackableOrderDescriptions = committedPlan.descriptionsByTargetId
                    committedStackableOrder = committedPlan.orderedTargetIdsBySlot
                }
            },
            shouldRunCofSync = { itemsToLink.isNotEmpty() || replacedItemIds.isNotEmpty() },
            onSkippedCofSync = {
                if (wearablesChanged && !appearanceBakeCoordinator.isSsaEnabled) {
                    syncAppearanceToGrid()
                }
            },
            cofMutation = {
                val earlyDetachedIds = attachmentStateReconciler.consumeDetachedDuringPendingOptimisticCofAdds(optimisticCofAddIds)
                val effectiveItemsToLink = if (earlyDetachedIds.isEmpty()) {
                    itemsToLink
                } else {
                    itemsToLink.filterNot { inv.linkTargetId(it) in earlyDetachedIds }
                }
                val effectiveReplacedIds = if (earlyDetachedIds.isEmpty()) {
                    replacedItemIds
                } else {
                    replacedItemIds + earlyDetachedIds
                }
                cofCoordinator.syncAddItems(
                    itemsToLink = effectiveItemsToLink,
                    replacedItemIds = effectiveReplacedIds,
                    wearableOrderDescriptions = stackableOrderDescriptions,
                )
            },
            resolveStackableOrderAfterMutation = { committedStackableOrder },
        )
    } finally {
        attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
        val lateDetachedIds = attachmentStateReconciler.consumeDetachedDuringPendingOptimisticCofAdds(optimisticCofAddIds)
        if (lateDetachedIds.isNotEmpty()) {
            val cofId = currentOutfitFolderId()
            if (cofId != null) {
                appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                    val _ = cofCoordinator.removeLinksMatching(cofId, lateDetachedIds)
                }
            } else {
                attachmentStateReconciler.enqueueDeferredCofRemovals(lateDetachedIds)
            }
        }
    }
}

internal fun ViewerSession.buildSingleAttachmentRezPacket(
    itemId: UUID,
    resolved: InventoryItem,
    attachmentPt: Int,
): Outgoing = run {
    Messages.rezSingleAttachmentFromInv(
        agentId = agentId,
        sessionId = sessionId,
        itemId = itemId,
        ownerId = resolved.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
        attachmentPt = attachmentPt,
        itemFlags = resolved.flags,
        groupMask = resolved.groupMask,
        everyoneMask = resolved.everyoneMask,
        nextOwnerMask = resolved.nextOwnerMask,
        name = resolved.name,
        description = resolved.description,
    )
}

private suspend fun ViewerSession.dispatchRlvaSharedDetach(eff: RlvaEffect.DetachSharedFolder) {
    withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
        dispatchRlvaSharedDetachLocked(eff)
    }
}

internal suspend fun ViewerSession.dispatchRlvaSharedDetachLocked(eff: RlvaEffect.DetachSharedFolder) {
    val prepared = prepareRlvaSharedFolderLocked(
        subPath = eff.subPath,
        recursive = eff.recursive,
        isFolderAllowed = { path -> rlva.canDetachSharedFolder(path, RlvaMutationOrigin.SCRIPT) },
        skipNostripDescendants = eff.recursive,
    ) ?: return
    val c = circuit ?: return
    val inv = prepared.inventory
    val allowedEntries = prepared.allowedEntries
    val wearablesReady = prepared.wearablesReady

    val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
    if (wearablesReady) {
        for ((slot, layers) in wornWearables.value) {
            if (layers.isNotEmpty()) updatedWearables[slot] = layers.toMutableList()
        }
    }
    val rlvaReleaseIds = LinkedHashSet<UUID>()
    val detachedAttachmentIds = LinkedHashSet<UUID>()
    val candidateWearableAliasesByItemId = LinkedHashMap<UUID, MutableSet<UUID>>()
    val unwornWearableCleanupIds = LinkedHashSet<UUID>()
    val modifiedStackableSlots = LinkedHashSet<WearableType>()

    for ((folderPath, rawItem) in allowedEntries) {
        val item = resolveLinkedItem(rawItem, inv)
        val targetId = inv.linkTargetId(item)
        if (wearablesReady) {
            val matchedSlot = updatedWearables.entries.firstOrNull { (_, layers) ->
                layers.any { it.itemId == item.id || it.itemId == targetId || it.itemId == rawItem.id }
            }
            if (matchedSlot != null) {
                val slot = matchedSlot.key
                val removedLayers = matchedSlot.value.filter { it.itemId == item.id || it.itemId == targetId || it.itemId == rawItem.id }
                val wearableAliases = LinkedHashSet<UUID>().apply {
                    add(targetId)
                    add(rawItem.id)
                    add(item.id)
                    for (removed in removedLayers) {
                        add(removed.itemId)
                    }
                }
                if (slot.isBodyPart || !attachmentRlvaGate.canDetachSharedWearable(
                        folderPath = folderPath,
                        slot = slot,
                        itemIds = wearableAliases,
                        origin = RlvaMutationOrigin.SCRIPT,
                    ).isAllowed
                ) {
                    continue
                }
                matchedSlot.value.removeAll { it.itemId == item.id || it.itemId == targetId || it.itemId == rawItem.id }
                if (matchedSlot.value.isEmpty()) {
                    val _ = updatedWearables.remove(slot)
                } else if (slot.allowsMultipleLayers && removedLayers.isNotEmpty()) {
                    modifiedStackableSlots += slot
                }
                for (removed in removedLayers) {
                    candidateWearableAliasesByItemId.getOrPut(removed.itemId) { LinkedHashSet() } += wearableAliases
                }
                continue
            }
        }
        val effType = inv.effectiveAssetType(item)
        if (effType == 6 || effType == 49) {
            if (!attachmentRlvaGate.canDetachSharedItem(folderPath, rawItem.id, targetId, origin = RlvaMutationOrigin.SCRIPT).isAllowed) {
                continue
            }
            c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
            val idsToClear = expandAttachmentItemIds(setOf(rawItem.id, item.id, targetId))
            val _ = rlvaReleaseIds.addAll(attachmentRlvaGate.collectDetachedItemReleaseIds(rawItem.id, targetId))
            attachmentStateReconciler.recordDetach(idsToClear, recordOptimisticCofRemoval = false)
            detachedAttachmentIds += idsToClear
        } else if (wearablesReady) {
            if (inv.isUnresolvedAmbiguousWearableLink(rawItem)) {
                // Fail closed on unresolved zero-flag wearable links that did not match a synced worn slot,
                // so mandatory SHAPE body parts are never treated as removable clothing.
                continue
            }
            val slot = resolveWearableSlot(item, inv)
            val wearableAliases = setOf(targetId, rawItem.id, item.id)
            val existingCandidateKey = wearableAliases.firstOrNull { it in candidateWearableAliasesByItemId }
            if (existingCandidateKey != null) {
                candidateWearableAliasesByItemId.getValue(existingCandidateKey) += wearableAliases
            } else if (slot != null &&
                !slot.isBodyPart &&
                rlva.canRemoveOutfitLayer(slot.rlvaName) &&
                attachmentRlvaGate.canDetachSharedWearable(
                    folderPath = folderPath,
                    slot = slot,
                    itemIds = wearableAliases,
                    origin = RlvaMutationOrigin.SCRIPT,
                ).isAllowed
            ) {
                unwornWearableCleanupIds += wearableAliases
            }
        }
    }
    releaseRlvaObjectsAndDispatch(rlvaReleaseIds, publishOnlyWhenEnabled = true)
    val hasCandidateWearables = candidateWearableAliasesByItemId.isNotEmpty()
    val initialSnapshot = updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
    var committedStackableOrder = if (hasCandidateWearables) {
        buildStackableOrderBySlot(initialSnapshot, modifiedStackableSlots)
    } else {
        emptyMap()
    }
    val cofRemovalIds = LinkedHashSet<UUID>(detachedAttachmentIds.size + unwornWearableCleanupIds.size).apply {
        addAll(detachedAttachmentIds)
        addAll(unwornWearableCleanupIds)
    }
    var wearablesActuallyRemoved = false
    var cofLinksRemoved = false
    val _ = runGuardedWearableLayerOrderMutation(
        stackableOrderBySlot = committedStackableOrder,
        guardLayerOrder = hasCandidateWearables && committedStackableOrder.isNotEmpty(),
        triggerSync = true,
        timeoutMs = rlvaCofSyncTimeoutMs,
        swallowCofErrors = true,
        mutateLocalState = {
            if (hasCandidateWearables) {
                val removedWearableAliases = commitWearableMutation(
                    invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
                ) { current, _ ->
                    val merged = LinkedHashMap<WearableType, List<WornWearable>>(current.size)
                    val actuallyRemovedAliases = LinkedHashSet<UUID>()
                    val actualModifiedStackableSlots = LinkedHashSet<WearableType>()
                    for ((slot, layers) in current) {
                        if (layers.isEmpty()) continue
                        if (slot.isBodyPart || !rlva.canRemoveOutfitLayer(slot.rlvaName)) {
                            merged[slot] = layers
                        } else {
                            val kept = ArrayList<WornWearable>(layers.size)
                            var removedFromSlot = false
                            for (layer in layers) {
                                val aliases = candidateWearableAliasesByItemId[layer.itemId]
                                if (aliases != null) {
                                    actuallyRemovedAliases += layer.itemId
                                    actuallyRemovedAliases += aliases
                                    removedFromSlot = true
                                } else {
                                    kept += layer
                                }
                            }
                            if (kept.isNotEmpty()) {
                                merged[slot] = kept
                                if (removedFromSlot && slot.allowsMultipleLayers) {
                                    actualModifiedStackableSlots += slot
                                }
                            }
                        }
                    }
                    if (actuallyRemovedAliases.isEmpty()) {
                        committedStackableOrder = emptyMap()
                        return@commitWearableMutation WornWearablesStore.MutationDecision(
                            nextWearables = current,
                            result = emptySet(),
                            commit = false,
                            transmit = false,
                        )
                    }
                    committedStackableOrder = buildStackableOrderBySlot(merged, actualModifiedStackableSlots)
                    WornWearablesStore.MutationDecision(
                        nextWearables = merged,
                        result = actuallyRemovedAliases,
                        commit = true,
                        transmit = true,
                    )
                }
                if (removedWearableAliases.isNotEmpty()) {
                    wearablesActuallyRemoved = true
                    cofRemovalIds += removedWearableAliases
                }
            }
        },
        shouldRunCofSync = { cofRemovalIds.isNotEmpty() },
        onSkippedCofSync = {
            if (wearablesActuallyRemoved && !appearanceBakeCoordinator.isSsaEnabled) {
                syncAppearanceToGrid()
            }
        },
        cofMutation = {
            val removeOutcome = cofCoordinator.removeLinksMatching(cofRemovalIds)
            if (removeOutcome.succeeded) {
                cofLinksRemoved = true
                for (id in detachedAttachmentIds) {
                    attachmentStateReconciler.recordOptimisticCofRemoval(id)
                }
            }
            removeOutcome
        },
        resolveStackableOrderAfterMutation = { committedStackableOrder },
    )
    if (detachedAttachmentIds.isNotEmpty() && !cofLinksRemoved) {
        attachmentStateReconciler.enqueueDeferredCofRemovals(detachedAttachmentIds)
    }
}

private suspend fun ViewerSession.dispatchRlvaForceDetach(eff: RlvaEffect.ForceDetachAttachments) {
    withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
        dispatchRlvaForceDetachLocked(eff)
    }
}

private suspend fun ViewerSession.dispatchRlvaForceDetachLocked(eff: RlvaEffect.ForceDetachAttachments) {
    val c = circuit ?: return
    val targetPointId = if (eff.pointName.isNotEmpty()) {
        WornAttachmentTracker.pointIdForName(eff.pointName) ?: return
    } else {
        null
    }
    ensureCurrentOutfitFolderLoaded()
    if (!isConnectedForOutfitAction()) return

    val inv = _inventory.value
    val cofId = currentOutfitFolderId()
    val wornWearableIds = allWornWearables().map { it.itemId }.toSet()
    val selfObj = scene.findByFullId(agentId)

    val sceneLocalIdsToDetach = ArrayList<Long>()
    val sceneSeenLocalIds = HashSet<Long>()
    val sceneResolvedItemIds = HashSet<UUID>()
    val tempSceneItemIds = HashSet<UUID>()
    val optimisticSceneFullIds = LinkedHashSet<UUID>()
    val lockedItemIds = HashSet<UUID>()
    val detachedTargetIds = LinkedHashSet<UUID>()
    val rlvaReleaseIds = LinkedHashSet<UUID>()

    fun considerSceneRoot(root: SimObject) {
        val isOptimisticallyDetached =
            (root.fullId != null && attachmentStateReconciler.isRecentlyDetached(root.fullId)) ||
                (root.attachItemId != null && attachmentStateReconciler.isRecentlyDetached(root.attachItemId))
        if (isOptimisticallyDetached) return
        if (!attachmentRlvaGate.canDetachSceneObject(root.localId, eff.pointName, origin = RlvaMutationOrigin.SCRIPT).isAllowed) {
            root.attachItemId?.let { lockedItemIds += it }
            root.fullId?.let { lockedItemIds += it }
            return
        }
        if (sceneSeenLocalIds.add(root.localId)) {
            sceneLocalIdsToDetach += root.localId
            root.fullId?.let { optimisticSceneFullIds += it }
            if (root.isTemporaryOnRez) {
                root.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                    tempSceneItemIds += it
                    rlvaReleaseIds += it
                }
            } else {
                root.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                    sceneResolvedItemIds += it
                    detachedTargetIds += it
                }
                root.fullId?.let {
                    sceneResolvedItemIds += it
                    detachedTargetIds += it
                }
            }
            rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(root, root))
        }
    }

    if (selfObj != null) {
        if (targetPointId == null) {
            // Bare @detach=force / @remattach=force detaches all unlocked body attachments (excluding HUDs).
            for (obj in scene.bodyAttachmentsOf(selfObj.localId)) {
                if (obj.parentId != selfObj.localId || obj.attachmentPoint <= 0) continue
                if (AttachmentPoint.isHud(obj.attachmentPoint)) continue
                considerSceneRoot(obj)
            }
        } else if (AttachmentPoint.isHud(targetPointId)) {
            for (hud in scene.wornHudCandidates(selfObj.localId)) {
                if (hud.parentId == selfObj.localId && hud.attachmentPoint == targetPointId) {
                    considerSceneRoot(hud)
                }
            }
        } else {
            for (obj in scene.bodyAttachmentsOf(selfObj.localId)) {
                if (obj.parentId == selfObj.localId && obj.attachmentPoint == targetPointId) {
                    considerSceneRoot(obj)
                }
            }
        }
    }

    val fallbackItemIdsToDetach = ArrayList<UUID>()
    val fallbackSeenTargets = HashSet<UUID>()

    fun considerFallbackItem(rawId: UUID, targetId: UUID, resolvedPointId: Int?) {
        if (targetId == Messages.NULL_UUID) return
        if (rawId in tempSceneItemIds || targetId in tempSceneItemIds) return
        if (rawId in sceneResolvedItemIds || targetId in sceneResolvedItemIds) {
            detachedTargetIds += rawId
            detachedTargetIds += targetId
            return
        }
        if (attachmentStateReconciler.isRecentlyDetached(rawId) || attachmentStateReconciler.isRecentlyDetached(targetId)) {
            return
        }
        if (rawId in lockedItemIds || targetId in lockedItemIds) return
        if (targetId in fallbackSeenTargets) return

        if (targetPointId != null) {
            if (resolvedPointId != targetPointId) return
        } else if (WornAttachmentTracker.classifyPointId(resolvedPointId) != AttachmentSlotKind.BODY) {
            return
        }

        if (!attachmentRlvaGate.canDetachInventoryItem(rawId, targetId, eff.pointName, origin = RlvaMutationOrigin.SCRIPT).isAllowed) {
            lockedItemIds += rawId
            lockedItemIds += targetId
            return
        }
        if (fallbackSeenTargets.add(targetId)) {
            fallbackItemIdsToDetach += targetId
            detachedTargetIds += rawId
            detachedTargetIds += targetId
            rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(rawId, targetId, includeNameFallback = true))
        }
    }

    if (cofId != null) {
        for (item in inv.items[cofId].orEmpty()) {
            if (item.assetType == AT_LINK_FOLDER) continue
            if (!inv.isAttachableItem(item)) continue
            val targetId = inv.linkTargetId(item)
            if (item.id in wornWearableIds ||
                targetId in wornWearableIds ||
                (item.assetId != null && item.assetId in wornWearableIds) ||
                isWearableItem(item, inv) ||
                isBodyPartItem(item, inv)
            ) {
                continue
            }
            val resolvedPt = resolveAttachmentPointId(targetId) ?: resolveAttachmentPointId(item.id)
            considerFallbackItem(item.id, targetId, resolvedPt)
        }
    }

    val reconcilerCandidates = LinkedHashSet<UUID>()
    reconcilerCandidates.addAll(attachmentStateReconciler.snapshotAttachedItemIds())
    if (targetPointId != null) {
        reconcilerCandidates.addAll(attachmentStateReconciler.itemIdsAtPoint(targetPointId, scene, agentId))
    }
    for (attachedId in reconcilerCandidates) {
        val invItem = inv.findItem(attachedId)
        val targetId = invItem?.let { inv.linkTargetId(it) } ?: attachedId
        if (invItem?.assetType == AT_LINK_FOLDER) continue
        if (attachedId in wornWearableIds ||
            targetId in wornWearableIds ||
            (
                invItem != null && (
                    (invItem.assetId != null && invItem.assetId in wornWearableIds) ||
                        isWearableItem(invItem, inv) ||
                        isBodyPartItem(invItem, inv)
                    )
                )
        ) {
            continue
        }
        val resolvedPt = resolveAttachmentPointId(targetId)
            ?: if (attachedId != targetId) resolveAttachmentPointId(attachedId) else null
        considerFallbackItem(attachedId, targetId, resolvedPt)
    }

    if (sceneLocalIdsToDetach.isEmpty() && fallbackItemIdsToDetach.isEmpty()) return

    for (chunk in chunkObjectDetachIds(sceneLocalIdsToDetach)) {
        c.send(Messages.objectDetach(agentId, sessionId, chunk))
    }
    for (targetId in fallbackItemIdsToDetach) {
        c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
    }

    val nonCofDetachIds = LinkedHashSet<UUID>(tempSceneItemIds)
    nonCofDetachIds.addAll(optimisticSceneFullIds)
    reconcileRlvaForceDetachLocked(
        detachedTargetIds = detachedTargetIds,
        nonCofDetachIds = nonCofDetachIds,
        rlvaReleaseIds = rlvaReleaseIds,
    )
}

private suspend fun ViewerSession.dispatchRlvaForceRemoveOutfit(eff: RlvaEffect.ForceRemoveOutfit) {
    withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
        dispatchRlvaForceRemoveOutfitLocked(eff)
    }
}

private suspend fun ViewerSession.dispatchRlvaForceRemoveOutfitLocked(eff: RlvaEffect.ForceRemoveOutfit) {
    ensureCurrentOutfitFolderLoaded()
    if (!isConnectedForOutfitAction()) return
    if (!awaitWearablesSyncedFromServer()) return
    if (!isConnectedForOutfitAction()) return

    var removedItemIds: Set<UUID> = emptySet()
    var committedStackableOrder: Map<WearableType, List<UUID>> = emptyMap()
    val _ = runGuardedWearableLayerOrderMutation(
        stackableOrderBySlot = emptyMap(),
        guardLayerOrder = true,
        triggerSync = true,
        timeoutMs = rlvaCofSyncTimeoutMs,
        swallowCofErrors = true,
        mutateLocalState = {
            removedItemIds = commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
            ) { current, _ ->
                val slotsToRemove = if (eff.layerName.isEmpty()) {
                    current.keys.filter { slot ->
                        !slot.isMandatoryBodyPart &&
                            !slot.isBodyPart &&
                            rlva.canRemoveOutfitLayer(slot.rlvaName) &&
                            current[slot].orEmpty().isNotEmpty()
                    }
                } else {
                    val targetSlot = WearableType.entries.firstOrNull { it.rlvaName == eff.layerName }
                    if (targetSlot == null ||
                        targetSlot.isMandatoryBodyPart ||
                        targetSlot.isBodyPart ||
                        !rlva.canRemoveOutfitLayer(targetSlot.rlvaName) ||
                        current[targetSlot].orEmpty().isEmpty()
                    ) {
                        emptyList()
                    } else {
                        listOf(targetSlot)
                    }
                }
                if (slotsToRemove.isEmpty()) {
                    return@commitWearableMutation WornWearablesStore.MutationDecision(
                        nextWearables = current,
                        result = emptySet(),
                        commit = false,
                        transmit = false,
                    )
                }

                val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
                for ((slot, layers) in current) {
                    if (layers.isNotEmpty()) updatedWearables[slot] = layers.toMutableList()
                }
                val removed = LinkedHashSet<UUID>()
                val modifiedStackableSlots = LinkedHashSet<WearableType>()
                for (slot in slotsToRemove) {
                    val layers = updatedWearables[slot].orEmpty()
                    val part = attachmentRlvaGate.partitionDetachableWearables(layers, origin = RlvaMutationOrigin.SCRIPT)
                    if (part.removable.isEmpty()) continue
                    if (part.locked.isEmpty()) {
                        val _ = updatedWearables.remove(slot)
                    } else {
                        updatedWearables[slot] = part.locked.toMutableList()
                        if (slot.allowsMultipleLayers) {
                            modifiedStackableSlots += slot
                        }
                    }
                    for (wearable in part.removable) {
                        removed += wearable.itemId
                    }
                }
                if (removed.isEmpty()) {
                    return@commitWearableMutation WornWearablesStore.MutationDecision(
                        nextWearables = current,
                        result = emptySet(),
                        commit = false,
                        transmit = false,
                    )
                }
                val snapshot = updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
                committedStackableOrder = buildStackableOrderBySlot(snapshot, modifiedStackableSlots)
                WornWearablesStore.MutationDecision(
                    nextWearables = snapshot,
                    result = removed,
                    commit = true,
                    transmit = true,
                )
            }
        },
        shouldRunCofSync = { removedItemIds.isNotEmpty() },
        cofMutation = { cofCoordinator.removeLinksMatching(removedItemIds) },
        resolveStackableOrderAfterMutation = { committedStackableOrder },
    )
}

private suspend fun ViewerSession.dispatchRlvaForceDetachSelf(eff: RlvaEffect.ForceDetachSelf) {
    withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
        dispatchRlvaForceDetachSelfLocked(eff)
    }
}

private suspend fun ViewerSession.dispatchRlvaForceDetachSelfLocked(eff: RlvaEffect.ForceDetachSelf) {
    val c = circuit ?: return
    ensureCurrentOutfitFolderLoaded()
    if (!isConnectedForOutfitAction()) return

    val issuingId = eff.objectId
    if (attachmentStateReconciler.isRecentlyDetached(issuingId)) return
    val inv = _inventory.value
    val cofId = currentOutfitFolderId()
    val selfLocalId = scene.findByFullId(agentId)?.localId
    val sceneObj = scene.findByFullId(issuingId) ?: scene.findByAttachItemId(issuingId, ownerLocalId = selfLocalId)
    val rootObj = sceneObj?.let { scene.attachmentRoot(it) } ?: sceneObj

    val detachedTargetIds = LinkedHashSet<UUID>()
    val nonCofDetachIds = LinkedHashSet<UUID>()
    val releaseIds = LinkedHashSet<UUID>()
    releaseIds += issuingId
    var detached = false

    if (selfLocalId != null && rootObj != null && rootObj.parentId == selfLocalId && rootObj.attachmentPoint > 0) {
        val isOptimisticallyDetached =
            (rootObj.fullId != null && attachmentStateReconciler.isRecentlyDetached(rootObj.fullId)) ||
                (rootObj.attachItemId != null && attachmentStateReconciler.isRecentlyDetached(rootObj.attachItemId))
        if (isOptimisticallyDetached) return
        if (!attachmentRlvaGate.canForceDetachSelf(issuingId, sceneObj = sceneObj, rootObj = rootObj, origin = RlvaMutationOrigin.SCRIPT).isAllowed) {
            return
        }
        c.send(Messages.objectDetach(agentId, sessionId, listOf(rootObj.localId)))
        detached = true
        rootObj.fullId?.let { nonCofDetachIds += it }
        nonCofDetachIds += issuingId
        if (rootObj.isTemporaryOnRez) {
            rootObj.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { nonCofDetachIds += it }
        } else {
            rootObj.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { detachedTargetIds += it }
            rootObj.fullId?.let { detachedTargetIds += it }
        }
        releaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(sceneObj, rootObj))
    } else {
        val invItem = inv.findItem(issuingId)
        val targetId = invItem?.let { inv.linkTargetId(it) } ?: issuingId
        if (attachmentStateReconciler.isRecentlyDetached(targetId)) return
        val cofItems = cofId?.let { inv.items[it].orEmpty() }.orEmpty()
        val isInCof = cofItems.any { it.id == issuingId || it.id == targetId || (it.assetType == AT_LINK && (it.assetId == issuingId || it.assetId == targetId)) }
        val attachedIds = attachmentStateReconciler.snapshotAttachedItemIds()
        val isTrackedAttached = issuingId in attachedIds || targetId in attachedIds
        if ((isInCof || isTrackedAttached) && targetId != Messages.NULL_UUID) {
            if (!attachmentRlvaGate.canForceDetachSelf(issuingId, itemId = invItem?.id ?: issuingId, targetId = targetId, origin = RlvaMutationOrigin.SCRIPT).isAllowed) {
                return
            }
            c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
            detached = true
            detachedTargetIds += issuingId
            detachedTargetIds += targetId
            releaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(issuingId, targetId, includeNameFallback = true))
        }
    }

    if (!detached) return

    reconcileRlvaForceDetachLocked(
        detachedTargetIds = detachedTargetIds,
        nonCofDetachIds = nonCofDetachIds,
        rlvaReleaseIds = releaseIds,
    )
}

private suspend fun ViewerSession.reconcileRlvaForceDetachLocked(
    detachedTargetIds: Set<UUID>,
    nonCofDetachIds: Set<UUID>,
    rlvaReleaseIds: Set<UUID>,
) {
    val expandedDetachedIds = if (detachedTargetIds.isNotEmpty()) {
        expandAttachmentItemIds(detachedTargetIds)
    } else {
        emptySet()
    }
    if (expandedDetachedIds.isNotEmpty()) {
        attachmentStateReconciler.recordDetach(expandedDetachedIds, recordOptimisticCofRemoval = false)
    }
    val remainingNonCofDetachIds = LinkedHashSet<UUID>(nonCofDetachIds)
    remainingNonCofDetachIds.removeAll(expandedDetachedIds)
    if (remainingNonCofDetachIds.isNotEmpty()) {
        attachmentStateReconciler.recordDetach(remainingNonCofDetachIds, recordOptimisticCofRemoval = false)
    }
    if (rlvaReleaseIds.isNotEmpty()) {
        releaseRlvaObjectsAndDispatch(rlvaReleaseIds, publishOnlyWhenEnabled = true)
    } else if (rlva.enabled) {
        publishRlvaRestrictionsState()
    }

    var cofLinksRemoved = false
    val _ = runGuardedWearableLayerOrderMutation(
        stackableOrderBySlot = emptyMap(),
        triggerSync = true,
        timeoutMs = rlvaCofSyncTimeoutMs,
        swallowCofErrors = true,
        mutateLocalState = {},
        shouldRunCofSync = { expandedDetachedIds.isNotEmpty() },
        onSkippedCofSync = {
            if (!appearanceBakeCoordinator.isSsaEnabled) {
                syncAppearanceToGrid()
            }
        },
        cofMutation = {
            val removeOutcome = cofCoordinator.removeLinksMatching(expandedDetachedIds)
            if (removeOutcome.succeeded) {
                cofLinksRemoved = true
                for (id in expandedDetachedIds) {
                    attachmentStateReconciler.recordOptimisticCofRemoval(id)
                }
            }
            removeOutcome
        },
    )
    if (expandedDetachedIds.isNotEmpty() && !cofLinksRemoved) {
        attachmentStateReconciler.enqueueDeferredCofRemovals(expandedDetachedIds)
    }
}

private suspend fun ViewerSession.dispatchRlvaQueryAttachments(
    c: Circuit,
    eff: RlvaEffect.QueryAttachments,
) {
    val reply = withOutfitMutationLock {
        val wornPoints = wornAttachmentPointsSnapshot()
        RlvaEngine.formatGetAttachReply(wornPoints, eff.pointName)
    }
    c.send(Messages.chatFromViewer(agentId, sessionId, reply, 1, eff.channel))
}

private suspend fun ViewerSession.dispatchRlvaQueryOutfit(
    c: Circuit,
    eff: RlvaEffect.QueryOutfit,
) {
    val reply = withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock null
        val _ = awaitWearablesSyncedFromServer()
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock null
        val wornTypes = wornWearables.value.filterValues { it.isNotEmpty() }.keys
        RlvaEngine.formatGetOutfitReply(wornTypes, eff.layerName)
    } ?: return
    c.send(Messages.chatFromViewer(agentId, sessionId, reply, 1, eff.channel))
}

private fun ViewerSession.wornAttachmentPointsSnapshot(): Set<Int> {
    val points = HashSet<Int>()
    val selfId = agentIdBacking ?: return points
    val selfLocalId = scene.findByFullId(selfId)?.localId
    val detachedSceneAttachItemIds = HashSet<UUID>()
    if (selfLocalId != null) {
        for (obj in scene.wornHudCandidates(selfLocalId)) {
            if (obj.parentId == selfLocalId && obj.attachmentPoint in 1..RlvaEngine.MAX_ATTACHMENT_POINT_ID) {
                val isOptimisticallyDetached =
                    (obj.fullId != null && attachmentStateReconciler.isRecentlyDetached(obj.fullId)) ||
                        (obj.attachItemId != null && attachmentStateReconciler.isRecentlyDetached(obj.attachItemId))
                if (isOptimisticallyDetached) {
                    obj.attachItemId?.let { detachedSceneAttachItemIds += it }
                } else {
                    points += obj.attachmentPoint
                }
            }
        }
        for (obj in scene.bodyAttachmentsOf(selfLocalId)) {
            if (obj.parentId == selfLocalId && obj.attachmentPoint in 1..RlvaEngine.MAX_ATTACHMENT_POINT_ID) {
                val isOptimisticallyDetached =
                    (obj.fullId != null && attachmentStateReconciler.isRecentlyDetached(obj.fullId)) ||
                        (obj.attachItemId != null && attachmentStateReconciler.isRecentlyDetached(obj.attachItemId))
                if (isOptimisticallyDetached) {
                    obj.attachItemId?.let { detachedSceneAttachItemIds += it }
                } else {
                    points += obj.attachmentPoint
                }
            }
        }
    }
    for (itemId in attachmentStateReconciler.snapshotAttachedItemIds()) {
        if (itemId in detachedSceneAttachItemIds || attachmentStateReconciler.isRecentlyDetached(itemId)) continue
        val pt = attachmentStateReconciler.resolvePointId(itemId, scene, selfId)
        if (pt != null && pt in 1..RlvaEngine.MAX_ATTACHMENT_POINT_ID) {
            points += pt
        }
    }
    return points
}

private fun ViewerSession.resolveSeatedRootObjectId(): UUID {
    val selfObj = scene.findByFullId(agentId) ?: return RlvaEngine.NULL_UUID
    val parentLocalId = selfObj.parentId
    if (parentLocalId == 0L) return RlvaEngine.NULL_UUID
    val parentObj = scene.get(parentLocalId) ?: return RlvaEngine.NULL_UUID
    if (parentObj.isAvatar) return RlvaEngine.NULL_UUID
    val rootObj = scene.linksetRoot(parentObj) ?: parentObj
    return rootObj.fullId ?: RlvaEngine.NULL_UUID
}

private fun ViewerSession.resolveActiveGroupName(): String {
    val activeId = _activeGroupId.value ?: return "none"
    if (activeId == Messages.NULL_UUID) return "none"
    return _groups.value.firstOrNull { it.id == activeId }?.name?.takeIf { it.isNotBlank() } ?: "none"
}

private suspend fun ViewerSession.dispatchRlvaForceSetGroup(
    c: Circuit,
    eff: RlvaEffect.ForceSetGroup,
) {
    if (_state.value != ConnectionState.CONNECTED || circuit !== c) return
    if (!rlva.canForceSetGroupBy(eff.sourceObjectId)) return

    val spec = eff.groupSpecifier.trim()
    if (spec.isEmpty()) return

    val parsedUuid = runCatching { UUID.fromString(spec) }.getOrNull()
    if (spec.equals("none", ignoreCase = true) || parsedUuid == RlvaEngine.NULL_UUID) {
        _activeGroupId.value = null
        c.send(Messages.activateGroup(agentId, sessionId, Messages.NULL_UUID))
        return
    }

    val groups = _groups.value
    val targetGroup = when {
        parsedUuid != null -> groups.firstOrNull { it.id == parsedUuid }
            ?: groups.firstOrNull { it.name.equals(spec, ignoreCase = true) }

        else -> groups.firstOrNull { it.name.equals(spec, ignoreCase = true) }
    } ?: return

    _activeGroupId.value = targetGroup.id
    c.send(Messages.activateGroup(agentId, sessionId, targetGroup.id))

    val requestedRole = eff.roleTitle?.trim()?.takeIf { it.isNotEmpty() } ?: return
    val titles = _groupTitles.value[targetGroup.id]?.takeIf { it.isNotEmpty() }
        ?: requestGroupTitlesAsyncImpl(targetGroup.id)
        ?: return
    if (_state.value != ConnectionState.CONNECTED || circuit !== c) return
    if (!rlva.canForceSetGroupBy(eff.sourceObjectId)) return

    val matchingTitle = titles.firstOrNull { it.title.equals(requestedRole, ignoreCase = true) } ?: return
    sendGroupTitleUpdateAndSyncCache(targetGroup.id, matchingTitle.roleId)
}
