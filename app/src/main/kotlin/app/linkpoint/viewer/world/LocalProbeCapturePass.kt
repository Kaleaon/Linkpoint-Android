package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.Vec3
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
import kotlin.math.max

/**
 * Amortized local reflection probe cubemap capture pass.
 *
 * Renders the smallest camera-enclosing non-mirror reflection probe (`!probe.isMirror`) into a
 * double-buffered 64x64 7-mip `SAMPLER_CUBEMAP` (`R11F_G11F_B10F` with `RGBA8` fallback via
 * [Texture.isTextureFormatMipmappable]) at most one [Texture.CubemapFace] per frame. Once face 6
 * finishes, generates the full mip chain via [Texture.generateMipmaps], promotes the staging
 * cubemap into an LRU cache of up to 4 static probe cubemaps keyed by `localId`, and retires any
 * replaced/evicted cubemap for deferred destruction via [destroyRetired] AFTER [IndirectLightManager]
 * has switched to the new texture.
 *
 * All methods MUST run strictly on the Filament render thread between `Renderer.beginFrame` and
 * `Renderer.endFrame`.
 */
class LocalProbeCapturePass(
    private val engine: Engine,
    scene: Scene,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
) {
    private val cameraEntity: Int = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val view: View = engine.createView()
    private val scheduler = LocalProbeCaptureScheduler<Texture>(
        maxCachedStaticProbes = MAX_CACHED_PROBES,
    )

    private var depthTexture: Texture? = null
    private var stagingCubemap: Texture? = null
    private var activeFaceRenderTarget: RenderTarget? = null
    private var resolvedColorFormat: Texture.InternalFormat? = null

    /** Number of ready probe cubemaps currently retained in the LRU cache. */
    val cachedProbeCount: Int get() = scheduler.cachedCount

    /** True when any GPU staging or cached cubemap/depth resource is currently allocated. */
    val hasAllocatedTargets: Boolean
        get() = depthTexture != null || stagingCubemap != null || activeFaceRenderTarget != null || scheduler.cachedCount > 0

    init {
        view.scene = scene
        view.camera = camera
        // Keep the probe capture camera fixed at Linkpoint's calibrated 1.0 exposure baseline
        // so cached cubemaps store scene-referred radiance; IndirectLightManager binds them
        // directly and Filament applies the main camera exposure once during shading.
        camera.setExposure(
            FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE_FSTOP,
            FilamentRenderPolicy.BASELINE_CAMERA_SHUTTER_SPEED_SECONDS,
            FilamentRenderPolicy.BASELINE_CAMERA_SENSITIVITY_ISO,
        )
        // Include world geometry, water, and non-shadow-casting effects/sky; exclude MIRROR_LAYER
        // so probe captures never sample an unbound or stale planar mirror target.
        view.setLayerEnabled(WaterRenderLayers.WATER_LAYER, true)
        view.setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, false)
        view.setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
        view.isPostProcessingEnabled = false
        view.isShadowingEnabled = false
        view.isScreenSpaceRefractionEnabled = false
        view.antiAliasing = View.AntiAliasing.NONE
        view.dithering = View.Dithering.NONE
        view.viewport = Viewport(0, 0, CUBEMAP_SIZE, CUBEMAP_SIZE)
    }

    /** Ready local cubemap for [probeLocalId], or `null` while capturing or uncached. */
    fun readyTextureFor(probeLocalId: Long): Texture? = scheduler.readyTextureFor(probeLocalId)

    private fun selectColorFormat(): Texture.InternalFormat {
        resolvedColorFormat?.let { return it }
        val hdrMipmappable = runCatching {
            Texture.isTextureFormatSupported(engine, Texture.InternalFormat.R11F_G11F_B10F) &&
                Texture.isTextureFormatMipmappable(engine, Texture.InternalFormat.R11F_G11F_B10F)
        }.getOrDefault(false)
        val format = if (hdrMipmappable) {
            Texture.InternalFormat.R11F_G11F_B10F
        } else {
            Texture.InternalFormat.RGBA8
        }
        resolvedColorFormat = format
        return format
    }

    private fun ensureDepthTexture(): Texture? {
        depthTexture?.let { return it }
        return try {
            Texture.Builder()
                .width(CUBEMAP_SIZE)
                .height(CUBEMAP_SIZE)
                .levels(1)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.DEPTH24)
                .usage(Texture.Usage.DEPTH_ATTACHMENT)
                .build(engine)
                .also { depthTexture = it }
        } catch (_: Exception) {
            null
        }
    }

    private fun allocateStagingCubemap(): Texture? {
        val initialFormat = selectColorFormat()
        return tryCreateCubemap(initialFormat) ?: if (initialFormat != Texture.InternalFormat.RGBA8) {
            resolvedColorFormat = Texture.InternalFormat.RGBA8
            tryCreateCubemap(Texture.InternalFormat.RGBA8)
        } else {
            null
        }
    }

    private fun tryCreateCubemap(colorFormat: Texture.InternalFormat): Texture? = try {
        Texture.Builder()
            .width(CUBEMAP_SIZE)
            .height(CUBEMAP_SIZE)
            .levels(CUBEMAP_LEVELS)
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
            .format(colorFormat)
            .usage(CUBEMAP_USAGE)
            .build(engine)
    } catch (_: Exception) {
        null
    }

    private fun destroyFaceRenderTarget() {
        view.renderTarget = null
        activeFaceRenderTarget?.let { engine.destroyRenderTarget(it) }
        activeFaceRenderTarget = null
    }

    private fun destroyOrEnqueueTexture(texture: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.enqueue(texture)
        } else {
            engine.destroyTexture(texture)
        }
    }

    private fun destroyStaging() {
        destroyFaceRenderTarget()
        stagingCubemap?.let(::destroyOrEnqueueTexture)
        stagingCubemap = null
    }

    /**
     * Advance local reflection probe capture by at most one cubemap face on the current frame and
     * return the currently ready local cubemap texture for [probeLocalId] (or `null` when outdoors
     * or before the initial 6 faces complete).
     *
     * Callers MUST invoke [destroyRetired] AFTER rebinding [IndirectLightManager] so no still-bound
     * cubemap texture is destroyed while referenced by `scene.indirectLight`.
     */
    fun stepAndRender(
        renderer: Renderer,
        probeLocalId: Long?,
        probeCenter: Vec3?,
        probe: ReflectionProbeParams?,
        structuralVersion: Long,
        cameraNear: Float,
        cameraFar: Float,
        moderateLoad: Boolean,
        allowCapture: Boolean,
        allowDynamicRecapture: Boolean,
    ): Texture? {
        val action = scheduler.step(
            probeLocalId = if (probeCenter != null && probe != null) probeLocalId else null,
            isDynamic = probe?.isDynamic == true,
            structuralVersion = structuralVersion,
            moderateLoad = moderateLoad,
            allowCapture = allowCapture,
            allowDynamicRecapture = allowDynamicRecapture,
        )
        when (action) {
            is LocalProbeCaptureScheduler.StepAction.Idle -> {
                if (scheduler.stagingProbeLocalId == null && stagingCubemap != null) {
                    destroyStaging()
                }
                return action.readyTexture
            }

            is LocalProbeCaptureScheduler.StepAction.CaptureFace -> {
                val center = probeCenter ?: return action.currentReadyTexture
                val params = probe ?: return action.currentReadyTexture
                if (action.isFirstFace || stagingCubemap == null) {
                    destroyStaging()
                    stagingCubemap = allocateStagingCubemap()
                }
                val cubemap = stagingCubemap ?: return action.currentReadyTexture
                val depth = ensureDepthTexture() ?: return action.currentReadyTexture
                val face = CUBEMAP_FACES[action.faceIndex]

                destroyFaceRenderTarget()
                val faceTarget = try {
                    RenderTarget.Builder()
                        .texture(RenderTarget.AttachmentPoint.COLOR0, cubemap)
                        .mipLevel(RenderTarget.AttachmentPoint.COLOR0, 0)
                        .layer(RenderTarget.AttachmentPoint.COLOR0, face.ordinal)
                        .texture(RenderTarget.AttachmentPoint.DEPTH, depth)
                        .build(engine)
                } catch (_: Exception) {
                    destroyStaging()
                    return action.currentReadyTexture
                }
                activeFaceRenderTarget = faceTarget
                view.renderTarget = faceTarget
                view.viewport = Viewport(0, 0, CUBEMAP_SIZE, CUBEMAP_SIZE)

                val near = max(params.clipDistance, cameraNear).coerceAtLeast(MIN_CAPTURE_NEAR)
                val far = max(cameraFar, near + 1f)
                camera.setProjection(
                    90.0,
                    1.0,
                    near.toDouble(),
                    far.toDouble(),
                    Camera.Fov.VERTICAL,
                )
                applyFaceLookAt(center, action.faceIndex)
                renderer.render(view)
                destroyFaceRenderTarget()

                val isLastFace = action.faceIndex == LocalProbeCaptureScheduler.FACE_COUNT - 1
                if (isLastFace) {
                    cubemap.generateMipmaps(engine)
                    stagingCubemap = null
                    val _ = scheduler.onFaceRendered(
                        probeLocalId = action.probeLocalId,
                        faceIndex = action.faceIndex,
                        promotedTexture = cubemap,
                    )
                    return scheduler.readyTextureFor(action.probeLocalId)
                } else {
                    val _ = scheduler.onFaceRendered(
                        probeLocalId = action.probeLocalId,
                        faceIndex = action.faceIndex,
                        promotedTexture = null,
                    )
                    return action.currentReadyTexture
                }
            }
        }
    }

    private fun applyFaceLookAt(center: Vec3, faceIndex: Int) {
        val cx = center.x.toDouble()
        val cy = center.y.toDouble()
        val cz = center.z.toDouble()
        // OpenGL/Filament cubemap face orientations: +X, -X, +Y, -Y, +Z, -Z.
        when (faceIndex) {
            0 -> camera.lookAt(cx, cy, cz, cx + 1.0, cy, cz, 0.0, -1.0, 0.0)
            1 -> camera.lookAt(cx, cy, cz, cx - 1.0, cy, cz, 0.0, -1.0, 0.0)
            2 -> camera.lookAt(cx, cy, cz, cx, cy + 1.0, cz, 0.0, 0.0, 1.0)
            3 -> camera.lookAt(cx, cy, cz, cx, cy - 1.0, cz, 0.0, 0.0, -1.0)
            4 -> camera.lookAt(cx, cy, cz, cx, cy, cz + 1.0, 0.0, -1.0, 0.0)
            else -> camera.lookAt(cx, cy, cz, cx, cy, cz - 1.0, 0.0, -1.0, 0.0)
        }
    }

    /**
     * Destroy any replaced or LRU-evicted cubemap textures. Call ONLY AFTER [IndirectLightManager]
     * has switched `scene.indirectLight` away from retired textures.
     */
    fun destroyRetired() {
        for (tex in scheduler.drainRetired()) {
            destroyOrEnqueueTexture(tex)
        }
    }

    /**
     * Release all staging, depth, and cached probe cubemaps to reclaim VRAM when constrained or
     * when dynamic sky IBL is disabled. Call ONLY AFTER [IndirectLightManager] has restored the
     * outdoor sky cubemap (or destroyed `IndirectLight`).
     */
    fun releaseTargets() {
        destroyStaging()
        depthTexture?.let(::destroyOrEnqueueTexture)
        depthTexture = null
        for (tex in scheduler.clearAll()) {
            destroyOrEnqueueTexture(tex)
        }
    }

    /**
     * Destroy all GPU targets, the offscreen view, and the dedicated camera. Call AFTER
     * [IndirectLightManager.destroy] so no live `IndirectLight` references a cached cubemap.
     */
    fun destroy() {
        releaseTargets()
        engine.destroyView(view)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
    }

    companion object {
        const val CUBEMAP_SIZE: Int = 64
        const val CUBEMAP_LEVELS: Int = 7
        const val MAX_CACHED_PROBES: Int = LocalProbeCaptureScheduler.MAX_CACHED_STATIC_PROBES
        private const val MIN_CAPTURE_NEAR: Float = 0.05f

        /**
         * Immutable Filament `Texture.Usage` flags for the 7-mip local reflection probe cubemap.
         * Vulkan requires `GEN_MIPMAPPABLE` (`BLIT_SRC | BLIT_DST`) at `VkImage` creation time so
         * `Texture.generateMipmaps(engine)` can populate mip levels 1..6 for `IndirectLight`.
         */
        internal const val CUBEMAP_USAGE: Int =
            Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE or Texture.Usage.GEN_MIPMAPPABLE

        private val CUBEMAP_FACES: Array<Texture.CubemapFace> = arrayOf(
            Texture.CubemapFace.POSITIVE_X,
            Texture.CubemapFace.NEGATIVE_X,
            Texture.CubemapFace.POSITIVE_Y,
            Texture.CubemapFace.NEGATIVE_Y,
            Texture.CubemapFace.POSITIVE_Z,
            Texture.CubemapFace.NEGATIVE_Z,
        )
    }
}
