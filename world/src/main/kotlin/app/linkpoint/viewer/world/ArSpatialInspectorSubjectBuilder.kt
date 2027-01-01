package app.linkpoint.viewer.world

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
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
    for (prim in prims) {
        val transform = composeTrsMatrix(
            prim.localPosition,
            prim.localRotation,
            prim.scale.x,
            prim.scale.y,
            prim.scale.z,
        )
        val primMesh = PrimVolume.build(prim.params)
        if (primMesh.faces.isEmpty()) continue
        primMesh.faces.forEachIndexed { faceIdx, meshFace ->
            val faceApp = prim.textures?.face(faceIdx) ?: DEFAULT_AR_INSPECTOR_FACE_APPEARANCE
            val texId = faceApp.textureId.takeIf { it != FaceAppearance.NULL_ID }
            val meta = texId?.let { textureBudgetController.metadataFor(it) }
            val decision = resolveBuildStudioFaceDecision(
                faceApp = faceApp,
                textureHasAlpha = meta?.hasAlpha == true,
                textureFullyTransparent = meta?.isFullyTransparent == true,
                allowLit = litMaterialSupported,
            )
            if (decision.isHidden) return@forEachIndexed
            val effectiveShader = resolveArInspectorFaceShader(
                shader = decision.shader,
                allowScreenSpaceRefraction = profile.screenSpaceRefractionEnabled,
                allowLitBlend = profile.allowLitBlend,
            )
            val gpuFace = Geometry.upload(engine, meshFace)
            val baseTex = texId?.let { textureBudgetController.colorTexture(it) }
            val baseNeedsSrgb = baseTex != null &&
                textureBudgetController.colorTextureRequiresShaderSrgbDecode(texId)
            val mi = buildMaterialInstance(mats, faceApp, decision, effectiveShader, baseTex, baseNeedsSrgb, lighting)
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
    val transform = composeTrsMatrix(
        normalized.translationOffset,
        Quat.IDENTITY,
        1f,
        1f,
        1f,
    )
    val allowShadows = renderProfile.shadowsEnabled && litMaterialSupported
    for (face in normalized.faces) {
        if (face.vertexCount == 0 || face.indices.isEmpty()) continue
        val gpuFace = Geometry.upload(engine, face)
        val mi = if (litMaterialSupported) {
            mats.faceLit(
                app = DEFAULT_AR_INSPECTOR_MESH_APPEARANCE,
                texture = null,
                baseTextureRequiresShaderSrgbDecode = false,
            )
        } else {
            mats.face(
                app = DEFAULT_AR_INSPECTOR_MESH_APPEARANCE,
                texture = null,
                blend = false,
                light = lighting,
                doubleSided = true,
                outputLinear = postProcessingSupported,
            )
        }
        val entity = createSubjectEntity(
            sc = sc,
            gpuFace = gpuFace,
            mi = mi,
            transform = transform,
            bounds = gpuFace.bounds,
            castShadows = allowShadows,
            receiveShadows = allowShadows,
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
): MaterialInstance = when (effectiveShader) {
    WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
        mats.faceLitMasked(
            app = faceApp,
            texture = baseTex,
            cutoff = decision.resolvedAlpha.alphaCutoff,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )

    WorldRenderOptimization.FilamentFaceShader.BLEND_LIT ->
        mats.faceLitBlend(
            app = faceApp,
            texture = baseTex,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )

    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
        mats.faceLitRefract(
            app = faceApp,
            texture = baseTex,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )

    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT ->
        mats.faceLitRefractThin(
            app = faceApp,
            texture = baseTex,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )

    WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT ->
        mats.faceLit(
            app = faceApp,
            texture = baseTex,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )

    WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK ->
        mats.face(
            app = faceApp,
            texture = baseTex,
            blend = false,
            light = lighting,
            doubleSided = true,
            outputLinear = postProcessingSupported,
            masked = true,
            cutoff = decision.resolvedAlpha.alphaCutoff,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )

    WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND ->
        mats.face(
            app = faceApp,
            texture = baseTex,
            blend = true,
            light = lighting,
            doubleSided = true,
            outputLinear = postProcessingSupported,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        )

    WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
    WorldRenderOptimization.FilamentFaceShader.HIDDEN,
    -> mats.face(
        app = faceApp,
        texture = baseTex,
        blend = false,
        light = lighting,
        doubleSided = true,
        outputLinear = postProcessingSupported,
        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
    )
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
        .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, 0, gpuFace.indexCount)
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
    val caches = assetCacheManager ?: return
    val prims = when (subject) {
        is ArSpatialInspectorSubject.OfflineBuild -> subject.prims
        is ArSpatialInspectorSubject.WorldObject -> subject.prims
        is ArSpatialInspectorSubject.MeshUpload -> return
    }
    val ids = LinkedHashSet<UUID>()
    for (prim in prims) {
        val te = prim.textures ?: continue
        val defaultId = te.default.textureId
        if (defaultId != FaceAppearance.NULL_ID) {
            val _ = ids.add(defaultId)
        }
        for (faceIdx in 0 until MAX_PRIM_FACES) {
            val faceId = te.face(faceIdx).textureId
            if (faceId != FaceAppearance.NULL_ID) {
                val _ = ids.add(faceId)
            }
        }
    }
    if (ids.isEmpty()) return
    val missingIds = textureBudgetController.selectMissingIdsToLoad(
        activeTextureIds = ids,
        deviceTier = deviceTier,
    )
    if (missingIds.isNotEmpty()) {
        val _ = textureLoadQueue.enqueue(missingIds)
    }
    if (!textureLoadQueue.isBatchRunning) {
        launchTextureBatch(caches)
    }
}

internal fun ArSpatialInspectorRenderer.launchTextureBatch(caches: AssetCacheManager) {
    if (destroyed || textureLoadJob?.isActive == true) return
    val currentTier = deviceTier
    val remainingSlots = textureBudgetController.remainingTextureSlots(currentTier)
    val remainingBytes = textureBudgetController.remainingDecodedBytes(currentTier)
    if (remainingSlots <= 0 || remainingBytes <= 0L) {
        textureLoadQueue.clearPending()
        return
    }
    val batch = textureLoadQueue.startNextBatch() ?: return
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
            val preparedMap = LinkedHashMap<DressingRoomTextureKey, TextureData>()
            val missedIds = ArrayList<UUID>()
            val targetMax = budget.maxTextureDim.coerceAtLeast(64)
            var preparedBytes = 0L
            for (id in batch.ids) {
                if (preparedMap.size >= remainingSlots || preparedBytes >= remainingBytes) break
                val bytes = caches.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")
                if (bytes == null) {
                    val _ = missedIds.add(id)
                    continue
                }
                val prepared = try {
                    val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
                    val img = J2kDecoder.decode(
                        bytes = bytes,
                        discardLevels = discardLevels,
                        maxSourcePixels = budget.maxSourcePixels.coerceAtLeast(1L),
                    )
                    val sized = TextureOps.downsampleToMaxDimension(img, targetMax, TextureUsage.SRGB_COLOR)
                    val topDown = TextureOps.toTopDownRgba(sized)
                    val base = TextureData(
                        width = sized.width,
                        height = sized.height,
                        hasAlpha = topDown.hasAlpha,
                        levels = listOf(topDown.rgba),
                        isFullyTransparent = topDown.isFullyTransparent,
                        isTopDown = true,
                    )
                    prepareStudioTextureMipChain(
                        base = base,
                        usage = TextureUsage.SRGB_COLOR,
                        capabilities = capabilities,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                if (prepared == null) {
                    val _ = missedIds.add(id)
                    continue
                }
                val texBytes = TextureEviction.gpuBytes(prepared).coerceAtLeast(
                    prepared.levels.sumOf { it.size.toLong() },
                )
                if (texBytes <= 0L || preparedBytes + texBytes > remainingBytes) break
                preparedMap[DressingRoomTextureKey.forUsage(id, TextureUsage.SRGB_COLOR)] = prepared
                preparedBytes += texBytes
            }
            withContext(Dispatchers.Main) {
                if (destroyed || !textureLoadQueue.isActiveBatch(batch)) return@withContext
                val completedIds = LinkedHashSet<UUID>()
                for (id in missedIds) {
                    textureBudgetController.markAttempted(id)
                    val _ = completedIds.add(id)
                }
                var uploadedCount = 0
                if (preparedMap.isNotEmpty()) {
                    uploadedCount = textureBudgetController.commitPreparedTextures(
                        prepared = preparedMap,
                        deviceTier = deviceTier,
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
                    for (key in preparedMap.keys) {
                        if (textureBudgetController.colorTexture(key.id) != null) {
                            val _ = completedIds.add(key.id)
                        }
                    }
                }
                val _ = textureLoadQueue.completeBatch(batch, completedIds)
                completed = true
                textureLoadJob = null
                if (uploadedCount > 0) {
                    trimCoordinator.onTexturesUploaded()
                    subjectGeometryDirty = true
                }
                if (!destroyed && textureLoadQueue.hasPending) {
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
