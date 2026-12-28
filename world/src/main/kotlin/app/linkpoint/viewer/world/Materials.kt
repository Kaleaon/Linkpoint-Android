package app.linkpoint.viewer.world

import android.content.Context
import android.os.Handler
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentAerialFogPlan
import app.linkpoint.core.scene.PlanarMirrorBindingState
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.WaterPrimRender
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.IdentityHashMap

/** Loads the precompiled materials from assets (built from the .mat files in android-kotlin/materials with matc). */
class Materials(
    internal val engine: Engine,
    internal val context: Context,
    internal val preloadedCorePayloads: Map<String, PreparedMaterialPayload>? = null,
    deferOptionalMaterials: Boolean = preloadedCorePayloads != null,
    internal val targetApi: MaterialTargetApi = MaterialTargetApi.OPENGL,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    internal val isTexturePendingDestroy: (Texture) -> Boolean = { false },
    internal val loadProfile: MaterialLoadProfile = MaterialLoadProfile.WORLD,
) {
    internal var activeDeviceTier: DeviceTier = deviceTier
    internal var destroyed: Boolean = false
    internal val warmupCoordinator = MaterialVariantWarmupCoordinator()

    /** Number of background Filament shader variant warmups that have completed. */
    val warmedVariantCount: Int get() = warmupCoordinator.completedCount

    /** Number of background Filament shader variant warmups scheduled on this [Materials] instance. */
    val scheduledWarmupCount: Int get() = warmupCoordinator.scheduledCount

    internal fun load(name: String): Material {
        val preloaded = preloadedCorePayloads?.get(name)
        val preloadedBytes = preloaded?.bytes
        val preloadedCompatible = preloaded != null && (
            preloaded.source == MobileMaterialCompiler.SOURCE_ASSET ||
                preloaded.targetApiName.equals(targetApi.name, ignoreCase = true)
            )
        if (preloadedCompatible && preloadedBytes != null && preloadedBytes.isNotEmpty()) {
            val startNs = System.nanoTime()
            return MobileMaterialCompiler.buildMaterialFromBytes(engine, preloadedBytes).also {
                val buildMs = (System.nanoTime() - startNs) / 1_000_000L
                MobileMaterialCompiler.recordAssetLoad(name, preloadedBytes.size, preloaded.elapsedMs + buildMs)
            }
        }
        val startNs = System.nanoTime()
        val bytes = context.assets.open("materials/$name.filamat").use { it.readBytes() }
        return MobileMaterialCompiler.buildMaterialFromBytes(engine, bytes).also {
            MobileMaterialCompiler.recordAssetLoad(name, bytes.size, (System.nanoTime() - startNs) / 1_000_000L)
        }
    }

    internal val initialTierPolicy: RenderTierPolicy = RenderTierPolicy.forTier(activeDeviceTier)

    /**
     * Whether this [Materials] instance currently uses low-tier lit bundles (`prim_lit_low`,
     * `prim_lit_mask_low`, `terrain_low`) for [DeviceTier.CONSTRAINED]. Mutated only on the
     * Filament render thread when [updateDeviceTier] crosses the low-tier boundary.
     */
    var usesLowTierLitMaterials: Boolean = usesLowTierLitMaterials(activeDeviceTier)
        internal set

    /**
     * Monotonic generation counter incremented on the Filament render thread whenever [primLit],
     * [primLitMask], and [terrain] are swapped in place across a `usesLowTierLitMaterials`
     * boundary. Renderers compare against this counter to invalidate cached lit face bindings and
     * replace owned terrain instances.
     */
    var coreLitMaterialGeneration: Int = 0
        internal set

    val prim = load("prim")
    val primMask = load("prim_mask")
    val primBlend = load("prim_blend")
    var primBlend2Pass: Material? = if (initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)) {
        load(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)
    } else {
        null
    }
        internal set

    /** First lit material (design §6): Filament `lit`, metallic-roughness, loading `prim_lit_low` on [DeviceTier.CONSTRAINED] and `prim_lit` on STANDARD/HIGH_END. */
    var primLit: Material = load(resolvePrimLitMaterialName(activeDeviceTier))
        internal set

    /**
     * Masked lit variant (design §6, step 6): the same shader as [primLit] with
     * `blending : masked`, loading `prim_lit_mask_low` on [DeviceTier.CONSTRAINED]
     * and `prim_lit_mask` on STANDARD/HIGH_END — the MASK alpha-mode faces.
     * The discard threshold is set per instance ([faceLitMasked]) from the resolved
     * cutoff; the viewer's `minimum_alpha` for OPAQUE/BLEND is −1.0 (never discards),
     * which is the opaque [primLit] having no discard at all.
     */
    var primLitMask: Material = load(resolvePrimLitMaskMaterialName(activeDeviceTier))
        internal set

    /** Transparent lit variant compiled from materials/prim_lit_blend.mat for AlphaMode.BLEND PBR faces. */
    var primLitBlend: Material? = if (initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND)) {
        load(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND)
    } else {
        null
    }
        internal set

    /** Two-pass double-sided transparent lit variant compiled from materials/prim_lit_blend_2pass.mat. */
    var primLitBlend2Pass: Material? = if (initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS)) {
        load(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS)
    } else {
        null
    }
        internal set

    /** Whether the deferred lit single-pass blend material (`prim_lit_blend`) is loaded and ready. */
    val isPrimLitBlendReady: Boolean
        get() = !destroyed && primLitBlend != null

    /** Whether the deferred unlit two-pass blend material (`prim_blend_2pass`) is loaded and ready. */
    val isPrimBlend2PassReady: Boolean
        get() = !destroyed && primBlend2Pass != null

    /** Whether the deferred lit two-pass blend material (`prim_lit_blend_2pass`) is loaded and ready. */
    val isPrimLitBlend2PassReady: Boolean
        get() = !destroyed && primLitBlend2Pass != null

    private fun loadOptionalIfEnabled(name: String, deferOptionalMaterials: Boolean): Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(name)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, name, targetApi = targetApi)
    }

    /** Deferred opaque extended PBR material (clearcoat/sheen/anisotropy maps, 9 samplers). */
    var primLitExt: Material? = loadOptionalIfEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT, deferOptionalMaterials)
        internal set

    /** Deferred masked extended PBR material (clearcoat/sheen/anisotropy maps, 9 samplers). */
    var primLitExtMask: Material? = loadOptionalIfEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK, deferOptionalMaterials)
        internal set

    /** Deferred blend extended PBR material (clearcoat/sheen/anisotropy maps, 9 samplers). */
    var primLitExtBlend: Material? = loadOptionalIfEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND, deferOptionalMaterials)
        internal set

    /** Deferred two-pass double-sided blend extended PBR material (`prim_lit_ext_blend_2pass`, 9 samplers). */
    var primLitExtBlend2Pass: Material? = loadOptionalIfEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS, deferOptionalMaterials)
        internal set

    /** Whether the deferred opaque extended PBR material (`prim_lit_ext`) is loaded and ready. */
    val isPrimLitExtReady: Boolean
        get() = !destroyed && primLitExt != null

    /** Whether the deferred masked extended PBR material (`prim_lit_ext_mask`) is loaded and ready. */
    val isPrimLitExtMaskReady: Boolean
        get() = !destroyed && primLitExtMask != null

    /** Whether the deferred blend extended PBR material (`prim_lit_ext_blend`) is loaded and ready. */
    val isPrimLitExtBlendReady: Boolean
        get() = !destroyed && primLitExtBlend != null

    /** Whether the deferred two-pass blend extended PBR material (`prim_lit_ext_blend_2pass`) is loaded and ready. */
    val isPrimLitExtBlend2PassReady: Boolean
        get() = !destroyed && primLitExtBlend2Pass != null

    /** Deferred opaque probe-capable extended PBR material (`prim_lit_ext_probe`, 9 samplers). */
    var primLitExtProbe: Material? = loadOptionalIfEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE, deferOptionalMaterials)
        internal set

    /** Deferred masked probe-capable extended PBR material (`prim_lit_ext_probe_mask`, 9 samplers). */
    var primLitExtProbeMask: Material? = loadOptionalIfEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK, deferOptionalMaterials)
        internal set

    /** Deferred blend probe-capable extended PBR material (`prim_lit_ext_probe_blend`, 9 samplers). */
    var primLitExtProbeBlend: Material? = loadOptionalIfEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND, deferOptionalMaterials)
        internal set

    /** Deferred two-pass double-sided blend probe-capable extended PBR material (`prim_lit_ext_probe_blend_2pass`, 9 samplers). */
    var primLitExtProbeBlend2Pass: Material? = loadOptionalIfEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS, deferOptionalMaterials)
        internal set

    /** Whether the deferred opaque probe-capable extended PBR material (`prim_lit_ext_probe`) is loaded and ready. */
    val isPrimLitExtProbeReady: Boolean
        get() = !destroyed && primLitExtProbe != null

    /** Whether the deferred masked probe-capable extended PBR material (`prim_lit_ext_probe_mask`) is loaded and ready. */
    val isPrimLitExtProbeMaskReady: Boolean
        get() = !destroyed && primLitExtProbeMask != null

    /** Whether the deferred blend probe-capable extended PBR material (`prim_lit_ext_probe_blend`) is loaded and ready. */
    val isPrimLitExtProbeBlendReady: Boolean
        get() = !destroyed && primLitExtProbeBlend != null

    /** Whether the deferred two-pass blend probe-capable extended PBR material (`prim_lit_ext_probe_blend_2pass`) is loaded and ready. */
    val isPrimLitExtProbeBlend2PassReady: Boolean
        get() = !destroyed && primLitExtProbeBlend2Pass != null
    internal val worldCoreMaterials: WorldCoreMaterials? = if (loadProfile.loadsWorldMaterials) loadWorldCoreMaterials() else null
    val particle: Material get() = requireWorldCoreMaterials("particle").particle
    val particleAdd: Material get() = requireWorldCoreMaterials("particle_add").particleAdd
    val particleMultiply: Material get() = requireWorldCoreMaterials("particle_multiply").particleMultiply
    val particleScreen: Material get() = requireWorldCoreMaterials("particle_screen").particleScreen
    val flat = load("flat")

    /** Compiled from materials/terrain_low.mat on [DeviceTier.CONSTRAINED] and materials/terrain.mat on STANDARD/HIGH_END. */
    val terrain: Material get() = requireWorldCoreMaterials("terrain").terrain

    /** Atmospheric sky dome (precompiled from materials/sky.mat with world-domain reversed-Z projection). */
    val sky: Material get() = requireWorldCoreMaterials("sky").sky

    /** Animated water surface (precompiled from materials/water.mat with premultiplied alpha and clamped refraction UVs). */
    val water: Material get() = requireWorldCoreMaterials("water").water

    /** Directional shadow-receiving lit water surface (precompiled from materials/water_lit.mat, Standard/High tiers only). */
    var waterLit: Material? = if (!shouldLoadWaterLitAtStartup(activeDeviceTier, deferOptionalMaterials)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_WATER_LIT, targetApi = targetApi)
    }
        internal set

    /** Water surface seen from below (precompiled from materials/underwater.mat with premultiplied alpha). */
    val underwater: Material get() = requireWorldCoreMaterials("underwater").underwater

    /** Procedural cloud layer on the sky dome (precompiled from materials/clouds.mat with world-domain Z-up projection & premultiplied alpha). */
    val clouds: Material get() = requireWorldCoreMaterials("clouds").clouds

    /** Star field on the sky dome (precompiled from materials/stars.mat with world-domain depth culling). */
    val stars: Material get() = requireWorldCoreMaterials("stars").stars

    /** Additive pulsing 3D beacon shader (precompiled .filamat asset, with runtime compiler fallback). */
    var beacon: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled("beacon")) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, "beacon", targetApi = targetApi)
    }
        internal set

    /** Night/twilight sky aurora curtains (precompiled .filamat asset, with runtime compiler fallback). */
    var auroraSky: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AURORA_SKY)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_AURORA_SKY, targetApi = targetApi)
    }
        internal set

    /** Sun/moon screen-space radial god rays (precompiled .filamat asset, with runtime compiler fallback). */
    var godRays: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_GOD_RAYS)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_GOD_RAYS, targetApi = targetApi)
    }
        internal set

    /** World-space GPU precipitation volume (rain/snow/sleet) (precompiled .filamat asset, with runtime compiler fallback). */
    var weatherPrecip: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled("weather_precip")) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, "weather_precip", targetApi = targetApi)
    }
        internal set

    /** RLVa 3D depth-buffer vision sphere overlay (precompiled .filamat asset, with runtime compiler fallback). */
    var rlvaVisionSphere: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled("rlva_vision_sphere")) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, "rlva_vision_sphere", targetApi = targetApi)
    }
        internal set

    /** Dedicated planar mirror material (precompiled from materials/prim_mirror.mat, gated on [RenderTierPolicy.allowPlanarMirrors]). */
    var primMirror: Material? = if (!shouldLoadPrimMirrorAtStartup(activeDeviceTier, deferOptionalMaterials)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_MIRROR, targetApi = targetApi)
    }
        internal set

    /** Unlit GPU GGX prefilter material for local reflection probe cubemap mips (with hardware-mip fallback). */
    var probeGgxPrefilter: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER, targetApi = targetApi)
    }
        internal set

    /** Dedicated Fresnel silhouette & feet-up reveal wipe material for streaming avatars. */
    var avatarSilhouette: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled("avatar_silhouette")) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, "avatar_silhouette", targetApi = targetApi)
    }
        internal set

    /** Optional factor-based screen-space refractive PBR material (`prim_lit_refract.mat`, gated on [RenderTierPolicy.allowScreenSpaceRefraction]). */
    var primLitRefract: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT, targetApi = targetApi)
    }
        internal set

    /** Optional opaque Filament subsurface avatar skin material (`avatar_skin_sss.mat`, gated on [RenderTierPolicy.allowAvatarSkinSubsurface]). */
    var avatarSkinSss: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS, targetApi = targetApi)
    }
        internal set

    /** Optional masked Filament subsurface avatar skin material (`avatar_skin_sss_mask.mat`, gated on [RenderTierPolicy.allowAvatarSkinSubsurface]). */
    var avatarSkinSssMask: Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK)) {
        null
    } else {
        MobileMaterialCompiler.loadOrCompile(engine, context, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK, targetApi = targetApi)
    }
        internal set

    val isAvatarSkinSssReady: Boolean get() = avatarSkinSss != null

    val isAvatarSkinSssMaskReady: Boolean get() = avatarSkinSssMask != null

    internal val silhouetteParamCapsCache = IdentityHashMap<Material, AvatarSilhouetteBindingLogic.SilhouetteParamCaps>()

    /**
     * Attach a background-prepared optional or tier-deferred material on the Filament main thread.
     * Returns true when a new non-null [Material] was built and bound.
     */
    fun attachOptionalMaterial(name: String, payload: PreparedMaterialPayload): Boolean = attachOptionalMaterialImpl(name, payload)

    /**
     * Returns the ordered list of optional and tier-deferred materials enabled for [tier] that
     * have not yet been loaded on this [Materials] instance.
     */
    fun missingMaterialsForTier(tier: DeviceTier): List<String> = missingMaterialsForTierImpl(tier)

    /**
     * Pre-compile the active-tier Phase 1 core Filament shader variants immediately on
     * [Material.CompilerPriorityQueue.HIGH], and enqueue loaded Phase 2 secondary variants
     * (`prim_lit_refract`, `underwater`, `god_rays`, `prim_lit_ext_probe*`) for rate-limited
     * idle-frame compilation on [Material.CompilerPriorityQueue.LOW].
     *
     * Returns the number of Phase 1 core materials scheduled immediately for background variant
     * compilation.
     */
    fun warmCoreVariants(
        handler: Handler? = null,
        ssrEnabled: Boolean = false,
        vsmEnabled: Boolean = false,
        allowTwoPassBlend: Boolean = true,
        allowShadows: Boolean = true,
        allowSkinning: Boolean = true,
        onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)? = null,
    ): Int = warmCoreVariantsImpl(handler, ssrEnabled, vsmEnabled, allowTwoPassBlend, allowShadows, allowSkinning, onVariantWarmed)

    /** Whether Phase 2 secondary warmup entries are queued for idle-frame dispatch. */
    val hasPendingSecondaryWarmups: Boolean
        get() = !destroyed && warmupCoordinator.hasPendingPhase2Work

    /**
     * Drain up to [maxDispatches] queued Phase 2 secondary shader warmups on an idle frame once
     * Phase 1 finishes. Returns the number of Phase 2 compiles dispatched.
     */
    fun drainSecondaryWarmups(
        maxDispatches: Int = MaterialVariantWarmupCoordinator.DEFAULT_PHASE2_DISPATCHES_PER_IDLE_FRAME,
    ): Int {
        if (destroyed) return 0
        return warmupCoordinator.drainPhase2(maxDispatches)
    }

    /**
     * Pre-compile the targeted scene variant mask for an attached optional or tier-deferred
     * material right after [attachOptionalMaterial] succeeds.
     */
    fun warmOptionalVariant(
        name: String,
        handler: Handler? = null,
        ssrEnabled: Boolean = false,
        vsmEnabled: Boolean = false,
        allowShadows: Boolean = true,
        allowSkinning: Boolean = true,
        onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)? = null,
    ): Boolean = warmOptionalVariantImpl(name, handler, ssrEnabled, vsmEnabled, allowShadows, allowSkinning, onVariantWarmed)

    /** Cancel any pending background variant warmup callbacks (safe to call repeatedly). */
    fun cancelPendingWarmups() {
        warmupCoordinator.cancelAll()
    }

    /** A 1x1 white texture bound to every sampler that has no real texture, so shaders can always sample. */
    val white: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D)
        .format(Texture.InternalFormat.RGBA8).build(engine).also {
            val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
            it.uploadImage(engine, 0, px, Texture.Format.RGBA, Texture.Type.UBYTE)
        }

    /**
     * The cubemap twin of [white] (design §6, W-3, session 209): a 1x1 white
     * cubemap bound to `uEnvironmentMap` until the reflections texture lands,
     * so the sampler is never unbound — a 2D texture cannot stand in for a
     * samplerCubemap. Never sampled while the flag is 0; the flag, not the
     * placeholder, decides the reflection source.
     */
    val whiteCubemap: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_CUBEMAP)
        .format(Texture.InternalFormat.RGBA8).build(engine).also { tex ->
            for (face in 0 until 6) {
                val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
                tex.uploadImage(engine, 0, 0, 0, face, 1, 1, 1, px, Texture.Format.RGBA, Texture.Type.UBYTE)
            }
        }
    val sampler = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT)

    /** Current hardware anisotropic filtering level applied to [sampler] (`0f..8f`). */
    var currentAnisotropy: Float = 0f
        internal set

    /**
     * Update hardware anisotropic filtering on the shared repeating [sampler] (clamped to `0f..8f`)
     * and rebind active texture parameters across cached and retired [MaterialInstance]s when the
     * effective level changes.
     *
     * Returns `true` when the anisotropy level changed and active samplers were rebound.
     */
    fun setAnisotropy(level: Float): Boolean = setAnisotropyImpl(level)

    /**
     * Screen-space clamp sampler for single-level offscreen targets such as
     * [RefractionPass] (`uRefractionMap`): `CLAMP_TO_EDGE` prevents refracted
     * UVs near viewport edges from wrapping to the opposite side of the screen,
     * and `LINEAR` matches a 1-level target with no mipmap chain.
     */
    val clampLinearSampler = TextureSampler(TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE)

    /**
     * Nearest-neighbor clamp sampler for single-level depth shadow maps such as
     * [ProjectorShadowPass] (`uProjShadowMap`): `NEAREST` guarantees compatibility with
     * `DEPTH24` textures on both OpenGL ES 3.0 and Vulkan where linear depth filtering without
     * a compare mode is unsupported, while the shader performs 2x2 PCF comparison manually.
     */
    val shadowMapSampler = TextureSampler(TextureSampler.MinFilter.NEAREST, TextureSampler.MagFilter.NEAREST, TextureSampler.WrapMode.CLAMP_TO_EDGE)

    /** Trilinear clamp sampler for GGX-prefiltered local reflection probe cubemaps (`uLocalProbeMap`). */
    val cubemapClampSampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )

    internal enum class CacheKind {
        UNLIT,
        LIT,
        LIT_MASKED,
        LIT_BLEND,
        LIT_REFRACT,
        AVATAR_SKIN_SSS,
        AVATAR_SKIN_SSS_MASK,
        MIRROR,
        STATIC_BATCH_LIT,
        STATIC_BATCH_UNLIT,
        ;

        val isStaticBatch: Boolean
            get() = this == STATIC_BATCH_LIT || this == STATIC_BATCH_UNLIT

        val isLitMaterial: Boolean
            get() = this != UNLIT && this != STATIC_BATCH_UNLIT
    }

    internal data class BoundTextureSlot(
        val instance: MaterialInstance,
        val cacheKind: CacheKind,
        val cacheKey: MaterialCacheKey?,
        val textureParam: String,
        val useFlagParam: String?,
    )

    internal var cacheCaps: MaterialCacheCaps = cacheCapsFor(activeDeviceTier)

    internal val instances = BoundedMaterialCache<UnlitMaterialKey, MaterialInstance>(cacheCaps.maxUnlit) { key, mi ->
        retireFromCache(CacheKind.UNLIT, key, mi, alreadyRemoved = true)
    }

    /** Lit instances are cached separately from unlit ones: [relight] must never push the
     * hand-rolled light parameters into a lit instance (it has no such parameters). */
    internal val litInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxLit) { key, mi ->
        retireFromCache(CacheKind.LIT, key, mi, alreadyRemoved = true)
    }

    /** Masked lit instances are cached separately from opaque lit ones: a masked
     * instance carries its own threshold and must never be shared with an opaque face. */
    internal val litMaskedInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxLitMasked) { key, mi ->
        retireFromCache(CacheKind.LIT_MASKED, key, mi, alreadyRemoved = true)
    }

    /** Transparent lit instances backed by `prim_lit_blend.filamat` for AlphaMode.BLEND PBR faces. */
    internal val litBlendInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxLitBlend) { key, mi ->
        retireFromCache(CacheKind.LIT_BLEND, key, mi, alreadyRemoved = true)
    }

    /** Refractive lit instances backed by `prim_lit_refract.filamat` for transmissive glTF PBR faces. */
    internal val litRefractInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxLitRefract) { key, mi ->
        retireFromCache(CacheKind.LIT_REFRACT, key, mi, alreadyRemoved = true)
    }

    /** Opaque subsurface avatar skin instances backed by `avatar_skin_sss.filamat`. */
    internal val avatarSkinSssInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxAvatarSkinSss) { key, mi ->
        retireFromCache(CacheKind.AVATAR_SKIN_SSS, key, mi, alreadyRemoved = true)
    }

    /** Masked subsurface avatar skin instances backed by `avatar_skin_sss_mask.filamat`. */
    internal val avatarSkinSssMaskInstances = BoundedMaterialCache<LitMaterialKey, MaterialInstance>(cacheCaps.maxAvatarSkinSssMask) { key, mi ->
        retireFromCache(CacheKind.AVATAR_SKIN_SSS_MASK, key, mi, alreadyRemoved = true)
    }

    /** Reverse index from each bound non-placeholder [Texture] to the [MaterialInstance] slots referencing it. */
    internal val textureBindings = IdentityHashMap<Texture, ArrayList<BoundTextureSlot>>()

    /** Reverse index from each [MaterialInstance] to the unique non-placeholder [Texture]s bound to it. */
    internal val instanceTextures = IdentityHashMap<MaterialInstance, ArrayList<Texture>>()

    /** Instances removed from lookup maps after a bound texture changed/evicted, reclaimed once detached from all renderables. */
    internal val retiredInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val retiredLitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val retiredLitMaskedInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val retiredLitBlendInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val retiredLitRefractInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val retiredAvatarSkinSssInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val retiredAvatarSkinSssMaskInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val retiredUnlitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val retiredMirrorInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val staticBatchLitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val staticBatchUnlitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val particleInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val aerialFogOnlyInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    internal val projectorState = ProjectorUniformState<Texture>()
    internal val projectorGoboAtlas = ProjectorGoboAtlas.State<Texture>()
    internal val projectorShadowScope = ProjectorShadowScopeLogic<MaterialInstance>()
    internal val projectorParamCapsCache = IdentityHashMap<Material, ProjectorParamCaps>()
    internal val shadowParamCapsCache = IdentityHashMap<Material, ProjectorShadowBindingLogic.ShadowParamCaps>()
    internal val localBoxProbeState = LocalBoxProbeBindingState<Texture>()
    internal val localBoxProbeBuckets = LocalBoxProbeBucketCoordinator<MaterialInstance, Texture>()
    internal val localBoxProbeCapsCache = IdentityHashMap<Material, LocalBoxProbeBindingLogic.BoxProbeParamCaps>()
    internal val iblDiffuseShState = IblDiffuseShBindingState()
    internal val iblDiffuseShCapsCache = IdentityHashMap<Material, IblDiffuseShBindingLogic.IblDiffuseShParamCaps>()
    internal val mirrorInstances = BoundedMaterialCache<MirrorMaterialKey, MaterialInstance>(cacheCaps.maxMirror) { key, mi ->
        retireMirrorInstance(key.mirrorLocalId, mi)
    }
    internal val mirrorParamCapsCache = IdentityHashMap<Material, MirrorBindingLogic.MirrorParamCaps>()
    internal val underwaterCausticsCapsCache = IdentityHashMap<Material, Boolean>()
    internal val mirrorBindingState = PlanarMirrorBindingState<Texture>()
    internal val retiredMaterials: MutableSet<Material> = Collections.newSetFromMap(IdentityHashMap())
    internal val instancedTintMaterials = HashMap<String, Material>()
    internal val failedInstancedTintMaterials = HashSet<String>()
    internal val lazyProjectorMaterials = HashMap<String, Material>()
    internal val failedLazyProjectorMaterials = HashSet<String>()
    internal var depthOnlyMaterial: Material? = null
    internal var depthOnlyLoadFailed: Boolean = false

    /** True when a valid planar mirror reflection texture, matrix, and active mirror ID are currently bound. */
    val hasBoundPlanarMirror: Boolean get() = mirrorBindingState.hasBoundMirror

    /** True when a valid projector depth shadow map and light-space matrix are currently bound. */
    val hasBoundProjectorShadow: Boolean get() = projectorState.hasBoundShadow

    // Cached environment fog state so unchanged fog skips uniform broadcasts across all blend/masked instances.
    internal val fogStateCache = WaterFogStateCache()
    internal val aerialFogStateCache = AerialFogStateCache()
    internal val underwaterCausticsStateCache = UnderwaterCausticsStateCache()
    internal var lastLighting: Lighting = Lighting()

    // Cached amblit state applied automatically to newly created lit/masked instances.
    internal var lastAmblitReady: Boolean = false
    internal var lastAmblitGrey: Float = 0f
    internal val lastAmblitDir = floatArrayOf(0f, 0f, 1f)
    internal var lastAmblitWeight: Float = 0f

    /** Count of retired MaterialInstances waiting for safe reclamation. */
    val retiredInstanceCount: Int get() = retiredInstances.size

    /** Count of retired Filament Material shaders waiting for zero-reference reclamation. */
    val retiredMaterialCount: Int get() = retiredMaterials.size

    internal fun unbindShadowOnRetiredInstance(mi: MaterialInstance) {
        projectorShadowScope.onInstanceRetired(mi)
        if (projectorState.hasBoundShadow && safeMaterialNativeObject(mi) != 0L) {
            applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
        }
    }

    internal fun unbindLocalBoxProbeOnRetiredInstance(mi: MaterialInstance) {
        val probeId = localBoxProbeBuckets.onInstanceRetired(mi)
        val hadBucketSh = probeId != null && localBoxProbeBuckets.hasBoundDiffuseSh(probeId)
        if ((probeId != null || localBoxProbeState.hasBoundProbe) && safeMaterialNativeObject(mi) != 0L) {
            applyLocalBoxProbeToInstance(mi, null, null, LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND)
            if (hadBucketSh && iblDiffuseShState.ready) {
                applyIblDiffuseShToInstance(mi)
            }
        }
    }

    /**
     * Retire all cached material instances isolated for [isolationKey] (typically an animated
     * prim's `localId`) into the deferred reclamation set so they are safely destroyed once
     * detached from all Filament renderables. Never retires shared (`isolationKey == 0L`) entries.
     */
    fun retireIsolated(isolationKey: Long): Int = retireIsolatedImpl(isolationKey)

    /**
     * Updates the active [DeviceTier], resizes all five Filament [MaterialInstance] caches
     * to match [RenderTierPolicy.forTier], retires shared-cache instances backed by disabled
     * materials, cancels pending warmups for disabled materials, and enqueues disabled optional
     * [Material] handles for safe deferred destruction. Unchanged tiers are no-ops.
     *
     * Must be invoked on the Filament render thread.
     */
    fun updateDeviceTier(tier: DeviceTier) = updateDeviceTierImpl(tier)

    /**
     * Retire all cached planar mirror [MaterialInstance]s for [mirrorLocalId] into [retiredInstances]
     * so [reclaimUnusedRetired] destroys them safely once detached from all Filament renderables.
     * Unbinds any live planar mirror texture on retired instances first so resizing or releasing
     * the offscreen mirror target never leaves a dangling texture reference.
     */
    fun retireMirror(mirrorLocalId: Long): Boolean = mirrorInstances.evictWhere { it.mirrorLocalId == mirrorLocalId } > 0

    /**
     * Resize all five Filament [MaterialInstance] caches to match a new [app.linkpoint.viewer.MemoryBudgetProfile]
     * and retire excess oldest instances for safe reclamation by [reclaimUnusedRetired].
     *
     * Must be invoked on the Filament render thread.
     */
    fun resizeCaches(
        maxUnlit: Int,
        maxLit: Int,
        maxLitMasked: Int,
        maxLitBlend: Int,
        maxMirror: Int = cacheCapsFor(activeDeviceTier).maxMirror,
        maxLitRefract: Int = cacheCapsFor(activeDeviceTier).maxLitRefract,
        maxAvatarSkinSss: Int = cacheCapsFor(activeDeviceTier).maxAvatarSkinSss,
        maxAvatarSkinSssMask: Int = cacheCapsFor(activeDeviceTier).maxAvatarSkinSssMask,
    ) = resizeCachesImpl(maxUnlit, maxLit, maxLitMasked, maxLitBlend, maxMirror, maxLitRefract, maxAvatarSkinSss, maxAvatarSkinSssMask)

    /**
     * Evict cached [MaterialInstance] entries into the retired set so [reclaimUnusedRetired]
     * can safely destroy those no longer bound to any live world or HUD renderable.
     *
     * Must be invoked on the Filament render thread.
     */
    fun trimCaches(aggressive: Boolean) = trimCachesImpl(aggressive)

    /**
     * Safely destroy retired [MaterialInstance] objects that are no longer referenced by any live
     * renderable primitive in [activeNativeObjects] (matched by Filament native pointer `Long`,
     * because `RenderableManager.getMaterialInstanceAt` returns fresh Java wrapper objects),
     * preventing native heap growth across long sessions with texture eviction or preview-mip
     * promotion. Also destroys any retired [Material] shaders once zero live or retired
     * [MaterialInstance]s (and no active `defaultInstance` bindings) reference them.
     */
    fun reclaimUnusedRetired(activeNativeObjects: Set<Long>): Int = reclaimUnusedRetiredImpl(activeNativeObjects)

    internal var loggedRetiredDestroyRefusal = false

    internal fun validBindableTexture(texture: Texture?): Texture? = texture?.takeIf {
        safeTextureNativeObject(it) != 0L && !isTexturePendingDestroy(it)
    }

    /**
     * Rebind every cached/retired [MaterialInstance] sampler that currently references [oldTexture]
     * to [replacement] (or [white] when evicted) BEFORE `engine.destroyTexture(oldTexture)` runs.
     *
     * Filament 1.81's `FMaterialInstance::commit()` validates every bound sampler on dirty/rendered
     * instances and aborts with `SIGABRT` if any sampler holds a destroyed texture handle.
     */
    fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?) {
        onBeforeDestroyTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode = false)
    }

    fun onBeforeDestroyTexture(
        oldTexture: Texture,
        replacement: Texture?,
        replacementRequiresShaderSrgbDecode: Boolean,
        replacementIsRg8: Boolean = false,
    ) = onBeforeDestroyTextureImpl(oldTexture, replacement, replacementRequiresShaderSrgbDecode, replacementIsRg8)

    internal var terrainInstance: MaterialInstance? = null
    internal var unlitTerrainInstance: MaterialInstance? = null

    /** Shared lit terrain [MaterialInstance], or null when terrain is unlit or unregistered. */
    val terrainMaterialInstance: MaterialInstance? get() = terrainInstance

    /**
     * Register the shared lit terrain [MaterialInstance] so [reproject], [reamblit], [refog],
     * and [onBeforeDestroyTexture] keep terrain projector, amblit, and underwater-fog uniforms
     * synchronized with the rest of the lit world.
     */
    fun registerTerrainInstance(mi: MaterialInstance) {
        terrainInstance = mi
        mi.setParameter("uUseProjector", 0f)
        mi.setParameter("uProjMap", white, sampler)
        mi.setParameter("uUseProjector1", 0f)
        applyProjectorShadowToInstance(mi, null, null)
        mi.setParameter("uAmblitGrey", 0f)
        mi.setParameter("uAmblitLightDir", 0f, 0f, 1f)
        mi.setParameter("uAmblitWeight", 0f)
        mi.setParameter("uWaterFogColor", 0f, 0f, 0f)
        mi.setParameter("uWaterFogDensity", 0f)
        mi.setParameter("uWaterFogKS", 1f)
        mi.setParameter("uWaterHeight", -1e6f)
        if (mi.material.hasParameter("uAerialFogParams")) {
            mi.setParameter("uAerialFogParams", 0f, 0f, 36f, 0f)
            mi.setParameter("uAerialFogColor", 0f, 0f, 0f)
            mi.setParameter("uAerialFogInscatterColor", 0f, 0f, 0f)
            mi.setParameter("uAerialFogLightDirPower", 0f, 0f, 1f, 6.5f)
        }
        applyCachedLitGlobals(mi, includeFog = true)
    }

    /** Unregister the terrain [MaterialInstance] prior to destroying it. */
    fun unregisterTerrainInstance(mi: MaterialInstance) {
        if (terrainInstance === mi) {
            terrainInstance = null
        }
        projectorShadowScope.onInstanceRetired(mi)
    }

    /**
     * Unregister a replaced lit terrain [MaterialInstance] and enqueue it in [retiredInstances]
     * so [reclaimUnusedRetired] destroys it safely once detached from all terrain chunks.
     */
    fun retireTerrainInstance(mi: MaterialInstance) {
        unregisterTerrainInstance(mi)
        val _ = retiredInstances.add(mi)
    }

    /**
     * Create a caller-owned unlit opaque [MaterialInstance] (`prim.mat`) for software OpenGL ES
     * terrain chunks. Unlike [face], the returned instance is NOT inserted into [instances] and
     * cannot be evicted or destroyed by [trimCaches] or [reclaimUnusedRetired]; the caller owns
     * its lifetime and must unregister and destroy it in [TerrainRenderer.destroy].
     */
    fun createUnlitTerrainInstance(
        colorR: Float = 0.45f,
        colorG: Float = 0.52f,
        colorB: Float = 0.36f,
        colorA: Float = 1f,
        light: Lighting = lastLighting,
        outputLinear: Boolean = false,
    ): MaterialInstance = createUnlitTerrainInstanceImpl(colorR, colorG, colorB, colorA, light, outputLinear)

    /** Register a caller-owned unlit terrain [MaterialInstance] so [relight], [refog], and [reaerialFog] keep it in sync. */
    fun registerUnlitTerrainInstance(mi: MaterialInstance) {
        unlitTerrainInstance = mi
        applyLight(mi, lastLighting)
        applyCachedWorldFog(mi)
    }

    /** Unregister the caller-owned unlit terrain [MaterialInstance] prior to destroying it. */
    fun unregisterUnlitTerrainInstance(mi: MaterialInstance) {
        if (unlitTerrainInstance === mi) {
            unlitTerrainInstance = null
        }
    }

    /**
     * Duplicate [template] for static hardware instancing with per-instance tinting enabled,
     * copying all active texture sampler bindings (and any per-probe local box probe bucket
     * membership for lit clones) and registering the clone in [Materials]'s static batch lifecycle
     * registries in one atomic step.
     *
     * Callers own the returned [MaterialInstance] and must call [unregisterStaticBatchInstance]
     * before destroying it.
     */
    fun duplicateStaticBatchInstance(
        template: MaterialInstance,
        isLit: Boolean,
    ): MaterialInstance = duplicateStaticBatchInstanceImpl(template, isLit)

    /**
     * Register a batch-owned lit [MaterialInstance] duplicated for static hardware instancing so
     * global fog, aerial fog, amblit, local probe, diffuse SH, and projector updates stay in sync.
     */
    fun registerStaticBatchLitInstance(mi: MaterialInstance, localProbeId: Long = 0L) {
        val _ = staticBatchLitInstances.add(mi)
        applyCachedLitGlobals(mi, includeFog = true, localProbeId = localProbeId)
    }

    /**
     * Register a batch-owned unlit [MaterialInstance] duplicated for static hardware instancing so
     * [relight], [refog], and [reaerialFog] keep it in sync.
     */
    fun registerStaticBatchUnlitInstance(mi: MaterialInstance) = registerStaticBatchUnlitInstanceImpl(mi)

    /** Unregister a batch-owned static instancing [MaterialInstance] prior to destroying it. */
    fun unregisterStaticBatchInstance(mi: MaterialInstance) = unregisterStaticBatchInstanceImpl(mi)

    /**
     * Broadcast tier-gated procedural underwater caustics uniforms to all active and retired
     * lit prim, masked, blended, refractive, avatar-skin, static-batch, and mirror material
     * instances. Skips all JNI calls when disabled (`strength <= 0.001f`) after zeroing once.
     */
    fun updateUnderwaterCaustics(
        strength: Float,
        timeSeconds: Float,
        colorR: Float,
        colorG: Float,
        colorB: Float,
        frozen: Boolean = false,
    ) = updateUnderwaterCausticsImpl(strength, timeSeconds, colorR, colorG, colorB, frozen)

    /** Register an active particle [MaterialInstance] so [refog] and [reaerialFog] keep it in sync. */
    fun registerParticleInstance(mi: MaterialInstance) {
        val _ = particleInstances.add(mi)
        applyCachedWorldFog(mi)
    }

    /** Unregister an active particle [MaterialInstance] prior to destroying it. */
    fun unregisterParticleInstance(mi: MaterialInstance) {
        val _ = particleInstances.remove(mi)
    }

    /**
     * Register a caller-owned world [MaterialInstance] (such as a water-prim wall using `prim_blend`)
     * that manages its own water fog but needs live region aerial fog updates from [reaerialFog].
     */
    fun registerAerialFogOnlyInstance(mi: MaterialInstance) {
        val _ = aerialFogOnlyInstances.add(mi)
        applyCachedAerialFog(mi)
    }

    /** Unregister an aerial-fog-only [MaterialInstance] prior to destroying it. */
    fun unregisterAerialFogOnlyInstance(mi: MaterialInstance) {
        val _ = aerialFogOnlyInstances.remove(mi)
    }

    /** Bind the currently cached aerial perspective uniforms (or neutral zero-density fog if not yet ready). */
    fun applyCachedAerialFog(mi: MaterialInstance) {
        if (aerialFogStateCache.ready) {
            applyAerialFogParams(mi)
        } else {
            applyNeutralAerialFogParams(mi)
        }
    }

    internal inline fun forEachRetiredLitPrimInstance(action: (MaterialInstance) -> Unit) {
        for (mi in retiredLitInstances) action(mi)
        for (mi in retiredLitMaskedInstances) action(mi)
        for (mi in retiredLitBlendInstances) action(mi)
        for (mi in retiredLitRefractInstances) action(mi)
        for (mi in retiredAvatarSkinSssInstances) action(mi)
        for (mi in retiredAvatarSkinSssMaskInstances) action(mi)
    }

    internal inline fun forEachLitPrimInstance(action: (MaterialInstance) -> Unit) {
        forEachActiveLitPrimInstance(action)
        forEachRetiredLitPrimInstance(action)
    }

    internal inline fun forEachLitAndMaskedInstance(action: (MaterialInstance) -> Unit) {
        forEachLitPrimInstance(action)
        terrainInstance?.let { mi ->
            if (safeMaterialNativeObject(mi) != 0L) action(mi)
        }
    }

    internal fun retiredLitIterable(): Iterable<MaterialInstance> = sequence {
        yieldAll(retiredLitInstances)
        yieldAll(retiredLitMaskedInstances)
        yieldAll(retiredLitBlendInstances)
        yieldAll(retiredLitRefractInstances)
        yieldAll(retiredAvatarSkinSssInstances)
        yieldAll(retiredAvatarSkinSssMaskInstances)
    }.asIterable()

    internal fun isActiveLitPoolInstance(mi: MaterialInstance): Boolean = mi !in retiredLitInstances &&
        mi !in retiredLitMaskedInstances &&
        mi !in retiredLitBlendInstances &&
        mi !in retiredLitRefractInstances &&
        mi !in retiredAvatarSkinSssInstances &&
        mi !in retiredAvatarSkinSssMaskInstances &&
        mi !in retiredInstances

    /** A shared material instance for one face appearance (colour, glow, texture, transform, PBR base color, KHR UV transform, mask cutoff, and culling). */
    fun face(
        app: FaceAppearance,
        texture: Texture?,
        blend: Boolean,
        light: Lighting,
        doubleSided: Boolean = false,
        isolationKey: Long = 0L,
        outputLinear: Boolean = true,
        hud: Boolean = false,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        masked: Boolean = false,
        cutoff: Float = 0.5f,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        allowTwoPassBlend: Boolean = true,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        stripTint: Boolean = false,
    ): MaterialInstance = faceImpl(app, texture, blend, light, doubleSided, isolationKey, outputLinear, hud, pbr, khr, masked, cutoff, baseTextureRequiresShaderSrgbDecode, allowTwoPassBlend, emissiveTexture, emissiveKhr, emissiveTextureRequiresShaderSrgbDecode, stripTint)

    /**
     * A shared lit material instance for one face appearance. Lit faces need no
     * hand-rolled light parameters — the scene's IndirectLight and the directional sun
     * light them — so [applyLight] is never called on these.
     *
     * With no resolved PBR values the pinned sDefault factors apply (roughness/
     * metallic 1.0, base colour white — design §6, session 182). With [pbr], the
     * resolved asset + override values drive the instance (Phase 4 end-to-end,
     * step 2): roughness/metallic from the resolve, and the material base colour
     * multiplies the face colour.
     *
     * [texture] is the texture the face actually samples — the caller passes the
     * effective base-colour texture (design §6, step 4): the resolved material's
     * BASE_COLOR texture when it supplies one, else the face (TE) texture.
     * [khr] is that material texture's KHR_texture_transform, applied in the shader
     * after the TE transform (pinned textureUtilV.glsl order); null means identity.
     * The transform is only honoured when the material supplies the texture — the
     * caller passes null otherwise, so a face texture never picks up a stray
     * material transform.
     *
     * The other three PBR channels (design §6, step 5; pinned official viewer
     * cf58687, llfetchedgltfmaterial.cpp bind): [normalTexture] /
     * [mrTexture] / [emissiveTexture] are the resolved material's textures for
     * those slots, or null — there is no face-texture fallback for them. Each has
     * its own KHR transform ([normalKhr] / [mrKhr] / [emissiveKhr]), honoured only
     * when that slot's material texture is the sampled one, matching the viewer's
     * four separate transform uniforms (pbropaqueV.glsl: one varying per channel).
     * The resolved emissive factor multiplies the sampled emissive texture
     * (pbropaqueF.glsl:103–104); the MR texture's G channel multiplies roughness
     * and its B channel multiplies metallic (pbropaqueF.glsl:99–101), and its R
     * (occlusion) channel feeds Filament's `material.ambientOcclusion` in both lit
     * materials (design §6, occlusion bullet; the viewer carries R
     * unmultiplied into the G-buffer and has no occlusion factor at all).
     * A missing channel texture binds [white] and its use-flag stays
     * 0, which is the viewer's always-bound fallback (flat normal / white)
     * reduced to the factors alone: no normal map leaves material.normal at the
     * geometric normal, no MR/emissive map leaves the resolved factors.
     */
    fun faceLit(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        clearcoatTexture: Texture? = null,
        clearcoatKhr: TextureTransform? = null,
        clearcoatChannelMask: Float = 0f,
        clearcoatNormalTexture: Texture? = null,
        clearcoatNormalKhr: TextureTransform? = null,
        clearcoatNormalMapIsRg8: Boolean = false,
        sheenTexture: Texture? = null,
        sheenKhr: TextureTransform? = null,
        sheenChannelMask: Float = 0f,
        sheenTextureRequiresShaderSrgbDecode: Boolean = false,
        anisotropyTexture: Texture? = null,
        anisotropyKhr: TextureTransform? = null,
        stripTint: Boolean = false,
        localProbeId: Long = 0L,
    ): MaterialInstance = resolveLitFaceInstance(
        material = primLit,
        extendedMaterial = primLitExt,
        extendedProbeMaterial = primLitExtProbe,
        instancedTintBaseName = MATERIAL_PRIM_LIT,
        cache = litInstances,
        cacheKind = CacheKind.LIT,
        app = app,
        texture = texture,
        resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR,
        khr = khr,
        normalTexture = normalTexture,
        normalKhr = normalKhr,
        mrTexture = mrTexture,
        mrKhr = mrKhr,
        emissiveTexture = emissiveTexture,
        emissiveKhr = emissiveKhr,
        emissiveMask = emissiveMask,
        legacyNormalUv = legacyNormalUv,
        normalMapIsRg8 = normalMapIsRg8,
        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
        isolationKey = isolationKey,
        occlusionTexture = occlusionTexture,
        occlusionKhr = occlusionKhr,
        specularTexture = specularTexture,
        specularKhr = specularKhr,
        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
        specularChannelMask = specularChannelMask,
        clearcoatTexture = clearcoatTexture,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatNormalTexture = clearcoatNormalTexture,
        clearcoatNormalKhr = clearcoatNormalKhr,
        clearcoatNormalMapIsRg8 = clearcoatNormalMapIsRg8,
        sheenTexture = sheenTexture,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenTextureRequiresShaderSrgbDecode = sheenTextureRequiresShaderSrgbDecode,
        anisotropyTexture = anisotropyTexture,
        anisotropyKhr = anisotropyKhr,
        stripTint = stripTint,
        localProbeId = localProbeId,
    )

    /**
     * A shared MASKED lit material instance (design §6, step 6): the same
     * parameters as [faceLit] on the `blending : masked` material, with the
     * discard threshold set from the resolved alpha cutoff ([cutoff], the
     * viewer's `minimum_alpha` for MASK — pinned llfetchedgltfmaterial.cpp
     * bind; Filament discards fragments below the threshold, matching the
     * viewer's strict `<` in pbropaqueF.glsl). The caller passes the resolved
     * cutoff; the value is clamped to [0,1] by the resolve, like the viewer's
     * `setAlphaCutoff`. The threshold is part of the cache key, so faces with
     * different cutoffs never share an instance.
     */
    fun faceLitMasked(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        cutoff: Float = 0.5f,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        clearcoatTexture: Texture? = null,
        clearcoatKhr: TextureTransform? = null,
        clearcoatChannelMask: Float = 0f,
        clearcoatNormalTexture: Texture? = null,
        clearcoatNormalKhr: TextureTransform? = null,
        clearcoatNormalMapIsRg8: Boolean = false,
        sheenTexture: Texture? = null,
        sheenKhr: TextureTransform? = null,
        sheenChannelMask: Float = 0f,
        sheenTextureRequiresShaderSrgbDecode: Boolean = false,
        anisotropyTexture: Texture? = null,
        anisotropyKhr: TextureTransform? = null,
        stripTint: Boolean = false,
        localProbeId: Long = 0L,
    ): MaterialInstance = resolveLitFaceInstance(
        material = primLitMask,
        extendedMaterial = primLitExtMask,
        extendedProbeMaterial = primLitExtProbeMask,
        instancedTintBaseName = MATERIAL_PRIM_LIT_MASK,
        cache = litMaskedInstances,
        cacheKind = CacheKind.LIT_MASKED,
        app = app,
        texture = texture,
        resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR,
        khr = khr,
        normalTexture = normalTexture,
        normalKhr = normalKhr,
        mrTexture = mrTexture,
        mrKhr = mrKhr,
        emissiveTexture = emissiveTexture,
        emissiveKhr = emissiveKhr,
        emissiveMask = emissiveMask,
        legacyNormalUv = legacyNormalUv,
        normalMapIsRg8 = normalMapIsRg8,
        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
        isolationKey = isolationKey,
        occlusionTexture = occlusionTexture,
        occlusionKhr = occlusionKhr,
        specularTexture = specularTexture,
        specularKhr = specularKhr,
        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
        specularChannelMask = specularChannelMask,
        clearcoatTexture = clearcoatTexture,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatNormalTexture = clearcoatNormalTexture,
        clearcoatNormalKhr = clearcoatNormalKhr,
        clearcoatNormalMapIsRg8 = clearcoatNormalMapIsRg8,
        sheenTexture = sheenTexture,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenTextureRequiresShaderSrgbDecode = sheenTextureRequiresShaderSrgbDecode,
        anisotropyTexture = anisotropyTexture,
        anisotropyKhr = anisotropyKhr,
        cutoff = cutoff,
        stripTint = stripTint,
        localProbeId = localProbeId,
    )

    /**
     * A shared transparent lit material instance backed by `prim_lit_blend.filamat` for
     * Second Life `AlphaMode.BLEND` PBR faces (glass, tinted windows, translucent hair) so they
     * receive IBL reflections, normal maps, directional lighting, projector light, amblit, and
     * underwater fog.
     */
    fun faceLitBlend(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        allowTwoPassBlend: Boolean = true,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        clearcoatTexture: Texture? = null,
        clearcoatKhr: TextureTransform? = null,
        clearcoatChannelMask: Float = 0f,
        clearcoatNormalTexture: Texture? = null,
        clearcoatNormalKhr: TextureTransform? = null,
        clearcoatNormalMapIsRg8: Boolean = false,
        sheenTexture: Texture? = null,
        sheenKhr: TextureTransform? = null,
        sheenChannelMask: Float = 0f,
        sheenTextureRequiresShaderSrgbDecode: Boolean = false,
        anisotropyTexture: Texture? = null,
        anisotropyKhr: TextureTransform? = null,
        stripTint: Boolean = false,
        localProbeId: Long = 0L,
    ): MaterialInstance = faceLitBlendImpl(app, texture, pbr, khr, normalTexture, normalKhr, mrTexture, mrKhr, emissiveTexture, emissiveKhr, emissiveMask, legacyNormalUv, normalMapIsRg8, baseTextureRequiresShaderSrgbDecode, emissiveTextureRequiresShaderSrgbDecode, isolationKey, occlusionTexture, occlusionKhr, allowTwoPassBlend, specularTexture, specularKhr, specularTextureRequiresShaderSrgbDecode, specularChannelMask, clearcoatTexture, clearcoatKhr, clearcoatChannelMask, clearcoatNormalTexture, clearcoatNormalKhr, clearcoatNormalMapIsRg8, sheenTexture, sheenKhr, sheenChannelMask, sheenTextureRequiresShaderSrgbDecode, anisotropyTexture, anisotropyKhr, stripTint, localProbeId)

    /**
     * A shared refractive lit material instance backed by `prim_lit_refract.filamat` for
     * transmissive glTF 2.0 PBR faces (`KHR_materials_transmission` + `KHR_materials_volume`).
     * Falls back cleanly to [faceLitBlend] when `prim_lit_refract` is disabled or not yet attached.
     */
    fun faceLitRefract(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        allowTwoPassBlend: Boolean = true,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        localProbeId: Long = 0L,
        transmissionThicknessTexture: Texture? = null,
        transmissionKhr: TextureTransform? = null,
        thicknessKhr: TextureTransform? = null,
        transmissionThicknessChannelMask: Float = 0f,
    ): MaterialInstance = faceLitRefractImpl(app, texture, pbr, khr, normalTexture, normalKhr, mrTexture, mrKhr, emissiveTexture, emissiveKhr, emissiveMask, legacyNormalUv, normalMapIsRg8, baseTextureRequiresShaderSrgbDecode, emissiveTextureRequiresShaderSrgbDecode, isolationKey, occlusionTexture, occlusionKhr, allowTwoPassBlend, specularTexture, specularKhr, specularTextureRequiresShaderSrgbDecode, specularChannelMask, localProbeId, transmissionThicknessTexture, transmissionKhr, thicknessKhr, transmissionThicknessChannelMask)

    /**
     * A shared opaque subsurface avatar skin material instance backed by `avatar_skin_sss.filamat`.
     * Falls back cleanly to [faceLit] when `avatar_skin_sss` is disabled or not yet attached.
     */
    fun faceAvatarSkinSubsurface(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        localProbeId: Long = 0L,
    ): MaterialInstance = faceAvatarSkinSubsurfaceImpl(app, texture, pbr, khr, normalTexture, normalKhr, mrTexture, mrKhr, emissiveTexture, emissiveKhr, emissiveMask, legacyNormalUv, normalMapIsRg8, baseTextureRequiresShaderSrgbDecode, emissiveTextureRequiresShaderSrgbDecode, isolationKey, occlusionTexture, occlusionKhr, specularTexture, specularKhr, specularTextureRequiresShaderSrgbDecode, specularChannelMask, localProbeId)

    /**
     * A shared masked subsurface avatar skin material instance backed by `avatar_skin_sss_mask.filamat`.
     * Falls back cleanly to [faceLitMasked] when `avatar_skin_sss_mask` is disabled or not yet attached.
     */
    fun faceAvatarSkinSubsurfaceMasked(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        cutoff: Float = 0.5f,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
        occlusionTexture: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        specularTexture: Texture? = null,
        specularKhr: TextureTransform? = null,
        specularTextureRequiresShaderSrgbDecode: Boolean = false,
        specularChannelMask: Float = 0f,
        localProbeId: Long = 0L,
    ): MaterialInstance = faceAvatarSkinSubsurfaceMaskedImpl(app, texture, pbr, khr, normalTexture, normalKhr, mrTexture, mrKhr, emissiveTexture, emissiveKhr, cutoff, emissiveMask, legacyNormalUv, normalMapIsRg8, baseTextureRequiresShaderSrgbDecode, emissiveTextureRequiresShaderSrgbDecode, isolationKey, occlusionTexture, occlusionKhr, specularTexture, specularKhr, specularTextureRequiresShaderSrgbDecode, specularChannelMask, localProbeId)

    fun applyLight(mi: MaterialInstance, l: Lighting) = applyLightImpl(mi, l)

    /** Re-apply the lighting to every cached world face instance (when the environment changes). */
    fun relight(l: Lighting) = relightImpl(l)

    fun refog(l: Lighting) = refogImpl(l)

    internal fun applyFogParams(mi: MaterialInstance, l: Lighting) {
        applyPrimWaterFog(mi, fogStateCache.color, l.fogDensity, l.fogKS, l.waterHeight)
    }

    /**
     * Broadcast Z-up above-water aerial perspective uniforms to active and still-native retired
     * world unlit prim, particle, water-prim wall, static-batch, lit prim, terrain, and mirror
     * instances when a parameter changes beyond epsilon. HUD instances remain neutral.
     */
    fun reaerialFog(plan: FilamentAerialFogPlan, activeLightDir: FloatArray) = reaerialFogImpl(plan, activeLightDir)

    /**
     * The water-fog uniforms for one water prim's walls (studio-plan
     * water prims, Phase 5 track): unlike [applyFogParams], which takes the
     * region's [Lighting] fog, a prim's walls are fogged by the prim's OWN
     * water — its face-0 colour, its clarity-derived density, its water
     * level — because the eye→fragment ray passes through that prim's water.
     * `fogKS` is `1 / max(lightDir.z, 0.3)` (`llsettingsvo.cpp:1123`), the
     * same formula [Lighting.fogKS] uses; the caller passes the live light
     * direction's value.
     */
    fun applyPrimWaterFog(mi: MaterialInstance, fogColor: FloatArray, fogDensity: Float, fogKS: Float, waterHeight: Float) {
        mi.setParameter("uWaterFogColor", fogColor[0], fogColor[1], fogColor[2])
        mi.setParameter("uWaterFogDensity", fogDensity)
        mi.setParameter("uWaterFogKS", fogKS)
        mi.setParameter("uWaterHeight", waterHeight)
    }

    /**
     * The displacer-cut uniforms for one water.mat instance (Killer Frost
     * water prims, spec §3 `d`/`x`/`k`; Phase 5 track, step (c)+(d)): the
     * caller passes the cuts already selected for this water's level
     * ([WaterPrimRender.cutsForLevel]) — the Z-range straddle test is
     * CPU-side, so the shader tests XY only. The list is packed into the
     * [WaterPrimRender.MAX_DISPLACERS] slots in order; missing slots are
     * zeroed, and `uDisplacerCount` gates every slot in the shader, so a
     * stale slot is never read. Set unconditionally per sync, like the
     * other water uniforms — the same contract as [applyPrimWaterFog].
     */
    fun applyDisplacers(mi: MaterialInstance, cuts: List<WaterPrimRender.DisplacerCutGeometry>) = applyDisplacersImpl(mi, cuts)

    /**
     * Push up to two bound spot-light projectors' frustums and gobo textures into every cached
     * lit, lit-masked, lit-blend, and terrain instance for the `postLighting` terms.
     * Passing an empty list unbinds both projector slots and clears any bound shadow atlas.
     */
    fun reproject(
        projectors: List<SpotProjector>,
        textures: List<Texture?>,
        requiresShaderSrgbDecode: List<Boolean> = emptyList(),
    ) = reprojectImpl(projectors, textures, requiresShaderSrgbDecode)

    /**
     * Single-projector overload of [reproject] (binds slot 0 and clears slot 1).
     */
    fun reproject(
        projector: SpotProjector?,
        texture: Texture?,
        requiresShaderSrgbDecode: Boolean = false,
    ) = reprojectImpl2(projector, texture, requiresShaderSrgbDecode)

    /**
     * Explicit shadow-binding overload of [reproject]: when [shadowTexture] and
     * [lightSpaceMatrix] are supplied, the shader samples the dedicated depth shadow atlas with
     * manual bilinear PCF; passing nulls clears the shadow binding and falls back to
     * `uProjShadow = 1f`.
     */
    fun reproject(
        projector: SpotProjector?,
        texture: Texture?,
        shadowTexture: Texture?,
        lightSpaceMatrix: FloatArray?,
        requiresShaderSrgbDecode: Boolean = false,
    ) = reprojectImpl3(projector, texture, shadowTexture, lightSpaceMatrix, requiresShaderSrgbDecode)

    /**
     * Update only the changed projector depth shadow atlas uniforms.
     *
     * When binding an active shadow texture (`shadowTexture != null`), updates are scoped strictly
     * to active lit instances whose native handle is in [scopedNativeHandles] (or all active lit
     * instances when null) and exclude retired material pools (`retiredLitInstances`,
     * `retiredLitMaskedInstances`, `retiredLitBlendInstances`). Already-synced instances receive
     * the minimal delta (e.g. 1 JNI call for `uProjShadowMap` on stationary spotlights), while
     * newly entering instances receive a full shadow sync.
     *
     * Passing nulls transitions `uUseProjShadowMap` to `0f` and rebinds `uProjShadowMap` back to
     * [white] across BOTH active and retired pools so target resize or teardown never leaves a
     * dangling depth texture handle.
     */
    fun bindProjectorShadowMap(
        shadowTexture: Texture?,
        lightSpaceMatrix: FloatArray?,
        lightSpaceMatrix1: FloatArray? = null,
        activeSlotCount: Int = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) {
            if (lightSpaceMatrix1 != null && lightSpaceMatrix1.size >= 16) 2 else 1
        } else {
            0
        },
        atlasSlotSize: Int = projectorState.currentShadowAtlasSlotSize,
        scopedNativeHandles: Set<Long>? = null,
    ) = bindProjectorShadowMapImpl(shadowTexture, lightSpaceMatrix, lightSpaceMatrix1, activeSlotCount, atlasSlotSize, scopedNativeHandles)

    /**
     * Lazily sync any active lit [MaterialInstance]s whose native handle is in
     * [scopedNativeHandles] and that entered a bound projector's influence sphere on a frame where
     * the shadow atlas was not redrawn.
     */
    fun syncScopedProjectorShadowInstances(scopedNativeHandles: Set<Long>) = syncScopedProjectorShadowInstancesImpl(scopedNativeHandles)

    internal fun localBoxProbeCapsFor(mat: Material): LocalBoxProbeBindingLogic.BoxProbeParamCaps = localBoxProbeCapsCache.getOrPut(mat) {
        LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { name -> mat.hasParameter(name) }
    }

    /**
     * Bind or unbind the active oriented box reflection probe cubemap and volume parameters.
     * Active bindings update only active cached lit prim [MaterialInstance]s (skipping retired
     * pools), while passing `probeTexture = null`, `uniforms = null`, or `weight <= 0` resets
     * `uLocalProbeWeight` to `0f` and rebinds `uLocalProbeMap` back to [whiteCubemap] across both
     * active and retired pools so deferred destruction never leaves dangling sampler handles.
     */
    internal fun bindLocalBoxProbe(
        probeTexture: Texture?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
    ) = bindLocalBoxProbeImpl(probeTexture, uniforms)

    /**
     * Bind or unbind the oriented box reflection probe cubemap and volume parameters for a single
     * per-probe instance bucket [probeLocalId]. Updates only active lit [MaterialInstance]s whose
     * [LitMaterialKey.localProbeId] matches [probeLocalId], avoiding scene-wide O(N) broadcasts.
     */
    internal fun bindLocalBoxProbeBucket(
        probeLocalId: Long,
        probeTexture: Texture?,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
        diffuseSh12: FloatArray? = null,
    ) = bindLocalBoxProbeBucketImpl(probeLocalId, probeTexture, uniforms, diffuseSh12)

    /**
     * Zero-allocation scalar-input variant of [bindLocalBoxProbeBucket] that checks transform,
     * scale, mip level, intensity, weight, texture identity, and optional 12-float 2-band diffuse
     * SH before building [LocalBoxProbeBindingLogic.BoxProbeUniforms] or [Vec3] axis objects.
     */
    internal fun bindLocalBoxProbeBucketFromTransform(
        probeLocalId: Long,
        probeTexture: Texture?,
        centerX: Float,
        centerY: Float,
        centerZ: Float,
        rotX: Float,
        rotY: Float,
        rotZ: Float,
        rotW: Float,
        halfExtentX: Float,
        halfExtentY: Float,
        halfExtentZ: Float,
        maxMipLevel: Float,
        iblIntensity: Float,
        weight: Float,
        diffuseSh12: FloatArray? = null,
    ) = bindLocalBoxProbeBucketFromTransformImpl(probeLocalId, probeTexture, centerX, centerY, centerZ, rotX, rotY, rotZ, rotW, halfExtentX, halfExtentY, halfExtentZ, maxMipLevel, iblIntensity, weight, diffuseSh12)

    /**
     * Unbind any previously bound per-probe buckets whose `localId` is no longer in
     * [activeProbeIds], resetting only those stale buckets back to [whiteCubemap] and weight `0f`.
     */
    internal fun unbindInactiveLocalBoxProbes(activeProbeIds: Set<Long>) {
        val _ = localBoxProbeBuckets.unbindInactiveProbes(
            activeProbeIds = activeProbeIds,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
        )
    }

    /**
     * Unbind all active and retired lit prim [MaterialInstance]s back to [whiteCubemap] with
     * `uLocalProbeWeight = 0f` only when a global or per-probe bucket local box probe is currently
     * bound. Returns immediately in O(1) with zero allocations and zero JNI calls when no local
     * box probe is bound.
     */
    fun unbindLocalBoxProbeIfBound() {
        if (!localBoxProbeState.hasBoundProbe && !localBoxProbeBuckets.hasAnyBoundProbe()) return
        unbindLocalBoxProbeToWhiteCubemap()
    }

    /**
     * Unconditionally rebind all active and retired lit prim [MaterialInstance]s back to
     * [whiteCubemap] with `uLocalProbeWeight = 0f` before [LocalProbeCapturePass.releaseTargets]
     * or [LocalProbeCapturePass.destroy] retires any local probe cubemap.
     */
    fun unbindLocalBoxProbeToWhiteCubemap() = unbindLocalBoxProbeToWhiteCubemapImpl()

    /**
     * Rebind all active buckets referencing [retiringTextures] and all 6 retired lit prim pools
     * back to [whiteCubemap] before [LocalProbeCapturePass.destroyRetired] enqueues deferred
     * texture destruction, preventing dangling cubemap handles in Filament `FMaterialInstance::commit()`.
     */
    fun unbindLocalBoxProbeIfRetiring(retiringTextures: Collection<Texture>) = unbindLocalBoxProbeIfRetiringImpl(retiringTextures)

    internal fun shadowParamCapsFor(mat: Material): ProjectorShadowBindingLogic.ShadowParamCaps = shadowParamCapsCache.getOrPut(mat) {
        ProjectorShadowBindingLogic.ShadowParamCaps.resolve { name -> mat.hasParameter(name) }
    }

    /**
     * Returns a dedicated [MaterialInstance] for a Second Life planar mirror prim (`isMirror == true`),
     * backed by `prim_mirror.filamat` (or falling back cleanly to [faceLit] if `prim_mirror` is unavailable).
     *
     * Keyed per `(mirrorLocalId, PBR/legacy surface attributes, textures, transforms)` so distinct
     * faces on the same mirror prim keep independent PBR uniforms while identical faces share an
     * instance.
     */
    fun faceMirror(
        app: FaceAppearance,
        mirrorLocalId: Long,
        texture: Texture? = null,
        pbr: ResolvedPbr? = null,
        khr: TextureTransform? = null,
        normalTexture: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null,
        mrKhr: TextureTransform? = null,
        legacyNormalUv: Boolean = false,
        normalMapIsRg8: Boolean = false,
        baseTextureRequiresShaderSrgbDecode: Boolean = false,
        isolationKey: Long = 0L,
    ): MaterialInstance = faceMirrorImpl(app, mirrorLocalId, texture, pbr, khr, normalTexture, normalKhr, mrTexture, mrKhr, legacyNormalUv, normalMapIsRg8, baseTextureRequiresShaderSrgbDecode, isolationKey)

    /**
     * Bind or unbind the dedicated planar mirror reflection texture and `proj * view` matrix,
     * scoping active sampling (`uUseMirrorMap = 1f`) strictly to [activeMirrorLocalId] while
     * unbinding all secondary entries in [mirrorInstances] to the glossy IBL fallback
     * (`uUseMirrorMap = 0f`). Passing `texture = null` or `activeMirrorLocalId = null` immediately
     * unbinds `uMirrorMap` on every live mirror instance (replacing it with [white]) so
     * [PlanarMirrorPass] can safely write to its `RenderTarget` without a read/write feedback loop.
     */
    fun bindPlanarMirrorMap(
        texture: Texture?,
        mirrorMatrix: FloatArray?,
        activeMirrorLocalId: Long? = null,
        strength: Float = 1f,
        maxLod: Float = 0f,
    ) = bindPlanarMirrorMapImpl(texture, mirrorMatrix, activeMirrorLocalId, strength, maxLod)

    internal fun mirrorParamCapsFor(mat: Material): MirrorBindingLogic.MirrorParamCaps = mirrorParamCapsCache.getOrPut(mat) {
        MirrorBindingLogic.MirrorParamCaps.resolve { name -> mat.hasParameter(name) }
    }

    fun reamblit(grey: Float, lightDir: FloatArray, weight: Float) = reamblitImpl(grey, lightDir, weight)

    internal fun iblDiffuseShCapsFor(mat: Material): IblDiffuseShBindingLogic.IblDiffuseShParamCaps = iblDiffuseShCapsCache.getOrPut(mat) {
        IblDiffuseShBindingLogic.IblDiffuseShParamCaps.resolve { name -> mat.hasParameter(name) }
    }

    internal fun hasUnderwaterCausticsParam(mat: Material): Boolean = resolveUnderwaterCausticsSupport(underwaterCausticsCapsCache, mat) { name -> mat.hasParameter(name) }

    internal fun applyIblDiffuseShToInstance(
        mi: MaterialInstance,
        coeffs: FloatArray = iblDiffuseShState.coeffs,
    ) {
        val caps = iblDiffuseShCapsFor(mi.material)
        IblDiffuseShBindingLogic.applyIblDiffuseShParams(
            coeffs = coeffs,
            caps = caps,
            setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
        )
    }

    /**
     * Broadcasts 2-band diffuse spherical harmonics irradiance (`uIblDiffuseSh0..3`, pre-multiplied
     * by `IndirectLight.intensity * PI`) across all cached and retired lit prim and planar mirror
     * [MaterialInstance]s. Newly created lit prim and mirror instances inherit the cached state
     * automatically.
     */
    fun rebindIblDiffuseSh(sh12: FloatArray) = rebindIblDiffuseShImpl(sh12)

    /** Create an animated sky-beam instance backed by the mobile-compiled `beacon.filamat` shader. */
    fun createBeaconInstance(r: Float = 0.15f, g: Float = 0.92f, b: Float = 1.0f, a: Float = 0.75f): MaterialInstance? {
        val mat = beacon ?: return null
        val linearColor = LitMaterial.resolveBeaconColor(r, g, b, a)
        return mat.createInstance().apply {
            setParameter("beamColor", linearColor[0], linearColor[1], linearColor[2], linearColor[3])
            setParameter("timeSeconds", 0f)
        }
    }

    /** Create a dedicated Fresnel silhouette instance backed by `avatar_silhouette.filamat`, or `null` if not yet attached. */
    fun createAvatarSilhouetteInstance(
        revealHeight: Float = app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator.NO_CLIP_REVEAL_Z,
        lightweightMode: Boolean = false,
        normalOffset: Float = 0f,
        pulsePhase: Float = 0f,
    ): MaterialInstance? = createAvatarSilhouetteInstanceImpl(revealHeight, lightweightMode, normalOffset, pulsePhase)

    /** Safely update silhouette uniforms on [mi] using [AvatarSilhouetteBindingLogic] parameter guards. */
    fun updateAvatarSilhouetteInstance(
        mi: MaterialInstance,
        revealHeight: Float,
        lightweightMode: Boolean,
        normalOffset: Float,
        pulsePhase: Float,
    ) = updateAvatarSilhouetteInstanceImpl(mi, revealHeight, lightweightMode, normalOffset, pulsePhase)

    /** Lazily load `depth_only` and return its shared [MaterialInstance], or `null` on failure. */
    fun getOrLoadDepthOnlyInstance(): MaterialInstance? = getOrLoadDepthOnlyInstanceImpl()

    fun destroy() = destroyImpl()

    companion object {
        const val MATERIAL_DEPTH_ONLY: String = "depth_only"
        const val MATERIAL_PRIM_LIT: String = "prim_lit"
        const val MATERIAL_PRIM_LIT_LOW: String = "prim_lit_low"
        const val MATERIAL_PRIM_LIT_MASK: String = "prim_lit_mask"
        const val MATERIAL_PRIM_LIT_MASK_LOW: String = "prim_lit_mask_low"
        const val MATERIAL_TERRAIN: String = "terrain"
        const val MATERIAL_TERRAIN_LOW: String = "terrain_low"
        const val MATERIAL_PRIM_INSTANCED: String = "prim_instanced"
        const val MATERIAL_PRIM_MASK_INSTANCED: String = "prim_mask_instanced"
        const val MATERIAL_PRIM_BLEND_INSTANCED: String = "prim_blend_instanced"
        const val MATERIAL_PRIM_BLEND_2PASS_INSTANCED: String = "prim_blend_2pass_instanced"
        const val MATERIAL_PRIM_LIT_INSTANCED: String = "prim_lit_instanced"
        const val MATERIAL_PRIM_LIT_LOW_INSTANCED: String = "prim_lit_low_instanced"
        const val MATERIAL_PRIM_LIT_MASK_INSTANCED: String = "prim_lit_mask_instanced"
        const val MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED: String = "prim_lit_mask_low_instanced"
        const val MATERIAL_PRIM_LIT_BLEND_INSTANCED: String = "prim_lit_blend_instanced"
        const val MATERIAL_PRIM_LIT_BLEND_2PASS_INSTANCED: String = "prim_lit_blend_2pass_instanced"
        const val MATERIAL_PRIM_LIT_EXT_INSTANCED: String = "prim_lit_ext_instanced"
        const val MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED: String = "prim_lit_ext_mask_instanced"
        const val MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED: String = "prim_lit_ext_probe_instanced"
        const val MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED: String = "prim_lit_ext_probe_mask_instanced"
        const val MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED: String = "prim_lit_ext_proj_instanced"
        const val MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED: String = "prim_lit_ext_proj_mask_instanced"

        /**
         * Resolve the dedicated lazy-loaded `*_instanced` asset name for a canonical core prim or
         * opaque/masked extended PBR material name and [deviceTier], or `null` when [baseName] has
         * no instanced-tint variant (e.g., blended extended PBR, refractive, mirror, or avatar SSS).
         */
        fun resolveInstancedTintMaterialName(baseName: String, deviceTier: DeviceTier): String? = resolveInstancedTintMaterialNameImpl(baseName, deviceTier)

        /** Returns whether [deviceTier] should load the stripped low-tier lit material bundles. */
        fun usesLowTierLitMaterials(deviceTier: DeviceTier): Boolean = deviceTier == DeviceTier.CONSTRAINED

        /** Resolve the opaque lit prim bundle name for [deviceTier]. */
        fun resolvePrimLitMaterialName(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
            MATERIAL_PRIM_LIT_LOW
        } else {
            MATERIAL_PRIM_LIT
        }

        /** Resolve the masked lit prim bundle name for [deviceTier]. */
        fun resolvePrimLitMaskMaterialName(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
            MATERIAL_PRIM_LIT_MASK_LOW
        } else {
            MATERIAL_PRIM_LIT_MASK
        }

        /** Resolve the terrain bundle name for [deviceTier]. */
        fun resolveTerrainMaterialName(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
            MATERIAL_TERRAIN_LOW
        } else {
            MATERIAL_TERRAIN
        }

        /** Resolve the tier-specific compiled `.filamat` asset name for a canonical core material name. */
        fun resolveCoreMaterialAssetName(canonicalName: String, deviceTier: DeviceTier): String = when (canonicalName) {
            MATERIAL_PRIM_LIT -> resolvePrimLitMaterialName(deviceTier)
            MATERIAL_PRIM_LIT_MASK -> resolvePrimLitMaskMaterialName(deviceTier)
            MATERIAL_TERRAIN -> resolveTerrainMaterialName(deviceTier)
            else -> canonicalName
        }

        /** Core materials required for first-frame world rendering. */
        val CORE_MATERIAL_NAMES: List<String> = listOf(
            "prim",
            "prim_mask",
            "prim_blend",
            "prim_blend_2pass",
            "prim_lit",
            "prim_lit_mask",
            "prim_lit_blend",
            "prim_lit_blend_2pass",
            "particle",
            "particle_add",
            "particle_multiply",
            "particle_screen",
            "flat",
            "terrain",
            "sky",
            "water",
            "underwater",
            "clouds",
            "stars",
        )

        /**
         * Resolve the canonical unlit material name for [Materials.face], routing double-sided
         * non-HUD blended faces to `prim_blend_2pass` only when [allowTwoPassBlend] is true.
         */
        fun selectUnlitMaterialName(
            blend: Boolean,
            masked: Boolean,
            doubleSided: Boolean,
            allowTwoPassBlend: Boolean,
            hud: Boolean = false,
        ): String = when {
            masked -> "prim_mask"
            blend && !hud && doubleSided && allowTwoPassBlend -> WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_2PASS
            blend -> WorldRenderOptimization.SHADER_PATH_PRIM_BLEND
            else -> "prim"
        }

        /**
         * Resolve the canonical lit-blend material name for [Materials.faceLitBlend], routing
         * double-sided blended faces to `prim_lit_blend_2pass` only when [allowTwoPassBlend] is true.
         */
        fun selectLitBlendMaterialName(
            doubleSided: Boolean,
            allowTwoPassBlend: Boolean,
        ): String = if (doubleSided && allowTwoPassBlend) {
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS
        } else {
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND
        }

        /** Optional materials compiled/loaded asynchronously and attached incrementally. */
        val OPTIONAL_MATERIAL_NAMES: List<String> = listOf(
            "beacon",
            "aurora_sky",
            "god_rays",
            "weather_precip",
            "rlva_vision_sphere",
            "probe_ggx_prefilter",
            "avatar_silhouette",
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_WATER_LIT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
        )

        /** Optional and tier-gated materials eligible for async staging on runtime tier upgrades. */
        val TIER_STAGEABLE_MATERIAL_NAMES: List<String> =
            OPTIONAL_MATERIAL_NAMES + listOf(
                RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            )

        /**
         * Resolve the ordered list of core materials to preload and build at startup for [deviceTier],
         * omitting disabled blend materials and mapping lit/terrain bundles to their `*_low` variants
         * on constrained devices.
         */
        fun selectCoreStartupMaterialNames(
            deviceTier: DeviceTier,
            loadProfile: MaterialLoadProfile = MaterialLoadProfile.WORLD,
        ): List<String> = selectCoreStartupMaterialNamesForProfile(deviceTier, loadProfile)

        /** Returns whether `prim_mirror` should be loaded eagerly during [Materials] construction. */
        fun shouldLoadPrimMirrorAtStartup(deviceTier: DeviceTier, deferOptionalMaterials: Boolean = false): Boolean = !deferOptionalMaterials && RenderTierPolicy.forTier(deviceTier).allowPlanarMirrors

        /** Returns whether `water_lit` should be loaded eagerly during [Materials] construction. */
        fun shouldLoadWaterLitAtStartup(deviceTier: DeviceTier, deferOptionalMaterials: Boolean = false): Boolean = !deferOptionalMaterials && RenderTierPolicy.forTier(deviceTier).isMaterialEnabled(RenderTierPolicy.MATERIAL_WATER_LIT)

        /** Returns whether an optional/tier-gated material should be loaded eagerly during [Materials] construction. */
        fun shouldLoadOptionalMaterialAtStartup(
            deviceTier: DeviceTier,
            materialName: String,
            deferOptionalMaterials: Boolean = false,
        ): Boolean = !deferOptionalMaterials && RenderTierPolicy.forTier(deviceTier).isMaterialEnabled(materialName)

        /**
         * Resolve the ordered list of Phase 1 core shader warmup targets for [deviceTier],
         * filtering through [RenderTierPolicy.filterWarmupMaterialNames], gating optional
         * materials on their loaded state, and resolving `*_low` bundle names on constrained
         * devices.
         */
        fun selectCoreWarmupMaterialNames(
            deviceTier: DeviceTier,
            allowTwoPassBlend: Boolean = true,
            hasPrimMirror: Boolean = shouldLoadPrimMirrorAtStartup(deviceTier),
            hasWaterLit: Boolean = shouldLoadWaterLitAtStartup(deviceTier),
            hasAvatarSkinSss: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS),
            hasAvatarSkinSssMask: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK),
            hasPrimLitExt: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT),
            hasPrimLitExtMask: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK),
            hasPrimLitExtBlend: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND),
            hasPrimLitExtBlend2Pass: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS),
        ): List<String> = selectCoreWarmupMaterialNamesImpl(
            deviceTier, allowTwoPassBlend, hasPrimMirror, hasWaterLit,
            hasAvatarSkinSss, hasAvatarSkinSssMask, hasPrimLitExt, hasPrimLitExtMask, hasPrimLitExtBlend, hasPrimLitExtBlend2Pass,
        )

        /**
         * Resolve the ordered list of Phase 2 secondary shader warmup targets for [deviceTier],
         * filtering through [RenderTierPolicy.filterWarmupMaterialNames] and gating each material
         * on its loaded state.
         */
        fun selectSecondaryWarmupMaterialNames(
            deviceTier: DeviceTier,
            allowTwoPassBlend: Boolean = true,
            hasPrimLitRefract: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT),
            hasUnderwater: Boolean = true,
            hasGodRays: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_GOD_RAYS),
            hasPrimLitExtProbe: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE),
            hasPrimLitExtProbeMask: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK),
            hasPrimLitExtProbeBlend: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND),
            hasPrimLitExtProbeBlend2Pass: Boolean = shouldLoadOptionalMaterialAtStartup(deviceTier, RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS),
        ): List<String> = selectSecondaryWarmupMaterialNamesImpl(
            deviceTier, allowTwoPassBlend, hasPrimLitRefract, hasUnderwater, hasGodRays,
            hasPrimLitExtProbe, hasPrimLitExtProbeMask, hasPrimLitExtProbeBlend, hasPrimLitExtProbeBlend2Pass,
        )

        /** Optional/tier-gated shaders that are disabled on [DeviceTier.CONSTRAINED] and unloaded on downgrade. */
        val TIER_DISABLEABLE_MATERIAL_NAMES: List<String> = listOf(
            RenderTierPolicy.MATERIAL_AURORA_SKY,
            RenderTierPolicy.MATERIAL_GOD_RAYS,
            RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER,
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_WATER_LIT,
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
        )

        /** Returns whether planar mirror routing (`prim_mirror`) is permitted on [deviceTier] with [hasPrimMirror]. */
        fun shouldUsePlanarMirror(deviceTier: DeviceTier, hasPrimMirror: Boolean): Boolean = RenderTierPolicy.forTier(deviceTier).allowPlanarMirrors && hasPrimMirror

        /** Returns `"prim_mirror"` when planar mirror routing is active, or `"prim_lit"` fallback when disabled/unavailable. */
        fun resolveMirrorShaderPath(deviceTier: DeviceTier, hasPrimMirror: Boolean): String = if (shouldUsePlanarMirror(deviceTier, hasPrimMirror)) {
            RenderTierPolicy.MATERIAL_PRIM_MIRROR
        } else {
            "prim_lit"
        }

        const val DEFAULT_MAX_UNLIT_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_UNLIT_INSTANCES
        const val DEFAULT_MAX_LIT_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_LIT_INSTANCES
        const val DEFAULT_MAX_LIT_MASKED_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_LIT_MASKED_INSTANCES
        const val DEFAULT_MAX_LIT_BLEND_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_LIT_BLEND_INSTANCES
        const val DEFAULT_MAX_MIRROR_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_MIRROR_INSTANCES
        const val DEFAULT_MAX_LIT_REFRACT_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_LIT_REFRACT_INSTANCES
        const val DEFAULT_MAX_AVATAR_SKIN_SSS_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_AVATAR_SKIN_SSS_INSTANCES
        const val DEFAULT_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES: Int = RenderTierPolicy.STANDARD_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES

        const val DEFAULT_SKIN_SUBSURFACE_THICKNESS: Float = 0.35f
        const val DEFAULT_SKIN_SUBSURFACE_POWER: Float = 12.234f
        const val DEFAULT_SKIN_SUBSURFACE_COLOR_R: Float = 0.85f
        const val DEFAULT_SKIN_SUBSURFACE_COLOR_G: Float = 0.28f
        const val DEFAULT_SKIN_SUBSURFACE_COLOR_B: Float = 0.18f

        /** Per-tier ceilings for the [BoundedMaterialCache] maps owned by [Materials]. */
        data class MaterialCacheCaps(
            val maxUnlit: Int,
            val maxLit: Int,
            val maxLitMasked: Int,
            val maxLitBlend: Int,
            val maxMirror: Int = DEFAULT_MAX_MIRROR_INSTANCES,
            val maxLitRefract: Int = DEFAULT_MAX_LIT_REFRACT_INSTANCES,
            val maxAvatarSkinSss: Int = DEFAULT_MAX_AVATAR_SKIN_SSS_INSTANCES,
            val maxAvatarSkinSssMask: Int = DEFAULT_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES,
        ) {
            val total: Int get() = maxUnlit + maxLit + maxLitMasked + maxLitBlend
        }

        fun cacheCapsFor(deviceTier: DeviceTier): MaterialCacheCaps {
            val policy = RenderTierPolicy.forTier(deviceTier)
            return MaterialCacheCaps(
                maxUnlit = policy.maxUnlitMaterialInstances,
                maxLit = policy.maxLitMaterialInstances,
                maxLitMasked = policy.maxLitMaskedMaterialInstances,
                maxLitBlend = policy.maxLitBlendMaterialInstances,
                maxMirror = policy.maxMirrorMaterialInstances,
                maxLitRefract = policy.maxLitRefractMaterialInstances,
                maxAvatarSkinSss = policy.maxAvatarSkinSssMaterialInstances,
                maxAvatarSkinSssMask = policy.maxAvatarSkinSssMaskMaterialInstances,
            )
        }

        fun clampCacheCaps(
            deviceTier: DeviceTier,
            maxUnlit: Int,
            maxLit: Int,
            maxLitMasked: Int,
            maxLitBlend: Int,
            maxMirror: Int = cacheCapsFor(deviceTier).maxMirror,
            maxLitRefract: Int = cacheCapsFor(deviceTier).maxLitRefract,
            maxAvatarSkinSss: Int = cacheCapsFor(deviceTier).maxAvatarSkinSss,
            maxAvatarSkinSssMask: Int = cacheCapsFor(deviceTier).maxAvatarSkinSssMask,
        ): MaterialCacheCaps {
            val tierCaps = cacheCapsFor(deviceTier)
            return MaterialCacheCaps(
                maxUnlit = minOf(maxUnlit, tierCaps.maxUnlit),
                maxLit = minOf(maxLit, tierCaps.maxLit),
                maxLitMasked = minOf(maxLitMasked, tierCaps.maxLitMasked),
                maxLitBlend = minOf(maxLitBlend, tierCaps.maxLitBlend),
                maxMirror = minOf(maxMirror, tierCaps.maxMirror),
                maxLitRefract = minOf(maxLitRefract, tierCaps.maxLitRefract),
                maxAvatarSkinSss = minOf(maxAvatarSkinSss, tierCaps.maxAvatarSkinSss),
                maxAvatarSkinSssMask = minOf(maxAvatarSkinSssMask, tierCaps.maxAvatarSkinSssMask),
            )
        }

        /**
         * Initializes all base `prim.mat` uniforms and fallback samplers (including `uEmissiveMap`
         * so Filament's `FMaterialInstance::commit()` never sees an unbound sampler) for a
         * caller-owned unlit terrain instance.
         */
        internal fun applyUnlitTerrainBaseParams(
            colorR: Float,
            colorG: Float,
            colorB: Float,
            colorA: Float,
            outputLinear: Boolean,
            setFloat: (String, Float) -> Unit,
            setFloat3: (String, Float, Float, Float) -> Unit,
            setFloat4: (String, Float, Float, Float, Float) -> Unit,
            setFallbackSampler: (String) -> Unit,
        ) {
            setFloat4("uColor", colorR, colorG, colorB, colorA)
            setFloat4("uBaseColorFactor", 1f, 1f, 1f, 1f)
            setFloat("uGlow", 0f)
            setFloat("uFullbright", 0f)
            setFloat("uUseTexture", 0f)
            setFloat4("uUvXform", 1f, 1f, 0f, 0f)
            setFloat("uRotation", 0f)
            setFloat4("uKhrXform", 0f, 0f, 1f, 1f)
            setFloat("uKhrRotation", 0f)
            setFloat("uOutputLinear", if (outputLinear) 1f else 0f)
            setFallbackSampler("uTexture")
            setFloat3("uEmissive", 0f, 0f, 0f)
            setFloat("uUseEmissiveMap", 0f)
            setFloat4("uKhrEmissiveXform", 0f, 0f, 1f, 1f)
            setFloat("uKhrEmissiveRotation", 0f)
            setFallbackSampler("uEmissiveMap")
        }

        internal fun resolveUnlitFullbright(hud: Boolean, fullbright: Boolean, unlit: Boolean): Float = if (hud || fullbright || unlit) 1f else 0f

        internal data class LitBlendUnlitFallbackArgs<T>(
            val app: FaceAppearance,
            val texture: T?,
            val blend: Boolean,
            val light: Lighting,
            val doubleSided: Boolean,
            val isolationKey: Long,
            val outputLinear: Boolean,
            val hud: Boolean,
            val pbr: ResolvedPbr,
            val khr: TextureTransform?,
            val masked: Boolean,
            val baseTextureRequiresShaderSrgbDecode: Boolean,
            val allowTwoPassBlend: Boolean,
            val emissiveTexture: T?,
            val emissiveKhr: TextureTransform?,
            val emissiveTextureRequiresShaderSrgbDecode: Boolean,
        )

        /**
         * Builds the unlit [face] fallback arguments for [Materials.faceLitBlend] when
         * `prim_lit_blend` / `prim_lit_blend_2pass` are unavailable (constrained devices or during
         * warmup), preserving PBR emissive texture, KHR UV transform, and shader sRGB decode flags.
         */
        internal fun <T> buildLitBlendUnlitFallbackArgs(
            app: FaceAppearance,
            texture: T?,
            light: Lighting,
            pbr: ResolvedPbr?,
            isolationKey: Long,
            khr: TextureTransform?,
            baseTextureRequiresShaderSrgbDecode: Boolean,
            allowTwoPassBlend: Boolean,
            emissiveTexture: T?,
            emissiveKhr: TextureTransform?,
            emissiveTextureRequiresShaderSrgbDecode: Boolean,
        ): LitBlendUnlitFallbackArgs<T> {
            val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
            return LitBlendUnlitFallbackArgs(
                app = app,
                texture = texture,
                blend = true,
                light = light,
                doubleSided = resolved.doubleSided,
                isolationKey = isolationKey,
                outputLinear = true,
                hud = false,
                pbr = resolved,
                khr = khr,
                masked = false,
                baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                allowTwoPassBlend = allowTwoPassBlend,
                emissiveTexture = emissiveTexture,
                emissiveKhr = emissiveKhr,
                emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
            )
        }

        internal const val NO_WATER_FOG_HEIGHT: Float = UnlitAndParticleFogBindingLogic.NO_WATER_FOG_HEIGHT
        internal val HUD_NO_FOG_COLOR: FloatArray = UnlitAndParticleFogBindingLogic.HUD_NO_FOG_COLOR
        internal val HUD_NEUTRAL_LIGHTING: Lighting = Lighting(
            lightDir = floatArrayOf(0f, 0f, 1f),
            lightColor = floatArrayOf(1f, 1f, 1f),
            ambient = floatArrayOf(1f, 1f, 1f),
        )
    }
}
