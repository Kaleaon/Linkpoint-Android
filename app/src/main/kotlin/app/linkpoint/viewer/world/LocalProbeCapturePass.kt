package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderTarget
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * Pure-Kotlin texture-lifetime coordinator for [LocalProbeCapturePass].
 *
 * Ensures retired, released, and temporary post-prefilter probe textures route through deferred
 * destruction ([FilamentTextureDestroyer.enqueue]) during normal rendering while teardown routes
 * through immediate destruction ([FilamentTextureDestroyer.destroyImmediately]).
 */
internal object LocalProbeTextureLifecycle {
    inline fun <T : Any> retireAll(
        textures: Iterable<T>,
        retire: (T) -> Unit,
    ) {
        for (texture in textures) {
            retire(texture)
        }
    }

    inline fun <T : Any> releaseTargets(
        staging: T?,
        depth: T?,
        cached: Iterable<T>,
        prefilterSource: T? = null,
        prefilterDest: T? = null,
        retire: (T) -> Unit,
    ) {
        if (staging != null) retire(staging)
        if (prefilterSource != null && prefilterSource !== staging) retire(prefilterSource)
        if (prefilterDest != null && prefilterDest !== staging && prefilterDest !== prefilterSource) {
            retire(prefilterDest)
        }
        if (depth != null) retire(depth)
        for (texture in cached) {
            retire(texture)
        }
    }

    inline fun <T : Any> destroyImmediatelyAll(
        staging: T?,
        depth: T?,
        cached: Iterable<T>,
        prefilterSource: T? = null,
        prefilterDest: T? = null,
        destroyImmediately: (T) -> Unit,
    ) {
        if (staging != null) destroyImmediately(staging)
        if (prefilterSource != null && prefilterSource !== staging) destroyImmediately(prefilterSource)
        if (prefilterDest != null && prefilterDest !== staging && prefilterDest !== prefilterSource) {
            destroyImmediately(prefilterDest)
        }
        if (depth != null) destroyImmediately(depth)
        for (texture in cached) {
            destroyImmediately(texture)
        }
    }

    /**
     * Clean up an aborted multi-frame prefilter staging session: always defer-retire [source]
     * (which already had 6 faces rendered and mipmaps generated), and route [dest] through
     * [cleanupFailedPrefilterTarget] based on whether any prefilter render call was submitted.
     */
    inline fun <T : Any> abortPrefilterStaging(
        source: T?,
        dest: T?,
        destRenderSubmitted: Boolean,
        retire: (T) -> Unit,
        destroyImmediately: (T) -> Unit,
    ) {
        if (source != null) retire(source)
        if (dest != null && dest !== source) {
            cleanupFailedPrefilterTarget(
                destCubemap = dest,
                renderSubmitted = destRenderSubmitted,
                retire = retire,
                destroyImmediately = destroyImmediately,
            )
        }
    }

    /**
     * Promote [prefiltered] when GGX prefiltering succeeded and defer-retire the temporary
     * box-mipped [source] cubemap; otherwise fall back to promoting [source] directly.
     */
    inline fun <T : Any> promoteWithOptionalPrefilter(
        source: T,
        prefiltered: T?,
        retireSource: (T) -> Unit,
    ): T {
        if (prefiltered != null && prefiltered !== source) {
            retireSource(source)
            return prefiltered
        }
        return source
    }

    /**
     * Clean up a failed GGX prefilter destination cubemap: defer-retire it via [retire] when any
     * `renderer.render` call may have queued GPU work referencing [destCubemap], and destroy it
     * immediately via [destroyImmediately] only when no render call ran.
     */
    inline fun <T : Any> cleanupFailedPrefilterTarget(
        destCubemap: T,
        renderSubmitted: Boolean,
        retire: (T) -> Unit,
        destroyImmediately: (T) -> Unit,
    ) {
        if (renderSubmitted) {
            retire(destCubemap)
        } else {
            destroyImmediately(destCubemap)
        }
    }
}

/**
 * Ready local reflection probe output returned by [LocalProbeCapturePass.stepAndRender].
 *
 * Pairs the ready GGX-prefiltered (or hardware-mipped fallback) specular [texture] with the
 * optional 27-float 3-band diffuse irradiance [shIrradiance] derived asynchronously from the
 * probe's captured radiance (`null` while readback is still in flight or unsupported).
 */
class LocalProbeReady(
    val texture: Texture,
    val shIrradiance: FloatArray?,
)

/**
 * Amortized local reflection probe cubemap capture pass.
 *
 * Renders the smallest camera-enclosing non-mirror reflection probe (`!probe.isMirror`) into a
 * double-buffered 64x64 7-mip `SAMPLER_CUBEMAP` (`R11F_G11F_B10F` with `RGBA8` fallback via
 * [Texture.isTextureFormatMipmappable]) at most one [Texture.CubemapFace] per frame. Once face 6
 * finishes, generates the base box mip chain via [Texture.generateMipmaps] (backed by
 * [Texture.Usage.GEN_MIPMAPPABLE]), schedules a non-blocking asynchronous 2x2 mip-5 readback to
 * derive indoor 3-band diffuse SH irradiance via [DynamicSH.projectCubemapMip], and amortizes
 * GPU GGX prefiltering across 7 subsequent frames at 1 mip level (6 face passes and at most 6
 * cached `RenderTarget` handles) per frame. Falls back safely to the hardware-mipped source
 * cubemap if the prefilter material is unavailable or fails, promotes the ready cubemap into an
 * LRU cache of up to 4 static probe cubemaps keyed by `localId`, and retires replaced/evicted/
 * temporary cubemaps through [FilamentTextureDestroyer] AFTER [IndirectLightManager] has switched
 * to the new texture.
 *
 * All methods MUST run strictly on the Filament render thread between `Renderer.beginFrame` and
 * `Renderer.endFrame`.
 */
class LocalProbeCapturePass(
    private val engine: Engine,
    scene: Scene,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
    private val prefilterMaterialProvider: () -> Material? = { null },
) {
    private class PrefilterResources(
        val scene: Scene,
        val cameraEntity: Int,
        val view: View,
        val vertexBuffer: VertexBuffer,
        val indexBuffer: IndexBuffer,
        val quadEntity: Int,
        val sampler: TextureSampler,
    )

    private class PrefilterStagingState(
        val probeLocalId: Long,
        val sourceCubemap: Texture,
        val destCubemap: Texture,
        val material: Material,
        val materialInstance: MaterialInstance,
        val renderableInstance: Int,
        var activeLevel: Int = -1,
        var activeLevelTargets: Array<RenderTarget?>? = null,
        var renderSubmitted: Boolean = false,
    )

    private class AsyncShReadbackJob(
        val probeLocalId: Long,
        val generation: Long,
        val isFloatFormat: Boolean,
        val faceSize: Int,
        val faceBuffers: Array<ByteBuffer>,
        val remainingFaces: AtomicInteger = AtomicInteger(LocalProbeCaptureScheduler.FACE_COUNT),
        val cancelled: AtomicBoolean = AtomicBoolean(false),
    )

    private class CompletedShResult(
        val probeLocalId: Long,
        val generation: Long,
        val shIrradiance: FloatArray,
    )

    private val cameraEntity: Int = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val view: View = engine.createView()
    private val scheduler = LocalProbeCaptureScheduler<Texture>(
        maxCachedStaticProbes = MAX_CACHED_PROBES,
        prefilterMipLevels = CUBEMAP_LEVELS,
    )

    private var depthTexture: Texture? = null
    private var stagingCubemap: Texture? = null
    private var activeFaceRenderTarget: RenderTarget? = null
    private var resolvedColorFormat: Texture.InternalFormat? = null
    private var prefilterResources: PrefilterResources? = null
    private var prefilterInitFailed: Boolean = false
    private var prefilterStaging: PrefilterStagingState? = null
    private var shReadbackUnsupported: Boolean = false
    private var shReadbackGeneration: Long = 0L
    private var activeShReadbackJob: AsyncShReadbackJob? = null
    private val completedShQueue = ConcurrentLinkedQueue<CompletedShResult>()
    private val pendingShByProbe = HashMap<Long, FloatArray>()
    private val readyShByTexture = IdentityHashMap<Texture, FloatArray>()
    private val directReadbackExecutor = Executor { runnable -> runnable.run() }

    /** Number of ready probe cubemaps currently retained in the LRU cache. */
    val cachedProbeCount: Int get() = scheduler.cachedCount

    /** True when any GPU staging or cached cubemap/depth resource is currently allocated. */
    val hasAllocatedTargets: Boolean
        get() = depthTexture != null ||
            stagingCubemap != null ||
            activeFaceRenderTarget != null ||
            prefilterStaging != null ||
            scheduler.cachedCount > 0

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

    /** Ready 27-float local SH irradiance for [probeLocalId], or `null` if unavailable. */
    fun readyShFor(probeLocalId: Long): FloatArray? {
        val readyTexture = scheduler.readyTextureFor(probeLocalId) ?: return null
        return readyShByTexture[readyTexture]
    }

    private fun retireTexture(texture: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.enqueue(texture)
        } else {
            engine.destroyTexture(texture)
        }
    }

    private fun destroyTextureImmediately(texture: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.destroyImmediately(texture)
        } else {
            engine.destroyTexture(texture)
        }
    }

    private fun selectColorFormat(): Texture.InternalFormat {
        resolvedColorFormat?.let { return it }
        val format = selectOffscreenHdrColorFormat(engine)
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

    private fun allocateCubemap(): Texture? {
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

    private fun ensurePrefilterResources(material: Material): PrefilterResources? {
        prefilterResources?.let { return it }
        if (prefilterInitFailed) return null
        var createdScene: Scene? = null
        var createdCamEntity = 0
        var createdView: View? = null
        var createdVb: VertexBuffer? = null
        var createdIb: IndexBuffer? = null
        var createdQuadEntity = 0
        return try {
            val pScene = engine.createScene().also { createdScene = it }
            val pCamEntity = EntityManager.get().create().also { createdCamEntity = it }
            val pCam = engine.createCamera(pCamEntity)
            val pView = engine.createView().also { createdView = it }
            pView.scene = pScene
            pView.camera = pCam
            pView.isPostProcessingEnabled = false
            pView.isShadowingEnabled = false
            pView.isScreenSpaceRefractionEnabled = false
            pView.antiAliasing = View.AntiAliasing.NONE
            pView.dithering = View.Dithering.NONE
            pView.isFrustumCullingEnabled = false

            // Single device-space fullscreen triangle covering NDC [-1, 1]^2 with zero diagonal seam.
            val verts = floatArrayOf(
                -1f, -1f, 0f,
                3f, -1f, 0f,
                -1f, 3f, 0f,
            )
            val vb = VertexBuffer.Builder()
                .bufferCount(1)
                .vertexCount(3)
                .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
                .build(engine)
                .also { createdVb = it }
            val vd = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).apply {
                for (v in verts) putFloat(v)
                flip()
            }
            vb.setBufferAt(engine, 0, vd)

            val ib = IndexBuffer.Builder()
                .indexCount(3)
                .bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine)
                .also { createdIb = it }
            val id = ByteBuffer.allocateDirect(3 * 2).order(ByteOrder.nativeOrder()).apply {
                putShort(0)
                putShort(1)
                putShort(2)
                flip()
            }
            ib.setBuffer(engine, id)

            val quadEntity = EntityManager.get().create().also { createdQuadEntity = it }
            RenderableManager.Builder(1)
                .boundingBox(Box(0f, 0f, 0f, 2f, 2f, 2f))
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, 3)
                .material(0, material.defaultInstance)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .build(engine, quadEntity)
            pScene.addEntity(quadEntity)

            val sampler = TextureSampler(
                TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
                TextureSampler.MagFilter.LINEAR,
                TextureSampler.WrapMode.CLAMP_TO_EDGE,
            )
            PrefilterResources(
                scene = pScene,
                cameraEntity = pCamEntity,
                view = pView,
                vertexBuffer = vb,
                indexBuffer = ib,
                quadEntity = quadEntity,
                sampler = sampler,
            ).also { prefilterResources = it }
        } catch (_: Exception) {
            prefilterInitFailed = true
            if (createdQuadEntity != 0) {
                createdScene?.remove(createdQuadEntity)
                engine.destroyEntity(createdQuadEntity)
                EntityManager.get().destroy(createdQuadEntity)
            }
            createdVb?.let { engine.destroyVertexBuffer(it) }
            createdIb?.let { engine.destroyIndexBuffer(it) }
            createdView?.let { engine.destroyView(it) }
            if (createdCamEntity != 0) {
                engine.destroyCameraComponent(createdCamEntity)
                EntityManager.get().destroy(createdCamEntity)
            }
            createdScene?.let { engine.destroyScene(it) }
            null
        }
    }

    private fun destroyPrefilterResources() {
        val res = prefilterResources ?: return
        prefilterResources = null
        res.view.renderTarget = null
        res.scene.remove(res.quadEntity)
        engine.destroyEntity(res.quadEntity)
        EntityManager.get().destroy(res.quadEntity)
        engine.destroyVertexBuffer(res.vertexBuffer)
        engine.destroyIndexBuffer(res.indexBuffer)
        engine.destroyView(res.view)
        engine.destroyCameraComponent(res.cameraEntity)
        EntityManager.get().destroy(res.cameraEntity)
        engine.destroyScene(res.scene)
    }

    /**
     * Allocate the staging destination cubemap and [MaterialInstance] once when amortized GGX
     * prefiltering begins. Subsequent frames render 1 mip level (6 faces) per frame via
     * [renderPrefilterMipLevel] using per-level cached [RenderTarget]s.
     */
    private fun beginPrefilterStaging(
        probeLocalId: Long,
        sourceCubemap: Texture,
    ): PrefilterStagingState? {
        val material = prefilterMaterialProvider() ?: return null
        val resources = ensurePrefilterResources(material) ?: return null
        val destCubemap = allocateCubemap() ?: return null
        val rm = engine.renderableManager
        val renderableInstance = rm.getInstance(resources.quadEntity)
        if (renderableInstance == 0) {
            destroyTextureImmediately(destCubemap)
            return null
        }

        val mi = try {
            material.createInstance()
        } catch (_: Exception) {
            destroyTextureImmediately(destCubemap)
            return null
        }

        return try {
            mi.setParameter("uSourceCubemap", sourceCubemap, resources.sampler)
            mi.setParameter("uSourceResolution", CUBEMAP_SIZE.toFloat())
            mi.setParameter("uMaxMipLevel", (CUBEMAP_LEVELS - 1).toFloat())
            rm.setMaterialInstanceAt(renderableInstance, 0, mi)
            PrefilterStagingState(
                probeLocalId = probeLocalId,
                sourceCubemap = sourceCubemap,
                destCubemap = destCubemap,
                material = material,
                materialInstance = mi,
                renderableInstance = renderableInstance,
            ).also { prefilterStaging = it }
        } catch (_: Exception) {
            rm.setMaterialInstanceAt(renderableInstance, 0, material.defaultInstance)
            engine.destroyMaterialInstance(mi)
            destroyTextureImmediately(destCubemap)
            null
        }
    }

    private fun destroyPrefilterLevelTargets(state: PrefilterStagingState) {
        prefilterResources?.view?.renderTarget = null
        val targets = state.activeLevelTargets
        if (targets != null) {
            for (i in targets.indices) {
                targets[i]?.let { engine.destroyRenderTarget(it) }
                targets[i] = null
            }
        }
        state.activeLevelTargets = null
        state.activeLevel = -1
    }

    private fun ensurePrefilterLevelTargets(
        state: PrefilterStagingState,
        level: Int,
    ): Array<RenderTarget?> {
        val existing = state.activeLevelTargets
        if (existing != null && state.activeLevel == level) {
            return existing
        }
        destroyPrefilterLevelTargets(state)
        val targets = arrayOfNulls<RenderTarget>(CUBEMAP_FACES.size)
        state.activeLevelTargets = targets
        state.activeLevel = level
        for (faceIndex in CUBEMAP_FACES.indices) {
            val face = CUBEMAP_FACES[faceIndex]
            targets[faceIndex] = RenderTarget.Builder()
                .texture(RenderTarget.AttachmentPoint.COLOR0, state.destCubemap)
                .mipLevel(RenderTarget.AttachmentPoint.COLOR0, level)
                .layer(RenderTarget.AttachmentPoint.COLOR0, face.ordinal)
                .build(engine)
        }
        return targets
    }

    /**
     * Render all 6 faces of a single GGX prefilter [level] (`0..6`) for [state] — at most 6 GPU
     * render passes and at most 6 cached [RenderTarget] handles in this frame.
     */
    private fun renderPrefilterMipLevel(
        renderer: Renderer,
        state: PrefilterStagingState,
        level: Int,
    ): Boolean {
        val resources = prefilterResources ?: return false
        return try {
            val levelSize = DynamicCubemap.mipSizeForLevel(CUBEMAP_SIZE, level)
            val roughness = DynamicCubemap.ggxPerceptualRoughnessForLevel(level, CUBEMAP_LEVELS)
            val sampleCount = DynamicCubemap.ggxSampleCountForLevel(level)
            state.materialInstance.setParameter("uRoughness", roughness)
            state.materialInstance.setParameter("uSampleCount", sampleCount.toFloat())
            state.materialInstance.setParameter("uMipLevel", level.toFloat())
            resources.view.viewport = Viewport(0, 0, levelSize, levelSize)

            val levelTargets = ensurePrefilterLevelTargets(state, level)
            for (faceIndex in CUBEMAP_FACES.indices) {
                val target = levelTargets[faceIndex] ?: return false
                state.materialInstance.setParameter("uFaceIndex", faceIndex.toFloat())
                resources.view.renderTarget = target
                state.renderSubmitted = true
                renderer.render(resources.view)
            }
            resources.view.renderTarget = null
            destroyPrefilterLevelTargets(state)
            true
        } catch (_: Exception) {
            destroyPrefilterLevelTargets(state)
            false
        }
    }

    private fun releasePrefilterStagingHandle(state: PrefilterStagingState) {
        destroyPrefilterLevelTargets(state)
        val rm = engine.renderableManager
        if (state.renderableInstance != 0) {
            rm.setMaterialInstanceAt(state.renderableInstance, 0, state.material.defaultInstance)
        }
        engine.destroyMaterialInstance(state.materialInstance)
    }

    private fun abortPrefilterStaging() {
        val state = prefilterStaging ?: return
        prefilterStaging = null
        releasePrefilterStagingHandle(state)
        LocalProbeTextureLifecycle.abortPrefilterStaging(
            source = state.sourceCubemap,
            dest = state.destCubemap,
            destRenderSubmitted = state.renderSubmitted,
            retire = ::retireTexture,
            destroyImmediately = ::destroyTextureImmediately,
        )
    }

    private fun cancelPendingShReadback() {
        activeShReadbackJob?.cancelled?.set(true)
        activeShReadbackJob = null
        shReadbackGeneration++
    }

    /**
     * Enqueues 6 tiny non-blocking asynchronous GPU pixel readbacks (2x2 texels per face from
     * [sourceCubemap] mip 5) so indoor 3-band SH irradiance is computed on the driver callback
     * without stalling the Filament render thread. Falls back cleanly to outdoor sky SH if
     * readback is unsupported or fails.
     */
    private fun enqueueAsyncShReadback(
        renderer: Renderer,
        probeLocalId: Long,
        sourceCubemap: Texture,
    ) {
        if (shReadbackUnsupported) return
        cancelPendingShReadback()
        val generation = shReadbackGeneration
        val isFloat = selectColorFormat() != Texture.InternalFormat.RGBA8
        val bytesPerPixel = if (isFloat) 16 else 4
        val faceByteSize = SH_READBACK_SIZE * SH_READBACK_SIZE * bytesPerPixel
        val faceBuffers = Array(CUBEMAP_FACES.size) {
            ByteBuffer.allocateDirect(faceByteSize).order(ByteOrder.nativeOrder())
        }
        val job = AsyncShReadbackJob(
            probeLocalId = probeLocalId,
            generation = generation,
            isFloatFormat = isFloat,
            faceSize = SH_READBACK_SIZE,
            faceBuffers = faceBuffers,
        )
        activeShReadbackJob = job
        val pixelType = if (isFloat) Texture.Type.FLOAT else Texture.Type.UBYTE

        for (faceIndex in CUBEMAP_FACES.indices) {
            val face = CUBEMAP_FACES[faceIndex]
            val target = try {
                RenderTarget.Builder()
                    .texture(RenderTarget.AttachmentPoint.COLOR0, sourceCubemap)
                    .mipLevel(RenderTarget.AttachmentPoint.COLOR0, SH_READBACK_MIP_LEVEL)
                    .layer(RenderTarget.AttachmentPoint.COLOR0, face.ordinal)
                    .build(engine)
            } catch (_: Exception) {
                job.cancelled.set(true)
                activeShReadbackJob = null
                return
            }
            try {
                renderer.readRenderTargetPixels(
                    renderTarget = target,
                    xOffset = 0,
                    yOffset = 0,
                    width = SH_READBACK_SIZE,
                    height = SH_READBACK_SIZE,
                    buffer = faceBuffers[faceIndex],
                    format = Texture.Format.RGBA,
                    type = pixelType,
                    callbackExecutor = directReadbackExecutor,
                    onComplete = Runnable {
                        onShReadbackFaceCompleted(job)
                    },
                )
            } catch (_: Exception) {
                engine.destroyRenderTarget(target)
                job.cancelled.set(true)
                activeShReadbackJob = null
                shReadbackUnsupported = true
                return
            }
            engine.destroyRenderTarget(target)
        }
    }

    private fun onShReadbackFaceCompleted(job: AsyncShReadbackJob) {
        if (job.cancelled.get()) return
        if (job.remainingFaces.decrementAndGet() != 0) return
        if (job.cancelled.get()) return

        val sh = if (job.isFloatFormat) {
            val floatFaces = Array(CUBEMAP_FACES.size) { face ->
                val buf = job.faceBuffers[face].duplicate().order(ByteOrder.nativeOrder())
                buf.rewind()
                val floats = FloatArray(job.faceSize * job.faceSize * 4)
                for (i in floats.indices) {
                    floats[i] = buf.float
                }
                floats
            }
            DynamicSH.projectCubemapMip(faceSize = job.faceSize, facesLinear = floatFaces, stride = 4)
        } else {
            val byteFaces = Array(CUBEMAP_FACES.size) { face ->
                val buf = job.faceBuffers[face].duplicate()
                buf.rewind()
                val bytes = ByteArray(job.faceSize * job.faceSize * 4)
                buf.get(bytes)
                bytes
            }
            DynamicSH.projectCubemapMipRgba8(faceSize = job.faceSize, facesRgbaBytes = byteFaces)
        }

        if (sh != null && !job.cancelled.get()) {
            val _ = completedShQueue.offer(
                CompletedShResult(
                    probeLocalId = job.probeLocalId,
                    generation = job.generation,
                    shIrradiance = sh,
                ),
            )
        }
    }

    private fun drainCompletedSh() {
        while (true) {
            val completed = completedShQueue.poll() ?: break
            if (completed.generation != shReadbackGeneration) continue
            pendingShByProbe[completed.probeLocalId] = completed.shIrradiance
            val readyTex = scheduler.readyTextureFor(completed.probeLocalId)
            if (readyTex != null) {
                readyShByTexture[readyTex] = completed.shIrradiance
            }
        }
    }

    private fun attachPendingSh(probeLocalId: Long, promotedTexture: Texture) {
        val sh = pendingShByProbe.remove(probeLocalId)
        if (sh != null) {
            readyShByTexture[promotedTexture] = sh
        }
    }

    private fun readyResultFor(texture: Texture?): LocalProbeReady? {
        if (texture == null) return null
        return LocalProbeReady(texture = texture, shIrradiance = readyShByTexture[texture])
    }

    private fun destroyFaceRenderTarget() {
        view.renderTarget = null
        activeFaceRenderTarget?.let { engine.destroyRenderTarget(it) }
        activeFaceRenderTarget = null
    }

    private fun destroyStaging() {
        destroyFaceRenderTarget()
        stagingCubemap?.let { retireTexture(it) }
        stagingCubemap = null
    }

    /**
     * Advance local reflection probe capture/prefiltering by at most one cubemap face (during
     * capture) or one GGX prefilter mip level (6 face passes during prefiltering) on the current
     * frame, and return the currently ready local cubemap texture + optional 3-band SH irradiance
     * for [probeLocalId] (or `null` when outdoors or before the initial capture + prefilter completes).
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
    ): LocalProbeReady? {
        drainCompletedSh()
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
                if (scheduler.stagingProbeLocalId == null) {
                    if (stagingCubemap != null) destroyStaging()
                    if (prefilterStaging != null) abortPrefilterStaging()
                }
                return readyResultFor(action.readyTexture)
            }

            is LocalProbeCaptureScheduler.StepAction.CaptureFace -> {
                if (prefilterStaging != null) {
                    abortPrefilterStaging()
                }
                val center = probeCenter ?: return readyResultFor(action.currentReadyTexture)
                val params = probe ?: return readyResultFor(action.currentReadyTexture)
                if (action.isFirstFace || stagingCubemap == null) {
                    destroyStaging()
                    stagingCubemap = allocateCubemap()
                }
                val cubemap = stagingCubemap ?: return readyResultFor(action.currentReadyTexture)
                val depth = ensureDepthTexture() ?: return readyResultFor(action.currentReadyTexture)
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
                    return readyResultFor(action.currentReadyTexture)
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
                    enqueueAsyncShReadback(renderer, action.probeLocalId, cubemap)
                    val prefilterState = beginPrefilterStaging(action.probeLocalId, cubemap)
                    if (prefilterState != null) {
                        val _ = scheduler.onFaceRendered(
                            probeLocalId = action.probeLocalId,
                            faceIndex = action.faceIndex,
                            promotedTexture = null,
                        )
                        return readyResultFor(action.currentReadyTexture)
                    }
                    // Fallback: GGX prefilter material unavailable -> promote hardware-mipped source immediately.
                    val _ = scheduler.onFaceRendered(
                        probeLocalId = action.probeLocalId,
                        faceIndex = action.faceIndex,
                        promotedTexture = cubemap,
                    )
                    attachPendingSh(action.probeLocalId, cubemap)
                    return readyResultFor(scheduler.readyTextureFor(action.probeLocalId))
                } else {
                    val _ = scheduler.onFaceRendered(
                        probeLocalId = action.probeLocalId,
                        faceIndex = action.faceIndex,
                        promotedTexture = null,
                    )
                    return readyResultFor(action.currentReadyTexture)
                }
            }

            is LocalProbeCaptureScheduler.StepAction.PrefilterMip -> {
                val state = prefilterStaging
                if (state == null || state.probeLocalId != action.probeLocalId) {
                    abortPrefilterStaging()
                    return readyResultFor(action.currentReadyTexture)
                }
                val ok = renderPrefilterMipLevel(renderer, state, action.mipLevel)
                if (!ok) {
                    prefilterStaging = null
                    releasePrefilterStagingHandle(state)
                    LocalProbeTextureLifecycle.cleanupFailedPrefilterTarget(
                        destCubemap = state.destCubemap,
                        renderSubmitted = state.renderSubmitted,
                        retire = ::retireTexture,
                        destroyImmediately = ::destroyTextureImmediately,
                    )
                    val _ = scheduler.onPrefilterFallback(action.probeLocalId, state.sourceCubemap)
                    attachPendingSh(action.probeLocalId, state.sourceCubemap)
                    return readyResultFor(scheduler.readyTextureFor(action.probeLocalId))
                }

                if (action.isLastMip) {
                    prefilterStaging = null
                    releasePrefilterStagingHandle(state)
                    val promoted = LocalProbeTextureLifecycle.promoteWithOptionalPrefilter(
                        source = state.sourceCubemap,
                        prefiltered = state.destCubemap,
                        retireSource = ::retireTexture,
                    )
                    val _ = scheduler.onPrefilterMipRendered(
                        probeLocalId = action.probeLocalId,
                        mipLevel = action.mipLevel,
                        promotedTexture = promoted,
                    )
                    attachPendingSh(action.probeLocalId, promoted)
                    return readyResultFor(scheduler.readyTextureFor(action.probeLocalId))
                } else {
                    val _ = scheduler.onPrefilterMipRendered(
                        probeLocalId = action.probeLocalId,
                        mipLevel = action.mipLevel,
                        promotedTexture = null,
                    )
                    return readyResultFor(action.currentReadyTexture)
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
     * Enqueue any replaced or LRU-evicted cubemap textures for deferred destruction. Call ONLY
     * AFTER [IndirectLightManager] has switched `scene.indirectLight` away from retired textures.
     */
    fun destroyRetired() {
        val retired = scheduler.drainRetired()
        for (texture in retired) {
            readyShByTexture.remove(texture)
        }
        LocalProbeTextureLifecycle.retireAll(retired, ::retireTexture)
    }

    /**
     * Release all staging, prefilter, depth, and cached probe cubemaps to reclaim VRAM when
     * constrained or when dynamic sky IBL is disabled. Call ONLY AFTER [IndirectLightManager] has
     * restored the outdoor sky cubemap (or destroyed `IndirectLight`).
     */
    fun releaseTargets() {
        cancelPendingShReadback()
        completedShQueue.clear()
        pendingShByProbe.clear()
        readyShByTexture.clear()
        destroyFaceRenderTarget()
        val staging = stagingCubemap
        stagingCubemap = null
        val prefilter = prefilterStaging
        prefilterStaging = null
        if (prefilter != null) {
            releasePrefilterStagingHandle(prefilter)
        }
        val depth = depthTexture
        depthTexture = null
        LocalProbeTextureLifecycle.releaseTargets(
            staging = staging,
            depth = depth,
            cached = scheduler.clearAll(),
            prefilterSource = prefilter?.sourceCubemap,
            prefilterDest = prefilter?.destCubemap,
            retire = ::retireTexture,
        )
    }

    /**
     * Destroy all GPU targets immediately, the offscreen views, prefilter resources, and dedicated
     * cameras. Call AFTER [IndirectLightManager.destroy] so no live `IndirectLight` references a
     * cached cubemap.
     */
    fun destroy() {
        cancelPendingShReadback()
        completedShQueue.clear()
        pendingShByProbe.clear()
        readyShByTexture.clear()
        destroyFaceRenderTarget()
        val staging = stagingCubemap
        stagingCubemap = null
        val prefilter = prefilterStaging
        prefilterStaging = null
        if (prefilter != null) {
            releasePrefilterStagingHandle(prefilter)
        }
        val depth = depthTexture
        depthTexture = null
        LocalProbeTextureLifecycle.destroyImmediatelyAll(
            staging = staging,
            depth = depth,
            cached = scheduler.clearAll(),
            prefilterSource = prefilter?.sourceCubemap,
            prefilterDest = prefilter?.destCubemap,
            destroyImmediately = ::destroyTextureImmediately,
        )
        destroyPrefilterResources()
        engine.destroyView(view)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
    }

    companion object {
        const val CUBEMAP_SIZE: Int = 64
        const val CUBEMAP_LEVELS: Int = 7
        const val MAX_CACHED_PROBES: Int = LocalProbeCaptureScheduler.MAX_CACHED_STATIC_PROBES
        private const val SH_READBACK_MIP_LEVEL: Int = 5
        private const val SH_READBACK_SIZE: Int = 2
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
