package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.DEFERRED_LIGHT_FALLOFF
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LIGHT_MAX_FALLOFF
import app.linkpoint.core.scene.LIGHT_MIN_FALLOFF
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/** Material texture slot tracked on [GlesDrawItem] for incremental GPU texture rebinding. */
enum class GlesTextureSlot {
    DIFFUSE,
    NORMAL,
    METALLIC_ROUGHNESS,
    OCCLUSION,
    EMISSIVE,
    SPECULAR,
    TRANSMISSION_THICKNESS,
    CLEARCOAT,
    CLEARCOAT_NORMAL,
    SHEEN,
    ANISOTROPY,
}

/**
 * Policy describing how a newly uploaded diffuse texture's alpha channel affects a [GlesDrawItem]
 * during incremental in-place rebinding.
 */
enum class GlesDiffuseAlphaPolicy {
    /** Texture alpha does not alter bucket membership or `alphaCutoff`. */
    FIXED,

    /** Prim/attachment face whose opaque/transparent bucket follows diffuse texture alpha. */
    BLEND_ON_ALPHA,

    /** Classic avatar body face whose `alphaCutoff` switches to `0.5f` when diffuse has alpha. */
    AVATAR_MASK_ON_ALPHA,

    /** Debug highlight-transparent face that must rebuild if diffuse texture introduces alpha. */
    REBUILD_ON_ALPHA,
}

/**
 * Pure-Kotlin snapshot of a resident GLES texture's binding metadata used to update [GlesDrawItem]
 * handles in place without requiring an active EGL/GL context.
 */
data class GlesResolvedTextureBinding(
    val glId: Int,
    val isTopDown: Boolean = false,
    val hasAlpha: Boolean = false,
    val isFullyTransparent: Boolean = false,
    val isSrgb: Boolean = false,
)

/** Summary of an incremental texture-binding pass over a draw-item list. */
data class GlesTextureRebindResult(
    val updatedCount: Int = 0,
    val requiresFullRebuild: Boolean = false,
    val bucketChanged: Boolean = false,
    val opaqueSortKeyChanged: Boolean = false,
)

/** One dynamic point/spot light packed for OpenGL ES shader uniforms. */
data class GlesLightUniform(
    val x: Float,
    val y: Float,
    val z: Float,
    val radius: Float,
    val r: Float,
    val g: Float,
    val b: Float,
    val intensity: Float,
    val falloff: Float = LightParams.DEFAULT.falloff,
)

/**
 * Resolve the effective maximum point-light count for the active GLES context:
 * scales up to [GlesShaderCatalog.MAX_POINT_LIGHTS_ES3] (24) on `STANDARD`/`HIGH_END` ES 3.0 UBO
 * contexts and clamps to [GlesShaderCatalog.MAX_POINT_LIGHTS_ES3_CONSTRAINED] /
 * [GlesShaderCatalog.MAX_POINT_LIGHTS_ES2] (8) on [DeviceTier.CONSTRAINED] or ES 2.0 contexts.
 */
internal fun resolveGlesMaxPointLights(
    maxGlesLocalLights: Int,
    isEs3: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Int = maxGlesLocalLights.coerceIn(
    0,
    GlesShaderCatalog.maxPointLights(
        isEs3 = isEs3,
        profile = GlesShaderProfile.forDeviceTier(deviceTier),
    ),
)

internal fun resolveGlesMaxPointLights(
    effectsBudget: ResolvedEffectsBudget,
    isEs3: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Int = resolveGlesMaxPointLights(
    maxGlesLocalLights = effectsBudget.maxGlesLocalLights,
    isEs3 = isEs3,
    deviceTier = deviceTier,
)

/**
 * Pack up to [maxLights] point lights into the GLES uniform scratch buffers:
 * - [posRangeOut]: `(x, y, z, radius)`
 * - [colorFalloffOut]: `(r * intensity, g * intensity, b * intensity, falloff * DEFERRED_LIGHT_FALLOFF)`
 *
 * Premultiplying RGB by intensity on the CPU frees the `.a` lane for Second Life falloff
 * without adding extra uniform arrays on ES 2.0.
 */
internal fun packGlesPointLightUniforms(
    lights: List<GlesLightUniform>,
    posRangeOut: FloatArray,
    colorFalloffOut: FloatArray,
    maxLights: Int = GlesShaderCatalog.MAX_POINT_LIGHTS_ES3,
): Int {
    val count = minOf(lights.size, maxLights, posRangeOut.size / 4, colorFalloffOut.size / 4).coerceAtLeast(0)
    for (i in 0 until count) {
        val l = lights[i]
        val base = i * 4
        posRangeOut[base] = l.x
        posRangeOut[base + 1] = l.y
        posRangeOut[base + 2] = l.z
        posRangeOut[base + 3] = l.radius
        val intensity = l.intensity.coerceAtLeast(0f)
        colorFalloffOut[base] = l.r * intensity
        colorFalloffOut[base + 1] = l.g * intensity
        colorFalloffOut[base + 2] = l.b * intensity
        colorFalloffOut[base + 3] =
            l.falloff.coerceIn(LIGHT_MIN_FALLOFF, LIGHT_MAX_FALLOFF) * DEFERRED_LIGHT_FALLOFF
    }
    return count
}

/**
 * One surface face scheduled for rendering in the OpenGL ES opaque or alpha pass.
 *
 * Generic over [T] (the GPU mesh buffer handle) so [GlesDrawListPlanner] stays 100% pure-Kotlin
 * and unit-testable on the JVM without requiring a live EGL/GL context.
 */
data class GlesDrawItem<T>(
    val localId: Long,
    val mesh: T,
    val modelMatrix: FloatArray,
    val textureGlId: Int,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val colorA: Float,
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val cosRot: Float = 1f,
    val sinRot: Float = 0f,
    /**
     * Second Life `FaceAppearance.texGen` mode (`TEX_GEN_DEFAULT` or `TEX_GEN_PLANAR`).
     * Retained for draw-item metadata; [app.linkpoint.core.scene.PlanarUvProjector] bakes
     * planar UVs at geometry build time rather than in shaders.
     */
    val texGen: Int = FaceAppearance.TEX_GEN_DEFAULT,
    val shininess: Int = 0,
    val bumpiness: Int = 0,
    val alphaCutoff: Float = 0f,
    val glow: Float = 0f,
    val fullbright: Boolean = false,
    val isTransparent: Boolean = false,
    val isRigged: Boolean = false,
    val boneMatrices: FloatArray? = null,
    val boneCount: Int = 0,
    var distSq: Float = 0f,
    /** Groups rigged faces sharing the same avatar/animesh skeleton so BoneUniforms UBO uploads once. */
    val skeletonGroupKey: Long = 0L,
    /** True when this face uses the ES 3.0 PBR linear path (explicit glTF 2.0 PBR or legacy dielectric PBR). */
    val isPbr: Boolean = false,
    val metallic: Float = 0f,
    val roughness: Float = 0.85f,
    val emissiveR: Float = 0f,
    val emissiveG: Float = 0f,
    val emissiveB: Float = 0f,
    val normalScale: Float = 1f,
    val occlusionStrength: Float = 0f,
    val ior: Float = GltfMaterial.DEFAULT_IOR,
    val specularFactor: Float = 1f,
    val specularColorR: Float = 1f,
    val specularColorG: Float = 1f,
    val specularColorB: Float = 1f,
    val clearcoatFactor: Float = 0f,
    val clearcoatRoughnessFactor: Float = 0f,
    val clearcoatNormalScale: Float = 1f,
    val sheenColorR: Float = 0f,
    val sheenColorG: Float = 0f,
    val sheenColorB: Float = 0f,
    val sheenRoughnessFactor: Float = 0f,
    val anisotropyStrength: Float = 0f,
    val anisotropyRotation: Float = 0f,
    val iridescenceFactor: Float = 0f,
    val iridescenceIor: Float = 1.3f,
    val iridescenceThickness: Float = 0f,
    /** True when this face is an eligible classic or non-PBR BoM avatar skin face for ES 3.0 subsurface shading. */
    val avatarSkinSubsurface: Boolean = false,
    /** True when this face is an eligible explicit glTF 2.0 PBR `KHR_materials_diffuse_transmission` face. */
    val pbrDiffuseTransmissionSubsurface: Boolean = false,
    val subsurfaceThickness: Float = 0f,
    val subsurfacePower: Float = 0f,
    val subsurfaceColorR: Float = 0f,
    val subsurfaceColorG: Float = 0f,
    val subsurfaceColorB: Float = 0f,
    /** glTF 2.0 `KHR_materials_transmission` factor in `[0, 1]`. */
    val transmissionFactor: Float = 0f,
    /** glTF 2.0 `KHR_materials_volume` thickness factor in `[0, +inf)`. */
    val thicknessFactor: Float = 0f,
    /** Linear RGB Beer-Lambert volume absorption coefficients from `ResolvedPbr.computeAbsorption()`. */
    val absorptionR: Float = 0f,
    val absorptionG: Float = 0f,
    val absorptionB: Float = 0f,
    val doubleSided: Boolean = false,
    val normalTexGlId: Int = 0,
    val mrTexGlId: Int = 0,
    val emissiveTexGlId: Int = 0,
    val occlusionTexGlId: Int = 0,
    val specularTexGlId: Int = 0,
    val transmissionThicknessTexGlId: Int = 0,
    val clearcoatTexGlId: Int = 0,
    val clearcoatNormalTexGlId: Int = 0,
    val sheenTexGlId: Int = 0,
    val anisotropyTexGlId: Int = 0,
    val hasNormalMap: Boolean = false,
    val hasMrMap: Boolean = false,
    val hasEmissiveMap: Boolean = false,
    val hasOcclusionMap: Boolean = false,
    val hasSpecularMap: Boolean = false,
    val hasTransmissionThicknessMap: Boolean = false,
    val hasClearcoatMap: Boolean = false,
    val hasClearcoatNormalMap: Boolean = false,
    val hasSheenMap: Boolean = false,
    val hasAnisotropyMap: Boolean = false,
    val textureFlipY: Boolean = false,
    val normalTexFlipY: Boolean = false,
    val mrTexFlipY: Boolean = false,
    val emissiveTexFlipY: Boolean = false,
    val occlusionTexFlipY: Boolean = false,
    val specularTexFlipY: Boolean = false,
    val transmissionThicknessTexFlipY: Boolean = false,
    val clearcoatTexFlipY: Boolean = false,
    val clearcoatNormalTexFlipY: Boolean = false,
    val sheenTexFlipY: Boolean = false,
    val anisotropyTexFlipY: Boolean = false,
    val textureIsSrgb: Boolean = false,
    val emissiveTexIsSrgb: Boolean = false,
    val specularTexIsSrgb: Boolean = false,
    val sheenTexIsSrgb: Boolean = false,
    /** Shader channel bitmask for `uSpecularMapParams.w` (`0f` none, `1f` alpha, `2f` RGB, `3f` RGBA). */
    val specularChannelMask: Float = if (hasSpecularMap) SpecularChannelMode.MASK_RGBA else SpecularChannelMode.MASK_NONE,
    /** Expected shader channel bitmask when a pending [specularTextureId] binds in place. */
    val pendingSpecularChannelMask: Float = specularChannelMask,
    /** Shader channel bitmask for `uTransmissionMapParams.z` (`0f` none, `1f` R transmission, `2f` G thickness, `3f` RG both). */
    val transmissionThicknessChannelMask: Float = TransmissionThicknessChannelMask.NONE,
    /** Expected shader channel bitmask when a pending [transmissionThicknessTextureId] binds in place. */
    val pendingTransmissionThicknessChannelMask: Float = transmissionThicknessChannelMask,
    /** Shader channel bitmask for `uClearcoatChannelMask` (`0f` none, `1f` R clearcoat, `2f` G roughness, `3f` RG both). */
    val clearcoatChannelMask: Float = ClearcoatChannelMask.NONE,
    /** Expected shader channel bitmask when a pending [clearcoatTextureId] binds in place. */
    val pendingClearcoatChannelMask: Float = clearcoatChannelMask,
    /** Shader channel bitmask for `uSheenChannelMask` (`0f` none, `1f` RGB sheenColor, `2f` A roughness, `3f` RGBA both). */
    val sheenChannelMask: Float = SheenChannelMask.NONE,
    /** Expected shader channel bitmask when a pending [sheenTextureId] binds in place. */
    val pendingSheenChannelMask: Float = sheenChannelMask,
    /** Shader channel bitmask for `uExtChannelParams.w` (`0f` none, `1f` A factor, `2f` RGB color, `3f` RGBA both). */
    val diffuseTransmissionChannelMask: Float = DiffuseTransmissionChannelMask.NONE,
    /** Expected diffuse-transmission channel bitmask when a pending [sheenTextureId] binds in place. */
    val pendingDiffuseTransmissionChannelMask: Float = diffuseTransmissionChannelMask,
    val baseKhr: TextureTransform? = null,
    val normalKhr: TextureTransform? = null,
    val mrKhr: TextureTransform? = null,
    val emissiveKhr: TextureTransform? = null,
    val occlusionKhr: TextureTransform? = null,
    val specularKhr: TextureTransform? = null,
    val transmissionKhr: TextureTransform? = null,
    val thicknessKhr: TextureTransform? = null,
    val clearcoatKhr: TextureTransform? = null,
    val clearcoatNormalKhr: TextureTransform? = null,
    val sheenKhr: TextureTransform? = null,
    val anisotropyKhr: TextureTransform? = null,
    /** True when this face evaluates legacy RenderMaterials specular channels on ES 3.0. */
    val legacySpecularMode: Boolean = false,
    /** True when this face samples a legacy RenderMaterials NormMap with Second Life teUv math. */
    val legacyNormalUv: Boolean = false,
    /** True when PRIM_ALPHA_MODE_EMISSIVE routes diffuse texture alpha into emissive output. */
    val emissiveMask: Boolean = false,
    val specColorR: Float = 1f,
    val specColorG: Float = 1f,
    val specColorB: Float = 1f,
    /** Normalized legacy SpecExp in [0f, 1f]. */
    val specExp: Float = 0f,
    /** Normalized legacy EnvIntensity in [0f, 1f]. */
    val envIntensity: Float = 0f,
    val textureAnim: TextureAnimParams? = null,
    val textureAnimStartNanos: Long = 0L,
    val faceIndex: Int = -1,
    val baseRotation: Float = 0f,
    /** World-space bounding sphere radius in meters (`POSITIVE_INFINITY` = bounds unknown). */
    val worldBoundingRadius: Float = Float.POSITIVE_INFINITY,
    /** True when this draw item renders an avatar loading/reveal Fresnel silhouette shell. */
    val isSilhouette: Boolean = false,
    /** World-space Z sweep height for feet-up reveal (`-1e6f` while loading). */
    val silhouetteRevealHeight: Float = -1_000_000f,
    /** True when Battery Saver, CONSERVE tier, or Simple Silhouette mode requires flat translucent fallback. */
    val silhouetteLightweight: Boolean = false,
    /** Subtle breathing pulse phase in radians while loading. */
    val silhouettePulsePhase: Float = 0f,
    /** Small outward normal push in meters during reveal sweep to prevent Z-fighting. */
    val silhouetteNormalOffset: Float = 0f,
    /** Asset UUID bound or pending for the diffuse/base-color texture slot, if any. */
    val diffuseTextureId: UUID? = null,
    /** Asset UUID bound or pending for the tangent-space normal map slot, if any. */
    val normalTextureId: UUID? = null,
    /** Asset UUID bound or pending for the metallic-roughness or legacy specular map slot, if any. */
    val mrTextureId: UUID? = null,
    /** Asset UUID bound or pending for the PBR emissive map slot, if any. */
    val emissiveTextureId: UUID? = null,
    /** Asset UUID bound or pending for the PBR ambient occlusion map slot, if any. */
    val occlusionTextureId: UUID? = null,
    /** Asset UUID bound or pending for the PBR glTF specular map slot, if any. */
    val specularTextureId: UUID? = null,
    /** Asset UUID bound or pending for the PBR glTF transmission/thickness map slot, if any. */
    val transmissionThicknessTextureId: UUID? = null,
    /** Asset UUID bound or pending for the PBR glTF clearcoat / clearcoatRoughness map slot, if any. */
    val clearcoatTextureId: UUID? = null,
    /** Asset UUID bound or pending for the PBR glTF clearcoat normal map slot, if any. */
    val clearcoatNormalTextureId: UUID? = null,
    /** Asset UUID bound or pending for the PBR glTF sheenColor / sheenRoughness map slot, if any. */
    val sheenTextureId: UUID? = null,
    /** Asset UUID bound or pending for the PBR glTF anisotropy map slot, if any. */
    val anisotropyTextureId: UUID? = null,
    /** How newly uploaded diffuse texture alpha affects bucket membership or alpha masking. */
    val diffuseAlphaPolicy: GlesDiffuseAlphaPolicy = GlesDiffuseAlphaPolicy.FIXED,
    /** True when an avatar body face is currently tinted with the skin placeholder color until its baked texture arrives. */
    val usesAvatarPlaceholderTint: Boolean = false,
    /** True when this face belongs to a Second Life planar mirror prim (`reflectionProbe.isMirror`). */
    val isMirror: Boolean = false,
    /** Local-space sort center X coordinate in meters (transformed by [modelMatrix] for depth sorting). */
    val localSortCenterX: Float = 0f,
    /** Local-space sort center Y coordinate in meters (transformed by [modelMatrix] for depth sorting). */
    val localSortCenterY: Float = 0f,
    /** Local-space sort center Z coordinate in meters (transformed by [modelMatrix] for depth sorting). */
    val localSortCenterZ: Float = 0f,
    /** Optional mutable 3-float local posed center shared with the owning rigged object. */
    val dynamicLocalSortCenter: FloatArray? = null,
    /** Whether this draw item is eligible to cast directional sun shadows (false for neighboring regions). */
    val castShadows: Boolean = true,
    /**
     * True when this individual draw item (such as a mouselook-hidden classic avatar head/eye face)
     * must be skipped by the main camera pass while remaining visible to planar mirror, water
     * reflection, and local reflection probe passes.
     */
    val reflectionOnly: Boolean = false,
    /**
     * 64-bit simulator region handle for multi-region scoping (`0L` = active root region;
     * non-zero simulator handle = neighboring region). Stored as a primitive `Long` to avoid
     * per-frame allocations on steady-state draw passes.
     */
    val regionHandle: Long = 0L,
) {
    /**
     * Last evaluated animated UV transform and precomputed `cos`/`sin` rotation for skipped
     * cadence frames. Stored outside the primary constructor so `data class` equality, `hashCode`,
     * and `copy()` semantics remain unchanged with zero per-item heap allocation.
     */
    @Transient
    internal var cachedAnimRepeatU: Float = Float.NaN

    @Transient
    internal var cachedAnimRepeatV: Float = Float.NaN

    @Transient
    internal var cachedAnimOffsetU: Float = Float.NaN

    @Transient
    internal var cachedAnimOffsetV: Float = Float.NaN

    @Transient
    internal var cachedAnimCosRot: Float = Float.NaN

    @Transient
    internal var cachedAnimSinRot: Float = Float.NaN
}

/**
 * Computes squared distance from camera `([camX], [camY], [camZ])` to the active sort center of
 * a draw item transformed by its column-major 4x4 [modelMatrix].
 *
 * Uses [dynamicLocalSortCenter] when provided (size >= 3) and finite, otherwise
 * `([localSortCenterX], [localSortCenterY], [localSortCenterZ])` when finite. Non-finite local
 * centers or zero local centers fall back directly to `modelMatrix[12..14]`, and matrices shorter
 * than 16 floats return `0f`.
 */
fun computeGlesDrawItemDistSq(
    modelMatrix: FloatArray,
    camX: Float,
    camY: Float,
    camZ: Float,
    localSortCenterX: Float = 0f,
    localSortCenterY: Float = 0f,
    localSortCenterZ: Float = 0f,
    dynamicLocalSortCenter: FloatArray? = null,
): Float {
    if (modelMatrix.size < 16) return 0f
    val lx: Float
    val ly: Float
    val lz: Float
    if (dynamicLocalSortCenter != null && dynamicLocalSortCenter.size >= 3) {
        val cx = dynamicLocalSortCenter[0]
        val cy = dynamicLocalSortCenter[1]
        val cz = dynamicLocalSortCenter[2]
        if (cx.isFinite() && cy.isFinite() && cz.isFinite()) {
            lx = cx
            ly = cy
            lz = cz
        } else {
            lx = 0f
            ly = 0f
            lz = 0f
        }
    } else if (localSortCenterX.isFinite() && localSortCenterY.isFinite() && localSortCenterZ.isFinite()) {
        lx = localSortCenterX
        ly = localSortCenterY
        lz = localSortCenterZ
    } else {
        lx = 0f
        ly = 0f
        lz = 0f
    }
    val wx: Float
    val wy: Float
    val wz: Float
    if (lx == 0f && ly == 0f && lz == 0f) {
        wx = modelMatrix[12]
        wy = modelMatrix[13]
        wz = modelMatrix[14]
    } else {
        val tx = modelMatrix[0] * lx + modelMatrix[4] * ly + modelMatrix[8] * lz + modelMatrix[12]
        val ty = modelMatrix[1] * lx + modelMatrix[5] * ly + modelMatrix[9] * lz + modelMatrix[13]
        val tz = modelMatrix[2] * lx + modelMatrix[6] * ly + modelMatrix[10] * lz + modelMatrix[14]
        if (tx.isFinite() && ty.isFinite() && tz.isFinite()) {
            wx = tx
            wy = ty
            wz = tz
        } else {
            wx = modelMatrix[12]
            wy = modelMatrix[13]
            wz = modelMatrix[14]
        }
    }
    val dx = wx - camX
    val dy = wy - camY
    val dz = wz - camZ
    return dx * dx + dy * dy + dz * dz
}

/** Overload computing squared camera distance from [item]'s active sort center and `modelMatrix`. */
fun computeGlesDrawItemDistSq(
    item: GlesDrawItem<*>,
    camX: Float,
    camY: Float,
    camZ: Float,
): Float = computeGlesDrawItemDistSq(
    modelMatrix = item.modelMatrix,
    camX = camX,
    camY = camY,
    camZ = camZ,
    localSortCenterX = item.localSortCenterX,
    localSortCenterY = item.localSortCenterY,
    localSortCenterZ = item.localSortCenterZ,
    dynamicLocalSortCenter = item.dynamicLocalSortCenter,
)

internal const val DRAW_UV_REPEAT_U = 0
internal const val DRAW_UV_REPEAT_V = 1
internal const val DRAW_UV_OFFSET_U = 2
internal const val DRAW_UV_OFFSET_V = 3
internal const val DRAW_UV_COS_ROT = 4
internal const val DRAW_UV_SIN_ROT = 5
internal const val DRAW_UV_SCRATCH_SIZE = 6

/** Returns [anim] only when it actively applies to [faceIndex], otherwise `null`. */
internal fun resolveFaceTextureAnim(
    anim: TextureAnimParams?,
    faceIndex: Int,
): TextureAnimParams? = anim?.takeIf { it.appliesToFace(faceIndex) }

/**
 * Evaluates draw-time UV uniforms `[repeatU, repeatV, offsetU, offsetV, cosRot, sinRot]` for
 * [item] at [elapsedSeconds] into [outUv] (length >= [DRAW_UV_SCRATCH_SIZE]) without allocating.
 *
 * When camera coordinates and a finite [maxDistanceMeters] are provided, animated faces beyond
 * `maxDistanceMeters + worldBoundingRadius` (measured via [computeGlesDrawItemDistSq]) fall back
 * to their static base UVs. Within range, when [stepDivisor] > 1, off-cadence frames reuse the
 * item's cached animated UV transform and `cos`/`sin` without re-running `evaluateUv` or trig.
 */
internal fun <T> evaluateDrawItemUv(
    item: GlesDrawItem<T>,
    elapsedSeconds: Float,
    outUv: FloatArray,
    nowNanos: Long = 0L,
    camX: Float = Float.NaN,
    camY: Float = Float.NaN,
    camZ: Float = Float.NaN,
    frameIndex: Long = 0L,
    stepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
    maxDistanceMeters: Float = Float.POSITIVE_INFINITY,
) {
    require(outUv.size >= DRAW_UV_SCRATCH_SIZE) {
        "outUv array must have length >= $DRAW_UV_SCRATCH_SIZE, got ${outUv.size}"
    }
    val anim = item.textureAnim
    if (anim != null) {
        if (maxDistanceMeters.isFinite() && camX.isFinite() && camY.isFinite() && camZ.isFinite()) {
            val distSq = computeGlesDrawItemDistSq(item, camX, camY, camZ)
            if (!SharedTextureAnimPolicy.isWithinDistanceSq(
                    distSq = distSq,
                    boundingRadius = item.worldBoundingRadius,
                    maxDistanceMeters = maxDistanceMeters,
                )
            ) {
                item.cachedAnimRepeatU = Float.NaN
                outUv[DRAW_UV_REPEAT_U] = item.repeatU
                outUv[DRAW_UV_REPEAT_V] = item.repeatV
                outUv[DRAW_UV_OFFSET_U] = item.offsetU
                outUv[DRAW_UV_OFFSET_V] = item.offsetV
                outUv[DRAW_UV_COS_ROT] = item.cosRot
                outUv[DRAW_UV_SIN_ROT] = item.sinRot
                return
            }
        }
        val hasCache = !item.cachedAnimRepeatU.isNaN()
        if (stepDivisor > 1 && hasCache && !SharedTextureAnimPolicy.shouldStepOnFrame(item.localId, frameIndex, stepDivisor)) {
            outUv[DRAW_UV_REPEAT_U] = item.cachedAnimRepeatU
            outUv[DRAW_UV_REPEAT_V] = item.cachedAnimRepeatV
            outUv[DRAW_UV_OFFSET_U] = item.cachedAnimOffsetU
            outUv[DRAW_UV_OFFSET_V] = item.cachedAnimOffsetV
            outUv[DRAW_UV_COS_ROT] = item.cachedAnimCosRot
            outUv[DRAW_UV_SIN_ROT] = item.cachedAnimSinRot
            return
        }
        val animTimeSeconds = TextureAnimParams.elapsedSecondsSince(
            startNanos = item.textureAnimStartNanos,
            nowNanos = nowNanos,
            fallbackElapsedSeconds = elapsedSeconds,
        )
        anim.evaluateUv(
            baseRepeatU = item.repeatU,
            baseRepeatV = item.repeatV,
            baseOffsetU = item.offsetU,
            baseOffsetV = item.offsetV,
            baseRotation = item.baseRotation,
            faceIndex = item.faceIndex,
            timeSeconds = animTimeSeconds,
            out = outUv,
        )
        val rot = outUv[TextureAnimParams.UV_ROTATION]
        val cosRot = cos(rot)
        val sinRot = sin(rot)
        outUv[DRAW_UV_COS_ROT] = cosRot
        outUv[DRAW_UV_SIN_ROT] = sinRot
        item.cachedAnimRepeatU = outUv[DRAW_UV_REPEAT_U]
        item.cachedAnimRepeatV = outUv[DRAW_UV_REPEAT_V]
        item.cachedAnimOffsetU = outUv[DRAW_UV_OFFSET_U]
        item.cachedAnimOffsetV = outUv[DRAW_UV_OFFSET_V]
        item.cachedAnimCosRot = cosRot
        item.cachedAnimSinRot = sinRot
    } else {
        outUv[DRAW_UV_REPEAT_U] = item.repeatU
        outUv[DRAW_UV_REPEAT_V] = item.repeatV
        outUv[DRAW_UV_OFFSET_U] = item.offsetU
        outUv[DRAW_UV_OFFSET_V] = item.offsetV
        outUv[DRAW_UV_COS_ROT] = item.cosRot
        outUv[DRAW_UV_SIN_ROT] = item.sinRot
    }
}

/**
 * One draw entry emitted by [GlesDrawListPlanner] for opaque color or sun shadow passes.
 *
 * When [isInstanced] is `true` (`items.size in 2..64`), all items share an identical mesh,
 * shader program, cull state, texture bindings, and material/color/UV uniforms so an ES 3.0
 * renderer can upload their model matrices into `InstanceUniforms` and issue one
 * `glDrawElementsInstanced` call. Singletons (`items.size == 1`) stay unbatched.
 */
data class GlesInstanceBatch<T>(
    val programId: GlesShaderProgramId,
    val items: List<GlesDrawItem<T>>,
) {
    val representative: GlesDrawItem<T> get() = items[0]
    val instanceCount: Int get() = items.size
    val isInstanced: Boolean get() = items.size >= GlesDrawListPlanner.MIN_INSTANCES_PER_BATCH
}

/**
 * Reusable scratch workspace for [GlesDrawListPlanner.planOpaqueInstanceBatchesInto] so offscreen
 * opaque passes (such as the planar mirror pass) can plan static instancing batches without
 * per-frame collection allocations.
 */
internal class GlesOpaqueBatchScratch<T> {
    val batches: ArrayList<GlesInstanceBatch<T>> = ArrayList(256)
    internal val groupMap: LinkedHashMap<Any, ArrayList<GlesDrawItem<T>>> = LinkedHashMap(128)
    internal val bucketPool: ArrayList<ArrayList<GlesDrawItem<T>>> = ArrayList(128)
    internal var poolCursor: Int = 0

    fun reset() {
        batches.clear()
        for (i in 0 until poolCursor) {
            bucketPool[i].clear()
        }
        poolCursor = 0
        groupMap.clear()
    }

    internal fun acquireGroupList(): ArrayList<GlesDrawItem<T>> {
        if (poolCursor < bucketPool.size) {
            val list = bucketPool[poolCursor++]
            list.clear()
            return list
        }
        val list = ArrayList<GlesDrawItem<T>>(8)
        bucketPool += list
        poolCursor++
        return list
    }
}

/**
 * Reusable scratch workspace for [GlesDrawListPlanner.planShadowInstanceBatchesInto] so sun shadow
 * batch planning avoids per-frame array/buffer allocations.
 */
internal class GlesShadowBatchScratch<T> {
    val batches: ArrayList<GlesInstanceBatch<T>> = ArrayList(256)
    internal val groupMap: LinkedHashMap<Any, ArrayList<GlesDrawItem<T>>> = LinkedHashMap(128)
    internal val bucketPool: ArrayList<ArrayList<GlesDrawItem<T>>> = ArrayList(128)
    internal var poolCursor: Int = 0

    fun reset() {
        batches.clear()
        for (i in 0 until poolCursor) {
            bucketPool[i].clear()
        }
        poolCursor = 0
        groupMap.clear()
    }

    internal fun acquireGroupList(): ArrayList<GlesDrawItem<T>> {
        if (poolCursor < bucketPool.size) {
            val list = bucketPool[poolCursor++]
            list.clear()
            return list
        }
        val list = ArrayList<GlesDrawItem<T>>(8)
        bucketPool += list
        poolCursor++
        return list
    }
}

/** Partitioned and sorted draw queues for one frame, following Lumiya's opaque -> transmissive -> alpha passes. */
data class GlesDrawListBuckets<T>(
    val opaque: List<GlesDrawItem<T>>,
    val transparent: List<GlesDrawItem<T>>,
    val opaqueBatches: List<GlesInstanceBatch<T>> = emptyList(),
    val transmissive: List<GlesDrawItem<T>> = emptyList(),
)

/**
 * Returns draw items visible to the main camera pass by excluding [reflectionOnlyLocalIds] and
 * individual items marked [GlesDrawItem.reflectionOnly].
 *
 * When [reflectionOnlyLocalIds] is empty and no item has [GlesDrawItem.reflectionOnly], returns
 * [items] directly with zero copying; otherwise populates reusable [out] without allocating.
 */
internal fun <T> filterDrawItemsForMainPass(
    items: List<GlesDrawItem<T>>,
    reflectionOnlyLocalIds: Set<Long>,
    out: MutableList<GlesDrawItem<T>>,
): List<GlesDrawItem<T>> {
    if (reflectionOnlyLocalIds.isEmpty()) {
        var anyItemReflectionOnly = false
        for (i in items.indices) {
            if (items[i].reflectionOnly) {
                anyItemReflectionOnly = true
                break
            }
        }
        if (!anyItemReflectionOnly) {
            if (out !== items) out.clear()
            return items
        }
    }
    out.clear()
    for (i in items.indices) {
        val item = items[i]
        if (!item.reflectionOnly && (item.regionHandle != 0L || item.localId !in reflectionOnlyLocalIds)) {
            out += item
        }
    }
    return out
}

/**
 * Populates reusable [out] with opaque draw items eligible for the mirrored planar water
 * reflection pass:
 * - Always keeps items in [reflectionOnlyLocalIds] (already matched against the mirrored frustum).
 * - Excludes items in [allReflectionOnlyLocalIds] that are not in [reflectionOnlyLocalIds]
 *   (e.g. planar-mirror-only or local-probe-only off-frustum items), even if rigged or unbounded.
 * - Keeps remaining main-pass rigged items and items without finite [GlesDrawItem.worldBoundingRadius]
 *   conservatively, and tests static main-pass opaque items against [reflectionCuller] when provided.
 */
internal fun <T> filterOpaqueDrawItemsForReflectionPass(
    opaqueItems: List<GlesDrawItem<T>>,
    reflectionCuller: FrustumCuller?,
    reflectionOnlyLocalIds: Set<Long>,
    out: MutableList<GlesDrawItem<T>>,
    allReflectionOnlyLocalIds: Set<Long> = reflectionOnlyLocalIds,
): List<GlesDrawItem<T>> = filterDrawItemsForReflectionPass(
    items = opaqueItems,
    reflectionCuller = reflectionCuller,
    reflectionOnlyLocalIds = reflectionOnlyLocalIds,
    out = out,
    allReflectionOnlyLocalIds = allReflectionOnlyLocalIds,
)

/**
 * Populates reusable [out] with opaque draw items eligible for a directional sun or spotlight
 * projector shadow pass:
 * - Includes all main-pass items (items not marked [GlesDrawItem.reflectionOnly] and not in
 *   [nonMainLocalIds]).
 * - Includes root-region off-frustum or HZB-occluded shadow-only items present in
 *   [shadowOnlyLocalIds].
 * - Excludes reflection-only (water reflection, planar mirror, local probe) and mouselook-only
 *   items that are not in [shadowOnlyLocalIds].
 */
internal fun <T> filterOpaqueDrawItemsForShadowPass(
    opaqueItems: List<GlesDrawItem<T>>,
    nonMainLocalIds: Set<Long>,
    shadowOnlyLocalIds: Set<Long>,
    out: MutableList<GlesDrawItem<T>>,
): List<GlesDrawItem<T>> {
    if (nonMainLocalIds.isEmpty() && shadowOnlyLocalIds.isEmpty()) {
        var anyItemReflectionOnly = false
        for (i in opaqueItems.indices) {
            if (opaqueItems[i].reflectionOnly) {
                anyItemReflectionOnly = true
                break
            }
        }
        if (!anyItemReflectionOnly) {
            if (out !== opaqueItems) out.clear()
            return opaqueItems
        }
    }
    out.clear()
    for (i in opaqueItems.indices) {
        val item = opaqueItems[i]
        if (item.regionHandle == 0L && shadowOnlyLocalIds.isNotEmpty() && item.localId in shadowOnlyLocalIds) {
            out += item
        } else if (!item.reflectionOnly && (item.regionHandle != 0L || item.localId !in nonMainLocalIds)) {
            out += item
        }
    }
    return out
}

/**
 * Reusable primitive scratch workspace for stable back-to-front sorting of transparent draw items
 * relative to a pass camera position (e.g. planar water or planar mirror reflection passes) without
 * per-frame allocations or mutating [GlesDrawItem.distSq].
 */
class GlesTransparentSortScratch(initialCapacity: Int = 128) {
    private val initialSize = initialCapacity.coerceAtLeast(16)
    internal var distSq: FloatArray = FloatArray(initialSize)
        private set
    internal var indices: IntArray = IntArray(initialSize)
        private set
    internal var auxIndices: IntArray = IntArray(initialSize)
        private set

    internal fun ensureCapacity(required: Int) {
        if (required <= distSq.size) return
        var newCap = distSq.size.coerceAtLeast(initialSize)
        while (newCap < required) {
            newCap = if (newCap > Int.MAX_VALUE / 2) required else newCap * 2
        }
        distSq = FloatArray(newCap)
        indices = IntArray(newCap)
        auxIndices = IntArray(newCap)
    }

    /** Release high-water-mark sort arrays back to empty arrays; reallocated lazily on next sort. */
    fun clear() {
        distSq = FloatArray(0)
        indices = IntArray(0)
        auxIndices = IntArray(0)
    }
}

private fun hasValidSortCameraPos(cameraPos: FloatArray?): Boolean = cameraPos != null &&
    cameraPos.size >= 3 &&
    cameraPos[0].isFinite() &&
    cameraPos[1].isFinite() &&
    cameraPos[2].isFinite()

/**
 * Stably sorts [items] in-place back-to-front (descending squared distance) relative to
 * [cameraPos] using [computeGlesDrawItemDistSq] and reusable [scratch] buffers without mutating
 * [GlesDrawItem.distSq].
 *
 * Skips sorting when [items] has fewer than two elements or [cameraPos] does not contain at least
 * three finite coordinates.
 */
fun <T> sortTransparentDrawItemsBackToFront(
    items: MutableList<GlesDrawItem<T>>,
    cameraPos: FloatArray?,
    scratch: GlesTransparentSortScratch? = null,
) {
    val n = items.size
    if (n < 2 || !hasValidSortCameraPos(cameraPos)) return
    val cam = cameraPos ?: return
    val camX = cam[0]
    val camY = cam[1]
    val camZ = cam[2]

    val work = scratch ?: GlesTransparentSortScratch(n)
    work.ensureCapacity(n)
    val dists = work.distSq
    var alreadySorted = true
    var prevDist = 0f
    for (i in 0 until n) {
        val d = computeGlesDrawItemDistSq(items[i], camX, camY, camZ)
        dists[i] = d
        if (i > 0 && prevDist.compareTo(d) < 0) {
            alreadySorted = false
        }
        prevDist = d
    }
    if (alreadySorted) return

    val indices = work.indices
    val aux = work.auxIndices
    for (i in 0 until n) {
        indices[i] = i
    }

    // Stable bottom-up merge sort (with insertion sort for small runs) descending by dists[idx].
    val runSize = 16
    var runStart = 0
    while (runStart < n) {
        val runEnd = minOf(runStart + runSize, n)
        for (i in runStart + 1 until runEnd) {
            val keyIdx = indices[i]
            val keyDist = dists[keyIdx]
            var j = i
            while (j > runStart && dists[indices[j - 1]].compareTo(keyDist) < 0) {
                indices[j] = indices[j - 1]
                j--
            }
            indices[j] = keyIdx
        }
        runStart = runEnd
    }

    var src = indices
    var dst = aux
    var width = runSize
    while (width < n) {
        var left = 0
        while (left < n) {
            val mid = minOf(left + width, n)
            val right = minOf(left + width * 2, n)
            var i = left
            var j = mid
            var k = left
            while (i < mid && j < right) {
                if (dists[src[i]].compareTo(dists[src[j]]) >= 0) {
                    dst[k++] = src[i++]
                } else {
                    dst[k++] = src[j++]
                }
            }
            while (i < mid) dst[k++] = src[i++]
            while (j < right) dst[k++] = src[j++]
            left = right
        }
        val tmp = src
        src = dst
        dst = tmp
        width = if (width > Int.MAX_VALUE / 2) n else width * 2
    }

    // Apply permutation in-place via cycle decomposition without retaining item references.
    for (start in 0 until n) {
        var target = src[start]
        if (target < 0 || target == start) {
            src[start] = -1
            continue
        }
        val saved = items[start]
        var cur = start
        while (target != start) {
            items[cur] = items[target]
            src[cur] = -1
            cur = target
            target = src[cur]
        }
        items[cur] = saved
        src[cur] = -1
    }
}

/**
 * Populates reusable [out] with transparent draw items eligible for the mirrored planar water
 * reflection pass:
 * - Always keeps items in [reflectionOnlyLocalIds] (already matched against the mirrored frustum).
 * - Excludes items in [allReflectionOnlyLocalIds] that are not in [reflectionOnlyLocalIds]
 *   (e.g. planar-mirror-only or local-probe-only off-frustum items).
 * - Keeps remaining main-pass rigged/unbounded transparent items conservatively and tests static
 *   transparent items against [reflectionCuller] when provided.
 * - When [cameraPos] has at least three finite coordinates, stably sorts the surviving items
 *   back-to-front relative to [cameraPos] using [sortScratch] without mutating [transparentItems]
 *   or [GlesDrawItem.distSq].
 */
internal fun <T> filterTransparentDrawItemsForReflectionPass(
    transparentItems: List<GlesDrawItem<T>>,
    reflectionCuller: FrustumCuller?,
    reflectionOnlyLocalIds: Set<Long>,
    out: MutableList<GlesDrawItem<T>>,
    allReflectionOnlyLocalIds: Set<Long> = reflectionOnlyLocalIds,
    cameraPos: FloatArray? = null,
    sortScratch: GlesTransparentSortScratch? = null,
): List<GlesDrawItem<T>> {
    val shouldSort = hasValidSortCameraPos(cameraPos)
    val filtered = filterDrawItemsForReflectionPass(
        items = transparentItems,
        reflectionCuller = reflectionCuller,
        reflectionOnlyLocalIds = reflectionOnlyLocalIds,
        out = out,
        allReflectionOnlyLocalIds = allReflectionOnlyLocalIds,
        copyWhenUnfiltered = shouldSort && transparentItems.size >= 2,
    )
    if (shouldSort && filtered === out && out.size >= 2) {
        sortTransparentDrawItemsBackToFront(out, cameraPos, sortScratch)
    }
    return filtered
}

private fun <T> filterDrawItemsForReflectionPass(
    items: List<GlesDrawItem<T>>,
    reflectionCuller: FrustumCuller?,
    reflectionOnlyLocalIds: Set<Long>,
    out: MutableList<GlesDrawItem<T>>,
    allReflectionOnlyLocalIds: Set<Long>,
    copyWhenUnfiltered: Boolean = false,
): List<GlesDrawItem<T>> {
    if (reflectionCuller == null && allReflectionOnlyLocalIds.isEmpty()) {
        if (!copyWhenUnfiltered) {
            if (out !== items) out.clear()
            return items
        }
        out.clear()
        for (i in items.indices) {
            out += items[i]
        }
        return out
    }
    out.clear()
    for (i in items.indices) {
        val item = items[i]
        if (item.regionHandle == 0L && allReflectionOnlyLocalIds.isNotEmpty() && item.localId in allReflectionOnlyLocalIds) {
            if (reflectionOnlyLocalIds.isNotEmpty() && item.localId in reflectionOnlyLocalIds) {
                out += item
            }
            continue
        }
        val radius = item.worldBoundingRadius
        val keep =
            reflectionCuller == null ||
                item.isRigged ||
                !radius.isFinite() ||
                item.modelMatrix.size < 15 ||
                reflectionCuller.intersectsSphere(
                    item.modelMatrix[12],
                    item.modelMatrix[13],
                    item.modelMatrix[14],
                    radius,
                )
        if (keep) {
            out += item
        }
    }
    return out
}
