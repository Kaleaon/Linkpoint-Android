package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshOccluderProxyBox
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.ResolvedAvatarTexture
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SoftwareOcclusionPolicy
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import com.google.android.filament.MaterialInstance
import com.google.android.filament.MorphTargetBuffer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import java.util.UUID

internal class WorldRendererSceneSyncDelegate(
    internal val host: WorldRenderer,
) {
    internal val occlusionViewProj = FloatArray(16)
    internal var occlusionViewProjValid = false
    internal val occlusionPbrAlphaResolver: (SimObject, Int) -> AlphaMode? = { o, faceIndex ->
        resolvePbrAlphaModeNoFetch(o, faceIndex)
    }
    internal val occlusionTextureHasAlphaResolver: (UUID) -> Boolean? = { id -> host.gpuTextures.peekTextureHasAlpha(id) }
    internal val occlusionMeshProxyBoxResolver: (UUID) -> MeshOccluderProxyBox? = { id -> host.meshes.peekOccluderProxyBox(id) }
    internal val meshRequestTracker = WorldMeshRequestTracker()
    internal val blendOrderScratch = DynamicBlendOrder.ScratchBuffers()

    companion object {
        internal fun buildOcclusionConfig(
            deviceTier: app.linkpoint.core.DeviceTier,
            filter: RenderDebugFilter,
            viewProjValid: Boolean,
            viewProj: FloatArray,
            pbrAlphaModeForFace: (SimObject, Int) -> AlphaMode?,
            textureHasAlpha: (UUID) -> Boolean?,
            meshOccluderProxyBox: (UUID) -> MeshOccluderProxyBox?,
            heightmapSnapshot: HeightmapSnapshot?,
            thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
            batterySaverEnabled: Boolean = false,
            budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        ): OcclusionCullingConfig? {
            if (!SoftwareOcclusionPolicy.isEnabled(
                    deviceTier = deviceTier,
                    filter = filter,
                    thermalTier = thermalTier,
                    batterySaverEnabled = batterySaverEnabled,
                    budgetTier = budgetTier,
                )
            ) {
                return null
            }
            if (!viewProjValid) return null
            return OcclusionCullingConfig(
                enabled = true,
                viewProj = viewProj,
                pbrAlphaModeForFace = pbrAlphaModeForFace,
                textureHasAlpha = textureHasAlpha,
                meshOccluderProxyBox = meshOccluderProxyBox,
                heightmapSnapshot = if (filter.showTerrain) heightmapSnapshot else null,
            )
        }
    }

    fun update(
        dt: Float,
        now: Long,
        activeWidth: Int = host.viewportWidth,
        activeHeight: Int = host.viewportHeight,
        activeAspect: Double = host.aspect,
    ) = updateImpl(
        dt = dt,
        now = now,
        activeWidth = activeWidth,
        activeHeight = activeHeight,
        activeAspect = activeAspect,
    )

    fun syncObjects(
        now: Long,
        dt: Float = 0f,
        preUploadedTextures: Set<UUID> = emptySet(),
        activeWidth: Int = host.viewportWidth,
        activeHeight: Int = host.viewportHeight,
        activeAspect: Double = host.aspect,
        effectiveStereoActive: Boolean = host.activeFrameEffectiveStereoActive,
    ) = syncObjectsImpl(
        now = now,
        dt = dt,
        preUploadedTextures = preUploadedTextures,
        activeWidth = activeWidth,
        activeHeight = activeHeight,
        activeAspect = activeAspect,
        effectiveStereoActive = effectiveStereoActive,
    )

    fun syncWaterPrims(
        nowMs: Long,
        activeHeight: Int = host.viewportHeight,
    ) = syncWaterPrimsImpl(nowMs, activeHeight)

    fun signature(
        o: SimObject,
        meshLod: String? = null,
        ownerKey: Long = 0L,
        attachmentPoint: Int = 0,
        animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
        isJellyDolled: Boolean = false,
        sceneStore: SceneStore = host.session.scene,
    ): Int = signatureImpl(o, meshLod, ownerKey, attachmentPoint, animeshRootLocalId, isJellyDolled, sceneStore)

    fun clearReadyFlexGeometry() = clearReadyFlexGeometryImpl()

    fun uploadCachedMeshFaces(
        assetId: UUID,
        lod: String,
        mask: Int,
        scale: Vec3,
        textures: TextureEntry?,
        rawFaces: List<MeshFace>,
        distanceSq: Float = 0f,
        localId: Long = 0L,
    ): List<GpuFace>? = uploadCachedMeshFacesImpl(assetId, lod, mask, scale, textures, rawFaces, distanceSq, localId)

    fun facesForInternal(
        o: SimObject,
        distance: Float,
        lodOverride: String?,
        enqueueOnMiss: Boolean,
    ): List<GpuFace>? = facesForInternalImpl(o, distance, lodOverride, enqueueOnMiss)

    fun faceApp(o: SimObject, f: GpuFace): FaceAppearance? = faceAppImpl(o, f)

    fun avatarFallbackAppearance(faceIndex: Int): FaceAppearance = avatarFallbackAppearanceImpl(faceIndex)

    fun isLitBlendAllowed(): Boolean = isLitBlendAllowedImpl()

    fun isLitRefractionAllowed(): Boolean = isLitRefractionAllowedImpl()

    fun isAvatarSkinSubsurfaceAllowed(masked: Boolean = false): Boolean = isAvatarSkinSubsurfaceAllowedImpl(masked)

    fun isTwoPassBlendAllowed(litBlendAllowed: Boolean = host.isLitBlendAllowed()): Boolean = isTwoPassBlendAllowedImpl(litBlendAllowed)

    fun materialInstanceForFace(d: Drawn, faceIndex: Int): MaterialInstance? = materialInstanceForFaceImpl(d, faceIndex)

    fun applyFaceMaterialInPlace(d: Drawn, faceIndex: Int, mi: MaterialInstance) = applyFaceMaterialInPlaceImpl(d, faceIndex, mi)

    fun syncDrawnSplitRenderables(d: Drawn, o: SimObject, hud: Boolean) = syncDrawnSplitRenderablesImpl(d, o, hud)

    fun syncDrawnMouselookLayers(
        d: Drawn,
        o: SimObject,
        mouselookSelfHidden: Boolean,
        classicHeadMouselookHidden: Boolean,
    ) = syncDrawnMouselookLayersImpl(d, o, mouselookSelfHidden, classicHeadMouselookHidden)

    fun hiddenFaceMaterial(pbr: ResolvedPbr? = null): MaterialInstance = hiddenFaceMaterialImpl(pbr)

    internal fun fetchExtendedPbrTextures(
        plan: ExtendedPbrPlan,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): ResolvedExtendedPbrTextures = fetchExtendedPbrTexturesImpl(plan, prioritize, prioTier, distMeters, targetDim)

    internal fun peekResidentExtendedPbrTextures(
        plan: ExtendedPbrPlan,
        targetDim: Int,
    ): ResolvedExtendedPbrTextures = peekResidentExtendedPbrTexturesImpl(plan, targetDim)

    fun instanceForWithLabel(
        o: SimObject,
        f: GpuFace,
        tex: GpuTexture?,
        pbr: ResolvedPbr? = null,
        normalTex: GpuTexture? = null,
        mrTex: GpuTexture? = null,
        emissiveTex: GpuTexture? = null,
        hud: Boolean = false,
        isBom: Boolean = false,
        legacyMaterial: LegacyMaterial? = null,
        occlusionTex: GpuTexture? = null,
        mrKhrOverride: TextureTransform? = null,
        occlusionKhrOverride: TextureTransform? = null,
        specularTex: GpuTexture? = null,
        specularTextureOverride: Texture? = null,
        specularRequiresSrgbOverride: Boolean? = null,
        specularKhrOverride: TextureTransform? = null,
        specularChannelMask: Float? = null,
        extendedPbrTextures: ResolvedExtendedPbrTextures? = null,
        transmissionThicknessTextureOverride: Texture? = null,
        transmissionKhrOverride: TextureTransform? = null,
        thicknessKhrOverride: TextureTransform? = null,
        transmissionThicknessChannelMask: Float = TransmissionThicknessChannelMask.NONE,
        fallbackLuminanceBumpTex: GpuTexture? = null,
        priorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
        distanceSq: Float = 0f,
        allowSecondaryMaps: Boolean = true,
        resolvedBase: ResolvedAvatarTexture? = null,
        canonicalUntinted: Boolean = false,
        allowExtendedPbrPasses: Boolean = host.resolveExtendedPbrPassesAllowed(o, hud),
    ): Pair<MaterialInstance, String> = instanceForWithLabelImpl(
        o,
        f,
        tex,
        pbr,
        normalTex,
        mrTex,
        emissiveTex,
        hud,
        isBom,
        legacyMaterial,
        occlusionTex,
        mrKhrOverride,
        occlusionKhrOverride,
        specularTex,
        specularTextureOverride,
        specularRequiresSrgbOverride,
        specularKhrOverride,
        specularChannelMask,
        extendedPbrTextures,
        transmissionThicknessTextureOverride,
        transmissionKhrOverride,
        thicknessKhrOverride,
        transmissionThicknessChannelMask,
        fallbackLuminanceBumpTex,
        priorityTier,
        distanceSq,
        allowSecondaryMaps,
        resolvedBase,
        canonicalUntinted,
        allowExtendedPbrPasses,
    )

    fun resolveLegacyMaterial(
        o: SimObject,
        faceIndex: Int,
        app: FaceAppearance?,
        sceneStore: SceneStore = host.session.scene,
    ): LegacyMaterial? = resolveLegacyMaterialImpl(o, faceIndex, app, sceneStore)

    fun resolvePbr(
        o: SimObject,
        faceIndex: Int,
        sceneStore: SceneStore = host.session.scene,
    ): ResolvedPbr? = resolvePbrImpl(o, faceIndex, sceneStore)

    fun resolvePbrNoFetch(
        o: SimObject,
        faceIndex: Int,
        sceneStore: SceneStore = host.session.scene,
    ): ResolvedPbr? = resolvePbrNoFetchImpl(o, faceIndex, sceneStore)

    fun resolveBaseColorNoFetch(
        o: SimObject,
        faceIndex: Int,
        sceneStore: SceneStore = host.session.scene,
    ): UUID? = resolveBaseColorNoFetchImpl(o, faceIndex, sceneStore)

    fun isPbrFaceVisibleNoFetch(
        o: SimObject,
        faceIndex: Int,
        sceneStore: SceneStore = host.session.scene,
    ): Boolean = isPbrFaceVisibleNoFetchImpl(o, faceIndex, sceneStore)

    fun buildDrawn(
        o: SimObject,
        sig: Int,
        faces: List<GpuFace>,
        target: Scene = host.scene,
        hud: Boolean = false,
        ownsFaces: Boolean = false,
        ownedFaces: BooleanArray? = null,
        isRiggedAttachment: Boolean = false,
        isAnimesh: Boolean = false,
        animeshRootLocalId: Long? = null,
        ownerAvatarLocalId: Long? = null,
        riggedSkin: LlMesh.MeshSkin? = null,
        jointBounds: MeshSkinner.JointBounds? = null,
        initialPosedBounds: FloatArray? = null,
        cpuSkinningFaces: List<MeshFace>? = null,
        baseFlexMesh: List<MeshFace>? = null,
        isGpuSkinned: Boolean = false,
        boneCount: Int = 0,
        activeJointIndices: IntArray? = null,
        castShadows: Boolean = !hud,
        isSelfAvatar: Boolean = false,
        isBodyAttachment: Boolean = false,
        isSelfAttachment: Boolean = false,
        attachmentPointName: String? = null,
        meshAssetId: String? = null,
        meshLod: String? = null,
        geometryKind: String = "Prim",
        pendingSceneAdditions: EntityBatchBuffer? = null,
        morphTargetBuffer: MorphTargetBuffer? = null,
        isJellyDolled: Boolean = false,
        mouselookSelfHidden: Boolean = false,
        classicHeadMouselookHidden: Boolean = false,
        sceneStore: SceneStore = host.session.scene,
    ): Drawn? = buildDrawnImpl(
        o,
        sig,
        faces,
        target,
        hud,
        ownsFaces,
        ownedFaces,
        isRiggedAttachment,
        isAnimesh,
        animeshRootLocalId,
        ownerAvatarLocalId,
        riggedSkin,
        jointBounds,
        initialPosedBounds,
        cpuSkinningFaces,
        baseFlexMesh,
        isGpuSkinned,
        boneCount,
        activeJointIndices,
        castShadows,
        isSelfAvatar,
        isBodyAttachment,
        isSelfAttachment,
        attachmentPointName,
        meshAssetId,
        meshLod,
        geometryKind,
        pendingSceneAdditions,
        morphTargetBuffer,
        isJellyDolled,
        mouselookSelfHidden,
        classicHeadMouselookHidden,
        sceneStore,
    )

    internal fun resolveObjectLocalProbeId(o: SimObject, hud: Boolean): Long = resolveObjectLocalProbeIdImpl(o, hud)
}
