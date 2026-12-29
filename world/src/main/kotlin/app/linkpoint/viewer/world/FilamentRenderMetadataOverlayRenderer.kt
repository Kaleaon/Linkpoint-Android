package app.linkpoint.viewer.world

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.shared.RenderMetadataLineBatch
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayCollector
import app.linkpoint.viewer.world.shared.RenderMetadataRaycastSample
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * On-demand Filament 3D Render Metadata overlay renderer drawing depth-tested `LINES` batches for
 * Bounding Boxes, Surface Normals, Avatar Joints, Collision Skeleton, Lights, Reflection Probes,
 * and Raycast hits.
 *
 * - Performs zero scene queries and allocates zero GPU buffers while
 *   `RenderDebugFilter.hasActiveRenderMetadataGeometry` is `false`.
 * - Destroys all Filament entities, vertex/index buffers, and material instances immediately
 *   when disabled, trimmed, or torn down.
 */
internal class FilamentRenderMetadataOverlayRenderer(
    private val session: ViewerSession,
) {
    private class UploadedBatch(
        val entity: Int,
        val vb: VertexBuffer,
        val ib: IndexBuffer,
        val material: MaterialInstance,
        val gpuBytes: Long,
    )

    private val activeBatches = ArrayList<UploadedBatch>()
    private var lastSyncNanos: Long = 0L
    private var lastSignature: Long = 0L
    private var lastMask: Int = 0
    private var lastRange: Float = -1f

    @Volatile
    var estimatedGeometryBytes: Long = 0L
        private set

    fun sync(
        engine: Engine,
        scene: Scene,
        materials: Materials,
        filter: RenderDebugFilter,
        cameraPos: Vec3,
        cameraForward: Vec3,
        maxDrawDistanceMeters: Float,
        nowNanos: Long,
        avatarPoseProvider: (Long) -> AvatarPose?,
        meshFacesProvider: (SimObject) -> List<MeshFace>?,
        lastRaycast: RenderMetadataRaycastSample? = null,
    ) {
        val geoMask = filter.effectiveRenderMetadataMask and RenderMetadataOverlay.GEOMETRY_3D_MASK
        if (geoMask == 0) {
            if (activeBatches.isNotEmpty() || estimatedGeometryBytes > 0L || lastMask != 0) {
                clearGpuResources(engine, scene)
            }
            return
        }

        val effectiveRange = minOf(filter.renderMetadataRangeMeters, maxDrawDistanceMeters)
            .coerceIn(
                RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS,
                RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
            )

        val hasAnimatedRig = (geoMask and ANIMATED_RIG_MASK) != 0
        val refreshIntervalNs = if (hasAnimatedRig) ANIMATED_REFRESH_INTERVAL_NANOS else STATIC_REFRESH_INTERVAL_NANOS
        val needsRefresh = geoMask != lastMask ||
            effectiveRange != lastRange ||
            lastSyncNanos == 0L ||
            nowNanos < lastSyncNanos ||
            (nowNanos - lastSyncNanos) >= refreshIntervalNs
        if (!needsRefresh) return

        val plan = RenderMetadataOverlayCollector.collect(
            scene = session.scene,
            cameraPos = cameraPos,
            cameraForward = cameraForward,
            effectiveMask = geoMask,
            maxRangeMeters = effectiveRange,
            avatarPoseProvider = avatarPoseProvider,
            meshFacesProvider = meshFacesProvider,
            lastRaycast = lastRaycast,
        )
        lastSyncNanos = nowNanos
        if (plan.signature == lastSignature && geoMask == lastMask && effectiveRange == lastRange) {
            return
        }
        lastSignature = plan.signature
        lastMask = geoMask
        lastRange = effectiveRange

        clearGpuResources(engine, scene, resetSyncState = false)
        if (plan.isEmpty) return

        for (i in 0 until plan.batches.size) {
            uploadBatch(engine, scene, materials, plan.batches[i])?.let { uploaded ->
                activeBatches.add(uploaded)
                estimatedGeometryBytes += uploaded.gpuBytes
            }
        }
    }

    private fun uploadBatch(
        engine: Engine,
        scene: Scene,
        materials: Materials,
        batch: RenderMetadataLineBatch,
    ): UploadedBatch? {
        val vertCount = batch.vertexCount
        if (vertCount <= 0) return null

        val posBytes = vertCount * 12
        val posBuf = ByteBuffer.allocateDirect(posBytes)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                val _ = put(batch.endpoints, 0, vertCount * 3)
                val _ = position(0)
            }

        val vb = VertexBuffer.Builder()
            .bufferCount(1)
            .vertexCount(vertCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .build(engine)
        vb.setBufferAt(engine, 0, posBuf)

        val useUshort = vertCount <= 65535
        val idxBytes: Int
        val ib: IndexBuffer
        if (useUshort) {
            idxBytes = vertCount * 2
            val idxBuf = ByteBuffer.allocateDirect(idxBytes)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer()
            for (i in 0 until vertCount) {
                val _ = idxBuf.put(i.toShort())
            }
            val _ = idxBuf.position(0)
            ib = IndexBuffer.Builder()
                .indexCount(vertCount)
                .bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine)
            ib.setBuffer(engine, idxBuf)
        } else {
            idxBytes = vertCount * 4
            val idxBuf = ByteBuffer.allocateDirect(idxBytes)
                .order(ByteOrder.nativeOrder())
                .asIntBuffer()
            for (i in 0 until vertCount) {
                val _ = idxBuf.put(i)
            }
            val _ = idxBuf.position(0)
            ib = IndexBuffer.Builder()
                .indexCount(vertCount)
                .bufferType(IndexBuffer.Builder.IndexType.UINT)
                .build(engine)
            ib.setBuffer(engine, idxBuf)
        }

        val mi = materials.flat.createInstance()
        mi.setParameter("uColor", batch.color.r, batch.color.g, batch.color.b, batch.color.a)

        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 1024f, 1024f, 1024f))
            .geometry(0, RenderableManager.PrimitiveType.LINES, vb, ib, 0, vertCount)
            .material(0, mi)
            .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
            .build(engine, entity)
        scene.addEntity(entity)

        return UploadedBatch(
            entity = entity,
            vb = vb,
            ib = ib,
            material = mi,
            gpuBytes = (posBytes + idxBytes).toLong(),
        )
    }

    fun clearGpuResources(engine: Engine, scene: Scene) {
        clearGpuResources(engine, scene, resetSyncState = true)
    }

    private fun clearGpuResources(engine: Engine, scene: Scene, resetSyncState: Boolean) {
        for (i in 0 until activeBatches.size) {
            val b = activeBatches[i]
            scene.remove(b.entity)
            engine.destroyEntity(b.entity)
            EntityManager.get().destroy(b.entity)
            engine.destroyVertexBuffer(b.vb)
            engine.destroyIndexBuffer(b.ib)
            engine.destroyMaterialInstance(b.material)
        }
        activeBatches.clear()
        estimatedGeometryBytes = 0L
        if (resetSyncState) {
            lastSignature = 0L
            lastSyncNanos = 0L
            lastMask = 0
            lastRange = -1f
        }
    }

    fun destroy(engine: Engine, scene: Scene) {
        clearGpuResources(engine, scene, resetSyncState = true)
    }

    companion object {
        private const val STATIC_REFRESH_INTERVAL_NANOS: Long = 120_000_000L
        private const val ANIMATED_REFRESH_INTERVAL_NANOS: Long = 33_000_000L
        private val ANIMATED_RIG_MASK: Int =
            RenderMetadataOverlay.AVATAR_JOINTS.bit or RenderMetadataOverlay.COLLISION_SKELETON.bit
    }
}

internal fun WorldRenderer.syncPhysicsAndRenderMetadataOverlays(nowNanos: Long) {
    val cameraPosition = Vec3(camPos[0], camPos[1], camPos[2])
    val maxDrawDistance = effectiveDrawDistanceMeters()
    physicsOverlayRenderer.sync(
        engine = engine,
        scene = scene,
        tm = tm,
        materials = materials,
        lighting = lighting,
        filter = renderDebugFilter,
        cameraPos = cameraPosition,
        maxDrawDistanceMeters = maxDrawDistance,
        nowNanos = nowNanos,
    )
    val cameraForward = (lastCameraPose.center - lastCameraPose.eye)
        .normalized(1e-6f, Vec3(1f, 0f, 0f))
    renderMetadataOverlayRenderer.sync(
        engine = engine,
        scene = scene,
        materials = materials,
        filter = renderDebugFilter,
        cameraPos = cameraPosition,
        cameraForward = cameraForward,
        maxDrawDistanceMeters = maxDrawDistance,
        nowNanos = nowNanos,
        avatarPoseProvider = { avatarRenderer.poseFor(it) },
        meshFacesProvider = { obj ->
            obj.sculpt?.takeIf { it.kind == app.linkpoint.core.scene.SculptKind.MESH }
                ?.let { meshes.peek(it.assetId)?.faces }
        },
    )
}
