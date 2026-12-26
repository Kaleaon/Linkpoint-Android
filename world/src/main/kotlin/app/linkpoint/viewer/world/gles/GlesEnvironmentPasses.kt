package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.Matrix
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.env.WaterGlint
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.env.WaterTransitionEvaluator
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.starAlpha
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.HudExtents
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.core.scene.HudPrimPlacement
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSprite
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedAlphaKind
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.blurHappySize
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.core.scene.sunShadowsEnabled
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.Geometry
import app.linkpoint.viewer.world.HudSlotLayoutState
import app.linkpoint.viewer.world.HudSyncGate
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.LitMaterial
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.RegionWaterMeshTierState
import app.linkpoint.viewer.world.TerrainLodPolicy
import app.linkpoint.viewer.world.TerrainPbrArrayUploader
import app.linkpoint.viewer.world.TerrainPbrLayerState
import app.linkpoint.viewer.world.TerrainPbrSliceCache
import app.linkpoint.viewer.world.TerrainSecondaryTrimCooldown
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WaterLodGrid
import app.linkpoint.viewer.world.WaterMaterialDriver
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.createTerrainPbrStagingPool
import app.linkpoint.viewer.world.reconcileTerrainPbrLayers
import app.linkpoint.viewer.world.releaseTerrainPbrArrays
import app.linkpoint.viewer.world.releaseUnusedSecondaryTerrainPbrArrays
import app.linkpoint.viewer.world.resampleRgba8Slice
import app.linkpoint.viewer.world.resolveTerrainPbrArrayDimension
import app.linkpoint.viewer.world.resolveTerrainPbrSliceCacheMaxEntries
import app.linkpoint.viewer.world.resolveTerrainSrgbUseFlag
import app.linkpoint.viewer.world.shared.PackedGlesMeshFace
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin sky color selection policy for [GlesEnvironmentPasses]:
 * - Offscreen post-processing passes (`directToneMap == false`) receive raw linear radiance from
 *   [Env.atmosphereColor] and linear `st.sunDiffuse` so `POST_BLOOM` performs tone mapping exactly
 *   once.
 * - Direct-to-screen passes (`directToneMap == true`) receive pre-tone-mapped sky and sun colors
 *   via [Env.toneMapSky] (clamping negative sun channels to `0.0` before gamma encoding).
 * - The sun disc/halo color uses `st.sunDiffuse` rather than `st.lightDiffuse` so night-time
 *   moonlight never tints the sun disc.
 */
internal object GlesSkyColorPolicy {
    private val HORIZON_DIR = doubleArrayOf(1.0, 0.0, 0.05)
    private val ZENITH_DIR = doubleArrayOf(0.0, 0.0, 1.0)

    data class ResolvedSkyColors(
        val horizon: FloatArray,
        val zenith: FloatArray,
        val sunColor: FloatArray,
        val sceneLightColor: FloatArray,
    )

    fun toneMapSunColor(sunDiffuse: DoubleArray): DoubleArray = Env.toneMapSky(
        doubleArrayOf(
            sunDiffuse[0].coerceAtLeast(0.0),
            sunDiffuse[1].coerceAtLeast(0.0),
            sunDiffuse[2].coerceAtLeast(0.0),
        ),
    )

    fun resolve(
        sample: EnvSample,
        directToneMap: Boolean,
    ): ResolvedSkyColors {
        val rawHorizon = Env.atmosphereColor(sample.sky, sample.state, HORIZON_DIR)
        val rawZenith = Env.atmosphereColor(sample.sky, sample.state, ZENITH_DIR)
        val st = sample.state
        val horizon = if (directToneMap) Env.toneMapSky(rawHorizon) else rawHorizon
        val zenith = if (directToneMap) Env.toneMapSky(rawZenith) else rawZenith
        val sun = if (directToneMap) toneMapSunColor(st.sunDiffuse) else st.sunDiffuse
        return ResolvedSkyColors(
            horizon = floatArrayOf(horizon[0].toFloat(), horizon[1].toFloat(), horizon[2].toFloat()),
            zenith = floatArrayOf(zenith[0].toFloat(), zenith[1].toFloat(), zenith[2].toFloat()),
            sunColor = floatArrayOf(sun[0].toFloat(), sun[1].toFloat(), sun[2].toFloat()),
            sceneLightColor =
            floatArrayOf(st.lightDiffuse[0].toFloat(), st.lightDiffuse[1].toFloat(), st.lightDiffuse[2].toFloat()),
        )
    }

    fun selectHorizonZenith(
        linearColor: FloatArray,
        toneMappedColor: FloatArray,
        directToneMap: Boolean,
    ): FloatArray = if (directToneMap) toneMappedColor else linearColor
}

/**
 * Pure-Kotlin underwater optics and displacer uniform resolver for [GlesEnvironmentPasses.drawWater].
 *
 * Mirrors Filament's `WaterMaterialDriver`, `WaterTransitionEvaluator`, and `Materials.applyDisplacers`
 * so OpenGL ES region water and marked water prims evaluate identical underwater branch gating,
 * fog density modulation, waterline meniscus intensity, and up-to-four displacer cut slots.
 */
internal object GlesWaterUniformPolicy {
    data class SurfaceFlags(
        val useTerrainHeight: Float,
        val useRippleMap: Float,
    )

    data class VertexWaveUniformState(
        val cameraFollow: Float,
        val displacementScale: Float,
        val dynamicWaves: Float,
    )

    // Four-wave analytic swell tables matching Filament's WaterMaterialDriver (WATER_WAVES).
    val WAVE_FREQUENCY: FloatArray = floatArrayOf(17.951958f, 12.566371f, 8.975979f, 15.707963f)
    val WAVE_PHASE: FloatArray = floatArrayOf(1.73f, 0.64f, 1.27f, 0.9f)
    val WAVE_AMPLITUDE: FloatArray = floatArrayOf(0.5f, 0.5f, 0.3f, 0.4f)
    val WAVE_DIRECTION_01: FloatArray = floatArrayOf(1f, 0.3f, 0.4f, 0.75f)
    val WAVE_DIRECTION_23: FloatArray = floatArrayOf(-0.5f, 0.7f, 0.63f, -0.3f)

    private val PRIM_SURFACE_FLAGS = SurfaceFlags(
        useTerrainHeight = 0f,
        useRippleMap = 0f,
    )

    private val FLAT_VERTEX_WAVES = VertexWaveUniformState(
        cameraFollow = 0f,
        displacementScale = 0f,
        dynamicWaves = 0f,
    )

    fun resolveRegionSurfaceFlags(
        hasTerrainHeight: Boolean,
        rippleActive: Boolean,
    ): SurfaceFlags = SurfaceFlags(
        useTerrainHeight = if (hasTerrainHeight) 1f else 0f,
        useRippleMap = if (rippleActive) 1f else 0f,
    )

    fun resolvePrimSurfaceFlags(): SurfaceFlags = PRIM_SURFACE_FLAGS

    fun resolveRegionVertexWaves(
        usesLodGrid: Boolean,
        deviceTier: DeviceTier,
    ): VertexWaveUniformState {
        if (!usesLodGrid) return FLAT_VERTEX_WAVES
        val scale = WaterMaterialDriver.waveDisplacementScaleForTier(deviceTier)
        return VertexWaveUniformState(
            cameraFollow = 1f,
            displacementScale = scale,
            dynamicWaves = if (scale > 0f) 1f else 0f,
        )
    }

    fun resolvePrimVertexWaves(): VertexWaveUniformState = FLAT_VERTEX_WAVES

    data class UnderwaterUniformState(
        val isUnderwater: Boolean,
        val fogDensity: Float,
        val fogKS: Float,
        val volumetric: Float,
        val snellStrength: Float,
        val meniscusFactor: Float,
    )

    fun resolveRegionUnderwater(
        cameraZ: Float,
        waterHeight: Float,
        rawFogDensity: Float,
        fogModifier: Double,
        fogKS: Float,
    ): UnderwaterUniformState {
        val transition = WaterTransitionEvaluator.evaluate(
            cameraZ = cameraZ,
            waterHeight = waterHeight,
            rawFogDensity = rawFogDensity,
            fogModifier = fogModifier,
        )
        val effectiveDensity =
            if (transition.isUnderwater) {
                WaterFog.modifiedWaterFogDensity(rawFogDensity.toDouble(), fogModifier, true).toFloat()
            } else {
                transition.effectiveFogDensity
            }
        return UnderwaterUniformState(
            isUnderwater = transition.isUnderwater,
            fogDensity = effectiveDensity,
            fogKS = fogKS,
            volumetric = 0f,
            snellStrength = 1f,
            meniscusFactor = transition.meniscusIntensity,
        )
    }

    fun resolvePrimUnderwater(
        prim: GlesWaterPrimRenderer.GlesPrimWater,
        cameraZ: Float,
        fogKS: Float,
    ): UnderwaterUniformState {
        val underwater = prim.underwater
        val fogDensity =
            WaterFog.modifiedWaterFogDensity(
                prim.fogDensity.toDouble(),
                prim.fogModifier.toDouble(),
                underwater,
            ).toFloat()
        val meniscus =
            if (underwater) {
                WaterTransitionEvaluator.evaluate(
                    cameraZ = cameraZ,
                    waterHeight = prim.waterLevel,
                    rawFogDensity = prim.fogDensity,
                    fogModifier = prim.fogModifier.toDouble(),
                ).meniscusIntensity
            } else {
                0f
            }
        return UnderwaterUniformState(
            isUnderwater = underwater,
            fogDensity = fogDensity,
            fogKS = fogKS,
            volumetric = if (prim.volumetricLighting) 1f else 0f,
            snellStrength = 1f,
            meniscusFactor = meniscus,
        )
    }

    fun packDisplacers(
        cuts: List<WaterPrimRender.DisplacerCutGeometry>,
        outRects: FloatArray,
        outWakes: FloatArray,
    ): Int {
        val count = minOf(cuts.size, WaterPrimRender.MAX_DISPLACERS)
        for (i in 0 until WaterPrimRender.MAX_DISPLACERS) {
            val base = i * 4
            if (i < count) {
                val c = cuts[i]
                outRects[base] = c.rect[0]
                outRects[base + 1] = c.rect[1]
                outRects[base + 2] = c.rect[2]
                outRects[base + 3] = c.rect[3]
                outWakes[i] = c.wakeStrength
            } else {
                outRects[base] = 0f
                outRects[base + 1] = 0f
                outRects[base + 2] = 0f
                outRects[base + 3] = 0f
                outWakes[i] = 0f
            }
        }
        return count
    }
}

internal data class GlesWaterPlaneBuffers(
    val vbo: Int,
    val ibo: Int,
    val vboBytes: Long,
    val iboBytes: Long,
    val indexCount: Int,
)

internal interface GlesWaterMeshGlOps {
    fun upload(mesh: WaterLodGrid.Mesh): GlesWaterPlaneBuffers?

    fun delete(buffers: GlesWaterPlaneBuffers)
}

internal object DefaultGlesWaterMeshGlOps : GlesWaterMeshGlOps {
    override fun upload(mesh: WaterLodGrid.Mesh): GlesWaterPlaneBuffers? {
        val vBytes = mesh.positions.size * 4
        val iBytes = mesh.indices.size * 2
        val vBuf =
            ByteBuffer.allocateDirect(vBytes).order(ByteOrder.nativeOrder()).apply {
                asFloatBuffer().put(mesh.positions)
                position(0)
                limit(vBytes)
            }
        val iBuf =
            ByteBuffer.allocateDirect(iBytes).order(ByteOrder.nativeOrder()).apply {
                asShortBuffer().put(mesh.indices)
                position(0)
                limit(iBytes)
            }
        val ids = IntArray(2)
        GLES20.glGenBuffers(2, ids, 0)
        val vbo = ids[0]
        val ibo = ids[1]
        if (vbo == 0 || ibo == 0) {
            val partial = intArrayOf(vbo, ibo).filter { it != 0 }.toIntArray()
            if (partial.isNotEmpty()) {
                GLES20.glDeleteBuffers(partial.size, partial, 0)
            }
            return null
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vBuf.remaining(), vBuf, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, iBuf.remaining(), iBuf, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        return GlesWaterPlaneBuffers(
            vbo = vbo,
            ibo = ibo,
            vboBytes = vBytes.toLong(),
            iboBytes = iBytes.toLong(),
            indexCount = mesh.indexCount,
        )
    }

    override fun delete(buffers: GlesWaterPlaneBuffers) {
        val bufs = intArrayOf(buffers.vbo, buffers.ibo).filter { it != 0 }.toIntArray()
        if (bufs.isNotEmpty()) {
            GLES20.glDeleteBuffers(bufs.size, bufs, 0)
        }
    }
}

/**
 * Pure-Kotlin tier-gated GPU buffer controller for the OpenGL ES region water mesh.
 *
 * Reuses [RegionWaterMeshTierState] so `DeviceTier.STANDARD` / `DeviceTier.HIGH_END` upload the
 * 8-ring concentric [WaterLodGrid] while `DeviceTier.CONSTRAINED` stays on the 4-vertex flat quad.
 * Releases old GPU buffers only after a tier-boundary swap succeeds.
 */
internal class GlesWaterMeshTierController(
    initialTier: DeviceTier = DeviceTier.STANDARD,
    private val glOps: GlesWaterMeshGlOps = DefaultGlesWaterMeshGlOps,
) {
    private class UploadFailedException : RuntimeException()

    private var tierState = RegionWaterMeshTierState<GlesWaterPlaneBuffers>(initialTier = initialTier)
    private var allocatedBuffers: GlesWaterPlaneBuffers? = null

    val currentDeviceTier: DeviceTier get() = tierState.currentDeviceTier
    val usesLodGrid: Boolean get() = tierState.usesLodGrid
    val waterCameraFollow: Boolean get() = tierState.waterCameraFollow
    val waveDisplacementScale: Float get() = tierState.waveDisplacementScale
    val vbo: Int get() = allocatedBuffers?.vbo ?: 0
    val ibo: Int get() = allocatedBuffers?.ibo ?: 0
    val indexCount: Int get() = allocatedBuffers?.indexCount ?: 0
    val vboBytes: Long get() = allocatedBuffers?.vboBytes ?: 0L
    val iboBytes: Long get() = allocatedBuffers?.iboBytes ?: 0L
    val totalBytes: Long get() = if (vbo != 0 || ibo != 0) vboBytes + iboBytes else 0L
    val hasAllocatedBuffers: Boolean get() = vbo != 0 && ibo != 0

    fun initialize(): Boolean {
        val previous = allocatedBuffers
        val uploaded =
            try {
                tierState.initialize { mesh ->
                    val next = glOps.upload(mesh) ?: throw UploadFailedException()
                    if (next.vbo == 0 || next.ibo == 0) {
                        glOps.delete(next)
                        throw UploadFailedException()
                    }
                    next
                }
            } catch (_: UploadFailedException) {
                return false
            }
        allocatedBuffers = uploaded
        if (previous != null && previous !== uploaded) {
            glOps.delete(previous)
        }
        return true
    }

    fun updateDeviceTier(tier: DeviceTier): Boolean = try {
        tierState.updateDeviceTier(
            tier = tier,
            canSwapGeometry = hasAllocatedBuffers,
            upload = { mesh -> glOps.upload(mesh) ?: throw UploadFailedException() },
            bindGeometry = { next, _ ->
                if (next.vbo == 0 || next.ibo == 0) {
                    throw UploadFailedException()
                }
                allocatedBuffers = next
            },
            destroy = { old -> glOps.delete(old) },
        )
    } catch (_: UploadFailedException) {
        false
    }

    fun handleContextLost() {
        allocatedBuffers = null
        tierState = RegionWaterMeshTierState(initialTier = tierState.currentDeviceTier)
    }

    fun destroy() {
        allocatedBuffers?.let(glOps::delete)
        allocatedBuffers = null
        tierState = RegionWaterMeshTierState(initialTier = tierState.currentDeviceTier)
    }
}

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

/** Low-level OpenGL ES 3.0 `GL_TEXTURE_2D_ARRAY` calls, injectable for pure-JVM testing. */
interface GlesTerrainArrayGlOps {
    fun createArrayTexture(dim: Int, levels: Int, srgb: Boolean): Int
    fun uploadSlice(textureId: Int, layer: Int, dim: Int, buffer: ByteBuffer)
    fun generateMipmaps(textureId: Int)
    fun deleteTexture(textureId: Int)
}

internal object DefaultGlesTerrainArrayGlOps : GlesTerrainArrayGlOps {
    override fun createArrayTexture(dim: Int, levels: Int, srgb: Boolean): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0
        val safeLevels = levels.coerceAtLeast(1)
        val internalFormat = if (srgb) GLES30.GL_SRGB8_ALPHA8 else GLES30.GL_RGBA8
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
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
        return texId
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

/**
 * Sky dome, 256x256 terrain heightmap + 4-band splat composition, animated region/prim water,
 * camera-facing billboard particles + 3D sky beacon, and orthographic worn HUD pass for the
 * OpenGL ES 3.0/2.0 viewer engine.
 */
class GlesEnvironmentPasses(
    private val textures: GlesTextureCache,
    private val isEs3: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    private val supportsSrgb8A8: Boolean = isEs3,
    private val terrainArrayGlOps: GlesTerrainArrayGlOps = DefaultGlesTerrainArrayGlOps,
    terrainSliceCacheOverride: TerrainPbrSliceCache? = null,
    private val allowGpuMipmapGeneration: Boolean = true,
    maxTerrainArrayDimension: Int = textures.maxTextureSize,
    private val allowTerrainPbrArrays: Boolean = true,
) {
    private var currentDeviceTier: DeviceTier = deviceTier

    internal val useTerrainPbrArrays: Boolean
        get() = isEs3 && allowTerrainPbrArrays && currentDeviceTier != DeviceTier.CONSTRAINED

    // ---- Sky dome ----
    private var skyVbo = 0
    private var skyIbo = 0
    private var skyIndexCount = 0
    private var skyVboBytes = 0L
    private var skyIboBytes = 0L
    private var horizonColor = floatArrayOf(0.55f, 0.72f, 0.92f)
    private var zenithColor = floatArrayOf(0.18f, 0.36f, 0.74f)
    private var horizonLinearColor = floatArrayOf(0.55f, 0.72f, 0.92f)
    private var zenithLinearColor = floatArrayOf(0.18f, 0.36f, 0.74f)
    private var sunDir = floatArrayOf(0.4f, 0.3f, 0.85f)
    private var sunColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    private var sunLinearColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    private var sceneLightColor = floatArrayOf(1.0f, 0.95f, 0.85f)
    private var moonDir = floatArrayOf(-0.4f, -0.3f, -0.85f)
    private var cloudTint = floatArrayOf(0.95f, 0.96f, 0.98f, 0.45f)
    private var starIntensity = 0f
    private var waterNormalId: UUID? = null
    private var waterNormalGlId = 0
    private var waterNormalFlipY = false
    private var waterFresnel = floatArrayOf(0.4f, 0.25f)
    private var waterWaveDirs = floatArrayOf(1.0f, 0.3f, 0.4f, 0.75f)
    private var waterRoughness = WaterGlint.glintRoughness(Env.DEFAULT_WATER.blurMultiplier).toFloat()

    // ---- Terrain ----
    private var terrainCompTex = 0
    private var terrainCompTexSize = 0
    private var terrainCompUploadBuffer: ByteBuffer? = null
    private val terrainUploadPool =
        NativeBufferPool(
            minSlabBytes = 4 * 1024,
            maxRetainedSlabBytes = 128 * 1024,
            maxTotalRetainedBytes = 512L * 1024L,
        )
    private val terrainChunkSink =
        object : GlesTerrainChunkSink<GlesMeshBuffer> {
            override fun chunkVertexCount(chunk: GlesMeshBuffer): Int = chunk.vertexCount

            override fun chunkIndexCount(chunk: GlesMeshBuffer): Int = chunk.indexCount

            override fun updateChunkVertices(
                chunk: GlesMeshBuffer,
                face: MeshFace,
            ): Boolean = GlesGeometryBuilder.updateStaticVertices(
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
            ): Boolean = uploadTerrainComposition(size, bytes, rect, fullUpload)
        }
    private val terrainChunkUpdater =
        GlesTerrainChunkUpdater(
            sink = terrainChunkSink,
            throttle = TerrainRebuildThrottle(),
            defaultStep = if (useTerrainPbrArrays) TerrainLodPolicy.STEP_FULL else TerrainLodPolicy.STEP_MEDIUM,
        )
    private val detailGlIds = IntArray(4)
    private val detailApplied = BooleanArray(4)
    private val detailIds = arrayOfNulls<UUID>(4)
    private val detailIsPreview = BooleanArray(4)
    private val detailFlipY = BooleanArray(4)
    private val resolvedDetailIdsScratch = MutableList(4) { FaceAppearance.NULL_ID }
    internal val es2Fallbacks: Array<FloatArray> = Array(4) { TerrainComposition.FALLBACK_COLORS[it].copyOf() }
    internal val es2BaseColorFactors: Array<FloatArray> = Array(4) { floatArrayOf(1f, 1f, 1f) }
    internal val es2EmissiveFactors: Array<FloatArray> = Array(4) { floatArrayOf(0f, 0f, 0f) }

    // ---- Terrain PBR 2D-Array Pipeline (ES 3.0) ----
    private val terrainArrayMaxDimensionCap: Int =
        minOf(textures.maxTextureSize, maxTerrainArrayDimension.coerceAtLeast(1))
    internal var terrainPbrArrayDimension: Int =
        resolveTerrainPbrArrayDimension(deviceTier, terrainArrayMaxDimensionCap)
        private set
    internal val terrainPbrState: TerrainPbrLayerState = TerrainPbrLayerState()
    internal val secondaryTrimCooldown: TerrainSecondaryTrimCooldown = TerrainSecondaryTrimCooldown()
    private var lastTerrainUpdateNanos: Long = 0L
    private var hasTerrainUpdateNanos: Boolean = false
    internal val terrainSliceCache: TerrainPbrSliceCache =
        terrainSliceCacheOverride ?: TerrainPbrSliceCache(
            dim = terrainPbrArrayDimension,
            maxEntries = resolveTerrainPbrSliceCacheMaxEntries(deviceTier),
        )
    internal val terrainPbrUploader: TerrainPbrArrayUploader<Int> =
        TerrainPbrArrayUploader(
            dim = terrainPbrArrayDimension,
            supportsRgba8Mipmaps = isEs3 && allowGpuMipmapGeneration,
            supportsSrgb8A8Mipmaps = isEs3 && allowGpuMipmapGeneration,
            stagingPool = createTerrainPbrStagingPool(deviceTier),
            createTexture = { dim, mipPlan ->
                terrainArrayGlOps.createArrayTexture(dim, mipPlan.levels, srgb = false)
            },
            createSrgbTexture = { dim, mipPlan ->
                terrainArrayGlOps.createArrayTexture(dim, mipPlan.levels, srgb = supportsSrgb8A8)
            },
            bindTexture = { _, _ -> },
            uploadSlice = { texId, layer, dim, buf, _, callback ->
                try {
                    terrainArrayGlOps.uploadSlice(texId, layer, dim, buf)
                } finally {
                    callback.run()
                }
            },
            generateMipmaps = { texId -> terrainArrayGlOps.generateMipmaps(texId) },
            destroyTexture = { texId -> terrainArrayGlOps.deleteTexture(texId) },
        )
    private var defaultDetailArrayTex = 0
    private var defaultNormalArrayTex = 0
    private var defaultMrArrayTex = 0
    private var defaultEmissiveArrayTex = 0
    private var lastTerrainTextureCapabilityUrl: String? = null
    private val uploadedTerrainSliceIds = ArrayList<UUID>(16)
    private var terrainTriplanarEnabled: Boolean = false
    private var terrainTriplanarFadeStartMeters: Float = 0f
    private var terrainTriplanarFadeEndMeters: Float = 0f

    // ---- Water ----
    private val waterMeshController = GlesWaterMeshTierController(initialTier = deviceTier)
    private var waterScaleAbove = 0.0299f
    private var waterScaleBelow = 0.2f
    private var waterRawFogDensity = 2f
    private var waterFogModifier = 0.25
    private var hasEnvironmentWaterFog = false
    private val waterDisplacerRects = FloatArray(WaterPrimRender.MAX_DISPLACERS * 4)
    private val waterDisplacerWakes = FloatArray(WaterPrimRender.MAX_DISPLACERS)
    private var waterTerrainHeightTex = 0
    private var waterTerrainHeightVersion = -1
    private var waterTerrainHeightMinZ = 0f
    private var waterTerrainHeightSpanZ = 1f
    private var waterTerrainHeightBuf: ByteBuffer? = null
    private val waterRippleField = GlesWaterRippleField()
    private val waterModelMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    // ---- Particles + Sky Beacon (lazily allocated on first active draw) ----
    private var effectCapacities = resolveGlesEffectBufferCapacities(deviceTier)
    private var particleVbo = 0
    private var particleIbo = 0
    private var particleVboBytes = 0L
    private var particleIboBytes = 0L
    private val particleStride = GlesParticleBatchPacker.VERTEX_STRIDE_BYTES
    private var maxParticles = effectCapacities.maxParticles
    private var maxBeacons = effectCapacities.maxBeacons
    private var particlePacker: GlesParticleBatchPacker? = null
    private var particleData: ByteBuffer? = null
    private var activeParticleTexFlipYLoc = -1
    private var activeParticleUseSceneDepthLoc = -1
    private var activeParticleFogModeLoc = -1
    private var activeParticleUseSceneDepth = false
    private var activeParticleCounters: GlesFrameCounters? = null
    private val shouldRenderParticleTexture: (UUID) -> Boolean = { texId ->
        isParticleTextureReady(texId)
    }

    private fun isParticleTextureReady(texId: UUID): Boolean {
        if (AvatarTextureSlots.isInvisibleTexture(texId)) return false
        val hasRequestedTexture = texId != FaceAppearance.NULL_ID && texId != FaceAppearance.BLANK_ID
        return FilamentRenderPolicy.shouldRenderParticleBatch(
            hasRequestedTexture = hasRequestedTexture,
            textureResident = hasRequestedTexture && textures.peekResident(texId) != null,
        )
    }

    private val particleDrawSink =
        object : GlesParticleDrawSink {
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
                        resolveParticleSoftFadeMode(activeParticleUseSceneDepth, blendMode),
                    )
                }
                if (activeParticleFogModeLoc >= 0) {
                    GLES20.glUniform1f(activeParticleFogModeLoc, resolveParticleFogMode(blendMode))
                }
                GLES20.glBlendFunc(
                    resolveParticleBlendSrcFactor(blendMode),
                    resolveParticleBlendDstFactor(blendMode),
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
                    GLES20.glUniform1f(activeParticleUseSceneDepthLoc, PARTICLE_SOFT_FADE_DISABLED)
                }
                if (activeParticleFogModeLoc >= 0) {
                    GLES20.glUniform1f(activeParticleFogModeLoc, PARTICLE_FOG_MODE_DISABLED)
                }
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexByteOffset)
                activeParticleCounters?.recordIndexedTriangles(indexCount)
            }
        }

    // ---- World-Space Weather Precipitation Volume (lazily allocated on first active draw) ----
    private var weatherVbo = 0
    private var weatherIbo = 0
    private var weatherVboBytes = 0L
    private var weatherIboBytes = 0L
    private var weatherDropCount = effectCapacities.maxWeatherDrops
    private val weatherStride = GlesEffectBufferCapacities.WEATHER_VERTEX_STRIDE_BYTES // pos3f + uv2f + seed2f

    internal val particleCapacity: Int get() = maxParticles
    internal val beaconCapacity: Int get() = maxBeacons
    internal val weatherCapacity: Int get() = weatherDropCount
    internal val isParticleBuffersAllocated: Boolean
        get() = particleVbo != 0 || particleIbo != 0 || particleData != null || particlePacker != null
    internal val isWeatherBuffersAllocated: Boolean
        get() = weatherVbo != 0 || weatherIbo != 0

    // ---- Directional Sun/Moon Shadow Map (ES 3.0) ----
    private var shadowFbo = 0
    private var shadowDepthTex = 0
    private var shadowSize = 0
    private var shadowDepthBytesPerPixel = 0
    private val shadowLightView = FloatArray(16)
    private val shadowLightViewScratch = FloatArray(16)
    private val shadowLightProj = FloatArray(16)
    private val shadowLightViewProj = FloatArray(16)
    private val shadowDepthClear = floatArrayOf(1.0f)
    private val shadowUvScratch = FloatArray(DRAW_UV_SCRATCH_SIZE)
    private val sunShadowDrawState = GlesDrawShadowState()
    private val terrainIdentity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var shadowCacheValid = false
    private var shadowLastSnapX = Float.NaN
    private var shadowLastSnapY = Float.NaN
    private var shadowLastSnapZ = Float.NaN
    private var shadowLastLightDirX = Float.NaN
    private var shadowLastLightDirY = Float.NaN
    private var shadowLastLightDirZ = Float.NaN
    private var shadowLastStructuralVersion = Long.MIN_VALUE
    private var shadowLastSize = 0
    private var shadowLastHalfExtent = Float.NaN
    private var shadowLastRenderTerrain = false
    private var shadowFramesSinceLastRedraw = 0
    private val shadowCastersScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(128)
    private val shadowBatchScratch = GlesShadowBatchScratch<GlesMeshBuffer>()
    var shadowActiveThisFrame: Boolean = false
        private set
    var shadowRedrawnThisFrame: Boolean = false
        private set
    val shadowMapTexId: Int get() = shadowDepthTex
    val shadowMapSize: Int get() = shadowSize
    internal val hasAllocatedShadowTargets: Boolean
        get() = shadowFbo != 0 || shadowDepthTex != 0 || projectorShadowPass.targetBytes > 0L
    internal val hasAllocatedTerrainPbrArrays: Boolean
        get() = terrainPbrUploader.detailArrayTex != null ||
            terrainPbrUploader.normalArrayTex != null ||
            terrainPbrUploader.mrArrayTex != null ||
            terrainPbrUploader.emissiveArrayTex != null ||
            defaultDetailArrayTex != 0 ||
            defaultNormalArrayTex != 0 ||
            defaultMrArrayTex != 0 ||
            defaultEmissiveArrayTex != 0
    val shadowTargetBytes: Long
        get() = computeGlesShadowTargetBytes(
            hasShadowDepthTexture = shadowDepthTex != 0,
            shadowSize = shadowSize,
            depthBytesPerPixel = shadowDepthBytesPerPixel,
        ) + projectorShadowPass.targetBytes
    val estimatedGeometryBytes: Long
        get() {
            var terrainBytes = 0L
            terrainChunkUpdater.forEachChunk { chunk ->
                terrainBytes += chunk.estimatedGpuBytes()
            }
            return computeGlesEnvironmentGeometryBytes(
                skyBytes = if (skyVbo != 0 || skyIbo != 0) skyVboBytes + skyIboBytes else 0L,
                waterPlaneBytes = waterMeshController.totalBytes,
                terrainChunkBytes = terrainBytes,
                particleBufferBytes = if (particleVbo != 0 || particleIbo != 0) particleVboBytes + particleIboBytes else 0L,
                weatherBufferBytes = if (weatherVbo != 0 || weatherIbo != 0) weatherVboBytes + weatherIboBytes else 0L,
            )
        }

    /**
     * Resident GPU texture byte estimate for environment-owned textures: ES 3.0 4-layer terrain
     * PBR arrays (`terrainPbrUploader`) plus the 64x64 `GL_LUMINANCE` `waterTerrainHeightTex`
     * (4 KiB when allocated). Zero-allocation.
     */
    val estimatedGpuTextureBytes: Long
        get() = terrainPbrUploader.estimatedGpuBytes +
            if (waterTerrainHeightTex != 0) WATER_TERRAIN_HEIGHT_BYTES else 0L
    val lightViewProjMatrix: FloatArray get() = shadowLightViewProj

    // ---- Dual-Slot Spot Projector Shadow Atlas (ES 3.0, 2 * slotSize x slotSize) ----
    private val projectorShadowPass = GlesProjectorShadowPass(isEs3 = isEs3)
    val projectorShadowActiveThisFrame: Boolean get() = projectorShadowPass.activeThisFrame
    val projectorShadowRedrawnThisFrame: Boolean get() = projectorShadowPass.redrawnThisFrame
    val projectorShadowMapTexId: Int get() = projectorShadowPass.mapTexId
    val projectorShadowMapSize: Int get() = projectorShadowPass.mapSize
    val projectorShadowAtlasWidth: Int get() = projectorShadowPass.atlasWidth
    val projectorShadowAtlasHeight: Int get() = projectorShadowPass.atlasHeight
    val projectorShadowActiveSlotCount: Int get() = projectorShadowPass.activeSlotCount
    val projectorShadowViewProjMatrix: FloatArray get() = projectorShadowPass.viewProjMatrix

    val isTerrainReady: Boolean get() = terrainChunkUpdater.isReady
    val isCloudsActive: Boolean get() = cloudTint[3] > 0.02f
    val isStarsActive: Boolean get() = starIntensity > 0.02f

    fun initGpuResources() {
        buildSkyDome()
        buildWaterPlane()
        if (useTerrainPbrArrays) {
            ensureDefaultTerrainArrays()
        }
    }

    /**
     * Recomputes tier-scaled particle, beacon, weather, and terrain texture dimension capacities
     * for [tier] and releases any resident effect/staging buffers or oversized terrain textures so
     * the next active frame reallocates at the new tier's limits.
     */
    fun updateDeviceTier(
        tier: DeviceTier,
        hasCurrentGlContext: Boolean = true,
    ) {
        val wasUsingTerrainPbrArrays = useTerrainPbrArrays
        val upgraded = tier.ordinal > currentDeviceTier.ordinal
        currentDeviceTier = tier
        val nowUsingTerrainPbrArrays = useTerrainPbrArrays
        waterMeshController.updateDeviceTier(tier)
        if (upgraded) {
            secondaryTrimCooldown.clear()
        }
        val next = resolveGlesEffectBufferCapacities(tier)
        effectCapacities = next
        maxParticles = next.maxParticles
        maxBeacons = next.maxBeacons
        weatherDropCount = next.maxWeatherDrops
        if (hasCurrentGlContext) {
            releaseParticleBuffers()
            releaseWeatherBuffers()
        }
        val prevDim = terrainPbrArrayDimension
        val nextDim = resolveTerrainPbrArrayDimension(tier, terrainArrayMaxDimensionCap)
        terrainPbrArrayDimension = nextDim
        releaseTerrainStagingBuffers()
        if (wasUsingTerrainPbrArrays && !nowUsingTerrainPbrArrays) {
            secondaryTrimCooldown.clear()
            val nextCacheEntries = resolveTerrainPbrSliceCacheMaxEntries(tier)
            val _ = terrainSliceCache.updateConfig(nextDim, nextCacheEntries)
            terrainSliceCache.reset()
            terrainPbrUploader.updateDimension(nextDim)
            terrainPbrUploader.updateStagingLimits(tier)
            terrainPbrUploader.trimStagingPool()
            terrainPbrUploader.clearCpuSlices()
            if (hasCurrentGlContext) {
                releaseTerrainPbrArrays()
            }
            terrainPbrState.clearAll { textures.touch(it) }
            resetEs2TerrainDetailSlots(touchTextures = true)
        } else if (nowUsingTerrainPbrArrays) {
            val nextCacheEntries = resolveTerrainPbrSliceCacheMaxEntries(tier)
            val dimChanged = terrainSliceCache.updateConfig(nextDim, nextCacheEntries)
            terrainPbrUploader.updateDimension(nextDim)
            terrainPbrUploader.updateStagingLimits(tier)
            if (!wasUsingTerrainPbrArrays) {
                if (hasCurrentGlContext) {
                    ensureDefaultTerrainArrays()
                }
                resetEs2TerrainDetailSlots(touchTextures = true)
            } else if (dimChanged) {
                terrainPbrUploader.trimStagingPool()
                if (hasCurrentGlContext) {
                    releaseTerrainPbrArrayTextures()
                }
            }
        } else if (nextDim < prevDim) {
            for (i in detailIds.indices) {
                val id = detailIds[i] ?: continue
                val resident = textures.peekResident(id)
                if (resident != null &&
                    (maxOf(resident.width, resident.height) > nextDim || resident.targetMaxDimension > nextDim)
                ) {
                    val _ = textures.evictTexture(id)
                }
            }
            resetEs2TerrainDetailSlots(touchTextures = true)
        }
    }

    /** Releases particle/beacon GPU VBO/IBO and direct native staging memory. Safe when unallocated. */
    fun releaseParticleBuffers() {
        val bufs = intArrayOf(particleVbo, particleIbo).filter { it != 0 }.toIntArray()
        if (bufs.isNotEmpty()) {
            GLES20.glDeleteBuffers(bufs.size, bufs, 0)
        }
        particleVbo = 0
        particleIbo = 0
        particleVboBytes = 0L
        particleIboBytes = 0L
        particleData = null
        particlePacker = null
    }

    /** Releases weather precipitation GPU VBO/IBO buffers. Safe when unallocated. */
    fun releaseWeatherBuffers() {
        val bufs = intArrayOf(weatherVbo, weatherIbo).filter { it != 0 }.toIntArray()
        if (bufs.isNotEmpty()) {
            GLES20.glDeleteBuffers(bufs.size, bufs, 0)
        }
        weatherVbo = 0
        weatherIbo = 0
        weatherVboBytes = 0L
        weatherIboBytes = 0L
    }

    /**
     * Releases direct native ByteBuffer staging slabs used for terrain chunk VBO uploads,
     * splatmap composition uploads, and ES 3.0 PBR texture-array slice staging. Safe when
     * unallocated; all reallocate lazily on demand.
     */
    fun releaseTerrainStagingBuffers() {
        terrainCompUploadBuffer = null
        terrainUploadPool.clear()
        if (useTerrainPbrArrays) {
            terrainSliceCache.trim()
            terrainPbrUploader.trimStagingPool()
            terrainPbrUploader.clearCpuSlices()
        }
    }

    private fun lastTerrainUpdateNanosOrClock(): Long = if (hasTerrainUpdateNanos) lastTerrainUpdateNanos else System.nanoTime()

    private fun releaseSecondaryTerrainPbrArrayTextures() {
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
    fun trimTerrainMemory(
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
    fun resetTerrainPbrCaches() {
        secondaryTrimCooldown.clear()
        if (!useTerrainPbrArrays) return
        releaseTerrainPbrArrayTextures()
        terrainPbrUploader.trimStagingPool()
        terrainPbrUploader.clearCpuSlices()
        terrainPbrState.clearAll { textures.touch(it) }
        terrainSliceCache.reset()
    }

    /**
     * Release terrain PBR texture arrays and reset layer/slice state on region change so stale
     * slices from the previous region are not retained across teleports.
     */
    fun resetTerrainForRegionChange() {
        secondaryTrimCooldown.clear()
        releaseTerrainStagingBuffers()
        resetTerrainPbrCaches()
        resetEs2TerrainDetailSlots(touchTextures = true)
        releaseWaterTerrainHeightTexture()
    }

    internal val terrainStagingPoolPooledBytes: Long
        get() = terrainUploadPool.pooledBytes +
            (terrainCompUploadBuffer?.capacity()?.toLong() ?: 0L) +
            terrainPbrUploader.stagingPool.pooledBytes

    internal fun seedTerrainStagingBuffersForTest(
        compUploadBytes: Int = 1024,
        uploadPoolSlabBytes: Int = 8 * 1024,
    ) {
        if (compUploadBytes > 0) {
            terrainCompUploadBuffer = ByteBuffer.allocateDirect(compUploadBytes).order(ByteOrder.nativeOrder())
        }
        if (uploadPoolSlabBytes > 0) {
            terrainUploadPool.release(terrainUploadPool.acquire(uploadPoolSlabBytes))
        }
    }

    internal fun seedWaterTerrainHeightTextureForTest(texId: Int) {
        waterTerrainHeightTex = texId
    }

    private fun ensureDefaultTerrainArrays() {
        if (!useTerrainPbrArrays) return
        if (defaultDetailArrayTex == 0) {
            defaultDetailArrayTex = createSolidTerrainArrayTexture(255, 255, 255, 255, srgb = supportsSrgb8A8)
        }
        if (defaultNormalArrayTex == 0) {
            defaultNormalArrayTex = createSolidTerrainArrayTexture(128, 128, 255, 255, srgb = false)
        }
        if (defaultMrArrayTex == 0) {
            defaultMrArrayTex = createSolidTerrainArrayTexture(255, 255, 255, 255, srgb = false)
        }
        if (defaultEmissiveArrayTex == 0) {
            defaultEmissiveArrayTex = createSolidTerrainArrayTexture(255, 255, 255, 255, srgb = supportsSrgb8A8)
        }
    }

    private fun createSolidTerrainArrayTexture(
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
    fun releaseTerrainPbrArrays() {
        releaseTerrainPbrArrayTextures()
        releaseDefaultTerrainArrays()
    }

    private fun releaseDefaultTerrainArrays() {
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

    private fun releaseTerrainPbrArrayTextures() {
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

    private fun resetEs2TerrainDetailSlots(touchTextures: Boolean) {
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

    private fun resolveEs3TerrainSlice(id: UUID, expectedSliceBytes: Int): ByteArray? {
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
                return resampled
            }
        }
        return terrainSliceCache.requestOrGet(id, textures.textureFetcher)
            ?.takeIf { it.size == expectedSliceBytes }
            ?.also { uploadedTerrainSliceIds += id }
    }

    fun updateEnvironment(
        sample: EnvSample,
        waterHeight: Float,
        camera: FloatArray,
        lighting: Lighting,
    ) {
        val sky = sample.sky
        val st = sample.state
        val rawHorizon = Env.atmosphereColor(sky, st, doubleArrayOf(1.0, 0.0, 0.05))
        val rawZenith = Env.atmosphereColor(sky, st, doubleArrayOf(0.0, 0.0, 1.0))
        val horizon = Env.toneMapSky(rawHorizon)
        val zenith = Env.toneMapSky(rawZenith)
        val mappedSun = GlesSkyColorPolicy.toneMapSunColor(st.sunDiffuse)
        horizonLinearColor = floatArrayOf(rawHorizon[0].toFloat(), rawHorizon[1].toFloat(), rawHorizon[2].toFloat())
        zenithLinearColor = floatArrayOf(rawZenith[0].toFloat(), rawZenith[1].toFloat(), rawZenith[2].toFloat())
        horizonColor = floatArrayOf(horizon[0].toFloat(), horizon[1].toFloat(), horizon[2].toFloat())
        zenithColor = floatArrayOf(zenith[0].toFloat(), zenith[1].toFloat(), zenith[2].toFloat())
        sunDir = floatArrayOf(st.sunDirection[0].toFloat(), st.sunDirection[1].toFloat(), st.sunDirection[2].toFloat())
        sunLinearColor =
            floatArrayOf(st.sunDiffuse[0].toFloat(), st.sunDiffuse[1].toFloat(), st.sunDiffuse[2].toFloat())
        sunColor =
            floatArrayOf(mappedSun[0].toFloat(), mappedSun[1].toFloat(), mappedSun[2].toFloat())
        sceneLightColor =
            floatArrayOf(st.lightDiffuse[0].toFloat(), st.lightDiffuse[1].toFloat(), st.lightDiffuse[2].toFloat())
        moonDir =
            floatArrayOf(st.moonDirection[0].toFloat(), st.moonDirection[1].toFloat(), st.moonDirection[2].toFloat())
        val cloudCov = sky.cloudPosDensity1[2].toFloat().coerceIn(0f, 1f)
        cloudTint =
            floatArrayOf(
                sky.cloudColor[0].toFloat().coerceIn(0f, 1.5f),
                sky.cloudColor[1].toFloat().coerceIn(0f, 1.5f),
                sky.cloudColor[2].toFloat().coerceIn(0f, 1.5f),
                cloudCov,
            )
        starIntensity = starAlpha(sky.starBrightness).toFloat().coerceIn(0f, 1f)

        val w = sample.water
        waterFresnel[0] = w.fresnelScale.toFloat()
        waterFresnel[1] = w.fresnelOffset.toFloat()
        waterWaveDirs[0] = w.wave1Direction[0].toFloat()
        waterWaveDirs[1] = w.wave1Direction[1].toFloat()
        waterWaveDirs[2] = w.wave2Direction[0].toFloat()
        waterWaveDirs[3] = w.wave2Direction[1].toFloat()
        waterScaleAbove = w.scaleAbove.toFloat()
        waterScaleBelow = w.scaleBelow.toFloat()
        waterRoughness = WaterGlint.glintRoughness(w.blurMultiplier).toFloat()
        waterRawFogDensity = w.fogDensity.toFloat()
        waterFogModifier = w.fogMod
        hasEnvironmentWaterFog = true
        val nextWaterNormalId = w.normalMap.takeUnless { it == FaceAppearance.NULL_ID }
        val prevWaterNormalId = waterNormalId
        if (prevWaterNormalId != null && prevWaterNormalId != nextWaterNormalId) {
            textures.touch(prevWaterNormalId)
        }
        val waterNormalTex = nextWaterNormalId?.let { textures.get(it, allowCompactRgb565 = false) }
        waterNormalGlId = waterNormalTex?.glId ?: 0
        waterNormalId = if (waterNormalGlId != 0) nextWaterNormalId else null
        waterNormalFlipY = waterNormalTex?.isTopDown == true

        lighting.lightDir =
            floatArrayOf(st.lightDirection[0].toFloat(), st.lightDirection[1].toFloat(), st.lightDirection[2].toFloat())
        lighting.lightColor = sceneLightColor
        lighting.ambient =
            floatArrayOf(
                sample.ambientColor[0].toFloat().coerceAtLeast(0.18f),
                sample.ambientColor[1].toFloat().coerceAtLeast(0.18f),
                sample.ambientColor[2].toFloat().coerceAtLeast(0.20f),
            )
        lighting.sky = horizonColor
        val eyeBelow = WaterFog.cameraUnderWater(camera[2].toDouble(), waterHeight.toDouble())
        lighting.fogColor = floatArrayOf(w.fogColor[0].toFloat(), w.fogColor[1].toFloat(), w.fogColor[2].toFloat())
        lighting.fogDensity = WaterFog.modifiedWaterFogDensity(w.fogDensity, w.fogMod, eyeBelow).toFloat()
        lighting.fogKS = WaterFog.waterFogKS(st.lightDirection[2]).toFloat()
        lighting.waterHeight = waterHeight
    }

    fun updateTerrain(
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
                val allowSecondaryMaps = !secondaryTrimCooldown.isSuppressed(nowNanos)
                val expectedSliceBytes = terrainPbrArrayDimension * terrainPbrArrayDimension * 4
                uploadedTerrainSliceIds.clear()
                try {
                    reconcileTerrainPbrLayers(
                        info = info,
                        state = terrainPbrState,
                        pbrEnabled = pbrEnabled,
                        allowSecondaryMaps = allowSecondaryMaps,
                        requestMaterial = { id -> requestMaterial?.invoke(id) },
                        peekMaterial = { id -> peekMaterial?.invoke(id) },
                        resolveDetailSlice = { id -> resolveEs3TerrainSlice(id, expectedSliceBytes) },
                        resolveNormalSlice = { id -> resolveEs3TerrainSlice(id, expectedSliceBytes) },
                        resolveMrSlice = { id -> resolveEs3TerrainSlice(id, expectedSliceBytes) },
                        resolveOcclusionSlice = { id -> resolveEs3TerrainSlice(id, expectedSliceBytes) },
                        resolveEmissiveSlice = { id -> resolveEs3TerrainSlice(id, expectedSliceBytes) },
                        uploadDetailSlice = { slot, rgba -> terrainPbrUploader.uploadDetailSlice(slot, rgba) },
                        uploadNormalSlice = { slot, rgba -> terrainPbrUploader.uploadNormalSlice(slot, rgba) },
                        uploadMrSlice = { slot, rgba -> terrainPbrUploader.uploadMrSlice(slot, rgba) },
                        uploadOcclusionSlice = { slot, rgba -> terrainPbrUploader.uploadOcclusionSlice(slot, rgba) },
                        uploadEmissiveSlice = { slot, rgba -> terrainPbrUploader.uploadEmissiveSlice(slot, rgba) },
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
                } finally {
                    uploadedTerrainSliceIds.clear()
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
            )
        if (uploadedChunks > 0 || (hadTerrain && !terrainChunkUpdater.isReady)) {
            shadowCacheValid = false
        }
        updateWaterTerrainHeightTexture(h)
    }

    fun drawSky(
        program: GlesProgram?,
        viewRotProj: FloatArray,
        timeSeconds: Float,
        aurora: AuroraAtmosphereFrame,
        directToneMap: Boolean = true,
        allowAurora: Boolean = true,
        counters: GlesFrameCounters? = null,
    ) {
        if (program == null || skyVbo == 0 || skyIbo == 0) return
        val activeHorizon =
            GlesSkyColorPolicy.selectHorizonZenith(horizonLinearColor, horizonColor, directToneMap)
        val activeZenith =
            GlesSkyColorPolicy.selectHorizonZenith(zenithLinearColor, zenithColor, directToneMap)
        val activeSun =
            GlesSkyColorPolicy.selectHorizonZenith(sunLinearColor, sunColor, directToneMap)
        GLES20.glDepthMask(false)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        program.use()
        GLES20.glUniformMatrix4fv(program.uniform("uViewProj"), 1, false, viewRotProj, 0)
        GLES20.glUniform3fv(program.uniform("uHorizonColor"), 1, activeHorizon, 0)
        GLES20.glUniform3fv(program.uniform("uZenithColor"), 1, activeZenith, 0)
        GLES20.glUniform3fv(program.uniform("uSunDir"), 1, sunDir, 0)
        GLES20.glUniform3fv(program.uniform("uSunColor"), 1, activeSun, 0)
        GLES20.glUniform3fv(program.uniform("uMoonDir"), 1, moonDir, 0)
        GLES20.glUniform4fv(program.uniform("uCloudTint"), 1, cloudTint, 0)
        GLES20.glUniform1f(program.uniform("uStarIntensity"), starIntensity)
        GLES20.glUniform1f(program.uniform("uTime"), timeSeconds)
        GLES20.glUniform1f(program.uniform("uAuroraStrength"), if (allowAurora) aurora.auroraStrength else 0f)
        GLES20.glUniform1f(program.uniform("uAuroraPhase"), aurora.auroraPhase)
        GLES20.glUniform3fv(program.uniform("uAuroraPrimary"), 1, aurora.auroraPrimaryColor, 0)
        GLES20.glUniform3fv(program.uniform("uAuroraSecondary"), 1, aurora.auroraSecondaryColor, 0)
        val linearOutLoc = program.uniform("uLinearOutput")
        if (linearOutLoc >= 0) {
            GLES20.glUniform1f(linearOutLoc, if (!directToneMap) 1f else 0f)
        }

        val locPos = program.attrib("aPosition")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyVbo)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, skyIbo)
        if (locPos >= 0) {
            GLES20.glEnableVertexAttribArray(locPos)
            GLES20.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, 12, 0)
        }
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, skyIndexCount, GLES20.GL_UNSIGNED_SHORT, 0)
        counters?.recordIndexedTriangles(skyIndexCount)
        if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES20.glDepthMask(true)
    }

    fun drawTerrain(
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

            GLES20.glUniform4f(
                program.uniform("uDetailUse"),
                resolveTerrainSrgbUseFlag(terrainPbrState.detailApplied[0], supportsSrgb8A8),
                resolveTerrainSrgbUseFlag(terrainPbrState.detailApplied[1], supportsSrgb8A8),
                resolveTerrainSrgbUseFlag(terrainPbrState.detailApplied[2], supportsSrgb8A8),
                resolveTerrainSrgbUseFlag(terrainPbrState.detailApplied[3], supportsSrgb8A8),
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
                resolveTerrainSrgbUseFlag(terrainPbrState.emissiveApplied[0], supportsSrgb8A8),
                resolveTerrainSrgbUseFlag(terrainPbrState.emissiveApplied[1], supportsSrgb8A8),
                resolveTerrainSrgbUseFlag(terrainPbrState.emissiveApplied[2], supportsSrgb8A8),
                resolveTerrainSrgbUseFlag(terrainPbrState.emissiveApplied[3], supportsSrgb8A8),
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
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    /**
     * Renders a single-map directional Sun/Moon depth shadow map on OpenGL ES 3.0 when
     * [sunShadowsEnabled] is active, battery saver is off, and the adaptive governor / GPU load
     * state has not shed sun shadows.
     */
    fun renderSunShadowMap(
        depthProgram: GlesProgram?,
        riggedDepthProgram: GlesProgram?,
        maskedDepthProgram: GlesProgram? = null,
        maskedRiggedDepthProgram: GlesProgram? = null,
        depthInstancedProgram: GlesProgram? = null,
        maskedDepthInstancedProgram: GlesProgram? = null,
        whiteTextureId: Int = 0,
        elapsedSeconds: Float = 0f,
        nowNanos: Long = 0L,
        uniformBuffers: GlesUniformBuffers,
        uboReady: Boolean,
        opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
        lighting: Lighting,
        focusPos: Vec3,
        viewportWidth: Int,
        viewportHeight: Int,
        shadowDetail: Int,
        shadowResolutionScale: Float,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        sunCascadeReduction: Int = 0,
        gpuOverloaded: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        structuralVersion: Long = 0L,
        hasDynamicSceneMotion: Boolean = false,
        counters: GlesFrameCounters? = null,
    ) {
        shadowActiveThisFrame = false
        shadowRedrawnThisFrame = false
        if (!shouldRenderGlesSunShadowMap(
                isEs3 = isEs3,
                shadowDetail = shadowDetail,
                batterySaverEnabled = batterySaverEnabled,
                sunCascadeReduction = sunCascadeReduction,
                gpuOverloaded = gpuOverloaded,
                deviceTier = deviceTier,
            )
        ) {
            destroyShadowResources()
            return
        }
        if (depthProgram == null) {
            invalidateShadowCache()
            return
        }

        val lx = lighting.lightDir[0]
        val ly = lighting.lightDir[1]
        val lz = lighting.lightDir[2]
        val len = sqrt(lx * lx + ly * ly + lz * lz)
        if (len < 1e-4f || lz / len <= 0.03f) {
            invalidateShadowCache()
            return
        }
        val dirX = lx / len
        val dirY = ly / len
        val dirZ = lz / len

        val prevFbo = shadowFbo
        val prevTex = shadowDepthTex
        val prevSize = shadowSize
        if (!ensureShadowTarget(
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                shadowDetail = shadowDetail,
                resolutionScale = shadowResolutionScale,
                gpuOverloaded = gpuOverloaded,
                batterySaverEnabled = batterySaverEnabled,
                deviceTier = deviceTier,
            )
        ) {
            invalidateShadowCache()
            return
        }
        val targetReallocated = shadowFbo != prevFbo || shadowDepthTex != prevTex || shadowSize != prevSize

        val shadowPolicy = resolveGlesSunShadowCasterPolicy(
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
        )
        val halfExtent = shadowPolicy.halfExtent
        val lightDist = GLES_SUN_SHADOW_LIGHT_DIST
        buildGlesSunShadowLightView(
            focusX = focusPos.x,
            focusY = focusPos.y,
            focusZ = focusPos.z,
            dirX = dirX,
            dirY = dirY,
            dirZ = dirZ,
            shadowSize = shadowSize,
            outLightView = shadowLightViewScratch,
            halfExtent = halfExtent,
            lightDist = lightDist,
        )
        val snapX = shadowLightViewScratch[12]
        val snapY = shadowLightViewScratch[13]
        val snapZ = shadowLightViewScratch[14]
        val texelWorld = (halfExtent * 2f) / shadowSize.coerceAtLeast(1)
        val elapsedFrames = shadowFramesSinceLastRedraw + 1
        val halfExtentChanged =
            !shadowCacheValid ||
                !shadowLastHalfExtent.isFinite() ||
                halfExtent != shadowLastHalfExtent
        val lightDirChanged =
            !shadowCacheValid ||
                hasGlesSunShadowLightDirChanged(
                    prevDirX = shadowLastLightDirX,
                    prevDirY = shadowLastLightDirY,
                    prevDirZ = shadowLastLightDirZ,
                    curDirX = dirX,
                    curDirY = dirY,
                    curDirZ = dirZ,
                )
        val snappedOriginChanged =
            !shadowCacheValid ||
                hasGlesSunShadowSnappedOriginChanged(
                    prevSnapX = shadowLastSnapX,
                    prevSnapY = shadowLastSnapY,
                    prevSnapZ = shadowLastSnapZ,
                    curSnapX = snapX,
                    curSnapY = snapY,
                    curSnapZ = snapZ,
                    zEpsilon = texelWorld,
                )
        val mustRedraw = shouldRedrawGlesSunShadowMap(
            hasValidCachedShadow = shadowCacheValid && shadowFbo != 0 && shadowDepthTex != 0,
            targetReallocated = targetReallocated,
            framesSinceLastRedraw = elapsedFrames,
            structuralVersionChanged = structuralVersion != shadowLastStructuralVersion,
            terrainVisibilityChanged = renderTerrain != shadowLastRenderTerrain,
            shadowSizeChanged = shadowSize != shadowLastSize,
            lightDirChanged = lightDirChanged,
            snappedOriginChanged = snappedOriginChanged,
            hasDynamicSceneMotion = hasDynamicSceneMotion,
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
            halfExtentChanged = halfExtentChanged,
        )
        if (!mustRedraw) {
            shadowFramesSinceLastRedraw = elapsedFrames
            shadowActiveThisFrame = true
            return
        }

        shadowLightViewScratch.copyInto(shadowLightView, destinationOffset = 0, startIndex = 0, endIndex = 16)
        Matrix.orthoM(
            shadowLightProj,
            0,
            -halfExtent,
            halfExtent,
            -halfExtent,
            halfExtent,
            GLES_SUN_SHADOW_NEAR,
            GLES_SUN_SHADOW_FAR,
        )
        Matrix.multiplyMM(shadowLightViewProj, 0, shadowLightProj, 0, shadowLightView, 0)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo)
        GLES20.glViewport(0, 0, shadowSize, shadowSize)
        GLES20.glColorMask(false, false, false, false)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES30.glClearBufferfv(GLES30.GL_DEPTH, 0, shadowDepthClear, 0)
        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
        GLES20.glPolygonOffset(2.0f, 4.0f)

        sunShadowDrawState.beginPass()
        var activeProg: GlesProgram? = null
        var lastBoneMatrices: FloatArray? = null
        var lastBoneCount = -1
        var boundTex = -1
        var cullEnabled = true
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)

        if (renderTerrain && isTerrainReady) {
            depthProgram.use()
            activeProg = depthProgram
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            cullEnabled = false
            GLES20.glUniformMatrix4fv(depthProgram.uniform("uLightViewProj"), 1, false, shadowLightViewProj, 0)
            val terrainModelLoc = if (depthProgram.uModelLoc >= 0) depthProgram.uModelLoc else depthProgram.uniform("uModel")
            if (terrainModelLoc >= 0) {
                GLES20.glUniformMatrix4fv(terrainModelLoc, 1, false, terrainIdentity, 0)
            }
            terrainChunkUpdater.forEachChunk { chunk ->
                if (isTerrainChunkInGlesSunShadowVolume(
                        boundsCenter = chunk.boundsCenter,
                        boundsHalfExtents = chunk.boundsHalfExtents,
                        lightView = shadowLightView,
                        halfExtent = halfExtent,
                    )
                ) {
                    GlesGeometryBuilder.drawMesh(depthProgram, chunk)
                    counters?.recordIndexedTriangles(chunk.indexCount)
                }
            }
        }

        val _ = collectGlesSunShadowCasters(
            opaqueItems = opaqueItems,
            lightView = shadowLightView,
            policy = shadowPolicy,
            outCasters = shadowCastersScratch,
        )
        renderGlesShadowDepthCasters(
            depthProgram = depthProgram,
            riggedDepthProgram = riggedDepthProgram,
            maskedDepthProgram = maskedDepthProgram,
            maskedRiggedDepthProgram = maskedRiggedDepthProgram,
            depthInstancedProgram = depthInstancedProgram,
            maskedDepthInstancedProgram = maskedDepthInstancedProgram,
            isEs3 = isEs3,
            shadowBatchScratch = shadowBatchScratch,
            whiteTextureId = whiteTextureId,
            elapsedSeconds = elapsedSeconds,
            nowNanos = nowNanos,
            uniformBuffers = uniformBuffers,
            uboReady = uboReady,
            lightViewProj = shadowLightViewProj,
            casters = shadowCastersScratch,
            drawState = sunShadowDrawState,
            uvScratch = shadowUvScratch,
            initialActiveProg = activeProg,
            initialCullEnabled = cullEnabled,
            counters = counters,
        )
        shadowCacheValid = true
        shadowLastSnapX = snapX
        shadowLastSnapY = snapY
        shadowLastSnapZ = snapZ
        shadowLastLightDirX = dirX
        shadowLastLightDirY = dirY
        shadowLastLightDirZ = dirZ
        shadowLastStructuralVersion = structuralVersion
        shadowLastSize = shadowSize
        shadowLastHalfExtent = halfExtent
        shadowLastRenderTerrain = renderTerrain
        shadowFramesSinceLastRedraw = 0
        shadowActiveThisFrame = true
        shadowRedrawnThisFrame = true
    }

    fun renderProjectorShadowMap(
        depthProgram: GlesProgram?,
        riggedDepthProgram: GlesProgram?,
        maskedDepthProgram: GlesProgram? = null,
        maskedRiggedDepthProgram: GlesProgram? = null,
        depthInstancedProgram: GlesProgram? = null,
        maskedDepthInstancedProgram: GlesProgram? = null,
        whiteTextureId: Int = 0,
        elapsedSeconds: Float = 0f,
        nowNanos: Long = 0L,
        uniformBuffers: GlesUniformBuffers,
        uboReady: Boolean,
        opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
        primaryProjector: SpotProjector?,
        secondaryProjector: SpotProjector? = null,
        shadowDetail: Int,
        shadowResolutionScale: Float = 1f,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        allowSpotShadows: Boolean = true,
        sunCascadeReduction: Int = 0,
        gpuOverloaded: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        structuralVersion: Long = 0L,
        hasDynamicSceneMotion: Boolean = false,
        counters: GlesFrameCounters? = null,
    ) {
        projectorShadowPass.render(
            depthProgram = depthProgram,
            riggedDepthProgram = riggedDepthProgram,
            maskedDepthProgram = maskedDepthProgram,
            maskedRiggedDepthProgram = maskedRiggedDepthProgram,
            depthInstancedProgram = depthInstancedProgram,
            maskedDepthInstancedProgram = maskedDepthInstancedProgram,
            whiteTextureId = whiteTextureId,
            elapsedSeconds = elapsedSeconds,
            nowNanos = nowNanos,
            uniformBuffers = uniformBuffers,
            uboReady = uboReady,
            opaqueItems = opaqueItems,
            primaryProjector = primaryProjector,
            secondaryProjector = secondaryProjector,
            shadowDetail = shadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            batterySaverEnabled = batterySaverEnabled,
            renderTerrain = renderTerrain,
            isTerrainReady = isTerrainReady,
            terrainIdentity = terrainIdentity,
            terrainChunkUpdater = terrainChunkUpdater,
            shadowDepthClear = shadowDepthClear,
            sunShadowDrawState = sunShadowDrawState,
            shadowUvScratch = shadowUvScratch,
            shadowCastersScratch = shadowCastersScratch,
            shadowBatchScratch = shadowBatchScratch,
            allowSpotShadows = allowSpotShadows,
            sunCascadeReduction = sunCascadeReduction,
            gpuOverloaded = gpuOverloaded,
            deviceTier = deviceTier,
            structuralVersion = structuralVersion,
            hasDynamicSceneMotion = hasDynamicSceneMotion,
            counters = counters,
        )
    }

    private fun ensureShadowTarget(
        viewportWidth: Int,
        viewportHeight: Int,
        shadowDetail: Int,
        resolutionScale: Float,
        gpuOverloaded: Boolean,
        batterySaverEnabled: Boolean,
        deviceTier: DeviceTier,
    ): Boolean {
        if (!isEs3) return false
        val targetSize = resolveGlesSunShadowMapSize(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            shadowDetail = shadowDetail,
            shadowResolutionScale = resolutionScale,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = batterySaverEnabled,
            deviceTier = deviceTier,
        )
        if (shadowFbo != 0 && shadowDepthTex != 0 && shadowSize == targetSize) return true
        destroyShadowResources()

        val target = createGlesShadowDepthTarget(targetSize) ?: return false
        shadowFbo = target.fbo
        shadowDepthTex = target.depthTex
        shadowSize = targetSize
        shadowDepthBytesPerPixel = target.depthBytesPerPixel
        return true
    }

    /**
     * Release the directional sun shadow framebuffer and depth texture to reclaim VRAM while
     * keeping other environment resources alive for lazy reallocation on the next active pass.
     * Must be called while the EGL context is current.
     */
    fun releaseShadowTargets() {
        destroyShadowResources()
        projectorShadowPass.destroyResources()
    }

    private fun invalidateShadowCache() {
        shadowCacheValid = false
        shadowLastSnapX = Float.NaN
        shadowLastSnapY = Float.NaN
        shadowLastSnapZ = Float.NaN
        shadowLastLightDirX = Float.NaN
        shadowLastLightDirY = Float.NaN
        shadowLastLightDirZ = Float.NaN
        shadowLastStructuralVersion = Long.MIN_VALUE
        shadowLastSize = 0
        shadowLastHalfExtent = Float.NaN
        shadowLastRenderTerrain = false
        shadowFramesSinceLastRedraw = 0
        shadowRedrawnThisFrame = false
    }

    private fun destroyShadowResources() {
        if (shadowFbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(shadowFbo), 0)
            shadowFbo = 0
        }
        if (shadowDepthTex != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(shadowDepthTex), 0)
            shadowDepthTex = 0
        }
        shadowSize = 0
        shadowDepthBytesPerPixel = 0
        shadowActiveThisFrame = false
        invalidateShadowCache()
    }

    fun updateWaterRipples(
        avatarX: Float,
        avatarY: Float,
        avatarZ: Float,
        waterHeight: Float,
        dtSeconds: Float,
        config: WaterRippleTierConfig,
    ) {
        val _ = waterRippleField.update(
            avatarX = avatarX,
            avatarY = avatarY,
            avatarZ = avatarZ,
            waterHeight = waterHeight,
            dtSeconds = dtSeconds,
            config = config,
        )
    }

    fun drawWater(
        program: GlesProgram?,
        viewProj: FloatArray,
        waterHeight: Float,
        timeSeconds: Float,
        lighting: Lighting,
        cameraPos: FloatArray,
        waterPrims: Collection<GlesWaterPrimRenderer.GlesPrimWater>,
        linearOutput: Boolean = false,
        frustumCuller: FrustumCuller? = null,
        viewMatrix: FloatArray? = null,
        viewportWidth: Int = 1,
        viewportHeight: Int = 1,
        cameraNear: Float = 0.25f,
        cameraFar: Float = 512f,
        refractColorTexId: Int = 0,
        refractDepthTexId: Int = 0,
        planarReflectionTexId: Int = 0,
        planarReflectionMatrix: FloatArray? = null,
        planarReflectionMaxLod: Float = 0f,
        regionDisplacers: List<WaterPrimRender.DisplacerCutGeometry> = emptyList(),
        counters: GlesFrameCounters? = null,
    ) {
        if (program == null) return
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        program.use()
        val uModelLoc = program.uniform("uModel")
        val uTimeLoc = program.uniform("uTime")
        val uWaterHeightLoc = program.uniform("uWaterHeight")
        val uFogColorLoc = program.uniform("uFogColor")
        val uFogDensityLoc = program.uniform("uFogDensity")
        val uFresnelLoc = program.uniform("uFresnelParams")
        val uWaveDirsLoc = program.uniform("uWaveDirs")
        val uWaterWaveParamsLoc = program.uniform("uWaterWaveParams")
        val uWaveFrequencyLoc = program.uniform("uWaveFrequency")
        val uWavePhaseLoc = program.uniform("uWavePhase")
        val uWaveAmplitudeLoc = program.uniform("uWaveAmplitude")
        val uWaveDirection01Loc = program.uniform("uWaveDirection01")
        val uWaveDirection23Loc = program.uniform("uWaveDirection23")
        val uUnderwaterParamsLoc = program.uniform("uUnderwaterParams")
        val uUnderwaterOpticsLoc = program.uniform("uUnderwaterOptics")
        val uDisplacerCountLoc = program.uniform("uDisplacerCount")
        val uDisplacerRect0Loc = program.uniform("uDisplacerRect0")
        val uDisplacerRect1Loc = program.uniform("uDisplacerRect1")
        val uDisplacerRect2Loc = program.uniform("uDisplacerRect2")
        val uDisplacerRect3Loc = program.uniform("uDisplacerRect3")
        val uDisplacerWakesLoc = program.uniform("uDisplacerWakes")
        val uWaterPassFlagsLoc = program.uniform("uWaterPassFlags")
        val uRefractionParamsLoc = program.uniform("uRefractionParams")

        val regionRawFog = if (hasEnvironmentWaterFog) waterRawFogDensity else lighting.fogDensity
        val regionFogMod = if (hasEnvironmentWaterFog) waterFogModifier else 0.0
        val regionUnderwater = GlesWaterUniformPolicy.resolveRegionUnderwater(
            cameraZ = cameraPos[2],
            waterHeight = waterHeight,
            rawFogDensity = regionRawFog,
            fogModifier = regionFogMod,
            fogKS = lighting.fogKS,
        )

        fun uploadUnderwater(state: GlesWaterUniformPolicy.UnderwaterUniformState) {
            if (uUnderwaterParamsLoc >= 0) {
                GLES20.glUniform4f(
                    uUnderwaterParamsLoc,
                    if (state.isUnderwater) 1f else 0f,
                    state.fogKS,
                    state.volumetric,
                    state.snellStrength,
                )
            }
            if (uUnderwaterOpticsLoc >= 0) {
                GLES20.glUniform4f(
                    uUnderwaterOpticsLoc,
                    state.meniscusFactor,
                    lighting.ambient[0],
                    lighting.ambient[1],
                    lighting.ambient[2],
                )
            }
        }

        fun uploadDisplacers(cuts: List<WaterPrimRender.DisplacerCutGeometry>) {
            val count = GlesWaterUniformPolicy.packDisplacers(cuts, waterDisplacerRects, waterDisplacerWakes)
            if (uDisplacerCountLoc >= 0) {
                GLES20.glUniform1f(uDisplacerCountLoc, count.toFloat())
            }
            if (count > 0) {
                if (uDisplacerRect0Loc >= 0) {
                    GLES20.glUniform4fv(uDisplacerRect0Loc, 1, waterDisplacerRects, 0)
                }
                if (count > 1 && uDisplacerRect1Loc >= 0) {
                    GLES20.glUniform4fv(uDisplacerRect1Loc, 1, waterDisplacerRects, 4)
                }
                if (count > 2 && uDisplacerRect2Loc >= 0) {
                    GLES20.glUniform4fv(uDisplacerRect2Loc, 1, waterDisplacerRects, 8)
                }
                if (count > 3 && uDisplacerRect3Loc >= 0) {
                    GLES20.glUniform4fv(uDisplacerRect3Loc, 1, waterDisplacerRects, 12)
                }
                if (uDisplacerWakesLoc >= 0) {
                    GLES20.glUniform4fv(uDisplacerWakesLoc, 1, waterDisplacerWakes, 0)
                }
            }
        }

        GLES20.glUniformMatrix4fv(program.uniform("uViewProj"), 1, false, viewProj, 0)
        GLES20.glUniform1f(uTimeLoc, timeSeconds)
        GLES20.glUniform3fv(program.uniform("uCameraPos"), 1, cameraPos, 0)
        GLES20.glUniform1f(uWaterHeightLoc, waterHeight)
        GLES20.glUniform3fv(uFogColorLoc, 1, lighting.fogColor, 0)
        GLES20.glUniform1f(uFogDensityLoc, regionUnderwater.fogDensity)
        uploadUnderwater(regionUnderwater)
        uploadDisplacers(regionDisplacers)
        val waterSkyColor = if (linearOutput) horizonLinearColor else lighting.sky
        val waterZenithColor = if (linearOutput) zenithLinearColor else zenithColor
        val waterSunColor = if (linearOutput) sunLinearColor else sunColor
        GLES20.glUniform3fv(program.uniform("uSkyColor"), 1, waterSkyColor, 0)
        val uZenithLoc = program.uniform("uZenithColor")
        if (uZenithLoc >= 0) GLES20.glUniform3fv(uZenithLoc, 1, waterZenithColor, 0)
        val uSunLoc = program.uniform("uSunColor")
        if (uSunLoc >= 0) GLES20.glUniform3fv(uSunLoc, 1, waterSunColor, 0)
        GLES20.glUniform3fv(program.uniform("uLightDir"), 1, lighting.lightDir, 0)
        GLES20.glUniform3fv(program.uniform("uLightColor"), 1, lighting.lightColor, 0)
        GLES20.glUniform2fv(uFresnelLoc, 1, waterFresnel, 0)
        GLES20.glUniform4fv(uWaveDirsLoc, 1, waterWaveDirs, 0)
        val linearOutLoc = program.uniform("uLinearOutput")
        if (linearOutLoc >= 0) {
            GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
        }

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val hasNorm = waterNormalGlId != 0
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (hasNorm) waterNormalGlId else textures.whiteTextureId)
        GLES20.glUniform1i(program.uniform("uNormalMap"), 0)
        GLES20.glUniform1f(program.uniform("uUseNormalMap"), if (hasNorm) 1f else 0f)
        GLES20.glUniform1f(program.uniform("uNormalMapFlipY"), if (hasNorm && waterNormalFlipY) 1f else 0f)

        val hasTerrainHeight = waterTerrainHeightTex != 0
        val rippleActive = waterRippleField.isActive && waterRippleField.activeTextureId != 0
        val regionSurfaceFlags = GlesWaterUniformPolicy.resolveRegionSurfaceFlags(
            hasTerrainHeight = hasTerrainHeight,
            rippleActive = rippleActive,
        )
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (hasTerrainHeight) waterTerrainHeightTex else textures.whiteTextureId,
        )
        val uTerrainHeightMapLoc = program.uniform("uTerrainHeightMap")
        if (uTerrainHeightMapLoc >= 0) GLES20.glUniform1i(uTerrainHeightMapLoc, 1)
        val uUseTerrainHeightLoc = program.uniform("uUseTerrainHeight")
        if (uUseTerrainHeightLoc >= 0) GLES20.glUniform1f(uUseTerrainHeightLoc, regionSurfaceFlags.useTerrainHeight)
        val uTerrainHeightRangeLoc = program.uniform("uTerrainHeightRange")
        if (uTerrainHeightRangeLoc >= 0) {
            GLES20.glUniform2f(uTerrainHeightRangeLoc, waterTerrainHeightMinZ, waterTerrainHeightSpanZ)
        }

        val useRefractColor = isEs3 && refractColorTexId != 0
        val useRefractDepth = useRefractColor && refractDepthTexId != 0
        val usePlanarRefl = isEs3 && planarReflectionTexId != 0
        val regionRefractPlan =
            app.linkpoint.core.scene.WaterPrimRefraction.resolve(
                refractionAbove = waterScaleAbove,
                refractionBelow = waterScaleBelow,
                mode = app.linkpoint.core.scene.RefractionMode.SIMPLE,
                depth = app.linkpoint.core.scene.WaterPrimRefraction.DEFAULT_DEPTH_METERS,
                dispersion = 0f,
                eyeBelowWater = cameraPos[2] < waterHeight,
            )
        if (isEs3) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(
                GLES20.GL_TEXTURE_2D,
                if (useRefractColor) refractColorTexId else textures.whiteTextureId,
            )
            val uRefractColLoc = program.uniform("uRefractionColorMap")
            if (uRefractColLoc >= 0) GLES20.glUniform1i(uRefractColLoc, 2)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(
                GLES20.GL_TEXTURE_2D,
                if (useRefractDepth) refractDepthTexId else textures.whiteTextureId,
            )
            val uRefractDepthLoc = program.uniform("uRefractionDepthMap")
            if (uRefractDepthLoc >= 0) GLES20.glUniform1i(uRefractDepthLoc, 3)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
            GLES20.glBindTexture(
                GLES20.GL_TEXTURE_2D,
                if (usePlanarRefl) planarReflectionTexId else textures.whiteTextureId,
            )
            val uPlanarReflLoc = program.uniform("uPlanarReflectionMap")
            if (uPlanarReflLoc >= 0) GLES20.glUniform1i(uPlanarReflLoc, 4)

            val uVpNearFarLoc = program.uniform("uViewportNearFar")
            if (uVpNearFarLoc >= 0) {
                GLES20.glUniform4f(
                    uVpNearFarLoc,
                    1f / viewportWidth.coerceAtLeast(1).toFloat(),
                    1f / viewportHeight.coerceAtLeast(1).toFloat(),
                    cameraNear.coerceAtLeast(0.01f),
                    cameraFar.coerceAtLeast(cameraNear + 1f),
                )
            }
            val uViewMatLoc = program.uniform("uViewMatrix")
            if (uViewMatLoc >= 0) {
                GLES20.glUniformMatrix4fv(uViewMatLoc, 1, false, viewMatrix ?: terrainIdentity, 0)
            }
            val uPlanarReflMatLoc = program.uniform("uPlanarReflectionMatrix")
            if (uPlanarReflMatLoc >= 0) {
                GLES20.glUniformMatrix4fv(uPlanarReflMatLoc, 1, false, planarReflectionMatrix ?: viewProj, 0)
            }
            val uPlanarReflParamsLoc = program.uniform("uPlanarReflectionParams")
            if (uPlanarReflParamsLoc >= 0) {
                GLES20.glUniform4f(
                    uPlanarReflParamsLoc,
                    waterRoughness,
                    if (usePlanarRefl) planarReflectionMaxLod.coerceAtLeast(0f) else 0f,
                    WaterMaterialDriver.DEFAULT_SHORE_FOAM_DEPTH_METERS,
                    WaterMaterialDriver.DEFAULT_SHORE_FOAM_STRENGTH,
                )
            }
            if (uWaterPassFlagsLoc >= 0) {
                GLES20.glUniform4f(
                    uWaterPassFlagsLoc,
                    if (useRefractColor) 1f else 0f,
                    if (useRefractDepth) 1f else 0f,
                    if (usePlanarRefl) 1f else 0f,
                    0f,
                )
            }
            if (uRefractionParamsLoc >= 0) {
                GLES20.glUniform4f(
                    uRefractionParamsLoc,
                    regionRefractPlan.offsetScale,
                    regionRefractPlan.depthMeters,
                    regionRefractPlan.dispersion,
                    regionRefractPlan.eta ?: 0f,
                )
            }
            val lvpLoc = program.uniform("uLightViewProj")
            if (lvpLoc >= 0) {
                GLES20.glUniformMatrix4fv(lvpLoc, 1, false, shadowLightViewProj, 0)
            }
            val shadowMapLoc = program.uniform("uShadowMap")
            if (shadowMapLoc >= 0) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE6)
                GLES20.glBindTexture(
                    GLES20.GL_TEXTURE_2D,
                    if (shadowActiveThisFrame && shadowDepthTex != 0) shadowDepthTex else textures.whiteTextureId,
                )
                GLES20.glUniform1i(shadowMapLoc, 6)
            }
            val shadowParamsLoc = program.uniform("uShadowParams")
            if (shadowParamsLoc >= 0) {
                val texel = if (shadowSize > 0) 1f / shadowSize.toFloat() else 0.001f
                GLES20.glUniform4f(
                    shadowParamsLoc,
                    if (shadowActiveThisFrame && shadowDepthTex != 0) 1f else 0f,
                    texel,
                    0.0025f,
                    0.68f,
                )
            }
        }

        val rippleUnit = if (isEs3) 5 else 2
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + rippleUnit)
        GLES20.glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (rippleActive) waterRippleField.activeTextureId else textures.whiteTextureId,
        )
        val uRippleMapLoc = program.uniform("uRippleMap")
        if (uRippleMapLoc >= 0) GLES20.glUniform1i(uRippleMapLoc, rippleUnit)
        val uRippleBoundsLoc = program.uniform("uRippleBounds")
        if (uRippleBoundsLoc >= 0) {
            if (rippleActive) {
                GLES20.glUniform4f(
                    uRippleBoundsLoc,
                    waterRippleField.centerX,
                    waterRippleField.centerY,
                    waterRippleField.invWorldSize,
                    waterRippleField.normalStrength,
                )
            } else {
                GLES20.glUniform4f(uRippleBoundsLoc, 0f, 0f, 0f, 0f)
            }
        }
        val uUseRippleMapLoc = program.uniform("uUseRippleMap")
        if (uUseRippleMapLoc >= 0) GLES20.glUniform1f(uUseRippleMapLoc, regionSurfaceFlags.useRippleMap)

        fun uploadSurfaceFlags(flags: GlesWaterUniformPolicy.SurfaceFlags) {
            if (uUseTerrainHeightLoc >= 0) GLES20.glUniform1f(uUseTerrainHeightLoc, flags.useTerrainHeight)
            if (uUseRippleMapLoc >= 0) GLES20.glUniform1f(uUseRippleMapLoc, flags.useRippleMap)
        }

        fun uploadVertexWaves(waves: GlesWaterUniformPolicy.VertexWaveUniformState) {
            if (uWaterWaveParamsLoc >= 0) {
                GLES20.glUniform4f(
                    uWaterWaveParamsLoc,
                    waves.cameraFollow,
                    waves.displacementScale,
                    waves.dynamicWaves,
                    0f,
                )
            }
        }

        if (uWaveFrequencyLoc >= 0) {
            GLES20.glUniform4fv(uWaveFrequencyLoc, 1, GlesWaterUniformPolicy.WAVE_FREQUENCY, 0)
        }
        if (uWavePhaseLoc >= 0) {
            GLES20.glUniform4fv(uWavePhaseLoc, 1, GlesWaterUniformPolicy.WAVE_PHASE, 0)
        }
        if (uWaveAmplitudeLoc >= 0) {
            GLES20.glUniform4fv(uWaveAmplitudeLoc, 1, GlesWaterUniformPolicy.WAVE_AMPLITUDE, 0)
        }
        if (uWaveDirection01Loc >= 0) {
            GLES20.glUniform4fv(uWaveDirection01Loc, 1, GlesWaterUniformPolicy.WAVE_DIRECTION_01, 0)
        }
        if (uWaveDirection23Loc >= 0) {
            GLES20.glUniform4fv(uWaveDirection23Loc, 1, GlesWaterUniformPolicy.WAVE_DIRECTION_23, 0)
        }
        val regionVertexWaves = GlesWaterUniformPolicy.resolveRegionVertexWaves(
            usesLodGrid = waterMeshController.usesLodGrid,
            deviceTier = waterMeshController.currentDeviceTier,
        )
        uploadVertexWaves(regionVertexWaves)

        // 1. Region water plane (tier-gated WaterLodGrid or flat quad)
        val activeWaterVbo = waterMeshController.vbo
        val activeWaterIbo = waterMeshController.ibo
        val activeWaterIndexCount = waterMeshController.indexCount
        if (activeWaterVbo != 0 && activeWaterIbo != 0 && activeWaterIndexCount > 0) {
            Matrix.setIdentityM(waterModelMatrix, 0)
            waterModelMatrix[14] = waterHeight
            GLES20.glUniformMatrix4fv(uModelLoc, 1, false, waterModelMatrix, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, activeWaterVbo)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, activeWaterIbo)
            val locPos = program.attrib("aPosition")
            val locUv = program.attrib("aUv")
            if (locPos >= 0) {
                GLES20.glEnableVertexAttribArray(locPos)
                GLES20.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, 12, 0)
            }
            if (locUv >= 0) {
                GLES20.glDisableVertexAttribArray(locUv)
                GLES20.glVertexAttrib2f(locUv, 0f, 0f)
            }
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, activeWaterIndexCount, GLES20.GL_UNSIGNED_SHORT, 0)
            counters?.recordIndexedTriangles(activeWaterIndexCount)
            if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        }

        // 2. Marked water prims (Killer Frost / studio water prims — directional analytic sky + refraction)
        if (waterPrims.isNotEmpty()) {
            var drewAnyPrim = false
            for (prim in waterPrims) {
                if (frustumCuller != null && !GlesWaterPrimRenderer.isSurfaceVisible(prim, frustumCuller)) {
                    continue
                }
                if (!drewAnyPrim) {
                    uploadSurfaceFlags(GlesWaterUniformPolicy.resolvePrimSurfaceFlags())
                    uploadVertexWaves(GlesWaterUniformPolicy.resolvePrimVertexWaves())
                    drewAnyPrim = true
                }
                Matrix.setIdentityM(waterModelMatrix, 0)
                waterModelMatrix[14] = prim.waterLevel
                val primUnderwater = GlesWaterUniformPolicy.resolvePrimUnderwater(
                    prim = prim,
                    cameraZ = cameraPos[2],
                    fogKS = lighting.fogKS,
                )
                GLES20.glUniformMatrix4fv(uModelLoc, 1, false, waterModelMatrix, 0)
                GLES20.glUniform1f(uWaterHeightLoc, prim.waterLevel)
                GLES20.glUniform1f(uTimeLoc, if (prim.dynamicWaves) timeSeconds * prim.timeScale else 0f)
                GLES20.glUniform3fv(uFogColorLoc, 1, prim.fogColor, 0)
                GLES20.glUniform1f(uFogDensityLoc, primUnderwater.fogDensity)
                GLES20.glUniform2fv(uFresnelLoc, 1, prim.fresnelParams, 0)
                GLES20.glUniform4fv(uWaveDirsLoc, 1, prim.waveDirs, 0)
                uploadUnderwater(primUnderwater)
                uploadDisplacers(prim.displacerCuts)
                if (isEs3) {
                    val primPlan = GlesWaterPrimRenderer.resolveRefractionPlan(prim, cameraPos[2])
                    if (uWaterPassFlagsLoc >= 0) {
                        GLES20.glUniform4f(
                            uWaterPassFlagsLoc,
                            if (useRefractColor) 1f else 0f,
                            if (useRefractDepth) 1f else 0f,
                            0f,
                            prim.caustics.coerceIn(0f, 10f),
                        )
                    }
                    if (uRefractionParamsLoc >= 0) {
                        GLES20.glUniform4f(
                            uRefractionParamsLoc,
                            primPlan.offsetScale,
                            primPlan.depthMeters,
                            primPlan.dispersion,
                            primPlan.eta ?: 0f,
                        )
                    }
                }
                GlesGeometryBuilder.drawMesh(program, prim.surfaceBuffer)
                counters?.recordIndexedTriangles(prim.surfaceBuffer.indexCount)
            }

            // Restore region water uniforms after per-prim overrides.
            if (drewAnyPrim) {
                GLES20.glUniform1f(uTimeLoc, timeSeconds)
                GLES20.glUniform1f(uWaterHeightLoc, waterHeight)
                GLES20.glUniform3fv(uFogColorLoc, 1, lighting.fogColor, 0)
                GLES20.glUniform1f(uFogDensityLoc, regionUnderwater.fogDensity)
                GLES20.glUniform2fv(uFresnelLoc, 1, waterFresnel, 0)
                GLES20.glUniform4fv(uWaveDirsLoc, 1, waterWaveDirs, 0)
                uploadUnderwater(regionUnderwater)
                uploadDisplacers(regionDisplacers)
                uploadSurfaceFlags(regionSurfaceFlags)
                uploadVertexWaves(regionVertexWaves)
                if (isEs3) {
                    if (uWaterPassFlagsLoc >= 0) {
                        GLES20.glUniform4f(
                            uWaterPassFlagsLoc,
                            if (useRefractColor) 1f else 0f,
                            if (useRefractDepth) 1f else 0f,
                            if (usePlanarRefl) 1f else 0f,
                            0f,
                        )
                    }
                    if (uRefractionParamsLoc >= 0) {
                        GLES20.glUniform4f(
                            uRefractionParamsLoc,
                            regionRefractPlan.offsetScale,
                            regionRefractPlan.depthMeters,
                            regionRefractPlan.dispersion,
                            regionRefractPlan.eta ?: 0f,
                        )
                    }
                }
            }
        }

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private var legacySingleParticleBatch: ParticleBatchSet? = null

    fun drawParticlesAndBeacon(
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

    fun drawParticlesAndBeacon(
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
    ) {
        if (program == null) return
        val hasParticles = particleBatches.hasAnySprites() && maxSpritesTotal > 0
        if (!hasParticles && beacon == null && categoryBeacons.isEmpty()) return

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
                GLES20.glUniform3fv(lightDirLoc, 1, lighting?.lightDir ?: DEFAULT_PARTICLE_LIGHT_DIR, 0)
            }
            val lightColorLoc = program.uniform("uLightColor")
            if (lightColorLoc >= 0) {
                GLES20.glUniform3fv(lightColorLoc, 1, lighting?.lightColor ?: DEFAULT_PARTICLE_LIGHT_COLOR, 0)
            }
            val ambientLoc = program.uniform("uAmbientColor")
            if (ambientLoc >= 0) {
                GLES20.glUniform3fv(ambientLoc, 1, lighting?.ambient ?: DEFAULT_PARTICLE_AMBIENT_COLOR, 0)
            }
            val bloomLoc = program.uniform("uBloomStrength")
            if (bloomLoc >= 0) {
                GLES20.glUniform1f(bloomLoc, bloomStrength)
            }
            val fogColorLoc = program.uniform("uFogColor")
            if (fogColorLoc >= 0) {
                val fogColor = aurora?.skyFogHorizonColor ?: lighting?.fogColor ?: DEFAULT_PARTICLE_FOG_COLOR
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
                        ?: DEFAULT_PARTICLE_FOG_COLOR
                GLES20.glUniform3fv(fogInscatterLoc, 1, fogInscatter, 0)
            }
            val waterHeightLoc = program.uniform("uWaterHeight")
            if (waterHeightLoc >= 0) {
                GLES20.glUniform1f(waterHeightLoc, lighting?.waterHeight ?: DEFAULT_PARTICLE_WATER_HEIGHT)
            }
            val waterFogColorLoc = program.uniform("uWaterFogColor")
            if (waterFogColorLoc >= 0) {
                GLES20.glUniform3fv(waterFogColorLoc, 1, lighting?.fogColor ?: DEFAULT_PARTICLE_FOG_COLOR, 0)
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
                GLES20.glUniform3fv(cameraPosLoc, 1, cameraPos ?: DEFAULT_PARTICLE_CAMERA_POS, 0)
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

    private fun updateWaterTerrainHeightTexture(h: Heightmap) {
        val ver = h.version
        if (ver == waterTerrainHeightVersion || h.patchCount <= 0) return
        val heights = h.snapshotHeights()
        val dim = WATER_TERRAIN_HEIGHT_DIM
        val step = Heightmap.SIZE / dim
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (gy in 0 until dim) {
            val rowOffset = (gy * step) * Heightmap.SIZE
            for (gx in 0 until dim) {
                val z = heights[rowOffset + gx * step]
                if (z < minZ) minZ = z
                if (z > maxZ) maxZ = z
            }
        }
        if (!minZ.isFinite() || !maxZ.isFinite()) return
        val spanZ = (maxZ - minZ).coerceAtLeast(1f)
        val buf =
            waterTerrainHeightBuf?.takeIf { it.capacity() >= dim * dim }
                ?: ByteBuffer.allocateDirect(dim * dim).order(ByteOrder.nativeOrder()).also {
                    waterTerrainHeightBuf = it
                }
        buf.clear()
        val invSpan = 255f / spanZ
        for (gy in 0 until dim) {
            val rowOffset = (gy * step) * Heightmap.SIZE
            for (gx in 0 until dim) {
                val z = heights[rowOffset + gx * step]
                val q = ((z - minZ) * invSpan).toInt().coerceIn(0, 255)
                buf.put(q.toByte())
            }
        }
        buf.flip()
        val needsAllocate = waterTerrainHeightTex == 0
        if (needsAllocate) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            waterTerrainHeightTex = ids[0]
            if (waterTerrainHeightTex == 0) return
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, waterTerrainHeightTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        if (needsAllocate) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_LUMINANCE,
                dim,
                dim,
                0,
                GLES20.GL_LUMINANCE,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
        } else {
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                0,
                0,
                dim,
                dim,
                GLES20.GL_LUMINANCE,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        waterTerrainHeightMinZ = minZ
        waterTerrainHeightSpanZ = spanZ
        waterTerrainHeightVersion = ver
    }

    private fun releaseWaterTerrainHeightTexture() {
        if (waterTerrainHeightTex != 0) {
            terrainArrayGlOps.deleteTexture(waterTerrainHeightTex)
            waterTerrainHeightTex = 0
        }
        waterTerrainHeightVersion = -1
        waterTerrainHeightMinZ = 0f
        waterTerrainHeightSpanZ = 1f
        waterTerrainHeightBuf = null
    }

    private fun uploadTerrainComposition(
        size: Int,
        bytes: ByteArray,
        rect: TerrainComposition.DirtyRect,
        fullUpload: Boolean,
    ): Boolean {
        val needsAllocate = terrainCompTex == 0 || terrainCompTexSize != size
        if (needsAllocate && !fullUpload) return false
        if (terrainCompTex == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            terrainCompTex = ids[0]
            terrainCompTexSize = 0
        }
        if (terrainCompTex == 0) return false
        val byteCount = rect.sampleCount
        val buf =
            terrainCompUploadBuffer?.takeIf { it.capacity() >= byteCount }
                ?: ByteBuffer.allocateDirect(size * size).order(ByteOrder.nativeOrder()).also {
                    terrainCompUploadBuffer = it
                }
        buf.clear()
        buf.put(bytes, 0, byteCount)
        buf.flip()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, terrainCompTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        if (needsAllocate) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_LUMINANCE,
                size,
                size,
                0,
                GLES20.GL_LUMINANCE,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
            terrainCompTexSize = size
        } else {
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                rect.x,
                rect.y,
                rect.width,
                rect.height,
                GLES20.GL_LUMINANCE,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
        }
        return true
    }

    private fun buildSkyDome() {
        val (verts, idx) = buildIcosphere(2)
        skyIndexCount = idx.size
        val vBuf =
            ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).also { b ->
                verts.forEach { b.putFloat(it) }
                b.flip()
            }
        val iBuf =
            ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).also { b ->
                idx.forEach { b.putShort(it.toShort()) }
                b.flip()
            }
        val ids = IntArray(2)
        GLES20.glGenBuffers(2, ids, 0)
        skyVbo = ids[0]
        skyIbo = ids[1]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vBuf.remaining(), vBuf, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, skyIbo)
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, iBuf.remaining(), iBuf, GLES20.GL_STATIC_DRAW)
        skyVboBytes = if (skyVbo != 0) vBuf.remaining().toLong() else 0L
        skyIboBytes = if (skyIbo != 0) iBuf.remaining().toLong() else 0L
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun buildWaterPlane() {
        waterMeshController.initialize()
    }

    private fun ensureParticleBuffers(): Boolean {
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

    private fun buildParticleBuffers(packer: GlesParticleBatchPacker) {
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

    private fun ensureWeatherBuffers(): Boolean {
        if (weatherVbo != 0 && weatherIbo != 0) return true
        if (weatherDropCount <= 0) return false
        buildWeatherBuffers()
        return weatherVbo != 0 && weatherIbo != 0
    }

    private fun buildWeatherBuffers() {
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

    fun drawWeatherPrecip(
        program: GlesProgram?,
        viewProj: FloatArray,
        frame: WeatherFrame,
        cameraPos: FloatArray,
        timeSeconds: Float,
        maxDropCount: Int = weatherDropCount,
        linearOutput: Boolean = false,
        counters: GlesFrameCounters? = null,
    ) {
        if (program == null) return
        val activeDropCount = resolveActiveWeatherDropCount(maxDropCount, weatherDropCount)
        if (activeDropCount <= 0 || !frame.isPrecipitationVisible || frame.activeDensity <= 0.01f) return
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

    /** Record all texture UUIDs currently bound to terrain detail and water normal-map samplers. */
    fun collectActiveTextures(out: MutableSet<UUID>) {
        if (useTerrainPbrArrays) {
            terrainPbrState.collectActiveTextures(out)
        } else {
            for (i in 0..3) {
                if (detailApplied[i]) {
                    detailIds[i]?.let { out += it }
                }
            }
        }
        waterNormalId?.let { out += it }
    }

    fun onBeforeDestroyTexture(
        oldGlId: Int,
        replacementGlId: Int?,
    ) {
        val replacementFlipY = replacementGlId?.takeIf { it != 0 }?.let { textures.isTopDownGlId(it) } ?: false
        handleGlesTerrainDetailTextureDestroy(
            oldGlId = oldGlId,
            replacementGlId = replacementGlId,
            detailGlIds = detailGlIds,
            detailApplied = detailApplied,
            detailIds = detailIds,
            detailIsPreview = detailIsPreview,
            detailFlipY = detailFlipY,
            replacementFlipY = replacementFlipY,
        )
        if (oldGlId != 0 && waterNormalGlId == oldGlId) {
            val validReplacement = replacementGlId?.takeIf { it != 0 }
            waterNormalGlId = validReplacement ?: 0
            waterNormalFlipY = if (validReplacement != null) replacementFlipY else false
            if (validReplacement == null) {
                waterNormalId = null
            }
        }
    }

    /** Drop stale texture UUID and GL handle state after `EGL_CONTEXT_LOST` without issuing GL delete calls. */
    fun handleContextLost() {
        terrainChunkUpdater.handleContextLost()
        terrainCompTex = 0
        terrainCompTexSize = 0
        terrainCompUploadBuffer = null
        terrainUploadPool.clear()
        secondaryTrimCooldown.clear()
        // Context lost: detach handles without issuing glDeleteTextures, even if useTerrainPbrArrays is now false.
        val _ = terrainPbrUploader.detachArrays()
        terrainPbrUploader.trimStagingPool()
        terrainPbrUploader.clearCpuSlices()
        terrainPbrState.clearAll()
        terrainSliceCache.trim()
        defaultDetailArrayTex = 0
        defaultNormalArrayTex = 0
        defaultMrArrayTex = 0
        defaultEmissiveArrayTex = 0
        resetEs2TerrainDetailSlots(touchTextures = false)
        waterNormalId = null
        waterNormalGlId = 0
        waterNormalFlipY = false
        waterTerrainHeightTex = 0
        waterTerrainHeightVersion = -1
        waterTerrainHeightMinZ = 0f
        waterTerrainHeightSpanZ = 1f
        waterTerrainHeightBuf = null
        waterRippleField.handleContextLost()
        shadowFbo = 0
        shadowDepthTex = 0
        shadowSize = 0
        shadowDepthBytesPerPixel = 0
        shadowActiveThisFrame = false
        skyVbo = 0
        skyIbo = 0
        skyVboBytes = 0L
        skyIboBytes = 0L
        waterMeshController.handleContextLost()
        projectorShadowPass.resetContextLost()
        particleVbo = 0
        particleIbo = 0
        particleVboBytes = 0L
        particleIboBytes = 0L
        particleData = null
        particlePacker = null
        weatherVbo = 0
        weatherIbo = 0
        weatherVboBytes = 0L
        weatherIboBytes = 0L
        invalidateShadowCache()
    }

    fun destroy() {
        destroyShadowResources()
        projectorShadowPass.destroyResources()
        terrainChunkUpdater.destroy()
        if (terrainCompTex != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(terrainCompTex), 0)
            terrainCompTex = 0
        }
        terrainCompTexSize = 0
        terrainCompUploadBuffer = null
        terrainUploadPool.clear()
        secondaryTrimCooldown.clear()
        releaseTerrainPbrArrayTextures()
        terrainPbrUploader.destroy()
        terrainPbrState.clearAll { textures.touch(it) }
        terrainSliceCache.clear()
        releaseDefaultTerrainArrays()
        resetEs2TerrainDetailSlots(touchTextures = true)
        waterNormalId?.let { textures.touch(it) }
        waterNormalId = null
        waterNormalGlId = 0
        waterNormalFlipY = false
        releaseWaterTerrainHeightTexture()
        waterRippleField.destroy()
        releaseParticleBuffers()
        releaseWeatherBuffers()
        waterMeshController.destroy()
        val bufs =
            intArrayOf(skyVbo, skyIbo)
                .filter {
                    it !=
                        0
                }.toIntArray()
        if (bufs.isNotEmpty()) GLES20.glDeleteBuffers(bufs.size, bufs, 0)
        skyVbo = 0
        skyIbo = 0
        skyVboBytes = 0L
        skyIboBytes = 0L
    }

    private fun buildIcosphere(subdivisions: Int): Pair<FloatArray, IntArray> {
        val t = ((1.0 + sqrt(5.0)) / 2.0).toFloat()
        val verts =
            mutableListOf(
                -1f,
                t,
                0f,
                1f,
                t,
                0f,
                -1f,
                -t,
                0f,
                1f,
                -t,
                0f,
                0f,
                -1f,
                t,
                0f,
                1f,
                t,
                0f,
                -1f,
                -t,
                0f,
                1f,
                -t,
                t,
                0f,
                -1f,
                t,
                0f,
                1f,
                -t,
                0f,
                -1f,
                -t,
                0f,
                1f,
            )

        fun normalizeAt(i: Int) {
            val x = verts[i * 3]
            val y = verts[i * 3 + 1]
            val z = verts[i * 3 + 2]
            val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
            verts[i * 3] = x / l
            verts[i * 3 + 1] = y / l
            verts[i * 3 + 2] = z / l
        }
        for (i in 0 until verts.size / 3) normalizeAt(i)
        var faces =
            mutableListOf(
                0,
                11,
                5,
                0,
                5,
                1,
                0,
                1,
                7,
                0,
                7,
                10,
                0,
                10,
                11,
                1,
                5,
                9,
                5,
                11,
                4,
                11,
                10,
                2,
                10,
                7,
                6,
                7,
                1,
                8,
                3,
                9,
                4,
                3,
                4,
                2,
                3,
                2,
                6,
                3,
                6,
                8,
                3,
                8,
                9,
                4,
                9,
                5,
                2,
                4,
                11,
                6,
                2,
                10,
                8,
                6,
                7,
                9,
                8,
                1,
            )
        repeat(subdivisions) {
            val midCache = HashMap<Long, Int>()

            fun midpoint(
                a: Int,
                b: Int,
            ): Int {
                val key = (minOf(a, b).toLong() shl 32) or maxOf(a, b).toLong()
                return midCache.getOrPut(key) {
                    val idx = verts.size / 3
                    verts += (verts[a * 3] + verts[b * 3]) * 0.5f
                    verts += (verts[a * 3 + 1] + verts[b * 3 + 1]) * 0.5f
                    verts += (verts[a * 3 + 2] + verts[b * 3 + 2]) * 0.5f
                    normalizeAt(idx)
                    idx
                }
            }
            val next = ArrayList<Int>(faces.size * 4)
            var i = 0
            while (i < faces.size) {
                val v0 = faces[i]
                val v1 = faces[i + 1]
                val v2 = faces[i + 2]
                val a = midpoint(v0, v1)
                val b = midpoint(v1, v2)
                val c = midpoint(v2, v0)
                next.addAll(listOf(v0, a, c, v1, b, a, v2, c, b, a, b, c))
                i += 3
            }
            faces = next
        }
        return verts.toFloatArray() to faces.toIntArray()
    }

    companion object {
        private const val WATER_TERRAIN_HEIGHT_DIM: Int = 64
        internal const val WATER_TERRAIN_HEIGHT_BYTES: Long =
            WATER_TERRAIN_HEIGHT_DIM.toLong() * WATER_TERRAIN_HEIGHT_DIM.toLong()
        private val DEFAULT_PARTICLE_LIGHT_DIR = floatArrayOf(0f, 0f, 1f)
        private val DEFAULT_PARTICLE_LIGHT_COLOR = floatArrayOf(1f, 1f, 1f)
        private val DEFAULT_PARTICLE_AMBIENT_COLOR = floatArrayOf(0.35f, 0.35f, 0.35f)
        private val DEFAULT_PARTICLE_FOG_COLOR = floatArrayOf(0.55f, 0.65f, 0.78f)
        private val DEFAULT_PARTICLE_CAMERA_POS = floatArrayOf(0f, 0f, 0f)
        private const val DEFAULT_PARTICLE_WATER_HEIGHT: Float = -1000f
        internal const val PARTICLE_FOG_MODE_DISABLED: Float = 0f
        internal const val PARTICLE_FOG_MODE_ALPHA: Float = 1f
        internal const val PARTICLE_FOG_MODE_ADDITIVE: Float = 2f
        internal const val PARTICLE_SOFT_FADE_DISABLED: Float = 0f
        internal const val PARTICLE_SOFT_FADE_ALPHA: Float = 1f
        internal const val PARTICLE_SOFT_FADE_RGB_AND_ALPHA: Float = 2f
        internal const val STANDARD_PARTICLE_BLEND_SRC: Int = GLES20.GL_SRC_ALPHA
        const val STANDARD_PARTICLE_BLEND_DST: Int = GLES20.GL_ONE_MINUS_SRC_ALPHA

        /**
         * Decouples `PSYS_PART_EMISSIVE_MASK` (fullbright unlit shading) from additive blending:
         * standard sprites always use alpha blending (`GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA`).
         */
        fun resolveStandardParticleBlendDstFactor(
            @Suppress("UNUSED_PARAMETER") emissive: Boolean,
        ): Int = STANDARD_PARTICLE_BLEND_DST

        /** Maps an LSL `PSYS_PART_BF_*` constant to its exact OpenGL ES `glBlendFunc` factor. */
        internal fun lslBlendFactorToGl(lslFactor: Int, fallback: Int): Int = when (lslFactor) {
            ParticleParams.BF_ONE -> GLES20.GL_ONE
            ParticleParams.BF_ZERO -> GLES20.GL_ZERO
            ParticleParams.BF_DEST_COLOR -> GLES20.GL_DST_COLOR
            ParticleParams.BF_SOURCE_COLOR -> GLES20.GL_SRC_COLOR
            ParticleParams.BF_ONE_MINUS_DEST_COLOR -> GLES20.GL_ONE_MINUS_DST_COLOR
            ParticleParams.BF_ONE_MINUS_SOURCE_COLOR -> GLES20.GL_ONE_MINUS_SRC_COLOR
            ParticleParams.BF_SOURCE_ALPHA -> GLES20.GL_SRC_ALPHA
            ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA -> GLES20.GL_ONE_MINUS_SRC_ALPHA
            else -> fallback
        }

        /** Resolves the exact OpenGL ES source blend factor from a packed [blendMode]. */
        internal fun resolveParticleBlendSrcFactor(blendMode: Int): Int = lslBlendFactorToGl(ParticleParams.unpackBlendFuncSource(blendMode), STANDARD_PARTICLE_BLEND_SRC)

        /** Resolves the exact OpenGL ES destination blend factor from a packed [blendMode]. */
        internal fun resolveParticleBlendDstFactor(blendMode: Int): Int = lslBlendFactorToGl(ParticleParams.unpackBlendFuncDest(blendMode), STANDARD_PARTICLE_BLEND_DST)

        /**
         * Classifies a particle batch's fog mode from its packed LSL [blendMode]:
         * additive destination (`GL_ONE`) uses transmittance-only fog so sparks/flames attenuate
         * cleanly without adding bright fog quads; standard alpha batches mix toward fog color.
         */
        internal fun resolveParticleFogMode(blendMode: Int): Float = if (resolveParticleBlendDstFactor(blendMode) == GLES20.GL_ONE) {
            PARTICLE_FOG_MODE_ADDITIVE
        } else {
            PARTICLE_FOG_MODE_ALPHA
        }

        /**
         * Classifies a particle batch's soft depth fade mode from [useSceneDepth] and its packed
         * LSL [blendMode]: `GL_ONE` source batches ignore source alpha during blending, so both
         * `outCol.rgb` and `outCol.a` are attenuated; all other source factors fade alpha only.
         */
        internal fun resolveParticleSoftFadeMode(useSceneDepth: Boolean, blendMode: Int): Float = when {
            !useSceneDepth -> PARTICLE_SOFT_FADE_DISABLED
            resolveParticleBlendSrcFactor(blendMode) == GLES20.GL_ONE -> PARTICLE_SOFT_FADE_RGB_AND_ALPHA
            else -> PARTICLE_SOFT_FADE_ALPHA
        }
    }
}

/**
 * Orthographic worn-HUD pass for the OpenGL ES engine: clears only the depth buffer over the
 * rendered 3D world, applies [HudLayout.fitMatrix], handles HUD taps via [HudLayout.pick], and
 * projects TalkBack [VirtualWorldNode] rectangles.
 */
internal class GlesHudPass(
    private val session: ViewerSession,
    meshes: MeshFetcher,
    sculpts: SculptFetcher,
    private val textures: GlesTextureCache,
    private val isEs3: Boolean,
    private val supportsUintIndices: Boolean = isEs3,
    private val sharedPool: SharedRenderResourcePool? = null,
    lodFactorProvider: () -> Float = { 2f },
    geometrySignature: (SimObject) -> Int = { it.params.hashCode() },
    private val uploadFacesOverride: ((SimObject, Int) -> List<GlesMeshBuffer>?)? = null,
    onHudMediaPickProvider: () -> ((PickHit) -> Unit)? = { null },
    onHudClickActionProvider: () -> ((PickHit, Int) -> Unit)? = { null },
    mediaEnabledProvider: () -> Boolean = { true },
    cameraModeProvider: () -> CameraMode = { CameraMode.ORBIT },
    showHudsInMouselookProvider: () -> Boolean = { false },
    private val materialFetcher: MaterialFetcher? = null,
    private val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    private val drawOps: GlesHudDrawOps = RealGlesHudDrawOps,
    private val uniformUploader: GlesHudUniformUploader = RealGlesHudUniformUploader,
    private val drawMeshOverride: ((GlesProgram, GlesMeshBuffer) -> Unit)? = null,
    private val uploadPackedFace: (PackedGlesMeshFace, Boolean, Boolean) -> GlesMeshBuffer? = { packed, dynamicUsage, es3 ->
        GlesGeometryBuilder.uploadPacked(packed, dynamicUsage = dynamicUsage, isEs3 = es3)
    },
    private val uploadStaticFace: (MeshFace, Boolean, NativeBufferPool?) -> GlesMeshBuffer? = { face, es3, scratchPool ->
        GlesGeometryBuilder.uploadStatic(
            face,
            dynamicUsage = false,
            isEs3 = es3,
            scratchPool = scratchPool,
            supportsUintIndices = supportsUintIndices,
        )
    },
    passCoordinatorOverride: SharedHudPassCoordinator? = null,
) {
    private class HudMember(
        val obj: SimObject,
        val placement: HudPrimPlacement,
        val faces: List<GlesMeshBuffer>,
        val apps: List<FaceAppearance?>,
        val localMatrix: FloatArray,
        val modelMatrix: FloatArray = FloatArray(16),
    )

    private class GlesHudSlot(
        val hudId: Long,
        val members: ArrayList<HudMember> = ArrayList(),
        val spinningMembers: ArrayList<HudMember> = ArrayList(),
        val layoutState: HudSlotLayoutState = HudSlotLayoutState(),
        var placements: List<HudPrimPlacement> = emptyList(),
        var extents: HudExtents? = null,
        var fingerprint: Int = 0,
        var incomplete: Boolean = false,
        var motionDirty: Boolean = false,
        var hasPendingAssets: Boolean = false,
    )

    private val passCoordinator = passCoordinatorOverride ?: SharedHudPassCoordinator(
        session = session,
        meshes = meshes,
        sculpts = sculpts,
        lodFactorProvider = lodFactorProvider,
        geometrySignature = geometrySignature,
        onHudMediaPickProvider = onHudMediaPickProvider,
        onHudClickActionProvider = onHudClickActionProvider,
        mediaEnabledProvider = mediaEnabledProvider,
        cameraModeProvider = cameraModeProvider,
        showHudsInMouselookProvider = showHudsInMouselookProvider,
    )
    private val slots = LinkedHashMap<Long, GlesHudSlot>()
    private val orthoProj = FloatArray(16)
    private var aspect: Float = 1f
    private val syncGate = HudSyncGate()
    private val drawStateTracker = GlesHudDrawStateTracker()
    private var cachedPlan: GlesHudDrawPlan<GlesMeshBuffer>? = null
    private var lastMaterialCompletionVersion: Long = Long.MIN_VALUE
    private var lastLegacyMaterialCompletionVersion: Long = Long.MIN_VALUE
    private var pendingMotionOverflow: Boolean = false
    private var anyPendingMotionHit: Boolean = false

    private val scratchVisibleSet = HashSet<Long>()
    private val scratchDrawSlots = ArrayList<GlesHudSlot>()
    private val scratchDrawRoots = ArrayList<SimObject>()
    private val scratchDrawSlotRebuilt = ArrayList<Boolean>()
    private val scratchCandidates = ArrayList<GlesHudFaceCandidate<GlesMeshBuffer>>()
    private val scratchSyntheticMediaIds = HashSet<UUID>()
    private val angularTransformScratch = FloatArray(7)

    internal var planBuildCount: Int = 0
        private set
    internal var planReuseCount: Int = 0
        private set
    internal var textureAnimRefreshCount: Int = 0
        private set
    internal var angularStepCount: Int = 0
        private set
    internal var slotRebuildCount: Int = 0
        private set
    internal var resolvePbrCallCount: Int = 0
        private set

    /** Total GPU VBO/IBO bytes resident for active worn HUD face buffers. */
    @Volatile
    var estimatedGeometryBytes: Long = 0L
        private set

    val hasPendingHudAssets: Boolean
        get() = syncGate.hasPendingHudAssets

    fun markTexturesDirty() {
        cachedPlan = null
        syncGate.markTexturesDirty()
    }

    fun recordMotionDirty(motionBatch: SceneStore.MotionDirtyBatch) {
        if (motionBatch.overflowed) {
            pendingMotionOverflow = true
            return
        }
        val dirtyIds = motionBatch.localIds
        if (dirtyIds.isEmpty() || slots.isEmpty()) return
        for (i in dirtyIds.indices) {
            val dirtyId = dirtyIds[i]
            for (slot in slots.values) {
                if (slot.motionDirty) continue
                if (slot.hudId == dirtyId) {
                    slot.motionDirty = true
                    anyPendingMotionHit = true
                    continue
                }
                for (j in slot.members.indices) {
                    if (slot.members[j].obj.localId == dirtyId) {
                        slot.motionDirty = true
                        anyPendingMotionHit = true
                        break
                    }
                }
            }
        }
    }

    fun setViewport(
        width: Int,
        height: Int,
    ) {
        val nextAspect = (width.toFloat() / height.coerceAtLeast(1)).coerceAtLeast(0.1f)
        if (nextAspect != aspect) {
            aspect = nextAspect
            cachedPlan = null
        }
        Matrix.orthoM(orthoProj, 0, -aspect, aspect, -1f, 1f, -10f, 10f)
    }

    @Volatile
    var pbrMaterialsEnabled: Boolean = true

    private fun resolvePbr(
        obj: SimObject,
        faceIndex: Int,
        requestFetch: Boolean,
    ): ResolvedPbr? {
        if (!pbrMaterialsEnabled) return null
        resolvePbrCallCount++
        val matId = obj.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val matOverride = session.scene.overridesFor(obj.localId)?.get(faceIndex)
        if (matId == null && matOverride == null) return null
        val fetched = if (matId != null) {
            if (requestFetch) materialFetcher?.request(matId)
            materialFetcher?.peek(matId)
        } else {
            null
        }
        return ResolvedPbr.resolve(fetched, matOverride)
    }

    /** Record all texture UUIDs currently bound to displayed HUD prim faces. */
    fun collectActiveTextures(out: MutableSet<UUID>) {
        for (slot in slots.values) {
            for (m in slot.members) {
                val liveObj = session.scene.get(m.obj.localId) ?: m.obj
                for (i in m.faces.indices) {
                    val buf = m.faces[i]
                    val app = liveObj.textures?.face(buf.faceIndex) ?: m.apps.getOrNull(i)
                    val mediaId = liveObj.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                    val pbr = resolvePbr(liveObj, buf.faceIndex, requestFetch = false)
                    GlesHudDrawPlanner.preloadTextureId(app, mediaId, pbr)?.let { out += it }
                    GlesHudDrawPlanner.preloadEmissiveTextureId(pbr)?.let { out += it }
                }
            }
        }
    }

    fun syncAndDraw(
        program: GlesProgram?,
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        elapsedSeconds: Float = 0f,
        nowNanos: Long = 0L,
        structuralVersion: Long = session.scene.structuralVersion,
        hudStateRevision: Long = 0L,
        materialCompletionVersion: Long = materialFetcher?.completionVersion ?: 0L,
        legacyMaterialCompletionVersion: Long = legacyMaterialFetcher?.completionVersion ?: 0L,
        motionBatch: SceneStore.MotionDirtyBatch = SceneStore.MotionDirtyBatch.EMPTY,
        mediaFrameCreated: Boolean = false,
        allowStreamPoll: Boolean = false,
        counters: GlesFrameCounters? = null,
    ): Boolean {
        if (visibleHudIds.isEmpty()) {
            val hadSlots = slots.isNotEmpty()
            if (hadSlots) {
                clearMembers()
            } else {
                cachedPlan = null
            }
            pendingMotionOverflow = false
            anyPendingMotionHit = false
            lastMaterialCompletionVersion = materialCompletionVersion
            lastLegacyMaterialCompletionVersion = legacyMaterialCompletionVersion
            syncGate.recordIdleEmpty(structuralVersion, hudStateRevision, aspect)
            return hadSlots
        }

        recordMotionDirty(motionBatch)
        if (materialCompletionVersion != lastMaterialCompletionVersion ||
            legacyMaterialCompletionVersion != lastLegacyMaterialCompletionVersion
        ) {
            lastMaterialCompletionVersion = materialCompletionVersion
            lastLegacyMaterialCompletionVersion = legacyMaterialCompletionVersion
            cachedPlan = null
            syncGate.markTexturesDirty()
        }

        val motionOverflow = pendingMotionOverflow
        val anyMotionHit = anyPendingMotionHit
        pendingMotionOverflow = false
        anyPendingMotionHit = false

        val shouldRun = syncGate.shouldRunSync(
            structuralVersion = structuralVersion,
            hudStateRevision = hudStateRevision,
            aspect = aspect,
            mediaFrameCreated = mediaFrameCreated,
            allowStreamPoll = allowStreamPoll,
            motionOverflow = motionOverflow,
            anyMotionHit = anyMotionHit,
        )
        val existingPlan = cachedPlan
        val effectiveNowNanos = if (nowNanos > 0L) nowNanos else session.scene.currentTimeNanos()
        if (!shouldRun && existingPlan != null) {
            if (program != null) {
                if (existingPlan.hasTextureAnim) {
                    GlesHudDrawPlanner.refreshAnimatedUvs(existingPlan, elapsedSeconds, nowNanos = nowNanos)
                    textureAnimRefreshCount++
                }
                stepSpinningSlots(effectiveNowNanos)
                planReuseCount++
                if (existingPlan.opaque.isNotEmpty() || existingPlan.blended.isNotEmpty()) {
                    executeDrawPlan(program, existingPlan, drawOps, counters)
                }
            }
            return false
        }

        var snapshotsDirty = syncGate.hudStateChanged && visibleHudIds != syncGate.lastVisibleIds
        if (syncGate.hudStateChanged || syncGate.structuralChanged || existingPlan == null) {
            scratchVisibleSet.clear()
            for (i in visibleHudIds.indices) {
                val _ = scratchVisibleSet.add(visibleHudIds[i])
            }
            val iter = slots.entries.iterator()
            while (iter.hasNext()) {
                val (id, slot) = iter.next()
                if (id !in scratchVisibleSet || session.scene.get(id) == null) {
                    destroySlotMembers(slot)
                    iter.remove()
                    snapshotsDirty = true
                }
            }
            scratchVisibleSet.clear()
        }

        clearScratchLists()
        for (i in visibleHudIds.indices) {
            val id = visibleHudIds[i]
            val rootObj = session.scene.get(id) ?: continue
            val existing = slots[id]
            val slotExisted = existing != null
            val slot = existing ?: run {
                snapshotsDirty = true
                GlesHudSlot(id).also { slots[id] = it }
            }
            val slotMotionDirty = slot.motionDirty
            slot.motionDirty = false

            var slotRebuilt = false
            if (syncGate.shouldInspectSlotStructure(
                    slotExisted = slotExisted,
                    slotIncomplete = slot.incomplete,
                    slotHasExtents = slot.extents != null,
                    slotMotionDirty = slotMotionDirty,
                )
            ) {
                val ms = session.scene.members(rootObj)
                val fp = passCoordinator.fingerprint(rootObj, ms)
                if (fp != slot.fingerprint || slot.incomplete || slot.extents == null) {
                    rebuildSlot(slot, rootObj, ms, fp)
                    slotRebuilt = true
                    snapshotsDirty = true
                }
            }
            if (slot.extents != null && slot.members.isNotEmpty()) {
                val _ = scratchDrawSlots.add(slot)
                val _ = scratchDrawRoots.add(rootObj)
                val _ = scratchDrawSlotRebuilt.add(slotRebuilt)
            }
        }

        if (snapshotsDirty) {
            passCoordinator.publishSnapshots(visibleHudIds) { id ->
                slots[id]?.let { it.placements to it.extents }
            }
        }
        if (program == null) {
            cachedPlan = null
            clearScratchLists()
            return snapshotsDirty
        }
        if (scratchDrawSlots.isEmpty()) {
            var anyPending = false
            for (slot in slots.values) {
                if (slot.incomplete) {
                    anyPending = true
                    break
                }
            }
            cachedPlan = EMPTY_DRAW_PLAN
            val visibleSnapshot = if (visibleHudIds == syncGate.lastVisibleIds) {
                syncGate.lastVisibleIds
            } else {
                ArrayList(visibleHudIds)
            }
            syncGate.finishSync(
                structuralVersion = structuralVersion,
                hudStateRevision = hudStateRevision,
                aspect = aspect,
                visibleIds = visibleSnapshot,
                anyPendingHudAssets = anyPending,
            )
            clearScratchLists()
            return snapshotsDirty
        }

        // Pre-upload HUD textures into GL before clearing depth or drawing any HUD face:
        // single merged pass updates slot layout/member matrices, resolves PBR once per face,
        // enqueues missing HUD textures, and collects draw candidates.
        var queuedHudTextures = false
        var anyPendingHudAssets = false
        for (orderIndex in scratchDrawSlots.indices) {
            val slot = scratchDrawSlots[orderIndex]
            val rootObj = scratchDrawRoots[orderIndex]
            val slotRebuilt = scratchDrawSlotRebuilt[orderIndex]
            val ext = slot.extents ?: continue
            val transform = transformFor(slot.hudId)
            val updatedFit = slot.layoutState.updateIfNeeded(
                extents = ext,
                transform = transform,
                attachmentPoint = rootObj.attachmentPoint,
                aspect = aspect,
                orderIndex = orderIndex,
                maxDepth = SharedHudPassCoordinator.HUD_LAYER_MAX_DEPTH,
            )
            val fit = slot.layoutState.fitMatrixScratch
            val needMatrixUpdate = updatedFit != null || slotRebuilt
            var slotHasPending = slot.incomplete
            if (slot.spinningMembers.isNotEmpty()) {
                stepSpinningSlotMembers(slot, rootObj, effectiveNowNanos)
            }

            for (mIdx in slot.members.indices) {
                val m = slot.members[mIdx]
                val liveObj = session.scene.get(m.obj.localId) ?: m.obj
                if (needMatrixUpdate) {
                    multiplyMat4Into(m.modelMatrix, fit, m.localMatrix)
                }
                val viewZ = m.modelMatrix[14]
                for (fIdx in m.faces.indices) {
                    val buf = m.faces[fIdx]
                    val app = liveObj.textures?.face(buf.faceIndex) ?: m.apps.getOrNull(fIdx)
                    val mediaId = liveObj.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                    val matId = liveObj.materialIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                    val pbr = resolvePbr(liveObj, buf.faceIndex, requestFetch = true)
                    if (matId != null && materialFetcher?.peek(matId) == null) {
                        slotHasPending = true
                    }
                    val legacyMatId = app?.materialId?.takeUnless { it == FaceAppearance.NULL_ID }
                    val localLegacyMat = session.scene.localLegacyMaterialsFor(liveObj.localId)?.get(buf.faceIndex)
                    val legacyMat = if (localLegacyMat != null) {
                        localLegacyMat
                    } else if (legacyMatId != null) {
                        legacyMaterialFetcher?.request(legacyMatId)
                        val peeked = legacyMaterialFetcher?.peek(legacyMatId)
                        if (peeked == null && legacyMaterialFetcher != null &&
                            legacyMaterialFetcher.isPending(legacyMatId)
                        ) {
                            slotHasPending = true
                        }
                        peeked
                    } else {
                        null
                    }
                    if (mediaId != null) {
                        val _ = scratchSyntheticMediaIds.add(mediaId)
                        if (textures.getResidentMedia(mediaId) == null) {
                            slotHasPending = true
                        }
                    }
                    val texId = GlesHudDrawPlanner.preloadTextureId(app, mediaId, pbr)
                    if (texId != null &&
                        GlesHudDrawPlanner.shouldEnqueuePreload(texId, mediaId) &&
                        !textures.isResidentFull(texId)
                    ) {
                        textures.enqueuePriority(
                            id = texId,
                            priorityTier = PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
                            distanceSq = 0f,
                            highPriority = true,
                        )
                        queuedHudTextures = true
                        slotHasPending = true
                    }
                    val emissiveTexId = GlesHudDrawPlanner.preloadEmissiveTextureId(pbr)
                    if (emissiveTexId != null &&
                        GlesHudDrawPlanner.shouldEnqueuePreload(emissiveTexId, mediaId) &&
                        !textures.isResidentFull(emissiveTexId)
                    ) {
                        textures.enqueuePriority(
                            id = emissiveTexId,
                            priorityTier = PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
                            distanceSq = 0f,
                            highPriority = true,
                        )
                        queuedHudTextures = true
                        slotHasPending = true
                    }
                    val _ = scratchCandidates.add(
                        GlesHudFaceCandidate(
                            orderIndex = orderIndex,
                            viewZ = viewZ,
                            modelMatrix = m.modelMatrix,
                            mesh = buf,
                            appearance = app,
                            faceIndex = buf.faceIndex,
                            textureAnim = liveObj.textureAnim,
                            textureAnimStartNanos = liveObj.textureAnimStartNanos,
                            mediaTextureId = mediaId,
                            pbr = pbr,
                            legacyMaterial = legacyMat,
                        ),
                    )
                }
            }
            slot.hasPendingAssets = slotHasPending
            if (slotHasPending) {
                anyPendingHudAssets = true
            }
        }
        if (!anyPendingHudAssets) {
            for (slot in slots.values) {
                if (slot.incomplete) {
                    anyPendingHudAssets = true
                    break
                }
            }
        }
        if (queuedHudTextures && textures.canAcceptForegroundUpload()) {
            val _ = textures.drainPriorityQueueAndCollectUploaded(maxItems = 6)
        }

        val plan = GlesHudDrawPlanner.plan(
            candidates = scratchCandidates,
            whiteTextureId = textures.whiteTextureId,
            resolveTexture = { texId ->
                if (texId in scratchSyntheticMediaIds) {
                    textures.getResidentMedia(texId)
                } else {
                    textures.get(texId, highPriority = true)
                }
            },
            elapsedSeconds = elapsedSeconds,
            nowNanos = nowNanos,
        )
        cachedPlan = plan
        planBuildCount++
        clearScratchLists()

        val visibleSnapshot = if (visibleHudIds == syncGate.lastVisibleIds) {
            syncGate.lastVisibleIds
        } else {
            ArrayList(visibleHudIds)
        }
        syncGate.finishSync(
            structuralVersion = structuralVersion,
            hudStateRevision = hudStateRevision,
            aspect = aspect,
            visibleIds = visibleSnapshot,
            anyPendingHudAssets = anyPendingHudAssets,
        )
        if (plan.opaque.isNotEmpty() || plan.blended.isNotEmpty()) {
            executeDrawPlan(program, plan, drawOps, counters)
        }
        return snapshotsDirty
    }

    private fun clearScratchLists() {
        scratchDrawSlots.clear()
        scratchDrawRoots.clear()
        scratchDrawSlotRebuilt.clear()
        scratchCandidates.clear()
        scratchSyntheticMediaIds.clear()
    }

    private fun executeDrawPlan(
        program: GlesProgram,
        plan: GlesHudDrawPlan<GlesMeshBuffer>,
        ops: GlesHudDrawOps,
        counters: GlesFrameCounters? = null,
    ) {
        GlesHudDrawPlanner.execute(
            plan = plan,
            ops = ops,
            onPrepareProgram = {
                drawStateTracker.reset()
                program.use()
                if (program.uOrthoProjLoc >= 0) {
                    GLES20.glUniformMatrix4fv(program.uOrthoProjLoc, 1, false, orthoProj, 0)
                }
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                if (program.uTexLoc >= 0) {
                    GLES20.glUniform1i(program.uTexLoc, 0)
                }
                val emissiveMapLoc = program.uniform("uEmissiveMap")
                if (emissiveMapLoc >= 0) {
                    GLES20.glUniform1i(emissiveMapLoc, 1)
                }
            },
            onDrawCommand = { cmd ->
                drawStateTracker.applyCommand(program, cmd, uniformUploader)
                val meshDrawer = drawMeshOverride
                if (meshDrawer != null) {
                    meshDrawer(program, cmd.mesh)
                } else {
                    GlesGeometryBuilder.drawMesh(program, cmd.mesh)
                }
                counters?.recordIndexedTriangles(cmd.mesh.indexCount)
            },
        )
    }

    fun pickAt(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): app.linkpoint.viewer.world.HudPickHit? = passCoordinator.pickAt(visibleHudIds, transformFor, x, y, viewWidth, viewHeight)

    fun pickHud(
        hudRootId: Long,
        transform: app.linkpoint.viewer.world.HudLayoutTransform,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        targetLocalId: Long? = null,
    ): app.linkpoint.viewer.world.HudPickHit? = passCoordinator.pickHud(hudRootId, transform, x, y, viewWidth, viewHeight, targetLocalId)

    fun onTap(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): app.linkpoint.viewer.world.shared.HudTapOutcome = passCoordinator.onTap(visibleHudIds, transformFor, x, y, viewWidth, viewHeight)

    fun virtualNodes(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        viewWidth: Int,
        viewHeight: Int,
    ): List<VirtualWorldNode> = passCoordinator.virtualNodes(visibleHudIds, transformFor, viewWidth, viewHeight)

    fun projectedHoverLabels(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        viewWidth: Int,
        viewHeight: Int,
    ): List<ProjectedWorldLabel> = passCoordinator.projectedHoverLabels(visibleHudIds, transformFor, viewWidth, viewHeight)

    /**
     * Trigger a HUD touch on [localId] from an accessibility `ACTION_CLICK` or focused HUD activation,
     * preferring exact ray-picked face/UV/ST coordinates at `(centerX, centerY)` and falling back to
     * center UV when mesh geometry is still streaming or hollow at center (parity with `HudRenderer`).
     */
    fun activateVirtualPrim(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        localId: Long,
        centerX: Float,
        centerY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean = passCoordinator.activateVirtualPrim(
        visibleIds = visibleHudIds,
        transformFor = transformFor,
        localId = localId,
        centerX = centerX,
        centerY = centerY,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
    )

    private fun stepSpinningSlots(nowNanos: Long) {
        for (slot in slots.values) {
            if (slot.spinningMembers.isEmpty() || slot.extents == null) continue
            val rootObj = session.scene.get(slot.hudId) ?: continue
            stepSpinningSlotMembers(slot, rootObj, nowNanos)
        }
    }

    private fun stepSpinningSlotMembers(slot: GlesHudSlot, rootObj: SimObject, nowNanos: Long) {
        val fit = slot.layoutState.fitMatrixScratch
        val spinning = slot.spinningMembers
        var updatedAny = false
        for (i in spinning.indices) {
            val m = spinning[i]
            val liveObj = session.scene.get(m.obj.localId) ?: m.obj
            if (!session.scene.interpolatedRelativeTransformInto(
                    o = liveObj,
                    root = rootObj,
                    out = angularTransformScratch,
                    offset = 0,
                    nowNanos = nowNanos,
                )
            ) {
                continue
            }
            val _ = Geometry.transform(
                angularTransformScratch[0],
                angularTransformScratch[1],
                angularTransformScratch[2],
                angularTransformScratch[3],
                angularTransformScratch[4],
                angularTransformScratch[5],
                angularTransformScratch[6],
                kotlin.math.abs(liveObj.scale.x),
                kotlin.math.abs(liveObj.scale.y),
                kotlin.math.abs(liveObj.scale.z),
                out = m.localMatrix,
            )
            multiplyMat4Into(m.modelMatrix, fit, m.localMatrix)
            updatedAny = true
        }
        if (updatedAny) {
            angularStepCount++
        }
    }

    private fun multiplyMat4Into(out: FloatArray, lhs: FloatArray, rhs: FloatArray) {
        for (col in 0 until 4) {
            val c4 = col * 4
            val r0 = rhs[c4]
            val r1 = rhs[c4 + 1]
            val r2 = rhs[c4 + 2]
            val r3 = rhs[c4 + 3]
            out[c4] = lhs[0] * r0 + lhs[4] * r1 + lhs[8] * r2 + lhs[12] * r3
            out[c4 + 1] = lhs[1] * r0 + lhs[5] * r1 + lhs[9] * r2 + lhs[13] * r3
            out[c4 + 2] = lhs[2] * r0 + lhs[6] * r1 + lhs[10] * r2 + lhs[14] * r3
            out[c4 + 3] = lhs[3] * r0 + lhs[7] * r1 + lhs[11] * r2 + lhs[15] * r3
        }
    }

    private fun rebuildSlot(slot: GlesHudSlot, rootObj: SimObject, ms: List<SimObject>, fp: Int) {
        destroySlotMembers(slot)
        slotRebuildCount++
        slot.fingerprint = fp
        slot.incomplete = false
        val pls = ms.mapNotNull { o ->
            session.scene.relativeTransform(o, rootObj)?.let { (p, r) -> HudPrimPlacement(o, p, r) }
        }
        slot.placements = pls
        slot.extents = HudLayout.extents(pls)
        for (p in pls) {
            val mask = Geometry.mirrorMask(p.obj.scale.x, p.obj.scale.y, p.obj.scale.z)
            val uploaded = uploadHudFaces(p.obj, mask)
            if (uploaded == null) {
                if (!passCoordinator.isPermanentAssetFailure(p.obj)) slot.incomplete = true
                continue
            }
            if (uploaded.isEmpty()) continue
            val m = Geometry.transform(
                p.position.x, p.position.y, p.position.z,
                p.rotation.x, p.rotation.y, p.rotation.z, p.rotation.w,
                kotlin.math.abs(p.obj.scale.x), kotlin.math.abs(p.obj.scale.y), kotlin.math.abs(p.obj.scale.z),
            )
            val member = HudMember(
                obj = p.obj,
                placement = p,
                faces = uploaded,
                apps = uploaded.map { p.obj.textures?.face(it.faceIndex) },
                localMatrix = m,
            )
            val _ = slot.members.add(member)
            if (session.scene.hasActiveRelativeKinematics(p.obj, rootObj)) {
                val _ = slot.spinningMembers.add(member)
            }
            for (f in uploaded) {
                estimatedGeometryBytes += f.estimatedGpuBytes()
            }
        }
    }

    private fun destroySlotMembers(slot: GlesHudSlot) {
        for (m in slot.members) {
            val liveObj = session.scene.get(m.obj.localId) ?: m.obj
            for (i in m.faces.indices) {
                val buf = m.faces[i]
                val app = liveObj.textures?.face(buf.faceIndex) ?: m.apps.getOrNull(i)
                val mediaId = liveObj.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                GlesHudDrawPlanner.preloadTextureId(app, mediaId)?.let { textures.touch(it) }
            }
            for (f in m.faces) {
                estimatedGeometryBytes = (estimatedGeometryBytes - f.estimatedGpuBytes()).coerceAtLeast(0L)
                f.destroy()
            }
        }
        slot.members.clear()
        slot.spinningMembers.clear()
        slot.placements = emptyList()
        slot.extents = null
        slot.incomplete = false
        slot.motionDirty = false
        slot.hasPendingAssets = false
        slot.layoutState.invalidate()
    }

    private fun uploadHudFaces(o: SimObject, mask: Int): List<GlesMeshBuffer>? {
        uploadFacesOverride?.let { return it(o, mask) }
        val s = o.sculpt
        val planarKey = if (!o.isAvatar && o.pcode == PCode.PRIM) {
            PlanarUvProjector.cacheKey(o.textures, o.scale)
        } else {
            null
        }
        val sharedKey: SharedGeometryKey? =
            when {
                s != null && s.kind == SculptKind.MESH -> {
                    SharedGeometryKey.Mesh(s.assetId, passCoordinator.selectMeshLodName(o), mask, planarKey)
                }

                s != null -> {
                    SharedGeometryKey.Sculpt(s.assetId, s.type, mask, planarKey = planarKey)
                }

                o.pcode == PCode.PRIM -> {
                    SharedGeometryKey.Prim(o.params, mask, planarKey = planarKey)
                }

                PCode.isFoliage(o.pcode) -> {
                    val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
                    SharedGeometryKey.Foliage(o.pcode, species, detailTier = 2, mirrorMask = mask)
                }

                else -> {
                    null
                }
            }
        val pool = sharedPool
        if (pool != null && sharedKey != null) {
            val entry = pool.getGeometry(sharedKey)
            if (entry != null) {
                val packed = entry.currentGlesPacked()
                if (packed != null &&
                    packed.all {
                        (it.vertexCount <= GlesGeometryBuilder.MAX_USHORT_VERTICES && !it.useUintIndices) ||
                            (it.useUintIndices && supportsUintIndices)
                    }
                ) {
                    pool.recordPackedHit()
                    val uploaded = packed.mapNotNull { uploadPackedFace(it, false, isEs3) }
                    pool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
                    return uploaded
                }
                if (pool.isBackendSwapPinned) {
                    val rebuiltPacked =
                        entry.faces.flatMap {
                            GlesGeometryBuilder.packStaticFaces(it, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                        }
                    pool.attachGlesPacked(sharedKey, entry.faces, rebuiltPacked)
                    return rebuiltPacked.mapNotNull { uploadPackedFace(it, false, isEs3) }
                }
                val uploaded =
                    entry.faces
                        .flatMap { GlesGeometryBuilder.prepareFacesForUpload(it, supportsUintIndices) }
                        .mapNotNull { uploadStaticFace(it, isEs3, pool.geometryScratchPool) }
                pool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
                return uploaded
            }
        }
        val faces =
            if (!o.isAvatar && o.pcode == PCode.PRIM && mask != 0) {
                val rawFaces = passCoordinator.rawCpuFacesFor(o) ?: return null
                val mirrored = rawFaces.map { Geometry.mirrorFace(it, mask) }
                PlanarUvProjector.applyIfNeeded(mirrored, o.scale, o.textures)
            } else {
                val rawFaces = passCoordinator.cpuFacesFor(o) ?: return null
                if (mask != 0) rawFaces.map { Geometry.mirrorFace(it, mask) } else rawFaces
            }
        if (pool != null && sharedKey != null && pool.isBackendSwapPinned) {
            val packed =
                faces.flatMap {
                    GlesGeometryBuilder.packStaticFaces(it, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                }
            pool.putGeometry(sharedKey, faces, glesPacked = packed)
            return packed.mapNotNull { uploadPackedFace(it, false, isEs3) }
        }
        return faces
            .flatMap { GlesGeometryBuilder.prepareFacesForUpload(it, supportsUintIndices) }
            .mapNotNull { uploadStaticFace(it, isEs3, pool?.geometryScratchPool) }
    }

    fun clearMembers() {
        for (slot in slots.values) destroySlotMembers(slot)
        slots.clear()
        estimatedGeometryBytes = 0L
        cachedPlan = null
        pendingMotionOverflow = false
        anyPendingMotionHit = false
        clearScratchLists()
        passCoordinator.clearSnapshots()
        syncGate.markTexturesDirty()
    }

    /**
     * Drop all cached GL handles and draw plans without issuing `glDelete*` calls after
     * `EGL_CONTEXT_LOST`.
     */
    fun handleContextLost() {
        for (slot in slots.values) {
            slot.members.clear()
            slot.placements = emptyList()
            slot.extents = null
            slot.incomplete = false
            slot.motionDirty = false
            slot.hasPendingAssets = false
            slot.layoutState.invalidate()
        }
        slots.clear()
        estimatedGeometryBytes = 0L
        cachedPlan = null
        pendingMotionOverflow = false
        anyPendingMotionHit = false
        clearScratchLists()
        passCoordinator.clearSnapshots()
        syncGate.markTexturesDirty()
    }

    fun destroy() = clearMembers()

    companion object {
        private val EMPTY_DRAW_PLAN = GlesHudDrawPlan<GlesMeshBuffer>(
            opaque = emptyList(),
            blended = emptyList(),
        )
    }
}

internal data class GlesHudFaceCandidate<T>(
    val orderIndex: Int,
    val viewZ: Float,
    val modelMatrix: FloatArray,
    val mesh: T,
    val appearance: FaceAppearance?,
    val faceIndex: Int = 0,
    val textureAnim: TextureAnimParams? = null,
    val textureAnimStartNanos: Long = 0L,
    val mediaTextureId: UUID? = null,
    val pbr: ResolvedPbr? = null,
    val legacyMaterial: LegacyMaterial? = null,
)

internal data class GlesHudDrawCommand<T>(
    val orderIndex: Int,
    val viewZ: Float,
    val modelMatrix: FloatArray,
    val mesh: T,
    val glTextureId: Int,
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float,
    var repeatU: Float,
    var repeatV: Float,
    var offsetU: Float,
    var offsetV: Float,
    var rotation: Float,
    val alphaCutoff: Float,
    val textureFlipY: Boolean = false,
    val khrBase: TextureTransform? = null,
    var uvCos: Float = if (rotation != 0f) cos(rotation) else 1f,
    var uvSin: Float = if (rotation != 0f) sin(rotation) else 0f,
    val khrCos: Float = khrBase?.rotation?.takeIf { it != 0f }?.let { cos(it) } ?: 1f,
    val khrSin: Float = khrBase?.rotation?.takeIf { it != 0f }?.let { sin(it) } ?: 0f,
    val baseAppearance: FaceAppearance? = null,
    val faceIndex: Int = 0,
    val textureAnim: TextureAnimParams? = null,
    val textureAnimStartNanos: Long = 0L,
    val emissiveGlTextureId: Int = 0,
    val emissiveFlipY: Boolean = false,
    val emissiveR: Float = 0f,
    val emissiveG: Float = 0f,
    val emissiveB: Float = 0f,
    val khrEmissive: TextureTransform? = null,
    val khrEmissiveCos: Float = khrEmissive?.rotation?.takeIf { it != 0f }?.let { cos(it) } ?: 1f,
    val khrEmissiveSin: Float = khrEmissive?.rotation?.takeIf { it != 0f }?.let { sin(it) } ?: 0f,
    val glow: Float = 0f,
)

internal data class GlesHudDrawPlan<T>(
    val opaque: List<GlesHudDrawCommand<T>>,
    val blended: List<GlesHudDrawCommand<T>>,
    val animatedCommands: List<GlesHudDrawCommand<T>> = emptyList(),
) {
    val hasTextureAnim: Boolean
        get() = animatedCommands.isNotEmpty()
}

internal interface GlesHudDrawOps {
    fun clearDepthBuffer()
    fun enableDepthTest()
    fun disableCullFace()
    fun depthMask(flag: Boolean)
    fun enableBlend()
    fun disableBlend()
    fun blendFuncSrcAlphaOneMinusSrcAlpha()
    fun bindTexture2d(glTextureId: Int)
}

internal interface GlesHudUniformUploader {
    fun bindTexture2d(glTextureId: Int)
    fun bindEmissiveTexture2d(glTextureId: Int)
    fun uniformModelMatrix(loc: Int, matrix: FloatArray)
    fun uniformTexFlipY(loc: Int, value: Float)
    fun uniformEmissiveFlipY(loc: Int, value: Float)
    fun uniformColor(loc: Int, r: Float, g: Float, b: Float, a: Float)
    fun uniformUvTransform(loc: Int, repeatU: Float, repeatV: Float, offsetU: Float, offsetV: Float)
    fun uniformUvRot(loc: Int, cosVal: Float, sinVal: Float)
    fun uniformAlphaCutoff(loc: Int, value: Float)
    fun uniformKhrBaseXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float)
    fun uniformKhrBaseRot(loc: Int, cosVal: Float, sinVal: Float)
    fun uniformEmissiveFactor(loc: Int, r: Float, g: Float, b: Float)
    fun uniformKhrEmissiveXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float)
    fun uniformKhrEmissiveRot(loc: Int, cosVal: Float, sinVal: Float)
    fun uniformGlow(loc: Int, value: Float)
}

private object RealGlesHudUniformUploader : GlesHudUniformUploader {
    override fun bindTexture2d(glTextureId: Int) = GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId)
    override fun bindEmissiveTexture2d(glTextureId: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }
    override fun uniformModelMatrix(loc: Int, matrix: FloatArray) = GLES20.glUniformMatrix4fv(loc, 1, false, matrix, 0)
    override fun uniformTexFlipY(loc: Int, value: Float) = GLES20.glUniform1f(loc, value)
    override fun uniformEmissiveFlipY(loc: Int, value: Float) = GLES20.glUniform4f(loc, 0f, 0f, value, 0f)
    override fun uniformColor(loc: Int, r: Float, g: Float, b: Float, a: Float) = GLES20.glUniform4f(loc, r, g, b, a)
    override fun uniformUvTransform(loc: Int, repeatU: Float, repeatV: Float, offsetU: Float, offsetV: Float) = GLES20.glUniform4f(loc, repeatU, repeatV, offsetU, offsetV)
    override fun uniformUvRot(loc: Int, cosVal: Float, sinVal: Float) = GLES20.glUniform2f(loc, cosVal, sinVal)
    override fun uniformAlphaCutoff(loc: Int, value: Float) = GLES20.glUniform1f(loc, value)
    override fun uniformKhrBaseXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) = GLES20.glUniform4f(loc, offsetU, offsetV, scaleU, scaleV)
    override fun uniformKhrBaseRot(loc: Int, cosVal: Float, sinVal: Float) = GLES20.glUniform2f(loc, cosVal, sinVal)
    override fun uniformEmissiveFactor(loc: Int, r: Float, g: Float, b: Float) = GLES20.glUniform3f(loc, r, g, b)
    override fun uniformKhrEmissiveXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) = GLES20.glUniform4f(loc, offsetU, offsetV, scaleU, scaleV)
    override fun uniformKhrEmissiveRot(loc: Int, cosVal: Float, sinVal: Float) = GLES20.glUniform2f(loc, cosVal, sinVal)
    override fun uniformGlow(loc: Int, value: Float) = GLES20.glUniform1f(loc, value)
}

/**
 * Per-pass GL texture and uniform deduplicator for [GlesHudPass.executeDrawPlan].
 * Reset in `onPrepareProgram` so every HUD pass starts from a clean state.
 */
internal class GlesHudDrawStateTracker {
    private var lastModelMatrix: FloatArray? = null
    private var lastGlTextureId: Int = Int.MIN_VALUE
    private var lastEmissiveGlTextureId: Int = Int.MIN_VALUE
    private var lastTexFlipY: Float = Float.NaN
    private var lastEmissiveFlipY: Float = Float.NaN
    private var lastColorR: Float = Float.NaN
    private var lastColorG: Float = Float.NaN
    private var lastColorB: Float = Float.NaN
    private var lastColorA: Float = Float.NaN
    private var lastRepeatU: Float = Float.NaN
    private var lastRepeatV: Float = Float.NaN
    private var lastOffsetU: Float = Float.NaN
    private var lastOffsetV: Float = Float.NaN
    private var lastUvCos: Float = Float.NaN
    private var lastUvSin: Float = Float.NaN
    private var lastAlphaCutoff: Float = Float.NaN
    private var lastKhrOffsetU: Float = Float.NaN
    private var lastKhrOffsetV: Float = Float.NaN
    private var lastKhrScaleU: Float = Float.NaN
    private var lastKhrScaleV: Float = Float.NaN
    private var lastKhrCos: Float = Float.NaN
    private var lastKhrSin: Float = Float.NaN
    private var lastEmissiveR: Float = Float.NaN
    private var lastEmissiveG: Float = Float.NaN
    private var lastEmissiveB: Float = Float.NaN
    private var lastKhrEmissiveOffsetU: Float = Float.NaN
    private var lastKhrEmissiveOffsetV: Float = Float.NaN
    private var lastKhrEmissiveScaleU: Float = Float.NaN
    private var lastKhrEmissiveScaleV: Float = Float.NaN
    private var lastKhrEmissiveCos: Float = Float.NaN
    private var lastKhrEmissiveSin: Float = Float.NaN
    private var lastGlow: Float = Float.NaN

    fun reset() {
        lastModelMatrix = null
        lastGlTextureId = Int.MIN_VALUE
        lastEmissiveGlTextureId = Int.MIN_VALUE
        lastTexFlipY = Float.NaN
        lastEmissiveFlipY = Float.NaN
        lastColorR = Float.NaN
        lastColorG = Float.NaN
        lastColorB = Float.NaN
        lastColorA = Float.NaN
        lastRepeatU = Float.NaN
        lastRepeatV = Float.NaN
        lastOffsetU = Float.NaN
        lastOffsetV = Float.NaN
        lastUvCos = Float.NaN
        lastUvSin = Float.NaN
        lastAlphaCutoff = Float.NaN
        lastKhrOffsetU = Float.NaN
        lastKhrOffsetV = Float.NaN
        lastKhrScaleU = Float.NaN
        lastKhrScaleV = Float.NaN
        lastKhrCos = Float.NaN
        lastKhrSin = Float.NaN
        lastEmissiveR = Float.NaN
        lastEmissiveG = Float.NaN
        lastEmissiveB = Float.NaN
        lastKhrEmissiveOffsetU = Float.NaN
        lastKhrEmissiveOffsetV = Float.NaN
        lastKhrEmissiveScaleU = Float.NaN
        lastKhrEmissiveScaleV = Float.NaN
        lastKhrEmissiveCos = Float.NaN
        lastKhrEmissiveSin = Float.NaN
        lastGlow = Float.NaN
    }

    fun applyCommand(
        program: GlesProgram,
        cmd: GlesHudDrawCommand<*>,
        uploader: GlesHudUniformUploader,
    ) {
        if (cmd.modelMatrix !== lastModelMatrix) {
            lastModelMatrix = cmd.modelMatrix
            if (program.uModelLoc >= 0) {
                uploader.uniformModelMatrix(program.uModelLoc, cmd.modelMatrix)
            }
        }
        if (cmd.glTextureId != lastGlTextureId) {
            lastGlTextureId = cmd.glTextureId
            uploader.bindTexture2d(cmd.glTextureId)
        }
        if (cmd.emissiveGlTextureId != lastEmissiveGlTextureId) {
            lastEmissiveGlTextureId = cmd.emissiveGlTextureId
            if (cmd.emissiveGlTextureId > 0) {
                uploader.bindEmissiveTexture2d(cmd.emissiveGlTextureId)
            }
        }
        val flipY = if (cmd.textureFlipY) 1f else 0f
        if (flipY != lastTexFlipY) {
            lastTexFlipY = flipY
            if (program.uTexFlipYLoc >= 0) {
                uploader.uniformTexFlipY(program.uTexFlipYLoc, flipY)
            }
        }
        val emissiveFlipY = if (cmd.emissiveFlipY) 1f else 0f
        if (emissiveFlipY != lastEmissiveFlipY) {
            lastEmissiveFlipY = emissiveFlipY
            if (program.uPbrMapFlipYLoc >= 0) {
                uploader.uniformEmissiveFlipY(program.uPbrMapFlipYLoc, emissiveFlipY)
            }
        }
        if (cmd.r != lastColorR || cmd.g != lastColorG || cmd.b != lastColorB || cmd.a != lastColorA) {
            lastColorR = cmd.r
            lastColorG = cmd.g
            lastColorB = cmd.b
            lastColorA = cmd.a
            if (program.uColorLoc >= 0) {
                uploader.uniformColor(program.uColorLoc, cmd.r, cmd.g, cmd.b, cmd.a)
            }
        }
        if (cmd.repeatU != lastRepeatU ||
            cmd.repeatV != lastRepeatV ||
            cmd.offsetU != lastOffsetU ||
            cmd.offsetV != lastOffsetV
        ) {
            lastRepeatU = cmd.repeatU
            lastRepeatV = cmd.repeatV
            lastOffsetU = cmd.offsetU
            lastOffsetV = cmd.offsetV
            if (program.uUvTransformLoc >= 0) {
                uploader.uniformUvTransform(
                    program.uUvTransformLoc,
                    cmd.repeatU,
                    cmd.repeatV,
                    cmd.offsetU,
                    cmd.offsetV,
                )
            }
        }
        if (cmd.uvCos != lastUvCos || cmd.uvSin != lastUvSin) {
            lastUvCos = cmd.uvCos
            lastUvSin = cmd.uvSin
            if (program.uUvRotLoc >= 0) {
                uploader.uniformUvRot(program.uUvRotLoc, cmd.uvCos, cmd.uvSin)
            }
        }
        if (cmd.alphaCutoff != lastAlphaCutoff) {
            lastAlphaCutoff = cmd.alphaCutoff
            if (program.uAlphaCutoffLoc >= 0) {
                uploader.uniformAlphaCutoff(program.uAlphaCutoffLoc, cmd.alphaCutoff)
            }
        }
        val khr = cmd.khrBase
        val khrOffsetU = khr?.offsetU ?: 0f
        val khrOffsetV = khr?.offsetV ?: 0f
        val khrScaleU = khr?.scaleU ?: 1f
        val khrScaleV = khr?.scaleV ?: 1f
        if (khrOffsetU != lastKhrOffsetU ||
            khrOffsetV != lastKhrOffsetV ||
            khrScaleU != lastKhrScaleU ||
            khrScaleV != lastKhrScaleV
        ) {
            lastKhrOffsetU = khrOffsetU
            lastKhrOffsetV = khrOffsetV
            lastKhrScaleU = khrScaleU
            lastKhrScaleV = khrScaleV
            if (program.uKhrBaseXformLoc >= 0) {
                uploader.uniformKhrBaseXform(
                    program.uKhrBaseXformLoc,
                    khrOffsetU,
                    khrOffsetV,
                    khrScaleU,
                    khrScaleV,
                )
            }
        }
        if (cmd.khrCos != lastKhrCos || cmd.khrSin != lastKhrSin) {
            lastKhrCos = cmd.khrCos
            lastKhrSin = cmd.khrSin
            if (program.uKhrBaseRotLoc >= 0) {
                uploader.uniformKhrBaseRot(program.uKhrBaseRotLoc, cmd.khrCos, cmd.khrSin)
            }
        }
        if (cmd.emissiveR != lastEmissiveR || cmd.emissiveG != lastEmissiveG || cmd.emissiveB != lastEmissiveB) {
            lastEmissiveR = cmd.emissiveR
            lastEmissiveG = cmd.emissiveG
            lastEmissiveB = cmd.emissiveB
            if (program.uEmissiveFactorLoc >= 0) {
                uploader.uniformEmissiveFactor(program.uEmissiveFactorLoc, cmd.emissiveR, cmd.emissiveG, cmd.emissiveB)
            }
        }
        val khrEm = cmd.khrEmissive
        val khrEmOffsetU = khrEm?.offsetU ?: 0f
        val khrEmOffsetV = khrEm?.offsetV ?: 0f
        val khrEmScaleU = khrEm?.scaleU ?: 1f
        val khrEmScaleV = khrEm?.scaleV ?: 1f
        if (khrEmOffsetU != lastKhrEmissiveOffsetU ||
            khrEmOffsetV != lastKhrEmissiveOffsetV ||
            khrEmScaleU != lastKhrEmissiveScaleU ||
            khrEmScaleV != lastKhrEmissiveScaleV
        ) {
            lastKhrEmissiveOffsetU = khrEmOffsetU
            lastKhrEmissiveOffsetV = khrEmOffsetV
            lastKhrEmissiveScaleU = khrEmScaleU
            lastKhrEmissiveScaleV = khrEmScaleV
            if (program.uKhrEmissiveXformLoc >= 0) {
                uploader.uniformKhrEmissiveXform(
                    program.uKhrEmissiveXformLoc,
                    khrEmOffsetU,
                    khrEmOffsetV,
                    khrEmScaleU,
                    khrEmScaleV,
                )
            }
        }
        if (cmd.khrEmissiveCos != lastKhrEmissiveCos || cmd.khrEmissiveSin != lastKhrEmissiveSin) {
            lastKhrEmissiveCos = cmd.khrEmissiveCos
            lastKhrEmissiveSin = cmd.khrEmissiveSin
            if (program.uKhrEmissiveRotLoc >= 0) {
                uploader.uniformKhrEmissiveRot(program.uKhrEmissiveRotLoc, cmd.khrEmissiveCos, cmd.khrEmissiveSin)
            }
        }
        if (cmd.glow != lastGlow) {
            lastGlow = cmd.glow
            if (program.uGlowLoc >= 0) {
                uploader.uniformGlow(program.uGlowLoc, cmd.glow)
            }
        }
    }
}

private object RealGlesHudDrawOps : GlesHudDrawOps {
    override fun clearDepthBuffer() = GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
    override fun enableDepthTest() = GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    override fun disableCullFace() = GLES20.glDisable(GLES20.GL_CULL_FACE)
    override fun depthMask(flag: Boolean) = GLES20.glDepthMask(flag)
    override fun enableBlend() = GLES20.glEnable(GLES20.GL_BLEND)
    override fun disableBlend() = GLES20.glDisable(GLES20.GL_BLEND)
    override fun blendFuncSrcAlphaOneMinusSrcAlpha() = GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    override fun bindTexture2d(glTextureId: Int) = GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId)
}

internal object GlesHudDrawPlanner {
    private val DEFAULT_WHITE = floatArrayOf(1f, 1f, 1f, 1f)
    private val DEFAULT_APPEARANCE = FaceAppearance(FaceAppearance.NULL_ID, DEFAULT_WHITE, 1f, 1f, 0f)
    private val BLENDED_COMMAND_COMPARATOR = Comparator<GlesHudDrawCommand<*>> { a, b ->
        val orderCmp = a.orderIndex.compareTo(b.orderIndex)
        if (orderCmp != 0) orderCmp else a.viewZ.compareTo(b.viewZ)
    }

    /** Returns the texture UUID to pre-upload for [app] / [mediaTextureId] / [pbr], skipping unset, invisible, and BoM sentinel textures. */
    fun preloadTextureId(
        app: FaceAppearance?,
        mediaTextureId: UUID? = null,
        pbr: ResolvedPbr? = null,
    ): UUID? {
        val rawTexId = if (app?.hasTexture == true) app.textureId else null
        val sanitizedMediaId = mediaTextureId?.takeUnless { it == FaceAppearance.NULL_ID }
        val texId = effectiveBaseColorTexture(pbr, rawTexId, sanitizedMediaId) ?: return null
        return AvatarAppearanceResolver.resolveFaceTexture(texId, hasOwnerAvatar = false).textureId
    }

    /** Returns the PBR emissive texture UUID to pre-upload for [pbr], skipping unset, invisible, and BoM sentinel textures. */
    fun preloadEmissiveTextureId(pbr: ResolvedPbr?): UUID? {
        val rawEmissiveId = pbr?.textures?.get(TextureSlot.EMISSIVE)?.takeUnless { it == FaceAppearance.NULL_ID }
            ?: return null
        return AvatarAppearanceResolver.resolveFaceTexture(rawEmissiveId, hasOwnerAvatar = false).textureId
    }

    /**
     * Returns true when [texId] should be enqueued for asset fetching/preloading.
     * Unowned BoM sentinels, invisible/blank/null UUIDs, and synthetic media UUIDs resolved from
     * [mediaTextureId] must never enqueue network texture fetches.
     */
    fun shouldEnqueuePreload(texId: UUID?, mediaTextureId: UUID? = null): Boolean {
        val resolvedTexId = AvatarAppearanceResolver.resolveFaceTexture(texId, hasOwnerAvatar = false).textureId
            ?: return false
        val sanitizedMediaId = mediaTextureId?.takeUnless { it == FaceAppearance.NULL_ID }
        return sanitizedMediaId == null || resolvedTexId != sanitizedMediaId
    }

    /**
     * Filter invisible/fully-transparent HUD faces, evaluate active `TEXTURE_ANIM` UV parameters
     * at [elapsedSeconds], classify remaining faces via [AlphaResolver.resolve], and partition
     * into opaque and back-to-front blended draw lists.
     */
    fun <T> plan(
        candidates: List<GlesHudFaceCandidate<T>>,
        whiteTextureId: Int,
        resolveTexture: (UUID) -> GlesTexture?,
        elapsedSeconds: Float = 0f,
        nowNanos: Long = 0L,
    ): GlesHudDrawPlan<T> {
        val opaque = ArrayList<GlesHudDrawCommand<T>>(candidates.size)
        val blended = ArrayList<GlesHudDrawCommand<T>>()
        var animated: ArrayList<GlesHudDrawCommand<T>>? = null
        for (i in candidates.indices) {
            val candidate = candidates[i]
            val baseApp = candidate.appearance
            val anim = candidate.textureAnim
            val isAnimated = anim != null && anim.appliesToFace(candidate.faceIndex)
            val app = if (isAnimated) {
                val animTimeSeconds = TextureAnimParams.elapsedSecondsSince(
                    startNanos = candidate.textureAnimStartNanos,
                    nowNanos = nowNanos,
                    fallbackElapsedSeconds = elapsedSeconds,
                )
                anim.applyTo(baseApp ?: DEFAULT_APPEARANCE, candidate.faceIndex, animTimeSeconds)
            } else {
                baseApp
            }
            val pbr = candidate.pbr
            val c = app?.color ?: DEFAULT_WHITE
            val baseFactor = pbr?.baseColor
            val r = tintSrgbWithLinearFactor(c[0], baseFactor?.getOrElse(0) { 1f } ?: 1f)
            val g = tintSrgbWithLinearFactor(c[1], baseFactor?.getOrElse(1) { 1f } ?: 1f)
            val b = tintSrgbWithLinearFactor(c[2], baseFactor?.getOrElse(2) { 1f } ?: 1f)
            val effectiveAlpha = (c[3] * (baseFactor?.getOrElse(3) { 1f } ?: 1f)).coerceIn(0f, 1f)
            val alphaMode = pbr?.alphaMode
            val legacyMat = candidate.legacyMaterial
            val legacyAlphaMode = if (alphaMode == null) legacyMat?.diffuseAlphaMode else null
            val maskCutoff = when {
                alphaMode == AlphaMode.MASK -> pbr.alphaCutoff.coerceIn(0f, 1f)
                legacyAlphaMode == LegacyAlphaMode.MASK -> legacyMat?.normalizedAlphaCutoff?.coerceIn(0f, 1f) ?: 0f
                else -> 0f
            }
            val cullByAlpha = when {
                alphaMode == AlphaMode.OPAQUE -> false
                alphaMode == AlphaMode.MASK -> maskCutoff > 0f && effectiveAlpha < maskCutoff
                alphaMode == AlphaMode.BLEND -> effectiveAlpha < 0.01f
                legacyAlphaMode == LegacyAlphaMode.NONE || legacyAlphaMode == LegacyAlphaMode.EMISSIVE -> false
                legacyAlphaMode == LegacyAlphaMode.MASK -> maskCutoff > 0f && effectiveAlpha < maskCutoff
                else -> effectiveAlpha < 0.01f
            }
            if (cullByAlpha) continue
            val rawTexId = if (app?.hasTexture == true) app.textureId else null
            val sanitizedMediaId = candidate.mediaTextureId?.takeUnless { it == FaceAppearance.NULL_ID }
            val rawEffectiveTexId = effectiveBaseColorTexture(pbr, rawTexId, sanitizedMediaId)
            val resolvedBase = AvatarAppearanceResolver.resolveFaceTexture(rawEffectiveTexId, hasOwnerAvatar = false)
            val isInvisibleTex = resolvedBase.isInvisible
            if (alphaMode != AlphaMode.OPAQUE && isInvisibleTex) continue
            val tex = resolvedBase.textureId?.let(resolveTexture)
            val cullByTransparentTexture = when {
                alphaMode == AlphaMode.OPAQUE -> false
                alphaMode == AlphaMode.MASK -> maskCutoff > 0f && tex?.isFullyTransparent == true
                alphaMode == AlphaMode.BLEND -> tex?.isFullyTransparent == true
                legacyAlphaMode == LegacyAlphaMode.NONE || legacyAlphaMode == LegacyAlphaMode.EMISSIVE -> false
                legacyAlphaMode == LegacyAlphaMode.MASK -> maskCutoff > 0f && tex?.isFullyTransparent == true
                else -> tex?.isFullyTransparent == true
            }
            if (cullByTransparentTexture) continue
            val resolvedAlpha = AlphaResolver.resolve(
                hud = true,
                isInvisibleTexture = isInvisibleTex,
                faceAlpha = effectiveAlpha,
                textureHasAlpha = tex?.hasAlpha == true,
                textureFullyTransparent = tex?.isFullyTransparent == true,
                pbrAlphaMode = pbr?.alphaMode,
                pbrAlphaCutoff = pbr?.alphaCutoff ?: 0.5f,
                legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
            )
            val khrBase = pbr?.textures?.get(TextureSlot.BASE_COLOR)
                ?.let { pbr.transforms[TextureSlot.BASE_COLOR] }
            val emissiveTexId = preloadEmissiveTextureId(pbr)
            val emissiveTex = emissiveTexId?.let(resolveTexture)
            val khrEmissive = if (emissiveTex != null) pbr?.transforms?.get(TextureSlot.EMISSIVE) else null
            val alphaCutoff = when (resolvedAlpha.kind) {
                ResolvedAlphaKind.BLEND -> 0.01f
                ResolvedAlphaKind.MASK -> resolvedAlpha.alphaCutoff
                ResolvedAlphaKind.OPAQUE, ResolvedAlphaKind.HIDDEN -> 0f
            }
            val rot = app?.rotation ?: 0f
            val uvCos = if (rot != 0f) cos(rot) else 1f
            val uvSin = if (rot != 0f) sin(rot) else 0f
            val khrRot = khrBase?.rotation ?: 0f
            val khrCos = if (khrRot != 0f) cos(khrRot) else 1f
            val khrSin = if (khrRot != 0f) sin(khrRot) else 0f
            val khrEmissiveRot = khrEmissive?.rotation ?: 0f
            val khrEmissiveCos = if (khrEmissiveRot != 0f) cos(khrEmissiveRot) else 1f
            val khrEmissiveSin = if (khrEmissiveRot != 0f) sin(khrEmissiveRot) else 0f
            val emissiveFactor = pbr?.let { LitMaterial.resolveLitEmissive(it) }
            val cmd = GlesHudDrawCommand(
                orderIndex = candidate.orderIndex,
                viewZ = candidate.viewZ,
                modelMatrix = candidate.modelMatrix,
                mesh = candidate.mesh,
                glTextureId = tex?.glId ?: whiteTextureId,
                r = r,
                g = g,
                b = b,
                a = if (resolvedAlpha.isOpaque) 1f else effectiveAlpha,
                repeatU = app?.repeatU ?: 1f,
                repeatV = app?.repeatV ?: 1f,
                offsetU = app?.offsetU ?: 0f,
                offsetV = app?.offsetV ?: 0f,
                rotation = rot,
                alphaCutoff = alphaCutoff,
                textureFlipY = tex?.isTopDown == true,
                khrBase = khrBase,
                uvCos = uvCos,
                uvSin = uvSin,
                khrCos = khrCos,
                khrSin = khrSin,
                baseAppearance = if (isAnimated) baseApp else null,
                faceIndex = candidate.faceIndex,
                textureAnim = if (isAnimated) anim else null,
                textureAnimStartNanos = if (isAnimated) candidate.textureAnimStartNanos else 0L,
                emissiveGlTextureId = emissiveTex?.glId ?: whiteTextureId,
                emissiveFlipY = emissiveTex?.isTopDown == true,
                emissiveR = emissiveFactor?.getOrElse(0) { 0f } ?: 0f,
                emissiveG = emissiveFactor?.getOrElse(1) { 0f } ?: 0f,
                emissiveB = emissiveFactor?.getOrElse(2) { 0f } ?: 0f,
                khrEmissive = khrEmissive,
                khrEmissiveCos = khrEmissiveCos,
                khrEmissiveSin = khrEmissiveSin,
                glow = (app?.glow ?: 0f).coerceAtLeast(0f),
            )
            if (isAnimated) {
                val list = animated ?: ArrayList<GlesHudDrawCommand<T>>().also { animated = it }
                val _ = list.add(cmd)
            }
            if (resolvedAlpha.isBlended) {
                val _ = blended.add(cmd)
            } else {
                val _ = opaque.add(cmd)
            }
        }
        if (blended.size > 1) {
            blended.sortWith(BLENDED_COMMAND_COMPARATOR)
        }
        return GlesHudDrawPlan(
            opaque = opaque,
            blended = blended,
            animatedCommands = animated ?: emptyList(),
        )
    }

    /**
     * Refresh UV repeat/offset/rotation (and precomputed cos/sin) in place for all faces with
     * active `TEXTURE_ANIM` in [plan], allowing static HUD frames to skip full plan rebuilds.
     */
    fun <T> refreshAnimatedUvs(
        plan: GlesHudDrawPlan<T>,
        elapsedSeconds: Float,
        nowNanos: Long = 0L,
    ) {
        val animated = plan.animatedCommands
        for (i in animated.indices) {
            val cmd = animated[i]
            val anim = cmd.textureAnim ?: continue
            val animTimeSeconds = TextureAnimParams.elapsedSecondsSince(
                startNanos = cmd.textureAnimStartNanos,
                nowNanos = nowNanos,
                fallbackElapsedSeconds = elapsedSeconds,
            )
            val updated = anim.applyTo(cmd.baseAppearance ?: DEFAULT_APPEARANCE, cmd.faceIndex, animTimeSeconds)
            cmd.repeatU = updated.repeatU
            cmd.repeatV = updated.repeatV
            cmd.offsetU = updated.offsetU
            cmd.offsetV = updated.offsetV
            if (updated.rotation != cmd.rotation) {
                cmd.rotation = updated.rotation
                cmd.uvCos = if (updated.rotation != 0f) cos(updated.rotation) else 1f
                cmd.uvSin = if (updated.rotation != 0f) sin(updated.rotation) else 0f
            }
        }
    }

    /**
     * Multiply an sRGB [FaceAppearance.color] channel by a linear glTF `baseColorFactor` channel
     * in linear space and convert back to sRGB, matching Filament's `prim`/`prim_mask`/`prim_blend`
     * HUD shaders. Skips the round-trip when [linearFactor] is `1f` to avoid floating-point drift
     * on legacy or untinted HUD colors.
     */
    private fun tintSrgbWithLinearFactor(srgbChannel: Float, linearFactor: Float): Float {
        if (linearFactor == 1f) return srgbChannel
        val linear = DynamicSH.srgbToLinear(srgbChannel.toDouble().coerceAtLeast(0.0)) *
            linearFactor.toDouble().coerceAtLeast(0.0)
        return DynamicSH.linearToSrgb(linear).toFloat()
    }

    /**
     * Execute the two-phase HUD pass (opaque with depth writes enabled, then blended with
     * depth writes disabled) and always restore `glDepthMask(true)` and `GL_BLEND` disabled.
     */
    fun <T> execute(
        plan: GlesHudDrawPlan<T>,
        ops: GlesHudDrawOps,
        onPrepareProgram: () -> Unit,
        onDrawCommand: (GlesHudDrawCommand<T>) -> Unit,
    ) {
        // Lumiya's classic HUD pass: clear depth only so all HUDs draw cleanly over the 3D scene.
        ops.clearDepthBuffer()
        ops.enableDepthTest()
        ops.disableCullFace()
        try {
            onPrepareProgram()
            if (plan.opaque.isNotEmpty()) {
                ops.disableBlend()
                ops.depthMask(true)
                for (i in plan.opaque.indices) {
                    onDrawCommand(plan.opaque[i])
                }
            }
            if (plan.blended.isNotEmpty()) {
                ops.enableBlend()
                ops.blendFuncSrcAlphaOneMinusSrcAlpha()
                ops.depthMask(false)
                for (i in plan.blended.indices) {
                    onDrawCommand(plan.blended[i])
                }
            }
        } finally {
            ops.depthMask(true)
            ops.disableBlend()
        }
    }
}

internal fun resolveActiveWeatherDropCount(maxDropCount: Int, capacity: Int): Int = maxDropCount.coerceIn(0, capacity.coerceAtLeast(0))

internal const val GLES_SUN_SHADOW_HALF_EXTENT: Float = 48f
internal const val GLES_SUN_SHADOW_BALANCED_HALF_EXTENT: Float = 36f
internal const val GLES_SUN_SHADOW_CONSTRAINED_HALF_EXTENT: Float = 32f
internal const val GLES_SUN_SHADOW_CONSTRAINED_BALANCED_HALF_EXTENT: Float = 24f
internal const val GLES_SUN_SHADOW_MAX_CASTERS_FULL: Int = 256
internal const val GLES_SUN_SHADOW_MAX_CASTERS_BALANCED: Int = 128
internal const val GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED: Int = 96
internal const val GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED_BALANCED: Int = 64
internal const val GLES_SUN_SHADOW_LIGHT_DIST: Float = 96f
internal const val GLES_SUN_SHADOW_NEAR: Float = 2f
internal const val GLES_SUN_SHADOW_FAR: Float = GLES_SUN_SHADOW_LIGHT_DIST * 2.5f

/**
 * Resolved OpenGL ES 3.0 directional sun shadow-map bounds, tiny-prop rejection thresholds, and
 * nearest-first caster draw cap for a given [DeviceTier] and governor [sunCascadeReduction].
 */
internal data class GlesSunShadowCasterPolicy(
    val halfExtent: Float,
    val tinyObjectRadiusMeters: Float,
    val tinyObjectMaxDistanceMeters: Float,
    val maxCasters: Int,
)

/**
 * Pure-Kotlin helper resolving OpenGL ES 3.0 sun shadow half-extent, tiny-object cutoffs, and
 * maximum caster draw count from [deviceTier] and [sunCascadeReduction].
 */
internal fun resolveGlesSunShadowCasterPolicy(
    deviceTier: DeviceTier,
    sunCascadeReduction: Int = 0,
): GlesSunShadowCasterPolicy = when {
    deviceTier == DeviceTier.CONSTRAINED && sunCascadeReduction >= 1 -> GlesSunShadowCasterPolicy(
        halfExtent = GLES_SUN_SHADOW_CONSTRAINED_BALANCED_HALF_EXTENT,
        tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_CONSERVE_TINY_OBJECT_RADIUS,
        tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_CONSERVE_TINY_OBJECT_MAX_DISTANCE,
        maxCasters = GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED_BALANCED,
    )

    deviceTier == DeviceTier.CONSTRAINED -> GlesSunShadowCasterPolicy(
        halfExtent = GLES_SUN_SHADOW_CONSTRAINED_HALF_EXTENT,
        tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_CONSTRAINED_TINY_OBJECT_RADIUS,
        tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_CONSTRAINED_TINY_OBJECT_MAX_DISTANCE,
        maxCasters = GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED,
    )

    sunCascadeReduction >= 1 -> GlesSunShadowCasterPolicy(
        halfExtent = GLES_SUN_SHADOW_BALANCED_HALF_EXTENT,
        tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_BALANCED_TINY_OBJECT_RADIUS,
        tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_BALANCED_TINY_OBJECT_MAX_DISTANCE,
        maxCasters = GLES_SUN_SHADOW_MAX_CASTERS_BALANCED,
    )

    else -> GlesSunShadowCasterPolicy(
        halfExtent = GLES_SUN_SHADOW_HALF_EXTENT,
        tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_TINY_OBJECT_RADIUS,
        tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_TINY_OBJECT_MAX_DISTANCE,
        maxCasters = GLES_SUN_SHADOW_MAX_CASTERS_FULL,
    )
}

private val GLES_SHADOW_CASTER_DISTANCE_COMPARATOR = Comparator<GlesDrawItem<*>> { a, b ->
    val da = if (a.distSq.isFinite()) a.distSq else Float.POSITIVE_INFINITY
    val db = if (b.distSq.isFinite()) b.distSq else Float.POSITIVE_INFINITY
    da.compareTo(db)
}

/**
 * Pure-Kotlin eligibility test for a single opaque [GlesDrawItem] in the GLES 3.0 sun shadow pass.
 *
 * Rejects faces below [WorldRenderOptimization.SHADOW_MIN_OPAQUE_ALPHA], distant tiny static props
 * (preserving rigged casters and items with unknown/non-finite [GlesDrawItem.worldBoundingRadius]),
 * and items outside the tier-scaled shadow orthographic volume.
 */
internal fun <T> isDrawItemEligibleGlesSunShadowCaster(
    item: GlesDrawItem<T>,
    lightView: FloatArray,
    policy: GlesSunShadowCasterPolicy,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Boolean {
    if (item.colorA.isFinite() && item.colorA < WorldRenderOptimization.SHADOW_MIN_OPAQUE_ALPHA) {
        return false
    }
    val radius = item.worldBoundingRadius
    if (!item.isRigged && radius.isFinite() && radius >= 0f && radius < policy.tinyObjectRadiusMeters) {
        val maxTinyDistSq = policy.tinyObjectMaxDistanceMeters * policy.tinyObjectMaxDistanceMeters
        if (item.distSq.isFinite() && item.distSq > maxTinyDistSq) {
            return false
        }
    }
    return isDrawItemInGlesSunShadowVolume(
        item = item,
        lightView = lightView,
        halfExtent = policy.halfExtent,
        near = near,
        far = far,
    )
}

/**
 * Pure-Kotlin caster filter and nearest-first cap for the GLES 3.0 sun shadow pass.
 *
 * Populates [outCasters] with eligible items from [opaqueItems]. When eligible casters exceed
 * [GlesSunShadowCasterPolicy.maxCasters], sorts by [GlesDrawItem.distSq] ascending and retains
 * only the nearest items so shader-sorted opaque lists never drop nearby casters.
 */
internal fun <T> collectGlesSunShadowCasters(
    opaqueItems: List<GlesDrawItem<T>>,
    lightView: FloatArray,
    policy: GlesSunShadowCasterPolicy,
    outCasters: MutableList<GlesDrawItem<T>>,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Int {
    outCasters.clear()
    if (policy.maxCasters <= 0) return 0
    for (i in opaqueItems.indices) {
        val item = opaqueItems[i]
        if (isDrawItemEligibleGlesSunShadowCaster(item, lightView, policy, near = near, far = far)) {
            outCasters += item
        }
    }
    if (outCasters.size > policy.maxCasters) {
        outCasters.sortWith(GLES_SHADOW_CASTER_DISTANCE_COMPARATOR)
        while (outCasters.size > policy.maxCasters) {
            val _ = outCasters.removeAt(outCasters.lastIndex)
        }
    }
    return outCasters.size
}

/**
 * Conservative bounding-radius padding (meters) added to rigged avatars, rigged attachments,
 * and animesh so extended limbs or attachments near the shadow-box boundary are never clipped.
 */
internal const val GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS: Float = 1.5f

/** Minimum normalized light-direction delta (`1 - dot`) that forces an immediate shadow redraw. */
internal const val GLES_SUN_SHADOW_LIGHT_DIR_EPSILON: Float = 0.0001f

/** Minimum snapped X/Y shadow origin delta (meters) that forces an immediate shadow redraw. */
internal const val GLES_SUN_SHADOW_ORIGIN_EPSILON_METERS: Float = 0.001f

/** Per-frame dynamic shadow redraw cadence on STANDARD / HIGH_END under FULL budget. */
internal const val GLES_SUN_SHADOW_FULL_CADENCE_FRAMES: Int = 1

/** Reduced dynamic shadow redraw cadence under BALANCED budget (`sunCascadeReduction == 1`). */
internal const val GLES_SUN_SHADOW_BALANCED_CADENCE_FRAMES: Int = 2

/** Reduced dynamic shadow redraw cadence on CONSTRAINED tier under FULL budget. */
internal const val GLES_SUN_SHADOW_CONSTRAINED_CADENCE_FRAMES: Int = 2

/** Reduced dynamic shadow redraw cadence on CONSTRAINED tier under BALANCED budget. */
internal const val GLES_SUN_SHADOW_CONSTRAINED_BALANCED_CADENCE_FRAMES: Int = 3

/** Maximum stationary frames before refreshing a cached GLES sun shadow map. */
internal const val GLES_SUN_SHADOW_MAX_STALE_FRAMES: Int = 30

/**
 * Pure-Kotlin column-major lookAt + texel-snapped light-view matrix builder for the directional
 * GLES sun shadow map. Writes directly into [outLightView] (length >= 16) with zero allocations
 * and no `android.opengl.Matrix` dependency so JVM unit tests run identically to device code.
 */
internal fun buildGlesSunShadowLightView(
    focusX: Float,
    focusY: Float,
    focusZ: Float,
    dirX: Float,
    dirY: Float,
    dirZ: Float,
    shadowSize: Int,
    outLightView: FloatArray,
    halfExtent: Float = GLES_SUN_SHADOW_HALF_EXTENT,
    lightDist: Float = GLES_SUN_SHADOW_LIGHT_DIST,
) {
    require(outLightView.size >= 16) {
        "outLightView must have length >= 16, got ${outLightView.size}"
    }
    val upX = 0f
    val upY = if (abs(dirZ) > 0.96f) 1f else 0f
    val upZ = if (abs(dirZ) > 0.96f) 0f else 1f

    // Forward axis f = normalize(center - eye) = (-dirX, -dirY, -dirZ)
    val fx = -dirX
    val fy = -dirY
    val fz = -dirZ

    // Right axis s = normalize(f x up)
    var sx = fy * upZ - fz * upY
    var sy = fz * upX - fx * upZ
    var sz = fx * upY - fy * upX
    val sLen = sqrt(sx * sx + sy * sy + sz * sz)
    if (sLen > 1e-6f) {
        sx /= sLen
        sy /= sLen
        sz /= sLen
    } else {
        sx = 1f
        sy = 0f
        sz = 0f
    }

    // True up axis u = s x f
    val ux = sy * fz - sz * fy
    val uy = sz * fx - sx * fz
    val uz = sx * fy - sy * fx

    val eyeX = focusX + dirX * lightDist
    val eyeY = focusY + dirY * lightDist
    val eyeZ = focusZ + dirZ * lightDist

    outLightView[0] = sx
    outLightView[1] = ux
    outLightView[2] = -fx
    outLightView[3] = 0f

    outLightView[4] = sy
    outLightView[5] = uy
    outLightView[6] = -fy
    outLightView[7] = 0f

    outLightView[8] = sz
    outLightView[9] = uz
    outLightView[10] = -fz
    outLightView[11] = 0f

    val rawTx = -(sx * eyeX + sy * eyeY + sz * eyeZ)
    val rawTy = -(ux * eyeX + uy * eyeY + uz * eyeZ)
    val rawTz = fx * eyeX + fy * eyeY + fz * eyeZ

    // Snap orthographic X/Y translation to shadow-map texel increments to suppress edge shimmering.
    val texelWorld = (halfExtent * 2f) / shadowSize.coerceAtLeast(1)
    outLightView[12] = floor((rawTx / texelWorld).toDouble()).toFloat() * texelWorld
    outLightView[13] = floor((rawTy / texelWorld).toDouble()).toFloat() * texelWorld
    outLightView[14] = rawTz
    outLightView[15] = 1f
}

/**
 * Pure-Kotlin bounding-sphere test against the snapped orthographic directional sun shadow volume
 * defined by [lightView], [halfExtent], [near], and [far].
 *
 * Returns `true` conservatively when bounds are non-finite or negative, and adds
 * [GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS] for rigged casters so extended limbs/attachments
 * straddling the shadow boundary are never clipped.
 */
internal fun isSphereInGlesSunShadowVolume(
    lightView: FloatArray,
    centerX: Float,
    centerY: Float,
    centerZ: Float,
    radius: Float,
    isRigged: Boolean = false,
    halfExtent: Float = GLES_SUN_SHADOW_HALF_EXTENT,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Boolean {
    if (lightView.size < 16) return true
    if (!centerX.isFinite() || !centerY.isFinite() || !centerZ.isFinite() || !radius.isFinite() || radius < 0f) {
        return true
    }
    val effectiveRadius = radius + if (isRigged) GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS else 0f
    val limitXY = halfExtent + effectiveRadius
    val vx = lightView[0] * centerX + lightView[4] * centerY + lightView[8] * centerZ + lightView[12]
    if (vx < -limitXY || vx > limitXY) return false
    val vy = lightView[1] * centerX + lightView[5] * centerY + lightView[9] * centerZ + lightView[13]
    if (vy < -limitXY || vy > limitXY) return false
    val vz = lightView[2] * centerX + lightView[6] * centerY + lightView[10] * centerZ + lightView[14]
    return vz >= -far - effectiveRadius && vz <= -near + effectiveRadius
}

/**
 * Pure-Kotlin wrapper testing a [GlesDrawItem]'s live world bounding sphere against [lightView].
 * Reads world translation directly from [GlesDrawItem.modelMatrix] (column-major indices 12..14)
 * so moving casters whose matrices are updated in place remain accurately culled without rebuilding
 * cached draw items, and returns `true` conservatively when `modelMatrix.size < 16`.
 */
internal fun <T> isDrawItemInGlesSunShadowVolume(
    item: GlesDrawItem<T>,
    lightView: FloatArray,
    halfExtent: Float = GLES_SUN_SHADOW_HALF_EXTENT,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Boolean {
    val modelMatrix = item.modelMatrix
    if (modelMatrix.size < 16) return true
    return isSphereInGlesSunShadowVolume(
        lightView = lightView,
        centerX = modelMatrix[12],
        centerY = modelMatrix[13],
        centerZ = modelMatrix[14],
        radius = item.worldBoundingRadius,
        isRigged = item.isRigged,
        halfExtent = halfExtent,
        near = near,
        far = far,
    )
}

/**
 * Vertical padding (meters) added to terrain chunk AABBs and bounding spheres so flat chunks at
 * grazing camera or sun angles never pop out prematurely.
 */
internal const val GLES_TERRAIN_CULL_VERTICAL_MARGIN_METERS = 0.5f

/**
 * Pure-Kotlin frustum and draw-distance visibility check for one world-space GLES terrain chunk.
 *
 * Returns `true` conservatively when bounds are non-finite. When [frustumCuller] is `null` (for
 * example during cubemap reflection captures), frustum culling is skipped.
 */
internal fun isGlesTerrainChunkVisible(
    boundsCenter: Vec3,
    boundsHalfExtents: Vec3,
    cameraX: Float,
    cameraY: Float,
    cameraZ: Float,
    frustumCuller: FrustumCuller?,
    maxDrawDistance: Float = Float.POSITIVE_INFINITY,
): Boolean {
    if (!boundsCenter.x.isFinite() ||
        !boundsCenter.y.isFinite() ||
        !boundsCenter.z.isFinite() ||
        !boundsHalfExtents.x.isFinite() ||
        !boundsHalfExtents.y.isFinite() ||
        !boundsHalfExtents.z.isFinite() ||
        boundsHalfExtents.x < 0f ||
        boundsHalfExtents.y < 0f ||
        boundsHalfExtents.z < 0f
    ) {
        return true
    }
    val halfX = boundsHalfExtents.x
    val halfY = boundsHalfExtents.y
    val halfZ = boundsHalfExtents.z + GLES_TERRAIN_CULL_VERTICAL_MARGIN_METERS
    val minX = boundsCenter.x - halfX
    val minY = boundsCenter.y - halfY
    val minZ = boundsCenter.z - halfZ
    val maxX = boundsCenter.x + halfX
    val maxY = boundsCenter.y + halfY
    val maxZ = boundsCenter.z + halfZ

    if (maxDrawDistance.isFinite() &&
        maxDrawDistance >= 0f &&
        cameraX.isFinite() &&
        cameraY.isFinite() &&
        cameraZ.isFinite()
    ) {
        val dx = when {
            cameraX < minX -> minX - cameraX
            cameraX > maxX -> cameraX - maxX
            else -> 0f
        }
        val dy = when {
            cameraY < minY -> minY - cameraY
            cameraY > maxY -> cameraY - maxY
            else -> 0f
        }
        val dz = when {
            cameraZ < minZ -> minZ - cameraZ
            cameraZ > maxZ -> cameraZ - maxZ
            else -> 0f
        }
        val maxDistSq = maxDrawDistance * maxDrawDistance
        if (maxDistSq.isFinite() && dx * dx + dy * dy + dz * dz > maxDistSq) {
            return false
        }
    }

    if (frustumCuller != null &&
        !frustumCuller.intersectsAabb(minX, minY, minZ, maxX, maxY, maxZ)
    ) {
        return false
    }
    return true
}

/**
 * Pure-Kotlin wrapper testing one world-space GLES terrain chunk's bounding sphere (with vertical
 * margin for flat chunks) against the directional sun shadow map [lightView].
 */
internal fun isTerrainChunkInGlesSunShadowVolume(
    boundsCenter: Vec3,
    boundsHalfExtents: Vec3,
    lightView: FloatArray,
    halfExtent: Float = GLES_SUN_SHADOW_HALF_EXTENT,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Boolean {
    if (!boundsHalfExtents.x.isFinite() ||
        !boundsHalfExtents.y.isFinite() ||
        !boundsHalfExtents.z.isFinite() ||
        boundsHalfExtents.x < 0f ||
        boundsHalfExtents.y < 0f ||
        boundsHalfExtents.z < 0f
    ) {
        return true
    }
    val hx = boundsHalfExtents.x
    val hy = boundsHalfExtents.y
    val hz = boundsHalfExtents.z + GLES_TERRAIN_CULL_VERTICAL_MARGIN_METERS
    val radius = sqrt(hx * hx + hy * hy + hz * hz)
    return isSphereInGlesSunShadowVolume(
        lightView = lightView,
        centerX = boundsCenter.x,
        centerY = boundsCenter.y,
        centerZ = boundsCenter.z,
        radius = radius,
        isRigged = false,
        halfExtent = halfExtent,
        near = near,
        far = far,
    )
}

/**
 * Pure-Kotlin dynamic shadow redraw cadence divisor for [deviceTier] and [sunCascadeReduction].
 * `STANDARD` and `HIGH_END` under `BudgetTier.FULL` (`sunCascadeReduction == 0`) redraw every
 * frame (`1`); `BudgetTier.BALANCED` (`sunCascadeReduction >= 1`) and `DeviceTier.CONSTRAINED`
 * throttle dynamic shadow redraws to a reduced frame cadence.
 */
internal fun resolveGlesSunShadowMotionCadence(
    deviceTier: DeviceTier,
    sunCascadeReduction: Int,
): Int = when {
    deviceTier == DeviceTier.CONSTRAINED && sunCascadeReduction >= 1 ->
        GLES_SUN_SHADOW_CONSTRAINED_BALANCED_CADENCE_FRAMES

    deviceTier == DeviceTier.CONSTRAINED ->
        GLES_SUN_SHADOW_CONSTRAINED_CADENCE_FRAMES

    sunCascadeReduction >= 1 ->
        GLES_SUN_SHADOW_BALANCED_CADENCE_FRAMES

    else ->
        GLES_SUN_SHADOW_FULL_CADENCE_FRAMES
}

/** Returns `true` when the normalized light direction shifted beyond [epsilon]. */
internal fun hasGlesSunShadowLightDirChanged(
    prevDirX: Float,
    prevDirY: Float,
    prevDirZ: Float,
    curDirX: Float,
    curDirY: Float,
    curDirZ: Float,
    epsilon: Float = GLES_SUN_SHADOW_LIGHT_DIR_EPSILON,
): Boolean {
    if (!prevDirX.isFinite() || !prevDirY.isFinite() || !prevDirZ.isFinite()) return true
    val dot = (prevDirX * curDirX + prevDirY * curDirY + prevDirZ * curDirZ).coerceIn(-1f, 1f)
    return (1f - dot) >= epsilon
}

/** Returns `true` when the texel-snapped light-view origin shifted beyond its thresholds. */
internal fun hasGlesSunShadowSnappedOriginChanged(
    prevSnapX: Float,
    prevSnapY: Float,
    prevSnapZ: Float,
    curSnapX: Float,
    curSnapY: Float,
    curSnapZ: Float,
    xyEpsilon: Float = GLES_SUN_SHADOW_ORIGIN_EPSILON_METERS,
    zEpsilon: Float = GLES_SUN_SHADOW_ORIGIN_EPSILON_METERS,
): Boolean {
    if (!prevSnapX.isFinite() || !prevSnapY.isFinite() || !prevSnapZ.isFinite()) return true
    return abs(curSnapX - prevSnapX) >= xyEpsilon ||
        abs(curSnapY - prevSnapY) >= xyEpsilon ||
        abs(curSnapZ - prevSnapZ) >= zEpsilon
}

/**
 * Pure-Kotlin redraw policy modeled on [FilamentRenderPolicy.shouldRedrawProjectorShadowPass].
 *
 * [framesSinceLastRedraw] is 1-based (`1` on the frame immediately following a completed redraw).
 * Forces an immediate redraw on first active frame, target reallocation/resize, structural or
 * terrain visibility changes, light-direction shifts, or snapped shadow-origin steps; throttles
 * dynamic scene motion by [resolveGlesSunShadowMotionCadence]; and skips stationary redraws until
 * [framesSinceLastRedraw] reaches [maxStaleFrames].
 */
internal fun shouldRedrawGlesSunShadowMap(
    hasValidCachedShadow: Boolean,
    targetReallocated: Boolean,
    framesSinceLastRedraw: Int,
    structuralVersionChanged: Boolean,
    terrainVisibilityChanged: Boolean,
    shadowSizeChanged: Boolean,
    lightDirChanged: Boolean,
    snappedOriginChanged: Boolean,
    hasDynamicSceneMotion: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    sunCascadeReduction: Int = 0,
    maxStaleFrames: Int = GLES_SUN_SHADOW_MAX_STALE_FRAMES,
    halfExtentChanged: Boolean = false,
): Boolean {
    if (!hasValidCachedShadow || targetReallocated) return true
    if (structuralVersionChanged || terrainVisibilityChanged || shadowSizeChanged || halfExtentChanged) return true
    if (lightDirChanged || snappedOriginChanged) return true
    if (hasDynamicSceneMotion) {
        val cadence = resolveGlesSunShadowMotionCadence(
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
        )
        return framesSinceLastRedraw >= minOf(cadence, maxStaleFrames)
    }
    return framesSinceLastRedraw >= maxStaleFrames
}

/**
 * Pure-Kotlin gate deciding whether OpenGL ES directional sun shadow depth rendering should
 * execute for the current ES version, shadow detail, power mode, governor budget, GPU load,
 * and [deviceTier].
 */
internal fun shouldRenderGlesSunShadowMap(
    isEs3: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    sunCascadeReduction: Int = 0,
    gpuOverloaded: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Boolean {
    if (!isEs3 || !sunShadowsEnabled(shadowDetail) || batterySaverEnabled || gpuOverloaded) {
        return false
    }
    if (RenderTierPolicy.forTier(deviceTier).maxSunShadowCascades <= 0) {
        return false
    }
    if (sunCascadeReduction >= 2) {
        return false
    }
    if (deviceTier == DeviceTier.CONSTRAINED && sunCascadeReduction >= 1 && shadowDetail <= 1) {
        return false
    }
    return true
}

/**
 * Pure-Kotlin sun shadow-map target resolution for OpenGL ES 3.0, aligned with
 * [FilamentRenderPolicy.resolveShadowMapMaxSize] so [DeviceTier.CONSTRAINED] devices never
 * allocate depth targets larger than their tier ceiling.
 */
internal const val CATEGORY_BEACON_HEIGHT_METERS: Float = 96f

fun resolveGlesSunShadowMapSize(
    viewportWidth: Int,
    viewportHeight: Int,
    shadowDetail: Int,
    shadowResolutionScale: Float,
    gpuOverloaded: Boolean = false,
    batterySaverEnabled: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Int {
    val maxSize = FilamentRenderPolicy.resolveShadowMapMaxSize(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaverEnabled,
        deviceTier = deviceTier,
    ).coerceAtLeast(256)
    val baseDim = maxOf(viewportWidth, viewportHeight).coerceIn(minOf(512, maxSize), maxSize)
    return blurHappySize(baseDim, shadowResolutionScale).coerceIn(256, maxSize)
}

internal const val MAX_GL_ERROR_DRAIN_ITERATIONS: Int = 8

internal fun computeGlesShadowTargetBytes(
    hasShadowDepthTexture: Boolean,
    width: Int,
    height: Int,
    depthBytesPerPixel: Int,
): Long {
    if (!hasShadowDepthTexture || width <= 0 || height <= 0 || depthBytesPerPixel <= 0) return 0L
    return width.toLong() * height.toLong() * depthBytesPerPixel.toLong()
}

internal fun computeGlesShadowTargetBytes(
    hasShadowDepthTexture: Boolean,
    shadowSize: Int,
    depthBytesPerPixel: Int,
): Long = computeGlesShadowTargetBytes(
    hasShadowDepthTexture = hasShadowDepthTexture,
    width = shadowSize,
    height = shadowSize,
    depthBytesPerPixel = depthBytesPerPixel,
)

internal fun computeGlesEnvironmentGeometryBytes(
    skyBytes: Long,
    waterPlaneBytes: Long,
    terrainChunkBytes: Long,
    particleBufferBytes: Long,
    weatherBufferBytes: Long,
): Long = skyBytes.coerceAtLeast(0L) +
    waterPlaneBytes.coerceAtLeast(0L) +
    terrainChunkBytes.coerceAtLeast(0L) +
    particleBufferBytes.coerceAtLeast(0L) +
    weatherBufferBytes.coerceAtLeast(0L)

/**
 * Pure-Kotlin probe helper for allocating an ES 3.0 shadow depth texture:
 * drains any pre-existing GL error state up to [maxDrainIterations] so a stale error cannot
 * trigger a false 16-bit fallback (and a stuck/lost context cannot spin forever), probes
 * 24-bit depth storage, and falls back to 16-bit only when the 24-bit probe reports a new error.
 * Returns `24` for 24-bit depth, `16` for 16-bit fallback, or `0` if both fail.
 */
internal fun allocateShadowDepthTextureWithPrecision(
    glNoError: Int = 0,
    maxDrainIterations: Int = MAX_GL_ERROR_DRAIN_ITERATIONS,
    getError: () -> Int,
    allocate24Bit: () -> Unit,
    allocate16Bit: () -> Unit,
): Int {
    var drained = 0
    while (drained < maxDrainIterations && getError() != glNoError) {
        drained++
    }
    allocate24Bit()
    if (getError() == glNoError) return 24
    allocate16Bit()
    return if (getError() == glNoError) 16 else 0
}

/**
 * Pure-Kotlin probe helper for allocating an ES 3.0 shadow depth texture:
 * drains any pre-existing GL error state up to [maxDrainIterations] so a stale error cannot
 * trigger a false 16-bit fallback (and a stuck/lost context cannot spin forever), probes
 * 24-bit depth storage, and falls back to 16-bit only when the 24-bit probe reports a new error.
 * Returns `true` if either 24-bit or 16-bit allocation succeeded without a GL error.
 */
internal fun allocateShadowDepthTextureWithFallback(
    glNoError: Int = 0,
    maxDrainIterations: Int = MAX_GL_ERROR_DRAIN_ITERATIONS,
    getError: () -> Int,
    allocate24Bit: () -> Unit,
    allocate16Bit: () -> Unit,
): Boolean = allocateShadowDepthTextureWithPrecision(
    glNoError = glNoError,
    maxDrainIterations = maxDrainIterations,
    getError = getError,
    allocate24Bit = allocate24Bit,
    allocate16Bit = allocate16Bit,
) > 0
