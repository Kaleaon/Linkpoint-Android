package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FollowCamParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.core.scene.WaterPrimSettings
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseEngine
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.LslClientBridgeController
import app.linkpoint.core.tools.LureReplyEvent
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceNoticeFormatter
import app.linkpoint.core.tools.PresenceStatus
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
import app.linkpoint.core.parcel.ParcelOverlayGrid as ParcelOverlayRenderGrid

internal class ViewerSessionAppearanceDelegate(
    private val runtime: ViewerSessionDelegateRuntime,
) : ViewerSessionAppearanceApi {
    private inline val session: ViewerSession
        get() = runtime.session

    override val inventory: StateFlow<InventoryState> get() = session.inventoryState._inventory
    override val avatarNames: StateFlow<Map<UUID, AvatarName>> get() = with(session) { _avatarNames }
    override val avatarGroups: StateFlow<Map<UUID, List<AvatarGroupEntry>>> get() = with(session) { _avatarGroups }
    override val outfitsInventorySnapshot: StateFlow<OutfitsInventorySnapshot> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _outfitsInventorySnapshot.asStateFlow() } }
    override val favoriteWearables: StateFlow<List<FavoriteWearableEntry>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _favoriteWearables.asStateFlow() } }
    override val favoriteWearableSubfolders: StateFlow<List<InventoryFolder>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _favoriteWearableSubfolders.asStateFlow() } }
    override val favoriteWearablesSnapshot: StateFlow<FavoriteWearablesSnapshot> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _favoriteWearablesSnapshot.asStateFlow() } }
    override val wornWearables: StateFlow<Map<WearableType, List<WornWearable>>> get() = with(session) { wornWearablesStore.wornWearables }
    override val appearanceSyncState: StateFlow<AppearanceSyncState> get() = with(session) { _appearanceSyncState }
    override val appearanceSaveActive: StateFlow<Boolean> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _appearanceSaveActive.asStateFlow() } }
    override val typingPeers: StateFlow<Set<UUID>> get() = with(session) { _typingPeers }
    override val localTypingPeers: StateFlow<Map<UUID, String>> get() = with(session) { _localTypingPeers }
    override val selfAnimationSources: StateFlow<List<UUID>> get() = with(session) { _selfAnimationSources }
    override val selfActiveAnimations: StateFlow<Set<UUID>> get() = with(session) { _selfActiveAnimations }
    override val simulatorAnimationEpoch: StateFlow<Long> get() = with(session) { _simulatorAnimationEpoch }
    override val activeOutfitOperationFolderId: StateFlow<UUID?> get() = with(session) { _activeOutfitOperationFolderId }
    override val isOutfitMutationBusy: StateFlow<Boolean> get() = with(session) { _isOutfitMutationBusy }
    override val avatarHealth: StateFlow<Float> get() = with(session) { _avatarHealth }
    override val wornAttachmentIds: StateFlow<Set<UUID>> get() = with(session) { attachmentStateReconciler.wornAttachmentIds }
    override val authoritativeSelfHoverHeight: StateFlow<Pair<Long, Float>?> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _authoritativeSelfHoverHeight.asStateFlow() } }
    override val hasPendingHoverHeightOverride: Boolean get() = with(session) { synchronized(hoverOverrideLock) { localHoverHeightOverride != null } }
    override val dirtyAppearanceLayers: StateFlow<Set<Pair<WearableType, UUID?>>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _dirtyAppearanceLayers.asStateFlow() } }
    override val dirtyAppearanceSlots: StateFlow<Set<WearableType>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _dirtyAppearanceSlots.asStateFlow() } }
    override val isAppearanceEditingDirty: StateFlow<Boolean> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _appearanceEditingDirty.asStateFlow() } }
    override val appearanceDraftResetRevision: StateFlow<Long> get() = with(session) { _appearanceDraftResetRevision }
    override val appearanceDraftSlotInvalidations: SharedFlow<AppearanceSlotInvalidation> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _appearanceDraftSlotInvalidations.asSharedFlow() } }
    override fun locallyStartedAnimations(): Set<UUID> = with(session) { localAnimationTracker.snapshot() }
    override suspend fun ensureFavoriteWearablesLoadedAsync(): UUID? = with(session) { ensureFavoriteWearablesLoadedAsyncImpl() }
    override suspend fun addFavoriteWearableAsync(itemId: UUID, subfolderId: UUID?): UUID = with(session) { addFavoriteWearableAsyncImpl(itemId, subfolderId) }
    override suspend fun removeFavoriteWearableAsync(itemIdOrLinkId: UUID): Boolean = with(session) { removeFavoriteWearableAsyncImpl(itemIdOrLinkId) }
    override suspend fun createFavoriteWearablesSubfolderAsync(name: String): UUID = with(session) { createFavoriteWearablesSubfolderAsyncImpl(name) }
    override suspend fun prefetchUnresolvedCurrentOutfitLinksAsync(): Int = with(session) { prefetchUnresolvedCurrentOutfitLinksAsyncImpl() }
    override suspend fun wearOrAddItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BulkInventoryResult = with(session) { wearOrAddItemsBulkAsyncImpl(items, onProgress) }
    override suspend fun detachItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BulkInventoryResult = with(session) { detachItemsBulkAsyncImpl(items, onProgress) }
    override suspend fun createWearableAsync(
        wearableType: WearableType,
        folderId: UUID?,
        name: String,
        description: String,
    ): InventoryItem = with(session) { createWearableAsyncImpl(wearableType, folderId, name, description) }
    override suspend fun awaitWearablesSynced(timeoutMs: Long): Boolean = with(session) { awaitWearablesSyncedImpl(timeoutMs) }
    override fun currentOutfitFolderId(): UUID? = with(session) { _inventory.value.personalSystemFolderId(ViewerSession.FT_CURRENT_OUTFIT) }
    override fun suitcaseFolderId(): UUID? = with(session) { _inventory.value.personalSystemFolderId(ViewerSession.FT_SUITCASE) }
    override fun myOutfitsFolderId(): UUID? = with(session) { _inventory.value.personalSystemFolderId(48) }
    override fun activeBaseOutfitFolderId(): UUID? = with(session) { _inventory.value.activeBaseOutfitFolderId() }
    override fun bodyPartsFolderId(): UUID? = with(session) { _inventory.value.personalSystemFolderId(13) }
    override suspend fun removeOutfitItemLinkResult(
        itemId: UUID,
        folderId: UUID?,
    ): OutfitActionResult = with(session) { removeOutfitItemLinkResultImpl(itemId, folderId) }
    override fun resolveWearableType(item: InventoryItem): WearableType? = with(session) { resolveWearableSlot(item, _inventory.value) }
    override fun resolveWearableSlot(item: InventoryItem, state: InventoryState): WearableType? = with(session) { resolveWearableSlotImpl(item, state) }
    override fun isWearableItem(item: InventoryItem, state: InventoryState): Boolean = with(session) { isWearableItemImpl(item, state) }
    override fun isBodyPartItem(item: InventoryItem, state: InventoryState): Boolean = with(session) { isBodyPartItemImpl(item, state) }
    override fun requestAgentWearables() = with(session) { requestAgentWearablesImpl() }
    override fun clearAppearanceSyncStatus() = with(session) { clearAppearanceSyncStatusImpl() }
    override fun launchAppearanceSave(
        context: kotlin.coroutines.CoroutineContext,
        block: suspend () -> Unit,
    ): Job = with(session) { launchAppearanceSaveImpl(context, block) }
    override fun syncAppearanceToGrid(forcedRebakeIndices: Set<Int>) = with(session) { syncAppearanceToGridImpl(forcedRebakeIndices) }
    override fun resolveAttachmentPointName(itemId: UUID): String? = with(session) { resolveAttachmentPointId(itemId)?.let(WornAttachmentTracker::canonicalNameForPointId) }
    override fun resolveAttachmentPointId(itemId: UUID): Int? = with(session) { resolveAttachmentPointIdImpl(itemId) }
    override fun queryRlvaDetachBlockReason(
        itemId: UUID,
        targetId: UUID,
        rawPointName: String,
    ): SessionNoticeReason? = with(session) { queryRlvaDetachBlockReasonInternal(itemId, targetId, rawPointName) }
    override fun queryRlvaDetachBlockReason(
        item: InventoryItem,
        rawPointName: String,
    ): SessionNoticeReason? = with(session) { queryRlvaDetachBlockReasonInternal(item, rawPointName) }
    override fun queryRlvaAttachInventoryItemBlockReason(
        item: InventoryItem,
        attachmentPt: Int,
        add: Boolean,
    ): SessionNoticeReason? = with(session) { queryRlvaAttachInventoryItemBlockReasonInternal(item, attachmentPt, add) }
    override fun wearItemResult(item: InventoryItem, replace: Boolean): OutfitActionResult = with(session) { wearItemResultImpl(item, replace) }
    override fun wearItem(item: InventoryItem, replace: Boolean): Boolean = with(session) { wearItemResult(item, replace).isSuccess }
    override fun takeOffWearableResult(wearableType: WearableType): OutfitActionResult = with(session) { takeOffWearableResultImpl(wearableType) }
    override fun takeOffWearable(wearableType: WearableType): Boolean = with(session) { takeOffWearableResult(wearableType).isSuccess }
    override fun takeOffWearableItemResult(itemId: UUID): OutfitActionResult = with(session) { takeOffWearableItemResultImpl(itemId) }
    override fun moveWearableLayerResult(itemId: UUID, delta: Int): OutfitActionResult = with(session) { moveWearableLayerResultImpl(itemId, delta) }
    override fun moveWearableLayer(itemId: UUID, delta: Int): Boolean = with(session) { moveWearableLayerResult(itemId, delta).isSuccess }
    override fun takeOffOrDetachItemResult(item: InventoryItem): OutfitActionResult = with(session) { takeOffOrDetachItemResultImpl(item) }
    override fun takeOffOrDetachItem(item: InventoryItem): Boolean = with(session) { takeOffOrDetachItemResult(item).isSuccess }
    override suspend fun wearOutfitFolderResult(
        folderId: UUID,
        replace: Boolean,
        includeGestures: Boolean,
    ): OutfitActionResult = with(session) { wearOutfitFolderResultImpl(folderId, replace, includeGestures) }
    override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): Boolean = with(session) { wearOutfitFolderResult(folderId, replace).isSuccess }
    override fun captureTryOnSnapshot(
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport?,
    ): TryOnOutfitSnapshot = with(session) { captureTryOnSnapshotImpl(complexityReport) }
    override fun computeTryOnDiff(
        baseline: TryOnOutfitSnapshot,
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport?,
    ): TryOnOutfitDiff = with(session) { computeTryOnDiffImpl(baseline, complexityReport) }
    override suspend fun validateTryOnAttachmentRestoreResult(
        itemId: UUID,
        pointId: Int,
    ): OutfitActionResult = with(session) { validateTryOnAttachmentRestoreResultImpl(itemId, pointId) }
    override suspend fun restoreTryOnAttachmentItemResult(
        itemId: UUID,
        pointId: Int,
    ): OutfitActionResult = with(session) { restoreTryOnAttachmentItemResultImpl(itemId, pointId) }
    override suspend fun restoreTryOnWearableItemResult(
        itemId: UUID,
        slot: WearableType,
    ): OutfitActionResult = with(session) { restoreTryOnWearableItemResultImpl(itemId, slot) }
    override suspend fun restoreTryOnWearableSlotOrderResult(
        snapshot: TryOnOutfitSnapshot,
        slot: WearableType,
    ): OutfitActionResult = with(session) { restoreTryOnWearableSlotOrderResultImpl(snapshot, slot) }
    override fun checkCrowdDietDetachRlva(
        itemId: UUID?,
        localId: Long?,
        pointId: Int,
    ): String? = with(session) { checkCrowdDietDetachRlvaImpl(itemId, localId, pointId) }
    override suspend fun shedAttachmentsForCrowdDietResult(
        targets: List<CrowdDietDetachTarget>,
    ): CrowdDietDetachBatchResult = with(session) { shedAttachmentsForCrowdDietResultImpl(targets) }
    override suspend fun revertToTryOnSnapshotResult(
        snapshot: TryOnOutfitSnapshot,
        onlyRestoreAttachmentIds: Set<UUID>?,
    ): TryOnRevertResult = with(session) { revertToTryOnSnapshotResultImpl(snapshot, onlyRestoreAttachmentIds) }
    override suspend fun removeOutfitFolderResult(folderId: UUID): OutfitActionResult = with(session) { removeOutfitFolderResultImpl(folderId) }
    override suspend fun removeOutfitFolder(folderId: UUID): Boolean = with(session) { removeOutfitFolderResult(folderId).isSuccess }
    override fun setDirtyAppearanceLayers(layers: Set<Pair<WearableType, UUID?>>) = with(session) { setDirtyAppearanceLayersImpl(layers) }
    override fun setDirtyAppearanceSlots(slots: Set<WearableType>) = with(session) { setDirtyAppearanceSlotsImpl(slots) }
    override fun setAppearanceEditingDirty(dirty: Boolean) = with(session) { setAppearanceEditingDirtyImpl(dirty) }
    override fun wornShapeInventoryItem(state: InventoryState): InventoryItem? = with(session) { wornShapeInventoryItemImpl(state) }
    override fun canModifyWornShape(state: InventoryState): Boolean = with(session) { canModifyWornShapeImpl(state) }
    override suspend fun saveAndSyncShape(
        visualParams: ByteArray,
        saveAsNew: Boolean,
        newShapeName: String?,
    ): Boolean = with(session) { saveAndSyncShapeImpl(visualParams, saveAsNew, newShapeName) }
    override fun syncAvatarAppearance(visualParams: ByteArray) = with(session) { syncAvatarAppearanceImpl(visualParams) }
    override fun wornShapeItem(): InventoryItem? = with(session) { findLoadedWornItem(WearableType.SHAPE) }
    override fun canModifyWornShape(): Boolean = with(session) { canModifyWornShapeImpl() }
    override suspend fun saveWornShapeAs(
        name: String,
        visualParams: ByteArray,
        description: String,
    ): ShapeSaveResult = with(session) { saveWornShapeAsImpl(name, visualParams, description) }
    override suspend fun fetchWearableAsset(assetId: UUID, wearableType: WearableType): LLWearable = with(session) { fetchWearableAssetImpl(assetId, wearableType) }
    override suspend fun fetchWornWearable(wearableType: WearableType, itemId: UUID?): LLWearable? = with(session) { fetchWornWearableImpl(wearableType, itemId) }
    override fun canModifyWearable(wearableType: WearableType, itemId: UUID?): Boolean = with(session) { canModifyWearableImpl(wearableType, itemId) }
    override fun canSaveWearableInPlace(wearableType: WearableType, itemId: UUID?): Boolean = with(session) { canSaveWearableInPlaceImpl(wearableType, itemId) }
    override suspend fun saveWearableInPlace(
        wearableType: WearableType,
        wearable: LLWearable,
        visualParams: ByteArray?,
        itemId: UUID?,
    ): UUID = with(session) { saveWearableInPlaceImpl(wearableType, wearable, visualParams, itemId) }
    override suspend fun saveWearableAsCopy(
        wearableType: WearableType,
        wearable: LLWearable,
        newName: String,
        visualParams: ByteArray?,
        targetFolderId: UUID?,
        nextOwnerMask: Int,
        itemId: UUID?,
        replaceExistingLayer: Boolean,
    ): WornWearable = with(session) {
        saveWearableAsCopyImpl(
            wearableType = wearableType,
            wearable = wearable,
            newName = newName,
            visualParams = visualParams,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
            itemId = itemId,
            replaceExistingLayer = replaceExistingLayer,
        )
    }
    override fun setLocalHoverHeight(zMeters: Float, syncToGrid: Boolean) = with(session) { setLocalHoverHeightImpl(zMeters, syncToGrid) }
    override fun attachInventoryItemResult(
        item: InventoryItem,
        attachmentPt: Int,
        add: Boolean,
    ): OutfitActionResult = with(session) { attachInventoryItemResultImpl(item, attachmentPt, add) }
    override fun attachInventoryItem(
        item: InventoryItem,
        attachmentPt: Int,
        add: Boolean,
    ): Boolean = with(session) { attachInventoryItemImpl(item, attachmentPt, add) }
    override fun detachInventoryItemResult(itemId: UUID, attachmentPointName: String): OutfitActionResult = with(session) { detachInventoryItemResultImpl(itemId, attachmentPointName) }
    override fun detachInventoryItem(itemId: UUID, attachmentPointName: String): Boolean = with(session) { detachInventoryItemResult(itemId, attachmentPointName).isSuccess }
    override fun detachAllAttachmentsResult(includeHuds: Boolean): OutfitActionResult = with(session) { detachAttachmentsBatchResult(includeBody = true, includeHuds = includeHuds) }
    override fun detachAllHudsResult(): OutfitActionResult = with(session) { detachAttachmentsBatchResult(includeBody = false, includeHuds = true) }
    override fun attachWorldObject(
        localId: Long,
        attachmentPt: Int,
        add: Boolean,
        rotation: Quat,
    ): Boolean = with(session) { attachWorldObjectImpl(localId, attachmentPt, add, rotation) }
    override fun detachSceneObject(localId: Long): Boolean = with(session) { detachSceneObjectImpl(localId) }
    override fun detachWornObjectResult(localId: Long, attachmentPointName: String): OutfitActionResult = with(session) { detachWornObjectResultImpl(localId, attachmentPointName) }
    override fun detachWornObject(localId: Long, attachmentPointName: String): Boolean = with(session) { detachWornObjectImpl(localId, attachmentPointName) }
    override fun dropWornObjectResult(localId: Long, attachmentPointName: String): OutfitActionResult = with(session) { dropWornObjectResultImpl(localId, attachmentPointName) }
    override suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult = with(session) { wearFolderOutfitItemsResultImpl(folderId) }
    override fun sendAnimations(updates: List<Pair<UUID, Boolean>>) = with(session) { sendAnimationsImpl(updates) }
    override fun avatarHealthSnapshot(): AvatarHealthSnapshot = with(session) { avatarHealthCoordinator.snapshot() }
    override fun stopAvatarAnimations(): AvatarHealthActionResult = with(session) { avatarHealthCoordinator.stopAvatarAnimations() }
    override fun stopAnimationsAndRevokePermissions(
        permissionsMask: Int,
    ): AvatarHealthActionResult = with(session) { avatarHealthCoordinator.stopAnimationsAndRevokePermissions(permissionsMask) }
    override fun stopSingleAnimation(animationId: UUID): AvatarHealthActionResult = with(session) { avatarHealthCoordinator.stopSingleAnimation(animationId) }
    override fun stopAndRevokeAnimationSource(
        animationId: UUID,
        sourceObjectId: UUID?,
        permissionsMask: Int,
    ): AvatarHealthActionResult = with(session) { stopAndRevokeAnimationSourceImpl(animationId, sourceObjectId, permissionsMask) }
    override fun recentSelfAnimations(): List<SceneStore.RecentAnimationEntry> = with(session) { recentSelfAnimationsImpl() }
    override fun requestAnimationSourceMetadata(sourceIds: Collection<UUID>) = with(session) { requestAnimationSourceMetadataImpl(sourceIds) }
    override fun refreshWornAttachments(): AvatarHealthActionResult = with(session) { avatarHealthCoordinator.refreshAttachments() }
    override fun forceAvatarAppearanceUpdate(): AvatarHealthActionResult = with(session) { avatarHealthCoordinator.forceAppearanceUpdate() }
    override suspend fun uploadWearableAsset(
        name: String,
        wearable: LLWearable,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): UUID = with(session) { uploadWearableAssetImpl(name, wearable, description, targetFolderId, nextOwnerMask) }
    override suspend fun requestAnimationUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestAnimationUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask) }
    override suspend fun uploadAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = with(session) { uploadAnimationAssetImpl(name, animBytes, description, targetFolderId, nextOwnerMask, quote) }
    override fun applyLocalTextureOverride(
        localId: Long,
        faceIdx: Int,
        localTextureId: UUID,
    ): Boolean = with(session) { applyLocalTextureOverrideImpl(localId, faceIdx, localTextureId) }
    override fun clearLocalTextureOverride(localId: Long, faceIdx: Int) = with(session) { clearLocalTextureOverrideImpl(localId, faceIdx) }
    override fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean = with(session) { applyLocalBomOverrideImpl(bakedSlot, localTextureId) }
    override fun clearLocalBomOverride(bakedSlot: Int): Boolean = with(session) { clearLocalBomOverrideImpl(bakedSlot) }
    override fun removeLocalTexture(localTextureId: UUID) = with(session) { removeLocalTextureImpl(localTextureId) }
    override fun handleStudioLocalTexturesEvicted(evictedIds: Collection<UUID>) = with(session) { handleStudioLocalTexturesEvictedImpl(evictedIds) }
    override fun trimLocalTextures(aggressive: Boolean): List<UUID> = with(session) { trimLocalTexturesImpl(aggressive) }
    override fun promoteLocalTextureToServerAsset(
        localTextureId: UUID,
        serverAssetId: UUID,
    ): PromotionDispatchStatus = with(session) { promoteLocalTextureToServerAssetImpl(localTextureId, serverAssetId) }
    override fun clearLocalTextureBindings(): Set<UUID> = with(session) { localTextures.clearFaceBindings() }
    override fun clearLocalTextures(): Set<UUID> = with(session) { localTextures.clear() }
    override suspend fun requestAttachmentResources(): CapabilityResourceResult<AttachmentResourcesReport> = with(session) { requestAttachmentResourcesImpl() }
    override fun rebakeAvatarTextures() = with(session) { rebakeAvatarTexturesImpl() }
    override suspend fun saveCurrentOutfitResult(outfitName: String): SaveOutfitResult = with(session) { saveCurrentOutfitResultImpl(outfitName) }
    override suspend fun saveCurrentOutfitAs(outfitName: String): UUID? = with(session) { saveCurrentOutfitAsImpl(outfitName) }
    override suspend fun updateCurrentOutfitInPlace(targetFolderId: UUID): OutfitActionResult = with(session) { updateCurrentOutfitInPlaceImpl(targetFolderId) }
    override fun bakeTerrain() = with(session) { bakeTerrainImpl() }
    override fun bakeRegionTerrain() = with(session) { sendEstateOwnerMessage(method = "terrain", params = listOf("bake")) }
    override suspend fun requestRebakeNavMesh(): Result<NavMeshStatus> = with(session) { pathfindingHandler.requestRebakeNavMesh() }
    override fun acceptGroupNoticeAttachment(notice: GroupNotice) = with(session) { acceptGroupNoticeAttachmentImpl(notice) }
    override fun declineGroupNoticeAttachment(notice: GroupNotice) = with(session) { declineGroupNoticeAttachmentImpl(notice) }
    override fun requestAvatarNames(ids: Collection<UUID>) = with(session) { requestAvatarNamesImpl(ids) }
    override fun updateCameraPose(eye: Vec3, center: Vec3, up: Vec3) = with(session) { updateCameraPoseImpl(eye, center, up) }
}
