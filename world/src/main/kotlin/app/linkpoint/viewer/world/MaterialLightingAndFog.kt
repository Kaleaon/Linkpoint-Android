package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentAerialFogPlan
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.VisualComfortSettings
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture

/** How the world is lit. Replaced by the region's environment when one is known. */
class Lighting(
    /** Direction towards the light, world space (Z up). */
    var lightDir: FloatArray = floatArrayOf(0.4f, 0.3f, 0.85f),
    var lightColor: FloatArray = floatArrayOf(0.8f, 0.78f, 0.72f),
    var ambient: FloatArray = floatArrayOf(0.35f, 0.38f, 0.45f),
    var sky: FloatArray = floatArrayOf(0.36f, 0.56f, 0.86f),
    /**
     * Water-fog colour, sRGB as parsed from the water settings (design §6,
     * underwater bullet; session 247, E-4) — the shaders linearise it, as the
     * viewer does (`srgb_to_linear(kc.rgb)`, `waterFogF.glsl:73`). Default is
     * `Env.DEFAULT_WATER.fogColor`.
     */
    var fogColor: FloatArray = floatArrayOf(0.0156f, 0.149f, 0.2509f),
    /**
     * Water-fog density, already modified for the underwater state
     * (`WaterFog.modifiedWaterFogDensity` — the viewer's
     * `getModifiedWaterFogDensity`, `llsettingswater.cpp:378-401`). Default is
     * `Env.DEFAULT_WATER.fogDensity` (2.0; the default fogMod 0.25 only
     * changes it underwater).
     */
    var fogDensity: Float = 2.0f,
    /** `waterFogKS = 1 / max(lightDir.z, 0.3)` (`llsettingsvo.cpp:1123`). */
    var fogKS: Float = 1.0f / 0.85f,
    /** Region water height (RegionHandshake, default 20). */
    var waterHeight: Float = 20.0f,
)

/**
 * Pure-Kotlin dirty cache for the four environment water-fog uniforms
 * (`uWaterFogColor`, `uWaterFogDensity`, `uWaterFogKS`, `uWaterHeight`).
 * Eye position is read directly in-shader via Filament's `getWorldCameraPosition()`,
 * so camera movement never invalidates this cache.
 */
class WaterFogStateCache {
    var ready: Boolean = false
        private set
    val color = FloatArray(3)
    var density: Float = 0f
        private set
    var ks: Float = 0f
        private set
    var waterHeight: Float = 0f
        private set

    /** Returns `true` and updates cached values if any fog uniform changed beyond epsilon. */
    fun updateIfChanged(l: Lighting): Boolean {
        if (ready &&
            kotlin.math.abs(color[0] - l.fogColor[0]) < 1e-4f &&
            kotlin.math.abs(color[1] - l.fogColor[1]) < 1e-4f &&
            kotlin.math.abs(color[2] - l.fogColor[2]) < 1e-4f &&
            kotlin.math.abs(density - l.fogDensity) < 1e-4f &&
            kotlin.math.abs(ks - l.fogKS) < 1e-4f &&
            kotlin.math.abs(waterHeight - l.waterHeight) < 1e-4f
        ) {
            return false
        }
        ready = true
        color[0] = l.fogColor[0]
        color[1] = l.fogColor[1]
        color[2] = l.fogColor[2]
        density = l.fogDensity
        ks = l.fogKS
        waterHeight = l.waterHeight
        return true
    }
}

/**
 * Pure-Kotlin dirty cache for the procedural underwater caustics uniforms
 * (`uUnderwaterCausticsStrength`, `uUnderwaterCausticsTime`, `uUnderwaterCausticsColor`).
 *
 * When disabled (`strength <= 0.001f`), transitions strength to `0f` once and returns `false`
 * on all subsequent frames so low-end / battery-saver tiers incur zero per-frame JNI calls.
 * When active and unfrozen, writes [LIVE_TIME_SENTINEL] (`-1f`) so shaders drive live animation
 * from Filament's built-in `getUserTime().x` without per-frame CPU uniform broadcasts.
 */
class UnderwaterCausticsStateCache {
    var ready: Boolean = false
        private set
    var strength: Float = 0f
        private set
    var timeSeconds: Float = LIVE_TIME_SENTINEL
        private set
    val color = FloatArray(3)

    /**
     * Updates cached state and returns `true` when material instances need a uniform broadcast.
     * Returns `false` when already disabled and remaining disabled, or when all effective
     * uniforms are unchanged within epsilon. Advancing [timeSeconds] while [frozen] is `false`
     * maps to [LIVE_TIME_SENTINEL] and does not invalidate the cache.
     */
    fun updateIfChanged(
        strength: Float,
        timeSeconds: Float,
        colorR: Float,
        colorG: Float,
        colorB: Float,
        frozen: Boolean = false,
    ): Boolean {
        if (strength <= 0.001f) {
            if (this.strength <= 0f) {
                return false
            }
            ready = true
            this.strength = 0f
            this.timeSeconds = LIVE_TIME_SENTINEL
            color[0] = 0f
            color[1] = 0f
            color[2] = 0f
            return true
        }
        val effectiveTime = if (frozen) {
            if (timeSeconds.isFinite()) timeSeconds.coerceAtLeast(0f) else 0f
        } else {
            LIVE_TIME_SENTINEL
        }
        if (ready &&
            kotlin.math.abs(this.strength - strength) < 1e-4f &&
            kotlin.math.abs(this.timeSeconds - effectiveTime) < 1e-4f &&
            kotlin.math.abs(color[0] - colorR) < 1e-4f &&
            kotlin.math.abs(color[1] - colorG) < 1e-4f &&
            kotlin.math.abs(color[2] - colorB) < 1e-4f
        ) {
            return false
        }
        ready = true
        this.strength = strength
        this.timeSeconds = effectiveTime
        color[0] = colorR
        color[1] = colorG
        color[2] = colorB
        return true
    }

    companion object {
        /** Sentinel written to `uUnderwaterCausticsTime` so shaders read Filament `getUserTime().x`. */
        const val LIVE_TIME_SENTINEL: Float = -1f
    }
}

/**
 * Resolves and caches whether [material] declares `uUnderwaterCausticsStrength`, invoking
 * [hasParameter] at most once per distinct [material] identity.
 */
internal fun <M : Any> resolveUnderwaterCausticsSupport(
    cache: MutableMap<M, Boolean>,
    material: M,
    hasParameter: (String) -> Boolean,
): Boolean = cache.getOrPut(material) { hasParameter("uUnderwaterCausticsStrength") }

/**
 * Pure-Kotlin dirty cache for the Z-up above-water aerial perspective uniforms
 * (`uAerialFogParams`, `uAerialFogColor`, `uAerialFogInscatterColor`, `uAerialFogLightDirPower`).
 * Eye position is read directly in-shader via Filament's `getWorldCameraPosition()`,
 * so camera movement never invalidates this cache.
 */
class AerialFogStateCache {
    var ready: Boolean = false
        private set
    var density: Float = 0f
        private set
    var heightFalloff: Float = 0f
        private set
    var startDistance: Float = 36f
        private set
    var maxOpacity: Float = 0f
        private set
    val color = FloatArray(3)
    val inscatterColor = FloatArray(3)
    val lightDir = floatArrayOf(0f, 0f, 1f)
    var inscatterPower: Float = 6.5f
        private set

    /** Returns `true` and updates cached values if any aerial fog uniform changed beyond epsilon. */
    fun updateIfChanged(plan: FilamentAerialFogPlan, activeLightDir: FloatArray): Boolean {
        val targetDensity = if (plan.enabled) plan.density else 0f
        val targetFalloff = if (plan.enabled) plan.heightFalloff else 0f
        val targetStart = plan.startDistance
        val targetMaxOpacity = if (plan.enabled) plan.maxOpacity else 0f
        val lx = activeLightDir.getOrElse(0) { 0f }
        val ly = activeLightDir.getOrElse(1) { 0f }
        val lz = activeLightDir.getOrElse(2) { 1f }
        val len = kotlin.math.sqrt((lx * lx + ly * ly + lz * lz).toDouble()).toFloat()
        val nx = if (len > 1e-5f) lx / len else 0f
        val ny = if (len > 1e-5f) ly / len else 0f
        val nz = if (len > 1e-5f) lz / len else 1f
        val linColorR = srgbChannelToLinear(plan.colorR)
        val linColorG = srgbChannelToLinear(plan.colorG)
        val linColorB = srgbChannelToLinear(plan.colorB)
        val linInscatterR = srgbChannelToLinear(plan.inscatterR)
        val linInscatterG = srgbChannelToLinear(plan.inscatterG)
        val linInscatterB = srgbChannelToLinear(plan.inscatterB)
        if (ready &&
            kotlin.math.abs(density - targetDensity) < 1e-5f &&
            kotlin.math.abs(heightFalloff - targetFalloff) < 1e-5f &&
            kotlin.math.abs(startDistance - targetStart) < 1e-3f &&
            kotlin.math.abs(maxOpacity - targetMaxOpacity) < 1e-4f &&
            kotlin.math.abs(color[0] - linColorR) < 1e-4f &&
            kotlin.math.abs(color[1] - linColorG) < 1e-4f &&
            kotlin.math.abs(color[2] - linColorB) < 1e-4f &&
            kotlin.math.abs(inscatterColor[0] - linInscatterR) < 1e-4f &&
            kotlin.math.abs(inscatterColor[1] - linInscatterG) < 1e-4f &&
            kotlin.math.abs(inscatterColor[2] - linInscatterB) < 1e-4f &&
            kotlin.math.abs(lightDir[0] - nx) < 1e-4f &&
            kotlin.math.abs(lightDir[1] - ny) < 1e-4f &&
            kotlin.math.abs(lightDir[2] - nz) < 1e-4f &&
            kotlin.math.abs(inscatterPower - plan.inscatterPower) < 1e-3f
        ) {
            return false
        }
        ready = true
        density = targetDensity
        heightFalloff = targetFalloff
        startDistance = targetStart
        maxOpacity = targetMaxOpacity
        color[0] = linColorR
        color[1] = linColorG
        color[2] = linColorB
        inscatterColor[0] = linInscatterR
        inscatterColor[1] = linInscatterG
        inscatterColor[2] = linInscatterB
        lightDir[0] = nx
        lightDir[1] = ny
        lightDir[2] = nz
        inscatterPower = plan.inscatterPower
        return true
    }

    companion object {
        private fun srgbChannelToLinear(c: Float): Float {
            val clamped = c.coerceAtLeast(0f)
            return if (clamped <= 0.04045f) {
                clamped / 12.92f
            } else {
                Math.pow(((clamped + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
            }
        }
    }
}

/**
 * Pure-Kotlin fog binding and broadcast routing for unlit prim, static batch unlit,
 * unlit terrain, particle, and aerial-only (water-prim wall) material instances.
 *
 * Keeps HUD instances unfogged with neutral water/aerial fog uniforms while propagating
 * cached and live water + aerial fog to all world unlit and particle instances.
 */
internal object UnlitAndParticleFogBindingLogic {
    const val NO_WATER_FOG_HEIGHT: Float = -1e6f
    val HUD_NO_FOG_COLOR: FloatArray = floatArrayOf(0f, 0f, 0f)

    inline fun <T> bindInitialUnlitFaceFog(
        instance: T,
        hud: Boolean,
        waterFog: WaterFogStateCache,
        aerialFog: AerialFogStateCache,
        applyWaterFog: (T, FloatArray, Float, Float, Float) -> Unit,
        applyAerialFog: (T) -> Unit,
        applyNeutralAerialFog: (T) -> Unit,
    ) {
        if (hud) {
            applyWaterFog(instance, HUD_NO_FOG_COLOR, 0f, 1f, NO_WATER_FOG_HEIGHT)
            applyNeutralAerialFog(instance)
        } else {
            bindCachedWorldFog(instance, waterFog, aerialFog, applyWaterFog, applyAerialFog)
        }
    }

    inline fun <T> bindCachedWorldFog(
        instance: T,
        waterFog: WaterFogStateCache,
        aerialFog: AerialFogStateCache,
        applyWaterFog: (T, FloatArray, Float, Float, Float) -> Unit,
        applyAerialFog: (T) -> Unit,
    ) {
        if (waterFog.ready) {
            applyWaterFog(instance, waterFog.color, waterFog.density, waterFog.ks, waterFog.waterHeight)
        }
        if (aerialFog.ready) {
            applyAerialFog(instance)
        }
    }

    inline fun <T> forEachRetiredLitAndMirrorFogTarget(
        retiredLit: Iterable<T>,
        retiredMirror: Iterable<T>,
        isAlive: (T) -> Boolean,
        applyFog: (T) -> Unit,
    ) {
        for (mi in retiredLit) if (isAlive(mi)) applyFog(mi)
        for (mi in retiredMirror) if (isAlive(mi)) applyFog(mi)
    }

    inline fun <K, T> broadcastWaterFogToUnlitAndParticles(
        activeUnlitEntries: Iterable<Map.Entry<K, T>>,
        isHud: (K) -> Boolean,
        retiredUnlitInstances: Iterable<T>,
        staticBatchUnlitInstances: Iterable<T>,
        unlitTerrainInstance: T?,
        particleInstances: Iterable<T>,
        isAlive: (T) -> Boolean,
        applyWaterFog: (T) -> Unit,
    ) {
        for (entry in activeUnlitEntries) {
            if (!isHud(entry.key)) applyWaterFog(entry.value)
        }
        for (mi in retiredUnlitInstances) if (isAlive(mi)) applyWaterFog(mi)
        for (mi in staticBatchUnlitInstances) {
            if (isAlive(mi)) applyWaterFog(mi)
        }
        if (unlitTerrainInstance != null && isAlive(unlitTerrainInstance)) {
            applyWaterFog(unlitTerrainInstance)
        }
        for (mi in particleInstances) {
            if (isAlive(mi)) applyWaterFog(mi)
        }
    }

    inline fun <K, T> broadcastAerialFogToUnlitAndParticles(
        activeUnlitEntries: Iterable<Map.Entry<K, T>>,
        isHud: (K) -> Boolean,
        retiredUnlitInstances: Iterable<T>,
        staticBatchUnlitInstances: Iterable<T>,
        unlitTerrainInstance: T?,
        particleInstances: Iterable<T>,
        aerialFogOnlyInstances: Iterable<T>,
        isAlive: (T) -> Boolean,
        applyAerialFog: (T) -> Unit,
    ) {
        for (entry in activeUnlitEntries) {
            if (!isHud(entry.key)) applyAerialFog(entry.value)
        }
        for (mi in retiredUnlitInstances) if (isAlive(mi)) applyAerialFog(mi)
        for (mi in staticBatchUnlitInstances) {
            if (isAlive(mi)) applyAerialFog(mi)
        }
        if (unlitTerrainInstance != null && isAlive(unlitTerrainInstance)) {
            applyAerialFog(unlitTerrainInstance)
        }
        for (mi in particleInstances) {
            if (isAlive(mi)) applyAerialFog(mi)
        }
        for (mi in aerialFogOnlyInstances) {
            if (isAlive(mi)) applyAerialFog(mi)
        }
    }
}

/**
 * The lit-material selection rule (design §6, Lumiya P3 s31 splice step 5, step 6):
 * which faces the Filament `lit` material serves and which stay on the hand-rolled
 * unlit model. Pure Kotlin over [FaceAppearance] + the resolved alpha mode, so it is
 * unit-tested on the JVM (LitMaterialTest).
 *
 * A face takes the lit path only when the unlit model has nothing it needs: not
 * fullbright (lighting must not touch it). Glow is an emissive term now, not an
 * exclusion (design §6, E-5 emissive-alpha + PASS_GLOW, session 258): a glowing
 * opaque face stays lit — the viewer's both-passes shape, normal pool plus
 * `PASS_GLOW`/`PASS_GLTF_GLOW` (`llvovolume.cpp:6940–6950`) — with the TE glow
 * as an emissive additive in `prim_lit.mat` (`uGlow`), so the fragment exceeds
 * 1.0 and the Filament bloom threshold fires. A glowing MASK face cannot take
 * the masked variant (`canRenderAsMask` fails on glow, `llface.cpp:1192–1194` —
 * "glowing masks are hard to implement - don't mask"): the viewer routes it to
 * the alpha list, and the trunk routes it UNLIT, where `prim_blend` already
 * carries `uGlow` — the trunk analogue of the alpha pool's second draw.
 * The alpha mode then picks the variant (design §6, step 6; pinned official viewer
 * cf58687, llvovolume.cpp:5932–5935 forces OPAQUE and MASK into the opaque PBR pool,
 * BLEND keeps the alpha pool): MASK takes the masked lit variant regardless of the
 * TE alpha (the viewer's pool forcing); BLEND stays unlit (no lit blend variant —
 * the viewer's own BLEND shader, pbralphaF.glsl, is a magenta debug stub at this
 * commit); OPAQUE takes the opaque lit variant only when the face is actually opaque
 * (the old rule). Avatar placeholders are routed to the unlit path by the caller,
 * not by this rule.
 */
object LitMaterial {
    /**
     * Roughness until a PBR material asset or override supplies a real value.
     * Pinned by spec-capture (session 182): the official viewer's LLGLTFMaterial
     * constructor sets mMetallicFactor = mRoughnessFactor = 1.f (indra/llprimitive/
     * llgltfmaterial.cpp, pinned commit cf5868712b8a6cad93f7bdca550206a318f6c7fa;
     * the getDefault* accessors "MUST match the GLTF specification"). Base colour
     * (1,1,1,1), emissive (0,0,0), alpha cutoff 0.5, alpha mode OPAQUE,
     * double-sided false, texture transform identity — same source.
     */
    const val ROUGHNESS_DEFAULT = 1.0f

    /** Metallic until a PBR material asset or override supplies a real value (same pinned source as [ROUGHNESS_DEFAULT]). */
    const val METALLIC_DEFAULT = 1.0f

    /**
     * Matte dielectric fallback for legacy (non-PBR) Second Life prims rendered
     * through the lit Filament shaders when no glTF material asset or override is
     * present (`pbr == null`). Keeps `metallic = 0.0f` so non-PBR wood, stone,
     * buildings, and foliage do not render as solid metal (glTF `sDefault` has
     * `metallic = 1.0f`).
     */
    val LEGACY_PRIM_PBR = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0.0f,
        roughness = 0.85f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = emptyMap(),
    )

    /**
     * Matte dielectric fallback for non-PBR BoM / GPU-skinned avatar skin and clothing faces
     * (`metallic = 0.0f`, slightly smoother than raw prims).
     */
    val AVATAR_SKIN_PBR = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0.0f,
        roughness = 0.78f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = emptyMap(),
    )

    const val OCCLUSION_MODE_NONE: Float = 0f
    const val OCCLUSION_MODE_PACKED_ORM: Float = 1f
    const val OCCLUSION_MODE_PACKED_MR_R: Float = OCCLUSION_MODE_PACKED_ORM
    const val OCCLUSION_MODE_SEPARATE: Float = 2f

    /**
     * Resolve the 3-mode `uUseOcclusionMap` flag for Filament lit prim shaders:
     * - `0f` ([OCCLUSION_MODE_NONE]): no occlusion texture, legacy specular mode, or zero strength.
     * - `1f` ([OCCLUSION_MODE_PACKED_ORM]): occlusion shares the bound MR texture and KHR transform
     *   (reuses `mr.r` with zero extra texture fetches).
     * - `2f` ([OCCLUSION_MODE_SEPARATE]): separate or standalone occlusion texture/transform bound
     *   on `uOcclusionMap`.
     */
    fun resolveOcclusionMode(
        hasLegacySpecular: Boolean,
        occlusionStrength: Float,
        mrNative: Long,
        khrMr: TextureTransform,
        occlusionNative: Long,
        khrOcclusion: TextureTransform,
    ): Float {
        if (hasLegacySpecular || occlusionNative == 0L || occlusionStrength <= 0f) {
            return OCCLUSION_MODE_NONE
        }
        if (mrNative != 0L && occlusionNative == mrNative && khrOcclusion == khrMr) {
            return OCCLUSION_MODE_PACKED_ORM
        }
        return OCCLUSION_MODE_SEPARATE
    }

    /** Which material serves a face: unlit hand-rolled, opaque lit, masked lit, transparent lit blend, or refractive lit. */
    enum class LitVariant { UNLIT, OPAQUE, MASKED, BLEND, REFRACTIVE }

    fun litVariant(
        app: FaceAppearance,
        blend: Boolean,
        alphaMode: AlphaMode = AlphaMode.OPAQUE,
        allowLitBlend: Boolean = true,
        transmissionFactor: Float = 0f,
        allowLitRefraction: Boolean = false,
    ): LitVariant {
        if (app.fullbright) return LitVariant.UNLIT
        if (allowLitRefraction && transmissionFactor.isFinite() && transmissionFactor > 0f && alphaMode != AlphaMode.MASK) {
            return LitVariant.REFRACTIVE
        }
        return when (alphaMode) {
            // prim_lit_mask carries uGlow as an emissive additive, so glowing MASK faces
            // retain PBR lighting and trigger bloom without falling back to prim_blend.
            AlphaMode.MASK -> LitVariant.MASKED

            AlphaMode.BLEND -> if (allowLitBlend) LitVariant.BLEND else LitVariant.UNLIT

            AlphaMode.OPAQUE -> when {
                !blend && app.color[3] >= 0.99f -> LitVariant.OPAQUE
                allowLitBlend -> LitVariant.BLEND
                else -> LitVariant.UNLIT
            }
        }
    }

    /**
     * The viewer's `minimum_alpha` uniform for a resolved material (design §6,
     * step 6; pinned llfetchedgltfmaterial.cpp bind, :88–94): the cutoff, but
     * ONLY for MASK — OPAQUE and BLEND get −1.0, which can never discard (alpha
     * ≥ 0). The trunk's masked variant does the discard with Filament's own
     * masked blending instead of a uniform, so this is the documented mapping
     * (and the JVM-tested pin of it), not a shader input.
     */
    fun minimumAlpha(alphaMode: AlphaMode, alphaCutoff: Float): Float = if (alphaMode == AlphaMode.MASK) alphaCutoff else -1.0f

    fun shouldUseLit(app: FaceAppearance, blend: Boolean): Boolean = litVariant(app, blend) != LitVariant.UNLIT

    private fun srgbChannelToLinear(channel: Float): Float = DynamicSH.srgbToLinear(channel.coerceIn(0f, 1f).toDouble()).toFloat()

    /**
     * Computes the effective linear-space RGBA `uColor` uniform for a lit face by
     * linearizing the display-sRGB TextureEntry face colour (`app.color[0..2]`,
     * clamped to `0f..1f`) with the IEC 61966-2-1 sRGB EOTF via
     * [DynamicSH.srgbToLinear] before multiplying with the linear resolved PBR
     * `baseColorFactor` (`resolved.baseColor[0..2]`). Alpha (`app.color[3]` and
     * `resolved.baseColor[3]`) stays linear so masked and blended glTF materials
     * honour exact alpha math.
     */
    fun resolveLitColor(app: FaceAppearance, resolved: ResolvedPbr): FloatArray = floatArrayOf(
        srgbChannelToLinear(app.color[0]) * resolved.baseColor[0],
        srgbChannelToLinear(app.color[1]) * resolved.baseColor[1],
        srgbChannelToLinear(app.color[2]) * resolved.baseColor[2],
        app.color[3] * resolved.baseColor.getOrElse(3) { 1f },
    )

    /**
     * Computes the linear-space RGBA per-instance tint for a static instanced face (both lit and
     * unlit shaders multiply `c` by linear `uInstanceColors[getInstanceIndex()]`).
     */
    fun resolveFaceTint(app: FaceAppearance, resolved: ResolvedPbr?): FloatArray = floatArrayOf(
        srgbChannelToLinear(app.color.getOrElse(0) { 1f }) * (resolved?.baseColor?.getOrElse(0) { 1f } ?: 1f),
        srgbChannelToLinear(app.color.getOrElse(1) { 1f }) * (resolved?.baseColor?.getOrElse(1) { 1f } ?: 1f),
        srgbChannelToLinear(app.color.getOrElse(2) { 1f }) * (resolved?.baseColor?.getOrElse(2) { 1f } ?: 1f),
        app.color.getOrElse(3) { 1f } * (resolved?.baseColor?.getOrElse(3) { 1f } ?: 1f),
    )

    /**
     * Computes the effective linear-space RGBA `uColor` uniform for an opaque
     * planar mirror face (`prim_mirror.mat`) by linearizing the display-sRGB
     * TextureEntry face colour (`app.color[0..2]`, clamped to `0f..1f`) with
     * the IEC 61966-2-1 sRGB EOTF via [DynamicSH.srgbToLinear], multiplying by
     * [resolved]'s linear PBR `baseColorFactor` when supplied, and fixing
     * alpha to `1f` for opaque blending.
     */
    fun resolveMirrorColor(app: FaceAppearance, resolved: ResolvedPbr? = null): FloatArray = floatArrayOf(
        srgbChannelToLinear(app.color[0]) * (resolved?.baseColor?.getOrElse(0) { 1f } ?: 1f),
        srgbChannelToLinear(app.color[1]) * (resolved?.baseColor?.getOrElse(1) { 1f } ?: 1f),
        srgbChannelToLinear(app.color[2]) * (resolved?.baseColor?.getOrElse(2) { 1f } ?: 1f),
        1f,
    )

    /**
     * Computes the linear-space RGBA `beamColor` uniform for `beacon.mat` by
     * linearizing display-sRGB RGB channels (clamped to `0f..1f`) with the
     * IEC 61966-2-1 sRGB EOTF via [DynamicSH.srgbToLinear] while keeping alpha
     * linear (clamped to `0f..1f`).
     */
    fun resolveBeaconColor(r: Float, g: Float, b: Float, a: Float): FloatArray = floatArrayOf(
        srgbChannelToLinear(r),
        srgbChannelToLinear(g),
        srgbChannelToLinear(b),
        a.coerceIn(0f, 1f),
    )

    /**
     * Computes the effective linear-space RGB `uEmissive` uniform by multiplying
     * `resolved.emissive` by `resolved.emissiveStrength` (from
     * `KHR_materials_emissive_strength`) on the CPU so HDR values > 1.0 trigger
     * Filament bloom without adding a separate shader uniform.
     *
     * When [visualComfort] enables the glare & bloom ceiling, clamps both
     * `emissiveStrength` and each linear output channel to
     * [VisualComfortSettings.maxEmissiveStrength].
     */
    fun resolveLitEmissive(
        resolved: ResolvedPbr,
        visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
    ): FloatArray {
        val rawStrength = resolved.emissiveStrength.coerceAtLeast(0f)
        val maxEmissive = visualComfort.maxEmissiveStrength
        val strength = if (maxEmissive.isFinite()) minOf(rawStrength, maxEmissive) else rawStrength
        val r = (resolved.emissive.getOrElse(0) { 0f }.coerceAtLeast(0f) * strength)
        val g = (resolved.emissive.getOrElse(1) { 0f }.coerceAtLeast(0f) * strength)
        val b = (resolved.emissive.getOrElse(2) { 0f }.coerceAtLeast(0f) * strength)
        return if (maxEmissive.isFinite()) {
            floatArrayOf(minOf(r, maxEmissive), minOf(g, maxEmissive), minOf(b, maxEmissive))
        } else {
            floatArrayOf(r, g, b)
        }
    }
}

/**
 * Return the native Filament pointer for [mi], or `0L` if it has already been destroyed.
 *
 * Filament's `RenderableManager.getMaterialInstanceAt(ri, i)` allocates a fresh Java
 * `MaterialInstance` wrapper around the same native handle on every call, so active-set
 * membership must compare native pointers (`Long`) rather than Java object identity (`===`).
 */
internal fun safeMaterialNativeObject(mi: MaterialInstance?): Long {
    if (mi == null) return 0L
    return try {
        mi.nativeObject
    } catch (_: IllegalStateException) {
        0L
    }
}

/** Return the native Filament pointer for [material], or `0L` if null or already destroyed. */
internal fun safeMaterialObjectNativeHandle(material: Material?): Long {
    if (material == null) return 0L
    return try {
        material.nativeObject
    } catch (_: IllegalStateException) {
        0L
    }
}

/** Return the native Filament pointer for [texture], or `0L` if null or already destroyed. */
internal fun safeTextureNativeObject(texture: Texture?): Long {
    if (texture == null) return 0L
    return try {
        texture.nativeObject
    } catch (_: IllegalStateException) {
        0L
    }
}
