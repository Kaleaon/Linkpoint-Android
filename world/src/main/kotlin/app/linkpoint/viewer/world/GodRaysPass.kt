package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin half-resolution target size helper for [GodRaysPass].
 */
internal fun resolveGodRaysHalfResSize(viewportWidth: Int, viewportHeight: Int): Pair<Int, Int> {
    if (viewportWidth <= 0 || viewportHeight <= 0) return 0 to 0
    return (viewportWidth / 2).coerceAtLeast(1) to (viewportHeight / 2).coerceAtLeast(1)
}

/**
 * Pure-Kotlin gate deciding whether Filament should run the lazy half-resolution offscreen god
 * rays pass and additive upsample composite on the current mono frame.
 *
 * Returns `false` when god rays are inactive (`strength <= 0.005f`), on [DeviceTier.CONSTRAINED],
 * when post-processing is unsupported, or before the first valid viewport resize so idle and
 * constrained frames allocate zero extra offscreen targets.
 */
internal fun shouldRunFilamentHalfResGodRays(
    hasActiveGodRays: Boolean,
    godRaysStrength: Float,
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    hasViewportSize: Boolean,
): Boolean = hasActiveGodRays &&
    godRaysStrength.isFinite() &&
    godRaysStrength > 0.005f &&
    deviceTier != DeviceTier.CONSTRAINED &&
    postProcessingSupported &&
    hasViewportSize

/**
 * Lazy half-resolution offscreen crepuscular god rays pass for Filament.
 *
 * - Renders `materials/god_rays.mat` into a half-resolution [OffscreenRenderTarget2D]
 *   (`R11F_G11F_B10F` with `RGBA8` fallback) using a dedicated offscreen [Scene] and [View]
 *   sharing the main [Camera] so `getViewFromClipMatrix()`, `getWorldCameraPosition()`, and
 *   `getExposure()` match the main view identically at 25% of full-resolution pixel count.
 * - Composites the half-resolution shaft texture onto the mono main [View] via
 *   `materials/god_rays_composite.mat` on [WaterRenderLayers.SCREEN_OVERLAY_LAYER] with optional
 *   depth-aware bilateral weights so shafts never leak into water reflections, planar mirrors,
 *   panorama captures, or stereo passes.
 * - Unbinds the half-resolution shaft texture from the composite material instance before
 *   resizing, rendering into, releasing, or destroying [OffscreenRenderTarget2D] to guarantee
 *   zero texture read-write feedback loops.
 */
internal class GodRaysPass(
    private val engine: Engine,
    private val mainScene: Scene,
    camera: Camera,
    private val materials: Materials,
    textureDestroyer: FilamentTextureDestroyer? = null,
) {
    private val offscreenScene: Scene = engine.createScene()
    private val view: View = engine.createView()
    private val target = OffscreenRenderTarget2D(
        engine = engine,
        view = view,
        textureDestroyer = textureDestroyer,
        sampleableDepth = false,
        mipmapped = false,
    )
    private val linearClampSampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )
    private var appliedGuardBandEnabled: Boolean = false
    private var halfWidth: Int = 0
    private var halfHeight: Int = 0

    // Offscreen raymarch dome (in offscreenScene)
    private var raymarchMi: MaterialInstance? = null
    private var raymarchEntity: Int = 0
    private var raymarchInScene: Boolean = false
    private var raymarchDepthBound: Boolean = false
    private var boundRaymarchDepthTexture: Texture? = null

    // Main-view additive upsample composite dome (in mainScene on SCREEN_OVERLAY_LAYER)
    private var compositeMi: MaterialInstance? = null
    private var compositeEntity: Int = 0
    private var compositeInScene: Boolean = false
    private var compositeMapBound: Boolean = false
    private var boundCompositeMap: Texture? = null
    private var compositeDepthBound: Boolean = false
    private var boundCompositeDepth: Texture? = null

    // Shared 8-vertex camera-centered cube dome (radius 0.577..1.0 * 1030m, inside CAMERA_FAR = 1100m)
    private var domeVb: VertexBuffer? = null
    private var domeIb: IndexBuffer? = null

    // Pending uniform state synced from WorldRendererSceneSyncFrameUpdate
    private var pendingSunU: Float = 0.5f
    private var pendingSunV: Float = 0.5f
    private var pendingColorR: Float = 1f
    private var pendingColorG: Float = 1f
    private var pendingColorB: Float = 1f
    private var pendingStrength: Float = 0f
    private var pendingTime: Float = 0f
    private var pendingAspect: Float = 1f
    private var pendingSampleCount: Int = FilamentRenderPolicy.GOD_RAYS_SAMPLES_HIGH

    /** Sampleable half-resolution god-rays color texture, or `null` when unallocated. */
    val texture: Texture? get() = target.texture

    /** True once the half-resolution offscreen target is currently allocated. */
    val isReady: Boolean get() = target.isReady

    /** True once [resize] has recorded a valid positive viewport dimension. */
    val hasViewportSize: Boolean get() = target.hasViewportSize

    /** True while the additive composite dome is attached to the main scene. */
    val isCompositeActive: Boolean get() = compositeInScene

    /** Approximate GPU bytes for the half-resolution color+depth attachments (8 B/px), or 0 when released. */
    val allocatedTargetBytes: Long
        get() {
            val t: OffscreenRenderTarget2D? = target
            return if (t?.isReady == true && halfWidth > 0 && halfHeight > 0) {
                halfWidth.toLong() * halfHeight.toLong() * 8L
            } else {
                0L
            }
        }

    init {
        view.scene = offscreenScene
        view.camera = camera
        view.isPostProcessingEnabled = false
        view.isShadowingEnabled = false
        view.isScreenSpaceRefractionEnabled = false
        view.antiAliasing = View.AntiAliasing.NONE
        view.dithering = View.Dithering.NONE
        view.isFrustumCullingEnabled = false
        view.blendMode = View.BlendMode.TRANSLUCENT
    }

    fun setGuardBandEnabled(enabled: Boolean) {
        if (appliedGuardBandEnabled == enabled) return
        appliedGuardBandEnabled = enabled
        val guardBand = View.GuardBandOptions()
        guardBand.enabled = enabled
        view.guardBandOptions = guardBand
    }

    fun syncUniforms(
        aurora: AuroraAtmosphereFrame,
        timeSeconds: Float,
        aspect: Float,
        effectiveStrength: Float,
        sampleCount: Int,
    ) {
        pendingSunU = aurora.sunScreenU
        pendingSunV = aurora.sunScreenV
        pendingColorR = aurora.godRaysColor[0]
        pendingColorG = aurora.godRaysColor[1]
        pendingColorB = aurora.godRaysColor[2]
        pendingStrength = effectiveStrength
        pendingTime = timeSeconds
        pendingAspect = aspect.coerceAtLeast(0.2f)
        pendingSampleCount = sampleCount.coerceIn(
            FilamentRenderPolicy.MIN_GOD_RAYS_SAMPLE_COUNT,
            FilamentRenderPolicy.MAX_GOD_RAYS_SAMPLE_COUNT,
        )
    }

    /**
     * Unbind the half-resolution shaft texture from the main-view composite material instance.
     * Must be called before resizing, rendering into, releasing, or destroying [target].
     */
    fun unbindCompositeTexture() {
        val mi = compositeMi
        if (mi != null && (compositeMapBound || boundCompositeMap != null)) {
            mi.setParameter("uGodRaysMap", materials.white, linearClampSampler)
            mi.setParameter("uHasGodRaysMap", 0f)
        }
        compositeMapBound = false
        boundCompositeMap = null
    }

    /**
     * Unbind any shared scene depth texture from both the offscreen raymarch material and the
     * main-view bilateral composite material.
     */
    fun unbindSceneDepth() {
        val rMi = raymarchMi
        if (rMi != null && (raymarchDepthBound || boundRaymarchDepthTexture != null)) {
            rMi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
            rMi.setParameter("uUseSceneDepth", 0f)
        }
        raymarchDepthBound = false
        boundRaymarchDepthTexture = null

        val cMi = compositeMi
        if (cMi != null && (compositeDepthBound || boundCompositeDepth != null)) {
            cMi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
            cMi.setParameter("uUseBilateralDepth", 0f)
        }
        compositeDepthBound = false
        boundCompositeDepth = null
    }

    fun isSceneDepthBoundTo(depthTexture: Texture?): Boolean = depthTexture != null && (boundRaymarchDepthTexture === depthTexture || boundCompositeDepth === depthTexture)

    /**
     * Record the half-resolution target size without eagerly allocating GPU textures.
     * Unbinds the composite texture before destroying any mismatched target.
     */
    fun resize(viewportWidth: Int, viewportHeight: Int) {
        unbindCompositeTexture()
        detachCompositeFromMainScene()
        val (w, h) = resolveGodRaysHalfResSize(viewportWidth, viewportHeight)
        halfWidth = w
        halfHeight = h
        target.setRequestedSize(w, h)
    }

    /**
     * Render the half-resolution crepuscular god rays offscreen pass and bind the resulting shaft
     * texture to the lightweight additive composite dome on [WaterRenderLayers.SCREEN_OVERLAY_LAYER].
     *
     * Returns `true` when the half-resolution pass succeeded and the main-view composite dome is
     * active (so the caller should suppress the direct full-resolution fallback dome).
     */
    fun renderAndBindComposite(
        renderer: Renderer,
        depthTexture: Texture?,
        cameraNear: Float,
        cameraFar: Float,
    ): Boolean {
        val rMi = ensureRaymarchReady() ?: return false
        val cMi = ensureCompositeReady() ?: return false
        if (pendingStrength <= 0.005f || !target.hasViewportSize) {
            releaseTarget()
            return false
        }

        // Guarantee no texture read-write feedback loop before allocating or rendering into target.
        unbindCompositeTexture()
        if (!target.ensureTarget()) {
            detachCompositeFromMainScene()
            return false
        }

        // Bind uniforms and optional half-res scene depth on offscreen raymarch dome.
        rMi.setParameter("uSunScreenPos", pendingSunU, pendingSunV)
        rMi.setParameter("uRayColor", pendingColorR, pendingColorG, pendingColorB)
        rMi.setParameter("uRayStrength", pendingStrength)
        rMi.setParameter("uTime", pendingTime)
        rMi.setParameter("uAspect", pendingAspect)
        rMi.setParameter("uSampleCount", pendingSampleCount.toFloat())
        bindRaymarchDepth(rMi, depthTexture, cameraNear, cameraFar)

        val prevClear = renderer.clearOptions
        try {
            renderer.clearOptions = Renderer.ClearOptions().apply {
                clear = true
                discard = true
                clearColor = doubleArrayOf(0.0, 0.0, 0.0, 0.0)
            }
            renderer.render(view)
        } finally {
            renderer.clearOptions = prevClear
        }

        val shaftTex = target.texture
        if (shaftTex == null) {
            detachCompositeFromMainScene()
            return false
        }
        bindCompositeUniforms(cMi, shaftTex, depthTexture, cameraNear, cameraFar)
        attachCompositeToMainScene()
        return true
    }

    /**
     * Detach the additive composite dome and unbind the half-resolution shaft texture for a
     * budget-deferred frame without destroying the allocated offscreen target, avoiding GPU
     * texture allocation thrash on transient deferrals.
     */
    fun suspendCompositeForDeferral() {
        unbindCompositeTexture()
        detachCompositeFromMainScene()
    }

    /**
     * Unbind composite & depth textures, detach the composite dome from the main scene, and
     * release the half-resolution offscreen target to reclaim GPU memory when idle or constrained.
     */
    fun releaseTarget() {
        unbindCompositeTexture()
        unbindSceneDepth()
        detachCompositeFromMainScene()
        if (target.isReady) {
            target.destroyTarget()
        }
    }

    /**
     * Release the half-resolution target and destroy the offscreen raymarch entity and material
     * instance when [RenderTierPolicy.MATERIAL_GOD_RAYS] is disabled by [policy] (e.g. on runtime
     * downgrade to [DeviceTier.CONSTRAINED]) before [Materials.updateDeviceTier] retires
     * `MATERIAL_GOD_RAYS`.
     */
    fun releaseDisabledOptionalMaterials(policy: RenderTierPolicy) {
        if (!policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_GOD_RAYS)) {
            releaseTarget()
            if (raymarchEntity != 0) {
                if (raymarchInScene) offscreenScene.remove(raymarchEntity)
                engine.destroyEntity(raymarchEntity)
                EntityManager.get().destroy(raymarchEntity)
                raymarchEntity = 0
            }
            raymarchInScene = false
            raymarchMi?.let { mi ->
                if (safeMaterialNativeObject(mi) != 0L) {
                    engine.destroyMaterialInstance(mi)
                }
            }
            raymarchMi = null
            raymarchDepthBound = false
            boundRaymarchDepthTexture = null
        }
    }

    fun destroy() {
        releaseTarget()
        if (raymarchEntity != 0) {
            if (raymarchInScene) offscreenScene.remove(raymarchEntity)
            engine.destroyEntity(raymarchEntity)
            EntityManager.get().destroy(raymarchEntity)
            raymarchEntity = 0
        }
        raymarchInScene = false
        if (compositeEntity != 0) {
            if (compositeInScene) mainScene.remove(compositeEntity)
            engine.destroyEntity(compositeEntity)
            EntityManager.get().destroy(compositeEntity)
            compositeEntity = 0
        }
        compositeInScene = false
        raymarchMi?.let { engine.destroyMaterialInstance(it) }
        raymarchMi = null
        compositeMi?.let { engine.destroyMaterialInstance(it) }
        compositeMi = null
        domeVb?.let { engine.destroyVertexBuffer(it) }
        domeIb?.let { engine.destroyIndexBuffer(it) }
        domeVb = null
        domeIb = null
        view.scene = null
        view.camera = null
        engine.destroyView(view)
        engine.destroyScene(offscreenScene)
    }

    private fun bindRaymarchDepth(
        mi: MaterialInstance,
        depthTexture: Texture?,
        near: Float,
        far: Float,
    ) {
        if (depthTexture != null) {
            val safeNear = near.coerceAtLeast(0.01f)
            val safeFar = far.coerceAtLeast(safeNear + 1f)
            if (!raymarchDepthBound || boundRaymarchDepthTexture !== depthTexture) {
                mi.setParameter("uSceneDepthMap", depthTexture, materials.shadowMapSampler)
                mi.setParameter("uUseSceneDepth", 1f)
                mi.setParameter("uDepthNear", safeNear)
                mi.setParameter("uDepthFar", safeFar)
                raymarchDepthBound = true
                boundRaymarchDepthTexture = depthTexture
            }
        } else if (!raymarchDepthBound || boundRaymarchDepthTexture != null) {
            mi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
            mi.setParameter("uUseSceneDepth", 0f)
            raymarchDepthBound = true
            boundRaymarchDepthTexture = null
        }
    }

    private fun bindCompositeUniforms(
        mi: MaterialInstance,
        shaftTex: Texture,
        depthTexture: Texture?,
        near: Float,
        far: Float,
    ) {
        mi.setParameter("uGodRaysMap", shaftTex, linearClampSampler)
        mi.setParameter("uHasGodRaysMap", 1f)
        val invW = 1f / halfWidth.coerceAtLeast(1).toFloat()
        val invH = 1f / halfHeight.coerceAtLeast(1).toFloat()
        mi.setParameter("uTexelSize", invW, invH)
        compositeMapBound = true
        boundCompositeMap = shaftTex

        if (depthTexture != null) {
            val safeNear = near.coerceAtLeast(0.01f)
            val safeFar = far.coerceAtLeast(safeNear + 1f)
            if (!compositeDepthBound || boundCompositeDepth !== depthTexture) {
                mi.setParameter("uSceneDepthMap", depthTexture, materials.shadowMapSampler)
                mi.setParameter("uUseBilateralDepth", 1f)
                mi.setParameter("uDepthNear", safeNear)
                mi.setParameter("uDepthFar", safeFar)
                compositeDepthBound = true
                boundCompositeDepth = depthTexture
            }
        } else if (!compositeDepthBound || boundCompositeDepth != null) {
            mi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
            mi.setParameter("uUseBilateralDepth", 0f)
            compositeDepthBound = true
            boundCompositeDepth = null
        }
    }

    private fun attachCompositeToMainScene() {
        if (!compositeInScene && compositeEntity != 0) {
            mainScene.addEntity(compositeEntity)
            compositeInScene = true
        }
    }

    private fun detachCompositeFromMainScene() {
        if (compositeInScene && compositeEntity != 0) {
            mainScene.remove(compositeEntity)
            compositeInScene = false
        }
    }

    private fun ensureDomeGeometry(): Pair<VertexBuffer, IndexBuffer> {
        val existingVb = domeVb
        val existingIb = domeIb
        if (existingVb != null && existingIb != null) return existingVb to existingIb

        // Unit-inscribed cube (corners at radius ~0.999 * 1030m < CAMERA_FAR = 1100m,
        // face centers at ~594m > CAMERA_NEAR = 0.1m) covering 100% of camera directions.
        val s = 0.577f
        val verts = floatArrayOf(
            -s, -s, -s,
            s, -s, -s,
            s, s, -s,
            -s, s, -s,
            -s, -s, s,
            s, -s, s,
            s, s, s,
            -s, s, s,
        )
        val uvs = FloatArray(8 * 2) { 0.5f }
        val idx = shortArrayOf(
            0, 1, 2, 0, 2, 3,
            4, 6, 5, 4, 7, 6,
            0, 4, 5, 0, 5, 1,
            2, 6, 7, 2, 7, 3,
            0, 3, 7, 0, 7, 4,
            1, 5, 6, 1, 6, 2,
        )
        val vb = VertexBuffer.Builder()
            .bufferCount(2)
            .vertexCount(8)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.UV0, 1, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        val pBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).apply {
            asFloatBuffer().put(verts)
        }
        val uBuf = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder()).apply {
            asFloatBuffer().put(uvs)
        }
        vb.setBufferAt(engine, 0, pBuf)
        vb.setBufferAt(engine, 1, uBuf)
        val ib = IndexBuffer.Builder()
            .indexCount(idx.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        val iBuf = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).apply {
            asShortBuffer().put(idx)
        }
        ib.setBuffer(engine, iBuf)
        domeVb = vb
        domeIb = ib
        return vb to ib
    }

    private fun ensureRaymarchReady(): MaterialInstance? {
        raymarchMi?.let { return it }
        val mat = materials.godRays ?: return null
        val mi = mat.createInstance()
        mi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
        mi.setParameter("uUseSceneDepth", 0f)
        val (vb, ib) = ensureDomeGeometry()
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, 36)
            .material(0, mi)
            .culling(false)
            .priority(FilamentRenderPolicy.PRIORITY_GOD_RAYS)
            .castShadows(false)
            .receiveShadows(false)
            .build(engine, entity)
        offscreenScene.addEntity(entity)
        raymarchMi = mi
        raymarchEntity = entity
        raymarchInScene = true
        raymarchDepthBound = true
        boundRaymarchDepthTexture = null
        return mi
    }

    private fun ensureCompositeReady(): MaterialInstance? {
        compositeMi?.let { return it }
        val mat: Material = materials.ensureLazyProjectorMaterial(MATERIAL_GOD_RAYS_COMPOSITE) ?: return null
        val mi = mat.createInstance()
        mi.setParameter("uGodRaysMap", materials.white, linearClampSampler)
        mi.setParameter("uHasGodRaysMap", 0f)
        mi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
        mi.setParameter("uUseBilateralDepth", 0f)
        val (vb, ib) = ensureDomeGeometry()
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, 36)
            .material(0, mi)
            .culling(false)
            .priority(FilamentRenderPolicy.PRIORITY_GOD_RAYS)
            .castShadows(false)
            .receiveShadows(false)
            // Keep half-resolution god rays composite isolated to the mono main View.
            .layerMask(WaterRenderLayers.SCREEN_OVERLAY_LAYER_SELECT, WaterRenderLayers.SCREEN_OVERLAY_LAYER_VALUES)
            .build(engine, entity)
        compositeMi = mi
        compositeEntity = entity
        compositeMapBound = false
        boundCompositeMap = null
        compositeDepthBound = true
        boundCompositeDepth = null
        return mi
    }

    companion object {
        const val MATERIAL_GOD_RAYS_COMPOSITE: String = "god_rays_composite"
    }
}
