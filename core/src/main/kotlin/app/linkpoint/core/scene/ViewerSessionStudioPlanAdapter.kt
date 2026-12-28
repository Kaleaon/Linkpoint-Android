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
import app.linkpoint.core.model.UploadedAssetResult
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Direct adapter from a live [ViewerSession] to [StudioPlanRezSession]. */
class ViewerSessionStudioPlanAdapter(
    private val session: ViewerSession,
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
