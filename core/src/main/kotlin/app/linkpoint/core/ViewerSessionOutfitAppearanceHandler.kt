package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import java.util.UUID

internal class ViewerSessionOutfitAppearanceHandler(
    private val session: ViewerSession,
) {
    private val legacyBakeTransferHandler = ViewerSessionLegacyBakeTransferHandler(session)
    private val singleItemWearHandler = ViewerSessionSingleItemWearHandler(session)
    private val fullOutfitWearHandler = ViewerSessionFullOutfitWearHandler(session, singleItemWearHandler)

    /** Rename an inventory/outfit folder and return a typed [OutfitActionResult] without throwing when disconnected. */
    suspend fun renameInventoryFolderResult(folderId: UUID, newName: String): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return withOutfitMutationLock(folderId = folderId) {
                if (!isConnectedForOutfitAction()) {
                    _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock OutfitActionResult.NotConnected
                }
                try {
                    renameInventoryFolderAsync(folderId, newName)
                    OutfitActionResult.Success(detail = "Renamed folder")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not rename folder"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.RENAME_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                    OutfitActionResult.Failed(msg)
                }
            }
        }
    }

    /** Purge and delete an inventory/outfit folder and return a typed [OutfitActionResult] without throwing when disconnected. */
    suspend fun deleteInventoryFolderResult(folderId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return withOutfitMutationLock(folderId = folderId) {
                if (!isConnectedForOutfitAction()) {
                    _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock OutfitActionResult.NotConnected
                }
                try {
                    purgeInventoryFolderInternal(folderId, WornItemBlockedAction.DELETE)
                    removeInventoryFolderAsync(folderId)
                    OutfitActionResult.Success(detail = "Deleted folder")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: InventoryGuardException) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                    OutfitActionResult.Failed(msg)
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.DELETE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                    OutfitActionResult.Failed(msg)
                }
            }
        }
    }

    /**
     * Remove a single item link from a saved outfit folder while holding [outfitMutationMutex],
     * serializing the deletion with outfit wears, renames, and folder deletions without blocking
     * concurrent bulk non-outfit deletes in [removeInventoryItemAsync].
     */
    suspend fun removeOutfitItemLinkResult(
        itemId: UUID,
        folderId: UUID? = null,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            val source = _inventory.value.findItem(itemId)
            return withOutfitMutationLock(folderId = folderId ?: source?.parentId) {
                if (!isConnectedForOutfitAction()) {
                    _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock OutfitActionResult.NotConnected
                }
                try {
                    removeInventoryItemAsync(itemId)
                    OutfitActionResult.Success(itemCount = 1)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not remove item from outfit"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.REMOVE_OUTFIT_ITEM, e.message?.takeIf { it.isNotBlank() })))
                    OutfitActionResult.Failed(msg)
                }
            }
        }
    }

    /** Resolve an `AT_LINK` (`assetType == 24`) inventory entry to its underlying target item (or synthesize an unwrapped target when not yet loaded). */
    fun resolveLinkedItem(item: InventoryItem, inv: InventoryState = session._inventory.value): InventoryItem {
        with(session) {
            if (item.assetType != AT_LINK) return item
            val resolved = inv.resolveItem(item)
            if (resolved.assetType != AT_LINK) return resolved
            val targetId = inv.linkTargetId(item)
            if (targetId == resolved.id && resolved.assetId == null) return resolved
            val worn = allWornWearables().firstOrNull { it.itemId == targetId }
            val inferredAssetType = when {
                worn != null -> if (worn.wearableType.isBodyPart) 13 else 5

                resolved.invType == 18 -> {
                    val code = resolved.flags and 0xFF
                    if (code in 1..16) {
                        if (WearableType.fromCode(code)?.isBodyPart == true) 13 else 5
                    } else {
                        AT_LINK
                    }
                }

                else -> inv.effectiveAssetType(resolved)
            }
            return resolved.copy(
                id = targetId,
                assetType = inferredAssetType,
                assetId = worn?.assetId,
                flags = worn?.wearableType?.code ?: resolved.flags,
            )
        }
    }

    /** Resolve the wearable slot for [item] (unwrapping links and consulting live [wornWearables]). */
    fun resolveWearableSlot(item: InventoryItem, state: InventoryState = session._inventory.value): WearableType? {
        with(session) {
            val targetId = state.linkTargetId(item)
            allWornWearables().firstOrNull { it.itemId == item.id || it.itemId == targetId }?.wearableType?.let { return it }
            return state.resolveWearableType(item)
        }
    }

    fun isWearableItem(item: InventoryItem, state: InventoryState = session._inventory.value): Boolean = legacyBakeTransferHandler.isWearableItem(item, state)
    fun isBodyPartItem(item: InventoryItem, state: InventoryState = session._inventory.value): Boolean = legacyBakeTransferHandler.isBodyPartItem(item, state)
    fun requestAgentWearables() = legacyBakeTransferHandler.requestAgentWearables()
    fun sendAgentSetAppearance(visualParams: ByteArray? = null) = legacyBakeTransferHandler.sendAgentSetAppearance(visualParams)
    fun clearAppearanceSyncStatus() = legacyBakeTransferHandler.clearAppearanceSyncStatus()
    fun launchAppearanceSave(
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        block: suspend () -> Unit,
    ): Job = legacyBakeTransferHandler.launchAppearanceSave(context, block)
    suspend fun <T> runSessionAppearanceSave(
        block: suspend (markTerminalState: () -> Unit) -> T,
    ): T = legacyBakeTransferHandler.runSessionAppearanceSave(block)
    fun publishActiveCapabilities(
        profile: GridCapabilityProfile,
        inlineFeatures: Map<String, Any?>?,
    ) = legacyBakeTransferHandler.publishActiveCapabilities(profile, inlineFeatures)
    suspend fun awaitSettledCapabilities(required: List<String>): Map<String, String> = legacyBakeTransferHandler.awaitSettledCapabilities(required)
    fun syncAppearanceToGrid(forcedRebakeIndices: Set<Int> = emptySet()) = legacyBakeTransferHandler.syncAppearanceToGrid(forcedRebakeIndices)
    fun launchTrackedLegacyBakeContext(
        forcedRebakeIndices: Set<Int>,
        visualParamsOverride: ByteArray? = null,
        parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
        bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
        successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
        persistedAfterUpload: Boolean = false,
    ): LegacyBakeTracker.ActiveBakeContext = legacyBakeTransferHandler.launchTrackedLegacyBakeContext(forcedRebakeIndices, visualParamsOverride, parsedWearablesSeed, bakingStage, successOutcome, persistedAfterUpload)
    fun launchTrackedLegacyBake(
        forcedRebakeIndices: Set<Int>,
        visualParamsOverride: ByteArray? = null,
        parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
        bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
        successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
        persistedAfterUpload: Boolean = false,
    ): Job = legacyBakeTransferHandler.launchTrackedLegacyBake(forcedRebakeIndices, visualParamsOverride, parsedWearablesSeed, bakingStage, successOutcome, persistedAfterUpload)
    fun scheduleLegacyBake(isRebake: Boolean, forcedRebakeIndices: Set<Int>) = legacyBakeTransferHandler.scheduleLegacyBake(isRebake, forcedRebakeIndices)
    suspend fun fetchWearableAssetInternal(
        assetId: UUID,
        wearableType: WearableType,
        viewerAssetCap: String?,
        httpTimeoutMs: Int,
        fetchSemaphore: Semaphore? = null,
        cacheWriteScope: CoroutineScope? = null,
    ): WearableAssetFetchOutcome = legacyBakeTransferHandler.fetchWearableAssetInternal(assetId, wearableType, viewerAssetCap, httpTimeoutMs, fetchSemaphore, cacheWriteScope)
    suspend fun fetchWearableAsset(
        worn: WornWearable,
        viewerAssetCap: String?,
        fetchSemaphore: Semaphore,
        cacheWriteScope: CoroutineScope,
    ): LLWearable? = legacyBakeTransferHandler.fetchWearableAsset(worn, viewerAssetCap, fetchSemaphore, cacheWriteScope)
    suspend fun fetchAssetBytesViaUdp(assetId: UUID, assetType: Int): ByteArray? = legacyBakeTransferHandler.fetchAssetBytesViaUdp(assetId, assetType)
    suspend fun fetchRawTextureBytesViaUdp(textureId: UUID): ByteArray? = legacyBakeTransferHandler.fetchRawTextureBytesViaUdp(textureId)
    fun onTransferInfo(m: Incoming.TransferInfo) = legacyBakeTransferHandler.onTransferInfo(m)
    fun onTransferPacket(m: Incoming.TransferPacket) = legacyBakeTransferHandler.onTransferPacket(m)
    fun onTransferAbort(m: Incoming.TransferAbort) = legacyBakeTransferHandler.onTransferAbort(m)
    fun onImageData(m: Incoming.ImageData) = legacyBakeTransferHandler.onImageData(m)
    fun onImagePacket(m: Incoming.ImagePacket) = legacyBakeTransferHandler.onImagePacket(m)
    fun onImageNotInDatabase(m: Incoming.ImageNotInDatabase) = legacyBakeTransferHandler.onImageNotInDatabase(m)
    fun cancelAllUdpDownloads() = legacyBakeTransferHandler.cancelAllUdpDownloads()
    fun parseReadableTextAssetId(raw: Any?): UUID? = legacyBakeTransferHandler.parseReadableTextAssetId(raw)
    fun parseNonNilLlsdUuid(raw: Any?): UUID? = legacyBakeTransferHandler.parseNonNilLlsdUuid(raw)
    suspend fun uploadLegacyBakedTexture(
        j2kBytes: ByteArray,
        uploadSemaphore: Semaphore,
    ): UUID? = legacyBakeTransferHandler.uploadLegacyBakedTexture(j2kBytes, uploadSemaphore)
    fun handleRebakeAvatarTextures(requestedTextureId: UUID) = legacyBakeTransferHandler.handleRebakeAvatarTextures(requestedTextureId)
    fun sendWornWearablesLocked(wearablesMap: Map<WearableType, List<WornWearable>>): Boolean = singleItemWearHandler.sendWornWearablesLocked(wearablesMap)
    fun resolveAttachmentPointId(itemId: UUID): Int? = singleItemWearHandler.resolveAttachmentPointId(itemId)
    fun classifyAttachmentSlot(
        itemId: UUID,
        targetId: UUID = itemId,
    ): AttachmentSlotKind = singleItemWearHandler.classifyAttachmentSlot(itemId, targetId)
    fun parseCategoryVersionUuids(raw: Map<String, Int>): Map<UUID, Int> = singleItemWearHandler.parseCategoryVersionUuids(raw)
    fun applyCategoryVersions(versions: Map<UUID, Int>) = singleItemWearHandler.applyCategoryVersions(versions)
    fun needsLinkTargetFetch(item: InventoryItem, inv: InventoryState = session._inventory.value): Boolean = singleItemWearHandler.needsLinkTargetFetch(item, inv)
    fun wearItemResult(item: InventoryItem, replace: Boolean = false): OutfitActionResult = singleItemWearHandler.wearItemResult(item, replace)
    fun wearItemResultInternal(item: InventoryItem, replace: Boolean = false): OutfitActionResult = singleItemWearHandler.wearItemResultInternal(item, replace)
    fun copyLibraryItemToPersonalInventoryAndThen(
        resolved: InventoryItem,
        inv: InventoryState,
        actionVerb: String,
        onCopied: (InventoryItem) -> OutfitActionResult,
    ): OutfitActionResult = singleItemWearHandler.copyLibraryItemToPersonalInventoryAndThen(resolved, inv, actionVerb, onCopied)
    fun takeOffWearableResult(wearableType: WearableType): OutfitActionResult = singleItemWearHandler.takeOffWearableResult(wearableType)
    fun takeOffWearableItemResult(itemId: UUID): OutfitActionResult = singleItemWearHandler.takeOffWearableItemResult(itemId)
    fun takeOffWearableItemResultInternal(itemId: UUID): OutfitActionResult = singleItemWearHandler.takeOffWearableItemResultInternal(itemId)
    fun moveWearableLayerResult(itemId: UUID, delta: Int): OutfitActionResult = singleItemWearHandler.moveWearableLayerResult(itemId, delta)
    fun buildStackableOrderBySlot(
        wearables: Map<WearableType, List<WornWearable>>,
        slots: Set<WearableType>? = null,
    ): Map<WearableType, List<UUID>> = singleItemWearHandler.buildStackableOrderBySlot(wearables, slots)
    fun enqueueGuardedWearableLayerOrderMutation(
        stackableOrderBySlot: Map<WearableType, List<UUID>> = emptyMap(),
        guardLayerOrder: Boolean = stackableOrderBySlot.isNotEmpty(),
        triggerSync: Boolean = true,
        mutateLocalState: () -> Unit = {},
        shouldEnqueueCofSync: () -> Boolean = { true },
        cofMutation: suspend () -> Boolean,
        resolveStackableOrderAfterMutation: (() -> Map<WearableType, List<UUID>>)? = null,
        onFinally: () -> Unit = {},
    ) = singleItemWearHandler.enqueueGuardedWearableLayerOrderMutation(
        stackableOrderBySlot,
        guardLayerOrder,
        triggerSync,
        mutateLocalState,
        shouldEnqueueCofSync,
        cofMutation,
        resolveStackableOrderAfterMutation,
        onFinally,
    )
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
    ): Boolean = singleItemWearHandler.runGuardedWearableLayerOrderMutation(
        stackableOrderBySlot,
        guardLayerOrder,
        triggerSync,
        timeoutMs,
        swallowCofErrors,
        mutateLocalState,
        shouldRunCofSync,
        onSkippedCofSync,
        cofMutation,
        resolveStackableOrderAfterMutation,
    )
    fun reconcileWornWearablesWithCofMap(
        wearables: Map<WearableType, List<WornWearable>>,
        inv: InventoryState,
    ): Map<WearableType, List<WornWearable>> = singleItemWearHandler.reconcileWornWearablesWithCofMap(wearables, inv)
    fun reconcileWornWearablesWithCof() = singleItemWearHandler.reconcileWornWearablesWithCof()
    fun releaseWearableLayerOrderMutation(token: Any) = singleItemWearHandler.releaseWearableLayerOrderMutation(token)
    fun takeOffOrDetachItemResult(item: InventoryItem): OutfitActionResult = singleItemWearHandler.takeOffOrDetachItemResult(item)
    fun takeOffOrDetachItemResultInternal(item: InventoryItem): OutfitActionResult = singleItemWearHandler.takeOffOrDetachItemResultInternal(item)
    suspend fun takeOffWearableItemAsync(itemId: UUID): Boolean = singleItemWearHandler.takeOffWearableItemAsync(itemId)
    fun removeAllClothesResult(): OutfitActionResult = singleItemWearHandler.removeAllClothesResult()
    suspend fun wearOutfitFolderResult(
        folderId: UUID,
        replace: Boolean = true,
        includeGestures: Boolean = true,
    ): OutfitActionResult = fullOutfitWearHandler.wearOutfitFolderResult(folderId, replace, includeGestures)
    suspend fun ensureOutfitAndCofLoaded(
        folderId: UUID,
        cofId: UUID?,
        invBefore: InventoryState,
    ): OutfitActionResult.Failed? = fullOutfitWearHandler.ensureOutfitAndCofLoaded(folderId, cofId, invBefore)
    fun containsLibraryItems(
        inv: InventoryState,
        wearableEntries: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem> = emptyList(),
    ): Boolean = fullOutfitWearHandler.containsLibraryItems(inv, wearableEntries, attachmentItems, gestureItems)
    fun hasResolvedLibraryOutfitItems(folderId: UUID, inv: InventoryState): Boolean = fullOutfitWearHandler.hasResolvedLibraryOutfitItems(folderId, inv)
    suspend fun materializeLibraryOutfitItems(
        sourceName: String,
        fixedDestinationFolderId: UUID?,
        wearableEntries: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem> = emptyList(),
        keepNonLibraryItem: (InventoryItem) -> InventoryItem = { it },
    ): MaterializedLibraryOutfit = fullOutfitWearHandler.materializeLibraryOutfitItems(sourceName, fixedDestinationFolderId, wearableEntries, attachmentItems, gestureItems, keepNonLibraryItem)
    fun planWearOutfitItems(
        inv: InventoryState,
        wearableItems: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem>,
        replace: Boolean,
        sortWearablesByDescription: Boolean = true,
    ): WearOutfitPlan = fullOutfitWearHandler.planWearOutfitItems(inv, wearableItems, attachmentItems, gestureItems, replace, sortWearablesByDescription)
    fun rebakeAvatarTextures() = fullOutfitWearHandler.rebakeAvatarTextures()
    suspend fun saveCurrentOutfitResult(outfitName: String): SaveOutfitResult = fullOutfitWearHandler.saveCurrentOutfitResult(outfitName)
    suspend fun saveCurrentOutfitAs(outfitName: String): UUID? = fullOutfitWearHandler.saveCurrentOutfitAs(outfitName)
    suspend fun updateCurrentOutfitInPlace(targetFolderId: UUID): OutfitActionResult = fullOutfitWearHandler.updateCurrentOutfitInPlace(targetFolderId)
}
