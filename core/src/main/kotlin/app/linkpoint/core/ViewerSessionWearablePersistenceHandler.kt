package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import kotlinx.coroutines.*
import java.util.UUID

internal fun ViewerSession.resolveWornWearable(wearableType: WearableType, itemId: UUID? = null): WornWearable? {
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

internal suspend fun ViewerSession.resolveAuthoritativeWornItem(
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

internal fun ViewerSession.newCopyWearablePermissions(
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

internal suspend fun ViewerSession.createWearableInventoryItemViaUdp(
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

internal suspend fun ViewerSession.persistWearableInPlaceViaUdp(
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

internal sealed interface ShapeCommitOutcome {
    data class Equipped(
        val persistedVisualParams: ByteArray?,
    ) : ShapeCommitOutcome

    data object SavedUnworn : ShapeCommitOutcome

    data class BlockedByRlva(
        val message: String,
        val noticeReason: SessionNoticeReason,
    ) : ShapeCommitOutcome
}

internal sealed interface InPlaceWearableCommitOutcome {
    data class Equipped(
        val updatedWorn: WornWearable,
        val effectiveVisualParams: ByteArray?,
    ) : InPlaceWearableCommitOutcome

    data class SavedUnworn(
        val displayName: String,
    ) : InPlaceWearableCommitOutcome
}

internal sealed interface CopyWearableCommitOutcome {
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

internal fun ViewerSession.liveSingleLayerReplacedItemIds(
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
