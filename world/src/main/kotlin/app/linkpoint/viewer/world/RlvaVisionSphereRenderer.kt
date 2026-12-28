package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.core.tools.RlvaVisionSphereState
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Filament 3D depth-buffer RLVa `@setsphere` / `@camdraw*` renderer.
 *
 * Renders a camera-centered dome on [WaterRenderLayers.SCREEN_OVERLAY_LAYER] (priority 7, after
 * world geometry and god rays, strictly before `hudRenderer.render(renderer)`) that reconstructs
 * per-pixel 3D world position from [SceneDepthPass.depthTexture] (or [RefractionPass.depthTexture])
 * and fades surfaces from `distMinMeters` to `distMaxMeters` up to full `valueMax` (`1.0f`).
 *
 * Because the entity lives exclusively on [WaterRenderLayers.SCREEN_OVERLAY_LAYER] with
 * `castShadows(false)`, it is automatically excluded from reflection, refraction, local-probe,
 * shadow, and depth-only passes, while remaining visible in main mono frames and 3D snapshots.
 */
internal class RlvaVisionSphereRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: Materials,
) {
    private var materialInstance: MaterialInstance? = null
    private var entity: Int = 0
    private var vertexBuffer: VertexBuffer? = null
    private var indexBuffer: IndexBuffer? = null
    private var inScene: Boolean = false
    private var depthBound: Boolean = false
    private var boundDepthTexture: Texture? = null

    /** True while the vision sphere entity is in the scene with a valid depth texture bound. */
    var isDepthActive: Boolean = false
        private set

    fun isSceneDepthBoundTo(texture: Texture?): Boolean = texture != null && depthBound && boundDepthTexture === texture

    /**
     * Bind or unbind the shared mono scene depth texture. Callers MUST pass `null` before
     * rendering [SceneDepthPass] or [RefractionPass] or releasing their targets so no read-write
     * feedback hazard occurs.
     */
    fun bindSceneDepthMap(
        depthTexture: Texture?,
        near: Float = 0.1f,
        far: Float = 1100f,
        force: Boolean = false,
    ) {
        val mi = materialInstance ?: run {
            depthBound = false
            boundDepthTexture = null
            if (depthTexture == null) {
                isDepthActive = false
            }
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

    /**
     * Synchronize the Filament vision-sphere entity and uniforms for the current frame.
     * Returns `true` when the 3D depth-buffer pass is actively rendering the vision sphere,
     * or `false` when inactive or when the 2D fallback overlay must take over (e.g. material not
     * yet loaded or depth texture unavailable).
     */
    fun syncAndBind(
        enabled: Boolean,
        state: RlvaVisionSphereState,
        originWorldPos: Vec3,
        depthTexture: Texture?,
        near: Float,
        far: Float,
    ): Boolean {
        val active = enabled && state.active
        if (!active) {
            setEntityInScene(false)
            bindSceneDepthMap(null)
            materialInstance?.setParameter("uSphereParams", 0f, 0f, 10f, 0f)
            isDepthActive = false
            return false
        }
        val mi = ensureReady()
        if (mi == null || depthTexture == null) {
            setEntityInScene(false)
            bindSceneDepthMap(null)
            isDepthActive = false
            return false
        }
        val dMin = if (state.distMinMeters.isFinite()) state.distMinMeters.coerceAtLeast(0f) else 0f
        val dMax = if (state.distMaxMeters.isFinite()) state.distMaxMeters.coerceAtLeast(dMin) else dMin
        val vMin = if (state.valueMin.isFinite()) state.valueMin.coerceIn(0f, 1f) else 0f
        val vMax = if (state.valueMax.isFinite()) state.valueMax.coerceIn(0f, 1f) else 1f
        val tintR = if (state.tintRed.isFinite()) state.tintRed.coerceIn(0f, 1f) else 0f
        val tintG = if (state.tintGreen.isFinite()) state.tintGreen.coerceIn(0f, 1f) else 0f
        val tintB = if (state.tintBlue.isFinite()) state.tintBlue.coerceIn(0f, 1f) else 0f
        val mode = state.mode.coerceIn(0, 2).toFloat()

        bindSceneDepthMap(depthTexture, near = near, far = far)
        mi.setParameter("uSphereParams", 1f, dMin, dMax, mode)
        mi.setParameter("uSphereTint", tintR, tintG, tintB, vMin)
        mi.setParameter("uSphereOrigin", originWorldPos.x, originWorldPos.y, originWorldPos.z, vMax)
        setEntityInScene(true)
        isDepthActive = true
        return true
    }

    private fun ensureReady(): MaterialInstance? {
        materialInstance?.let { return it }
        val mat = materials.rlvaVisionSphere ?: return null
        val mi = mat.createInstance()
        materialInstance = mi
        buildOverlayDome(mi)
        return mi
    }

    private fun buildOverlayDome(mi: MaterialInstance) {
        val (verts, idx) = unitOctahedron()
        val vertexCount = verts.size / 3
        val uvs = FloatArray(vertexCount * 2) { 0.5f }
        val vb = VertexBuffer.Builder()
            .bufferCount(2)
            .vertexCount(vertexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.UV0, 1, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        val pBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).also { b ->
            verts.forEach { b.putFloat(it) }
            b.flip()
        }
        val uBuf = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder()).also { b ->
            uvs.forEach { b.putFloat(it) }
            b.flip()
        }
        vb.setBufferAt(engine, 0, pBuf)
        vb.setBufferAt(engine, 1, uBuf)
        val ib = IndexBuffer.Builder()
            .indexCount(idx.size)
            .bufferType(IndexBuffer.Builder.IndexType.USHORT)
            .build(engine)
        val iBuf = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).also { b ->
            idx.forEach { b.putShort(it.toShort()) }
            b.flip()
        }
        ib.setBuffer(engine, iBuf)
        val e = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, idx.size)
            .material(0, mi)
            .culling(false)
            .priority(FilamentRenderPolicy.PRIORITY_GOD_RAYS)
            .castShadows(false)
            .receiveShadows(false)
            .layerMask(WaterRenderLayers.SCREEN_OVERLAY_LAYER_SELECT, WaterRenderLayers.SCREEN_OVERLAY_LAYER_VALUES)
            .build(engine, e)
        entity = e
        vertexBuffer = vb
        indexBuffer = ib
        depthBound = false
        boundDepthTexture = null
        bindSceneDepthMap(null, force = true)
    }

    private fun setEntityInScene(shouldBeInScene: Boolean) {
        if (entity == 0 || inScene == shouldBeInScene) return
        if (shouldBeInScene) {
            scene.addEntity(entity)
        } else {
            scene.remove(entity)
        }
        inScene = shouldBeInScene
    }

    fun destroy() {
        setEntityInScene(false)
        if (entity != 0) {
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
            entity = 0
        }
        vertexBuffer?.let { engine.destroyVertexBuffer(it) }
        vertexBuffer = null
        indexBuffer?.let { engine.destroyIndexBuffer(it) }
        indexBuffer = null
        materialInstance?.let { engine.destroyMaterialInstance(it) }
        materialInstance = null
        depthBound = false
        boundDepthTexture = null
        isDepthActive = false
    }

    private companion object {
        // Minimal closed 8-triangle unit octahedron covering all view directions around the camera.
        fun unitOctahedron(): Pair<FloatArray, IntArray> {
            val verts = floatArrayOf(
                1f, 0f, 0f,
                -1f, 0f, 0f,
                0f, 1f, 0f,
                0f, -1f, 0f,
                0f, 0f, 1f,
                0f, 0f, -1f,
            )
            val idx = intArrayOf(
                0, 2, 4,
                2, 1, 4,
                1, 3, 4,
                3, 0, 4,
                2, 0, 5,
                1, 2, 5,
                3, 1, 5,
                0, 3, 5,
            )
            return verts to idx
        }
    }
}
