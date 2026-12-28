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

internal class ViewerSessionBuildStudioDelegate(
    private val runtime: ViewerSessionDelegateRuntime,
) : ViewerSessionBuildStudioApi {
    private inline val session: ViewerSession
        get() = runtime.session

    override var lslPreprocessorConfigProvider: () -> LslPreprocessorConfig
        get() = session.lslPreprocessorConfigProvider
        set(value) {
            session.lslPreprocessorConfigProvider = value
        }
    override val scriptDebugState: StateFlow<ScriptDebugState> get() = with(session) { _scriptDebugState }
    override val scriptControls: StateFlow<ScriptControlState> get() = with(session) { _scriptControls }
    override val lslBridgeStatus: StateFlow<LslBridgeStatusSnapshot> get() = with(session) { lslBridge.status }
    override val taskInventoryStates: StateFlow<Map<UUID, TaskInventoryLoadState>> get() = with(session) { _taskInventoryStates }
    override val scriptRunningStates: StateFlow<Map<Pair<UUID, UUID>, ScriptRunStatus>> get() = with(session) { _scriptRunningStates }
    override val waterPrims: StateFlow<Map<UUID, WaterPrimSettings>> get() = with(session) { _waterPrims }
    override val materialUpdatesPending: Int get() = with(session) { materialWriter.pendingCount }
    override val materialFlushNeeded: Boolean get() = with(session) { materialWriter.flushNeeded }
    override fun markScriptDebugRead(objectId: UUID?) = with(session) { markScriptDebugReadImpl(objectId) }
    override fun clearScriptDebugObject(objectId: UUID) = with(session) { clearScriptDebugObjectImpl(objectId) }
    override fun clearAllScriptDebug() = with(session) { clearAllScriptDebugImpl() }
    override fun configureLslBridge(config: LslBridgeConfig) = with(session) { configureLslBridgeImpl(config) }
    override fun setLslBridgeFlightAssist(enabled: Boolean) = with(session) { setLslBridgeFlightAssistImpl(enabled) }
    override fun setLslBridgeMoveLock(enabled: Boolean) = with(session) { setLslBridgeMoveLockImpl(enabled) }
    override fun setLslBridgeMoveLockAutoRelease(enabled: Boolean) = with(session) { setLslBridgeMoveLockAutoReleaseImpl(enabled) }
    override fun reconnectLslBridge(): Boolean = with(session) { lslBridge.probeBridge() }
    override suspend fun probeOrReconnectAfterHandover() = with(session) { probeOrReconnectAfterHandoverImpl() }
    override suspend fun saveMaterialAsset(
        item: InventoryItem,
        material: app.linkpoint.core.scene.GltfMaterial,
        materialFetcher: app.linkpoint.core.scene.MaterialFetcher?,
    ): UUID? = with(session) { materialHandler.saveMaterialAsset(item, material, materialFetcher) }
    override suspend fun createMaterialAsync(
        folderId: UUID,
        name: String,
        material: app.linkpoint.core.scene.GltfMaterial,
        description: String,
        materialFetcher: app.linkpoint.core.scene.MaterialFetcher?,
    ): InventoryItem = with(session) { materialHandler.createMaterialAsync(folderId, name, material, description, materialFetcher) }
    override suspend fun createScriptAsync(
        folderId: UUID,
        name: String,
        description: String,
    ): InventoryItem = with(session) { createScriptAsyncImpl(folderId, name, description) }
    override fun deleteObject(localId: Long): Boolean = with(session) { deleteObjectImpl(localId) }
    override fun takeObject(localId: Long): Boolean = with(session) { takeObjectImpl(localId) }
    override fun takeObjectIfCurrent(
        localId: Long,
        expectedFullId: UUID,
        expectedAgentId: UUID,
        expectedSessionId: UUID,
        expectedRegionHandle: Long,
    ): Boolean = with(session) { takeObjectIfCurrentImpl(localId, expectedFullId, expectedAgentId, expectedSessionId, expectedRegionHandle) }
    override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) = with(session) { editObjectTransformImpl(localId, position, rotationXyz, scale) }
    override fun editObjectTransformsBatch(updates: List<Messages.ObjectTransformUpdate>) = with(session) { editObjectTransformsBatchImpl(updates) }
    override fun deselectObject(localId: Long) = with(session) { deselectObjectImpl(localId) }
    override fun renameObject(localId: Long, name: String, description: String) = with(session) { renameObjectImpl(localId, name, description) }
    override fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID) = with(session) { copyTaskInventoryToFolderImpl(localId, folderId, itemId) }
    override suspend fun fetchTaskScriptExperience(taskId: UUID, itemId: UUID): Result<UUID?> = with(session) { fetchTaskScriptExperienceImpl(taskId, itemId) }
    override fun releaseScriptControls() = with(session) { releaseScriptControlsImpl() }
    override suspend fun requestMaterialUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestMaterialUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask) }
    override suspend fun requestScriptUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestScriptUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask) }
    override suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = with(session) { uploadMaterialAssetImpl(name, gltfMaterialBytes, description, targetFolderId, nextOwnerMask, quote) }
    override suspend fun uploadScriptAsset(
        name: String,
        scriptBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = with(session) { uploadScriptAssetImpl(name, scriptBytes, description, targetFolderId, nextOwnerMask, quote) }
    override fun rezPrim(preset: PrimPreset): Boolean = with(session) { rezPrim(preset = preset, addFlags = 0L) != null }
    override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? = with(session) { rezPrimImpl(preset, addFlags) }
    override fun duplicateObject(localId: Long, offset: Vec3): Boolean = with(session) { duplicateObjectImpl(localId, offset) }
    override fun linkObjects(localIds: List<Long>) = with(session) { linkObjectsImpl(localIds) }
    override fun delinkObjects(localIds: List<Long>) = with(session) { delinkObjectsImpl(localIds) }
    override fun updateObjectPermissions(
        localId: Long,
        field: Int,
        set: Boolean,
        mask: Long,
        override: Boolean,
    ) = with(session) { updateObjectPermissionsImpl(localId, field, set, mask, override) }
    override fun updateObjectClickAction(localId: Long, clickAction: Int) = with(session) { updateObjectClickActionImpl(localId, clickAction) }
    override fun updateObjectMaterial(localId: Long, material: Int) = with(session) { updateObjectMaterialImpl(localId, material) }
    override fun setObjectGroup(localId: Long, groupId: UUID) = with(session) { setObjectGroupImpl(localId, groupId) }
    override fun setObjectPermissionMask(
        localId: Long,
        field: Int,
        newMask: Long,
        previousMask: Long,
    ) = with(session) { setObjectPermissionMaskImpl(localId, field, newMask, previousMask) }
    override fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    ) = with(session) { updateObjectFlagsImpl(localId, usePhysics, isTemporary, isPhantom, castShadows) }
    override fun updateObjectSale(localId: Long, saleType: Int, salePrice: Int) = with(session) { updateObjectSaleImpl(localId, saleType, salePrice) }
    override fun updateObjectShape(localId: Long, params: PrimParams) = with(session) { updateObjectShapeImpl(localId, params) }
    override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = with(session) { updateObjectTextureEntryImpl(localId, textureEntry) }
    override fun applyLocalPbrMaterialOverride(
        localId: Long,
        faceIdx: Int,
        localMaterialId: UUID,
    ): Boolean = with(session) { applyLocalPbrMaterialOverrideImpl(localId, faceIdx, localMaterialId) }
    override fun clearLocalPbrMaterialOverride(localId: Long, faceIdx: Int) = with(session) { clearLocalPbrMaterialOverrideImpl(localId, faceIdx) }
    override fun removeLocalPbrMaterial(localMaterialId: UUID): List<UUID> = with(session) { removeLocalPbrMaterialImpl(localMaterialId) }
    override fun promoteLocalPbrMaterialToServerAsset(
        localMaterialId: UUID,
        serverMaterialAssetId: UUID,
    ): Pair<List<UUID>, List<app.linkpoint.core.image.LocalPbrFacePromotion>> = with(session) { promoteLocalPbrMaterialToServerAssetImpl(localMaterialId, serverMaterialAssetId) }
    override fun updateObjectLight(localId: Long, params: LightParams?) = with(session) { updateObjectLightImpl(localId, params) }
    override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = with(session) { updateObjectLightImageImpl(localId, params) }
    override fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) = with(session) { updateObjectSculptImpl(localId, sculpt) }
    override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = with(session) { updateObjectFlexibleImpl(localId, params) }
    override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) = with(session) { updateObjectReflectionProbeImpl(localId, params) }
    override fun updateObjectAnimesh(localId: Long, enabled: Boolean) = with(session) { updateObjectAnimeshImpl(localId, enabled) }
    override suspend fun requestObjectPhysicsData(objectId: UUID): ObjectPhysicsData? = with(session) { requestObjectPhysicsDataImpl(objectId) }
    override suspend fun requestObjectPhysicsDataBatch(objectIds: List<UUID>): Map<UUID, ObjectPhysicsData> = with(session) { requestObjectPhysicsDataBatchImpl(objectIds) }
    override suspend fun requestObjectCostResult(objectId: UUID): CapabilityResourceResult<ObjectCostData> = with(session) { requestObjectCostResultImpl(objectId) }
    override suspend fun requestObjectCostsBatch(
        objectIds: Collection<UUID>,
        chunkSize: Int,
        maxConcurrency: Int,
        interChunkDelayMs: Long,
        forceRefresh: Boolean,
        onProgress: (app.linkpoint.core.scene.BatchObjectCostProgress) -> Unit,
    ): CapabilityResourceResult<Map<UUID, ObjectCostData>> = with(session) {
        requestObjectCostsBatchImpl(
            objectIds = objectIds,
            chunkSize = chunkSize,
            maxConcurrency = maxConcurrency,
            interChunkDelayMs = interChunkDelayMs,
            forceRefresh = forceRefresh,
            onProgress = onProgress,
        )
    }
    override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = with(session) { updateObjectPhysicsImpl(localId, physics) }
    override fun requestTaskInventory(localId: Long) = with(session) { requestTaskInventoryImpl(localId) }
    override fun createTaskScript(localId: Long, name: String, enabled: Boolean) = with(session) { createTaskScriptImpl(localId, name, enabled) }
    override fun updateTaskInventoryItemPermissions(localId: Long, objectId: UUID, item: TaskInventoryItem, desiredNextOwnerMask: Long, desiredGroupMask: Long?, desiredEveryoneMask: Long?) = with(session) { updateTaskInventoryItemPermissionsImpl(localId, objectId, item, desiredNextOwnerMask, desiredGroupMask, desiredEveryoneMask) }
    override suspend fun bulkUpdateTaskInventoryPermissions(selectedLocalId: Long, includeLinkset: Boolean, assetTypes: Set<Int>, desiredNextOwnerMask: Long, shareWithGroup: Boolean, allowEveryoneCopy: Boolean, packetDelayMs: Long, inventoryFetchTimeoutMs: Long, inventoryFetchConcurrency: Int, onProgress: (BulkContentPermissionsProgress) -> Unit): BulkContentPermissionsResult = with(session) { bulkUpdateTaskInventoryPermissionsImpl(selectedLocalId, includeLinkset, assetTypes, desiredNextOwnerMask, shareWithGroup, allowEveryoneCopy, packetDelayMs, inventoryFetchTimeoutMs, inventoryFetchConcurrency, onProgress) }
    override fun removeTaskInventoryItem(localId: Long, objectId: UUID, itemId: UUID) = with(session) { removeTaskInventoryItemImpl(localId, objectId, itemId) }
    override fun queryScriptRunning(objectId: UUID, itemId: UUID) = with(session) { queryScriptRunningImpl(objectId, itemId) }
    override fun setScriptRunning(objectId: UUID, itemId: UUID, running: Boolean): Boolean = with(session) { setScriptRunningImpl(objectId, itemId, running) }
    override fun resetScript(objectId: UUID, itemId: UUID): Boolean = with(session) { resetScriptImpl(objectId, itemId) }
    override suspend fun preprocessLslScript(
        source: String,
        scriptName: String,
        assetId: UUID?,
        config: LslPreprocessorConfig,
    ): LslPreprocessorResult = with(session) { preprocessLslScriptImpl(source, scriptName, assetId, config) }
    override suspend fun saveTaskScript(
        taskId: UUID,
        itemId: UUID,
        source: String,
        target: ScriptTarget,
        running: Boolean,
        scriptName: String?,
        preprocess: Boolean,
        preprocessorConfig: LslPreprocessorConfig?,
        experienceId: UUID?,
    ): ScriptCompileResult = with(session) { saveTaskScriptImpl(taskId, itemId, source, target, running, scriptName, preprocess, preprocessorConfig, experienceId) }
    override suspend fun recompileTaskScripts(
        taskId: UUID,
        scripts: List<TaskInventoryItem>,
        target: ScriptTarget,
        maxConcurrency: Int,
        onProgress: (BulkScriptRecompileProgress) -> Unit,
    ): BulkScriptRecompileProgress = with(session) { recompileTaskScriptsImpl(taskId, scripts, target, maxConcurrency, onProgress) }
    override suspend fun saveTaskScript(taskId: UUID, itemId: UUID, source: String, isMono: Boolean, running: Boolean): ScriptCompileResult = with(session) { saveTaskScriptImpl(taskId, itemId, source, isMono, running) }
    override suspend fun saveAgentScript(
        itemId: UUID,
        source: String,
        target: ScriptTarget,
        scriptName: String?,
        preprocess: Boolean,
        preprocessorConfig: LslPreprocessorConfig?,
    ): ScriptCompileResult = with(session) { saveAgentScriptImpl(itemId, source, target, scriptName, preprocess, preprocessorConfig) }
    override suspend fun saveAgentScript(itemId: UUID, source: String, isMono: Boolean): ScriptCompileResult = with(session) { saveAgentScriptImpl(itemId, source, isMono) }
    override suspend fun setRegionTerrainMaterials(materialIds: List<UUID?>, transforms: List<TextureTransform>): Boolean = with(session) { setRegionTerrainMaterialsInternal(materialIds, transforms) }
    override fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean = with(session) { queueFaceMaterialModifyImpl(objectId, side, material) }
    override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = with(session) { queueFaceMaterialApplyImpl(objectId, side, assetId) }
    override suspend fun flushMaterialUpdates(): Boolean = with(session) { flushMaterialUpdatesImpl() }
    override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = with(session) { commitFacesMaterialEdit(objectId, listOf(side), material) }
    override suspend fun commitFacesMaterialEdit(objectId: UUID, sides: Collection<Int>, material: GltfMaterial): Boolean = with(session) { commitFacesMaterialEditImpl(objectId, sides, material) }
    override suspend fun commitLegacyFaceMaterials(localId: Long, faceIndices: Collection<Int>, material: app.linkpoint.core.scene.LegacyMaterial?, legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher?): Boolean = with(session) { commitLegacyFaceMaterialsImpl(localId, faceIndices, material, legacyMaterialFetcher) }
    override suspend fun commitLegacyFaceMaterialsBatch(entries: List<app.linkpoint.core.scene.LegacyMaterialPutEntry>, legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher?): Boolean = with(session) { commitLegacyFaceMaterialsBatchImpl(entries, legacyMaterialFetcher) }
}
