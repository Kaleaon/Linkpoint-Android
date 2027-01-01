package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.util.LocaleCollation
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

/**
 * Fetch individual unloaded inventory items by ID through `FetchInventory2` (batched), falling
 * back to AISv3 `GET /item/{id}` when `FetchInventory2` is unavailable or leaves items unresolved.
 * Merges fetched items into [_inventory] without marking their parent folders as loaded.
 */
internal fun ViewerSession.clearOfferProvenance() {
    val jobsToCancel = synchronized(offerProvenanceLock) {
        knownInventoryIds.clear()
        incomingOfferObjectIds.clear()
        pendingDeclinedOfferObjectIds.clear()
        activeOfflineDeclinedOfferLookups.clear()
        localInventoryTransactions.clear()
        val snapshot = offlineDeclinedOfferResolveJobs.values.toList()
        offlineDeclinedOfferResolveJobs.clear()
        snapshot
    }
    for (job in jobsToCancel) {
        job.cancel()
    }
}

private fun ViewerSession.addKnownInventoryIdLocked(id: UUID) {
    if (id == Messages.NULL_UUID) return
    if (id in knownInventoryIds) return
    val limit = maxKnownInventoryIds.coerceAtLeast(1)
    while (knownInventoryIds.size >= limit) {
        val oldest = knownInventoryIds.iterator().next()
        val _ = knownInventoryIds.remove(oldest)
    }
    val _ = knownInventoryIds.add(id)
}

internal fun ViewerSession.recordKnownInventoryIds(ids: Iterable<UUID>) {
    synchronized(offerProvenanceLock) {
        for (id in ids) {
            addKnownInventoryIdLocked(id)
        }
    }
}

internal fun ViewerSession.recordLocalInventoryIds(vararg ids: UUID) {
    synchronized(offerProvenanceLock) {
        for (id in ids) {
            if (id != Messages.NULL_UUID) {
                addKnownInventoryIdLocked(id)
                val _ = incomingOfferObjectIds.remove(id)
                val _ = pendingDeclinedOfferObjectIds.remove(id)
            }
        }
    }
}

internal fun ViewerSession.recordLocalInventoryTransaction(txId: UUID) {
    if (txId == Messages.NULL_UUID) return
    synchronized(offerProvenanceLock) {
        if (localInventoryTransactions.size >= MAX_LOCAL_INVENTORY_TX_IDS && txId !in localInventoryTransactions) {
            val oldest = localInventoryTransactions.iterator().next()
            localInventoryTransactions.remove(oldest)
        }
        localInventoryTransactions += txId
    }
}

internal fun ViewerSession.recordIncomingOfferDelivery(
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    transactionId: UUID,
): List<UUID> {
    val inv = _inventory.value
    val newlyDeliveredIds = ArrayList<UUID>(folders.size + items.size)
    synchronized(offerProvenanceLock) {
        val isLocalCreate = transactionId != Messages.NULL_UUID && localInventoryTransactions.remove(transactionId)
        if (isLocalCreate) {
            for (folder in folders) {
                if (folder.id != Messages.NULL_UUID) {
                    addKnownInventoryIdLocked(folder.id)
                    val _ = incomingOfferObjectIds.remove(folder.id)
                    val _ = pendingDeclinedOfferObjectIds.remove(folder.id)
                }
            }
            for (item in items) {
                if (item.id != Messages.NULL_UUID) {
                    addKnownInventoryIdLocked(item.id)
                    val _ = incomingOfferObjectIds.remove(item.id)
                    val _ = pendingDeclinedOfferObjectIds.remove(item.id)
                }
            }
            return emptyList()
        }
        for (folder in folders) {
            val fid = folder.id
            if (fid == Messages.NULL_UUID) continue
            val alreadyKnown = fid in knownInventoryIds || inv.folders.containsKey(fid)
            val isProtected = folder.typeDefault != -1 || isProtectedSystemFolder(fid, inv)
            addKnownInventoryIdLocked(fid)
            if (!alreadyKnown && !isProtected) {
                addIncomingOfferObjectIdLocked(fid)
                newlyDeliveredIds += fid
            }
        }
        for (item in items) {
            val iid = item.id
            if (iid == Messages.NULL_UUID) continue
            val alreadyKnown = iid in knownInventoryIds || synchronized(inventoryLock) { iid in itemParentIndex }
            addKnownInventoryIdLocked(iid)
            if (!alreadyKnown) {
                addIncomingOfferObjectIdLocked(iid)
                newlyDeliveredIds += iid
            }
        }
    }
    return newlyDeliveredIds
}

private fun ViewerSession.addIncomingOfferObjectIdLocked(id: UUID) {
    if (id in incomingOfferObjectIds) return
    while (incomingOfferObjectIds.size >= MAX_INCOMING_OFFER_IDS) {
        val oldest = incomingOfferObjectIds.iterator().next()
        incomingOfferObjectIds.remove(oldest)
    }
    incomingOfferObjectIds += id
}

private fun ViewerSession.pruneExpiredPendingDeclinedOffersLocked(nowMs: Long) {
    val iter = pendingDeclinedOfferObjectIds.entries.iterator()
    while (iter.hasNext()) {
        val (id, pending) = iter.next()
        if (pending.expiresAtMs <= nowMs && id !in activeOfflineDeclinedOfferLookups) {
            iter.remove()
        }
    }
}

private fun ViewerSession.recordPendingDeclinedOfferObjectIdLocked(
    id: UUID,
    assetType: Int,
    allowFetchedInventory: Boolean,
    nowMs: Long,
) {
    if (id == Messages.NULL_UUID) return
    pruneExpiredPendingDeclinedOffersLocked(nowMs)
    val _ = pendingDeclinedOfferObjectIds.remove(id)
    while (pendingDeclinedOfferObjectIds.size >= MAX_PENDING_DECLINED_OFFER_IDS) {
        val evictKey = pendingDeclinedOfferObjectIds.keys.firstOrNull { it !in activeOfflineDeclinedOfferLookups }
            ?: pendingDeclinedOfferObjectIds.keys.iterator().next()
        val _ = pendingDeclinedOfferObjectIds.remove(evictKey)
    }
    pendingDeclinedOfferObjectIds[id] = PendingDeclinedOffer(
        assetType = assetType,
        expiresAtMs = nowMs + PENDING_DECLINED_OFFER_TTL_MS,
        allowFetchedInventory = allowFetchedInventory,
    )
}

internal fun ViewerSession.trashPendingDeclinedOffers(
    candidateIds: List<UUID>,
    fromFetchedInventory: Boolean,
) {
    if (candidateIds.isEmpty()) return
    val nowMs = clock()
    val matched = ArrayList<Pair<UUID, Int>>()
    synchronized(offerProvenanceLock) {
        if (pendingDeclinedOfferObjectIds.isEmpty()) return
        pruneExpiredPendingDeclinedOffersLocked(nowMs)
        for (id in candidateIds) {
            val pending = pendingDeclinedOfferObjectIds[id] ?: continue
            if (fromFetchedInventory && !pending.allowFetchedInventory) continue
            val _ = pendingDeclinedOfferObjectIds.remove(id)
            val _ = incomingOfferObjectIds.remove(id)
            matched += id to pending.assetType
        }
    }
    for ((oid, assetType) in matched) {
        trashVerifiedDeclinedAvatarOffer(assetType, oid)
    }
}

private fun ViewerSession.forgetIncomingOfferObjectId(rootId: UUID) {
    if (rootId == Messages.NULL_UUID) return
    val inv = _inventory.value
    val idsToForget = HashSet<UUID>()
    idsToForget += rootId
    if (inv.folders.containsKey(rootId)) {
        val subtree = inv.subtreeFolderIds(rootId)
        idsToForget.addAll(subtree)
        for (fid in subtree) {
            inv.items[fid]?.forEach { idsToForget += it.id }
        }
    }
    synchronized(offerProvenanceLock) {
        val _ = incomingOfferObjectIds.removeAll(idsToForget)
        for (id in idsToForget) {
            val _ = pendingDeclinedOfferObjectIds.remove(id)
            addKnownInventoryIdLocked(id)
        }
    }
}

/** Ask the grid for a resident's profile; null if it does not answer in time. */
internal suspend fun ViewerSession.requestProfileImpl(avatarId: UUID): AvatarProfile? {
    requireConnected()
    synchronized(avatarGroupsLock) {
        if (avatarGroupsBacking.remove(avatarId) != null) {
            _avatarGroups.value = avatarGroupsBacking.toMap()
        }
    }
    requestNames(listOf(avatarId))
    val wait = profileWaits.getOrPut(avatarId) { CompletableDeferred() }
    circuit!!.send(Messages.avatarPropertiesRequest(agentId, sessionId, avatarId))
    val p = withTimeoutOrNull(15_000) { wait.await() } ?: run {
        profileWaits.remove(avatarId)
        return null
    }
    return AvatarProfile(
        id = p.avatarId,
        about = p.aboutText,
        bornOn = p.bornOn,
        partnerId = p.partnerId.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
        profileUrl = p.profileUrl,
        flags = p.flags,
        imageId = p.imageId.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
        flAbout = p.flAboutText,
        flImageId = p.flImageId.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
    )
}

internal fun ViewerSession.acceptAutoTeleportLure(offer: PendingOffer.Lure) = acceptAutoTeleportLureOffer(this, offer)

internal fun ViewerSession.acceptOfferImpl(offer: PendingOffer) {
    val _ = acceptOfferResultImpl(offer)
}

internal fun ViewerSession.acceptOfferResultImpl(offer: PendingOffer): SessionActionResult {
    requireConnected()
    when (offer) {
        is PendingOffer.Lure -> {
            val result = acceptPendingLureOfferResult(this, offer)
            if (result !is SessionActionResult.Executed) return result
        }

        is PendingOffer.TeleportRequest -> {
            if (!MuteListCodec.isLinden(offer.fromName) && !rlva.canAcceptTeleportRequest(offer.fromId)) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        "Teleport requests are restricted by RLVa",
                        typedReason = SessionNoticeReason.RlvaTeleportRequestRestricted,
                    ),
                )
                return SessionActionResult.BlockedByRlva(
                    reason = "Teleport requests are restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaTeleportRequestRestricted,
                )
            }
            val lureResult = offerTeleportResultImpl(
                offer.fromId,
                "Here is a teleport to my location",
                peerName = offer.fromName,
            )
            if (lureResult !is SessionActionResult.Executed) {
                return lureResult
            }
        }

        is PendingOffer.Friend -> {
            val inv = _inventory.value
            val cards = inv.personalSystemFolderId(2) ?: inv.rootId ?: UUID(0, 0)
            circuit!!.send(Messages.acceptFriendship(agentId, sessionId, offer.id, cards))
        }

        is PendingOffer.CallingCard -> {
            val inv = _inventory.value
            val cards = inv.personalSystemFolderId(2) ?: inv.rootId ?: Messages.NULL_UUID
            circuit!!.send(Messages.acceptCallingCard(agentId, sessionId, offer.id, cards))
            if (cards != Messages.NULL_UUID) {
                scope.launch {
                    val _ = runCatching { fetchInventoryFolder(cards, force = true) }
                }
            }
        }

        is PendingOffer.InventoryOffer -> {
            val expectedObjectId = offer.objectId?.takeIf { it != Messages.NULL_UUID }
            val alreadyInCache = !offer.isTaskOffer && expectedObjectId != null && hasInventoryObjectInCache(expectedObjectId)
            if (!offer.isTaskOffer) {
                offer.objectId?.let { forgetIncomingOfferObjectId(it) }
            }
            val destFolder = defaultFolderForAssetType(offer.assetType)
            val dialog = if (offer.isTaskOffer) ImDialog.TASK_INVENTORY_ACCEPTED else ImDialog.INVENTORY_ACCEPTED
            val foldersToRefresh = if (offer.isTaskOffer) {
                listOf(destFolder)
            } else {
                listOf(destFolder, receivedItemsOrObjectsFolderId())
            }.filter { it != Messages.NULL_UUID }.distinct()
            val sendAcceptPacket = {
                circuit!!.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = login!!.fullName,
                        toId = offer.fromId,
                        text = "",
                        dialog = dialog,
                        sessionIdForIm = offer.id,
                        binaryBucket = Messages.uuidBytes(destFolder),
                    ),
                )
            }
            if (alreadyInCache) {
                sendAcceptPacket()
            } else {
                sendAcceptAndAwaitInventoryDelivery(
                    targetFolders = foldersToRefresh,
                    expectedObjectId = expectedObjectId,
                    sendAccept = sendAcceptPacket,
                )
            }
        }

        is PendingOffer.GroupInvitation -> {
            circuit!!.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = login!!.fullName,
                    toId = offer.groupId,
                    text = "",
                    dialog = ImDialog.GROUP_INVITATION_ACCEPT,
                    sessionIdForIm = offer.id,
                ),
            )
            if (offer.useOfflineCap) {
                _capabilities.value["ChatSessionRequest"]?.let { capUrl ->
                    scope.launch { postChatSessionRequest(capUrl, "accept invitation", offer.id) }
                }
            }
            if (offer.groupId != UUID(0, 0)) {
                val resolvedName = resolveGroupNameOrNull(offer.groupId) ?: offer.groupName
                _groups.update { list ->
                    if (list.any { it.id == offer.groupId }) {
                        list
                    } else {
                        (list + GroupInfo(offer.groupId, resolvedName, acceptNotices = true))
                            .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
                    }
                }
                if (resolvedName == "—") requestGroupNames(listOf(offer.groupId))
            }
            circuit!!.send(Messages.agentDataUpdateRequest(agentId, sessionId))
            if (offer.membershipFee > 0) {
                circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
            }
        }

        is PendingOffer.ConferenceInvitation -> {
            return acceptConferenceInvitationResultImpl(offer)
        }
    }
    if (offer !is PendingOffer.Lure) {
        _offers.update { list -> list.filterNot { it.id == offer.id } }
    }
    if (offer is PendingOffer.Lure) {
        recordResolvedLure(offer, LureResponseStatus.ACCEPTED)
    }
    resolveNotificationsByReference(
        referenceId = offer.id.toString(),
        status = NotificationStatus.RESOLVED,
        resolutionSummary = "Accepted",
        resolutionReason = NotificationResolutionReason.Accepted,
    )
    return SessionActionResult.Executed
}

internal fun ViewerSession.declineOfferImpl(offer: PendingOffer) {
    requireConnected()
    when (offer) {
        is PendingOffer.Lure -> {
            // Lure refusal requires no TeleportLureRequest; claim the pending offer once.
            if (!claimPendingLureOffer(this, offer)) return
        }

        is PendingOffer.Friend -> {
            circuit!!.send(Messages.declineFriendship(agentId, sessionId, offer.id))
        }

        is PendingOffer.CallingCard -> {
            circuit!!.send(Messages.declineCallingCard(agentId, sessionId, offer.id))
        }

        is PendingOffer.InventoryOffer -> {
            if (offer.isTaskOffer) {
                circuit!!.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = login!!.fullName,
                        toId = offer.fromId,
                        text = "",
                        dialog = ImDialog.TASK_INVENTORY_DECLINED,
                        sessionIdForIm = offer.id,
                    ),
                )
            } else {
                // Avatar inventory offers are pre-placed in the recipient's inventory by the simulator;
                // move refused non-system personal items/folders to Trash when newly delivered in this
                // session, when already present from an offline offer, or once the delivery packet arrives.
                // Record pending declined state before sending INVENTORY_DECLINED so any subsequent
                // delivery or clock advance observes the decline timestamp.
                trashDeclinedAvatarOffer(offer.assetType, offer.objectId, isOffline = offer.isOffline)
                circuit!!.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = login!!.fullName,
                        toId = offer.fromId,
                        text = "",
                        dialog = ImDialog.INVENTORY_DECLINED,
                        sessionIdForIm = offer.id,
                    ),
                )
            }
        }

        is PendingOffer.GroupInvitation -> {
            circuit!!.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = login!!.fullName,
                    toId = offer.groupId,
                    text = "",
                    dialog = ImDialog.GROUP_INVITATION_DECLINE,
                    sessionIdForIm = offer.id,
                ),
            )
            if (offer.useOfflineCap) {
                _capabilities.value["ChatSessionRequest"]?.let { capUrl ->
                    scope.launch { postChatSessionRequest(capUrl, "decline invitation", offer.id) }
                }
            }
        }

        is PendingOffer.TeleportRequest -> {
            // Teleport request refusal requires no wire packet; remove from banner cleanly.
        }

        is PendingOffer.ConferenceInvitation -> {
            declineConferenceInvitation(offer)
            return
        }
    }
    if (offer !is PendingOffer.Lure) {
        _offers.update { list -> list.filterNot { it.id == offer.id } }
    }
    if (offer is PendingOffer.Lure) {
        recordResolvedLure(offer, LureResponseStatus.DECLINED)
    }
    resolveNotificationsByReference(
        referenceId = offer.id.toString(),
        status = NotificationStatus.DISMISSED,
        resolutionSummary = "Declined",
        resolutionReason = NotificationResolutionReason.Declined,
    )
}

internal fun ViewerSession.autoDeclineInventoryOffer(m: Incoming.InstantMessage, replyText: String = "") {
    if (_state.value != ConnectionState.CONNECTED) return
    val activeCircuit = circuit ?: return
    val isTask = m.dialog == ImDialog.TASK_INVENTORY_OFFERED
    if (!isTask) {
        val parsed = Messages.parseInventoryOfferBucket(m.binaryBucket)
        trashDeclinedAvatarOffer(parsed.assetType, parsed.objectId, isOffline = m.offline != 0)
    }
    val replyDialog = if (isTask) ImDialog.TASK_INVENTORY_DECLINED else ImDialog.INVENTORY_DECLINED
    activeCircuit.send(
        Messages.instantMessage(
            agentId = agentId,
            sessionId = sessionId,
            fromName = login?.fullName ?: selfName ?: "",
            toId = m.fromAgentId,
            text = replyText,
            dialog = replyDialog,
            sessionIdForIm = m.sessionId,
        ),
    )
}

private fun ViewerSession.trashDeclinedAvatarOffer(
    assetType: Int,
    objectId: UUID?,
    isOffline: Boolean = false,
) {
    val oid = objectId ?: return
    if (oid == Messages.NULL_UUID) return
    val inv = _inventory.value
    val trashId = trashFolderId() ?: return
    if (oid == trashId || isProtectedSystemFolder(oid, inv) || inv.isLibraryFolder(oid) || inv.isCurrentOutfitFolder(oid)) return
    val existingItem = inv.findItem(oid)
    if (existingItem != null && (inv.isLibraryItem(existingItem) || inv.isItemInCurrentOutfit(existingItem))) return
    val isPresentInPersonalInventory = inv.folders.containsKey(oid) || existingItem != null
    val nowMs = clock()
    var shouldScheduleOfflineLookup = false
    val shouldTrashNow = synchronized(offerProvenanceLock) {
        if (incomingOfferObjectIds.remove(oid)) {
            val _ = pendingDeclinedOfferObjectIds.remove(oid)
            true
        } else if (isOffline && isPresentInPersonalInventory) {
            val _ = pendingDeclinedOfferObjectIds.remove(oid)
            true
        } else {
            val alreadyKnown = isPresentInPersonalInventory ||
                oid in knownInventoryIds ||
                synchronized(inventoryLock) { oid in itemParentIndex }
            if (isOffline || !alreadyKnown) {
                recordPendingDeclinedOfferObjectIdLocked(
                    id = oid,
                    assetType = assetType,
                    allowFetchedInventory = isOffline,
                    nowMs = nowMs,
                )
            }
            if (isOffline && activeOfflineDeclinedOfferLookups.add(oid)) {
                shouldScheduleOfflineLookup = true
            }
            false
        }
    }
    if (shouldTrashNow) {
        trashVerifiedDeclinedAvatarOffer(assetType, oid)
    } else if (shouldScheduleOfflineLookup) {
        scheduleOfflineDeclinedOfferResolution(oid, assetType)
    }
}

private fun ViewerSession.scheduleOfflineDeclinedOfferResolution(oid: UUID, assetType: Int) {
    val job = scope.launch(start = CoroutineStart.LAZY) {
        offlineDeclinedOfferResolveSemaphore.withPermit {
            resolveOfflineDeclinedOffer(oid, assetType)
        }
    }
    val shouldStart = synchronized(offerProvenanceLock) {
        if (oid in activeOfflineDeclinedOfferLookups) {
            offlineDeclinedOfferResolveJobs[oid] = job
            true
        } else {
            false
        }
    }
    if (!shouldStart) {
        job.cancel()
        return
    }
    val _ = job.invokeOnCompletion {
        synchronized(offerProvenanceLock) {
            if (offlineDeclinedOfferResolveJobs.remove(oid, job)) {
                val _ = activeOfflineDeclinedOfferLookups.remove(oid)
            }
        }
    }
    val _ = job.start()
}

private suspend fun ViewerSession.resolveOfflineDeclinedOffer(oid: UUID, assetType: Int) {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) return
    if (!isPendingDeclinedOffer(oid)) return

    if (assetType != 8) {
        if (!hasItemFetchCapability()) {
            awaitCapabilitiesIfPending()
        }
        if (_state.value != ConnectionState.CONNECTED || circuit == null) return
        if (!isPendingDeclinedOffer(oid)) return
        if (hasItemFetchCapability()) {
            try {
                val _ = fetchInventoryItems(listOf(oid))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Best-effort direct item lookup; fall back to destination folders below.
            }
        }
        if (!isPendingDeclinedOffer(oid)) return
        if (_inventory.value.findItem(oid) != null) {
            trashPendingDeclinedOffers(listOf(oid), fromFetchedInventory = true)
            return
        }
    }

    val candidateFolders = listOf(
        defaultFolderForAssetType(assetType),
        receivedItemsOrObjectsFolderId(),
    ).filter { it != Messages.NULL_UUID }.distinct()
    for (folderId in candidateFolders) {
        if (_state.value != ConnectionState.CONNECTED || circuit == null) return
        if (!isPendingDeclinedOffer(oid)) return
        try {
            fetchInventoryFolder(folderId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Best-effort background fallback; try next candidate folder without surfacing an error dialog.
        }
    }
}

private fun ViewerSession.trashVerifiedDeclinedAvatarOffer(assetType: Int, oid: UUID) {
    if (oid == Messages.NULL_UUID) return
    val inv = _inventory.value
    val trashId = trashFolderId() ?: return
    if (oid == trashId || isProtectedSystemFolder(oid, inv) || inv.isLibraryFolder(oid) || inv.isCurrentOutfitFolder(oid)) return
    val existingItem = inv.findItem(oid)
    if (existingItem != null && (inv.isLibraryItem(existingItem) || inv.isItemInCurrentOutfit(existingItem))) return
    if (assetType == 8 || inv.folders.containsKey(oid)) {
        if (inv.folders.containsKey(oid)) {
            scope.launch {
                try {
                    val _ = moveInventoryFolderInternal(oid, trashId, allowTrash = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        } else {
            scope.launch {
                try {
                    inventoryRepository().moveCategory(oid.toString(), trashId.toString())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    } else {
        scope.launch {
            try {
                moveInventoryItemInternal(oid, trashId, allowTrash = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_ITEM, e.message?.takeIf { it.isNotBlank() })))
            }
        }
    }
}
