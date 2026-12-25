package app.linkpoint.viewer.world

import android.content.Context
import android.util.Log
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Shared studio shadow-catcher ground plane reusing precompiled `materials/ar_shadow_catcher.filamat`.
 *
 * Renders an invisible transparent `shadowMultiplier` horizontal quad that receives directional
 * key-light shadows over the studio backdrop (in [OfflineDressingRoomRenderer]) or beneath the
 * wireframe floor grid (in [OfflineBuildStudioRenderer]).
 */
internal class OfflineStudioShadowCatcherFloor(
    private val context: Context,
    private val sizeMeters: Float,
    initialFloorZ: Float,
    private val shadowOpacity: Float = DEFAULT_STUDIO_SHADOW_OPACITY,
    initialCenterX: Float = 0f,
    initialCenterY: Float = 0f,
) {
    internal var centerX: Float = if (initialCenterX.isFinite()) initialCenterX else 0f
        private set
    internal var centerY: Float = if (initialCenterY.isFinite()) initialCenterY else 0f
        private set
    internal var floorZ: Float = if (initialFloorZ.isFinite()) initialFloorZ else 0f
        private set
    internal var isVisible: Boolean = false
        private set
    internal var entity: Int = 0
        private set

    private var material: Material? = null
    private var materialInstance: MaterialInstance? = null
    private var vertexBuffer: VertexBuffer? = null
    private var indexBuffer: IndexBuffer? = null
    private var loadFailed: Boolean = false
    private val transformMatrix = FloatArray(16)

    /**
     * Shows or hides the shadow-catcher floor in [scene]. Lazily creates GPU resources the first
     * time [visible] is true so constrained/no-shadow sessions pay zero GPU allocation cost.
     */
    fun setVisible(engine: Engine, scene: Scene?, visible: Boolean) {
        val sc = scene ?: return
        if (!visible) {
            if (isVisible && entity != 0) {
                sc.remove(entity)
            }
            isVisible = false
            return
        }
        if (entity == 0 && !ensureCreated(engine)) {
            isVisible = false
            return
        }
        updateTransform(engine)
        if (!isVisible && entity != 0) {
            sc.addEntity(entity)
            isVisible = true
        }
    }

    /**
     * Updates the floor Z elevation in-place (e.g. when avatar height changes in the dressing room).
     */
    fun setFloorZ(engine: Engine, nextFloorZ: Float) {
        setFloorCenter(
            engine = engine,
            nextCenterX = centerX,
            nextCenterY = centerY,
            nextFloorZ = nextFloorZ,
        )
    }

    /**
     * Updates the floor XY center and Z elevation in-place without recreating GPU buffers.
     */
    fun setFloorCenter(
        engine: Engine,
        nextCenterX: Float,
        nextCenterY: Float,
        nextFloorZ: Float,
    ) {
        if (!nextCenterX.isFinite() || !nextCenterY.isFinite() || !nextFloorZ.isFinite()) return
        if (nextCenterX == centerX && nextCenterY == centerY && nextFloorZ == floorZ) return
        centerX = nextCenterX
        centerY = nextCenterY
        floorZ = nextFloorZ
        if (entity != 0) {
            updateTransform(engine)
        }
    }

    fun destroy(engine: Engine, scene: Scene?) {
        if (isVisible && entity != 0) {
            scene?.remove(entity)
        }
        isVisible = false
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
        material?.let { engine.destroyMaterial(it) }
        material = null
        loadFailed = false
    }

    fun abandonCpuOnly() {
        entity = 0
        isVisible = false
        vertexBuffer = null
        indexBuffer = null
        materialInstance = null
        material = null
        loadFailed = false
    }

    private fun ensureCreated(engine: Engine): Boolean {
        if (entity != 0) return true
        if (loadFailed) return false
        return try {
            val loadedMaterial = loadPrecompiledMaterial(engine)
            if (loadedMaterial == null) {
                loadFailed = true
                return false
            }
            material = loadedMaterial
            val inst = loadedMaterial.createInstance()
            inst.setParameter("uShadowOpacity", shadowOpacity.coerceIn(0f, 1f))
            materialInstance = inst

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
            val posBuf = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val _ = posBuf.put(positions)
            val _ = posBuf.position(0)
            val tanBuf = ByteBuffer.allocateDirect(tangents.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val _ = tanBuf.put(tangents)
            val _ = tanBuf.position(0)
            vb.setBufferAt(engine, 0, posBuf)
            vb.setBufferAt(engine, 1, tanBuf)
            vertexBuffer = vb

            val ib = IndexBuffer.Builder()
                .indexCount(indices.size)
                .bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine)
            val idxBuf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            val _ = idxBuf.put(indices)
            val _ = idxBuf.position(0)
            ib.setBuffer(engine, idxBuf)
            indexBuffer = ib

            val createdEntity = EntityManager.get().create()
            RenderableManager.Builder(1)
                .boundingBox(Box(0f, 0f, 0f, 0.5f, 0.5f, 0.05f))
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, indices.size)
                .material(0, inst)
                .culling(false)
                .castShadows(false)
                .receiveShadows(true)
                .priority(2)
                .build(engine, createdEntity)
            entity = createdEntity
            updateTransform(engine)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize studio shadow-catcher floor; continuing without floor shadows", e)
            destroy(engine, null)
            loadFailed = true
            false
        }
    }

    private fun loadPrecompiledMaterial(engine: Engine): Material? {
        val bytes = try {
            context.assets.open(SHADOW_CATCHER_MATERIAL_ASSET).use { it.readBytes() }
        } catch (_: Exception) {
            return null
        }
        val direct = ByteBuffer.allocateDirect(bytes.size)
        val _ = direct.put(bytes)
        val _ = direct.flip()
        return Material.Builder().payload(direct, bytes.size).build(engine)
    }

    private fun updateTransform(engine: Engine) {
        val e = entity
        if (e == 0) return
        buildStudioShadowFloorTransform(
            sizeMeters = sizeMeters,
            floorZ = floorZ,
            out = transformMatrix,
            centerX = centerX,
            centerY = centerY,
        )
        val tm = engine.transformManager
        val ti = tm.getInstance(e)
        if (ti != 0) {
            tm.setTransform(ti, transformMatrix)
        }
    }

    companion object {
        private const val TAG = "StudioShadowCatcher"
        internal const val SHADOW_CATCHER_MATERIAL_ASSET: String = "materials/ar_shadow_catcher.filamat"
        internal const val DEFAULT_STUDIO_SHADOW_OPACITY: Float = 0.42f
        internal const val DRESSING_ROOM_FLOOR_SIZE_METERS: Float = 6.0f
        internal const val BUILD_STUDIO_FLOOR_SIZE_METERS: Float = 24.0f
    }
}

/**
 * Pure-Kotlin column-major TRS matrix placing a unit XY quad centered at
 * `(centerX, centerY, floorZ)` scaled uniformly in XY by [sizeMeters].
 */
internal fun buildStudioShadowFloorTransform(
    sizeMeters: Float,
    floorZ: Float,
    out: FloatArray,
    centerX: Float = 0f,
    centerY: Float = 0f,
) {
    val safeScale = if (sizeMeters.isFinite() && sizeMeters > 0f) sizeMeters else 1f
    val safeX = if (centerX.isFinite()) centerX else 0f
    val safeY = if (centerY.isFinite()) centerY else 0f
    val safeZ = if (floorZ.isFinite()) floorZ else 0f
    out.fill(0f)
    out[0] = safeScale
    out[5] = safeScale
    out[10] = 1f
    out[12] = safeX
    out[13] = safeY
    out[14] = safeZ
    out[15] = 1f
}
