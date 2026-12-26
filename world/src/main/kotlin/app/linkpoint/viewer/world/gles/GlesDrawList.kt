package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.DEFERRED_LIGHT_FALLOFF
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LIGHT_MAX_FALLOFF
import app.linkpoint.core.scene.LIGHT_MIN_FALLOFF
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.world.LitMaterial
import app.linkpoint.viewer.world.resolveDiffuseAlphaEmissiveMask
import app.linkpoint.viewer.world.resolveLegacyNormalUv
import app.linkpoint.viewer.world.resolveLegacySpecularMode
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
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
 * Map the resolved client-only studio light onto the GLES point-light
 * uniform array. The GLES shaders evaluate Second Life legacy distance
 * attenuation with packed falloff `falloff * DEFERRED_LIGHT_FALLOFF`,
 * using [LightParams.DEFAULT]'s calibrated falloff (`0.75`) so the
 * studio light matches a full SL prim light at default intensity.
 * Radius is the resolver's falloff distance.
 */
internal fun glesStudioLightUniform(resolved: ResolvedStudioLight): GlesLightUniform = GlesLightUniform(
    x = resolved.position.x,
    y = resolved.position.y,
    z = resolved.position.z,
    radius = resolved.falloffMeters,
    r = resolved.colorR,
    g = resolved.colorG,
    b = resolved.colorB,
    intensity = resolved.intensityCandela / StudioLightState.DEFAULT_INTENSITY_CANDELA,
    falloff = LightParams.DEFAULT.falloff,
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
 * Merge the studio light into the budgeted prim-light selection. The
 * studio light is the user's own portrait light, so it reserves the
 * first slot and prim lights fill the rest; the result never exceeds
 * [maxLights], and a zero budget yields no lights at all (the caller
 * must not claim a thermal cap for a light that was not emitted).
 */
internal fun mergeGlesStudioLight(
    selected: List<GlesLightUniform>,
    studio: GlesLightUniform?,
    maxLights: Int,
): List<GlesLightUniform> {
    if (maxLights <= 0) return emptyList()
    if (studio == null) return selected.take(maxLights)
    return (listOf(studio) + selected).take(maxLights)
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
    val sheenColorR: Float = 0f,
    val sheenColorG: Float = 0f,
    val sheenColorB: Float = 0f,
    val sheenRoughnessFactor: Float = 0f,
    /** True when this face is an eligible classic or non-PBR BoM avatar skin face for ES 3.0 subsurface shading. */
    val avatarSkinSubsurface: Boolean = false,
    val doubleSided: Boolean = false,
    val normalTexGlId: Int = 0,
    val mrTexGlId: Int = 0,
    val emissiveTexGlId: Int = 0,
    val occlusionTexGlId: Int = 0,
    val specularTexGlId: Int = 0,
    val hasNormalMap: Boolean = false,
    val hasMrMap: Boolean = false,
    val hasEmissiveMap: Boolean = false,
    val hasOcclusionMap: Boolean = false,
    val hasSpecularMap: Boolean = false,
    val textureFlipY: Boolean = false,
    val normalTexFlipY: Boolean = false,
    val mrTexFlipY: Boolean = false,
    val emissiveTexFlipY: Boolean = false,
    val occlusionTexFlipY: Boolean = false,
    val specularTexFlipY: Boolean = false,
    val textureIsSrgb: Boolean = false,
    val emissiveTexIsSrgb: Boolean = false,
    val specularTexIsSrgb: Boolean = false,
    /** Shader channel bitmask for `uSpecularMapParams.w` (`0f` none, `1f` alpha, `2f` RGB, `3f` RGBA). */
    val specularChannelMask: Float = if (hasSpecularMap) SpecularChannelMode.MASK_RGBA else SpecularChannelMode.MASK_NONE,
    /** Expected shader channel bitmask when a pending [specularTextureId] binds in place. */
    val pendingSpecularChannelMask: Float = specularChannelMask,
    val baseKhr: TextureTransform? = null,
    val normalKhr: TextureTransform? = null,
    val mrKhr: TextureTransform? = null,
    val emissiveKhr: TextureTransform? = null,
    val occlusionKhr: TextureTransform? = null,
    val specularKhr: TextureTransform? = null,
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
)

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
 */
internal fun <T> evaluateDrawItemUv(
    item: GlesDrawItem<T>,
    elapsedSeconds: Float,
    outUv: FloatArray,
    nowNanos: Long = 0L,
) {
    require(outUv.size >= DRAW_UV_SCRATCH_SIZE) {
        "outUv array must have length >= $DRAW_UV_SCRATCH_SIZE, got ${outUv.size}"
    }
    val anim = item.textureAnim
    if (anim != null) {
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
        outUv[DRAW_UV_COS_ROT] = cos(rot)
        outUv[DRAW_UV_SIN_ROT] = sin(rot)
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

/** Partitioned and sorted draw queues for one frame, following Lumiya's opaque -> alpha passes. */
data class GlesDrawListBuckets<T>(
    val opaque: List<GlesDrawItem<T>>,
    val transparent: List<GlesDrawItem<T>>,
    val opaqueBatches: List<GlesInstanceBatch<T>> = emptyList(),
)

/**
 * Returns draw items visible to the main camera pass by excluding [reflectionOnlyLocalIds].
 *
 * When [reflectionOnlyLocalIds] is empty, returns [items] directly with zero work or copying;
 * otherwise populates reusable [out] without allocating.
 */
internal fun <T> filterDrawItemsForMainPass(
    items: List<GlesDrawItem<T>>,
    reflectionOnlyLocalIds: Set<Long>,
    out: MutableList<GlesDrawItem<T>>,
): List<GlesDrawItem<T>> {
    if (reflectionOnlyLocalIds.isEmpty()) return items
    out.clear()
    for (i in items.indices) {
        val item = items[i]
        if (item.localId !in reflectionOnlyLocalIds) {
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
 * Populates reusable [out] with transparent draw items eligible for the mirrored planar water
 * reflection pass while preserving back-to-front draw order:
 * - Always keeps items in [reflectionOnlyLocalIds] (already matched against the mirrored frustum).
 * - Excludes items in [allReflectionOnlyLocalIds] that are not in [reflectionOnlyLocalIds]
 *   (e.g. planar-mirror-only or local-probe-only off-frustum items).
 * - Keeps remaining main-pass rigged/unbounded transparent items conservatively and tests static
 *   transparent items against [reflectionCuller] when provided.
 */
internal fun <T> filterTransparentDrawItemsForReflectionPass(
    transparentItems: List<GlesDrawItem<T>>,
    reflectionCuller: FrustumCuller?,
    reflectionOnlyLocalIds: Set<Long>,
    out: MutableList<GlesDrawItem<T>>,
    allReflectionOnlyLocalIds: Set<Long> = reflectionOnlyLocalIds,
): List<GlesDrawItem<T>> = filterDrawItemsForReflectionPass(
    items = transparentItems,
    reflectionCuller = reflectionCuller,
    reflectionOnlyLocalIds = reflectionOnlyLocalIds,
    out = out,
    allReflectionOnlyLocalIds = allReflectionOnlyLocalIds,
)

private fun <T> filterDrawItemsForReflectionPass(
    items: List<GlesDrawItem<T>>,
    reflectionCuller: FrustumCuller?,
    reflectionOnlyLocalIds: Set<Long>,
    out: MutableList<GlesDrawItem<T>>,
    allReflectionOnlyLocalIds: Set<Long>,
): List<GlesDrawItem<T>> {
    if (reflectionCuller == null && allReflectionOnlyLocalIds.isEmpty()) return items
    out.clear()
    for (i in items.indices) {
        val item = items[i]
        if (allReflectionOnlyLocalIds.isNotEmpty() && item.localId in allReflectionOnlyLocalIds) {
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

/**
 * Pure-Kotlin draw-list planner modeled on Lumiya's `DrawList` pipeline:
 * - Opaque faces are sorted by resolved shader program ([resolveProgramId]), rigging/skeleton group
 *   (`isRigged`, `skeletonGroupKey`), alpha-masking (`alphaCutoff > 0f`), coarse quantized depth
 *   bucket ([quantizeOpaqueDepthBucket]) for early-Z efficiency, bound `textureGlId` for texture
 *   batching within each depth band, and exact `distSq` as a front-to-back tie-breaker.
 * - Transparent faces are sorted strictly back-to-front (`distSq` descending) for accurate alpha blending.
 * - Up to [GlesShaderCatalog.MAX_POINT_LIGHTS_ES3] (ES 3.0) or [GlesShaderCatalog.MAX_POINT_LIGHTS_ES2] (ES 2.0) nearest active lights are selected per frame.
 */
object GlesDrawListPlanner {
    const val MIN_INSTANCES_PER_BATCH: Int = 2
    const val MAX_INSTANCES_PER_BATCH: Int = GlesShaderCatalog.MAX_INSTANCES_PER_BATCH

    private const val DEPTH_BUCKET_0_MAX_DIST_SQ = 64f // < 8 m
    private const val DEPTH_BUCKET_1_MAX_DIST_SQ = 256f // 8..16 m
    private const val DEPTH_BUCKET_2_MAX_DIST_SQ = 1024f // 16..32 m
    private const val DEPTH_BUCKET_3_MAX_DIST_SQ = 4096f // 32..64 m
    private const val DEPTH_BUCKET_4_MAX_DIST_SQ = 16384f // 64..128 m
    private const val DEPTH_BUCKET_5_MAX_DIST_SQ = 65536f // 128..256 m
    private const val DEPTH_BUCKET_FAR = 6
    private const val DEPTH_BUCKET_NAN = 7

    /**
     * Returns true when a fullbright face needs `PRIM_LIT` (with `uFullbright = 1.0`) instead of
     * `PRIM_UNLIT` so glTF 2.0 PBR KHR UV transforms and emissive maps/factors remain active.
     */
    fun <T> requiresLitFullbright(item: GlesDrawItem<T>): Boolean = item.isPbr ||
        item.emissiveMask ||
        item.hasEmissiveMap ||
        item.emissiveR > 0f ||
        item.emissiveG > 0f ||
        item.emissiveB > 0f ||
        item.baseKhr != null ||
        item.emissiveKhr != null

    /** Resolve the shader program for a draw item while preserving PBR/emissive fullbright faces. */
    fun <T> resolveProgramId(item: GlesDrawItem<T>): GlesShaderProgramId = when {
        item.isSilhouette -> GlesShaderProgramId.AVATAR_SILHOUETTE
        item.isRigged && item.boneMatrices != null -> GlesShaderProgramId.RIGGED_MESH
        item.fullbright && !requiresLitFullbright(item) -> GlesShaderProgramId.PRIM_UNLIT
        else -> GlesShaderProgramId.PRIM_LIT
    }

    /** Stable opaque pass ordering for resolved draw-item shader programs. */
    private fun programSortOrder(programId: GlesShaderProgramId): Int = when (programId) {
        GlesShaderProgramId.PRIM_LIT -> 0
        GlesShaderProgramId.PRIM_UNLIT -> 1
        GlesShaderProgramId.RIGGED_MESH -> 2
        GlesShaderProgramId.AVATAR_SILHOUETTE -> 3
        else -> 4 + programId.ordinal
    }

    /**
     * Quantizes squared camera distance into coarse power-of-2 depth bands (`<8m`, `8..16m`,
     * `16..32m`, `32..64m`, `64..128m`, `128..256m`, `>=256m`, `NaN`).
     *
     * Coarse buckets preserve front-to-back early-Z rejection across depth bands while allowing
     * items at different distances within the same band to batch shared textures.
     */
    internal fun quantizeOpaqueDepthBucket(distSq: Float): Int = when {
        distSq.isNaN() -> DEPTH_BUCKET_NAN
        distSq < DEPTH_BUCKET_0_MAX_DIST_SQ -> 0
        distSq < DEPTH_BUCKET_1_MAX_DIST_SQ -> 1
        distSq < DEPTH_BUCKET_2_MAX_DIST_SQ -> 2
        distSq < DEPTH_BUCKET_3_MAX_DIST_SQ -> 3
        distSq < DEPTH_BUCKET_4_MAX_DIST_SQ -> 4
        distSq < DEPTH_BUCKET_5_MAX_DIST_SQ -> 5
        else -> DEPTH_BUCKET_FAR
    }

    /** Resolve the diagnostic shader path label aligned with [resolveProgramId] and [requiresLitFullbright]. */
    fun <T> resolveShaderPathLabel(item: GlesDrawItem<T>): String = when (resolveProgramId(item)) {
        GlesShaderProgramId.AVATAR_SILHOUETTE -> GlesShaderProgramId.AVATAR_SILHOUETTE.programName
        GlesShaderProgramId.RIGGED_MESH -> GlesShaderProgramId.RIGGED_MESH.programName
        GlesShaderProgramId.PRIM_UNLIT -> GlesShaderProgramId.PRIM_UNLIT.programName
        else -> if (item.isPbr) "gles_prim_pbr" else GlesShaderProgramId.PRIM_LIT.programName
    }

    /**
     * Resolve the directional sun shadow-map shader program for an opaque/masked caster.
     *
     * Falls back cleanly to unmasked shadow shaders when deferred masked programs have not
     * finished compiling during early frame warmup.
     */
    fun <T> resolveShadowProgramId(
        item: GlesDrawItem<T>,
        riggedAvailable: Boolean = true,
        maskedStaticAvailable: Boolean = true,
        maskedRiggedAvailable: Boolean = true,
    ): GlesShaderProgramId {
        val isRiggedCandidate = item.isRigged && item.boneMatrices != null && item.boneCount > 0
        val isMasked = item.alphaCutoff > 0f
        return when {
            isRiggedCandidate && isMasked -> when {
                maskedRiggedAvailable -> GlesShaderProgramId.SHADOW_RIGGED_MASKED
                riggedAvailable -> GlesShaderProgramId.SHADOW_RIGGED
                maskedStaticAvailable -> GlesShaderProgramId.SHADOW_DEPTH_MASKED
                else -> GlesShaderProgramId.SHADOW_DEPTH
            }

            isRiggedCandidate -> if (riggedAvailable) GlesShaderProgramId.SHADOW_RIGGED else GlesShaderProgramId.SHADOW_DEPTH

            isMasked -> if (maskedStaticAvailable) GlesShaderProgramId.SHADOW_DEPTH_MASKED else GlesShaderProgramId.SHADOW_DEPTH

            else -> GlesShaderProgramId.SHADOW_DEPTH
        }
    }

    private val OPAQUE_COMPARATOR =
        Comparator<GlesDrawItem<*>> { a, b ->
            var cmp = programSortOrder(resolveProgramId(a)).compareTo(programSortOrder(resolveProgramId(b)))
            if (cmp != 0) return@Comparator cmp
            cmp = a.isRigged.compareTo(b.isRigged)
            if (cmp != 0) return@Comparator cmp
            cmp = a.skeletonGroupKey.compareTo(b.skeletonGroupKey)
            if (cmp != 0) return@Comparator cmp
            cmp = (a.alphaCutoff > 0f).compareTo(b.alphaCutoff > 0f)
            if (cmp != 0) return@Comparator cmp
            cmp = quantizeOpaqueDepthBucket(a.distSq).compareTo(quantizeOpaqueDepthBucket(b.distSq))
            if (cmp != 0) return@Comparator cmp
            cmp = a.textureGlId.compareTo(b.textureGlId)
            if (cmp != 0) return@Comparator cmp
            a.distSq.compareTo(b.distSq)
        }

    private val TRANSPARENT_COMPARATOR =
        Comparator<GlesDrawItem<*>> { a, b ->
            b.distSq.compareTo(a.distSq)
        }

    fun <T> planDrawLists(items: List<GlesDrawItem<T>>): GlesDrawListBuckets<T> {
        if (items.isEmpty()) return GlesDrawListBuckets(emptyList(), emptyList(), emptyList())
        val opaque = ArrayList<GlesDrawItem<T>>(items.size)
        val transparent = ArrayList<GlesDrawItem<T>>(items.size / 4)
        for (i in items.indices) {
            val item = items[i]
            if (item.isTransparent) {
                transparent += item
            } else {
                opaque += item
            }
        }
        opaque.sortWith(OPAQUE_COMPARATOR)
        transparent.sortWith(TRANSPARENT_COMPARATOR)
        val opaqueBatches = planOpaqueInstanceBatches(opaque)
        return GlesDrawListBuckets(opaque = opaque, transparent = transparent, opaqueBatches = opaqueBatches)
    }

    /**
     * Returns `true` when [item] is eligible for ES 3.0 static hardware instancing.
     *
     * Excludes transparent faces, rigged/skinned faces, avatar loading/reveal silhouettes, and
     * animated-UV faces so they continue through the existing single-item draw path.
     */
    fun <T> isEligibleForStaticInstancing(item: GlesDrawItem<T>): Boolean {
        if (item.isTransparent ||
            item.isRigged ||
            item.boneMatrices != null ||
            item.isSilhouette ||
            item.textureAnim != null ||
            item.isMirror
        ) {
            return false
        }
        val progId = resolveProgramId(item)
        return progId == GlesShaderProgramId.PRIM_LIT || progId == GlesShaderProgramId.PRIM_UNLIT
    }

    private fun normalizeZero(v: Float): Float = if (v == 0f) 0f else v

    private data class ColorBatchKey<T>(
        val programId: GlesShaderProgramId,
        val mesh: T,
        val doubleSided: Boolean,
        val textureGlId: Int,
        val textureFlipY: Boolean,
        val textureIsSrgb: Boolean,
        val colorR: Float,
        val colorG: Float,
        val colorB: Float,
        val colorA: Float,
        val repeatU: Float,
        val repeatV: Float,
        val offsetU: Float,
        val offsetV: Float,
        val cosRot: Float,
        val sinRot: Float,
        val alphaCutoff: Float,
        val glow: Float,
        val fullbright: Boolean,
        val isPbr: Boolean,
        val metallic: Float,
        val roughness: Float,
        val emissiveR: Float,
        val emissiveG: Float,
        val emissiveB: Float,
        val emissiveMask: Boolean,
        val normalScale: Float,
        val occlusionStrength: Float,
        val ior: Float,
        val specularFactor: Float,
        val specularColorR: Float,
        val specularColorG: Float,
        val specularColorB: Float,
        val clearcoatFactor: Float,
        val clearcoatRoughnessFactor: Float,
        val sheenColorR: Float,
        val sheenColorG: Float,
        val sheenColorB: Float,
        val sheenRoughnessFactor: Float,
        val avatarSkinSubsurface: Boolean,
        val hasNormalMap: Boolean,
        val normalTexGlId: Int,
        val normalTexFlipY: Boolean,
        val hasMrMap: Boolean,
        val mrTexGlId: Int,
        val mrTexFlipY: Boolean,
        val hasEmissiveMap: Boolean,
        val emissiveTexGlId: Int,
        val emissiveTexFlipY: Boolean,
        val emissiveTexIsSrgb: Boolean,
        val hasOcclusionMap: Boolean,
        val occlusionTexGlId: Int,
        val occlusionTexFlipY: Boolean,
        val hasSpecularMap: Boolean,
        val specularTexGlId: Int,
        val specularTexFlipY: Boolean,
        val specularTexIsSrgb: Boolean,
        val specularChannelMask: Float,
        val baseKhr: TextureTransform?,
        val normalKhr: TextureTransform?,
        val mrKhr: TextureTransform?,
        val emissiveKhr: TextureTransform?,
        val occlusionKhr: TextureTransform?,
        val specularKhr: TextureTransform?,
        val legacyNormalUv: Boolean,
        val legacySpecularMode: Boolean,
        val specColorR: Float,
        val specColorG: Float,
        val specColorB: Float,
        val specExp: Float,
        val envIntensity: Float,
    )

    private data class UnmaskedShadowBatchKey<T>(
        val mesh: T,
        val doubleSided: Boolean,
    )

    private data class MaskedShadowBatchKey<T>(
        val mesh: T,
        val doubleSided: Boolean,
        val textureGlId: Int,
        val textureFlipY: Boolean,
        val colorA: Float,
        val alphaCutoff: Float,
        val repeatU: Float,
        val repeatV: Float,
        val offsetU: Float,
        val offsetV: Float,
        val cosRot: Float,
        val sinRot: Float,
        val baseKhr: TextureTransform?,
    )

    private fun <T> colorBatchKey(
        programId: GlesShaderProgramId,
        item: GlesDrawItem<T>,
    ): ColorBatchKey<T> {
        val isLit = programId == GlesShaderProgramId.PRIM_LIT
        return ColorBatchKey(
            programId = programId,
            mesh = item.mesh,
            doubleSided = item.doubleSided,
            textureGlId = item.textureGlId,
            textureFlipY = item.textureGlId != 0 && item.textureFlipY,
            textureIsSrgb = item.textureIsSrgb,
            colorR = normalizeZero(item.colorR),
            colorG = normalizeZero(item.colorG),
            colorB = normalizeZero(item.colorB),
            colorA = normalizeZero(item.colorA),
            repeatU = normalizeZero(item.repeatU),
            repeatV = normalizeZero(item.repeatV),
            offsetU = normalizeZero(item.offsetU),
            offsetV = normalizeZero(item.offsetV),
            cosRot = normalizeZero(item.cosRot),
            sinRot = normalizeZero(item.sinRot),
            alphaCutoff = normalizeZero(item.alphaCutoff),
            glow = normalizeZero(item.glow),
            fullbright = item.fullbright,
            isPbr = isLit && item.isPbr,
            metallic = if (isLit) normalizeZero(item.metallic) else 0f,
            roughness = if (isLit) normalizeZero(item.roughness) else 0f,
            emissiveR = if (isLit) normalizeZero(item.emissiveR) else 0f,
            emissiveG = if (isLit) normalizeZero(item.emissiveG) else 0f,
            emissiveB = if (isLit) normalizeZero(item.emissiveB) else 0f,
            emissiveMask = isLit && item.emissiveMask,
            normalScale = if (isLit) normalizeZero(item.normalScale) else 0f,
            occlusionStrength = if (isLit) normalizeZero(item.occlusionStrength) else 0f,
            ior = if (isLit) normalizeZero(item.ior) else 0f,
            specularFactor = if (isLit) normalizeZero(item.specularFactor) else 0f,
            specularColorR = if (isLit) normalizeZero(item.specularColorR) else 0f,
            specularColorG = if (isLit) normalizeZero(item.specularColorG) else 0f,
            specularColorB = if (isLit) normalizeZero(item.specularColorB) else 0f,
            clearcoatFactor = if (isLit && !item.legacySpecularMode) normalizeZero(item.clearcoatFactor) else 0f,
            clearcoatRoughnessFactor = if (isLit && !item.legacySpecularMode) normalizeZero(item.clearcoatRoughnessFactor) else 0f,
            sheenColorR = if (isLit && !item.legacySpecularMode) normalizeZero(item.sheenColorR) else 0f,
            sheenColorG = if (isLit && !item.legacySpecularMode) normalizeZero(item.sheenColorG) else 0f,
            sheenColorB = if (isLit && !item.legacySpecularMode) normalizeZero(item.sheenColorB) else 0f,
            sheenRoughnessFactor = if (isLit && !item.legacySpecularMode) normalizeZero(item.sheenRoughnessFactor) else 0f,
            avatarSkinSubsurface = isLit && item.avatarSkinSubsurface && !item.isTransparent,
            hasNormalMap = isLit && item.hasNormalMap,
            normalTexGlId = if (isLit && item.hasNormalMap) item.normalTexGlId else 0,
            normalTexFlipY = isLit && item.hasNormalMap && item.normalTexGlId != 0 && item.normalTexFlipY,
            hasMrMap = isLit && item.hasMrMap,
            mrTexGlId = if (isLit && item.hasMrMap) item.mrTexGlId else 0,
            mrTexFlipY = isLit && item.hasMrMap && item.mrTexGlId != 0 && item.mrTexFlipY,
            hasEmissiveMap = isLit && item.hasEmissiveMap,
            emissiveTexGlId = if (isLit && item.hasEmissiveMap) item.emissiveTexGlId else 0,
            emissiveTexFlipY = isLit && item.hasEmissiveMap && item.emissiveTexGlId != 0 && item.emissiveTexFlipY,
            emissiveTexIsSrgb = isLit && item.hasEmissiveMap && item.emissiveTexIsSrgb,
            hasOcclusionMap = isLit && item.hasOcclusionMap,
            occlusionTexGlId = if (isLit && item.hasOcclusionMap) item.occlusionTexGlId else 0,
            occlusionTexFlipY = isLit && item.hasOcclusionMap && item.occlusionTexGlId != 0 && item.occlusionTexFlipY,
            hasSpecularMap = isLit && item.hasSpecularMap,
            specularTexGlId = if (isLit && item.hasSpecularMap) item.specularTexGlId else 0,
            specularTexFlipY = isLit && item.hasSpecularMap && item.specularTexGlId != 0 && item.specularTexFlipY,
            specularTexIsSrgb = isLit && item.hasSpecularMap && item.specularTexIsSrgb,
            specularChannelMask = if (isLit && item.hasSpecularMap) item.specularChannelMask else SpecularChannelMode.MASK_NONE,
            baseKhr = if (isLit) item.baseKhr else null,
            normalKhr = if (isLit) item.normalKhr else null,
            mrKhr = if (isLit) item.mrKhr else null,
            emissiveKhr = if (isLit) item.emissiveKhr else null,
            occlusionKhr = if (isLit) item.occlusionKhr else null,
            specularKhr = if (isLit) item.specularKhr else null,
            legacyNormalUv = isLit && item.legacyNormalUv,
            legacySpecularMode = isLit && item.legacySpecularMode,
            specColorR = if (isLit && item.legacySpecularMode) normalizeZero(item.specColorR) else 0f,
            specColorG = if (isLit && item.legacySpecularMode) normalizeZero(item.specColorG) else 0f,
            specColorB = if (isLit && item.legacySpecularMode) normalizeZero(item.specColorB) else 0f,
            specExp = if (isLit && item.legacySpecularMode) normalizeZero(item.specExp) else 0f,
            envIntensity = if (isLit && item.legacySpecularMode) normalizeZero(item.envIntensity) else 0f,
        )
    }

    private fun <T> emitChunkedBatches(
        programId: GlesShaderProgramId,
        group: List<GlesDrawItem<T>>,
        maxInstancesPerBatch: Int,
        outBatches: MutableList<GlesInstanceBatch<T>>,
    ) {
        val total = group.size
        if (total == 0) return
        if (total <= maxInstancesPerBatch) {
            outBatches += GlesInstanceBatch(programId = programId, items = group)
            return
        }
        var offset = 0
        while (offset < total) {
            val end = minOf(offset + maxInstancesPerBatch, total)
            outBatches += GlesInstanceBatch(programId = programId, items = group.subList(offset, end))
            offset = end
        }
    }

    /**
     * Groups already-sorted [opaqueItems] into ES 3.0 static instancing batches of 2..[maxInstancesPerBatch]
     * items while preserving coarse front-to-back depth buckets, alpha-masking order, and shader
     * program grouping. Ineligible items (rigged, silhouette, transparent, animated-UV) and
     * singletons stay unbatched (`items.size == 1`).
     */
    fun <T> planOpaqueInstanceBatches(
        opaqueItems: List<GlesDrawItem<T>>,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): List<GlesInstanceBatch<T>> {
        if (opaqueItems.isEmpty()) return ArrayList(0)
        val cap = maxInstancesPerBatch.coerceIn(MIN_INSTANCES_PER_BATCH, MAX_INSTANCES_PER_BATCH)
        val result = ArrayList<GlesInstanceBatch<T>>(opaqueItems.size)
        val bandGroups = LinkedHashMap<ColorBatchKey<T>, ArrayList<GlesDrawItem<T>>>()
        var bandProgramId: GlesShaderProgramId? = null
        var bandMasked = false
        var bandDepthBucket = -1

        fun flushBand() {
            val progId = bandProgramId ?: return
            if (bandGroups.isEmpty()) return
            for (group in bandGroups.values) {
                emitChunkedBatches(progId, group, cap, result)
            }
            bandGroups.clear()
        }

        for (i in opaqueItems.indices) {
            val item = opaqueItems[i]
            val progId = resolveProgramId(item)
            if (!isEligibleForStaticInstancing(item)) {
                flushBand()
                bandProgramId = null
                result += GlesInstanceBatch(programId = progId, items = listOf(item))
                continue
            }
            val masked = item.alphaCutoff > 0f
            val depthBucket = quantizeOpaqueDepthBucket(item.distSq)
            if (bandProgramId != progId || bandMasked != masked || bandDepthBucket != depthBucket) {
                flushBand()
                bandProgramId = progId
                bandMasked = masked
                bandDepthBucket = depthBucket
            }
            val key = colorBatchKey(progId, item)
            val list = bandGroups.getOrPut(key) { ArrayList(4) }
            list += item
        }
        flushBand()
        return result
    }

    /**
     * Allocation-reusing variant of [planOpaqueInstanceBatches] backed by [scratch] for offscreen
     * opaque passes (such as the planar mirror reflection pass).
     */
    internal fun <T> planOpaqueInstanceBatchesInto(
        opaqueItems: List<GlesDrawItem<T>>,
        scratch: GlesOpaqueBatchScratch<T>,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): List<GlesInstanceBatch<T>> {
        scratch.reset()
        if (opaqueItems.isEmpty()) return scratch.batches
        val cap = maxInstancesPerBatch.coerceIn(MIN_INSTANCES_PER_BATCH, MAX_INSTANCES_PER_BATCH)
        val outBatches = scratch.batches
        val bandGroups = scratch.groupMap
        var bandProgramId: GlesShaderProgramId? = null
        var bandMasked = false
        var bandDepthBucket = -1

        fun flushBand() {
            val progId = bandProgramId ?: return
            if (bandGroups.isEmpty()) return
            for (group in bandGroups.values) {
                emitChunkedBatches(progId, group, cap, outBatches)
            }
            bandGroups.clear()
        }

        for (i in opaqueItems.indices) {
            val item = opaqueItems[i]
            val progId = resolveProgramId(item)
            if (!isEligibleForStaticInstancing(item)) {
                flushBand()
                bandProgramId = null
                val single = scratch.acquireGroupList()
                single += item
                outBatches += GlesInstanceBatch(programId = progId, items = single)
                continue
            }
            val masked = item.alphaCutoff > 0f
            val depthBucket = quantizeOpaqueDepthBucket(item.distSq)
            if (bandProgramId != progId || bandMasked != masked || bandDepthBucket != depthBucket) {
                flushBand()
                bandProgramId = progId
                bandMasked = masked
                bandDepthBucket = depthBucket
            }
            val key = colorBatchKey(progId, item)
            var list = bandGroups[key]
            if (list == null) {
                list = scratch.acquireGroupList()
                bandGroups[key] = list
            }
            list += item
        }
        flushBand()
        return outBatches
    }

    /**
     * Resolves opaque static-instancing batches for a render pass without per-frame heap
     * allocations:
     * - Returns [emptyList] when [instancingEnabled] is `false` or [filteredOpaque] is empty.
     * - Reuses [sourceBatches] directly when [filteredOpaque] is identical (`===`) to
     *   [sourceOpaque].
     * - Otherwise replans batches from [filteredOpaque] into the reusable [scratch] workspace.
     *
     * Callers sharing [scratch] across sequential passes must not nest opaque draw calls because
     * [planOpaqueInstanceBatchesInto] resets [scratch] on each invocation.
     */
    internal fun <T> resolveOpaqueInstanceBatchesForPass(
        sourceOpaque: List<GlesDrawItem<T>>,
        sourceBatches: List<GlesInstanceBatch<T>>,
        filteredOpaque: List<GlesDrawItem<T>>,
        scratch: GlesOpaqueBatchScratch<T>,
        instancingEnabled: Boolean,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): List<GlesInstanceBatch<T>> {
        if (!instancingEnabled || filteredOpaque.isEmpty()) return emptyList()
        if (filteredOpaque === sourceOpaque) return sourceBatches
        return planOpaqueInstanceBatchesInto(
            opaqueItems = filteredOpaque,
            scratch = scratch,
            maxInstancesPerBatch = maxInstancesPerBatch,
        )
    }

    /**
     * Groups directional sun shadow casters into ES 3.0 static instancing batches of
     * 2..[maxInstancesPerBatch] items for `SHADOW_DEPTH` and `SHADOW_DEPTH_MASKED`.
     * Rigged, silhouette, transparent, animated-UV, and singleton casters stay unbatched.
     */
    fun <T> planShadowInstanceBatches(
        shadowCasters: List<GlesDrawItem<T>>,
        riggedAvailable: Boolean = true,
        maskedStaticAvailable: Boolean = true,
        maskedRiggedAvailable: Boolean = true,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): List<GlesInstanceBatch<T>> {
        if (shadowCasters.isEmpty()) return emptyList()
        val scratch = GlesShadowBatchScratch<T>()
        planShadowInstanceBatchesInto(
            shadowCasters = shadowCasters,
            riggedAvailable = riggedAvailable,
            maskedStaticAvailable = maskedStaticAvailable,
            maskedRiggedAvailable = maskedRiggedAvailable,
            scratch = scratch,
            maxInstancesPerBatch = maxInstancesPerBatch,
        )
        return scratch.batches.toList()
    }

    /**
     * Allocation-reusing variant of [planShadowInstanceBatches] backed by [scratch] for use inside
     * `GlesEnvironmentPasses.renderSunShadowMap`.
     */
    internal fun <T> planShadowInstanceBatchesInto(
        shadowCasters: List<GlesDrawItem<T>>,
        riggedAvailable: Boolean = true,
        maskedStaticAvailable: Boolean = true,
        maskedRiggedAvailable: Boolean = true,
        scratch: GlesShadowBatchScratch<T>,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ) {
        scratch.reset()
        if (shadowCasters.isEmpty()) return
        val cap = maxInstancesPerBatch.coerceIn(MIN_INSTANCES_PER_BATCH, MAX_INSTANCES_PER_BATCH)
        val outBatches = scratch.batches
        val groups = scratch.groupMap
        var activeProgramId: GlesShaderProgramId? = null

        fun flushActiveProgram() {
            val progId = activeProgramId ?: return
            if (groups.isEmpty()) return
            for (group in groups.values) {
                emitChunkedBatches(progId, group, cap, outBatches)
            }
            groups.clear()
        }

        for (i in shadowCasters.indices) {
            val item = shadowCasters[i]
            val selectedId =
                resolveShadowProgramId(
                    item = item,
                    riggedAvailable = riggedAvailable,
                    maskedStaticAvailable = maskedStaticAvailable,
                    maskedRiggedAvailable = maskedRiggedAvailable,
                )
            val eligibleStatic =
                !item.isTransparent &&
                    !item.isRigged &&
                    item.boneMatrices == null &&
                    !item.isSilhouette &&
                    item.textureAnim == null &&
                    (selectedId == GlesShaderProgramId.SHADOW_DEPTH || selectedId == GlesShaderProgramId.SHADOW_DEPTH_MASKED)
            if (!eligibleStatic) {
                flushActiveProgram()
                activeProgramId = null
                val single = scratch.acquireGroupList()
                single += item
                outBatches += GlesInstanceBatch(programId = selectedId, items = single)
                continue
            }
            if (activeProgramId != selectedId) {
                flushActiveProgram()
                activeProgramId = selectedId
            }
            val key: Any =
                if (selectedId == GlesShaderProgramId.SHADOW_DEPTH_MASKED) {
                    MaskedShadowBatchKey(
                        mesh = item.mesh,
                        doubleSided = item.doubleSided,
                        textureGlId = item.textureGlId,
                        textureFlipY = item.textureGlId != 0 && item.textureFlipY,
                        colorA = normalizeZero(item.colorA),
                        alphaCutoff = normalizeZero(item.alphaCutoff),
                        repeatU = normalizeZero(item.repeatU),
                        repeatV = normalizeZero(item.repeatV),
                        offsetU = normalizeZero(item.offsetU),
                        offsetV = normalizeZero(item.offsetV),
                        cosRot = normalizeZero(item.cosRot),
                        sinRot = normalizeZero(item.sinRot),
                        baseKhr = item.baseKhr,
                    )
                } else {
                    UnmaskedShadowBatchKey(
                        mesh = item.mesh,
                        doubleSided = item.doubleSided,
                    )
                }
            var list = groups[key]
            if (list == null) {
                list = scratch.acquireGroupList()
                groups[key] = list
            }
            list += item
        }
        flushActiveProgram()
    }

    internal fun <T> sortOpaqueInPlace(items: MutableList<GlesDrawItem<T>>) {
        items.sortWith(OPAQUE_COMPARATOR)
    }

    internal fun <T> sortTransparentInPlace(items: MutableList<GlesDrawItem<T>>) {
        items.sortWith(TRANSPARENT_COMPARATOR)
    }

    /**
     * Returns `true` when [a] and [b] share the same primary opaque pass sort keys
     * (`resolveProgramId`, `isRigged`, `skeletonGroupKey`, `alphaCutoff > 0f`, and coarse
     * quantized depth bucket), allowing in-place replacement without re-sorting the opaque bucket.
     */
    internal fun <T> opaquePrimarySortKeyMatches(
        a: GlesDrawItem<T>,
        b: GlesDrawItem<T>,
    ): Boolean = resolveProgramId(a) == resolveProgramId(b) &&
        a.isRigged == b.isRigged &&
        a.skeletonGroupKey == b.skeletonGroupKey &&
        (a.alphaCutoff > 0f) == (b.alphaCutoff > 0f) &&
        quantizeOpaqueDepthBucket(a.distSq) == quantizeOpaqueDepthBucket(b.distSq)
}

/**
 * Pure-Kotlin color-space bridge between CPU draw items and OpenGL ES 3.0 / ES 2.0 shaders.
 *
 * Keeps [GlesDrawItem] backend-agnostic so [RetainedGlesDrawCache] stays valid across frames:
 * PBR faces store linear RGB (matching [LitMaterial.resolveLitColor]), non-PBR/jelly faces stay in
 * display-sRGB, and alpha stays linear on all paths. Display-space ES 2.0 shaders receive
 * CPU-encoded sRGB uniforms at upload time without adding fragment shader ALU transfer functions.
 */
object GlesPbrColorSpace {
    private val JELLY_TINT_SRGB = floatArrayOf(0.55f, 0.62f, 0.72f, 1f)
    private val DEFAULT_WHITE_RGBA = floatArrayOf(1f, 1f, 1f, 1f)

    fun resolveDrawColor(
        app: FaceAppearance?,
        pbr: ResolvedPbr?,
        isJelly: Boolean,
        legacyMaterial: LegacyMaterial? = null,
    ): FloatArray {
        if (isJelly) return JELLY_TINT_SRGB.copyOf()
        val effectivePbr = pbr ?: legacyMaterial?.toDielectricPbr()
        if (effectivePbr != null) {
            if (app != null) {
                return LitMaterial.resolveLitColor(app, effectivePbr)
            }
            val linearWhite = DynamicSH.srgbToLinear(1.0).toFloat()
            return floatArrayOf(
                linearWhite * effectivePbr.baseColor.getOrElse(0) { 1f },
                linearWhite * effectivePbr.baseColor.getOrElse(1) { 1f },
                linearWhite * effectivePbr.baseColor.getOrElse(2) { 1f },
                effectivePbr.baseColor.getOrElse(3) { 1f },
            )
        }
        val rgba = app?.color ?: DEFAULT_WHITE_RGBA
        return floatArrayOf(
            rgba.getOrElse(0) { 1f },
            rgba.getOrElse(1) { 1f },
            rgba.getOrElse(2) { 1f },
            rgba.getOrElse(3) { 1f },
        )
    }

    fun <T> resolveColorUniform(
        item: GlesDrawItem<T>,
        isEs3Shader: Boolean,
        outRgba: FloatArray,
    ) {
        if (!isEs3Shader && (item.isPbr || item.legacySpecularMode)) {
            outRgba[0] = linearChannelToSrgb(item.colorR)
            outRgba[1] = linearChannelToSrgb(item.colorG)
            outRgba[2] = linearChannelToSrgb(item.colorB)
        } else {
            outRgba[0] = item.colorR
            outRgba[1] = item.colorG
            outRgba[2] = item.colorB
        }
        outRgba[3] = item.colorA
    }

    fun <T> resolveEmissiveUniform(
        item: GlesDrawItem<T>,
        isEs3Shader: Boolean,
        outRgb: FloatArray,
    ) {
        if (!isEs3Shader && (item.emissiveR > 0f || item.emissiveG > 0f || item.emissiveB > 0f)) {
            outRgb[0] = linearChannelToSrgb(item.emissiveR)
            outRgb[1] = linearChannelToSrgb(item.emissiveG)
            outRgb[2] = linearChannelToSrgb(item.emissiveB)
        } else {
            outRgb[0] = item.emissiveR
            outRgb[1] = item.emissiveG
            outRgb[2] = item.emissiveB
        }
    }

    private fun linearChannelToSrgb(channel: Float): Float = if (!(channel > 0f)) 0f else DynamicSH.linearToSrgb(channel.toDouble()).toFloat()
}

/**
 * Rebinds or clears [oldGlId] across all diffuse and PBR texture slots in [items] in place,
 * keeping `textureFlipY`, `normalTexFlipY`, `mrTexFlipY`, and `emissiveTexFlipY` synchronized
 * with [replacementFlipY] on replacement and resetting matched flip flags to `false` on clear.
 *
 * Returns `true` if at least one item in [items] referenced [oldGlId].
 */
fun <T> rebindOrClearDrawItemsTexture(
    items: MutableList<GlesDrawItem<T>>,
    oldGlId: Int,
    replacementGlId: Int?,
    whiteTextureId: Int,
    replacementFlipY: Boolean = false,
    replacementIsSrgb: Boolean = false,
): Boolean {
    if (oldGlId == 0) return false
    val replacement = replacementGlId?.takeIf { it != 0 }
    if (replacement == oldGlId) return false
    var updated = false
    for (i in items.indices) {
        val item = items[i]
        val matchDiffuse = item.textureGlId == oldGlId
        val matchNormal = item.normalTexGlId == oldGlId
        val matchMr = item.mrTexGlId == oldGlId
        val matchEmissive = item.emissiveTexGlId == oldGlId
        val matchOcclusion = item.occlusionTexGlId == oldGlId
        val matchSpecular = item.specularTexGlId == oldGlId
        if (!matchDiffuse && !matchNormal && !matchMr && !matchEmissive && !matchOcclusion && !matchSpecular) continue
        updated = true
        items[i] =
            if (replacement != null) {
                item.copy(
                    textureGlId = if (matchDiffuse) replacement else item.textureGlId,
                    normalTexGlId = if (matchNormal) replacement else item.normalTexGlId,
                    mrTexGlId = if (matchMr) replacement else item.mrTexGlId,
                    emissiveTexGlId = if (matchEmissive) replacement else item.emissiveTexGlId,
                    occlusionTexGlId = if (matchOcclusion) replacement else item.occlusionTexGlId,
                    specularTexGlId = if (matchSpecular) replacement else item.specularTexGlId,
                    textureFlipY = if (matchDiffuse) replacementFlipY else item.textureFlipY,
                    normalTexFlipY = if (matchNormal) replacementFlipY else item.normalTexFlipY,
                    mrTexFlipY = if (matchMr) replacementFlipY else item.mrTexFlipY,
                    emissiveTexFlipY = if (matchEmissive) replacementFlipY else item.emissiveTexFlipY,
                    occlusionTexFlipY = if (matchOcclusion) replacementFlipY else item.occlusionTexFlipY,
                    specularTexFlipY = if (matchSpecular) replacementFlipY else item.specularTexFlipY,
                    textureIsSrgb = if (matchDiffuse) replacementIsSrgb else item.textureIsSrgb,
                    emissiveTexIsSrgb = if (matchEmissive) replacementIsSrgb else item.emissiveTexIsSrgb,
                    specularTexIsSrgb = if (matchSpecular) replacementIsSrgb else item.specularTexIsSrgb,
                )
            } else {
                item.copy(
                    textureGlId = if (matchDiffuse) whiteTextureId else item.textureGlId,
                    normalTexGlId = if (matchNormal) 0 else item.normalTexGlId,
                    mrTexGlId = if (matchMr) 0 else item.mrTexGlId,
                    emissiveTexGlId = if (matchEmissive) 0 else item.emissiveTexGlId,
                    occlusionTexGlId = if (matchOcclusion) 0 else item.occlusionTexGlId,
                    specularTexGlId = if (matchSpecular) 0 else item.specularTexGlId,
                    hasNormalMap = if (matchNormal) false else item.hasNormalMap,
                    hasMrMap = if (matchMr) false else item.hasMrMap,
                    hasEmissiveMap = if (matchEmissive) false else item.hasEmissiveMap,
                    hasOcclusionMap = if (matchOcclusion) false else item.hasOcclusionMap,
                    hasSpecularMap = if (matchSpecular) false else item.hasSpecularMap,
                    textureFlipY = if (matchDiffuse) false else item.textureFlipY,
                    normalTexFlipY = if (matchNormal) false else item.normalTexFlipY,
                    mrTexFlipY = if (matchMr) false else item.mrTexFlipY,
                    emissiveTexFlipY = if (matchEmissive) false else item.emissiveTexFlipY,
                    occlusionTexFlipY = if (matchOcclusion) false else item.occlusionTexFlipY,
                    specularTexFlipY = if (matchSpecular) false else item.specularTexFlipY,
                    textureIsSrgb = if (matchDiffuse) false else item.textureIsSrgb,
                    emissiveTexIsSrgb = if (matchEmissive) false else item.emissiveTexIsSrgb,
                    specularTexIsSrgb = if (matchSpecular) false else item.specularTexIsSrgb,
                    specularChannelMask = if (matchSpecular) SpecularChannelMode.MASK_NONE else item.specularChannelMask,
                )
            }
    }
    return updated
}

/**
 * Incrementally updates texture bindings on [items] in place for textures that finished uploading.
 *
 * - When [uploadedIds] is non-null, only slots whose tracked UUID is contained in [uploadedIds]
 *   are queried via [resolveBinding].
 * - When [uploadedIds] is `null` (used after predictive preload warmups where individual warmed
 *   UUIDs are not enumerated), only currently unbound slots (`textureGlId == whiteTextureId` or
 *   `isSilhouette` for diffuse; `0` for normal/MR/emissive) are queried via [resolveBinding].
 *
 * Returns a [GlesTextureRebindResult] indicating how many items changed, whether any item flipped
 * from opaque to transparent (`bucketChanged`), whether an opaque sort key (`alphaCutoff > 0f`)
 * changed, or whether a structural change (`isSilhouette`, `isFullyTransparent`, or
 * [GlesDiffuseAlphaPolicy.REBUILD_ON_ALPHA]) requires a full draw-list rebuild.
 */
fun <T> applyUploadedTexturesToDrawItems(
    items: MutableList<GlesDrawItem<T>>,
    uploadedIds: Set<UUID>?,
    whiteTextureId: Int = 0,
    resolveBinding: (UUID, GlesTextureSlot) -> GlesResolvedTextureBinding?,
    onGlIdBound: ((Int) -> Unit)? = null,
    onItemBecameTransparent: ((Long) -> Unit)? = null,
): GlesTextureRebindResult {
    if (items.isEmpty()) return GlesTextureRebindResult()
    if (uploadedIds != null && uploadedIds.isEmpty()) return GlesTextureRebindResult()

    var updatedCount = 0
    var requiresFullRebuild = false
    var bucketChanged = false
    var opaqueSortKeyChanged = false

    for (i in items.indices) {
        val item = items[i]
        val diffId = item.diffuseTextureId
        val normId = item.normalTextureId
        val mrId = item.mrTextureId
        val emisId = item.emissiveTextureId
        val occId = item.occlusionTextureId
        val specId = item.specularTextureId

        val checkDiffuse =
            diffId != null &&
                if (uploadedIds != null) {
                    diffId in uploadedIds
                } else {
                    item.textureGlId == whiteTextureId || item.isSilhouette
                }
        val checkNormal =
            normId != null &&
                if (uploadedIds != null) {
                    normId in uploadedIds
                } else {
                    item.normalTexGlId == 0
                }
        val checkMr =
            mrId != null &&
                if (uploadedIds != null) {
                    mrId in uploadedIds
                } else {
                    item.mrTexGlId == 0
                }
        val checkEmissive =
            emisId != null &&
                if (uploadedIds != null) {
                    emisId in uploadedIds
                } else {
                    item.emissiveTexGlId == 0
                }
        val checkOcclusion =
            occId != null &&
                if (uploadedIds != null) {
                    occId in uploadedIds
                } else {
                    item.occlusionTexGlId == 0
                }
        val checkSpecular =
            specId != null &&
                if (uploadedIds != null) {
                    specId in uploadedIds
                } else {
                    item.specularTexGlId == 0
                }

        if (!checkDiffuse && !checkNormal && !checkMr && !checkEmissive && !checkOcclusion && !checkSpecular) continue

        var newTexGlId = item.textureGlId
        var newTexFlipY = item.textureFlipY
        var newTexIsSrgb = item.textureIsSrgb
        var newColorR = item.colorR
        var newColorG = item.colorG
        var newColorB = item.colorB
        var newAlphaCutoff = item.alphaCutoff
        var newIsTransparent = item.isTransparent
        var newAvatarSkinSubsurface = item.avatarSkinSubsurface
        var newUsesAvatarPlaceholder = item.usesAvatarPlaceholderTint
        var newNormalGlId = item.normalTexGlId
        var newHasNormalMap = item.hasNormalMap
        var newNormalFlipY = item.normalTexFlipY
        var newMrGlId = item.mrTexGlId
        var newHasMrMap = item.hasMrMap
        var newMrFlipY = item.mrTexFlipY
        var newEmissiveGlId = item.emissiveTexGlId
        var newHasEmissiveMap = item.hasEmissiveMap
        var newEmissiveFlipY = item.emissiveTexFlipY
        var newEmissiveIsSrgb = item.emissiveTexIsSrgb
        var newOcclusionGlId = item.occlusionTexGlId
        var newHasOcclusionMap = item.hasOcclusionMap
        var newOcclusionFlipY = item.occlusionTexFlipY
        var newSpecularGlId = item.specularTexGlId
        var newHasSpecularMap = item.hasSpecularMap
        var newSpecularFlipY = item.specularTexFlipY
        var newSpecularIsSrgb = item.specularTexIsSrgb
        var newSpecularChannelMask = item.specularChannelMask
        var itemChanged = false

        if (checkDiffuse) {
            val binding = resolveBinding(diffId, GlesTextureSlot.DIFFUSE)
            if (binding != null && binding.glId != 0) {
                if (item.isSilhouette || binding.isFullyTransparent) {
                    requiresFullRebuild = true
                } else {
                    if (newTexGlId != binding.glId || newTexFlipY != binding.isTopDown || newTexIsSrgb != binding.isSrgb) {
                        newTexGlId = binding.glId
                        newTexFlipY = binding.isTopDown
                        newTexIsSrgb = binding.isSrgb
                        itemChanged = true
                    }
                    onGlIdBound?.invoke(binding.glId)
                    if (newUsesAvatarPlaceholder) {
                        newColorR = 1f
                        newColorG = 1f
                        newColorB = 1f
                        newUsesAvatarPlaceholder = false
                        itemChanged = true
                    }
                    if (binding.hasAlpha) {
                        when (item.diffuseAlphaPolicy) {
                            GlesDiffuseAlphaPolicy.FIXED -> Unit

                            GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA -> {
                                if (!newIsTransparent) {
                                    newIsTransparent = true
                                    newAvatarSkinSubsurface = false
                                    bucketChanged = true
                                    itemChanged = true
                                    onItemBecameTransparent?.invoke(item.localId)
                                }
                            }

                            GlesDiffuseAlphaPolicy.AVATAR_MASK_ON_ALPHA -> {
                                if (newAlphaCutoff <= 0f) {
                                    newAlphaCutoff = 0.5f
                                    opaqueSortKeyChanged = true
                                    itemChanged = true
                                }
                            }

                            GlesDiffuseAlphaPolicy.REBUILD_ON_ALPHA -> {
                                requiresFullRebuild = true
                            }
                        }
                    }
                }
            }
        }

        if (checkNormal) {
            val binding = resolveBinding(normId, GlesTextureSlot.NORMAL)
            if (binding != null && binding.glId != 0) {
                if (newNormalGlId != binding.glId || !newHasNormalMap || newNormalFlipY != binding.isTopDown) {
                    newNormalGlId = binding.glId
                    newHasNormalMap = true
                    newNormalFlipY = binding.isTopDown
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkMr) {
            val binding = resolveBinding(mrId, GlesTextureSlot.METALLIC_ROUGHNESS)
            if (binding != null && binding.glId != 0) {
                if (newMrGlId != binding.glId || !newHasMrMap || newMrFlipY != binding.isTopDown) {
                    newMrGlId = binding.glId
                    newHasMrMap = true
                    newMrFlipY = binding.isTopDown
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkEmissive) {
            val binding = resolveBinding(emisId, GlesTextureSlot.EMISSIVE)
            if (binding != null && binding.glId != 0) {
                if (
                    newEmissiveGlId != binding.glId ||
                    !newHasEmissiveMap ||
                    newEmissiveFlipY != binding.isTopDown ||
                    newEmissiveIsSrgb != binding.isSrgb
                ) {
                    newEmissiveGlId = binding.glId
                    newHasEmissiveMap = true
                    newEmissiveFlipY = binding.isTopDown
                    newEmissiveIsSrgb = binding.isSrgb
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkOcclusion) {
            val binding = resolveBinding(occId, GlesTextureSlot.OCCLUSION)
            if (binding != null && binding.glId != 0) {
                if (newOcclusionGlId != binding.glId || !newHasOcclusionMap || newOcclusionFlipY != binding.isTopDown) {
                    newOcclusionGlId = binding.glId
                    newHasOcclusionMap = true
                    newOcclusionFlipY = binding.isTopDown
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkSpecular) {
            val binding = resolveBinding(specId, GlesTextureSlot.SPECULAR)
            if (binding != null && binding.glId != 0) {
                val resolvedMask =
                    if (newSpecularChannelMask > 0.5f) {
                        newSpecularChannelMask
                    } else {
                        item.pendingSpecularChannelMask
                    }
                if (resolvedMask <= 0.5f) {
                    requiresFullRebuild = true
                } else {
                    if (
                        newSpecularGlId != binding.glId ||
                        !newHasSpecularMap ||
                        newSpecularFlipY != binding.isTopDown ||
                        newSpecularIsSrgb != binding.isSrgb ||
                        newSpecularChannelMask != resolvedMask
                    ) {
                        newSpecularGlId = binding.glId
                        newHasSpecularMap = true
                        newSpecularFlipY = binding.isTopDown
                        newSpecularIsSrgb = binding.isSrgb
                        newSpecularChannelMask = resolvedMask
                        itemChanged = true
                    }
                    onGlIdBound?.invoke(binding.glId)
                }
            }
        }

        if (itemChanged) {
            updatedCount++
            items[i] =
                item.copy(
                    textureGlId = newTexGlId,
                    colorR = newColorR,
                    colorG = newColorG,
                    colorB = newColorB,
                    alphaCutoff = newAlphaCutoff,
                    isTransparent = newIsTransparent,
                    avatarSkinSubsurface = newAvatarSkinSubsurface,
                    normalTexGlId = newNormalGlId,
                    mrTexGlId = newMrGlId,
                    emissiveTexGlId = newEmissiveGlId,
                    occlusionTexGlId = newOcclusionGlId,
                    specularTexGlId = newSpecularGlId,
                    hasNormalMap = newHasNormalMap,
                    hasMrMap = newHasMrMap,
                    hasEmissiveMap = newHasEmissiveMap,
                    hasOcclusionMap = newHasOcclusionMap,
                    hasSpecularMap = newHasSpecularMap,
                    textureFlipY = newTexFlipY,
                    normalTexFlipY = newNormalFlipY,
                    mrTexFlipY = newMrFlipY,
                    emissiveTexFlipY = newEmissiveFlipY,
                    occlusionTexFlipY = newOcclusionFlipY,
                    specularTexFlipY = newSpecularFlipY,
                    textureIsSrgb = newTexIsSrgb,
                    emissiveTexIsSrgb = newEmissiveIsSrgb,
                    specularTexIsSrgb = newSpecularIsSrgb,
                    specularChannelMask = newSpecularChannelMask,
                    usesAvatarPlaceholderTint = newUsesAvatarPlaceholder,
                )
        }
    }

    return GlesTextureRebindResult(
        updatedCount = updatedCount,
        requiresFullRebuild = requiresFullRebuild,
        bucketChanged = bucketChanged,
        opaqueSortKeyChanged = opaqueSortKeyChanged,
    )
}

/**
 * Reverse index mapping pending or preview world texture UUIDs to the region-local IDs of
 * drawn objects that depend on them.
 *
 * Intersecting newly uploaded texture UUIDs against this index ensures HUD, particle, and
 * unreferenced texture uploads perform zero draw-cache work while world uploads patch only
 * the K affected objects.
 */
class GlesPendingTextureIndex {
    private val textureToObjects = HashMap<UUID, HashSet<Long>>()
    private val objectToTextures = HashMap<Long, HashSet<UUID>>()
    private val recordedUploadedTextures = HashSet<UUID>()

    val isNotEmpty: Boolean
        get() = textureToObjects.isNotEmpty()

    val trackedTextureCount: Int
        get() = textureToObjects.size

    fun record(
        textureId: UUID,
        localId: Long,
    ) {
        val objSet = textureToObjects.getOrPut(textureId) { HashSet(4) }
        val _ = objSet.add(localId)
        val texSet = objectToTextures.getOrPut(localId) { HashSet(4) }
        val _ = texSet.add(textureId)
    }

    fun clearObject(localId: Long) {
        val texSet = objectToTextures.remove(localId) ?: return
        for (texId in texSet) {
            val objSet = textureToObjects[texId] ?: continue
            val _ = objSet.remove(localId)
            if (objSet.isEmpty()) {
                val _ = textureToObjects.remove(texId)
            }
        }
    }

    fun clear() {
        textureToObjects.clear()
        objectToTextures.clear()
        recordedUploadedTextures.clear()
    }

    /**
     * Record a successful asset upload regardless of which renderer pass triggered it.
     * Only remember textures currently awaited by retained draw items; unrelated uploads
     * need no object patch and cannot grow this set.
     */
    fun recordUploadedTexture(textureId: UUID) {
        if (textureId in textureToObjects) {
            val _ = recordedUploadedTextures.add(textureId)
        }
    }

    /** Consume pending upload notifications once, after their GPU uploads have completed. */
    fun collectRecordedUploads(outLocalIds: MutableSet<Long>): Boolean {
        val matched = collectAffectedObjects(recordedUploadedTextures, outLocalIds)
        recordedUploadedTextures.clear()
        return matched
    }

    /**
     * Collects all object `localId`s affected by any texture UUID in [uploadedIds] into
     * [outLocalIds]. Returns `true` if at least one object was matched.
     */
    fun collectAffectedObjects(
        uploadedIds: Set<UUID>,
        outLocalIds: MutableSet<Long>,
    ): Boolean {
        if (uploadedIds.isEmpty() || textureToObjects.isEmpty()) return false
        var matched = false
        for (texId in uploadedIds) {
            val objSet = textureToObjects[texId] ?: continue
            for (localId in objSet) {
                val _ = outLocalIds.add(localId)
                matched = true
            }
        }
        return matched
    }
}

/**
 * Replaces all entries for [localId] inside a flat [scratchItems] build list with [newItems].
 * Used during a single-pass rebuild when foreground post-uploads finish mid-rebuild so only the
 * affected objects are rebuilt instead of running `buildDrawItems` a second time.
 */
fun <T> spliceObjectItemsInScratch(
    scratchItems: MutableList<GlesDrawItem<T>>,
    localId: Long,
    newItems: List<GlesDrawItem<T>>,
) {
    var writeIdx = 0
    for (readIdx in scratchItems.indices) {
        val item = scratchItems[readIdx]
        if (item.localId != localId) {
            if (writeIdx != readIdx) {
                scratchItems[writeIdx] = item
            }
            writeIdx++
        }
    }
    for (trimIdx in scratchItems.size - 1 downTo writeIdx) {
        val _ = scratchItems.removeAt(trimIdx)
    }
    for (i in newItems.indices) {
        val _ = scratchItems.add(newItems[i])
    }
}

/**
 * Retained dirty-invalidated draw-list cache that decouples cheap in-place camera-distance
 * re-sorting from full `GlesDrawItem` reconstruction:
 * - Fine tier ([cameraCellMeters], default 0.5 m): updates `distSq` and re-sorts transparent
 *   faces back-to-front in place without invoking `builder`.
 * - Medium tier ([opaqueResortDistanceMeters], default 4.0 m): updates `distSq` and re-sorts
 *   opaque faces front-to-back (early-Z) in place without invoking `builder`.
 * - Coarse tier ([fullRebuildDistanceMeters], default 8.0 m): triggers a full `builder` rebuild
 *   to refresh distance-based texture LOD and secondary material map bindings.
 */
class RetainedGlesDrawCache<T>(
    private val cameraCellMeters: Float = DEFAULT_CAMERA_CELL_METERS,
    private val opaqueResortDistanceMeters: Float = DEFAULT_OPAQUE_RESORT_METERS,
    private val fullRebuildDistanceMeters: Float = DEFAULT_FULL_REBUILD_METERS,
) {
    private var cachedBuckets: GlesDrawListBuckets<T>? = null
    private var cachedOpaque: MutableList<GlesDrawItem<T>>? = null
    private var cachedTransparent: MutableList<GlesDrawItem<T>>? = null
    private var cachedOpaqueBatches: MutableList<GlesInstanceBatch<T>>? = null
    private val referencedTextureIdCounts = HashMap<Int, Int>()
    private val referencedTextureUuids = HashSet<UUID>()
    private var lastSceneVersion: Long = -1L
    private var lastGlowOn: Boolean = true
    private var lastCamCellX: Int = Int.MIN_VALUE
    private var lastCamCellY: Int = Int.MIN_VALUE
    private var lastCamCellZ: Int = Int.MIN_VALUE
    private var lastOpaqueSortCamX: Float = Float.NaN
    private var lastOpaqueSortCamY: Float = Float.NaN
    private var lastOpaqueSortCamZ: Float = Float.NaN
    private var lastRebuildCamX: Float = Float.NaN
    private var lastRebuildCamY: Float = Float.NaN
    private var lastRebuildCamZ: Float = Float.NaN
    private val invalidationEpoch = AtomicLong(1L)

    @Volatile private var lastBuiltEpoch: Long = 0L
    private var transparentResortPending: Boolean = false

    var reuseHits: Long = 0L
        private set
    var distanceResortHits: Long = 0L
        private set
    var transparentResortCount: Long = 0L
        private set
    var opaqueResortCount: Long = 0L
        private set
    var rebuildCount: Long = 0L
        private set
    var objectPatchCount: Long = 0L
        private set

    internal val isDirty: Boolean
        get() = invalidationEpoch.get() != lastBuiltEpoch

    internal val isTransparentSortDirty: Boolean
        get() = transparentResortPending

    internal fun isTextureReferenced(glId: Int): Boolean = referencedTextureIdCounts.containsKey(glId)

    internal fun isTextureUuidReferenced(id: UUID): Boolean = referencedTextureUuids.contains(id)

    fun invalidate() {
        val _ = invalidationEpoch.incrementAndGet()
    }

    /**
     * Marks cached transparent draw items as needing an in-place distance update and back-to-front
     * re-sort on the next [getOrRebuild] call without triggering a full draw-list rebuild.
     */
    fun invalidateTransparentSort() {
        transparentResortPending = true
    }

    /**
     * Synchronously rebinds or clears [oldGlId] in cached draw buckets before the GL texture
     * handle is deleted.
     *
     * - If [oldGlId] is not referenced by any cached draw item, this is an O(1) no-op and [dirty]
     *   remains unchanged.
     * - If [replacementGlId] is non-zero (preview-mip promotion or media replacement), matching
     *   diffuse and PBR texture handles and their flip-Y flags are rebound in place to
     *   [replacementFlipY] without invalidating the cache.
     * - If [replacementGlId] is `null` or `0` (LRU eviction or media pruning), matching diffuse
     *   handles fall back to [whiteTextureId], matching PBR map handles reset to `0` with their
     *   corresponding map flags and flip-Y flags cleared to `false`, and the cache is marked dirty
     *   so the next frame rebuilds.
     */
    fun onBeforeDestroyTexture(
        oldGlId: Int,
        replacementGlId: Int?,
        whiteTextureId: Int,
        replacementFlipY: Boolean = false,
        replacementIsSrgb: Boolean = false,
    ) {
        if (oldGlId == 0 || !referencedTextureIdCounts.containsKey(oldGlId)) return
        val replacement = replacementGlId?.takeIf { it != 0 }
        if (replacement == oldGlId) return

        var matched = false
        cachedOpaque?.let { opaque ->
            if (rebindOrClearDrawItemsTexture(opaque, oldGlId, replacement, whiteTextureId, replacementFlipY, replacementIsSrgb)) {
                matched = true
                refreshOpaqueBatchesInPlace(opaque)
            }
        }
        cachedTransparent?.let { transparent ->
            if (rebindOrClearDrawItemsTexture(transparent, oldGlId, replacement, whiteTextureId, replacementFlipY, replacementIsSrgb)) {
                matched = true
            }
        }

        val oldCount = referencedTextureIdCounts.remove(oldGlId) ?: 0
        if (!matched) return

        if (replacement != null) {
            incrementTextureRef(replacement, oldCount.coerceAtLeast(1))
        } else {
            if (whiteTextureId != 0) {
                incrementTextureRef(whiteTextureId, oldCount.coerceAtLeast(1))
            }
            invalidate()
        }
    }

    /**
     * Incrementally replaces only the draw items belonging to [localId] inside the cached opaque
     * and transparent buckets without triggering a full-scene rebuild.
     *
     * - Returns `false` if the cache is currently empty or dirty (caller relies on [getOrRebuild]).
     * - When the object's items remain in the same bucket(s) with matching counts and primary sort
     *   keys, replaces items in place without re-sorting.
     * - When items change bucket (e.g. opaque -> transparent via `AlphaResolver.resolve`), change
     *   count (e.g. face hidden or silhouette added/removed), or change primary sort keys, updates
     *   and re-sorts only the affected bucket(s).
     * - Maintains [referencedTextureIdCounts] and [referencedTextureUuids] so
     *   [onBeforeDestroyTexture] eviction safety remains exact.
     */
    fun replaceObjectItems(
        localId: Long,
        newItems: List<GlesDrawItem<T>>,
    ): Boolean {
        if (isDirty || cachedBuckets == null) return false
        val opaque = cachedOpaque ?: return false
        val transparent = cachedTransparent ?: return false

        val newOpaque = ArrayList<GlesDrawItem<T>>(newItems.size)
        val newTransparent = ArrayList<GlesDrawItem<T>>(newItems.size)
        for (i in newItems.indices) {
            val item = newItems[i]
            if (item.isTransparent) {
                val _ = newTransparent.add(item)
            } else {
                val _ = newOpaque.add(item)
            }
        }

        // Fast-check existing counts and indices for localId in opaque & transparent buckets.
        var oldOpaqueCount = 0
        for (i in opaque.indices) {
            if (opaque[i].localId == localId) oldOpaqueCount++
        }
        var oldTransparentCount = 0
        for (i in transparent.indices) {
            if (transparent[i].localId == localId) oldTransparentCount++
        }

        // Update opaque bucket.
        if (oldOpaqueCount == newOpaque.size) {
            if (oldOpaqueCount > 0) {
                var sortKeyChanged = false
                var newIdx = 0
                for (i in opaque.indices) {
                    val old = opaque[i]
                    if (old.localId != localId) continue
                    val replacement = newOpaque[newIdx++]
                    if (!GlesDrawListPlanner.opaquePrimarySortKeyMatches(old, replacement)) {
                        sortKeyChanged = true
                    }
                    decrementItemTextureRefs(old)
                    incrementItemTextureRefs(replacement)
                    opaque[i] = replacement
                }
                if (sortKeyChanged) {
                    GlesDrawListPlanner.sortOpaqueInPlace(opaque)
                }
            }
        } else {
            if (oldOpaqueCount > 0) {
                var writeIdx = 0
                for (readIdx in opaque.indices) {
                    val item = opaque[readIdx]
                    if (item.localId == localId) {
                        decrementItemTextureRefs(item)
                    } else {
                        if (writeIdx != readIdx) {
                            opaque[writeIdx] = item
                        }
                        writeIdx++
                    }
                }
                for (trimIdx in opaque.size - 1 downTo writeIdx) {
                    val _ = opaque.removeAt(trimIdx)
                }
            }
            for (i in newOpaque.indices) {
                val item = newOpaque[i]
                incrementItemTextureRefs(item)
                val _ = opaque.add(item)
            }
            if (newOpaque.isNotEmpty() && opaque.size > 1) {
                GlesDrawListPlanner.sortOpaqueInPlace(opaque)
            }
        }

        // Update transparent bucket.
        if (oldTransparentCount == newTransparent.size) {
            if (oldTransparentCount > 0) {
                var distChanged = false
                var newIdx = 0
                for (i in transparent.indices) {
                    val old = transparent[i]
                    if (old.localId != localId) continue
                    val replacement = newTransparent[newIdx++]
                    if (old.distSq != replacement.distSq) {
                        distChanged = true
                    }
                    decrementItemTextureRefs(old)
                    incrementItemTextureRefs(replacement)
                    transparent[i] = replacement
                }
                if (distChanged && transparent.size > 1) {
                    GlesDrawListPlanner.sortTransparentInPlace(transparent)
                }
            }
        } else {
            if (oldTransparentCount > 0) {
                var writeIdx = 0
                for (readIdx in transparent.indices) {
                    val item = transparent[readIdx]
                    if (item.localId == localId) {
                        decrementItemTextureRefs(item)
                    } else {
                        if (writeIdx != readIdx) {
                            transparent[writeIdx] = item
                        }
                        writeIdx++
                    }
                }
                for (trimIdx in transparent.size - 1 downTo writeIdx) {
                    val _ = transparent.removeAt(trimIdx)
                }
            }
            for (i in newTransparent.indices) {
                val item = newTransparent[i]
                incrementItemTextureRefs(item)
                val _ = transparent.add(item)
            }
            if (newTransparent.isNotEmpty() && transparent.size > 1) {
                GlesDrawListPlanner.sortTransparentInPlace(transparent)
            }
        }

        if (oldOpaqueCount > 0 || newOpaque.isNotEmpty()) {
            refreshOpaqueBatchesInPlace(opaque)
        }
        objectPatchCount++
        return true
    }

    /**
     * Scans currently unbound texture slots in cached draw buckets and binds any that became
     * resident (e.g. after predictive preload warmup) without invalidating the draw list.
     *
     * Returns `true` only when a structural change requires a full rebuild.
     */
    fun rebindPendingResidentTextures(
        whiteTextureId: Int,
        resolveBinding: (UUID, GlesTextureSlot) -> GlesResolvedTextureBinding?,
        onItemBecameTransparent: ((Long) -> Unit)? = null,
    ): Boolean {
        if (isDirty || cachedBuckets == null || referencedTextureUuids.isEmpty()) {
            return false
        }
        return applyIncrementalTextureUpdates(
            uploadedIds = null,
            whiteTextureId = whiteTextureId,
            resolveBinding = resolveBinding,
            onItemBecameTransparent = onItemBecameTransparent,
        )
    }

    private fun applyIncrementalTextureUpdates(
        uploadedIds: Set<UUID>?,
        whiteTextureId: Int,
        resolveBinding: (UUID, GlesTextureSlot) -> GlesResolvedTextureBinding?,
        onItemBecameTransparent: ((Long) -> Unit)?,
    ): Boolean {
        val opaque = cachedOpaque
        val transparent = cachedTransparent
        val recordGlId: (Int) -> Unit = { glId ->
            if (glId != 0) {
                incrementTextureRef(glId, 1)
            }
        }
        var requiresFullRebuild = false
        var opaqueSortKeyChanged = false
        var opaqueUpdated = false
        var movedToTransparent = false

        if (transparent != null && transparent.isNotEmpty()) {
            val res =
                applyUploadedTexturesToDrawItems(
                    items = transparent,
                    uploadedIds = uploadedIds,
                    whiteTextureId = whiteTextureId,
                    resolveBinding = resolveBinding,
                    onGlIdBound = recordGlId,
                    onItemBecameTransparent = onItemBecameTransparent,
                )
            if (res.requiresFullRebuild) requiresFullRebuild = true
        }

        if (opaque != null && opaque.isNotEmpty()) {
            val res =
                applyUploadedTexturesToDrawItems(
                    items = opaque,
                    uploadedIds = uploadedIds,
                    whiteTextureId = whiteTextureId,
                    resolveBinding = resolveBinding,
                    onGlIdBound = recordGlId,
                    onItemBecameTransparent = onItemBecameTransparent,
                )
            if (res.requiresFullRebuild) requiresFullRebuild = true
            if (res.opaqueSortKeyChanged) opaqueSortKeyChanged = true
            if (res.updatedCount > 0) opaqueUpdated = true
            if (res.bucketChanged) {
                if (transparent != null) {
                    var writeIdx = 0
                    for (readIdx in opaque.indices) {
                        val item = opaque[readIdx]
                        if (item.isTransparent) {
                            transparent += item
                            movedToTransparent = true
                        } else {
                            if (writeIdx != readIdx) {
                                opaque[writeIdx] = item
                            }
                            writeIdx++
                        }
                    }
                    for (trimIdx in opaque.size - 1 downTo writeIdx) {
                        val _ = opaque.removeAt(trimIdx)
                    }
                } else {
                    requiresFullRebuild = true
                }
            }
        }

        if (movedToTransparent && transparent != null && transparent.isNotEmpty()) {
            GlesDrawListPlanner.sortTransparentInPlace(transparent)
            transparentResortPending = true
        }
        if (opaqueSortKeyChanged && opaque != null && opaque.isNotEmpty()) {
            GlesDrawListPlanner.sortOpaqueInPlace(opaque)
        }
        if (opaque != null && (opaqueSortKeyChanged || movedToTransparent || opaqueUpdated)) {
            refreshOpaqueBatchesInPlace(opaque)
        }
        return requiresFullRebuild
    }

    fun getOrRebuild(
        sceneVersion: Long,
        glowOn: Boolean,
        camX: Float,
        camY: Float,
        camZ: Float,
        hasPendingTextures: Boolean,
        builder: () -> List<GlesDrawItem<T>>,
    ): GlesDrawListBuckets<T> {
        val cellSize =
            if (cameraCellMeters.isFinite()) cameraCellMeters.coerceAtLeast(0.1f) else DEFAULT_CAMERA_CELL_METERS
        val cx = kotlin.math.floor((camX / cellSize).toDouble()).toInt()
        val cy = kotlin.math.floor((camY / cellSize).toDouble()).toInt()
        val cz = kotlin.math.floor((camZ / cellSize).toDouble()).toInt()

        val coarseThreshold =
            if (fullRebuildDistanceMeters.isFinite()) {
                fullRebuildDistanceMeters.coerceAtLeast(0.1f)
            } else {
                DEFAULT_FULL_REBUILD_METERS
            }
        val coarseThresholdSq = coarseThreshold * coarseThreshold
        val rebuildDx = camX - lastRebuildCamX
        val rebuildDy = camY - lastRebuildCamY
        val rebuildDz = camZ - lastRebuildCamZ
        val rebuildDistSq = rebuildDx * rebuildDx + rebuildDy * rebuildDy + rebuildDz * rebuildDz

        val existing = cachedBuckets
        if (!isDirty &&
            existing != null &&
            !hasPendingTextures &&
            sceneVersion == lastSceneVersion &&
            glowOn == lastGlowOn &&
            rebuildDistSq < coarseThresholdSq
        ) {
            val fineCellChanged = cx != lastCamCellX || cy != lastCamCellY || cz != lastCamCellZ
            val opaqueThreshold =
                if (opaqueResortDistanceMeters.isFinite()) {
                    opaqueResortDistanceMeters.coerceAtLeast(0.1f)
                } else {
                    DEFAULT_OPAQUE_RESORT_METERS
                }
            val opaqueThresholdSq = opaqueThreshold * opaqueThreshold
            val opaqueDx = camX - lastOpaqueSortCamX
            val opaqueDy = camY - lastOpaqueSortCamY
            val opaqueDz = camZ - lastOpaqueSortCamZ
            val opaqueDistSq = opaqueDx * opaqueDx + opaqueDy * opaqueDy + opaqueDz * opaqueDz
            val mediumThresholdReached = !(opaqueDistSq < opaqueThresholdSq)

            var resorted = false
            val transparent = cachedTransparent
            if (fineCellChanged || transparentResortPending) {
                if (transparent != null && transparent.isNotEmpty()) {
                    updateDistancesInPlace(transparent, camX, camY, camZ)
                    GlesDrawListPlanner.sortTransparentInPlace(transparent)
                    transparentResortCount++
                    resorted = true
                }
                lastCamCellX = cx
                lastCamCellY = cy
                lastCamCellZ = cz
                transparentResortPending = false
            }

            if (mediumThresholdReached) {
                val opaque = cachedOpaque
                if (opaque != null && opaque.isNotEmpty()) {
                    updateDistancesInPlace(opaque, camX, camY, camZ)
                    GlesDrawListPlanner.sortOpaqueInPlace(opaque)
                    refreshOpaqueBatchesInPlace(opaque)
                    opaqueResortCount++
                    resorted = true
                }
                lastOpaqueSortCamX = camX
                lastOpaqueSortCamY = camY
                lastOpaqueSortCamZ = camZ
            }

            if (resorted) {
                distanceResortHits++
            } else {
                reuseHits++
            }
            return existing
        }

        val buildEpoch = invalidationEpoch.get()
        val items = builder()
        val planned = GlesDrawListPlanner.planDrawLists(items)
        cachedBuckets = planned
        cachedOpaque = planned.opaque as? MutableList<GlesDrawItem<T>>
        cachedTransparent = planned.transparent as? MutableList<GlesDrawItem<T>>
        cachedOpaqueBatches = planned.opaqueBatches as? MutableList<GlesInstanceBatch<T>>
        rebuildReferencedTextureIds(planned)
        lastSceneVersion = sceneVersion
        lastGlowOn = glowOn
        lastCamCellX = cx
        lastCamCellY = cy
        lastCamCellZ = cz
        lastOpaqueSortCamX = camX
        lastOpaqueSortCamY = camY
        lastOpaqueSortCamZ = camZ
        lastRebuildCamX = camX
        lastRebuildCamY = camY
        lastRebuildCamZ = camZ
        lastBuiltEpoch = if (hasPendingTextures) buildEpoch - 1L else buildEpoch
        transparentResortPending = false
        rebuildCount++
        return planned
    }

    private fun refreshOpaqueBatchesInPlace(opaque: List<GlesDrawItem<T>>) {
        val batches = cachedOpaqueBatches
        if (batches != null) {
            batches.clear()
            val _ = batches.addAll(GlesDrawListPlanner.planOpaqueInstanceBatches(opaque))
        }
    }

    fun clear() {
        cachedBuckets = null
        cachedOpaque = null
        cachedTransparent = null
        cachedOpaqueBatches = null
        referencedTextureIdCounts.clear()
        referencedTextureUuids.clear()
        lastSceneVersion = -1L
        lastCamCellX = Int.MIN_VALUE
        lastCamCellY = Int.MIN_VALUE
        lastCamCellZ = Int.MIN_VALUE
        lastOpaqueSortCamX = Float.NaN
        lastOpaqueSortCamY = Float.NaN
        lastOpaqueSortCamZ = Float.NaN
        lastRebuildCamX = Float.NaN
        lastRebuildCamY = Float.NaN
        lastRebuildCamZ = Float.NaN
        invalidate()
        transparentResortPending = false
    }

    private fun updateDistancesInPlace(
        items: MutableList<GlesDrawItem<T>>,
        camX: Float,
        camY: Float,
        camZ: Float,
    ) {
        for (i in items.indices) {
            val item = items[i]
            if (item.modelMatrix.size >= 16) {
                item.distSq = computeGlesDrawItemDistSq(item, camX, camY, camZ)
            }
        }
    }

    private fun rebuildReferencedTextureIds(buckets: GlesDrawListBuckets<T>) {
        referencedTextureIdCounts.clear()
        referencedTextureUuids.clear()
        recordTextureIds(buckets.opaque)
        recordTextureIds(buckets.transparent)
    }

    private fun recordTextureIds(items: List<GlesDrawItem<T>>) {
        for (i in items.indices) {
            incrementItemTextureRefs(items[i])
        }
    }

    private fun incrementItemTextureRefs(item: GlesDrawItem<T>) {
        if (item.textureGlId != 0) incrementTextureRef(item.textureGlId, 1)
        if (item.normalTexGlId != 0) incrementTextureRef(item.normalTexGlId, 1)
        if (item.mrTexGlId != 0) incrementTextureRef(item.mrTexGlId, 1)
        if (item.emissiveTexGlId != 0) incrementTextureRef(item.emissiveTexGlId, 1)
        if (item.occlusionTexGlId != 0) incrementTextureRef(item.occlusionTexGlId, 1)
        if (item.specularTexGlId != 0) incrementTextureRef(item.specularTexGlId, 1)
        item.diffuseTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.normalTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.mrTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.emissiveTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.occlusionTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.specularTextureId?.let { val _ = referencedTextureUuids.add(it) }
    }

    private fun decrementItemTextureRefs(item: GlesDrawItem<T>) {
        if (item.textureGlId != 0) decrementTextureRef(item.textureGlId)
        if (item.normalTexGlId != 0) decrementTextureRef(item.normalTexGlId)
        if (item.mrTexGlId != 0) decrementTextureRef(item.mrTexGlId)
        if (item.emissiveTexGlId != 0) decrementTextureRef(item.emissiveTexGlId)
        if (item.occlusionTexGlId != 0) decrementTextureRef(item.occlusionTexGlId)
        if (item.specularTexGlId != 0) decrementTextureRef(item.specularTexGlId)
    }

    private fun incrementTextureRef(
        glId: Int,
        delta: Int,
    ) {
        if (glId == 0 || delta <= 0) return
        referencedTextureIdCounts[glId] = (referencedTextureIdCounts[glId] ?: 0) + delta
    }

    private fun decrementTextureRef(glId: Int) {
        if (glId == 0) return
        val current = referencedTextureIdCounts[glId] ?: return
        if (current <= 1) {
            val _ = referencedTextureIdCounts.remove(glId)
        } else {
            referencedTextureIdCounts[glId] = current - 1
        }
    }

    companion object {
        const val DEFAULT_CAMERA_CELL_METERS = 0.5f
        const val DEFAULT_OPAQUE_RESORT_METERS = 4.0f
        const val DEFAULT_FULL_REBUILD_METERS = 8.0f
    }
}

private val GLES_IDENTITY_TEXTURE_TRANSFORM = TextureTransform()

/**
 * Resolve the effective ambient-occlusion texture UUID for a GLES draw item on ES 3.0.
 *
 * Returns `null` on ES 2.0, for ARC JellyDolls, or when no explicit glTF 2.0 PBR material is
 * present. Resolves Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels through
 * [AvatarAppearanceResolver.resolveSecondaryTexture] when the face belongs to an avatar attachment.
 */
internal fun resolveGlesOcclusionTextureId(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    mediaTextureId: UUID? = null,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): UUID? {
    if (!isEs3 || isJelly || pbr == null) return null
    val rawOcclusionId = effectiveSlotTexture(pbr, TextureSlot.OCCLUSION, mediaTextureId)
    return AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawOcclusionId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
}

/**
 * Resolve the effective glTF `KHR_materials_specular` packed RGBA texture UUID for a GLES draw item
 * on ES 3.0.
 *
 * Returns `null` on ES 2.0, for ARC JellyDolls, or when no explicit glTF 2.0 PBR material is
 * present. Resolves Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels through
 * [AvatarAppearanceResolver.resolveSecondaryTexture] when the face belongs to an avatar attachment.
 */
internal fun resolveGlesSpecularTextureId(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    mediaTextureId: UUID? = null,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): UUID? {
    if (!isEs3 || isJelly || pbr == null) return null
    val rawSpecularId = effectiveSlotTexture(pbr, TextureSlot.SPECULAR, mediaTextureId)
    return AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawSpecularId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
}

/**
 * Resolve the 3-mode `uPbrMapFlags.w` occlusion selector for a GLES draw item, matching
 * Filament's [LitMaterial.resolveOcclusionMode]:
 * - [LitMaterial.OCCLUSION_MODE_NONE] (`0f`): no occlusion map, legacy specular, or zero strength.
 * - [LitMaterial.OCCLUSION_MODE_PACKED_ORM] (`1f`): occlusion shares the bound MR texture and KHR transform.
 * - [LitMaterial.OCCLUSION_MODE_SEPARATE] (`2f`): standalone or separately transformed occlusion map on unit 8.
 */
internal fun resolveGlesOcclusionMode(item: GlesDrawItem<*>): Float = LitMaterial.resolveOcclusionMode(
    hasLegacySpecular = item.legacySpecularMode,
    occlusionStrength = item.occlusionStrength,
    mrNative = if (item.hasMrMap && item.mrTexGlId != 0) item.mrTexGlId.toLong() else 0L,
    khrMr = item.mrKhr ?: GLES_IDENTITY_TEXTURE_TRANSFORM,
    occlusionNative = if (item.hasOcclusionMap && item.occlusionTexGlId != 0) item.occlusionTexGlId.toLong() else 0L,
    khrOcclusion = item.occlusionKhr ?: GLES_IDENTITY_TEXTURE_TRANSFORM,
)

/**
 * Pure-Kotlin resolved PBR / legacy `RenderMaterials` parameters for one GLES world face.
 */
internal data class GlesResolvedFaceMaterial(
    val effectivePbr: ResolvedPbr? = null,
    val isPbr: Boolean = false,
    val metallic: Float = 0f,
    val roughness: Float = 0.85f,
    val emissiveR: Float = 0f,
    val emissiveG: Float = 0f,
    val emissiveB: Float = 0f,
    val normalScale: Float = 1f,
    val occlusionStrength: Float = 0f,
    val ior: Float = app.linkpoint.core.scene.GltfMaterial.DEFAULT_IOR,
    val specularFactor: Float = 1f,
    val specularColorR: Float = 1f,
    val specularColorG: Float = 1f,
    val specularColorB: Float = 1f,
    val clearcoatFactor: Float = 0f,
    val clearcoatRoughnessFactor: Float = 0f,
    val sheenColorR: Float = 0f,
    val sheenColorG: Float = 0f,
    val sheenColorB: Float = 0f,
    val sheenRoughnessFactor: Float = 0f,
    val specularChannelMask: Float = SpecularChannelMode.MASK_NONE,
    val doubleSided: Boolean = false,
    val baseKhr: TextureTransform? = null,
    val normalKhr: TextureTransform? = null,
    val mrKhr: TextureTransform? = null,
    val emissiveKhr: TextureTransform? = null,
    val occlusionKhr: TextureTransform? = null,
    val specularKhr: TextureTransform? = null,
    val legacySpecularMode: Boolean = false,
    val legacyNormalUv: Boolean = false,
    val emissiveMask: Boolean = false,
    val specColorR: Float = 1f,
    val specColorG: Float = 1f,
    val specColorB: Float = 1f,
    val specExp: Float = 0f,
    val envIntensity: Float = 0f,
)

/**
 * Resolve effective PBR and legacy Blinn-Phong `RenderMaterials` parameters for one GLES face.
 *
 * Strict precedence:
 * 1. ARC JellyDolls (`isJelly == true`) suppress all PBR, legacy specular, and emissive-mask routing.
 * 2. Explicit glTF 2.0 PBR material or `0x4175` override ([pbr]) ignores all legacy fields.
 * 3. Non-jelly legacy `RenderMaterials` ([legacyMaterial]) converts via [LegacyMaterial.toDielectricPbr]
 *    and routes `normTransform` into `normalKhr`, `specTransform` into `mrKhr`, and specular/emissive
 *    mode flags via Filament's shared resolution helpers.
 * 4. When [pbrMaterialsEnabled] is `true`, non-jelly legacy `FaceAppearance` [shininess] (`1..3`) or
 *    [bumpiness] (`1..17`) routes through the existing dielectric PBR path (`metallic = 0.0f`,
 *    bounded roughness from [LegacySurfaceMaterial]).
 * 5. Plain non-material faces (and legacy shininess/bumpiness faces when [pbrMaterialsEnabled] is
 *    `false`) remain on the non-PBR path.
 */
internal fun resolveGlesFaceMaterial(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    isJelly: Boolean,
    shininess: Int = 0,
    bumpiness: Int = 0,
    pbrMaterialsEnabled: Boolean = true,
    allowClearcoatSheen: Boolean = true,
): GlesResolvedFaceMaterial {
    if (isJelly) return GlesResolvedFaceMaterial()
    val maskedShininess = LegacySurfaceMaterial.normalizedShininess(shininess)
    val hasLegacyBump = LegacySurfaceMaterial.isSupportedBump(bumpiness)
    val legacySurfaceFallbackPbr =
        if (pbrMaterialsEnabled && pbr == null && legacyMaterial == null && (maskedShininess != 0 || hasLegacyBump)) {
            LegacySurfaceMaterial.toDielectricPbr(maskedShininess, includeNone = true)
        } else {
            null
        }
    val effectivePbr = pbr ?: legacyMaterial?.toDielectricPbr() ?: legacySurfaceFallbackPbr
    val legacySpecularMode = resolveLegacySpecularMode(pbr, legacyMaterial, hud = false)
    val legacyNormalUv = resolveLegacyNormalUv(pbr, legacyMaterial, hud = false)
    val emissiveMask = resolveDiffuseAlphaEmissiveMask(pbr, legacyMaterial, hud = false)
    val legacySpec = if (legacySpecularMode) effectivePbr?.legacySpecular else null
    val resolvedEmissive = effectivePbr?.let { LitMaterial.resolveLitEmissive(it) }
    val enableLayeredPbr = !legacySpecularMode && allowClearcoatSheen
    return GlesResolvedFaceMaterial(
        effectivePbr = effectivePbr,
        isPbr = effectivePbr != null,
        metallic = effectivePbr?.metallic ?: 0f,
        roughness = effectivePbr?.roughness ?: 0.85f,
        emissiveR = resolvedEmissive?.get(0) ?: 0f,
        emissiveG = resolvedEmissive?.get(1) ?: 0f,
        emissiveB = resolvedEmissive?.get(2) ?: 0f,
        normalScale = effectivePbr?.normalScale ?: 1f,
        occlusionStrength = effectivePbr?.occlusionStrength ?: 0f,
        ior = effectivePbr?.ior ?: app.linkpoint.core.scene.GltfMaterial.DEFAULT_IOR,
        specularFactor = effectivePbr?.specularFactor ?: 1f,
        specularColorR = effectivePbr?.specularColorFactor?.getOrElse(0) { 1f } ?: 1f,
        specularColorG = effectivePbr?.specularColorFactor?.getOrElse(1) { 1f } ?: 1f,
        specularColorB = effectivePbr?.specularColorFactor?.getOrElse(2) { 1f } ?: 1f,
        clearcoatFactor = if (enableLayeredPbr) (effectivePbr?.clearcoatFactor ?: 0f).coerceIn(0f, 1f) else 0f,
        clearcoatRoughnessFactor = if (enableLayeredPbr) (effectivePbr?.clearcoatRoughnessFactor ?: 0f).coerceIn(0f, 1f) else 0f,
        sheenColorR = if (enableLayeredPbr) (effectivePbr?.sheenColorFactor?.getOrElse(0) { 0f } ?: 0f).coerceIn(0f, 1f) else 0f,
        sheenColorG = if (enableLayeredPbr) (effectivePbr?.sheenColorFactor?.getOrElse(1) { 0f } ?: 0f).coerceIn(0f, 1f) else 0f,
        sheenColorB = if (enableLayeredPbr) (effectivePbr?.sheenColorFactor?.getOrElse(2) { 0f } ?: 0f).coerceIn(0f, 1f) else 0f,
        sheenRoughnessFactor = if (enableLayeredPbr) (effectivePbr?.sheenRoughnessFactor ?: 0f).coerceIn(0f, 1f) else 0f,
        specularChannelMask = effectivePbr?.specularChannelMode?.shaderMask ?: SpecularChannelMode.MASK_NONE,
        doubleSided = effectivePbr?.doubleSided == true,
        baseKhr = effectivePbr?.transforms?.get(TextureSlot.BASE_COLOR),
        normalKhr = effectivePbr?.transforms?.get(TextureSlot.NORMAL),
        mrKhr = effectivePbr?.transforms?.get(TextureSlot.METALLIC_ROUGHNESS) ?: legacySpec?.specTransform,
        emissiveKhr = effectivePbr?.transforms?.get(TextureSlot.EMISSIVE),
        occlusionKhr = effectivePbr?.transforms?.get(TextureSlot.OCCLUSION),
        specularKhr = effectivePbr?.transforms?.get(TextureSlot.SPECULAR),
        legacySpecularMode = legacySpecularMode,
        legacyNormalUv = legacyNormalUv,
        emissiveMask = emissiveMask,
        specColorR = legacySpec?.specColorR ?: 1f,
        specColorG = legacySpec?.specColorG ?: 1f,
        specColorB = legacySpec?.specColorB ?: 1f,
        specExp = legacySpec?.normalizedSpecExp ?: 0f,
        envIntensity = legacySpec?.normalizedEnvIntensity ?: 0f,
    )
}

/**
 * Prune expired media textures, drain queued [ObjectMediaPlayback.MediaFrameEvent]s, upload each
 * dirty rect into [textures], mark successful creations on [session], and invalidate
 * [retainedDrawCache] whenever a media texture is newly created or replaced.
 *
 * Must be called on the active EGL render thread after `makeCurrent` succeeds.
 *
 * @return `true` if at least one media texture was newly created or replaced.
 */
internal fun <T> drainAndUploadGlesMediaFrames(
    session: ViewerSession,
    textures: GlesTextureCache,
    retainedDrawCache: RetainedGlesDrawCache<T>,
    nowMs: Long = System.currentTimeMillis(),
): Boolean = drainAndUploadGlesMediaFrames(
    drainFrames = session::drainMediaFrames,
    mediaImplFor = session::mediaImplFor,
    markMediaTextureCreated = session::markMediaTextureCreated,
    textures = textures,
    retainedDrawCache = retainedDrawCache,
    nowMs = nowMs,
)

/**
 * Core per-frame GLES media drain-and-upload pump decoupled from [ViewerSession] for direct JVM
 * behavioral testing.
 *
 * Must be called on the active EGL render thread after `makeCurrent` succeeds.
 *
 * @return `true` if at least one media texture was newly created or replaced.
 */
internal fun <T> drainAndUploadGlesMediaFrames(
    drainFrames: () -> List<ObjectMediaPlayback.MediaFrameEvent>,
    mediaImplFor: (UUID, Int) -> ObjectMediaPlayback.MediaImplState?,
    markMediaTextureCreated: (UUID, Int) -> Unit,
    textures: GlesTextureCache,
    retainedDrawCache: RetainedGlesDrawCache<T>,
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    textures.pruneMediaTextures(nowMs)
    var mediaTextureCreatedOrReplaced = false
    for (event in drainFrames()) {
        val impl = mediaImplFor(event.objectId, event.faceIndex) ?: continue
        val previousGlId = textures.peekResident(impl.mediaTextureId)?.glId
        if (textures.updateMediaFrame(
                id = impl.mediaTextureId,
                frameData = event.frame,
                backgroundColorArgb = impl.backgroundColorArgb,
                clearFirst = impl.needsNewTexture,
            )
        ) {
            markMediaTextureCreated(event.objectId, event.faceIndex)
            val currentGlId = textures.peekResident(impl.mediaTextureId)?.glId
            if (previousGlId != currentGlId) {
                mediaTextureCreatedOrReplaced = true
            }
        }
    }
    if (mediaTextureCreatedOrReplaced) {
        retainedDrawCache.invalidate()
    }
    return mediaTextureCreatedOrReplaced
}
