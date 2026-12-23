package app.linkpoint.viewer.world

import android.content.Context
import android.os.Handler
import android.util.Log
import app.linkpoint.core.scene.Vec3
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
import com.google.android.filament.Stream
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.StreamHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lazily initialized Filament dual-view scene layer for ARCore 6DoF passthrough:
 * - Offscreen EGL14 camera bridge ([ArCoreEglCameraBridge]) that blits ARCore's OES camera texture
 *   into a GPU `HardwareBuffer` imported into Filament via a [Stream] (`StreamHelper.setAcquiredImage`),
 *   working identically on both Vulkan and OpenGL ES backends without CPU readback.
 * - Dedicated un-post-processed opaque background [View] + [Scene] rendering the fullscreen camera
 *   quad (`ar_camera_bg.filamat`) first onto the swapchain so camera brightness and ISP color stay
 *   unaffected by Phototools EV, adaptive exposure, tone mapping, or color grading.
 * - Transparent shadow-catcher ground plane (`ar_shadow_catcher.filamat`) and cyan surface
 *   placement ring (`flat.filamat`) attached to the main 3D HDR [scene] beneath the anchored avatar.
 *
 * All GPU resources, the Filament [Stream], `ImageReader`, and offscreen EGL14 context are
 * allocated only when ARCore activates and cleanly released when ARCore pauses or destroys.
 */
internal class ArCoreFilamentSceneLayer(
    private val context: Context,
    private val engine: Engine,
    private val scene: Scene,
    private val flatMaterialProvider: () -> Material?,
) {
    private var initialized = false
    private var attachedToScene = false
    private var activeShadowOpacity = DEFAULT_SHADOW_OPACITY

    /** True when ARCore background view, shadow catcher, and placement ring are active. */
    val isVisible: Boolean
        get() = attachedToScene

    private var eglCameraBridge: ArCoreEglCameraBridge? = null
    private var cameraStream: Stream? = null
    private var cameraStreamWidth: Int = 0
    private var cameraStreamHeight: Int = 0
    private var hasSubmittedCameraFrame: Boolean = false
    private val inFlightCameraFrames: MutableSet<AcquiredCameraFrame> =
        Collections.newSetFromMap(ConcurrentHashMap())

    private var cameraBgScene: Scene? = null
    private var cameraBgView: View? = null
    private var cameraBgCameraEntity: Int = 0
    private var cameraBgCamera: Camera? = null
    private var lastBgViewportWidth: Int = 0
    private var lastBgViewportHeight: Int = 0

    private var cameraBgMaterial: Material? = null
    private var cameraBgInstance: MaterialInstance? = null
    private var cameraBgVertexBuffer: VertexBuffer? = null
    private var cameraBgIndexBuffer: IndexBuffer? = null
    private var cameraBgEntity: Int = 0
    private var cameraFilamentTexture: Texture? = null

    private var shadowCatcherMaterial: Material? = null
    private var shadowCatcherInstance: MaterialInstance? = null
    private var shadowCatcherVertexBuffer: VertexBuffer? = null
    private var shadowCatcherIndexBuffer: IndexBuffer? = null
    private var shadowCatcherEntity: Int = 0

    private var reticleInstance: MaterialInstance? = null
    private var reticleVertexBuffer: VertexBuffer? = null
    private var reticleIndexBuffer: IndexBuffer? = null
    private var reticleEntity: Int = 0

    private val lastUvs = FloatArray(8)
    private val videoUvsScratch = FloatArray(8)
    private val displayUvBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val videoUvBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private var hasUploadedUvs = false
    private val transformBuf = FloatArray(16)

    /** OpenGL external OES texture ID owned by [ArCoreEglCameraBridge] and passed to ARCore `Session.setCameraTextureName`. */
    val cameraTextureId: Int
        get() = eglCameraBridge?.cameraTextureId ?: 0

    /**
     * Execute [block] with the bridge's offscreen 1x1 pbuffer EGL14 context current, restoring
     * the previous EGL context in `finally` so Filament's driver thread never contends.
     */
    fun <T> withArCoreGlContext(block: () -> T): T? = eglCameraBridge?.withPbufferContext(block)

    /** Lazily compile/load ARCore Filament materials, EGL14 bridge, Stream, and background View. Returns true when ready. */
    fun ensureInitialized(): Boolean {
        if (initialized) return true
        return runCatching {
            val bridge = ArCoreEglCameraBridge.createOrNull() ?: return false
            eglCameraBridge = bridge

            val bgMat = loadPrecompiledMaterial("materials/ar_camera_bg.filamat")
            val shadowMat = loadPrecompiledMaterial("materials/ar_shadow_catcher.filamat")
            if (bgMat == null || shadowMat == null) {
                bgMat?.let { engine.destroyMaterial(it) }
                shadowMat?.let { engine.destroyMaterial(it) }
                destroy()
                return false
            }

            cameraBgMaterial = bgMat
            shadowCatcherMaterial = shadowMat

            val stream = Stream.Builder()
                .width(DEFAULT_STREAM_WIDTH)
                .height(DEFAULT_STREAM_HEIGHT)
                .build(engine)
            cameraStream = stream
            cameraStreamWidth = DEFAULT_STREAM_WIDTH
            cameraStreamHeight = DEFAULT_STREAM_HEIGHT

            val filamentTex = Texture.Builder()
                .sampler(Texture.Sampler.SAMPLER_EXTERNAL)
                .format(Texture.InternalFormat.RGB8)
                .build(engine)
            filamentTex.setExternalStream(engine, stream)
            cameraFilamentTexture = filamentTex

            val bgInst = bgMat.createInstance()
            val sampler = TextureSampler(
                TextureSampler.MinFilter.LINEAR,
                TextureSampler.MagFilter.LINEAR,
                TextureSampler.WrapMode.CLAMP_TO_EDGE,
            )
            bgInst.setParameter("uCameraTexture", filamentTex, sampler)
            cameraBgInstance = bgInst

            buildCameraBackgroundQuad(bgInst)
            buildCameraBackgroundView()
            buildShadowCatcherPlane(shadowMat)
            flatMaterialProvider()?.let { flatMat ->
                buildPlacementReticleRing(flatMat)
            }

            initialized = true
            true
        }.getOrElse { err ->
            Log.w(TAG, "Failed to initialize ARCore Filament scene layer", err)
            destroy()
            false
        }
    }

    /**
     * Blit the latest ARCore OES camera frame into the 3-buffer `ImageReader` and submit its
     * `HardwareBuffer` into Filament's [Stream] via `StreamHelper.setAcquiredImage`.
     * Each `Image` and `HardwareBuffer` is released inside Filament's release callback.
     */
    fun acquireAndSubmitCameraFrame(
        width: Int,
        height: Int,
        releaseHandler: Handler,
    ): Boolean {
        if (!initialized) return false
        val bridge = eglCameraBridge ?: return false
        val stream = cameraStream ?: return false
        val frame = bridge.blitAndAcquireFrame(width, height) ?: return false
        if (frame.width != cameraStreamWidth || frame.height != cameraStreamHeight) {
            stream.setDimensions(frame.width, frame.height)
            cameraStreamWidth = frame.width
            cameraStreamHeight = frame.height
        }
        val _ = inFlightCameraFrames.add(frame)
        return try {
            StreamHelper.setAcquiredImage(
                stream,
                frame.hardwareBuffer,
                releaseHandler,
                Runnable {
                    val _ = inFlightCameraFrames.remove(frame)
                    frame.release()
                },
            )
            hasSubmittedCameraFrame = true
            true
        } catch (err: Throwable) {
            val _ = inFlightCameraFrames.remove(frame)
            frame.release()
            Log.w(TAG, "Failed to submit acquired HardwareBuffer to Filament Stream", err)
            false
        }
    }

    /**
     * Render Pass 1 of dual-view ARCore passthrough: the fullscreen un-post-processed opaque
     * camera background [View]. Must be called inside `renderer.beginFrame` / `renderer.endFrame`
     * before rendering the main 3D HDR [View] (`BlendMode.TRANSLUCENT`, `clear = false`).
     */
    fun renderCameraBackground(
        renderer: Renderer,
        width: Int,
        height: Int,
        target: RenderTarget? = null,
    ) {
        if (!initialized || !attachedToScene || !hasSubmittedCameraFrame) return
        if (width <= 0 || height <= 0) return
        val bgView = cameraBgView ?: return
        if (target != null) {
            bgView.renderTarget = target
            bgView.viewport = Viewport(0, 0, width, height)
            try {
                renderer.render(bgView)
            } finally {
                bgView.renderTarget = null
                if (lastBgViewportWidth > 0 && lastBgViewportHeight > 0) {
                    bgView.viewport = Viewport(0, 0, lastBgViewportWidth, lastBgViewportHeight)
                }
            }
            return
        }
        if (width != lastBgViewportWidth || height != lastBgViewportHeight) {
            bgView.viewport = Viewport(0, 0, width, height)
            lastBgViewportWidth = width
            lastBgViewportHeight = height
        }
        renderer.render(bgView)
    }

    /** Attach or detach the ARCore background quad, shadow catcher, and placement ring from their scenes. */
    fun setVisible(visible: Boolean) {
        if (visible && !initialized && !ensureInitialized()) return
        if (visible == attachedToScene) return
        if (visible) {
            if (cameraBgEntity != 0) cameraBgScene?.addEntity(cameraBgEntity)
            if (shadowCatcherEntity != 0) scene.addEntity(shadowCatcherEntity)
            if (reticleEntity != 0) scene.addEntity(reticleEntity)
            attachedToScene = true
        } else {
            if (cameraBgEntity != 0) cameraBgScene?.remove(cameraBgEntity)
            if (shadowCatcherEntity != 0) scene.remove(shadowCatcherEntity)
            if (reticleEntity != 0) scene.remove(reticleEntity)
            attachedToScene = false
        }
    }

    /** Update the fullscreen camera quad UV coordinates from ARCore `transformCoordinates2d`. */
    fun updateCameraBackgroundUvs(uvs: FloatArray?) {
        val vb = cameraBgVertexBuffer ?: return
        if (uvs == null || uvs.size < 8) return
        if (hasUploadedUvs && uvs.contentEquals(lastUvs)) return
        uvs.copyInto(lastUvs, 0, 0, 8)
        hasUploadedUvs = true
        displayUvBuffer.clear()
        displayUvBuffer.put(lastUvs)
        displayUvBuffer.position(0)
        vb.setBufferAt(engine, 1, displayUvBuffer)
    }

    /**
     * Temporarily apply aspect-adjusted camera quad UVs matching [videoAspect] while rendering
     * an offscreen MP4 video frame, reusing pre-allocated buffers without allocating GPU buffers.
     * Returns `true` if UVs were updated and must later be restored via [restoreDisplayAspectUvs].
     */
    fun applyVideoRecordingAspectUvs(
        displayAspect: Double,
        videoAspect: Double,
    ): Boolean {
        val vb = cameraBgVertexBuffer ?: return false
        if (!initialized || !attachedToScene || !hasUploadedUvs) return false
        val _ = ArCoreCoordinateBridge.adaptCameraQuadUvsForAspect(
            displayUvs = lastUvs,
            displayAspect = displayAspect,
            targetAspect = videoAspect,
            out = videoUvsScratch,
        )
        if (videoUvsScratch.contentEquals(lastUvs)) return false
        videoUvBuffer.clear()
        videoUvBuffer.put(videoUvsScratch)
        videoUvBuffer.position(0)
        vb.setBufferAt(engine, 1, videoUvBuffer)
        return true
    }

    /** Restore display-aspect camera quad UVs after an offscreen MP4 video frame render. */
    fun restoreDisplayAspectUvs() {
        val vb = cameraBgVertexBuffer ?: return
        if (!initialized || !hasUploadedUvs) return
        displayUvBuffer.clear()
        displayUvBuffer.put(lastUvs)
        displayUvBuffer.position(0)
        vb.setBufferAt(engine, 1, displayUvBuffer)
    }

    /**
     * Position the transparent shadow-catcher ground plane and subtle cyan placement ring directly
     * beneath the avatar's feet at [avatarFootPos] in Linkpoint Z-up space.
     */
    fun updateGroundAnchorVisuals(
        avatarFootPos: Vec3,
        avatarScale: Float,
        isAnchored: Boolean,
        hasDetectedPlane: Boolean,
    ) {
        if (!attachedToScene) return
        val tm = engine.transformManager
        val safeScale = ArCoreCoordinateBridge.clampScale(avatarScale)

        // Shadow catcher ground plane sits right at avatarFootPos.z, scaled generously around the avatar.
        if (shadowCatcherEntity != 0) {
            val shadowScale = (SHADOW_PLANE_BASE_SIZE_METERS / safeScale).coerceIn(2.0f, 8.0f)
            buildTranslationScaleMatrix(
                x = avatarFootPos.x,
                y = avatarFootPos.y,
                z = avatarFootPos.z,
                scaleXY = shadowScale,
                out = transformBuf,
            )
            val inst = tm.getInstance(shadowCatcherEntity)
            if (inst != 0) {
                tm.setTransform(inst, transformBuf)
            }
            val desiredOpacity = if (isAnchored) DEFAULT_SHADOW_OPACITY else UNANCHORED_SHADOW_OPACITY
            if (desiredOpacity != activeShadowOpacity) {
                shadowCatcherInstance?.setParameter("uShadowOpacity", desiredOpacity)
                activeShadowOpacity = desiredOpacity
            }
        }

        // Subtle cyan placement ring around the avatar's feet (brighter when scanning/ready, soft halo when anchored).
        if (reticleEntity != 0) {
            val ringRadiusScale = (RETICLE_BASE_RADIUS_METERS / safeScale).coerceIn(0.45f, 1.4f)
            buildTranslationScaleMatrix(
                x = avatarFootPos.x,
                y = avatarFootPos.y,
                z = avatarFootPos.z + 0.004f,
                scaleXY = ringRadiusScale,
                out = transformBuf,
            )
            val inst = tm.getInstance(reticleEntity)
            if (inst != 0) {
                tm.setTransform(inst, transformBuf)
            }
            val alpha = when {
                isAnchored -> 0.42f
                hasDetectedPlane -> 0.72f
                else -> 0.22f
            }
            reticleInstance?.setParameter("uColor", 0.54f, 0.92f, 1.0f, alpha)
        }
    }

    /** Destroy all Filament views, scenes, entities, buffers, materials, Stream, ImageReader, and EGL14 bridge cleanly. */
    fun destroy() {
        setVisible(false)
        cameraBgView?.let { engine.destroyView(it) }
        cameraBgView = null
        cameraBgScene?.let { engine.destroyScene(it) }
        cameraBgScene = null
        if (cameraBgCameraEntity != 0) {
            engine.destroyCameraComponent(cameraBgCameraEntity)
            EntityManager.get().destroy(cameraBgCameraEntity)
            cameraBgCameraEntity = 0
        }
        cameraBgCamera = null
        lastBgViewportWidth = 0
        lastBgViewportHeight = 0

        if (cameraBgEntity != 0) {
            engine.destroyEntity(cameraBgEntity)
            EntityManager.get().destroy(cameraBgEntity)
            cameraBgEntity = 0
        }
        if (shadowCatcherEntity != 0) {
            engine.destroyEntity(shadowCatcherEntity)
            EntityManager.get().destroy(shadowCatcherEntity)
            shadowCatcherEntity = 0
        }
        if (reticleEntity != 0) {
            engine.destroyEntity(reticleEntity)
            EntityManager.get().destroy(reticleEntity)
            reticleEntity = 0
        }
        cameraBgVertexBuffer?.let { engine.destroyVertexBuffer(it) }
        cameraBgVertexBuffer = null
        cameraBgIndexBuffer?.let { engine.destroyIndexBuffer(it) }
        cameraBgIndexBuffer = null
        shadowCatcherVertexBuffer?.let { engine.destroyVertexBuffer(it) }
        shadowCatcherVertexBuffer = null
        shadowCatcherIndexBuffer?.let { engine.destroyIndexBuffer(it) }
        shadowCatcherIndexBuffer = null
        reticleVertexBuffer?.let { engine.destroyVertexBuffer(it) }
        reticleVertexBuffer = null
        reticleIndexBuffer?.let { engine.destroyIndexBuffer(it) }
        reticleIndexBuffer = null

        cameraBgInstance?.let { engine.destroyMaterialInstance(it) }
        cameraBgInstance = null
        shadowCatcherInstance?.let { engine.destroyMaterialInstance(it) }
        shadowCatcherInstance = null
        reticleInstance?.let { engine.destroyMaterialInstance(it) }
        reticleInstance = null

        cameraBgMaterial?.let { engine.destroyMaterial(it) }
        cameraBgMaterial = null
        shadowCatcherMaterial?.let { engine.destroyMaterial(it) }
        shadowCatcherMaterial = null

        cameraFilamentTexture?.let { engine.destroyTexture(it) }
        cameraFilamentTexture = null

        cameraStream?.let { stream ->
            engine.destroyStream(stream)
            val _ = runCatching { engine.flushAndWait(STREAM_TEARDOWN_FLUSH_TIMEOUT_NS) }
        }
        cameraStream = null
        cameraStreamWidth = 0
        cameraStreamHeight = 0
        hasSubmittedCameraFrame = false

        val remainingFrames = inFlightCameraFrames.toList()
        inFlightCameraFrames.clear()
        for (frame in remainingFrames) {
            frame.release()
        }

        eglCameraBridge?.destroy()
        eglCameraBridge = null

        activeShadowOpacity = DEFAULT_SHADOW_OPACITY
        hasUploadedUvs = false
        initialized = false
    }

    private fun buildCameraBackgroundView() {
        val bgScene = engine.createScene()
        val bgCamEntity = EntityManager.get().create()
        val bgCam = engine.createCamera(bgCamEntity)
        val bgView = engine.createView().apply {
            scene = bgScene
            camera = bgCam
            isPostProcessingEnabled = false
            blendMode = View.BlendMode.OPAQUE
            isShadowingEnabled = false
            isScreenSpaceRefractionEnabled = false
            antiAliasing = View.AntiAliasing.NONE
            dithering = View.Dithering.NONE
            dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
                enabled = false
            }
        }
        cameraBgScene = bgScene
        cameraBgCameraEntity = bgCamEntity
        cameraBgCamera = bgCam
        cameraBgView = bgView
    }

    private fun loadPrecompiledMaterial(assetPath: String): Material? {
        val bytes = runCatching {
            context.assets.open(assetPath).use { it.readBytes() }
        }.getOrNull() ?: return null
        val direct = ByteBuffer.allocateDirect(bytes.size).put(bytes)
        direct.flip()
        return Material.Builder().payload(direct, bytes.size).build(engine)
    }

    private fun buildCameraBackgroundQuad(matInstance: MaterialInstance) {
        val positions = floatArrayOf(
            -1f, -1f, 0f,
            1f, -1f, 0f,
            -1f, 1f, 0f,
            1f, 1f, 0f,
        )
        val uvs = floatArrayOf(
            0f,
            1f,
            1f,
            1f,
            0f,
            0f,
            1f,
            0f,
        )
        val indices = shortArrayOf(0, 1, 2, 2, 1, 3)

        val vb = VertexBuffer.Builder()
            .bufferCount(2)
            .vertexCount(4)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.UV0, 1, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(positions)
            position(0)
        }
        val uvBuf = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(uvs)
            position(0)
        }
        vb.setBufferAt(engine, 0, posBuf)
        vb.setBufferAt(engine, 1, uvBuf)

        val ib = IndexBuffer.Builder()
            .indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        val idxBuf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            put(indices)
            position(0)
        }
        ib.setBuffer(engine, idxBuf)

        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 1f, 1f, 1f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, indices.size)
            .material(0, matInstance)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .priority(0)
            .build(engine, entity)

        cameraBgVertexBuffer = vb
        cameraBgIndexBuffer = ib
        cameraBgEntity = entity
    }

    private fun buildShadowCatcherPlane(material: Material) {
        val inst = material.createInstance()
        inst.setParameter("uShadowOpacity", DEFAULT_SHADOW_OPACITY)
        shadowCatcherInstance = inst

        // Horizontal Z=0 quad in Linkpoint Z-up space, unit half-extent [-0.5, 0.5] scaled by transform.
        val positions = floatArrayOf(
            -0.5f, -0.5f, 0f,
            0.5f, -0.5f, 0f,
            -0.5f, 0.5f, 0f,
            0.5f, 0.5f, 0f,
        )
        // Tangent quaternion encoding normal = +Z (identity quaternion 0, 0, 0, 1).
        val tangents = floatArrayOf(
            0f, 0f, 0f, 1f,
            0f, 0f, 0f, 1f,
            0f, 0f, 0f, 1f,
            0f, 0f, 0f, 1f,
        )
        val indices = shortArrayOf(0, 1, 2, 2, 1, 3)

        val vb = VertexBuffer.Builder()
            .bufferCount(2)
            .vertexCount(4)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
            .build(engine)
        val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(positions)
            position(0)
        }
        val tanBuf = ByteBuffer.allocateDirect(tangents.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(tangents)
            position(0)
        }
        vb.setBufferAt(engine, 0, posBuf)
        vb.setBufferAt(engine, 1, tanBuf)

        val ib = IndexBuffer.Builder()
            .indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        val idxBuf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            put(indices)
            position(0)
        }
        ib.setBuffer(engine, idxBuf)

        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 0.5f, 0.5f, 0.05f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, indices.size)
            .material(0, inst)
            .culling(false)
            .castShadows(false)
            .receiveShadows(true)
            .priority(2)
            .build(engine, entity)

        shadowCatcherVertexBuffer = vb
        shadowCatcherIndexBuffer = ib
        shadowCatcherEntity = entity
    }

    private fun buildPlacementReticleRing(flatMaterial: Material) {
        val inst = flatMaterial.createInstance()
        inst.setParameter("uColor", 0.54f, 0.92f, 1.0f, 0.45f)
        reticleInstance = inst

        val segments = 48
        val innerR = 0.94f
        val outerR = 1.0f
        val vertexCount = segments * 2
        val positions = FloatArray(vertexCount * 3)
        val indices = ShortArray(segments * 6)

        for (i in 0 until segments) {
            val angle = (2.0 * PI * i / segments)
            val cx = cos(angle).toFloat()
            val cy = sin(angle).toFloat()
            val vInner = i * 2
            val vOuter = vInner + 1
            positions[vInner * 3 + 0] = cx * innerR
            positions[vInner * 3 + 1] = cy * innerR
            positions[vInner * 3 + 2] = 0f
            positions[vOuter * 3 + 0] = cx * outerR
            positions[vOuter * 3 + 1] = cy * outerR
            positions[vOuter * 3 + 2] = 0f

            val next = (i + 1) % segments
            val nInner = next * 2
            val nOuter = nInner + 1
            val base = i * 6
            indices[base + 0] = vInner.toShort()
            indices[base + 1] = vOuter.toShort()
            indices[base + 2] = nOuter.toShort()
            indices[base + 3] = vInner.toShort()
            indices[base + 4] = nOuter.toShort()
            indices[base + 5] = nInner.toShort()
        }

        val vb = VertexBuffer.Builder()
            .bufferCount(1)
            .vertexCount(vertexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .build(engine)
        val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(positions)
            position(0)
        }
        vb.setBufferAt(engine, 0, posBuf)

        val ib = IndexBuffer.Builder()
            .indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        val idxBuf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            put(indices)
            position(0)
        }
        ib.setBuffer(engine, idxBuf)

        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 1.0f, 1.0f, 0.05f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, indices.size)
            .material(0, inst)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .priority(3)
            .build(engine, entity)

        reticleVertexBuffer = vb
        reticleIndexBuffer = ib
        reticleEntity = entity
    }

    private fun buildTranslationScaleMatrix(
        x: Float,
        y: Float,
        z: Float,
        scaleXY: Float,
        out: FloatArray,
    ) {
        out.fill(0f)
        out[0] = scaleXY
        out[5] = scaleXY
        out[10] = 1f
        out[12] = x
        out[13] = y
        out[14] = z
        out[15] = 1f
    }

    companion object {
        private const val TAG = "ArCoreFilamentLayer"
        private const val DEFAULT_STREAM_WIDTH = 1280
        private const val DEFAULT_STREAM_HEIGHT = 720
        private const val STREAM_TEARDOWN_FLUSH_TIMEOUT_NS = 250_000_000L
        private const val DEFAULT_SHADOW_OPACITY = 0.58f
        private const val UNANCHORED_SHADOW_OPACITY = 0.35f
        private const val SHADOW_PLANE_BASE_SIZE_METERS = 4.5f
        private const val RETICLE_BASE_RADIUS_METERS = 0.72f
    }
}
