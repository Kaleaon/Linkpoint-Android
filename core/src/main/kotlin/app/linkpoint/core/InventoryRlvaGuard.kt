package app.linkpoint.core

import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.InventoryMutationGate
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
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
        PURGE("emptied"),
        SHARE("shared"),
        UPDATE_THUMBNAIL("updated"),
    }

    enum class ItemMutationAction(val verb: String) {
        RENAME("renamed"),
        MOVE("moved"),
        TRASH("moved to Trash"),
        DELETE("deleted"),
        SHARE("shared"),
        REZ("rezzed"),
        ADD_TO_OBJECT("added to an object"),
        UPDATE_THUMBNAIL("updated"),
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
        parentFolderId: UUID? = null,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val index = inv.rlvSharedFolderIndex
        if (index.rootFolder == null) return Decision.Allowed
        val itemName = item?.name?.trim()?.ifEmpty { "Item" } ?: "Item"

        val srcPaths = LinkedHashSet<String>()
        if (item != null && item.assetType == ViewerSession.AT_LINK) {
            val _ = srcPaths.addAll(index.pathsForFolderId(item.parentId))
        } else {
            val _ = srcPaths.addAll(index.pathsForItemId(inv, itemId))
            if (item != null) {
                val _ = srcPaths.addAll(index.pathsForFolderId(item.parentId))
            } else if (parentFolderId != null) {
                val _ = srcPaths.addAll(index.pathsForFolderId(parentFolderId))
            }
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

    /**
     * Evaluate whether updating properties of [itemId] is allowed by RLVa.
     *
     * Renaming an item (`update.name` changing the item's name) inside a locked `#RLV` folder is
     * blocked, while non-rename property edits (such as description or permissions) remain allowed.
     */
    fun canUpdateItemProperties(
        inv: InventoryState,
        itemId: UUID,
        currentItem: InventoryItem? = inv.findItem(itemId),
        update: InventoryItemPropertiesUpdate,
        fallbackItem: InventoryItem? = null,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val requestedName = update.name?.trim()?.take(63)?.takeIf { it.isNotEmpty() } ?: return Decision.Allowed
        if (currentItem != null && requestedName == currentItem.name) return Decision.Allowed
        return canMutateItem(
            inv = inv,
            itemId = itemId,
            item = currentItem ?: fallbackItem,
            action = ItemMutationAction.RENAME,
        )
    }

    /**
     * Evaluate whether sharing [itemId] is allowed under `#RLV` folder locks.
     *
     * Sharing a copyable item leaves the original intact in `#RLV` and is allowed when `@share`
     * permits; sharing a no-copy item removes it from inventory and is blocked if its `#RLV`
     * folder is locked.
     */
    fun canShareItem(
        inv: InventoryState,
        itemId: UUID,
        item: InventoryItem? = inv.findItem(itemId),
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        if (item == null || item.canOwnerCopy) return Decision.Allowed
        return canMutateItem(
            inv = inv,
            itemId = itemId,
            item = item,
            action = ItemMutationAction.SHARE,
        )
    }

    /**
     * Evaluate whether rezzing or restoring [itemId] to world is allowed under `#RLV` folder locks.
     *
     * Rezzing a copyable item leaves the original intact in `#RLV` and is allowed when `@rez`
     * permits; rezzing a no-copy item removes it from inventory and is blocked if its `#RLV`
     * folder is locked.
     */
    fun canRezItem(
        inv: InventoryState,
        itemId: UUID,
        item: InventoryItem? = inv.findItem(itemId),
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        if (item == null || item.canOwnerCopy) return Decision.Allowed
        return canMutateItem(
            inv = inv,
            itemId = itemId,
            item = item,
            action = ItemMutationAction.REZ,
        )
    }

    /**
     * Evaluate whether dropping [itemId] into an in-world object's task inventory is allowed under
     * `#RLV` folder locks.
     *
     * Dropping a copyable item leaves the original intact in `#RLV` and is allowed when `@edit`
     * and `@rez` permit; dropping a no-copy item removes it from inventory and is blocked if its
     * `#RLV` folder is locked.
     */
    fun canDropItemToTask(
        inv: InventoryState,
        itemId: UUID,
        item: InventoryItem? = inv.findItem(itemId),
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        if (item == null || item.canOwnerCopy) return Decision.Allowed
        return canMutateItem(
            inv = inv,
            itemId = itemId,
            item = item,
            action = ItemMutationAction.ADD_TO_OBJECT,
        )
    }

    /**
     * Evaluate whether sharing [folderId] is allowed under `#RLV` folder locks.
     *
     * Folders containing only copyable items remain shareable when `@share` permits; folders
     * containing any no-copy item inside a locked `#RLV` folder or locked descendant are blocked
     * because sharing transfers and removes no-copy items from inventory.
     */
    fun canShareFolder(
        inv: InventoryState,
        folderId: UUID,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val index = inv.rlvSharedFolderIndex
        if (index.rootFolder == null) return Decision.Allowed
        var hasNoCopyItem = false
        for (fid in inv.subtreeFolderIds(folderId)) {
            for (item in inv.items[fid].orEmpty()) {
                if (!item.isLink && !item.canOwnerCopy) {
                    hasNoCopyItem = true
                    val itemDecision = canMutateItem(
                        inv = inv,
                        itemId = item.id,
                        item = item,
                        action = ItemMutationAction.SHARE,
                    )
                    if (itemDecision is Decision.Blocked) {
                        return itemDecision
                    }
                }
            }
        }
        if (hasNoCopyItem) {
            return canMutateFolder(
                inv = inv,
                folderId = folderId,
                action = FolderMutationAction.SHARE,
            )
        }
        return Decision.Allowed
    }

    /** Evaluate whether bulk-deleting [link] is allowed by RLVa. */
    fun canDeleteLink(
        inv: InventoryState,
        link: InventoryItem,
    ): Decision = canMutateItem(
        inv = inv,
        itemId = link.id,
        item = link,
        action = ItemMutationAction.DELETE,
    )

    /** Evaluate whether bulk-replacing [link] with a link to [replacementTarget] is allowed by RLVa. */
    fun canReplaceLink(
        inv: InventoryState,
        link: InventoryItem,
        replacementTarget: InventoryItem,
    ): Decision {
        val deleteDecision = canMutateItem(
            inv = inv,
            itemId = link.id,
            item = link,
            action = ItemMutationAction.DELETE,
        )
        if (deleteDecision is Decision.Blocked) return deleteDecision
        val resolvedTarget = inv.findItem(replacementTarget.id) ?: replacementTarget
        return canCreateLink(
            inv = inv,
            targetId = replacementTarget.id,
            source = resolvedTarget,
            targetFolderId = link.parentId,
        )
    }

    private fun formatSharedPath(path: String): String = if (path.isEmpty()) {
        RlvaEngine.SHARED_ROOT_NAME
    } else {
        "${RlvaEngine.SHARED_ROOT_NAME}/$path"
    }
}

/**
 * Centralized [InventoryMutationGate] backed by [InventoryRlvaGuard] and live [InventoryState].
 *
 * Exempts internal Current Outfit Folder mutations so COF reconciliation and appearance sync are
 * never falsely blocked by user-level `#RLV` rules.
 */
class RlvaInventoryMutationGate(
    private val guard: InventoryRlvaGuard,
    private val inventoryProvider: () -> InventoryState,
    private val onBlocked: (InventoryRlvaGuard.Decision.Blocked) -> Unit = {},
) : InventoryMutationGate {

    private fun parseUuid(raw: String?): UUID? = raw?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun enforce(decision: InventoryRlvaGuard.Decision) {
        if (decision is InventoryRlvaGuard.Decision.Blocked) {
            onBlocked(decision)
            throw InventoryGuardException(decision.typedReason, decision.reason)
        }
    }

    override fun requirePurgeFolderAllowed(folderId: String) {
        val uuid = parseUuid(folderId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(uuid)) return
        enforce(guard.canMutateFolder(inv, uuid, InventoryRlvaGuard.FolderMutationAction.PURGE))
    }

    override fun requireDeleteFolderAllowed(folderId: String) {
        val uuid = parseUuid(folderId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(uuid)) return
        enforce(guard.canMutateFolder(inv, uuid, InventoryRlvaGuard.FolderMutationAction.DELETE))
    }

    override fun requireRenameFolderAllowed(folderId: String) {
        val uuid = parseUuid(folderId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(uuid)) return
        enforce(guard.canMutateFolder(inv, uuid, InventoryRlvaGuard.FolderMutationAction.RENAME))
    }

    override fun requireUpdateCategoryThumbnailAllowed(folderId: String) {
        val uuid = parseUuid(folderId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(uuid)) return
        enforce(guard.canMutateFolder(inv, uuid, InventoryRlvaGuard.FolderMutationAction.UPDATE_THUMBNAIL))
    }

    override fun requireMoveFolderAllowed(folderId: String, targetFolderId: String) {
        val uuid = parseUuid(folderId) ?: return
        val targetUuid = parseUuid(targetFolderId)
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(uuid)) return
        val trashId = inv.trashFolderId()
        val action = if (targetUuid != null && trashId != null && (targetUuid == trashId || inv.isFolderInTrash(targetUuid))) {
            InventoryRlvaGuard.FolderMutationAction.TRASH
        } else {
            InventoryRlvaGuard.FolderMutationAction.MOVE
        }
        enforce(guard.canMutateFolder(inv, uuid, action, destinationFolderId = targetUuid))
    }

    override fun requireCreateFolderAllowed(parentId: String) {
        val uuid = parseUuid(parentId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(uuid)) return
        enforce(guard.canCreateFolder(inv, uuid))
    }

    override fun requireDestinationAllowed(targetFolderId: String) {
        val uuid = parseUuid(targetFolderId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(uuid)) return
        enforce(guard.canUseDestinationFolder(inv, uuid))
    }

    override fun requireRenameItemAllowed(itemId: String, currentFolderId: String) {
        val uuid = parseUuid(itemId) ?: return
        val folderUuid = parseUuid(currentFolderId)
        val inv = inventoryProvider()
        if (folderUuid != null && inv.isCurrentOutfitFolder(folderUuid)) return
        val item = inv.findItem(uuid)
        if (item != null && inv.isItemInCurrentOutfit(item)) return
        enforce(
            guard.canMutateItem(
                inv = inv,
                itemId = uuid,
                item = item,
                action = InventoryRlvaGuard.ItemMutationAction.RENAME,
                parentFolderId = folderUuid,
            ),
        )
    }

    override fun requireUpdateItemThumbnailAllowed(itemId: String) {
        val uuid = parseUuid(itemId) ?: return
        val inv = inventoryProvider()
        val item = inv.findItem(uuid)
        if (item != null && inv.isItemInCurrentOutfit(item)) return
        enforce(
            guard.canMutateItem(
                inv = inv,
                itemId = uuid,
                item = item,
                action = InventoryRlvaGuard.ItemMutationAction.UPDATE_THUMBNAIL,
            ),
        )
    }

    override fun requireUpdateItemPropertiesAllowed(
        updatedItem: InventoryItem,
        update: InventoryItemPropertiesUpdate,
    ) {
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(updatedItem.parentId) || inv.isItemInCurrentOutfit(updatedItem)) return
        val currentItem = inv.findItem(updatedItem.id)
        if (currentItem != null && inv.isItemInCurrentOutfit(currentItem)) return
        enforce(
            guard.canUpdateItemProperties(
                inv = inv,
                itemId = updatedItem.id,
                currentItem = currentItem,
                update = update,
                fallbackItem = updatedItem,
            ),
        )
    }

    override fun requireMoveItemAllowed(
        itemId: String,
        sourceParentFolderId: String?,
        targetFolderId: String,
    ) {
        val uuid = parseUuid(itemId) ?: return
        val sourceFolderUuid = parseUuid(sourceParentFolderId)
        val targetUuid = parseUuid(targetFolderId)
        val inv = inventoryProvider()
        if (sourceFolderUuid != null && inv.isCurrentOutfitFolder(sourceFolderUuid)) return
        if (targetUuid != null && inv.isCurrentOutfitFolder(targetUuid)) return
        val item = inv.findItem(uuid)
        if (item != null && inv.isItemInCurrentOutfit(item)) return
        val trashId = inv.trashFolderId()
        val action = if (targetUuid != null && trashId != null && (targetUuid == trashId || inv.isFolderInTrash(targetUuid))) {
            InventoryRlvaGuard.ItemMutationAction.TRASH
        } else {
            InventoryRlvaGuard.ItemMutationAction.MOVE
        }
        enforce(
            guard.canMutateItem(
                inv = inv,
                itemId = uuid,
                item = item,
                action = action,
                destinationFolderId = targetUuid,
                parentFolderId = sourceFolderUuid,
            ),
        )
    }

    override fun requireCopyItemAllowed(itemId: String, targetFolderId: String) {
        val uuid = parseUuid(itemId) ?: return
        val targetUuid = parseUuid(targetFolderId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(targetUuid)) return
        enforce(guard.canCopyItem(inv, uuid, inv.findItem(uuid), targetUuid))
    }

    override fun requireDeleteItemAllowed(itemId: String, parentFolderId: String?) {
        val uuid = parseUuid(itemId) ?: return
        val folderUuid = parseUuid(parentFolderId)
        val inv = inventoryProvider()
        if (folderUuid != null && inv.isCurrentOutfitFolder(folderUuid)) return
        val item = inv.findItem(uuid)
        if (item != null && inv.isItemInCurrentOutfit(item)) return
        enforce(
            guard.canMutateItem(
                inv = inv,
                itemId = uuid,
                item = item,
                action = InventoryRlvaGuard.ItemMutationAction.DELETE,
                parentFolderId = folderUuid,
            ),
        )
    }

    override fun requireCreateLinkAllowed(folderId: String, targetId: String) {
        val folderUuid = parseUuid(folderId) ?: return
        val targetUuid = parseUuid(targetId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(folderUuid)) return
        enforce(
            guard.canCreateLink(
                inv = inv,
                targetId = targetUuid,
                source = inv.findItem(targetUuid),
                targetFolderId = folderUuid,
            ),
        )
    }

    override fun requireCreateLinksAllowed(folderId: String, links: List<AisLinkRequest>) {
        if (links.isEmpty()) return
        val folderUuid = parseUuid(folderId) ?: return
        val inv = inventoryProvider()
        if (inv.isCurrentOutfitFolder(folderUuid)) return
        enforce(guard.canUseDestinationFolder(inv, folderUuid))
        for (link in links) {
            val targetUuid = parseUuid(link.targetId) ?: continue
            enforce(
                guard.canCreateLink(
                    inv = inv,
                    targetId = targetUuid,
                    source = inv.findItem(targetUuid),
                    targetFolderId = folderUuid,
                ),
            )
        }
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

internal fun ViewerSession.requireRlvaUpdateItemPropertiesAllowed(
    itemId: UUID,
    currentItem: InventoryItem?,
    update: InventoryItemPropertiesUpdate,
) {
    val decision = inventoryRlvaGuard.canUpdateItemProperties(
        inv = _inventory.value,
        itemId = itemId,
        currentItem = currentItem,
        update = update,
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

internal fun ViewerSession.requireRlvaShareItemAllowed(
    itemId: UUID,
    item: InventoryItem?,
) {
    val decision = inventoryRlvaGuard.canShareItem(
        inv = _inventory.value,
        itemId = itemId,
        item = item,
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

internal fun ViewerSession.requireRlvaDropItemToTaskAllowed(
    itemId: UUID,
    item: InventoryItem?,
) {
    val decision = inventoryRlvaGuard.canDropItemToTask(
        inv = _inventory.value,
        itemId = itemId,
        item = item,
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

internal fun ViewerSession.requireRlvaShareFolderAllowed(folderId: UUID) {
    val decision = inventoryRlvaGuard.canShareFolder(
        inv = _inventory.value,
        folderId = folderId,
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

internal fun ViewerSession.createInventoryMutationGate(): InventoryMutationGate = RlvaInventoryMutationGate(
    guard = inventoryRlvaGuard,
    inventoryProvider = { _inventory.value },
    onBlocked = { decision ->
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = decision.reason,
                typedReason = decision.typedReason,
            ),
        )
    },
)
