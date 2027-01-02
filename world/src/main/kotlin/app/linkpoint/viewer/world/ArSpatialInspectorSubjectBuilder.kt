package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.world.ArSpatialInspectorRenderer.Companion.MAX_PRIM_FACES
import com.google.android.filament.Box
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.VertexBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Pure-Kotlin resolved face descriptor for [ArSpatialInspectorRenderer.uploadPrimList]. */
internal data class ArInspectorPreparedPrimFace(
    val faceIndex: Int,
    val meshFace: MeshFace,
    val faceApp: FaceAppearance,
    val pbr: ResolvedPbr?,
    val resolvedMaterial: BuildStudioFaceMaterialResolution,
    val decision: BuildStudioFaceDecision,
    val effectiveShader: WorldRenderOptimization.FilamentFaceShader,
)

/**
 * Build unit-space prim geometry for AR Spatial Inspector, apply [PlanarUvProjector.applyIfNeeded],
 * resolve per-face [ResolvedPbr] and `LegacyMaterial` bindings, and filter out hidden/degenerate faces.
 */
internal fun prepareArInspectorPrimFaces(
    prim: ArSpatialRenderablePrim,
    allowLit: Boolean,
    allowExtendedPbr: Boolean,
    allowScreenSpaceRefraction: Boolean,
    allowLitBlend: Boolean,
    allowLitRefraction: Boolean,
    metadataFor: (UUID) -> TextureData? = { null },
): List<ArInspectorPreparedPrimFace> {
    val unprojectedFaces = PrimVolume.build(prim.params).faces
    if (unprojectedFaces.isEmpty()) return emptyList()
    val faces = PlanarUvProjector.applyIfNeeded(unprojectedFaces, prim.scale, prim.textures)
    val prepared = ArrayList<ArInspectorPreparedPrimFace>(faces.size)
    faces.forEachIndexed { idx, meshFace ->
        if (meshFace.vertexCount <= 0 || meshFace.indices.isEmpty()) return@forEachIndexed
        val faceIdx = if (meshFace.faceIndex >= 0) meshFace.faceIndex else idx
        val faceApp = prim.textures?.face(faceIdx) ?: DEFAULT_AR_INSPECTOR_FACE_APPEARANCE
        val pbr = prim.pbrByFace[faceIdx]
        val legacyMat = prim.legacyMaterialsByFace[faceIdx]
        val resolvedMaterial = resolveBuildStudioFaceMaterial(
            faceApp = faceApp,
            pbr = pbr,
            legacyMaterial = legacyMat,
            allowExtendedPbr = allowExtendedPbr,
        )
        val baseTexId = resolvedMaterial.baseTextureId
        val meta = baseTexId?.let(metadataFor)
        val decision = resolveBuildStudioFaceDecision(
            faceApp = faceApp,
            textureHasAlpha = meta?.hasAlpha == true,
            textureFullyTransparent = meta?.isFullyTransparent == true,
            allowLit = allowLit,
            pbrAlphaMode = pbr?.alphaMode,
            pbrAlphaCutoff = pbr?.alphaCutoff ?: BUILD_STUDIO_ALPHA_MASK_CUTOFF,
            pbrBaseColorAlpha = pbr?.baseColor?.getOrElse(3) { 1f } ?: 1f,
            transmissionFactor = pbr?.transmissionFactor ?: 0f,
            allowLitRefraction = allowLitRefraction,
            isUnlit = pbr?.unlit == true,
            legacyAlphaMode = resolvedMaterial.legacyAlphaMode,
            legacyAlphaCutoff = resolvedMaterial.legacyAlphaCutoff,
            thicknessFactor = pbr?.thicknessFactor ?: 0f,
        )
        if (decision.isHidden) return@forEachIndexed
        val effectiveShader = resolveArInspectorFaceShader(
            shader = decision.shader,
            allowScreenSpaceRefraction = allowScreenSpaceRefraction,
            allowLitBlend = allowLitBlend,
        )
        val _ = prepared.add(
            ArInspectorPreparedPrimFace(
                faceIndex = faceIdx,
                meshFace = meshFace,
                faceApp = faceApp,
                pbr = pbr,
                resolvedMaterial = resolvedMaterial,
                decision = decision,
                effectiveShader = effectiveShader,
            ),
        )
    }
    return prepared
}

/** Resolve per-face [FaceAppearance] (including bound texture UUID and diffuse tint) for a [ArSpatialInspectorSubject.MeshUpload] face. */
internal fun resolveArInspectorMeshFaceAppearance(
    meshSubject: ArSpatialInspectorSubject.MeshUpload,
    faceIndex: Int,
): FaceAppearance {
    val texId = meshSubject.faceTextureIds[faceIndex]?.takeIf { it != FaceAppearance.NULL_ID }
        ?: FaceAppearance.NULL_ID
    val diffuse = meshSubject.faceDiffuseColors[faceIndex]
        ?.takeIf { it.size >= 4 }
        ?.copyOf(4)
        ?: DEFAULT_AR_INSPECTOR_MESH_APPEARANCE.color
    return DEFAULT_AR_INSPECTOR_MESH_APPEARANCE.copy(
        textureId = texId,
        color = diffuse,
    )
}

/** Collect all required [TextureUsage]s for [subject] across prims (including PBR/legacy maps) and uploaded mesh faces. */
internal fun collectArInspectorSubjectTextureUsages(
    subject: ArSpatialInspectorSubject,
    deviceTier: DeviceTier,
    allowLit: Boolean,
): Map<UUID, Set<TextureUsage>> {
    val usages = LinkedHashMap<UUID, MutableSet<TextureUsage>>()
    fun addUsage(id: UUID?, usage: TextureUsage) {
        if (id == null || id == FaceAppearance.NULL_ID) return
        val _ = usages.getOrPut(id) { LinkedHashSet() }.add(usage)
    }
    when (subject) {
        is ArSpatialInspectorSubject.MeshUpload -> {
            for (texId in subject.faceTextureIds.values) {
                addUsage(texId, TextureUsage.SRGB_COLOR)
            }
        }

        is ArSpatialInspectorSubject.OfflineBuild,
        is ArSpatialInspectorSubject.WorldObject,
        -> {
            val prims = when (subject) {
                is ArSpatialInspectorSubject.OfflineBuild -> subject.prims
                is ArSpatialInspectorSubject.WorldObject -> subject.prims
                is ArSpatialInspectorSubject.MeshUpload -> emptyList()
            }
            val allowExtendedPbr = isBuildStudioExtendedPbrEnabled(
                deviceTier = deviceTier,
                allowLit = allowLit,
            )
            for (prim in prims) {
                val te = prim.textures
                val faceIndices = LinkedHashSet<Int>(MAX_PRIM_FACES)
                for (faceIdx in 0 until MAX_PRIM_FACES) {
                    val _ = faceIndices.add(faceIdx)
                }
                for (faceIdx in prim.pbrByFace.keys) {
                    val _ = faceIndices.add(faceIdx)
                }
                for (faceIdx in prim.legacyMaterialsByFace.keys) {
                    val _ = faceIndices.add(faceIdx)
                }
                for (faceIdx in faceIndices) {
                    val faceApp = te?.face(faceIdx) ?: DEFAULT_AR_INSPECTOR_FACE_APPEARANCE
                    val pbr = prim.pbrByFace[faceIdx]
                    val legacyMat = prim.legacyMaterialsByFace[faceIdx]
                    val resolved = resolveBuildStudioFaceMaterial(
                        faceApp = faceApp,
                        pbr = pbr,
                        legacyMaterial = legacyMat,
                        allowExtendedPbr = allowExtendedPbr,
                    )
                    addUsage(resolved.baseTextureId, TextureUsage.SRGB_COLOR)
                    addUsage(resolved.normalTextureId, TextureUsage.TANGENT_NORMAL)
                    addUsage(resolved.mrOrSpecTextureId, TextureUsage.LINEAR_DATA)
                    addUsage(resolved.emissiveTextureId, TextureUsage.SRGB_COLOR)
                    addUsage(resolved.occlusionTextureId, TextureUsage.LINEAR_DATA)
                    val ext = resolved.extendedPbr
                    addUsage(ext.clearcoatId, TextureUsage.LINEAR_DATA)
                    addUsage(ext.clearcoatRoughnessId, TextureUsage.LINEAR_DATA)
                    addUsage(ext.clearcoatNormalId, TextureUsage.TANGENT_NORMAL)
                    addUsage(
                        ext.sheenId,
                        if (ext.sheenUsesSrgb) TextureUsage.SRGB_COLOR else TextureUsage.LINEAR_DATA,
                    )
                    addUsage(ext.sheenRoughnessId, TextureUsage.LINEAR_DATA)
                    addUsage(ext.anisotropyId, TextureUsage.LINEAR_DATA)
                    addUsage(ext.iridescenceId, TextureUsage.LINEAR_DATA)
                    addUsage(ext.iridescenceThicknessId, TextureUsage.LINEAR_DATA)
                    addUsage(ext.diffuseTransmissionId, TextureUsage.LINEAR_DATA)
                    addUsage(ext.diffuseTransmissionColorId, TextureUsage.SRGB_COLOR)
                }
            }
        }
    }
    return usages
}

internal fun ArSpatialInspectorRenderer.rebuildSubjectGeometry() {
    val sc = scene ?: return
    val mats = materials ?: return
    clearSubjectGeometry()
    val lighting = currentLighting()
    appliedCoreLitMaterialGeneration = mats.coreLitMaterialGeneration

    when (subject) {
        is ArSpatialInspectorSubject.OfflineBuild ->
            uploadPrimList(sc, mats, subject.prims, lighting)

        is ArSpatialInspectorSubject.WorldObject ->
            uploadPrimList(sc, mats, subject.prims, lighting)

        is ArSpatialInspectorSubject.MeshUpload ->
            uploadMeshUploadLod(sc, mats, subject, activeLod, lighting)
    }
    reclaimUnusedRetiredMaterials()
}

internal fun ArSpatialInspectorRenderer.uploadPrimList(
    sc: Scene,
    mats: Materials,
    prims: List<ArSpatialRenderablePrim>,
    lighting: Lighting,
) {
    val profile = renderProfile
    val allowExtendedPbr = isBuildStudioExtendedPbrEnabled(
        deviceTier = deviceTier,
        allowLit = litMaterialSupported,
    )
    val allowLitRefraction = profile.screenSpaceRefractionEnabled &&
        mats.primLitRefract != null &&
        mats.primLitRefractThin != null
    val splitTargetDim = DressingRoomTextureBudget.forDeviceTier(deviceTier).maxTextureDim.coerceAtLeast(64)
    for (prim in prims) {
        val transform = composeTrsMatrix(
            prim.localPosition,
            prim.localRotation,
            prim.scale.x,
            prim.scale.y,
            prim.scale.z,
        )
        val preparedFaces = prepareArInspectorPrimFaces(
            prim = prim,
            allowLit = litMaterialSupported,
            allowExtendedPbr = allowExtendedPbr,
            allowScreenSpaceRefraction = profile.screenSpaceRefractionEnabled,
            allowLitBlend = profile.allowLitBlend,
            allowLitRefraction = allowLitRefraction,
            metadataFor = textureBudgetController::metadataFor,
        )
        if (preparedFaces.isEmpty()) continue
        val gpuFaces = Geometry.uploadConsolidatedStatic(
            engine = engine,
            faces = preparedFaces.map { it.meshFace },
        )
        if (gpuFaces.size != preparedFaces.size) {
            for (gpuFace in gpuFaces) {
                gpuFace.destroy(engine)
            }
            continue
        }
        preparedFaces.forEachIndexed { idx, entry ->
            val gpuFace = gpuFaces[idx]
            val resolvedMaterial = entry.resolvedMaterial
            val baseTexId = resolvedMaterial.baseTextureId
            val baseTex = baseTexId?.let { textureBudgetController.colorTexture(it) }
            val normalTex = resolvedMaterial.normalTextureId?.let { textureBudgetController.normalTexture(it) }
            val normalMapIsRg8 = normalTex != null &&
                textureBudgetController.normalTextureIsRg8(resolvedMaterial.normalTextureId)
            val mrTex = resolvedMaterial.mrOrSpecTextureId?.let { textureBudgetController.linearTexture(it) }
            val emissiveTex = resolvedMaterial.emissiveTextureId?.let { textureBudgetController.colorTexture(it) }
            val occlusionTex = resolvedMaterial.occlusionTextureId?.let { textureBudgetController.linearTexture(it) }
            val khr = resolvedMaterial.baseKhr
            val normalKhr = normalTex?.let { resolvedMaterial.normalKhr }
            val mrKhr = mrTex?.let { resolvedMaterial.mrKhr }
            val emissiveKhr = emissiveTex?.let { resolvedMaterial.emissiveKhr }
            val occlusionKhr = occlusionTex?.let { resolvedMaterial.occlusionKhr }
            val legacyNormalUv = normalTex != null && resolvedMaterial.legacyNormalUv
            val baseNeedsSrgb = baseTex != null &&
                textureBudgetController.colorTextureRequiresShaderSrgbDecode(baseTexId)
            val emissiveNeedsSrgb = emissiveTex != null &&
                textureBudgetController.colorTextureRequiresShaderSrgbDecode(resolvedMaterial.emissiveTextureId)
            val extendedPbrBinding = resolveBuildStudioExtendedPbrBinding(
                plan = resolvedMaterial.extendedPbr,
                shader = entry.effectiveShader,
                deviceTier = deviceTier,
                allowLit = litMaterialSupported,
                colorRequiresShaderSrgbDecode = textureBudgetController.colorRequiresShaderSrgbDecode,
                colorTexture = textureBudgetController::colorTexture,
                linearTexture = textureBudgetController::linearTexture,
                normalTexture = textureBudgetController::normalTexture,
                normalTextureIsRg8 = textureBudgetController::normalTextureIsRg8,
                targetMaxDimension = splitTargetDim,
                packedClearcoat = { null },
                packedSheen = { null },
            )
            val mi = buildMaterialInstance(
                mats = mats,
                faceApp = entry.faceApp,
                decision = entry.decision,
                effectiveShader = entry.effectiveShader,
                baseTex = baseTex,
                baseNeedsSrgbDecode = baseNeedsSrgb,
                lighting = lighting,
                pbr = entry.pbr,
                effectivePbr = resolvedMaterial.effectivePbr,
                khr = khr,
                normalTex = normalTex,
                normalKhr = normalKhr,
                normalMapIsRg8 = normalMapIsRg8,
                mrTex = mrTex,
                mrKhr = mrKhr,
                emissiveTex = emissiveTex,
                emissiveKhr = emissiveKhr,
                emissiveMask = resolvedMaterial.emissiveMask,
                legacyNormalUv = legacyNormalUv,
                emissiveNeedsSrgbDecode = emissiveNeedsSrgb,
                occlusionTex = occlusionTex,
                occlusionKhr = occlusionKhr,
                extendedPbr = extendedPbrBinding,
            )
            val shadowFlags = resolveStudioFaceShadowFlags(entry.effectiveShader)
            val entity = createSubjectEntity(
                sc = sc,
                gpuFace = gpuFace,
                mi = mi,
                transform = transform,
                bounds = gpuFace.bounds,
                castShadows = profile.shadowsEnabled && shadowFlags.castShadows,
                receiveShadows = profile.shadowsEnabled && shadowFlags.receiveShadows,
            )
            val _ = subjectEntities.add(entity)
            val _ = subjectFaces.add(gpuFace)
        }
    }
}

internal fun ArSpatialInspectorRenderer.uploadMeshUploadLod(
    sc: Scene,
    mats: Materials,
    meshSubject: ArSpatialInspectorSubject.MeshUpload,
    lod: ArSpatialMeshLod,
    lighting: Lighting,
) {
    val normalized = ArSpatialSubjectAdapter.decodeAndNormalizeMeshLod(
        llMeshBytes = meshSubject.llMeshBytes,
        lod = lod,
    ) ?: return
    val validFaces = normalized.faces.filter { it.vertexCount > 0 && it.indices.isNotEmpty() }
    if (validFaces.isEmpty()) return
    val gpuFaces = Geometry.uploadConsolidatedStatic(engine = engine, faces = validFaces)
    if (gpuFaces.size != validFaces.size) {
        for (gpuFace in gpuFaces) {
            gpuFace.destroy(engine)
        }
        return
    }
    val transform = composeTrsMatrix(
        normalized.translationOffset,
        Quat.IDENTITY,
        1f,
        1f,
        1f,
    )
    val profile = renderProfile
    gpuFaces.forEachIndexed { idx, gpuFace ->
        val faceIdx = if (gpuFace.faceIndex >= 0) gpuFace.faceIndex else idx
        val faceApp = resolveArInspectorMeshFaceAppearance(meshSubject, faceIdx)
        val texId = faceApp.textureId.takeIf { it != FaceAppearance.NULL_ID }
        val meta = texId?.let { textureBudgetController.metadataFor(it) }
        val decision = resolveBuildStudioFaceDecision(
            faceApp = faceApp,
            textureHasAlpha = meta?.hasAlpha == true,
            textureFullyTransparent = meta?.isFullyTransparent == true,
            allowLit = litMaterialSupported,
        )
        if (decision.isHidden) {
            gpuFace.destroy(engine)
            return@forEachIndexed
        }
        val effectiveShader = resolveArInspectorFaceShader(
            shader = decision.shader,
            allowScreenSpaceRefraction = profile.screenSpaceRefractionEnabled,
            allowLitBlend = profile.allowLitBlend,
        )
        val baseTex = texId?.let { textureBudgetController.colorTexture(it) }
        val baseNeedsSrgb = baseTex != null &&
            textureBudgetController.colorTextureRequiresShaderSrgbDecode(texId)
        val mi = buildMaterialInstance(
            mats = mats,
            faceApp = faceApp,
            decision = decision,
            effectiveShader = effectiveShader,
            baseTex = baseTex,
            baseNeedsSrgbDecode = baseNeedsSrgb,
            lighting = lighting,
        )
        val shadowFlags = resolveStudioFaceShadowFlags(effectiveShader)
        val entity = createSubjectEntity(
            sc = sc,
            gpuFace = gpuFace,
            mi = mi,
            transform = transform,
            bounds = gpuFace.bounds,
            castShadows = profile.shadowsEnabled && shadowFlags.castShadows,
            receiveShadows = profile.shadowsEnabled && shadowFlags.receiveShadows,
        )
        val _ = subjectEntities.add(entity)
        val _ = subjectFaces.add(gpuFace)
    }
}

internal fun ArSpatialInspectorRenderer.buildMaterialInstance(
    mats: Materials,
    faceApp: FaceAppearance,
    decision: BuildStudioFaceDecision,
    effectiveShader: WorldRenderOptimization.FilamentFaceShader,
    baseTex: Texture?,
    baseNeedsSrgbDecode: Boolean,
    lighting: Lighting,
    pbr: ResolvedPbr? = null,
    effectivePbr: ResolvedPbr = pbr ?: LitMaterial.LEGACY_PRIM_PBR,
    khr: TextureTransform? = null,
    normalTex: Texture? = null,
    normalKhr: TextureTransform? = null,
    normalMapIsRg8: Boolean = false,
    mrTex: Texture? = null,
    mrKhr: TextureTransform? = null,
    emissiveTex: Texture? = null,
    emissiveKhr: TextureTransform? = null,
    emissiveMask: Boolean = false,
    legacyNormalUv: Boolean = false,
    emissiveNeedsSrgbDecode: Boolean = false,
    occlusionTex: Texture? = null,
    occlusionKhr: TextureTransform? = null,
    extendedPbr: BuildStudioExtendedPbrBinding<Texture> = BuildStudioExtendedPbrBinding(),
): MaterialInstance = when (effectiveShader) {
    WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
        mats.faceLitMasked(
            app = faceApp,
            texture = baseTex,
            pbr = effectivePbr,
            khr = khr,
            normalTexture = normalTex,
            normalKhr = normalKhr,
            normalMapIsRg8 = normalMapIsRg8,
            mrTexture = mrTex,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTex,
            emissiveKhr = emissiveKhr,
            cutoff = decision.resolvedAlpha.alphaCutoff,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            occlusionTexture = occlusionTex,
            occlusionKhr = occlusionKhr,
            clearcoatTexture = extendedPbr.clearcoatTexture,
            clearcoatKhr = extendedPbr.clearcoatKhr,
            clearcoatChannelMask = extendedPbr.clearcoatChannelMask,
            clearcoatNormalTexture = extendedPbr.clearcoatNormalTexture,
            clearcoatNormalKhr = extendedPbr.clearcoatNormalKhr,
            clearcoatNormalMapIsRg8 = extendedPbr.clearcoatNormalMapIsRg8,
            sheenTexture = extendedPbr.sheenTexture,
            sheenKhr = extendedPbr.sheenKhr,
            sheenChannelMask = extendedPbr.sheenChannelMask,
            sheenTextureRequiresShaderSrgbDecode = extendedPbr.sheenTextureRequiresShaderSrgbDecode,
            anisotropyTexture = extendedPbr.anisotropyTexture,
            anisotropyKhr = extendedPbr.anisotropyKhr,
            iridescenceKhr = extendedPbr.iridescenceKhr,
            iridescenceChannelMask = extendedPbr.iridescenceChannelMask,
            diffuseTransmissionKhr = extendedPbr.diffuseTransmissionKhr,
            diffuseTransmissionChannelMask = extendedPbr.diffuseTransmissionChannelMask,
        )

    WorldRenderOptimization.FilamentFaceShader.BLEND_LIT ->
        mats.faceLitBlend(
            app = faceApp,
            texture = baseTex,
            pbr = effectivePbr,
            khr = khr,
            normalTexture = normalTex,
            normalKhr = normalKhr,
            normalMapIsRg8 = normalMapIsRg8,
            mrTexture = mrTex,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTex,
            emissiveKhr = emissiveKhr,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            occlusionTexture = occlusionTex,
            occlusionKhr = occlusionKhr,
            clearcoatTexture = extendedPbr.clearcoatTexture,
            clearcoatKhr = extendedPbr.clearcoatKhr,
            clearcoatChannelMask = extendedPbr.clearcoatChannelMask,
            clearcoatNormalTexture = extendedPbr.clearcoatNormalTexture,
            clearcoatNormalKhr = extendedPbr.clearcoatNormalKhr,
            clearcoatNormalMapIsRg8 = extendedPbr.clearcoatNormalMapIsRg8,
            sheenTexture = extendedPbr.sheenTexture,
            sheenKhr = extendedPbr.sheenKhr,
            sheenChannelMask = extendedPbr.sheenChannelMask,
            sheenTextureRequiresShaderSrgbDecode = extendedPbr.sheenTextureRequiresShaderSrgbDecode,
            anisotropyTexture = extendedPbr.anisotropyTexture,
            anisotropyKhr = extendedPbr.anisotropyKhr,
            iridescenceKhr = extendedPbr.iridescenceKhr,
            iridescenceChannelMask = extendedPbr.iridescenceChannelMask,
            diffuseTransmissionKhr = extendedPbr.diffuseTransmissionKhr,
            diffuseTransmissionChannelMask = extendedPbr.diffuseTransmissionChannelMask,
        )

    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
        mats.faceLitRefract(
            app = faceApp,
            texture = baseTex,
            pbr = effectivePbr,
            khr = khr,
            normalTexture = normalTex,
            normalKhr = normalKhr,
            normalMapIsRg8 = normalMapIsRg8,
            mrTexture = mrTex,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTex,
            emissiveKhr = emissiveKhr,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            occlusionTexture = occlusionTex,
            occlusionKhr = occlusionKhr,
        )

    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT ->
        mats.faceLitRefractThin(
            app = faceApp,
            texture = baseTex,
            pbr = effectivePbr,
            khr = khr,
            normalTexture = normalTex,
            normalKhr = normalKhr,
            normalMapIsRg8 = normalMapIsRg8,
            mrTexture = mrTex,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTex,
            emissiveKhr = emissiveKhr,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            occlusionTexture = occlusionTex,
            occlusionKhr = occlusionKhr,
        )

    WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT ->
        mats.faceLit(
            app = faceApp,
            texture = baseTex,
            pbr = effectivePbr,
            khr = khr,
            normalTexture = normalTex,
            normalKhr = normalKhr,
            normalMapIsRg8 = normalMapIsRg8,
            mrTexture = mrTex,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTex,
            emissiveKhr = emissiveKhr,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            occlusionTexture = occlusionTex,
            occlusionKhr = occlusionKhr,
            clearcoatTexture = extendedPbr.clearcoatTexture,
            clearcoatKhr = extendedPbr.clearcoatKhr,
            clearcoatChannelMask = extendedPbr.clearcoatChannelMask,
            clearcoatNormalTexture = extendedPbr.clearcoatNormalTexture,
            clearcoatNormalKhr = extendedPbr.clearcoatNormalKhr,
            clearcoatNormalMapIsRg8 = extendedPbr.clearcoatNormalMapIsRg8,
            sheenTexture = extendedPbr.sheenTexture,
            sheenKhr = extendedPbr.sheenKhr,
            sheenChannelMask = extendedPbr.sheenChannelMask,
            sheenTextureRequiresShaderSrgbDecode = extendedPbr.sheenTextureRequiresShaderSrgbDecode,
            anisotropyTexture = extendedPbr.anisotropyTexture,
            anisotropyKhr = extendedPbr.anisotropyKhr,
            iridescenceKhr = extendedPbr.iridescenceKhr,
            iridescenceChannelMask = extendedPbr.iridescenceChannelMask,
            diffuseTransmissionKhr = extendedPbr.diffuseTransmissionKhr,
            diffuseTransmissionChannelMask = extendedPbr.diffuseTransmissionChannelMask,
        )

    WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
    WorldRenderOptimization.FilamentFaceShader.HIDDEN,
    -> resolveBuildStudioUnlitFaceArgs(
        faceApp = faceApp,
        decision = decision.copy(shader = effectiveShader),
        baseTex = baseTex,
        baseNeedsSrgbDecode = baseNeedsSrgbDecode,
        lighting = lighting,
        outputLinear = postProcessingSupported,
        pbr = pbr,
        khr = khr,
        emissiveTex = emissiveTex,
        emissiveKhr = emissiveKhr,
        emissiveNeedsSrgbDecode = emissiveNeedsSrgbDecode,
    ).let { args ->
        mats.face(
            app = args.app,
            texture = args.texture,
            blend = args.blend,
            light = args.light,
            doubleSided = args.doubleSided,
            outputLinear = args.outputLinear,
            pbr = args.pbr,
            khr = args.khr,
            masked = args.masked,
            cutoff = args.cutoff,
            baseTextureRequiresShaderSrgbDecode = args.baseTextureRequiresShaderSrgbDecode,
            emissiveTexture = args.emissiveTexture,
            emissiveKhr = args.emissiveKhr,
            emissiveTextureRequiresShaderSrgbDecode = args.emissiveTextureRequiresShaderSrgbDecode,
        )
    }
}

internal fun ArSpatialInspectorRenderer.createSubjectEntity(
    sc: Scene,
    gpuFace: GpuFace,
    mi: MaterialInstance,
    transform: FloatArray,
    bounds: Box,
    castShadows: Boolean,
    receiveShadows: Boolean,
): Int {
    val entity = EntityManager.get().create()
    RenderableManager.Builder(1)
        .boundingBox(bounds)
        .geometry(
            0,
            RenderableManager.PrimitiveType.TRIANGLES,
            gpuFace.vb,
            gpuFace.ib,
            gpuFace.indexOffset,
            gpuFace.indexCount,
        )
        .material(0, mi)
        .culling(false)
        .castShadows(castShadows)
        .receiveShadows(receiveShadows)
        .build(engine, entity)
    val tm = engine.transformManager
    tm.create(entity)
    val ti = tm.getInstance(entity)
    if (ti != 0) {
        tm.setTransform(ti, transform)
    }
    sc.addEntity(entity)
    return entity
}

internal fun ArSpatialInspectorRenderer.clearSubjectGeometry() {
    val sc = scene
    val em = EntityManager.get()
    for (entity in subjectEntities) {
        sc?.remove(entity)
        engine.destroyEntity(entity)
        em.destroy(entity)
    }
    subjectEntities.clear()
    for (face in subjectFaces) {
        face.destroy(engine)
    }
    subjectFaces.clear()
}

internal fun ArSpatialInspectorRenderer.build3dFallbackBoundsWireframe() {
    val mats = materials ?: return
    val flatMat = mats.flat
    val inst = flatMat.createInstance()
    inst.setParameter("uColor", 0.54f, 0.92f, 1.0f, 0.85f)

    val positions = floatArrayOf(
        -0.5f, -0.5f, -0.5f,
        0.5f, -0.5f, -0.5f,
        0.5f, 0.5f, -0.5f,
        -0.5f, 0.5f, -0.5f,
        -0.5f, -0.5f, 0.5f,
        0.5f, -0.5f, 0.5f,
        0.5f, 0.5f, 0.5f,
        -0.5f, 0.5f, 0.5f,
    )
    val indices = shortArrayOf(
        0, 1, 1, 2, 2, 3, 3, 0,
        4, 5, 5, 6, 6, 7, 7, 4,
        0, 4, 1, 5, 2, 6, 3, 7,
    )
    val vb = VertexBuffer.Builder()
        .bufferCount(1)
        .vertexCount(8)
        .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
        .build(engine)
    val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        val _ = put(positions)
        val _ = position(0)
    }
    vb.setBufferAt(engine, 0, posBuf)

    val ib = IndexBuffer.Builder()
        .indexCount(indices.size)
        .bufferType(IndexBuffer.Builder.IndexType.USHORT)
        .build(engine)
    val idxBuf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
        val _ = put(indices)
        val _ = position(0)
    }
    ib.setBuffer(engine, idxBuf)

    val entity = EntityManager.get().create()
    RenderableManager.Builder(1)
        .boundingBox(Box(0f, 0f, 0f, 0.5f, 0.5f, 0.5f))
        .geometry(0, RenderableManager.PrimitiveType.LINES, vb, ib, 0, indices.size)
        .material(0, inst)
        .culling(false)
        .castShadows(false)
        .receiveShadows(false)
        .build(engine, entity)
    engine.transformManager.create(entity)
    boundsBoxVb3d = vb
    boundsBoxIb3d = ib
    boundsBoxMi3d = inst
    boundsBoxEntity3d = entity
    boundsBoxAttached3d = false
}

internal fun ArSpatialInspectorRenderer.update3dFallbackBoundsWireframe() {
    if (!showBoundsOverlay) {
        set3dBoundsWireframeVisible(false)
        return
    }
    set3dBoundsWireframeVisible(true)
    if (boundsBoxEntity3d == 0) return
    val sx = subject.boundsSizeMeters.x.coerceAtLeast(0.01f)
    val sy = subject.boundsSizeMeters.y.coerceAtLeast(0.01f)
    val sz = subject.boundsSizeMeters.z.coerceAtLeast(0.01f)
    val transform = composeTrsMatrix(Vec3(0f, 0f, sz * 0.5f), Quat.IDENTITY, sx, sy, sz)
    val ti = engine.transformManager.getInstance(boundsBoxEntity3d)
    if (ti != 0) {
        engine.transformManager.setTransform(ti, transform)
    }
}

internal fun ArSpatialInspectorRenderer.set3dBoundsWireframeVisible(visible: Boolean) {
    val sc = scene ?: return
    if (boundsBoxEntity3d == 0 || visible == boundsBoxAttached3d) return
    if (visible) sc.addEntity(boundsBoxEntity3d) else sc.remove(boundsBoxEntity3d)
    boundsBoxAttached3d = visible
}

internal fun ArSpatialInspectorRenderer.clear3dFallbackBoundsWireframe() {
    if (boundsBoxEntity3d != 0) {
        scene?.remove(boundsBoxEntity3d)
        engine.destroyEntity(boundsBoxEntity3d)
        EntityManager.get().destroy(boundsBoxEntity3d)
        boundsBoxEntity3d = 0
    }
    boundsBoxVb3d?.let { engine.destroyVertexBuffer(it) }
    boundsBoxVb3d = null
    boundsBoxIb3d?.let { engine.destroyIndexBuffer(it) }
    boundsBoxIb3d = null
    boundsBoxMi3d?.let { engine.destroyMaterialInstance(it) }
    boundsBoxMi3d = null
    boundsBoxAttached3d = false
}

internal fun ArSpatialInspectorRenderer.enqueueSubjectTextures() {
    val caches = assetCacheManager
    val embeddedBytes = (subject as? ArSpatialInspectorSubject.MeshUpload)?.embeddedTextureBytesById.orEmpty()
    if (caches == null && embeddedBytes.isEmpty()) return
    val requiredUsages = collectArInspectorSubjectTextureUsages(
        subject = subject,
        deviceTier = deviceTier,
        allowLit = litMaterialSupported,
    )
    activeRequiredUsages = requiredUsages
    if (requiredUsages.isEmpty()) return
    val activeTextureIds = LinkedHashSet(requiredUsages.keys)
    textureBudgetController.clearAttemptsForMissingUsages(requiredUsages)
    val missingIds = textureBudgetController.selectMissingIdsToLoadForUsages(
        activeTextureIds = activeTextureIds,
        deviceTier = deviceTier,
        requiredUsages = requiredUsages,
    )
    if (missingIds.isNotEmpty()) {
        val _ = textureLoadQueue.enqueue(missingIds)
    }
    if (!textureLoadQueue.isBatchRunning) {
        launchTextureBatch(caches)
    }
}

internal fun ArSpatialInspectorRenderer.launchTextureBatch(caches: AssetCacheManager?) {
    if (destroyed || textureLoadJob?.isActive == true) return
    val embeddedBytesById = (subject as? ArSpatialInspectorSubject.MeshUpload)?.embeddedTextureBytesById.orEmpty()
    if (caches == null && embeddedBytesById.isEmpty()) return
    val currentTier = deviceTier
    val initialMaxSlots = textureBudgetController.maxTextureCount(currentTier)
    val initialMaxBytes = textureBudgetController.maxDecodedBytes(currentTier)
    val remainingSlots = textureBudgetController.remainingTextureSlots(currentTier)
    val remainingBytes = textureBudgetController.remainingDecodedBytes(currentTier)
    if (remainingSlots <= 0 || remainingBytes <= 0L) {
        textureLoadQueue.clearPending()
        return
    }
    val batch = textureLoadQueue.startNextBatch() ?: return
    val batchRequiredUsages = LinkedHashMap<UUID, Set<TextureUsage>>(batch.ids.size)
    for (id in batch.ids) {
        batchRequiredUsages[id] = activeRequiredUsages[id]?.toSet()
            ?: setOf(TextureUsage.SRGB_COLOR)
    }
    val budget = DressingRoomTextureBudget.forDeviceTier(currentTier)
    val effectiveGrid = OfflineDressingRoomAssetLoader.resolveGridCacheKey(
        snapshotGridKey = "",
        fallbackGridKey = gridKey,
        gridCacheKeyResolver = GridCacheKey::sanitize,
    )
    val capabilities = studioUploadCapabilities
    textureLoadJob = loadScope.launch {
        var completed = false
        try {
            val targetMax = budget.maxTextureDim.coerceAtLeast(64)
            val maxSourcePixels = budget.maxSourcePixels.coerceAtLeast(1L)
            val decodeResult = decodeBuildStudioPreparedTextureLoadBatch(
                batchIds = batch.ids,
                batchRequiredUsages = batchRequiredUsages,
                remainingSlots = remainingSlots,
                remainingBytes = remainingBytes,
                capabilities = capabilities,
            ) { id ->
                decodeArInspectorTexture(
                    id = id,
                    targetMax = targetMax,
                    maxSourcePixels = maxSourcePixels,
                    embeddedBytesById = embeddedBytesById,
                    assetCacheManager = caches,
                    effectiveGrid = effectiveGrid,
                )
            }
            withContext(Dispatchers.Main) {
                if (destroyed || !textureLoadQueue.isActiveBatch(batch)) return@withContext
                val commitResult = finishBuildStudioPreparedTextureLoadBatch(
                    batch = batch,
                    preparedMap = decodeResult.preparedMap,
                    missedIds = decodeResult.missedIds,
                    activeRequiredUsages = activeRequiredUsages,
                    initialMaxSlots = initialMaxSlots,
                    initialMaxBytes = initialMaxBytes,
                    currentDeviceTier = deviceTier,
                    textureBudgetController = textureBudgetController,
                    textureLoadQueue = textureLoadQueue,
                ) { key, texData ->
                    uploadStudioTexture(
                        engine = engine,
                        texData = texData,
                        colorSpace = key.colorSpace,
                        usage = key.usage,
                        capabilities = capabilities,
                        stagingBufferPool = stagingBufferPool,
                    )
                }
                completed = true
                textureLoadJob = null
                if (commitResult.uploadedCount > 0) {
                    trimCoordinator.onTexturesUploaded()
                    subjectGeometryDirty = true
                }
                if (!destroyed && commitResult.shouldLaunchNextBatch) {
                    launchTextureBatch(caches)
                } else if (!destroyed && textureLoadQueue.hasPending) {
                    launchTextureBatch(caches)
                }
            }
        } finally {
            if (!completed) {
                textureLoadQueue.releaseBatch(batch)
            }
        }
    }
}

private fun decodeArInspectorTexture(
    id: UUID,
    targetMax: Int,
    maxSourcePixels: Long,
    embeddedBytesById: Map<UUID, ByteArray>,
    assetCacheManager: AssetCacheManager?,
    effectiveGrid: String,
): TextureData? {
    val embedded = embeddedBytesById[id]
    if (embedded != null && embedded.isNotEmpty()) {
        val decodedImage = runCatching { decodeAndroidPngOrWebpToTopDown(embedded, targetMax) }.getOrNull()
        if (decodedImage != null) return decodedImage
        return decodeJ2kBytesToTopDown(embedded, targetMax, maxSourcePixels)
    }
    val cache = assetCacheManager ?: return null
    val bytes = cache.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id") ?: return null
    return decodeJ2kBytesToTopDown(bytes, targetMax, maxSourcePixels)
}

private fun decodeJ2kBytesToTopDown(
    bytes: ByteArray,
    targetMax: Int,
    maxSourcePixels: Long,
): TextureData? = try {
    val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
    val img = J2kDecoder.decode(
        bytes = bytes,
        discardLevels = discardLevels,
        maxSourcePixels = maxSourcePixels.coerceAtLeast(1L),
    )
    val sized = TextureOps.downsampleToMaxDimension(img, targetMax)
    val topDown = TextureOps.toTopDownRgba(sized)
    TextureData(
        width = sized.width,
        height = sized.height,
        hasAlpha = topDown.hasAlpha,
        levels = listOf(topDown.rgba),
        isFullyTransparent = topDown.isFullyTransparent,
        isTopDown = true,
    )
} catch (e: CancellationException) {
    throw e
} catch (_: Throwable) {
    null
}
