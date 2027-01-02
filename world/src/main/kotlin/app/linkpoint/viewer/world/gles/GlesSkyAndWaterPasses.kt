package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.Matrix
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.EffectsQualityTier
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.RegionWaterMeshConfig
import app.linkpoint.core.env.RegionWaterMeshPolicy
import app.linkpoint.core.env.SkyState
import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.env.WaterGlint
import app.linkpoint.core.env.WaterPrimEffectsPolicy
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.env.WaterTransitionEvaluator
import app.linkpoint.core.env.starAlpha
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.viewer.world.CloudShadingTier
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.RegionWaterMeshTierState
import app.linkpoint.viewer.world.WaterLodGrid
import app.linkpoint.viewer.world.WaterMaterialDriver
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
 * - The directional `sceneLightColor` scales `st.lightDiffuse` by `st.horizonLightIntensityFactor`
 *   (clamped to `[0f, 1f]` with a `1f` fallback for non-finite values) so directional lighting and
 *   shadows fade smoothly to zero at `sunDirection[2] == 0.0` during sun/moon handoff.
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

    fun resolveSceneLightColor(st: SkyState): FloatArray {
        val rawFactor = st.horizonLightIntensityFactor.toFloat()
        val factor = if (rawFactor.isFinite()) rawFactor.coerceIn(0f, 1f) else 1f
        return floatArrayOf(
            st.lightDiffuse[0].toFloat() * factor,
            st.lightDiffuse[1].toFloat() * factor,
            st.lightDiffuse[2].toFloat() * factor,
        )
    }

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
            sceneLightColor = resolveSceneLightColor(st),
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
        config: RegionWaterMeshConfig,
    ): VertexWaveUniformState {
        if (!usesLodGrid || !config.usesLodGrid) return FLAT_VERTEX_WAVES
        val scale = if (config.waveDisplacementScale.isFinite()) config.waveDisplacementScale.coerceAtLeast(0f) else 0f
        if (scale <= 0f) return FLAT_VERTEX_WAVES
        return VertexWaveUniformState(
            cameraFollow = 1f,
            displacementScale = scale,
            dynamicWaves = 1f,
        )
    }

    fun resolveRegionVertexWaves(
        usesLodGrid: Boolean,
        deviceTier: DeviceTier,
        effectsBudgetTier: EffectsQualityTier = EffectsQualityTier.DEFAULT,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        conserveMode: Boolean = false,
        gpuOverloaded: Boolean = false,
    ): VertexWaveUniformState = resolveRegionVertexWaves(
        usesLodGrid = usesLodGrid,
        config = RegionWaterMeshPolicy.resolve(
            deviceTier = deviceTier,
            effectsBudgetTier = effectsBudgetTier,
            batterySaverEnabled = batterySaverEnabled,
            thermalThrottling = thermalThrottling,
            conserveMode = conserveMode,
            gpuOverloaded = gpuOverloaded,
        ),
    )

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
        effectsEnabled: Boolean = true,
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
        val effectiveVolumetric = WaterPrimEffectsPolicy.resolveVolumetricLighting(
            rawVolumetricLighting = prim.volumetricLighting,
            effectsEnabled = effectsEnabled,
        )
        return UnderwaterUniformState(
            isUnderwater = underwater,
            fogDensity = fogDensity,
            fogKS = fogKS,
            volumetric = if (effectiveVolumetric) 1f else 0f,
            snellStrength = 1f,
            meniscusFactor = meniscus,
        )
    }

    fun resolvePrimCaustics(
        prim: GlesWaterPrimRenderer.GlesPrimWater,
        effectsEnabled: Boolean = true,
    ): Float = WaterPrimEffectsPolicy.resolveCaustics(
        rawCaustics = prim.caustics,
        effectsEnabled = effectsEnabled,
    )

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

internal interface GlesWaterPassUniformSink {
    fun bindNormalMap(glId: Int, useNormalMap: Float, flipY: Float)

    fun setTime(timeSeconds: Float)

    fun setDynamicWaves(dynamicWaves: Float)

    fun setWaveletNormalScale(scale: FloatArray)

    fun setTurbulence(turbulence: Float)

    fun setRoughness(roughness: Float, planarMaxLod: Float)
}

internal class GlWaterPassUniformSink : GlesWaterPassUniformSink {
    private var isEs3: Boolean = false
    private var uNormalMapLoc: Int = -1
    private var uUseNormalMapLoc: Int = -1
    private var uNormalMapFlipYLoc: Int = -1
    private var uTimeLoc: Int = -1
    private var uDynamicWavesLoc: Int = -1
    private var uWaveletNormalScaleLoc: Int = -1
    private var uTurbulenceLoc: Int = -1
    private var uPlanarReflParamsLoc: Int = -1
    private var uWaterRoughnessLoc: Int = -1

    fun configure(
        isEs3: Boolean,
        uNormalMapLoc: Int,
        uUseNormalMapLoc: Int,
        uNormalMapFlipYLoc: Int,
        uTimeLoc: Int,
        uDynamicWavesLoc: Int,
        uWaveletNormalScaleLoc: Int,
        uTurbulenceLoc: Int,
        uPlanarReflParamsLoc: Int,
        uWaterRoughnessLoc: Int,
    ) {
        this.isEs3 = isEs3
        this.uNormalMapLoc = uNormalMapLoc
        this.uUseNormalMapLoc = uUseNormalMapLoc
        this.uNormalMapFlipYLoc = uNormalMapFlipYLoc
        this.uTimeLoc = uTimeLoc
        this.uDynamicWavesLoc = uDynamicWavesLoc
        this.uWaveletNormalScaleLoc = uWaveletNormalScaleLoc
        this.uTurbulenceLoc = uTurbulenceLoc
        this.uPlanarReflParamsLoc = uPlanarReflParamsLoc
        this.uWaterRoughnessLoc = uWaterRoughnessLoc
    }

    override fun bindNormalMap(glId: Int, useNormalMap: Float, flipY: Float) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glId)
        if (uNormalMapLoc >= 0) GLES20.glUniform1i(uNormalMapLoc, 0)
        if (uUseNormalMapLoc >= 0) GLES20.glUniform1f(uUseNormalMapLoc, useNormalMap)
        if (uNormalMapFlipYLoc >= 0) GLES20.glUniform1f(uNormalMapFlipYLoc, flipY)
    }

    override fun setTime(timeSeconds: Float) {
        if (uTimeLoc >= 0) GLES20.glUniform1f(uTimeLoc, timeSeconds)
    }

    override fun setDynamicWaves(dynamicWaves: Float) {
        if (uDynamicWavesLoc >= 0) GLES20.glUniform1f(uDynamicWavesLoc, dynamicWaves)
    }

    override fun setWaveletNormalScale(scale: FloatArray) {
        if (uWaveletNormalScaleLoc >= 0) GLES20.glUniform3fv(uWaveletNormalScaleLoc, 1, scale, 0)
    }

    override fun setTurbulence(turbulence: Float) {
        if (uTurbulenceLoc >= 0) GLES20.glUniform1f(uTurbulenceLoc, turbulence)
    }

    override fun setRoughness(roughness: Float, planarMaxLod: Float) {
        if (isEs3) {
            if (uPlanarReflParamsLoc >= 0) {
                GLES20.glUniform4f(
                    uPlanarReflParamsLoc,
                    roughness,
                    planarMaxLod,
                    WaterMaterialDriver.DEFAULT_SHORE_FOAM_DEPTH_METERS,
                    WaterMaterialDriver.DEFAULT_SHORE_FOAM_STRENGTH,
                )
            }
        } else if (uWaterRoughnessLoc >= 0) {
            GLES20.glUniform1f(uWaterRoughnessLoc, roughness)
        }
    }
}

/**
 * Zero-allocation state tracker for water normal-map bindings and per-prim wave/roughness
 * uniforms across the region ocean plane and custom water prims.
 */
internal class GlesWaterPassStateTracker {
    private var regionNormGlId: Int = 0
    private var regionHasNorm: Boolean = false
    private var regionNormFlipY: Boolean = false
    private var boundNormGlId: Int = 0
    private var boundHasNorm: Boolean = false
    private var boundNormFlipY: Boolean = false

    fun bindRegion(
        regionNormalGlId: Int,
        regionNormalFlipY: Boolean,
        fallbackWhiteGlId: Int,
        timeSeconds: Float,
        regionNormalScale: FloatArray,
        regionRoughness: Float,
        regionPlanarMaxLod: Float,
        sink: GlesWaterPassUniformSink,
    ) {
        val hasNorm = regionNormalGlId != 0
        val glId = if (hasNorm) regionNormalGlId else fallbackWhiteGlId
        val flipY = hasNorm && regionNormalFlipY
        regionNormGlId = glId
        regionHasNorm = hasNorm
        regionNormFlipY = flipY
        boundNormGlId = glId
        boundHasNorm = hasNorm
        boundNormFlipY = flipY
        sink.bindNormalMap(glId, if (hasNorm) 1f else 0f, if (flipY) 1f else 0f)
        sink.setTime(timeSeconds)
        sink.setDynamicWaves(1f)
        sink.setWaveletNormalScale(regionNormalScale)
        sink.setTurbulence(0f)
        sink.setRoughness(regionRoughness, regionPlanarMaxLod)
    }

    fun applyPrim(
        prim: GlesWaterPrimRenderer.GlesPrimWater,
        primNormalGlId: Int,
        primNormalFlipY: Boolean,
        fallbackWhiteGlId: Int,
        timeSeconds: Float,
        sink: GlesWaterPassUniformSink,
    ) {
        val hasNorm = primNormalGlId != 0
        val glId = if (hasNorm) primNormalGlId else fallbackWhiteGlId
        val flipY = hasNorm && primNormalFlipY
        if (glId != boundNormGlId || hasNorm != boundHasNorm || flipY != boundNormFlipY) {
            sink.bindNormalMap(glId, if (hasNorm) 1f else 0f, if (flipY) 1f else 0f)
            boundNormGlId = glId
            boundHasNorm = hasNorm
            boundNormFlipY = flipY
        }
        sink.setTime(timeSeconds * prim.timeScale)
        sink.setDynamicWaves(if (prim.dynamicWaves) 1f else 0f)
        sink.setWaveletNormalScale(prim.waveletNormalScale)
        sink.setTurbulence(prim.turbulence)
        sink.setRoughness(prim.roughness, 0f)
    }

    fun restoreRegion(
        timeSeconds: Float,
        regionNormalScale: FloatArray,
        regionRoughness: Float,
        regionPlanarMaxLod: Float,
        sink: GlesWaterPassUniformSink,
    ) {
        if (boundNormGlId != regionNormGlId || boundHasNorm != regionHasNorm || boundNormFlipY != regionNormFlipY) {
            sink.bindNormalMap(
                regionNormGlId,
                if (regionHasNorm) 1f else 0f,
                if (regionNormFlipY) 1f else 0f,
            )
            boundNormGlId = regionNormGlId
            boundHasNorm = regionHasNorm
            boundNormFlipY = regionNormFlipY
        }
        sink.setTime(timeSeconds)
        sink.setDynamicWaves(1f)
        sink.setWaveletNormalScale(regionNormalScale)
        sink.setTurbulence(0f)
        sink.setRoughness(regionRoughness, regionPlanarMaxLod)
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
    private val upgradeHysteresisFrames: Int = RegionWaterMeshTierState.DEFAULT_UPGRADE_HYSTERESIS_FRAMES,
) {
    private class UploadFailedException : RuntimeException()

    private var tierState = RegionWaterMeshTierState<GlesWaterPlaneBuffers>(
        initialTier = initialTier,
        upgradeHysteresisFrames = upgradeHysteresisFrames,
    )
    private var allocatedBuffers: GlesWaterPlaneBuffers? = null

    val currentDeviceTier: DeviceTier get() = tierState.currentDeviceTier
    val activeConfig: RegionWaterMeshConfig get() = tierState.activeConfig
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

    fun updatePolicy(
        config: RegionWaterMeshConfig,
        hasCurrentGlContext: Boolean = true,
    ): Boolean = try {
        tierState.updatePolicy(
            config = config,
            canSwapGeometry = hasCurrentGlContext && hasAllocatedBuffers,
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
        tierState = RegionWaterMeshTierState(
            initialTier = tierState.currentDeviceTier,
            initialConfig = tierState.activeConfig,
            upgradeHysteresisFrames = upgradeHysteresisFrames,
        )
    }

    fun destroy() {
        allocatedBuffers?.let(glOps::delete)
        allocatedBuffers = null
        tierState = RegionWaterMeshTierState(
            initialTier = tierState.currentDeviceTier,
            initialConfig = tierState.activeConfig,
            upgradeHysteresisFrames = upgradeHysteresisFrames,
        )
    }
}

internal fun GlesEnvironmentPasses.updateEnvironmentImpl(
    sample: EnvSample,
    waterHeight: Float,
    camera: FloatArray,
    lighting: Lighting,
    timeSeconds: Float = Float.NaN,
    cloudsPaused: Boolean = false,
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
    sceneLightColor = GlesSkyColorPolicy.resolveSceneLightColor(st)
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

    eepSkyState.update(
        sample = sample,
        timeSeconds = timeSeconds,
        fetchTexture = { id, colorSpace ->
            val tex = textures.get(id, colorSpace = colorSpace, allowCompactRgb565 = false)
            tex?.takeIf { it.glId != 0 }?.let { GlesResolvedSkyTexture(it.glId, it.isSrgb, it.isTopDown) }
        },
        peekTexture = { id, colorSpace ->
            val tex = textures.peekResident(id, colorSpace = colorSpace, allowCompactRgb565 = false)
            tex?.takeIf { it.glId != 0 }?.let { GlesResolvedSkyTexture(it.glId, it.isSrgb, it.isTopDown) }
        },
        onTouchReleasedTexture = { textures.touch(it) },
        cloudsPaused = cloudsPaused,
    )

    val w = sample.water
    waterFresnel[0] = w.fresnelScale.toFloat()
    waterFresnel[1] = w.fresnelOffset.toFloat()
    waterWaveDirs[0] = w.wave1Direction[0].toFloat()
    waterWaveDirs[1] = w.wave1Direction[1].toFloat()
    waterWaveDirs[2] = w.wave2Direction[0].toFloat()
    waterWaveDirs[3] = w.wave2Direction[1].toFloat()
    waterNormalScale[0] = w.normalScale[0].toFloat()
    waterNormalScale[1] = w.normalScale[1].toFloat()
    waterNormalScale[2] = w.normalScale[2].toFloat()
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

internal fun GlesEnvironmentPasses.drawSkyImpl(
    program: GlesProgram?,
    viewRotProj: FloatArray,
    timeSeconds: Float,
    aurora: AuroraAtmosphereFrame,
    directToneMap: Boolean = true,
    allowAurora: Boolean = true,
    counters: GlesFrameCounters? = null,
    cloudsProgram: GlesProgram? = null,
    cloudsPaused: Boolean = false,
    cloudShadingTier: CloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP,
) {
    if (program == null || skyVbo == 0 || skyIbo == 0) return
    val eep = eepSkyState
    eep.stepCloudScroll(timeSeconds, cloudsPaused = cloudsPaused)
    val fallbackTex = textures.whiteTextureId

    GLES20.glDepthMask(false)
    GLES20.glDepthFunc(GLES20.GL_LEQUAL)
    GLES20.glDisable(GLES20.GL_CULL_FACE)
    program.use()
    GLES20.glUniformMatrix4fv(program.uniform("uViewProj"), 1, false, viewRotProj, 0)
    GLES20.glUniform3fv(program.uniform("uBlueHorizon"), 1, eep.blueHorizon, 0)
    GLES20.glUniform3fv(program.uniform("uBlueDensity"), 1, eep.blueDensity, 0)
    GLES20.glUniform3fv(program.uniform("uAmbient"), 1, eep.ambient, 0)
    GLES20.glUniform3fv(program.uniform("uSunlight"), 1, eep.sunlight, 0)
    GLES20.glUniform3fv(program.uniform("uGlow"), 1, eep.glow, 0)
    GLES20.glUniform3fv(program.uniform("uLightNorm"), 1, eep.lightNorm, 0)
    GLES20.glUniform1f(program.uniform("uHazeHorizon"), eep.hazeHorizon)
    GLES20.glUniform1f(program.uniform("uHazeDensity"), eep.hazeDensity)
    GLES20.glUniform1f(program.uniform("uDensityMultiplier"), eep.densityMultiplier)
    GLES20.glUniform1f(program.uniform("uMaxY"), eep.maxY)
    GLES20.glUniform1f(program.uniform("uCloudShadow"), eep.cloudShadow)
    GLES20.glUniform1f(program.uniform("uSunUp"), eep.sunUp)
    GLES20.glUniform1f(program.uniform("uSunMoonGlow"), eep.sunMoonGlow)

    GLES20.glUniform3fv(program.uniform("uSunDir"), 1, eep.sunDir, 0)
    GLES20.glUniform3fv(program.uniform("uMoonDir"), 1, eep.moonDir, 0)
    GLES20.glUniform1f(program.uniform("uSunScale"), eep.sunScale)
    GLES20.glUniform1f(program.uniform("uMoonScale"), eep.moonScale)
    GLES20.glUniform1f(program.uniform("uMoonBrightness"), eep.moonBrightness)
    GLES20.glUniform1f(program.uniform("uMoonUp"), eep.moonUp)
    GLES20.glUniform1f(program.uniform("uSunBlend"), eep.sunBlend)
    GLES20.glUniform1f(program.uniform("uUseSunTexture"), eep.useSunTexture)
    GLES20.glUniform1f(program.uniform("uUseSunTextureNext"), eep.useSunTextureNext)
    GLES20.glUniform1f(program.uniform("uUseMoonTexture"), eep.useMoonTexture)
    GLES20.glUniform1f(program.uniform("uSunFlipY"), if (eep.sunTextureFlipY) 1f else 0f)
    GLES20.glUniform1f(program.uniform("uSunNextFlipY"), if (eep.sunTextureNextFlipY) 1f else 0f)
    GLES20.glUniform1f(program.uniform("uMoonFlipY"), if (eep.moonTextureFlipY) 1f else 0f)
    GLES20.glUniform1f(program.uniform("uMoistureLevel"), eep.moistureLevel)
    GLES20.glUniform1f(program.uniform("uDropletRadius"), eep.dropletRadius)
    GLES20.glUniform1f(program.uniform("uIceLevel"), eep.iceLevel)
    GLES20.glUniform1f(program.uniform("uUseRainbowTexture"), eep.useRainbowTexture)
    GLES20.glUniform1f(program.uniform("uUseHaloTexture"), eep.useHaloTexture)
    GLES20.glUniform1f(program.uniform("uRainbowFlipY"), if (eep.rainbowTextureFlipY) 1f else 0f)
    GLES20.glUniform1f(program.uniform("uHaloFlipY"), if (eep.haloTextureFlipY) 1f else 0f)

    bindSkyTextureSlot(
        program,
        "uSunTexture",
        GlesEepSkyState.SKY_UNIT_SUN,
        if (eep.sunTextureGlId != 0) eep.sunTextureGlId else fallbackTex,
    )
    bindSkyTextureSlot(
        program,
        "uSunTextureNext",
        GlesEepSkyState.SKY_UNIT_SUN_NEXT,
        if (eep.sunTextureNextGlId != 0) eep.sunTextureNextGlId else fallbackTex,
    )
    bindSkyTextureSlot(
        program,
        "uMoonTexture",
        GlesEepSkyState.SKY_UNIT_MOON,
        if (eep.moonTextureGlId != 0) eep.moonTextureGlId else fallbackTex,
    )
    bindSkyTextureSlot(
        program,
        "uRainbowTexture",
        GlesEepSkyState.SKY_UNIT_RAINBOW,
        if (eep.rainbowTextureGlId != 0) eep.rainbowTextureGlId else fallbackTex,
    )
    bindSkyTextureSlot(
        program,
        "uHaloTexture",
        GlesEepSkyState.SKY_UNIT_HALO,
        if (eep.haloTextureGlId != 0) eep.haloTextureGlId else fallbackTex,
    )

    GLES20.glUniform1f(program.uniform("uStarIntensity"), starIntensity)
    GLES20.glUniform1f(program.uniform("uTime"), timeSeconds)
    GLES20.glUniform1f(program.uniform("uAuroraStrength"), if (allowAurora) aurora.auroraStrength else 0f)
    GLES20.glUniform1f(program.uniform("uAuroraPhase"), aurora.auroraPhase)
    GLES20.glUniform3fv(program.uniform("uAuroraPrimary"), 1, aurora.auroraPrimaryColor, 0)
    GLES20.glUniform3fv(program.uniform("uAuroraSecondary"), 1, aurora.auroraSecondaryColor, 0)
    val linearOutLoc = program.uniform("uLinearOutput")
    if (linearOutLoc >= 0) {
        GLES20.glUniform1f(linearOutLoc, GlesEepSkyState.resolveLinearOutputFlag(isEs3, directToneMap))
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
    unbindSkyTextureUnits(GlesEepSkyState.SKY_MAX_TEXTURE_UNITS)
    GLES20.glDepthFunc(GLES20.GL_LESS)
    GLES20.glDepthMask(true)

    if (cloudsProgram != null && eep.shouldDrawClouds) {
        drawSkyCloudsImpl(
            program = cloudsProgram,
            viewRotProj = viewRotProj,
            directToneMap = directToneMap,
            counters = counters,
            cloudShadingTier = cloudShadingTier,
        )
    }
}

internal fun GlesEnvironmentPasses.drawSkyCloudsImpl(
    program: GlesProgram?,
    viewRotProj: FloatArray,
    directToneMap: Boolean = true,
    counters: GlesFrameCounters? = null,
    cloudShadingTier: CloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP,
) {
    val eep = eepSkyState
    if (program == null || !eep.shouldDrawClouds || skyVbo == 0 || skyIbo == 0) return

    GLES20.glDepthMask(false)
    GLES20.glDepthFunc(GLES20.GL_LEQUAL)
    GLES20.glDisable(GLES20.GL_CULL_FACE)
    GLES20.glEnable(GLES20.GL_BLEND)
    GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    program.use()
    GLES20.glUniformMatrix4fv(program.uniform("uViewProj"), 1, false, viewRotProj, 0)
    GLES20.glUniform3fv(program.uniform("uBlueHorizon"), 1, eep.blueHorizon, 0)
    GLES20.glUniform3fv(program.uniform("uBlueDensity"), 1, eep.blueDensity, 0)
    GLES20.glUniform3fv(program.uniform("uAmbient"), 1, eep.ambient, 0)
    GLES20.glUniform3fv(program.uniform("uSunlight"), 1, eep.sunlight, 0)
    GLES20.glUniform3fv(program.uniform("uGlow"), 1, eep.glow, 0)
    GLES20.glUniform3fv(program.uniform("uLightNorm"), 1, eep.lightNorm, 0)
    GLES20.glUniform1f(program.uniform("uHazeHorizon"), eep.hazeHorizon)
    GLES20.glUniform1f(program.uniform("uHazeDensity"), eep.hazeDensity)
    GLES20.glUniform1f(program.uniform("uDensityMultiplier"), eep.densityMultiplier)
    GLES20.glUniform1f(program.uniform("uCloudShadow"), eep.cloudShadow)
    GLES20.glUniform1f(program.uniform("uSunMoonGlow"), eep.sunMoonGlow)

    GLES20.glUniform3fv(program.uniform("uCloudColor"), 1, eep.cloudColor, 0)
    GLES20.glUniform3fv(program.uniform("uCloudPosDensity1"), 1, eep.cloudPosDensity1, 0)
    GLES20.glUniform3fv(program.uniform("uCloudPosDensity2"), 1, eep.cloudPosDensity2, 0)
    GLES20.glUniform1f(program.uniform("uCloudScale"), eep.cloudScale)
    GLES20.glUniform1f(program.uniform("uCloudVariance"), eep.cloudVariance)
    GLES20.glUniform1f(program.uniform("uBlendFactor"), eep.cloudBlendFactor)
    GLES20.glUniform1f(program.uniform("uCloudNoiseFlipY"), if (eep.cloudNoiseFlipY) 1f else 0f)
    GLES20.glUniform1f(
        program.uniform("uCloudNoiseNextFlipY"),
        if (eep.cloudNoiseNextGlId != 0) {
            if (eep.cloudNoiseNextFlipY) 1f else 0f
        } else if (eep.cloudNoiseFlipY) {
            1f
        } else {
            0f
        },
    )

    bindSkyTextureSlot(program, "uCloudNoise", GlesEepSkyState.CLOUDS_UNIT_NOISE, eep.cloudNoiseGlId)
    bindSkyTextureSlot(
        program,
        "uCloudNoiseNext",
        GlesEepSkyState.CLOUDS_UNIT_NOISE_NEXT,
        if (eep.cloudNoiseNextGlId != 0) eep.cloudNoiseNextGlId else eep.cloudNoiseGlId,
    )

    val linearOutLoc = program.uniform("uLinearOutput")
    if (linearOutLoc >= 0) {
        GLES20.glUniform1f(linearOutLoc, GlesEepSkyState.resolveLinearOutputFlag(isEs3, directToneMap))
    }
    val cloudQualityLoc = program.uniform("uCloudQuality")
    if (cloudQualityLoc >= 0) {
        GLES20.glUniform1f(cloudQualityLoc, cloudShadingTier.shaderParamValue)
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
    unbindSkyTextureUnits(GlesEepSkyState.CLOUDS_MAX_TEXTURE_UNITS)
    GLES20.glDisable(GLES20.GL_BLEND)
    GLES20.glDepthFunc(GLES20.GL_LESS)
    GLES20.glDepthMask(true)
}

private fun bindSkyTextureSlot(
    program: GlesProgram,
    uniformName: String,
    unit: Int,
    glTexId: Int,
) {
    val loc = program.uniform(uniformName)
    if (loc < 0) return
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTexId)
    GLES20.glUniform1i(loc, unit)
}

private fun unbindSkyTextureUnits(count: Int) {
    for (unit in (count - 1) downTo 0) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }
}

internal fun GlesEnvironmentPasses.updateWaterRipplesImpl(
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

internal fun GlesEnvironmentPasses.drawWaterImpl(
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
    underwaterCameraZ: Float = cameraPos[2],
    waterPrimEffectsEnabled: Boolean = true,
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
    val uNormalMapLoc = program.uniform("uNormalMap")
    val uUseNormalMapLoc = program.uniform("uUseNormalMap")
    val uNormalMapFlipYLoc = program.uniform("uNormalMapFlipY")
    val uDynamicWavesLoc = program.uniform("uDynamicWaves")
    val uWaveletNormalScaleLoc = program.uniform("uWaveletNormalScale")
    val uTurbulenceLoc = program.uniform("uTurbulence")
    val uPlanarReflParamsLoc = if (isEs3) program.uniform("uPlanarReflectionParams") else -1
    val uWaterRoughnessLoc = if (isEs3) -1 else program.uniform("uWaterRoughness")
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
        cameraZ = underwaterCameraZ,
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

    val useRefractColor = isEs3 && refractColorTexId != 0
    val useRefractDepth = useRefractColor && refractDepthTexId != 0
    val usePlanarRefl = isEs3 && planarReflectionTexId != 0
    val regionPlanarMaxLod = if (usePlanarRefl) planarReflectionMaxLod.coerceAtLeast(0f) else 0f
    waterPassUniformSink.configure(
        isEs3 = isEs3,
        uNormalMapLoc = uNormalMapLoc,
        uUseNormalMapLoc = uUseNormalMapLoc,
        uNormalMapFlipYLoc = uNormalMapFlipYLoc,
        uTimeLoc = uTimeLoc,
        uDynamicWavesLoc = uDynamicWavesLoc,
        uWaveletNormalScaleLoc = uWaveletNormalScaleLoc,
        uTurbulenceLoc = uTurbulenceLoc,
        uPlanarReflParamsLoc = uPlanarReflParamsLoc,
        uWaterRoughnessLoc = uWaterRoughnessLoc,
    )
    waterPassStateTracker.bindRegion(
        regionNormalGlId = waterNormalGlId,
        regionNormalFlipY = waterNormalFlipY,
        fallbackWhiteGlId = textures.whiteTextureId,
        timeSeconds = timeSeconds,
        regionNormalScale = waterNormalScale,
        regionRoughness = waterRoughness,
        regionPlanarMaxLod = regionPlanarMaxLod,
        sink = waterPassUniformSink,
    )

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
        uploadGlesSunShadowUniforms(
            program = program,
            textureUnit = 6,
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
        config = waterMeshController.activeConfig,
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
                cameraZ = underwaterCameraZ,
                fogKS = lighting.fogKS,
                effectsEnabled = waterPrimEffectsEnabled,
            )
            val primNormalTex = prim.normalMapId?.let { textures.get(it, allowCompactRgb565 = false) }
            waterPassStateTracker.applyPrim(
                prim = prim,
                primNormalGlId = primNormalTex?.glId ?: 0,
                primNormalFlipY = primNormalTex?.isTopDown == true,
                fallbackWhiteGlId = textures.whiteTextureId,
                timeSeconds = timeSeconds,
                sink = waterPassUniformSink,
            )
            GLES20.glUniformMatrix4fv(uModelLoc, 1, false, waterModelMatrix, 0)
            GLES20.glUniform1f(uWaterHeightLoc, prim.waterLevel)
            GLES20.glUniform3fv(uFogColorLoc, 1, prim.fogColor, 0)
            GLES20.glUniform1f(uFogDensityLoc, primUnderwater.fogDensity)
            GLES20.glUniform2fv(uFresnelLoc, 1, prim.fresnelParams, 0)
            GLES20.glUniform4fv(uWaveDirsLoc, 1, prim.waveDirs, 0)
            uploadUnderwater(primUnderwater)
            uploadDisplacers(prim.displacerCuts)
            if (isEs3) {
                val primPlan = GlesWaterPrimRenderer.resolveRefractionPlan(prim, underwaterCameraZ)
                if (uWaterPassFlagsLoc >= 0) {
                    GLES20.glUniform4f(
                        uWaterPassFlagsLoc,
                        if (useRefractColor) 1f else 0f,
                        if (useRefractDepth) 1f else 0f,
                        0f,
                        GlesWaterUniformPolicy.resolvePrimCaustics(prim, waterPrimEffectsEnabled),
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
            waterPassStateTracker.restoreRegion(
                timeSeconds = timeSeconds,
                regionNormalScale = waterNormalScale,
                regionRoughness = waterRoughness,
                regionPlanarMaxLod = regionPlanarMaxLod,
                sink = waterPassUniformSink,
            )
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

internal fun GlesEnvironmentPasses.updateWaterTerrainHeightTexture(h: Heightmap) {
    val ver = h.version
    if (ver == waterTerrainHeightVersion || h.patchCount <= 0) return
    val heights = h.snapshotHeights()
    val dim = GlesEnvironmentPasses.WATER_TERRAIN_HEIGHT_DIM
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

internal fun GlesEnvironmentPasses.releaseWaterTerrainHeightTexture() {
    if (waterTerrainHeightTex != 0) {
        terrainArrayGlOps.deleteTexture(waterTerrainHeightTex)
        waterTerrainHeightTex = 0
    }
    waterTerrainHeightVersion = -1
    waterTerrainHeightMinZ = 0f
    waterTerrainHeightSpanZ = 1f
    waterTerrainHeightBuf = null
}

internal fun GlesEnvironmentPasses.buildSkyDome() {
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

internal fun GlesEnvironmentPasses.buildWaterPlane() {
    waterMeshController.initialize()
}

private fun GlesEnvironmentPasses.buildIcosphere(subdivisions: Int): Pair<FloatArray, IntArray> {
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
