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

interface ViewerSessionAppearanceApi {
    val inventory: StateFlow<InventoryState>

    /** Full structured [AvatarName] entries from `GetDisplayNames`, `DisplayNameUpdate`, or legacy UDP fallback. */
    val avatarNames: StateFlow<Map<UUID, AvatarName>>

    /** Public groups per resident received via `AvatarGroupsReply` (Low 173). */
    val avatarGroups: StateFlow<Map<UUID, List<AvatarGroupEntry>>>

    /** Scoped inventory projection for the Outfits screen, updated only when outfit-relevant inventory changes. */
    val outfitsInventorySnapshot: StateFlow<OutfitsInventorySnapshot>
    val favoriteWearables: StateFlow<List<FavoriteWearableEntry>>
    val favoriteWearableSubfolders: StateFlow<List<InventoryFolder>>
    val favoriteWearablesSnapshot: StateFlow<FavoriteWearablesSnapshot>

    /** Currently active wearable slots (ordered per-slot lists of body parts & clothing/BoM layers) from `AgentWearablesUpdate` and local wear actions. */
    val wornWearables: StateFlow<Map<WearableType, List<WornWearable>>>

    /** Observable status for Shape wearable uploads and Server-Side / legacy appearance bakes. */
    val appearanceSyncState: StateFlow<AppearanceSyncState>

    /** True while a session-scoped appearance save (shape, in-place wearable, or copy) is actively running. */
    val appearanceSaveActive: StateFlow<Boolean>

    /** Resident UUIDs currently typing in 1-to-1 IM (`ImDialog.TYPING_START` / `TYPING_STOP`). */
    val typingPeers: StateFlow<Set<UUID>>

    /**
     * Nearby residents currently typing in local chat (`ChatType.START_TYPING` / `STOP_TYPING`),
     * keyed by resident UUID with their display name.
     */
    val localTypingPeers: StateFlow<Map<UUID, String>>

    /** Non-null object UUIDs currently reported in `AvatarAnimation.animationSources` for self. */
    val selfAnimationSources: StateFlow<List<UUID>>

    /** Non-null animation UUIDs currently reported in `AvatarAnimation` for self. */
    val selfActiveAnimations: StateFlow<Set<UUID>>

    /**
     * Monotonically increasing epoch incremented whenever simulator-side avatar animation state
     * may have been reset (same-region teleports, region transitions, or session animation resets).
     */
    val simulatorAnimationEpoch: StateFlow<Long>

    /** Folder ID of the currently executing outfit wear/remove operation, or `null` when idle. */
    val activeOutfitOperationFolderId: StateFlow<UUID?>

    /**
     * `true` while any serialized outfit mutation (outfit wear/remove, save, update-in-place,
     * RLVa shared folder attach/detach, or bulk wear/detach) holds [outfitMutationMutex].
     */
    val isOutfitMutationBusy: StateFlow<Boolean>
    val avatarHealth: StateFlow<Float>

    /** Reactive set of inventory item IDs attached during this session. */
    val wornAttachmentIds: StateFlow<Set<UUID>>

    /**
     * Emits `(sequence, hoverZ)` whenever an authoritative self `AvatarAppearance` updates
     * `SceneStore.hoverHeight.z` without an active pending local override.
     */
    val authoritativeSelfHoverHeight: StateFlow<Pair<Long, Float>?>

    /** True while a local hover-height adjustment is awaiting simulator confirmation or grace expiry. */
    val hasPendingHoverHeightOverride: Boolean

    /** Wearable layers (`(WearableType, itemId?)`) currently holding unsaved local edits in the Appearance Editor. */
    val dirtyAppearanceLayers: StateFlow<Set<Pair<WearableType, UUID?>>>

    /** Wearable slots currently holding unsaved local edits in the Appearance Editor. */
    val dirtyAppearanceSlots: StateFlow<Set<WearableType>>

    /** True while the Appearance Editor holds unsaved local edits that must not be overwritten by incoming `AvatarAppearance` packets. */
    val isAppearanceEditingDirty: StateFlow<Boolean>

    /**
     * Monotonically incremented whenever a full outfit replacement or session lifecycle reset
     * invalidates all local unsaved appearance drafts.
     */
    val appearanceDraftResetRevision: StateFlow<Long>

    /**
     * Emits affected wearable slots (and removed item IDs for partially-modified stackable slots)
     * whenever a slot-scoped wear, take-off, or partial outfit change invalidates those slots.
     */
    val appearanceDraftSlotInvalidations: SharedFlow<AppearanceSlotInvalidation>

    /** Animation UUIDs started locally by Linkpoint (AO, pose stand, typing, gestures, inventory). */
    fun locallyStartedAnimations(): Set<UUID>
    suspend fun ensureFavoriteWearablesLoadedAsync(): UUID?
    suspend fun addFavoriteWearableAsync(itemId: UUID, subfolderId: UUID? = null): UUID
    suspend fun removeFavoriteWearableAsync(itemIdOrLinkId: UUID): Boolean
    suspend fun createFavoriteWearablesSubfolderAsync(name: String): UUID
    suspend fun prefetchUnresolvedCurrentOutfitLinksAsync(): Int
    suspend fun wearOrAddItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult
    suspend fun detachItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult
    suspend fun createWearableAsync(
        wearableType: WearableType,
        folderId: UUID? = null,
        name: String = "New ${wearableType.label}",
        description: String = "",
    ): InventoryItem
    suspend fun awaitWearablesSynced(timeoutMs: Long = ViewerSession.DEFAULT_WEARABLES_SYNC_TIMEOUT_MS): Boolean

    /** Standard SL Current Outfit Folder (`FT_CURRENT_OUTFIT = 46`). */
    fun currentOutfitFolderId(): UUID?

    /** OpenSim Hypergrid My Suitcase folder (`FT_SUITCASE = 100`). */
    fun suitcaseFolderId(): UUID?

    /** Standard SL My Outfits folder (`typeDefault == 48`). */
    fun myOutfitsFolderId(): UUID?

    /**
     * Resolve the active base outfit folder UUID from Current Outfit Folder `AT_LINK_FOLDER`
     * entries via [InventoryState.activeBaseOutfitFolderId], excluding folders inside Trash,
     * or `null` when no non-trashed linked base outfit folder is present.
     */
    fun activeBaseOutfitFolderId(): UUID?

    /** Standard SL Body Parts folder (`typeDefault == 13`). */
    fun bodyPartsFolderId(): UUID?
    suspend fun removeOutfitItemLinkResult(
        itemId: UUID,
        folderId: UUID? = null,
    ): OutfitActionResult

    /**
     * Resolve the [WearableType] slot (`flags & 0xFF`) for a clothing (`assetType == 5`),
     * body-part (`assetType == 13`), or `AT_LINK` wearable item. Returns null for objects/meshes
     * or other non-wearables.
     * Guards against uninitialized `flags == 0` on clothing items so clothing never overwrites `SHAPE`.
     */
    fun resolveWearableType(item: InventoryItem): WearableType?
    fun resolveWearableSlot(item: InventoryItem, state: InventoryState = this.inventory.value): WearableType?
    fun isWearableItem(item: InventoryItem, state: InventoryState = this.inventory.value): Boolean
    fun isBodyPartItem(item: InventoryItem, state: InventoryState = this.inventory.value): Boolean
    fun requestAgentWearables()
    fun clearAppearanceSyncStatus()
    fun launchAppearanceSave(
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        block: suspend () -> Unit,
    ): Job
    fun syncAppearanceToGrid(forcedRebakeIndices: Set<Int> = emptySet())

    /**
     * Resolve the canonical lowercase RLVa attachment point name (e.g. `"neck"`, `"chest"`,
     * `"right hand"`, `"hud center"`) for an attached inventory [itemId] (or COF link), using
     * live simulator `SimObject` state with fallback to points recorded by [attachInventoryItem].
     */
    fun resolveAttachmentPointName(itemId: UUID): String?
    fun resolveAttachmentPointId(itemId: UUID): Int?

    /**
     * Read-only RLVa check for whether detaching (or moving off its current point) an attachment
     * identified by [itemId] / [targetId] is blocked, returning the typed [SessionNoticeReason]
     * or `null` if permitted. Performs no network round-trips.
     */
    fun queryRlvaDetachBlockReason(
        itemId: UUID,
        targetId: UUID = itemId,
        rawPointName: String = "",
    ): SessionNoticeReason?

    /**
     * Read-only RLVa check for whether detaching (or moving off its current point) an inventory
     * attachment [item] is blocked, returning the typed [SessionNoticeReason] or `null` if
     * permitted. Performs no network round-trips.
     */
    fun queryRlvaDetachBlockReason(
        item: InventoryItem,
        rawPointName: String = "",
    ): SessionNoticeReason?

    /**
     * Read-only RLVa check for whether attaching (or replacing when [add] is `false`) inventory
     * [item] at [attachmentPt] is blocked, returning the typed [SessionNoticeReason] or `null`
     * if permitted. Performs no network round-trips.
     */
    fun queryRlvaAttachInventoryItemBlockReason(
        item: InventoryItem,
        attachmentPt: Int = 0,
        add: Boolean = true,
    ): SessionNoticeReason?
    fun wearItemResult(item: InventoryItem, replace: Boolean = false): OutfitActionResult

    /**
     * Equip a clothing (`assetType == 5`) or body-part (`assetType == 13`) wearable via
     * `AgentWearablesUpdate` + `AgentIsNowWearing`, sync its Current Outfit Folder link, and push
     * `AgentSetAppearance`. Objects/meshes (`assetType == 6 || 49`) are routed to [attachInventoryItem].
     *
     * Single-layer slots (`isBodyPart` or `PHYSICS`) are always replaced. Stackable clothing and
     * Bakes on Mesh slots append when [replace] is `false` and replace the slot when [replace] is `true`.
     */
    fun wearItem(item: InventoryItem, replace: Boolean = false): Boolean
    fun takeOffWearableResult(wearableType: WearableType): OutfitActionResult

    /**
     * Remove all worn clothing wearables from [wearableType], updating `AgentWearablesUpdate`,
     * `AgentIsNowWearing`, COF links, and `AgentSetAppearance`.
     * Refuses to remove mandatory base body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) or RLVa-locked layers.
     */
    fun takeOffWearable(wearableType: WearableType): Boolean
    fun takeOffWearableItemResult(itemId: UUID): OutfitActionResult
    fun moveWearableLayerResult(itemId: UUID, delta: Int): OutfitActionResult

    /**
     * Reorder a stacked wearable layer identified by [itemId] within its [WearableType] slot by [delta]
     * (negative moves toward skin/base, positive moves toward outer/top).
     */
    fun moveWearableLayer(itemId: UUID, delta: Int): Boolean
    fun takeOffOrDetachItemResult(item: InventoryItem): OutfitActionResult

    /**
     * Take off a wearable (`AgentWearablesUpdate` + `AgentIsNowWearing`) or detach an object/mesh
     * attachment (`DetachAttachmentIntoInv`) for [item], unwrapping `AT_LINK` items cleanly.
     * Refuses to remove mandatory base body parts without a replacement.
     */
    fun takeOffOrDetachItem(item: InventoryItem): Boolean
    suspend fun wearOutfitFolderResult(
        folderId: UUID,
        replace: Boolean = true,
        includeGestures: Boolean = true,
    ): OutfitActionResult

    /**
     * Wear an outfit folder (fetching contents if needed): equips clothing & body parts via
     * `AgentWearablesUpdate` + `AgentIsNowWearing`, rezzes object/mesh attachments via
     * `RezSingleAttachmentFromInv`, syncs `FT_CURRENT_OUTFIT` links, and pushes `AgentSetAppearance`.
     */
    suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean = true): Boolean
    fun captureTryOnSnapshot(
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitSnapshot
    fun computeTryOnDiff(
        baseline: TryOnOutfitSnapshot,
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitDiff
    suspend fun validateTryOnAttachmentRestoreResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult
    suspend fun restoreTryOnAttachmentItemResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult
    suspend fun restoreTryOnWearableItemResult(
        itemId: UUID,
        slot: WearableType,
    ): OutfitActionResult
    suspend fun restoreTryOnWearableSlotOrderResult(
        snapshot: TryOnOutfitSnapshot,
        slot: WearableType,
    ): OutfitActionResult
    fun checkCrowdDietDetachRlva(
        itemId: UUID?,
        localId: Long? = null,
        pointId: Int = 0,
    ): String?
    suspend fun shedAttachmentsForCrowdDietResult(
        targets: List<CrowdDietDetachTarget>,
    ): CrowdDietDetachBatchResult
    suspend fun revertToTryOnSnapshotResult(
        snapshot: TryOnOutfitSnapshot,
        onlyRestoreAttachmentIds: Set<UUID>? = null,
    ): TryOnRevertResult
    suspend fun removeOutfitFolderResult(folderId: UUID): OutfitActionResult

    /**
     * Convenience wrapper for [removeOutfitFolderResult] returning `true` when at least one item
     * from [folderId] was removed.
     */
    suspend fun removeOutfitFolder(folderId: UUID): Boolean
    fun setDirtyAppearanceLayers(layers: Set<Pair<WearableType, UUID?>>)

    /** Synchronize the active dirty wearable slots from the Appearance Editor draft controller. */
    fun setDirtyAppearanceSlots(slots: Set<WearableType>)
    fun setAppearanceEditingDirty(dirty: Boolean)
    fun wornShapeInventoryItem(state: InventoryState = this.inventory.value): InventoryItem?
    fun canModifyWornShape(state: InventoryState = this.inventory.value): Boolean
    suspend fun saveAndSyncShape(
        visualParams: ByteArray,
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ): Boolean
    fun syncAvatarAppearance(visualParams: ByteArray)

    /** Currently worn `WearableType.SHAPE` inventory item, or null if no shape is worn or loaded. */
    fun wornShapeItem(): InventoryItem?
    fun canModifyWornShape(): Boolean
    suspend fun saveWornShapeAs(
        name: String,
        visualParams: ByteArray,
        description: String = "",
    ): ShapeSaveResult
    suspend fun fetchWearableAsset(assetId: UUID, wearableType: WearableType): LLWearable
    suspend fun fetchWornWearable(wearableType: WearableType, itemId: UUID? = null): LLWearable?
    fun canModifyWearable(wearableType: WearableType, itemId: UUID? = null): Boolean
    fun canSaveWearableInPlace(wearableType: WearableType, itemId: UUID? = null): Boolean
    suspend fun saveWearableInPlace(
        wearableType: WearableType,
        wearable: LLWearable,
        visualParams: ByteArray? = null,
        itemId: UUID? = null,
    ): UUID
    suspend fun saveWearableAsCopy(
        wearableType: WearableType,
        wearable: LLWearable,
        newName: String,
        visualParams: ByteArray? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int = 581632,
        itemId: UUID? = null,
        replaceExistingLayer: Boolean = true,
    ): WornWearable
    fun setLocalHoverHeight(zMeters: Float, syncToGrid: Boolean = true)
    fun attachInventoryItemResult(
        item: InventoryItem,
        attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
        add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
    ): OutfitActionResult
    fun attachInventoryItem(
        item: InventoryItem,
        attachmentPt: Int = 0,
        add: Boolean = true,
    ): Boolean
    fun detachInventoryItemResult(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult

    /** Detach an attachment back into inventory (or remove a clothing wearable). Respects RLVa `@detach=n` / `@remoutfit=n`. */
    fun detachInventoryItem(itemId: UUID, attachmentPointName: String = ""): Boolean

    /** Detach all currently worn attachments (optionally including HUDs when [includeHuds] is true), respecting RLVa `@detach=n`. */
    fun detachAllAttachmentsResult(includeHuds: Boolean = false): OutfitActionResult

    /** Detach all currently worn HUD attachments while keeping body attachments worn, respecting RLVa `@detach=n`. */
    fun detachAllHudsResult(): OutfitActionResult
    fun attachWorldObject(
        localId: Long,
        attachmentPt: Int = 0,
        add: Boolean = true,
        rotation: Quat = Quat.IDENTITY,
    ): Boolean
    fun detachSceneObject(localId: Long): Boolean
    fun detachWornObjectResult(localId: Long, attachmentPointName: String = ""): OutfitActionResult
    fun detachWornObject(localId: Long, attachmentPointName: String = ""): Boolean
    fun dropWornObjectResult(localId: Long, attachmentPointName: String = ""): OutfitActionResult
    suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult
    fun sendAnimations(updates: List<Pair<UUID, Boolean>>)

    /** Live diagnostic counts for the self avatar (active animations, animating objects, captured controls). */
    fun avatarHealthSnapshot(): AvatarHealthSnapshot

    /** Stop all active animations on the self avatar via `AgentAnimation`. */
    fun stopAvatarAnimations(): AvatarHealthActionResult

    /** Stop all active animations, revoke runtime script permissions from animating and granted objects, and release controls. */
    fun stopAnimationsAndRevokePermissions(
        permissionsMask: Int = ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS,
    ): AvatarHealthActionResult

    /** Stop a single active animation on the self avatar via `AgentAnimation` without touching unrelated animations. */
    fun stopSingleAnimation(animationId: UUID): AvatarHealthActionResult
    fun stopAndRevokeAnimationSource(
        animationId: UUID,
        sourceObjectId: UUID?,
        permissionsMask: Int = ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS,
    ): AvatarHealthActionResult
    fun recentSelfAnimations(): List<SceneStore.RecentAnimationEntry>
    fun requestAnimationSourceMetadata(sourceIds: Collection<UUID>)

    /** Request fresh object updates for all worn attachments on the self avatar. */
    fun refreshWornAttachments(): AvatarHealthActionResult

    /** Trigger a full Bakes on Mesh and classic wearable appearance rebake. */
    fun forceAvatarAppearanceUpdate(): AvatarHealthActionResult
    suspend fun uploadWearableAsset(
        name: String,
        wearable: LLWearable,
        description: String = wearable.description.ifBlank { "Uploaded from Linkpoint" },
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): UUID
    suspend fun requestAnimationUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun uploadAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult
    fun applyLocalTextureOverride(
        localId: Long,
        faceIdx: Int,
        localTextureId: UUID,
    ): Boolean
    fun clearLocalTextureOverride(localId: Long, faceIdx: Int)
    fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean
    fun clearLocalBomOverride(bakedSlot: Int): Boolean
    fun removeLocalTexture(localTextureId: UUID)
    fun handleStudioLocalTexturesEvicted(evictedIds: Collection<UUID>)
    fun trimLocalTextures(aggressive: Boolean): List<UUID>
    fun promoteLocalTextureToServerAsset(
        localTextureId: UUID,
        serverAssetId: UUID,
    ): PromotionDispatchStatus

    /** Clear transient online prim-face and BoM local texture bindings without deleting [studioLocalAssets]. */
    fun clearLocalTextureBindings(): Set<UUID>

    /** Clear all session-scoped local textures and return their synthetic UUIDs for GPU eviction. */
    fun clearLocalTextures(): Set<UUID>
    suspend fun requestAttachmentResources(): CapabilityResourceResult<AttachmentResourcesReport>
    fun rebakeAvatarTextures()
    suspend fun saveCurrentOutfitResult(outfitName: String): SaveOutfitResult
    suspend fun saveCurrentOutfitAs(outfitName: String): UUID?
    suspend fun updateCurrentOutfitInPlace(targetFolderId: UUID): OutfitActionResult
    fun bakeTerrain()
    fun bakeRegionTerrain()

    /** Requests a region navmesh rebuild (`POST NavMeshGenerationStatus` with `command: "rebuild"`). */
    suspend fun requestRebakeNavMesh(): Result<NavMeshStatus>
    fun acceptGroupNoticeAttachment(notice: GroupNotice)
    fun declineGroupNoticeAttachment(notice: GroupNotice)

    /** Request display/legacy names for a batch of avatar UUIDs (nil UUIDs skipped). */
    fun requestAvatarNames(ids: Collection<UUID>)
    fun updateCameraPose(eye: Vec3, center: Vec3, up: Vec3 = Vec3(0f, 0f, 1f))
}
