package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import java.util.UUID

/** Primary single-tap behavior on an [InventoryItem]. */
internal fun InventoryActionLogic.primaryTapDecisionImpl(item: InventoryItem): InventoryPrimaryTapDecision {
    if (item.assetType == ASSET_CALLING_CARD) {
        val creatorId = item.creatorId
        if (creatorId.mostSignificantBits == 0L && creatorId.leastSignificantBits == 0L) {
            return InventoryPrimaryTapDecision.OPEN_ACTION_SHEET
        }
    }
    return primaryTapDecisionForType(item.assetType)
}

/** Primary single-tap behavior on an [InventoryItem], following loaded `AT_LINK` and `AT_LINK_FOLDER` targets. */
internal fun InventoryActionLogic.primaryTapDecisionImpl(state: InventoryState, item: InventoryItem): InventoryPrimaryTapDecision {
    if (state.isItemInTrash(item)) {
        return InventoryPrimaryTapDecision.OPEN_ACTION_SHEET
    }
    if (state.resolveLinkedFolderId(item) != null) {
        return InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER
    }
    val resolved = state.resolveItem(item)
    if (resolved.assetType == ASSET_CALLING_CARD && callingCardRecipientId(state, item) == null) {
        return InventoryPrimaryTapDecision.OPEN_ACTION_SHEET
    }
    return primaryTapDecisionForType(resolved.assetType)
}

internal fun InventoryActionLogic.primaryTapDecisionForType(assetType: Int): InventoryPrimaryTapDecision = when (assetType) {
    ASSET_LANDMARK -> InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM
    ASSET_NOTECARD -> InventoryPrimaryTapDecision.OPEN_NOTECARD_READER
    ASSET_TEXTURE -> InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW
    ASSET_SCRIPT -> InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR
    ASSET_MATERIAL -> InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR
    ASSET_SOUND -> InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW
    ASSET_ANIMATION -> InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW
    ASSET_CALLING_CARD -> InventoryPrimaryTapDecision.OPEN_CALLING_CARD_PROFILE
    else -> InventoryPrimaryTapDecision.OPEN_ACTION_SHEET
}

/** True when the current region advertises `UpdateMaterialAgentInventory` for standalone PBR material authoring. */
internal fun InventoryActionLogic.hasUpdateMaterialCapabilityImpl(capabilities: Map<String, String>): Boolean = !capabilities["UpdateMaterialAgentInventory"].isNullOrBlank()

/** Formats an audio duration in milliseconds as `m:ss`, or `"—"` if unknown or non-positive. */
internal fun InventoryActionLogic.formatAudioDurationImpl(durationMs: Long): String {
    if (durationMs <= 0L) return "—"
    val totalSeconds = ((durationMs + 500L) / 1000L).coerceAtLeast(1L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

/**
 * Returns `true` when [folder] can be worn, added to, or removed from the avatar's outfit.
 *
 * Excludes the Trash root folder, any folder inside Trash, and Current Outfit (or any
 * descendant of Current Outfit), while allowing both personal folders and read-only Library
 * folders.
 */
internal fun InventoryActionLogic.canWearFolderImpl(
    state: InventoryState,
    folder: InventoryFolder,
): Boolean {
    val trashId = state.trashFolderId()
    val isTrashRoot = folder.typeDefault == FOLDER_TYPE_TRASH || (trashId != null && folder.id == trashId)
    val isCurrentOutfit = folder.typeDefault == 46 || state.isCurrentOutfitFolder(folder.id)
    return !isTrashRoot &&
        !state.isFolderInTrash(folder.id) &&
        !isCurrentOutfit
}

/**
 * Computes which organization, sharing, and properties actions are permitted for [target]:
 * - Protected system folders (`typeDefault != -1 && typeDefault != 47`, or `rootId`) can NEVER
 *   be renamed, moved, deleted, or shared.
 * - Items require `PERM_TRANSFER` (`0x00002000L`) and must not be links or in Trash to share;
 *   no-copy transferable items flag [InventoryActionCapabilities.requiresNoCopyTransferConfirm].
 * - Deleting user folders or items moves them to Trash first when Trash exists and they are not
 *   already in Trash; permanent deletion is only offered (with confirmation) once in Trash or
 *   when the grid has no Trash folder.
 * - Giving an item to another resident requires transfer permission (`PERM_TRANSFER = 0x2000L`),
 *   excludes links, and excludes items in Trash.
 */
internal fun InventoryActionLogic.capabilitiesForImpl(
    state: InventoryState,
    target: InventoryTarget,
    rlvaAllowsRez: Boolean = true,
    rlvaAllowsShare: Boolean = true,
    activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
    isSecondLifeGrid: Boolean = true,
    allowNoCopyRestoreToWorld: Boolean = false,
): InventoryActionCapabilities {
    val trashId = state.trashFolderId()
    val lostAndFoundId = state.lostAndFoundFolderId()
    return when (target) {
        is InventoryTarget.Folder -> {
            val folder = target.folder
            if (state.isLibraryFolder(folder.id)) {
                return InventoryActionCapabilities(
                    isProtectedSystemFolder = true,
                    isTrashRootFolder = false,
                    isLostAndFoundRootFolder = false,
                    canCreateSubfolder = false,
                    canRename = false,
                    canMove = false,
                    canCopy = false,
                    canCreateLink = false,
                    canRestoreFromTrash = false,
                    canMoveToTrash = false,
                    canDeletePermanentlyWithConfirm = false,
                    canEmptyTrashWithConfirm = false,
                    canEmptyLostAndFoundWithConfirm = false,
                    canShare = false,
                    requiresNoCopyTransferConfirm = false,
                    canViewProperties = false,
                    canUseItemActions = false,
                )
            }
            val isSystemProtected = state.isSystemProtectedFolder(folder.id)
            val isUserProtected = state.isUserProtectedFolder(folder.id)
            val hasProtectedAncestor = state.firstProtectedAncestor(folder.id) != null
            val hasProtectedDescendant = state.hasProtectedDescendant(folder.id)
            val mutationBlocked = isSystemProtected || isUserProtected || hasProtectedAncestor || hasProtectedDescendant
            val canToggleProtection = isUserProtected || state.canToggleUserProtection(folder.id)
            val isTrashRoot = folder.typeDefault == 14 || (trashId != null && folder.id == trashId)
            val isLostAndFoundRoot =
                folder.typeDefault == FOLDER_TYPE_LOST_AND_FOUND || (lostAndFoundId != null && folder.id == lostAndFoundId)
            val inTrash = state.isFolderInTrash(folder.id)
            val inTrashSubtree = isTrashRoot || inTrash
            val inCurrentOutfit = state.isCurrentOutfitFolder(folder.id)
            val hasWornDescendant = activeWornItemIds.isNotEmpty() && state.hasWornDescendant(folder.id, activeWornItemIds)
            val hasWornNoCopyDescendant =
                activeWornItemIds.isNotEmpty() && state.hasWornNoCopyDescendant(folder.id, activeWornItemIds)
            var hasUnshareableDescendant = false
            var hasNoCopyDescendant = false
            var hasUnloadedDescendant = false
            if (!mutationBlocked && !inTrash && !isTrashRoot && !inCurrentOutfit) {
                val subtreeIds = state.subtreeFolderIds(folder.id)
                for (fid in subtreeIds) {
                    if (fid !in state.loaded) {
                        hasUnloadedDescendant = true
                    }
                    val folderItems = state.items[fid] ?: continue
                    for (item in folderItems) {
                        if (item.isLink || !item.canOwnerTransfer) {
                            hasUnshareableDescendant = true
                            break
                        }
                        if (!item.canOwnerCopy) {
                            hasNoCopyDescendant = true
                        }
                    }
                    if (hasUnshareableDescendant) break
                }
            }
            val canShareFolder =
                rlvaAllowsShare && !mutationBlocked && !inTrash && !isTrashRoot && !inCurrentOutfit && !hasUnshareableDescendant && !hasWornNoCopyDescendant
            val myOutfitsId = state.personalSystemFolderId(FOLDER_TYPE_MY_OUTFITS)
            val inMyOutfits = myOutfitsId != null && state.isInSubtree(folder.id, myOutfitsId)
            val isOutfitFolder = folder.typeDefault == FOLDER_TYPE_OUTFIT
            val parentId = folder.parentId
            val hasValidUngroupParent = parentId != null &&
                folder.id != state.rootId &&
                state.isValidDestinationFolder(destinationFolderId = parentId, allowTrash = false)
            val canUngroupFolder =
                !mutationBlocked &&
                    !inTrashSubtree &&
                    !inCurrentOutfit &&
                    !isOutfitFolder &&
                    !inMyOutfits &&
                    trashId != null &&
                    hasValidUngroupParent
            InventoryActionCapabilities(
                isProtectedSystemFolder = isSystemProtected,
                isUserProtectedFolder = isUserProtected,
                hasProtectedAncestor = hasProtectedAncestor,
                hasProtectedDescendant = hasProtectedDescendant,
                canToggleProtection = canToggleProtection,
                isTrashRootFolder = isTrashRoot,
                isLostAndFoundRootFolder = isLostAndFoundRoot,
                canCreateSubfolder = !inTrashSubtree && !inCurrentOutfit,
                canRename = !mutationBlocked && !inCurrentOutfit,
                canMove = !mutationBlocked && !inCurrentOutfit,
                canCopy = false,
                canCreateLink = false,
                canRestoreFromTrash = !mutationBlocked && !inCurrentOutfit && inTrash,
                canMoveToTrash = !mutationBlocked && !inCurrentOutfit && trashId != null && !inTrash && !isTrashRoot,
                canDeletePermanentlyWithConfirm = !mutationBlocked && !inCurrentOutfit && !hasWornDescendant && (inTrash || trashId == null),
                canEmptyTrashWithConfirm = isTrashRoot && !hasWornDescendant,
                canEmptyLostAndFoundWithConfirm = isLostAndFoundRoot && !hasWornDescendant,
                canShare = canShareFolder,
                requiresNoCopyTransferConfirm = canShareFolder && hasNoCopyDescendant,
                hasUnloadedShareSubtree = canShareFolder && hasUnloadedDescendant,
                canViewProperties = false,
                canUseItemActions = false,
                canFindAllLinks = !isTrashRoot && !isLostAndFoundRoot && !inTrash && !inCurrentOutfit && folder.id != state.rootId,
                canReplaceLinks = false,
                canCleanupBrokenLinks = !isTrashRoot && !isLostAndFoundRoot && !inTrash && !inCurrentOutfit,
                canUngroup = canUngroupFolder,
            )
        }

        is InventoryTarget.Item -> {
            val item = target.item
            val isFolderLink = item.assetType == ASSET_LINK_FOLDER
            val canCopyAssetUuid = resolveCopyableAssetUuidImpl(state, item) != null
            val effType = state.effectiveAssetType(item)
            val isRezzableType = effType == ASSET_OBJECT || effType == ASSET_MESH
            if (state.isLibraryItem(item)) {
                return InventoryActionCapabilities(
                    isProtectedSystemFolder = false,
                    isTrashRootFolder = false,
                    canCreateSubfolder = false,
                    canRename = false,
                    canMove = false,
                    canCopy = !item.isLink,
                    canCreateLink = state.canCreateLinkTo(item),
                    canRestoreFromTrash = false,
                    canMoveToTrash = false,
                    canDeletePermanentlyWithConfirm = false,
                    canEmptyTrashWithConfirm = false,
                    canShare = false,
                    requiresNoCopyTransferConfirm = false,
                    canViewProperties = true,
                    canCopyAssetUuid = canCopyAssetUuid,
                    canUseItemActions = true,
                    canRez = isRezzableType && rlvaAllowsRez,
                    canFindOriginal = item.isLink,
                    canFindAllLinks = true,
                    canReplaceLinks = !isFolderLink,
                    canCleanupBrokenLinks = false,
                )
            }
            val inTrash = state.isItemInTrash(item)
            val inTrashOrTargetInTrash = state.isItemOrTargetInTrash(item)
            val inCurrentOutfit = state.isItemInCurrentOutfit(item)
            val inProtectedSubtree = state.isItemInUserProtectedSubtree(item)
            val isActivelyWorn = item.id in activeWornItemIds
            val isActivelyWornNoCopy = isActivelyWorn && !item.canOwnerCopy
            val transferable =
                rlvaAllowsShare && !inCurrentOutfit && !inProtectedSubtree && !inTrash && !item.isLink && item.canOwnerTransfer && !isActivelyWornNoCopy
            val resolvedItem = state.resolveItem(item)
            val resolvedNoCopyDepartureBlocked = !resolvedItem.canOwnerCopy && (
                state.isItemInUserProtectedSubtree(resolvedItem) ||
                    resolvedItem.id in activeWornItemIds
                )
            val canRezItem = !inTrashOrTargetInTrash &&
                isRezzableType &&
                rlvaAllowsRez &&
                !resolvedNoCopyDepartureBlocked
            val canRestoreLastPos = canRezItem
            val needsNoCopyRestoreGuard = canRestoreLastPos &&
                isSecondLifeGrid &&
                !allowNoCopyRestoreToWorld &&
                !resolvedItem.canOwnerCopy
            InventoryActionCapabilities(
                isProtectedSystemFolder = false,
                hasProtectedAncestor = inProtectedSubtree,
                isTrashRootFolder = false,
                canCreateSubfolder = !inCurrentOutfit && (trashId == null || !state.isInSubtree(item.parentId, trashId)),
                canRename = !inCurrentOutfit,
                canMove = !inCurrentOutfit,
                canCopy = !inCurrentOutfit && !inTrash && !item.isLink && item.canOwnerCopy,
                canCreateLink = state.canCreateLinkTo(item),
                canRestoreFromTrash = !inCurrentOutfit && inTrash,
                canMoveToTrash = !inCurrentOutfit && !inProtectedSubtree && trashId != null && !inTrash,
                canDeletePermanentlyWithConfirm = !inCurrentOutfit && !inProtectedSubtree && !isActivelyWorn && (inTrash || trashId == null),
                canEmptyTrashWithConfirm = false,
                canShare = transferable,
                requiresNoCopyTransferConfirm = transferable && !item.canOwnerCopy,
                canViewProperties = true,
                canCopyAssetUuid = canCopyAssetUuid,
                canUseItemActions = !inTrashOrTargetInTrash,
                canRez = canRezItem,
                canRestoreToLastPosition = canRestoreLastPos,
                requiresNoCopyRestoreGuard = needsNoCopyRestoreGuard,
                canFindOriginal = item.isLink,
                canFindAllLinks = true,
                canReplaceLinks = !isFolderLink,
                canCleanupBrokenLinks = false,
            )
        }
    }
}

private val ZERO_UUID = UUID(0L, 0L)

/**
 * Resolves the copyable asset [UUID] for [item], following loaded `AT_LINK` chains and enforcing
 * the official Second Life viewer rule (`llinventorygallerymenu.cpp`):
 * - Rejects folder links (`ASSET_LINK_FOLDER`), unresolved/cyclic `AT_LINK` items, and calling
 *   cards (`ASSET_CALLING_CARD`).
 * - Requires full owner permissions (`PERM_MODIFY`, `PERM_COPY`, and `PERM_TRANSFER`).
 * - Rejects `null` and `ZERO_UUID` asset IDs.
 */
internal fun InventoryActionLogic.resolveCopyableAssetUuidImpl(
    state: InventoryState,
    item: InventoryItem,
): UUID? {
    if (item.assetType == ASSET_LINK_FOLDER) return null
    val resolved = state.resolveItem(item)
    if (resolved.isLink) return null
    if (resolved.assetType == ASSET_CALLING_CARD) return null
    if (!resolved.canOwnerModify || !resolved.canOwnerCopy || !resolved.canOwnerTransfer) return null
    val assetId = resolved.assetId ?: return null
    if (assetId == ZERO_UUID) return null
    return assetId
}

/**
 * Resolves an `ASSET_LINK` (`assetType == 24`) or `ASSET_LINK_FOLDER` (`assetType == 25`) item
 * to its original target in [state], distinguishing resolved targets, targets not yet loaded
 * while background folder sync is incomplete, and broken/purged links.
 */
internal fun InventoryActionLogic.resolveFindOriginalImpl(
    state: InventoryState,
    item: InventoryItem,
    isCrawlComplete: Boolean = isFullCrawlComplete(state),
): FindOriginalResolution = when (item.assetType) {
    ASSET_LINK_FOLDER -> {
        val targetFolderId = state.resolveLinkedFolderId(item)
        if (targetFolderId != null) {
            val folder = state.folders[targetFolderId]
            val parentId = folder?.parentId
            val navPath = if (parentId == null) emptyList() else state.navigationPathTo(parentId)
            FindOriginalResolution.Resolved(
                targetId = targetFolderId,
                isFolder = true,
                isLibrary = state.isLibraryFolder(targetFolderId),
                navigationPath = navPath,
            )
        } else {
            val missingFolderId = item.assetId
            if (missingFolderId != null && missingFolderId != ZERO_UUID && !isCrawlComplete) {
                FindOriginalResolution.NotYetLoaded(targetId = missingFolderId, isFolder = true)
            } else {
                FindOriginalResolution.Broken(targetId = missingFolderId, isFolder = true)
            }
        }
    }

    ASSET_LINK -> {
        val resolved = state.resolveItem(item)
        if (resolved.id != item.id && resolved.assetType == ASSET_LINK_FOLDER) {
            resolveFindOriginal(state, resolved, isCrawlComplete)
        } else if (resolved.id != item.id && !resolved.isLink) {
            val isLibrary = state.isLibraryItem(resolved) || state.isLibraryFolder(resolved.parentId)
            FindOriginalResolution.Resolved(
                targetId = resolved.id,
                isFolder = false,
                isLibrary = isLibrary,
                navigationPath = state.navigationPathTo(resolved.parentId),
            )
        } else {
            val missingTargetId = resolved.assetId
            val isInvalidOrCycle = missingTargetId == null ||
                missingTargetId == ZERO_UUID ||
                missingTargetId == resolved.id ||
                state.findItem(missingTargetId) != null
            if (isInvalidOrCycle || isCrawlComplete) {
                FindOriginalResolution.Broken(targetId = missingTargetId, isFolder = false)
            } else {
                FindOriginalResolution.NotYetLoaded(targetId = missingTargetId, isFolder = false)
            }
        }
    }

    else -> {
        val targetId = state.linkTargetId(item)
        val isLibrary = state.isLibraryItem(item) || state.isLibraryFolder(item.parentId)
        FindOriginalResolution.Resolved(
            targetId = targetId,
            isFolder = false,
            isLibrary = isLibrary,
            navigationPath = state.navigationPathTo(item.parentId),
        )
    }
}

/**
 * Resolves an inventory item or folder UUID (such as a worn wearable, worn attachment, saved
 * outfit link, bloated folder, or broken link entry) to its reveal target in [InventoryScreen].
 */
internal fun InventoryActionLogic.resolveRevealTargetByIdImpl(
    state: InventoryState,
    itemId: UUID,
    isCrawlComplete: Boolean = isFullCrawlComplete(state),
    isFolder: Boolean = false,
    followLinks: Boolean = true,
): FindOriginalResolution {
    if (itemId == ZERO_UUID) {
        return FindOriginalResolution.Broken(targetId = itemId, isFolder = isFolder)
    }
    if (isFolder) {
        val folder = state.folders[itemId]
        if (folder != null) {
            val parentId = folder.parentId
            val navPath = if (parentId == null) emptyList() else state.navigationPathTo(parentId)
            return FindOriginalResolution.Resolved(
                targetId = folder.id,
                isFolder = true,
                isLibrary = state.isLibraryFolder(folder.id),
                navigationPath = navPath,
            )
        }
        return if (isCrawlComplete) {
            FindOriginalResolution.Broken(targetId = itemId, isFolder = true)
        } else {
            FindOriginalResolution.NotYetLoaded(targetId = itemId, isFolder = true)
        }
    }
    val found = state.findItem(itemId)
    if (found != null) {
        if (!followLinks) {
            val isLibrary = state.isLibraryItem(found) || state.isLibraryFolder(found.parentId)
            return FindOriginalResolution.Resolved(
                targetId = found.id,
                isFolder = false,
                isLibrary = isLibrary,
                navigationPath = state.navigationPathTo(found.parentId),
            )
        }
        return resolveFindOriginal(state, found, isCrawlComplete)
    }
    return if (isCrawlComplete) {
        FindOriginalResolution.Broken(targetId = itemId, isFolder = false)
    } else {
        FindOriginalResolution.NotYetLoaded(targetId = itemId, isFolder = false)
    }
}

/**
 * Computes the intersection of allowed bulk actions for [targets]:
 * - [InventoryBulkCapabilities.canMove]: every selected target can be moved (excludes protected system folders).
 * - [InventoryBulkCapabilities.canMoveToTrash]: every selected target can move to Trash (excludes protected
 *   system folders, Trash/Lost and Found roots, and entries already in Trash).
 * - [InventoryBulkCapabilities.canWearOrAdd]: every selected target is a non-trashed wearable or attachable item.
 * - [InventoryBulkCapabilities.canDetach]: every selected target is a currently worn (non-mandatory body part)
 *   or attached item.
 * - [InventoryBulkCapabilities.canShare]: every selected target can be shared (transferable non-link items
 *   or non-protected folders outside Trash).
 */
internal fun InventoryActionLogic.bulkCapabilitiesForImpl(
    state: InventoryState,
    targets: List<InventoryTarget>,
    wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
    wornAttachmentIds: Set<UUID> = emptySet(),
    rlvaAllowsShare: Boolean = true,
    rlvaAllowsRez: Boolean = true,
    isSecondLifeGrid: Boolean = true,
    allowNoCopyRestoreToWorld: Boolean = false,
): InventoryBulkCapabilities {
    if (targets.isEmpty()) return InventoryBulkCapabilities()

    var canMove = true
    var canMoveToTrash = true
    var canRestoreFromTrash = true
    var canRestoreToLastPosition = true
    var requiresNoCopyRestoreGuard = false
    var canDeletePermanently = true
    var canWearOrAdd = true
    var canDetach = true
    var canShare = rlvaAllowsShare
    var hasAnyShareable = false
    var canEditPermissions = false
    var requiresNoCopy = false
    var hasUnloadedShareSubtree = false
    var hasUnloadedPermissionsSubtree = false
    var hasProtected = false
    val activeWornItemIds = state.activeWornItemIds(
        wornWearables = wornWearables,
        wornAttachmentIds = wornAttachmentIds,
    )

    for (target in targets) {
        val caps = capabilitiesFor(
            state = state,
            target = target,
            rlvaAllowsRez = rlvaAllowsRez,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
            isSecondLifeGrid = isSecondLifeGrid,
            allowNoCopyRestoreToWorld = allowNoCopyRestoreToWorld,
        )
        if (caps.isProtectedSystemFolder || caps.isUserProtectedFolder || caps.hasProtectedAncestor || caps.hasProtectedDescendant || caps.isTrashRootFolder) {
            hasProtected = true
        }
        if (target is InventoryTarget.Item && state.isLibraryItem(target.item)) {
            hasProtected = true
        }
        val isBulkDeleteProtectedFolder = target is InventoryTarget.Folder && isProtectedForBulkDelete(state, target.folder)
        if (isBulkDeleteProtectedFolder) {
            hasProtected = true
            canMove = false
            canMoveToTrash = false
            canRestoreFromTrash = false
            canDeletePermanently = false
            canShare = false
        }
        if (caps.canShare && !isBulkDeleteProtectedFolder) {
            hasAnyShareable = true
        }
        if (!caps.canMove) canMove = false
        if (!caps.canMoveToTrash) canMoveToTrash = false
        if (!caps.canRestoreFromTrash) canRestoreFromTrash = false
        if (!caps.canRestoreToLastPosition) canRestoreToLastPosition = false
        if (caps.requiresNoCopyRestoreGuard) requiresNoCopyRestoreGuard = true
        if (!caps.canDeletePermanentlyWithConfirm) canDeletePermanently = false
        if (!caps.canShare) canShare = false
        if (caps.requiresNoCopyTransferConfirm) requiresNoCopy = true
        if (caps.hasUnloadedShareSubtree) hasUnloadedShareSubtree = true

        when (target) {
            is InventoryTarget.Folder -> {
                canWearOrAdd = false
                canDetach = false
                if (isFolderEligibleForBulkPermissions(state, target.folder)) {
                    canEditPermissions = true
                    if (state.subtreeFolderIds(target.folder.id).any { it !in state.loaded }) {
                        hasUnloadedPermissionsSubtree = true
                    }
                }
            }

            is InventoryTarget.Item -> {
                val item = target.item
                if (isItemEditableForBulkPermissions(state, item)) {
                    canEditPermissions = true
                }
                if (state.isItemOrTargetInTrash(item) || !isWearableOrAttachable(state, item)) {
                    canWearOrAdd = false
                }
                val worn = findWornWearable(state, item, wornWearables)
                val attached = isItemAttached(item, state, wornAttachmentIds)
                val detachableWearable = worn != null && !worn.wearableType.isBodyPart
                if (!detachableWearable && !attached) {
                    canDetach = false
                }
            }
        }
    }

    val canCreateFolderFromSelection =
        canMove && !hasProtected && commonParentFolderIdForSelection(state, targets) != null

    return InventoryBulkCapabilities(
        selectedCount = targets.size,
        canMove = canMove,
        canCreateFolderFromSelection = canCreateFolderFromSelection,
        canMoveToTrash = canMoveToTrash,
        canRestoreFromTrash = canRestoreFromTrash,
        canRestoreToLastPosition = canRestoreToLastPosition,
        requiresNoCopyRestoreGuard = canRestoreToLastPosition && requiresNoCopyRestoreGuard,
        canDeletePermanently = canDeletePermanently,
        canWearOrAdd = canWearOrAdd,
        canDetach = canDetach,
        canShare = canShare,
        canShareAny = rlvaAllowsShare && hasAnyShareable,
        canEditPermissions = canEditPermissions,
        requiresNoCopyTransferConfirm = canShare && requiresNoCopy,
        hasUnloadedShareSubtree = canShare && hasUnloadedShareSubtree,
        hasUnloadedPermissionsSubtree = canEditPermissions && hasUnloadedPermissionsSubtree,
        hasProtectedSelection = hasProtected,
    )
}

/**
 * Partitions [items] into copyable items and Second Life guarded no-copy items for the
 * Restore to Last Position safety guard dialog.
 */
internal fun InventoryActionLogic.partitionRestoreToWorldItemsImpl(
    state: InventoryState,
    items: List<InventoryItem>,
    isSecondLifeGrid: Boolean,
    allowNoCopyRestoreToWorld: Boolean = false,
): RestoreToWorldPartition {
    if (!isSecondLifeGrid || allowNoCopyRestoreToWorld) {
        return RestoreToWorldPartition(copyableItems = items, guardedNoCopyItems = emptyList())
    }
    val copyable = ArrayList<InventoryItem>(items.size)
    val noCopy = ArrayList<InventoryItem>()
    for (item in items) {
        val resolved = state.resolveItem(item)
        if (resolved.canOwnerCopy) {
            val _ = copyable.add(item)
        } else {
            val _ = noCopy.add(item)
        }
    }
    return RestoreToWorldPartition(copyableItems = copyable, guardedNoCopyItems = noCopy)
}

/**
 * Returns true when [item] is eligible for bulk permission updates (excludes Library,
 * inventory links, Trash, and Current Outfit entries).
 */
internal fun InventoryActionLogic.isItemEditableForBulkPermissionsImpl(
    state: InventoryState,
    item: InventoryItem,
): Boolean = !state.isLibraryItem(item) &&
    !item.isLink &&
    !state.isItemInTrash(item) &&
    !state.isItemInCurrentOutfit(item)

/**
 * Returns true when [folder] is a non-protected folder outside Library, Trash, and
 * Current Outfit whose subtree can be traversed for bulk permission updates.
 */
internal fun InventoryActionLogic.isFolderEligibleForBulkPermissionsImpl(
    state: InventoryState,
    folder: InventoryFolder,
): Boolean = !isProtectedForBulkDelete(state, folder) && !state.isFolderInTrash(folder.id)

/**
 * Recursively resolves [selectedTargets] into deduplicated editable items and read-only
 * skip counts for `InventoryBulkPermissionsSheet`.
 */
internal fun InventoryActionLogic.resolveBulkPermissionTargetsImpl(
    state: InventoryState,
    selectedTargets: List<InventoryTarget>,
): BulkPermissionsResolution {
    if (selectedTargets.isEmpty()) return BulkPermissionsResolution()
    val seenItemIds = LinkedHashSet<UUID>()
    val editableItems = ArrayList<InventoryItem>()
    val eligibleFolderIds = ArrayList<UUID>()
    var skippedReadOnlyCount = 0
    var hasUnloadedSubtree = false

    fun visitItem(item: InventoryItem) {
        if (!seenItemIds.add(item.id)) return
        if (isItemEditableForBulkPermissions(state, item)) {
            val _ = editableItems.add(item)
        } else {
            skippedReadOnlyCount++
        }
    }

    for (target in selectedTargets) {
        when (target) {
            is InventoryTarget.Item -> visitItem(target.item)

            is InventoryTarget.Folder -> {
                val folder = target.folder
                if (!isFolderEligibleForBulkPermissions(state, folder)) continue
                val _ = eligibleFolderIds.add(folder.id)
                val subtreeIds = state.subtreeFolderIds(folder.id)
                for (fid in subtreeIds) {
                    if (fid !in state.loaded) {
                        hasUnloadedSubtree = true
                    }
                    val folderItems = state.items[fid] ?: continue
                    for (item in folderItems) {
                        visitItem(item)
                    }
                }
            }
        }
    }

    return BulkPermissionsResolution(
        selectedFolderCount = eligibleFolderIds.size,
        eligibleFolderIds = eligibleFolderIds,
        editableItems = editableItems,
        skippedReadOnlyCount = skippedReadOnlyCount,
        hasUnloadedSubtree = hasUnloadedSubtree,
    )
}

/**
 * Filters [items] by [selectedCategories]; an empty [selectedCategories] set represents "All".
 */
internal fun InventoryActionLogic.filterBulkPermissionItemsImpl(
    items: List<InventoryItem>,
    selectedCategories: Set<BulkPermissionAssetCategory>,
): List<InventoryItem> {
    if (selectedCategories.isEmpty()) return items
    val allowedTypes = HashSet<Int>(selectedCategories.size * 2)
    for (category in selectedCategories) {
        val _ = allowedTypes.addAll(category.assetTypes)
    }
    return items.filter { it.assetType in allowedTypes }
}

/**
 * Returns a typed, `@StringRes`-backed explanation when [target] cannot be shared from [state],
 * or `null` when sharing is currently permitted.
 */
internal fun InventoryActionLogic.shareValidationErrorImpl(
    state: InventoryState,
    target: InventoryTarget,
    rlvaAllowsShare: Boolean = true,
    activeWornItemIds: Set<UUID> = emptySet(),
): InventoryShareBlockedReason? {
    if (!rlvaAllowsShare) return InventoryShareBlockedReason.RLVA_RESTRICTED
    val trashId = state.trashFolderId()
    return when (target) {
        is InventoryTarget.Folder -> {
            val folder = target.folder
            val isTrashRoot = folder.typeDefault == FOLDER_TYPE_TRASH || (trashId != null && folder.id == trashId)
            when {
                state.isLibraryFolder(folder.id) ->
                    InventoryShareBlockedReason.LIBRARY_FOLDER

                state.isUserProtectedFolder(folder.id) ||
                    state.firstProtectedAncestor(folder.id) != null ||
                    state.hasProtectedDescendant(folder.id) ->
                    InventoryShareBlockedReason.USER_PROTECTED_FOLDER

                state.isSystemProtectedFolder(folder.id) || isProtectedForBulkDelete(state, folder) ->
                    InventoryShareBlockedReason.SYSTEM_FOLDER

                isTrashRoot || state.isFolderInTrash(folder.id) ->
                    InventoryShareBlockedReason.TRASH_FOLDER

                state.isCurrentOutfitFolder(folder.id) ->
                    InventoryShareBlockedReason.CURRENT_OUTFIT_FOLDER

                else -> {
                    for (fid in state.subtreeFolderIds(folder.id)) {
                        for (item in state.items[fid].orEmpty()) {
                            if (item.isLink) {
                                return InventoryShareBlockedReason.FOLDER_CONTAINS_LINKS
                            }
                            if (!item.canOwnerTransfer) {
                                return InventoryShareBlockedReason.FOLDER_CONTAINS_NON_TRANSFERABLE
                            }
                        }
                    }
                    if (activeWornItemIds.isNotEmpty() && state.hasWornNoCopyDescendant(folder.id, activeWornItemIds)) {
                        InventoryShareBlockedReason.FOLDER_CONTAINS_WORN_NO_COPY
                    } else {
                        null
                    }
                }
            }
        }

        is InventoryTarget.Item -> {
            val item = target.item
            when {
                state.isLibraryItem(item) -> InventoryShareBlockedReason.LIBRARY_ITEM
                state.isItemInCurrentOutfit(item) -> InventoryShareBlockedReason.CURRENT_OUTFIT_ITEM
                state.isItemInUserProtectedSubtree(item) -> InventoryShareBlockedReason.USER_PROTECTED_FOLDER
                state.isItemInTrash(item) -> InventoryShareBlockedReason.TRASH_ITEM
                item.isLink -> InventoryShareBlockedReason.LINK_ITEM
                !item.canOwnerTransfer -> InventoryShareBlockedReason.NON_TRANSFERABLE_ITEM
                !item.canOwnerCopy && item.id in activeWornItemIds -> InventoryShareBlockedReason.WORN_NO_COPY_ITEM
                else -> null
            }
        }
    }
}

/**
 * Returns a typed, `@StringRes`-backed explanation when [item] cannot be attached to a group
 * notice from [state], or `null` when attaching is permitted.
 *
 * Second Life group notices require both owner Copy and owner Transfer permissions and do not
 * support inventory links, Library items, Trash items, or Current Outfit items.
 */
internal fun InventoryActionLogic.groupNoticeAttachmentValidationErrorImpl(
    state: InventoryState,
    item: InventoryItem,
    rlvaAllowsShare: Boolean = true,
): GroupNoticeAttachmentBlockedReason? = when {
    !rlvaAllowsShare -> GroupNoticeAttachmentBlockedReason.RLVA_RESTRICTED
    state.isLibraryItem(item) -> GroupNoticeAttachmentBlockedReason.LIBRARY_ITEM
    state.isItemInCurrentOutfit(item) -> GroupNoticeAttachmentBlockedReason.CURRENT_OUTFIT_ITEM
    state.isItemInTrash(item) -> GroupNoticeAttachmentBlockedReason.TRASH_ITEM
    item.isLink -> GroupNoticeAttachmentBlockedReason.LINK_ITEM
    !item.canOwnerCopy || !item.canOwnerTransfer -> GroupNoticeAttachmentBlockedReason.MISSING_COPY_OR_TRANSFER
    else -> null
}

/**
 * Returns the first typed blocking reason when [targets] cannot be bulk-shared from
 * [state], or `null` when all selected targets are shareable.
 */
internal fun InventoryActionLogic.bulkShareValidationErrorImpl(
    state: InventoryState,
    targets: List<InventoryTarget>,
    rlvaAllowsShare: Boolean = true,
    activeWornItemIds: Set<UUID> = emptySet(),
): InventoryShareBlockedReason? {
    if (!rlvaAllowsShare) return InventoryShareBlockedReason.RLVA_RESTRICTED
    for (target in targets) {
        val reason = shareValidationError(
            state = state,
            target = target,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
        if (reason != null) return reason
    }
    return null
}

/**
 * Classifies each selected target in [targets] as [GiftBundlePreflightStatus.COPYABLE_TRANSFERABLE],
 * [GiftBundlePreflightStatus.NO_COPY_TRANSFERABLE], or [GiftBundlePreflightStatus.BLOCKED] with a
 * typed [InventoryShareBlockedReason] so the Gift Bundle Composer can display per-item permission
 * badges and let residents exclude blocked entries in one tap.
 */
internal fun InventoryActionLogic.resolveGiftBundlePreflightImpl(
    state: InventoryState,
    targets: List<InventoryTarget>,
    rlvaAllowsShare: Boolean = true,
    activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
): GiftBundlePreflightResult {
    if (targets.isEmpty()) {
        return GiftBundlePreflightResult(
            entries = emptyList(),
            rlvaRestricted = !rlvaAllowsShare,
        )
    }
    val entries = targets.map { target ->
        val blockedReason = shareValidationError(
            state = state,
            target = target,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
        if (blockedReason != null) {
            GiftBundlePreflightEntry(
                target = target,
                status = GiftBundlePreflightStatus.BLOCKED,
                blockedReason = blockedReason,
                hasUnloadedSubtree = false,
            )
        } else {
            val caps = capabilitiesFor(
                state = state,
                target = target,
                rlvaAllowsShare = rlvaAllowsShare,
                activeWornItemIds = activeWornItemIds,
            )
            when {
                !caps.canShare -> GiftBundlePreflightEntry(
                    target = target,
                    status = GiftBundlePreflightStatus.BLOCKED,
                    blockedReason = when (target) {
                        is InventoryTarget.Folder -> InventoryShareBlockedReason.FOLDER_CANNOT_BE_SHARED
                        is InventoryTarget.Item -> InventoryShareBlockedReason.ITEM_CANNOT_BE_SHARED
                    },
                    hasUnloadedSubtree = false,
                )

                caps.requiresNoCopyTransferConfirm -> GiftBundlePreflightEntry(
                    target = target,
                    status = GiftBundlePreflightStatus.NO_COPY_TRANSFERABLE,
                    blockedReason = null,
                    hasUnloadedSubtree = caps.hasUnloadedShareSubtree,
                )

                else -> GiftBundlePreflightEntry(
                    target = target,
                    status = GiftBundlePreflightStatus.COPYABLE_TRANSFERABLE,
                    blockedReason = null,
                    hasUnloadedSubtree = caps.hasUnloadedShareSubtree,
                )
            }
        }
    }
    return GiftBundlePreflightResult(
        entries = entries,
        rlvaRestricted = !rlvaAllowsShare,
    )
}

/**
 * Eligible destination folders when bulk-moving [targets]: excludes Trash and its descendants,
 * and excludes every selected folder and its descendants to prevent cycles.
 */
internal fun InventoryActionLogic.eligibleBulkMoveTargetsImpl(
    state: InventoryState,
    targets: List<InventoryTarget>,
): List<InventoryFolder> {
    val movingFolderIds = targets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
    val base = state.eligibleMoveTargets(movingFolderId = null)
    if (movingFolderIds.isEmpty()) return base
    return base.filter { candidate ->
        movingFolderIds.none { movingId -> state.isInSubtree(candidate.id, movingId) }
    }
}

/**
 * Formats a concise completion summary for bulk operations, reporting both succeeded and failed
 * counts when partial failures occur.
 */
internal fun InventoryActionLogic.formatBulkActionSummaryImpl(
    actionPastTense: String,
    succeeded: Int,
    failed: Int,
): UiText = when {
    failed == 0 && succeeded > 0 -> UiText.PluralResource(
        ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_SUCCEEDED),
        succeeded,
        actionPastTense,
        succeeded,
    )

    succeeded > 0 && failed > 0 -> UiText.PluralResource(
        ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_PARTIAL),
        succeeded,
        actionPastTense,
        succeeded,
        failed,
    )

    failed > 0 -> UiText.PluralResource(
        ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_FAILED),
        failed,
        failed,
    )

    else -> UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INVENTORY_BULK_NONE_CHANGED))
}
