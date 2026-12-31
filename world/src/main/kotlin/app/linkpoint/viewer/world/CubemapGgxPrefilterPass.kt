package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import com.google.android.filament.Box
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
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Pure-Kotlin post-frame retirement queue for Filament [RenderTarget]s and [MaterialInstance]s
 * submitted inside `Renderer.beginFrame`..`Renderer.endFrame` by pre-view offscreen passes.
 *
 * Destroying a `RenderTarget` or `MaterialInstance` while draw commands referencing it are still
 * queued in the active frame invalidates its native descriptor-set handle (`4294967295` / `nullid`)
 * before `Renderer.endFrame` flushes the render passes. Enqueueing submitted handles here guarantees
 * destruction happens strictly after `Renderer.endFrame` via [onFrameCompleted], or during teardown
 * via [flushAll].
 */
internal class PreViewPassDeferredResourceQueue<RT : Any, MI : Any>(
    private val destroyRenderTarget: (RT) -> Unit,
    private val destroyMaterialInstance: (MI) -> Unit,
) {
    private val pendingRenderTargets = ArrayDeque<RT>()
    private val pendingMaterialInstances = ArrayDeque<MI>()

    val pendingRenderTargetCount: Int
        get() = pendingRenderTargets.size

    val pendingMaterialInstanceCount: Int
        get() = pendingMaterialInstances.size

    fun enqueueRenderTarget(target: RT) {
        pendingRenderTargets.addLast(target)
    }

    fun enqueueMaterialInstance(materialInstance: MI) {
        pendingMaterialInstances.addLast(materialInstance)
    }

    fun forEachPendingMaterialInstance(action: (MI) -> Unit) {
        for (mi in pendingMaterialInstances) {
            action(mi)
        }
    }

    /** Destroy all resources submitted in the completed frame. Call strictly after `Renderer.endFrame`. */
    fun onFrameCompleted() {
        drainQueues()
    }

    /** Destroy all queued resources immediately during pass teardown or material unload. */
    fun flushAll() {
        drainQueues()
    }

    private fun drainQueues() {
        while (pendingRenderTargets.isNotEmpty()) {
            destroyRenderTarget(pendingRenderTargets.removeFirst())
        }
        while (pendingMaterialInstances.isNotEmpty()) {
            destroyMaterialInstance(pendingMaterialInstances.removeFirst())
        }
    }
}

/**
 * Pure-Kotlin lifecycle container for [CubemapGgxPrefilterPass]'s shared fullscreen-triangle
 * resources. Detaching live resources via [retireLive] queues them for post-frame destruction via
 * [drainRetired] so active command buffers never reference destroyed views, entities, or buffers,
 * while [destroyAll] tears down both live and retired instances during synchronized shutdown.
 */
internal class PrefilterResourceLifecycle<R : Any> {
    var live: R? = null
        private set

    private val retired = ArrayDeque<R>()

    val retiredCount: Int
        get() = retired.size

    val residentCount: Int
        get() = (if (live != null) 1 else 0) + retired.size

    fun setLive(resource: R) {
        live = resource
    }

    /** Detach [live] and queue it for post-frame destruction without destroying it synchronously. */
    fun retireLive() {
        val current = live ?: return
        live = null
        retired.addLast(current)
    }

    /** Visit [live] (if present) and every queued retired resource. */
    fun forEachResident(action: (R) -> Unit) {
        live?.let(action)
        for (res in retired) {
            action(res)
        }
    }

    /** Destroy all queued retired resources after `Renderer.endFrame()` or `engine.flushAndWait()`. */
    fun drainRetired(destroy: (R) -> Unit) {
        while (retired.isNotEmpty()) {
            destroy(retired.removeFirst())
        }
    }

    /** Destroy both [live] and all queued retired resources during full pass teardown. */
    fun destroyAll(destroy: (R) -> Unit) {
        val current = live
        live = null
        if (current != null) {
            destroy(current)
        }
        drainRetired(destroy)
    }
}

/**
 * Pure-Kotlin collector for native `MaterialInstance` handles (and their parent
 * `Material.defaultInstance` handles) held by live/retired prefilter resources, active sessions,
 * and pending deferred queues so `Materials.reclaimUnusedRetired()` keeps `probe_ggx_prefilter`
 * pinned until deferred handles drain.
 */
internal fun <R : Any, MI : Any> collectPrefilterActiveMaterialHandles(
    resourceLifecycle: PrefilterResourceLifecycle<R>,
    activeSessionMaterialInstances: Iterable<MI>,
    activeSessionDefaultInstanceHandles: Iterable<Long>,
    deferredQueue: PreViewPassDeferredResourceQueue<*, MI>,
    out: MutableSet<Long>,
    quadEntityOf: (R) -> Int,
    instanceOf: (Int) -> Int,
    primitiveCountOf: (Int) -> Int,
    materialInstanceAt: (Int, Int) -> MI?,
    materialNativeObjectOf: (MI) -> Long,
    defaultInstanceNativeObjectOf: (MI) -> Long,
) {
    fun recordInstance(mi: MI?) {
        if (mi == null) return
        val handle = materialNativeObjectOf(mi)
        if (handle != 0L) {
            val _ = out.add(handle)
        }
        val defaultHandle = defaultInstanceNativeObjectOf(mi)
        if (defaultHandle != 0L) {
            val _ = out.add(defaultHandle)
        }
    }

    resourceLifecycle.forEachResident { res ->
        val ri = instanceOf(quadEntityOf(res))
        if (ri != 0) {
            val primCount = primitiveCountOf(ri)
            for (i in 0 until primCount) {
                recordInstance(materialInstanceAt(ri, i))
            }
        }
    }
    for (mi in activeSessionMaterialInstances) {
        recordInstance(mi)
    }
    for (defaultHandle in activeSessionDefaultInstanceHandles) {
        if (defaultHandle != 0L) {
            val _ = out.add(defaultHandle)
        }
    }
    deferredQueue.forEachPendingMaterialInstance { mi ->
        recordInstance(mi)
    }
}

/**
 * Shared Filament GPU GGX cubemap roughness prefilter pass backed by `materials/probe_ggx_prefilter.mat`.
 *
 * Renders mip levels `0 until levels` across all 6 cubemap faces from a box-mipped source cubemap
 * into a freshly allocated destination cubemap using [DynamicCubemap]'s perceptual-roughness
 * mapping (`roughness = level / (levels - 1)`) and Hammersley sample counts.
 *
 * Shared by both [LocalProbeCapturePass] (local reflection probes) and [ReflectionsManager]
 * (dynamic sky IBL cubemaps) so they reuse one fullscreen-triangle scene/view/buffer setup.
 *
 * All methods MUST run strictly on the Filament render thread, [prefilter] and [renderMipLevel]
 * MUST be called between `Renderer.beginFrame` and `Renderer.endFrame`, and [onFrameCompleted]
 * MUST be called strictly after `Renderer.endFrame` to retire submitted `RenderTarget`s and
 * `MaterialInstance`s.
 */
class CubemapGgxPrefilterPass(
    private val engine: Engine,
    private val materialProvider: () -> Material?,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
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

    class PrefilterSession(
        val destCubemap: Texture,
        val material: Material,
        val faceMaterialInstances: Array<MaterialInstance>,
        val size: Int,
        val levels: Int,
        var activeLevel: Int = -1,
        var activeLevelTargets: Array<RenderTarget?>? = null,
        var renderSubmitted: Boolean = false,
        var finished: Boolean = false,
    )

    private val resourceLifecycle = PrefilterResourceLifecycle<PrefilterResources>()
    private var initFailed: Boolean = false
    private val activeSessions: MutableSet<PrefilterSession> = Collections.newSetFromMap(IdentityHashMap())
    private val deferredResources = PreViewPassDeferredResourceQueue<RenderTarget, MaterialInstance>(
        destroyRenderTarget = { engine.destroyRenderTarget(it) },
        destroyMaterialInstance = { mi ->
            if (safeMaterialNativeObject(mi) != 0L) {
                engine.destroyMaterialInstance(mi)
            }
        },
    )

    /** True when the prefilter material is loaded and fullscreen-pass initialization has not failed. */
    val isAvailable: Boolean
        get() = !initFailed && materialProvider() != null

    /** Resident GPU vertex/index buffer bytes for live and queued retired fullscreen prefilter triangles. */
    val estimatedGeometryBytes: Long
        get() = resourceLifecycle.residentCount.toLong() * FULLSCREEN_TRIANGLE_GEOMETRY_BYTES

    /**
     * Retires queued [PrefilterResources], `RenderTarget`s, and `MaterialInstance`s that were
     * submitted during the completed frame. Call strictly after `Renderer.endFrame()` on the
     * Filament render thread.
     */
    fun onFrameCompleted() {
        flushDeferredResources()
    }

    /**
     * Destroy all queued retired [PrefilterResources] and drain deferred `RenderTarget` and
     * `MaterialInstance` handles. Call strictly after `Renderer.endFrame()` or a completed
     * `engine.flushAndWait()` on the Filament render thread.
     */
    fun flushDeferredResources() {
        resourceLifecycle.drainRetired(::destroyPrefilterResources)
        deferredResources.onFrameCompleted()
    }

    /**
     * Record native `MaterialInstance` handles (and parent `Material.defaultInstance` handles)
     * referenced by live or retired [PrefilterResources], active [PrefilterSession]s, and pending
     * [deferredResources] so `Materials.reclaimUnusedRetired()` keeps `probe_ggx_prefilter` pinned
     * until deferred handles drain.
     */
    fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
        val sessionInstances = ArrayList<MaterialInstance>()
        val sessionDefaultHandles = ArrayList<Long>()
        for (session in activeSessions) {
            for (mi in session.faceMaterialInstances) {
                val _ = sessionInstances.add(mi)
            }
            val defaultHandle = try {
                safeMaterialNativeObject(session.material.defaultInstance)
            } catch (_: IllegalStateException) {
                0L
            }
            if (defaultHandle != 0L) {
                val _ = sessionDefaultHandles.add(defaultHandle)
            }
        }
        collectPrefilterActiveMaterialHandles(
            resourceLifecycle = resourceLifecycle,
            activeSessionMaterialInstances = sessionInstances,
            activeSessionDefaultInstanceHandles = sessionDefaultHandles,
            deferredQueue = deferredResources,
            out = out,
            quadEntityOf = { it.quadEntity },
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialInstanceAt = rm::getMaterialInstanceAt,
            materialNativeObjectOf = ::safeMaterialNativeObject,
            defaultInstanceNativeObjectOf = { mi ->
                try {
                    safeMaterialNativeObject(mi.material.defaultInstance)
                } catch (_: IllegalStateException) {
                    0L
                }
            },
        )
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

    private fun ensureResources(material: Material): PrefilterResources? {
        resourceLifecycle.live?.let { return it }
        if (initFailed) return null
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
                for (v in verts) {
                    val _ = putFloat(v)
                }
                val _ = flip()
            }
            vb.setBufferAt(engine, 0, vd)

            val ib = IndexBuffer.Builder()
                .indexCount(3)
                .bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine)
                .also { createdIb = it }
            val id = ByteBuffer.allocateDirect(3 * 2).order(ByteOrder.nativeOrder()).apply {
                val _ = putShort(0)
                val _ = putShort(1)
                val _ = putShort(2)
                val _ = flip()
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
            ).also { resourceLifecycle.setLive(it) }
        } catch (_: Exception) {
            initFailed = true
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

    /**
     * Render a GGX roughness-prefiltered cubemap from [sourceCubemap] (whose box mip chain has
     * already been generated via [Texture.generateMipmaps]). Populates mip 0 (direct copy) and
     * mips `1 until levels` using [DynamicCubemap]'s GGX roughness mapping.
     *
     * Returns `null` if the prefilter material is unavailable or any GPU step fails; any failed
     * destination cubemap is cleaned up via [LocalProbeTextureLifecycle.cleanupFailedPrefilterTarget].
     */
    fun prefilter(
        renderer: Renderer,
        sourceCubemap: Texture,
        size: Int,
        levels: Int,
        format: Texture.InternalFormat,
        usage: Int = OUTPUT_CUBEMAP_USAGE,
        allocateDestination: (() -> Texture?)? = null,
    ): Texture? {
        val material = materialProvider() ?: return null
        val res = ensureResources(material) ?: return null
        val destCubemap = if (allocateDestination != null) {
            allocateDestination()
        } else {
            try {
                Texture.Builder()
                    .width(size)
                    .height(size)
                    .levels(levels)
                    .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                    .format(format)
                    .usage(usage)
                    .build(engine)
            } catch (_: Exception) {
                null
            }
        } ?: return null

        val rm = engine.renderableManager
        val renderableInstance = rm.getInstance(res.quadEntity)
        if (renderableInstance == 0) {
            destroyTextureImmediately(destCubemap)
            return null
        }

        var activeTarget: RenderTarget? = null
        var activeMaterialInstance: MaterialInstance? = null
        var currentDrawSubmitted = false
        var anyRenderSubmitted = false
        return try {
            for (level in 0 until levels) {
                val levelSize = DynamicCubemap.mipSizeForLevel(size, level)
                val roughness = DynamicCubemap.ggxPerceptualRoughnessForLevel(level, levels)
                val sampleCount = DynamicCubemap.ggxSampleCountForLevel(level)
                res.view.viewport = Viewport(0, 0, levelSize, levelSize)

                for (faceIndex in CUBEMAP_FACES.indices) {
                    val face = CUBEMAP_FACES[faceIndex]
                    currentDrawSubmitted = false
                    val faceMi = material.createInstance()
                    activeMaterialInstance = faceMi
                    faceMi.setParameter("uSourceCubemap", sourceCubemap, res.sampler)
                    faceMi.setParameter("uSourceResolution", size.toFloat())
                    faceMi.setParameter("uMaxMipLevel", (levels - 1).toFloat())
                    faceMi.setParameter("uRoughness", roughness)
                    faceMi.setParameter("uSampleCount", sampleCount.toFloat())
                    faceMi.setParameter("uMipLevel", level.toFloat())
                    faceMi.setParameter("uFaceIndex", faceIndex.toFloat())
                    rm.setMaterialInstanceAt(renderableInstance, 0, faceMi)

                    val target = RenderTarget.Builder()
                        .texture(RenderTarget.AttachmentPoint.COLOR0, destCubemap)
                        .mipLevel(RenderTarget.AttachmentPoint.COLOR0, level)
                        .layer(RenderTarget.AttachmentPoint.COLOR0, face.ordinal)
                        .build(engine)
                    activeTarget = target
                    res.view.renderTarget = target
                    currentDrawSubmitted = true
                    anyRenderSubmitted = true
                    renderer.render(res.view)
                    res.view.renderTarget = null
                    deferredResources.enqueueRenderTarget(target)
                    activeTarget = null
                    deferredResources.enqueueMaterialInstance(faceMi)
                    activeMaterialInstance = null
                }
            }
            destCubemap
        } catch (_: Exception) {
            res.view.renderTarget = null
            activeTarget?.let { target ->
                if (currentDrawSubmitted) {
                    deferredResources.enqueueRenderTarget(target)
                } else {
                    engine.destroyRenderTarget(target)
                }
            }
            activeMaterialInstance?.let { mi ->
                if (currentDrawSubmitted) {
                    deferredResources.enqueueMaterialInstance(mi)
                } else if (safeMaterialNativeObject(mi) != 0L) {
                    engine.destroyMaterialInstance(mi)
                }
            }
            LocalProbeTextureLifecycle.cleanupFailedPrefilterTarget(
                destCubemap = destCubemap,
                renderSubmitted = anyRenderSubmitted,
                retire = ::retireTexture,
                destroyImmediately = ::destroyTextureImmediately,
            )
            null
        } finally {
            res.view.renderTarget = null
            rm.setMaterialInstanceAt(renderableInstance, 0, material.defaultInstance)
        }
    }

    /**
     * Begin an amortized per-mip GGX prefilter session for [sourceCubemap] (whose box mip chain
     * has already been generated via [Texture.generateMipmaps]). Callers advance one mip level per
     * frame via [renderMipLevel] (at most 6 face passes and 6 cached [RenderTarget]s per frame)
     * and MUST release the session's [MaterialInstance]s and any targets via [finishSession].
     *
     * Ownership of [PrefilterSession.destCubemap] transfers to the caller once returned.
     */
    fun beginSession(
        sourceCubemap: Texture,
        size: Int,
        levels: Int,
        format: Texture.InternalFormat,
        usage: Int = OUTPUT_CUBEMAP_USAGE,
        allocateDestination: (() -> Texture?)? = null,
    ): PrefilterSession? {
        val material = materialProvider() ?: return null
        val res = ensureResources(material) ?: return null
        val destCubemap = if (allocateDestination != null) {
            allocateDestination()
        } else {
            try {
                Texture.Builder()
                    .width(size)
                    .height(size)
                    .levels(levels)
                    .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                    .format(format)
                    .usage(usage)
                    .build(engine)
            } catch (_: Exception) {
                null
            }
        } ?: return null

        val renderableInstance = engine.renderableManager.getInstance(res.quadEntity)
        if (renderableInstance == 0) {
            destroyTextureImmediately(destCubemap)
            return null
        }

        val createdInstances = ArrayList<MaterialInstance>(CUBEMAP_FACES.size)
        return try {
            for (faceIndex in CUBEMAP_FACES.indices) {
                val mi = material.createInstance()
                val _ = createdInstances.add(mi)
                mi.setParameter("uSourceCubemap", sourceCubemap, res.sampler)
                mi.setParameter("uSourceResolution", size.toFloat())
                mi.setParameter("uMaxMipLevel", (levels - 1).toFloat())
                mi.setParameter("uFaceIndex", faceIndex.toFloat())
            }
            PrefilterSession(
                destCubemap = destCubemap,
                material = material,
                faceMaterialInstances = createdInstances.toTypedArray(),
                size = size,
                levels = levels,
            ).also { activeSessions.add(it) }
        } catch (_: Exception) {
            for (mi in createdInstances) {
                if (safeMaterialNativeObject(mi) != 0L) {
                    engine.destroyMaterialInstance(mi)
                }
            }
            destroyTextureImmediately(destCubemap)
            null
        }
    }

    private fun destroySessionLevelTargets(
        session: PrefilterSession,
        deferDestruction: Boolean,
    ) {
        resourceLifecycle.live?.view?.renderTarget = null
        val targets = session.activeLevelTargets
        if (targets != null) {
            for (i in targets.indices) {
                targets[i]?.let { target ->
                    if (deferDestruction) {
                        deferredResources.enqueueRenderTarget(target)
                    } else {
                        engine.destroyRenderTarget(target)
                    }
                }
                targets[i] = null
            }
        }
        session.activeLevelTargets = null
        session.activeLevel = -1
    }

    private fun ensureSessionLevelTargets(
        session: PrefilterSession,
        level: Int,
    ): Array<RenderTarget?> {
        val existing = session.activeLevelTargets
        if (existing != null && session.activeLevel == level) {
            return existing
        }
        destroySessionLevelTargets(session, deferDestruction = session.renderSubmitted)
        val targets = arrayOfNulls<RenderTarget>(CUBEMAP_FACES.size)
        session.activeLevelTargets = targets
        session.activeLevel = level
        for (faceIndex in CUBEMAP_FACES.indices) {
            val face = CUBEMAP_FACES[faceIndex]
            targets[faceIndex] = RenderTarget.Builder()
                .texture(RenderTarget.AttachmentPoint.COLOR0, session.destCubemap)
                .mipLevel(RenderTarget.AttachmentPoint.COLOR0, level)
                .layer(RenderTarget.AttachmentPoint.COLOR0, face.ordinal)
                .build(engine)
        }
        return targets
    }

    /**
     * Render all 6 faces of a single GGX prefilter mip [level] (`0 until session.levels`).
     * Uses one dedicated [MaterialInstance] per cubemap face so descriptor-set uniforms are never
     * mutated across draws queued in the same frame, defers [RenderTarget] destruction until
     * [onFrameCompleted], and restores `defaultInstance` on exit.
     */
    fun renderMipLevel(
        renderer: Renderer,
        session: PrefilterSession,
        level: Int,
    ): Boolean {
        if (session.finished) return false
        val res = resourceLifecycle.live ?: return false
        val rm = engine.renderableManager
        val renderableInstance = rm.getInstance(res.quadEntity)
        if (renderableInstance == 0) return false
        var submittedInCall = false
        return try {
            val levelSize = DynamicCubemap.mipSizeForLevel(session.size, level)
            val roughness = DynamicCubemap.ggxPerceptualRoughnessForLevel(level, session.levels)
            val sampleCount = DynamicCubemap.ggxSampleCountForLevel(level)
            res.view.viewport = Viewport(0, 0, levelSize, levelSize)

            val levelTargets = ensureSessionLevelTargets(session, level)
            for (faceIndex in CUBEMAP_FACES.indices) {
                val target = levelTargets[faceIndex] ?: return false
                val faceMi = session.faceMaterialInstances[faceIndex]
                faceMi.setParameter("uRoughness", roughness)
                faceMi.setParameter("uSampleCount", sampleCount.toFloat())
                faceMi.setParameter("uMipLevel", level.toFloat())
                rm.setMaterialInstanceAt(renderableInstance, 0, faceMi)
                res.view.renderTarget = target
                session.renderSubmitted = true
                submittedInCall = true
                renderer.render(res.view)
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            res.view.renderTarget = null
            destroySessionLevelTargets(session, deferDestruction = submittedInCall)
            rm.setMaterialInstanceAt(renderableInstance, 0, session.material.defaultInstance)
        }
    }

    /**
     * Retire the session's per-face [MaterialInstance]s and any remaining per-level [RenderTarget]s.
     * When renders were submitted, destruction is deferred until [onFrameCompleted] (after
     * `Renderer.endFrame`) so queued draw commands never reference a destroyed descriptor set.
     */
    fun finishSession(session: PrefilterSession) {
        if (session.finished) return
        session.finished = true
        activeSessions.remove(session)
        destroySessionLevelTargets(session, deferDestruction = session.renderSubmitted)
        for (mi in session.faceMaterialInstances) {
            if (session.renderSubmitted) {
                deferredResources.enqueueMaterialInstance(mi)
            } else if (safeMaterialNativeObject(mi) != 0L) {
                engine.destroyMaterialInstance(mi)
            }
        }
    }

    /**
     * Finish any active [PrefilterSession]s and queue [PrefilterResources] (including `quadEntity`
     * which holds `probe_ggx_prefilter.defaultInstance`) for deferred retirement in
     * [onFrameCompleted] / [flushDeferredResources] so [Materials] can safely unload
     * `probe_ggx_prefilter` on a runtime tier downgrade without destroying GPU handles mid-frame.
     * Resources are lazily recreated on the next prefilter pass after a tier upgrade reattaches
     * the material.
     */
    fun releaseResources() {
        if (activeSessions.isNotEmpty()) {
            val snapshot = ArrayList(activeSessions)
            for (session in snapshot) {
                finishSession(session)
            }
        }
        resourceLifecycle.retireLive()
    }

    /** Destroy live and queued fullscreen-triangle resources and flush deferred handles. Call after `engine.flushAndWait()` during teardown. */
    fun destroy() {
        if (activeSessions.isNotEmpty()) {
            val snapshot = ArrayList(activeSessions)
            for (session in snapshot) {
                finishSession(session)
            }
        }
        resourceLifecycle.destroyAll(::destroyPrefilterResources)
        deferredResources.flushAll()
    }

    private fun destroyPrefilterResources(res: PrefilterResources) {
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

    companion object {
        /** Fullscreen prefilter triangle: 3 FLOAT3 vertices (36 B) + 3 USHORT indices (6 B). */
        internal const val FULLSCREEN_TRIANGLE_GEOMETRY_BYTES: Long = 3L * 12L + 3L * 2L

        /**
         * Usage flags for GPU GGX prefilter output cubemaps: rendered per-mip via color attachment
         * and sampled by `IndirectLight`, `Skybox`, and water shaders (no CPU `setImage` upload).
         */
        internal const val OUTPUT_CUBEMAP_USAGE: Int =
            Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE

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

/**
 * Retire frame-scoped Filament resources deferred until strictly after `renderer.endFrame()`.
 */
internal fun WorldRenderer.completePostFrameDeferredDestruction() {
    if (materials.hasRetiredTerrainInstances) {
        reclaimUnusedRetiredMaterials()
    }
    textureDestroyer.onFrameCompleted()
    cubemapGgxPrefilterPass.onFrameCompleted()
    localProbeCapturePass.onFrameCompleted()
}
