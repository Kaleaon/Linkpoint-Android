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

internal class ViewerSessionWearableAssetUploadHandler(
    private val session: ViewerSession,
) {
    fun clearLocalHoverHeightOverride() {
        with(session) {
            synchronized(hoverOverrideLock) {
                localHoverHeightOverride = null
                localHoverHeightOverrideSetAtMs = 0L
            }
        }
    }

    fun activeAvatarHoverZ(
        appearance: app.linkpoint.core.scene.AvatarAppearanceState? = session.scene.avatarAppearance(session.selfId),
    ): Float = with(session) {
        clampAvatarHoverZ(localHoverHeightOverride ?: appearance?.hoverHeight?.z ?: 0f)
    }

    fun selfAvatarBoundingSize(visualParams: ByteArray? = null): app.linkpoint.core.scene.Vec3 = with(session) {
        resolveAvatarBoundingSize(visualParams) { selfId?.let { scene.findByFullId(it) }?.scale }
    }

    private fun updateAppearanceDirtyStateLocked(next: AppearanceDirtyState) {
        with(session) {
            appearanceDirtyState = next
            _dirtyAppearanceLayers.value = next.layers
            _dirtyAppearanceSlots.value = next.slots
            _appearanceEditingDirty.value = next.layers.isNotEmpty() || next.allSlotsLegacy
        }
    }

    /** Synchronize the active dirty wearable layers from the Appearance Editor draft controller. */
    fun setDirtyAppearanceLayers(layers: Set<Pair<WearableType, UUID?>>) {
        with(session) {
            synchronized(appearanceDirtyLock) {
                updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = layers.toSet(), allSlotsLegacy = false))
            }
        }
    }

    /**
     * Compatibility bridge for callers that do not specify wearable slots.
     * Setting `dirty = true` guards all incoming visual params until cleared or a wearable save succeeds;
     * setting `dirty = false` clears all dirty wearable slots.
     */
    fun setAppearanceEditingDirty(dirty: Boolean) {
        with(session) {
            synchronized(appearanceDirtyLock) {
                if (dirty) {
                    updateAppearanceDirtyStateLocked(appearanceDirtyState.copy(allSlotsLegacy = true))
                } else {
                    updateAppearanceDirtyStateLocked(AppearanceDirtyState())
                }
            }
        }
    }

    private fun shouldClearDirtyLayer(
        entry: Pair<WearableType, UUID?>,
        slots: Set<WearableType>,
        itemIds: Set<UUID>,
    ): Boolean {
        with(session) {
            val (slot, itemId) = entry
            if (slot !in slots) return false
            if (itemIds.isEmpty() || !slot.allowsMultipleLayers) return true
            return itemId == null || itemId in itemIds
        }
    }

    private fun clearDirtyAppearanceSlot(
        slot: WearableType,
        itemIds: Set<UUID> = emptySet(),
    ) {
        with(session) {
            val slots = setOf(slot)
            val normalizedItemIds = itemIds.toSet()
            synchronized(appearanceDirtyLock) {
                val nextLayers = appearanceDirtyState.layers.filterNotTo(LinkedHashSet()) { entry ->
                    shouldClearDirtyLayer(entry, slots, normalizedItemIds)
                }
                updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = nextLayers, allSlotsLegacy = false))
            }
        }
    }

    fun clearDirtyAppearanceSlots(
        slots: Set<WearableType>,
        itemIds: Set<UUID> = emptySet(),
    ) {
        with(session) {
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
    }

    fun resetAppearanceEditingDirty() {
        with(session) {
            synchronized(appearanceDirtyLock) {
                updateAppearanceDirtyStateLocked(AppearanceDirtyState())
            }
            _appearanceDraftResetRevision.update { it + 1L }
        }
    }

    /**
     * Atomically commit a local wearable mutation under [WornWearablesStore]'s lock and apply
     * [invalidationPolicy] immediately after the lock is released whenever the mutation commits.
     */
    fun <T> commitWearableMutation(
        invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
        transform: (
            current: Map<WearableType, List<WornWearable>>,
            syncedFromServer: Boolean,
        ) -> WornWearablesStore.MutationDecision<T>,
    ): T = with(session) {
        wornWearablesStore.commitMutation(
            invalidationPolicy = invalidationPolicy,
            transmit = ::sendWornWearablesLocked,
            onResetAllDirty = ::resetAppearanceEditingDirty,
            onClearDirtySlots = ::clearDirtyAppearanceSlots,
            transform = transform,
        )
    }

    /**
     * Unconditionally transform and transmit the latest committed wearable snapshot via
     * [commitWearableMutation], applying [invalidationPolicy] after releasing the wearable store lock.
     */
    fun commitWearableUpdateAndTransmit(
        invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
        transform: (current: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>,
    ): Map<WearableType, List<WornWearable>> = with(session) {
        commitWearableMutation(
            invalidationPolicy = invalidationPolicy,
        ) { current, _ ->
            val next = transform(current)
            WornWearablesStore.MutationDecision(nextWearables = next, result = next, commit = true, transmit = true)
        }
    }

    fun resolveSelfPreviewVisualParams(
        avatarId: UUID,
        incoming: ByteArray,
    ): ByteArray {
        with(session) {
            val dirtyState = currentAppearanceDirtyState()
            return when {
                dirtyState.allSlotsLegacy -> {
                    val local = scene.avatarAppearance(avatarId)?.visualParams
                    if (local != null && local.isNotEmpty()) ByteArray(0) else incoming
                }

                dirtyState.slots.isNotEmpty() -> mergeIncomingVisualParamsForDirtySlots(
                    incoming = incoming,
                    local = scene.avatarAppearance(avatarId)?.visualParams,
                    dirtySlots = dirtyState.slots,
                )

                else -> incoming
            }
        }
    }

    private fun mergeIncomingVisualParamsForDirtySlots(
        incoming: ByteArray,
        local: ByteArray?,
        dirtySlots: Set<WearableType>,
    ): ByteArray {
        with(session) {
            if (incoming.isEmpty() || local == null || local.isEmpty() || dirtySlots.isEmpty()) {
                return incoming
            }
            val merged = if (incoming.size >= local.size) {
                incoming.copyOf()
            } else {
                local.copyOf().also { incoming.copyInto(it) }
            }
            for (slot in dirtySlots) {
                for (idx in VisualParams.wireIndicesFor(slot)) {
                    if (idx in merged.indices && idx in local.indices) {
                        merged[idx] = local[idx]
                    }
                }
            }
            return merged
        }
    }

    private fun resolveWornWearable(wearableType: WearableType, itemId: UUID? = null): WornWearable? {
        with(session) {
            val layers = wornWearables.value[wearableType].orEmpty()
            return if (itemId != null) {
                layers.firstOrNull { it.itemId == itemId }
            } else {
                layers.lastOrNull()
            }
        }
    }

    fun findLoadedWornItem(
        wearableType: WearableType,
        itemId: UUID? = null,
        state: InventoryState = session._inventory.value,
    ): InventoryItem? {
        with(session) {
            val worn = resolveWornWearable(wearableType, itemId) ?: return null
            if (worn.itemId == Messages.NULL_UUID) return null
            val found = state.findItem(worn.itemId) ?: return null
            val resolved = state.resolveItem(found)
            return resolved.takeUnless { it.assetType == AT_LINK }
        }
    }

    suspend fun resolveAuthoritativeInventoryItem(itemId: UUID): InventoryItem? {
        with(session) {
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
    }

    private suspend fun resolveAuthoritativeWornItem(
        wearableType: WearableType,
        itemId: UUID? = null,
    ): InventoryItem? {
        with(session) {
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
    }

    /** Resolve the currently worn Shape wearable's [InventoryItem], if present in loaded inventory. */
    fun wornShapeInventoryItem(state: InventoryState = session._inventory.value): InventoryItem? {
        with(session) {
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
    }

    /** True when the currently worn Shape item can be modified in-place (`PERM_MODIFY` set). */
    fun canModifyWornShape(state: InventoryState = session._inventory.value): Boolean {
        with(session) {
            val item = wornShapeInventoryItem(state) ?: return false
            return item.canModify
        }
    }

    private fun newCopyWearablePermissions(
        nextOwnerMask: Long = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
    ): WearablePermissions = with(session) {
        WearablePermissions.forNewOwnedCopy(
            ownerId = agentId,
            nextOwnerMask = nextOwnerMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
        )
    }

    fun resolveWearableTargetFolderId(
        isBodyPart: Boolean,
        targetFolderId: UUID? = null,
    ): UUID {
        with(session) {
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
    }

    private suspend fun createWearableInventoryItemViaUdp(
        targetFolder: UUID,
        isBodyPart: Boolean,
        wearableTypeCode: Int,
        name: String,
        description: String,
        nextOwnerMask: Long = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
    ): InventoryItem {
        with(session) {
            val c = circuit ?: throw java.io.IOException("Not connected to simulator.")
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
                outcome.lastFolderFetchError,
            )
        }
    }

    suspend fun cacheWearableAssetBytes(
        wearableType: WearableType?,
        assetId: UUID,
        payload: ByteArray,
        expectedDirGeneration: Long? = null,
    ) {
        with(session) {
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
    }

    private suspend fun persistWearableInPlaceViaUdp(
        wearableType: WearableType,
        item: InventoryItem,
        payload: ByteArray,
    ): Pair<InventoryItem, UUID> {
        with(session) {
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
    }

    suspend fun persistWearableCopyViaUdp(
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
        with(session) {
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
    }

    suspend fun syncWearableCofLinks(
        newItem: InventoryItem,
        replacedIds: Set<UUID>,
        wearableOrderDescriptions: Map<UUID, String> = emptyMap(),
        slotOrderToNormalize: Pair<WearableType, List<UUID>>? = null,
    ) {
        with(session) {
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
    suspend fun saveAndSyncShape(
        visualParams: ByteArray,
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ): Boolean = with(session) {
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

                val savedAssetId: UUID = if (shouldUpdateInPlace) {
                    val serializedShape = editedShape.serializeBytes()
                    val (_, newAssetId) = persistWearableInPlaceViaUdp(
                        wearableType = WearableType.SHAPE,
                        item = shapeItem,
                        payload = serializedShape,
                    )
                    // Upload confirmed: any later failure (COF sync, transmit,
                    // bake) is post-upload, so persisted must already be true.
                    persisted = true
                    commitWearableMutation(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                    ) { current, _ ->
                        val prevList = current[WearableType.SHAPE].orEmpty()
                        if (prevList.isEmpty()) {
                            WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        } else {
                            val updatedWearables = LinkedHashMap(current)
                            updatedWearables[WearableType.SHAPE] = prevList.mapIndexed { idx, prev ->
                                if (prev.itemId == shapeItem.id || idx == 0) prev.copy(assetId = newAssetId) else prev
                            }
                            WornWearablesStore.MutationDecision(updatedWearables, Unit, commit = true, transmit = true)
                        }
                    }
                    newAssetId
                } else {
                    val (newItem, newAssetId, _) = persistWearableCopyViaUdp(
                        wearableType = WearableType.SHAPE,
                        wearableTypeCode = WearableType.SHAPE.code,
                        isBodyPart = true,
                        wearable = editedShape,
                        name = targetName,
                        description = "Edited in Linkpoint Body Shape Studio",
                        nextOwnerMask = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
                    )
                    // Upload + create confirmed: any later failure (COF sync,
                    // transmit, bake) is post-upload, so persisted must
                    // already be true (Publish #663 core test).
                    persisted = true
                    val previousShapeId = shapeItem?.id ?: wornShape?.itemId?.takeUnless { it == Messages.NULL_UUID }
                    val replacedIds = previousShapeId?.takeIf { it != newItem.id }?.let { setOf(it) }.orEmpty()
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
                    newAssetId
                }
                persisted = true
                val persistedVisualParams = commitSavedWearableVisualParams(editedShape)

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
                    visualParams = persistedVisualParams,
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
                    system(if (!shouldUpdateInPlace) "Saved new Shape \"$targetName\" and synced to grid" else "Saved and synced body shape to grid")
                    true
                } else {
                    false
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
    fun syncAvatarAppearance(visualParams: ByteArray) {
        with(session) {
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
    private suspend fun syncWearableAppearanceToGrid(
        visualParams: ByteArray?,
        successOutcome: AppearanceSyncSuccessReason,
        legacySuccessOutcome: AppearanceSyncSuccessReason = successOutcome,
        ssaFailureReason: AppearanceSyncFailureReason = AppearanceSyncFailureReason.WearableUploadedBakeFailed,
        editedWearableType: WearableType? = null,
        parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
    ): ExplicitSyncResult {
        with(session) {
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
                        val bakeContext = outfitAppearanceHandler.launchTrackedLegacyBakeContext(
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
    }

    /** True when a worn shape is loaded in inventory and the owner has modify rights (`PERM_MODIFY`). */
    fun canModifyWornShape(): Boolean {
        with(session) {
            val item = wornShapeItem() ?: return false
            return item.canModify
        }
    }

    /** Check RLVa restrictions governing shape edits and replacement. */
    private fun checkRlvaShapePermission(): String? {
        with(session) {
            val shapeIds = buildList {
                wornWearables.value[WearableType.SHAPE].orEmpty().forEach { add(it.itemId) }
                wornShapeItem()?.let { item ->
                    add(item.id)
                }
            }
            val decision = attachmentRlvaGate.canModifyWearable(WearableType.SHAPE, shapeIds)
            if (decision is AttachmentRlvaGate.Decision.Blocked) {
                return if (decision.typedReason == SessionNoticeReason.RlvaOutfitRestricted) {
                    "Shape changes are restricted by RLVa"
                } else {
                    decision.reason
                }
            }
            return null
        }
    }

    /**
     * Fetch and parse the currently worn `WearableType.SHAPE` asset via [assetDiskCache], the
     * region's `ViewerAsset` capability (`?bodypart_id=<assetId>`), or UDP `TransferRequest`
     * fallback, returning null when unavailable or unparseable.
     */
    suspend fun fetchWornShapeAsset(): LLWearable? {
        with(session) {
            val worn = wornWearables.value[WearableType.SHAPE]?.lastOrNull() ?: return null
            val assetId = worn.assetId.takeUnless { it == Messages.NULL_UUID }
                ?: wornShapeItem()?.assetId?.takeUnless { it == Messages.NULL_UUID }
                ?: return null
            return try {
                fetchWearableAsset(assetId, WearableType.SHAPE)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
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
    suspend fun uploadWearableAsset(
        item: InventoryItem,
        payload: ByteArray,
    ): Pair<UUID, Boolean> {
        with(session) {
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
            val confirmedAssetId = finalConfirmed.assetId?.takeUnless { it == Messages.NULL_UUID } ?: uploaded.assetId
            if (confirmedAssetId != uploaded.assetId) {
                throw java.io.IOException(
                    "Simulator rejected inventory update for \"${item.name}\". Use Save as New or Save As Copy.",
                )
            }
            return confirmedAssetId to true
        }
    }

    fun applyLocalVisualParams(visualParams: ByteArray) {
        with(session) {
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
    }

    /**
     * Derive grid-sync visual parameters by applying only [savedWearable] onto the persisted
     * parameter baseline in [scene], commit that result as the new persisted baseline, and update
     * only [savedWearable]'s bytes in the live preview array so other dirty slots remain visible
     * locally without leaking to the simulator.
     *
     * For multi-layer stackable wearables ([WearableType.allowsMultipleLayers]), when [savedItemId]
     * does not match the outermost worn layer with a non-null `assetId` (such as an inner stacked
     * clothing layer or a layer concurrently detached before commit), leaves [scene] untouched and
     * returns `null` so non-SSA bakes defer to bottom-to-top stack recomputation in
     * [performLegacyBake].
     */
    private fun commitSavedWearableVisualParams(
        savedWearable: LLWearable,
        savedItemId: UUID? = null,
    ): ByteArray? {
        with(session) {
            val wearableType = savedWearable.wearableType
            if (wearableType != null && wearableType.allowsMultipleLayers && savedItemId != null) {
                val outermostLayer = wornWearables.value[wearableType]
                    .orEmpty()
                    .lastOrNull { it.assetId != Messages.NULL_UUID }
                if (outermostLayer?.itemId != savedItemId) {
                    return null
                }
            }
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
            return persistedNext
        }
    }

    /**
     * Save edited [visualParams] as a brand-new `AT_BODYPART` (`WearableType.SHAPE`) item in the
     * Body Parts folder via UDP `CreateInventoryItem`, upload its `LLWearable` v22 payload and
     * await `UpdateInventoryItem` confirmation, replace its Current Outfit Folder link via
     * `syncCofAddItems`, equip it via `AgentIsNowWearing`, and sync appearance to the grid.
     */
    suspend fun saveWornShapeAs(
        name: String,
        visualParams: ByteArray,
        description: String = "",
    ): ShapeSaveResult = with(session) {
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

            var persisted = false
            try {
                val wornShape = wornWearables.value[WearableType.SHAPE]?.lastOrNull()
                val previousShapeId = wornShape?.itemId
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

                val replacedIds = previousShapeId?.takeIf { it != savedItem.id }?.let { setOf(it) } ?: emptySet()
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
                val persistedVisualParams = commitSavedWearableVisualParams(updatedAsset)
                val syncResult = syncWearableAppearanceToGrid(
                    visualParams = persistedVisualParams,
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
                    system("Saved and equipped new shape \"$cleanName\"")
                    ShapeSaveResult.Success(item = savedItem, assetId = newAssetId, usedUdpFallback = true)
                } else {
                    val msg = (syncState as? AppearanceSyncState.Failed)?.failureReason?.diagnosticDetail
                        ?: "Shape uploaded, but the grid bake failed."
                    ShapeSaveResult.Error(msg)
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
    suspend fun fetchWearableAsset(assetId: UUID, wearableType: WearableType): LLWearable {
        with(session) {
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
    }

    /**
     * Fetch the currently worn wearable asset for [wearableType] (or a specific stacked layer
     * identified by [itemId]), hydrating its inventory metadata on demand, or null if nothing
     * matching is worn in that slot.
     */
    suspend fun fetchWornWearable(wearableType: WearableType, itemId: UUID? = null): LLWearable? {
        with(session) {
            val worn = resolveWornWearable(wearableType, itemId) ?: return null
            val item = resolveAuthoritativeWornItem(wearableType, itemId)
            val assetId = worn.assetId.takeUnless { it == Messages.NULL_UUID } ?: item?.assetId
            if (assetId == null || assetId == Messages.NULL_UUID) return null
            return fetchWearableAsset(assetId, wearableType)
        }
    }

    /**
     * True when the worn wearable in [wearableType] (or specific [itemId] layer) is loaded in
     * inventory and has owner modify permission (`PERM_MODIFY`). Fails closed when inventory
     * metadata has not been loaded yet.
     */
    fun canModifyWearable(wearableType: WearableType, itemId: UUID? = null): Boolean {
        with(session) {
            val item = findLoadedWornItem(wearableType, itemId) ?: return false
            return item.canModify
        }
    }

    /**
     * True when the worn wearable in [wearableType] (or specific [itemId] layer) can be updated
     * in place: the session is connected, a matching wearable is worn in that slot, the resident
     * has modify permission, and RLVa rules allow modifying that wearable slot.
     */
    fun canSaveWearableInPlace(wearableType: WearableType, itemId: UUID? = null): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) return false
            val worn = resolveWornWearable(wearableType, itemId) ?: return false
            if (!canModifyWearable(wearableType, itemId)) return false
            val loadedItem = findLoadedWornItem(wearableType, itemId)
            return attachmentRlvaGate.canModifyWearable(
                wearableType,
                listOfNotNull(itemId, worn.itemId, loadedItem?.id),
            ).isAllowed
        }
    }

    /**
     * Save an edited [LLWearable] in place via standard UDP `AssetUploadRequest` (+ outbound Xfer
     * for payloads >1000 bytes) and `UpdateInventoryItem`, preserving existing `My Outfits` links
     * and any untouched sibling layers in multi-layer slots.
     * Updates disk cache, `_inventory`, [wornWearablesStore], transmits `AgentIsNowWearing`, and sends
     * `AgentSetAppearance` (or triggers an SSA rebake) to update avatar appearance.
     */
    suspend fun saveWearableInPlace(
        wearableType: WearableType,
        wearable: LLWearable,
        visualParams: ByteArray? = null,
        itemId: UUID? = null,
    ): UUID = with(session) {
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

            val updatedWorn = worn.copy(
                itemId = targetItemId,
                assetId = newAssetId,
                name = wearable.name.ifBlank { worn.name.ifBlank { wearableType.label } },
            )
            val _ = commitWearableUpdateAndTransmit(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
            ) { current ->
                val updatedWearables = LinkedHashMap(current)
                val latestLayers = updatedWearables[wearableType].orEmpty()
                updatedWearables[wearableType] = if (latestLayers.any { it.itemId == worn.itemId }) {
                    latestLayers.map { if (it.itemId == worn.itemId) updatedWorn else it }
                } else if (!wearableType.allowsMultipleLayers) {
                    listOf(updatedWorn)
                } else {
                    latestLayers + updatedWorn
                }
                updatedWearables
            }

            val effectiveVisualParams = commitSavedWearableVisualParams(
                savedWearable = preparedWearable,
                savedItemId = targetItemId,
            )
            val syncResult = syncWearableAppearanceToGrid(
                visualParams = effectiveVisualParams,
                successOutcome = AppearanceSyncSuccessReason.SavedWearable(wearableType, updatedWorn.name),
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
                val savedItemIds = if (wearableType.allowsMultipleLayers) {
                    setOfNotNull(itemId, worn.itemId, targetItemId)
                } else {
                    emptySet()
                }
                clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
            }
            system("Saved ${wearableType.label.lowercase()} \"${updatedWorn.name}\"")
            newAssetId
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
    suspend fun saveWearableAsCopy(
        wearableType: WearableType,
        wearable: LLWearable,
        newName: String,
        visualParams: ByteArray? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int = 581632,
        itemId: UUID? = null,
    ): WornWearable = with(session) {
        runSessionAppearanceSave { markTerminalState ->
            requireConnected()
            val existingInSlot = resolveWornWearable(wearableType, itemId)
            val replacedItemIds = if (existingInSlot != null) {
                listOfNotNull(existingInSlot.itemId, itemId)
            } else {
                emptyList()
            }
            val wearDecision = attachmentRlvaGate.canWearWearable(
                slot = wearableType,
                incomingItemIds = emptyList(),
                replacedItemIds = replacedItemIds,
            )
            if (wearDecision is AttachmentRlvaGate.Decision.Blocked) {
                _notices.tryEmit(ViewerNotice.Error(wearDecision.reason, typedReason = wearDecision.typedReason))
                throw IllegalStateException(wearDecision.reason)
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
                    targetFolderId = targetFolderId,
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
            val preSyncWearables = WearableLayerOrderPlanner.planReplacement(
                currentWearables = wornWearables.value,
                slot = wearableType,
                newWorn = newWorn,
                replacedItemId = existingInSlot?.itemId,
            )
            val preSyncLayerPlan = WearableLayerOrderPlanner.plan(preSyncWearables)
            val preSyncSlotOrder = preSyncLayerPlan.orderedTargetIdsBySlot[wearableType]
            val replacedIds = existingInSlot?.itemId?.takeIf { it != newItem.id }?.let { setOf(it) } ?: emptySet()
            val mutationToken = if (wearableType.allowsMultipleLayers) Any() else null
            if (mutationToken != null) {
                val _ = pendingLayerOrderMutations.add(mutationToken)
            }
            try {
                syncWearableCofLinks(
                    newItem = newItem,
                    replacedIds = replacedIds,
                    wearableOrderDescriptions = preSyncLayerPlan.descriptionsByTargetId,
                    slotOrderToNormalize = wearableType.takeIf { it.allowsMultipleLayers }?.let { slot ->
                        preSyncSlotOrder?.let { slot to it }
                    },
                )
                val updatedWearables = commitWearableUpdateAndTransmit(
                    invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                ) { current ->
                    WearableLayerOrderPlanner.planReplacement(
                        currentWearables = current,
                        slot = wearableType,
                        newWorn = newWorn,
                        replacedItemId = existingInSlot?.itemId,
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
            } finally {
                if (mutationToken != null) {
                    releaseWearableLayerOrderMutation(mutationToken)
                }
            }

            val effectiveVisualParams = commitSavedWearableVisualParams(
                savedWearable = prepared,
                savedItemId = newItem.id,
            )
            val syncResult = syncWearableAppearanceToGrid(
                visualParams = effectiveVisualParams,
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
                val savedItemIds = if (wearableType.allowsMultipleLayers) {
                    setOfNotNull(itemId, existingInSlot?.itemId, newItem.id)
                } else {
                    emptySet()
                }
                clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
            }
            system("Saved copy \"$cleanName\" and equipped it")
            newWorn
        }
    }
}
