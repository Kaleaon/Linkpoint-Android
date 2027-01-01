package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.UDP_BULK_THROTTLE_MS
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import java.util.UUID

/**
 * Assemble selected inventory items and/or folders plus an optional greeting notecard into a
 * named gift folder and deliver one folder offer per recipient with [UDP_BULK_THROTTLE_MS]
 * spacing.
 *
 * Enforces single-recipient delivery whenever any included item or folder descendant lacks
 * owner copy permission, respects RLVa share restrictions, reports per-recipient outcomes,
 * and removes the temporary staging folder only when [GiftBundleDeliveryRequest.keepLocalCopy]
 * is `false` and all deliveries succeeded.
 */
internal suspend fun ViewerSession.deliverGiftBundleAsyncImpl(
    request: GiftBundleDeliveryRequest,
    onProgress: (GiftBundleDeliveryProgress) -> Unit = {},
): GiftBundleDeliveryResult {
    requireConnected()

    val uniqueRecipients = LinkedHashMap<UUID, GiftBundleRecipient>()
    for (recipient in request.recipients) {
        require(recipient.agentId != Messages.NULL_UUID) { "Recipient UUID cannot be null." }
        require(recipient.agentId != agentId) { "Choose another resident to receive this gift." }
        requireRlvaCanShare(recipient.agentId)
        uniqueRecipients.putIfAbsent(recipient.agentId, recipient)
    }
    val recipients = uniqueRecipients.values.toList()
    require(recipients.isNotEmpty()) { "Select at least one recipient." }

    val (uniqueFolders, uniqueItems) = _inventory.value.pruneSelectedDescendants(
        folderIds = request.folderIds,
        itemIds = request.itemIds,
    )
    require(uniqueFolders.isNotEmpty() || uniqueItems.isNotEmpty()) {
        "Select at least one item or folder to include in the gift bundle."
    }

    val sharePins = LinkedHashSet<UUID>()
    val copyableItemIds = ArrayList<UUID>()
    val noCopyItemIds = ArrayList<UUID>()
    val copyableFolderIds = ArrayList<UUID>()
    val noCopyFolderIds = ArrayList<UUID>()

    try {
        if (uniqueFolders.isNotEmpty()) {
            fetchInventorySubtreesInternal(uniqueFolders, sharePins)
        }
        val state = _inventory.value
        val activeWornIds = activeWornItemIds(state)

        for (itemId in uniqueItems) {
            val item = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            require(!state.isLibraryItem(item)) { "Library items cannot be shared." }
            require(!state.isItemInCurrentOutfit(item)) { "Items in Current Outfit cannot be shared." }
            require(!state.isItemInUserProtectedSubtree(item)) { "Protected items cannot be shared." }
            require(!state.isItemInTrash(item)) { "Move \"${item.name}\" out of Trash before sharing it." }
            require(!item.isLink) { "Inventory links cannot be shared." }
            require(item.canOwnerTransfer) { "\"${item.name}\" is not transferable." }
            require(item.canOwnerCopy || item.id !in activeWornIds) {
                "Take off or detach no-copy item \"${item.name}\" before sharing it."
            }
            if (item.canOwnerCopy) {
                copyableItemIds.add(item.id)
            } else {
                noCopyItemIds.add(item.id)
            }
        }

        for (folderId in uniqueFolders) {
            val folder = requireMutableFolder(folderId)
            require(!state.isFolderInTrash(folderId)) {
                "Move \"${folder.name}\" out of Trash before sharing it."
            }
            requireFolderHasNoWornDescendant(folder, WornItemBlockedAction.SHARE)
            requireRlvaShareFolderAllowed(folder.id)
            var folderHasNoCopy = false
            for (fid in state.subtreeFolderIds(folderId)) {
                for (descendant in state.items[fid].orEmpty()) {
                    require(!descendant.isLink) { "Folders containing inventory links cannot be shared." }
                    require(descendant.canOwnerTransfer) { "Folders containing non-transferable items cannot be shared." }
                    if (!descendant.canOwnerCopy) {
                        folderHasNoCopy = true
                    }
                }
            }
            if (folderHasNoCopy) {
                noCopyFolderIds.add(folderId)
            } else {
                copyableFolderIds.add(folderId)
            }
        }

        val hasNoCopyTarget = noCopyItemIds.isNotEmpty() || noCopyFolderIds.isNotEmpty()
        require(!hasNoCopyTarget || recipients.size == 1) {
            "Gift bundles containing no-copy items can only be sent to one recipient."
        }
    } finally {
        releaseSubtreePrefetchPinsAndEvict(sharePins)
    }

    val stagingParentId = request.stagingParentFolderId
        ?: _inventory.value.rootId
        ?: throw IllegalStateException("Inventory root folder is not loaded yet.")
    val cleanFolderName = request.folderName.trim().ifBlank { "Gift Bundle" }.take(63)

    onProgress(
        GiftBundleDeliveryProgress(
            phase = GiftBundleDeliveryPhase.ASSEMBLING,
            completedRecipients = 0,
            totalRecipients = recipients.size,
        ),
    )

    var stagingFolderId: UUID? = null
    try {
        val createdFolderId = createInventoryFolderAsync(
            parentId = stagingParentId,
            name = cleanFolderName,
        )
        stagingFolderId = createdFolderId

        if (copyableItemIds.isNotEmpty()) {
            val copyResult = copyInventoryItemsBatchAsync(
                requests = copyableItemIds.map { InventoryCopyBatchRequest(itemId = it) },
                targetFolderId = createdFolderId,
            )
            if (copyResult.failedCount > 0) {
                val firstError = copyResult.outcomes.firstOrNull { !it.succeeded }?.error?.message
                    ?: "Failed to copy ${copyResult.failedCount} item(s) into gift folder."
                return GiftBundleDeliveryResult(
                    stagingFolderId = createdFolderId,
                    stagingFolderCleanedUp = false,
                    assemblyError = firstError,
                )
            }
        }

        for (sourceFolderId in copyableFolderIds) {
            copyFolderSubtreeIntoGiftFolder(
                sourceFolderId = sourceFolderId,
                destinationParentId = createdFolderId,
            )
        }

        for (itemId in noCopyItemIds) {
            moveInventoryItemAsync(itemId = itemId, newFolderId = createdFolderId)
        }

        for (folderId in noCopyFolderIds) {
            moveInventoryFolderAsync(folderId = folderId, newParentId = createdFolderId)
        }

        val hasNotecard = !request.notecardTitle.isNullOrBlank() || !request.notecardBody.isNullOrBlank()
        if (hasNotecard) {
            val noteTitle = request.notecardTitle?.trim()?.ifBlank { "Gift Note" } ?: "Gift Note"
            val noteBody = request.notecardBody.orEmpty()
            val _ = createNotecardAsync(
                folderId = createdFolderId,
                name = noteTitle,
                bodyText = noteBody,
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return GiftBundleDeliveryResult(
            stagingFolderId = stagingFolderId,
            stagingFolderCleanedUp = false,
            assemblyError = e.message ?: "Could not assemble gift bundle.",
        )
    }

    val assembledFolderId = stagingFolderId
    val outcomes = ArrayList<GiftBundleRecipientOutcome>(recipients.size)
    for ((index, recipient) in recipients.withIndex()) {
        currentCoroutineContext().ensureActive()
        onProgress(
            GiftBundleDeliveryProgress(
                phase = GiftBundleDeliveryPhase.DELIVERING,
                completedRecipients = index,
                totalRecipients = recipients.size,
                currentRecipientName = recipient.displayName,
            ),
        )
        try {
            val offerSessionId = shareInventoryFolderAsync(
                folderId = assembledFolderId,
                recipientId = recipient.agentId,
                recipientName = recipient.displayName,
            )
            outcomes.add(
                GiftBundleRecipientOutcome(
                    recipientId = recipient.agentId,
                    recipientName = recipient.displayName,
                    succeeded = true,
                    offerSessionId = offerSessionId,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            outcomes.add(
                GiftBundleRecipientOutcome(
                    recipientId = recipient.agentId,
                    recipientName = recipient.displayName,
                    succeeded = false,
                    error = e.message ?: "Could not deliver gift bundle.",
                ),
            )
        }
        onProgress(
            GiftBundleDeliveryProgress(
                phase = GiftBundleDeliveryPhase.DELIVERING,
                completedRecipients = index + 1,
                totalRecipients = recipients.size,
                currentRecipientName = recipient.displayName,
            ),
        )
        if (index + 1 < recipients.size) {
            delay(UDP_BULK_THROTTLE_MS)
        }
    }

    var cleanedUp = false
    var cleanupError: String? = null
    if (!request.keepLocalCopy && outcomes.isNotEmpty() && outcomes.all { it.succeeded }) {
        onProgress(
            GiftBundleDeliveryProgress(
                phase = GiftBundleDeliveryPhase.CLEANING_UP,
                completedRecipients = recipients.size,
                totalRecipients = recipients.size,
            ),
        )
        try {
            removeInventoryFolderAsync(assembledFolderId)
            cleanedUp = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            cleanupError = e.message ?: "Gift delivered, but temporary folder could not be removed."
        }
    }

    return GiftBundleDeliveryResult(
        stagingFolderId = assembledFolderId,
        stagingFolderCleanedUp = cleanedUp,
        outcomes = outcomes,
        cleanupError = cleanupError,
    )
}

private suspend fun ViewerSession.copyFolderSubtreeIntoGiftFolder(
    sourceFolderId: UUID,
    destinationParentId: UUID,
) {
    val state = _inventory.value
    val sourceFolder = state.folders[sourceFolderId]
        ?: throw IllegalArgumentException("Folder not found: $sourceFolderId")
    val createdSubfolderId = createInventoryFolderAsync(
        parentId = destinationParentId,
        name = sourceFolder.name.ifBlank { "Folder" },
    )
    val childItems = state.items[sourceFolderId].orEmpty()
    if (childItems.isNotEmpty()) {
        val copyResult = copyInventoryItemsBatchAsync(
            requests = childItems.map { InventoryCopyBatchRequest(itemId = it.id) },
            targetFolderId = createdSubfolderId,
        )
        if (copyResult.failedCount > 0) {
            val firstError = copyResult.outcomes.firstOrNull { !it.succeeded }?.error?.message
                ?: "Failed to copy ${copyResult.failedCount} item(s) from \"${sourceFolder.name}\"."
            throw IllegalStateException(firstError)
        }
    }
    val childFolderIds = state.folders.values
        .filter { it.parentId == sourceFolderId }
        .map { it.id }
    for (childFolderId in childFolderIds) {
        copyFolderSubtreeIntoGiftFolder(
            sourceFolderId = childFolderId,
            destinationParentId = createdSubfolderId,
        )
    }
}
