package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.appearance.ExplicitBakeOutcome
import app.linkpoint.core.appearance.ExplicitLegacyBakeResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.*
import java.util.UUID

/**
 * Persist current visual shape parameters to the worn Shape wearable and sync to the simulator
 * on both SSA and non-SSA grids.
 */
internal fun ViewerSession.syncAvatarAppearanceImpl(visualParams: ByteArray) {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        _appearanceSyncState.value = AppearanceSyncState.Failed(
            failureReason = AppearanceSyncFailureReason.NotConnected,
            retryable = true,
        )
        return
    }
    val _ = launchAppearanceSave(Dispatchers.Default) {
        val _ = saveAndSyncShape(visualParams)
    }
}

internal data class ExplicitSyncResult(
    val outcome: ExplicitBakeOutcome,
    val syncState: AppearanceSyncState,
)

/**
 * Trigger grid appearance sync (SSA rebake or legacy `AgentSetAppearance`) through
 * [AppearanceBakeCoordinator.requestExplicitBakeAndAwait] after a wearable or shape has
 * already been uploaded, updating [appearanceSyncState] without re-uploading a Shape asset.
 */
internal suspend fun ViewerSession.syncWearableAppearanceToGrid(
    visualParams: ByteArray?,
    successOutcome: AppearanceSyncSuccessReason,
    legacySuccessOutcome: AppearanceSyncSuccessReason = successOutcome,
    ssaFailureReason: AppearanceSyncFailureReason = AppearanceSyncFailureReason.WearableUploadedBakeFailed,
    editedWearableType: WearableType? = null,
    parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
): ExplicitSyncResult {
    val forcedIndices = if (editedWearableType != null) {
        BakedTextureLayer.entries
            .filter { editedWearableType in it.contributingWearables }
            .map { it.bakeIndex }
            .toSet()
    } else {
        emptySet()
    }
    val saveJob = currentCoroutineContext()[Job]
    var terminalStateEmitted = false
    var legacyTerminalState: AppearanceSyncState? = null
    try {
        val outcome = appearanceBakeCoordinator.requestExplicitBakeAndAwait(
            forcedRebakeIndices = forcedIndices,
            onSsaBakeStarting = {
                _appearanceSyncState.value = AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE)
            },
            runLegacyBake = {
                val bakeContext = launchTrackedLegacyBakeContext(
                    forcedRebakeIndices = forcedIndices,
                    visualParamsOverride = visualParams,
                    parsedWearablesSeed = parsedWearablesSeed,
                    bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                    successOutcome = legacySuccessOutcome,
                    persistedAfterUpload = true,
                )
                val bakeJob = bakeContext.job
                try {
                    bakeJob.join()
                } catch (e: CancellationException) {
                    bakeJob.cancel()
                    throw e
                }
                val terminalState = bakeContext.terminalState.await()
                legacyTerminalState = terminalState
                when {
                    bakeJob.isCancelled -> ExplicitLegacyBakeResult.CANCELLED
                    terminalState is AppearanceSyncState.Succeeded -> ExplicitLegacyBakeResult.SUCCEEDED
                    else -> ExplicitLegacyBakeResult.FAILED
                }
            },
        )
        val syncState = when (outcome) {
            is ExplicitBakeOutcome.Succeeded -> {
                terminalStateEmitted = true
                if (outcome.usedSsa) {
                    val succeededState = AppearanceSyncState.Succeeded(successOutcome)
                    _appearanceSyncState.value = succeededState
                    succeededState
                } else {
                    legacyTerminalState ?: AppearanceSyncState.Succeeded(legacySuccessOutcome)
                }
            }

            is ExplicitBakeOutcome.Failed -> {
                terminalStateEmitted = true
                val existingLegacyFailure = if (!outcome.usedSsa && !outcome.deferredOnTimeout) {
                    legacyTerminalState as? AppearanceSyncState.Failed
                } else {
                    null
                }
                if (existingLegacyFailure != null) {
                    existingLegacyFailure
                } else {
                    val failedState = AppearanceSyncState.Failed(
                        failureReason = ssaFailureReason,
                        retryable = true,
                        persisted = true,
                    )
                    if (outcome.usedSsa || outcome.deferredOnTimeout || _appearanceSyncState.value !is AppearanceSyncState.Failed) {
                        _appearanceSyncState.value = failedState
                        failedState
                    } else {
                        _appearanceSyncState.value
                    }
                }
            }

            ExplicitBakeOutcome.Cancelled -> {
                val activeSave = appearanceSaveJob.get()
                val activeBake = legacyBakeTracker.currentJob()
                val replacedByNewer = (activeSave != null && activeSave != saveJob) ||
                    (activeBake != null && activeBake != saveJob)
                if (!replacedByNewer && _appearanceSyncState.value.isActive) {
                    _appearanceSyncState.value = AppearanceSyncState.Idle
                }
                _appearanceSyncState.value
            }
        }
        return ExplicitSyncResult(outcome = outcome, syncState = syncState)
    } finally {
        if (!terminalStateEmitted) {
            val activeSave = appearanceSaveJob.get()
            val activeBake = legacyBakeTracker.currentJob()
            val replacedByNewer = (activeSave != null && activeSave != saveJob) ||
                (activeBake != null && activeBake != saveJob)
            if (!replacedByNewer && _appearanceSyncState.value.isActive) {
                _appearanceSyncState.value = AppearanceSyncState.Idle
            }
        }
    }
}

/** True when a worn shape is loaded in inventory and the owner has modify rights (`PERM_MODIFY`). */
internal fun ViewerSession.canModifyWornShapeImpl(): Boolean {
    val item = wornShapeItem() ?: return false
    return item.canModify
}

private fun ViewerSession.wornShapeItemIds(): List<UUID> = buildList {
    wornWearables.value[WearableType.SHAPE].orEmpty().forEach { add(it.itemId) }
    wornShapeItem()?.let { item ->
        add(item.id)
    }
}

/** Check RLVa restrictions governing shape edits and replacement. */
internal fun ViewerSession.checkRlvaShapePermission(): String? {
    val decision = attachmentRlvaGate.canModifyWearable(WearableType.SHAPE, wornShapeItemIds())
    if (decision is AttachmentRlvaGate.Decision.Blocked) {
        return if (decision.typedReason == SessionNoticeReason.RlvaOutfitRestricted) {
            "Shape changes are restricted by RLVa"
        } else {
            decision.reason
        }
    }
    return null
}

/**
 * Check RLVa destination-folder and folder-aware incoming wear restrictions governing creating
 * and equipping a brand-new shape item in [targetFolderId].
 */
internal fun ViewerSession.checkRlvaNewShapePermission(
    targetFolderId: UUID,
    incomingItemIds: List<UUID> = emptyList(),
): Pair<String, SessionNoticeReason>? {
    val destDecision = inventoryRlvaGuard.canUseDestinationFolder(
        inv = _inventory.value,
        destinationFolderId = targetFolderId,
    )
    if (destDecision is InventoryRlvaGuard.Decision.Blocked) {
        return destDecision.reason to destDecision.typedReason
    }
    val wearDecision = attachmentRlvaGate.canWearWearable(
        slot = WearableType.SHAPE,
        incomingItemIds = incomingItemIds,
        replacedItemIds = wornShapeItemIds(),
        incomingFolderId = targetFolderId,
    )
    if (wearDecision is AttachmentRlvaGate.Decision.Blocked) {
        return wearDecision.reason to wearDecision.typedReason
    }
    return null
}

/**
 * Upload a serialized `LLWearable` v22 payload into [item] via standard Second Life / OpenSim
 * UDP `AssetUploadRequest` (Low 333) + outbound Xfer (for payloads >1000 bytes), bind the
 * confirmed asset ID to [item] via `UpdateInventoryItem` (Low 266) with a unique `callbackId`
 * and `transactionId`, and await `UpdateCreateInventoryItem` or `BulkUpdateInventory`
 * confirmation (with bounded folder-refresh fallback) before returning.
 *
 * Returns `(confirmedAssetId, usedUdpProtocol = true)`.
 */
internal suspend fun ViewerSession.uploadWearableAsset(
    item: InventoryItem,
    payload: ByteArray,
): Pair<UUID, Boolean> {
    val c = circuit ?: throw java.io.IOException("Not connected to simulator.")
    val uploaded = udpAssetUploader.upload(
        assetType = item.assetType,
        payload = payload,
        secureSessionId = secureSessionId,
    )
    val updatedItem = item.copy(assetId = uploaded.assetId).withRecomputedCrc32()
    val callbackId = nextInventoryCallbackId()
    val replyDeferred = CompletableDeferred<InventoryItem>()
    val pending = PendingInventoryUpdate(
        callbackId = callbackId,
        transactionId = uploaded.transactionId,
        itemId = updatedItem.id,
        expectedAssetId = uploaded.assetId,
        deferred = replyDeferred,
    )
    registerPendingInventoryUpdate(pending)
    recordLocalInventoryTransaction(uploaded.transactionId)
    recordLocalInventoryIds(item.id)
    c.send(
        Messages.updateInventoryItem(
            agentId = agentId,
            sessionId = sessionId,
            transactionId = uploaded.transactionId,
            callbackId = callbackId,
            item = updatedItem,
        ),
    )
    var confirmed: InventoryItem? = null
    try {
        val confirmTimeoutMs = minOf(udpInventoryUpdateTimeoutMs, inventoryUpdateConfirmTimeoutMs)
        confirmed = withTimeoutOrNull(confirmTimeoutMs) { replyDeferred.await() }
        if (confirmed == null && hasItemFetchCapability()) {
            val refetched = fetchInventoryItems(listOf(item.id), forceRefresh = true)
                .firstOrNull { it.id == item.id }
                ?: _inventory.value.findItem(item.id)
            confirmed = refetched?.takeIf { it.assetId == uploaded.assetId }
        }
        if (confirmed == null && updatedItem.parentId != Messages.NULL_UUID) {
            for (attempt in 0 until udpInventoryFallbackPollAttempts) {
                if (replyDeferred.isCompleted) {
                    confirmed = try {
                        replyDeferred.await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (confirmed != null) break
                }
                delay(if (attempt == 0) udpInventoryFallbackPollDelayMs else (udpInventoryFallbackPollDelayMs * 4L / 3L).coerceAtLeast(1L))
                if (replyDeferred.isCompleted) {
                    confirmed = try {
                        replyDeferred.await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (confirmed != null) break
                }
                try {
                    fetchInventoryFolder(updatedItem.parentId, force = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Retry on the next polling attempt.
                }
                val fetched = _inventory.value.findItem(updatedItem.id)
                if (fetched != null && fetched.assetId == uploaded.assetId) {
                    confirmed = fetched
                    break
                }
            }
        }
    } finally {
        pendingInventoryUpdates.remove(pending)
    }
    val finalConfirmed = confirmed?.takeUnless { it.id == Messages.NULL_UUID }
        ?: throw java.io.IOException(
            "Simulator did not confirm inventory update for \"${item.name}\". Try again or use Save As Copy.",
        )
    val confirmedAssetId = finalConfirmed.assetId
    if (finalConfirmed.id != updatedItem.id || confirmedAssetId != uploaded.assetId) {
        throw java.io.IOException(
            "Simulator rejected inventory update for \"${item.name}\". Use Save as New or Save As Copy.",
        )
    }
    return uploaded.assetId to true
}

internal fun ViewerSession.applyLocalVisualParams(visualParams: ByteArray) {
    val myId = selfId ?: return
    val prev = scene.avatarAppearance(myId)
    scene.applyAvatarAppearance(
        avatarId = myId,
        textureEntryBytes = ByteArray(0),
        visualParams = visualParams.copyOf(),
        appearanceVersion = prev?.appearanceVersion ?: 1,
        cofVersion = prev?.cofVersion ?: 0,
        hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
        authoritative = false,
    )
}

/**
 * Derive grid-sync visual parameters by projecting [savedWearable] onto the persisted parameter
 * baseline in [scene] via [VisualParams.projectWearableSlot], commit that result as the new
 * persisted baseline, and project [savedWearable]'s slot onto the live preview array so other
 * dirty slots remain visible locally without leaking to the simulator.
 *
 * For multi-layer stackable wearables ([WearableType.allowsMultipleLayers]), returns `null`
 * whenever more than one worn layer has a non-null `assetId` or when [savedItemId] does not
 * match the outermost worn layer, so non-SSA bakes defer to full bottom-to-top stack
 * recomputation in [performLegacyBake] without overwriting inner layers.
 */
internal fun ViewerSession.commitSavedWearableVisualParams(
    savedWearable: LLWearable,
    savedItemId: UUID? = null,
): ByteArray? {
    val wearableType = savedWearable.wearableType
    if (wearableType != null && wearableType.allowsMultipleLayers) {
        val activeLayers = wornWearables.value[wearableType]
            .orEmpty()
            .filter { it.assetId != Messages.NULL_UUID }
        val outermostLayer = activeLayers.lastOrNull()
        if (savedItemId != null && outermostLayer?.itemId != savedItemId) {
            return null
        }
        if (activeLayers.size > 1) {
            // On SSA grids performLegacyBake does not run on success; preserve optimistic
            // outermost-layer updates in SceneStore without resetting inner-layer bytes,
            // while still returning null so any legacy bake recomputes the full stack.
            val hasSsaCap = !_capabilities.value["UpdateAvatarAppearance"].isNullOrBlank()
            if (hasSsaCap && (savedItemId == null || outermostLayer?.itemId == savedItemId)) {
                val myId = selfId
                val prev = scene.avatarAppearance(myId)
                val persistedBase = prev?.persistedVisualParams?.takeIf { it.isNotEmpty() }
                    ?: VisualParams.defaultParams()
                val persistedNext = savedWearable.applyToVisualParams(persistedBase)
                if (myId != null) {
                    val previewBase = prev?.visualParams?.takeIf { it.isNotEmpty() } ?: persistedBase
                    val previewNext = savedWearable.applyToVisualParams(previewBase)
                    scene.commitPersistedVisualParams(
                        avatarId = myId,
                        persistedVisualParams = persistedNext,
                        previewVisualParams = previewNext,
                    )
                }
            }
            return null
        }
    }
    val myId = selfId
    val prev = scene.avatarAppearance(myId)
    val persistedBase = prev?.persistedVisualParams?.takeIf { it.isNotEmpty() }
        ?: VisualParams.defaultParams()
    val persistedNext = if (wearableType != null) {
        VisualParams.projectWearableSlot(persistedBase, wearableType, savedWearable)
    } else {
        savedWearable.applyToVisualParams(persistedBase)
    }
    if (myId != null) {
        val previewBase = prev?.visualParams?.takeIf { it.isNotEmpty() } ?: persistedBase
        val previewNext = if (wearableType != null) {
            VisualParams.projectWearableSlot(previewBase, wearableType, savedWearable)
        } else {
            savedWearable.applyToVisualParams(previewBase)
        }
        scene.commitPersistedVisualParams(
            avatarId = myId,
            persistedVisualParams = persistedNext,
            previewVisualParams = previewNext,
        )
    }
    return persistedNext
}

/**
 * Fetch and parse an `LLWearable` version 22 asset via [assetDiskCache], the region's
 * `ViewerAsset` capability (`?bodypart_id=<assetId>` for body parts or `?clothing_id=<assetId>`
 * for clothing), or UDP `TransferRequest` fallback when `ViewerAsset` is absent or fails.
 */
internal suspend fun ViewerSession.fetchWearableAssetImpl(assetId: UUID, wearableType: WearableType): LLWearable {
    requireConnected()
    if (assetId == Messages.NULL_UUID) {
        throw java.io.IOException("This ${wearableType.label.lowercase()} wearable has no readable asset ID.")
    }
    val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
    return when (
        val outcome = fetchWearableAssetInternal(
            assetId = assetId,
            wearableType = wearableType,
            viewerAssetCap = cap,
            httpTimeoutMs = 25_000,
        )
    ) {
        is WearableAssetFetchOutcome.Success -> outcome.wearable

        is WearableAssetFetchOutcome.Failure -> {
            val httpContext = outcome.httpDetail?.let { "ViewerAsset $it" }
                ?: "ViewerAsset capability unavailable"
            throw java.io.IOException(
                "Could not download ${wearableType.label.lowercase()} wearable ($httpContext; ${outcome.udpDetail}).",
                outcome.cause,
            )
        }
    }
}

/**
 * Fetch the currently worn wearable asset for [wearableType] (or a specific stacked layer
 * identified by [itemId]), hydrating its inventory metadata on demand, or null if nothing
 * matching is worn in that slot.
 */
internal suspend fun ViewerSession.fetchWornWearableImpl(wearableType: WearableType, itemId: UUID? = null): LLWearable? {
    val worn = resolveWornWearable(wearableType, itemId) ?: return null
    val item = resolveAuthoritativeWornItem(wearableType, itemId)
    val assetId = worn.assetId.takeUnless { it == Messages.NULL_UUID } ?: item?.assetId
    if (assetId == null || assetId == Messages.NULL_UUID) return null
    return fetchWearableAsset(assetId, wearableType)
}

/**
 * True when the worn wearable in [wearableType] (or specific [itemId] layer) is loaded in
 * inventory and has owner modify permission (`PERM_MODIFY`). Fails closed when inventory
 * metadata has not been loaded yet.
 */
internal fun ViewerSession.canModifyWearableImpl(wearableType: WearableType, itemId: UUID? = null): Boolean {
    val item = findLoadedWornItem(wearableType, itemId) ?: return false
    return item.canModify
}

/**
 * True when the worn wearable in [wearableType] (or specific [itemId] layer) can be updated
 * in place: the session is connected, a matching wearable is worn in that slot, the resident
 * has modify permission, and RLVa rules allow modifying that wearable slot.
 */
internal fun ViewerSession.canSaveWearableInPlaceImpl(wearableType: WearableType, itemId: UUID? = null): Boolean {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) return false
    val worn = resolveWornWearable(wearableType, itemId) ?: return false
    if (!canModifyWearable(wearableType, itemId)) return false
    val loadedItem = findLoadedWornItem(wearableType, itemId)
    return attachmentRlvaGate.canModifyWearable(
        wearableType,
        listOfNotNull(itemId, worn.itemId, loadedItem?.id),
    ).isAllowed
}
