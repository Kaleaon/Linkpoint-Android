package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import com.google.android.filament.Box
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import java.util.UUID

internal fun OfflineDressingRoomRenderer.registerRiggedJointOverrides(meshes: Map<UUID, LlMesh.Decoded>) {
    val partition = partitionOfflineRiggedSkins(
        scene = offlineScene,
        avatarLocalId = hydrated.avatarLocalId,
        attachmentLocalIds = hydrated.attachmentLocalIds,
        meshes = meshes,
    )
    if (!partition.isEmpty) {
        avatarRenderer.updateJointOverrides(
            avatarSkins = partition.avatarSkins,
            animeshSkins = partition.animeshSkins,
        )
    }
}

internal fun OfflineDressingRoomRenderer.resolveAttachmentPbr(
    obj: SimObject,
    faceIdx: Int,
    loaded: OfflineDecodedOutfitAssets?,
): ResolvedPbr? = resolveOfflineAttachmentPbr(
    obj = obj,
    faceIdx = faceIdx,
    scene = offlineScene,
    materials = loaded?.materials.orEmpty(),
)

internal fun OfflineDressingRoomRenderer.clearDrawnScene() {
    val sc = scene
    val em = EntityManager.get()
    for (e in drawnEntities) {
        sc?.remove(e)
        engine.destroyEntity(e)
        em.destroy(e)
    }
    drawnEntities.clear()
    for (f in drawnFaces) {
        f.destroy(engine)
    }
    drawnFaces.clear()
}

internal fun OfflineDressingRoomRenderer.rebuildAvatarAndAttachments(
    loaded: OfflineDecodedOutfitAssets?,
    readyAttachmentIds: Set<Long>,
    faceCountLookup: (SimObject) -> Int?,
    isRiggedLookup: (SimObject) -> Boolean,
) {
    val sc = scene ?: return
    val mats = materials ?: return
    appliedCoreLitMaterialGeneration = mats.coreLitMaterialGeneration
    clearDrawnScene()

    val avatarObj = offlineScene.get(hydrated.avatarLocalId)
    if (avatarObj == null) {
        reclaimUnusedRetiredMaterials()
        return
    }
    val appearance = offlineScene.avatarAppearance(hydrated.avatarFullId)
    val fallbackScaleZ = avatarObj.scale.z.takeIf { it > 0.2f } ?: OfflineDressingRoomRenderer.DEFAULT_AVATAR_HEIGHT
    shadowCatcherFloor.setFloorZ(engine, resolveDressingRoomShadowFloorZ(fallbackScaleZ))
    val decodedTextures = decodedTextureMetadata.ifEmpty { loaded?.textures.orEmpty() }
    val lighting = Lighting(
        lightDir = floatArrayOf(
            -lightingPreset.keyDirection[0],
            -lightingPreset.keyDirection[1],
            -lightingPreset.keyDirection[2],
        ),
        lightColor = lightingPreset.keyColor,
        ambient = lightingPreset.ambientSh,
    )

    val _ = avatarRenderer.refreshHiddenClassicSlots(
        scene = offlineScene,
        readyAttachmentIds = readyAttachmentIds,
        pbrResolver = { obj, faceIdx -> resolveAttachmentPbr(obj, faceIdx, loaded) },
        faceCountLookup = faceCountLookup,
        isRiggedLookup = isRiggedLookup,
    )

    // 1. Classic system avatar body faces (respecting BoM hiding, classic alpha wearables, and lit skin shading).
    val bodyFaces = avatarRenderer.buildAvatarBodyFaces(hydrated.avatarLocalId, fallbackScaleZ)
    val bodyTransform = composeTrsMatrix(Vec3.ZERO, Quat.IDENTITY, 1f)
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val allowOpaqueSubsurface = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
        tierPolicy = tierPolicy,
        materialReady = mats.isAvatarSkinSssReady,
    )
    val allowMaskedSubsurface = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
        tierPolicy = tierPolicy,
        materialReady = mats.isAvatarSkinSssMaskReady,
    )
    bodyFaces.forEachIndexed { faceIdx, gpuFace ->
        val bakedSlot = AvatarBodyMesh.FACE_TO_BAKED_SLOT.getOrNull(faceIdx)
        val isBomHidden = bakedSlot != null && avatarRenderer.isClassicSlotHidden(hydrated.avatarLocalId, bakedSlot)
        val rawTexId = bakedSlot?.let { slot ->
            snapshot.bakedSlotTextures[slot]
                ?: AvatarAppearanceResolver.bakedTextureFor(slot, appearance, avatarObj.textures)
        }
        val decision = resolveOfflineClassicBodyFace(
            isBomHidden = isBomHidden,
            rawTextureId = rawTexId,
            appearance = appearance,
            avatarObjectTextures = avatarObj.textures,
            decodedTextures = decodedTextures,
            faceIndex = faceIdx,
            allowLit = litMaterialSupported,
            allowOpaqueSubsurface = allowOpaqueSubsurface,
            allowMaskedSubsurface = allowMaskedSubsurface,
        )
        if (decision.skip) {
            gpuFace.destroy(engine)
            return@forEachIndexed
        }
        val gpuTex = decision.textureId?.let { uploadedTextures.colorTexture(it) }
        val baseNeedsSrgbDecode = gpuTex != null &&
            uploadedTextures.colorTextureRequiresShaderSrgbDecode(decision.textureId)
        val mi = when (decision.shader) {
            WorldRenderOptimization.FilamentFaceShader.HIDDEN -> {
                gpuFace.destroy(engine)
                return@forEachIndexed
            }

            WorldRenderOptimization.FilamentFaceShader.MASKED_LIT -> if (decision.useSubsurface) {
                mats.faceAvatarSkinSubsurfaceMasked(
                    app = OfflineDressingRoomRenderer.DEFAULT_FACE_APPEARANCE,
                    texture = gpuTex,
                    pbr = LitMaterial.AVATAR_SKIN_PBR,
                    cutoff = decision.cutoff,
                    baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                )
            } else {
                mats.faceLitMasked(
                    app = OfflineDressingRoomRenderer.DEFAULT_FACE_APPEARANCE,
                    texture = gpuTex,
                    pbr = LitMaterial.AVATAR_SKIN_PBR,
                    cutoff = decision.cutoff,
                    baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                )
            }

            WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT -> if (decision.useSubsurface) {
                mats.faceAvatarSkinSubsurface(
                    app = OfflineDressingRoomRenderer.DEFAULT_FACE_APPEARANCE,
                    texture = gpuTex,
                    pbr = LitMaterial.AVATAR_SKIN_PBR,
                    baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                )
            } else {
                mats.faceLit(
                    app = OfflineDressingRoomRenderer.DEFAULT_FACE_APPEARANCE,
                    texture = gpuTex,
                    pbr = LitMaterial.AVATAR_SKIN_PBR,
                    baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                )
            }

            WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
            WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
            -> mats.face(
                app = OfflineDressingRoomRenderer.DEFAULT_FACE_APPEARANCE,
                texture = gpuTex,
                blend = false,
                light = lighting,
                doubleSided = false,
                outputLinear = postProcessingSupported,
                masked = decision.masked,
                cutoff = decision.cutoff,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            )
        }
        val shadowFlags = resolveStudioFaceShadowFlags(decision.shader)
        addRenderableFace(
            sc = sc,
            gpuFace = gpuFace,
            mi = mi,
            transform = bodyTransform,
            castShadows = shadowFlags.castShadows,
            receiveShadows = shadowFlags.receiveShadows,
        )
    }

    // 2. Worn rigged and static mesh / prim attachments.
    for (attLocalId in hydrated.attachmentLocalIds) {
        val obj = offlineScene.get(attLocalId) ?: continue
        val sculpt = obj.sculpt
        val decodedMesh = if (sculpt != null && sculpt.kind == SculptKind.MESH) {
            loaded?.meshes?.get(sculpt.assetId)
        } else {
            null
        }
        if (sculpt != null && sculpt.kind == SculptKind.MESH && decodedMesh == null) {
            // Missing/evicted mesh asset: skip gracefully without crashing.
            continue
        }

        val isRigged = decodedMesh?.skin != null && decodedMesh.faces.any { it.isRigged }
        val placement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = obj,
            scene = offlineScene,
            isRigged = isRigged,
            avatarFallbackScaleZ = fallbackScaleZ,
            attachmentTransform = avatarRenderer::attachmentWorldTransform,
        )
        val gpuFaces: List<GpuFace> = if (isRigged) {
            avatarRenderer.buildRiggedFaces(
                ownerLocalId = placement.rigOwnerLocalId,
                isAnimesh = placement.isRiggedAnimesh,
                decoded = decodedMesh,
                fallbackScaleZ = placement.fallbackScaleZ,
            ).orEmpty()
        } else {
            uploadOfflineStaticAttachmentFaces(
                faces = resolveOfflineStaticAttachmentFaces(obj = obj, loaded = loaded),
                uploadConsolidated = { faces -> Geometry.uploadConsolidatedStatic(engine, faces) },
            )
        }
        if (gpuFaces.isEmpty()) continue

        val transform = composeTrsMatrix(
            placement.position,
            placement.rotation,
            placement.scale.x,
            placement.scale.y,
            placement.scale.z,
        )

        for (gpuFace in gpuFaces) {
            val faceInputs = resolveOfflineAttachmentFaceInputs(
                obj = obj,
                faceIndex = gpuFace.faceIndex,
                scene = offlineScene,
                materials = loaded?.materials.orEmpty(),
                legacyMaterials = snapshot.legacyMaterials,
                defaultFaceAppearance = OfflineDressingRoomRenderer.DEFAULT_FACE_APPEARANCE,
            )
            val faceApp = faceInputs.faceApp
            val pbr = faceInputs.pbr
            val legacyMat = faceInputs.legacyMaterial
            val decision = resolveOfflineAttachmentFace(
                faceApp = faceApp,
                pbr = pbr,
                appearance = appearance,
                avatarObjectTextures = avatarObj.textures,
                decodedTextures = decodedTextures,
                allowLit = litMaterialSupported,
                bakedSlotTextures = snapshot.bakedSlotTextures,
                legacyMaterial = legacyMat,
                allowLitRefraction = renderProfile.screenSpaceRefractionEnabled &&
                    mats.primLitRefract != null &&
                    mats.primLitRefractThin != null,
                isRigged = isRigged,
            )
            if (decision.isHidden) {
                gpuFace.destroy(engine)
                continue
            }
            val effectivePbr = decision.effectivePbr
            val baseTex = decision.baseTextureId?.let { uploadedTextures.colorTexture(it) }
            val normalTex = decision.normalTextureId?.let { uploadedTextures.normalTexture(it) }
            val normalMapIsRg8 = normalTex != null &&
                uploadedTextures.normalTextureIsRg8(decision.normalTextureId)
            val mrTex = decision.mrTextureId?.let { uploadedTextures.linearTexture(it) }
            val occlusionTex = if (decision.occlusionTextureId != null && decision.occlusionTextureId == decision.mrTextureId) {
                mrTex
            } else {
                decision.occlusionTextureId?.let { uploadedTextures.linearTexture(it) }
            }
            val emissiveTex = decision.emissiveTextureId?.let { uploadedTextures.colorTexture(it) }
            val baseKhr = pbr?.textures?.get(TextureSlot.BASE_COLOR)?.let { pbr.transforms[TextureSlot.BASE_COLOR] }
            val normalKhr = normalTex?.let { effectivePbr?.transforms?.get(TextureSlot.NORMAL) }
            val mrKhr = mrTex?.let {
                if (pbr != null) {
                    pbr.transforms[TextureSlot.METALLIC_ROUGHNESS]
                } else {
                    effectivePbr?.legacySpecular?.specTransform
                }
            }
            val occlusionKhr = occlusionTex?.let { pbr?.transforms?.get(TextureSlot.OCCLUSION) }
            val emissiveKhr = emissiveTex?.let { pbr?.transforms?.get(TextureSlot.EMISSIVE) }
            val emissiveMask = decision.emissiveMask
            val legacyNormalUv = normalTex != null && decision.legacyNormalUv
            val baseNeedsSrgbDecode = baseTex != null &&
                uploadedTextures.colorTextureRequiresShaderSrgbDecode(decision.baseTextureId)
            val emissiveNeedsSrgbDecode = emissiveTex != null &&
                uploadedTextures.colorTextureRequiresShaderSrgbDecode(decision.emissiveTextureId)
            val doubleSided = effectivePbr?.doubleSided ?: false
            val mi = when (decision.shader) {
                WorldRenderOptimization.FilamentFaceShader.HIDDEN -> {
                    gpuFace.destroy(engine)
                    continue
                }

                WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
                    if (decision.useBomSkinSubsurface && isAvatarSkinSubsurfaceAllowed(mats, masked = true)) {
                        mats.faceAvatarSkinSubsurfaceMasked(
                            app = faceApp,
                            texture = baseTex,
                            pbr = effectivePbr,
                            khr = baseKhr,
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
                        )
                    } else {
                        mats.faceLitMasked(
                            app = faceApp,
                            texture = baseTex,
                            pbr = effectivePbr,
                            khr = baseKhr,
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
                        )
                    }

                WorldRenderOptimization.FilamentFaceShader.BLEND_LIT ->
                    mats.faceLitBlend(
                        app = faceApp,
                        texture = baseTex,
                        pbr = effectivePbr,
                        khr = baseKhr,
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

                WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
                    mats.faceLitRefract(
                        app = faceApp,
                        texture = baseTex,
                        pbr = effectivePbr,
                        khr = baseKhr,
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
                        khr = baseKhr,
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
                    if (decision.useBomSkinSubsurface && isAvatarSkinSubsurfaceAllowed(mats, masked = false)) {
                        mats.faceAvatarSkinSubsurface(
                            app = faceApp,
                            texture = baseTex,
                            pbr = effectivePbr,
                            khr = baseKhr,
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
                    } else {
                        mats.faceLit(
                            app = faceApp,
                            texture = baseTex,
                            pbr = effectivePbr,
                            khr = baseKhr,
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
                    }

                WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK ->
                    mats.face(
                        app = faceApp,
                        texture = baseTex,
                        blend = false,
                        light = lighting,
                        doubleSided = doubleSided,
                        outputLinear = postProcessingSupported,
                        pbr = effectivePbr,
                        khr = baseKhr,
                        masked = true,
                        cutoff = decision.resolvedAlpha.alphaCutoff,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                        emissiveTexture = emissiveTex,
                        emissiveKhr = emissiveKhr,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                    )

                WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND ->
                    mats.face(
                        app = faceApp,
                        texture = baseTex,
                        blend = true,
                        light = lighting,
                        doubleSided = doubleSided,
                        outputLinear = postProcessingSupported,
                        pbr = effectivePbr,
                        khr = baseKhr,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                        emissiveTexture = emissiveTex,
                        emissiveKhr = emissiveKhr,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                    )

                WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE ->
                    mats.face(
                        app = faceApp,
                        texture = baseTex,
                        blend = false,
                        light = lighting,
                        doubleSided = doubleSided,
                        outputLinear = postProcessingSupported,
                        pbr = effectivePbr,
                        khr = baseKhr,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                        emissiveTexture = emissiveTex,
                        emissiveKhr = emissiveKhr,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                    )
            }
            val shadowFlags = resolveStudioFaceShadowFlags(decision.shader)
            addRenderableFace(
                sc = sc,
                gpuFace = gpuFace,
                mi = mi,
                transform = transform,
                castShadows = shadowFlags.castShadows,
                receiveShadows = shadowFlags.receiveShadows,
            )
        }
    }
    reclaimUnusedRetiredMaterials()
}

internal fun OfflineDressingRoomRenderer.reclaimUnusedRetiredMaterials() {
    val mats = materials ?: return
    val rm = engine.renderableManager
    val activeNativeObjects = HashSet<Long>(drawnEntities.size * 2)
    collectActiveRenderableMaterialHandles(
        entities = drawnEntities,
        out = activeNativeObjects,
        instanceOf = rm::getInstance,
        primitiveCountOf = rm::getPrimitiveCount,
        materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
    )
    val _ = mats.reclaimUnusedRetired(activeNativeObjects)
}

internal fun OfflineDressingRoomRenderer.addRenderableFace(
    sc: Scene,
    gpuFace: GpuFace,
    mi: com.google.android.filament.MaterialInstance,
    transform: FloatArray,
    castShadows: Boolean = false,
    receiveShadows: Boolean = false,
) {
    val entity = EntityManager.get().create()
    val bounds = Box(0f, 0f, 0f, 2f, 2f, 2f)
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
    val ti = tm.getInstance(entity)
    if (ti != 0) {
        tm.setTransform(ti, transform)
    }
    sc.addEntity(entity)
    val _ = drawnEntities.add(entity)
    val _ = drawnFaces.add(gpuFace)
}
