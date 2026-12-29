package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.Vec3
import com.google.android.filament.LightManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

const val STUDIO_POINT_LIGHT_RADIUS_METERS: Float = 4.0f
const val STUDIO_POINT_LIGHT_FALLOFF_METERS: Float = 20.0f
const val DEFAULT_STUDIO_SHADOW_MAP_SIZE: Int = 1024
const val HIGH_END_STUDIO_SHADOW_MAP_SIZE: Int = 2048
const val DEFAULT_STUDIO_SHADOW_FAR_METERS: Float = 16.0f
const val DRESSING_ROOM_SHADOW_FAR_METERS: Float = 12.0f
const val BUILD_STUDIO_SHADOW_FAR_METERS: Float = 24.0f
const val STUDIO_IRRADIANCE_SH_FACE_SIZE: Int = 16
const val DRESSING_ROOM_FLOOR_EPSILON_METERS: Float = 0.002f
const val BUILD_STUDIO_SHADOW_FLOOR_Z: Float = -0.001f

/**
 * Per-face shadow flags for offline studio renderables.
 */
internal data class StudioFaceShadowFlags(
    val castShadows: Boolean,
    val receiveShadows: Boolean,
)

/**
 * Resolves renderable shadow casting and receiving flags from the resolved Filament face shader.
 *
 * Opaque and alpha-masked lit faces both cast and receive directional shadows; translucent
 * blended and refractive lit faces receive shadows without casting opaque-looking shadow silhouettes;
 * unlit and hidden faces neither cast nor receive shadows.
 */
internal fun resolveStudioFaceShadowFlags(
    shader: WorldRenderOptimization.FilamentFaceShader,
): StudioFaceShadowFlags = when (shader) {
    WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
    WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
    -> StudioFaceShadowFlags(castShadows = true, receiveShadows = true)

    WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
    -> StudioFaceShadowFlags(castShadows = false, receiveShadows = true)

    WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
    WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
    WorldRenderOptimization.FilamentFaceShader.HIDDEN,
    -> StudioFaceShadowFlags(castShadows = false, receiveShadows = false)
}

/**
 * Builds compact single-cascade [LightManager.ShadowOptions] tuned for the offline studio
 * directional key light volume.
 */
internal fun buildStudioKeyShadowOptions(
    mapSize: Int = DEFAULT_STUDIO_SHADOW_MAP_SIZE,
    shadowFarMeters: Float = DEFAULT_STUDIO_SHADOW_FAR_METERS,
): LightManager.ShadowOptions {
    val resolvedMapSize = if (mapSize <= 0) {
        DEFAULT_STUDIO_SHADOW_MAP_SIZE
    } else {
        mapSize.coerceIn(512, HIGH_END_STUDIO_SHADOW_MAP_SIZE)
    }
    val resolvedShadowFar = if (shadowFarMeters.isFinite() && shadowFarMeters > 0f) {
        shadowFarMeters.coerceIn(4f, 64f)
    } else {
        DEFAULT_STUDIO_SHADOW_FAR_METERS
    }
    return LightManager.ShadowOptions().apply {
        this.mapSize = resolvedMapSize
        this.shadowCascades = 1
        this.stable = true
        this.shadowFar = resolvedShadowFar
        this.constantBias = 0.001f
        this.normalBias = 1.0f
        this.shadowBulbRadius = 0.02f
        this.screenSpaceContactShadows = false
    }
}

/**
 * Resolves the world Z plane for the Offline Dressing Room shadow-catcher floor directly beneath
 * an avatar centered at the origin with height [avatarHeightMeters].
 */
internal fun resolveDressingRoomShadowFloorZ(avatarHeightMeters: Float): Float {
    val clampedH = if (avatarHeightMeters.isFinite() && avatarHeightMeters > 0.2f) {
        avatarHeightMeters.coerceIn(0.6f, 4.0f)
    } else {
        1.8f
    }
    return -0.5f * clampedH - DRESSING_ROOM_FLOOR_EPSILON_METERS
}

/**
 * Conversion factor from Filament's default Sunny-16 camera exposure (`1 / 38400`) to Linkpoint's
 * unit-exposure camera baseline (`1.0`). Dividing Sunny-16 lux intensities by this constant
 * preserves exact `intensity * getExposure()` scene radiance under unit exposure.
 */
const val STUDIO_SUNNY16_EXPOSURE_SCALE: Float = 38_400f

/**
 * Indirect IBL intensity in Linkpoint unit-exposure units (equivalent to legacy `28_000f` lux
 * under Filament's default Sunny-16 camera exposure).
 */
const val STUDIO_INDIRECT_LIGHT_INTENSITY: Float = 28_000f / STUDIO_SUNNY16_EXPOSURE_SCALE

/**
 * Reference key/fill/rim intensity used to normalize studio softbox reflection lobes in
 * [generateStudioReflectionsCubemap] (equivalent to legacy `100_000f` lux under Sunny-16).
 */
const val STUDIO_REFLECTION_LOBE_REFERENCE_INTENSITY: Float = 100_000f / STUDIO_SUNNY16_EXPOSURE_SCALE
const val STUDIO_REFLECTIONS_CUBEMAP_SIZE: Int = 32

/**
 * Pure-Kotlin placement and luminous power specification for a studio point light (fill or rim).
 * Filament allows only one directional light per Scene, so fill and rim lights are placed as
 * point lights opposite their preset ray directions at [STUDIO_POINT_LIGHT_RADIUS_METERS] with
 * luminous power scaled by `4 * pi * r^2` to preserve the preset's target unit-exposure
 * illuminance at the avatar center.
 */
data class StudioPointLightSpec(
    val position: Vec3,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val intensityLumens: Float,
    val falloffMeters: Float,
)

data class StudioLightRig(
    val fillLight: StudioPointLightSpec,
    val rimLight: StudioPointLightSpec,
)

internal fun normalizeStudioLightVec(x: Float, y: Float, z: Float): FloatArray {
    val len = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
    return floatArrayOf(x / len, y / len, z / len)
}

fun resolveStudioPointLightRig(
    preset: DressingRoomLightingPreset,
    centerZ: Float = DressingRoomCameraState.DEFAULT_TARGET_Z,
    rigRadiusMeters: Float = STUDIO_POINT_LIGHT_RADIUS_METERS,
    falloffMeters: Float = STUDIO_POINT_LIGHT_FALLOFF_METERS,
    centerX: Float = 0f,
    centerY: Float = 0f,
): StudioLightRig {
    require(rigRadiusMeters.isFinite() && rigRadiusMeters > 0f) {
        "rigRadiusMeters must be finite and > 0, got $rigRadiusMeters"
    }
    require(falloffMeters.isFinite() && falloffMeters > rigRadiusMeters) {
        "falloffMeters ($falloffMeters) must be finite and > rigRadiusMeters ($rigRadiusMeters)"
    }
    val safeCenterX = if (centerX.isFinite()) centerX else 0f
    val safeCenterY = if (centerY.isFinite()) centerY else 0f
    val safeCenterZ = if (centerZ.isFinite()) centerZ else DressingRoomCameraState.DEFAULT_TARGET_Z
    val luminousPowerScale = (4.0 * PI * rigRadiusMeters.toDouble() * rigRadiusMeters.toDouble()).toFloat()

    fun buildSpec(direction: FloatArray, color: FloatArray, targetLux: Float): StudioPointLightSpec {
        val dir = normalizeStudioLightVec(direction[0], direction[1], direction[2])
        return StudioPointLightSpec(
            position = Vec3(
                x = safeCenterX - dir[0] * rigRadiusMeters,
                y = safeCenterY - dir[1] * rigRadiusMeters,
                z = safeCenterZ - dir[2] * rigRadiusMeters,
            ),
            colorR = color[0],
            colorG = color[1],
            colorB = color[2],
            intensityLumens = targetLux * luminousPowerScale,
            falloffMeters = falloffMeters,
        )
    }

    return StudioLightRig(
        fillLight = buildSpec(preset.fillDirection, preset.fillColor, preset.fillIntensity),
        rimLight = buildSpec(preset.rimDirection, preset.rimColor, preset.rimIntensity),
    )
}

private class StudioEnvironmentModel(
    val preset: DressingRoomLightingPreset,
    val keyToward: FloatArray,
    val fillToward: FloatArray,
    val rimToward: FloatArray,
    val keyWeight: Float,
    val fillWeight: Float,
    val rimWeight: Float,
    val floorR: Float,
    val floorG: Float,
    val floorB: Float,
    val ceilR: Float,
    val ceilG: Float,
    val ceilB: Float,
)

private fun buildStudioEnvironmentModel(preset: DressingRoomLightingPreset): StudioEnvironmentModel {
    val ambientR = preset.ambientSh[0].coerceAtLeast(0.02f)
    val ambientG = preset.ambientSh[1].coerceAtLeast(0.02f)
    val ambientB = preset.ambientSh[2].coerceAtLeast(0.02f)
    return StudioEnvironmentModel(
        preset = preset,
        keyToward = normalizeStudioLightVec(-preset.keyDirection[0], -preset.keyDirection[1], -preset.keyDirection[2]),
        fillToward = normalizeStudioLightVec(-preset.fillDirection[0], -preset.fillDirection[1], -preset.fillDirection[2]),
        rimToward = normalizeStudioLightVec(-preset.rimDirection[0], -preset.rimDirection[1], -preset.rimDirection[2]),
        keyWeight = (preset.keyIntensity / STUDIO_REFLECTION_LOBE_REFERENCE_INTENSITY).coerceAtLeast(0.1f),
        fillWeight = (preset.fillIntensity / STUDIO_REFLECTION_LOBE_REFERENCE_INTENSITY).coerceAtLeast(0.05f),
        rimWeight = (preset.rimIntensity / STUDIO_REFLECTION_LOBE_REFERENCE_INTENSITY).coerceAtLeast(0.05f),
        floorR = (preset.backdropRgba[0] * 0.65f + ambientR * 0.35f).coerceAtLeast(0.02f),
        floorG = (preset.backdropRgba[1] * 0.65f + ambientG * 0.35f).coerceAtLeast(0.02f),
        floorB = (preset.backdropRgba[2] * 0.65f + ambientB * 0.35f).coerceAtLeast(0.02f),
        ceilR = ambientR * 1.15f + 0.08f,
        ceilG = ambientG * 1.15f + 0.08f,
        ceilB = ambientB * 1.15f + 0.08f,
    )
}

private fun sampleStudioEnvironmentFacePixels(
    model: StudioEnvironmentModel,
    faceSize: Int,
    roughness: Float,
): Array<FloatArray> {
    val invSize = 1.0 / faceSize
    // Broaden studio softbox specular lobes monotonically from mirror-sharp (mip 0)
    // to soft diffuse-like studio ambiance (coarsest mip).
    val keyExponent = 42f * (1f - roughness).pow(2.2f) + 1.5f
    val fillExponent = 18f * (1f - roughness).pow(2.0f) + 1.2f
    val rimExponent = 30f * (1f - roughness).pow(2.1f) + 1.4f
    val lobeGain = 1.0f - 0.62f * roughness
    val gradientContrast = 1.0f - 0.55f * roughness
    val preset = model.preset
    val dir = DoubleArray(3)

    return Array(DynamicCubemap.FACE_COUNT) { face ->
        val facePixels = FloatArray(faceSize * faceSize * 3)
        var outIdx = 0
        for (y in 0 until faceSize) {
            val v = (y + 0.5) * invSize
            for (x in 0 until faceSize) {
                val u = (x + 0.5) * invSize
                DynamicCubemap.faceDirectionInto(face, u, v, dir)
                val dx = dir[0].toFloat()
                val dy = dir[1].toFloat()
                val dz = dir[2].toFloat()

                // Z-up studio cyclorama gradient (soft ceiling bounce above, studio floor below).
                val upBlend = (0.5f + 0.5f * dz * gradientContrast).coerceIn(0f, 1f)
                var r = model.floorR + (model.ceilR - model.floorR) * upBlend
                var g = model.floorG + (model.ceilG - model.floorG) * upBlend
                var b = model.floorB + (model.ceilB - model.floorB) * upBlend

                val keyDot = (dx * model.keyToward[0] + dy * model.keyToward[1] + dz * model.keyToward[2]).coerceAtLeast(0f)
                if (keyDot > 0f) {
                    val keyLobe = keyDot.pow(keyExponent) * model.keyWeight * 2.6f * lobeGain
                    r += preset.keyColor[0] * keyLobe
                    g += preset.keyColor[1] * keyLobe
                    b += preset.keyColor[2] * keyLobe
                }

                val fillDot = (dx * model.fillToward[0] + dy * model.fillToward[1] + dz * model.fillToward[2]).coerceAtLeast(0f)
                if (fillDot > 0f) {
                    val fillLobe = fillDot.pow(fillExponent) * model.fillWeight * 1.4f * lobeGain
                    r += preset.fillColor[0] * fillLobe
                    g += preset.fillColor[1] * fillLobe
                    b += preset.fillColor[2] * fillLobe
                }

                val rimDot = (dx * model.rimToward[0] + dy * model.rimToward[1] + dz * model.rimToward[2]).coerceAtLeast(0f)
                if (rimDot > 0f) {
                    val rimLobe = rimDot.pow(rimExponent) * model.rimWeight * 2.1f * lobeGain
                    r += preset.rimColor[0] * rimLobe
                    g += preset.rimColor[1] * rimLobe
                    b += preset.rimColor[2] * rimLobe
                }

                facePixels[outIdx] = r.coerceAtLeast(0.01f)
                facePixels[outIdx + 1] = g.coerceAtLeast(0.01f)
                facePixels[outIdx + 2] = b.coerceAtLeast(0.01f)
                outIdx += 3
            }
        }
        facePixels
    }
}

/**
 * Computes Filament's pre-scaled 3-band directional diffuse irradiance SH (`FloatArray(27)`)
 * in pure Kotlin for [preset], using the same Z-up studio cyclorama gradient and key, fill, and
 * rim softbox lobe model as [generateStudioReflectionsCubemap] projected through
 * [DynamicSH.projectCubemapMip].
 */
fun computeStudioIrradianceSh(
    preset: DressingRoomLightingPreset,
    faceSize: Int = STUDIO_IRRADIANCE_SH_FACE_SIZE,
): FloatArray {
    val safeSize = faceSize.coerceAtLeast(4)
    val model = buildStudioEnvironmentModel(preset)
    val faces = sampleStudioEnvironmentFacePixels(
        model = model,
        faceSize = safeSize,
        roughness = 0.45f,
    )
    return DynamicSH.projectCubemapMip(
        faceSize = safeSize,
        facesLinear = faces,
        stride = 3,
    ) ?: FloatArray(DynamicSH.SH_COEFFS).also { fallback ->
        fallback[0] = preset.ambientSh[0].coerceAtLeast(0.02f)
        fallback[1] = preset.ambientSh[1].coerceAtLeast(0.02f)
        fallback[2] = preset.ambientSh[2].coerceAtLeast(0.02f)
    }
}

/**
 * Generates a compact, roughness-prefiltered studio environment cubemap for [preset] using
 * [DynamicCubemap]'s OpenGL cubemap face convention and R11F_G11F_B10F packing container.
 *
 * Mip level 0 encodes sharp studio softbox reflections aligned with `-keyDirection`,
 * `-fillDirection`, and `-rimDirection` over a Z-up cyclorama gradient derived from
 * `preset.ambientSh` and `preset.backdropRgba`; higher mip levels progressively broaden the
 * softbox lobes so metallic and glossy PBR surfaces receive smooth specular IBL across all
 * roughness values.
 */
fun generateStudioReflectionsCubemap(
    preset: DressingRoomLightingPreset,
    size: Int = STUDIO_REFLECTIONS_CUBEMAP_SIZE,
): DynamicCubemap.Cubemap {
    val levels = DynamicCubemap.levelsFor(size)
    val model = buildStudioEnvironmentModel(preset)
    val data = Array(levels) { level ->
        val levelSize = size shr level
        val roughness = if (levels > 1) level.toFloat() / (levels - 1).toFloat() else 0f
        sampleStudioEnvironmentFacePixels(
            model = model,
            faceSize = levelSize,
            roughness = roughness,
        )
    }

    return DynamicCubemap.Cubemap(size = size, levels = levels, data = data)
}

/**
 * Packs all 6 faces at [level] of [cubemap] contiguously (`+X -X +Y -Y +Z -Z`) as `RGBA8` bytes
 * for constrained GPUs that do not support `R11F_G11F_B10F` cubemap textures.
 */
fun packStudioCubemapLevelRgba8(
    cubemap: DynamicCubemap.Cubemap,
    level: Int,
): ByteBuffer {
    val s = cubemap.levelSize(level)
    val bytes = DynamicCubemap.FACE_COUNT * s * s * 4
    val buf = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
    for (face in 0 until DynamicCubemap.FACE_COUNT) {
        for (y in 0 until s) {
            for (x in 0 until s) {
                val rgb = cubemap.unpackTexel(level, face, x, y)
                val r = (rgb[0].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
                val g = (rgb[1].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
                val b = (rgb[2].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
                val _ = buf.put(r)
                val _ = buf.put(g)
                val _ = buf.put(b)
                val _ = buf.put(0xFF.toByte())
            }
        }
    }
    val _ = buf.flip()
    return buf
}
