package app.linkpoint.core

import app.linkpoint.core.ViewerSession.AppearanceSlotInvalidation
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.appearance.ExplicitBakeOutcome
import app.linkpoint.core.appearance.ExplicitLegacyBakeResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

internal fun ViewerSession.activeAvatarHoverZ(
    appearance: app.linkpoint.core.scene.AvatarAppearanceState? = scene.avatarAppearance(selfId),
): Float = run {
    clampAvatarHoverZ(localHoverHeightOverride ?: appearance?.hoverHeight?.z ?: 0f)
}

internal fun ViewerSession.selfAvatarBoundingSize(visualParams: ByteArray? = null): app.linkpoint.core.scene.Vec3 = run {
    resolveAvatarBoundingSize(visualParams) { selfId?.let { scene.findByFullId(it) }?.scale }
}

private fun ViewerSession.updateAppearanceDirtyStateLocked(next: AppearanceDirtyState) {
    appearanceDirtyState = next
    _dirtyAppearanceLayers.value = next.layers
    _dirtyAppearanceSlots.value = next.slots
    _appearanceEditingDirty.value = next.layers.isNotEmpty() || next.allSlotsLegacy
}

/** Synchronize the active dirty wearable layers from the Appearance Editor draft controller. */
internal fun ViewerSession.setDirtyAppearanceLayersImpl(layers: Set<Pair<WearableType, UUID?>>) {
    synchronized(appearanceDirtyLock) {
        updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = layers.toSet(), allSlotsLegacy = false))
    }
}

/**
 * Compatibility bridge for callers that do not specify wearable slots.
 * Setting `dirty = true` guards all incoming visual params until cleared or a wearable save succeeds;
 * setting `dirty = false` clears all dirty wearable slots.
 */
internal fun ViewerSession.setAppearanceEditingDirtyImpl(dirty: Boolean) {
    synchronized(appearanceDirtyLock) {
        if (dirty) {
            updateAppearanceDirtyStateLocked(appearanceDirtyState.copy(allSlotsLegacy = true))
        } else {
            updateAppearanceDirtyStateLocked(AppearanceDirtyState())
        }
    }
}

private fun ViewerSession.shouldClearDirtyLayer(
    entry: Pair<WearableType, UUID?>,
    slots: Set<WearableType>,
    itemIds: Set<UUID>,
): Boolean {
    val (slot, itemId) = entry
    if (slot !in slots) return false
    if (itemIds.isEmpty() || !slot.allowsMultipleLayers) return true
    return itemId == null || itemId in itemIds
}

private fun ViewerSession.clearDirtyAppearanceSlot(
    slot: WearableType,
    itemIds: Set<UUID> = emptySet(),
) {
    val slots = setOf(slot)
    val normalizedItemIds = itemIds.toSet()
    synchronized(appearanceDirtyLock) {
        val nextLayers = appearanceDirtyState.layers.filterNotTo(LinkedHashSet()) { entry ->
            shouldClearDirtyLayer(entry, slots, normalizedItemIds)
        }
        updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = nextLayers, allSlotsLegacy = false))
    }
}

internal fun ViewerSession.clearDirtyAppearanceSlots(
    slots: Set<WearableType>,
    itemIds: Set<UUID> = emptySet(),
) {
    if (slots.isEmpty()) return
    val normalizedSlots = slots.toSet()
    val normalizedItemIds = itemIds.toSet()
    synchronized(appearanceDirtyLock) {
        val nextLayers = appearanceDirtyState.layers.filterNotTo(LinkedHashSet()) { entry ->
            shouldClearDirtyLayer(entry, normalizedSlots, normalizedItemIds)
        }
        updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = nextLayers, allSlotsLegacy = false))
    }
    val _ = _appearanceDraftSlotInvalidations.tryEmit(
        AppearanceSlotInvalidation(
            slots = normalizedSlots,
            itemIds = normalizedItemIds,
        ),
    )
}

internal fun ViewerSession.resetAppearanceEditingDirty() {
    synchronized(appearanceDirtyLock) {
        updateAppearanceDirtyStateLocked(AppearanceDirtyState())
    }
    _appearanceDraftResetRevision.update { it + 1L }
}

/**
 * Atomically commit a local wearable mutation under [WornWearablesStore]'s lock and apply
 * [invalidationPolicy] immediately after the lock is released whenever the mutation commits.
 */
internal fun <T> ViewerSession.commitWearableMutation(
    invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
    transform: (
        current: Map<WearableType, List<WornWearable>>,
        syncedFromServer: Boolean,
    ) -> WornWearablesStore.MutationDecision<T>,
): T = wornWearablesStore.commitMutation(
    invalidationPolicy = invalidationPolicy,
    transmit = ::sendWornWearablesLocked,
    onResetAllDirty = ::resetAppearanceEditingDirty,
    onClearDirtySlots = ::clearDirtyAppearanceSlots,
    transform = transform,
)

/**
 * Unconditionally transform and transmit the latest committed wearable snapshot via
 * [commitWearableMutation], applying [invalidationPolicy] after releasing the wearable store lock.
 */
internal fun ViewerSession.commitWearableUpdateAndTransmit(
    invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
    transform: (current: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>,
): Map<WearableType, List<WornWearable>> = run {
    commitWearableMutation(
        invalidationPolicy = invalidationPolicy,
    ) { current, _ ->
        val next = transform(current)
        if (WornWearablesStore.countWornWearables(next) > WearableType.MAX_WORN_WEARABLES) {
            WornWearablesStore.MutationDecision(nextWearables = current, result = current, commit = false, transmit = false)
        } else {
            WornWearablesStore.MutationDecision(nextWearables = next, result = next, commit = true, transmit = true)
        }
    }
}

private fun ViewerSession.resolveWornWearable(wearableType: WearableType, itemId: UUID? = null): WornWearable? {
    val layers = wornWearables.value[wearableType].orEmpty()
    return if (itemId != null) {
        layers.firstOrNull { it.itemId == itemId }
    } else {
        layers.lastOrNull()
    }
}

internal fun ViewerSession.findLoadedWornItem(
    wearableType: WearableType,
    itemId: UUID? = null,
    state: InventoryState = _inventory.value,
): InventoryItem? {
    val worn = resolveWornWearable(wearableType, itemId) ?: return null
    if (worn.itemId == Messages.NULL_UUID) return null
    val found = state.findItem(worn.itemId) ?: return null
    val resolved = state.resolveItem(found)
    return resolved.takeUnless { it.assetType == AT_LINK }
}

internal suspend fun ViewerSession.resolveAuthoritativeInventoryItem(itemId: UUID): InventoryItem? {
    if (itemId == Messages.NULL_UUID) return null
    var inv = _inventory.value
    var raw = inv.findItem(itemId)
    if (raw == null) {
        if (_state.value == ConnectionState.CONNECTED && circuit != null && hasItemFetchCapability()) {
            val _ = fetchInventoryItems(listOf(itemId))
            inv = _inventory.value
            raw = inv.findItem(itemId)
        }
        if (raw == null) return null
    }
    if (raw.assetType == AT_LINK) {
        if (_state.value == ConnectionState.CONNECTED && circuit != null) {
            ensureLinkTargetsLoaded(listOf(raw))
            inv = _inventory.value
        }
    }
    val resolved = inv.resolveItem(raw)
    return resolved.takeUnless { it.assetType == AT_LINK }
}

private suspend fun ViewerSession.resolveAuthoritativeWornItem(
    wearableType: WearableType,
    itemId: UUID? = null,
): InventoryItem? {
    val worn = resolveWornWearable(wearableType, itemId)
    if (worn != null && worn.itemId != Messages.NULL_UUID) {
        return resolveAuthoritativeInventoryItem(worn.itemId)
    }
    if (itemId == null && wearableType == WearableType.SHAPE) {
        val cofId = currentOutfitFolderId() ?: return null
        val cofItems = _inventory.value.items[cofId].orEmpty()
        for (entry in cofItems) {
            if (resolveWearableSlot(entry, _inventory.value) == WearableType.SHAPE) {
                return resolveAuthoritativeInventoryItem(entry.id)
            }
        }
    }
    return null
}

/** Resolve the currently worn Shape wearable's [InventoryItem], if present in loaded inventory. */
internal fun ViewerSession.wornShapeInventoryItemImpl(state: InventoryState = _inventory.value): InventoryItem? {
    val worn = wornWearables.value[WearableType.SHAPE]?.firstOrNull()
    if (worn != null && worn.itemId != Messages.NULL_UUID) {
        val found = state.findItem(worn.itemId) ?: return null
        val resolved = state.resolveItem(found)
        return resolved.takeUnless { it.assetType == AT_LINK }
    }
    val cofId = currentOutfitFolderId() ?: return null
    val cofItems = state.items[cofId].orEmpty()
    for (entry in cofItems) {
        if (resolveWearableSlot(entry, state) == WearableType.SHAPE) {
            val resolved = state.resolveItem(entry)
            if (resolved.assetType != AT_LINK) return resolved
        }
    }
    return null
}

/** True when the currently worn Shape item can be modified in-place (`PERM_MODIFY` set). */
internal fun ViewerSession.canModifyWornShapeImpl(state: InventoryState = _inventory.value): Boolean {
    val item = wornShapeInventoryItem(state) ?: return false
    return item.canModify
}

private fun ViewerSession.newCopyWearablePermissions(
    nextOwnerMask: Long = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
    groupMask: Long = 0L,
    everyoneMask: Long = 0L,
): WearablePermissions = run {
    WearablePermissions.forNewOwnedCopy(
        ownerId = agentId,
        nextOwnerMask = nextOwnerMask,
        groupMask = groupMask,
        everyoneMask = everyoneMask,
    )
}

internal fun ViewerSession.resolveWearableTargetFolderId(
    isBodyPart: Boolean,
    targetFolderId: UUID? = null,
): UUID {
    targetFolderId?.takeUnless { it == Messages.NULL_UUID }?.let { return it }
    val inv = _inventory.value
    val defaultFolder = if (isBodyPart) {
        bodyPartsFolderId()
    } else {
        inv.personalSystemFolderId(5)
    }
    return defaultFolder
        ?: inv.rootId
        ?: throw java.io.IOException(
            "${if (isBodyPart) "Body Parts" else "Clothing"} inventory folder is not available yet.",
        )
}

private suspend fun ViewerSession.createWearableInventoryItemViaUdp(
    targetFolder: UUID,
    isBodyPart: Boolean,
    wearableTypeCode: Int,
    name: String,
    description: String,
    nextOwnerMask: Long = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
    groupMask: Long? = null,
    everyoneMask: Long? = null,
): InventoryItem {
    val c = circuit ?: throw java.io.IOException("Not connected to simulator.")
    if (_capabilities.value.isEmpty()) {
        awaitCapabilitiesIfPending()
    }
    val assetType = if (isBodyPart) 13 else 5
    val cleanName = name.trim().take(63)
    val cleanDesc = description.trim().take(127)
    val outcome = createInventoryItemViaUdpWithDiagnostics(
        circuit = c,
        folderId = targetFolder,
        assetType = assetType,
        invType = 18,
        wearableType = wearableTypeCode,
        name = cleanName,
        description = cleanDesc,
        nextOwnerMask = nextOwnerMask and 0xFFFFFFFFL,
        groupMask = groupMask?.and(0xFFFFFFFFL),
        everyoneMask = everyoneMask?.and(0xFFFFFFFFL),
        recordSyntheticItemId = false,
        rejectNullItemId = true,
    )
    return outcome.item ?: throw java.io.IOException(
        "Timed out waiting for simulator to create wearable \"$cleanName\" (${outcome.formatTimeoutContext()}). Please try again.",
        outcome.sanitizedFolderFetchCause(),
    )
}

internal suspend fun ViewerSession.cacheWearableAssetBytes(
    wearableType: WearableType?,
    assetId: UUID,
    payload: ByteArray,
    expectedDirGeneration: Long? = null,
) {
    withContext(Dispatchers.IO) {
        if (wearableType != null) {
            assetDiskCache?.put(
                wearableAssetCacheKey(wearableType, assetId),
                payload,
                expectedDirGeneration = expectedDirGeneration,
            )
        }
        if (wearableType == WearableType.SHAPE) {
            assetDiskCache?.put("wearable_$assetId", payload, expectedDirGeneration = expectedDirGeneration)
        }
    }
}

private suspend fun ViewerSession.persistWearableInPlaceViaUdp(
    wearableType: WearableType,
    item: InventoryItem,
    payload: ByteArray,
): Pair<InventoryItem, UUID> {
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val (newAssetId, _) = uploadWearableAsset(item, payload)
    cacheWearableAssetBytes(wearableType, newAssetId, payload, expectedDirGeneration = expectedDirGen)
    val savedItem = item.copy(assetId = newAssetId).withRecomputedCrc32()
    updateInventoryState { st, _ ->
        st.copy(
            items = st.items.mapValues { (_, list) ->
                list.map { cur ->
                    if (cur.id == savedItem.id) cur.copy(assetId = newAssetId).withRecomputedCrc32() else cur
                }
            },
        )
    }
    return savedItem to newAssetId
}

internal suspend fun ViewerSession.persistWearableCopyViaUdp(
    wearableType: WearableType?,
    wearableTypeCode: Int,
    isBodyPart: Boolean,
    wearable: LLWearable,
    name: String,
    description: String,
    targetFolderId: UUID? = null,
    nextOwnerMask: Long? = null,
    groupMask: Long? = null,
    everyoneMask: Long? = null,
): Triple<InventoryItem, UUID, LLWearable> {
    val cleanName = name.trim().take(63)
    val cleanDesc = description.trim().take(127)
    val targetFolder = resolveWearableTargetFolderId(isBodyPart = isBodyPart, targetFolderId = targetFolderId)
    val wearableDefaults = defaultCreationPermissions().wearables
    val resolvedNextOwnerMask = nextOwnerMask ?: wearableDefaults.nextOwnerMask
    val resolvedGroupMask = groupMask ?: wearableDefaults.groupMask
    val resolvedEveryoneMask = everyoneMask ?: wearableDefaults.everyoneMask
    val prepared = wearable.copy(
        version = LLWearable.FORMAT_VERSION,
        name = cleanName,
        description = cleanDesc,
        permissions = newCopyWearablePermissions(
            nextOwnerMask = resolvedNextOwnerMask,
            groupMask = resolvedGroupMask,
            everyoneMask = resolvedEveryoneMask,
        ),
        saleInfo = WearableSaleInfo(),
        typeCode = wearableTypeCode,
    )
    val payload = prepared.serializeBytes()
    val createdItem = createWearableInventoryItemViaUdp(
        targetFolder = targetFolder,
        isBodyPart = isBodyPart,
        wearableTypeCode = wearableTypeCode,
        name = cleanName,
        description = cleanDesc,
        nextOwnerMask = resolvedNextOwnerMask,
        groupMask = resolvedGroupMask,
        everyoneMask = resolvedEveryoneMask,
    )
    val itemToBind = createdItem.copy(
        parentId = createdItem.parentId.takeUnless { it == Messages.NULL_UUID } ?: targetFolder,
        name = cleanName,
        description = cleanDesc,
        assetType = if (isBodyPart) 13 else 5,
        invType = 18,
        flags = if (createdItem.flags != 0) createdItem.flags else wearableTypeCode,
        nextOwnerMask = resolvedNextOwnerMask and 0xFFFFFFFFL,
        groupMask = resolvedGroupMask and 0xFFFFFFFFL,
        everyoneMask = resolvedEveryoneMask and 0xFFFFFFFFL,
    )
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val (confirmedAssetId, _) = uploadWearableAsset(itemToBind, payload)
    cacheWearableAssetBytes(wearableType, confirmedAssetId, payload, expectedDirGeneration = expectedDirGen)
    val savedItem = itemToBind.copy(assetId = confirmedAssetId).withRecomputedCrc32()
    updateInventoryState { st, index ->
        val parentId = savedItem.parentId
        val existing = st.items[parentId].orEmpty().filterNot { it.id == savedItem.id }
        index[savedItem.id] = parentId
        st.copy(items = st.items + (parentId to (existing + savedItem)))
    }
    return Triple(savedItem, confirmedAssetId, prepared)
}

private sealed interface ShapeCommitOutcome {
    data class Equipped(
        val persistedVisualParams: ByteArray?,
    ) : ShapeCommitOutcome

    data object SavedUnworn : ShapeCommitOutcome

    data class BlockedByRlva(
        val message: String,
        val noticeReason: SessionNoticeReason,
    ) : ShapeCommitOutcome
}

private sealed interface InPlaceWearableCommitOutcome {
    data class Equipped(
        val updatedWorn: WornWearable,
        val effectiveVisualParams: ByteArray?,
    ) : InPlaceWearableCommitOutcome

    data class SavedUnworn(
        val displayName: String,
    ) : InPlaceWearableCommitOutcome
}

private sealed interface CopyWearableCommitOutcome {
    data class Equipped(
        val effectiveVisualParams: ByteArray?,
    ) : CopyWearableCommitOutcome

    data class BlockedByRlva(
        val reason: String,
        val noticeReason: SessionNoticeReason,
    ) : CopyWearableCommitOutcome

    data class TargetLayerDrifted(
        val reason: String,
    ) : CopyWearableCommitOutcome

    data class MaxWearablesExceeded(
        val reason: String,
    ) : CopyWearableCommitOutcome
}

private fun ViewerSession.liveSingleLayerReplacedItemIds(
    wearableType: WearableType,
    excludeItemId: UUID,
    inv: InventoryState = _inventory.value,
): Set<UUID> = buildSet {
    wornWearables.value[wearableType].orEmpty().forEach { worn ->
        if (worn.itemId != Messages.NULL_UUID && worn.itemId != excludeItemId) {
            add(worn.itemId)
        }
    }
    val cofId = inv.currentOutfitFolderId()
    if (cofId != null) {
        for (entry in inv.items[cofId].orEmpty()) {
            if (resolveWearableSlot(entry, inv) == wearableType) {
                val targetId = inv.linkTargetId(entry)
                if (targetId != Messages.NULL_UUID && targetId != excludeItemId) {
                    add(targetId)
                }
            }
        }
    }
}

internal suspend fun ViewerSession.syncWearableCofLinks(
    newItem: InventoryItem,
    replacedIds: Set<UUID>,
    wearableOrderDescriptions: Map<UUID, String> = emptyMap(),
    slotOrderToNormalize: Pair<WearableType, List<UUID>>? = null,
) {
    val stackableOrderBySlot = slotOrderToNormalize
        ?.takeIf { (slot, targetIds) -> slot.allowsMultipleLayers && targetIds.isNotEmpty() }
        ?.let { (slot, targetIds) -> mapOf(slot to targetIds) }
        .orEmpty()
    val cofSynced = runGuardedWearableLayerOrderMutation(
        stackableOrderBySlot = stackableOrderBySlot,
        triggerSync = false,
        cofMutation = {
            cofCoordinator.syncAddItems(
                itemsToLink = listOf(newItem),
                replacedItemIds = replacedIds,
                wearableOrderDescriptions = wearableOrderDescriptions,
            )
        },
    )
    if (!cofSynced) {
        throw java.io.IOException(
            "Failed to update Current Outfit Folder links for \"${newItem.name}\". Please try again.",
        )
    }
}

/**
 * Persist edited [visualParams] to the grid and report live status via [appearanceSyncState]:
 * - Loads the existing Shape asset from [assetDiskCache] (or `ViewerAsset`), aborting with a
 *   retryable [AppearanceSyncState.Failed] state if an existing asset cannot be fetched or parsed.
 * - Serializes a valid `LLWearable` v22 Shape asset, uploads it over UDP `AssetUploadRequest`
 *   (+ outbound Xfer for >1000-byte payloads) and awaits simulator confirmation of
 *   `UpdateInventoryItem` (creating the new wearable via UDP `CreateInventoryItem` when
 *   [saveAsNew] is true).
 * - On SSA grids (`UpdateAvatarAppearance` advertised): awaits `requestServerSideBake()` after
 *   `UpdateInventoryItem` confirmation and COF link sync before emitting [AppearanceSyncState.Succeeded].
 * - On non-SSA grids: persists the wearable asset and COF links first, then sends `AgentSetAppearance`.
 * - Never overwrites a worn Shape that lacks modify permission (`PERM_MODIFY`) or is restricted
 *   by RLVa. Never throws when disconnected or when network/simulator operations fail; updates
 *   [appearanceSyncState] to [AppearanceSyncState.Failed] instead.
 */
internal suspend fun ViewerSession.saveAndSyncShapeImpl(
    visualParams: ByteArray,
    saveAsNew: Boolean = false,
    newShapeName: String? = null,
): Boolean = run {
    runSessionAppearanceSave { markTerminalState ->
        if (_state.value != ConnectionState.CONNECTED || circuit == null) {
            appearanceBakeCoordinator.cancelPendingBackgroundBake()
            markTerminalState()
            _appearanceSyncState.value = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.NotConnected,
                retryable = true,
            )
            return@runSessionAppearanceSave false
        }

        if (checkRlvaShapePermission() != null) {
            appearanceBakeCoordinator.cancelPendingBackgroundBake()
            markTerminalState()
            _appearanceSyncState.value = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.RlvaShapeRestricted,
                retryable = false,
            )
            return@runSessionAppearanceSave false
        }

        val saveAsNewTargetFolder = if (saveAsNew) {
            bodyPartsFolderId() ?: _inventory.value.rootId
        } else {
            null
        }
        if (saveAsNew && saveAsNewTargetFolder != null) {
            checkRlvaNewShapePermission(saveAsNewTargetFolder)?.let { (msg, reason) ->
                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = reason))
                appearanceBakeCoordinator.cancelPendingBackgroundBake()
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.RlvaShapeRestricted,
                    retryable = false,
                )
                return@runSessionAppearanceSave false
            }
        }

        val myId = selfId
        if (myId != null) {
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

        var persisted = false
        try {
            val wornShape = wornWearables.value[WearableType.SHAPE]?.firstOrNull()
            val shapeItem = if (saveAsNew) {
                wornShapeInventoryItem(_inventory.value)
            } else {
                resolveAuthoritativeWornItem(WearableType.SHAPE)
            }
            if (!saveAsNew && shapeItem == null) {
                appearanceBakeCoordinator.cancelPendingBackgroundBake()
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.WornShapeMetadataUnavailable,
                    requiresSaveAsNew = true,
                    retryable = true,
                )
                return@runSessionAppearanceSave false
            }
            if (!saveAsNew && shapeItem != null && !shapeItem.canModify) {
                appearanceBakeCoordinator.cancelPendingBackgroundBake()
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.WornShapeNoModify,
                    requiresSaveAsNew = true,
                    retryable = false,
                )
                return@runSessionAppearanceSave false
            }

            val existingAssetId = wornShape?.assetId?.takeUnless { it == Messages.NULL_UUID }
                ?: shapeItem?.assetId?.takeUnless { it == Messages.NULL_UUID }
                ?: Messages.NULL_UUID
            val existingAsset = if (existingAssetId != Messages.NULL_UUID) {
                fetchWearableAsset(existingAssetId, WearableType.SHAPE)
            } else {
                null
            }
            if (!saveAsNew && existingAsset != null && !existingAsset.permissions.isModifiable) {
                appearanceBakeCoordinator.cancelPendingBackgroundBake()
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.WornShapeNoModify,
                    requiresSaveAsNew = true,
                    retryable = false,
                )
                return@runSessionAppearanceSave false
            }
            val baseName = shapeItem?.name?.takeIf { it.isNotBlank() }
                ?: wornShape?.name?.takeIf { it.isNotBlank() }
                ?: existingAsset?.name?.takeIf { it.isNotBlank() }
                ?: "My Shape"
            val shouldUpdateInPlace = !saveAsNew && shapeItem != null
            val targetName = if (!shouldUpdateInPlace) {
                newShapeName?.trim()?.takeIf { it.isNotBlank() } ?: "$baseName (Edited)"
            } else {
                baseName
            }.take(63)

            val baseWearable = if (existingAsset != null) {
                if (shouldUpdateInPlace) {
                    existingAsset.copy(
                        name = targetName,
                        typeCode = WearableType.SHAPE.code,
                    )
                } else {
                    existingAsset.copy(
                        name = targetName,
                        description = "Edited in Linkpoint Body Shape Studio",
                        permissions = newCopyWearablePermissions(),
                        saleInfo = WearableSaleInfo(),
                        typeCode = WearableType.SHAPE.code,
                    )
                }
            } else {
                LLWearable(
                    version = LLWearable.FORMAT_VERSION,
                    name = targetName,
                    description = if (shouldUpdateInPlace) shapeItem.description.orEmpty() else "Edited in Linkpoint Body Shape Studio",
                    permissions = if (shouldUpdateInPlace) {
                        WearablePermissions(
                            baseMask = shapeItem.baseMask,
                            ownerMask = shapeItem.ownerMask,
                            groupMask = shapeItem.groupMask,
                            everyoneMask = shapeItem.everyoneMask,
                            nextOwnerMask = shapeItem.nextOwnerMask,
                            creatorId = shapeItem.creatorId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                            ownerId = shapeItem.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                            lastOwnerId = shapeItem.lastOwnerId,
                            groupId = shapeItem.groupId,
                        )
                    } else {
                        newCopyWearablePermissions()
                    },
                    saleInfo = WearableSaleInfo(),
                    typeCode = WearableType.SHAPE.code,
                )
            }
            val editedShape = baseWearable.withVisualParams(visualParams)

            appearanceBakeCoordinator.cancelPendingBackgroundBake()
            _appearanceSyncState.value = AppearanceSyncState.Uploading(
                if (!shouldUpdateInPlace) AppearanceUploadStage.SavingNewShape else AppearanceUploadStage.UploadingShape,
            )

            val savedAssetId: UUID
            val commitOutcome: ShapeCommitOutcome
            if (shouldUpdateInPlace) {
                val serializedShape = editedShape.serializeBytes()
                val (_, newAssetId) = persistWearableInPlaceViaUdp(
                    wearableType = WearableType.SHAPE,
                    item = shapeItem,
                    payload = serializedShape,
                )
                // Upload confirmed: any later failure (COF sync, transmit,
                // bake) is post-upload, so persisted must already be true.
                persisted = true
                savedAssetId = newAssetId
                commitOutcome = withOutfitMutationLock {
                    if (!isConnectedForOutfitAction()) {
                        throw java.io.IOException("Not connected to a grid.")
                    }
                    val stillWorn = commitWearableMutation(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                    ) { current, _ ->
                        val prevList = current[WearableType.SHAPE].orEmpty()
                        if (prevList.none { it.itemId == shapeItem.id }) {
                            WornWearablesStore.MutationDecision(current, false, commit = false, transmit = false)
                        } else {
                            val updatedWearables = LinkedHashMap(current)
                            updatedWearables[WearableType.SHAPE] = prevList.map { prev ->
                                if (prev.itemId == shapeItem.id) prev.copy(assetId = newAssetId) else prev
                            }
                            WornWearablesStore.MutationDecision(updatedWearables, true, commit = true, transmit = true)
                        }
                    }
                    if (!stillWorn) {
                        ShapeCommitOutcome.SavedUnworn
                    } else {
                        ShapeCommitOutcome.Equipped(commitSavedWearableVisualParams(editedShape))
                    }
                }
            } else {
                val (newItem, newAssetId, _) = persistWearableCopyViaUdp(
                    wearableType = WearableType.SHAPE,
                    wearableTypeCode = WearableType.SHAPE.code,
                    isBodyPart = true,
                    wearable = editedShape,
                    name = targetName,
                    description = "Edited in Linkpoint Body Shape Studio",
                    targetFolderId = saveAsNewTargetFolder,
                    nextOwnerMask = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
                )
                // Upload + create confirmed: any later failure (COF sync,
                // transmit, bake) is post-upload, so persisted must
                // already be true (Publish #663 core test).
                persisted = true
                savedAssetId = newAssetId
                commitOutcome = withOutfitMutationLock {
                    if (!isConnectedForOutfitAction()) {
                        throw java.io.IOException("Not connected to a grid.")
                    }
                    checkRlvaShapePermission()?.let { msg ->
                        return@withOutfitMutationLock ShapeCommitOutcome.BlockedByRlva(
                            message = msg,
                            noticeReason = SessionNoticeReason.RlvaShapeRestricted,
                        )
                    }
                    checkRlvaNewShapePermission(
                        targetFolderId = newItem.parentId,
                        incomingItemIds = listOf(newItem.id),
                    )?.let { (msg, reason) ->
                        return@withOutfitMutationLock ShapeCommitOutcome.BlockedByRlva(
                            message = msg,
                            noticeReason = reason,
                        )
                    }
                    val replacedIds = liveSingleLayerReplacedItemIds(
                        wearableType = WearableType.SHAPE,
                        excludeItemId = newItem.id,
                        inv = _inventory.value,
                    )
                    syncWearableCofLinks(newItem, replacedIds)
                    val _ = commitWearableUpdateAndTransmit(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                    ) { current ->
                        val updatedWearables = LinkedHashMap(current)
                        updatedWearables[WearableType.SHAPE] = listOf(
                            WornWearable(
                                wearableType = WearableType.SHAPE,
                                itemId = newItem.id,
                                assetId = newAssetId,
                                name = targetName,
                            ),
                        )
                        updatedWearables
                    }
                    ShapeCommitOutcome.Equipped(commitSavedWearableVisualParams(editedShape))
                }
            }
            persisted = true
            when (commitOutcome) {
                ShapeCommitOutcome.SavedUnworn -> {
                    markTerminalState()
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                    _appearanceSyncState.value = AppearanceSyncState.Succeeded(
                        AppearanceSyncSuccessReason.SavedWearable(WearableType.SHAPE, targetName),
                    )
                    system(SystemChatReason.SavedBodyShape(shapeName = targetName, isNewShape = false))
                    return@runSessionAppearanceSave true
                }

                is ShapeCommitOutcome.BlockedByRlva -> {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(commitOutcome.message, typedReason = commitOutcome.noticeReason),
                    )
                    appearanceBakeCoordinator.cancelPendingBackgroundBake()
                    markTerminalState()
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                    _appearanceSyncState.value = AppearanceSyncState.Failed(
                        failureReason = AppearanceSyncFailureReason.RlvaShapeRestricted,
                        retryable = false,
                        persisted = true,
                    )
                    return@runSessionAppearanceSave false
                }

                is ShapeCommitOutcome.Equipped -> {
                    if (circuit == null) throw java.io.IOException("Not connected to a grid.")
                    val ssaSuccessOutcome = if (!shouldUpdateInPlace) {
                        AppearanceSyncSuccessReason.SavedNewShapeBaked(targetName)
                    } else {
                        AppearanceSyncSuccessReason.SavedAndSyncedShape
                    }
                    val legacySuccessOutcome = if (!shouldUpdateInPlace) {
                        AppearanceSyncSuccessReason.SavedNewShapeSynced(targetName)
                    } else {
                        AppearanceSyncSuccessReason.SavedAndSyncedShape
                    }
                    val syncResult = syncWearableAppearanceToGrid(
                        visualParams = commitOutcome.persistedVisualParams,
                        successOutcome = ssaSuccessOutcome,
                        legacySuccessOutcome = legacySuccessOutcome,
                        ssaFailureReason = AppearanceSyncFailureReason.ShapeUploadedBakeFailed,
                        editedWearableType = WearableType.SHAPE,
                        parsedWearablesSeed = mapOf(savedAssetId to editedShape),
                    )
                    if (syncResult.outcome !is ExplicitBakeOutcome.Cancelled) {
                        markTerminalState()
                    }
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                    val syncState = syncResult.syncState
                    if (syncState is AppearanceSyncState.Succeeded) {
                        system(SystemChatReason.SavedBodyShape(shapeName = targetName, isNewShape = !shouldUpdateInPlace))
                        true
                    } else {
                        false
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            appearanceBakeCoordinator.cancelPendingBackgroundBake()
            markTerminalState()
            if (persisted) {
                clearDirtyAppearanceSlot(WearableType.SHAPE)
            }
            _appearanceSyncState.value = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.ShapeSyncFailed(
                    detail = e.message?.takeIf { it.isNotBlank() },
                ),
                retryable = true,
                persisted = persisted,
            )
            false
        }
    }
}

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

private data class ExplicitSyncResult(
    val outcome: ExplicitBakeOutcome,
    val syncState: AppearanceSyncState,
)

/**
 * Trigger grid appearance sync (SSA rebake or legacy `AgentSetAppearance`) through
 * [AppearanceBakeCoordinator.requestExplicitBakeAndAwait] after a wearable or shape has
 * already been uploaded, updating [appearanceSyncState] without re-uploading a Shape asset.
 */
private suspend fun ViewerSession.syncWearableAppearanceToGrid(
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
private fun ViewerSession.checkRlvaShapePermission(): String? {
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
private fun ViewerSession.checkRlvaNewShapePermission(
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
private fun ViewerSession.commitSavedWearableVisualParams(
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
 * Save edited [visualParams] as a brand-new `AT_BODYPART` (`WearableType.SHAPE`) item in the
 * Body Parts folder via UDP `CreateInventoryItem`, upload its `LLWearable` v22 payload and
 * await `UpdateInventoryItem` confirmation, replace its Current Outfit Folder link via
 * `syncCofAddItems`, equip it via `AgentIsNowWearing`, and sync appearance to the grid.
 */
internal suspend fun ViewerSession.saveWornShapeAsImpl(
    name: String,
    visualParams: ByteArray,
    description: String = "",
): ShapeSaveResult = run {
    runSessionAppearanceSave { markTerminalState ->
        requireConnected()
        checkRlvaShapePermission()?.let { msg ->
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaShapeRestricted))
            return@runSessionAppearanceSave ShapeSaveResult.BlockedByRlva(msg)
        }
        val cleanName = name.trim().ifBlank { "Custom Shape" }.take(63)
        val cleanDesc = description.trim().take(127)
        val targetFolder = bodyPartsFolderId()
            ?: _inventory.value.rootId
            ?: return@runSessionAppearanceSave ShapeSaveResult.Error("Body Parts inventory folder is not available yet.")
        checkRlvaNewShapePermission(targetFolder)?.let { (msg, reason) ->
            val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = reason))
            return@runSessionAppearanceSave ShapeSaveResult.BlockedByRlva(msg)
        }

        var persisted = false
        try {
            val wornShape = wornWearables.value[WearableType.SHAPE]?.lastOrNull()
            val existingAssetId = wornShape?.assetId?.takeUnless { it == Messages.NULL_UUID }
                ?: wornShapeItem()?.assetId?.takeUnless { it == Messages.NULL_UUID }
                ?: Messages.NULL_UUID
            val existingAsset = if (existingAssetId != Messages.NULL_UUID) {
                fetchWearableAsset(existingAssetId, WearableType.SHAPE)
            } else {
                null
            }
            val baseAsset = LLWearable(
                name = cleanName,
                description = cleanDesc,
                permissions = newCopyWearablePermissions(),
                saleInfo = WearableSaleInfo(),
                typeCode = WearableType.SHAPE.code,
                parameters = existingAsset?.parameters.orEmpty(),
                textures = existingAsset?.textures.orEmpty(),
            )
            val updatedAsset = baseAsset.withVisualParams(visualParams)
            _appearanceSyncState.value = AppearanceSyncState.Uploading(
                AppearanceUploadStage.SavingNewShape,
            )
            val (savedItem, newAssetId, _) = persistWearableCopyViaUdp(
                wearableType = WearableType.SHAPE,
                wearableTypeCode = WearableType.SHAPE.code,
                isBodyPart = true,
                wearable = updatedAsset,
                name = cleanName,
                description = cleanDesc,
                targetFolderId = targetFolder,
                nextOwnerMask = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
            )
            persisted = true

            val commitOutcome = withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) {
                    throw java.io.IOException("Not connected to a grid.")
                }
                checkRlvaShapePermission()?.let { msg ->
                    return@withOutfitMutationLock ShapeCommitOutcome.BlockedByRlva(
                        message = msg,
                        noticeReason = SessionNoticeReason.RlvaShapeRestricted,
                    )
                }
                checkRlvaNewShapePermission(
                    targetFolderId = savedItem.parentId,
                    incomingItemIds = listOf(savedItem.id),
                )?.let { (msg, reason) ->
                    return@withOutfitMutationLock ShapeCommitOutcome.BlockedByRlva(
                        message = msg,
                        noticeReason = reason,
                    )
                }
                val replacedIds = liveSingleLayerReplacedItemIds(
                    wearableType = WearableType.SHAPE,
                    excludeItemId = savedItem.id,
                    inv = _inventory.value,
                )
                syncWearableCofLinks(savedItem, replacedIds)

                val _ = commitWearableUpdateAndTransmit(
                    invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                ) { current ->
                    val updatedWearables = LinkedHashMap(current)
                    updatedWearables[WearableType.SHAPE] = listOf(
                        WornWearable(
                            wearableType = WearableType.SHAPE,
                            itemId = savedItem.id,
                            assetId = newAssetId,
                            name = savedItem.name,
                        ),
                    )
                    updatedWearables
                }
                ShapeCommitOutcome.Equipped(commitSavedWearableVisualParams(updatedAsset))
            }
            when (commitOutcome) {
                is ShapeCommitOutcome.BlockedByRlva -> {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(commitOutcome.message, typedReason = commitOutcome.noticeReason),
                    )
                    appearanceBakeCoordinator.cancelPendingBackgroundBake()
                    markTerminalState()
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                    _appearanceSyncState.value = AppearanceSyncState.Failed(
                        failureReason = AppearanceSyncFailureReason.RlvaShapeRestricted,
                        retryable = false,
                        persisted = true,
                    )
                    return@runSessionAppearanceSave ShapeSaveResult.BlockedByRlva(commitOutcome.message)
                }

                ShapeCommitOutcome.SavedUnworn -> {
                    // Unreachable for save-as-new; handled exhaustively.
                    ShapeSaveResult.Success(item = savedItem, assetId = newAssetId, usedUdpFallback = true)
                }

                is ShapeCommitOutcome.Equipped -> {
                    val syncResult = syncWearableAppearanceToGrid(
                        visualParams = commitOutcome.persistedVisualParams,
                        successOutcome = AppearanceSyncSuccessReason.SavedAndEquippedNewShape(cleanName),
                        editedWearableType = WearableType.SHAPE,
                        parsedWearablesSeed = mapOf(newAssetId to updatedAsset),
                    )
                    if (syncResult.outcome !is ExplicitBakeOutcome.Cancelled) {
                        markTerminalState()
                    }
                    val syncState = syncResult.syncState
                    if (syncState is AppearanceSyncState.Succeeded ||
                        (syncState is AppearanceSyncState.Failed && syncState.persisted)
                    ) {
                        clearDirtyAppearanceSlot(WearableType.SHAPE)
                    }
                    if (syncState is AppearanceSyncState.Succeeded) {
                        system(SystemChatReason.SavedAndEquippedNewShape(cleanName))
                        ShapeSaveResult.Success(item = savedItem, assetId = newAssetId, usedUdpFallback = true)
                    } else {
                        val msg = (syncState as? AppearanceSyncState.Failed)?.failureReason?.diagnosticDetail
                            ?: "Shape uploaded, but the grid bake failed."
                        ShapeSaveResult.Error(msg)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() }
            val msg = detail ?: "Failed to save new body shape"
            if (persisted) {
                clearDirtyAppearanceSlot(WearableType.SHAPE)
            }
            _appearanceSyncState.value = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.SaveShapeFailed(isNewShape = true, detail = detail),
                retryable = true,
                persisted = persisted,
            )
            markTerminalState()
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.SaveShapeFailed(isNewShape = true, detail = detail)))
            ShapeSaveResult.Error(msg)
        }
    }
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

/**
 * Save an edited [LLWearable] in place via standard UDP `AssetUploadRequest` (+ outbound Xfer
 * for payloads >1000 bytes) and `UpdateInventoryItem`, preserving existing `My Outfits` links
 * and any untouched sibling layers in multi-layer slots.
 * Updates disk cache, `_inventory`, [wornWearablesStore], transmits `AgentIsNowWearing`, and sends
 * `AgentSetAppearance` (or triggers an SSA rebake) to update avatar appearance.
 */
internal suspend fun ViewerSession.saveWearableInPlaceImpl(
    wearableType: WearableType,
    wearable: LLWearable,
    visualParams: ByteArray? = null,
    itemId: UUID? = null,
): UUID = run {
    runSessionAppearanceSave { markTerminalState ->
        requireConnected()
        val worn = resolveWornWearable(wearableType, itemId)
            ?: throw java.io.IOException("No ${wearableType.label.lowercase()} wearable is currently worn.")
        val saveAction = if (wearableType == WearableType.SHAPE) "Save as New or Save As Copy" else "Save As Copy"
        val invItem = resolveAuthoritativeWornItem(wearableType, itemId)
            ?: throw IllegalStateException(
                "Could not load worn ${wearableType.label.lowercase()} inventory metadata. Use $saveAction or retry after loading its folder.",
            )
        if (!invItem.canModify || !wearable.permissions.isModifiable) {
            throw IllegalStateException("\"${invItem.name}\" is no-modify. Use $saveAction instead.")
        }
        val modifyDecision = attachmentRlvaGate.canModifyWearable(
            wearableType,
            listOfNotNull(itemId, worn.itemId, invItem.id),
        )
        if (modifyDecision is AttachmentRlvaGate.Decision.Blocked) {
            _notices.tryEmit(ViewerNotice.Error(modifyDecision.reason, typedReason = modifyDecision.typedReason))
            throw IllegalStateException(modifyDecision.reason)
        }

        val targetItemId = invItem.id
        val preparedWearable = wearable.copy(typeCode = wearableType.code)
        val payload = preparedWearable.serializeBytes()
        appearanceBakeCoordinator.cancelPendingBackgroundBake()
        _appearanceSyncState.value = AppearanceSyncState.Uploading(
            AppearanceUploadStage.UploadingWearable(wearableType),
        )
        val newAssetId = try {
            val (_, uploadedAssetId) = persistWearableInPlaceViaUdp(
                wearableType = wearableType,
                item = invItem,
                payload = payload,
            )
            uploadedAssetId
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            markTerminalState()
            _appearanceSyncState.value = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                    isCopy = false,
                    detail = e.message?.takeIf { it.isNotBlank() },
                ),
                retryable = true,
            )
            throw e
        }

        val savedItemIds = if (wearableType.allowsMultipleLayers) {
            setOfNotNull(itemId, worn.itemId, targetItemId)
        } else {
            emptySet()
        }
        val fallbackDisplayName = wearable.name.ifBlank { invItem.name.ifBlank { worn.name.ifBlank { wearableType.label } } }
        val commitOutcome = try {
            withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) {
                    throw java.io.IOException("Not connected to a grid.")
                }
                val updatedWorn = commitWearableMutation(
                    invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                ) { current, _ ->
                    val latestLayers = current[wearableType].orEmpty()
                    val liveWorn = latestLayers.firstOrNull { it.itemId == targetItemId }
                    if (liveWorn == null) {
                        WornWearablesStore.MutationDecision(current, null, commit = false, transmit = false)
                    } else {
                        val nextWorn = liveWorn.copy(
                            itemId = targetItemId,
                            assetId = newAssetId,
                            name = wearable.name.ifBlank { liveWorn.name.ifBlank { wearableType.label } },
                        )
                        val updatedWearables = LinkedHashMap(current)
                        updatedWearables[wearableType] = latestLayers.map {
                            if (it.itemId == targetItemId) nextWorn else it
                        }
                        WornWearablesStore.MutationDecision(updatedWearables, nextWorn, commit = true, transmit = true)
                    }
                }
                if (updatedWorn == null) {
                    InPlaceWearableCommitOutcome.SavedUnworn(displayName = fallbackDisplayName)
                } else {
                    val effectiveVisualParams = commitSavedWearableVisualParams(
                        savedWearable = preparedWearable,
                        savedItemId = targetItemId,
                    )
                    InPlaceWearableCommitOutcome.Equipped(
                        updatedWorn = updatedWorn,
                        effectiveVisualParams = effectiveVisualParams,
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            markTerminalState()
            clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
            _appearanceSyncState.value = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                    isCopy = false,
                    detail = e.message?.takeIf { it.isNotBlank() },
                ),
                retryable = true,
                persisted = true,
            )
            throw e
        }

        when (commitOutcome) {
            is InPlaceWearableCommitOutcome.SavedUnworn -> {
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Succeeded(
                    AppearanceSyncSuccessReason.SavedWearable(wearableType, commitOutcome.displayName),
                )
                clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
                system(SystemChatReason.SavedWearable(wearableType, commitOutcome.displayName))
                newAssetId
            }

            is InPlaceWearableCommitOutcome.Equipped -> {
                val syncResult = syncWearableAppearanceToGrid(
                    visualParams = commitOutcome.effectiveVisualParams,
                    successOutcome = AppearanceSyncSuccessReason.SavedWearable(wearableType, commitOutcome.updatedWorn.name),
                    editedWearableType = wearableType,
                    parsedWearablesSeed = mapOf(newAssetId to preparedWearable),
                )
                if (syncResult.outcome !is ExplicitBakeOutcome.Cancelled) {
                    markTerminalState()
                }
                val syncState = syncResult.syncState
                if (syncState is AppearanceSyncState.Succeeded ||
                    (syncState is AppearanceSyncState.Failed && syncState.persisted)
                ) {
                    clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
                }
                system(SystemChatReason.SavedWearable(wearableType, commitOutcome.updatedWorn.name))
                newAssetId
            }
        }
    }
}

/**
 * Upload an edited [LLWearable] as a brand-new inventory item in Body Parts or Clothing via
 * UDP `CreateInventoryItem` + `AssetUploadRequest` + acknowledged `UpdateInventoryItem`, swap
 * only the targeted layer's Current Outfit Folder link, wear the new item in that layer's stack
 * position, and trigger a server-side rebake while leaving the original wearable item and
 * sibling layers untouched.
 *
 * Enforces RLVa `@addoutfit` / `@remoutfit` restrictions before uploading or swapping.
 */
internal suspend fun ViewerSession.saveWearableAsCopyImpl(
    wearableType: WearableType,
    wearable: LLWearable,
    newName: String,
    visualParams: ByteArray? = null,
    targetFolderId: UUID? = null,
    nextOwnerMask: Int = 581632,
    itemId: UUID? = null,
    replaceExistingLayer: Boolean = true,
): WornWearable = run {
    runSessionAppearanceSave { markTerminalState ->
        requireConnected()
        val shouldReplaceExisting = replaceExistingLayer || !wearableType.allowsMultipleLayers
        val existingInSlot = if (shouldReplaceExisting) {
            resolveWornWearable(wearableType, itemId)
        } else {
            null
        }
        val replacedItemIds = if (existingInSlot != null) {
            listOfNotNull(existingInSlot.itemId, itemId)
        } else {
            emptyList()
        }
        val resolvedTargetFolderId = resolveWearableTargetFolderId(
            isBodyPart = wearableType.isBodyPart,
            targetFolderId = targetFolderId,
        )
        requireRlvaDestinationAllowed(resolvedTargetFolderId)
        val wearDecision = attachmentRlvaGate.canWearWearable(
            slot = wearableType,
            incomingItemIds = emptyList(),
            replacedItemIds = replacedItemIds,
            incomingFolderId = resolvedTargetFolderId,
        )
        if (wearDecision is AttachmentRlvaGate.Decision.Blocked) {
            val _ = _notices.tryEmit(ViewerNotice.Error(wearDecision.reason, typedReason = wearDecision.typedReason))
            throw IllegalStateException(wearDecision.reason)
        }
        val currentWearables = wornWearables.value
        val currentSlotLayers = currentWearables[wearableType].orEmpty()
        val replacedLayerCount = when {
            !wearableType.allowsMultipleLayers -> currentSlotLayers.size
            existingInSlot != null && currentSlotLayers.any { it.itemId == existingInSlot.itemId } -> 1
            else -> 0
        }
        val projectedTotal = WornWearablesStore.countWornWearables(currentWearables) - replacedLayerCount + 1
        if (projectedTotal > WearableType.MAX_WORN_WEARABLES) {
            val msg = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once"
            val _ = _notices.tryEmit(
                ViewerNotice.Error(
                    text = msg,
                    typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                    expectedUserError = true,
                ),
            )
            throw IllegalStateException(msg)
        }

        val cleanName = newName.trim().ifBlank { "${wearable.name.ifBlank { wearableType.label }} (Copy)" }.take(63)
        val cleanDesc = wearable.description.ifBlank { "Saved from Linkpoint" }.take(127)
        appearanceBakeCoordinator.cancelPendingBackgroundBake()
        _appearanceSyncState.value = AppearanceSyncState.Uploading(
            AppearanceUploadStage.SavingNewWearable(wearableType),
        )
        val (newItem, uploadedAssetId, prepared) = try {
            persistWearableCopyViaUdp(
                wearableType = wearableType,
                wearableTypeCode = wearableType.code,
                isBodyPart = wearableType.isBodyPart,
                wearable = wearable,
                name = cleanName,
                description = cleanDesc,
                targetFolderId = resolvedTargetFolderId,
                nextOwnerMask = nextOwnerMask.toLong() and 0xFFFFFFFFL,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            markTerminalState()
            _appearanceSyncState.value = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                    isCopy = true,
                    detail = e.message?.takeIf { it.isNotBlank() },
                ),
                retryable = true,
            )
            throw e
        }

        val newWorn = WornWearable(
            wearableType = wearableType,
            itemId = newItem.id,
            assetId = uploadedAssetId,
            name = cleanName,
        )
        val targetReplacedItemId = if (shouldReplaceExisting) {
            itemId ?: existingInSlot?.itemId
        } else {
            null
        }
        val savedItemIds = if (wearableType.allowsMultipleLayers) {
            if (shouldReplaceExisting) {
                setOfNotNull(itemId, existingInSlot?.itemId, newItem.id)
            } else {
                setOf(newItem.id)
            }
        } else {
            emptySet()
        }
        val commitOutcome = try {
            withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) {
                    throw java.io.IOException("Not connected to a grid.")
                }
                val liveInv = _inventory.value
                val liveLayers = wornWearables.value[wearableType].orEmpty()
                val liveReplacedWorn: WornWearable?
                val liveReplacedIds: Set<UUID>
                if (!wearableType.allowsMultipleLayers) {
                    liveReplacedWorn = liveLayers.lastOrNull()
                    liveReplacedIds = liveSingleLayerReplacedItemIds(
                        wearableType = wearableType,
                        excludeItemId = newItem.id,
                        inv = liveInv,
                    )
                } else if (shouldReplaceExisting && targetReplacedItemId != null) {
                    val liveTarget = liveLayers.firstOrNull { it.itemId == targetReplacedItemId }
                    if (liveTarget == null) {
                        return@withOutfitMutationLock CopyWearableCommitOutcome.TargetLayerDrifted(
                            reason = "Saved \"$cleanName\" to inventory, but the original ${wearableType.label.lowercase()} layer is no longer worn.",
                        )
                    }
                    liveReplacedWorn = liveTarget
                    liveReplacedIds = liveTarget.itemId.takeIf { it != Messages.NULL_UUID && it != newItem.id }
                        ?.let { setOf(it) }
                        .orEmpty()
                } else {
                    liveReplacedWorn = null
                    liveReplacedIds = emptySet()
                }

                val destDecision = inventoryRlvaGuard.canUseDestinationFolder(
                    inv = liveInv,
                    destinationFolderId = newItem.parentId,
                )
                if (destDecision is InventoryRlvaGuard.Decision.Blocked) {
                    return@withOutfitMutationLock CopyWearableCommitOutcome.BlockedByRlva(
                        reason = destDecision.reason,
                        noticeReason = destDecision.typedReason,
                    )
                }
                if (wearableType == WearableType.SHAPE) {
                    checkRlvaShapePermission()?.let { msg ->
                        return@withOutfitMutationLock CopyWearableCommitOutcome.BlockedByRlva(
                            reason = msg,
                            noticeReason = SessionNoticeReason.RlvaShapeRestricted,
                        )
                    }
                }
                val postUploadWearDecision = attachmentRlvaGate.canWearWearable(
                    slot = wearableType,
                    incomingItemIds = listOf(newItem.id),
                    replacedItemIds = liveReplacedIds.toList(),
                    incomingFolderId = newItem.parentId,
                )
                if (postUploadWearDecision is AttachmentRlvaGate.Decision.Blocked) {
                    return@withOutfitMutationLock CopyWearableCommitOutcome.BlockedByRlva(
                        reason = postUploadWearDecision.reason,
                        noticeReason = postUploadWearDecision.typedReason,
                    )
                }

                val preSyncWearables = WearableLayerOrderPlanner.planReplacement(
                    currentWearables = wornWearables.value,
                    slot = wearableType,
                    newWorn = newWorn,
                    replacedItemId = liveReplacedWorn?.itemId,
                )
                if (WornWearablesStore.countWornWearables(preSyncWearables) > WearableType.MAX_WORN_WEARABLES) {
                    return@withOutfitMutationLock CopyWearableCommitOutcome.MaxWearablesExceeded(
                        reason = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                    )
                }
                val preSyncLayerPlan = WearableLayerOrderPlanner.plan(preSyncWearables)
                val preSyncSlotOrder = preSyncLayerPlan.orderedTargetIdsBySlot[wearableType]
                val mutationToken = if (wearableType.allowsMultipleLayers) Any() else null
                if (mutationToken != null) {
                    val _ = pendingLayerOrderMutations.add(mutationToken)
                }
                try {
                    syncWearableCofLinks(
                        newItem = newItem,
                        replacedIds = liveReplacedIds,
                        wearableOrderDescriptions = preSyncLayerPlan.descriptionsByTargetId,
                        slotOrderToNormalize = wearableType.takeIf { it.allowsMultipleLayers }?.let { slot ->
                            preSyncSlotOrder?.let { slot to it }
                        },
                    )
                    val updatedWearables = commitWearableMutation(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                    ) { current, _ ->
                        val planned = WearableLayerOrderPlanner.planReplacement(
                            currentWearables = current,
                            slot = wearableType,
                            newWorn = newWorn,
                            replacedItemId = liveReplacedWorn?.itemId,
                        )
                        if (WornWearablesStore.countWornWearables(planned) > WearableType.MAX_WORN_WEARABLES) {
                            WornWearablesStore.MutationDecision(
                                nextWearables = current,
                                result = null,
                                commit = false,
                                transmit = false,
                            )
                        } else {
                            WornWearablesStore.MutationDecision(
                                nextWearables = planned,
                                result = planned,
                                commit = true,
                                transmit = true,
                            )
                        }
                    }
                    if (updatedWearables == null) {
                        val cofId = _inventory.value.currentOutfitFolderId()
                        if (cofId != null) {
                            val _ = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                                cofCoordinator.removeLinksMatching(cofId, setOf(newItem.id))
                            }
                        }
                        return@withOutfitMutationLock CopyWearableCommitOutcome.MaxWearablesExceeded(
                            reason = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                        )
                    }
                    if (wearableType.allowsMultipleLayers) {
                        val postSyncSlotOrder = WearableLayerOrderPlanner.plan(updatedWearables).orderedTargetIdsBySlot[wearableType]
                        if (postSyncSlotOrder != null && postSyncSlotOrder != preSyncSlotOrder) {
                            val _ = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                                cofCoordinator.syncWearableLayerOrder(wearableType, postSyncSlotOrder)
                            }
                        }
                    }
                } finally {
                    if (mutationToken != null) {
                        releaseWearableLayerOrderMutation(mutationToken)
                    }
                }
                val effectiveVisualParams = commitSavedWearableVisualParams(
                    savedWearable = prepared,
                    savedItemId = newItem.id,
                )
                CopyWearableCommitOutcome.Equipped(effectiveVisualParams = effectiveVisualParams)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            markTerminalState()
            clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
            _appearanceSyncState.value = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                    isCopy = true,
                    detail = e.message?.takeIf { it.isNotBlank() },
                ),
                retryable = true,
                persisted = true,
            )
            throw e
        }

        when (commitOutcome) {
            is CopyWearableCommitOutcome.BlockedByRlva -> {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(commitOutcome.reason, typedReason = commitOutcome.noticeReason),
                )
                markTerminalState()
                clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                        isCopy = true,
                        detail = commitOutcome.reason,
                    ),
                    retryable = false,
                    persisted = true,
                )
                throw IllegalStateException(commitOutcome.reason)
            }

            is CopyWearableCommitOutcome.TargetLayerDrifted -> {
                markTerminalState()
                clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                        isCopy = true,
                        detail = commitOutcome.reason,
                    ),
                    retryable = false,
                    persisted = true,
                )
                throw IllegalStateException(commitOutcome.reason)
            }

            is CopyWearableCommitOutcome.MaxWearablesExceeded -> {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = commitOutcome.reason,
                        typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                        expectedUserError = true,
                    ),
                )
                markTerminalState()
                clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                        isCopy = true,
                        detail = commitOutcome.reason,
                    ),
                    retryable = false,
                    persisted = true,
                )
                newWorn
            }

            is CopyWearableCommitOutcome.Equipped -> {
                val syncResult = syncWearableAppearanceToGrid(
                    visualParams = commitOutcome.effectiveVisualParams,
                    successOutcome = AppearanceSyncSuccessReason.SavedWearableCopyBaked(cleanName),
                    editedWearableType = wearableType,
                    parsedWearablesSeed = mapOf(uploadedAssetId to prepared),
                )
                if (syncResult.outcome !is ExplicitBakeOutcome.Cancelled) {
                    markTerminalState()
                }
                val syncState = syncResult.syncState
                if (syncState is AppearanceSyncState.Succeeded ||
                    (syncState is AppearanceSyncState.Failed && syncState.persisted)
                ) {
                    clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
                }
                system(SystemChatReason.SavedCopyAndEquipped(cleanName))
                newWorn
            }
        }
    }
}
