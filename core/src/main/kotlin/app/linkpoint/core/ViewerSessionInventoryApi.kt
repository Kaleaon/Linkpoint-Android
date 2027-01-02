package app.linkpoint.core

import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.inventory.InventoryLinkScanner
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

interface ViewerSessionInventoryApi {
    val rlva: RlvaEngine
    var allowNoCopyRezRestoreToWorld: Boolean
    val selfName: String?

    /** Live progress of the throttled background inventory folder crawler. */
    val inventoryCrawlProgress: StateFlow<InventoryCrawlProgress>
    val inventory: StateFlow<InventoryState>

    /** Reactive item count inside the resident's `Received Items` system folder (`typeDefault == 50`). */
    val receivedItemsCount: StateFlow<Int>

    /**
     * Monotonic revision counter advanced only when a [ViewerSessionSocialApi.knownNames] entry
     * belonging to a creator UUID referenced by a loaded inventory item changes.
     */
    val inventoryCreatorNamesRevision: StateFlow<Long>

    /** Reactive Second Life Marketplace Direct Delivery merchant status and listings snapshot. */
    val marketplaceListings: StateFlow<MarketplaceListingsState>

    /** Reactive list of landmark items inside the resident's `Favorites` system folder (`typeDefault == 23`). */
    val favoriteLandmarks: StateFlow<List<InventoryItem>>

    /**
     * Background-resolved favorite landmarks with region names and local coordinates,
     * refreshed automatically when `Favorites` inventory or `ViewerAsset` capability updates.
     */
    val resolvedFavoriteLandmarks: StateFlow<ResolvedFavoritesSnapshot>

    /** Reactive list of non-Trash landmark items across loaded inventory folders (preferring `Landmarks`, `typeDefault == 3`). */
    val allLandmarks: StateFlow<List<InventoryItem>>

    /** User landmarks (from Inventory `Landmarks` & `Favorites`) resolved to World Map coordinates. */
    val resolvedLandmarks: StateFlow<Map<UUID, ResolvedLandmark>>

    /** Scoped inventory projection for Places and Teleport UI, updated only when landmark-relevant inventory changes. */
    val placesInventorySnapshot: StateFlow<PlacesInventorySnapshot>

    /** Live inventory deliveries received via `UpdateCreateInventoryItem` (Low 267) and `BulkUpdateInventory` (Low 281). */
    val inventoryDeliveries: SharedFlow<InventoryDeliveryEvent>
    val parcelOverlaySnapshot: StateFlow<ParcelOverlaySnapshot>
    val offers: StateFlow<List<PendingOffer>>
    val rlvaRestrictions: StateFlow<List<RlvaRestriction>>
    val rlvaVisionSphere: StateFlow<RlvaVisionSphereState>
    val rlvaAuditLog: StateFlow<List<RlvaAuditEntry>>

    /** Currently active gestures loaded from login or ActivateGestures. */
    val activeGestures: StateFlow<List<ActiveGesture>>

    /**
     * World map region items from `MapItemReply` (Low 411), keyed by `regionHandle` -> `MapItemType` -> items.
     * Includes agent locations, telehubs, infohubs, events, popular places, and classifieds.
     */
    val mapItems: StateFlow<Map<Long, Map<Int, List<MapItemInfo>>>>

    /**
     * True while an involuntary teardown has preserved reconnect continuity state for full
     * auto-reconnect and the replacement session has not yet finished consuming or clearing it.
     */
    val reconnectSnapshotActive: StateFlow<Boolean>

    /**
     * Compute an immutable [NetworkTelemetry] snapshot combining the active UDP [Circuit]
     * counters (bandwidth, lifetime + sliding-window loss, resends, ping RTT) with EventQueue
     * poll latency counters. Returns `null` only when neither a circuit nor any poll sample exists.
     */
    fun networkTelemetrySnapshot(): NetworkTelemetry?

    /** Clears the in-memory parsed landmark asset cache. */
    fun clearLandmarkAssetCache()
    fun setFavoriteLandmarkOrder(order: List<UUID>)

    /**
     * Queries SLM `/merchant` and `/listings` via the `DirectDelivery` capability on Second Life grids.
     * No-op on `GridPlatform.LOCAL` and `GridPlatform.OPENSIM` so non-Second Life grids never receive SLM calls.
     */
    suspend fun refreshMarketplaceListings(force: Boolean = false)
    suspend fun setMarketplaceListingActive(
        listingId: Int,
        active: Boolean,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing
    suspend fun syncMarketplaceListingStock(listingId: Int, listingFolderId: UUID? = null, versionFolderId: UUID? = null): MarketplaceListing
    suspend fun associateMarketplaceListing(
        listingId: Int,
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceListing
    suspend fun createMarketplaceListing(
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
        title: String? = null,
    ): MarketplaceListing
    suspend fun disassociateMarketplaceListing(listingId: Int)
    suspend fun validateMarketplaceListingFolder(
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceValidationReport
    fun setActiveInventoryPath(folderIds: Collection<UUID>)
    fun setActiveInventoryPath(paneId: String, folderIds: Collection<UUID>)
    fun clearActiveInventoryPath(paneId: String)
    fun trimInventoryMemory(aggressive: Boolean = false): Int
    fun setRlvaEnabled(enabled: Boolean)
    fun setRlvaOwnerVerificationMode(mode: RlvaOwnerVerificationMode)
    fun setRlvaTrustedOwners(owners: Set<UUID>)
    fun setRlvaTrustPolicy(policy: RlvaTrustPolicy)
    fun releaseRlvaObject(objectId: UUID)
    fun clearRlvaAuditLog()
    fun clearRlvaRestrictions()
    fun clearReconnectSnapshot()
    fun offerTeleport(toId: UUID, message: String = "Join me")
    fun createLandmarkHere(
        customName: String? = null,
        customDescription: String? = null,
        addToFavorites: Boolean = false,
        targetFolderId: UUID? = null,
    ): UUID?

    /**
     * Fetch and decode a gesture asset (`AT_GESTURE = 21`) by [assetId] from [assetDiskCache] or
     * the `ViewerAsset` capability (`?gesture_id=<uuid>`). Returns `null` if unavailable or invalid.
     */
    suspend fun fetchGestureAsset(assetId: UUID): GestureAsset?

    /**
     * Upload a serialized `LLMultiGesture` v2 payload for an agent inventory gesture (`AT_GESTURE = 21`)
     * using Second Life's two-step `UpdateGestureAgentInventory` capability.
     */
    suspend fun saveGestureAsset(
        item: InventoryItem,
        asset: GestureAsset,
    ): UUID?

    /**
     * Create a new gesture in [folderId] via `CreateInventoryItem` (`assetType = 21`, `invType = 20`),
     * await the server-assigned item, upload [asset] via `UpdateGestureAgentInventory`, and optionally
     * activate it immediately.
     */
    suspend fun createGestureAsync(
        folderId: UUID,
        name: String,
        asset: GestureAsset = GestureAsset(),
        description: String = "",
        activate: Boolean = false,
    ): InventoryItem
    fun activateGesture(item: InventoryItem)

    /**
     * Activate multiple gestures in batched `ActivateGestures` packets (chunked at 255 entries),
     * skipping trashed or unresolved targets, updating [_activeGestures], loading their assets
     * asynchronously, and optionally syncing non-library items to the Current Outfit Folder when
     * [syncCof] is `true`. Returns the subset of [items] that were activated.
     */
    fun activateGesturesBatch(
        items: Collection<InventoryItem>,
        syncCof: Boolean = true,
    ): List<InventoryItem>
    fun deactivateGesture(itemId: UUID)

    /**
     * Deactivate multiple gestures in batched `DeactivateGestures` packets (chunked at 255 entries),
     * resolving inventory link targets, removing them from [_activeGestures], and optionally
     * removing matching Current Outfit Folder links when [syncCof] is `true`.
     */
    fun deactivateGesturesBatch(
        itemIds: Collection<UUID>,
        syncCof: Boolean = true,
    )
    fun playGesture(gesture: ActiveGesture)
    fun playGestureItem(item: InventoryItem)
    suspend fun executeGestureSteps(
        gesture: ActiveGesture,
        localOnly: Boolean = false,
        onLocalChat: ((String) -> Unit)? = null,
        onLocalSound: ((UUID) -> Unit)? = null,
        onStopLocalPreview: (() -> Unit)? = null,
    )
    fun setUserProtectedFolderIds(ids: Set<UUID>)
    fun activeWornItemIds(inv: InventoryState = this.inventory.value): Set<UUID>
    fun trashFolderId(): UUID?

    /** Resolve the `Favorites` system folder (`typeDefault == 23`), if present in inventory. */
    fun favoritesFolderId(inv: InventoryState = this.inventory.value): UUID?

    /** Resolve the `Landmarks` system folder (`typeDefault == 3`), if present in inventory. */
    fun landmarksFolderId(inv: InventoryState = this.inventory.value): UUID?

    /** Resolve the effective landmark asset UUID for [item], following `AT_LINK` targets when loaded. */
    fun resolveLandmarkAssetId(item: InventoryItem): UUID?
    suspend fun ensurePlacesFoldersLoaded()
    fun loadPlacesFolders()
    suspend fun ensureLandmarkSubfolderLoaded(folderId: UUID): Boolean
    fun loadLandmarkSubfolder(folderId: UUID)
    suspend fun pinLandmarkToFavoritesAsync(itemId: UUID): UUID?
    fun pinLandmarkToFavorites(itemId: UUID)
    suspend fun unpinLandmarkFromFavoritesAsync(itemId: UUID): Boolean
    fun unpinLandmarkFromFavorites(itemId: UUID)
    fun defaultFolderForAssetType(assetType: Int): UUID
    suspend fun createInventoryFolderAsync(parentId: UUID, name: String, folderType: Int = -1): UUID
    suspend fun renameInventoryFolderAsync(folderId: UUID, newName: String)
    suspend fun updateInventoryFolderThumbnailAsync(
        folderId: UUID,
        thumbnailId: UUID?,
    ): Boolean
    suspend fun updateInventoryItemThumbnailAsync(
        itemId: UUID,
        thumbnailId: UUID?,
    ): Boolean
    suspend fun moveInventoryFolderAsync(folderId: UUID, newParentId: UUID)
    fun moveInventoryFolder(folderId: UUID, newParentId: UUID)
    suspend fun trashInventoryFolderAsync(folderId: UUID)
    suspend fun removeInventoryFolderAsync(folderId: UUID)
    fun removeInventoryFolder(folderId: UUID)
    suspend fun renameInventoryItemAsync(itemId: UUID, newName: String)
    suspend fun updateInventoryItemPropertiesAsync(
        itemId: UUID,
        update: InventoryItemPropertiesUpdate,
    ): InventoryItem
    fun shareInventoryItem(itemId: UUID, recipientId: UUID, recipientName: String = ""): UUID
    fun shareInventoryFolder(folderId: UUID, recipientId: UUID, recipientName: String = ""): UUID
    suspend fun shareInventoryFolderAsync(
        folderId: UUID,
        recipientId: UUID,
        recipientName: String = "",
    ): UUID
    suspend fun moveInventoryItemAsync(itemId: UUID, newFolderId: UUID, newName: String = "")
    fun moveInventoryItem(itemId: UUID, newFolderId: UUID, newName: String = "")
    suspend fun copyInventoryItemAsync(itemId: UUID, targetFolderId: UUID, newName: String = ""): UUID
    fun copyInventoryItem(itemId: UUID, targetFolderId: UUID, newName: String = "")
    suspend fun copyInventoryItemsBatchAsync(
        requests: List<InventoryCopyBatchRequest>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult
    suspend fun trashInventoryItemAsync(itemId: UUID)
    suspend fun replaceInventoryLinksAsync(
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult
    suspend fun replaceInventoryLinkBatchesAsync(
        batches: List<LinkReplacementBatch>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult
    suspend fun deleteInventoryLinksAsync(
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult
    suspend fun createInventoryLinkAsync(
        itemId: UUID,
        targetFolderId: UUID,
        name: String = "",
    ): UUID
    suspend fun createInventoryLinkWithMetadataAsync(
        targetId: UUID,
        targetFolderId: UUID,
        invType: Int,
        name: String,
        description: String = "",
        assetType: Int = InventoryLinkScanner.ASSET_LINK,
    ): UUID
    suspend fun createInventoryLinksBatchAsync(
        requests: List<InventoryLinkBatchRequest>,
        targetFolderId: UUID,
    ): InventoryLinkBatchResult
    suspend fun restoreFromTrashAsync(itemId: UUID): UUID
    suspend fun restoreFolderFromTrashAsync(folderId: UUID): UUID
    suspend fun removeInventoryItemAsync(itemId: UUID)
    fun removeInventoryItem(itemId: UUID)
    suspend fun moveInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult
    suspend fun trashInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult
    suspend fun shareInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        recipientId: UUID,
        recipientName: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult
    suspend fun deliverGiftBundleAsync(
        request: GiftBundleDeliveryRequest,
        onProgress: (GiftBundleDeliveryProgress) -> Unit = {},
    ): GiftBundleDeliveryResult
    suspend fun restoreInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult
    suspend fun deleteInventoryTargetsPermanentlyBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult
    suspend fun updateInventoryPermissionsBulkAsync(
        itemIds: List<UUID>,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onItemUpdated: (UUID) -> Unit = {},
    ): BulkInventoryResult

    /**
     * Offer [item] from local inventory to [toAgentId] using `ImprovedInstantMessage`
     * with `ImDialog.INVENTORY_OFFERED` and the `[assetType][itemId]` binary bucket.
     *
     * Rejects links, trashed items, no-transfer items, and invalid/self recipients.
     * If [item] is no-copy (`!item.canCopy`), removes it from local [inventory] state immediately.
     */
    fun giveInventoryItem(item: InventoryItem, toAgentId: UUID)
    suspend fun purgeInventoryFolderAsync(folderId: UUID)

    /**
     * Fetches and parses a notecard asset (`AT_NOTECARD = 7`) by raw [assetId] through the region's
     * `ViewerAsset` capability (`?notecard_id=<assetId>`), caching the raw asset bytes in
     * [assetDiskCache] and preserving any `LLEmbeddedItems` block via [NotecardParser.parse].
     */
    suspend fun fetchNotecardByAssetId(assetId: UUID): ParsedNotecard

    /**
     * Fetches a notecard asset (`AT_NOTECARD = 7`) by raw [assetId] through the region's
     * `ViewerAsset` capability (`?notecard_id=<assetId>`), caching the raw asset bytes in
     * [assetDiskCache] and extracting UTF-8 body text via [NotecardParser]. Used for both
     * inventory notecards and estate covenants.
     */
    suspend fun fetchNotecardTextByAssetId(assetId: UUID): String
    suspend fun fetchNotecard(item: InventoryItem): ParsedNotecard

    /**
     * Fetches a notecard asset (`AT_NOTECARD = 7`) through the region's `ViewerAsset` capability
     * (`?notecard_id=<assetId>`) and extracts its UTF-8 body text via [NotecardParser].
     */
    suspend fun fetchNotecardText(item: InventoryItem): String
    suspend fun copyInventoryFromNotecardAsync(
        notecardItemId: UUID,
        embeddedItem: NotecardEmbeddedItem,
        targetFolderId: UUID? = null,
        objectId: UUID = Messages.NULL_UUID,
        deliveryTimeoutMs: Long = 3_500L,
    ): UUID
    suspend fun saveNotecardText(
        item: InventoryItem,
        plainText: String,
        embeddedItemsBlock: ByteArray? = null,
        preserveExistingEmbeddedItems: Boolean = true,
        embeddedItems: List<InventoryItem>? = null,
    ): UUID?
    suspend fun createNotecardAsync(
        folderId: UUID,
        name: String,
        bodyText: String = "",
        description: String = "",
        embeddedItemsBlock: ByteArray? = null,
        embeddedItems: List<InventoryItem>? = null,
    ): InventoryItem
    fun teleportToLandmark(assetId: UUID, name: String = "Landmark")

    /** Side-effect-free check for whether RLVa permits editing the target object. */
    fun canEditObjectByRlva(localId: Long? = null, objectId: UUID? = null, rlvaEnabled: Boolean = rlva.enabled): Boolean

    /**
     * Side-effect-free check for whether RLVa blocks land or parcel pass purchases
     * (`@buy=n`, `@pay=n`, `@interact=n`). Returns the blocking [SessionNoticeReason],
     * or `null` when allowed.
     */
    fun rlvaLandPurchaseBlockReason(rlvaEnabled: Boolean = rlva.enabled): SessionNoticeReason?

    /**
     * Side-effect-free check for whether RLVa blocks parcel, land, terrain, or world-object edits
     * (`@interact=n`, `@edit=n`, `@edit_sec=n`, `@editworld=n`, `@editworld_sec=n`,
     * `@editobj:<uuid>=n`, and `@permissive=n` exception rules under `RlvaEngine.EditScope.WORLD`).
     * Returns the blocking [SessionNoticeReason], or `null` when allowed.
     */
    fun rlvaLandEditBlockReason(
        localId: Long? = null,
        objectId: UUID? = null,
        rlvaEnabled: Boolean = rlva.enabled,
    ): SessionNoticeReason?
    fun queryRlvaSitReach(
        targetId: UUID?,
        rlvaEnabled: Boolean = rlva.enabled,
    ): RlvaSitReach
    fun trashObject(localId: Long): Boolean
    fun receivedItemsOrObjectsFolderId(): UUID
    suspend fun renameInventoryFolderResult(folderId: UUID, newName: String): OutfitActionResult
    suspend fun deleteInventoryFolderResult(folderId: UUID): OutfitActionResult
    suspend fun deleteInventoryFoldersResult(
        folderIds: List<UUID>,
        maxConcurrency: Int = app.linkpoint.core.inventory.InventoryRepository.DEFAULT_BATCH_CONCURRENCY,
    ): BulkInventoryResult
    suspend fun readNotecard(assetId: UUID): Pair<String, List<SlurlDestination>>
    fun dropInventoryItemResult(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult
    fun rezInventoryItemResult(
        item: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): OutfitActionResult
    suspend fun rezInventoryItemsResult(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult
    fun rezInventoryItem(
        item: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): Vec3
    fun isNoCopyRestoreToWorldBlocked(resolved: InventoryItem, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld): Boolean
    fun restoreInventoryItemToWorldResult(item: InventoryItem, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld): OutfitActionResult
    suspend fun restoreInventoryItemsToWorldResult(items: List<InventoryItem>, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): BulkInventoryResult
    fun clearReadNotificationsWithSnapshot(): List<NotificationRecord>

    /** True when the current region advertises the `NewFileAgentInventory` asset upload capability. */
    fun hasUploadCapability(): Boolean

    /** True when the current region advertises the `SendPostcard` email postcard capability. */
    fun hasSendPostcardCapability(): Boolean
    suspend fun uploadSnapshotToProfileFeed(
        pngBytes: ByteArray,
        caption: String = "",
        includeLocation: Boolean = true,
    ): ProfileFeedUploadResult
    suspend fun sendSnapshotPostcard(
        jpegBytes: ByteArray,
        recipientEmail: String,
        senderName: String = selfName.orEmpty(),
        subject: String = "",
        message: String = "",
        globalPosition: Triple<Double, Double, Double>? = null,
    )
    suspend fun requestAssetUploadQuote(
        assetType: String,
        inventoryType: String,
        assetTypeCode: Int,
        invTypeCode: Int,
        typeDefaultFolder: Int,
        name: String,
        description: String = "Uploaded from Linkpoint",
        expectedCost: Int? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        assetResources: Map<String, Any?>? = null,
        groupMask: Int? = null,
        everyoneMask: Int? = null,
    ): AssetUploadQuote

    /** Whether a one-time quote still belongs to this connected session/circuit. */
    fun isAssetUploadQuoteCurrent(quote: AssetUploadQuote): Boolean
    suspend fun confirmAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
        syncFolder: Boolean = true,
        refreshBalanceAfter: Boolean = true,
    ): AssetUploadResult
    suspend fun completeAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
    ): UUID
    suspend fun requestTextureUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun requestSnapshotUploadQuote(
        name: String,
        description: String = "Snapshot from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun requestMeshUploadQuote(
        name: String,
        assetResources: Map<String, Any?>,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun requestMeshUploadQuote(
        name: String,
        llMeshBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun requestNotecardUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult
    suspend fun uploadMeshModel(
        name: String,
        llMeshBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
        assetResources: Map<String, Any?>? = null,
        syncFolder: Boolean = true,
        refreshBalanceAfter: Boolean = true,
    ): UploadedAssetResult
    suspend fun uploadNotecardAsset(
        name: String,
        notecardBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult
    fun copyInventoryToTask(localId: Long, item: InventoryItem)
    suspend fun fetchTaskNotecard(
        taskId: UUID,
        itemId: UUID,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): ParsedNotecard
    suspend fun saveTaskNotecard(
        taskId: UUID,
        itemId: UUID,
        plainText: String,
        embeddedItemsBlock: ByteArray? = null,
        preserveExistingEmbeddedItems: Boolean = true,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): UUID?
    fun requestRegionMapItems(
        regionHandle: Long,
        itemTypes: List<Int> = MapItemType.DEFAULT_SIM_INFO_TYPES,
        forceRefresh: Boolean = false,
    ): Int
    suspend fun fetchLandmarkAsset(assetId: UUID): app.linkpoint.core.tools.LandmarkAssetData?
    fun resolveLandmarksForMap(forceRefresh: Boolean = false)
    suspend fun uploadRawTerrain(
        filename: String,
        payload: ByteArray,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit>
    suspend fun fetchInventoryItems(
        itemIds: Collection<UUID>,
        forceRefresh: Boolean = false,
    ): List<InventoryItem>
    suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean = false)
    suspend fun fetchInventoryFolders(folderIds: Collection<UUID>)
    suspend fun fetchInventoryFoldersBatch(
        folderIds: List<UUID>,
        requireAllRequested: Boolean = false,
    ): InventoryBatchFetchResult
    suspend fun fetchInventorySubtreesAsync(folderIds: Collection<UUID>)
    suspend fun fetchAndPinInventorySubtreesAsync(folderIds: Collection<UUID>): AutoCloseable
    suspend fun fetchInventorySubtreeAsync(folderId: UUID)
    fun startInventoryCrawl(
        batchSize: Int = 8,
        maxConcurrentBatches: Int = 2,
        batchDelayMs: Long = 50L,
        essentialOnly: Boolean? = null,
        includeLibrary: Boolean = false,
    )
    fun stopInventoryCrawl()
    fun acceptOffer(offer: PendingOffer)
    fun declineOffer(offer: PendingOffer)
    fun queryRlvaTouchReach(
        localId: Long,
        position: Vec3 = Vec3.ZERO,
        rlvaEnabled: Boolean = rlva.enabled,
    ): RlvaTouchReach

    /**
     * Side-effect-free unified RLVa check for viewport click actions and first-click Shared Media.
     */
    fun queryRlvaClickAction(
        clickAction: Int,
        localId: Long = 0L,
        objectId: UUID? = null,
        position: Vec3 = Vec3.ZERO,
        isFirstClickMedia: Boolean = false,
        rlvaEnabled: Boolean = rlva.enabled,
    ): RlvaClickActionDecision
}
