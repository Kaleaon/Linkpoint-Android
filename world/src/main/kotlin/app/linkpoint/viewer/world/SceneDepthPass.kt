package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Camera
import com.google.android.filament.Engine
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
 * - Preserves the `DeviceTier.CONSTRAINED`, Battery Saver, and `CONSERVE` budget cutoffs in
 *   [shouldEnableParticleSoftDepthFade].
 * - When neither particles nor god rays need scene depth, or when depth sampling is disallowed,
 *   selects [ParticleSceneDepthSource.NONE] and requests releasing any allocated [SceneDepthPass]
 *   target so idle scenes consume zero extra VRAM.
 * - Reuses [RefractionPass.depthTexture] whenever [RefractionPass] is active and holds a valid
 *   sampleable depth texture on this frame (including throttled refraction frames), and releases any
 *   allocated [SceneDepthPass] target so both half-resolution depth targets are never resident together.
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
): ParticleSceneDepthDecision {
    val policyAllowed = shouldEnableParticleSoftDepthFade(
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        conserveBudget = conserveBudget,
        hasSceneDepthTexture = true,
    )
    if ((!hasActiveParticles && !hasActiveGodRays) || !policyAllowed) {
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
): Boolean {
    if (redrawRefraction) return true
    val anySecondarySceneRedraw =
        redrawLocalProbe || redrawPlanarMirror || redrawWaterPlanarReflection
    val particlesNeedUnbind = hasBoundParticleSceneDepthTexture && hasActiveParticles
    val godRaysNeedUnbind = hasBoundGodRaysSceneDepthTexture && hasActiveGodRays
    return anySecondarySceneRedraw && (particlesNeedUnbind || godRaysNeedUnbind)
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
    unbindAndReleaseRefraction: () -> Unit,
    unbindAndReleaseSceneDepth: () -> Unit = {},
    unbindPlanarMirror: () -> Unit,
    releasePlanarMirrorTarget: () -> Unit,
    unbindWaterPlanarReflection: () -> Unit = {},
    releaseWaterPlanarReflectionTarget: () -> Unit = {},
    hasActiveLocalProbe: Boolean,
    restoreOutdoorReflections: () -> Unit,
    hasAllocatedLocalProbeTargets: Boolean,
    releaseLocalProbeTargets: () -> Unit,
    teardownArCorePassthrough: () -> Unit = {},
) {
    unbindAndReleaseProjectorShadow()
    unbindAndReleaseRefraction()
    unbindAndReleaseSceneDepth()
    unbindPlanarMirror()
    releasePlanarMirrorTarget()
    unbindWaterPlanarReflection()
    releaseWaterPlanarReflectionTarget()
    if (hasActiveLocalProbe) {
        restoreOutdoorReflections()
    }
    if (hasAllocatedLocalProbeTargets) {
        releaseLocalProbeTargets()
    }
    teardownArCorePassthrough()
}
