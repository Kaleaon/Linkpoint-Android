package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PlanarUvCacheKey
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SplitAvatarBodyOwnership
import com.google.android.filament.Box
import com.google.android.filament.MaterialInstance
import com.google.android.filament.MorphTargetBuffer
import com.google.android.filament.Scene
import com.google.android.filament.SkinningBuffer
import com.google.android.filament.Texture
import java.util.UUID

internal class Drawn(
    val entity: Int,
    val signature: Int,
    val faces: List<GpuFace>,
    val apps: List<FaceAppearance?>,
    val owner: Scene,
    val ownsFaces: Boolean = false,
    val ownedFaces: BooleanArray? = null,
    val isRiggedAttachment: Boolean = false,
    val isAnimesh: Boolean = false,
    val animeshRootLocalId: Long? = null,
    val ownerAvatarLocalId: Long? = null,
    val riggedSkin: LlMesh.MeshSkin? = null,
    val jointBounds: MeshSkinner.JointBounds? = null,
    val cpuSkinningFaces: List<MeshFace>? = null,
    val baseFlexMesh: List<MeshFace>? = null,
    val isGpuSkinned: Boolean = false,
    val boneCount: Int = 0,
    var skinningBuffer: SkinningBuffer? = null,
    var skinningBufferOffset: Int = 0,
    var skinningSlice: AvatarSkinningAtlas.SliceHandle<SkinningBuffer>? = null,
    val morphTargetBuffer: MorphTargetBuffer? = null,
    val activeJointIndices: IntArray? = null,
    var appliedCastShadows: Boolean = true,
    var appliedTransparentShadows: Boolean = false,
    val isSelfAvatar: Boolean = false,
    val isBodyAttachment: Boolean = false,
    val isSelfAttachment: Boolean = false,
    val attachmentPointName: String? = null,
    val meshAssetId: String? = null,
    val meshLod: String? = null,
    val geometryKind: String = "Prim",
    var localHalfExtents: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    var cullingLocalHalfExtents: Vec3 = localHalfExtents,
    val isolatedMaterialKey: Long = 0L,
    var mirrorLocalId: Long = 0L,
) {
    var tx = FloatArray(16)
    var worldCenterPos: Vec3 = Vec3.ZERO
    var worldCenterRot: Quat = Quat.IDENTITY
    var appliedScale: Vec3 = Vec3(1f, 1f, 1f)
    var worldHalfExtents: Vec3 = localHalfExtents
    var cullingWorldHalfExtents: Vec3 = cullingLocalHalfExtents
    var posedCullRadius: Float = 0f
    var appliedPoseRevision: Long = -1L
    var lastBoundsPoseRevision: Long = -1L
    var appliedVertexMorphRevision: Long = 0L
    var appliedVertexMorphs: ClassicVertexMorphWeights = ClassicVertexMorphWeights.NEUTRAL
    var appliedAttachmentTransformSignature: Long = SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
    var appliedJellyDoll: Boolean = false
    val applied = arrayOfNulls<UUID>(faces.size)
    val appliedMediaUvTransform = arrayOfNulls<TextureTransform>(faces.size)
    val appliedHidden = BooleanArray(faces.size)
    val appliedHighlightTransparent = BooleanArray(faces.size)
    val appliedIsBom = BooleanArray(faces.size)

    /** Resolved-PBR fingerprint per face (design §6, step 4): refreshTextures
     * re-applies the instance when this moves, so a material asset that arrives
     * after the face was built still lands its factors/texture/transform.
     * MIN_VALUE is the never-applied sentinel — a real fingerprint can be any
     * Int, but the first refresh always applies anyway (buildDrawn's instance
     * already carries the same resolve), so a collision costs nothing. */
    val pbrFp = IntArray(faces.size) { Int.MIN_VALUE }

    /** The effective texture id per face for the other three PBR channels
     * (design §6, step 5), tracked separately from [applied] (base colour):
     * a channel whose texture is still downloading must not block the face's
     * other channels, and its id stays unrecorded until its texture binds, so
     * the next sync re-applies the face with it. A null entry means the slot
     * has no texture (or it has not bound yet). */
    val appliedNormal = arrayOfNulls<UUID>(faces.size)
    val appliedLuminanceBump = arrayOfNulls<UUID>(faces.size)
    val appliedLuminanceBumpUsage = arrayOfNulls<TextureUsage>(faces.size)
    val appliedMr = arrayOfNulls<UUID>(faces.size)
    val appliedOcclusion = arrayOfNulls<UUID>(faces.size)
    val appliedEmissive = arrayOfNulls<UUID>(faces.size)
    val appliedSpecular = arrayOfNulls<UUID>(faces.size)
    val appliedSpecularColor = arrayOfNulls<UUID>(faces.size)
    val appliedSpecularChannelMask = FloatArray(faces.size)
    val appliedSpecularPacked = BooleanArray(faces.size)
    val appliedClearcoat = arrayOfNulls<UUID>(faces.size)
    val appliedClearcoatRoughness = arrayOfNulls<UUID>(faces.size)
    val appliedClearcoatChannelMask = FloatArray(faces.size)
    val appliedClearcoatPacked = BooleanArray(faces.size)
    val appliedClearcoatNormal = arrayOfNulls<UUID>(faces.size)
    val appliedSheen = arrayOfNulls<UUID>(faces.size)
    val appliedSheenRoughness = arrayOfNulls<UUID>(faces.size)
    val appliedSheenChannelMask = FloatArray(faces.size)
    val appliedSheenPacked = BooleanArray(faces.size)
    val appliedAnisotropy = arrayOfNulls<UUID>(faces.size)
    val appliedIridescence = arrayOfNulls<UUID>(faces.size)
    val appliedIridescenceThickness = arrayOfNulls<UUID>(faces.size)
    val appliedIridescenceChannelMask = FloatArray(faces.size)
    val appliedClearcoatIridescencePacked = BooleanArray(faces.size)
    val appliedDiffuseTransmission = arrayOfNulls<UUID>(faces.size)
    val appliedDiffuseTransmissionColor = arrayOfNulls<UUID>(faces.size)
    val appliedDiffuseTransmissionChannelMask = FloatArray(faces.size)
    val appliedDiffuseTransmissionPacked = BooleanArray(faces.size)
    val appliedExtPbrReady = BooleanArray(faces.size)
    val appliedTransmission = arrayOfNulls<UUID>(faces.size)
    val appliedThickness = arrayOfNulls<UUID>(faces.size)
    val appliedTransmissionThicknessChannelMask = FloatArray(faces.size)
    val appliedTransmissionThicknessPacked = BooleanArray(faces.size)
    val appliedOrmPacked = BooleanArray(faces.size)

    inline fun forEachAppliedTextureId(action: (UUID) -> Unit) {
        for (id in applied) if (id != null) action(id)
        for (id in appliedNormal) if (id != null) action(id)
        for (id in appliedLuminanceBump) if (id != null) action(id)
        for (id in appliedMr) if (id != null) action(id)
        for (id in appliedOcclusion) if (id != null) action(id)
        for (id in appliedEmissive) if (id != null) action(id)
        for (id in appliedSpecular) if (id != null) action(id)
        for (id in appliedSpecularColor) if (id != null) action(id)
        for (id in appliedClearcoat) if (id != null) action(id)
        for (id in appliedClearcoatRoughness) if (id != null) action(id)
        for (id in appliedClearcoatNormal) if (id != null) action(id)
        for (id in appliedSheen) if (id != null) action(id)
        for (id in appliedSheenRoughness) if (id != null) action(id)
        for (id in appliedAnisotropy) if (id != null) action(id)
        for (id in appliedIridescence) if (id != null) action(id)
        for (id in appliedIridescenceThickness) if (id != null) action(id)
        for (id in appliedDiffuseTransmission) if (id != null) action(id)
        for (id in appliedDiffuseTransmissionColor) if (id != null) action(id)
        for (id in appliedTransmission) if (id != null) action(id)
        for (id in appliedThickness) if (id != null) action(id)
    }

    /** Pending replacement texture UUIDs per face requested while the previous texture stays bound. */
    val desiredBase = arrayOfNulls<UUID>(faces.size)
    val desiredNormal = arrayOfNulls<UUID>(faces.size)
    val desiredMr = arrayOfNulls<UUID>(faces.size)
    val desiredOcclusion = arrayOfNulls<UUID>(faces.size)
    val desiredEmissive = arrayOfNulls<UUID>(faces.size)
    val desiredSpecular = arrayOfNulls<UUID>(faces.size)

    /** Lazily allocated set of pending extended, refractive, and specular-color PBR texture UUIDs awaiting GPU upload. */
    var pendingExtendedTextures: MutableSet<UUID>? = null

    /** True when face `i` currently binds a predictive low-res preview mipmap awaiting full-res promotion. */
    val appliedPreview = BooleanArray(faces.size)

    /** True when any secondary PBR texture on face `i` is currently a predictive preview mipmap. */
    val appliedPbrPreview = BooleanArray(faces.size)

    fun ownsFace(index: Int): Boolean = SplitAvatarBodyOwnership.ownsFace(index, ownsFaces, ownedFaces)

    val hasOwnedFaces: Boolean =
        SplitAvatarBodyOwnership.hasOwnedFaces(faces.size, ownsFaces, ownedFaces)

    val ownedGeometryBytes: Long =
        SplitAvatarBodyOwnership.computeOwnedGeometryBytes(
            faces = faces,
            ownsFaces = ownsFaces,
            ownedFaces = ownedFaces,
            estimatedBytesOf = { it.estimatedGpuBytes() },
        )
    val appliedShaderPath = Array(faces.size) { "uninitialized" }
    val appliedPbrAlpha = arrayOfNulls<String>(faces.size)
    val appliedInvisibleTex = BooleanArray(faces.size)
    val appliedFaceAlpha = FloatArray(faces.size) { 1f }

    /** Lit-blend policy state active when face material instances were last applied. */
    val appliedLitBlendAllowed = BooleanArray(faces.size) { true }

    /** Two-pass double-sided blend policy state active when face material instances were last applied. */
    val appliedTwoPassBlendAllowed = BooleanArray(faces.size) { true }

    /** Secondary material map policy state active when face material instances were last applied. */
    val appliedAllowSecondaryMaps = BooleanArray(faces.size)

    /** [Materials.coreLitMaterialGeneration] active when face material instances were last applied. */
    val appliedCoreLitGeneration = IntArray(faces.size) { Int.MIN_VALUE }

    /** Active local box reflection probe bucket (`0L` = none) last applied to this object. */
    var appliedLocalProbeId: Long = 0L

    /** True while hidden by CameraInsideAlphaPolicy (issue #51). */
    var hiddenByCameraInsideAlpha = false

    /** True while hidden by CPU software Hi-Z occlusion culling (preserving GPU buffers). */
    var hiddenByOcclusion = false

    /** Number of consecutive syncs this entity's GPU buffers have been retained while occluded. */
    var occludedFramesRetained = 0

    /** True when removed from the active Filament Scene for any visibility reason. */
    val isHiddenInScene: Boolean
        get() = hiddenByCameraInsideAlpha || hiddenByOcclusion

    /** Companion blended entity for mixed-face world objects (`0` when unsplit). */
    var blendEntity: Int = 0

    /** Companion classic avatar head/eyes entity (`0` when unsplit). */
    var headEntity: Int = 0

    /** Face indices currently attached to [entity]. */
    var primaryFaceIndices: IntArray = IntArray(faces.size) { it }

    /** Face indices currently attached to [blendEntity] (empty when unsplit). */
    var blendFaceIndices: IntArray = IntArray(0)

    /** Face indices currently attached to [headEntity] (empty when unsplit). */
    var headFaceIndices: IntArray = IntArray(0)

    /** True when this renderable is hidden from main/refraction/shadow views on [app.linkpoint.core.scene.WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER]. */
    var mouselookSelfHidden: Boolean = false

    /** True when [headEntity] is hidden from main/refraction/shadow views on [app.linkpoint.core.scene.WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER]. */
    var classicHeadMouselookHidden: Boolean = false

    /** Most recently resolved Filament [MaterialInstance] per face index. */
    val faceMaterials: Array<MaterialInstance?> = arrayOfNulls(faces.size)

    /** Cached local-space AABB applied to both [entity] and [blendEntity] on rebuilds. */
    var localBoundingBox: Box = Box(0f, 0f, 0f, localHalfExtents.x, localHalfExtents.y, localHalfExtents.z)

    /** Packed local-space sort centers (`x, y, z` per face from [GpuFace.bounds]) for dynamic blendOrder sorting. */
    val faceLocalSortCenters: FloatArray = FloatArray(faces.size * 3)

    /** Monotonic counter incremented whenever [tx] changes so dynamic blendOrder can detect object motion in O(1). */
    var transformRevision: Int = 0

    /** Entity (`[entity]` or `[blendEntity]`) currently requiring dynamic per-face `blendOrder` sorting (`0` = none). */
    var blendOrderEntity: Int = 0

    /** Face indices attached to [blendOrderEntity] (points at [primaryFaceIndices] or [blendFaceIndices], or empty). */
    var blendOrderFaceIndices: IntArray = IntArray(0)

    /** Lazily allocated per-primitive `blendOrder` ranks last applied to [blendOrderEntity] (`null` unless multi-face blended). */
    var appliedBlendOrders: IntArray? = null

    /** Lazily allocated camera/transform dirty-check state for dynamic `blendOrder` sorting (`null` unless multi-face blended). */
    var blendOrderState: DynamicBlendOrder.ObjectSortState? = null

    /** O(1) swap-remove index inside `WorldRenderer.multiFaceBlendDrawn` (`-1` when not tracked). */
    var blendOrderTrackIndex: Int = -1

    /**
     * Lazily allocated per-face cache of the last UV transform
     * `[repeatU, repeatV, offsetU, offsetV, rotation]` uploaded to Filament
     * (`faces.size * TextureAnimParams.UV_SCRATCH_SIZE`, initialized to `Float.NaN`).
     * Stays `null` for non-animated prims so they incur zero extra memory overhead.
     */
    var appliedTexAnimUv: FloatArray? = null

    fun ensureAppliedTexAnimUv(): FloatArray {
        appliedTexAnimUv?.let { return it }
        return FilamentTextureAnimStepper.createAppliedUvCache(faces.size).also {
            appliedTexAnimUv = it
        }
    }

    fun invalidateTexAnimUv(faceIndex: Int) {
        FilamentTextureAnimStepper.invalidateFace(appliedTexAnimUv, faceIndex)
    }

    /** True after [refreshTextures] has completed for this object as a static singleton fallback. */
    var staticSingletonSynced: Boolean = false

    /** Value of `renderDebugFilter.highlightTransparent` active on the last static singleton refresh. */
    var lastSingletonHighlightTransparent: Boolean = false
}

internal data class PrimCacheKey(
    val params: PrimParams,
    val mirrorMask: Int,
    val detail: Int = 24,
    val planarKey: PlanarUvCacheKey? = null,
)
internal data class MeshCacheKey(
    val assetId: UUID,
    val lod: String,
    val mirrorMask: Int,
    val planarKey: PlanarUvCacheKey? = null,
)

internal data class FilamentTransmissionThicknessBinding(
    val texture: Texture,
    val isPreviewMip: Boolean,
)

internal data class FilamentSpecularBinding(
    val texture: Texture,
    val requiresShaderSrgbDecode: Boolean,
    val isPreviewMip: Boolean,
)

internal class AvatarSilhouetteOverlay(
    val entity: Int,
    val materialInstance: MaterialInstance,
    val ownsMaterialInstance: Boolean,
    val isGpuSkinned: Boolean,
    val boneCount: Int,
    val appliedHiddenMask: BooleanArray,
    val morphTargetBuffer: MorphTargetBuffer?,
    var appliedPoseRevision: Long = Long.MIN_VALUE,
    var appliedVertexMorphRevision: Long = Long.MIN_VALUE,
)

internal class FilamentParticleBatchSlot(
    val textureId: UUID,
    val blendMode: Int,
    val batch: ParticleBatch,
    val materialInstance: MaterialInstance,
    var textureApplied: Boolean = false,
    var boundTexture: Texture? = null,
    var depthBound: Boolean = false,
    var boundDepthTexture: Texture? = null,
)
