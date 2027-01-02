package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderTarget
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport

/**
 * Source selected for soft-particle scene depth sampling on a mono frame.
 */
internal enum class ParticleSceneDepthSource {
    /** Soft-particle depth fade is disabled or no depth texture is available. */
    NONE,

    /** Reuse [RefractionPass.depthTexture] because [RefractionPass] is active with a valid depth texture. */
    REFRACTION_DEPTH,

    /** Render or reuse the dedicated half-resolution opaque [SceneDepthPass]. */
    SCENE_DEPTH_PASS,
}

/**
 * Per-frame decision returned by [resolveParticleSceneDepthPlan].
 */
internal data class ParticleSceneDepthDecision(
    val source: ParticleSceneDepthSource,
    val shouldRunSceneDepthPass: Boolean,
    val shouldReleaseSceneDepthTarget: Boolean,
)

/**
 * Pure-Kotlin policy selecting the shared mono scene depth source for soft particles and
 * depth-occluded crepuscular god rays on the current frame.
 *
 * - Preserves the `DeviceTier.CONSTRAINED`, Battery Saver, GPU overload, thermal throttling,
 *   `allowOptionalPostFx`, and `CONSERVE` budget cutoffs in [shouldEnableParticleSoftDepthFade].
 * - When neither particles nor god rays need scene depth, or when depth sampling is disallowed,
 *   selects [ParticleSceneDepthSource.NONE] and requests releasing any allocated [SceneDepthPass]
 *   target so idle or constrained scenes consume zero extra VRAM.
 * - Reuses [RefractionPass.depthTexture] whenever [RefractionPass] is active and holds a valid
 *   sampleable depth texture on this frame (including throttled refraction frames), and releases any
 *   allocated [SceneDepthPass] target so both half-resolution depth targets are never resident together.
 * - Requires [hasActiveVisionSphere] or [allowDedicatedSceneDepthPass] before running or retaining
 *   [SceneDepthPass], so `BudgetTier.BALANCED` shedding water refraction does not replace it with a
 *   dedicated depth pass.
 * - Otherwise runs [SceneDepthPass] when the offscreen pass coordinator granted budget
 *   ([redrawSceneDepthThisFrame]) and a positive viewport size is recorded, reuses the cached
 *   [SceneDepthPass.depthTexture] when valid ([hasValidSceneDepthTexture]), or falls back to
 *   [ParticleSceneDepthSource.NONE] when no valid depth target exists yet.
 */
internal fun resolveParticleSceneDepthPlan(
    hasActiveParticles: Boolean,
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean,
    conserveBudget: Boolean,
    refractionActiveAndValid: Boolean,
    hasRefractionDepthTexture: Boolean,
    sceneDepthPassHasViewportSize: Boolean,
    sceneDepthPassReady: Boolean,
    redrawSceneDepthThisFrame: Boolean = true,
    hasValidSceneDepthTexture: Boolean = sceneDepthPassReady,
    hasActiveGodRays: Boolean = false,
    hasActiveVisionSphere: Boolean = false,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    allowOptionalPostFx: Boolean = true,
    allowDedicatedSceneDepthPass: Boolean = true,
): ParticleSceneDepthDecision {
    val policyAllowed = hasActiveVisionSphere || shouldEnableParticleSoftDepthFade(
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        conserveBudget = conserveBudget,
        hasSceneDepthTexture = true,
        gpuOverloaded = gpuOverloaded,
        thermalThrottling = thermalThrottling,
        allowOptionalPostFx = allowOptionalPostFx,
    )
    if ((!hasActiveParticles && !hasActiveGodRays && !hasActiveVisionSphere) || !policyAllowed) {
        return ParticleSceneDepthDecision(
            source = ParticleSceneDepthSource.NONE,
            shouldRunSceneDepthPass = false,
            shouldReleaseSceneDepthTarget = sceneDepthPassReady,
        )
    }
    if (refractionActiveAndValid && hasRefractionDepthTexture) {
        return ParticleSceneDepthDecision(
            source = ParticleSceneDepthSource.REFRACTION_DEPTH,
            shouldRunSceneDepthPass = false,
            shouldReleaseSceneDepthTarget = sceneDepthPassReady,
        )
    }
    if (!hasActiveVisionSphere && !allowDedicatedSceneDepthPass) {
        return ParticleSceneDepthDecision(
            source = ParticleSceneDepthSource.NONE,
            shouldRunSceneDepthPass = false,
            shouldReleaseSceneDepthTarget = sceneDepthPassReady,
        )
    }
    if (redrawSceneDepthThisFrame && sceneDepthPassHasViewportSize) {
        return ParticleSceneDepthDecision(
            source = ParticleSceneDepthSource.SCENE_DEPTH_PASS,
            shouldRunSceneDepthPass = true,
            shouldReleaseSceneDepthTarget = false,
        )
    }
    if (hasValidSceneDepthTexture) {
        return ParticleSceneDepthDecision(
            source = ParticleSceneDepthSource.SCENE_DEPTH_PASS,
            shouldRunSceneDepthPass = false,
            shouldReleaseSceneDepthTarget = false,
        )
    }
    return ParticleSceneDepthDecision(
        source = ParticleSceneDepthSource.NONE,
        shouldRunSceneDepthPass = false,
        shouldReleaseSceneDepthTarget = false,
    )
}

/**
 * Resolve the concrete depth texture handle to bind to particle batches for [decision].
 */
internal fun <T : Any> selectParticleSceneDepthTexture(
    decision: ParticleSceneDepthDecision,
    refractionDepthTexture: T?,
    sceneDepthTexture: T?,
): T? = when (decision.source) {
    ParticleSceneDepthSource.REFRACTION_DEPTH -> refractionDepthTexture
    ParticleSceneDepthSource.SCENE_DEPTH_PASS -> sceneDepthTexture
    ParticleSceneDepthSource.NONE -> null
}

/**
 * Decide whether shared mono scene-depth bindings (particles and god rays) must be cleared before
 * mono offscreen scene passes execute.
 *
 * - Always unbinds when [redrawRefraction] is `true` so [RefractionPass] never writes to a depth
 *   texture while particle or god-rays materials still sample it.
 * - When [redrawRefraction] is `false`, unbinds only if a consumer currently holds a bound
 *   scene-depth texture and at least one secondary scene pass ([redrawLocalProbe],
 *   [redrawPlanarMirror], or [redrawWaterPlanarReflection]) will redraw on this frame.
 */
internal fun shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
    redrawRefraction: Boolean,
    redrawLocalProbe: Boolean,
    redrawPlanarMirror: Boolean,
    redrawWaterPlanarReflection: Boolean,
    hasBoundParticleSceneDepthTexture: Boolean,
    hasActiveParticles: Boolean,
    hasBoundGodRaysSceneDepthTexture: Boolean = false,
    hasActiveGodRays: Boolean = false,
    hasBoundVisionSphereSceneDepthTexture: Boolean = false,
    hasActiveVisionSphere: Boolean = false,
): Boolean {
    if (redrawRefraction) return true
    val anySecondarySceneRedraw =
        redrawLocalProbe || redrawPlanarMirror || redrawWaterPlanarReflection
    val particlesNeedUnbind = hasBoundParticleSceneDepthTexture && hasActiveParticles
    val godRaysNeedUnbind = hasBoundGodRaysSceneDepthTexture && hasActiveGodRays
    val visionSphereNeedsUnbind = hasBoundVisionSphereSceneDepthTexture && hasActiveVisionSphere
    return anySecondarySceneRedraw && (particlesNeedUnbind || godRaysNeedUnbind || visionSphereNeedsUnbind)
}

/**
 * Pure-Kotlin half-resolution depth-only target lifecycle state for [SceneDepthPass].
 *
 * Probing order matches [ProjectorShadowPingPong]:
 * 1. Allocate a sampleable `DEPTH24` texture and attempt a color-less depth-only `RenderTarget`.
 * 2. If the backend rejects a color-less `RenderTarget`, fall back once to a single `R8` color
 *    attachment paired with the `DEPTH24` attachment.
 * 3. On failure of both paths, destroy all partial allocations cleanly and leave the target
 *    unallocated.
 */
internal class SceneDepthTargetState<D : Any, C : Any, RT : Any> {
    private var depth: D? = null
    private var fallbackColor: C? = null
    private var renderTarget: RT? = null
    private var requestedWidth: Int = 0
    private var requestedHeight: Int = 0
    private var targetWidth: Int = 0
    private var targetHeight: Int = 0

    /** Sampleable `DEPTH24` texture, or `null` when no target is currently allocated. */
    val depthTexture: D? get() = depth

    /** Fallback `R8` color texture when the backend rejected depth-only targets, or `null`. */
    val fallbackColorTexture: C? get() = fallbackColor

    /** Currently allocated render target, or `null` when unallocated. */
    val activeRenderTarget: RT? get() = renderTarget

    /** True once a depth render target is currently allocated. */
    val isAllocated: Boolean get() = renderTarget != null && depth != null

    /** True once [setRequestedViewportSize] has recorded valid positive dimensions. */
    val hasViewportSize: Boolean get() = requestedWidth > 0 && requestedHeight > 0

    /** True when the allocated target required an `R8` color attachment fallback. */
    val usesColorFallback: Boolean get() = fallbackColor != null

    /** Half-resolution target width currently requested, or 0 before the first valid resize. */
    val requestedTargetWidth: Int get() = requestedWidth

    /** Half-resolution target height currently requested, or 0 before the first valid resize. */
    val requestedTargetHeight: Int get() = requestedHeight

    /** Allocated target width, or 0 when unallocated. */
    val allocatedWidth: Int get() = targetWidth

    /** Allocated target height, or 0 when unallocated. */
    val allocatedHeight: Int get() = targetHeight

    /** Estimated GPU bytes for the allocated depth (4 B/px) and optional fallback R8 color (1 B/px) target. */
    val allocatedTargetBytes: Long
        get() {
            if (renderTarget == null || targetWidth <= 0 || targetHeight <= 0) return 0L
            val bpp = if (fallbackColor != null) 5L else 4L
            return targetWidth.toLong() * targetHeight.toLong() * bpp
        }

    /**
     * Record the presentation viewport dimensions at half resolution without eagerly allocating
     * GPU textures. Releases any existing target whose dimensions no longer match.
     */
    inline fun setRequestedViewportSize(
        viewportWidth: Int,
        viewportHeight: Int,
        destroyRenderTarget: (RT) -> Unit,
        destroyDepthTexture: (D) -> Unit,
        destroyColorTexture: (C) -> Unit,
    ) {
        if (viewportWidth <= 0 || viewportHeight <= 0) {
            requestedWidth = 0
            requestedHeight = 0
            releaseTarget(destroyRenderTarget, destroyDepthTexture, destroyColorTexture)
            return
        }
        val halfW = (viewportWidth / 2).coerceAtLeast(1)
        val halfH = (viewportHeight / 2).coerceAtLeast(1)
        requestedWidth = halfW
        requestedHeight = halfH
        if (renderTarget != null && (halfW != targetWidth || halfH != targetHeight)) {
            releaseTarget(destroyRenderTarget, destroyDepthTexture, destroyColorTexture)
        }
    }

    /**
     * Lazily allocate the half-resolution `DEPTH24` texture and `RenderTarget` (falling back once
     * to an `R8` color attachment if the backend rejects a depth-only target).
     *
     * Returns `true` if a valid target is ready for rendering after this call.
     */
    inline fun ensureAllocated(
        createDepthTexture: (width: Int, height: Int) -> D,
        createFallbackColorTexture: (width: Int, height: Int) -> C,
        buildDepthOnlyTarget: (D) -> RT,
        buildColorDepthTarget: (C, D) -> RT,
        destroyDepthTexture: (D) -> Unit,
        destroyColorTexture: (C) -> Unit,
        destroyRenderTarget: (RT) -> Unit,
        onTargetReady: (renderTarget: RT, width: Int, height: Int) -> Unit,
    ): Boolean {
        val w = requestedWidth
        val h = requestedHeight
        if (w <= 0 || h <= 0) return false
        if (renderTarget != null && depth != null && w == targetWidth && h == targetHeight) {
            return true
        }
        releaseTarget(destroyRenderTarget, destroyDepthTexture, destroyColorTexture)

        val builtDepth = runCatching { createDepthTexture(w, h) }.getOrNull() ?: return false

        val depthOnlyTarget = runCatching { buildDepthOnlyTarget(builtDepth) }.getOrNull()
        if (depthOnlyTarget != null) {
            depth = builtDepth
            fallbackColor = null
            renderTarget = depthOnlyTarget
            targetWidth = w
            targetHeight = h
            onTargetReady(depthOnlyTarget, w, h)
            return true
        }

        val builtColor = runCatching { createFallbackColorTexture(w, h) }.getOrNull()
        if (builtColor == null) {
            destroyDepthTexture(builtDepth)
            return false
        }

        val colorDepthTarget = runCatching { buildColorDepthTarget(builtColor, builtDepth) }.getOrNull()
        if (colorDepthTarget != null) {
            depth = builtDepth
            fallbackColor = builtColor
            renderTarget = colorDepthTarget
            targetWidth = w
            targetHeight = h
            onTargetReady(colorDepthTarget, w, h)
            return true
        }

        destroyColorTexture(builtColor)
        destroyDepthTexture(builtDepth)
        return false
    }

    /**
     * Destroy the active render target, depth texture, and any fallback `R8` color texture while
     * preserving [requestedTargetWidth] and [requestedTargetHeight] for lazy reallocation.
     */
    inline fun releaseTarget(
        destroyRenderTarget: (RT) -> Unit,
        destroyDepthTexture: (D) -> Unit,
        destroyColorTexture: (C) -> Unit,
    ) {
        renderTarget?.let(destroyRenderTarget)
        renderTarget = null
        depth?.let(destroyDepthTexture)
        depth = null
        fallbackColor?.let(destroyColorTexture)
        fallbackColor = null
        targetWidth = 0
        targetHeight = 0
    }
}

/**
 * Dedicated half-resolution opaque scene-depth pass for soft-particle depth fading.
 *
 * Modeled on [ProjectorShadowPass] and [RefractionPass]: shares the main [Scene] and [Camera]
 * with post-processing, shadowing, screen-space refraction, anti-aliasing, dithering, water,
 * [WaterRenderLayers.NON_CASTER_LAYER], and [WaterRenderLayers.SCREEN_OVERLAY_LAYER] disabled so
 * only opaque default-layer geometry writes to a sampleable `DEPTH24` target (with an `R8` color
 * attachment fallback on backends that reject depth-only `RenderTarget`s).
 *
 * Targets are lazily allocated on the first permitted [render] and released via [releaseTarget]
 * whenever particles are inactive or tier/power policies disable soft depth fade.
 */
class SceneDepthPass(
    private val engine: Engine,
    scene: Scene,
    camera: Camera,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
    guardBandEnabled: Boolean = false,
) {
    private val view: View = engine.createView()
    private val targetState = SceneDepthTargetState<Texture, Texture, RenderTarget>()
    private var appliedGuardBandEnabled: Boolean = false
    internal val materialSwapScope = SceneDepthMaterialSwapScope<MaterialInstance>()

    /** Sampleable half-resolution `DEPTH24` texture, or `null` when unallocated. */
    val depthTexture: Texture? get() = targetState.depthTexture

    /** True once the offscreen depth target is currently allocated. */
    val isReady: Boolean get() = targetState.isAllocated

    /** Estimated GPU bytes for the allocated offscreen depth target, or `0L` when unallocated. */
    val allocatedTargetBytes: Long get() = targetState.allocatedTargetBytes

    /** True once [resize] has recorded a valid positive viewport dimension. */
    val hasViewportSize: Boolean get() = targetState.hasViewportSize

    /** Whether Filament guard bands are currently enabled on this pass's [View]. */
    val isGuardBandEnabled: Boolean get() = appliedGuardBandEnabled

    init {
        view.scene = scene
        view.camera = camera
        // Render opaque default-layer geometry only: exclude water, non-casters (particles,
        // translucent blend prims, sky, weather), and mono screen-space overlays.
        view.setLayerEnabled(WaterRenderLayers.WATER_LAYER, false)
        view.setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, false)
        view.setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, false)
        view.setLayerEnabled(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER, false)
        view.isPostProcessingEnabled = false
        view.isShadowingEnabled = false
        view.isScreenSpaceRefractionEnabled = false
        view.antiAliasing = View.AntiAliasing.NONE
        view.dithering = View.Dithering.NONE
        if (guardBandEnabled) {
            setGuardBandEnabled(true)
        }
    }

    /**
     * Synchronize Filament [View.GuardBandOptions] with the main scene [View] so High/Ultra
     * presets keep screen-space depth sampling aligned with `getNormalizedViewportCoord()`.
     */
    fun setGuardBandEnabled(enabled: Boolean) {
        if (appliedGuardBandEnabled == enabled) return
        appliedGuardBandEnabled = enabled
        val guardBand = View.GuardBandOptions()
        guardBand.enabled = enabled
        view.guardBandOptions = guardBand
    }

    private fun retireTexture(texture: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.enqueue(texture)
        } else {
            engine.destroyTexture(texture)
        }
    }

    /**
     * Record the half-resolution target size for future renders without eagerly allocating GPU
     * textures. Destroys any existing target whose dimensions no longer match. Callers MUST
     * unbind [depthTexture] from particle materials before calling [resize].
     */
    fun resize(viewportWidth: Int, viewportHeight: Int) {
        targetState.setRequestedViewportSize(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            destroyRenderTarget = {
                view.renderTarget = null
                engine.destroyRenderTarget(it)
            },
            destroyDepthTexture = ::retireTexture,
            destroyColorTexture = ::retireTexture,
        )
    }

    /**
     * Lazily allocate the half-resolution `DEPTH24` target (if [resize] recorded a valid viewport)
     * and render opaque scene depth from the shared main camera. Must be called between
     * `Renderer.beginFrame` and `Renderer.endFrame`; no-op before the first valid [resize].
     * Callers MUST unbind [depthTexture] before invoking [render] to prevent read-write feedback
     * loops.
     */
    fun render(renderer: Renderer) {
        val ready = targetState.ensureAllocated(
            createDepthTexture = { w, h ->
                Texture.Builder()
                    .width(w)
                    .height(h)
                    .levels(1)
                    .sampler(Texture.Sampler.SAMPLER_2D)
                    .format(Texture.InternalFormat.DEPTH24)
                    .usage(Texture.Usage.DEPTH_ATTACHMENT or Texture.Usage.SAMPLEABLE)
                    .build(engine)
            },
            createFallbackColorTexture = { w, h ->
                Texture.Builder()
                    .width(w)
                    .height(h)
                    .levels(1)
                    .sampler(Texture.Sampler.SAMPLER_2D)
                    .format(Texture.InternalFormat.R8)
                    .usage(Texture.Usage.COLOR_ATTACHMENT)
                    .build(engine)
            },
            buildDepthOnlyTarget = { depth ->
                RenderTarget.Builder()
                    .texture(RenderTarget.AttachmentPoint.DEPTH, depth)
                    .build(engine)
            },
            buildColorDepthTarget = { color, depth ->
                RenderTarget.Builder()
                    .texture(RenderTarget.AttachmentPoint.COLOR0, color)
                    .texture(RenderTarget.AttachmentPoint.DEPTH, depth)
                    .build(engine)
            },
            destroyDepthTexture = { engine.destroyTexture(it) },
            destroyColorTexture = { engine.destroyTexture(it) },
            destroyRenderTarget = {
                view.renderTarget = null
                engine.destroyRenderTarget(it)
            },
            onTargetReady = { rt, w, h ->
                view.renderTarget = rt
                view.viewport = Viewport(0, 0, w, h)
            },
        )
        if (ready) {
            renderer.render(view)
        }
    }

    /**
     * Release the depth texture, any fallback `R8` color texture, and the render target while
     * preserving the recorded viewport dimensions for lazy reallocation. Callers MUST unbind
     * [depthTexture] before calling this method.
     */
    fun releaseTarget() {
        view.renderTarget = null
        targetState.releaseTarget(
            destroyRenderTarget = { engine.destroyRenderTarget(it) },
            destroyDepthTexture = ::retireTexture,
            destroyColorTexture = ::retireTexture,
        )
    }

    /**
     * Release all GPU targets and destroy the Filament [View]. Call after particle batches have
     * been unbound or destroyed.
     */
    fun destroy() {
        releaseTarget()
        engine.destroyView(view)
    }
}

/**
 * Pure-Kotlin teardown coordinator executed by [WorldRenderer.drainPendingTrim] under
 * `MemoryTrimTier.AGGRESSIVE`. Enforces unbind-before-release ordering across projector shadows,
 * mono/stereo water refraction, particle scene depth, planar mirror reflections, and local
 * reflection probes so `FMaterialInstance::commit()` and `IndirectLight` never sample a retired
 * Filament texture.
 */
inline fun runAggressiveOffscreenPassTeardown(
    unbindAndReleaseProjectorShadow: () -> Unit,
    unbindAndReleaseProjectorGoboAtlas: () -> Unit = {},
    unbindAndReleaseRefraction: () -> Unit,
    unbindAndReleaseSceneDepth: () -> Unit = {},
    unbindPlanarMirror: () -> Unit,
    releasePlanarMirrorTarget: () -> Unit,
    unbindWaterPlanarReflection: () -> Unit = {},
    releaseWaterPlanarReflectionTarget: () -> Unit = {},
    releaseGodRaysTarget: () -> Unit = {},
    releaseWaterRipples: () -> Unit = {},
    hasActiveLocalProbe: Boolean,
    restoreOutdoorReflections: () -> Unit,
    hasAllocatedLocalProbeTargets: Boolean,
    releaseLocalProbeTargets: () -> Unit,
    releaseCubemapGgxPrefilter: () -> Unit = {},
    teardownArCorePassthrough: () -> Unit = {},
    cancelPendingHiResSnapshot: () -> Unit = {},
) {
    unbindAndReleaseProjectorShadow()
    unbindAndReleaseProjectorGoboAtlas()
    unbindAndReleaseRefraction()
    unbindAndReleaseSceneDepth()
    unbindPlanarMirror()
    releasePlanarMirrorTarget()
    unbindWaterPlanarReflection()
    releaseWaterPlanarReflectionTarget()
    releaseGodRaysTarget()
    releaseWaterRipples()
    if (hasActiveLocalProbe) {
        restoreOutdoorReflections()
    }
    if (hasAllocatedLocalProbeTargets) {
        releaseLocalProbeTargets()
    }
    releaseCubemapGgxPrefilter()
    teardownArCorePassthrough()
    cancelPendingHiResSnapshot()
}

/**
 * Returns `true` when [materialName] identifies an opaque layer-0 shader that can safely be
 * overridden with `depth_only.mat` during [SceneDepthPass].
 *
 * Alpha-masked shaders (`prim_mask`, `prim_lit_mask`, `prim_lit_ext_mask`, `avatar_skin_sss_mask`,
 * and their `*_low` / `*_instanced` / `*_probe_mask` / `*_proj_mask` / `*_fl2_mask` variants)
 * return `false` so foliage and cutout silhouettes keep accurate alpha-tested depth. Blended,
 * refractive, hidden, and uninitialized paths also return `false`.
 */
internal fun isDepthOnlySwappableShaderPath(materialName: String?): Boolean {
    if (materialName.isNullOrEmpty()) return false
    return when (materialName) {
        "prim",
        Materials.MATERIAL_PRIM_INSTANCED,
        Materials.MATERIAL_PRIM_LIT,
        Materials.MATERIAL_PRIM_LIT_LOW,
        Materials.MATERIAL_PRIM_LIT_INSTANCED,
        Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED,
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
        Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED,
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
        Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
        Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED,
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2,
        MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3,
        MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED,
        RenderTierPolicy.MATERIAL_PRIM_MIRROR,
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
        Materials.MATERIAL_TERRAIN,
        Materials.MATERIAL_TERRAIN_LOW,
        -> true

        else -> false
    }
}

/**
 * Returns `true` when a primitive with [materialName] and [isDoubleSided] can safely be overridden
 * with single-sided `depth_only.mat` during depth-only passes ([SceneDepthPass] and
 * [ProjectorShadowPass]).
 *
 * Double-sided opaque primitives (`isDoubleSided == true`) are skipped because `depth_only.mat`
 * declares `doubleSided : false`, so thin opaque casters keep accurate back-face depth and shadows.
 */
internal fun isDepthOnlySwappablePrimitive(
    materialName: String?,
    isDoubleSided: Boolean = false,
): Boolean = !isDoubleSided && isDepthOnlySwappableShaderPath(materialName)

/**
 * Safely queries whether [mi] renders double-sided, conservatively returning `true` (skip swap)
 * if the native instance has been invalidated.
 */
internal fun safeMaterialIsDoubleSided(mi: MaterialInstance?): Boolean {
    if (mi == null) return false
    return try {
        mi.isDoubleSided
    } catch (_: IllegalStateException) {
        true
    }
}

/**
 * Zero-allocation scoped material override helper for depth-only passes ([SceneDepthPass] and
 * [ProjectorShadowPass]).
 *
 * Reuses scratch arrays across frames so steady-state depth redraws allocate zero heap objects.
 * Every swapped primitive is recorded before overriding and restored unconditionally in a
 * `finally` block before returning to the main color pass.
 */
internal class SceneDepthMaterialSwapScope<M : Any>(initialCapacity: Int = 256) {
    private var renderableInstances = IntArray(initialCapacity.coerceAtLeast(16))
    private var primitiveIndices = IntArray(initialCapacity.coerceAtLeast(16))

    @Suppress("UNCHECKED_CAST")
    private var savedMaterials = arrayOfNulls<Any?>(initialCapacity.coerceAtLeast(16)) as Array<M?>
    private var count: Int = 0
    private var activeOverride: M? = null

    /** Number of primitives currently swapped inside an active scope (0 after restoration). */
    val activeSwapCount: Int get() = count

    /** Current scratch array capacity (exposed for reuse/growth verification in unit tests). */
    internal val capacity: Int get() = renderableInstances.size

    @PublishedApi
    internal fun begin(overrideMaterial: M) {
        count = 0
        activeOverride = overrideMaterial
    }

    @PublishedApi
    internal fun ensureCapacity(required: Int) {
        if (required <= renderableInstances.size) return
        var next = renderableInstances.size
        while (next < required) {
            next = next shl 1
        }
        renderableInstances = renderableInstances.copyOf(next)
        primitiveIndices = primitiveIndices.copyOf(next)
        savedMaterials = savedMaterials.copyOf(next)
    }

    @PublishedApi
    internal fun record(renderableInstance: Int, primitiveIndex: Int, originalMaterial: M) {
        val idx = count
        renderableInstances[idx] = renderableInstance
        primitiveIndices[idx] = primitiveIndex
        savedMaterials[idx] = originalMaterial
        count = idx + 1
    }

    @PublishedApi
    internal fun currentOverride(): M? = activeOverride

    @PublishedApi
    internal fun clearState() {
        count = 0
        activeOverride = null
    }

    @PublishedApi
    internal fun savedRenderableInstanceAt(index: Int): Int = renderableInstances[index]

    @PublishedApi
    internal fun savedPrimitiveIndexAt(index: Int): Int = primitiveIndices[index]

    @PublishedApi
    internal fun takeSavedMaterialAt(index: Int): M? {
        val original = savedMaterials[index]
        savedMaterials[index] = null
        return original
    }

    /**
     * Swap `(renderableInstance, primitiveIndex)` to the active depth-only override when
     * [isOpaqueSwappable] is `true`, recording [currentMaterial] for `finally` restoration.
     */
    inline fun trySwap(
        renderableInstance: Int,
        primitiveIndex: Int,
        currentMaterial: M?,
        isOpaqueSwappable: Boolean,
        setMaterial: (renderableInstance: Int, primitiveIndex: Int, material: M) -> Unit,
    ) {
        val override = currentOverride() ?: return
        if (!isOpaqueSwappable || renderableInstance == 0 || currentMaterial == null || currentMaterial === override) {
            return
        }
        ensureCapacity(activeSwapCount + 1)
        setMaterial(renderableInstance, primitiveIndex, override)
        record(renderableInstance, primitiveIndex, currentMaterial)
    }

    /** Restore every swapped primitive recorded during the current scope and clear saved references. */
    inline fun restoreAll(
        setMaterial: (renderableInstance: Int, primitiveIndex: Int, material: M) -> Unit,
    ) {
        val n = activeSwapCount
        for (i in 0 until n) {
            val original = takeSavedMaterialAt(i)
            if (original != null) {
                setMaterial(savedRenderableInstanceAt(i), savedPrimitiveIndexAt(i), original)
            }
        }
        clearState()
    }

    /**
     * Temporarily bind [depthOnlyMaterial] to eligible opaque primitives collected by
     * [swapPrimitives], run [render], and restore all original materials in a `finally` block.
     *
     * When [depthOnlyMaterial] is `null`, invokes [render] directly without modifying any materials.
     */
    inline fun withDepthOnlyOverride(
        depthOnlyMaterial: M?,
        setMaterial: (renderableInstance: Int, primitiveIndex: Int, material: M) -> Unit,
        swapPrimitives: SceneDepthMaterialSwapScope<M>.() -> Unit,
        render: () -> Unit,
    ): Int {
        if (depthOnlyMaterial == null) {
            render()
            return 0
        }
        begin(depthOnlyMaterial)
        try {
            swapPrimitives()
            val swapped = activeSwapCount
            render()
            return swapped
        } finally {
            restoreAll(setMaterial)
        }
    }

    /**
     * Swap all eligible opaque primitives on a single Filament [entity] using [faceIndices]
     * mapped into [shaderPaths], safely skipping zero/destroyed entity IDs, out-of-bounds faces,
     * alpha-masked/blended shaders, invalidated materials, and double-sided primitives.
     */
    inline fun swapRenderablePrimitives(
        entity: Int,
        faceIndices: IntArray,
        shaderPaths: Array<String>,
        getInstance: (entity: Int) -> Int,
        getPrimitiveCount: (renderableInstance: Int) -> Int,
        getMaterial: (renderableInstance: Int, primitiveIndex: Int) -> M?,
        isMaterialLive: (material: M) -> Boolean,
        isDoubleSided: (material: M) -> Boolean,
        setMaterial: (renderableInstance: Int, primitiveIndex: Int, material: M) -> Unit,
    ) {
        if (entity == 0 || faceIndices.isEmpty()) return
        val ri = getInstance(entity)
        if (ri == 0) return
        val primCount = minOf(faceIndices.size, getPrimitiveCount(ri))
        for (primIdx in 0 until primCount) {
            val faceIdx = faceIndices[primIdx]
            if (faceIdx !in shaderPaths.indices) continue
            if (!isDepthOnlySwappableShaderPath(shaderPaths[faceIdx])) continue
            val currentMi = getMaterial(ri, primIdx) ?: continue
            if (!isMaterialLive(currentMi)) continue
            trySwap(
                renderableInstance = ri,
                primitiveIndex = primIdx,
                currentMaterial = currentMi,
                isOpaqueSwappable = isDepthOnlySwappablePrimitive(
                    materialName = shaderPaths[faceIdx],
                    isDoubleSided = isDoubleSided(currentMi),
                ),
                setMaterial = setMaterial,
            )
        }
    }

    /**
     * Swap eligible opaque primitives across both the primary [entity] and optional split classic
     * avatar [headEntity] of a drawn world object, skipping hidden or foreign-scene entries.
     */
    inline fun swapDrawnObject(
        isHiddenInScene: Boolean,
        isInTargetScene: Boolean,
        entity: Int,
        primaryFaceIndices: IntArray,
        headEntity: Int,
        headFaceIndices: IntArray,
        shaderPaths: Array<String>,
        getInstance: (entity: Int) -> Int,
        getPrimitiveCount: (renderableInstance: Int) -> Int,
        getMaterial: (renderableInstance: Int, primitiveIndex: Int) -> M?,
        isMaterialLive: (material: M) -> Boolean,
        isDoubleSided: (material: M) -> Boolean,
        setMaterial: (renderableInstance: Int, primitiveIndex: Int, material: M) -> Unit,
    ) {
        if (isHiddenInScene || !isInTargetScene) return
        swapRenderablePrimitives(
            entity = entity,
            faceIndices = primaryFaceIndices,
            shaderPaths = shaderPaths,
            getInstance = getInstance,
            getPrimitiveCount = getPrimitiveCount,
            getMaterial = getMaterial,
            isMaterialLive = isMaterialLive,
            isDoubleSided = isDoubleSided,
            setMaterial = setMaterial,
        )
        swapRenderablePrimitives(
            entity = headEntity,
            faceIndices = headFaceIndices,
            shaderPaths = shaderPaths,
            getInstance = getInstance,
            getPrimitiveCount = getPrimitiveCount,
            getMaterial = getMaterial,
            isMaterialLive = isMaterialLive,
            isDoubleSided = isDoubleSided,
            setMaterial = setMaterial,
        )
    }

    /**
     * Swap single-sided opaque materials on every active terrain chunk in [chunkEntities] whose
     * corresponding [chunkInScene] flag is `true`.
     */
    inline fun swapTerrainChunks(
        chunkEntities: IntArray,
        chunkInScene: BooleanArray,
        getInstance: (entity: Int) -> Int,
        getMaterial: (renderableInstance: Int, primitiveIndex: Int) -> M?,
        isMaterialLive: (material: M) -> Boolean,
        isDoubleSided: (material: M) -> Boolean,
        setMaterial: (renderableInstance: Int, primitiveIndex: Int, material: M) -> Unit,
    ) {
        val count = minOf(chunkEntities.size, chunkInScene.size)
        for (i in 0 until count) {
            if (!chunkInScene[i]) continue
            val entity = chunkEntities[i]
            if (entity == 0) continue
            val ri = getInstance(entity)
            if (ri == 0) continue
            val currentMi = getMaterial(ri, 0) ?: continue
            if (!isMaterialLive(currentMi)) continue
            trySwap(
                renderableInstance = ri,
                primitiveIndex = 0,
                currentMaterial = currentMi,
                isOpaqueSwappable = !isDoubleSided(currentMi),
                setMaterial = setMaterial,
            )
        }
    }

    /**
     * Temporarily bind [depthOnlyMaterial] to eligible opaque primitives collected by
     * [swapPrimitives], run [render], restore all original materials in a `finally` block,
     * and return the value produced by [render].
     *
     * When [depthOnlyMaterial] is `null`, invokes [render] directly without modifying any materials.
     */
    inline fun <T> withDepthOnlyOverrideResult(
        depthOnlyMaterial: M?,
        setMaterial: (renderableInstance: Int, primitiveIndex: Int, material: M) -> Unit,
        swapPrimitives: SceneDepthMaterialSwapScope<M>.() -> Unit,
        render: () -> T,
    ): T {
        if (depthOnlyMaterial == null) {
            return render()
        }
        begin(depthOnlyMaterial)
        try {
            swapPrimitives()
            return render()
        } finally {
            restoreAll(setMaterial)
        }
    }
}

/**
 * Run [render] while temporarily overriding single-sided opaque layer-0 primitives across
 * [WorldRenderer.drawn] (including split classic avatar `headEntity` renderables),
 * [WorldRenderer.neighborDrawn], [WorldRenderer.terrain], active neighbor terrains in
 * [WorldRenderer.terrainCoordinator], and [WorldRenderer.staticInstancePool]
 * with the shared lazy-loaded `depth_only` material instance, restoring every swapped primitive
 * unconditionally in a `finally` block before returning.
 *
 * Double-sided opaque primitives, alpha-masked cutouts, and blended materials keep their original
 * material instances. When `depth_only` is unavailable (`null`), [render] runs directly with zero
 * material swaps.
 */
internal fun <T> WorldRenderer.withOpaqueDepthOnlyOverride(render: () -> T): T {
    val depthOnlyMi = materials.getOrLoadDepthOnlyInstance()
    val renderableManager = rm
    return sceneDepthPass.materialSwapScope.withDepthOnlyOverrideResult(
        depthOnlyMaterial = depthOnlyMi,
        setMaterial = { ri, primIdx, mi -> renderableManager.setMaterialInstanceAt(ri, primIdx, mi) },
        swapPrimitives = {
            for (d in drawn.values) {
                swapDrawnObject(
                    isHiddenInScene = d.isHiddenInScene,
                    isInTargetScene = d.owner === scene,
                    entity = d.entity,
                    primaryFaceIndices = d.primaryFaceIndices,
                    headEntity = d.headEntity,
                    headFaceIndices = d.headFaceIndices,
                    shaderPaths = d.appliedShaderPath,
                    getInstance = { entity -> renderableManager.getInstance(entity) },
                    getPrimitiveCount = { ri -> renderableManager.getPrimitiveCount(ri) },
                    getMaterial = { ri, primIdx -> renderableManager.getMaterialInstanceAt(ri, primIdx) },
                    isMaterialLive = { mi -> safeMaterialNativeObject(mi) != 0L },
                    isDoubleSided = { mi -> safeMaterialIsDoubleSided(mi) },
                    setMaterial = { r, p, mi -> renderableManager.setMaterialInstanceAt(r, p, mi) },
                )
            }
            for (d in neighborDrawn.values) {
                swapDrawnObject(
                    isHiddenInScene = d.isHiddenInScene,
                    isInTargetScene = d.owner === scene,
                    entity = d.entity,
                    primaryFaceIndices = d.primaryFaceIndices,
                    headEntity = d.headEntity,
                    headFaceIndices = d.headFaceIndices,
                    shaderPaths = d.appliedShaderPath,
                    getInstance = { entity -> renderableManager.getInstance(entity) },
                    getPrimitiveCount = { ri -> renderableManager.getPrimitiveCount(ri) },
                    getMaterial = { ri, primIdx -> renderableManager.getMaterialInstanceAt(ri, primIdx) },
                    isMaterialLive = { mi -> safeMaterialNativeObject(mi) != 0L },
                    isDoubleSided = { mi -> safeMaterialIsDoubleSided(mi) },
                    setMaterial = { r, p, mi -> renderableManager.setMaterialInstanceAt(r, p, mi) },
                )
            }
            swapTerrainChunks(
                chunkEntities = terrain.chunkEntities,
                chunkInScene = terrain.chunkInScene,
                getInstance = { entity -> renderableManager.getInstance(entity) },
                getMaterial = { ri, primIdx -> renderableManager.getMaterialInstanceAt(ri, primIdx) },
                isMaterialLive = { mi -> safeMaterialNativeObject(mi) != 0L },
                isDoubleSided = { mi -> safeMaterialIsDoubleSided(mi) },
                setMaterial = { r, p, mi -> renderableManager.setMaterialInstanceAt(r, p, mi) },
            )
            terrainCoordinator.forEachNeighbor { neighborTerrain ->
                swapTerrainChunks(
                    chunkEntities = neighborTerrain.chunkEntities,
                    chunkInScene = neighborTerrain.chunkInScene,
                    getInstance = { entity -> renderableManager.getInstance(entity) },
                    getMaterial = { ri, primIdx -> renderableManager.getMaterialInstanceAt(ri, primIdx) },
                    isMaterialLive = { mi -> safeMaterialNativeObject(mi) != 0L },
                    isDoubleSided = { mi -> safeMaterialIsDoubleSided(mi) },
                    setMaterial = { r, p, mi -> renderableManager.setMaterialInstanceAt(r, p, mi) },
                )
            }
            staticInstancePool.stickyPool.forEachBatch { batch ->
                swapRenderablePrimitives(
                    entity = batch.handle.entity,
                    faceIndices = batch.handle.primaryFaceIndices,
                    shaderPaths = batch.handle.shaderPaths,
                    getInstance = { entity -> renderableManager.getInstance(entity) },
                    getPrimitiveCount = { ri -> renderableManager.getPrimitiveCount(ri) },
                    getMaterial = { ri, primIdx -> renderableManager.getMaterialInstanceAt(ri, primIdx) },
                    isMaterialLive = { mi -> safeMaterialNativeObject(mi) != 0L },
                    isDoubleSided = { mi -> safeMaterialIsDoubleSided(mi) },
                    setMaterial = { r, p, mi -> renderableManager.setMaterialInstanceAt(r, p, mi) },
                )
            }
        },
        render = render,
    )
}

/**
 * Render [WorldRenderer.sceneDepthPass] while temporarily overriding opaque layer-0 primitives
 * via [withOpaqueDepthOnlyOverride].
 */
internal fun WorldRenderer.renderSceneDepthPassWithDepthOnlyOverride(renderer: Renderer) {
    withOpaqueDepthOnlyOverride {
        sceneDepthPass.render(renderer)
    }
}
