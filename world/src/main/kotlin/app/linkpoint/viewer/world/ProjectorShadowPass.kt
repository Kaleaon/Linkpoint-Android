package app.linkpoint.viewer.world

import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderTarget
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlin.math.atan

/**
 * Pure-Kotlin ping-pong target manager for [ProjectorShadowPass].
 *
 * Allocates two `DEPTH24` atlas textures (`2 * slotSize x slotSize`) and two `RenderTarget`
 * handles on first use, probing a depth-only `RenderTarget` first and falling back once to a
 * single shared `R8` color attachment if the backend rejects a color-less target. Each shadow
 * redraw renders into the inactive back target while lit materials continue sampling the front
 * depth texture, eliminating read/write feedback loops without unbinding `uProjShadowMap` before
 * rendering.
 */
internal class ProjectorShadowPingPong<D : Any, C : Any, RT : Any> {
    internal data class WriteSlot<D : Any, RT : Any>(
        val index: Int,
        val depthTexture: D,
        val renderTarget: RT,
    )

    private var depth0: D? = null
    private var depth1: D? = null
    private var target0: RT? = null
    private var target1: RT? = null
    private var sharedFallbackColor: C? = null
    private var frontIndex: Int = -1
    private var allocatedSlotSizeValue: Int = 0

    /** True once both ping-pong depth textures and render targets are allocated. */
    val isAllocated: Boolean
        get() = target0 != null && target1 != null

    /** Per-slot resolution (in pixels) of the currently allocated atlas, or `0` when unallocated. */
    val allocatedSlotSize: Int
        get() = allocatedSlotSizeValue

    /**
     * True when targets are already allocated at a different per-slot size than [targetSlotSize].
     * Callers must unbind `uProjShadowMap` and call [destroy] before reallocating at the new size.
     */
    fun needsResize(targetSlotSize: Int): Boolean = isAllocated && allocatedSlotSizeValue != targetSlotSize

    /** Currently sampleable front depth texture, or null before the first committed write. */
    val frontDepthTexture: D?
        get() = when (frontIndex) {
            0 -> depth0
            1 -> depth1
            else -> null
        }

    /** Shared fallback color texture (`R8`), or null when depth-only render targets succeeded. */
    val fallbackColorTexture: C?
        get() = sharedFallbackColor

    /** True if the backend rejected depth-only render targets and fell back to `R8`. */
    val usesColorFallback: Boolean
        get() = sharedFallbackColor != null

    /**
     * Exact VRAM bytes allocated for the ping-pong `2 * slotSize x slotSize` `DEPTH24` textures
     * (2 x 4 bytes/px) plus one shared `R8` fallback color attachment (1 byte/px) when
     * [usesColorFallback] is true, or `0L` when unallocated.
     */
    val allocatedTargetBytes: Long
        get() {
            if (!isAllocated || allocatedSlotSizeValue <= 0) return 0L
            val atlasWidth = allocatedSlotSizeValue.toLong() * ProjectorShadowPass.MAX_ATLAS_SLOTS.toLong()
            val atlasHeight = allocatedSlotSizeValue.toLong()
            val pixelCount = atlasWidth * atlasHeight
            val depthBytes = 2L * pixelCount * 4L
            val fallbackColorBytes = if (usesColorFallback) pixelCount else 0L
            return depthBytes + fallbackColorBytes
        }

    /**
     * Lazily allocate the ping-pong `DEPTH24` textures and `RenderTarget`s at [slotSize].
     * Returns true if new targets were allocated during this call, or false if already allocated
     * at the same [slotSize].
     */
    inline fun ensureAllocated(
        slotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
        createDepthTexture: () -> D,
        createFallbackColorTexture: () -> C,
        buildDepthOnlyTarget: (D) -> RT,
        buildColorDepthTarget: (C, D) -> RT,
        destroyDepthTexture: (D) -> Unit,
        destroyColorTexture: (C) -> Unit,
        destroyRenderTarget: (RT) -> Unit,
    ): Boolean {
        if (isAllocated) {
            check(allocatedSlotSizeValue == slotSize) {
                "Ping-pong shadow targets must be destroyed before resizing from $allocatedSlotSizeValue to $slotSize"
            }
            return false
        }
        val d0 = createDepthTexture()
        val d1 = try {
            createDepthTexture()
        } catch (t: Throwable) {
            destroyDepthTexture(d0)
            throw t
        }
        val depthOnlySuccess = runCatching {
            val rt0 = buildDepthOnlyTarget(d0)
            val rt1 = try {
                buildDepthOnlyTarget(d1)
            } catch (t: Throwable) {
                destroyRenderTarget(rt0)
                throw t
            }
            depth0 = d0
            depth1 = d1
            target0 = rt0
            target1 = rt1
            sharedFallbackColor = null
            frontIndex = -1
            allocatedSlotSizeValue = slotSize
        }
        if (depthOnlySuccess.isSuccess) return true

        val fallbackColor = try {
            createFallbackColorTexture()
        } catch (t: Throwable) {
            destroyDepthTexture(d1)
            destroyDepthTexture(d0)
            throw t
        }
        var rt0: RT? = null
        try {
            rt0 = buildColorDepthTarget(fallbackColor, d0)
            val rt1 = buildColorDepthTarget(fallbackColor, d1)
            depth0 = d0
            depth1 = d1
            target0 = rt0
            target1 = rt1
            sharedFallbackColor = fallbackColor
            frontIndex = -1
            allocatedSlotSizeValue = slotSize
            return true
        } catch (t: Throwable) {
            rt0?.let(destroyRenderTarget)
            destroyColorTexture(fallbackColor)
            destroyDepthTexture(d1)
            destroyDepthTexture(d0)
            throw t
        }
    }

    /**
     * Return the inactive back slot to render into. Guarantees the returned slot's depth texture
     * is never the currently sampleable [frontDepthTexture].
     */
    fun acquireWriteSlot(): WriteSlot<D, RT> {
        check(isAllocated) { "Ping-pong shadow targets must be allocated before acquiring a write slot" }
        val writeIndex = if (frontIndex == 0) 1 else 0
        val depth = checkNotNull(if (writeIndex == 0) depth0 else depth1)
        val target = checkNotNull(if (writeIndex == 0) target0 else target1)
        return WriteSlot(index = writeIndex, depthTexture = depth, renderTarget = target)
    }

    /** Promote [slot] to the active front depth texture after the shadow pass finishes rendering. */
    fun commitWriteSlot(slot: WriteSlot<D, RT>) {
        check(isAllocated && (slot.index == 0 || slot.index == 1)) {
            "Invalid ping-pong slot index ${slot.index}"
        }
        frontIndex = slot.index
    }

    /** Destroy both render targets, both depth textures, and any shared fallback color texture. */
    inline fun destroy(
        destroyRenderTarget: (RT) -> Unit,
        destroyDepthTexture: (D) -> Unit,
        destroyColorTexture: (C) -> Unit,
    ) {
        target0?.let(destroyRenderTarget)
        target0 = null
        target1?.let(destroyRenderTarget)
        target1 = null
        depth0?.let(destroyDepthTexture)
        depth0 = null
        depth1?.let(destroyDepthTexture)
        depth1 = null
        sharedFallbackColor?.let(destroyColorTexture)
        sharedFallbackColor = null
        frontIndex = -1
        allocatedSlotSizeValue = 0
    }
}

/**
 * Dedicated dynamic-resolution (`2 * slotSize x slotSize`) depth shadow-atlas pass for up to two
 * bound [SpotProjector]s.
 *
 * Each bound projector's Filament light entity is suppressed in [WorldRenderer.syncLights]
 * so Filament does not double-count diffuse illumination alongside the material-side
 * `postLighting` terms in `prim_lit.mat`, `prim_lit_mask.mat`, `prim_lit_blend.mat`, and
 * `terrain.mat`. Because suppressed lights have no Filament shadow map, this pass renders
 * scene depth from each projector's frustum into side-by-side viewport tiles of double-buffered
 * offscreen `DEPTH24` atlas targets (`(0, 0, slotSize, slotSize)` for slot 0 and
 * `(slotSize, 0, slotSize, slotSize)` for slot 1) when `effectiveSpotShadowDetail >= 2`
 * (and Battery Saver / GPU load step-down are inactive).
 *
 * Targets are lazily allocated on first [render] at the tier-resolved `slotSize` (`256`, `512`,
 * or `1024`) so zero VRAM is consumed when shadows are disabled, Battery Saver is active, or no
 * textured spotlight is bound.
 */
class ProjectorShadowPass(
    private val engine: Engine,
    scene: Scene,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
) {
    /** Result of rendering up to two projector shadow slots into the back atlas target. */
    class AtlasRenderResult(
        val slotSize: Int,
        val atlasWidth: Int,
        val atlasHeight: Int,
        val lightSpaceMatrix0: FloatArray,
        val lightSpaceMatrix1: FloatArray?,
        val activeSlotCount: Int,
    )

    private val cameraEntity: Int = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val view: View = engine.createView()
    private val pingPong = ProjectorShadowPingPong<Texture, Texture, RenderTarget>()
    private val projMatrixBuf = DoubleArray(16)
    private val viewMatrixBuf = DoubleArray(16)
    private val lightSpaceMatrix0Buf = FloatArray(16)
    private val lightSpaceMatrix1Buf = FloatArray(16)

    /** Sampleable reversed-Z front depth atlas texture, or null before the first [render]. */
    val depthTexture: Texture? get() = pingPong.frontDepthTexture

    /** True once the offscreen ping-pong depth atlas targets have been allocated. */
    val isReady: Boolean get() = pingPong.isAllocated

    /** Currently allocated per-slot resolution in pixels (`256`, `512`, or `1024`), or `0` when unallocated. */
    val allocatedSlotSize: Int get() = pingPong.allocatedSlotSize

    /** Exact VRAM bytes allocated for the ping-pong shadow atlas targets, or `0L` when unallocated. */
    val allocatedTargetBytes: Long get() = pingPong.allocatedTargetBytes

    /**
     * True when the shadow atlas is already allocated at a different per-slot size than
     * [targetSlotSize]. Callers must unbind `uProjShadowMap` and invoke [releaseTargets] before
     * calling [render] at the new size.
     */
    fun needsResize(targetSlotSize: Int): Boolean = pingPong.needsResize(sanitizeSlotSize(targetSlotSize))

    init {
        view.scene = scene
        view.camera = camera
        // Exclude translucent water, non-shadow-casting effects/blend prims, mono screen-space
        // overlays, and mouselook-hidden self geometry from the shadow pass.
        configureViewLayers { layer, enabled ->
            view.setLayerEnabled(layer, enabled)
        }
        view.isPostProcessingEnabled = false
        view.isShadowingEnabled = false
        view.isScreenSpaceRefractionEnabled = false
        view.antiAliasing = View.AntiAliasing.NONE
        view.dithering = View.Dithering.NONE
    }

    private fun ensureTarget(slotSize: Int) {
        val safeSlotSize = sanitizeSlotSize(slotSize)
        val atlasWidth = atlasWidthForSlotSize(safeSlotSize)
        val atlasHeight = safeSlotSize
        val _ = pingPong.ensureAllocated(
            slotSize = safeSlotSize,
            createDepthTexture = {
                Texture.Builder()
                    .width(atlasWidth)
                    .height(atlasHeight)
                    .levels(1)
                    .sampler(Texture.Sampler.SAMPLER_2D)
                    .format(Texture.InternalFormat.DEPTH24)
                    .usage(Texture.Usage.DEPTH_ATTACHMENT or Texture.Usage.SAMPLEABLE)
                    .build(engine)
            },
            createFallbackColorTexture = {
                Texture.Builder()
                    .width(atlasWidth)
                    .height(atlasHeight)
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
            destroyRenderTarget = { engine.destroyRenderTarget(it) },
        )
    }

    private fun renderSlot(
        renderer: Renderer,
        projector: SpotProjector,
        slotIndex: Int,
        slotSize: Int,
        outMatrix: FloatArray,
    ): FloatArray {
        view.viewport = Viewport(slotIndex * slotSize, 0, slotSize, slotSize)
        val eye = projector.origin
        val center = eye + projector.axis
        val up = projector.up
        camera.lookAt(
            eye.x.toDouble(),
            eye.y.toDouble(),
            eye.z.toDouble(),
            center.x.toDouble(),
            center.y.toDouble(),
            center.z.toDouble(),
            up.x.toDouble(),
            up.y.toDouble(),
            up.z.toDouble(),
        )
        camera.setProjection(
            fovYDegreesFor(projector),
            safeAspectFor(projector),
            safeNearFor(projector),
            safeFarFor(projector),
            Camera.Fov.VERTICAL,
        )
        renderer.render(view)
        val proj = camera.getProjectionMatrix(projMatrixBuf)
        val viewMat = camera.getViewMatrix(viewMatrixBuf)
        return multiplyMatrices4x4(proj, viewMat, outMatrix)
    }

    /**
     * Render scene depth for up to [MAX_ATLAS_SLOTS] bound [projectors] into side-by-side tiles of
     * the inactive back `2 * slotSize x slotSize` depth atlas, swap it to [depthTexture], and
     * return the resulting [AtlasRenderResult] with column-major reversed-Z light-space matrices.
     *
     * Must be invoked between `Renderer.beginFrame` and `Renderer.endFrame`. If [needsResize] is
     * true for [slotSize], callers MUST unbind `uProjShadowMap` and call [releaseTargets] first.
     */
    fun render(
        renderer: Renderer,
        projectors: List<SpotProjector>,
        slotSize: Int = SHADOW_MAP_SIZE,
    ): AtlasRenderResult {
        require(projectors.isNotEmpty()) { "At least one bound projector is required to render the shadow atlas" }
        val safeSlotSize = sanitizeSlotSize(slotSize)
        ensureTarget(safeSlotSize)
        val writeSlot = pingPong.acquireWriteSlot()
        view.renderTarget = writeSlot.renderTarget
        val activeCount = minOf(projectors.size, MAX_ATLAS_SLOTS)
        val matrix0 = renderSlot(renderer, projectors[0], slotIndex = 0, slotSize = safeSlotSize, outMatrix = lightSpaceMatrix0Buf)
        val matrix1 = if (activeCount >= 2) {
            renderSlot(renderer, projectors[1], slotIndex = 1, slotSize = safeSlotSize, outMatrix = lightSpaceMatrix1Buf)
        } else {
            null
        }
        pingPong.commitWriteSlot(writeSlot)
        return AtlasRenderResult(
            slotSize = safeSlotSize,
            atlasWidth = atlasWidthForSlotSize(safeSlotSize),
            atlasHeight = safeSlotSize,
            lightSpaceMatrix0 = matrix0,
            lightSpaceMatrix1 = matrix1,
            activeSlotCount = activeCount,
        )
    }

    /**
     * Single-projector convenience overload rendering into slot 0 of the shadow atlas.
     */
    fun render(renderer: Renderer, projector: SpotProjector, slotSize: Int = SHADOW_MAP_SIZE): FloatArray = render(renderer, listOf(projector), slotSize).lightSpaceMatrix0

    /**
     * Release both ping-pong render targets, both depth textures, and any fallback `R8` texture
     * while keeping [view] and [camera] alive so a subsequent [render] can lazily reallocate them.
     * Callers MUST unbind `uProjShadowMap` via [Materials.bindProjectorShadowMap] `(null, null)`
     * before calling this method so no live `MaterialInstance` samples a retired texture.
     */
    fun releaseTargets() {
        view.renderTarget = null
        val destroyTexture: (Texture) -> Unit = { tex ->
            if (textureDestroyer != null) {
                textureDestroyer.enqueue(tex)
            } else {
                engine.destroyTexture(tex)
            }
        }
        pingPong.destroy(
            destroyRenderTarget = { engine.destroyRenderTarget(it) },
            destroyDepthTexture = destroyTexture,
            destroyColorTexture = destroyTexture,
        )
    }

    /**
     * Destroy both ping-pong render targets, both depth textures, any fallback `R8` texture,
     * the view, and the camera. Call AFTER [Materials.destroy] so no live `MaterialInstance`
     * still references either depth texture.
     */
    fun destroy() {
        releaseTargets()
        engine.destroyView(view)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
    }

    companion object {
        const val SHADOW_MAP_SIZE: Int = 512
        const val MAX_ATLAS_SLOTS: Int = 2
        const val MIN_SLOT_SIZE: Int = 256
        const val MAX_SLOT_SIZE: Int = 1024
        const val MIN_SHADOW_DETAIL: Int = 2

        /**
         * Disable every non-shadow-casting layer on the projector shadow [View], matching
         * [WaterRenderLayers.PROJECTOR_SHADOW_VIEW_LAYERS] (layer 0 casters only).
         */
        internal inline fun configureViewLayers(
            setLayerEnabled: (layer: Int, enabled: Boolean) -> Unit,
        ) {
            setLayerEnabled(WaterRenderLayers.WATER_LAYER, false)
            setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, false)
            setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, false)
            setLayerEnabled(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER, false)
        }

        /** Clamp a requested per-slot shadow resolution into the supported `[256, 1024]` range. */
        fun sanitizeSlotSize(slotSize: Int): Int = slotSize.coerceIn(MIN_SLOT_SIZE, MAX_SLOT_SIZE)

        /** Total atlas width (`2 * slotSize`) for side-by-side dual-projector shadow tiles. */
        fun atlasWidthForSlotSize(slotSize: Int): Int = sanitizeSlotSize(slotSize) * MAX_ATLAS_SLOTS

        /**
         * Build the `uProjShadowTexelSize` uniform (`float4(1/atlasW, 1/atlasH, atlasW, atlasH)`)
         * for manual bilinear PCF and half-texel tile UV clamping in the lit shaders.
         */
        fun atlasTexelSizeUniform(slotSize: Int): FloatArray {
            val safeSlot = sanitizeSlotSize(slotSize)
            val atlasW = (safeSlot * MAX_ATLAS_SLOTS).toFloat()
            val atlasH = safeSlot.toFloat()
            return floatArrayOf(1f / atlasW, 1f / atlasH, atlasW, atlasH)
        }

        /**
         * Gate for executing the projector depth shadow pass: runs only when a bound textured
         * spotlight is active, shadows are at spot-shadow detail (>= 2), Battery Saver is off,
         * and the GPU is not stepped down for load.
         */
        fun shouldRenderShadowMap(
            hasBoundProjector: Boolean,
            effectiveSpotShadowDetail: Int,
            batterySaverEnabled: Boolean,
            gpuOverloaded: Boolean = false,
        ): Boolean = hasBoundProjector &&
            !batterySaverEnabled &&
            !gpuOverloaded &&
            effectiveSpotShadowDetail >= MIN_SHADOW_DETAIL

        fun fovYDegreesFor(projector: SpotProjector): Double = Math.toDegrees(2.0 * atan(projector.tanHalfFov.toDouble().coerceAtLeast(1e-4)))
            .coerceIn(1.0, 179.0)

        fun safeAspectFor(projector: SpotProjector): Double = projector.aspect.toDouble().coerceIn(0.05, 20.0)

        fun safeNearFor(projector: SpotProjector): Double = projector.near.toDouble().coerceAtLeast(1e-3)

        fun safeFarFor(projector: SpotProjector): Double = maxOf(projector.far.toDouble(), safeNearFor(projector) + 0.1)

        /**
         * Column-major 4x4 matrix product `out = proj * view`, converting Filament's `DoubleArray`
         * camera matrices into the `FloatArray(16)` expected by `MaterialInstance.setParameter`.
         */
        fun multiplyMatrices4x4(
            proj: DoubleArray,
            view: DoubleArray,
            out: FloatArray = FloatArray(16),
        ): FloatArray {
            for (col in 0 until 4) {
                val vCol = col * 4
                val v0 = view[vCol]
                val v1 = view[vCol + 1]
                val v2 = view[vCol + 2]
                val v3 = view[vCol + 3]
                for (row in 0 until 4) {
                    out[vCol + row] = (
                        proj[row] * v0 +
                            proj[4 + row] * v1 +
                            proj[8 + row] * v2 +
                            proj[12 + row] * v3
                        ).toFloat()
                }
            }
            return out
        }
    }
}
