package app.linkpoint.core

import app.linkpoint.core.appearance.ExplicitBakeOutcome
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import kotlinx.coroutines.*
import java.util.UUID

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
                    detail = null,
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
                throw IllegalStateException(commitOutcome.reason)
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
