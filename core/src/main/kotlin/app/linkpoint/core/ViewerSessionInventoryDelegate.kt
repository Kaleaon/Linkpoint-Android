package app.linkpoint.core

import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.LinkReplacementBatch
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceValidationReport
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaAuditEntry
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.core.tools.SlurlDestination
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal class ViewerSessionInventoryDelegate(
    private val runtime: ViewerSessionDelegateRuntime,
) : ViewerSessionInventoryApi {
    private inline val session: ViewerSession
        get() = runtime.session

    override val rlva: RlvaEngine get() = session.rlva
    override var allowNoCopyRezRestoreToWorld: Boolean
        get() = session.allowNoCopyRezRestoreToWorld
        set(value) {
            session.allowNoCopyRezRestoreToWorld = value
        }
    override val selfName: String? get() = session.selfName
    override val inventoryCrawlProgress: StateFlow<InventoryCrawlProgress> get() = with(session) { _inventoryCrawlProgress }
    override val inventory: StateFlow<InventoryState> get() = with(session) { _inventory }
    override val receivedItemsCount: StateFlow<Int> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _receivedItemsCount.asStateFlow() } }
    override val inventoryCreatorNamesRevision: StateFlow<Long> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _inventoryCreatorNamesRevision.asStateFlow() } }
    override val marketplaceListings: StateFlow<MarketplaceListingsState> get() = with(session) { _marketplaceListings }
    override val favoriteLandmarks: StateFlow<List<InventoryItem>> get() = with(session) { _favoriteLandmarks }
    override val resolvedFavoriteLandmarks: StateFlow<ResolvedFavoritesSnapshot> get() = with(session) { _resolvedFavoriteLandmarks }
    override val allLandmarks: StateFlow<List<InventoryItem>> get() = with(session) { _allLandmarks }
    override val resolvedLandmarks: StateFlow<Map<UUID, ResolvedLandmark>> get() = with(session) { _resolvedLandmarks }
    override val placesInventorySnapshot: StateFlow<PlacesInventorySnapshot> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _placesInventorySnapshot.asStateFlow() } }
    override val inventoryDeliveries: SharedFlow<InventoryDeliveryEvent> get() = with(session) { _inventoryDeliveries }
    override val parcelOverlaySnapshot: StateFlow<ParcelOverlaySnapshot> get() = with(session) { _parcelOverlaySnapshot }
    override val offers: StateFlow<List<PendingOffer>> get() = with(session) { _offers }
    override val rlvaRestrictions: StateFlow<List<RlvaRestriction>> get() = with(session) { _rlvaRestrictions }
    override val rlvaVisionSphere: StateFlow<RlvaVisionSphereState> get() = with(session) { _rlvaVisionSphere }
    override val rlvaAuditLog: StateFlow<List<RlvaAuditEntry>> get() = with(session) { _rlvaAuditLog }
    override val activeGestures: StateFlow<List<ActiveGesture>> get() = with(session) { _activeGestures }
    override val mapItems: StateFlow<Map<Long, Map<Int, List<MapItemInfo>>>> get() = with(session) { _mapItems }
    override val reconnectSnapshotActive: StateFlow<Boolean> get() = with(session) { _reconnectSnapshotActive }
    override fun networkTelemetrySnapshot(): NetworkTelemetry? = with(session) { eventQueueTelemetry.overlayOnto(circuit?.telemetrySnapshot()) }
    override fun clearLandmarkAssetCache() = with(session) { clearLandmarkAssetCacheImpl() }
    override fun setFavoriteLandmarkOrder(order: List<UUID>) = with(session) { setFavoriteLandmarkOrderImpl(order) }
    override suspend fun refreshMarketplaceListings(force: Boolean) = with(session) { directDeliveryDelegate.refreshMarketplaceListings(force) }
    override suspend fun setMarketplaceListingActive(
        listingId: Int,
        active: Boolean,
        listingFolderId: UUID?,
        versionFolderId: UUID?,
    ): MarketplaceListing = with(session) { setMarketplaceListingActiveImpl(listingId, active, listingFolderId, versionFolderId) }
    override suspend fun syncMarketplaceListingStock(listingId: Int, listingFolderId: UUID?, versionFolderId: UUID?): MarketplaceListing = with(session) { syncMarketplaceListingStockImpl(listingId, listingFolderId, versionFolderId) }
    override suspend fun associateMarketplaceListing(
        listingId: Int,
        listingFolderId: UUID,
        versionFolderId: UUID?,
    ): MarketplaceListing = with(session) { associateMarketplaceListingImpl(listingId, listingFolderId, versionFolderId) }
    override suspend fun createMarketplaceListing(
        listingFolderId: UUID,
        versionFolderId: UUID?,
        title: String?,
    ): MarketplaceListing = with(session) { createMarketplaceListingImpl(listingFolderId, versionFolderId, title) }
    override suspend fun disassociateMarketplaceListing(listingId: Int) = with(session) { disassociateMarketplaceListingImpl(listingId) }
    override suspend fun validateMarketplaceListingFolder(
        listingFolderId: UUID,
        versionFolderId: UUID?,
    ): MarketplaceValidationReport = with(session) { validateMarketplaceListingFolderImpl(listingFolderId, versionFolderId) }
    override fun setActiveInventoryPath(folderIds: Collection<UUID>) = with(session) { setActiveInventoryPathImpl(folderIds) }
    override fun setActiveInventoryPath(paneId: String, folderIds: Collection<UUID>) = with(session) { setActiveInventoryPathImpl(paneId, folderIds) }
    override fun clearActiveInventoryPath(paneId: String) = with(session) { clearActiveInventoryPathImpl(paneId) }
    override fun trimInventoryMemory(aggressive: Boolean): Int = with(session) { trimInventoryMemoryImpl(aggressive) }
    override fun setRlvaEnabled(enabled: Boolean) = with(session) { setRlvaEnabledImpl(enabled) }
    override fun setRlvaOwnerVerificationMode(mode: RlvaOwnerVerificationMode) = with(session) { setRlvaOwnerVerificationModeImpl(mode) }
    override fun setRlvaTrustedOwners(owners: Set<UUID>) = with(session) { setRlvaTrustedOwnersImpl(owners) }
    override fun setRlvaTrustPolicy(policy: RlvaTrustPolicy) = with(session) { setRlvaTrustPolicyImpl(policy) }
    override fun releaseRlvaObject(objectId: UUID) = with(session) { releaseRlvaObjectImpl(objectId) }
    override fun clearRlvaAuditLog() = with(session) { clearRlvaAuditLogImpl() }
    override fun clearRlvaRestrictions() = with(session) { clearRlvaRestrictionsImpl() }
    override fun clearReconnectSnapshot() = with(session) { clearReconnectSnapshotImpl() }
    override fun offerTeleport(toId: UUID, message: String) = with(session) { offerTeleportImpl(toId, message) }
    override fun createLandmarkHere(
        customName: String?,
        customDescription: String?,
        addToFavorites: Boolean,
        targetFolderId: UUID?,
    ): UUID? = with(session) { createLandmarkHereImpl(customName, customDescription, addToFavorites, targetFolderId) }
    override suspend fun fetchGestureAsset(assetId: UUID): GestureAsset? = with(session) { gestureHandler.fetchGestureAsset(assetId) }
    override suspend fun saveGestureAsset(
        item: InventoryItem,
        asset: GestureAsset,
    ): UUID? = with(session) { gestureHandler.saveGestureAsset(item, asset) }
    override suspend fun createGestureAsync(
        folderId: UUID,
        name: String,
        asset: GestureAsset,
        description: String,
        activate: Boolean,
    ): InventoryItem = with(session) { gestureHandler.createGestureAsync(folderId, name, asset, description, activate) }
    override fun activateGesture(item: InventoryItem) = with(session) { gestureHandler.activateGesture(item) }
    override fun activateGesturesBatch(
        items: Collection<InventoryItem>,
        syncCof: Boolean,
    ): List<InventoryItem> = with(session) { gestureHandler.activateGesturesBatch(items, syncCof = syncCof) }
    override fun deactivateGesture(itemId: UUID) = with(session) { gestureHandler.deactivateGesture(itemId) }
    override fun deactivateGesturesBatch(
        itemIds: Collection<UUID>,
        syncCof: Boolean,
    ) = with(session) { gestureHandler.deactivateGesturesBatch(itemIds, syncCof = syncCof) }
    override fun playGesture(gesture: ActiveGesture) = with(session) { gestureHandler.playGesture(gesture) }
    override fun playGestureItem(item: InventoryItem) = with(session) { gestureHandler.playGestureItem(item) }
    override suspend fun executeGestureSteps(
        gesture: ActiveGesture,
        localOnly: Boolean,
        onLocalChat: ((String) -> Unit)?,
        onLocalSound: ((UUID) -> Unit)?,
        onStopLocalPreview: (() -> Unit)?,
    ) = with(session) {
        gestureHandler.executeGestureSteps(
            gesture = gesture,
            localOnly = localOnly,
            onLocalChat = onLocalChat,
            onLocalSound = onLocalSound,
            onStopLocalPreview = onStopLocalPreview,
        )
    }
    override fun setUserProtectedFolderIds(ids: Set<UUID>) = with(session) { setUserProtectedFolderIdsImpl(ids) }
    override fun activeWornItemIds(inv: InventoryState): Set<UUID> = with(session) { activeWornItemIdsImpl(inv) }
    override fun trashFolderId(): UUID? = with(session) { _inventory.value.trashFolderId() }
    override fun favoritesFolderId(inv: InventoryState): UUID? = with(session) { inv.personalSystemFolderId(ViewerSession.FT_FAVORITES) }
    override fun landmarksFolderId(inv: InventoryState): UUID? = with(session) { inv.personalSystemFolderId(ViewerSession.FT_LANDMARK) }
    override fun resolveLandmarkAssetId(item: InventoryItem): UUID? = with(session) { _inventory.value.resolveLandmarkItem(item).assetId ?: item.assetId }
    override suspend fun ensurePlacesFoldersLoaded() = with(session) { ensurePlacesFoldersLoadedImpl() }
    override fun loadPlacesFolders() = with(session) { loadPlacesFoldersImpl() }
    override suspend fun ensureLandmarkSubfolderLoaded(folderId: UUID): Boolean = with(session) { ensureLandmarkSubfolderLoadedImpl(folderId) }
    override fun loadLandmarkSubfolder(folderId: UUID) = with(session) { loadLandmarkSubfolderImpl(folderId) }
    override suspend fun pinLandmarkToFavoritesAsync(itemId: UUID): UUID? = with(session) { pinLandmarkToFavoritesAsyncImpl(itemId) }
    override fun pinLandmarkToFavorites(itemId: UUID) = with(session) { pinLandmarkToFavoritesImpl(itemId) }
    override suspend fun unpinLandmarkFromFavoritesAsync(itemId: UUID): Boolean = with(session) { unpinLandmarkFromFavoritesAsyncImpl(itemId) }
    override fun unpinLandmarkFromFavorites(itemId: UUID) = with(session) { unpinLandmarkFromFavoritesImpl(itemId) }
    override fun defaultFolderForAssetType(assetType: Int): UUID = with(session) { defaultFolderForAssetTypeImpl(assetType) }
    override suspend fun createInventoryFolderAsync(parentId: UUID, name: String, folderType: Int): UUID = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        createInventoryFolderAsyncImpl(parentId, name, folderType)
    }
    override suspend fun renameInventoryFolderAsync(folderId: UUID, newName: String) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        renameInventoryFolderAsyncImpl(folderId, newName)
    }
    override suspend fun updateInventoryFolderThumbnailAsync(
        folderId: UUID,
        thumbnailId: UUID?,
    ): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with false
        updateInventoryFolderThumbnailAsyncImpl(folderId, thumbnailId)
    }
    override suspend fun updateInventoryItemThumbnailAsync(
        itemId: UUID,
        thumbnailId: UUID?,
    ): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with false
        updateInventoryItemThumbnailAsyncImpl(itemId, thumbnailId)
    }
    override suspend fun moveInventoryFolderAsync(folderId: UUID, newParentId: UUID) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        moveInventoryFolderAsyncImpl(folderId, newParentId)
    }
    override fun moveInventoryFolder(folderId: UUID, newParentId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with
        moveInventoryFolderImpl(folderId, newParentId)
    }
    override suspend fun trashInventoryFolderAsync(folderId: UUID) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        trashInventoryFolderAsyncImpl(folderId)
    }
    override suspend fun removeInventoryFolderAsync(folderId: UUID) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        removeInventoryFolderAsyncImpl(folderId)
    }
    override fun removeInventoryFolder(folderId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with
        removeInventoryFolderImpl(folderId)
    }
    override suspend fun renameInventoryItemAsync(itemId: UUID, newName: String) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        renameInventoryItemAsyncImpl(itemId, newName)
    }
    override suspend fun updateInventoryItemPropertiesAsync(
        itemId: UUID,
        update: InventoryItemPropertiesUpdate,
    ): InventoryItem = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        updateInventoryItemPropertiesAsyncImpl(itemId, update)
    }
    override fun shareInventoryItem(itemId: UUID, recipientId: UUID, recipientName: String): UUID = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        shareInventoryItemImpl(itemId, recipientId, recipientName)
    }
    override fun shareInventoryFolder(folderId: UUID, recipientId: UUID, recipientName: String): UUID = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        shareInventoryFolderImpl(folderId, recipientId, recipientName)
    }
    override suspend fun shareInventoryFolderAsync(
        folderId: UUID,
        recipientId: UUID,
        recipientName: String,
    ): UUID = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        shareInventoryFolderAsyncImpl(folderId, recipientId, recipientName)
    }
    override suspend fun moveInventoryItemAsync(itemId: UUID, newFolderId: UUID, newName: String) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        moveInventoryItemAsyncImpl(itemId, newFolderId, newName)
    }
    override fun moveInventoryItem(itemId: UUID, newFolderId: UUID, newName: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with
        moveInventoryItemImpl(itemId, newFolderId, newName)
    }
    override suspend fun copyInventoryItemAsync(itemId: UUID, targetFolderId: UUID, newName: String): UUID = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        copyInventoryItemAsyncImpl(itemId, targetFolderId, newName)
    }
    override fun copyInventoryItem(itemId: UUID, targetFolderId: UUID, newName: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with
        copyInventoryItemImpl(itemId, targetFolderId, newName)
    }
    override suspend fun copyInventoryItemsBatchAsync(
        requests: List<InventoryCopyBatchRequest>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        copyInventoryItemsBatchAsyncImpl(requests, targetFolderId)
    }
    override suspend fun trashInventoryItemAsync(itemId: UUID) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        trashInventoryItemAsyncImpl(itemId)
    }
    override suspend fun replaceInventoryLinksAsync(
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit,
    ): LinkBulkOperationResult = with(session) { replaceInventoryLinksAsyncImpl(links, replacementTarget, onProgress) }
    override suspend fun replaceInventoryLinkBatchesAsync(
        batches: List<LinkReplacementBatch>,
        onProgress: (LinkBulkProgress) -> Unit,
    ): LinkBulkOperationResult = with(session) { replaceInventoryLinkBatchesAsyncImpl(batches, onProgress) }
    override suspend fun deleteInventoryLinksAsync(
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit,
    ): LinkBulkOperationResult = with(session) { deleteInventoryLinksAsyncImpl(links, onProgress) }
    override suspend fun createInventoryLinkAsync(
        itemId: UUID,
        targetFolderId: UUID,
        name: String,
    ): UUID = with(session) { createInventoryLinkAsyncImpl(itemId, targetFolderId, name) }
    override suspend fun createInventoryLinkWithMetadataAsync(
        targetId: UUID,
        targetFolderId: UUID,
        invType: Int,
        name: String,
        description: String,
        assetType: Int,
    ): UUID = with(session) { createInventoryLinkWithMetadataAsyncImpl(targetId, targetFolderId, invType, name, description, assetType) }
    override suspend fun createInventoryLinksBatchAsync(
        requests: List<InventoryLinkBatchRequest>,
        targetFolderId: UUID,
    ): InventoryLinkBatchResult = with(session) { createInventoryLinksBatchAsyncImpl(requests, targetFolderId) }
    override suspend fun restoreFromTrashAsync(itemId: UUID): UUID = with(session) { restoreFromTrashAsyncImpl(itemId) }
    override suspend fun restoreFolderFromTrashAsync(folderId: UUID): UUID = with(session) { restoreFolderFromTrashAsyncImpl(folderId) }
    override suspend fun removeInventoryItemAsync(itemId: UUID) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        removeInventoryItemAsyncImpl(itemId)
    }
    override fun removeInventoryItem(itemId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with
        removeInventoryItemImpl(itemId)
    }
    override suspend fun moveInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BulkInventoryResult = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        moveInventoryTargetsBulkAsyncImpl(folderIds, itemIds, destinationFolderId, onProgress)
    }
    override suspend fun trashInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BulkInventoryResult = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        trashInventoryTargetsBulkAsyncImpl(folderIds, itemIds, onProgress)
    }
    override suspend fun shareInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        recipientId: UUID,
        recipientName: String,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BulkInventoryResult = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        shareInventoryTargetsBulkAsyncImpl(folderIds, itemIds, recipientId, recipientName, onProgress)
    }
    override suspend fun deliverGiftBundleAsync(
        request: GiftBundleDeliveryRequest,
        onProgress: (GiftBundleDeliveryProgress) -> Unit,
    ): GiftBundleDeliveryResult = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        deliverGiftBundleAsyncImpl(request, onProgress)
    }
    override suspend fun restoreInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BulkInventoryResult = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        restoreInventoryTargetsBulkAsyncImpl(folderIds, itemIds, onProgress)
    }
    override suspend fun deleteInventoryTargetsPermanentlyBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BulkInventoryResult = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        deleteInventoryTargetsPermanentlyBulkAsyncImpl(folderIds, itemIds, onProgress)
    }
    override suspend fun updateInventoryPermissionsBulkAsync(
        itemIds: List<UUID>,
        nextOwnerMask: Long?,
        groupMask: Long?,
        everyoneMask: Long?,
        groupEditableBits: Long,
        everyoneEditableBits: Long,
        onProgress: (done: Int, total: Int) -> Unit,
        onItemUpdated: (UUID) -> Unit,
    ): BulkInventoryResult = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        updateInventoryPermissionsBulkAsyncImpl(itemIds, nextOwnerMask, groupMask, everyoneMask, groupEditableBits, everyoneEditableBits, onProgress, onItemUpdated)
    }
    override fun giveInventoryItem(item: InventoryItem, toAgentId: UUID) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with
        giveInventoryItemImpl(item, toAgentId)
    }
    override suspend fun purgeInventoryFolderAsync(folderId: UUID) = with(session) {
        requireGuestHandoffAllows(GuestHandoffBlockedAction.INVENTORY_MUTATION)
        purgeInventoryFolderAsyncImpl(folderId)
    }
    override suspend fun fetchNotecardByAssetId(assetId: UUID): ParsedNotecard = with(session) { NotecardParser.parse(fetchNotecardBytesByAssetId(assetId)) }
    override suspend fun fetchNotecardTextByAssetId(assetId: UUID): String = with(session) { fetchNotecardByAssetId(assetId).bodyText }
    override suspend fun fetchNotecard(item: InventoryItem): ParsedNotecard = with(session) { fetchNotecardImpl(item) }
    override suspend fun fetchNotecardText(item: InventoryItem): String = with(session) { fetchNotecard(item).bodyText }
    override suspend fun copyInventoryFromNotecardAsync(
        notecardItemId: UUID,
        embeddedItem: NotecardEmbeddedItem,
        targetFolderId: UUID?,
        objectId: UUID,
        deliveryTimeoutMs: Long,
    ): UUID = with(session) { copyInventoryFromNotecardAsyncImpl(notecardItemId, embeddedItem, targetFolderId, objectId, deliveryTimeoutMs) }
    override suspend fun saveNotecardText(
        item: InventoryItem,
        plainText: String,
        embeddedItemsBlock: ByteArray?,
        preserveExistingEmbeddedItems: Boolean,
        embeddedItems: List<InventoryItem>?,
    ): UUID? = with(session) { saveNotecardTextImpl(item, plainText, embeddedItemsBlock, preserveExistingEmbeddedItems, embeddedItems) }
    override suspend fun createNotecardAsync(
        folderId: UUID,
        name: String,
        bodyText: String,
        description: String,
        embeddedItemsBlock: ByteArray?,
        embeddedItems: List<InventoryItem>?,
    ): InventoryItem = with(session) { createNotecardAsyncImpl(folderId, name, bodyText, description, embeddedItemsBlock, embeddedItems) }
    override fun teleportToLandmark(assetId: UUID, name: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with
        teleportToLandmarkImpl(assetId, name)
    }
    override fun canEditObjectByRlva(localId: Long?, objectId: UUID?, rlvaEnabled: Boolean): Boolean = with(session) { worldInteractionRlvaGate.canEditObject(localId = localId, objectId = objectId, rlvaEnabled = rlvaEnabled).isAllowed }
    override fun rlvaLandPurchaseBlockReason(rlvaEnabled: Boolean): SessionNoticeReason? = with(session) {
        (worldInteractionRlvaGate.canBuyLandOrPass(rlvaEnabled) as? WorldInteractionRlvaGate.Decision.Blocked)?.typedReason
    }
    override fun rlvaLandEditBlockReason(
        localId: Long?,
        objectId: UUID?,
        rlvaEnabled: Boolean,
    ): SessionNoticeReason? = with(session) {
        (
            worldInteractionRlvaGate.canModifyLandOrReturnObjects(
                localId = localId,
                objectId = objectId,
                rlvaEnabled = rlvaEnabled,
            ) as? WorldInteractionRlvaGate.Decision.Blocked
            )?.typedReason
    }
    override fun queryRlvaSitReach(
        targetId: UUID?,
        rlvaEnabled: Boolean,
    ): RlvaSitReach = with(session) { queryRlvaSitReachImpl(targetId, rlvaEnabled) }
    override fun trashObject(localId: Long): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.BUILD_MUTATION)) return@with false
        trashObjectImpl(localId)
    }
    override fun receivedItemsOrObjectsFolderId(): UUID = with(session) { receivedItemsOrObjectsFolderIdImpl() }
    override suspend fun renameInventoryFolderResult(folderId: UUID, newName: String): OutfitActionResult = with(session) { renameInventoryFolderResultImpl(folderId, newName) }
    override suspend fun deleteInventoryFolderResult(folderId: UUID): OutfitActionResult = with(session) { deleteInventoryFolderResultImpl(folderId) }
    override suspend fun deleteInventoryFoldersResult(
        folderIds: List<UUID>,
        maxConcurrency: Int,
    ): BulkInventoryResult = with(session) { deleteInventoryFoldersResultImpl(folderIds, maxConcurrency) }
    override suspend fun readNotecard(assetId: UUID): Pair<String, List<SlurlDestination>> = with(session) { readNotecardImpl(assetId) }
    override fun dropInventoryItemResult(itemId: UUID, attachmentPointName: String): OutfitActionResult = with(session) { dropInventoryItemResultImpl(itemId, attachmentPointName) }
    override fun rezInventoryItemResult(
        item: InventoryItem,
        targetPosition: Vec3?,
        rayStart: Vec3?,
        rayTargetId: UUID?,
        rayEndIsIntersection: Boolean,
    ): OutfitActionResult = with(session) { rezInventoryItemResultImpl(item, targetPosition, rayStart, rayTargetId, rayEndIsIntersection) }
    override suspend fun rezInventoryItemsResult(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BulkInventoryResult = with(session) { rezInventoryItemsResultImpl(items, onProgress) }
    override fun rezInventoryItem(
        item: InventoryItem,
        targetPosition: Vec3?,
        rayStart: Vec3?,
        rayTargetId: UUID?,
        rayEndIsIntersection: Boolean,
    ): Vec3 = with(session) { rezInventoryItemImpl(item, targetPosition, rayStart, rayTargetId, rayEndIsIntersection) }
    override fun isNoCopyRestoreToWorldBlocked(resolved: InventoryItem, allowNoCopyOverride: Boolean): Boolean = with(session) { isNoCopyRestoreToWorldBlockedImpl(resolved, allowNoCopyOverride) }
    override fun restoreInventoryItemToWorldResult(item: InventoryItem, allowNoCopyOverride: Boolean): OutfitActionResult = with(session) { restoreInventoryItemToWorldResultImpl(item, allowNoCopyOverride) }
    override suspend fun restoreInventoryItemsToWorldResult(items: List<InventoryItem>, allowNoCopyOverride: Boolean, onProgress: (done: Int, total: Int) -> Unit): BulkInventoryResult = with(session) { restoreInventoryItemsToWorldResultImpl(items, allowNoCopyOverride, onProgress) }
    override fun clearReadNotificationsWithSnapshot(): List<NotificationRecord> = with(session) { clearReadNotificationsWithSnapshotImpl() }
    override fun hasUploadCapability(): Boolean = with(session) { _state.value == ConnectionState.CONNECTED && !_capabilities.value["NewFileAgentInventory"].isNullOrBlank() }
    override fun hasSendPostcardCapability(): Boolean = with(session) { _state.value == ConnectionState.CONNECTED && !_capabilities.value["SendPostcard"].isNullOrBlank() }
    override suspend fun uploadSnapshotToProfileFeed(
        pngBytes: ByteArray,
        caption: String,
        includeLocation: Boolean,
    ): ProfileFeedUploadResult = with(session) { uploadSnapshotToProfileFeedImpl(pngBytes, caption, includeLocation) }
    override suspend fun sendSnapshotPostcard(
        jpegBytes: ByteArray,
        recipientEmail: String,
        senderName: String,
        subject: String,
        message: String,
        globalPosition: Triple<Double, Double, Double>?,
    ) = with(session) { sendSnapshotPostcardImpl(jpegBytes, recipientEmail, senderName, subject, message, globalPosition) }
    override suspend fun requestAssetUploadQuote(
        assetType: String,
        inventoryType: String,
        assetTypeCode: Int,
        invTypeCode: Int,
        typeDefaultFolder: Int,
        name: String,
        description: String,
        expectedCost: Int?,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
        assetResources: Map<String, Any?>?,
        groupMask: Int?,
        everyoneMask: Int?,
    ): AssetUploadQuote = with(session) { requestAssetUploadQuoteImpl(assetType, inventoryType, assetTypeCode, invTypeCode, typeDefaultFolder, name, description, expectedCost, targetFolderId, nextOwnerMask, assetResources, groupMask, everyoneMask) }
    override fun isAssetUploadQuoteCurrent(quote: AssetUploadQuote): Boolean = with(session) { isAssetUploadQuoteCurrentImpl(quote) }
    override suspend fun confirmAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
        syncFolder: Boolean,
        refreshBalanceAfter: Boolean,
    ): AssetUploadResult = with(session) {
        confirmAssetUploadImpl(
            quote = quote,
            payload = payload,
            syncFolder = syncFolder,
            refreshBalanceAfter = refreshBalanceAfter,
        )
    }
    override suspend fun completeAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
    ): UUID = with(session) { completeAssetUploadImpl(quote, payload) }
    override suspend fun requestTextureUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestTextureUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask) }
    override suspend fun requestSnapshotUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestSnapshotUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask) }
    override suspend fun requestMeshUploadQuote(
        name: String,
        assetResources: Map<String, Any?>,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestMeshUploadQuoteImpl(name, assetResources, description, targetFolderId, nextOwnerMask) }
    override suspend fun requestMeshUploadQuote(
        name: String,
        llMeshBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestMeshUploadQuoteImpl(name, llMeshBytes, description, targetFolderId, nextOwnerMask) }
    override suspend fun requestNotecardUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestNotecardUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask) }
    override suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = with(session) { uploadTextureImpl(name, imageBytes, description, targetFolderId, nextOwnerMask, quote) }
    override suspend fun uploadMeshModel(
        name: String,
        llMeshBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
        quote: AssetUploadQuote?,
        assetResources: Map<String, Any?>?,
        syncFolder: Boolean,
        refreshBalanceAfter: Boolean,
    ): UploadedAssetResult = with(session) {
        uploadMeshModelImpl(
            name = name,
            llMeshBytes = llMeshBytes,
            description = description,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
            quote = quote,
            assetResources = assetResources,
            syncFolder = syncFolder,
            refreshBalanceAfter = refreshBalanceAfter,
        )
    }
    override suspend fun uploadNotecardAsset(
        name: String,
        notecardBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = with(session) { uploadNotecardAssetImpl(name, notecardBytes, description, targetFolderId, nextOwnerMask, quote) }
    override fun copyInventoryToTask(localId: Long, item: InventoryItem) = with(session) { copyInventoryToTaskImpl(localId, item) }
    override suspend fun fetchTaskNotecard(
        taskId: UUID,
        itemId: UUID,
        ownerId: UUID?,
        assetId: UUID?,
    ): ParsedNotecard = with(session) { fetchTaskNotecardImpl(taskId, itemId, ownerId, assetId) }
    override suspend fun saveTaskNotecard(
        taskId: UUID,
        itemId: UUID,
        plainText: String,
        embeddedItemsBlock: ByteArray?,
        preserveExistingEmbeddedItems: Boolean,
        ownerId: UUID?,
        assetId: UUID?,
    ): UUID? = with(session) {
        saveTaskNotecardImpl(
            taskId = taskId,
            itemId = itemId,
            plainText = plainText,
            embeddedItemsBlock = embeddedItemsBlock,
            preserveExistingEmbeddedItems = preserveExistingEmbeddedItems,
            ownerId = ownerId,
            assetId = assetId,
        )
    }
    override fun requestRegionMapItems(
        regionHandle: Long,
        itemTypes: List<Int>,
        forceRefresh: Boolean,
    ): Int = with(session) { requestRegionMapItemsImpl(regionHandle, itemTypes, forceRefresh) }
    override suspend fun fetchLandmarkAsset(assetId: UUID): app.linkpoint.core.tools.LandmarkAssetData? = with(session) { fetchLandmarkAssetImpl(assetId) }
    override fun resolveLandmarksForMap(forceRefresh: Boolean) = with(session) { resolveLandmarksForMapImpl(forceRefresh) }
    override suspend fun uploadRawTerrain(
        filename: String,
        payload: ByteArray,
        onProgress: (Float) -> Unit,
    ): Result<Unit> = with(session) { uploadRawTerrainInternal(filename, payload, onProgress) }
    override suspend fun fetchInventoryItems(
        itemIds: Collection<UUID>,
        forceRefresh: Boolean,
    ): List<InventoryItem> = with(session) { fetchInventoryItemsImpl(itemIds, forceRefresh) }
    override suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean) = with(session) { fetchInventoryFolderImpl(folderId, force) }
    override suspend fun fetchInventoryFolders(folderIds: Collection<UUID>) = with(session) { fetchInventoryFoldersImpl(folderIds) }
    override suspend fun fetchInventoryFoldersBatch(
        folderIds: List<UUID>,
        requireAllRequested: Boolean,
    ): InventoryBatchFetchResult = with(session) { fetchInventoryFoldersBatchImpl(folderIds, requireAllRequested) }
    override suspend fun fetchInventorySubtreesAsync(folderIds: Collection<UUID>) = with(session) { fetchInventorySubtreesAsyncImpl(folderIds) }
    override suspend fun fetchAndPinInventorySubtreesAsync(folderIds: Collection<UUID>): AutoCloseable = with(session) { fetchAndPinInventorySubtreesAsyncImpl(folderIds) }
    override suspend fun fetchInventorySubtreeAsync(folderId: UUID) = with(session) { fetchInventorySubtreeAsyncImpl(folderId) }
    override fun startInventoryCrawl(
        batchSize: Int,
        maxConcurrentBatches: Int,
        batchDelayMs: Long,
        essentialOnly: Boolean?,
        includeLibrary: Boolean,
    ) = with(session) { startInventoryCrawlImpl(batchSize, maxConcurrentBatches, batchDelayMs, essentialOnly, includeLibrary) }
    override fun stopInventoryCrawl() = with(session) { stopInventoryCrawlImpl() }
    override fun acceptOffer(offer: PendingOffer) = with(session) { acceptOfferImpl(offer) }
    override fun declineOffer(offer: PendingOffer) = with(session) { declineOfferImpl(offer) }
    override fun queryRlvaTouchReach(
        localId: Long,
        position: Vec3,
        rlvaEnabled: Boolean,
    ): RlvaTouchReach = with(session) { queryRlvaTouchReachImpl(localId, position, rlvaEnabled) }

    override fun queryRlvaClickAction(
        clickAction: Int,
        localId: Long,
        objectId: UUID?,
        position: Vec3,
        isFirstClickMedia: Boolean,
        rlvaEnabled: Boolean,
    ): RlvaClickActionDecision = with(session) {
        worldInteractionRlvaGate.queryClickAction(
            clickAction = clickAction,
            localId = localId,
            objectId = objectId,
            position = position,
            isFirstClickMedia = isFirstClickMedia,
            rlvaEnabled = rlvaEnabled,
        )
    }
}
