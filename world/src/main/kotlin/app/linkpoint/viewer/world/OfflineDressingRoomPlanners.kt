package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedFaceAlpha
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import java.util.UUID
import kotlin.math.abs

/**
 * Returns only attachment local IDs present in [scene] that are actually renderable: non-mesh
 * prim/sculpt attachments or mesh attachments whose cached [LlMesh.Decoded] asset is loaded
 * with at least one face. Used to gate BoM classic-slot hiding identically to live `drawn.keys`.
 */
fun resolveReadyOfflineAttachmentIds(
    scene: SceneStore,
    attachmentLocalIds: Collection<Long>,
    loadedMeshes: Map<UUID, LlMesh.Decoded>,
): Set<Long> {
    if (attachmentLocalIds.isEmpty()) return emptySet()
    val ready = LinkedHashSet<Long>(attachmentLocalIds.size)
    for (localId in attachmentLocalIds) {
        val obj = scene.get(localId) ?: continue
        val sculpt = obj.sculpt
        if (sculpt != null && sculpt.kind == SculptKind.MESH) {
            val decoded = loadedMeshes[sculpt.assetId]
            if (decoded == null || decoded.faces.isEmpty()) continue
        }
        val _ = ready.add(localId)
    }
    return ready
}

/**
 * Returns whether [obj] is backed by a decoded rigged mesh asset (`skin != null` and at least one
 * face with `isRigged == true`), matching `AssetFetcher.peekIsRigged` for live renderers.
 * Non-mesh prims and undecoded meshes return `false`.
 */
fun resolveOfflineAttachmentIsRigged(
    obj: SimObject,
    loadedMeshes: Map<UUID, LlMesh.Decoded>,
): Boolean {
    val sculpt = obj.sculpt ?: return false
    if (sculpt.kind != SculptKind.MESH) return false
    val decoded = loadedMeshes[sculpt.assetId] ?: return false
    return decoded.skin != null && decoded.faces.any { it.isRigged }
}

/**
 * Returns the decoded mesh face count for a `SculptKind.MESH` attachment when its cached
 * [LlMesh.Decoded] asset is loaded with at least one face, or `null` otherwise so non-mesh prims
 * and undecoded meshes fall back to `SimObject.resolvedFaceCount()`.
 */
fun resolveOfflineAttachmentFaceCount(
    obj: SimObject,
    loadedMeshes: Map<UUID, LlMesh.Decoded>,
): Int? {
    val sculpt = obj.sculpt ?: return null
    if (sculpt.kind != SculptKind.MESH) return null
    val decoded = loadedMeshes[sculpt.assetId] ?: return null
    return LlMesh.faceSlotCount(decoded.faces).takeIf { it > 0 }
}

/**
 * Pure-Kotlin classic system body face routing decision matching `WorldRenderer.refreshAvatarTextures`
 * and `WorldRenderer.instanceForWithLabel` for BoM hiding, `IMG_INVISIBLE`, and classic alpha wearables.
 */
data class OfflineClassicBodyFaceDecision(
    val skip: Boolean,
    val textureId: UUID?,
    val masked: Boolean,
    val cutoff: Float,
    val shader: WorldRenderOptimization.FilamentFaceShader = WorldRenderOptimization.FilamentFaceShader.HIDDEN,
    val useSubsurface: Boolean = false,
)

fun resolveOfflineClassicBodyFace(
    isBomHidden: Boolean,
    rawTextureId: UUID?,
    appearance: AvatarAppearanceState?,
    avatarObjectTextures: TextureEntry?,
    decodedTextures: Map<UUID, TextureData>,
    faceIndex: Int = AvatarBodyMesh.FACE_UPPER,
    allowLit: Boolean = true,
    allowOpaqueSubsurface: Boolean = false,
    allowMaskedSubsurface: Boolean = false,
): OfflineClassicBodyFaceDecision {
    if (isBomHidden) {
        return OfflineClassicBodyFaceDecision(
            skip = true,
            textureId = null,
            masked = false,
            cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
            shader = WorldRenderOptimization.FilamentFaceShader.HIDDEN,
            useSubsurface = false,
        )
    }
    val resolved = AvatarAppearanceResolver.resolveTexture(
        id = rawTextureId,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
    )
    if (resolved.isInvisible) {
        return OfflineClassicBodyFaceDecision(
            skip = true,
            textureId = null,
            masked = false,
            cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
            shader = WorldRenderOptimization.FilamentFaceShader.HIDDEN,
            useSubsurface = false,
        )
    }
    val texData = resolved.textureId?.let { decodedTextures[it] }
    if (texData?.isFullyTransparent == true) {
        return OfflineClassicBodyFaceDecision(
            skip = true,
            textureId = null,
            masked = false,
            cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
            shader = WorldRenderOptimization.FilamentFaceShader.HIDDEN,
            useSubsurface = false,
        )
    }
    val masked = texData?.hasAlpha == true
    val shader = when {
        allowLit && masked -> WorldRenderOptimization.FilamentFaceShader.MASKED_LIT
        allowLit -> WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT
        masked -> WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK
        else -> WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE
    }
    val useSubsurface = allowLit &&
        isClassicAvatarSkinFace(faceIndex) &&
        if (masked) allowMaskedSubsurface else allowOpaqueSubsurface
    return OfflineClassicBodyFaceDecision(
        skip = false,
        textureId = resolved.textureId,
        masked = masked,
        cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
        shader = shader,
        useSubsurface = useSubsurface,
    )
}

/**
 * Marks the offline dressing room scheduler dirty when the studio lighting preset changes.
 * On hardware-lit backends only Filament lights need updating; on unlit software fallbacks the
 * scene must also rebuild so unlit face materials re-bake the new lighting struct.
 */
internal fun markOfflineLightingPresetDirty(
    frameScheduler: DressingRoomFrameScheduler,
    litMaterialSupported: Boolean,
) {
    frameScheduler.markLightingDirty()
    if (!litMaterialSupported) {
        frameScheduler.markSceneDirty()
    }
}

/**
 * Pure-Kotlin attachment face resolution matching `WorldRenderer.refreshTextures` and
 * `WorldRenderer.instanceForWithLabel` for BoM base/secondary PBR channels, `AlphaResolver`,
 * and Filament shader dispatch.
 */
data class OfflineAttachmentFaceDecision(
    val baseTextureId: UUID?,
    val normalTextureId: UUID?,
    val mrTextureId: UUID?,
    val occlusionTextureId: UUID?,
    val emissiveTextureId: UUID?,
    val effectiveAlpha: Float,
    val resolvedAlpha: ResolvedFaceAlpha,
    val shader: WorldRenderOptimization.FilamentFaceShader,
    val effectivePbr: ResolvedPbr? = null,
    val emissiveMask: Boolean = false,
    val legacyNormalUv: Boolean = false,
    val useBomSkinSubsurface: Boolean = false,
) {
    val isHidden: Boolean
        get() = shader == WorldRenderOptimization.FilamentFaceShader.HIDDEN
}

/**
 * Pure-Kotlin offline legacy Blinn-Phong material lookup matching `WorldRenderer`'s
 * `FaceAppearance.materialId` resolution against the snapshot's embedded [LegacyMaterial] map.
 */
fun resolveOfflineAttachmentLegacyMaterial(
    faceApp: FaceAppearance,
    legacyMaterials: Map<UUID, LegacyMaterial>,
): LegacyMaterial? {
    val matId = faceApp.materialId
    if (matId == FaceAppearance.NULL_ID) return null
    return legacyMaterials[matId]
}

/**
 * Pure-Kotlin offline PBR material resolution matching `WorldRenderer.resolvePbrNoFetch`:
 * merges cached base [GltfMaterial] assets with per-face overrides hydrated in [scene],
 * returning a [ResolvedPbr] whenever either a cached base material or a per-face override exists.
 */
fun resolveOfflineAttachmentPbr(
    obj: SimObject,
    faceIdx: Int,
    scene: SceneStore,
    materials: Map<UUID, GltfMaterial>,
): ResolvedPbr? {
    val matId = obj.materialIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID }
    val gltf = matId?.let { materials[it] }
    val override = scene.overridesFor(obj.localId)?.get(faceIdx)
    if (gltf == null && override == null) return null
    return ResolvedPbr.resolve(gltf, override)
}

internal val DEFAULT_OFFLINE_FACE_APPEARANCE = FaceAppearance(
    textureId = FaceAppearance.NULL_ID,
    color = floatArrayOf(1f, 1f, 1f, 1f),
    repeatU = 1f,
    repeatV = 1f,
    glow = 0f,
)

/**
 * Resolved per-face appearance, PBR, and legacy Blinn-Phong material inputs for an offline
 * attachment face, looked up by original Second Life face slot (`faceIndex`).
 */
data class OfflineAttachmentFaceInputs(
    val faceApp: FaceAppearance,
    val pbr: ResolvedPbr?,
    val legacyMaterial: LegacyMaterial?,
)

/**
 * Pure-Kotlin sparse face lookup for an offline attachment object, indexing textures,
 * PBR `materialIds`/overrides, and legacy Blinn-Phong materials by original Second Life
 * [faceIndex] (e.g. `gpuFace.faceIndex`) rather than compacted render-list position.
 */
fun resolveOfflineAttachmentFaceInputs(
    obj: SimObject,
    faceIndex: Int,
    scene: SceneStore,
    materials: Map<UUID, GltfMaterial>,
    legacyMaterials: Map<UUID, LegacyMaterial>,
    defaultFaceAppearance: FaceAppearance = DEFAULT_OFFLINE_FACE_APPEARANCE,
): OfflineAttachmentFaceInputs {
    val faceApp = obj.textures?.face(faceIndex) ?: defaultFaceAppearance
    val pbr = resolveOfflineAttachmentPbr(
        obj = obj,
        faceIdx = faceIndex,
        scene = scene,
        materials = materials,
    )
    val legacyMaterial = resolveOfflineAttachmentLegacyMaterial(faceApp, legacyMaterials)
    return OfflineAttachmentFaceInputs(
        faceApp = faceApp,
        pbr = pbr,
        legacyMaterial = legacyMaterial,
    )
}

/**
 * Partitioned rigged mesh skins for an offline dressing room scene, separating avatar
 * attachment skins from per-root Animesh skins so Animesh joint overrides do not warp
 * the avatar skeleton.
 */
data class OfflineRiggedSkinPartition(
    val avatarSkins: Map<Long, List<LlMesh.MeshSkin>>,
    val animeshSkins: Map<Long, List<LlMesh.MeshSkin>>,
) {
    val isEmpty: Boolean
        get() = avatarSkins.isEmpty() && animeshSkins.isEmpty()
}

/**
 * Pure-Kotlin rigged skin partitioning matching `WorldRenderer.syncAvatarJointOverrides`:
 * routes Animesh linkset skins (including child prims whose root carries [SimObject.isAnimesh])
 * into [OfflineRiggedSkinPartition.animeshSkins] keyed by the Animesh root's localId, while
 * keeping non-Animesh rigged attachment skins under [avatarLocalId].
 */
fun partitionOfflineRiggedSkins(
    scene: SceneStore,
    avatarLocalId: Long,
    attachmentLocalIds: List<Long>,
    meshes: Map<UUID, LlMesh.Decoded>,
): OfflineRiggedSkinPartition {
    if (meshes.isEmpty() || attachmentLocalIds.isEmpty()) {
        return OfflineRiggedSkinPartition(emptyMap(), emptyMap())
    }
    val avatarCandidates = HashMap<Long, ArrayList<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>()
    val animeshCandidates = HashMap<Long, ArrayList<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>()
    for (localId in attachmentLocalIds) {
        val obj = scene.get(localId) ?: continue
        val sculpt = obj.sculpt ?: continue
        if (sculpt.kind != SculptKind.MESH) continue
        val skin = meshes[sculpt.assetId]?.skin ?: continue
        val candidate = SharedAvatarPoseCoordinator.createRiggedSkinCandidate(scene, localId, skin)
        val animeshRoot = scene.animeshRoot(obj)
        if (animeshRoot != null) {
            val _ = animeshCandidates.getOrPut(animeshRoot.localId) { ArrayList() }.add(candidate)
        } else {
            val _ = avatarCandidates.getOrPut(avatarLocalId) { ArrayList() }.add(candidate)
        }
    }
    return OfflineRiggedSkinPartition(
        avatarSkins = SharedAvatarPoseCoordinator.sortRiggedSkins(avatarCandidates),
        animeshSkins = SharedAvatarPoseCoordinator.sortRiggedSkins(animeshCandidates),
    )
}

/**
 * Pure-Kotlin skinning target and world-space placement for an attachment in the offline
 * dressing room, matching `WorldRenderer`'s live Animesh, rigged-attachment, and rigid
 * attachment routing.
 */
data class OfflineAttachmentPlacement(
    val rigOwnerLocalId: Long,
    val isRiggedAnimesh: Boolean,
    val fallbackScaleZ: Float,
    val position: Vec3,
    val rotation: Quat,
    val scale: Vec3,
)

fun resolveOfflineAttachmentPlacement(
    avatarObj: SimObject,
    obj: SimObject,
    scene: SceneStore,
    isRigged: Boolean,
    avatarFallbackScaleZ: Float,
    attachmentTransform: (
        avatar: SimObject,
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        attachRoot: SimObject,
        member: SimObject,
        scene: SceneStore,
        isRigged: Boolean,
        isAnimesh: Boolean,
    ) -> Triple<Vec3, Quat, Vec3>?,
): OfflineAttachmentPlacement {
    val animeshRoot = scene.animeshRoot(obj)
    val isRiggedAnimesh = isRigged && animeshRoot != null
    val rigOwnerLocalId = if (isRiggedAnimesh) animeshRoot.localId else avatarObj.localId
    val effectiveFallbackScaleZ = if (isRiggedAnimesh) {
        animeshRoot.scale.z.takeIf { it.isFinite() && it > 0f }
            ?: obj.scale.z.takeIf { it.isFinite() && it > 0f }
            ?: avatarFallbackScaleZ
    } else {
        avatarFallbackScaleZ
    }
    val attachRoot = scene.attachmentRoot(obj) ?: obj
    val resolved = attachmentTransform(
        avatarObj,
        Vec3.ZERO,
        Quat.IDENTITY,
        attachRoot,
        obj,
        scene,
        isRigged,
        isRiggedAnimesh,
    )
    val defaultPos = if (isRigged && !isRiggedAnimesh) Vec3.ZERO else obj.position
    val defaultRot = if (isRigged && !isRiggedAnimesh) Quat.IDENTITY else obj.rotation
    val defaultScale = if (isRigged) Vec3(1f, 1f, 1f) else Vec3(abs(obj.scale.x), abs(obj.scale.y), abs(obj.scale.z))
    return OfflineAttachmentPlacement(
        rigOwnerLocalId = rigOwnerLocalId,
        isRiggedAnimesh = isRiggedAnimesh,
        fallbackScaleZ = effectiveFallbackScaleZ,
        position = resolved?.first ?: defaultPos,
        rotation = resolved?.second ?: defaultRot,
        scale = resolved?.third ?: defaultScale,
    )
}

fun resolveOfflineAttachmentFace(
    faceApp: FaceAppearance,
    pbr: ResolvedPbr?,
    appearance: AvatarAppearanceState?,
    avatarObjectTextures: TextureEntry?,
    decodedTextures: Map<UUID, TextureData>,
    allowLit: Boolean = true,
    bakedSlotTextures: Map<Int, UUID> = emptyMap(),
    legacyMaterial: LegacyMaterial? = null,
    allowLitRefraction: Boolean = false,
    isRigged: Boolean = false,
): OfflineAttachmentFaceDecision {
    val localBomOverride: ((Int) -> UUID?)? = if (bakedSlotTextures.isEmpty()) {
        null
    } else {
        { slot -> bakedSlotTextures[slot] }
    }
    val faceTexId = if (faceApp.hasTexture) faceApp.textureId else null
    val rawBaseTextureId = effectiveBaseColorTexture(pbr, faceTexId, null)
    val resolvedBase = AvatarAppearanceResolver.resolveTexture(
        id = rawBaseTextureId,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val baseTexData = resolvedBase.textureId?.let { decodedTextures[it] }
    val effectiveAlpha = if (pbr != null) {
        (faceApp.color.getOrElse(3) { 1f } * pbr.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
    } else {
        faceApp.color.getOrElse(3) { 1f }.coerceIn(0f, 1f)
    }
    val resolvedAlpha = AlphaResolver.resolve(
        hud = false,
        isInvisibleTexture = resolvedBase.isInvisible,
        faceAlpha = effectiveAlpha,
        isBom = resolvedBase.isBom,
        textureHasAlpha = baseTexData?.hasAlpha == true,
        textureFullyTransparent = baseTexData?.isFullyTransparent == true,
        pbrAlphaMode = pbr?.alphaMode,
        pbrAlphaCutoff = pbr?.alphaCutoff ?: CLASSIC_ALPHA_MASK_CUTOFF,
        legacyAlphaMode = legacyMaterial?.diffuseAlphaMode,
        legacyAlphaCutoff = legacyMaterial?.normalizedAlphaCutoff ?: 0f,
    )
    val shader = WorldRenderOptimization.selectFilamentFaceShader(
        resolvedAlpha = resolvedAlpha,
        fullbright = faceApp.fullbright,
        glow = faceApp.glow,
        hud = false,
        allowLitBlend = true,
        allowLit = allowLit,
        isUnlit = pbr?.unlit == true,
        transmissionFactor = pbr?.transmissionFactor ?: 0f,
        allowLitRefraction = allowLitRefraction,
        thicknessFactor = pbr?.thicknessFactor ?: 0f,
    )
    val rawNormalId = resolveEffectiveNormalTextureId(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val normalId = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawNormalId,
        hasOwnerAvatar = true,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val rawMrId = resolveEffectiveMrOrSpecTextureId(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val mrId = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawMrId,
        hasOwnerAvatar = true,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val occlusionId = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = pbr?.textures?.get(TextureSlot.OCCLUSION),
        hasOwnerAvatar = true,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val emissiveId = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = pbr?.textures?.get(TextureSlot.EMISSIVE),
        hasOwnerAvatar = true,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val effectivePbr = resolveEffectiveFacePbr(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        isBom = resolvedBase.isBom,
        isGpuSkinned = isRigged,
        hud = false,
        shininess = faceApp.shininess,
    )
    val useBomSkinSubsurface = isNonPbrBomSkinFace(
        isBom = resolvedBase.isBom,
        bomSlot = resolvedBase.bomSlot,
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
        fullbright = faceApp.fullbright,
        shininess = faceApp.shininess,
    )
    val emissiveMask = resolveDiffuseAlphaEmissiveMask(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val legacyNormalUv = normalId != null && resolveLegacyNormalUv(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    return OfflineAttachmentFaceDecision(
        baseTextureId = resolvedBase.textureId,
        normalTextureId = normalId,
        mrTextureId = mrId,
        occlusionTextureId = occlusionId,
        emissiveTextureId = emissiveId,
        effectiveAlpha = effectiveAlpha,
        resolvedAlpha = resolvedAlpha,
        shader = shader,
        effectivePbr = effectivePbr,
        emissiveMask = emissiveMask,
        legacyNormalUv = legacyNormalUv,
        useBomSkinSubsurface = useBomSkinSubsurface,
    )
}

private const val CLASSIC_ALPHA_MASK_CUTOFF = 0.5f

private val DRESSING_ROOM_AVATAR_SKIN_SSS_MATERIAL_NAMES = listOf(
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
)

/**
 * Returns the ordered list of optional avatar skin subsurface materials (`avatar_skin_sss`,
 * `avatar_skin_sss_mask`) that are enabled for [deviceTier], supported when [allowLit] is
 * `true`, and not yet in [loadedMaterialNames].
 */
internal fun selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
    deviceTier: DeviceTier,
    allowLit: Boolean = true,
    loadedMaterialNames: Set<String> = emptySet(),
): List<String> {
    if (!allowLit) return emptyList()
    val policy = RenderTierPolicy.forTier(deviceTier)
    if (!policy.allowAvatarSkinSubsurface) return emptyList()
    return DRESSING_ROOM_AVATAR_SKIN_SSS_MATERIAL_NAMES.filter { name ->
        name !in loadedMaterialNames && policy.isMaterialEnabled(name)
    }
}
