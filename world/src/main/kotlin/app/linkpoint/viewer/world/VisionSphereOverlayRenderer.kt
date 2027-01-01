package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.core.tools.RlvaVisionSphereState
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Filament full-screen 3D depth-buffer RLVa vision sphere (`@setsphere` / `@camdraw*`) overlay.
 *
 * Lazily compiles/loads `vision_sphere.filamat` only when an RLVa vision sphere becomes active,
 * attaches a camera-centered dome on [WaterRenderLayers.SCREEN_OVERLAY_LAYER] (excluded from
 * reflection, refraction, probe, and depth-only passes, and drawn strictly before [HudRenderer]),
 * and reconstructs per-pixel 3D world distance from the shared mono scene depth map.
 */
internal class VisionSphereOverlayRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: Materials,
) {
    private var material: Material? = null
    private var materialInstance: MaterialInstance? = null
    private var materialLoadAttempted: Boolean = false
    private var domeEntity: Int = 0
    private var domeVb: VertexBuffer? = null
    private var domeIb: IndexBuffer? = null
    private var inScene: Boolean = false
    private var depthBound: Boolean = false
    private var boundDepthTexture: Texture? = null

    /** True while an RLVa vision sphere is enabled and its dome is attached to the main scene. */
    val isActive: Boolean get() = inScene

    /** True once the `vision_sphere` material and dome entity have been built successfully. */
    val isReady: Boolean get() = materialInstance != null && domeEntity != 0

    /** True while a live scene depth texture is currently bound to the vision sphere material. */
    val hasBoundSceneDepth: Boolean get() = depthBound && boundDepthTexture != null

    /** True when the vision sphere material is currently sampling [texture]. */
    fun isSceneDepthBoundTo(texture: Texture?): Boolean = texture != null && depthBound && boundDepthTexture === texture

    /**
     * Update the vision sphere visibility and shader parameters for the current frame.
     * Returns `true` when the 3D overlay is ready and attached to the scene.
     */
    fun update(
        active: Boolean,
        state: RlvaVisionSphereState,
        avatarHeadWorld: Vec3,
    ): Boolean {
        if (!active || !state.active) {
            detachFromScene()
            return false
        }
        val mi = ensureReady() ?: run {
            detachFromScene()
            return false
        }
        mi.setParameter(
            "uSphereParams",
            state.distMinMeters,
            state.distMaxMeters,
            state.valueMin,
            state.valueMax,
        )
        mi.setParameter(
            "uSphereTintMode",
            state.tintRed,
            state.tintGreen,
            state.tintBlue,
            state.mode.toFloat(),
        )
        mi.setParameter(
            "uAvatarHeadWorld",
            avatarHeadWorld.x,
            avatarHeadWorld.y,
            avatarHeadWorld.z,
        )
        mi.setParameter(
            "uOriginMode",
            if (state.origin == RlvaVisionSphereState.ORIGIN_CAMERA) 1f else 0f,
        )
        if (!inScene && domeEntity != 0) {
            scene.addEntity(domeEntity)
            inScene = true
        }
        return inScene
    }

    /**
     * Evaluate whether the mono scene depth pass is allowed this frame for either the active
     * RLVa vision sphere (which overrides power / thermal / balanced throttling) or optional
     * depth consumers (particles / god rays).
     */
    fun resolveSoftDepthAllowed(
        host: WorldRenderer,
        hasActiveParticles: Boolean,
        effectiveBatterySaver: Boolean,
        conserveBudget: Boolean,
        gpuOverloaded: Boolean = false,
        thermalThrottling: Boolean = false,
        allowOptionalPostFx: Boolean = true,
        allowDedicatedSceneDepthPass: Boolean = true,
    ): Boolean {
        val visionSphereActiveNow = update(
            active = host.isVisionSphereRenderActive(),
            state = host.rlvaVisionSphere,
            avatarHeadWorld = host.lastAvatarHeadWorld,
        )
        val optionalDepthAllowed = allowDedicatedSceneDepthPass &&
            (hasActiveParticles || host.environmentRenderer.isGodRaysActive) &&
            shouldEnableParticleSoftDepthFade(
                deviceTier = host.deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                conserveBudget = conserveBudget,
                hasSceneDepthTexture = true,
                gpuOverloaded = gpuOverloaded,
                thermalThrottling = thermalThrottling,
                allowOptionalPostFx = allowOptionalPostFx,
            )
        return (visionSphereActiveNow || optionalDepthAllowed) &&
            host.postProcessingSupported &&
            host.sceneDepthPass.hasViewportSize
    }

    /** Unbind all main-view scene depth consumers before redrawing [SceneDepthPass]. */
    fun unbindAllSceneDepthConsumers(host: WorldRenderer) {
        host.bindParticleSceneDepthMap(null)
        host.bindGodRaysSceneDepthMap(null)
        host.godRaysPass.unbindSceneDepth()
        bindSceneDepthMap(null)
    }

    /** Bind [depthTexture] across main-view depth consumers and update the 2D fallback gate. */
    fun syncMainViewSceneDepth(host: WorldRenderer, depthTexture: Texture?) {
        host.bindParticleSceneDepthMap(depthTexture)
        host.bindGodRaysSceneDepthMap(if (host.environmentRenderer.isGodRaysActive) depthTexture else null)
        bindSceneDepthMap(
            depthTexture = if (isActive) depthTexture else null,
            near = WorldRenderer.CAMERA_NEAR,
            far = WorldRenderer.CAMERA_FAR,
        )
        host._visionSphere3dDepthActive.value = isActive && depthTexture != null && isReady
    }

    /**
     * Bind or unbind the shared mono scene depth map on the vision sphere material instance.
     * Passing `null` binds the white placeholder with `uUseSceneDepth = 0` so no offscreen pass
     * or target release encounters a depth read-write feedback hazard.
     */
    fun bindSceneDepthMap(
        depthTexture: Texture?,
        near: Float = WorldRenderer.CAMERA_NEAR,
        far: Float = WorldRenderer.CAMERA_FAR,
        force: Boolean = false,
    ) {
        val mi = materialInstance ?: run {
            depthBound = false
            boundDepthTexture = null
            return
        }
        if (!force && depthBound && boundDepthTexture === depthTexture) {
            return
        }
        if (depthTexture != null) {
            val safeNear = near.coerceAtLeast(0.01f)
            val safeFar = far.coerceAtLeast(safeNear + 1f)
            mi.setParameter("uSceneDepthMap", depthTexture, materials.shadowMapSampler)
            mi.setParameter("uUseSceneDepth", 1f)
            mi.setParameter("uDepthNear", safeNear)
            mi.setParameter("uDepthFar", safeFar)
        } else {
            mi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
            mi.setParameter("uUseSceneDepth", 0f)
        }
        depthBound = true
        boundDepthTexture = depthTexture
    }

    private fun detachFromScene() {
        if (inScene && domeEntity != 0) {
            scene.remove(domeEntity)
            inScene = false
        }
    }

    private fun ensureReady(): MaterialInstance? {
        materialInstance?.let { return it }
        if (materialLoadAttempted || materials.destroyed) return null
        materialLoadAttempted = true
        val loaded = runCatching {
            MobileMaterialCompiler.loadOrCompile(
                engine = engine,
                context = materials.context,
                name = MATERIAL_NAME,
                targetApi = materials.targetApi,
            )
        }.getOrNull() ?: return null
        val mi = loaded.createInstance()
        material = loaded
        materialInstance = mi
        buildDome(mi)
        bindSceneDepthMap(null, force = true)
        return mi
    }

    private fun buildDome(mi: MaterialInstance) {
        val stacks = 10
        val slices = 16
        val verts = ArrayList<Float>((stacks + 1) * (slices + 1) * 3)
        val uvs = ArrayList<Float>((stacks + 1) * (slices + 1) * 2)
        val idx = ArrayList<Int>(stacks * slices * 6)
        for (i in 0..stacks) {
            val v = i.toFloat() / stacks
            val phi = v * PI.toFloat()
            val sinPhi = sin(phi)
            val cosPhi = cos(phi)
            for (j in 0..slices) {
                val u = j.toFloat() / slices
                val theta = u * (2.0 * PI).toFloat()
                verts.add(sinPhi * cos(theta))
                verts.add(sinPhi * sin(theta))
                verts.add(cosPhi)
                uvs.add(u)
                uvs.add(v)
            }
        }
        val stride = slices + 1
        for (i in 0 until stacks) {
            for (j in 0 until slices) {
                val a = i * stride + j
                val b = a + 1
                val c = a + stride
                val d = c + 1
                idx.add(a)
                idx.add(b)
                idx.add(c)
                idx.add(b)
                idx.add(d)
                idx.add(c)
            }
        }
        val vertexCount = verts.size / 3
        val vb = VertexBuffer.Builder()
            .vertexCount(vertexCount)
            .bufferCount(2)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.UV0, 1, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        val pBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).also { b ->
            for (f in verts) b.putFloat(f)
            b.flip()
        }
        val uBuf = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder()).also { b ->
            for (f in uvs) b.putFloat(f)
            b.flip()
        }
        vb.setBufferAt(engine, 0, pBuf)
        vb.setBufferAt(engine, 1, uBuf)
        val ib = IndexBuffer.Builder()
            .indexCount(idx.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        val iBuf = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).also { b ->
            for (v in idx) b.putShort(v.toShort())
            b.flip()
        }
        ib.setBuffer(engine, iBuf)
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, idx.size)
            .material(0, mi)
            .culling(false)
            .priority(FilamentRenderPolicy.PRIORITY_GOD_RAYS)
            .castShadows(false)
            .receiveShadows(false)
            .layerMask(WaterRenderLayers.SCREEN_OVERLAY_LAYER_SELECT, WaterRenderLayers.SCREEN_OVERLAY_LAYER_VALUES)
            .build(engine, entity)
        domeEntity = entity
        domeVb = vb
        domeIb = ib
    }

    fun destroy() {
        detachFromScene()
        depthBound = false
        boundDepthTexture = null
        if (domeEntity != 0) {
            engine.destroyEntity(domeEntity)
            EntityManager.get().destroy(domeEntity)
            domeEntity = 0
        }
        domeVb?.let { engine.destroyVertexBuffer(it) }
        domeVb = null
        domeIb?.let { engine.destroyIndexBuffer(it) }
        domeIb = null
        materialInstance?.let { engine.destroyMaterialInstance(it) }
        materialInstance = null
        material?.let { engine.destroyMaterial(it) }
        material = null
        materialLoadAttempted = false
    }

    companion object {
        const val MATERIAL_NAME: String = "vision_sphere"
    }
}
