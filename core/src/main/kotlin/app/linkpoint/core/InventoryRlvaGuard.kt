package app.linkpoint.core

import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.tools.RlvaEngine
import java.util.UUID

/**
 * Central RLVa mutation guard for `#RLV` folders and items.
 *
 * Strictly a no-op when [RlvaEngine.enabled] is `false`. When enabled, blocks renaming, moving,
 * trashing, or deleting any `#RLV` folder or item whose virtual `#RLV` path (direct or via
 * `AT_LINK_FOLDER`) or locked descendant has an active `#RLV` folder lock, creating folders,
 * copying items, or creating links inside locked `#RLV` folders, and moving, copying, or linking
 * items or folders across the `#RLV` boundary under `@unsharedwear=n` or `@unsharedunwear=n`.
 */
class InventoryRlvaGuard(
    private val rlva: RlvaEngine,
) {
    enum class FolderMutationAction(val verb: String) {
        RENAME("renamed"),
        MOVE("moved"),
        TRASH("moved to Trash"),
        DELETE("deleted"),
    }

    enum class ItemMutationAction(val verb: String) {
        RENAME("renamed"),
        MOVE("moved"),
        TRASH("moved to Trash"),
        DELETE("deleted"),
    }

    sealed class Decision {
        data object Allowed : Decision()

        data class Blocked(
            val reason: String,
            val typedReason: SessionNoticeReason = SessionNoticeReason.RlvaInventoryRestricted,
        ) : Decision()

        val isAllowed: Boolean get() = this is Allowed
    }

    /** Evaluate whether [action] on [folderId] (optionally to [destinationFolderId]) is allowed by RLVa. */
    fun canMutateFolder(
        inv: InventoryState,
        folderId: UUID,
        action: FolderMutationAction,
        destinationFolderId: UUID? = null,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val index = inv.rlvSharedFolderIndex
        val rlvRoot = index.rootFolder ?: return Decision.Allowed
        val folderName = inv.folders[folderId]?.name?.trim()?.ifEmpty { "Folder" } ?: "Folder"

        if (folderId == rlvRoot.id && rlva.hasAnySharedFolderLock()) {
            return Decision.Blocked(
                reason = "Folder \"${RlvaEngine.SHARED_ROOT_NAME}\" is locked by RLVa restrictions and cannot be ${action.verb}.",
            )
        }

        val srcPaths = index.pathsForFolderId(folderId)
        for (path in srcPaths) {
            if (rlva.isFolderLocked(path)) {
                return Decision.Blocked(
                    reason = "Folder \"$folderName\" (${formatSharedPath(path)}) is locked by RLVa restrictions and cannot be ${action.verb}.",
                )
            }
        }

        for (descPath in index.descendantPathsForFolder(folderId)) {
            if (rlva.isFolderLocked(descPath)) {
                return Decision.Blocked(
                    reason = "Folder \"$folderName\" contains RLVa-locked folder ${formatSharedPath(descPath)} and cannot be ${action.verb}.",
                )
            }
        }

        if (destinationFolderId != null) {
            val destPaths = index.pathsForFolderId(destinationFolderId)
            for (destPath in destPaths) {
                if (rlva.isFolderLocked(destPath)) {
                    return Decision.Blocked(
                        reason = "Destination folder ${formatSharedPath(destPath)} is locked by RLVa restrictions.",
                    )
                }
            }
            val srcInRlv = srcPaths.isNotEmpty()
            val destInRlv = destPaths.isNotEmpty()
            if (srcInRlv != destInRlv && (!rlva.canAttachUnshared() || !rlva.canDetachUnshared())) {
                return Decision.Blocked(
                    reason = "Moving folder \"$folderName\" across ${RlvaEngine.SHARED_ROOT_NAME} is blocked by RLVa restrictions.",
                )
            }
        }

        return Decision.Allowed
    }

    /** Evaluate whether [action] on [itemId] (optionally to [destinationFolderId]) is allowed by RLVa. */
    fun canMutateItem(
        inv: InventoryState,
        itemId: UUID,
        item: InventoryItem? = inv.findItem(itemId),
        action: ItemMutationAction,
        destinationFolderId: UUID? = null,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val index = inv.rlvSharedFolderIndex
        if (index.rootFolder == null) return Decision.Allowed
        val itemName = item?.name?.trim()?.ifEmpty { "Item" } ?: "Item"

        val srcPaths = LinkedHashSet<String>()
        val _ = srcPaths.addAll(index.pathsForItemId(inv, itemId))
        if (item != null) {
            val _ = srcPaths.addAll(index.pathsForFolderId(item.parentId))
        }

        for (path in srcPaths) {
            if (rlva.isFolderLocked(path)) {
                return Decision.Blocked(
                    reason = "Item \"$itemName\" in ${formatSharedPath(path)} is locked by RLVa restrictions and cannot be ${action.verb}.",
                )
            }
        }

        // If the item is an AT_LINK_FOLDER symlink inside #RLV, protect any locked target or descendant
        // whose virtual #RLV path depends on this symlink.
        if (item != null && item.assetType == ViewerSession.AT_LINK_FOLDER && srcPaths.isNotEmpty()) {
            val linkedFolderId = inv.resolveLinkedFolderId(item)
            if (linkedFolderId != null) {
                for (targetPath in index.pathsForFolderId(linkedFolderId)) {
                    if (rlva.isFolderLocked(targetPath)) {
                        return Decision.Blocked(
                            reason = "Folder link \"$itemName\" (${formatSharedPath(targetPath)}) is locked by RLVa restrictions and cannot be ${action.verb}.",
                        )
                    }
                }
                for (descPath in index.descendantPathsForFolder(linkedFolderId)) {
                    if (rlva.isFolderLocked(descPath)) {
                        return Decision.Blocked(
                            reason = "Folder link \"$itemName\" contains RLVa-locked folder ${formatSharedPath(descPath)} and cannot be ${action.verb}.",
                        )
                    }
                }
            }
        }

        if (destinationFolderId != null) {
            val destPaths = index.pathsForFolderId(destinationFolderId)
            for (destPath in destPaths) {
                if (rlva.isFolderLocked(destPath)) {
                    return Decision.Blocked(
                        reason = "Destination folder ${formatSharedPath(destPath)} is locked by RLVa restrictions.",
                    )
                }
            }
            val srcInRlv = srcPaths.isNotEmpty()
            val destInRlv = destPaths.isNotEmpty()
            if (srcInRlv != destInRlv && (!rlva.canAttachUnshared() || !rlva.canDetachUnshared())) {
                return Decision.Blocked(
                    reason = "Moving \"$itemName\" across ${RlvaEngine.SHARED_ROOT_NAME} is blocked by RLVa restrictions.",
                )
            }
        }

        return Decision.Allowed
    }

    /** Evaluate whether [destinationFolderId] may receive moved folders or items under RLVa. */
    fun canUseDestinationFolder(
        inv: InventoryState,
        destinationFolderId: UUID,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val index = inv.rlvSharedFolderIndex
        if (index.rootFolder == null) return Decision.Allowed
        for (destPath in index.pathsForFolderId(destinationFolderId)) {
            if (rlva.isFolderLocked(destPath)) {
                return Decision.Blocked(
                    reason = "Destination folder ${formatSharedPath(destPath)} is locked by RLVa restrictions.",
                )
            }
        }
        return Decision.Allowed
    }

    /** Evaluate whether creating a subfolder inside [parentId] is allowed by RLVa. */
    fun canCreateFolder(
        inv: InventoryState,
        parentId: UUID,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val index = inv.rlvSharedFolderIndex
        if (index.rootFolder == null) return Decision.Allowed
        for (parentPath in index.pathsForFolderId(parentId)) {
            if (rlva.isFolderLocked(parentPath)) {
                return Decision.Blocked(
                    reason = "Cannot create folder inside RLVa-locked folder ${formatSharedPath(parentPath)}.",
                )
            }
        }
        return Decision.Allowed
    }

    /** Evaluate whether copying [itemId] into [targetFolderId] is allowed by RLVa. */
    fun canCopyItem(
        inv: InventoryState,
        itemId: UUID,
        item: InventoryItem? = inv.findItem(itemId),
        targetFolderId: UUID,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val index = inv.rlvSharedFolderIndex
        if (index.rootFolder == null) return Decision.Allowed
        val itemName = item?.name?.trim()?.ifEmpty { "Item" } ?: "Item"

        val destPaths = index.pathsForFolderId(targetFolderId)
        for (destPath in destPaths) {
            if (rlva.isFolderLocked(destPath)) {
                return Decision.Blocked(
                    reason = "Destination folder ${formatSharedPath(destPath)} is locked by RLVa restrictions.",
                )
            }
        }

        val srcPaths = LinkedHashSet<String>()
        val _ = srcPaths.addAll(index.pathsForItemId(inv, itemId))
        if (item != null) {
            val _ = srcPaths.addAll(index.pathsForFolderId(item.parentId))
        }
        val srcInRlv = srcPaths.isNotEmpty()
        val destInRlv = destPaths.isNotEmpty()
        if (srcInRlv != destInRlv && (!rlva.canAttachUnshared() || !rlva.canDetachUnshared())) {
            return Decision.Blocked(
                reason = "Copying \"$itemName\" across ${RlvaEngine.SHARED_ROOT_NAME} is blocked by RLVa restrictions.",
            )
        }

        return Decision.Allowed
    }

    /** Evaluate whether creating an inventory link to [targetId] inside [targetFolderId] is allowed by RLVa. */
    fun canCreateLink(
        inv: InventoryState,
        targetId: UUID,
        source: InventoryItem? = inv.findItem(targetId),
        targetFolderId: UUID,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val index = inv.rlvSharedFolderIndex
        if (index.rootFolder == null) return Decision.Allowed
        val itemName = source?.name?.trim()?.ifEmpty { "Item" } ?: "Item"

        val destPaths = index.pathsForFolderId(targetFolderId)
        for (destPath in destPaths) {
            if (rlva.isFolderLocked(destPath)) {
                return Decision.Blocked(
                    reason = "Destination folder ${formatSharedPath(destPath)} is locked by RLVa restrictions.",
                )
            }
        }

        val destInRlv = destPaths.isNotEmpty()
        if (source == null) {
            if (destInRlv && !rlva.canAttachUnshared()) {
                return Decision.Blocked(
                    reason = "Creating link to \"$itemName\" inside ${RlvaEngine.SHARED_ROOT_NAME} is blocked by RLVa restrictions.",
                )
            }
            return Decision.Allowed
        }

        val srcPaths = LinkedHashSet<String>()
        val _ = srcPaths.addAll(index.pathsForItemId(inv, targetId))
        val _ = srcPaths.addAll(index.pathsForFolderId(source.parentId))
        val srcInRlv = srcPaths.isNotEmpty()
        if (srcInRlv != destInRlv && (!rlva.canAttachUnshared() || !rlva.canDetachUnshared())) {
            return Decision.Blocked(
                reason = "Creating link to \"$itemName\" across ${RlvaEngine.SHARED_ROOT_NAME} is blocked by RLVa restrictions.",
            )
        }

        return Decision.Allowed
    }

    private fun formatSharedPath(path: String): String = if (path.isEmpty()) {
        RlvaEngine.SHARED_ROOT_NAME
    } else {
        "${RlvaEngine.SHARED_ROOT_NAME}/$path"
    }
}

internal fun ViewerSession.requireRlvaFolderMutationAllowed(
    folderId: UUID,
    action: InventoryRlvaGuard.FolderMutationAction,
    destinationFolderId: UUID? = null,
) {
    val decision = inventoryRlvaGuard.canMutateFolder(
        inv = _inventory.value,
        folderId = folderId,
        action = action,
        destinationFolderId = destinationFolderId,
    )
    if (decision is InventoryRlvaGuard.Decision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = decision.reason,
                typedReason = decision.typedReason,
            ),
        )
        throw InventoryGuardException(decision.typedReason, decision.reason)
    }
}

internal fun ViewerSession.requireRlvaItemMutationAllowed(
    itemId: UUID,
    item: InventoryItem?,
    action: InventoryRlvaGuard.ItemMutationAction,
    destinationFolderId: UUID? = null,
) {
    val decision = inventoryRlvaGuard.canMutateItem(
        inv = _inventory.value,
        itemId = itemId,
        item = item,
        action = action,
        destinationFolderId = destinationFolderId,
    )
    if (decision is InventoryRlvaGuard.Decision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = decision.reason,
                typedReason = decision.typedReason,
            ),
        )
        throw InventoryGuardException(decision.typedReason, decision.reason)
    }
}

internal fun ViewerSession.requireRlvaDestinationAllowed(destinationFolderId: UUID) {
    val decision = inventoryRlvaGuard.canUseDestinationFolder(
        inv = _inventory.value,
        destinationFolderId = destinationFolderId,
    )
    if (decision is InventoryRlvaGuard.Decision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = decision.reason,
                typedReason = decision.typedReason,
            ),
        )
        throw InventoryGuardException(decision.typedReason, decision.reason)
    }
}

internal fun ViewerSession.requireRlvaCreateFolderAllowed(parentId: UUID) {
    val decision = inventoryRlvaGuard.canCreateFolder(
        inv = _inventory.value,
        parentId = parentId,
    )
    if (decision is InventoryRlvaGuard.Decision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = decision.reason,
                typedReason = decision.typedReason,
            ),
        )
        throw InventoryGuardException(decision.typedReason, decision.reason)
    }
}

internal fun ViewerSession.requireRlvaCopyItemAllowed(
    itemId: UUID,
    item: InventoryItem?,
    targetFolderId: UUID,
) {
    val decision = inventoryRlvaGuard.canCopyItem(
        inv = _inventory.value,
        itemId = itemId,
        item = item,
        targetFolderId = targetFolderId,
    )
    if (decision is InventoryRlvaGuard.Decision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = decision.reason,
                typedReason = decision.typedReason,
            ),
        )
        throw InventoryGuardException(decision.typedReason, decision.reason)
    }
}

internal fun ViewerSession.requireRlvaCreateLinkAllowed(
    targetId: UUID,
    source: InventoryItem?,
    targetFolderId: UUID,
) {
    val decision = inventoryRlvaGuard.canCreateLink(
        inv = _inventory.value,
        targetId = targetId,
        source = source,
        targetFolderId = targetFolderId,
    )
    if (decision is InventoryRlvaGuard.Decision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = decision.reason,
                typedReason = decision.typedReason,
            ),
        )
        throw InventoryGuardException(decision.typedReason, decision.reason)
    }
}
