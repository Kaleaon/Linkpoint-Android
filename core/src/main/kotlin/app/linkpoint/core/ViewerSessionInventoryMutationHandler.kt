package app.linkpoint.core

import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal class ViewerSessionInventoryMutationHandler(
    private val session: ViewerSession,
) {
    private val enrichmentHandler = ViewerSessionInventoryEnrichmentHandler(session)
    private val evictionGuardHandler = ViewerSessionInventoryEvictionGuardHandler(session)
    private val singleMutationHandler = ViewerSessionInventorySingleMutationHandler(session, evictionGuardHandler)
    private val bulkMutationHandler = ViewerSessionInventoryBulkMutationHandler(session, evictionGuardHandler, singleMutationHandler)

    fun indexLandmarkForEnrichmentLocked(
        id: UUID,
        previous: ResolvedLandmark?,
        next: ResolvedLandmark?,
    ) = enrichmentHandler.indexLandmarkForEnrichmentLocked(id, previous, next)
    fun removeLandmarkFromEnrichmentIndexesLocked(id: UUID, landmark: ResolvedLandmark) = enrichmentHandler.removeLandmarkFromEnrichmentIndexesLocked(id, landmark)
    fun rebuildResolvedLandmarkEnrichmentIndexesLocked(snapshot: Map<UUID, ResolvedLandmark>) = enrichmentHandler.rebuildResolvedLandmarkEnrichmentIndexesLocked(snapshot)
    fun clearResolvedLandmarksLocked() = enrichmentHandler.clearResolvedLandmarksLocked()
    fun publishResolvedLandmarksLocked(next: LinkedHashMap<UUID, ResolvedLandmark>) = enrichmentHandler.publishResolvedLandmarksLocked(next)
    fun setResolvedLandmarksForTest(landmarks: Map<UUID, ResolvedLandmark>) = enrichmentHandler.setResolvedLandmarksForTest(landmarks)
    fun setFavoriteLandmarkOrder(order: List<UUID>) = enrichmentHandler.setFavoriteLandmarkOrder(order)
    fun publishDerivedLandmarks() = enrichmentHandler.publishDerivedLandmarks()
    fun publishDerivedOutfitsSnapshot() = enrichmentHandler.publishDerivedOutfitsSnapshot()
    fun touchFolderAccessLocked(folderId: UUID) = enrichmentHandler.touchFolderAccessLocked(folderId)
    fun isEssentialPinnedFolder(folder: InventoryFolder?): Boolean = enrichmentHandler.isEssentialPinnedFolder(folder)
    suspend fun setMarketplaceListingActive(
        listingId: Int,
        active: Boolean,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = enrichmentHandler.setMarketplaceListingActive(listingId, active, listingFolderId, versionFolderId)
    suspend fun syncMarketplaceListingStock(
        listingId: Int,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = enrichmentHandler.syncMarketplaceListingStock(listingId, listingFolderId, versionFolderId)
    suspend fun associateMarketplaceListing(
        listingId: Int,
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = enrichmentHandler.associateMarketplaceListing(listingId, listingFolderId, versionFolderId)
    fun setActiveInventoryPath(folderIds: Collection<UUID>) = enrichmentHandler.setActiveInventoryPath(folderIds)
    fun trimInventoryMemory(aggressive: Boolean = false): Int = enrichmentHandler.trimInventoryMemory(aggressive)
    fun pinSubtreeFoldersForPrefetchLocked(
        scopePins: MutableSet<UUID>,
        folderIds: Iterable<UUID>,
    ) = enrichmentHandler.pinSubtreeFoldersForPrefetchLocked(scopePins, folderIds)
    fun releaseSubtreePrefetchPinsAndEvict(scopePins: MutableSet<UUID>) = evictionGuardHandler.releaseSubtreePrefetchPinsAndEvict(scopePins)
    fun evictColdFoldersLocked(
        st: InventoryState,
        index: HashMap<UUID, UUID>,
        targetMaxItems: Int,
        targetMaxFolders: Int,
        extraProtectedIds: Set<UUID>,
    ): Pair<InventoryState, Int> = evictionGuardHandler.evictColdFoldersLocked(st, index, targetMaxItems, targetMaxFolders, extraProtectedIds)
    fun updateInventoryState(
        folderIndexMaintained: Boolean = false,
        transform: (InventoryState, HashMap<UUID, UUID>) -> InventoryState,
    ) = evictionGuardHandler.updateInventoryState(folderIndexMaintained, transform)
    fun ensureFolderChildrenIndexLocked(folders: Map<UUID, InventoryFolder>) = evictionGuardHandler.ensureFolderChildrenIndexLocked(folders)
    fun collectSubtreeFolderIdsLocked(
        rootId: UUID,
        out: MutableSet<UUID>,
        protectedIds: Set<UUID> = emptySet(),
    ) = evictionGuardHandler.collectSubtreeFolderIdsLocked(rootId, out, protectedIds)
    fun currentIndexedItemCount(snapshot: InventoryState): Int = evictionGuardHandler.currentIndexedItemCount(snapshot)
    fun addSessionJob(job: Job) = evictionGuardHandler.addSessionJob(job)
    fun hasInventoryObjectInCache(objectId: UUID): Boolean = evictionGuardHandler.hasInventoryObjectInCache(objectId)
    fun sendAcceptAndAwaitInventoryDelivery(
        targetFolders: List<UUID>,
        expectedObjectId: UUID? = null,
        sendAccept: () -> Unit,
    ) = evictionGuardHandler.sendAcceptAndAwaitInventoryDelivery(targetFolders, expectedObjectId, sendAccept)
    fun addCircuitJob(job: Job) = evictionGuardHandler.addCircuitJob(job)
    fun replaceCircuitJobs(newJobs: List<Job>): List<Job> = evictionGuardHandler.replaceCircuitJobs(newJobs)
    fun clearGroupSessionReadiness() = evictionGuardHandler.clearGroupSessionReadiness()
    fun clearReconnectSnapshot() = evictionGuardHandler.clearReconnectSnapshot()
    fun clearVoiceContinuity() = evictionGuardHandler.clearVoiceContinuity()
    fun resolvePendingLinkRequests(m: Incoming.UpdateCreateInventoryItem) = evictionGuardHandler.resolvePendingLinkRequests(m)
    fun applyInventoryFolderVersions(versions: Map<String, Int>) = evictionGuardHandler.applyInventoryFolderVersions(versions)
    fun setInventoryRepositoryForTest(repo: InventoryRepository?) = evictionGuardHandler.setInventoryRepositoryForTest(repo)
    fun inventoryRepository(): InventoryRepository = evictionGuardHandler.inventoryRepository()
    fun resetInventoryRepository() = evictionGuardHandler.resetInventoryRepository()
    fun setUserProtectedFolderIds(ids: Set<UUID>) = evictionGuardHandler.setUserProtectedFolderIds(ids)
    fun requireNotLibraryFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    ) = evictionGuardHandler.requireNotLibraryFolder(folderId, message, typedReason)
    fun requireNotTrashFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    ) = evictionGuardHandler.requireNotTrashFolder(folderId, message, typedReason)
    fun requireNotLibraryItem(item: InventoryItem, message: String, typedReason: SessionNoticeReason) = evictionGuardHandler.requireNotLibraryItem(item, message, typedReason)
    fun requireEditableInventoryItem(
        item: InventoryItem,
        itemLabel: String,
    ): InventoryItem = evictionGuardHandler.requireEditableInventoryItem(item, itemLabel)
    fun requireNotCurrentOutfitFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.CannotCreateInCurrentOutfit,
    ) = evictionGuardHandler.requireNotCurrentOutfitFolder(folderId, message, typedReason)
    fun activeWornItemIds(inv: InventoryState = session._inventory.value): Set<UUID> = evictionGuardHandler.activeWornItemIds(inv)
    suspend fun ensurePlacesFoldersLoaded() = evictionGuardHandler.ensurePlacesFoldersLoaded()
    fun loadPlacesFolders() = evictionGuardHandler.loadPlacesFolders()
    suspend fun ensureLandmarkSubfolderLoaded(folderId: UUID): Boolean = evictionGuardHandler.ensureLandmarkSubfolderLoaded(folderId)
    fun loadLandmarkSubfolder(folderId: UUID) = evictionGuardHandler.loadLandmarkSubfolder(folderId)
    suspend fun pinLandmarkToFavoritesAsync(itemId: UUID): UUID? = evictionGuardHandler.pinLandmarkToFavoritesAsync(itemId)
    fun pinLandmarkToFavorites(itemId: UUID) = evictionGuardHandler.pinLandmarkToFavorites(itemId)
    suspend fun unpinLandmarkFromFavoritesAsync(itemId: UUID): Boolean = singleMutationHandler.unpinLandmarkFromFavoritesAsync(itemId)
    fun unpinLandmarkFromFavorites(itemId: UUID) = singleMutationHandler.unpinLandmarkFromFavorites(itemId)
    fun defaultFolderForAssetType(assetType: Int): UUID = singleMutationHandler.defaultFolderForAssetType(assetType)
    suspend fun createInventoryFolderAsync(parentId: UUID, name: String, folderType: Int = -1): UUID = singleMutationHandler.createInventoryFolderAsync(parentId, name, folderType)
    fun createInventoryFolder(parentId: UUID, name: String): UUID = singleMutationHandler.createInventoryFolder(parentId, name)
    suspend fun renameInventoryFolderAsync(folderId: UUID, newName: String) = singleMutationHandler.renameInventoryFolderAsync(folderId, newName)
    fun renameInventoryFolder(folderId: UUID, newName: String) = singleMutationHandler.renameInventoryFolder(folderId, newName)
    suspend fun updateInventoryFolderThumbnailAsync(
        folderId: UUID,
        thumbnailId: UUID?,
    ): Boolean = singleMutationHandler.updateInventoryFolderThumbnailAsync(folderId, thumbnailId)
    suspend fun updateInventoryItemThumbnailAsync(
        itemId: UUID,
        thumbnailId: UUID?,
    ): Boolean = singleMutationHandler.updateInventoryItemThumbnailAsync(itemId, thumbnailId)
    fun requireValidInventoryDestination(
        destinationFolderId: UUID,
        movingFolderId: UUID? = null,
        allowTrash: Boolean = false,
    ) = singleMutationHandler.requireValidInventoryDestination(destinationFolderId, movingFolderId, allowTrash)
    suspend fun moveInventoryFolderInternal(
        folderId: UUID,
        newParentId: UUID,
        allowTrash: Boolean,
        reconcileCofLinks: Boolean = true,
    ): Set<UUID> = singleMutationHandler.moveInventoryFolderInternal(folderId, newParentId, allowTrash, reconcileCofLinks)
    fun moveInventoryFolder(folderId: UUID, newParentId: UUID) = singleMutationHandler.moveInventoryFolder(folderId, newParentId)
    suspend fun trashInventoryFolderAsync(folderId: UUID) = singleMutationHandler.trashInventoryFolderAsync(folderId)
    suspend fun removeInventoryFolderInternal(
        folderId: UUID,
        reconcileCofLinks: Boolean,
    ): Set<UUID> = singleMutationHandler.removeInventoryFolderInternal(folderId, reconcileCofLinks)
    fun removeInventoryFolder(folderId: UUID) = singleMutationHandler.removeInventoryFolder(folderId)
    suspend fun renameInventoryItemAsync(itemId: UUID, newName: String) = singleMutationHandler.renameInventoryItemAsync(itemId, newName)
    fun renameInventoryItem(itemId: UUID, newName: String) = singleMutationHandler.renameInventoryItem(itemId, newName)
    suspend fun updateInventoryItemPropertiesAsync(
        itemId: UUID,
        update: InventoryItemPropertiesUpdate,
    ): InventoryItem = singleMutationHandler.updateInventoryItemPropertiesAsync(itemId, update)
    fun requireRlvaCanShare(recipientId: UUID? = null) = singleMutationHandler.requireRlvaCanShare(recipientId)
    fun shareInventoryItem(itemId: UUID, recipientId: UUID, recipientName: String = ""): UUID = singleMutationHandler.shareInventoryItem(itemId, recipientId, recipientName)
    fun shareInventoryFolder(folderId: UUID, recipientId: UUID, recipientName: String = ""): UUID = singleMutationHandler.shareInventoryFolder(folderId, recipientId, recipientName)
    suspend fun shareInventoryFolderAsync(
        folderId: UUID,
        recipientId: UUID,
        recipientName: String = "",
    ): UUID = singleMutationHandler.shareInventoryFolderAsync(folderId, recipientId, recipientName)
    suspend fun moveInventoryItemInternal(
        itemId: UUID,
        newFolderId: UUID,
        newName: String = "",
        allowTrash: Boolean,
        deferredActiveRefreshes: MutableSet<UUID>? = null,
    ) = singleMutationHandler.moveInventoryItemInternal(itemId, newFolderId, newName, allowTrash, deferredActiveRefreshes)
    fun moveInventoryItem(itemId: UUID, newFolderId: UUID, newName: String = "") = singleMutationHandler.moveInventoryItem(itemId, newFolderId, newName)
    suspend fun copyInventoryItemAsync(itemId: UUID, targetFolderId: UUID, newName: String = ""): UUID = singleMutationHandler.copyInventoryItemAsync(itemId, targetFolderId, newName)
    fun copyInventoryItem(itemId: UUID, targetFolderId: UUID, newName: String = "") = singleMutationHandler.copyInventoryItem(itemId, targetFolderId, newName)

    @JvmName("copyInventoryItemIdsBatchAsync")
    suspend fun copyInventoryItemsBatchAsync(
        itemIds: List<UUID>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = singleMutationHandler.copyInventoryItemsBatchAsync(itemIds, targetFolderId)
    suspend fun copyInventoryItemsBatchAsync(
        requests: List<InventoryCopyBatchRequest>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = singleMutationHandler.copyInventoryItemsBatchAsync(requests, targetFolderId)
    suspend fun trashInventoryItemAsync(itemId: UUID) = singleMutationHandler.trashInventoryItemAsync(itemId)
    suspend fun replaceInventoryLinksAsync(
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult = singleMutationHandler.replaceInventoryLinksAsync(links, replacementTarget, onProgress)
    suspend fun deleteInventoryLinksAsync(
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult = singleMutationHandler.deleteInventoryLinksAsync(links, onProgress)
    suspend fun createInventoryLinkAsync(
        itemId: UUID,
        targetFolderId: UUID,
        name: String = "",
    ): UUID = bulkMutationHandler.createInventoryLinkAsync(itemId, targetFolderId, name)
    suspend fun createInventoryLinkWithMetadataAsync(
        targetId: UUID,
        targetFolderId: UUID,
        invType: Int,
        name: String,
        description: String = "",
        assetType: Int = InventoryLinkScanner.ASSET_LINK,
    ): UUID = bulkMutationHandler.createInventoryLinkWithMetadataAsync(targetId, targetFolderId, invType, name, description, assetType)
    suspend fun createInventoryLinksBatchAsync(
        requests: List<InventoryLinkBatchRequest>,
        targetFolderId: UUID,
    ): InventoryLinkBatchResult = bulkMutationHandler.createInventoryLinksBatchAsync(requests, targetFolderId)
    suspend fun restoreFromTrashAsync(itemId: UUID): UUID = bulkMutationHandler.restoreFromTrashAsync(itemId)
    suspend fun restoreFolderFromTrashAsync(folderId: UUID): UUID = bulkMutationHandler.restoreFolderFromTrashAsync(folderId)
    suspend fun removeInventoryItemAsync(itemId: UUID) = bulkMutationHandler.removeInventoryItemAsync(itemId)
    fun removeInventoryItem(itemId: UUID) = bulkMutationHandler.removeInventoryItem(itemId)
    suspend fun moveInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = bulkMutationHandler.moveInventoryTargetsBulkAsync(folderIds, itemIds, destinationFolderId, onProgress)
    suspend fun trashInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = bulkMutationHandler.trashInventoryTargetsBulkAsync(folderIds, itemIds, onProgress)
    suspend fun wearOrAddItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = bulkMutationHandler.wearOrAddItemsBulkAsync(items, onProgress)
    suspend fun detachItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = bulkMutationHandler.detachItemsBulkAsync(items, onProgress)
    suspend fun shareInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        recipientId: UUID,
        recipientName: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = bulkMutationHandler.shareInventoryTargetsBulkAsync(folderIds, itemIds, recipientId, recipientName, onProgress)
    suspend fun restoreInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = bulkMutationHandler.restoreInventoryTargetsBulkAsync(folderIds, itemIds, onProgress)
    suspend fun deleteInventoryTargetsPermanentlyBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = bulkMutationHandler.deleteInventoryTargetsPermanentlyBulkAsync(folderIds, itemIds, onProgress)
    suspend fun updateInventoryPermissionsBulkAsync(
        itemIds: List<UUID>,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onItemUpdated: (UUID) -> Unit = {},
    ): BulkInventoryResult = bulkMutationHandler.updateInventoryPermissionsBulkAsync(itemIds, nextOwnerMask, groupMask, everyoneMask, groupEditableBits, everyoneEditableBits, onProgress, onItemUpdated)
    fun clampBulkPermissionsUpdateForItem(
        item: InventoryItem,
        nextOwnerMask: Long?,
        groupMask: Long?,
        everyoneMask: Long?,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
    ): InventoryItemPropertiesUpdate = bulkMutationHandler.clampBulkPermissionsUpdateForItem(item, nextOwnerMask, groupMask, everyoneMask, groupEditableBits, everyoneEditableBits)
    suspend fun purgeInventoryFolderInternal(
        folderId: UUID,
        wornAction: WornItemBlockedAction,
    ) = bulkMutationHandler.purgeInventoryFolderInternal(folderId, wornAction)
    fun purgeInventoryFolder(folderId: UUID) = bulkMutationHandler.purgeInventoryFolder(folderId)
    suspend fun fetchNotecardBytesByAssetId(assetId: UUID): ByteArray = bulkMutationHandler.fetchNotecardBytesByAssetId(assetId)
    suspend fun fetchNotecard(item: InventoryItem): ParsedNotecard = bulkMutationHandler.fetchNotecard(item)
    fun createUdpInventoryPacketSender(): UdpInventoryPacketSender = bulkMutationHandler.createUdpInventoryPacketSender()
}
