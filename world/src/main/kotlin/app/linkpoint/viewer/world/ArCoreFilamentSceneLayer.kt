package app.linkpoint.viewer.world

import android.content.Context
import android.util.Log
import app.linkpoint.core.scene.Vec3
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Stream
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.android.StreamHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lazily initialized Filament scene layer for ARCore 6DoF passthrough:
 * - Fullscreen external camera texture quad (`ar_camera_bg.filamat`) rendered behind 3D geometry.
 * - Transparent shadow-catcher ground plane (`ar_shadow_catcher.filamat`) beneath the anchored
 *   avatar so Filament directional light casts soft contact shadows onto the real floor/table.
 * - Subtle cyan surface placement ring (`flat.filamat`) rendered on the ground plane around the
 *   avatar's feet matching the approved mixed-reality viewfinder design.
 *
 * All GPU resources are allocated only when ARCore passthrough activates and cleanly released when
 * ARCore deactivates or the renderer is destroyed.
 */
internal class ArCoreFilamentSceneLayer(
    private val context: Context,
    private val engine: Engine,
    private val scene: Scene,
    private val flatMaterialProvider: () -> Material?,
    private val eglBridge: ArCoreGlContextScope = ArCoreOffscreenEglBridge(),
) {
    private var initialized = false
    private var attachedToScene = false
    private var activeShadowOpacity = DEFAULT_SHADOW_OPACITY

    /** True when ARCore camera quad, shadow catcher, and placement ring are attached to [scene]. */
    val isVisible: Boolean
        get() = attachedToScene

    private var cameraBgMaterial: Material? = null
    private var cameraBgInstance: MaterialInstance? = null
    private var cameraBgVertexBuffer: VertexBuffer? = null
    private var cameraBgIndexBuffer: IndexBuffer? = null
    private var cameraBgEntity: Int = 0
    private var cameraStream: Stream? = null
    private var cameraStreamWidth: Int = 0
    private var cameraStreamHeight: Int = 0
    private var cameraFilamentTexture: Texture? = null
    private val hardwareBufferReleaseExecutor = Executor { runnable -> runnable.run() }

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

    /** Dedicated offscreen EGL context scope shared with [ArCorePassthroughSession]. */
    val glContextScope: ArCoreGlContextScope
        get() = eglBridge

    /** OpenGL external OES texture ID owned by the offscreen EGL bridge and passed to ARCore `Session.setCameraTextureName`. */
    val cameraTextureId: Int
        get() = eglBridge.oesTextureId

    /** Lazily compile/load ARCore Filament materials, offscreen EGL bridge, and GPU buffers. Returns true when ready. */
    fun ensureInitialized(): Boolean {
        if (initialized) return true
        return runCatching {
            val bgMat = loadPrecompiledMaterial("materials/ar_camera_bg.filamat") ?: return false
            val shadowMat = loadPrecompiledMaterial("materials/ar_shadow_catcher.filamat") ?: run {
                engine.destroyMaterial(bgMat)
                return false
            }

            cameraBgMaterial = bgMat
            shadowCatcherMaterial = shadowMat

            if (!eglBridge.ensureInitialized() || eglBridge.oesTextureId == 0) {
                destroy()
                return false
            }

            val stream = Stream.Builder()
                .width(ArCoreOffscreenEglBridge.DEFAULT_BLIT_WIDTH)
                .height(ArCoreOffscreenEglBridge.DEFAULT_BLIT_HEIGHT)
                .name("ar_camera_stream")
                .build(engine)
            cameraStream = stream
            cameraStreamWidth = ArCoreOffscreenEglBridge.DEFAULT_BLIT_WIDTH
            cameraStreamHeight = ArCoreOffscreenEglBridge.DEFAULT_BLIT_HEIGHT

            val filamentTex = Texture.Builder()
                .sampler(Texture.Sampler.SAMPLER_EXTERNAL)
                .format(Texture.InternalFormat.RGBA8)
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
     * Blit the latest ARCore OES camera frame from the offscreen EGL context into a `HardwareBuffer`
     * and attach it to Filament's external [Stream] (works on both Vulkan and OpenGL ES backends).
     */
    fun submitCameraFrame(width: Int, height: Int): Boolean {
        if (!initialized) return false
        val stream = cameraStream ?: return false
        val targetWidth = width.takeIf { it > 0 } ?: ArCoreOffscreenEglBridge.DEFAULT_BLIT_WIDTH
        val targetHeight = height.takeIf { it > 0 } ?: ArCoreOffscreenEglBridge.DEFAULT_BLIT_HEIGHT
        if (targetWidth != cameraStreamWidth || targetHeight != cameraStreamHeight) {
            stream.setDimensions(targetWidth, targetHeight)
            cameraStreamWidth = targetWidth
            cameraStreamHeight = targetHeight
        }
        return eglBridge.transferFrameToFilament(targetWidth, targetHeight) { hardwareBuffer, releaseCallback ->
            StreamHelper.setAcquiredImage(
                stream,
                hardwareBuffer,
                hardwareBufferReleaseExecutor,
                releaseCallback,
            )
        }
    }

    /** Attach or detach the ARCore background quad, shadow catcher, and placement ring from the Filament scene. */
    fun setVisible(visible: Boolean) {
        if (visible && !initialized && !ensureInitialized()) return
        if (visible == attachedToScene) return
        if (visible) {
            if (cameraBgEntity != 0) scene.addEntity(cameraBgEntity)
            if (shadowCatcherEntity != 0) scene.addEntity(shadowCatcherEntity)
            if (reticleEntity != 0) scene.addEntity(reticleEntity)
            attachedToScene = true
        } else {
            if (cameraBgEntity != 0) scene.remove(cameraBgEntity)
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

    /** Destroy all Filament entities, buffers, materials, and external GL texture cleanly. */
    fun destroy() {
        setVisible(false)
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

        cameraStream?.let { engine.destroyStream(it) }
        cameraStream = null
        cameraStreamWidth = 0
        cameraStreamHeight = 0

        eglBridge.destroy()
        activeShadowOpacity = DEFAULT_SHADOW_OPACITY
        hasUploadedUvs = false
        initialized = false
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
        private const val DEFAULT_SHADOW_OPACITY = 0.58f
        private const val UNANCHORED_SHADOW_OPACITY = 0.35f
        private const val SHADOW_PLANE_BASE_SIZE_METERS = 4.5f
        private const val RETICLE_BASE_RADIUS_METERS = 0.72f
    }
}
