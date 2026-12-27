package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.LIBRARY_OUTFIT_COPY_CONCURRENCY
import app.linkpoint.core.inventory.InventoryLinkManagerCoordinator
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal class ViewerSessionInventorySingleMutationHandler(
    private val session: ViewerSession,
    private val evictionGuardHandler: ViewerSessionInventoryEvictionGuardHandler,
) {
    /**
     * Remove a landmark from the `Favorites` folder (`typeDefault == 23`).
     * Moves the Favorites entry to Trash if another copy exists outside Favorites,
     * or moves it into `Landmarks` (`typeDefault == 3`) if it only existed in Favorites.
     */
    suspend fun unpinLandmarkFromFavoritesAsync(itemId: UUID): Boolean {
        with(session) {
            requireConnected()
            ensurePlacesFoldersLoaded()
            val inv = _inventory.value
            val favId = favoritesFolderId(inv) ?: return false
            val favItems = inv.items[favId].orEmpty()
            val directMatch = favItems.firstOrNull { it.id == itemId }
            val targetItem = directMatch ?: run {
                val source = inv.findItem(itemId) ?: return false
                val sourceAssetId = inv.resolveItem(source).assetId
                favItems.firstOrNull { fav ->
                    val favResolved = inv.resolveItem(fav)
                    (sourceAssetId != null && favResolved.assetId == sourceAssetId) ||
                        (sourceAssetId == null && fav.name.equals(source.name, ignoreCase = true))
                }
            } ?: return false

            val resolvedAsset = inv.resolveItem(targetItem).assetId
            val trashId = inv.trashFolderId()
            val existsOutsideFavorites = inv.items.any { (folderId, list) ->
                folderId != favId &&
                    folderId != trashId &&
                    !inv.isFolderInTrash(folderId) &&
                    !inv.isLibraryFolder(folderId) &&
                    list.any { other ->
                        other.id != targetItem.id &&
                            !inv.isItemInTrash(other) &&
                            !inv.isLibraryItem(other) &&
                            inv.effectiveAssetType(other) == FT_LANDMARK &&
                            (
                                (resolvedAsset != null && inv.resolveItem(other).assetId == resolvedAsset) ||
                                    (resolvedAsset == null && other.name.equals(targetItem.name, ignoreCase = true))
                                )
                    }
            }
            val destFolder = when {
                existsOutsideFavorites && trashId != null -> trashId
                !existsOutsideFavorites -> landmarksFolderId(inv) ?: trashId
                else -> null
            }
            if (destFolder != null && destFolder != favId) {
                if (destFolder == trashId) {
                    trashInventoryItemAsync(targetItem.id)
                } else {
                    moveInventoryItemAsync(targetItem.id, destFolder)
                }
            } else {
                removeInventoryItemAsync(targetItem.id)
            }
            return true
        }
    }

    fun unpinLandmarkFromFavorites(itemId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    unpinLandmarkFromFavoritesAsync(itemId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not unpin landmark from Favorites", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.UNPIN_FAVORITE, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    /** Resolve the resident's preferred destination folder for an incoming asset type, falling back to inventory root. */
    fun defaultFolderForAssetType(assetType: Int): UUID {
        with(session) {
            val inv = _inventory.value
            if (assetType == 8) return inv.rootId ?: UUID(0, 0)
            if (assetType >= 0) {
                inv.personalSystemFolderId(assetType)?.let { return it }
            }
            if (assetType == 49) {
                inv.personalSystemFolderId(6)?.let { return it }
            }
            return inv.rootId ?: UUID(0, 0)
        }
    }

    suspend fun createInventoryFolderAsync(parentId: UUID, name: String, folderType: Int = -1): UUID {
        with(session) {
            requireConnected()
            requireNotLibraryFolder(parentId, "Cannot create folders inside the Library.", SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.FOLDER))
            requireNotCurrentOutfitFolder(parentId, "Cannot create folders inside Current Outfit.")
            val clean = name.trim().ifBlank { "New Folder" }.take(63)
            val fallbackId = UUID.randomUUID()
            val returnedIdStr = inventoryRepository()
                .createFolder(parentId.toString(), clean, folderType = folderType, preferredFolderId = fallbackId)
            val newId = UUID.fromString(returnedIdStr)
            require(newId != parentId) { "Inventory service returned the parent as the new folder ID." }
            recordLocalInventoryIds(fallbackId, newId)
            updateInventoryState { st, _ ->
                st.copy(
                    folders = st.folders + (newId to InventoryFolder(newId, parentId, clean, folderType, 0)),
                    items = st.items + (newId to st.items[newId].orEmpty()),
                    loaded = st.loaded + newId,
                )
            }
            return newId
        }
    }

    fun createInventoryFolder(parentId: UUID, name: String): UUID {
        with(session) {
            requireConnected()
            requireNotLibraryFolder(parentId, "Cannot create folders inside the Library.", SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.FOLDER))
            requireNotCurrentOutfitFolder(parentId, "Cannot create folders inside Current Outfit.")
            val pendingId = UUID.randomUUID()
            recordLocalInventoryIds(pendingId)
            scope.launch {
                try {
                    val clean = name.trim().ifBlank { "New Folder" }.take(63)
                    val returnedIdStr = inventoryRepository()
                        .createFolder(parentId.toString(), clean, folderType = -1, preferredFolderId = pendingId)
                    val newId = UUID.fromString(returnedIdStr)
                    require(newId != parentId) { "Inventory service returned the parent as the new folder ID." }
                    recordLocalInventoryIds(pendingId, newId)
                    updateInventoryState { st, _ ->
                        st.copy(
                            folders = st.folders + (newId to InventoryFolder(newId, parentId, clean, -1, 0)),
                            items = st.items + (newId to st.items[newId].orEmpty()),
                            loaded = st.loaded + newId,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not create folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.CREATE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
            return pendingId
        }
    }

    suspend fun renameInventoryFolderAsync(folderId: UUID, newName: String) {
        with(session) {
            requireConnected()
            val clean = newName.trim().take(63)
            require(clean.isNotEmpty()) { "Folder name cannot be blank" }
            val existing = evictionGuardHandler.requireMutableFolder(folderId)
            inventoryRepository().renameFolder(
                folderId = folderId.toString(),
                parentId = (existing.parentId ?: UUID(0L, 0L)).toString(),
                newName = clean,
                folderType = existing.typeDefault,
            )
            updateInventoryState { st, _ ->
                val latest = st.folders[folderId] ?: existing
                st.copy(folders = st.folders + (folderId to latest.copy(name = clean)))
            }
        }
    }

    fun renameInventoryFolder(folderId: UUID, newName: String) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    renameInventoryFolderAsync(folderId, newName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not rename folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.RENAME_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    /**
     * Updates or clears an inventory folder's synced AISv3 thumbnail (`thumbnail.asset_id`).
     * Returns `true` when persisted to the grid via AISv3, or `false` when AISv3 is unavailable
     * on the current grid (e.g. OpenSim or legacy grids).
     */
    suspend fun updateInventoryFolderThumbnailAsync(
        folderId: UUID,
        thumbnailId: UUID?,
    ): Boolean {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val existing = state.folders[folderId]
                ?: throw IllegalArgumentException("Folder not found: $folderId")
            require(!state.isLibraryFolder(folderId)) { "Library folders are read-only and cannot be modified." }
            require(!state.isFolderInTrash(folderId) && folderId != state.trashFolderId()) {
                "Move this folder out of Trash before changing its thumbnail."
            }
            // A BoM sentinel names no thumbnail texture: clear like the null
            // UUID instead of persisting/storing it. Blank/invisible stay real.
            val effectiveThumb = thumbnailId?.takeUnless {
                it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
            }
            val result = inventoryRepository().updateCategoryThumbnail(
                folderId = folderId.toString(),
                thumbnailId = effectiveThumb,
            )
            if (!result.usedAis) {
                return false
            }
            updateInventoryState { st, _ ->
                val latest = st.folders[folderId] ?: existing
                st.copy(folders = st.folders + (folderId to latest.copy(thumbnailId = effectiveThumb)))
            }
            return true
        }
    }

    /**
     * Updates or clears an inventory item's synced AISv3 thumbnail (`thumbnail.asset_id`).
     * Returns `true` when persisted to the grid via AISv3, or `false` when AISv3 is unavailable
     * on the current grid.
     */
    suspend fun updateInventoryItemThumbnailAsync(
        itemId: UUID,
        thumbnailId: UUID?,
    ): Boolean {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val currentItem = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireNotLibraryItem(currentItem, "Library items are read-only and cannot be modified.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.MODIFY))
            require(!currentItem.isLink) { "Inventory links are read-only and cannot be modified." }
            require(!state.isItemInTrash(currentItem)) { "Move this item out of Trash before changing its thumbnail." }
            require(!state.isItemInCurrentOutfit(currentItem)) { "Items in Current Outfit cannot be modified directly." }
            val effectiveThumb = thumbnailId?.takeUnless {
                it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
            }
            val result = inventoryRepository().updateItemThumbnail(
                itemId = itemId.toString(),
                thumbnailId = effectiveThumb,
            )
            if (!result.usedAis) {
                return false
            }
            updateInventoryState { st, _ ->
                val updatedItems = st.items.mapValues { (_, list) ->
                    if (list.any { it.id == itemId }) {
                        list.map { if (it.id == itemId) it.copy(thumbnailId = effectiveThumb) else it }
                    } else {
                        list
                    }
                }
                st.copy(items = updatedItems)
            }
            return true
        }
    }

    fun requireValidInventoryDestination(
        destinationFolderId: UUID,
        movingFolderId: UUID? = null,
        allowTrash: Boolean = false,
    ) {
        with(session) {
            val state = _inventory.value
            val reason = state.destinationValidationReason(
                destinationFolderId = destinationFolderId,
                movingFolderId = movingFolderId,
                allowTrash = allowTrash,
            )
            val error = state.destinationValidationError(
                destinationFolderId = destinationFolderId,
                movingFolderId = movingFolderId,
                allowTrash = allowTrash,
            )
            if (error != null && reason != null) {
                _notices.tryEmit(ViewerNotice.Error(text = error, typedReason = reason))
                throw IllegalArgumentException(error)
            }
        }
    }

    suspend fun reconcileCofFolderLinksForRemovedFolders(affectedFolderIds: Set<UUID>) {
        with(session) {
            if (affectedFolderIds.isEmpty() || tearingDown || _state.value != ConnectionState.CONNECTED) return
            val inv = _inventory.value
            val cofId = inv.currentOutfitFolderId() ?: return
            if (cofId in inv.loaded) {
                val hasMatchingLink = inv.items[cofId].orEmpty().any { entry ->
                    entry.assetType == AT_LINK_FOLDER &&
                        entry.assetId != null &&
                        entry.assetId in affectedFolderIds
                }
                if (!hasMatchingLink) return
            }
            appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                val _ = cofCoordinator.removeFolderLinksMatching(affectedFolderIds)
            }
        }
    }

    suspend fun moveInventoryFolderInternal(
        folderId: UUID,
        newParentId: UUID,
        allowTrash: Boolean,
        reconcileCofLinks: Boolean = true,
    ): Set<UUID> {
        with(session) {
            requireConnected()
            val existing = evictionGuardHandler.requireMutableFolder(folderId)
            if (allowTrash) {
                evictionGuardHandler.requireFolderHasNoWornDescendant(existing, WornItemBlockedAction.TRASH)
            }
            requireValidInventoryDestination(
                destinationFolderId = newParentId,
                movingFolderId = folderId,
                allowTrash = allowTrash,
            )
            if (existing.parentId == newParentId) return emptySet()
            inventoryRepository().moveCategory(
                folderId = folderId.toString(),
                targetFolderId = newParentId.toString(),
                sourceParentFolderId = existing.parentId.toString(),
            )
            var affectedTrashFolderIds: Set<UUID> = emptySet()
            updateInventoryState { st, _ ->
                val trashId = st.trashFolderId()
                val movingToTrash = trashId != null && (newParentId == trashId || st.isFolderInTrash(newParentId))
                if (movingToTrash) {
                    affectedTrashFolderIds = st.subtreeFolderIds(folderId)
                }
                val latest = st.folders[folderId] ?: existing
                st.copy(folders = st.folders + (folderId to latest.copy(parentId = newParentId)))
            }
            if (reconcileCofLinks && affectedTrashFolderIds.isNotEmpty()) {
                reconcileCofFolderLinksForRemovedFolders(affectedTrashFolderIds)
            }
            return affectedTrashFolderIds
        }
    }

    fun moveInventoryFolder(folderId: UUID, newParentId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    moveInventoryFolderAsync(folderId, newParentId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    suspend fun trashInventoryFolderAsync(folderId: UUID) {
        with(session) {
            val trash = trashFolderId()
                ?: throw IllegalStateException("This grid has no Trash folder.")
            val _ = moveInventoryFolderInternal(folderId, trash, allowTrash = true)
        }
    }

    suspend fun removeInventoryFolderInternal(
        folderId: UUID,
        reconcileCofLinks: Boolean,
    ): Set<UUID> {
        with(session) {
            requireConnected()
            val existing = evictionGuardHandler.requireMutableFolder(folderId)
            evictionGuardHandler.requireFolderHasNoWornDescendant(existing, WornItemBlockedAction.DELETE)
            val preDeleteSubtreeIds = _inventory.value.subtreeFolderIds(folderId)
            inventoryRepository().deleteFolder(
                folderId = folderId.toString(),
                parentFolderId = existing.parentId.toString(),
            )
            var removedIds: Set<UUID> = emptySet()
            updateInventoryState { st, index ->
                removedIds = preDeleteSubtreeIds + st.subtreeFolderIds(folderId)
                for (fid in removedIds) {
                    st.items[fid]?.forEach { item ->
                        if (index[item.id] == fid) index.remove(item.id)
                    }
                }
                st.copy(
                    folders = st.folders - removedIds,
                    items = st.items - removedIds,
                    loaded = st.loaded - removedIds,
                )
            }
            if (reconcileCofLinks && removedIds.isNotEmpty()) {
                reconcileCofFolderLinksForRemovedFolders(removedIds)
            }
            return removedIds
        }
    }

    fun removeInventoryFolder(folderId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    removeInventoryFolderAsync(folderId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: InventoryGuardException) {
                    // Guard already emitted a typed error notice.
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not delete folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.DELETE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    suspend fun renameInventoryItemAsync(itemId: UUID, newName: String) {
        with(session) {
            requireConnected()
            val clean = newName.trim().take(63)
            require(clean.isNotEmpty()) { "Item name cannot be blank" }
            val currentItem = _inventory.value.items.values.asSequence().flatten().firstOrNull { it.id == itemId }
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireNotLibraryItem(currentItem, "Library items are read-only and cannot be renamed.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.RENAME))
            evictionGuardHandler.requireItemNotInCurrentOutfit(currentItem, "Items in Current Outfit cannot be renamed directly.", SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.RENAME))
            inventoryRepository().renameItem(
                itemId = itemId.toString(),
                currentFolderId = currentItem.parentId.toString(),
                newName = clean,
            )
            updateInventoryState { st, _ ->
                val updatedItems = st.items.mapValues { (_, list) ->
                    if (list.any { it.id == itemId }) {
                        list.map { if (it.id == itemId) it.copy(name = clean) else it }
                            .sortedBy { it.name.lowercase() }
                    } else {
                        list
                    }
                }
                st.copy(items = updatedItems)
            }
        }
    }

    fun renameInventoryItem(itemId: UUID, newName: String) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    renameInventoryItemAsync(itemId, newName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not rename item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.RENAME_ITEM, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    /**
     * Update an inventory item's description, permissions, and/or sale settings via AISv3
     * `PATCH /item/{itemId}` with automatic UDP `UpdateInventoryItem` fallback.
     * Rejects read-only targets (Library, links, Trash, Current Outfit), enforces
     * [InventoryItem.effectiveAllowedMask] clamping, and enforces Second Life's Next-Owner
     * Copy-or-Transfer invariant so invalid permission masks are never sent to the grid.
     */
    suspend fun updateInventoryItemPropertiesAsync(
        itemId: UUID,
        update: InventoryItemPropertiesUpdate,
    ): InventoryItem {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val currentItem = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireNotLibraryItem(currentItem, "Library items are read-only and cannot be modified.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.MODIFY))
            require(!currentItem.isLink) { "Inventory links are read-only and cannot be modified." }
            require(!state.isItemInTrash(currentItem)) { "Move this item out of Trash before editing its properties." }
            require(!state.isItemInCurrentOutfit(currentItem)) { "Items in Current Outfit cannot be modified directly." }
            val allowed = currentItem.effectiveAllowedMask()
            val cleanName = update.name?.trim()?.take(63)?.takeIf { it.isNotEmpty() }
            val cleanDescription = update.description?.take(127)
            val clampedNextOwner = update.nextOwnerMask?.let { requested ->
                val clamped = (requested and allowed) or (currentItem.nextOwnerMask and InventoryPermissions.PERM_CMT.inv())
                val allowedCopyOrTransfer = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER
                if ((allowed and allowedCopyOrTransfer) != 0L) {
                    require((clamped and allowedCopyOrTransfer) != 0L) {
                        "Next-owner permissions must keep either Copy or Transfer enabled."
                    }
                }
                clamped
            }
            val clampedGroup = update.groupMask?.let { requested ->
                (requested and allowed) or (currentItem.groupMask and InventoryPermissions.PERM_CMT.inv())
            }
            val clampedEveryone = update.everyoneMask?.let { requested ->
                (requested and allowed) or (currentItem.everyoneMask and InventoryPermissions.PERM_CMT.inv())
            }
            val validatedSaleType = update.saleType?.also {
                require(it in InventorySaleType.NOT_FOR_SALE..InventorySaleType.CONTENTS) {
                    "Invalid sale type: $it"
                }
            }
            val validatedSalePrice = update.salePrice?.also {
                require(it >= 0) { "Sale price cannot be negative" }
            }
            val effectiveThumbnailId = when {
                update.clearThumbnail -> null

                update.thumbnailId != null -> update.thumbnailId.takeUnless {
                    it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
                }

                else -> currentItem.thumbnailId
            }
            val sanitizedUpdate = InventoryItemPropertiesUpdate(
                name = cleanName,
                description = cleanDescription,
                nextOwnerMask = clampedNextOwner,
                groupMask = clampedGroup,
                everyoneMask = clampedEveryone,
                saleType = validatedSaleType,
                salePrice = validatedSalePrice,
                groupId = update.groupId,
                groupOwned = update.groupOwned,
                thumbnailId = if (update.clearThumbnail) {
                    null
                } else {
                    update.thumbnailId?.takeUnless {
                        it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
                    }
                },
                clearThumbnail = update.clearThumbnail || update.thumbnailId == Messages.NULL_UUID ||
                    (update.thumbnailId?.let { AvatarTextureSlots.isBomSentinel(it) } == true),
            )
            val candidate = currentItem.copy(
                name = cleanName ?: currentItem.name,
                description = cleanDescription ?: currentItem.description,
                nextOwnerMask = clampedNextOwner ?: currentItem.nextOwnerMask,
                groupMask = clampedGroup ?: currentItem.groupMask,
                everyoneMask = clampedEveryone ?: currentItem.everyoneMask,
                saleType = validatedSaleType ?: currentItem.saleType,
                salePrice = validatedSalePrice ?: currentItem.salePrice,
                groupId = update.groupId ?: currentItem.groupId,
                groupOwned = update.groupOwned ?: currentItem.groupOwned,
                thumbnailId = effectiveThumbnailId,
            )
            val updatedItem = candidate.withRecomputedCrc32()
            inventoryRepository().updateItemProperties(updatedItem, sanitizedUpdate)
            updateInventoryState { st, _ ->
                val updatedItems = st.items.mapValues { (_, list) ->
                    if (list.any { it.id == itemId }) {
                        list.map { if (it.id == itemId) updatedItem else it }
                            .sortedBy { it.name.lowercase() }
                    } else {
                        list
                    }
                }
                st.copy(items = updatedItems)
            }
            return updatedItem
        }
    }

    fun requireRlvaCanShare(recipientId: UUID? = null) {
        with(session) {
            if (!rlva.canShare(recipientId)) {
                val msg = "Sharing inventory is blocked by RLVa restrictions."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaShareRestricted))
                throw IllegalStateException(msg)
            }
        }
    }

    /**
     * Send an outbound inventory offer (`ImDialog.INVENTORY_OFFERED`) for a single transferable item
     * to [recipientId], matching Official Viewer `llgiveinventory.cpp`.
     *
     * Rejects links, trashed items, no-transfer items, and null/self recipients.
     * Generates a fresh transaction UUID for each offer and removes no-copy items from local
     * [inventory] state immediately after sending.
     */
    fun shareInventoryItem(itemId: UUID, recipientId: UUID, recipientName: String = ""): UUID {
        with(session) {
            requireConnected()
            require(recipientId != Messages.NULL_UUID) { "Recipient UUID cannot be null." }
            require(recipientId != agentId) { "Choose another resident to receive this item." }
            requireRlvaCanShare(recipientId)
            val state = _inventory.value
            val item = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireNotLibraryItem(item, "Library items cannot be shared directly. Copy the item to your inventory first.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.SHARE))
            require(!item.isLink) { "Inventory links cannot be shared directly." }
            require(item.canOwnerTransfer) { "This item is not transferable." }
            require(!state.isItemInTrash(item)) { "Move this item out of Trash before sharing it." }
            require(!state.isItemInCurrentOutfit(item)) { "Items in Current Outfit cannot be shared directly." }
            if (!item.canOwnerCopy) {
                evictionGuardHandler.requireItemNotActivelyWorn(item.id, item, WornItemBlockedAction.SHARE)
            }
            val activeCircuit = circuit ?: throw IllegalStateException("Not connected to a simulator.")
            val offerSessionId = UUID.randomUUID()
            val bucket = Messages.encodeInventoryOfferBucket(item.assetType, item.id)
            activeCircuit.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = login?.fullName ?: selfName ?: "",
                    toId = recipientId,
                    text = item.name,
                    dialog = ImDialog.INVENTORY_OFFERED,
                    sessionIdForIm = offerSessionId,
                    binaryBucket = bucket,
                ),
            )
            if (!item.canOwnerCopy) {
                updateInventoryState { st, index ->
                    index.remove(item.id)
                    st.copy(items = st.items.mapValues { (_, list) -> list.filterNot { it.id == item.id } })
                }
            }
            val targetLabel = recipientName.ifBlank { names[recipientId] ?: "resident" }
            system("Offered \"${item.name}\" to $targetLabel")
            return offerSessionId
        }
    }

    /**
     * Send an outbound inventory offer (`ImDialog.INVENTORY_OFFERED`, `AT_CATEGORY = 8`) for a
     * non-protected user folder to [recipientId].
     *
     * Requires every folder in the subtree rooted at [folderId] to be loaded so inventory links
     * and non-transferable items cannot bypass validation. Call [shareInventoryFolderAsync] to
     * prefetch unloaded subfolders automatically before sending the offer.
     */
    fun shareInventoryFolder(folderId: UUID, recipientId: UUID, recipientName: String = ""): UUID {
        with(session) {
            requireConnected()
            require(recipientId != Messages.NULL_UUID) { "Recipient UUID cannot be null." }
            require(recipientId != agentId) { "Choose another resident to receive this folder." }
            requireRlvaCanShare(recipientId)
            val folder = evictionGuardHandler.requireMutableFolder(folderId)
            val state = _inventory.value
            require(!state.isFolderInTrash(folderId)) {
                "Move this folder out of Trash before sharing it."
            }
            val initialSubtreeIds = state.subtreeFolderIds(folder.id)
            val unloadedFolderIds = ArrayList<UUID>()
            for (fid in initialSubtreeIds) {
                if (fid !in state.loaded) {
                    unloadedFolderIds.add(fid)
                }
                for (item in state.items[fid].orEmpty()) {
                    require(!item.isLink) { "Folders containing inventory links cannot be shared directly." }
                    require(item.canOwnerTransfer) { "Folders containing non-transferable items cannot be shared." }
                }
            }
            evictionGuardHandler.requireFolderHasNoWornDescendant(folder, WornItemBlockedAction.SHARE)
            check(unloadedFolderIds.isEmpty()) {
                "Folder contents are not fully loaded yet. Load all subfolders before sharing."
            }
            val activeCircuit = circuit ?: throw IllegalStateException("Not connected to a simulator.")
            val activeLogin = login ?: throw IllegalStateException("Not connected to a simulator.")
            val offerSessionId = UUID.randomUUID()
            val bucket = Messages.encodeInventoryOfferBucket(assetType = 8, objectId = folder.id)
            activeCircuit.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = activeLogin.fullName,
                    toId = recipientId,
                    text = folder.name,
                    dialog = ImDialog.INVENTORY_OFFERED,
                    sessionIdForIm = offerSessionId,
                    binaryBucket = bucket,
                ),
            )
            updateInventoryState { st, index ->
                val subtreeIds = st.subtreeFolderIds(folder.id)
                var changed = false
                val updatedItems = st.items.mapValues { (fid, list) ->
                    if (fid !in subtreeIds) {
                        list
                    } else {
                        list.filter { item ->
                            if (!item.isLink && item.canOwnerTransfer && !item.canCopy) {
                                if (index[item.id] == fid) index.remove(item.id)
                                changed = true
                                false
                            } else {
                                true
                            }
                        }
                    }
                }
                if (changed) st.copy(items = updatedItems) else st
            }
            val targetLabel = recipientName.ifBlank { names[recipientId] ?: "resident" }
            system("Offered folder \"${folder.name}\" to $targetLabel")
            return offerSessionId
        }
    }

    /**
     * Load any unloaded subfolders under [folderId], validate every descendant item for inventory
     * links and transfer permission, and send an outbound inventory offer
     * (`ImDialog.INVENTORY_OFFERED`, `AT_CATEGORY = 8`) to [recipientId].
     */
    suspend fun shareInventoryFolderAsync(
        folderId: UUID,
        recipientId: UUID,
        recipientName: String = "",
    ): UUID {
        with(session) {
            requireConnected()
            require(recipientId != Messages.NULL_UUID) { "Recipient UUID cannot be null." }
            require(recipientId != agentId) { "Choose another resident to receive this folder." }
            requireRlvaCanShare(recipientId)
            val folder = evictionGuardHandler.requireMutableFolder(folderId)
            val initialState = _inventory.value
            require(!initialState.isFolderInTrash(folderId)) {
                "Move this folder out of Trash before sharing it."
            }
            for (fid in initialState.subtreeFolderIds(folderId)) {
                for (item in initialState.items[fid].orEmpty()) {
                    require(!item.isLink) { "Folders containing inventory links cannot be shared directly." }
                    require(item.canOwnerTransfer) { "Folders containing non-transferable items cannot be shared." }
                }
            }
            evictionGuardHandler.requireFolderHasNoWornDescendant(folder, WornItemBlockedAction.SHARE)
            val sharePins = LinkedHashSet<UUID>()
            return try {
                fetchInventorySubtreesInternal(listOf(folderId), sharePins)
                shareInventoryFolder(folderId, recipientId, recipientName)
            } finally {
                releaseSubtreePrefetchPinsAndEvict(sharePins)
            }
        }
    }

    suspend fun moveInventoryItemInternal(
        itemId: UUID,
        newFolderId: UUID,
        newName: String = "",
        allowTrash: Boolean,
        deferredActiveRefreshes: MutableSet<UUID>? = null,
    ) {
        with(session) {
            requireConnected()
            val source = _inventory.value.findItem(itemId)
            source?.let {
                requireNotLibraryItem(
                    it,
                    if (allowTrash) {
                        "Library items are read-only and cannot be moved to Trash."
                    } else {
                        "Library items are read-only and cannot be moved."
                    },
                    SessionNoticeReason.LibraryItemReadOnly(
                        if (allowTrash) LibraryItemAction.MOVE_TO_TRASH else LibraryItemAction.MOVE,
                    ),
                )
                evictionGuardHandler.requireItemNotInCurrentOutfit(
                    it,
                    if (allowTrash) {
                        "Items in Current Outfit cannot be moved to Trash directly. Take off or detach the worn item instead."
                    } else {
                        "Items in Current Outfit cannot be moved directly."
                    },
                    SessionNoticeReason.CurrentOutfitItemProtected(
                        if (allowTrash) CurrentOutfitItemAction.MOVE_TO_TRASH else CurrentOutfitItemAction.MOVE,
                    ),
                )
            }
            if (allowTrash) {
                evictionGuardHandler.requireItemNotActivelyWorn(itemId, source, WornItemBlockedAction.TRASH)
            }
            requireValidInventoryDestination(
                destinationFolderId = newFolderId,
                allowTrash = allowTrash,
            )
            val cleanName = newName.trim().take(63)
            inventoryRepository().moveItem(
                itemId = itemId.toString(),
                targetFolderId = newFolderId.toString(),
                newName = cleanName,
                sourceParentFolderId = source?.parentId?.toString(),
            )
            var shouldRefreshActiveDestination = false
            updateInventoryState { st, index ->
                var moved: InventoryItem? = null
                val stripped = st.items.mapValues { (_, list) ->
                    val hit = list.firstOrNull { it.id == itemId }
                    if (hit != null) {
                        moved = hit.copy(parentId = newFolderId, name = cleanName.ifBlank { hit.name }).withRecomputedCrc32()
                        list.filterNot { it.id == itemId }
                    } else {
                        list
                    }
                }
                val item = moved
                if (item != null) {
                    index[itemId] = newFolderId
                    val dest = (stripped[newFolderId].orEmpty() + item).sortedBy { it.name.lowercase() }
                    st.copy(items = stripped + (newFolderId to dest))
                } else if (newFolderId in st.loaded) {
                    shouldRefreshActiveDestination = lastOpenedFolderId == newFolderId
                    st.copy(loaded = st.loaded - newFolderId)
                } else {
                    st
                }
            }
            if (shouldRefreshActiveDestination) {
                if (deferredActiveRefreshes != null) {
                    val _ = deferredActiveRefreshes.add(newFolderId)
                } else {
                    scheduleActiveInventoryFolderRefresh(newFolderId)
                }
            }
        }
    }

    fun scheduleActiveInventoryFolderRefresh(folderId: UUID) {
        with(session) {
            val job = scope.launch {
                try {
                    val shouldRefresh = synchronized(inventoryLock) {
                        lastOpenedFolderId == folderId && folderId !in _inventory.value.loaded
                    }
                    if (!shouldRefresh) return@launch
                    fetchInventoryFolder(folderId, force = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort background refresh; destination remains invalidated in st.loaded for retry.
                }
            }
            evictionGuardHandler.trackSessionJob(job)
        }
    }

    fun moveInventoryItem(itemId: UUID, newFolderId: UUID, newName: String = "") {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    moveInventoryItemAsync(itemId, newFolderId, newName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_ITEM, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    suspend fun copyInventoryItemAsync(itemId: UUID, targetFolderId: UUID, newName: String = ""): UUID {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val source = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            evictionGuardHandler.requireItemNotInCurrentOutfit(source, "Items in Current Outfit cannot be copied directly.", SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.COPY))
            if (state.isItemInTrash(source)) {
                val msg = "Restore \"${source.name}\" from Trash before copying it."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(source.name, TrashBlockedAction.COPY)))
                throw IllegalArgumentException(msg)
            }
            if (source.isLink) {
                val msg = "Cannot copy inventory link \"${source.name}\"."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CannotCopyInventoryLink(source.name)))
                throw IllegalArgumentException(msg)
            }
            if (!source.canOwnerCopy) {
                val msg = "Cannot copy \"${source.name}\" because you do not have copy permission."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.NoCopyPermission(source.name)))
                throw IllegalArgumentException(msg)
            }
            requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
            val isLibrarySource = state.isLibraryItem(source)
            val sourceOwnerId = if (isLibrarySource) {
                state.libraryOwnerId
                    ?: source.ownerId.takeUnless { it == Messages.NULL_UUID }
                    ?: agentId
            } else {
                agentId
            }
            val cleanName = newName.trim().take(63)
            val expectedName = cleanName.ifBlank { source.name }
            val beforeIds = _inventory.value.items[targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            val returnedIdStr = inventoryRepository()
                .copyItem(itemId.toString(), targetFolderId.toString(), cleanName, oldAgentId = sourceOwnerId)
            val copiedId = returnedIdStr
                ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?.takeIf { it != Messages.NULL_UUID && it != itemId && it != targetFolderId }
            if (copiedId != null) {
                recordLocalInventoryIds(copiedId)
                val copiedItem = source.copy(
                    id = copiedId,
                    parentId = targetFolderId,
                    name = expectedName,
                    ownerId = if (isLibrarySource) agentId else source.ownerId,
                ).withRecomputedCrc32()
                updateInventoryState { st, index ->
                    val currentDest = st.items[targetFolderId].orEmpty()
                    val resolvedItem = currentDest.firstOrNull { it.id == copiedId } ?: copiedItem
                    val dest = (currentDest.filterNot { it.id == copiedId } + resolvedItem)
                        .sortedBy { it.name.lowercase() }
                    index[copiedId] = targetFolderId
                    st.copy(items = st.items + (targetFolderId to dest))
                }
                return copiedId
            }
            var refreshError: Throwable? = null
            try {
                fetchInventoryFolder(targetFolderId, force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                refreshError = t
            }
            val candidates = _inventory.value.items[targetFolderId].orEmpty().filter { candidate ->
                candidate.id != Messages.NULL_UUID &&
                    candidate.id != source.id &&
                    candidate.id != targetFolderId &&
                    candidate.id !in beforeIds &&
                    candidate.assetType == source.assetType &&
                    (source.assetId == null || candidate.assetId == null || candidate.assetId == source.assetId)
            }
            val matched = candidates.firstOrNull { it.name.equals(expectedName, ignoreCase = true) }
                ?: candidates.firstOrNull { it.name.equals(source.name, ignoreCase = true) }
                ?: candidates.firstOrNull()
                ?: throw java.io.IOException(
                    "Server did not confirm inventory copy of \"${source.name}\".",
                    refreshError,
                )
            recordLocalInventoryIds(matched.id)
            return matched.id
        }
    }

    fun copyInventoryItem(itemId: UUID, targetFolderId: UUID, newName: String = "") {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    copyInventoryItemAsync(itemId, targetFolderId, newName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not copy item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.COPY_ITEM, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    @JvmName("copyInventoryItemIdsBatchAsync")
    suspend fun copyInventoryItemsBatchAsync(
        itemIds: List<UUID>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = with(session) {
        copyInventoryItemsBatchAsync(
            requests = itemIds.map { InventoryCopyBatchRequest(itemId = it) },
            targetFolderId = targetFolderId,
        )
    }

    /**
     * Copies multiple inventory items into [targetFolderId] with bounded UDP concurrency
     * ([LIBRARY_OUTFIT_COPY_CONCURRENCY]), a single coalesced [updateInventoryState] commit for
     * directly confirmed copies, and at most one deferred [fetchInventoryFolder] when any copy
     * reply omits a confirmed UUID. Per-item validation and transport errors are isolated so one
     * invalid or rejected item never aborts other items in the batch.
     */
    suspend fun copyInventoryItemsBatchAsync(
        requests: List<InventoryCopyBatchRequest>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult {
        with(session) {
            requireConnected()
            requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
            if (requests.isEmpty()) return InventoryCopyBatchResult(emptyList())

            val initialState = _inventory.value
            val outcomes = arrayOfNulls<InventoryCopyBatchOutcome>(requests.size)
            val validRequests = ArrayList<ValidatedBatchCopyRequest>(requests.size)

            for (index in requests.indices) {
                val req = requests[index]
                try {
                    val source = initialState.findItem(req.itemId)
                        ?: throw IllegalArgumentException("Item not found: ${req.itemId}")
                    evictionGuardHandler.requireItemNotInCurrentOutfit(
                        source,
                        "Items in Current Outfit cannot be copied directly.",
                        SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.COPY),
                    )
                    if (initialState.isItemInTrash(source)) {
                        val msg = "Restore \"${source.name}\" from Trash before copying it."
                        val _ = _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.ItemInTrashBeforeAction(source.name, TrashBlockedAction.COPY),
                            ),
                        )
                        throw IllegalArgumentException(msg)
                    }
                    if (source.isLink) {
                        val msg = "Cannot copy inventory link \"${source.name}\"."
                        val _ = _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.CannotCopyInventoryLink(source.name),
                            ),
                        )
                        throw IllegalArgumentException(msg)
                    }
                    if (!source.canOwnerCopy) {
                        val msg = "Cannot copy \"${source.name}\" because you do not have copy permission."
                        val _ = _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.NoCopyPermission(source.name),
                            ),
                        )
                        throw IllegalArgumentException(msg)
                    }
                    val isLibrarySource = initialState.isLibraryItem(source)
                    val sourceOwnerId = if (isLibrarySource) {
                        initialState.libraryOwnerId
                            ?: source.ownerId.takeUnless { it == Messages.NULL_UUID }
                            ?: agentId
                    } else {
                        agentId
                    }
                    val cleanName = req.newName.trim().take(63)
                    val expectedName = cleanName.ifBlank { source.name }
                    validRequests += ValidatedBatchCopyRequest(
                        originalIndex = index,
                        source = source,
                        sourceOwnerId = sourceOwnerId,
                        isLibrarySource = isLibrarySource,
                        cleanName = cleanName,
                        expectedName = expectedName,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    outcomes[index] = InventoryCopyBatchOutcome(
                        sourceItemId = req.itemId,
                        error = e,
                    )
                }
            }

            if (validRequests.isEmpty()) {
                return InventoryCopyBatchResult(outcomes.map { it!! })
            }

            val beforeIds = initialState.items[targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            val repo = inventoryRepository()
            val workerOutcomes = arrayOfNulls<BatchCopyWorkerOutcome>(validRequests.size)
            val nextIndex = AtomicInteger(0)
            val workerCount = minOf(LIBRARY_OUTFIT_COPY_CONCURRENCY, validRequests.size)

            coroutineScope {
                repeat(workerCount) {
                    launch {
                        while (true) {
                            ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= validRequests.size) break
                            val req = validRequests[idx]
                            workerOutcomes[idx] = try {
                                if (_state.value != ConnectionState.CONNECTED) {
                                    BatchCopyWorkerOutcome.Failed(IllegalStateException("Not connected to Second Life"))
                                } else {
                                    val returnedIdStr = repo.copyItem(
                                        itemId = req.source.id.toString(),
                                        targetFolderId = targetFolderId.toString(),
                                        newName = req.cleanName,
                                        oldAgentId = req.sourceOwnerId,
                                        notifyFolderMutated = false,
                                    )
                                    val copiedId = returnedIdStr
                                        ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                                        ?.takeIf {
                                            it != Messages.NULL_UUID &&
                                                it != req.source.id &&
                                                it != targetFolderId
                                        }
                                    if (copiedId != null) {
                                        BatchCopyWorkerOutcome.Direct(copiedId)
                                    } else {
                                        BatchCopyWorkerOutcome.NeedsFolderRefresh
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                BatchCopyWorkerOutcome.Failed(e)
                            }
                        }
                    }
                }
            }

            val directEntries = ArrayList<Pair<ValidatedBatchCopyRequest, UUID>>()
            val refreshRequests = ArrayList<ValidatedBatchCopyRequest>()

            for (idx in validRequests.indices) {
                val req = validRequests[idx]
                when (val outcome = workerOutcomes[idx]) {
                    is BatchCopyWorkerOutcome.Direct -> {
                        directEntries += req to outcome.copiedId
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            copiedItemId = outcome.copiedId,
                        )
                    }

                    BatchCopyWorkerOutcome.NeedsFolderRefresh -> {
                        refreshRequests += req
                    }

                    is BatchCopyWorkerOutcome.Failed -> {
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            error = outcome.error,
                        )
                    }

                    null -> {
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            error = java.io.IOException("Server did not confirm inventory copy of \"${req.source.name}\"."),
                        )
                    }
                }
            }

            if (directEntries.isNotEmpty()) {
                val directIds = Array(directEntries.size) { directEntries[it].second }
                recordLocalInventoryIds(*directIds)
                val additions = ArrayList<Pair<UUID, InventoryItem>>(directEntries.size)
                for ((req, copiedId) in directEntries) {
                    val synthetic = req.source.copy(
                        id = copiedId,
                        parentId = targetFolderId,
                        name = req.expectedName,
                        ownerId = if (req.isLibrarySource) agentId else req.source.ownerId,
                    ).withRecomputedCrc32()
                    additions += copiedId to synthetic
                }
                updateInventoryState(folderIndexMaintained = true) { st, index ->
                    val currentDest = st.items[targetFolderId].orEmpty()
                    val existingById = currentDest.associateBy { it.id }
                    val addedIds = HashSet<UUID>(additions.size)
                    val resolvedAdditions = ArrayList<InventoryItem>(additions.size)
                    for ((copiedId, synthetic) in additions) {
                        addedIds += copiedId
                        resolvedAdditions += existingById[copiedId] ?: synthetic
                        index[copiedId] = targetFolderId
                    }
                    val merged = ArrayList<InventoryItem>(currentDest.size + resolvedAdditions.size)
                    for (existing in currentDest) {
                        if (existing.id !in addedIds) {
                            merged += existing
                        }
                    }
                    merged += resolvedAdditions
                    merged.sortBy { it.name.lowercase() }
                    val existingFolder = st.folders[targetFolderId]
                    if (existingFolder != null) {
                        st.copy(
                            items = st.items + (targetFolderId to merged),
                            folders = st.folders + (targetFolderId to existingFolder.copy(version = existingFolder.version + additions.size)),
                        )
                    } else {
                        st.copy(items = st.items + (targetFolderId to merged))
                    }
                }
            }

            if (refreshRequests.isNotEmpty()) {
                var refreshError: Throwable? = null
                try {
                    fetchInventoryFolder(targetFolderId, force = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    refreshError = t
                }
                val claimedIds = HashSet<UUID>(directEntries.size)
                for ((_, copiedId) in directEntries) {
                    claimedIds += copiedId
                }
                val matchedFallbackIds = ArrayList<UUID>()
                val folderItems = _inventory.value.items[targetFolderId].orEmpty()
                for (req in refreshRequests) {
                    val candidates = folderItems.filter { candidate ->
                        candidate.id != Messages.NULL_UUID &&
                            candidate.id != req.source.id &&
                            candidate.id != targetFolderId &&
                            candidate.id !in beforeIds &&
                            candidate.id !in claimedIds &&
                            candidate.assetType == req.source.assetType &&
                            (req.source.assetId == null || candidate.assetId == null || candidate.assetId == req.source.assetId)
                    }
                    val matched = candidates.firstOrNull { it.name.equals(req.expectedName, ignoreCase = true) }
                        ?: candidates.firstOrNull { it.name.equals(req.source.name, ignoreCase = true) }
                        ?: candidates.firstOrNull()
                    if (matched != null) {
                        claimedIds += matched.id
                        matchedFallbackIds += matched.id
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            copiedItemId = matched.id,
                        )
                    } else {
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            error = java.io.IOException(
                                "Server did not confirm inventory copy of \"${req.source.name}\".",
                                refreshError,
                            ),
                        )
                    }
                }
                if (matchedFallbackIds.isNotEmpty()) {
                    recordLocalInventoryIds(*matchedFallbackIds.toTypedArray())
                }
            }

            return InventoryCopyBatchResult(outcomes.map { it!! })
        }
    }

    suspend fun trashInventoryItemAsync(itemId: UUID) {
        with(session) {
            val trash = trashFolderId()
                ?: throw IllegalStateException("This grid has no Trash folder.")
            moveInventoryItemInternal(itemId, trash, allowTrash = true)
        }
    }

    /**
     * Bulk-replace [links] across their parent folders with links pointing to [replacementTarget],
     * skipping Current Outfit Folder and Library, preserving BoM wearable layer order descriptions,
     * and creating replacement links before deleting old links in each folder.
     */
    suspend fun replaceInventoryLinksAsync(
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val resolvedReplacement = state.findItem(replacementTarget.id) ?: replacementTarget
            evictionGuardHandler.requireLinkTargetEligible(
                state = state,
                item = resolvedReplacement,
                linkErrorMessage = "Replacement target cannot be another link.",
            )
            val uniqueLinks = links.distinctBy { it.id }
            val itemLinks = uniqueLinks.filter { it.assetType == InventoryLinkScanner.ASSET_LINK }
            val nonItemLinkSkippedCount = uniqueLinks.size - itemLinks.size
            if (itemLinks.isEmpty()) {
                return LinkBulkOperationResult(
                    succeededCount = 0,
                    skippedCount = nonItemLinkSkippedCount,
                    failedCount = 0,
                    cancelled = false,
                    affectedFolderIds = emptySet(),
                )
            }
            val coordinator = InventoryLinkManagerCoordinator(
                repository = inventoryRepository(),
                onApplyCategoryVersions = { versions ->
                    val parsed = parseCategoryVersionUuids(versions)
                    if (parsed.isNotEmpty()) {
                        applyCategoryVersions(parsed)
                    }
                },
            )
            val result = coordinator.replaceLinks(
                state = _inventory.value,
                links = itemLinks,
                replacementTarget = replacementTarget,
                onProgress = { progress ->
                    onProgress(
                        progress.copy(skippedCount = progress.skippedCount + nonItemLinkSkippedCount),
                    )
                },
            )
            refreshMutatedLinkFolders(result.affectedFolderIds)
            return if (nonItemLinkSkippedCount == 0) {
                result
            } else {
                result.copy(skippedCount = result.skippedCount + nonItemLinkSkippedCount)
            }
        }
    }

    /**
     * Bulk-delete [links] across their parent folders via AISv3 with UDP fallback, skipping
     * Current Outfit Folder and Library.
     */
    suspend fun deleteInventoryLinksAsync(
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult {
        with(session) {
            requireConnected()
            val coordinator = InventoryLinkManagerCoordinator(
                repository = inventoryRepository(),
                onApplyCategoryVersions = { versions ->
                    val parsed = parseCategoryVersionUuids(versions)
                    if (parsed.isNotEmpty()) {
                        applyCategoryVersions(parsed)
                    }
                },
            )
            val result = coordinator.deleteLinks(
                state = _inventory.value,
                links = links,
                onProgress = onProgress,
            )
            refreshMutatedLinkFolders(result.affectedFolderIds)
            return result
        }
    }

    private suspend fun refreshMutatedLinkFolders(folderIds: Set<UUID>) {
        with(session) {
            if (folderIds.isEmpty()) return
            try {
                fetchInventoryFolders(folderIds)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                updateInventoryState { st, _ ->
                    st.copy(loaded = st.loaded - folderIds)
                }
            }
        }
    }
}
