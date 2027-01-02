package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_GESTURE
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal suspend fun ViewerSession.wearOutfitFolderResultImpl(
    folderId: UUID,
    replace: Boolean = true,
    includeGestures: Boolean = true,
): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    val invBefore = _inventory.value
    val cofId = invBefore.currentOutfitFolderId()
    if (folderId == cofId || invBefore.isCurrentOutfitFolder(folderId)) {
        val msg = "Current Outfit cannot be worn as an outfit folder."
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.WEAR)))
        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
    }
    val trashId = invBefore.trashFolderId()
    if (invBefore.folders[folderId]?.typeDefault == 14 || (trashId != null && invBefore.isInSubtree(folderId, trashId))) {
        val msg = "Restore this folder from Trash before wearing it as an outfit."
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.WEAR)))
        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
    }
    val isLibrarySourceFolder = invBefore.isLibraryFolder(folderId)
    if (isLibrarySourceFolder && !inFlightLibraryFolderCopies.add(folderId)) {
        val folderName = invBefore.folders[folderId]?.name?.ifBlank { "Outfit" } ?: "Outfit"
        return OutfitActionResult.Failed("Already copying \"$folderName\" to My Inventory…")
    }
    try {
        val phase1 = withOutfitMutationLock(folderId = folderId) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.NotConnected)
            }
            val freshInvBefore = _inventory.value
            val freshCofId = freshInvBefore.currentOutfitFolderId()
            if (folderId == freshCofId || freshInvBefore.isCurrentOutfitFolder(folderId)) {
                val msg = "Current Outfit cannot be worn as an outfit folder."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.WEAR)))
                return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
            }
            val freshTrashId = freshInvBefore.trashFolderId()
            if (freshInvBefore.folders[folderId]?.typeDefault == 14 ||
                (freshTrashId != null && freshInvBefore.isInSubtree(folderId, freshTrashId))
            ) {
                val msg = "Restore this folder from Trash before wearing it as an outfit."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.WEAR)))
                return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
            }
            wearOutfitFolderResultPhase1(
                folderId = folderId,
                replace = replace,
                invBefore = freshInvBefore,
                cofId = freshCofId,
                isLibrarySourceFolder = isLibrarySourceFolder,
                includeGestures = includeGestures,
            )
        }
        val copyPlan = when (phase1) {
            is WearOutfitPhase1Result.Completed -> return phase1.result
            is WearOutfitPhase1Result.NeedsLibraryMaterialization -> phase1
        }

        // Perform personal destination folder creation and bounded-concurrency library item
        // copies outside outfitMutationMutex so unrelated outfit actions are not blocked
        // for the entire network waterfall.
        val fixedDestinationFolderId = if (isLibrarySourceFolder) {
            val personalParentId = copyPlan.personalParentId
            if (personalParentId == null) {
                val msg = "Personal inventory is not ready yet; try again in a moment."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.PersonalInventoryNotReady))
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
            try {
                createInventoryFolderAsync(personalParentId, copyPlan.sourceFolderName, folderType = 47)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() }
                    ?: "Could not create personal folder for \"${copyPlan.sourceFolderName}\"."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        msg,
                        typedReason = SessionNoticeReason.CreatePersonalFolderFailed(
                            copyPlan.sourceFolderName,
                            e.message?.takeIf { it.isNotBlank() },
                        ),
                    ),
                )
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
        } else {
            null
        }

        val materialized = materializeLibraryOutfitItems(
            sourceName = copyPlan.sourceFolderName,
            fixedDestinationFolderId = fixedDestinationFolderId,
            wearableEntries = copyPlan.wearableEntries,
            attachmentItems = copyPlan.attachmentItems,
            gestureItems = copyPlan.gestureItems,
        )
        if (materialized.failureMessage != null) {
            if (fixedDestinationFolderId != null) {
                try {
                    try {
                        purgeInventoryFolderAsync(fixedDestinationFolderId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Best-effort purge; still attempt folder removal below.
                    }
                    removeInventoryFolderAsync(fixedDestinationFolderId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort rollback; preserve original copy failure result.
                }
            }
            return OutfitActionResult.Failed(materialized.failureMessage)
        }

        return withOutfitMutationLock(folderId = folderId) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return@withOutfitMutationLock OutfitActionResult.NotConnected
            }
            val freshInv = _inventory.value
            val freshCofId = freshInv.currentOutfitFolderId()
            if (replace && freshCofId != null) {
                ensureCofReadyForOutfitMutation(
                    folderId = fixedDestinationFolderId ?: folderId,
                    cofId = freshCofId,
                    fallbackFolderName = copyPlan.sourceFolderName,
                )?.let { return@withOutfitMutationLock it }
                val cofLinks = _inventory.value.items[freshCofId].orEmpty().filter { it.assetType == AT_LINK }
                if (cofLinks.isNotEmpty()) {
                    ensureLinkTargetsLoaded(cofLinks)
                }
            }
            val postCopyInv = _inventory.value
            val plan = planWearOutfitItems(
                inv = postCopyInv,
                wearableItems = materialized.wearableEntries,
                attachmentItems = materialized.attachmentItems,
                gestureItems = materialized.gestureItems,
                replace = replace,
                sortWearablesByDescription = false,
            )
            val combinedUnresolved = copyPlan.totalUnresolved + plan.totalUnresolved
            val combinedLimitExceeded = copyPlan.limitExceeded || plan.limitExceeded
            val combinedAttachmentsBlocked = copyPlan.attachmentsBlockedByRlva || plan.attachmentsBlockedByRlva
            if (plan.totalValidated == 0) {
                return@withOutfitMutationLock failEmptyWearOutfitPlan(
                    plan = plan,
                    totalUnresolved = combinedUnresolved,
                    limitExceeded = combinedLimitExceeded,
                )
            }
            emitNonFatalWearOutfitPlanNotices(
                totalUnresolved = combinedUnresolved,
                limitExceeded = combinedLimitExceeded,
                attachmentsBlockedByRlva = combinedAttachmentsBlocked,
            )
            applyWearOutfitPlan(
                cofId = freshCofId,
                effectiveBaseFolderId = fixedDestinationFolderId ?: folderId,
                isLibrarySourceFolder = isLibrarySourceFolder,
                replace = replace,
                plan = plan,
                includeGestures = includeGestures,
            )
        }
    } finally {
        if (isLibrarySourceFolder) {
            val _ = inFlightLibraryFolderCopies.remove(folderId)
        }
    }
}

internal fun ViewerSession.failCofLoadBeforeOutfitMutation(
    folderId: UUID,
    fallbackFolderName: String? = null,
): OutfitActionResult.Failed {
    val folderName = _inventory.value.folders[folderId]?.name?.trim()?.takeIf { it.isNotBlank() }
        ?: fallbackFolderName?.trim()?.takeIf { it.isNotBlank() }
        ?: "Outfit"
    val cofReason = SystemChatReason.CofSyncFailedForFolder(folderName)
    val msg = cofReason.toDiagnosticEnglish()
    system(cofReason)
    val _ = _notices.tryEmit(
        ViewerNotice.Error(
            msg,
            typedReason = SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.LOAD_BEFORE_UPDATE),
        ),
    )
    return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
}

internal suspend fun ViewerSession.ensureCofReadyForOutfitMutation(
    folderId: UUID,
    cofId: UUID?,
    fallbackFolderName: String? = null,
): OutfitActionResult.Failed? {
    if (cofId == null || cofId in _inventory.value.loaded) return null
    val cofLoaded = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
        cofCoordinator.ensureCofLoaded(cofId)
    }
    if (!cofLoaded) {
        return failCofLoadBeforeOutfitMutation(folderId = folderId, fallbackFolderName = fallbackFolderName)
    }
    return null
}

internal suspend fun ViewerSession.ensureOutfitAndCofLoaded(
    folderId: UUID,
    cofId: UUID?,
    invBefore: InventoryState,
    requireCof: Boolean = true,
): OutfitActionResult.Failed? {
    val loadedBefore = invBefore.loaded
    val needOutfit = folderId !in loadedBefore
    val needCof = cofId != null && cofId != folderId && cofId !in loadedBefore
    when {
        needOutfit && needCof -> {
            try {
                fetchInventoryFolders(listOf(folderId, cofId))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Retry the outfit folder and COF separately when the batched fetch fails so
                // a transient combined failure does not leave COF unloaded before mutation.
                if (folderId !in _inventory.value.loaded) {
                    try {
                        fetchInventoryFolder(folderId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = e.message ?: "Could not load outfit folder"
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitFolderLoadFailed(e.message?.takeIf { it.isNotBlank() })))
                        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                    }
                }
                if (cofId !in _inventory.value.loaded) {
                    val cofLoaded = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                        cofCoordinator.ensureCofLoaded(cofId)
                    }
                    if (requireCof && !cofLoaded) {
                        return failCofLoadBeforeOutfitMutation(folderId)
                    }
                }
            }
            if (requireCof && cofId !in _inventory.value.loaded) {
                val cofLoaded = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                    cofCoordinator.ensureCofLoaded(cofId)
                }
                if (!cofLoaded) {
                    return failCofLoadBeforeOutfitMutation(folderId)
                }
            }
        }

        needOutfit -> {
            try {
                fetchInventoryFolder(folderId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "Could not load outfit folder"
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitFolderLoadFailed(e.message?.takeIf { it.isNotBlank() })))
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
        }

        needCof -> {
            val cofLoaded = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                cofCoordinator.ensureCofLoaded(cofId)
            }
            if (requireCof && !cofLoaded) {
                return failCofLoadBeforeOutfitMutation(folderId)
            }
        }
    }
    return null
}

internal fun ViewerSession.planWearOutfitItems(
    inv: InventoryState,
    wearableItems: List<Pair<WearableType, InventoryItem>>,
    attachmentItems: List<InventoryItem>,
    gestureItems: List<InventoryItem>,
    replace: Boolean,
    sortWearablesByDescription: Boolean = true,
): WearOutfitPlan {
    val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
    val removedWearableIds = HashSet<UUID>()
    val lockedWearableTargetIds = HashSet<UUID>()
    val lockedWearableSlots = HashSet<WearableType>()
    if (replace) {
        // Preserve mandatory base body parts and RLVa-locked slots unless validly replaceable.
        for ((slot, existingList) in wornWearables.value) {
            if (existingList.isEmpty()) continue
            if (slot.isBodyPart) {
                updatedWearables[slot] = existingList.toMutableList()
            } else if (!rlva.canRemoveOutfit(slot.rlvaName)) {
                updatedWearables[slot] = existingList.toMutableList()
                lockedWearableSlots += slot
                for (existing in existingList) {
                    lockedWearableTargetIds += existing.itemId
                }
            } else {
                val part = attachmentRlvaGate.partitionDetachableWearables(existingList)
                if (part.locked.isNotEmpty()) {
                    updatedWearables[slot] = part.locked.toMutableList()
                    if (!slot.allowsMultipleLayers) lockedWearableSlots += slot
                    part.locked.forEach { lockedWearableTargetIds += it.itemId }
                }
                part.removable.forEach { removedWearableIds += it.itemId }
            }
        }
    } else {
        for ((slot, existingList) in wornWearables.value) {
            if (existingList.isNotEmpty()) {
                updatedWearables[slot] = existingList.toMutableList()
            }
        }
    }

    val hasItemFetchCap = hasItemFetchCapability()
    val appliedWearableEntries = mutableListOf<Pair<WearableType, InventoryItem>>()
    val appliedWearableItems = mutableListOf<InventoryItem>()
    var unresolvedWearables = 0
    var limitExceeded = false
    var rlvaBlockedCount = 0
    val orderedWearableItems = if (sortWearablesByDescription) {
        app.linkpoint.core.model.WearableLayerOrderCodec.sortBySlotOrder(
            entries = wearableItems,
            slotOf = { it.first },
            descriptionOf = { it.second.description },
        )
    } else {
        wearableItems
    }
    for ((slot, item) in orderedWearableItems) {
        val targetId = inv.linkTargetId(item)
        val resolved = inv.resolveItem(item)
        if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
            unresolvedWearables++
            continue
        }
        if (replace && slot in lockedWearableSlots) {
            rlvaBlockedCount++
            continue
        }
        val existingList = updatedWearables[slot].orEmpty()
        val resolvedAssetId = if (resolved.assetType == AT_LINK) {
            allWornWearables().firstOrNull { it.itemId == targetId }?.assetId?.takeUnless { it == Messages.NULL_UUID }
        } else {
            resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
        }
        val matchingExisting = existingList.firstOrNull { it.itemId == targetId }
        val effectiveAssetId = resolvedAssetId
            ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
        if (effectiveAssetId == null && (
                hasItemFetchCap ||
                    slot.isBodyPart ||
                    (!slot.allowsMultipleLayers && existingList.any { it.assetId != Messages.NULL_UUID }) ||
                    (matchingExisting != null && matchingExisting.assetId != Messages.NULL_UUID)
                )
        ) {
            unresolvedWearables++
            continue
        }
        val newWorn = WornWearable(
            wearableType = slot,
            itemId = targetId,
            assetId = effectiveAssetId ?: Messages.NULL_UUID,
            name = resolved.name.ifBlank { slot.label },
        )
        if (!slot.allowsMultipleLayers) {
            val replacedInSlot = existingList.map { it.itemId }.filter { it != targetId }
            if (!attachmentRlvaGate.canWearWearable(slot, listOf(item.id, targetId), replacedInSlot).isAllowed) {
                rlvaBlockedCount++
                continue
            }
            val alreadyInSlot = existingList.any { it.itemId == targetId }
            val currentTotal = updatedWearables.values.sumOf { it.size }
            val newTotal = currentTotal - replacedInSlot.size + if (alreadyInSlot) 0 else 1
            if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                limitExceeded = true
                continue
            }
            removedWearableIds += replacedInSlot
            val _ = removedWearableIds.remove(targetId)
            updatedWearables[slot] = mutableListOf(newWorn)
            appliedWearableEntries += slot to item
            appliedWearableItems += item
        } else {
            if (!attachmentRlvaGate.canWearWearable(slot, listOf(item.id, targetId)).isAllowed) {
                rlvaBlockedCount++
                continue
            }
            val alreadyInSlot = existingList.any { it.itemId == targetId }
            if (!alreadyInSlot && updatedWearables.values.sumOf { it.size } >= WearableType.MAX_WORN_WEARABLES) {
                limitExceeded = true
                continue
            }
            val _ = removedWearableIds.remove(targetId)
            val bucket = updatedWearables.getOrPut(slot) { mutableListOf() }
            val existingIdx = bucket.indexOfFirst { it.itemId == targetId }
            if (existingIdx >= 0) {
                bucket[existingIdx] = newWorn
            } else {
                bucket.add(newWorn)
            }
            appliedWearableEntries += slot to item
            appliedWearableItems += item
        }
    }

    val candidateAttachmentItems = mutableListOf<InventoryItem>()
    var unresolvedAttachments = 0
    for (item in attachmentItems) {
        when (wearingLinkResolver.resolve(item, inv)) {
            is WearingLinkResolution.Resolved,
            is WearingLinkResolution.NeedsFetch,
            -> candidateAttachmentItems += item

            is WearingLinkResolution.InTrash,
            is WearingLinkResolution.Broken,
            -> unresolvedAttachments++
        }
    }

    val validatedAttachmentItems = mutableListOf<InventoryItem>()
    var attachmentsBlockedByRlva = false
    for (item in candidateAttachmentItems) {
        val resolved = inv.resolveItem(item)
        val targetId = inv.linkTargetId(resolved)
        val attachDecision = attachmentRlvaGate.canAttachInventoryItem(
            itemId = item.id,
            targetId = targetId,
            intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
        )
        if (attachDecision.isAllowed) {
            validatedAttachmentItems += item
        } else {
            attachmentsBlockedByRlva = true
            rlvaBlockedCount++
        }
    }

    val validatedGestureItems = mutableListOf<InventoryItem>()
    var unresolvedGestures = 0
    for (item in gestureItems) {
        val resolved = inv.resolveItem(item)
        if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
            unresolvedGestures++
            continue
        }
        if (resolved.assetType == AT_LINK) {
            unresolvedGestures++
            continue
        }
        val assetId = resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
        if (assetId == null) {
            unresolvedGestures++
            continue
        }
        validatedGestureItems += item
    }

    return WearOutfitPlan(
        updatedWearables = updatedWearables,
        removedWearableIds = removedWearableIds,
        lockedWearableTargetIds = lockedWearableTargetIds,
        appliedWearableEntries = appliedWearableEntries,
        appliedWearableItems = appliedWearableItems,
        validatedAttachmentItems = validatedAttachmentItems,
        validatedGestureItems = validatedGestureItems,
        unresolvedWearables = unresolvedWearables,
        totalUnresolved = unresolvedWearables + unresolvedAttachments + unresolvedGestures,
        limitExceeded = limitExceeded,
        rlvaBlockedCount = rlvaBlockedCount,
        attachmentsBlockedByRlva = attachmentsBlockedByRlva,
    )
}

private fun ViewerSession.failEmptyWearOutfitPlan(
    plan: WearOutfitPlan,
    totalUnresolved: Int = plan.totalUnresolved,
    limitExceeded: Boolean = plan.limitExceeded,
): OutfitActionResult {
    if (totalUnresolved > 0) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = "Skipped $totalUnresolved broken outfit link${if (totalUnresolved == 1) "" else "s"}",
                typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(totalUnresolved),
                reasonCode = ViewerNotice.REASON_BROKEN_OUTFIT_LINKS,
            ),
        )
        if (plan.unresolvedWearables > 0) {
            requestAgentWearables()
        }
    }
    if (plan.rlvaBlockedCount > 0) {
        val msg = "Outfit changes are restricted by RLVa"
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
        return OutfitActionResult.BlockedByRlva(msg).withNoticeAlreadyEmitted()
    }
    val msg = when {
        totalUnresolved > 0 -> "Outfit folder has no valid wearable items"
        limitExceeded -> "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once"
        else -> "Outfit folder contains no wearable items"
    }
    if (limitExceeded) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = msg,
                typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                expectedUserError = true,
            ),
        )
    }
    val noticeEmitted = totalUnresolved > 0 || limitExceeded
    return if (noticeEmitted) {
        OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
    } else {
        OutfitActionResult.Failed(msg)
    }
}

private fun ViewerSession.emitNonFatalWearOutfitPlanNotices(
    totalUnresolved: Int,
    limitExceeded: Boolean,
    attachmentsBlockedByRlva: Boolean,
) {
    if (totalUnresolved > 0) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = "Skipped $totalUnresolved broken outfit link${if (totalUnresolved == 1) "" else "s"}",
                typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(totalUnresolved),
                reasonCode = ViewerNotice.REASON_BROKEN_OUTFIT_LINKS,
            ),
        )
    }
    if (limitExceeded) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                expectedUserError = true,
            ),
        )
    }
    if (attachmentsBlockedByRlva) {
        _notices.tryEmit(ViewerNotice.Error("Outfit changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaOutfitRestricted))
    }
}

private suspend fun ViewerSession.wearOutfitFolderResultPhase1(
    folderId: UUID,
    replace: Boolean,
    invBefore: InventoryState,
    cofId: UUID?,
    isLibrarySourceFolder: Boolean,
    includeGestures: Boolean = true,
): WearOutfitPhase1Result {
    ensureOutfitAndCofLoaded(folderId, cofId, invBefore, requireCof = replace)?.let {
        return WearOutfitPhase1Result.Completed(it)
    }

    val resolvedContents = outfitFolderResolver.resolve(folderId)
    if (replace && cofId != null) {
        val cofLinks = _inventory.value.items[cofId].orEmpty().filter { it.assetType == AT_LINK }
        if (cofLinks.isNotEmpty()) {
            ensureLinkTargetsLoaded(cofLinks)
        }
    }

    val inv = _inventory.value
    val wearableItems = resolvedContents.wearableItems
    val attachmentItems = resolvedContents.attachmentItems
    val gestureItems = if (includeGestures) resolvedContents.gestureItems else emptyList()
    if (resolvedContents.rawItemCount == 0) {
        val clothingAllowed = if (replace) rlva.canModifyOutfit() else rlva.canAddOutfit()
        if (!clothingAllowed) {
            val msg = "Outfit changes are restricted by RLVa"
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
            return WearOutfitPhase1Result.Completed(OutfitActionResult.BlockedByRlva(msg).withNoticeAlreadyEmitted())
        }
        return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Outfit folder is empty"))
    }
    if (wearableItems.isEmpty() && attachmentItems.isEmpty() && gestureItems.isEmpty()) {
        return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Outfit folder contains no wearable items"))
    }
    if ((replace || wearableItems.isNotEmpty()) && !wornWearablesStore.isSyncedFromServer) {
        if (wearablesRequestSent.compareAndSet(false, true)) {
            circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
        }
        return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Syncing current wearables from server; try again in a moment"))
    }

    val plan = planWearOutfitItems(
        inv = inv,
        wearableItems = wearableItems,
        attachmentItems = attachmentItems,
        gestureItems = gestureItems,
        replace = replace,
    )
    if (plan.totalValidated == 0) {
        return WearOutfitPhase1Result.Completed(failEmptyWearOutfitPlan(plan))
    }

    val needsLibraryMaterialization = isLibrarySourceFolder || containsLibraryItems(
        inv = inv,
        wearableEntries = plan.appliedWearableEntries,
        attachmentItems = plan.validatedAttachmentItems,
        gestureItems = plan.validatedGestureItems,
    )
    if (needsLibraryMaterialization) {
        val sourceFolderName = inv.folders[folderId]?.name?.trim().takeUnless { it.isNullOrBlank() }
            ?: if (isLibrarySourceFolder) "Library Outfit" else "Outfit"
        val personalParentId = if (isLibrarySourceFolder) {
            val parentId = inv.personalSystemFolderId(48)
                ?: inv.rootId?.takeUnless { it == Messages.NULL_UUID || inv.isLibraryFolder(it) }
            if (parentId == null) {
                val msg = "Personal inventory is not ready yet; try again in a moment."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.PersonalInventoryNotReady))
                return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
            }
            parentId
        } else {
            null
        }
        return WearOutfitPhase1Result.NeedsLibraryMaterialization(
            sourceFolderName = sourceFolderName,
            personalParentId = personalParentId,
            wearableEntries = plan.appliedWearableEntries,
            attachmentItems = plan.validatedAttachmentItems,
            gestureItems = plan.validatedGestureItems,
            totalUnresolved = plan.totalUnresolved,
            limitExceeded = plan.limitExceeded,
            attachmentsBlockedByRlva = plan.attachmentsBlockedByRlva,
        )
    }

    emitNonFatalWearOutfitPlanNotices(
        totalUnresolved = plan.totalUnresolved,
        limitExceeded = plan.limitExceeded,
        attachmentsBlockedByRlva = plan.attachmentsBlockedByRlva,
    )
    return WearOutfitPhase1Result.Completed(
        applyWearOutfitPlan(
            cofId = cofId,
            effectiveBaseFolderId = folderId,
            isLibrarySourceFolder = false,
            replace = replace,
            plan = plan,
            includeGestures = includeGestures,
        ),
    )
}

private suspend fun ViewerSession.applyWearOutfitPlan(
    cofId: UUID?,
    effectiveBaseFolderId: UUID,
    isLibrarySourceFolder: Boolean,
    replace: Boolean,
    plan: WearOutfitPlan,
    includeGestures: Boolean = true,
): OutfitActionResult {
    if (replace && cofId != null) {
        ensureCofReadyForOutfitMutation(
            folderId = effectiveBaseFolderId,
            cofId = cofId,
        )?.let { return it }
    }
    val activeInv = _inventory.value
    val updatedWearables = plan.updatedWearables
    val removedWearableIds = plan.removedWearableIds
    val lockedWearableTargetIds = plan.lockedWearableTargetIds
    val effectiveWearableItems = plan.appliedWearableItems
    val effectiveAttachmentItems = plan.validatedAttachmentItems
    val effectiveGestureItems = plan.validatedGestureItems

    val incomingTargetIds = (
        effectiveWearableItems.map { activeInv.linkTargetId(it) } +
            effectiveAttachmentItems.map { activeInv.linkTargetId(it) } +
            effectiveGestureItems.map { activeInv.linkTargetId(it) }
        ).toSet()
    val detachedAttachmentTargetIds = HashSet<UUID>()
    if (replace) {
        val attachmentsToDetach = LinkedHashSet<UUID>()
        val gesturesToDeactivate = LinkedHashSet<UUID>()
        if (cofId != null) {
            val existingCof = activeInv.items[cofId].orEmpty()
            for (cofEntry in existingCof) {
                val cofTargetId = activeInv.linkTargetId(cofEntry)
                val cofEffType = activeInv.effectiveAssetType(cofEntry)
                if (cofEntry.assetType != AT_LINK_FOLDER &&
                    !isBodyPartItem(cofEntry, activeInv) &&
                    cofTargetId !in incomingTargetIds &&
                    cofTargetId != Messages.NULL_UUID
                ) {
                    when (cofEffType) {
                        6, 49 -> attachmentsToDetach += cofTargetId
                        AT_GESTURE -> if (includeGestures) gesturesToDeactivate += cofTargetId
                    }
                }
            }
        }
        if (includeGestures) {
            for (gesture in _activeGestures.value) {
                val targetId = activeInv.findItem(gesture.itemId)?.let { activeInv.linkTargetId(it) } ?: gesture.itemId
                if (gesture.itemId != Messages.NULL_UUID &&
                    targetId != Messages.NULL_UUID &&
                    targetId !in incomingTargetIds &&
                    gesture.itemId !in incomingTargetIds
                ) {
                    gesturesToDeactivate += gesture.itemId
                    if (targetId != gesture.itemId) {
                        gesturesToDeactivate += targetId
                    }
                }
            }
        }
        for (attachedId in attachmentStateReconciler.snapshotAttachedItemIds()) {
            val targetId = activeInv.findItem(attachedId)?.let { activeInv.linkTargetId(it) } ?: attachedId
            if (targetId != Messages.NULL_UUID && targetId !in incomingTargetIds) {
                attachmentsToDetach += targetId
            }
        }
        val selfObj = scene.findByFullId(agentId)
        val sceneOnlyLocalIdsToDetach = ArrayList<Long>()
        val sceneOnlySeenLocalIds = HashSet<Long>()
        val sceneOnlyRlvaReleaseIds = LinkedHashSet<UUID>()
        val sceneOnlyExcludedItemIds = HashSet<UUID>()
        val sceneOnlyDetachedTrackerIds = LinkedHashSet<UUID>()
        if (selfObj != null) {
            val liveAttachments = scene.bodyAttachmentsOf(selfObj.localId) + scene.wornHudCandidates(selfObj.localId)
            for (obj in liveAttachments) {
                if (obj.parentId != selfObj.localId || obj.attachmentPoint <= 0) continue
                val attachItemId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
                if (obj.isTemporaryOnRez || attachItemId == null) {
                    val objFullId = obj.fullId?.takeUnless { it == Messages.NULL_UUID }
                    if (objFullId != null) {
                        sceneOnlyExcludedItemIds += objFullId
                        activeInv.findItem(objFullId)?.let { sceneOnlyExcludedItemIds += activeInv.linkTargetId(it) }
                    }
                    if (attachItemId != null) {
                        sceneOnlyExcludedItemIds += attachItemId
                        activeInv.findItem(attachItemId)?.let { sceneOnlyExcludedItemIds += activeInv.linkTargetId(it) }
                    }
                    if (attachmentRlvaGate.canDetachSceneObject(obj.localId).isAllowed) {
                        if (sceneOnlySeenLocalIds.add(obj.localId)) {
                            sceneOnlyLocalIdsToDetach.add(obj.localId)
                            sceneOnlyRlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(obj, obj))
                            if (objFullId != null) {
                                sceneOnlyDetachedTrackerIds.addAll(expandAttachmentItemIds(setOf(objFullId)))
                            }
                            if (attachItemId != null) {
                                sceneOnlyDetachedTrackerIds.addAll(expandAttachmentItemIds(setOf(attachItemId)))
                            }
                        }
                    }
                    continue
                }
                val targetId = activeInv.findItem(attachItemId)?.let { activeInv.linkTargetId(it) } ?: attachItemId
                if (targetId != Messages.NULL_UUID && targetId !in incomingTargetIds) {
                    attachmentsToDetach += targetId
                }
            }
        }
        if (sceneOnlyExcludedItemIds.isNotEmpty()) {
            attachmentsToDetach.removeAll(sceneOnlyExcludedItemIds)
        }
        if (sceneOnlyLocalIdsToDetach.isNotEmpty()) {
            val c = circuit!!
            for (chunk in chunkObjectDetachIds(sceneOnlyLocalIdsToDetach)) {
                c.send(Messages.objectDetach(agentId, sessionId, chunk))
            }
            attachmentStateReconciler.recordDetach(
                idsToClear = sceneOnlyDetachedTrackerIds,
                recordOptimisticCofRemoval = false,
                localIdsToClear = sceneOnlyLocalIdsToDetach,
            )
            if (sceneOnlyRlvaReleaseIds.isNotEmpty()) {
                releaseRlvaObjectsAndDispatch(sceneOnlyRlvaReleaseIds, publishOnlyWhenEnabled = true)
            } else if (rlva.enabled) {
                publishRlvaRestrictionsState()
            }
        }
        for (detachTargetId in attachmentsToDetach) {
            val pointName = resolveAttachmentPointName(detachTargetId).orEmpty()
            val detachResult = detachInventoryItemInternal(
                itemId = detachTargetId,
                attachmentPointName = pointName,
                syncCof = false,
                recordOptimisticCofRemoval = cofId != null,
            )
            if (detachResult.isSuccess) {
                detachedAttachmentTargetIds += detachTargetId
            }
        }
        if (gesturesToDeactivate.isNotEmpty()) {
            deactivateGesturesBatch(gesturesToDeactivate, syncCof = false)
        }
    }

    val attachmentBudget = BatchAttachmentBudgeter.budget(
        candidates = effectiveAttachmentItems,
        occupancy = attachmentOccupancySnapshot(),
        canonicalIdOf = { activeInv.linkTargetId(it) },
        allIdsOf = { item -> setOf(item.id, activeInv.linkTargetId(item)) },
    )
    val budgetedAttachmentItems = attachmentBudget.admitted
    val attachmentLimitMsg = if (attachmentBudget.limitExceeded) {
        emitBatchAttachmentLimitNotice(attachmentBudget)
    } else {
        null
    }
    if (attachmentLimitMsg != null &&
        effectiveWearableItems.isEmpty() &&
        budgetedAttachmentItems.isEmpty() &&
        effectiveGestureItems.isEmpty() &&
        removedWearableIds.isEmpty() &&
        detachedAttachmentTargetIds.isEmpty()
    ) {
        return OutfitActionResult.AttachmentLimitReached(
            currentCount = attachmentBudget.projectedWornCount,
            maxCount = attachmentBudget.maxAttachments,
            detail = attachmentLimitMsg,
        ).withNoticeAlreadyEmitted()
    }
    val keptTargetIds = if (attachmentBudget.limitExceeded) {
        (
            effectiveWearableItems.map { activeInv.linkTargetId(it) } +
                budgetedAttachmentItems.map { activeInv.linkTargetId(it) } +
                effectiveGestureItems.map { activeInv.linkTargetId(it) }
            ).toSet()
    } else {
        incomingTargetIds
    }

    val initialLayerPlan = WearableLayerOrderPlanner.plan(updatedWearables)
    var stackableOrderDescriptions = initialLayerPlan.descriptionsByTargetId
    var committedStackableOrder = initialLayerPlan.orderedTargetIdsBySlot
    val touchedWearableSlots = plan.appliedWearableEntries.mapTo(HashSet()) { it.first }
    var totalApplied = 0
    val folder = _inventory.value.folders[effectiveBaseFolderId]
    val appliedAttachmentItems = mutableListOf<InventoryItem>()
    var appliedGestureItems: List<InventoryItem> = emptyList()
    val currentInv = _inventory.value
    val baseOutfitUpdate = if (replace) {
        val validBaseFolder = folder?.takeUnless {
            currentInv.isLibraryFolder(it.id) ||
                currentInv.isCurrentOutfitFolder(it.id) ||
                it.typeDefault == 14 ||
                it.id == currentInv.trashFolderId() ||
                currentInv.isFolderInTrash(it.id)
        }
        if (validBaseFolder != null) {
            CofSyncCoordinator.BaseOutfitUpdate.Replace(validBaseFolder)
        } else {
            CofSyncCoordinator.BaseOutfitUpdate.Clear
        }
    } else {
        CofSyncCoordinator.BaseOutfitUpdate.Preserve
    }
    val optimisticCofAddIds = LinkedHashSet<UUID>()
    var cofLoaded = true
    val cofSyncOk = try {
        runGuardedWearableLayerOrderMutation(
            stackableOrderBySlot = committedStackableOrder,
            guardLayerOrder = committedStackableOrder.isNotEmpty() || touchedWearableSlots.any { it.allowsMultipleLayers },
            triggerSync = true,
            mutateLocalState = {
                if (effectiveWearableItems.isNotEmpty() || removedWearableIds.isNotEmpty()) {
                    val invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.forWearOutfit(
                        replace = replace,
                        touchedSlots = touchedWearableSlots,
                        appliedStackableItemIds = plan.appliedWearableEntries.asSequence()
                            .filter { (slot, _) -> slot.allowsMultipleLayers }
                            .flatMap { (_, item) -> sequenceOf(item.id, activeInv.linkTargetId(item)) }
                            .filter { it != Messages.NULL_UUID }
                            .toSet(),
                    )
                    val snapshot = commitWearableUpdateAndTransmit(invalidationPolicy = invalidationPolicy) { current ->
                        if (replace) {
                            updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
                        } else {
                            val merged = LinkedHashMap(current)
                            for (slot in touchedWearableSlots) {
                                val layers = updatedWearables[slot].orEmpty()
                                if (layers.isEmpty()) merged.remove(slot) else merged[slot] = layers.toList()
                            }
                            merged
                        }
                    }
                    val committedPlan = WearableLayerOrderPlanner.plan(snapshot)
                    stackableOrderDescriptions = committedPlan.descriptionsByTargetId
                    committedStackableOrder = committedPlan.orderedTargetIdsBySlot
                }

                if (budgetedAttachmentItems.isNotEmpty()) {
                    appliedAttachmentItems += budgetedAttachmentItems
                    optimisticCofAddIds += transmitBatchAttachments(
                        budgetedAttachmentItems,
                        activeInv,
                        recordOptimisticCofAdds = true,
                    )
                }

                appliedGestureItems = if (effectiveGestureItems.isNotEmpty()) {
                    activateGesturesBatch(effectiveGestureItems, syncCof = false)
                } else {
                    emptyList()
                }

                totalApplied = effectiveWearableItems.size + appliedAttachmentItems.size + appliedGestureItems.size
            },
            cofMutation = {
                var removeOutcome = CofMutationOutcome.NO_OP_SUCCESS
                if (replace && cofId != null) {
                    if (cofCoordinator.ensureCofLoaded(cofId)) {
                        val freshInv = _inventory.value
                        val staleLinkIds = buildList {
                            for (cofEntry in freshInv.items[cofId].orEmpty()) {
                                val cofTargetId = freshInv.linkTargetId(cofEntry)
                                val validatedTargetId = freshInv.validatedLinkTargetId(cofEntry)
                                val cofEffType = freshInv.effectiveAssetType(cofEntry)
                                val cofIsBodyPart = isBodyPartItem(cofEntry, freshInv)
                                val cofSlot = resolveWearableSlot(cofEntry, freshInv)
                                val isUnresolvedAmbiguousWearable = freshInv.isUnresolvedAmbiguousWearableLink(cofEntry)
                                val confirmedMissingTargetId =
                                    validatedTargetId?.takeIf {
                                        cofEntry.assetType == AT_LINK &&
                                            it in confirmedMissingInventoryItemIds &&
                                            freshInv.findItem(it) == null
                                    }
                                when {
                                    // Delegate AT_LINK_FOLDER updates to cofCoordinator.syncAddItems
                                    // via baseOutfitUpdate so matching links are preserved and stale
                                    // links are only deleted after a replacement link succeeds.
                                    cofEntry.assetType == AT_LINK_FOLDER -> Unit

                                    // Purge broken AT_LINK entries (null/zero target or cyclic chain).
                                    cofEntry.assetType == AT_LINK && validatedTargetId == null -> add(cofEntry.id)

                                    // Never remove mandatory base body parts without explicit replacement.
                                    cofIsBodyPart -> Unit

                                    // Keep active link IDs intact when carried over.
                                    cofTargetId in keptTargetIds -> Unit

                                    // Protect unresolved zero-flag wearable links unless server wearables
                                    // are synced and live worn state confirms the entry is not a body part,
                                    // or the target is already confirmed missing from inventory.
                                    confirmedMissingTargetId == null &&
                                        isUnresolvedAmbiguousWearable &&
                                        (!wornWearablesStore.isSyncedFromServer || cofIsBodyPart) -> Unit

                                    cofSlot != null || cofEffType == 5 -> {
                                        val slotLocked = (cofSlot != null && !rlva.canRemoveOutfit(cofSlot.rlvaName)) ||
                                            (cofSlot == null && !rlva.canRemoveOutfit()) ||
                                            cofTargetId in lockedWearableTargetIds ||
                                            !attachmentRlvaGate.canDetachSharedFolderItem(listOf(cofEntry.id, cofTargetId)).isAllowed ||
                                            !attachmentRlvaGate.canDetachUnsharedItem(listOf(cofEntry.id, cofTargetId), slot = cofSlot).isAllowed
                                        if (!slotLocked) {
                                            add(cofEntry.id)
                                        }
                                    }

                                    cofEffType == 6 || cofEffType == 49 -> {
                                        val isDetached =
                                            cofTargetId != Messages.NULL_UUID &&
                                                cofTargetId in detachedAttachmentTargetIds
                                        val canPurgeConfirmedMissing =
                                            confirmedMissingTargetId != null &&
                                                attachmentRlvaGate.canDetachInventoryItem(
                                                    itemId = cofEntry.id,
                                                    targetId = confirmedMissingTargetId,
                                                    rawPointName = resolveAttachmentPointName(confirmedMissingTargetId).orEmpty(),
                                                ).isAllowed
                                        if (isDetached || canPurgeConfirmedMissing) {
                                            add(cofEntry.id)
                                        }
                                    }

                                    cofEffType == AT_GESTURE -> if (includeGestures) add(cofEntry.id)

                                    // Purge remaining unclassified (raw AT_LINK) and non-outfit AT_LINK entries.
                                    cofEntry.assetType == AT_LINK -> add(cofEntry.id)
                                }
                            }
                        }
                        if (staleLinkIds.isNotEmpty()) {
                            removeOutcome = cofCoordinator.removeLinksByIds(cofId, staleLinkIds)
                        }
                    } else {
                        cofLoaded = false
                        removeOutcome = CofMutationOutcome.NO_OP_FAILURE
                    }
                }
                if (!cofLoaded) {
                    CofMutationOutcome.NO_OP_FAILURE
                } else {
                    val addOutcome = cofCoordinator.syncAddItems(
                        itemsToLink = effectiveWearableItems + appliedAttachmentItems + appliedGestureItems,
                        replacedItemIds = removedWearableIds,
                        baseOutfitUpdate = baseOutfitUpdate,
                        wearableOrderDescriptions = stackableOrderDescriptions,
                    )
                    removeOutcome.combine(addOutcome)
                }
            },
            resolveStackableOrderAfterMutation = { committedStackableOrder },
        )
    } finally {
        attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
    }

    val folderName = folder?.name ?: "Outfit"
    if (!cofSyncOk) {
        val cofReason = SystemChatReason.CofSyncFailedForFolder(folderName)
        val msg = cofReason.toDiagnosticEnglish()
        system(cofReason)
        if (!cofLoaded || cofId == null) {
            val _ = _notices.tryEmit(
                ViewerNotice.Error(
                    msg,
                    typedReason = SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.LOAD_BEFORE_UPDATE),
                ),
            )
        }
        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
    }
    if (totalApplied == 0 && attachmentLimitMsg != null) {
        return OutfitActionResult.AttachmentLimitReached(
            currentCount = attachmentBudget.projectedWornCount,
            maxCount = attachmentBudget.maxAttachments,
            detail = attachmentLimitMsg,
        ).withNoticeAlreadyEmitted()
    }
    return if (isLibrarySourceFolder) {
        val copyReason = SystemChatReason.CopiedLibraryOutfitAndApplied(
            folderName = folderName,
            itemCount = totalApplied,
            replace = replace,
        )
        system(copyReason)
        OutfitActionResult.Success(
            itemCount = totalApplied,
            detail = copyReason.toDiagnosticEnglish(),
            systemReason = copyReason,
        )
    } else {
        system(SystemChatReason.AppliedOutfit(folderName, totalApplied))
        val appliedShort = SystemChatReason.AppliedOutfitShort(folderName)
        OutfitActionResult.Success(
            itemCount = totalApplied,
            detail = appliedShort.toDiagnosticEnglish(),
            systemReason = appliedShort,
        )
    }
}
