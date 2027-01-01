package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.RegionWorldStore
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.AdjacentTerrainHeights
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.PreparedTerrainSliceKey
import app.linkpoint.viewer.world.TerrainEdgeStitcher
import app.linkpoint.viewer.world.TerrainLodPolicy
import app.linkpoint.viewer.world.TerrainPreparedSlice
import app.linkpoint.viewer.world.buildTerrainNormalMipChain
import app.linkpoint.viewer.world.reconcileTerrainPbrLayers
import app.linkpoint.viewer.world.releaseTerrainPbrArrays
import app.linkpoint.viewer.world.releaseUnusedSecondaryTerrainPbrArrays
import app.linkpoint.viewer.world.resampleRgba8Slice
import app.linkpoint.viewer.world.resolveTerrainSrgbUseFlag
import app.linkpoint.viewer.world.shared.MultiRegionRenderPolicy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

internal fun GlesEnvironmentPasses.lastTerrainUpdateNanosOrClock(): Long = if (hasTerrainUpdateNanos) lastTerrainUpdateNanos else System.nanoTime()

internal fun GlesEnvironmentPasses.releaseSecondaryTerrainPbrArrayTextures() {
    releaseUnusedSecondaryTerrainPbrArrays(
        state = terrainPbrState,
        uploader = terrainPbrUploader,
        pbrEnabled = false,
        rebindNormalDefault = {},
        rebindMrDefault = {},
        rebindEmissiveDefault = {},
        resetNormalUse = {},
        resetMrUse = {},
        resetOcclusionUse = {},
        resetEmissiveUse = {},
        retireTexture = { texId -> terrainArrayGlOps.deleteTexture(texId) },
    )
}

/**
 * Three-tier terrain memory trim:
 * - [MemoryTrimTier.MODERATE]: release staging buffers and CPU slice caches; keep all 4 PBR
 *   arrays and `waterTerrainHeightTex` resident.
 * - [MemoryTrimTier.NORMAL]: release staging/CPU caches, detach and delete secondary PBR
 *   arrays (`normalArrayTex`, `mrArrayTex`, `emissiveArrayTex`), and start a bounded
 *   suppression cooldown so active frames do not immediately re-upload them.
 * - [MemoryTrimTier.AGGRESSIVE]: clear cooldown, release all 4 ES 3.0 PBR arrays, and
 *   release `waterTerrainHeightTex`.
 */
@JvmOverloads
internal fun GlesEnvironmentPasses.trimTerrainMemoryImpl(
    tier: MemoryTrimTier,
    nowNanos: Long = lastTerrainUpdateNanosOrClock(),
) {
    releaseTerrainStagingBuffers()
    when (tier) {
        MemoryTrimTier.MODERATE -> Unit

        MemoryTrimTier.NORMAL -> {
            if (useTerrainPbrArrays) {
                releaseSecondaryTerrainPbrArrayTextures()
                secondaryTrimCooldown.activate(nowNanos)
            }
        }

        MemoryTrimTier.AGGRESSIVE -> {
            secondaryTrimCooldown.clear()
            if (useTerrainPbrArrays) {
                releaseTerrainPbrArrayTextures()
            }
            releaseWaterTerrainHeightTexture()
        }
    }
}

/**
 * Release ES 3.0 terrain PBR `GL_TEXTURE_2D_ARRAY` handles, staging buffers, CPU slices,
 * layer state, and slice caches so live texture/material flushes drop stale PBR terrain
 * data and re-upload fresh slices on the next [updateTerrain] pass. Safe no-op on ES 2.0 /
 * software OpenGL ES where [useTerrainPbrArrays] is false.
 */

internal fun GlesEnvironmentPasses.resetTerrainPbrCachesImpl() {
    secondaryTrimCooldown.clear()
    if (!useTerrainPbrArrays) return
    releaseTerrainPbrArrayTextures()
    terrainSliceCache.reset()
    terrainPbrUploader.trimStagingPool()
    terrainPbrUploader.clearCpuSlices()
    terrainPbrState.clearAll { textures.touch(it) }
}

/**
 * Release terrain PBR texture arrays and reset layer/slice state on region change so stale
 * slices from the previous region are not retained across teleports.
 */

internal fun GlesEnvironmentPasses.resetTerrainForRegionChangeImpl() {
    secondaryTrimCooldown.clear()
    releaseTerrainStagingBuffers()
    resetTerrainPbrCaches()
    resetEs2TerrainDetailSlots(touchTextures = true)
    releaseWaterTerrainHeightTexture()
    destroyNeighborTerrains()
}

internal class GlesNeighborTerrain(
    val updater: GlesTerrainChunkUpdater<GlesMeshBuffer>,
    var compTex: Int = 0,
    var compTexSize: Int = 0,
    var compUploadBuffer: ByteBuffer? = null,
) {
    fun destroy() {
        updater.destroy()
        if (compTex != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(compTex), 0)
            compTex = 0
        }
        compTexSize = 0
        compUploadBuffer = null
    }

    fun handleContextLost() {
        updater.handleContextLost()
        compTex = 0
        compTexSize = 0
        compUploadBuffer = null
    }
}

internal fun GlesEnvironmentPasses.destroyNeighborTerrains() {
    for (nt in neighborTerrains.values) {
        nt.destroy()
    }
    neighborTerrains.clear()
}

internal fun GlesEnvironmentPasses.createNeighborTerrain(): GlesNeighborTerrain {
    var holder: GlesNeighborTerrain? = null
    val sink = object : GlesTerrainChunkSink<GlesMeshBuffer> {
        override fun chunkVertexCount(chunk: GlesMeshBuffer): Int = chunk.vertexCount

        override fun chunkIndexCount(chunk: GlesMeshBuffer): Int = chunk.indexCount

        override fun updateChunkVertices(chunk: GlesMeshBuffer, face: MeshFace): Boolean = GlesGeometryBuilder.updateStaticVertices(
            chunk,
            face,
            scratchPool = terrainUploadPool,
        )

        override fun uploadChunk(face: MeshFace): GlesMeshBuffer? = GlesGeometryBuilder.uploadStatic(
            face,
            dynamicUsage = true,
            isEs3 = isEs3,
            scratchPool = terrainUploadPool,
        )

        override fun destroyChunk(chunk: GlesMeshBuffer) {
            chunk.destroy()
        }

        override fun uploadComposition(
            size: Int,
            bytes: ByteArray,
            rect: TerrainComposition.DirtyRect,
            fullUpload: Boolean,
        ): Boolean {
            val nt = holder ?: return false
            return uploadNeighborTerrainComposition(nt, size, bytes, rect, fullUpload)
        }
    }
    val updater = GlesTerrainChunkUpdater(
        sink = sink,
        throttle = TerrainRebuildThrottle(),
        defaultStep = TerrainLodPolicy.STEP_MEDIUM,
    )
    return GlesNeighborTerrain(updater = updater).also { holder = it }
}

private fun GlesEnvironmentPasses.uploadNeighborTerrainComposition(
    nt: GlesNeighborTerrain,
    size: Int,
    bytes: ByteArray,
    rect: TerrainComposition.DirtyRect,
    fullUpload: Boolean,
): Boolean = uploadLuminanceCompositionTexture(
    currentTexId = nt.compTex,
    currentTexSize = nt.compTexSize,
    currentBuffer = nt.compUploadBuffer,
    size = size,
    bytes = bytes,
    rect = rect,
    fullUpload = fullUpload,
    glOps = terrainCompositionGlOps,
    setTexId = { nt.compTex = it },
    setTexSize = { nt.compTexSize = it },
    setBuffer = { nt.compUploadBuffer = it },
)

internal fun GlesEnvironmentPasses.updateNeighborTerrainsImpl(
    rootRegion: RegionInfo,
    rootHeightmap: Heightmap,
    worldRegions: RegionWorldStore,
    nowNanos: Long,
    camX: Float,
    camY: Float,
    camZ: Float,
    drawDistanceMeters: Float,
    effectiveLodFactor: Float,
    budgetTier: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier,
    maxChunksPerFrame: Int,
    batterySaverEnabled: Boolean = false,
    thermalThrottling: Boolean = false,
    gpuOverloaded: Boolean = false,
    memoryTrimSuppressed: Boolean = false,
) {
    val caps = MultiRegionRenderPolicy.resolveCaps(
        deviceTier = currentDeviceTier,
        budgetTier = budgetTier,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling,
        gpuOverloaded = gpuOverloaded,
        memoryTrimSuppressed = memoryTrimSuppressed,
    )
    if (caps.maxNeighborRegions <= 0) {
        if (neighborTerrains.isNotEmpty()) {
            destroyNeighborTerrains()
        }
        return
    }
    val entries = worldRegions.neighborEntries(excludeHandle = rootRegion.handle)
    val snapshots = TerrainEdgeStitcher.buildRegionSnapshots(
        rootHandle = rootRegion.handle,
        rootRegion = rootRegion,
        rootHeightmap = rootHeightmap,
        neighbors = entries,
    )
    val activeHandles = HashSet<Long>(8)
    val neighborBudget = (maxChunksPerFrame / 2).coerceAtLeast(1)
    for (entry in entries) {
        if (activeHandles.size >= caps.maxNeighborRegions) break
        val entryHeightmap = entry.heightmapOrNull ?: continue
        if (entryHeightmap.patchCount == 0) continue
        val offset = RegionWorldStore.computeOffsetMeters(rootRegion.handle, entry.handle)
        if (!MultiRegionRenderPolicy.isNeighborRegionWithinDrawDistance(
                offsetX = offset.dx,
                offsetY = offset.dy,
                sizeX = entry.regionSizeX,
                sizeY = entry.regionSizeY,
                camX = camX,
                camY = camY,
                drawDistanceMeters = drawDistanceMeters,
            )
        ) {
            continue
        }
        activeHandles += entry.handle
        val nt = neighborTerrains.getOrPut(entry.handle) { createNeighborTerrain() }
        val stitched = TerrainEdgeStitcher.resolveAdjacentHeights(
            targetHandle = entry.handle,
            targetSizeX = entry.regionSizeX,
            targetSizeY = entry.regionSizeY,
            candidates = snapshots,
        )
        val scaleX = (entry.regionSizeX.coerceAtLeast(256f)) / 256f
        val scaleY = (entry.regionSizeY.coerceAtLeast(256f)) / 256f
        val _ = nt.updater.update(
            h = entryHeightmap,
            info = entry.terrainInfo,
            gridX = entry.gridX,
            gridY = entry.gridY,
            nowNanos = nowNanos,
            step = TerrainLodPolicy.STEP_MEDIUM,
            maxChunksPerFrame = neighborBudget,
            camX = camX,
            camY = camY,
            camZ = camZ,
            effectiveLodFactor = effectiveLodFactor,
            budgetTier = budgetTier,
            minStep = TerrainLodPolicy.STEP_MEDIUM,
            offsetX = offset.dx,
            offsetY = offset.dy,
            scaleX = scaleX,
            scaleY = scaleY,
            neighbors = stitched,
        )
    }
    val it = neighborTerrains.entries.iterator()
    while (it.hasNext()) {
        val e = it.next()
        if (e.key !in activeHandles) {
            e.value.destroy()
            it.remove()
        }
    }
}

internal fun GlesEnvironmentPasses.ensureDefaultTerrainArrays() {
    if (!useTerrainPbrArrays) return
    val srgbDefault = terrainPbrFormatProfile.srgbHardwareDecode
    if (defaultDetailArrayTex == 0) {
        defaultDetailArrayTex = createSolidTerrainArrayTexture(255, 255, 255, 255, srgb = srgbDefault)
    }
    if (defaultNormalArrayTex == 0) {
        defaultNormalArrayTex = createSolidTerrainArrayTexture(128, 128, 255, 255, srgb = false)
    }
    if (defaultMrArrayTex == 0) {
        defaultMrArrayTex = createSolidTerrainArrayTexture(255, 255, 255, 255, srgb = false)
    }
    if (defaultEmissiveArrayTex == 0) {
        defaultEmissiveArrayTex = createSolidTerrainArrayTexture(255, 255, 255, 255, srgb = srgbDefault)
    }
}

internal fun GlesEnvironmentPasses.createSolidTerrainArrayTexture(
    r: Int,
    g: Int,
    b: Int,
    a: Int,
    srgb: Boolean,
): Int {
    val texId = terrainArrayGlOps.createArrayTexture(dim = 1, levels = 1, srgb = srgb)
    if (texId == 0) return 0
    val buf = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
    for (layer in 0..3) {
        val _ = buf.clear()
        val _ = buf.put(r.toByte())
        val _ = buf.put(g.toByte())
        val _ = buf.put(b.toByte())
        val _ = buf.put(a.toByte())
        val _ = buf.flip()
        terrainArrayGlOps.uploadSlice(texId, layer, level = 0, width = 1, height = 1, buffer = buf)
    }
    return texId
}

/**
 * Releases any resident ES 3.0 terrain PBR texture arrays and default fallback arrays.
 * Must be called while the EGL context is current; safe when unallocated.
 */

internal fun GlesEnvironmentPasses.releaseTerrainPbrArraysImpl() {
    releaseTerrainPbrArrayTextures()
    releaseDefaultTerrainArrays()
}

internal fun GlesEnvironmentPasses.releaseDefaultTerrainArrays() {
    if (defaultDetailArrayTex != 0) {
        terrainArrayGlOps.deleteTexture(defaultDetailArrayTex)
        defaultDetailArrayTex = 0
    }
    if (defaultNormalArrayTex != 0) {
        terrainArrayGlOps.deleteTexture(defaultNormalArrayTex)
        defaultNormalArrayTex = 0
    }
    if (defaultMrArrayTex != 0) {
        terrainArrayGlOps.deleteTexture(defaultMrArrayTex)
        defaultMrArrayTex = 0
    }
    if (defaultEmissiveArrayTex != 0) {
        terrainArrayGlOps.deleteTexture(defaultEmissiveArrayTex)
        defaultEmissiveArrayTex = 0
    }
}

internal fun GlesEnvironmentPasses.releaseTerrainPbrArrayTextures() {
    val detached = terrainPbrUploader.detachArrays()
    releaseTerrainPbrArrays(
        state = terrainPbrState,
        detailArray = detached.detail,
        normalArray = detached.normal,
        mrArray = detached.mr,
        emissiveArray = detached.emissive,
        rebindDetailDefault = {},
        rebindNormalDefault = {},
        rebindMrDefault = {},
        rebindEmissiveDefault = {},
        resetDetailUse = {},
        resetNormalUse = {},
        resetMrUse = {},
        resetOcclusionUse = {},
        resetEmissiveUse = {},
        retireTexture = { texId -> terrainArrayGlOps.deleteTexture(texId) },
    )
}

internal fun GlesEnvironmentPasses.resetEs2TerrainDetailSlots(touchTextures: Boolean) {
    for (i in 0..3) {
        if (touchTextures) {
            detailIds[i]?.let { textures.touch(it) }
        }
        detailGlIds[i] = 0
        detailApplied[i] = false
        detailIds[i] = null
        detailIsPreview[i] = false
        detailFlipY[i] = false
        val defFb = TerrainComposition.FALLBACK_COLORS[i]
        es2Fallbacks[i][0] = defFb[0]
        es2Fallbacks[i][1] = defFb[1]
        es2Fallbacks[i][2] = defFb[2]
        es2BaseColorFactors[i][0] = 1f
        es2BaseColorFactors[i][1] = 1f
        es2BaseColorFactors[i][2] = 1f
        es2EmissiveFactors[i].fill(0f)
    }
}

internal fun GlesEnvironmentPasses.resolveEs3TerrainPreparedSlice(
    id: UUID,
    format: TexturePixelFormat,
    usage: TextureUsage,
    expectedSliceBytes: Int,
): TerrainPreparedSlice? {
    if (!format.isCompressed) {
        val pooled = textures.peekPooledRgba8Level0(id)
        if (pooled != null) {
            val resampled = resampleRgba8Slice(
                srcRgba = pooled.rgba,
                srcWidth = pooled.width,
                srcHeight = pooled.height,
                dstDim = terrainPbrArrayDimension,
                flipVertical = !pooled.isTopDown,
                usage = usage,
            )
            if (resampled.size == expectedSliceBytes) {
                if (usage == TextureUsage.TANGENT_NORMAL) {
                    val mipLevels = buildTerrainNormalMipChain(
                        rgbaTopDown = resampled,
                        dim = terrainPbrArrayDimension,
                        blockCompressor = blockCompressor,
                    )
                    return TerrainPreparedSlice.Uncompressed(
                        dim = terrainPbrArrayDimension,
                        rgba = resampled,
                        mipLevels = mipLevels,
                    )
                }
                return TerrainPreparedSlice.Uncompressed(terrainPbrArrayDimension, resampled)
            }
        }
    }
    return terrainSliceCache.requestOrGetPrepared(id, format, usage, textures.textureFetcher)
        ?.also { prepared ->
            if (
                prepared is TerrainPreparedSlice.Compressed ||
                prepared is TerrainPreparedSlice.UncompressedMipChain
            ) {
                val _ = uploadedTerrainPreparedKeys.add(
                    PreparedTerrainSliceKey(id, null, format, usage),
                )
            } else {
                uploadedTerrainSliceIds += id
            }
        }
}

internal fun GlesEnvironmentPasses.resolveEs3TerrainCompositedMrSlice(
    mrId: UUID?,
    occId: UUID,
    format: TexturePixelFormat,
    expectedSliceBytes: Int,
): TerrainPreparedSlice? {
    if (!format.isCompressed) {
        return resolveEs3TerrainPreparedSlice(occId, format, TextureUsage.LINEAR_DATA, expectedSliceBytes)
    }
    return terrainSliceCache.requestOrGetCompositedMr(mrId, occId, format, textures.textureFetcher)
        ?.also { prepared ->
            if (prepared is TerrainPreparedSlice.Compressed) {
                val _ = uploadedTerrainPreparedKeys.add(
                    PreparedTerrainSliceKey(mrId, occId, format, TextureUsage.LINEAR_DATA),
                )
            } else {
                uploadedTerrainSliceIds += occId
            }
        }
}

internal fun GlesEnvironmentPasses.updateTerrainImpl(
    h: Heightmap,
    info: TerrainInfo?,
    gridX: Int,
    gridY: Int,
    nowNanos: Long,
    step: Int = if (useTerrainPbrArrays) TerrainLodPolicy.STEP_FULL else TerrainLodPolicy.STEP_MEDIUM,
    resolveMaterialBaseColor: ((UUID) -> UUID?)? = null,
    maxChunksPerFrame: Int = GlesTerrainChunkUpdater.DEFAULT_MAX_CHUNKS_PER_FRAME,
    camX: Float = Float.NaN,
    camY: Float = Float.NaN,
    camZ: Float = Float.NaN,
    effectiveLodFactor: Float = Float.NaN,
    budgetTier: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier =
        app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier.FULL,
    minStep: Int = if (useTerrainPbrArrays) TerrainLodPolicy.STEP_FULL else TerrainLodPolicy.STEP_MEDIUM,
    requestMaterial: ((UUID) -> Unit)? = null,
    peekMaterial: ((UUID) -> GltfMaterial?)? = null,
    pbrEnabled: Boolean = true,
    textureCapabilityUrl: String? = null,
    useTriplanar: Boolean = terrainTriplanarEnabled,
    triplanarFadeStartMeters: Float = terrainTriplanarFadeStartMeters,
    triplanarFadeEndMeters: Float = terrainTriplanarFadeEndMeters,
    rlvaCameraTextureOverride: app.linkpoint.core.tools.RlvaCameraTextureOverride? = null,
    offsetX: Float = 0f,
    offsetY: Float = 0f,
    scaleX: Float = 1f,
    scaleY: Float = 1f,
    neighbors: AdjacentTerrainHeights? = null,
) {
    terrainTriplanarEnabled = useTerrainPbrArrays && useTriplanar
    val (effectiveFadeStart, effectiveFadeEnd) = app.linkpoint.viewer.world.sanitizeTerrainTriplanarFade(
        enabled = terrainTriplanarEnabled,
        fadeStartMeters = triplanarFadeStartMeters,
        fadeEndMeters = triplanarFadeEndMeters,
    )
    terrainTriplanarFadeStartMeters = effectiveFadeStart
    terrainTriplanarFadeEndMeters = effectiveFadeEnd
    lastTerrainUpdateNanos = nowNanos
    hasTerrainUpdateNanos = true
    if (useTerrainPbrArrays) {
        if (textureCapabilityUrl != lastTerrainTextureCapabilityUrl) {
            lastTerrainTextureCapabilityUrl = textureCapabilityUrl
            terrainSliceCache.clearRetryBackoffs()
        }
        if (info != null) {
            val allowSecondaryMaps =
                !secondaryTrimCooldown.isSuppressed(nowNanos) &&
                    !app.linkpoint.viewer.world.shouldSuppressRlvaSecondaryMaps(rlvaCameraTextureOverride, isHud = false)
            val expectedSliceBytes = terrainPbrArrayDimension * terrainPbrArrayDimension * 4
            val srgbFormat = terrainPbrFormatProfile.srgbFormat
            val normalFormat = terrainPbrFormatProfile.normalFormat
            val mrFormat = terrainPbrFormatProfile.mrFormat
            uploadedTerrainSliceIds.clear()
            uploadedTerrainPreparedKeys.clear()
            try {
                reconcileTerrainPbrLayers<TerrainPreparedSlice>(
                    info = info,
                    state = terrainPbrState,
                    pbrEnabled = pbrEnabled,
                    allowSecondaryMaps = allowSecondaryMaps,
                    rlvaCameraTextureOverride = rlvaCameraTextureOverride,
                    requestMaterial = { id -> requestMaterial?.invoke(id) },
                    peekMaterial = { id -> peekMaterial?.invoke(id) },
                    resolveDetailSlice = { id ->
                        resolveEs3TerrainPreparedSlice(id, srgbFormat, TextureUsage.SRGB_COLOR, expectedSliceBytes)
                    },
                    resolveNormalSlice = { id ->
                        resolveEs3TerrainPreparedSlice(id, normalFormat, TextureUsage.TANGENT_NORMAL, expectedSliceBytes)
                    },
                    resolveMrSlice = { id ->
                        resolveEs3TerrainPreparedSlice(id, mrFormat, TextureUsage.LINEAR_DATA, expectedSliceBytes)
                    },
                    resolveCompositedOcclusionSlice = { _, mrId, occId ->
                        resolveEs3TerrainCompositedMrSlice(mrId, occId, mrFormat, expectedSliceBytes)
                    },
                    resolveEmissiveSlice = { id ->
                        resolveEs3TerrainPreparedSlice(id, srgbFormat, TextureUsage.SRGB_COLOR, expectedSliceBytes)
                    },
                    uploadDetailSlice = { slot, prepared -> terrainPbrUploader.uploadDetailPreparedSlice(slot, prepared) },
                    uploadNormalSlice = { slot, prepared -> terrainPbrUploader.uploadNormalPreparedSlice(slot, prepared) },
                    uploadMrSlice = { slot, prepared -> terrainPbrUploader.uploadMrPreparedSlice(slot, prepared) },
                    uploadOcclusionSlice = { slot, prepared -> terrainPbrUploader.uploadOcclusionPreparedSlice(slot, prepared) },
                    uploadEmissiveSlice = { slot, prepared -> terrainPbrUploader.uploadEmissivePreparedSlice(slot, prepared) },
                    updateDetailUse = {},
                    updateNormalUse = {},
                    updateMrUse = {},
                    updateOcclusionUse = {},
                    updateEmissiveUse = {},
                    updateFallbackColor = { _, _, _, _ -> },
                    updateBaseColorFactor = { _, _, _, _ -> },
                    updateEmissiveFactor = { _, _, _, _ -> },
                    updateRoughnessFactors = {},
                    updateMetallicFactors = {},
                    updateNormalScales = {},
                    updateOcclusionStrengths = {},
                    updateBaseTransform = { _, _ -> },
                    updateBaseOffsets = {},
                    updateNormalTransform = { _, _ -> },
                    updateNormalOffsets = {},
                    updateMrTransform = { _, _ -> },
                    updateMrOffsets = {},
                    updateOcclusionTransform = { _, _ -> },
                    updateOcclusionOffsets = {},
                    updateEmissiveTransform = { _, _ -> },
                    updateEmissiveOffsets = {},
                    onUnbindTexture = { textures.touch(it) },
                    hasMrCompanionSlice = { slot -> terrainPbrUploader.hasMrRgbSlice(slot) },
                    hasOcclusionCompanionSlice = { slot -> terrainPbrUploader.hasOccAlphaSlice(slot) },
                )
                terrainSliceCache.evictAll(uploadedTerrainSliceIds)
                terrainSliceCache.evictPrepared(uploadedTerrainPreparedKeys)
            } finally {
                uploadedTerrainSliceIds.clear()
                uploadedTerrainPreparedKeys.clear()
            }
            releaseUnusedSecondaryTerrainPbrArrays(
                state = terrainPbrState,
                uploader = terrainPbrUploader,
                pbrEnabled = pbrEnabled && allowSecondaryMaps,
                rebindNormalDefault = {},
                rebindMrDefault = {},
                rebindEmissiveDefault = {},
                resetNormalUse = {},
                resetMrUse = {},
                resetOcclusionUse = {},
                resetEmissiveUse = {},
                retireTexture = { texId -> terrainArrayGlOps.deleteTexture(texId) },
            )
            terrainPbrUploader.flushDirtyMipmaps()
        }
    } else if (info != null) {
        resolveGlesEs2TerrainLayers(
            info = info,
            pbrEnabled = pbrEnabled,
            requestMaterial = requestMaterial,
            peekMaterial = peekMaterial,
            resolveMaterialBaseColor = resolveMaterialBaseColor,
            outDetailIds = resolvedDetailIdsScratch,
            outFallbacks = es2Fallbacks,
            outBaseColorFactors = es2BaseColorFactors,
            outEmissiveFactors = es2EmissiveFactors,
            rlvaCameraTextureOverride = rlvaCameraTextureOverride,
        )
        reconcileGlesTerrainDetailSlots(
            detailTextureIds = resolvedDetailIdsScratch,
            detailGlIds = detailGlIds,
            detailApplied = detailApplied,
            detailIds = detailIds,
            detailIsPreview = detailIsPreview,
            resolveTexture = { id ->
                textures.get(id, targetMaxDimension = terrainPbrArrayDimension)?.let { it.glId to it.isPreviewMip }
            },
            detailFlipY = detailFlipY,
            resolveTopDown = { id -> textures.peekResident(id)?.isTopDown == true },
            onUnbindTexture = { textures.touch(it) },
        )
    }
    val hadTerrain = terrainChunkUpdater.isReady
    val uploadedChunks =
        terrainChunkUpdater.update(
            h = h,
            info = info,
            gridX = gridX,
            gridY = gridY,
            nowNanos = nowNanos,
            step = step,
            maxChunksPerFrame = maxChunksPerFrame,
            camX = camX,
            camY = camY,
            camZ = camZ,
            effectiveLodFactor = effectiveLodFactor,
            budgetTier = budgetTier,
            minStep = minStep,
            offsetX = offsetX,
            offsetY = offsetY,
            scaleX = scaleX,
            scaleY = scaleY,
            neighbors = neighbors,
        )
    if (uploadedChunks > 0 || (hadTerrain && !terrainChunkUpdater.isReady)) {
        shadowCacheValid = false
    }
    updateWaterTerrainHeightTexture(h)
}

internal fun GlesEnvironmentPasses.drawTerrainImpl(
    program: GlesProgram?,
    viewProj: FloatArray,
    lighting: Lighting,
    cameraPos: FloatArray,
    aurora: AuroraAtmosphereFrame,
    linearOutput: Boolean = false,
    frustumCuller: FrustumCuller? = null,
    maxDrawDistance: Float = Float.POSITIVE_INFINITY,
    uboReady: Boolean = false,
    lightCount: Int = 0,
    lightPosRange: FloatArray? = null,
    lightColorInt: FloatArray? = null,
    projectors: List<GlesActiveProjector> = emptyList(),
    projectorBuffers: GlesProjectorUniformBuffers? = null,
    counters: GlesFrameCounters? = null,
    skyIbl: GlesSkyIblManager? = null,
    iblAmbiance: Float = 1f,
    waterClipZ: Float = GlesUniformBuffers.NO_WATER_CLIP_Z,
    suppressUnderwaterCamFog: Boolean = false,
) {
    if (!isTerrainReady || program == null) return
    GLES20.glDisable(GLES20.GL_CULL_FACE)
    program.use()
    GLES20.glUniform1f(program.uniform("uTileScale"), 256f / TerrainComposition.DETAIL_TILE_METRES)
    if (!program.usesFrameUbo || !uboReady) {
        GLES20.glUniformMatrix4fv(program.uniform("uViewProj"), 1, false, viewProj, 0)
        GLES20.glUniform3fv(program.uniform("uLightDir"), 1, lighting.lightDir, 0)
        GLES20.glUniform3fv(program.uniform("uLightColor"), 1, lighting.lightColor, 0)
        GLES20.glUniform3fv(program.uniform("uAmbientColor"), 1, lighting.ambient, 0)
        GLES20.glUniform3fv(program.uniform("uFogColor"), 1, aurora.skyFogHorizonColor, 0)
        GLES20.glUniform1f(program.uniform("uFogDensity"), aurora.skyFogDensity)
        GLES20.glUniform1f(program.uniform("uFogHeightFalloff"), aurora.skyFogHeightFalloff)
        GLES20.glUniform3fv(program.uniform("uFogInscatterColor"), 1, aurora.fogInscatterColor, 0)
        GLES20.glUniform1f(program.uniform("uWaterHeight"), lighting.waterHeight)
        GlesWaterPlanarReflectionPass.uploadWaterClipUniform(program, waterClipZ)
        GLES20.glUniform3fv(program.uniform("uWaterFogColor"), 1, lighting.fogColor, 0)
        GLES20.glUniform1f(program.uniform("uWaterFogDensity"), lighting.fogDensity)
        GLES20.glUniform1f(program.uniform("uWaterFogKS"), lighting.fogKS)
        program.uniform("uSuppressUnderwaterCamFog").takeIf { it >= 0 }?.let {
            GLES20.glUniform1f(it, if (suppressUnderwaterCamFog) 1f else 0f)
        }
        GLES20.glUniform3fv(program.uniform("uCameraPos"), 1, cameraPos, 0)
        val clampedLights = lightCount.coerceIn(0, GlesShaderCatalog.MAX_POINT_LIGHTS_ES2)
        program.uniform("uLightCount").takeIf { it >= 0 }?.let { GLES20.glUniform1i(it, clampedLights) }
        if (clampedLights > 0 && lightPosRange != null && lightColorInt != null) {
            program.uniform("uLightPosRange").takeIf { it >= 0 }?.let { GLES20.glUniform4fv(it, clampedLights, lightPosRange, 0) }
            program.uniform("uLightColorInt").takeIf { it >= 0 }?.let { GLES20.glUniform4fv(it, clampedLights, lightColorInt, 0) }
        }
    }

    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (terrainCompTex != 0) terrainCompTex else textures.whiteTextureId)
    GLES20.glUniform1i(program.uniform("uComposition"), 0)

    if (useTerrainPbrArrays) {
        ensureDefaultTerrainArrays()
        val detailArray = terrainPbrUploader.detailArrayTex?.takeIf { it != 0 } ?: defaultDetailArrayTex
        val normalArray = terrainPbrUploader.normalArrayTex?.takeIf { it != 0 } ?: defaultNormalArrayTex
        val mrArray = terrainPbrUploader.mrArrayTex?.takeIf { it != 0 } ?: defaultMrArrayTex
        val emissiveArray = terrainPbrUploader.emissiveArrayTex?.takeIf { it != 0 } ?: defaultEmissiveArrayTex

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, detailArray)
        GLES20.glUniform1i(program.uniform("uDetailArray"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, normalArray)
        GLES20.glUniform1i(program.uniform("uNormalArray"), 2)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, mrArray)
        GLES20.glUniform1i(program.uniform("uMrArray"), 3)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, emissiveArray)
        GLES20.glUniform1i(program.uniform("uEmissiveArray"), 4)

        val srgbHardwareDecode = terrainPbrFormatProfile.srgbHardwareDecode
        GLES20.glUniform4f(
            program.uniform("uDetailUse"),
            resolveTerrainSrgbUseFlag(terrainPbrState.detailApplied[0], srgbHardwareDecode),
            resolveTerrainSrgbUseFlag(terrainPbrState.detailApplied[1], srgbHardwareDecode),
            resolveTerrainSrgbUseFlag(terrainPbrState.detailApplied[2], srgbHardwareDecode),
            resolveTerrainSrgbUseFlag(terrainPbrState.detailApplied[3], srgbHardwareDecode),
        )
        GLES20.glUniform4f(
            program.uniform("uNormalUse"),
            if (terrainPbrState.normalApplied[0]) 1f else 0f,
            if (terrainPbrState.normalApplied[1]) 1f else 0f,
            if (terrainPbrState.normalApplied[2]) 1f else 0f,
            if (terrainPbrState.normalApplied[3]) 1f else 0f,
        )
        GLES20.glUniform4f(
            program.uniform("uMrUse"),
            if (terrainPbrState.mrApplied[0]) 1f else 0f,
            if (terrainPbrState.mrApplied[1]) 1f else 0f,
            if (terrainPbrState.mrApplied[2]) 1f else 0f,
            if (terrainPbrState.mrApplied[3]) 1f else 0f,
        )
        val occUse = terrainPbrState.appliedOcclusionUse
        GLES20.glUniform4f(program.uniform("uOcclusionUse"), occUse[0], occUse[1], occUse[2], occUse[3])
        GLES20.glUniform4f(
            program.uniform("uEmissiveUse"),
            resolveTerrainSrgbUseFlag(terrainPbrState.emissiveApplied[0], srgbHardwareDecode),
            resolveTerrainSrgbUseFlag(terrainPbrState.emissiveApplied[1], srgbHardwareDecode),
            resolveTerrainSrgbUseFlag(terrainPbrState.emissiveApplied[2], srgbHardwareDecode),
            resolveTerrainSrgbUseFlag(terrainPbrState.emissiveApplied[3], srgbHardwareDecode),
        )
        for (i in 0..3) {
            val fb = terrainPbrState.appliedFallbacks[i]
            GLES20.glUniform3f(program.uniform("uFallback$i"), fb[0], fb[1], fb[2])
            val bcf = terrainPbrState.appliedBaseColorFactors[i]
            GLES20.glUniform3f(program.uniform("uBaseColorFactor$i"), bcf[0], bcf[1], bcf[2])
            val ef = terrainPbrState.appliedEmissiveFactors[i]
            GLES20.glUniform3f(program.uniform("uEmissiveFactor$i"), ef[0], ef[1], ef[2])
            val bxf = terrainPbrState.appliedBaseTransforms[i]
            GLES20.glUniform4f(program.uniform("uBaseXform$i"), bxf.m00, bxf.m01, bxf.m10, bxf.m11)
            val nxf = terrainPbrState.appliedNormalTransforms[i]
            GLES20.glUniform4f(program.uniform("uNormalXform$i"), nxf.m00, nxf.m01, nxf.m10, nxf.m11)
            val mxf = terrainPbrState.appliedMrTransforms[i]
            GLES20.glUniform4f(program.uniform("uMrXform$i"), mxf.m00, mxf.m01, mxf.m10, mxf.m11)
            val oxf = terrainPbrState.appliedOcclusionTransforms[i]
            GLES20.glUniform4f(program.uniform("uOcclusionXform$i"), oxf.m00, oxf.m01, oxf.m10, oxf.m11)
            val exf = terrainPbrState.appliedEmissiveTransforms[i]
            GLES20.glUniform4f(program.uniform("uEmissiveXform$i"), exf.m00, exf.m01, exf.m10, exf.m11)
        }
        val r = terrainPbrState.appliedRoughness
        GLES20.glUniform4f(program.uniform("uRoughnessFactors"), r[0], r[1], r[2], r[3])
        val m = terrainPbrState.appliedMetallic
        GLES20.glUniform4f(program.uniform("uMetallicFactors"), m[0], m[1], m[2], m[3])
        val ns = terrainPbrState.appliedNormalScale
        GLES20.glUniform4f(program.uniform("uNormalScales"), ns[0], ns[1], ns[2], ns[3])
        val os = terrainPbrState.appliedOcclusionStrength
        GLES20.glUniform4f(program.uniform("uOcclusionStrengths"), os[0], os[1], os[2], os[3])

        val bXfs = terrainPbrState.appliedBaseTransforms
        GLES20.glUniform4f(program.uniform("uBaseOffset01"), bXfs[0].offsetU, bXfs[0].offsetV, bXfs[1].offsetU, bXfs[1].offsetV)
        GLES20.glUniform4f(program.uniform("uBaseOffset23"), bXfs[2].offsetU, bXfs[2].offsetV, bXfs[3].offsetU, bXfs[3].offsetV)
        val nXfs = terrainPbrState.appliedNormalTransforms
        GLES20.glUniform4f(program.uniform("uNormalOffset01"), nXfs[0].offsetU, nXfs[0].offsetV, nXfs[1].offsetU, nXfs[1].offsetV)
        GLES20.glUniform4f(program.uniform("uNormalOffset23"), nXfs[2].offsetU, nXfs[2].offsetV, nXfs[3].offsetU, nXfs[3].offsetV)
        val mXfs = terrainPbrState.appliedMrTransforms
        GLES20.glUniform4f(program.uniform("uMrOffset01"), mXfs[0].offsetU, mXfs[0].offsetV, mXfs[1].offsetU, mXfs[1].offsetV)
        GLES20.glUniform4f(program.uniform("uMrOffset23"), mXfs[2].offsetU, mXfs[2].offsetV, mXfs[3].offsetU, mXfs[3].offsetV)
        val oXfs = terrainPbrState.appliedOcclusionTransforms
        GLES20.glUniform4f(program.uniform("uOcclusionOffset01"), oXfs[0].offsetU, oXfs[0].offsetV, oXfs[1].offsetU, oXfs[1].offsetV)
        GLES20.glUniform4f(program.uniform("uOcclusionOffset23"), oXfs[2].offsetU, oXfs[2].offsetV, oXfs[3].offsetU, oXfs[3].offsetV)
        val eXfs = terrainPbrState.appliedEmissiveTransforms
        GLES20.glUniform4f(program.uniform("uEmissiveOffset01"), eXfs[0].offsetU, eXfs[0].offsetV, eXfs[1].offsetU, eXfs[1].offsetV)
        GLES20.glUniform4f(program.uniform("uEmissiveOffset23"), eXfs[2].offsetU, eXfs[2].offsetV, eXfs[3].offsetU, eXfs[3].offsetV)
        GLES20.glUniform1f(program.uniform("uUseTriplanar"), if (terrainTriplanarEnabled) 1f else 0f)
        val triFadeLoc = program.uniform("uTriplanarFadeParams")
        if (triFadeLoc >= 0) {
            GLES20.glUniform2f(triFadeLoc, terrainTriplanarFadeStartMeters, terrainTriplanarFadeEndMeters)
        }

        uploadGlesSunShadowUniforms(
            program = program,
            textureUnit = 5,
            shadowActive = shadowActiveThisFrame && shadowDepthTex != 0,
            shadowMapTexId = resolveBoundShadowMapTexId(),
            nearLightViewProj = shadowLightViewProj,
            farLightViewProj = shadowLightViewProjFar,
            atlasWidth = shadowMapAtlasWidth,
            tileSize = shadowSize,
            cascadeCount = shadowCascadeCount,
            nearTexelWorld = shadowNearTexelWorld,
            farTexelWorld = shadowFarTexelWorld,
        )
        val linearOutLoc = program.uniform("uLinearOutput")
        if (linearOutLoc >= 0) {
            GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
        }
        if (projectorBuffers != null) {
            uploadGlesProjectorUniforms(
                program = program,
                projectors = projectors,
                buffers = projectorBuffers,
                firstTextureUnit = 6,
                whiteTextureId = textures.whiteTextureId,
            )
        } else {
            val projCountLoc = program.uniform("uProjCount")
            if (projCountLoc >= 0) GLES20.glUniform1i(projCountLoc, 0)
        }
        GlesSkyIblManager.bindTerrainIbl(skyIbl, program, iblAmbiance)
    } else {
        for (i in 0..3) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1 + i)
            val glId = if (detailApplied[i] && detailGlIds[i] != 0) detailGlIds[i] else textures.whiteTextureId
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glId)
            GLES20.glUniform1i(program.uniform("uDetail$i"), 1 + i)
            val fb = es2Fallbacks[i]
            GLES20.glUniform3f(program.uniform("uFallback$i"), fb[0], fb[1], fb[2])
            val bcf = es2BaseColorFactors[i]
            GLES20.glUniform3f(program.uniform("uBaseColorFactor$i"), bcf[0], bcf[1], bcf[2])
            val ef = es2EmissiveFactors[i]
            GLES20.glUniform3f(program.uniform("uEmissiveFactor$i"), ef[0], ef[1], ef[2])
        }
        GLES20.glUniform4f(
            program.uniform("uDetailUse"),
            if (detailApplied[0]) 1f else 0f,
            if (detailApplied[1]) 1f else 0f,
            if (detailApplied[2]) 1f else 0f,
            if (detailApplied[3]) 1f else 0f,
        )
        GLES20.glUniform4f(
            program.uniform("uDetailFlipY"),
            if (detailApplied[0] && detailGlIds[0] != 0 && detailFlipY[0]) 1f else 0f,
            if (detailApplied[1] && detailGlIds[1] != 0 && detailFlipY[1]) 1f else 0f,
            if (detailApplied[2] && detailGlIds[2] != 0 && detailFlipY[2]) 1f else 0f,
            if (detailApplied[3] && detailGlIds[3] != 0 && detailFlipY[3]) 1f else 0f,
        )
    }
    val camX = if (cameraPos.size >= 3) cameraPos[0] else Float.NaN
    val camY = if (cameraPos.size >= 3) cameraPos[1] else Float.NaN
    val camZ = if (cameraPos.size >= 3) cameraPos[2] else Float.NaN
    terrainChunkUpdater.forEachChunk { chunk ->
        if (isGlesTerrainChunkVisible(
                boundsCenter = chunk.boundsCenter,
                boundsHalfExtents = chunk.boundsHalfExtents,
                cameraX = camX,
                cameraY = camY,
                cameraZ = camZ,
                frustumCuller = frustumCuller,
                maxDrawDistance = maxDrawDistance,
            )
        ) {
            GlesGeometryBuilder.drawMesh(program, chunk)
            counters?.recordIndexedTriangles(chunk.indexCount)
        }
    }
    if (neighborTerrains.isNotEmpty()) {
        for (nt in neighborTerrains.values) {
            if (!nt.updater.isReady) continue
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (nt.compTex != 0) nt.compTex else textures.whiteTextureId)
            nt.updater.forEachChunk { chunk ->
                if (isGlesTerrainChunkVisible(
                        boundsCenter = chunk.boundsCenter,
                        boundsHalfExtents = chunk.boundsHalfExtents,
                        cameraX = camX,
                        cameraY = camY,
                        cameraZ = camZ,
                        frustumCuller = frustumCuller,
                        maxDrawDistance = maxDrawDistance,
                    )
                ) {
                    GlesGeometryBuilder.drawMesh(program, chunk)
                    counters?.recordIndexedTriangles(chunk.indexCount)
                }
            }
        }
    }
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
}

internal fun GlesEnvironmentPasses.uploadTerrainComposition(
    size: Int,
    bytes: ByteArray,
    rect: TerrainComposition.DirtyRect,
    fullUpload: Boolean,
): Boolean = uploadLuminanceCompositionTexture(
    currentTexId = terrainCompTex,
    currentTexSize = terrainCompTexSize,
    currentBuffer = terrainCompUploadBuffer,
    size = size,
    bytes = bytes,
    rect = rect,
    fullUpload = fullUpload,
    glOps = terrainCompositionGlOps,
    setTexId = { terrainCompTex = it },
    setTexSize = { terrainCompTexSize = it },
    setBuffer = { terrainCompUploadBuffer = it },
)
