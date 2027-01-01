package app.linkpoint.core.scene

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.rezFoliage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Minimal session contract required by [StudioPlanRezCoordinator], backed directly by
 * [ViewerSession]'s existing public live-build, PBR material, and upload APIs via
 * [ViewerSessionStudioPlanAdapter].
 */
interface StudioPlanRezSession : PrimRezSession {
    val parcel: StateFlow<ParcelInfo?>
    val region: StateFlow<RegionInfo?>
    val regionSizeX: Float
        get() = region.value?.regionSizeX ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    val regionSizeY: Float
        get() = region.value?.regionSizeY ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    val agentPosition: StateFlow<Vec3?>
    val activeGroupId: StateFlow<UUID?>
    val groups: StateFlow<List<GroupInfo>>
    val rlvaAllowsRez: Boolean
    val rlvaAllowsEdit: Boolean
        get() = true
    val localTextures: LocalTextureRegistry
    val localMeshes: LocalMeshRegistry?
        get() = null
    val taskInventories: StateFlow<Map<UUID, List<TaskInventoryItem>>>
        get() = EMPTY_TASK_INVENTORIES
    val capabilities: StateFlow<Map<String, String>>
        get() = DEFAULT_STUDIO_CAPABILITIES
    val hasModifyMaterialParamsCapability: Boolean
        get() = !capabilities.value[CAP_MODIFY_MATERIAL_PARAMS].isNullOrBlank()
    val hasRenderMaterialsCapability: Boolean
        get() = !capabilities.value[CAP_RENDER_MATERIALS].isNullOrBlank()
    val hasObjectMediaCapability: Boolean
        get() = !capabilities.value[CAP_OBJECT_MEDIA].isNullOrBlank()

    suspend fun requestTextureUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
    ): AssetUploadQuote

    suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult

    suspend fun requestMaterialUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
    ): AssetUploadQuote

    suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult

    suspend fun fetchBasePbrMaterial(assetId: UUID): GltfMaterial? = null
    fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean
    fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean = true
    suspend fun flushMaterialUpdates(): Boolean
    suspend fun commitFacesMaterialEdit(objectId: UUID, sides: Collection<Int>, material: GltfMaterial): Boolean = true
    suspend fun commitLegacyFaceMaterials(
        localId: Long,
        faceIndices: Collection<Int>,
        material: LegacyMaterial?,
        legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    ): Boolean = true
    suspend fun commitLegacyFaceMaterialsBatch(
        entries: List<LegacyMaterialPutEntry>,
        legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    ): Boolean {
        val grouped = LinkedHashMap<Pair<Long, LegacyMaterial?>, MutableList<Int>>()
        for (entry in entries) {
            grouped.getOrPut(entry.localId to entry.material) { ArrayList() } += entry.face
        }
        var allOk = true
        for ((key, faces) in grouped) {
            if (!commitLegacyFaceMaterials(key.first, faces, key.second, legacyMaterialFetcher)) {
                allOk = false
            }
        }
        return allOk
    }
    suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>> = Result.success(emptyList())
    suspend fun updateObjectMedia(
        localId: Long,
        faceEntries: Map<Int, MediaEntry?>,
    ): Result<List<MediaEntry?>> {
        var lastResult: Result<List<MediaEntry?>> = Result.success(emptyList())
        val facesToClear = ArrayList<Int>()
        for ((faceIdx, entry) in faceEntries.entries.sortedBy { it.key }) {
            if (entry != null) {
                lastResult = updateObjectMedia(localId, listOf(faceIdx), entry)
                if (lastResult.isFailure) return lastResult
            } else {
                facesToClear += faceIdx
            }
        }
        if (facesToClear.isNotEmpty()) {
            lastResult = updateObjectMedia(localId, facesToClear, null)
        }
        return lastResult
    }

    fun updateObjectShape(localId: Long, params: PrimParams)
    fun editObjectTransform(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null)
    fun renameObject(localId: Long, name: String, description: String)
    fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    )
    fun updateObjectLight(localId: Long, params: LightParams?)
    fun updateObjectLightImage(localId: Long, params: LightImageParams?)
    fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) {}
    fun updateObjectFlexible(localId: Long, params: FlexibleParams?)
    fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry)
    fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData)
    fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?)
    fun updateObjectAnimesh(localId: Long, enabled: Boolean)
    fun updateObjectClickAction(localId: Long, clickAction: Int)
    fun updateObjectMaterial(localId: Long, material: Int) {}
    fun linkObjects(localIds: List<Long>)
    fun delinkObjects(localIds: List<Long>)
    fun deleteObject(localId: Long)

    companion object {
        const val CAP_MODIFY_MATERIAL_PARAMS: String = "ModifyMaterialParams"
        const val CAP_RENDER_MATERIALS: String = "RenderMaterials"
        const val CAP_OBJECT_MEDIA: String = "ObjectMedia"

        private val EMPTY_TASK_INVENTORIES: StateFlow<Map<UUID, List<TaskInventoryItem>>> =
            MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap()).asStateFlow()

        private val DEFAULT_STUDIO_CAPABILITIES: StateFlow<Map<String, String>> = MutableStateFlow(
            mapOf(
                CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
                CAP_RENDER_MATERIALS to "https://cap.invalid/RenderMaterials",
                CAP_OBJECT_MEDIA to "https://cap.invalid/ObjectMedia",
            ),
        ).asStateFlow()
    }
}

/** Direct adapter from a live [ViewerSession] to [StudioPlanRezSession]. */
class ViewerSessionStudioPlanAdapter(
    private val session: ViewerSession,
    private val materialFetcher: MaterialFetcher? = null,
) : StudioPlanRezSession {
    override val state: StateFlow<ConnectionState> get() = session.state
    override val parcel: StateFlow<ParcelInfo?> get() = session.parcel
    override val region: StateFlow<RegionInfo?> get() = session.region
    override val regionSizeX: Float
        get() = session.region.value?.regionSizeX ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    override val regionSizeY: Float
        get() = session.region.value?.regionSizeY ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    override val agentPosition: StateFlow<Vec3?> get() = session.agentPosition
    override val selfId: UUID? get() = session.selfId
    override val activeGroupId: StateFlow<UUID?> get() = session.activeGroupId
    override val groups: StateFlow<List<GroupInfo>> get() = session.groups
    override val rlvaAllowsRez: Boolean get() = session.rlva.canRez()
    override val rlvaAllowsEdit: Boolean get() = session.rlva.canEdit()
    override val localTextures: LocalTextureRegistry get() = session.localTextures
    override val localMeshes: LocalMeshRegistry get() = session.localMeshes
    override val taskInventories: StateFlow<Map<UUID, List<TaskInventoryItem>>> get() = session.taskInventories
    override val capabilities: StateFlow<Map<String, String>> get() = session.capabilities
    override val scene: SceneStore get() = session.scene
    override val objectProperties: StateFlow<Map<UUID, ObjectPropertiesInfo>> get() = session.objectProperties

    override suspend fun requestTextureUploadQuote(
        name: String,
        description: String,
    ): AssetUploadQuote = session.requestTextureUploadQuote(name = name, description = description)

    override suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadTexture(
        name = name,
        imageBytes = imageBytes,
        description = description,
        quote = quote,
    )

    override suspend fun requestMaterialUploadQuote(
        name: String,
        description: String,
    ): AssetUploadQuote = session.requestMaterialUploadQuote(name = name, description = description)

    override suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadMaterialAsset(
        name = name,
        gltfMaterialBytes = gltfMaterialBytes,
        description = description,
        quote = quote,
    )

    override suspend fun fetchBasePbrMaterial(assetId: UUID): GltfMaterial? {
        currentCoroutineContext().ensureActive()
        val fetcher = materialFetcher ?: return null
        fetcher.peek(assetId)?.let { return it }
        val deferred = fetcher.request(assetId) ?: return null
        return try {
            deferred.await().getOrNull()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = session.queueFaceMaterialApply(objectId, side, assetId)

    override fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean = session.queueFaceMaterialModify(objectId, side, material)

    override suspend fun flushMaterialUpdates(): Boolean = session.flushMaterialUpdates()

    override suspend fun commitFacesMaterialEdit(
        objectId: UUID,
        sides: Collection<Int>,
        material: GltfMaterial,
    ): Boolean = session.commitFacesMaterialEdit(objectId, sides, material)

    override suspend fun commitLegacyFaceMaterials(
        localId: Long,
        faceIndices: Collection<Int>,
        material: LegacyMaterial?,
        legacyMaterialFetcher: LegacyMaterialFetcher?,
    ): Boolean = session.commitLegacyFaceMaterials(localId, faceIndices, material, legacyMaterialFetcher)

    override suspend fun commitLegacyFaceMaterialsBatch(
        entries: List<LegacyMaterialPutEntry>,
        legacyMaterialFetcher: LegacyMaterialFetcher?,
    ): Boolean = session.commitLegacyFaceMaterialsBatch(entries, legacyMaterialFetcher)

    override suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>> = session.updateObjectMedia(localId, faceIndices, entry)

    override suspend fun updateObjectMedia(
        localId: Long,
        faceEntries: Map<Int, MediaEntry?>,
    ): Result<List<MediaEntry?>> = session.updateObjectMedia(localId, faceEntries)

    override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? = session.rezPrim(preset, addFlags)

    override fun rezFoliage(pcode: Int, speciesId: Int?, addFlags: Long): Vec3? = session.rezFoliage(pcode = pcode, speciesId = speciesId, addFlags = addFlags)

    override fun inspectObject(localId: Long) = session.inspectObject(localId)

    override fun deselectObject(localId: Long) = session.deselectObject(localId)

    override fun updateObjectShape(localId: Long, params: PrimParams) = session.updateObjectShape(localId, params)

    override fun editObjectTransform(
        localId: Long,
        position: Vec3?,
        rotationXyz: Vec3?,
        scale: Vec3?,
    ) = session.editObjectTransform(localId, position, rotationXyz, scale)

    override fun renameObject(localId: Long, name: String, description: String) = session.renameObject(localId, name, description)

    override fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    ) = session.updateObjectFlags(localId, usePhysics, isTemporary, isPhantom, castShadows)

    override fun updateObjectLight(localId: Long, params: LightParams?) = session.updateObjectLight(localId, params)

    override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = session.updateObjectLightImage(localId, params)

    override fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) = session.updateObjectSculpt(localId, sculpt)

    override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = session.updateObjectFlexible(localId, params)

    override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = session.updateObjectTextureEntry(localId, textureEntry)

    override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = session.updateObjectPhysics(localId, physics)

    override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) = session.updateObjectReflectionProbe(localId, params)

    override fun updateObjectAnimesh(localId: Long, enabled: Boolean) = session.updateObjectAnimesh(localId, enabled)

    override fun updateObjectClickAction(localId: Long, clickAction: Int) = session.updateObjectClickAction(localId, clickAction)

    override fun updateObjectMaterial(localId: Long, material: Int) = session.updateObjectMaterial(localId, material)

    override fun linkObjects(localIds: List<Long>) = session.linkObjects(localIds)

    override fun delinkObjects(localIds: List<Long>) = session.delinkObjects(localIds)

    override fun deleteObject(localId: Long) {
        val _ = session.deleteObject(localId)
    }
}
