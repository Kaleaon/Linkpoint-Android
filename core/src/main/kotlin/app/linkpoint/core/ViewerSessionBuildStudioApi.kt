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

interface ViewerSessionBuildStudioApi {
    var lslPreprocessorConfigProvider: () -> LslPreprocessorConfig

    /** Bounded session-scoped LSL runtime errors and `DEBUG_CHANNEL` (`chatType == 6`) messages. */
    val scriptDebugState: StateFlow<ScriptDebugState>

    /** Active script-captured avatar controls from simulator `ScriptControlChange` (Low 189). */
    val scriptControls: StateFlow<ScriptControlState>

    /** Reactive LSL Client Bridge status for World HUD and Settings. */
    val lslBridgeStatus: StateFlow<LslBridgeStatusSnapshot>

    /** Typed load state (`Loading`, `Loaded`, `Failed`) for in-world object task inventory transfers, keyed by object UUID. */
    val taskInventoryStates: StateFlow<Map<UUID, TaskInventoryLoadState>>

    /** Runtime state (`ScriptRunningReply`, Low 244) keyed by `(objectId, itemId)`. */
    val scriptRunningStates: StateFlow<Map<Pair<UUID, UUID>, ScriptRunStatus>>
    val waterPrims: StateFlow<Map<UUID, WaterPrimSettings>>

    /** Queued material updates not yet flushed. */
    val materialUpdatesPending: Int

    /** True once 255 updates are pending (the official viewer's MAX_TASK_UPDATES trigger) — the shell should flush. */
    val materialFlushNeeded: Boolean

    /** Marks all script debug entries (or entries for [objectId]) as read. */
    fun markScriptDebugRead(objectId: UUID? = null)

    /** Clears all script debug entries for [objectId]. */
    fun clearScriptDebugObject(objectId: UUID)

    /** Clears all script debug entries across the current session. */
    fun clearAllScriptDebug()
    fun configureLslBridge(config: LslBridgeConfig)
    fun setLslBridgeFlightAssist(enabled: Boolean)
    fun setLslBridgeMoveLock(enabled: Boolean)
    fun setLslBridgeMoveLockAutoRelease(enabled: Boolean)
    fun reconnectLslBridge(): Boolean

    /**
     * Handles a mobile network handover (e.g. Wi-Fi <-> cellular or connectivity restore):
     * rebinds UDP sockets in place without re-POSTing a consumed seed capability, probes the
     * simulator briefly, and escalates cleanly to disconnect (so full login auto-reconnect
     * acquires a fresh circuit and seed capability) if the simulator dropped our circuit.
     */
    suspend fun probeOrReconnectAfterHandover()

    /**
     * Upload a binary LLSD glTF 2.0 PBR material payload for an agent inventory material
     * (`AT_MATERIAL = 57`) using Second Life's two-step `UpdateMaterialAgentInventory` capability,
     * updating [inventory] with the server-returned `new_asset` UUID and invalidating [materialFetcher].
     */
    suspend fun saveMaterialAsset(
        item: InventoryItem,
        material: app.linkpoint.core.scene.GltfMaterial,
        materialFetcher: app.linkpoint.core.scene.MaterialFetcher? = null,
    ): UUID?

    /**
     * Create a new PBR material in [folderId] via `CreateInventoryItem` (`assetType = 57`,
     * `invType = 26`), await the server-assigned item, and upload [material] via
     * `UpdateMaterialAgentInventory`.
     */
    suspend fun createMaterialAsync(
        folderId: UUID,
        name: String,
        material: app.linkpoint.core.scene.GltfMaterial = app.linkpoint.core.scene.GltfMaterial(),
        description: String = "",
        materialFetcher: app.linkpoint.core.scene.MaterialFetcher? = null,
    ): InventoryItem
    suspend fun createScriptAsync(
        folderId: UUID,
        name: String = "New Script",
        description: String = "",
    ): InventoryItem
    fun deleteObject(localId: Long): Boolean
    fun takeObject(localId: Long): Boolean

    /** Requests a non-destructive take only for the exact in-world box still bound to this session/region. */
    fun takeObjectIfCurrent(
        localId: Long,
        expectedFullId: UUID,
        expectedAgentId: UUID,
        expectedSessionId: UUID,
        expectedRegionHandle: Long,
    ): Boolean
    fun editObjectTransform(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null)
    fun editObjectTransformsBatch(updates: List<Messages.ObjectTransformUpdate>)
    fun deselectObject(localId: Long)
    fun renameObject(localId: Long, name: String, description: String)
    fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID)
    suspend fun fetchTaskScriptExperience(taskId: UUID, itemId: UUID): Result<UUID?>
    fun releaseScriptControls()
    suspend fun requestMaterialUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun requestScriptUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult
    suspend fun uploadScriptAsset(
        name: String,
        scriptBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult

    /**
     * Rez a new primitive 2 meters ahead of the avatar using [preset]'s curve parameters.
     *
     * Respects RLVa `@rez=n` restrictions; emits [SessionNoticeReason.RlvaRezRestricted] and
     * returns `false` without transmitting a packet when restricted.
     */
    fun rezPrim(preset: PrimPreset): Boolean
    fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3?
    fun duplicateObject(localId: Long, offset: Vec3 = Vec3(0.5f, 0f, 0f)): Boolean
    fun linkObjects(localIds: List<Long>)
    fun delinkObjects(localIds: List<Long>)
    fun updateObjectPermissions(
        localId: Long,
        field: Int,
        set: Boolean,
        mask: Long,
        override: Boolean = false,
    )
    fun updateObjectClickAction(localId: Long, clickAction: Int)
    fun updateObjectMaterial(localId: Long, material: Int)
    fun setObjectGroup(localId: Long, groupId: UUID)
    fun setObjectPermissionMask(
        localId: Long,
        field: Int,
        newMask: Long,
        previousMask: Long,
    )
    fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    )
    fun updateObjectSale(localId: Long, saleType: Int, salePrice: Int)
    fun updateObjectShape(localId: Long, params: PrimParams)
    fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry)
    fun applyLocalPbrMaterialOverride(
        localId: Long,
        faceIdx: Int,
        localMaterialId: UUID,
    ): Boolean
    fun clearLocalPbrMaterialOverride(localId: Long, faceIdx: Int)
    fun removeLocalPbrMaterial(localMaterialId: UUID): List<UUID>
    fun promoteLocalPbrMaterialToServerAsset(
        localMaterialId: UUID,
        serverMaterialAssetId: UUID,
    ): Pair<List<UUID>, List<app.linkpoint.core.image.LocalPbrFacePromotion>>
    fun updateObjectLight(localId: Long, params: LightParams?)
    fun updateObjectLightImage(localId: Long, params: LightImageParams?)
    fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?)
    fun updateObjectFlexible(localId: Long, params: FlexibleParams?)
    fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?)
    fun updateObjectAnimesh(localId: Long, enabled: Boolean)
    suspend fun requestObjectPhysicsData(objectId: UUID): ObjectPhysicsData?
    suspend fun requestObjectPhysicsDataBatch(objectIds: List<UUID>): Map<UUID, ObjectPhysicsData>
    suspend fun requestObjectCostResult(objectId: UUID): CapabilityResourceResult<ObjectCostData>
    suspend fun requestObjectCostsBatch(
        objectIds: Collection<UUID>,
        chunkSize: Int = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_CHUNK_SIZE,
        maxConcurrency: Int = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_CONCURRENCY,
        interChunkDelayMs: Long = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_DELAY_MS,
        forceRefresh: Boolean = false,
        onProgress: (app.linkpoint.core.scene.BatchObjectCostProgress) -> Unit = {},
    ): CapabilityResourceResult<Map<UUID, ObjectCostData>>
    fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData)
    fun requestTaskInventory(localId: Long)
    fun createTaskScript(localId: Long, name: String = "New Script", enabled: Boolean = true)
    fun updateTaskInventoryItemPermissions(localId: Long, objectId: UUID, item: TaskInventoryItem, desiredNextOwnerMask: Long, desiredGroupMask: Long? = null, desiredEveryoneMask: Long? = null)
    suspend fun bulkUpdateTaskInventoryPermissions(selectedLocalId: Long, includeLinkset: Boolean, assetTypes: Set<Int>, desiredNextOwnerMask: Long, shareWithGroup: Boolean, allowEveryoneCopy: Boolean, packetDelayMs: Long = BULK_TASK_INVENTORY_PACKET_DELAY_MS, inventoryFetchTimeoutMs: Long = BULK_TASK_INVENTORY_FETCH_TIMEOUT_MS, inventoryFetchConcurrency: Int = app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY, onProgress: (BulkContentPermissionsProgress) -> Unit = {}): BulkContentPermissionsResult
    fun removeTaskInventoryItem(localId: Long, objectId: UUID, itemId: UUID)
    fun queryScriptRunning(objectId: UUID, itemId: UUID)
    fun setScriptRunning(objectId: UUID, itemId: UUID, running: Boolean): Boolean
    fun resetScript(objectId: UUID, itemId: UUID): Boolean
    suspend fun preprocessLslScript(
        source: String,
        scriptName: String,
        assetId: UUID? = null,
        config: LslPreprocessorConfig = lslPreprocessorConfigProvider(),
    ): LslPreprocessorResult
    suspend fun saveTaskScript(
        taskId: UUID,
        itemId: UUID,
        source: String,
        target: ScriptTarget = ScriptTarget.MONO,
        running: Boolean = true,
        scriptName: String? = null,
        preprocess: Boolean = true,
        preprocessorConfig: LslPreprocessorConfig? = null,
        experienceId: UUID? = null,
    ): ScriptCompileResult
    suspend fun recompileTaskScripts(
        taskId: UUID,
        scripts: List<TaskInventoryItem>,
        target: ScriptTarget,
        maxConcurrency: Int = app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY,
        onProgress: (BulkScriptRecompileProgress) -> Unit = {},
    ): BulkScriptRecompileProgress
    suspend fun saveTaskScript(taskId: UUID, itemId: UUID, source: String, isMono: Boolean, running: Boolean = true): ScriptCompileResult
    suspend fun saveAgentScript(
        itemId: UUID,
        source: String,
        target: ScriptTarget = ScriptTarget.MONO,
        scriptName: String? = null,
        preprocess: Boolean = true,
        preprocessorConfig: LslPreprocessorConfig? = null,
    ): ScriptCompileResult
    suspend fun saveAgentScript(itemId: UUID, source: String, isMono: Boolean): ScriptCompileResult
    suspend fun setRegionTerrainMaterials(materialIds: List<UUID?>, transforms: List<TextureTransform>): Boolean
    fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean
    fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean
    suspend fun flushMaterialUpdates(): Boolean

    /**
     * Commit one live material edit: queue the face's merged override document
     * and flush it immediately (design §6, Phase 4 shell; the viewer's live
     * apply — every control commit calls applyToSelection, which queues the
     * modify and flushes at llmaterialeditor.cpp:3380; there is no Apply/OK in
     * live mode). Returns false while another commit is in flight (the
     * `mOverrideInProgress` guard), when the update is invalid, or when the
     * flush fails; the queue is cleared on flush either way, exactly as
     * [flushMaterialUpdates] does. Callers pass the document from
     * [app.linkpoint.core.scene.buildOverrideDocument] — null there means
     * nothing changed, so no commit is attempted.
     */
    suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean
    suspend fun commitFacesMaterialEdit(objectId: UUID, sides: Collection<Int>, material: GltfMaterial): Boolean
    suspend fun commitLegacyFaceMaterials(localId: Long, faceIndices: Collection<Int>, material: app.linkpoint.core.scene.LegacyMaterial?, legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null): Boolean
    suspend fun commitLegacyFaceMaterialsBatch(entries: List<app.linkpoint.core.scene.LegacyMaterialPutEntry>, legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null): Boolean
}
