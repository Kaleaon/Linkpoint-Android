package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.RegionWorldStore
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSprite
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.AdjacentTerrainHeights
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.PreparedTerrainSliceKey
import app.linkpoint.viewer.world.TerrainEdgeStitcher
import app.linkpoint.viewer.world.TerrainLodPolicy
import app.linkpoint.viewer.world.TerrainPreparedSlice
import app.linkpoint.viewer.world.WeatherRenderer
import app.linkpoint.viewer.world.reconcileTerrainPbrLayers
import app.linkpoint.viewer.world.releaseTerrainPbrArrays
import app.linkpoint.viewer.world.releaseUnusedSecondaryTerrainPbrArrays
import app.linkpoint.viewer.world.resampleRgba8Slice
import app.linkpoint.viewer.world.resolveTerrainSrgbUseFlag
import app.linkpoint.viewer.world.shared.MultiRegionRenderPolicy
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Per-[DeviceTier] capacity limits for GLES particle, sky-beacon, and precipitation effect buffers.
 */
internal data class GlesEffectBufferCapacities(
    val maxParticles: Int,
    val maxBeacons: Int,
    val maxWeatherDrops: Int,
) {
    val maxParticleAndBeaconQuads: Int
        get() = maxParticles + maxBeacons

    val particleDirectBytes: Int
        get() = maxParticleAndBeaconQuads * GlesParticleBatchPacker.BYTES_PER_QUAD

    val particleVboBytes: Int
        get() = particleDirectBytes

    val particleIboBytes: Int
        get() = maxParticleAndBeaconQuads * GlesParticleBatchPacker.INDICES_PER_QUAD * GlesParticleBatchPacker.INDEX_BYTES

    val weatherVboBytes: Int
        get() = maxWeatherDrops * 4 * WEATHER_VERTEX_STRIDE_BYTES

    val weatherIboBytes: Int
        get() = maxWeatherDrops * 6 * GlesParticleBatchPacker.INDEX_BYTES

    val totalPeakBytes: Int
        get() = particleDirectBytes + particleVboBytes + particleIboBytes + weatherVboBytes + weatherIboBytes

    companion object {
        const val WEATHER_VERTEX_STRIDE_BYTES: Int = 12 + 8 + 8
    }
}

/**
 * Resolves GLES particle, beacon (`1 + maxCategoryBeacons`), and weather drop capacities from the
 * active [DeviceTier] without mutating user preferences.
 */
internal fun resolveGlesEffectBufferCapacities(deviceTier: DeviceTier): GlesEffectBufferCapacities {
    val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
    val renderPolicy = RenderTierPolicy.forTier(deviceTier)
    val maxParticles = tierDefaults.maxParticles.coerceAtLeast(0)
    val maxBeacons = (renderPolicy.maxCategoryBeacons + 1).coerceAtLeast(1)
    val maxWeatherDrops = tierDefaults.maxWeatherDrops.coerceAtLeast(0)
    require((maxParticles + maxBeacons) * GlesParticleBatchPacker.VERTICES_PER_QUAD <= GlesParticleBatchPacker.MAX_UNSIGNED_SHORT_VERTICES) {
        "GLES particle + beacon vertex count ${(maxParticles + maxBeacons) * GlesParticleBatchPacker.VERTICES_PER_QUAD} exceeds 16-bit GL_UNSIGNED_SHORT limit"
    }
    require(maxWeatherDrops * GlesParticleBatchPacker.VERTICES_PER_QUAD <= GlesParticleBatchPacker.MAX_UNSIGNED_SHORT_VERTICES) {
        "GLES weather vertex count ${maxWeatherDrops * GlesParticleBatchPacker.VERTICES_PER_QUAD} exceeds 16-bit GL_UNSIGNED_SHORT limit"
    }
    return GlesEffectBufferCapacities(
        maxParticles = maxParticles,
        maxBeacons = maxBeacons,
        maxWeatherDrops = maxWeatherDrops,
    )
}

internal fun shouldApplyTerrainArrayAnisotropyOnCreate(
    levels: Int,
    anisotropy: Float,
): Boolean = levels > 1 &&
    anisotropy.isFinite() &&
    anisotropy > GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY

/** Low-level OpenGL ES 3.0 `GL_TEXTURE_2D_ARRAY` calls, injectable for pure-JVM testing. */
interface GlesTerrainArrayGlOps {
    fun createArrayTexture(
        dim: Int,
        levels: Int,
        srgb: Boolean,
        anisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
    ): Int

    fun createCompressedArrayTexture(
        dim: Int,
        levels: Int,
        internalFormat: Int,
        anisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
    ): Int = 0

    fun setArrayTextureAnisotropy(
        textureId: Int,
        anisotropy: Float,
    ) {}

    fun uploadSlice(textureId: Int, layer: Int, dim: Int, buffer: ByteBuffer)

    fun uploadCompressedSlice(
        textureId: Int,
        layer: Int,
        level: Int,
        width: Int,
        height: Int,
        internalFormat: Int,
        sizeInBytes: Int,
        buffer: ByteBuffer,
    ) {}

    fun generateMipmaps(textureId: Int)
    fun deleteTexture(textureId: Int)
}

internal object DefaultGlesTerrainArrayGlOps : GlesTerrainArrayGlOps {
    override fun createArrayTexture(
        dim: Int,
        levels: Int,
        srgb: Boolean,
        anisotropy: Float,
    ): Int = createImmutableArrayTexture(
        dim = dim,
        levels = levels,
        internalFormat = if (srgb) GLES30.GL_SRGB8_ALPHA8 else GLES30.GL_RGBA8,
        anisotropy = anisotropy,
    )

    override fun createCompressedArrayTexture(
        dim: Int,
        levels: Int,
        internalFormat: Int,
        anisotropy: Float,
    ): Int = createImmutableArrayTexture(
        dim = dim,
        levels = levels,
        internalFormat = internalFormat,
        anisotropy = anisotropy,
    )

    private fun createImmutableArrayTexture(
        dim: Int,
        levels: Int,
        internalFormat: Int,
        anisotropy: Float,
    ): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0
        val safeLevels = levels.coerceAtLeast(1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, texId)
        GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, safeLevels, internalFormat, dim, dim, 4)
        GLES20.glTexParameteri(
            GLES30.GL_TEXTURE_2D_ARRAY,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (safeLevels > 1) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
        GLES20.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
        if (shouldApplyTerrainArrayAnisotropyOnCreate(safeLevels, anisotropy)) {
            GLES20.glTexParameterf(
                GLES30.GL_TEXTURE_2D_ARRAY,
                GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                anisotropy,
            )
        }
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
        return texId
    }

    override fun setArrayTextureAnisotropy(
        textureId: Int,
        anisotropy: Float,
    ) {
        if (textureId == 0) return
        if (!anisotropy.isFinite() || anisotropy < GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, textureId)
        GLES20.glTexParameterf(
            GLES30.GL_TEXTURE_2D_ARRAY,
            GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
            anisotropy,
        )
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
    }

    override fun uploadSlice(textureId: Int, layer: Int, dim: Int, buffer: ByteBuffer) {
        if (textureId == 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, textureId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexSubImage3D(
            GLES30.GL_TEXTURE_2D_ARRAY,
            0,
            0,
            0,
            layer,
            dim,
            dim,
            1,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            buffer,
        )
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
    }

    override fun uploadCompressedSlice(
        textureId: Int,
        layer: Int,
        level: Int,
        width: Int,
        height: Int,
        internalFormat: Int,
        sizeInBytes: Int,
        buffer: ByteBuffer,
    ) {
        if (textureId == 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, textureId)
        GLES30.glCompressedTexSubImage3D(
            GLES30.GL_TEXTURE_2D_ARRAY,
            level,
            0,
            0,
            layer,
            width,
            height,
            1,
            internalFormat,
            sizeInBytes,
            buffer,
        )
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
    }

    override fun generateMipmaps(textureId: Int) {
        if (textureId == 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, textureId)
        GLES20.glGenerateMipmap(GLES30.GL_TEXTURE_2D_ARRAY)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
    }

    override fun deleteTexture(textureId: Int) {
        if (textureId == 0) return
        GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
    }
}

/** Low-level OpenGL ES `GL_LUMINANCE` terrain composition texture calls, injectable for pure-JVM testing. */
internal interface GlesTerrainCompositionGlOps {
    fun genTexture(): Int
    fun activeTexture0()
    fun bindTexture2d(textureId: Int)
    fun pixelStoreUnpackAlignment1()
    fun setLinearClampParameters()
    fun texImage2dLuminance(size: Int, buffer: ByteBuffer)
    fun texSubImage2dLuminance(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        buffer: ByteBuffer,
    )
}

internal object DefaultGlesTerrainCompositionGlOps : GlesTerrainCompositionGlOps {
    override fun genTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        return ids[0]
    }

    override fun activeTexture0() {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    override fun bindTexture2d(textureId: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
    }

    override fun pixelStoreUnpackAlignment1() {
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
    }

    override fun setLinearClampParameters() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    override fun texImage2dLuminance(size: Int, buffer: ByteBuffer) {
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_LUMINANCE,
            size,
            size,
            0,
            GLES20.GL_LUMINANCE,
            GLES20.GL_UNSIGNED_BYTE,
            buffer,
        )
    }

    override fun texSubImage2dLuminance(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        buffer: ByteBuffer,
    ) {
        GLES20.glTexSubImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            x,
            y,
            width,
            height,
            GLES20.GL_LUMINANCE,
            GLES20.GL_UNSIGNED_BYTE,
            buffer,
        )
    }
}

/**
 * Shared 1-byte `GL_LUMINANCE` terrain composition uploader used by both root and neighbor
 * regions. Preserves row-major unflipped byte order, supports incremental dirty-rect sub-uploads,
 * and isolates `GL_TEXTURE0` / `GL_TEXTURE_2D` bindings.
 */
internal inline fun uploadLuminanceCompositionTexture(
    currentTexId: Int,
    currentTexSize: Int,
    currentBuffer: ByteBuffer?,
    size: Int,
    bytes: ByteArray,
    rect: TerrainComposition.DirtyRect,
    fullUpload: Boolean,
    glOps: GlesTerrainCompositionGlOps = DefaultGlesTerrainCompositionGlOps,
    setTexId: (Int) -> Unit,
    setTexSize: (Int) -> Unit,
    setBuffer: (ByteBuffer) -> Unit,
): Boolean {
    if (size <= 0) return false
    val fullSampleCountLong = size.toLong() * size.toLong()
    if (fullSampleCountLong > Int.MAX_VALUE) return false
    if (
        rect.x < 0 ||
        rect.y < 0 ||
        rect.width <= 0 ||
        rect.height <= 0 ||
        rect.width > size - rect.x ||
        rect.height > size - rect.y
    ) {
        return false
    }
    val byteCount = rect.sampleCount
    if (bytes.size < byteCount) return false

    val needsAllocate = currentTexId == 0 || currentTexSize != size
    if (needsAllocate) {
        val coversFullTexture = rect.x == 0 && rect.y == 0 && rect.width == size && rect.height == size
        if (!fullUpload || !coversFullTexture) return false
    }

    var texId = currentTexId
    if (texId == 0) {
        texId = glOps.genTexture()
        if (texId == 0) return false
        setTexId(texId)
        setTexSize(0)
    }

    val buf =
        currentBuffer?.takeIf { it.capacity() >= byteCount }
            ?: ByteBuffer.allocateDirect(fullSampleCountLong.toInt()).order(ByteOrder.nativeOrder()).also(setBuffer)
    val _ = buf.clear()
    val _ = buf.put(bytes, 0, byteCount)
    val _ = buf.flip()

    glOps.activeTexture0()
    glOps.bindTexture2d(texId)
    glOps.pixelStoreUnpackAlignment1()
    if (needsAllocate) {
        glOps.setLinearClampParameters()
        glOps.texImage2dLuminance(size, buf)
        setTexSize(size)
    } else {
        glOps.texSubImage2dLuminance(rect.x, rect.y, rect.width, rect.height, buf)
    }
    glOps.bindTexture2d(0)
    return true
}

internal fun resolveActiveWeatherDropCount(maxDropCount: Int, capacity: Int): Int = maxDropCount.coerceIn(0, capacity.coerceAtLeast(0))

internal const val CATEGORY_BEACON_HEIGHT_METERS: Float = 96f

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
        terrainArrayGlOps.uploadSlice(texId, layer, dim = 1, buffer = buf)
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
            )
            if (resampled.size == expectedSliceBytes) {
                return TerrainPreparedSlice.Uncompressed(terrainPbrArrayDimension, resampled)
            }
        }
    }
    return terrainSliceCache.requestOrGetPrepared(id, format, usage, textures.textureFetcher)
        ?.also { prepared ->
            if (prepared is TerrainPreparedSlice.Compressed) {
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
                        resolveEs3TerrainPreparedSlice(id, normalFormat, TextureUsage.LINEAR_DATA, expectedSliceBytes)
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

        val lvpLoc = program.uniform("uLightViewProj")
        if (lvpLoc >= 0) {
            GLES20.glUniformMatrix4fv(lvpLoc, 1, false, shadowLightViewProj, 0)
        }
        val shadowMapLoc = program.uniform("uShadowMap")
        if (shadowMapLoc >= 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
            GLES20.glBindTexture(
                GLES20.GL_TEXTURE_2D,
                if (shadowActiveThisFrame && shadowDepthTex != 0) shadowDepthTex else textures.whiteTextureId,
            )
            GLES20.glUniform1i(shadowMapLoc, 5)
        }
        val shadowParamsLoc = program.uniform("uShadowParams")
        if (shadowParamsLoc >= 0) {
            val texel = if (shadowSize > 0) 1f / shadowSize.toFloat() else 0.001f
            GLES20.glUniform4f(
                shadowParamsLoc,
                if (shadowActiveThisFrame) 1f else 0f,
                texel,
                0.0025f,
                0.68f,
            )
        }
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

internal fun GlesEnvironmentPasses.isParticleTextureReady(texId: UUID): Boolean {
    if (AvatarTextureSlots.isInvisibleTexture(texId)) return false
    val hasRequestedTexture = texId != FaceAppearance.NULL_ID && texId != FaceAppearance.BLANK_ID
    return FilamentRenderPolicy.shouldRenderParticleBatch(
        hasRequestedTexture = hasRequestedTexture,
        textureResident = hasRequestedTexture && textures.peekResident(texId) != null,
    )
}

internal fun GlesEnvironmentPasses.createParticleDrawSink(): GlesParticleDrawSink = object : GlesParticleDrawSink {
    override fun orphanVbo(capacityBytes: Int) {
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, capacityBytes, null, GLES20.GL_STREAM_DRAW)
    }

    override fun uploadVbo(
        offsetBytes: Int,
        sizeBytes: Int,
        data: ByteBuffer,
    ) {
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, offsetBytes, sizeBytes, data)
    }

    override fun drawParticleBatch(
        textureId: UUID,
        blendMode: Int,
        indexCount: Int,
        indexByteOffset: Int,
    ) {
        if (AvatarTextureSlots.isInvisibleTexture(textureId)) return
        val useWhite = textureId == FaceAppearance.NULL_ID || textureId == FaceAppearance.BLANK_ID
        val particleTex = if (useWhite) null else textures.peekResident(textureId)
        if (!FilamentRenderPolicy.shouldRenderParticleBatch(
                hasRequestedTexture = !useWhite,
                textureResident = particleTex != null,
            )
        ) {
            return
        }
        val glTex = particleTex?.glId ?: textures.whiteTextureId
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTex)
        GLES20.glUniform1f(activeParticleTexFlipYLoc, if (particleTex?.isTopDown == true) 1f else 0f)
        if (activeParticleUseSceneDepthLoc >= 0) {
            GLES20.glUniform1f(
                activeParticleUseSceneDepthLoc,
                GlesEnvironmentPasses.resolveParticleSoftFadeMode(activeParticleUseSceneDepth, blendMode),
            )
        }
        if (activeParticleFogModeLoc >= 0) {
            GLES20.glUniform1f(activeParticleFogModeLoc, GlesEnvironmentPasses.resolveParticleFogMode(blendMode))
        }
        GLES20.glBlendFunc(
            GlesEnvironmentPasses.resolveParticleBlendSrcFactor(blendMode),
            GlesEnvironmentPasses.resolveParticleBlendDstFactor(blendMode),
        )
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexByteOffset)
        activeParticleCounters?.recordIndexedTriangles(indexCount)
    }

    override fun drawBeacons(
        indexCount: Int,
        indexByteOffset: Int,
    ) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures.whiteTextureId)
        GLES20.glUniform1f(activeParticleTexFlipYLoc, 0f)
        if (activeParticleUseSceneDepthLoc >= 0) {
            GLES20.glUniform1f(activeParticleUseSceneDepthLoc, GlesEnvironmentPasses.PARTICLE_SOFT_FADE_DISABLED)
        }
        if (activeParticleFogModeLoc >= 0) {
            GLES20.glUniform1f(activeParticleFogModeLoc, GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED)
        }
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexByteOffset)
        activeParticleCounters?.recordIndexedTriangles(indexCount)
    }

    override fun drawObjectUpdateBlips(
        indexCount: Int,
        indexByteOffset: Int,
    ) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures.whiteTextureId)
        GLES20.glUniform1f(activeParticleTexFlipYLoc, 0f)
        if (activeParticleUseSceneDepthLoc >= 0) {
            GLES20.glUniform1f(activeParticleUseSceneDepthLoc, GlesEnvironmentPasses.PARTICLE_SOFT_FADE_DISABLED)
        }
        if (activeParticleFogModeLoc >= 0) {
            GLES20.glUniform1f(activeParticleFogModeLoc, GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED)
        }
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthFunc(GLES20.GL_ALWAYS)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexByteOffset)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        activeParticleCounters?.recordIndexedTriangles(indexCount)
    }
}

internal fun GlesEnvironmentPasses.drawParticlesAndBeaconImpl(
    program: GlesProgram?,
    viewProj: FloatArray,
    sprites: List<ParticleSprite>,
    beacon: WorldBeacon?,
    rx: Float,
    ry: Float,
    rz: Float,
    ux: Float,
    uy: Float,
    uz: Float,
    maxSpritesTotal: Int = maxParticles,
    linearOutput: Boolean = false,
    categoryBeacons: List<CategoryBeacon> = emptyList(),
    beaconHalfWidth: Float = 0.22f,
    cameraPos: FloatArray? = null,
    lighting: Lighting? = null,
    bloomStrength: Float = 0f,
) {
    val singleBatch = if (sprites.isEmpty()) {
        ParticleBatchSet.EMPTY
    } else {
        val scratch = legacySingleParticleBatch ?: ParticleBatchSet(1).also { legacySingleParticleBatch = it }
        scratch.clear()
        val buf = scratch.getOrCreate(
            FaceAppearance.BLANK_ID,
            blendMode = ParticleParams.DEFAULT_BLEND_MODE,
            expectedAdditionalSprites = sprites.size,
        )
        for (i in sprites.indices) {
            buf.add(sprites[i])
        }
        scratch
    }
    drawParticlesAndBeacon(
        program = program,
        viewProj = viewProj,
        particleBatches = singleBatch,
        beacon = beacon,
        rx = rx,
        ry = ry,
        rz = rz,
        ux = ux,
        uy = uy,
        uz = uz,
        maxSpritesTotal = maxSpritesTotal,
        linearOutput = linearOutput,
        categoryBeacons = categoryBeacons,
        beaconHalfWidth = beaconHalfWidth,
        cameraPos = cameraPos,
        lighting = lighting,
        bloomStrength = bloomStrength,
    )
}

internal fun GlesEnvironmentPasses.drawParticlesAndBeaconImpl(
    program: GlesProgram?,
    viewProj: FloatArray,
    particleBatches: ParticleBatchSet,
    beacon: WorldBeacon?,
    rx: Float,
    ry: Float,
    rz: Float,
    ux: Float,
    uy: Float,
    uz: Float,
    maxSpritesTotal: Int = maxParticles,
    linearOutput: Boolean = false,
    categoryBeacons: List<CategoryBeacon> = emptyList(),
    beaconHalfWidth: Float = 0.22f,
    frustumCuller: FrustumCuller? = null,
    cameraPos: FloatArray? = null,
    lighting: Lighting? = null,
    bloomStrength: Float = 0f,
    counters: GlesFrameCounters? = null,
    aurora: AuroraAtmosphereFrame? = null,
    viewportWidth: Int = 1,
    viewportHeight: Int = 1,
    cameraNear: Float = 0.25f,
    cameraFar: Float = 512f,
    sceneDepthTexId: Int = 0,
    softFadeDistance: Float = app.linkpoint.viewer.world.ParticleBatch.DEFAULT_SOFT_FADE_DISTANCE_METERS,
    objectUpdateBlips: List<app.linkpoint.core.scene.ObjectUpdateBlip> = emptyList(),
    nowNanos: Long = 0L,
) {
    if (program == null) return
    val hasParticles = particleBatches.hasAnySprites() && maxSpritesTotal > 0
    if (!hasParticles && beacon == null && categoryBeacons.isEmpty() && objectUpdateBlips.isEmpty()) return

    // Pre-upload particle textures outside the VBO/attribute draw state before glDrawElements.
    if (hasParticles) {
        var needsDrain = false
        for (b in 0 until particleBatches.batchCount) {
            if (particleBatches.bufferAt(b).isEmpty) continue
            val texId = particleBatches.textureIdAt(b)
            if (texId == FaceAppearance.NULL_ID ||
                texId == FaceAppearance.BLANK_ID ||
                AvatarTextureSlots.isInvisibleTexture(texId)
            ) {
                continue
            }
            if (textures.peekResident(texId) == null) {
                textures.enqueuePriority(
                    texId,
                    PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    16f,
                    targetMaxDimension = 256,
                    highPriority = false,
                )
                needsDrain = true
            }
        }
        if (needsDrain && textures.canAcceptForegroundUpload()) {
            textures.drainPriorityQueueAndCollectUploaded(maxItems = 4)
        }
        for (b in 0 until particleBatches.batchCount) {
            if (particleBatches.bufferAt(b).isEmpty) continue
            val texId = particleBatches.textureIdAt(b)
            if (texId == FaceAppearance.NULL_ID ||
                texId == FaceAppearance.BLANK_ID ||
                AvatarTextureSlots.isInvisibleTexture(texId)
            ) {
                continue
            }
            if (textures.peekResident(texId) == null) {
                textures.get(texId, targetMaxDimension = 256)
            }
        }
    }

    if (!ensureParticleBuffers()) return
    val packer = particlePacker ?: return
    val data = particleData ?: return

    val camX = if (cameraPos != null && cameraPos.size >= 3) cameraPos[0] else 0f
    val camY = if (cameraPos != null && cameraPos.size >= 3) cameraPos[1] else 0f
    val camZ = if (cameraPos != null && cameraPos.size >= 3) cameraPos[2] else 0f
    val totalQuads =
        packer.packFrame(
            outBuffer = data,
            particleBatches = particleBatches,
            beacon = beacon,
            categoryBeacons = categoryBeacons,
            rx = rx,
            ry = ry,
            rz = rz,
            ux = ux,
            uy = uy,
            uz = uz,
            maxSpritesTotal = maxSpritesTotal,
            beaconHalfWidth = beaconHalfWidth,
            frustumCuller = frustumCuller,
            camX = camX,
            camY = camY,
            camZ = camZ,
            shouldRenderTexture = shouldRenderParticleTexture,
            objectUpdateBlips = objectUpdateBlips,
            nowNanos = nowNanos,
        )
    if (totalQuads <= 0) return

    GLES20.glEnable(GLES20.GL_BLEND)
    GLES20.glDepthMask(false)
    GLES20.glDisable(GLES20.GL_CULL_FACE)

    program.use()
    if (!program.usesFrameUbo) {
        val viewProjLoc = program.uniform("uViewProj")
        if (viewProjLoc >= 0) {
            GLES20.glUniformMatrix4fv(viewProjLoc, 1, false, viewProj, 0)
        }
        val lightDirLoc = program.uniform("uLightDir")
        if (lightDirLoc >= 0) {
            GLES20.glUniform3fv(lightDirLoc, 1, lighting?.lightDir ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_LIGHT_DIR, 0)
        }
        val lightColorLoc = program.uniform("uLightColor")
        if (lightColorLoc >= 0) {
            GLES20.glUniform3fv(lightColorLoc, 1, lighting?.lightColor ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_LIGHT_COLOR, 0)
        }
        val ambientLoc = program.uniform("uAmbientColor")
        if (ambientLoc >= 0) {
            GLES20.glUniform3fv(ambientLoc, 1, lighting?.ambient ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_AMBIENT_COLOR, 0)
        }
        val bloomLoc = program.uniform("uBloomStrength")
        if (bloomLoc >= 0) {
            GLES20.glUniform1f(bloomLoc, bloomStrength)
        }
        val fogColorLoc = program.uniform("uFogColor")
        if (fogColorLoc >= 0) {
            val fogColor = aurora?.skyFogHorizonColor ?: lighting?.fogColor ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_FOG_COLOR
            GLES20.glUniform3fv(fogColorLoc, 1, fogColor, 0)
        }
        val fogDensityLoc = program.uniform("uFogDensity")
        if (fogDensityLoc >= 0) {
            GLES20.glUniform1f(fogDensityLoc, aurora?.skyFogDensity ?: 0f)
        }
        val fogHeightFalloffLoc = program.uniform("uFogHeightFalloff")
        if (fogHeightFalloffLoc >= 0) {
            GLES20.glUniform1f(fogHeightFalloffLoc, aurora?.skyFogHeightFalloff ?: 0f)
        }
        val fogInscatterLoc = program.uniform("uFogInscatterColor")
        if (fogInscatterLoc >= 0) {
            val fogInscatter =
                aurora?.fogInscatterColor
                    ?: aurora?.skyFogHorizonColor
                    ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_FOG_COLOR
            GLES20.glUniform3fv(fogInscatterLoc, 1, fogInscatter, 0)
        }
        val waterHeightLoc = program.uniform("uWaterHeight")
        if (waterHeightLoc >= 0) {
            GLES20.glUniform1f(waterHeightLoc, lighting?.waterHeight ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_WATER_HEIGHT)
        }
        val waterFogColorLoc = program.uniform("uWaterFogColor")
        if (waterFogColorLoc >= 0) {
            GLES20.glUniform3fv(waterFogColorLoc, 1, lighting?.fogColor ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_FOG_COLOR, 0)
        }
        val waterFogDensityLoc = program.uniform("uWaterFogDensity")
        if (waterFogDensityLoc >= 0) {
            GLES20.glUniform1f(waterFogDensityLoc, lighting?.fogDensity ?: 0f)
        }
        val waterFogKsLoc = program.uniform("uWaterFogKS")
        if (waterFogKsLoc >= 0) {
            GLES20.glUniform1f(waterFogKsLoc, lighting?.fogKS ?: 0f)
        }
        val cameraPosLoc = program.uniform("uCameraPos")
        if (cameraPosLoc >= 0) {
            GLES20.glUniform3fv(cameraPosLoc, 1, cameraPos ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_CAMERA_POS, 0)
        }
    }
    val useSceneDepth = isEs3 && sceneDepthTexId != 0
    if (isEs3) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (useSceneDepth) sceneDepthTexId else textures.whiteTextureId,
        )
        val sceneDepthLoc = program.uniform("uSceneDepthMap")
        if (sceneDepthLoc >= 0) {
            GLES20.glUniform1i(sceneDepthLoc, 1)
        }
        val vpNearFarLoc = program.uniform("uViewportNearFar")
        if (vpNearFarLoc >= 0) {
            val safeNear = cameraNear.coerceAtLeast(0.01f)
            val safeFar = cameraFar.coerceAtLeast(safeNear + 1f)
            GLES20.glUniform4f(
                vpNearFarLoc,
                1f / viewportWidth.coerceAtLeast(1).toFloat(),
                1f / viewportHeight.coerceAtLeast(1).toFloat(),
                safeNear,
                safeFar,
            )
        }
        val softFadeLoc = program.uniform("uSoftFadeDistance")
        if (softFadeLoc >= 0) {
            GLES20.glUniform1f(softFadeLoc, softFadeDistance.coerceAtLeast(0.05f))
        }
    }
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glUniform1i(program.uniform("uTex"), 0)
    val linearOutLoc = program.uniform("uLinearOutput")
    if (linearOutLoc >= 0) {
        GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
    }
    activeParticleTexFlipYLoc = program.uniform("uTexFlipY")
    activeParticleUseSceneDepthLoc = program.uniform("uUseSceneDepth")
    activeParticleFogModeLoc = program.uniform("uParticleFogMode")
    activeParticleUseSceneDepth = useSceneDepth

    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, particleVbo)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, particleIbo)

    val locPos = program.attrib("aPosition")
    val locCol = program.attrib("aColor")
    val locUv = program.attrib("aUv")
    val locParams = program.attrib("aParticleParams")
    if (locPos >= 0) {
        GLES20.glEnableVertexAttribArray(locPos)
        GLES20.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, particleStride, 0)
    }
    if (locCol >= 0) {
        GLES20.glEnableVertexAttribArray(locCol)
        GLES20.glVertexAttribPointer(locCol, 4, GLES20.GL_FLOAT, false, particleStride, 12)
    }
    if (locUv >= 0) {
        GLES20.glEnableVertexAttribArray(locUv)
        GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, particleStride, 28)
    }
    if (locParams >= 0) {
        GLES20.glEnableVertexAttribArray(locParams)
        GLES20.glVertexAttribPointer(locParams, 2, GLES20.GL_FLOAT, false, particleStride, 36)
    }

    activeParticleCounters = counters
    try {
        packer.dispatch(data, particleDrawSink)
    } finally {
        activeParticleCounters = null
        activeParticleUseSceneDepth = false
        activeParticleUseSceneDepthLoc = -1
        activeParticleFogModeLoc = -1
        if (isEs3) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    if (locParams >= 0) GLES20.glDisableVertexAttribArray(locParams)
    if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
    if (locCol >= 0) GLES20.glDisableVertexAttribArray(locCol)
    if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    GLES20.glDepthMask(true)
    GLES20.glDisable(GLES20.GL_BLEND)
}

internal fun GlesEnvironmentPasses.ensureParticleBuffers(): Boolean {
    if (particleVbo != 0 && particleIbo != 0 && particlePacker != null && particleData != null) {
        return true
    }
    if (maxParticles + maxBeacons <= 0) return false
    val packer = particlePacker ?: GlesParticleBatchPacker(
        maxParticles = maxParticles,
        maxBeacons = maxBeacons,
    ).also { particlePacker = it }
    if (particleData == null) {
        particleData =
            ByteBuffer
                .allocateDirect(packer.vertexBufferCapacityBytes)
                .order(ByteOrder.nativeOrder())
    }
    if (particleVbo == 0 || particleIbo == 0) {
        buildParticleBuffers(packer)
    }
    return particleVbo != 0 && particleIbo != 0
}

internal fun GlesEnvironmentPasses.buildParticleBuffers(packer: GlesParticleBatchPacker) {
    val existing = intArrayOf(particleVbo, particleIbo).filter { it != 0 }.toIntArray()
    if (existing.isNotEmpty()) {
        GLES20.glDeleteBuffers(existing.size, existing, 0)
        particleVbo = 0
        particleIbo = 0
    }
    val ids = IntArray(2)
    GLES20.glGenBuffers(2, ids, 0)
    if (ids[0] == 0 || ids[1] == 0) {
        val allocated = ids.filter { it != 0 }.toIntArray()
        if (allocated.isNotEmpty()) {
            GLES20.glDeleteBuffers(allocated.size, allocated, 0)
        }
        return
    }
    val idx =
        ByteBuffer
            .allocateDirect(packer.indexBufferCapacityBytes)
            .order(ByteOrder.nativeOrder())
    packer.fillQuadIndices(idx)
    particleVbo = ids[0]
    particleIbo = ids[1]
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, particleVbo)
    GLES20.glBufferData(
        GLES20.GL_ARRAY_BUFFER,
        packer.vertexBufferCapacityBytes,
        null,
        GLES20.GL_STREAM_DRAW,
    )
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, particleIbo)
    GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, idx.remaining(), idx, GLES20.GL_STATIC_DRAW)
    particleVboBytes = packer.vertexBufferCapacityBytes.toLong()
    particleIboBytes = idx.remaining().toLong()
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
}

internal fun GlesEnvironmentPasses.ensureWeatherBuffers(): Boolean {
    if (weatherVbo != 0 && weatherIbo != 0) return true
    if (weatherDropCount <= 0) return false
    buildWeatherBuffers()
    return weatherVbo != 0 && weatherIbo != 0
}

internal fun GlesEnvironmentPasses.buildWeatherBuffers() {
    val existing = intArrayOf(weatherVbo, weatherIbo).filter { it != 0 }.toIntArray()
    if (existing.isNotEmpty()) {
        GLES20.glDeleteBuffers(existing.size, existing, 0)
        weatherVbo = 0
        weatherIbo = 0
    }
    val ids = IntArray(2)
    GLES20.glGenBuffers(2, ids, 0)
    if (ids[0] == 0 || ids[1] == 0) {
        val allocated = ids.filter { it != 0 }.toIntArray()
        if (allocated.isNotEmpty()) {
            GLES20.glDeleteBuffers(allocated.size, allocated, 0)
        }
        return
    }
    val vertexCount = weatherDropCount * 4
    val indexCount = weatherDropCount * 6
    val vBuf = ByteBuffer.allocateDirect(vertexCount * weatherStride).order(ByteOrder.nativeOrder())
    val fBuf = vBuf.asFloatBuffer()
    val iBuf = ByteBuffer.allocateDirect(indexCount * 2).order(ByteOrder.nativeOrder())
    val sBuf = iBuf.asShortBuffer()

    var state = 0x9E3779B9L

    fun nextRand(): Float {
        state = state * 6364136223846793005L + 1442695040888963407L
        return ((state ushr 40) and 0xFFFFFFL).toFloat() / 16777216f
    }

    val cornerU = floatArrayOf(-0.5f, 0.5f, 0.5f, -0.5f)
    val cornerV = floatArrayOf(-0.5f, -0.5f, 0.5f, 0.5f)
    for (i in 0 until weatherDropCount) {
        val sx = nextRand() - 0.5f
        val sy = nextRand() - 0.5f
        val sz = nextRand() - 0.5f
        val phase = i.toFloat() / weatherDropCount.toFloat()
        val variance = nextRand()
        for (c in 0 until 4) {
            fBuf.put(sx).put(sy).put(sz)
            fBuf.put(cornerU[c]).put(cornerV[c])
            fBuf.put(phase).put(variance)
        }
        val base = (i * 4).toShort()
        sBuf.put(base)
        sBuf.put((base + 1).toShort())
        sBuf.put((base + 2).toShort())
        sBuf.put(base)
        sBuf.put((base + 2).toShort())
        sBuf.put((base + 3).toShort())
    }
    vBuf.position(0)
    iBuf.position(0)

    weatherVbo = ids[0]
    weatherIbo = ids[1]
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, weatherVbo)
    GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertexCount * weatherStride, vBuf, GLES20.GL_STATIC_DRAW)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, weatherIbo)
    GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, indexCount * 2, iBuf, GLES20.GL_STATIC_DRAW)
    weatherVboBytes = vertexCount.toLong() * weatherStride.toLong()
    weatherIboBytes = indexCount.toLong() * 2L
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
}

internal fun GlesEnvironmentPasses.drawWeatherPrecipImpl(
    program: GlesProgram?,
    viewProj: FloatArray,
    frame: WeatherFrame,
    cameraPos: FloatArray,
    timeSeconds: Float,
    maxDropCount: Int = weatherDropCount,
    linearOutput: Boolean = false,
    counters: GlesFrameCounters? = null,
    waterHeight: Float = Float.NEGATIVE_INFINITY,
) {
    if (program == null) return
    val activeDropCount = resolveActiveWeatherDropCount(maxDropCount, weatherDropCount)
    if (
        !WeatherRenderer.shouldDrawPrecipitation(
            frame = frame,
            cameraZ = cameraPos[2],
            enabledByFilter = true,
            effectiveDropCount = activeDropCount,
            waterHeight = waterHeight,
        )
    ) {
        return
    }
    if (!ensureWeatherBuffers()) return

    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    GLES20.glDepthMask(false)
    GLES20.glDisable(GLES20.GL_CULL_FACE)
    GLES20.glEnable(GLES20.GL_BLEND)
    GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

    program.use()
    GLES20.glUniformMatrix4fv(program.uniform("uViewProj"), 1, false, viewProj, 0)
    GLES20.glUniform3f(program.uniform("uCameraPos"), cameraPos[0], cameraPos[1], cameraPos[2])
    GLES20.glUniform3f(program.uniform("uVolumeSize"), frame.volumeSizeX, frame.volumeSizeY, frame.volumeSizeZ)
    GLES20.glUniform1f(program.uniform("uTime"), timeSeconds)
    GLES20.glUniform1f(program.uniform("uDensity"), frame.activeDensity)
    GLES20.glUniform1f(program.uniform("uKind"), frame.precipitationKind.shaderId)
    GLES20.glUniform1f(program.uniform("uFallSpeed"), frame.fallSpeedMetersPerSec)
    GLES20.glUniform2f(program.uniform("uWindDrift"), frame.windDriftX, frame.windDriftY)
    GLES20.glUniform2f(program.uniform("uDropSize"), frame.dropWidthMeters, frame.streakHeightMeters)
    GLES20.glUniform1f(program.uniform("uSwayAmp"), frame.swayAmplitudeMeters)
    GLES20.glUniform3f(program.uniform("uTint"), frame.tintR, frame.tintG, frame.tintB)
    GLES20.glUniform1f(program.uniform("uLightningBoost"), frame.lightningFlashIntensity)
    GLES20.glUniform1f(program.uniform("uWaterHeight"), WeatherRenderer.resolveShaderWaterHeight(waterHeight))
    val linearOutLoc = program.uniform("uLinearOutput")
    if (linearOutLoc >= 0) {
        GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
    }

    val locPos = program.attrib("aPosition")
    val locUv = program.attrib("aUv")
    val locSeed = program.attrib("aSeed")
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, weatherVbo)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, weatherIbo)
    if (locPos >= 0) {
        GLES20.glEnableVertexAttribArray(locPos)
        GLES20.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, weatherStride, 0)
    }
    if (locUv >= 0) {
        GLES20.glEnableVertexAttribArray(locUv)
        GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, weatherStride, 12)
    }
    if (locSeed >= 0) {
        GLES20.glEnableVertexAttribArray(locSeed)
        GLES20.glVertexAttribPointer(locSeed, 2, GLES20.GL_FLOAT, false, weatherStride, 20)
    }
    GLES20.glDrawElements(GLES20.GL_TRIANGLES, activeDropCount * 6, GLES20.GL_UNSIGNED_SHORT, 0)
    counters?.recordIndexedTriangles(activeDropCount * 6)
    if (locSeed >= 0) GLES20.glDisableVertexAttribArray(locSeed)
    if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
    if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)

    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    GLES20.glDisable(GLES20.GL_BLEND)
    GLES20.glEnable(GLES20.GL_CULL_FACE)
    GLES20.glDepthMask(true)
}
