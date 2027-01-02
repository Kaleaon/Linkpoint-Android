package app.linkpoint.viewer.world

import android.util.Log
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.packSplitClearcoatRg
import app.linkpoint.viewer.world.shared.packSplitSheenRgba
import com.google.android.filament.Box
import com.google.android.filament.EntityManager
import com.google.android.filament.LightManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private data class VisibleStudioPrimFaceEntry(
    val sourceIndex: Int,
    val meshFace: MeshFace,
    val faceApp: FaceAppearance,
    val pbr: ResolvedPbr?,
    val resolvedMaterial: BuildStudioFaceMaterialResolution,
    val decision: BuildStudioFaceDecision,
)

internal fun OfflineBuildStudioRenderer.clearPrimScene() {
    val sc = scene
    val em = EntityManager.get()
    for (uploaded in uploadedPrimsByLocalId.values) {
        for (face in uploaded.faces) {
            sc?.remove(face.entity)
            engine.destroyEntity(face.entity)
            em.destroy(face.entity)
            face.gpuFace.destroy(engine)
        }
    }
    uploadedPrimsByLocalId.clear()
    val lm = engine.lightManager
    for (lightEntity in primLightEntities) {
        sc?.remove(lightEntity)
        lm.destroy(lightEntity)
        engine.destroyEntity(lightEntity)
        em.destroy(lightEntity)
    }
    primLightEntities.clear()
    primLightEntitiesByLocalId.clear()
}

internal fun OfflineBuildStudioRenderer.currentLighting(): Lighting = Lighting(
    lightDir = floatArrayOf(
        -lightingPreset.keyDirection[0],
        -lightingPreset.keyDirection[1],
        -lightingPreset.keyDirection[2],
    ),
    lightColor = lightingPreset.keyColor,
    ambient = lightingPreset.ambientSh,
)

internal fun OfflineBuildStudioRenderer.effectiveGridKey(): String = OfflineDressingRoomAssetLoader.resolveGridCacheKey(
    snapshotGridKey = "",
    fallbackGridKey = gridKey,
    gridCacheKeyResolver = gridCacheKeyResolver,
)

internal fun OfflineBuildStudioRenderer.lookupCachedBaseMaterial(materialId: UUID): GltfMaterial? = assetResolver.peekBaseMaterial(materialId)

internal fun OfflineBuildStudioRenderer.prioritizedDrawnPrims(): List<SimObject> = selectBuildStudioPrimsForUpload(
    scene = session.scene,
    selectedLocalIds = session.selectedLocalIds,
    cameraTarget = cameraState.target,
    deviceTier = deviceTier,
)

internal fun OfflineBuildStudioRenderer.scheduleAsyncAssetResolution() {
    if (destroyed) return
    val job = assetResolver.scheduleResolution(
        scope = loadScope,
        objects = prioritizedDrawnPrims(),
        onResolved = { summary ->
            if (destroyed) return@scheduleResolution
            if (summary.sculptsResolved > 0) {
                session.pickingSupport.clearSculptFaceCache()
            }
            sceneGeometryDirty = true
            framePacer.markDirty(started = started, destroyed = destroyed)
            if (summary.materialsResolved > 0) {
                scheduleCachedTextureLoads()
            }
        },
    )
    assetResolutionJob = replaceBuildStudioAssetResolutionJob(
        previousJob = assetResolutionJob,
        nextJob = job,
    )
}

internal fun OfflineBuildStudioRenderer.resolveOfflinePbr(obj: SimObject, faceIdx: Int): ResolvedPbr? {
    val baseId = obj.materialIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID }
    val override = session.scene.overridesFor(obj.localId)?.get(faceIdx)
    if (baseId == null && override == null) return null
    val baseMat = baseId?.let(::lookupCachedBaseMaterial)
    return ResolvedPbr.resolve(baseMat, override)
}

internal fun OfflineBuildStudioRenderer.destroyUploadedPrim(localId: Long, sc: Scene?) {
    val existing = uploadedPrimsByLocalId.remove(localId) ?: return
    val em = EntityManager.get()
    for (face in existing.faces) {
        sc?.remove(face.entity)
        engine.destroyEntity(face.entity)
        em.destroy(face.entity)
        face.gpuFace.destroy(engine)
    }
}

internal fun OfflineBuildStudioRenderer.rebuildSinglePrim(localId: Long) {
    val sc = scene ?: return
    val mats = materials ?: return
    val obj = session.scene.get(localId)
    destroyUploadedPrim(localId, sc)
    if (obj == null || obj.isAvatar) return
    val (worldPos, worldRot) = session.scene.worldTransform(obj) ?: (obj.position to obj.rotation)
    uploadStudioPrim(
        sc = sc,
        mats = mats,
        lighting = currentLighting(),
        obj = obj,
        worldPos = worldPos,
        worldRot = worldRot,
    )
}

internal fun OfflineBuildStudioRenderer.uploadStudioPrim(
    sc: Scene,
    mats: Materials,
    lighting: Lighting,
    obj: SimObject,
    worldPos: Vec3,
    worldRot: Quat,
) {
    val transform = composeOfflineStudioPrimTransform(worldPos, worldRot, obj.scale)
    val unprojectedFaces = buildOfflineStudioUnprojectedPrimFaces(
        obj = obj,
        worldRot = worldRot,
        peekMesh = assetResolver::peekMesh,
        peekSculpt = assetResolver::peekSculpt,
        peekEditableMesh = editableMeshProvider,
    )
    if (unprojectedFaces.isEmpty()) return

    val mirrorMask = Geometry.mirrorMask(obj.scale.x, obj.scale.y, obj.scale.z)
    val planarKey = PlanarUvProjector.cacheKey(obj.textures, obj.scale)
    val flexibleRotationKey = canonicalFlexibleRotationKey(obj.flexible, worldRot)
    val faces = PlanarUvProjector.applyIfNeeded(unprojectedFaces, obj.scale, obj.textures)
    val uploadedFaces = ArrayList<UploadedStudioPrimFace<GpuFace>>(faces.size)
    val legacyMaterials = session.scene.localLegacyMaterialsFor(obj.localId)
    val allowExtendedPbr = isBuildStudioExtendedPbrEnabled(
        deviceTier = deviceTier,
        allowLit = litMaterialSupported,
    )
    val allowLitRefraction = (appliedRenderProfile ?: initialRenderProfile).screenSpaceRefractionEnabled &&
        mats.primLitRefract != null &&
        mats.primLitRefractThin != null
    val visibleEntries = ArrayList<VisibleStudioPrimFaceEntry>(faces.size)
    faces.forEachIndexed { idx, meshFace ->
        if (meshFace.vertexCount <= 0 || meshFace.indices.isEmpty()) return@forEachIndexed
        val faceIdx = if (meshFace.faceIndex >= 0) meshFace.faceIndex else idx
        val faceApp = resolveOfflineStudioFaceAppearance(obj, faceIdx)
        val pbr = resolveOfflinePbr(obj, faceIdx)
        val legacyMat = legacyMaterials?.get(faceIdx)
        val resolvedMaterial = resolveBuildStudioFaceMaterial(
            faceApp = faceApp,
            pbr = pbr,
            legacyMaterial = legacyMat,
            allowExtendedPbr = allowExtendedPbr,
        )
        val baseTexId = resolvedMaterial.baseTextureId
        val meta = baseTexId?.let { textureBudgetController.metadataFor(it) }
        val decision = resolveBuildStudioFaceDecision(
            faceApp = faceApp,
            textureHasAlpha = meta?.hasAlpha == true,
            textureFullyTransparent = meta?.isFullyTransparent == true,
            allowLit = litMaterialSupported,
            pbrAlphaMode = pbr?.alphaMode,
            pbrAlphaCutoff = pbr?.alphaCutoff ?: BUILD_STUDIO_ALPHA_MASK_CUTOFF,
            pbrBaseColorAlpha = pbr?.baseColor?.getOrElse(3) { 1f } ?: 1f,
            transmissionFactor = pbr?.transmissionFactor ?: 0f,
            allowLitRefraction = allowLitRefraction,
            isUnlit = pbr?.unlit == true,
            legacyAlphaMode = resolvedMaterial.legacyAlphaMode,
            legacyAlphaCutoff = resolvedMaterial.legacyAlphaCutoff,
            thicknessFactor = pbr?.thicknessFactor ?: 0f,
            isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(obj.pcode, faceIdx),
        )
        if (decision.isHidden) return@forEachIndexed
        val _ = visibleEntries.add(
            VisibleStudioPrimFaceEntry(
                sourceIndex = idx,
                meshFace = meshFace,
                faceApp = faceApp,
                pbr = pbr,
                resolvedMaterial = resolvedMaterial,
                decision = decision,
            ),
        )
    }
    if (visibleEntries.isEmpty()) return

    val gpuFaces = uploadStudioPrimFaces(
        meshFaces = visibleEntries.map { it.meshFace },
        isFlexible = obj.flexible != null,
        uploadConsolidated = { meshFaces -> Geometry.uploadConsolidatedStatic(engine, meshFaces) },
        uploadPerFace = { meshFace -> Geometry.upload(engine, meshFace) },
    )
    if (gpuFaces.size != visibleEntries.size) {
        for (gpuFace in gpuFaces) {
            gpuFace.destroy(engine)
        }
        return
    }
    val splitTargetDim = DressingRoomTextureBudget.forDeviceTier(deviceTier).maxTextureDim.coerceAtLeast(64)
    visibleEntries.forEachIndexed { entryIdx, entry ->
        val idx = entry.sourceIndex
        val faceApp = entry.faceApp
        val pbr = entry.pbr
        val resolvedMaterial = entry.resolvedMaterial
        val decision = entry.decision
        val baseTexId = resolvedMaterial.baseTextureId
        val gpuFace = gpuFaces[entryIdx]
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
        val baseNeedsSrgbDecode = baseTex != null &&
            textureBudgetController.colorTextureRequiresShaderSrgbDecode(baseTexId)
        val emissiveNeedsSrgbDecode = emissiveTex != null &&
            textureBudgetController.colorTextureRequiresShaderSrgbDecode(resolvedMaterial.emissiveTextureId)
        val extendedPbrBinding = resolveBuildStudioExtendedPbrBinding(
            plan = resolvedMaterial.extendedPbr,
            shader = decision.shader,
            deviceTier = deviceTier,
            allowLit = litMaterialSupported,
            colorRequiresShaderSrgbDecode = textureBudgetController.colorRequiresShaderSrgbDecode,
            colorTexture = textureBudgetController::colorTexture,
            linearTexture = textureBudgetController::linearTexture,
            normalTexture = textureBudgetController::normalTexture,
            normalTextureIsRg8 = textureBudgetController::normalTextureIsRg8,
            targetMaxDimension = splitTargetDim,
            packedClearcoat = { key ->
                splitClearcoatGpuCache.peek(key)?.let { entry ->
                    BuildStudioPackedTexture(
                        texture = entry.texture,
                        outputTransform = entry.outputTransform,
                    )
                }
            },
            packedSheen = { key ->
                splitSheenGpuCache.peek(key)?.let { entry ->
                    BuildStudioPackedTexture(
                        texture = entry.texture,
                        outputTransform = entry.outputTransform,
                        requiresShaderSrgbDecode = entry.requiresShaderSrgbDecode,
                    )
                }
            },
        )
        val mi = buildMaterialInstance(
            mats = mats,
            faceApp = faceApp,
            decision = decision,
            baseTex = baseTex,
            baseNeedsSrgbDecode = baseNeedsSrgbDecode,
            lighting = lighting,
            pbr = pbr,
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
            emissiveNeedsSrgbDecode = emissiveNeedsSrgbDecode,
            occlusionTex = occlusionTex,
            occlusionKhr = occlusionKhr,
            extendedPbr = extendedPbrBinding,
        )
        val shadowFlags = resolveStudioFaceShadowFlags(decision.shader)
        val entity = createRenderableEntity(
            sc = sc,
            gpuFace = gpuFace,
            mi = mi,
            transform = transform,
            bounds = gpuFace.bounds,
            castShadows = shadowFlags.castShadows,
            receiveShadows = shadowFlags.receiveShadows,
        )
        val unprojectedFace = unprojectedFaces[idx]
        val retainedUnprojected = if (
            planarKey != null &&
            PlanarUvProjector.isPlanar(obj.textures?.face(unprojectedFace.faceIndex))
        ) {
            unprojectedFace
        } else {
            null
        }
        val _ = uploadedFaces.add(
            UploadedStudioPrimFace(
                entity = entity,
                gpuFace = gpuFace,
                faceIndex = unprojectedFace.faceIndex,
                unprojectedFace = retainedUnprojected,
            ),
        )
    }
    if (uploadedFaces.isNotEmpty()) {
        uploadedPrimsByLocalId[obj.localId] = UploadedStudioPrim(
            localId = obj.localId,
            mirrorMask = mirrorMask,
            planarUvCacheKey = planarKey,
            faces = uploadedFaces,
            flexibleRotationKey = flexibleRotationKey,
        )
    }
}

internal fun OfflineBuildStudioRenderer.rebuildPrimScene() {
    val sc = scene ?: return
    val mats = materials ?: return
    appliedCoreLitMaterialGeneration = mats.coreLitMaterialGeneration
    clearPrimScene()

    val lighting = currentLighting()
    val objects = prioritizedDrawnPrims()
    for (obj in objects) {
        val (worldPos, worldRot) = session.scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        uploadStudioPrim(
            sc = sc,
            mats = mats,
            lighting = lighting,
            obj = obj,
            worldPos = worldPos,
            worldRot = worldRot,
        )
    }
    rebuildPrimLights(sc, objects)
    reclaimUnusedRetiredMaterials()
}

internal fun OfflineBuildStudioRenderer.rebuildPrimLights(sc: Scene, objects: List<SimObject>) {
    val specs = resolveOfflineStudioLights(
        scene = session.scene,
        objects = objects,
        selectedLocalIds = session.selectedLocalIds,
        cameraPos = cameraState.eyePosition(),
        deviceTier = deviceTier,
    )
    if (specs.isEmpty()) return
    val em = EntityManager.get()
    for (spec in specs) {
        val entity = em.create()
        val builder = if (spec.isSpot) {
            LightManager.Builder(LightManager.Type.SPOT)
        } else {
            LightManager.Builder(LightManager.Type.POINT)
        }
        builder.position(spec.position.x, spec.position.y, spec.position.z)
            .color(spec.colorR, spec.colorG, spec.colorB)
            .intensityCandela(spec.intensityCandela)
            .falloff(spec.falloff)
            .castShadows(false)
        if (spec.isSpot) {
            val dir = spec.direction ?: Vec3(0f, 0f, -1f)
            builder.direction(dir.x, dir.y, dir.z)
                .spotLightCone(spec.spotInner, spec.spotOuter)
        }
        builder.build(engine, entity)
        sc.addEntity(entity)
        primLightEntitiesByLocalId[spec.localId] = entity
        val _ = primLightEntities.add(entity)
    }
}

internal fun OfflineBuildStudioRenderer.reclaimUnusedRetiredMaterials() {
    val mats = materials ?: return
    val rm = engine.renderableManager
    var primEntityCount = 0
    for (uploaded in uploadedPrimsByLocalId.values) {
        primEntityCount += uploaded.faces.size
    }
    val activePrimEntities = ArrayList<Int>(primEntityCount)
    for (uploaded in uploadedPrimsByLocalId.values) {
        for (face in uploaded.faces) {
            val _ = activePrimEntities.add(face.entity)
        }
    }
    val activeNativeObjects = HashSet<Long>(
        (activePrimEntities.size + floorGrid.entities.size + arrayGhostOverlayRenderer.activeEntityCount + sitTargetGhostOverlayRenderer.activeEntityCount) * 2,
    )
    collectActiveRenderableMaterialHandles(
        entities = activePrimEntities,
        out = activeNativeObjects,
        instanceOf = rm::getInstance,
        primitiveCountOf = rm::getPrimitiveCount,
        materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
    )
    collectActiveRenderableMaterialHandles(
        entities = floorGrid.entities,
        out = activeNativeObjects,
        instanceOf = rm::getInstance,
        primitiveCountOf = rm::getPrimitiveCount,
        materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
    )
    arrayGhostOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)
    sitTargetGhostOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)
    val _ = mats.reclaimUnusedRetired(activeNativeObjects)
}

internal fun OfflineBuildStudioRenderer.syncPrimTransformsInPlace() {
    val tm = engine.transformManager
    val lm = engine.lightManager
    val sc = scene
    val mats = materials
    val lighting = if (sc != null && mats != null) currentLighting() else null
    var rebuiltAnyPrim = false
    val _ = syncUploadedStudioPrimsInPlace(
        uploadedPrimsByLocalId = uploadedPrimsByLocalId,
        getObject = session.scene::get,
        worldTransformOf = { obj -> session.scene.worldTransform(obj) ?: (obj.position to obj.rotation) },
        setEntityTransform = { entity, transform ->
            val ti = tm.getInstance(entity)
            if (ti != 0) {
                tm.setTransform(ti, transform)
            }
        },
        updateFaceVertices = { gpuFace, projectedFace ->
            canUpdateStudioFaceVerticesInPlace(gpuFace.sharedBufferHandle != null) &&
                Geometry.updateVertices(engine, gpuFace, projectedFace) != null
        },
        rebuildSinglePrim = { localId, obj, worldPos, worldRot ->
            if (sc != null && mats != null && lighting != null) {
                destroyUploadedPrim(localId, sc)
                uploadStudioPrim(
                    sc = sc,
                    mats = mats,
                    lighting = lighting,
                    obj = obj,
                    worldPos = worldPos,
                    worldRot = worldRot,
                )
                rebuiltAnyPrim = true
            } else {
                sceneGeometryDirty = true
            }
        },
    )
    if (rebuiltAnyPrim) {
        reclaimUnusedRetiredMaterials()
    }
    for ((localId, lightEntity) in primLightEntitiesByLocalId) {
        val obj = session.scene.get(localId) ?: continue
        val (worldPos, worldRot) = session.scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        val li = lm.getInstance(lightEntity)
        if (li != 0) {
            lm.setPosition(li, worldPos.x, worldPos.y, worldPos.z)
            if (obj.lightImage?.isSpotlight == true) {
                val dir = worldRot.rotate(Vec3(0f, 0f, -1f)).normalized()
                lm.setDirection(li, dir.x, dir.y, dir.z)
            }
        }
    }
}

internal fun OfflineBuildStudioRenderer.buildMaterialInstance(
    mats: Materials,
    faceApp: FaceAppearance,
    decision: BuildStudioFaceDecision,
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
): MaterialInstance = when (decision.shader) {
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
        decision = decision,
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

internal fun OfflineBuildStudioRenderer.createRenderableEntity(
    sc: Scene,
    gpuFace: GpuFace,
    mi: MaterialInstance,
    transform: FloatArray,
    bounds: Box,
    castShadows: Boolean = false,
    receiveShadows: Boolean = false,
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
    val ti = tm.getInstance(entity)
    if (ti != 0) {
        tm.setTransform(ti, transform)
    }
    sc.addEntity(entity)
    return entity
}

internal fun OfflineBuildStudioRenderer.scheduleCachedTextureLoads() {
    if ((assetCacheManager == null && localAssetStore == null) || destroyed) return
    val allowLitRefraction = (appliedRenderProfile ?: initialRenderProfile).screenSpaceRefractionEnabled &&
        materials?.primLitRefract != null &&
        materials?.primLitRefractThin != null
    val requiredUsages = collectActiveBuildStudioTextureUsages(
        objects = prioritizedDrawnPrims(),
        overridesForObject = session.scene::overridesFor,
        baseMaterialLookup = ::lookupCachedBaseMaterial,
        legacyMaterialsForObject = session.scene::localLegacyMaterialsFor,
        deviceTier = deviceTier,
        allowLit = litMaterialSupported,
        allowLitRefraction = allowLitRefraction,
        particlePreviewOverride = particlePreviewOverride,
    )
    activeRequiredUsages = requiredUsages
    activeRequiredColorSpaces = LinkedHashMap<UUID, Set<TextureColorSpace>>(requiredUsages.size).apply {
        for ((id, usages) in requiredUsages) {
            put(id, usages.mapTo(LinkedHashSet(usages.size), ::studioTextureColorSpace))
        }
    }
    val activeTextureIds = LinkedHashSet(requiredUsages.keys)
    val evictedUnreferenced = textureBudgetController.evictUnreferenced(
        activeTextureIds = activeTextureIds,
        flushAndWait = {
            flushFilamentEngineBounded(
                timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                flushAndWait = { ns -> engine.flushAndWait(ns) },
                onTimeout = { waitedNanos ->
                    Log.w(
                        OfflineBuildStudioRenderer.TAG,
                        "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio unreferenced texture eviction; deferring texture teardown",
                    )
                },
            )
        },
        onBeforeDestroyTexture = { tex ->
            particleDelegate.onBeforeDestroyTexture(tex)
            materials?.onBeforeDestroyTexture(tex, null)
        },
        destroyTexture = { tex ->
            engine.destroyTexture(tex)
        },
    )
    if (evictedUnreferenced > 0) {
        reclaimUnusedRetiredMaterials()
    }
    textureBudgetController.clearAttemptsForMissingUsages(requiredUsages)
    val currentTier = deviceTier
    val evictedForPriority = textureBudgetController.evictLowerPriorityForMissingUsages(
        prioritizedTextureIds = activeTextureIds,
        deviceTier = currentTier,
        requiredUsages = requiredUsages,
        flushAndWait = {
            flushFilamentEngineBounded(
                timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                flushAndWait = { ns -> engine.flushAndWait(ns) },
                onTimeout = { waitedNanos ->
                    Log.w(
                        OfflineBuildStudioRenderer.TAG,
                        "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio priority texture eviction; deferring texture teardown",
                    )
                },
            )
        },
        onBeforeDestroyTexture = { tex ->
            particleDelegate.onBeforeDestroyTexture(tex)
            materials?.onBeforeDestroyTexture(tex, null)
        },
        destroyTexture = { tex ->
            engine.destroyTexture(tex)
        },
    )
    if (evictedForPriority > 0) {
        reclaimUnusedRetiredMaterials()
        sceneGeometryDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
    }
    textureLoadQueue.pruneUnreferenced(activeTextureIds)
    textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)

    val missingIds = textureBudgetController.selectMissingIdsToLoadForUsages(
        activeTextureIds = activeTextureIds,
        deviceTier = currentTier,
        requiredUsages = requiredUsages,
    )
    if (missingIds.isNotEmpty()) {
        val _ = textureLoadQueue.enqueuePrioritized(missingIds)
    }
    if (!textureLoadQueue.isBatchRunning) {
        launchNextTextureLoadBatch()
    }
    scheduleSplitExtendedPbrPacks(allowLitRefraction = allowLitRefraction)
}

internal fun OfflineBuildStudioRenderer.isLitRefractionAllowed(): Boolean = (appliedRenderProfile ?: initialRenderProfile).screenSpaceRefractionEnabled &&
    materials?.primLitRefract != null &&
    materials?.primLitRefractThin != null

internal fun OfflineBuildStudioRenderer.scheduleSplitExtendedPbrPacks(allowLitRefraction: Boolean = isLitRefractionAllowed()) {
    val cache = assetCacheManager
    val localStore = localAssetStore
    if ((cache == null && localStore == null) || destroyed) return
    var initialAllowLitRefraction: Boolean? = allowLitRefraction
    splitExtendedPackScheduler.schedule(
        scope = loadScope,
        gridKey = ::effectiveGridKey,
        isDestroyed = { destroyed },
        isExtendedPbrEnabled = {
            isBuildStudioExtendedPbrEnabled(deviceTier = deviceTier, allowLit = litMaterialSupported)
        },
        collectActiveKeys = {
            val currentTier = deviceTier
            val budget = DressingRoomTextureBudget.forDeviceTier(currentTier)
            val targetMax = budget.maxTextureDim.coerceAtLeast(64)
            val useLitRefraction = initialAllowLitRefraction ?: isLitRefractionAllowed()
            initialAllowLitRefraction = null
            val activeSplitKeys = collectActiveBuildStudioSplitExtendedPbrKeys(
                objects = prioritizedDrawnPrims(),
                targetMaxDimension = targetMax,
                overridesForObject = session.scene::overridesFor,
                baseMaterialLookup = ::lookupCachedBaseMaterial,
                deviceTier = currentTier,
                allowLit = litMaterialSupported,
                allowLitRefraction = useLitRefraction,
            )
            val _ = attemptedSplitClearcoatKeys.retainAll(activeSplitKeys.clearcoatKeys)
            val _ = attemptedSplitSheenKeys.retainAll(activeSplitKeys.sheenKeys)
            activeSplitKeys
        },
        isClearcoatMissing = { key ->
            key !in attemptedSplitClearcoatKeys && splitClearcoatGpuCache.peek(key) == null
        },
        isSheenMissing = { key ->
            key !in attemptedSplitSheenKeys && splitSheenGpuCache.peek(key) == null
        },
        packWork = { missingClearcoat, missingSheen, effectiveGrid ->
            val budget = DressingRoomTextureBudget.forDeviceTier(deviceTier)
            val targetMax = budget.maxTextureDim.coerceAtLeast(64)
            val maxSourcePixels = budget.maxSourcePixels.coerceAtLeast(1L)
            val decodedCache = HashMap<UUID, TextureData?>()
            fun decodeOnce(id: UUID): TextureData? = decodedCache.getOrPut(id) {
                decodeBuildStudioTexture(
                    id = id,
                    targetMax = targetMax,
                    maxSourcePixels = maxSourcePixels,
                    localAssetStore = localStore,
                    assetCacheManager = cache,
                    effectiveGrid = effectiveGrid,
                )
            }
            val packedClearcoat = LinkedHashMap<SplitClearcoatKey, PackedClearcoatResult>(missingClearcoat.size)
            for (key in missingClearcoat) {
                val ccTex = decodeOnce(key.clearcoatTextureId) ?: continue
                val roughTex = if (key.clearcoatRoughnessTextureId == key.clearcoatTextureId) {
                    ccTex
                } else {
                    decodeOnce(key.clearcoatRoughnessTextureId) ?: continue
                }
                packSplitClearcoatRg(
                    clearcoatData = ccTex,
                    clearcoatRoughnessData = roughTex,
                    clearcoatTransform = key.clearcoatTransform,
                    clearcoatRoughnessTransform = key.clearcoatRoughnessTransform,
                    maxDimension = key.targetMaxDimension,
                )?.let { packedClearcoat[key] = it }
            }
            val packedSheen = LinkedHashMap<SplitSheenKey, PackedSheenResult>(missingSheen.size)
            for (key in missingSheen) {
                val colorTex = decodeOnce(key.sheenColorTextureId) ?: continue
                val roughTex = if (key.sheenRoughnessTextureId == key.sheenColorTextureId) {
                    colorTex
                } else {
                    decodeOnce(key.sheenRoughnessTextureId) ?: continue
                }
                packSplitSheenRgba(
                    sheenColorData = colorTex,
                    sheenRoughnessData = roughTex,
                    sheenColorTransform = key.sheenColorTransform,
                    sheenRoughnessTransform = key.sheenRoughnessTransform,
                    maxDimension = key.targetMaxDimension,
                )?.let { packedSheen[key] = it }
            }
            BuildStudioSplitExtendedPbrPackBatch(
                packedClearcoat = packedClearcoat,
                packedSheen = packedSheen,
            )
        },
        onClearcoatAttempted = { key ->
            val _ = attemptedSplitClearcoatKeys.add(key)
        },
        onSheenAttempted = { key ->
            val _ = attemptedSplitSheenKeys.add(key)
        },
        uploadClearcoat = { key, packed ->
            splitClearcoatGpuCache.getOrUpload(key, packed) != null
        },
        uploadSheen = { key, packed ->
            splitSheenGpuCache.getOrUpload(key, packed) != null
        },
        onUploadedAny = {
            reclaimUnusedRetiredMaterials()
            sceneGeometryDirty = true
            framePacer.markDirty(started = started, destroyed = destroyed)
        },
    )
}

internal fun OfflineBuildStudioRenderer.launchNextTextureLoadBatch() {
    val cache = assetCacheManager
    val localStore = localAssetStore
    if ((cache == null && localStore == null) || destroyed) return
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
    val effectiveGrid = effectiveGridKey()
    val capabilities = studioUploadCapabilities
    textureLoadJob = loadScope.launch {
        var batchCompleted = false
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
                decodeBuildStudioTexture(
                    id = id,
                    targetMax = targetMax,
                    maxSourcePixels = maxSourcePixels,
                    localAssetStore = localStore,
                    assetCacheManager = cache,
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
                batchCompleted = true
                textureLoadJob = null
                if (commitResult.uploadedCount > 0) {
                    trimCoordinator.onTexturesUploaded()
                    sceneGeometryDirty = true
                    framePacer.markDirty(started = started, destroyed = destroyed)
                }
                if (!destroyed && commitResult.shouldLaunchNextBatch) {
                    launchNextTextureLoadBatch()
                } else if (!destroyed && textureLoadQueue.hasPending) {
                    scheduleCachedTextureLoads()
                }
            }
        } finally {
            if (!batchCompleted) {
                textureLoadQueue.releaseBatch(batch)
            }
        }
    }
}
